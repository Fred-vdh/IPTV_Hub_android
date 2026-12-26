package com.iptvhub.tv.data.repository

import com.iptvhub.tv.data.api.XtreamApiClient
import com.iptvhub.tv.data.model.Category
import com.iptvhub.tv.data.model.StreamItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileReader
import java.util.concurrent.ConcurrentHashMap

object IptvRepository {

    var cacheDir: File? = null
    private val indexMutex = Mutex()
    private const val INDEX_TTL_MS = 12L * 60 * 60 * 1000 // 12h

    var client: XtreamApiClient? = null
        private set

    // Données brutes issues du fournisseur
    var rawLiveCategories: List<Category> = emptyList()
    var rawLiveStreams: List<StreamItem> = emptyList()
    var rawVodCategories: List<Category> = emptyList()
    var rawVodStreams: List<StreamItem> = emptyList()
    var rawSeriesCategories: List<Category> = emptyList()
    var rawSeriesList: List<StreamItem> = emptyList()

    // Données actives filtrées (masquage des catégories et chaînes désactivées/étrangères)
    var liveCategories: List<Category> = emptyList()
    var liveStreams: List<StreamItem> = emptyList()
    var vodCategories: List<Category> = emptyList()
    var vodStreams: List<StreamItem> = emptyList()
    var seriesCategories: List<Category> = emptyList()
    var seriesList: List<StreamItem> = emptyList()

    // Caches en mémoire par catégorie (chargement à la demande / Lazy Loading)
    private val liveCategoryCache = ConcurrentHashMap<String, List<StreamItem>>()
    private val vodCategoryCache = ConcurrentHashMap<String, List<StreamItem>>()
    private val seriesCategoryCache = ConcurrentHashMap<String, List<StreamItem>>()

    fun initClient(server: String, user: String, pass: String) {
        client = XtreamApiClient(server, user, pass)
    }

    fun getOrInitClient(): XtreamApiClient {
        val currentServer = PreferencesManager.getServerUrl().trim()
        val currentUser = PreferencesManager.getUsername().trim()
        val currentPass = PreferencesManager.getPassword().trim()

        val existing = client
        if (existing == null ||
            existing.serverUrl != currentServer ||
            existing.username != currentUser ||
            existing.password != currentPass
        ) {
            client = XtreamApiClient(currentServer, currentUser, currentPass)
        }
        return client!!
    }

    fun refreshClient(): XtreamApiClient {
        val currentServer = PreferencesManager.getServerUrl().trim()
        val currentUser = PreferencesManager.getUsername().trim()
        val currentPass = PreferencesManager.getPassword().trim()
        val newClient = XtreamApiClient(currentServer, currentUser, currentPass)
        client = newClient
        return newClient
    }

    fun switchProfile() {
        clearCache()
        val server = PreferencesManager.getServerUrl()
        val user = PreferencesManager.getUsername()
        val pass = PreferencesManager.getPassword()
        if (server.isNotBlank() && user.isNotBlank()) {
            client = XtreamApiClient(server, user, pass)
        }
    }

    /**
     * Normalisation des noms de catégories pour comparaison insensible aux espaces multiples et à la casse
     */
    fun normalizeCategoryName(name: String): String {
        return name.replace(Regex("""\s+"""), " ").trim().lowercase()
    }

    fun clearLiveCache() {
        liveCategoryCache.clear()
    }

    fun clearVodCache() {
        vodCategoryCache.clear()
    }

    fun clearSeriesCache() {
        seriesCategoryCache.clear()
    }

    /**
     * Chargement à la demande des chaînes d'une catégorie Live spécifique
     */
    suspend fun getLiveStreamsForCategory(catId: String, forceRefresh: Boolean = false): List<StreamItem> = withContext(Dispatchers.IO) {
        if (catId == "FAVORITES") {
            return@withContext getFavoriteChannels()
        }
        if (catId.startsWith("CUSTOM_")) {
            val listId = catId.removePrefix("CUSTOM_")
            val cl = PreferencesManager.getCustomListById(listId)
            val pool = if (rawLiveStreams.isNotEmpty()) rawLiveStreams else liveCategoryCache.values.flatten()
            return@withContext cl?.items?.map { item ->
                pool.firstOrNull { it.id == item.channelId || it.name.equals(item.channelName, ignoreCase = true) }
                    ?: StreamItem(
                        id = item.channelId,
                        name = item.channelName,
                        streamType = item.streamType,
                        streamIcon = item.logoUrl.takeIf { it.isNotBlank() },
                        categoryId = item.groupTitle,
                        streamUrl = item.streamUrl
                    )
            } ?: emptyList()
        }

        if (!forceRefresh && liveCategoryCache.containsKey(catId)) {
            val cached = liveCategoryCache[catId]
            if (cached != null) {
                liveStreams = cached
                return@withContext cached
            }
        }

        val c = getOrInitClient()
        val raw = try {
            c.getLiveStreams(categoryId = if (catId == "ALL" || catId.isBlank()) null else catId)
        } catch (e: Exception) {
            android.util.Log.e("IptvRepository", "Erreur getLiveStreams($catId)", e)
            emptyList()
        }

        val disabledIds = PreferencesManager.getDisabledChannelIds()
        val disabledNames = PreferencesManager.getDisabledChannelNames()
        val favIds = PreferencesManager.getFavoriteIds()

        val filtered = raw.filter { stream ->
            (disabledIds.isEmpty() || !disabledIds.contains(stream.id)) &&
            (disabledNames.isEmpty() || !disabledNames.contains(stream.name.trim().lowercase()))
        }.onEach { it.isFavorite = favIds.contains(it.id) }

        liveCategoryCache[catId] = filtered
        liveCategories.firstOrNull { it.id == catId }?.count = filtered.size
        liveStreams = filtered
        filtered
    }

    /**
     * Chargement à la demande des films d'une catégorie VOD spécifique
     */
    suspend fun getVodStreamsForCategory(catId: String, forceRefresh: Boolean = false): List<StreamItem> = withContext(Dispatchers.IO) {
        if (!forceRefresh && vodCategoryCache.containsKey(catId)) {
            val cached = vodCategoryCache[catId]
            if (cached != null) {
                vodStreams = cached
                return@withContext cached
            }
        }

        val c = getOrInitClient()
        val raw = try {
            c.getVodStreams(categoryId = if (catId == "ALL" || catId.isBlank()) null else catId)
        } catch (e: Exception) {
            android.util.Log.e("IptvRepository", "Erreur getVodStreams($catId)", e)
            emptyList()
        }

        val disabledIds = PreferencesManager.getDisabledChannelIds()
        val disabledNames = PreferencesManager.getDisabledChannelNames()
        val favIds = PreferencesManager.getFavoriteIds()

        val items = raw.filter { stream ->
            (disabledIds.isEmpty() || !disabledIds.contains(stream.id)) &&
            (disabledNames.isEmpty() || !disabledNames.contains(stream.name.trim().lowercase()))
        }.onEach { it.isFavorite = favIds.contains(it.id) }

        vodCategoryCache[catId] = items
        vodCategories.firstOrNull { it.id == catId }?.count = items.size
        vodStreams = items
        items
    }

    /**
     * Chargement à la demande des séries d'une catégorie Séries spécifique
     */
    suspend fun getSeriesForCategory(catId: String, forceRefresh: Boolean = false): List<StreamItem> = withContext(Dispatchers.IO) {
        if (!forceRefresh && seriesCategoryCache.containsKey(catId)) {
            val cached = seriesCategoryCache[catId]
            if (cached != null) {
                seriesList = cached
                return@withContext cached
            }
        }

        val c = getOrInitClient()
        val raw = try {
            c.getSeries(categoryId = if (catId == "ALL" || catId.isBlank()) null else catId)
        } catch (e: Exception) {
            android.util.Log.e("IptvRepository", "Erreur getSeries($catId)", e)
            emptyList()
        }

        val disabledIds = PreferencesManager.getDisabledChannelIds()
        val disabledNames = PreferencesManager.getDisabledChannelNames()
        val favIds = PreferencesManager.getFavoriteIds()

        val items = raw.filter { stream ->
            (disabledIds.isEmpty() || !disabledIds.contains(stream.id)) &&
            (disabledNames.isEmpty() || !disabledNames.contains(stream.name.trim().lowercase()))
        }.onEach { it.isFavorite = favIds.contains(it.id) }

        seriesCategoryCache[catId] = items
        seriesCategories.firstOrNull { it.id == catId }?.count = items.size
        seriesList = items
        items
    }

    /**
     * Recherche instantanée dans les films déjà en cache mémoire (toutes catégories visitées).
     */
    fun searchVodCached(query: String): List<StreamItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val pool = (vodStreams + vodCategoryCache.values.flatten()).distinctBy { it.id }
        return pool.filter { it.name.contains(q, ignoreCase = true) }
    }

    /**
     * Recherche instantanée dans les séries déjà en cache mémoire (toutes catégories visitées).
     */
    fun searchSeriesCached(query: String): List<StreamItem> {
        val q = query.trim()
        if (q.isBlank()) return emptyList()
        val pool = (seriesList + seriesCategoryCache.values.flatten()).distinctBy { it.id }
        return pool.filter { it.name.contains(q, ignoreCase = true) }
    }

    fun getAllCachedVod(): List<StreamItem> =
        (vodStreams + vodCategoryCache.values.flatten() + rawVodStreams).distinctBy { it.id }

    fun getAllCachedSeries(): List<StreamItem> =
        (seriesList + seriesCategoryCache.values.flatten() + rawSeriesList).distinctBy { it.id }

    fun getAllCachedLive(): List<StreamItem> =
        (liveStreams + liveCategoryCache.values.flatten() + rawLiveStreams).distinctBy { it.id }

    private fun getIndexFile(type: String): File? {
        val dir = cacheDir ?: return null
        val key = "${PreferencesManager.getServerUrl().trim()}_${PreferencesManager.getUsername().trim()}".hashCode()
        return File(dir, "search_index_${type}_$key.tsv")
    }

    private fun isIndexValid(file: File?): Boolean {
        if (file == null || !file.exists() || file.length() == 0L) return false
        return (System.currentTimeMillis() - file.lastModified()) < INDEX_TTL_MS
    }

    /**
     * Prépare en tâche de fond les index de recherche légers sur disque (zéro RAM conservée).
     */
    suspend fun ensureSearchIndexesReady(force: Boolean = false) = withContext(Dispatchers.IO) {
        indexMutex.withLock {
            val c = try { getOrInitClient() } catch (_: Exception) { return@withLock }
            val vodFile = getIndexFile("vod")
            if (vodFile != null && (force || !isIndexValid(vodFile))) {
                c.exportVodSearchIndex(vodFile)
            }
            val seriesFile = getIndexFile("series")
            if (seriesFile != null && (force || !isIndexValid(seriesFile))) {
                c.exportSeriesSearchIndex(seriesFile)
            }
        }
    }

    private fun queryIndexFile(
        file: File,
        query: String,
        streamType: String,
        client: XtreamApiClient,
        limit: Int = 200
    ): List<StreamItem> {
        val q = query.trim()
        if (q.isBlank() || !file.exists()) return emptyList()
        val results = mutableListOf<StreamItem>()
        val cleanBase = client.serverUrl.trim().let {
            if (!it.startsWith("http://", true) && !it.startsWith("https://", true)) "http://$it" else it
        }.trimEnd('/')

        BufferedReader(FileReader(file), 32768).use { reader ->
            var line: String? = reader.readLine()
            while (line != null) {
                val parts = line.split('\t')
                if (parts.size >= 2 && parts[1].contains(q, ignoreCase = true)) {
                    val id = parts[0]
                    val name = parts[1]
                    val catId = parts.getOrNull(2).orEmpty()
                    val icon = parts.getOrNull(3)?.takeIf { it.isNotBlank() }
                    val rating = parts.getOrNull(4).orEmpty()
                    val year = parts.getOrNull(5).orEmpty()
                    val ext = parts.getOrNull(6)?.ifBlank { "mp4" } ?: "mp4"
                    val streamUrl = if (streamType == "movie") {
                        "$cleanBase/movie/${client.username}/${client.password}/$id.$ext"
                    } else ""
                    results.add(
                        StreamItem(
                            id = id,
                            name = name,
                            streamType = streamType,
                            streamIcon = icon,
                            categoryId = catId,
                            streamUrl = streamUrl,
                            rating = rating,
                            year = year,
                            containerExtension = ext
                        )
                    )
                    if (results.size >= limit) break
                }
                line = reader.readLine()
            }
        }
        return results
    }

    /**
     * Recherche globale sur tout le catalogue VOD (index disque rapide, sinon streaming réseau).
     */
    suspend fun searchVodGlobal(query: String): List<StreamItem> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext emptyList()
        if (rawVodStreams.isNotEmpty()) {
            return@withContext vodStreams.filter { it.name.contains(q, ignoreCase = true) }
        }
        val vodFile = getIndexFile("vod")
        if (vodFile != null) {
            if (!vodFile.exists() || vodFile.length() == 0L) {
                ensureSearchIndexesReady()
            }
            if (vodFile.exists() && vodFile.length() > 0L) {
                val matched = queryIndexFile(vodFile, q, "movie", getOrInitClient())
                return@withContext filterGlobalSearchResults(matched, rawVodCategories, "movie")
            }
        }
        val raw = try {
            getOrInitClient().getVodStreams(categoryId = null, nameFilter = q)
        } catch (e: Exception) {
            android.util.Log.e("IptvRepository", "Erreur searchVodGlobal($q)", e)
            return@withContext searchVodCached(q)
        }
        filterGlobalSearchResults(raw, rawVodCategories, "movie")
    }

    /**
     * Recherche globale sur tout le catalogue Séries (index disque rapide, sinon streaming réseau).
     */
    suspend fun searchSeriesGlobal(query: String): List<StreamItem> = withContext(Dispatchers.IO) {
        val q = query.trim()
        if (q.isBlank()) return@withContext emptyList()
        if (rawSeriesList.isNotEmpty()) {
            return@withContext seriesList.filter { it.name.contains(q, ignoreCase = true) }
        }
        val seriesFile = getIndexFile("series")
        if (seriesFile != null) {
            if (!seriesFile.exists() || seriesFile.length() == 0L) {
                ensureSearchIndexesReady()
            }
            if (seriesFile.exists() && seriesFile.length() > 0L) {
                val matched = queryIndexFile(seriesFile, q, "series", getOrInitClient())
                return@withContext filterGlobalSearchResults(matched, rawSeriesCategories, "series")
            }
        }
        val raw = try {
            getOrInitClient().getSeries(categoryId = null, nameFilter = q)
        } catch (e: Exception) {
            android.util.Log.e("IptvRepository", "Erreur searchSeriesGlobal($q)", e)
            return@withContext searchSeriesCached(q)
        }
        filterGlobalSearchResults(raw, rawSeriesCategories, "series")
    }

    private fun filterGlobalSearchResults(
        items: List<StreamItem>,
        categories: List<Category>,
        type: String
    ): List<StreamItem> {
        val disabledGroups = PreferencesManager.getDisabledGroups(type).map { normalizeCategoryName(it) }.toSet()
        val disabledCatIds = categories
            .filter { disabledGroups.contains(normalizeCategoryName(it.name)) }
            .map { it.id }
            .toSet()
        val disabledIds = PreferencesManager.getDisabledChannelIds()
        val disabledNames = PreferencesManager.getDisabledChannelNames()
        val favIds = PreferencesManager.getFavoriteIds()

        return items.filter { stream ->
            !disabledCatIds.contains(stream.categoryId) &&
            (disabledIds.isEmpty() || !disabledIds.contains(stream.id)) &&
            (disabledNames.isEmpty() || !disabledNames.contains(stream.name.trim().lowercase()))
        }.onEach { it.isFavorite = favIds.contains(it.id) }
    }

    fun getFavoriteChannels(): List<StreamItem> {
        val favItems = PreferencesManager.getFavoriteItems().filter { it.streamType == "live" }
        if (favItems.isNotEmpty()) return favItems

        val favIds = PreferencesManager.getFavoriteIds()
        if (favIds.isEmpty()) return emptyList()
        val pool = if (liveStreams.isNotEmpty()) liveStreams else liveCategoryCache.values.flatten().distinctBy { it.id }
        return pool.filter { favIds.contains(it.id) }
    }

    /**
     * Résout l'URL de streaming direct d'une chaîne Live TV (format MPEG-TS / HLS)
     */
    fun getLiveStreamUrl(streamId: String): String {
        val found = liveStreams.find { it.id == streamId }
            ?: rawLiveStreams.find { it.id == streamId }
            ?: liveCategoryCache.values.flatten().find { it.id == streamId }
        if (found != null && found.streamUrl.isNotBlank()) {
            return found.streamUrl
        }
        val server = PreferencesManager.getServerUrl().trim().trimEnd('/')
        val user = PreferencesManager.getUsername().trim()
        val pass = PreferencesManager.getPassword().trim()
        return "$server/live/$user/$pass/$streamId.ts"
    }

    fun setLiveCategoriesRaw(cats: List<Category>) {
        rawLiveCategories = cats
        applyFilters()
    }

    fun setLiveStreamsRaw(streams: List<StreamItem>) {
        rawLiveStreams = streams
        applyFilters()
    }

    fun setVodCategoriesRaw(cats: List<Category>) {
        rawVodCategories = cats
        applyFilters()
    }

    fun setVodStreamsRaw(streams: List<StreamItem>) {
        rawVodStreams = streams
        applyFilters()
    }

    fun setSeriesCategoriesRaw(cats: List<Category>) {
        rawSeriesCategories = cats
        applyFilters()
    }

    fun setSeriesListRaw(series: List<StreamItem>) {
        rawSeriesList = series
        applyFilters()
    }

    /**
     * Applique les filtres de synchronisation (persistent_disabled_groups & persistent_disabled_channels)
     * Filtre les listes de catégories pour exclure immédiatement les chaînes et langues étrangères.
     * NE déclenche PAS notifyDataChanged() pour éliminer toute récursion infinie sur le thread principal.
     */
    fun applyFilters() {
        val disabledLiveGroups = PreferencesManager.getDisabledGroups("live").map { normalizeCategoryName(it) }.toSet()
        val disabledMovieGroups = PreferencesManager.getDisabledGroups("movie").map { normalizeCategoryName(it) }.toSet()
        val disabledSeriesGroups = PreferencesManager.getDisabledGroups("series").map { normalizeCategoryName(it) }.toSet()
        val disabledIds = PreferencesManager.getDisabledChannelIds()
        val disabledNames = PreferencesManager.getDisabledChannelNames()
        val hasChanFilters = disabledIds.isNotEmpty() || disabledNames.isNotEmpty()

        // 1. Live TV
        val disabledLiveCatIds = rawLiveCategories
            .filter { disabledLiveGroups.contains(normalizeCategoryName(it.name)) }
            .map { it.id }
            .toSet()
        liveCategories = rawLiveCategories.filter { !disabledLiveGroups.contains(normalizeCategoryName(it.name)) }
        if (rawLiveStreams.isNotEmpty()) {
            liveStreams = if (disabledLiveCatIds.isEmpty() && !hasChanFilters) {
                rawLiveStreams
            } else {
                rawLiveStreams.filter { stream ->
                    !disabledLiveCatIds.contains(stream.categoryId) &&
                    (!hasChanFilters || (!disabledIds.contains(stream.id) && !disabledNames.contains(stream.name.trim().lowercase())))
                }
            }
        }

        // 2. Films (VOD)
        val disabledVodCatIds = rawVodCategories
            .filter { disabledMovieGroups.contains(normalizeCategoryName(it.name)) }
            .map { it.id }
            .toSet()
        vodCategories = rawVodCategories.filter { !disabledMovieGroups.contains(normalizeCategoryName(it.name)) }
        if (rawVodStreams.isNotEmpty()) {
            vodStreams = if (disabledVodCatIds.isEmpty() && !hasChanFilters) {
                rawVodStreams
            } else {
                rawVodStreams.filter { stream ->
                    !disabledVodCatIds.contains(stream.categoryId) &&
                    (!hasChanFilters || (!disabledIds.contains(stream.id) && !disabledNames.contains(stream.name.trim().lowercase())))
                }
            }
        }

        // 3. Séries
        val disabledSeriesCatIds = rawSeriesCategories
            .filter { disabledSeriesGroups.contains(normalizeCategoryName(it.name)) }
            .map { it.id }
            .toSet()
        seriesCategories = rawSeriesCategories.filter { !disabledSeriesGroups.contains(normalizeCategoryName(it.name)) }
        if (rawSeriesList.isNotEmpty()) {
            seriesList = if (disabledSeriesCatIds.isEmpty() && !hasChanFilters) {
                rawSeriesList
            } else {
                rawSeriesList.filter { stream ->
                    !disabledSeriesCatIds.contains(stream.categoryId) &&
                    (!hasChanFilters || (!disabledIds.contains(stream.id) && !disabledNames.contains(stream.name.trim().lowercase())))
                }
            }
        }

        clearLiveCache()
        clearVodCache()
        clearSeriesCache()
        refreshFavoritesFlags()
    }

    var dataVersion: Long = 0L
        private set

    private val dataChangedListeners = mutableListOf<() -> Unit>()

    fun addDataChangedListener(listener: () -> Unit) {
        synchronized(dataChangedListeners) {
            if (!dataChangedListeners.contains(listener)) {
                dataChangedListeners.add(listener)
            }
        }
    }

    fun removeDataChangedListener(listener: () -> Unit) {
        synchronized(dataChangedListeners) {
            dataChangedListeners.remove(listener)
        }
    }

    fun incrementDataVersion() {
        dataVersion++
        notifyDataChanged()
    }

    fun notifyDataChanged() {
        dataVersion++
        val copy: List<() -> Unit>
        synchronized(dataChangedListeners) {
            copy = dataChangedListeners.toList()
        }
        copy.forEach { it.invoke() }
    }

    fun getFavoriteVodAndSeries(): List<StreamItem> {
        val favItems = PreferencesManager.getFavoriteItems().filter { it.streamType == "movie" || it.streamType == "series" || it.streamType == "vod" }
        if (favItems.isNotEmpty()) return favItems

        val favIds = PreferencesManager.getFavoriteIds()
        if (favIds.isEmpty()) return emptyList()
        val poolVod = if (vodStreams.isNotEmpty()) vodStreams else vodCategoryCache.values.flatten().distinctBy { it.id }
        val poolSeries = if (seriesList.isNotEmpty()) seriesList else seriesCategoryCache.values.flatten().distinctBy { it.id }
        val vodFavs = poolVod.filter { favIds.contains(it.id) }
        val seriesFavs = poolSeries.filter { favIds.contains(it.id) }
        return vodFavs + seriesFavs
    }

    /**
     * Retourne les séries en favoris ayant des alertes de nouveaux épisodes
     */
    fun getActiveNewEpisodesSeries(): List<StreamItem> {
        val newEpIds = PreferencesManager.getNewEpisodesSeriesIds()
        if (newEpIds.isEmpty()) return emptyList()
        val favIds = PreferencesManager.getFavoriteIds()
        val favItems = PreferencesManager.getFavoriteItems().filter { it.streamType == "series" }
        val pool = if (favItems.isNotEmpty()) favItems else if (seriesList.isNotEmpty()) seriesList else seriesCategoryCache.values.flatten().distinctBy { it.id }

        return pool.filter { s ->
            val isFav = s.isFavorite || favIds.contains(s.id)
            if (!isFav && favItems.isEmpty()) return@filter false

            val sId = s.id
            val sName = s.name.trim().lowercase()
            val cleanName = sName.replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim()

            newEpIds.contains(sId) ||
            newEpIds.contains(sName) ||
            newEpIds.contains(cleanName) ||
            newEpIds.any { nid ->
                val cleanNid = nid.replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim()
                cleanName.contains(cleanNid) || cleanNid.contains(cleanName)
            }
        }
    }

    fun getCategoryName(categoryId: String, type: String = "live"): String {
        val cat = when (type) {
            "vod", "movie" -> vodCategories.firstOrNull { it.id == categoryId }
            "series" -> seriesCategories.firstOrNull { it.id == categoryId }
            else -> liveCategories.firstOrNull { it.id == categoryId }
        }
        return cat?.name ?: "Général"
    }

    fun getRecentlyAdded(limit: Int = 20): List<StreamItem> {
        val combined = vodStreams + seriesList
        if (combined.isEmpty()) {
            val cachedAll = vodCategoryCache.values.flatten() + seriesCategoryCache.values.flatten()
            return cachedAll.takeLast(limit).reversed()
        }
        return combined.takeLast(limit).reversed()
    }

    fun refreshFavoritesFlags() {
        val favIds = PreferencesManager.getFavoriteIds()
        liveStreams.forEach { it.isFavorite = favIds.contains(it.id) }
        vodStreams.forEach { it.isFavorite = favIds.contains(it.id) }
        seriesList.forEach { it.isFavorite = favIds.contains(it.id) }
        liveCategoryCache.values.forEach { list -> list.forEach { it.isFavorite = favIds.contains(it.id) } }
        vodCategoryCache.values.forEach { list -> list.forEach { it.isFavorite = favIds.contains(it.id) } }
        seriesCategoryCache.values.forEach { list -> list.forEach { it.isFavorite = favIds.contains(it.id) } }
    }

    fun getArchiveChannels(query: String = ""): List<StreamItem> {
        val pool = if (liveStreams.isNotEmpty()) liveStreams else liveCategoryCache.values.flatten().distinctBy { it.id }
        val base = pool.filter { it.tvArchive == 1 || it.tvArchiveDuration > 0 }
        val list = if (base.isNotEmpty()) base else pool
        if (query.isBlank()) return list
        val q = query.trim().lowercase()
        return list.filter { it.name.lowercase().contains(q) }
    }

    fun clearCache() {
        PreferencesManager.clearFiltersCache()
        rawLiveCategories = emptyList()
        rawVodCategories = emptyList()
        rawSeriesCategories = emptyList()
        rawLiveStreams = emptyList()
        rawVodStreams = emptyList()
        rawSeriesList = emptyList()

        liveCategories = emptyList()
        vodCategories = emptyList()
        seriesCategories = emptyList()
        liveStreams = emptyList()
        vodStreams = emptyList()
        seriesList = emptyList()

        clearLiveCache()
        clearVodCache()
        clearSeriesCache()

        client = null
        notifyDataChanged()
    }
}
