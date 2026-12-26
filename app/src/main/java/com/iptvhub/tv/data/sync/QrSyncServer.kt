package com.iptvhub.tv.data.sync

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import com.google.gson.Gson
import com.google.gson.JsonObject
import com.iptvhub.tv.data.api.XtreamApiClient
import com.iptvhub.tv.data.model.CustomChannelList
import com.iptvhub.tv.data.model.CustomChannelListItem
import com.iptvhub.tv.data.model.PlaylistProfile
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.repository.PlaybackProgressItem
import com.iptvhub.tv.data.repository.PlaybackProgressManager
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.data.repository.WatchHistoryManager
import kotlinx.coroutines.runBlocking
import java.io.*
import java.net.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.Executors

class QrSyncServer(
    private val context: Context,
    private val listener: SyncServerListener? = null
) {

    interface SyncServerListener {
        fun onClientConnected(clientIp: String)
        fun onExportCompleted()
        fun onImportStarted()
        fun onImportProgress(step: String)
        fun onImportCompleted(stats: Map<String, Int>)
        fun onError(message: String)
    }

    private var serverSocket: ServerSocket? = null
    private val executor = Executors.newCachedThreadPool()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val gson = Gson()

    var port: Int = 8080
        private set
    var authToken: String = ""
        private set
    var isRunning: Boolean = false
        private set

    fun getLocalIpAddresses(): List<String> {
        val ips = mutableListOf<String>()
        try {
            val interfaces = NetworkInterface.getNetworkInterfaces()
            while (interfaces.hasMoreElements()) {
                val iface = interfaces.nextElement()
                if (iface.isLoopback || !iface.isUp) continue

                val addresses = iface.inetAddresses
                while (addresses.hasMoreElements()) {
                    val addr = addresses.nextElement()
                    val host = addr.hostAddress
                    if (addr is Inet4Address && !addr.isLoopbackAddress && host != null && !host.startsWith("169.254.")) {
                        if (host.startsWith("192.168.")) {
                            ips.add(0, host)
                        } else {
                            ips.add(host)
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return if (ips.isNotEmpty()) ips else listOf("127.0.0.1")
    }

    fun start(): Boolean {
        authToken = UUID.randomUUID().toString().replace("-", "").substring(0, 16)
        var selectedPort = 8080

        for (p in 8080..8095) {
            try {
                serverSocket = ServerSocket(p)
                selectedPort = p
                break
            } catch (e: Exception) {
                // Port occupé
            }
        }

        if (serverSocket == null) {
            listener?.onError("Impossible de lier un port réseau local")
            return false
        }

        port = selectedPort
        isRunning = true

        executor.execute {
            while (isRunning && serverSocket != null && !serverSocket!!.isClosed) {
                try {
                    val client = serverSocket!!.accept()
                    executor.execute { handleClient(client) }
                } catch (e: Exception) {
                    if (!isRunning) break
                }
            }
        }
        return true
    }

    fun stop() {
        isRunning = false
        try {
            serverSocket?.close()
        } catch (e: Exception) {
        }
        serverSocket = null
    }

    private fun handleClient(socket: Socket) {
        try {
            socket.soTimeout = 120000
            val rawIn = BufferedInputStream(socket.getInputStream())
            val output = BufferedOutputStream(socket.getOutputStream())

            fun readHeaderLine(): String? {
                val baos = ByteArrayOutputStream()
                var c: Int
                while (rawIn.read().also { c = it } != -1) {
                    if (c == '\n'.code) break
                    if (c != '\r'.code) baos.write(c)
                }
                if (c == -1 && baos.size() == 0) return null
                return baos.toString("ISO-8859-1")
            }

            val requestLine = readHeaderLine() ?: return
            val parts = requestLine.split(" ")
            if (parts.size < 2) return

            val method = parts[0]
            val fullPath = parts[1]

            var contentLength = 0
            while (true) {
                val line = readHeaderLine() ?: break
                if (line.isEmpty()) break
                val lower = line.lowercase()
                if (lower.startsWith("content-length:")) {
                    contentLength = line.substring(15).trim().toIntOrNull() ?: 0
                }
            }

            val clientIp = socket.inetAddress?.hostAddress ?: "inconnu"
            mainHandler.post { listener?.onClientConnected(clientIp) }

            val uri = URI(fullPath)
            val path = uri.path
            val queryParams = parseQuery(uri.query)
            val reqToken = queryParams["token"]

            if (reqToken != authToken) {
                sendResponse(output, 403, "text/plain", "403 Forbidden - Jeton invalide ou expiré".toByteArray())
                return
            }

            when {
                method == "GET" && (path == "/" || path == "/index.html") -> {
                    val html = getMobileHtml("IPTV Hub (${Build.MODEL})", authToken)
                    sendResponse(output, 200, "text/html; charset=utf-8", html.toByteArray(Charsets.UTF_8))
                }
                method == "GET" && path == "/api/export" -> {
                    val payload = exportSyncData()
                    val now = SimpleDateFormat("yyyy-MM-dd_HH'h'mm", Locale.getDefault()).format(Date())
                    val filename = "iptv_sync_$now.json"
                    val jsonBytes = gson.toJson(payload).toByteArray(Charsets.UTF_8)

                    sendResponse(
                        output,
                        200,
                        "application/json; charset=utf-8",
                        jsonBytes,
                        extraHeaders = listOf("Content-Disposition: attachment; filename=\"$filename\"")
                    )
                    mainHandler.post { listener?.onExportCompleted() }
                }
                method == "GET" && path == "/api/status" -> {
                    val statusJson = "{\"status\":\"ready\",\"device\":\"${Build.MODEL}\"}".toByteArray(Charsets.UTF_8)
                    sendResponse(output, 200, "application/json", statusJson)
                }
                method == "POST" && path == "/api/import" -> {
                    mainHandler.post { listener?.onImportStarted() }
                    val bodyBytes = ByteArray(contentLength)
                    var readTotal = 0
                    while (readTotal < contentLength) {
                        val read = rawIn.read(bodyBytes, readTotal, contentLength - readTotal)
                        if (read == -1) break
                        readTotal += read
                    }
                    val body = String(bodyBytes, 0, readTotal, Charsets.UTF_8)
                    val stats = importSyncData(body)

                    val liveCount = stats["live_channels_synced"] ?: 0
                    val movieCount = stats["movies_synced"] ?: 0
                    val seriesCount = stats["series_synced"] ?: 0
                    val favCount = stats["favorites_added"] ?: 0
                    val msg = if (liveCount > 0 || movieCount > 0) {
                        "Synchronisation réussie ($liveCount chaîne(s), $movieCount film(s), $seriesCount série(s), $favCount favori(s))"
                    } else {
                        "Synchronisation réussie (${stats["playlists_synced"] ?: 0} liste(s), $favCount favori(s), ${stats["disabled_groups_synced"] ?: 0} catégorie(s) filtrée(s))"
                    }
                    val respMap = mapOf(
                        "success" to true,
                        "message" to msg,
                        "stats" to stats
                    )
                    val respBytes = gson.toJson(respMap).toByteArray(Charsets.UTF_8)
                    sendResponse(output, 200, "application/json; charset=utf-8", respBytes)
                    mainHandler.post { listener?.onImportCompleted(stats) }
                }
                else -> {
                    sendResponse(output, 404, "text/plain", "404 Not Found".toByteArray())
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        } finally {
            try {
                socket.close()
            } catch (e: Exception) {}
        }
    }

    private fun sendResponse(
        output: OutputStream,
        statusCode: Int,
        contentType: String,
        body: ByteArray,
        extraHeaders: List<String> = emptyList()
    ) {
        val statusText = if (statusCode == 200) "OK" else if (statusCode == 403) "Forbidden" else "Not Found"
        val writer = PrintWriter(OutputStreamWriter(output, "UTF-8"))
        writer.print("HTTP/1.1 $statusCode $statusText\r\n")
        writer.print("Content-Type: $contentType\r\n")
        writer.print("Content-Length: ${body.size}\r\n")
        writer.print("Connection: close\r\n")
        writer.print("Access-Control-Allow-Origin: *\r\n")
        writer.print("Cache-Control: no-cache, no-store\r\n")
        extraHeaders.forEach { writer.print("$it\r\n") }
        writer.print("\r\n")
        writer.flush()
        output.write(body)
        output.flush()
    }

    private fun parseQuery(query: String?): Map<String, String> {
        if (query.isNullOrBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        query.split("&").forEach { param ->
            val parts = param.split("=", limit = 2)
            if (parts.size == 2) {
                map[URLDecoder.decode(parts[0], "UTF-8")] = URLDecoder.decode(parts[1], "UTF-8")
            }
        }
        return map
    }

    private fun parseIsoToMillis(dateStr: String?): Long {
        if (dateStr.isNullOrBlank()) return System.currentTimeMillis()
        val cleanStr = if (dateStr.contains(".") && dateStr.length > 23) {
            val dotIdx = dateStr.indexOf('.')
            val endIdx = minOf(dotIdx + 4, dateStr.length)
            dateStr.substring(0, endIdx)
        } else {
            dateStr
        }
        val formats = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss"
        )
        for (fmt in formats) {
            try {
                val sdf = SimpleDateFormat(fmt, Locale.US)
                sdf.timeZone = TimeZone.getTimeZone("UTC")
                val d = sdf.parse(cleanStr)
                if (d != null) return d.time
            } catch (_: Exception) {}
        }
        return System.currentTimeMillis()
    }

    // =========================================================================
    // EXPORT & IMPORT DE DONNÉES (Format iptv_sync.json de Windows)
    // =========================================================================

    private fun exportSyncData(): Map<String, Any> {
        val nowIso = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())

        val profiles = PreferencesManager.getProfiles()
        val playlistsJson = profiles.map { p ->
            mapOf(
                "name" to p.name,
                "server_url" to p.serverUrl,
                "username" to p.username,
                "password" to p.password,
                "playlist_type" to "xtream",
                "epg_url" to ""
            )
        }

        val favIds = PreferencesManager.getFavoriteIds()
        val favoritesJson = favIds.map { id ->
            mapOf(
                "stream_id" to id,
                "stream_type" to "live",
                "playlist_name" to (PreferencesManager.getActiveProfile()?.name ?: "Ma Playlist")
            )
        }

        val progressList = PlaybackProgressManager.getAllProgress()
        val progressJson = progressList.map { item ->
            mapOf(
                "stream_id" to item.streamId,
                "stream_name" to item.streamName,
                "stream_type" to item.streamType,
                "stream_url" to item.streamUrl,
                "poster_url" to (item.posterUrl ?: ""),
                "position_ms" to item.positionMs,
                "duration_ms" to item.durationMs,
                "percentage" to item.percentage,
                "series_name" to (item.seriesName ?: ""),
                "episode_text" to (item.episodeText ?: ""),
                "updated_at" to nowIso
            )
        }

        val disabledGroupsJson = mutableListOf<Map<String, String>>()
        listOf("live", "movie", "series").forEach { type ->
            PreferencesManager.getDisabledGroups(type).forEach { title ->
                disabledGroupsJson.add(mapOf(
                    "group_title" to title,
                    "stream_type" to type,
                    "playlist_name" to (PreferencesManager.getActiveProfile()?.name ?: "")
                ))
            }
        }

        val disabledChannelsJson = PreferencesManager.getDisabledChannelNames().map { name ->
            mapOf(
                "name" to name,
                "stream_id" to "",
                "stream_type" to "live",
                "playlist_name" to (PreferencesManager.getActiveProfile()?.name ?: "")
            )
        }

        val customListsJson = PreferencesManager.getAllCustomLists().map { cl ->
            mapOf(
                "name" to cl.name,
                "created_at" to cl.createdAt,
                "sort_order" to cl.sortOrder,
                "items" to cl.items.map { item ->
                    mapOf(
                        "channel_name" to item.channelName,
                        "stream_url" to item.streamUrl,
                        "stream_id" to item.channelId,
                        "stream_type" to item.streamType,
                        "logo_url" to item.logoUrl,
                        "group_title" to item.groupTitle,
                        "order_index" to item.orderIndex,
                        "added_at" to item.addedAt
                    )
                }
            )
        }

        return mapOf(
            "metadata" to mapOf(
                "version" to 1,
                "exported_at" to nowIso,
                "synced_at" to nowIso,
                "device_name" to "IPTV Hub (${Build.MODEL})",
                "source_machine" to Build.MODEL,
                "platform" to "Android"
            ),
            "synced_at" to nowIso,
            "source_machine" to Build.MODEL,
            "playlists" to playlistsJson,
            "playback_progress" to progressJson,
            "watch_history" to progressJson,
            "persistent_favorites" to favoritesJson,
            "persistent_disabled_groups" to disabledGroupsJson,
            "persistent_disabled_channels" to disabledChannelsJson,
            "custom_channel_lists" to customListsJson,
            "settings" to mapOf(
                "server_url" to PreferencesManager.getServerUrl(),
                "username" to PreferencesManager.getUsername(),
                "app_language" to PreferencesManager.getAppLanguage()
            )
        )
    }

    private fun importSyncData(jsonString: String): Map<String, Int> {
        val stats = mutableMapOf(
            "playlists_synced" to 0,
            "favorites_added" to 0,
            "history_synced" to 0,
            "progress_synced" to 0,
            "disabled_groups_synced" to 0,
            "disabled_channels_synced" to 0,
            "custom_lists_synced" to 0
        )

        try {
            mainHandler.post { listener?.onImportProgress("Lecture du fichier de sauvegarde...") }
            val root = gson.fromJson(jsonString, JsonObject::class.java)

            // =========================================================================
            // 1. EXTRACTION ET CONFIGURATION DES IDENTIFIANTS DU FOURNISSEUR
            // =========================================================================
            mainHandler.post { listener?.onImportProgress("Configuration des listes de lecture...") }
            val currentProfiles = PreferencesManager.getProfiles().toMutableList()
            var newlyAddedProfile: PlaylistProfile? = null
            var firstValidImportedProfile: PlaylistProfile? = null

            if (root.has("playlists") && root.get("playlists").isJsonArray) {
                val playlistsArr = root.getAsJsonArray("playlists")
                for (el in playlistsArr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val name = obj.get("name")?.asString ?: "Playlist Importée"
                    val serverUrl = (obj.get("server_url")?.asString ?: "").trim()
                    val username = (obj.get("username")?.asString ?: "").trim()
                    val password = (obj.get("password")?.asString ?: "").trim()

                    if (serverUrl.isNotBlank() && username.isNotBlank()) {
                        val existingIndex = currentProfiles.indexOfFirst {
                            it.serverUrl.trimEnd('/') == serverUrl.trimEnd('/') && it.username == username
                        }
                        if (existingIndex < 0) {
                            val newProfile = PlaylistProfile(
                                name = name,
                                serverUrl = serverUrl,
                                username = username,
                                password = password,
                                isDefault = currentProfiles.isEmpty()
                            )
                            currentProfiles.add(newProfile)
                            if (newlyAddedProfile == null) {
                                newlyAddedProfile = newProfile
                            }
                            if (firstValidImportedProfile == null) {
                                firstValidImportedProfile = newProfile
                            }
                            stats["playlists_synced"] = (stats["playlists_synced"] ?: 0) + 1
                        } else {
                            val existing = currentProfiles[existingIndex]
                            val updated = existing.copy(
                                name = if (existing.name.isBlank()) name else existing.name,
                                password = if (password.isNotBlank()) password else existing.password
                            )
                            currentProfiles[existingIndex] = updated
                            if (firstValidImportedProfile == null) {
                                firstValidImportedProfile = updated
                            }
                            stats["playlists_synced"] = (stats["playlists_synced"] ?: 0) + 1
                        }
                    }
                }
                PreferencesManager.saveProfiles(currentProfiles)
            }

            // Gestion fallback depuis le bloc settings si aucune playlist n'existait
            if (currentProfiles.isEmpty() && root.has("settings") && root.get("settings").isJsonObject) {
                val setObj = root.getAsJsonObject("settings")
                val sUrl = (setObj.get("server_url")?.asString ?: "").trim()
                val sUser = (setObj.get("username")?.asString ?: "").trim()
                val sPass = (setObj.get("password")?.asString ?: "").trim()
                if (sUrl.isNotBlank() && sUser.isNotBlank()) {
                    val p = PlaylistProfile(
                        name = "Mon Abonnement",
                        serverUrl = sUrl,
                        username = sUser,
                        password = sPass,
                        isDefault = true
                    )
                    currentProfiles.add(p)
                    newlyAddedProfile = p
                    firstValidImportedProfile = p
                    PreferencesManager.saveProfiles(currentProfiles)
                    stats["playlists_synced"] = (stats["playlists_synced"] ?: 0) + 1
                }
            }

            // Sélection du profil actif
            var activeProfile = PreferencesManager.getActiveProfile()
            if (activeProfile == null || activeProfile.serverUrl.isBlank()) {
                val toActivate = firstValidImportedProfile ?: currentProfiles.firstOrNull { it.serverUrl.isNotBlank() }
                if (toActivate != null) {
                    PreferencesManager.setActiveProfileId(toActivate.id)
                    activeProfile = toActivate
                }
            } else if (firstValidImportedProfile != null) {
                if (activeProfile.id == firstValidImportedProfile.id || activeProfile.serverUrl.trimEnd('/') == firstValidImportedProfile.serverUrl.trimEnd('/')) {
                    PreferencesManager.setActiveProfileId(firstValidImportedProfile.id)
                    activeProfile = firstValidImportedProfile
                }
            }

            // =========================================================================
            // 2. EXTRACTION ET APPLICATION IMMÉDIATE DES GROUPES ET CHAÎNES MASQUÉS
            // (Doit être appliqué AVANT le téléchargement des catégories pour exclure les contenus étrangers)
            // =========================================================================
            PreferencesManager.clearFiltersCache()
            if (root.has("persistent_disabled_groups") && root.get("persistent_disabled_groups").isJsonArray) {
                mainHandler.post { listener?.onImportProgress("Configuration des filtres de catégories...") }
                val grpArr = root.getAsJsonArray("persistent_disabled_groups")
                val groupsByType = mutableMapOf<String, MutableSet<String>>()
                for (el in grpArr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val title = (obj.get("group_title")?.asString ?: "").trim()
                    val type = obj.get("stream_type")?.asString ?: "live"
                    if (title.isNotBlank()) {
                        groupsByType.getOrPut(type) { mutableSetOf() }.add(title)
                    }
                }
                PreferencesManager.saveDisabledGroupsBatch(groupsByType, activeProfile?.id)
                stats["disabled_groups_synced"] = groupsByType.values.sumOf { it.size }
            }

            if (root.has("persistent_disabled_channels") && root.get("persistent_disabled_channels").isJsonArray) {
                mainHandler.post { listener?.onImportProgress("Configuration des filtres de chaînes...") }
                val chArr = root.getAsJsonArray("persistent_disabled_channels")
                val disabledIds = mutableSetOf<String>()
                val disabledNames = mutableSetOf<String>()
                for (el in chArr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val id = obj.get("stream_id")?.asString ?: ""
                    val name = (obj.get("name")?.asString ?: "").trim().lowercase()
                    if (id.isNotBlank()) disabledIds.add(id)
                    if (name.isNotBlank()) disabledNames.add(name)
                }
                PreferencesManager.saveDisabledChannelsBatch(disabledIds, disabledNames, activeProfile?.id)
                stats["disabled_channels_synced"] = disabledIds.size + disabledNames.size
            }

            // =========================================================================
            // 3. SYNCHRONISATION AVEC LE SERVEUR IPTV (CATÉGORIES UNIQUEMENT - ULTRA RAPIDE & LÉGER)
            // =========================================================================
            var serverSyncSuccess = false
            if (activeProfile != null && activeProfile.serverUrl.isNotBlank() && activeProfile.username.isNotBlank()) {
                mainHandler.post { listener?.onImportProgress("Connexion au serveur IPTV...") }
                try {
                    PreferencesManager.setActiveProfileId(activeProfile.id)
                    val apiClient = XtreamApiClient(activeProfile.serverUrl, activeProfile.username, activeProfile.password)
                    IptvRepository.initClient(activeProfile.serverUrl, activeProfile.username, activeProfile.password)

                    // Vérification de l'authentification et mise à jour des infos du compte
                    try {
                        val auth = runBlocking { apiClient.authenticate() }
                        val uInfo = auth.userInfo
                        if (uInfo != null) {
                            activeProfile.accountStatus = uInfo.status ?: "Active"
                            activeProfile.expDate = uInfo.expDate
                            activeProfile.maxConnections = uInfo.maxConnections ?: "1"
                            activeProfile.activeCons = uInfo.activeCons ?: "0"
                            PreferencesManager.saveOrUpdateProfile(activeProfile)
                        }
                    } catch (authEx: Exception) {
                        android.util.Log.w("QrSyncServer", "Avertissement authentification : ${authEx.message}")
                    }

                    // 1. Catégories TV Direct
                    mainHandler.post { listener?.onImportProgress("Téléchargement des catégories TV...") }
                    val liveCats = runBlocking { apiClient.getLiveCategories() }
                    IptvRepository.setLiveCategoriesRaw(liveCats)
                    PreferencesManager.setLastSyncTime("live")

                    // 2. Catégories Films (VOD)
                    mainHandler.post { listener?.onImportProgress("Téléchargement des catégories Films...") }
                    val vodCats = runBlocking { apiClient.getVodCategories() }
                    IptvRepository.setVodCategoriesRaw(vodCats)
                    PreferencesManager.setLastSyncTime("vod")

                    // 3. Catégories Séries
                    mainHandler.post { listener?.onImportProgress("Téléchargement des catégories Séries...") }
                    val seriesCats = runBlocking { apiClient.getSeriesCategories() }
                    IptvRepository.setSeriesCategoriesRaw(seriesCats)
                    PreferencesManager.setLastSyncTime("series")

                    // 4. EPG
                    PreferencesManager.setLastSyncTime("epg")

                    IptvRepository.clearLiveCache()
                    IptvRepository.clearVodCache()
                    IptvRepository.clearSeriesCache()

                    PreferencesManager.saveOrUpdateProfile(activeProfile)
                    serverSyncSuccess = true
                    android.util.Log.i("QrSyncServer", "Synchronisation des catégories réussie : ${IptvRepository.liveCategories.size} direct, ${IptvRepository.vodCategories.size} films, ${IptvRepository.seriesCategories.size} séries")
                } catch (e: Exception) {
                    android.util.Log.e("QrSyncServer", "Erreur lors du téléchargement fournisseur : ${e.message}", e)
                    mainHandler.post { listener?.onImportProgress("Attention : connexion au serveur limitée (${e.message})") }
                }
            }

            // =========================================================================
            // 4. SYNCHRONISATION DES FAVORIS (IMPORTATION COMPLÈTE AVEC MÉTADONNÉES)
            // =========================================================================
            if (root.has("persistent_favorites") && root.get("persistent_favorites").isJsonArray) {
                mainHandler.post { listener?.onImportProgress("Validation et synchronisation des favoris...") }
                val favArr = root.getAsJsonArray("persistent_favorites")
                val validatedFavIds = mutableListOf<String>()
                val importedFavItems = mutableListOf<StreamItem>()

                for (el in favArr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val rawId = obj.get("stream_id")?.asString ?: obj.get("channel_id")?.asString ?: ""
                    val name = obj.get("name")?.asString ?: obj.get("channel_name")?.asString ?: ""
                    val url = obj.get("stream_url")?.asString ?: ""
                    val logo = obj.get("logo_url")?.asString ?: obj.get("stream_icon")?.asString
                    val group = obj.get("group_title")?.asString ?: "Favoris"
                    val type = obj.get("stream_type")?.asString ?: "live"

                    val finalId = if (rawId.isNotBlank()) rawId else name
                    if (finalId.isNotBlank()) {
                        validatedFavIds.add(finalId)
                        importedFavItems.add(
                            StreamItem(
                                id = finalId,
                                name = name,
                                streamType = type,
                                streamIcon = logo?.takeIf { it.isNotBlank() },
                                categoryId = group,
                                streamUrl = url,
                                isFavorite = true
                            )
                        )
                    }
                }
                PreferencesManager.addFavoritesBatch(validatedFavIds)
                PreferencesManager.saveFavoriteItems(importedFavItems)
                IptvRepository.refreshFavoritesFlags()
                stats["favorites_added"] = importedFavItems.size
            }

            // =========================================================================
            // 3.bis ALERTES NOUVEAUX ÉPISODES (SÉRIES FAVORITES)
            // =========================================================================
            if (root.has("favorite_series_updates") && root.get("favorite_series_updates").isJsonArray) {
                mainHandler.post { listener?.onImportProgress("Synchronisation des alertes nouveaux épisodes...") }
                val newEpArr = root.getAsJsonArray("favorite_series_updates")
                val activeSeriesIds = mutableSetOf<String>()
                for (el in newEpArr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val isActive = obj.get("is_active")?.asInt ?: 1
                    if (isActive == 1) {
                        val sId = obj.get("series_id")?.asString ?: ""
                        val sName = (obj.get("series_name")?.asString ?: "").trim().lowercase()
                        if (sId.isNotBlank()) activeSeriesIds.add(sId)
                        if (sName.isNotBlank()) activeSeriesIds.add(sName)
                    }
                }
                PreferencesManager.saveNewEpisodesSeriesIds(activeSeriesIds)
            }

            // =========================================================================
            // 4. HISTORIQUE DE VISIONNAGE
            // =========================================================================
            if (root.has("watch_history") && root.get("watch_history").isJsonArray) {
                mainHandler.post { listener?.onImportProgress("Synchronisation de l'historique...") }
                val histArr = root.getAsJsonArray("watch_history")
                val historyItemsWithDate = mutableListOf<Pair<Long, StreamItem>>()
                for (el in histArr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val name = obj.get("channel_name")?.asString ?: obj.get("stream_name")?.asString ?: obj.get("name")?.asString ?: ""
                    val url = obj.get("stream_url")?.asString ?: ""
                    val logo = obj.get("logo_url")?.asString ?: obj.get("poster_url")?.asString ?: ""
                    val rawType = obj.get("stream_type")?.asString
                    val isSeriesHistory = url.contains("/series/") || name.contains(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}""", RegexOption.IGNORE_CASE))
                    val isMovieHistory = url.contains("/movie/")
                    val type = when {
                        !rawType.isNullOrBlank() -> rawType
                        isSeriesHistory -> "series"
                        isMovieHistory -> "movie"
                        else -> "live"
                    }
                    val sid = obj.get("stream_id")?.asString ?: obj.get("channel_id")?.asString ?: ""
                    val dateStr = obj.get("watched_at")?.asString ?: obj.get("updated_at")?.asString
                    val dateMs = parseIsoToMillis(dateStr)

                    if (name.isNotBlank()) {
                        historyItemsWithDate.add(dateMs to StreamItem(id = sid, name = name, streamUrl = url, streamIcon = logo, streamType = type))
                    }
                }
                val sortedHistory = historyItemsWithDate.sortedByDescending { it.first }.map { it.second }
                WatchHistoryManager.addHistoryBatch(sortedHistory)
                stats["history_synced"] = sortedHistory.size
            }

            // =========================================================================
            // 5. PROGRESSION DE LECTURE (REPRENDRE LA LECTURE - VALIDÉE CONTRE LE SERVEUR)
            // =========================================================================
            if (root.has("playback_progress") && root.get("playback_progress").isJsonArray) {
                mainHandler.post { listener?.onImportProgress("Validation des reprises de lecture...") }
                val progArr = root.getAsJsonArray("playback_progress")
                val progItems = mutableListOf<PlaybackProgressItem>()

                // Table de correspondance posters & séries IDs depuis les favoris et l'historique
                val posterByUrl = mutableMapOf<String, String>()
                val posterByName = mutableMapOf<String, String>()
                val seriesIdByName = mutableMapOf<String, String>()

                if (root.has("persistent_favorites") && root.get("persistent_favorites").isJsonArray) {
                    for (el in root.getAsJsonArray("persistent_favorites")) {
                        if (!el.isJsonObject) continue
                        val o = el.asJsonObject
                        val n = (o.get("name")?.asString ?: o.get("channel_name")?.asString ?: "").trim()
                        val u = (o.get("stream_url")?.asString ?: "").trim()
                        val l = o.get("logo_url")?.asString ?: o.get("stream_icon")?.asString ?: ""
                        val sidVal = o.get("stream_id")?.asString ?: ""
                        val stypeVal = o.get("stream_type")?.asString ?: ""
                        if (u.isNotBlank() && l.isNotBlank()) posterByUrl[u.lowercase()] = l
                        if (n.isNotBlank() && l.isNotBlank()) posterByName[n.lowercase()] = l
                        if (n.isNotBlank() && sidVal.isNotBlank() && stypeVal == "series") {
                            seriesIdByName[n.lowercase()] = sidVal
                        }
                    }
                }

                if (root.has("watch_history") && root.get("watch_history").isJsonArray) {
                    for (el in root.getAsJsonArray("watch_history")) {
                        if (!el.isJsonObject) continue
                        val o = el.asJsonObject
                        val n = (o.get("channel_name")?.asString ?: o.get("stream_name")?.asString ?: o.get("name")?.asString ?: "").trim()
                        val u = (o.get("stream_url")?.asString ?: "").trim()
                        val l = (o.get("logo_url")?.asString ?: o.get("poster_url")?.asString ?: "").trim()
                        if (u.isNotBlank() && l.isNotBlank()) posterByUrl[u.lowercase()] = l
                        if (n.isNotBlank() && l.isNotBlank()) posterByName[n.lowercase()] = l
                    }
                }

                if (root.has("favorite_series_updates") && root.get("favorite_series_updates").isJsonArray) {
                    for (el in root.getAsJsonArray("favorite_series_updates")) {
                        if (!el.isJsonObject) continue
                        val o = el.asJsonObject
                        val sId = o.get("series_id")?.asString ?: ""
                        val sName = (o.get("series_name")?.asString ?: "").trim().lowercase()
                        if (sId.isNotBlank() && sName.isNotBlank()) seriesIdByName[sName] = sId
                    }
                }

                for (el in progArr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    var sid = obj.get("stream_id")?.asString ?: ""
                    val sname = obj.get("stream_name")?.asString ?: obj.get("channel_name")?.asString ?: ""
                    var stype = obj.get("stream_type")?.asString ?: "movie"
                    var surl = obj.get("stream_url")?.asString ?: ""
                    var poster = obj.get("poster_url")?.asString ?: obj.get("logo_url")?.asString

                    val isSeries = (
                        stype == "series" ||
                        surl.contains("/series/", ignoreCase = true) ||
                        sname.contains(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}""", RegexOption.IGNORE_CASE)) ||
                        sname.contains(Regex("""\bS\d{1,2}E\d{1,2}\b""", RegexOption.IGNORE_CASE))
                    )

                    // Extraction de l'ID du média depuis l'URL si manquant
                    if (sid.isBlank() && isSeries && surl.isNotBlank()) {
                        val idMatch = Regex("""/series/[^/]+/[^/]+/(\d+)\.[a-zA-Z0-9]+""").find(surl)
                            ?: Regex("""/(\d+)\.[a-zA-Z0-9]+$""").find(surl)
                        if (idMatch != null) {
                            sid = idMatch.groupValues[1]
                        }
                    } else if (sid.isBlank() && !isSeries && surl.isNotBlank()) {
                        val idMatch = Regex("""/movie/[^/]+/[^/]+/(\d+)\.[a-zA-Z0-9]+""").find(surl)
                            ?: Regex("""/(\d+)\.[a-zA-Z0-9]+$""").find(surl)
                        if (idMatch != null) {
                            sid = idMatch.groupValues[1]
                        }
                    }

                    val rawPos = when {
                        obj.has("playback_position") -> (obj.get("playback_position")?.asDouble ?: 0.0) * 1000.0
                        obj.has("position_ms") -> (obj.get("position_ms")?.asDouble ?: 0.0)
                        obj.has("position") -> (obj.get("position")?.asDouble ?: 0.0) * 1000.0
                        else -> 0.0
                    }
                    val pos = rawPos.toLong()

                    val rawDur = when {
                        obj.has("duration") -> {
                            val d = obj.get("duration")?.asDouble ?: 0.0
                            if (d in 0.1..100000.0) d * 1000.0 else d
                        }
                        obj.has("duration_ms") -> (obj.get("duration_ms")?.asDouble ?: 0.0)
                        else -> 0.0
                    }
                    val dur = rawDur.toLong()

                    var sSeries = obj.get("series_name")?.asString
                    var sEp = obj.get("episode_text")?.asString
                    var explicitSeriesId = obj.get("series_id")?.asString

                    if (isSeries) {
                        stype = "series"

                        if (sSeries.isNullOrBlank()) {
                            val split = sname.split(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}""", RegexOption.IGNORE_CASE))
                            if (split.isNotEmpty() && split[0].isNotBlank()) {
                                sSeries = split[0].trim()
                            } else {
                                sSeries = sname
                            }
                        }

                        if (sEp.isNullOrBlank()) {
                            val epMatch = Regex("""\bS(\d{1,2})[\s\.:-]*E(\d{1,2})\b""", RegexOption.IGNORE_CASE).find(sname)
                            if (epMatch != null) {
                                val sNum = epMatch.groupValues[1].toIntOrNull() ?: 1
                                val eNum = epMatch.groupValues[2].toIntOrNull() ?: 1
                                sEp = "S%02d:E%02d".format(sNum, eNum)
                            }
                        }

                        val searchSeries = (sSeries ?: sname).lowercase().trim()
                        val matchedSeries = IptvRepository.seriesList.firstOrNull {
                            it.name.lowercase().trim() == searchSeries
                        } ?: IptvRepository.seriesList.firstOrNull {
                            it.name.contains(searchSeries, ignoreCase = true) || searchSeries.contains(it.name, ignoreCase = true)
                        } ?: run {
                            val cleanSearch = searchSeries.replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim()
                            IptvRepository.seriesList.firstOrNull {
                                val cleanIt = it.name.lowercase().replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim()
                                cleanIt == cleanSearch || cleanIt.contains(cleanSearch) || cleanSearch.contains(cleanIt)
                            }
                        }

                        if (matchedSeries != null) {
                            if (poster.isNullOrBlank()) poster = matchedSeries.streamIcon
                            if (explicitSeriesId.isNullOrBlank()) explicitSeriesId = matchedSeries.id
                            sSeries = matchedSeries.name
                        }

                        if (explicitSeriesId.isNullOrBlank()) {
                            explicitSeriesId = sSeries?.let { seriesIdByName[it.lowercase().trim()] }
                                ?: seriesIdByName[searchSeries]
                                ?: run {
                                    val clean = searchSeries.replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim()
                                    seriesIdByName[clean]
                                }
                        }
                    } else {
                        val matchedVod = IptvRepository.vodStreams.firstOrNull {
                            (surl.isNotBlank() && it.streamUrl.equals(surl, ignoreCase = true)) ||
                            (sname.isNotBlank() && it.name.equals(sname, ignoreCase = true))
                        } ?: run {
                            val cleanFilm = sname.lowercase().replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim()
                            IptvRepository.vodStreams.firstOrNull {
                                val cleanIt = it.name.lowercase().replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim()
                                cleanIt == cleanFilm || cleanIt.contains(cleanFilm) || cleanFilm.contains(cleanIt)
                            }
                        }

                        if (matchedVod != null) {
                            if (poster.isNullOrBlank()) poster = matchedVod.streamIcon
                            if (surl.isBlank()) surl = matchedVod.streamUrl
                            if (sid.isBlank()) sid = matchedVod.id
                            stype = "movie"
                        }
                    }

                    // Recherche du poster dans les correspondances si toujours manquant
                    if (poster.isNullOrBlank()) {
                        poster = posterByUrl[surl.lowercase()]
                            ?: posterByName[sname.lowercase().trim()]
                            ?: sSeries?.let { posterByName[it.lowercase().trim()] }
                    }

                    val finalSid = when {
                        sid.isNotBlank() -> sid
                        surl.isNotBlank() -> surl
                        else -> sname
                    }

                    if (finalSid.isNotBlank() || sname.isNotBlank() || surl.isNotBlank()) {
                        val updatedAtStr = obj.get("updated_at")?.asString ?: obj.get("watched_at")?.asString
                        val lastWatched = parseIsoToMillis(updatedAtStr)
                        progItems.add(
                            PlaybackProgressItem(
                                streamId = finalSid,
                                streamName = sname,
                                streamType = stype,
                                streamUrl = surl,
                                posterUrl = poster,
                                positionMs = pos,
                                durationMs = dur,
                                lastWatchedTime = lastWatched,
                                seriesName = sSeries,
                                episodeText = sEp,
                                seriesId = explicitSeriesId
                            )
                        )
                    }
                }
                val sortedProgItems = progItems.sortedByDescending { it.lastWatchedTime }
                PlaybackProgressManager.addProgressBatch(sortedProgItems)
                stats["progress_synced"] = sortedProgItems.size
            }

            // =========================================================================
            // 8. LISTES DE CHAÎNES PERSONNALISÉES (VALIDATION CONTRE LE SERVEUR)
            // =========================================================================
            if (root.has("custom_channel_lists") && root.get("custom_channel_lists").isJsonArray) {
                mainHandler.post { listener?.onImportProgress("Synchronisation des listes personnalisées...") }
                val clArr = root.getAsJsonArray("custom_channel_lists")
                val importedLists = mutableListOf<CustomChannelList>()
                val curActiveProfile = PreferencesManager.getActiveProfile()
                for (el in clArr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val name = obj.get("name")?.asString ?: continue
                    val createdAt = obj.get("created_at")?.asString ?: ""
                    val sortOrder = obj.get("sort_order")?.asInt ?: 0
                    val itemsList = mutableListOf<CustomChannelListItem>()
                    if (obj.has("items") && obj.get("items").isJsonArray) {
                        val itemsArr = obj.getAsJsonArray("items")
                        for (itEl in itemsArr) {
                            if (!itEl.isJsonObject) continue
                            val itObj = itEl.asJsonObject
                            val chId = itObj.get("stream_id")?.asString ?: ""
                            val chName = (itObj.get("channel_name")?.asString ?: "").trim()
                            val chUrl = itObj.get("stream_url")?.asString ?: ""

                            var matchedStream: StreamItem? = null
                            if (serverSyncSuccess) {
                                matchedStream = IptvRepository.rawLiveStreams.firstOrNull { it.id == chId }
                                    ?: IptvRepository.rawLiveStreams.firstOrNull { chUrl.isNotBlank() && it.streamUrl == chUrl }
                                    ?: IptvRepository.rawLiveStreams.firstOrNull { chName.isNotBlank() && it.name.trim().equals(chName, ignoreCase = true) }
                            }

                            // Ne JAMAIS supprimer un canal d'une liste personnalisée : toujours conserver l'item importé
                            val finalChId = matchedStream?.id ?: chId.ifBlank { chName }
                            itemsList.add(
                                CustomChannelListItem(
                                    channelId = finalChId,
                                    channelName = matchedStream?.name ?: chName,
                                    streamUrl = matchedStream?.streamUrl ?: chUrl,
                                    streamType = matchedStream?.streamType ?: itObj.get("stream_type")?.asString ?: "live",
                                    logoUrl = matchedStream?.streamIcon ?: itObj.get("logo_url")?.asString ?: "",
                                    groupTitle = matchedStream?.categoryId ?: itObj.get("group_title")?.asString ?: "",
                                    orderIndex = itObj.get("order_index")?.asInt ?: 0,
                                    addedAt = itObj.get("added_at")?.asString ?: createdAt
                                )
                            )
                        }
                    }
                    if (itemsList.isNotEmpty()) {
                        importedLists.add(
                            CustomChannelList(
                                name = name,
                                playlistProfileId = curActiveProfile?.id ?: "",
                                playlistName = curActiveProfile?.name ?: "",
                                createdAt = createdAt,
                                sortOrder = sortOrder,
                                items = itemsList
                            )
                        )
                    }
                }
                PreferencesManager.saveCustomListsBatch(importedLists)
                stats["custom_lists_synced"] = importedLists.size
            }

            // =========================================================================
            // 9. PRÉFÉRENCES DE TRI DES CATÉGORIES
            // =========================================================================
            if (root.has("category_sort_preferences") && root.get("category_sort_preferences").isJsonArray) {
                val sortArr = root.getAsJsonArray("category_sort_preferences")
                for (el in sortArr) {
                    if (!el.isJsonObject) continue
                    val obj = el.asJsonObject
                    val pName = obj.get("playlist_name")?.asString ?: (PreferencesManager.getActiveProfile()?.name ?: "")
                    val sType = obj.get("stream_type")?.asString ?: "vod"
                    val cName = obj.get("category_name")?.asString ?: ""
                    val order = obj.get("sort_order")?.asString ?: "default"
                    if (cName.isNotBlank()) {
                        PreferencesManager.setCategorySortOrder(pName, sType, cName, order)
                    }
                }
            }

            // =========================================================================
            // 10. FINALISATION, COMPTEURS ET APPLICATION DES FILTRES
            // =========================================================================
            mainHandler.post { listener?.onImportProgress("Finalisation du filtrage...") }
            IptvRepository.refreshFavoritesFlags()
            IptvRepository.applyFilters()

            stats["live_channels_synced"] = IptvRepository.liveCategories.size
            stats["movies_synced"] = IptvRepository.vodCategories.size
            stats["series_synced"] = IptvRepository.seriesCategories.size

            mainHandler.post {
                IptvRepository.notifyDataChanged()
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }

        return stats
    }

    // =========================================================================
    // PAGE WEB MOBILE RESPONSIVE AVEC BARRE DE PROGRESSION EN TEMPS RÉEL
    // =========================================================================

    private fun getMobileHtml(deviceName: String, token: String): String {
        return """<!DOCTYPE html>
<html lang="fr">
<head>
  <meta charset="UTF-8">
  <meta name="viewport" content="width=device-width, initial-scale=1.0, maximum-scale=1.0, user-scalable=no">
  <title>IPTV Hub — Passerelle de synchronisation</title>
  <style>
    :root {
      --bg: #0b0f19;
      --card-bg: #151d30;
      --card-border: #24304c;
      --primary: #4f46e5;
      --primary-hover: #4338ca;
      --success: #10b981;
      --text: #f1f5f9;
      --text-muted: #94a3b8;
      --radius: 14px;
    }
    * { box-sizing: border-box; margin: 0; padding: 0; font-family: -apple-system, BlinkMacSystemFont, "Segoe UI", Roboto, Helvetica, Arial, sans-serif; }
    body {
      background: var(--bg);
      color: var(--text);
      padding: 20px 16px 40px;
      display: flex;
      flex-direction: column;
      align-items: center;
      min-height: 100vh;
    }
    .container { width: 100%; max-width: 480px; }
    .header { text-align: center; margin-bottom: 24px; }
    .logo-badge {
      display: inline-flex;
      align-items: center;
      gap: 8px;
      background: #1e293b;
      padding: 6px 14px;
      border-radius: 20px;
      font-size: 13px;
      color: #cbd5e1;
      margin-bottom: 12px;
      border: 1px solid #334155;
    }
    .device-indicator {
      width: 8px;
      height: 8px;
      border-radius: 50%;
      background: #10b981;
      box-shadow: 0 0 8px #10b981;
    }
    h1 { font-size: 22px; font-weight: 700; margin-bottom: 6px; }
    p.subtitle { font-size: 14px; color: var(--text-muted); line-height: 1.4; }
    .card {
      background: var(--card-bg);
      border: 1px solid var(--card-border);
      border-radius: var(--radius);
      padding: 20px;
      margin-bottom: 20px;
      box-shadow: 0 10px 25px -5px rgba(0, 0, 0, 0.3);
    }
    .card-title { font-size: 17px; font-weight: 600; display: flex; align-items: center; gap: 10px; margin-bottom: 8px; }
    .card-desc { font-size: 13px; color: var(--text-muted); margin-bottom: 16px; line-height: 1.4; }
    .btn {
      display: flex; align-items: center; justify-content: center; gap: 8px;
      width: 100%; padding: 14px; border-radius: 10px; border: none;
      font-size: 15px; font-weight: 600; cursor: pointer; text-decoration: none;
      transition: all 0.15s ease;
    }
    .btn-download { background: linear-gradient(135deg, #4f46e5, #3b82f6); color: white; }
    .btn-upload { background: linear-gradient(135deg, #10b981, #059669); color: white; margin-top: 14px; }
    .btn:disabled { opacity: 0.45; cursor: not-allowed; }
    .file-dropzone {
      border: 2px dashed #334155; border-radius: 10px; padding: 18px 12px;
      text-align: center; cursor: pointer; background: rgba(15, 23, 42, 0.4);
    }
    .file-dropzone span { font-size: 13px; color: #94a3b8; display: block; margin-top: 4px; }
    input[type="file"] { display: none; }
    .preview-box { display: none; margin-top: 14px; background: #0f172a; border: 1px solid #334155; border-radius: 8px; padding: 12px; font-size: 13px; }
    .preview-row { display: flex; justify-content: space-between; padding: 4px 0; border-bottom: 1px solid #1e293b; }
    .preview-row:last-child { border-bottom: none; }
    .preview-label { color: var(--text-muted); }
    .preview-val { font-weight: 600; color: #e2e8f0; }
    .options-group { margin-top: 14px; background: #0f172a; border-radius: 8px; padding: 10px 12px; }
    .options-title { font-size: 12px; color: var(--text-muted); font-weight: 600; margin-bottom: 8px; text-transform: uppercase; }
    .option-item { display: flex; align-items: center; gap: 10px; padding: 5px 0; font-size: 13px; }
    .alert { display: none; margin-top: 14px; padding: 12px 14px; border-radius: 8px; font-size: 13px; }
    .alert-success { background: rgba(16, 185, 129, 0.15); border: 1px solid var(--success); color: #6ee7b7; }
    .alert-error { background: rgba(239, 68, 68, 0.15); border: 1px solid #ef4444; color: #fca5a5; }
    .footer { text-align: center; font-size: 12px; color: #64748b; margin-top: 10px; }
  </style>
</head>
<body>
  <div class="container">
    <div class="header">
      <div class="logo-badge">
        <div class="device-indicator"></div>
        <span>Appareil : <strong>$deviceName</strong></span>
      </div>
      <h1>Passerelle de synchronisation</h1>
      <p class="subtitle">Transférez vos listes, favoris et filtres entre votre téléviseur et vos autres appareils.</p>
    </div>

    <!-- 1. EXPORTATION -->
    <div class="card">
      <div class="card-title">
        <span>📥</span>
        <span>Sauvegarder cet appareil</span>
      </div>
      <p class="card-desc">Télécharge un fichier .json complet de cet appareil TV (playlists, favoris, historique, filtres).</p>
      <a href="/api/export?token=$token" class="btn btn-download">Télécharger le fichier de sauvegarde</a>
    </div>

    <!-- 2. IMPORTATION -->
    <div class="card">
      <div class="card-title">
        <span>🚀</span>
        <span>Synchroniser vers cet appareil</span>
      </div>
      <p class="card-desc">Injecte un fichier de sauvegarde (exporté depuis Windows ou un autre appareil) pour fusionner avec le téléviseur.</p>

      <div class="file-dropzone" onclick="document.getElementById('fileInput').click()">
        <strong>📄 Sélectionner un fichier .json</strong>
        <span id="fileNameLabel">Touchez ici pour choisir le fichier</span>
      </div>
      <input type="file" id="fileInput" accept=".json,application/json">

      <div class="preview-box" id="previewBox">
        <div class="preview-row"><span class="preview-label">Origine :</span><span class="preview-val" id="prevDevice">-</span></div>
        <div class="preview-row"><span class="preview-label">Date :</span><span class="preview-val" id="prevDate">-</span></div>
        <div class="preview-row"><span class="preview-label">Playlists :</span><span class="preview-val" id="prevPlaylists">-</span></div>
        <div class="preview-row"><span class="preview-label">Favoris :</span><span class="preview-val" id="prevFavs">-</span></div>
        <div class="preview-row"><span class="preview-label">Filtres / Masqués :</span><span class="preview-val" id="prevFilters">-</span></div>
      </div>

      <div class="options-group" id="optionsGroup" style="display: none;">
        <div class="options-title">Données à synchroniser</div>
        <label class="option-item"><input type="checkbox" id="chkPlaylists" checked> Playlists & identifiants</label>
        <label class="option-item"><input type="checkbox" id="chkFavorites" checked> Favoris & chaînes</label>
        <label class="option-item"><input type="checkbox" id="chkProgress" checked> Historique de visionnage</label>
        <label class="option-item"><input type="checkbox" id="chkFilters" checked> Filtres de catégories et chaînes masquées</label>
      </div>

      <!-- Barre de progression dynamique -->
      <div id="progressWrap" style="display: none; margin-top: 16px;">
        <div style="display: flex; justify-content: space-between; font-size: 13px; margin-bottom: 6px;">
          <span id="progressPhase" style="color: var(--text-muted);">Envoi vers le téléviseur...</span>
          <span id="progressPercent" style="font-weight: 700; color: #38bdf8;">0%</span>
        </div>
        <div style="width: 100%; height: 10px; background: #1e293b; border-radius: 6px; overflow: hidden; border: 1px solid #334155;">
          <div id="progressBar" style="width: 0%; height: 100%; background: linear-gradient(90deg, #4f46e5, #06b6d4); transition: width 0.1s ease;"></div>
        </div>
        <div id="progressDetail" style="font-size: 11px; color: #64748b; margin-top: 4px; text-align: right;"></div>
      </div>

      <button id="btnUpload" class="btn btn-upload" disabled>Envoyer vers le téléviseur</button>
      <div id="statusAlert" class="alert"></div>
    </div>

    <div class="footer">IPTV Hub • Connexion réseau locale sécurisée</div>
  </div>

  <script>
    let selectedPayload = null;
    const token = "$token";
    const fileInput = document.getElementById('fileInput');
    const fileNameLabel = document.getElementById('fileNameLabel');
    const previewBox = document.getElementById('previewBox');
    const optionsGroup = document.getElementById('optionsGroup');
    const btnUpload = document.getElementById('btnUpload');
    const statusAlert = document.getElementById('statusAlert');
    const progressWrap = document.getElementById('progressWrap');
    const progressBar = document.getElementById('progressBar');
    const progressPercent = document.getElementById('progressPercent');
    const progressPhase = document.getElementById('progressPhase');
    const progressDetail = document.getElementById('progressDetail');

    fileInput.addEventListener('change', function(e) {
      const file = e.target.files[0];
      if (!file) return;
      fileNameLabel.textContent = file.name;
      const reader = new FileReader();
      reader.onload = function(evt) {
        try {
          const parsed = JSON.parse(evt.target.result);
          selectedPayload = parsed;
          const meta = parsed.metadata || {};
          document.getElementById('prevDevice').textContent = meta.device_name || parsed.source_machine || "Inconnu";
          document.getElementById('prevDate').textContent = (meta.exported_at || "").substring(0, 16).replace("T", " ");
          document.getElementById('prevPlaylists').textContent = (parsed.playlists || []).length;
          document.getElementById('prevFavs').textContent = (parsed.persistent_favorites || []).length;
          const disGrps = (parsed.persistent_disabled_groups || []).length;
          const disChans = (parsed.persistent_disabled_channels || []).length;
          document.getElementById('prevFilters').textContent = disGrps + " cat., " + disChans + " chaîne(s)";
          previewBox.style.display = 'block';
          optionsGroup.style.display = 'block';
          btnUpload.disabled = false;
        } catch(err) {
          alert("Fichier JSON invalide");
        }
      };
      reader.readAsText(file);
    });

    btnUpload.addEventListener('click', function() {
      if (!selectedPayload) return;

      const payloadToSend = JSON.parse(JSON.stringify(selectedPayload));
      if (!document.getElementById('chkPlaylists').checked) payloadToSend.playlists = [];
      if (!document.getElementById('chkFavorites').checked) payloadToSend.persistent_favorites = [];
      if (!document.getElementById('chkProgress').checked) {
        payloadToSend.playback_progress = [];
        payloadToSend.watch_history = [];
      }
      if (!document.getElementById('chkFilters').checked) {
        payloadToSend.persistent_disabled_groups = [];
        payloadToSend.persistent_disabled_channels = [];
      }

      btnUpload.disabled = true;
      btnUpload.style.display = 'none';
      progressWrap.style.display = 'block';
      progressPercent.textContent = '0%';
      progressBar.style.width = '0%';
      progressPhase.textContent = 'Envoi vers le téléviseur...';
      statusAlert.style.display = 'none';

      const xhr = new XMLHttpRequest();
      xhr.open('POST', '/api/import?token=' + encodeURIComponent(token), true);
      xhr.setRequestHeader('Content-Type', 'application/json');

      xhr.upload.onprogress = function(e) {
        if (e.lengthComputable) {
          const pct = Math.round((e.loaded / e.total) * 100);
          const displayPct = Math.min(pct, 95);
          progressBar.style.width = displayPct + '%';
          progressPercent.textContent = displayPct + '%';
          const loadedKb = Math.round(e.loaded / 1024);
          const totalKb = Math.round(e.total / 1024);
          progressDetail.textContent = loadedKb + ' Ko / ' + totalKb + ' Ko';
        }
      };

      xhr.upload.onload = function() {
        progressPercent.textContent = '99%';
        progressBar.style.width = '99%';
        progressBar.style.background = 'linear-gradient(90deg, #6366f1, #38bdf8)';
        progressPhase.innerHTML = '⏳ <strong>Traitement en cours sur le téléviseur...</strong><br><span style="font-size:12px;color:#38bdf8;font-weight:600;">Veuillez patienter pendant l\'application des données et filtres.</span>';
        progressDetail.textContent = 'Enregistrement des listes, favoris et filtres...';
      };

      xhr.onload = function() {
        if (xhr.status === 200) {
          try {
            const res = JSON.parse(xhr.responseText);
            if (res.success) {
              progressBar.style.width = '100%';
              progressBar.style.background = '#10b981';
              progressPercent.textContent = '100%';
              progressPhase.innerHTML = '✅ <strong>Synchronisation terminée avec succès !</strong>';
              progressDetail.textContent = '';
              statusAlert.textContent = '✅ ' + res.message;
              statusAlert.className = 'alert alert-success';
              statusAlert.style.display = 'block';
              return;
            }
          } catch(err) {}
        }
        showError('Échec de la synchronisation (Code ' + xhr.status + ')');
      };

      xhr.onerror = function() {
        showError('Erreur de communication réseau.');
      };

      function showError(msg) {
        progressWrap.style.display = 'none';
        btnUpload.style.display = 'flex';
        btnUpload.disabled = false;
        btnUpload.textContent = 'Réessayer';
        statusAlert.textContent = '❌ ' + msg;
        statusAlert.className = 'alert alert-error';
        statusAlert.style.display = 'block';
      }

      xhr.send(JSON.stringify(payloadToSend));
    });
  </script>
</body>
</html>"""
    }
}
