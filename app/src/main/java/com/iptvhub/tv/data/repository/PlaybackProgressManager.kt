package com.iptvhub.tv.data.repository

import android.content.Context
import android.content.SharedPreferences
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.iptvhub.tv.data.model.StreamItem

data class PlaybackProgressItem(
    val streamId: String,
    val streamName: String,
    val streamType: String = "movie",
    val streamUrl: String = "",
    val posterUrl: String? = null,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val lastWatchedTime: Long = System.currentTimeMillis(),
    val seriesName: String? = null,
    val episodeText: String? = null,
    val seriesId: String? = null
) {
    val percentage: Int
        get() = if (durationMs > 0) ((positionMs.toDouble() / durationMs) * 100).toInt().coerceIn(0, 100) else 0

    val remainingSeconds: Long
        get() = if (durationMs > positionMs) (durationMs - positionMs) / 1000 else 0L

    val isCompleted: Boolean
        get() = percentage >= 95

    val isSeries: Boolean
        get() = streamType == "series" ||
                streamUrl.contains("/series/") ||
                !seriesName.isNullOrBlank() ||
                streamName.contains(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}""", RegexOption.IGNORE_CASE))
}

object PlaybackProgressManager {

    private const val PREFS_NAME = "iptv_playback_progress"
    private const val KEY_PROGRESS_LIST = "progress_items"
    private const val MAX_ITEMS = 2000

    private lateinit var prefs: SharedPreferences
    private val gson = Gson()

    // Cache mémoire ultra-rapide pour éviter les désérialisations Gson répétées sur le Main Thread
    @Volatile
    private var cachedProgressList: MutableList<PlaybackProgressItem>? = null
    private val progressById = java.util.concurrent.ConcurrentHashMap<String, PlaybackProgressItem>()

    fun init(context: Context) {
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        ensureCacheLoaded()
    }

    private fun ensureCacheLoaded(): MutableList<PlaybackProgressItem> {
        cachedProgressList?.let { return it }
        synchronized(this) {
            cachedProgressList?.let { return it }
            if (!::prefs.isInitialized) {
                val empty = mutableListOf<PlaybackProgressItem>()
                cachedProgressList = empty
                return empty
            }
            val json = prefs.getString(KEY_PROGRESS_LIST, null)
            val list: MutableList<PlaybackProgressItem> = if (json.isNullOrBlank()) {
                mutableListOf()
            } else {
                try {
                    val type = object : TypeToken<List<PlaybackProgressItem>>() {}.type
                    val parsed: List<PlaybackProgressItem> = gson.fromJson(json, type) ?: emptyList()
                    parsed.sortedByDescending { it.lastWatchedTime }.toMutableList()
                } catch (e: Exception) {
                    mutableListOf()
                }
            }
            progressById.clear()
            list.forEach { item ->
                if (item.streamId.isNotBlank()) {
                    progressById[item.streamId] = item
                }
            }
            cachedProgressList = list
            return list
        }
    }

    private fun persistCacheAsync() {
        val list = cachedProgressList ?: return
        val json = gson.toJson(list)
        prefs.edit().putString(KEY_PROGRESS_LIST, json).apply()
        IptvRepository.incrementDataVersion()
    }

    fun saveProgress(
        streamId: String,
        streamName: String,
        streamType: String = "movie",
        streamUrl: String = "",
        posterUrl: String? = null,
        positionMs: Long = 0L,
        durationMs: Long = 0L,
        seriesName: String? = null,
        episodeText: String? = null,
        seriesId: String? = null
    ) {
        if (streamId.isBlank()) return

        val list = ensureCacheLoaded()
        synchronized(list) {
            val existing = list.firstOrNull { it.streamId == streamId }
            list.removeAll { it.streamId == streamId }

            val item = PlaybackProgressItem(
                streamId = streamId,
                streamName = streamName,
                streamType = streamType,
                streamUrl = streamUrl,
                posterUrl = posterUrl ?: existing?.posterUrl,
                positionMs = positionMs,
                durationMs = durationMs,
                lastWatchedTime = System.currentTimeMillis(),
                seriesName = seriesName ?: existing?.seriesName,
                episodeText = episodeText ?: existing?.episodeText,
                seriesId = seriesId ?: existing?.seriesId
            )

            list.add(0, item)
            if (list.size > MAX_ITEMS) {
                val removed = list.removeAt(list.size - 1)
                progressById.remove(removed.streamId)
            }
            progressById[streamId] = item
        }

        persistCacheAsync()
    }

    fun getProgress(streamId: String): PlaybackProgressItem? {
        if (streamId.isBlank()) return null
        ensureCacheLoaded()
        return progressById[streamId]
    }

    /**
     * Recherche la progression d'un épisode précis par son ID, son URL ou son nom de série / saison / numéro
     */
    fun getEpisodeProgress(
        episodeId: String,
        streamUrl: String = "",
        seriesName: String = "",
        seasonNum: Int = 0,
        episodeNum: Int = 0
    ): PlaybackProgressItem? {
        if (episodeId.isNotBlank()) {
            ensureCacheLoaded()
            val byId = progressById[episodeId]
            if (byId != null) return byId
        }

        val all = getAllProgress()

        // 1. Par streamId exact (ID de l'épisode)
        if (episodeId.isNotBlank()) {
            val byId = all.firstOrNull { it.streamId == episodeId }
            if (byId != null) return byId
        }

        // 2. Par URL exacte
        if (streamUrl.isNotBlank()) {
            val byUrl = all.firstOrNull { it.streamUrl.equals(streamUrl, ignoreCase = true) }
            if (byUrl != null) return byUrl
        }

        // 3. Par ID présent à la fin de l'URL (/12345.mkv ou /12345.mp4)
        if (episodeId.isNotBlank()) {
            val byUrlSegment = all.firstOrNull { it.streamUrl.contains("/$episodeId.") }
            if (byUrlSegment != null) return byUrlSegment
        }

        // 4. Par nom de série et saison/numéro d'épisode
        if (seriesName.isNotBlank() && episodeNum > 0) {
            val cleanSeries = seriesName.replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim().lowercase()
            val seasonEpPattern = if (seasonNum > 0) {
                Regex("""\bS0?${seasonNum}[\s\.:-]*E0?${episodeNum}\b""", RegexOption.IGNORE_CASE)
            } else {
                Regex("""\bE0?${episodeNum}\b""", RegexOption.IGNORE_CASE)
            }

            val bySeriesEp = all.firstOrNull { item ->
                val sTitle = (item.seriesName ?: item.streamName).lowercase()
                val matchesSeries = sTitle.contains(cleanSeries) || cleanSeries.contains(sTitle)
                val matchesEp = seasonEpPattern.containsMatchIn(item.episodeText ?: item.streamName)
                matchesSeries && matchesEp
            }
            if (bySeriesEp != null) return bySeriesEp
        }

        return null
    }

    fun getAllProgress(): List<PlaybackProgressItem> {
        val list = ensureCacheLoaded()
        return synchronized(list) { list.toList() }
    }

    fun getContinueWatching(): List<PlaybackProgressItem> {
        val all = getAllProgress()
        val result = mutableListOf<PlaybackProgressItem>()
        val seenSeries = mutableSetOf<String>()

        for (item in all) {
            if (item.isSeries) {
                // Déduplication : une seule carte par série (la plus récente)
                val sKey = (item.seriesName ?: item.streamName)
                    .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                    .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
                    .replace(Regex("""\s*\(\d{4}\)"""), "")
                    .lowercase().trim()
                if (seenSeries.contains(sKey)) continue
                seenSeries.add(sKey)

                // Pour les séries, on les conserve même si le dernier épisode vu est terminé (pour proposer le suivant)
                if (item.positionMs >= 5000 || item.durationMs > 0) {
                    result.add(item)
                }
            } else {
                // Pour les films, seulement s'ils ne sont pas terminés (< 95%) et ont au moins 5s lues
                if (!item.isCompleted && item.positionMs >= 5000) {
                    result.add(item)
                }
            }
        }
        return result
    }

    fun addProgressBatch(items: List<PlaybackProgressItem>) {
        if (!::prefs.isInitialized || items.isEmpty()) return
        val list = ensureCacheLoaded()
        synchronized(list) {
            val newIds = items.map { it.streamId }.toSet()
            list.removeAll { newIds.contains(it.streamId) }
            list.addAll(0, items)
            list.sortByDescending { it.lastWatchedTime }
            if (list.size > MAX_ITEMS) {
                val toRemove = list.subList(MAX_ITEMS, list.size)
                toRemove.forEach { progressById.remove(it.streamId) }
                toRemove.clear()
            }
            items.forEach { if (it.streamId.isNotBlank()) progressById[it.streamId] = it }
        }
        persistCacheAsync()
    }

    fun removeProgress(streamId: String) {
        if (!::prefs.isInitialized || streamId.isBlank()) return
        val list = ensureCacheLoaded()
        val removed = synchronized(list) {
            progressById.remove(streamId)
            list.removeAll { it.streamId == streamId }
        }
        if (removed) {
            persistCacheAsync()
        }
    }

    /**
     * Bascule l'état d'un épisode :
     * Si l'épisode est déjà vu (isCompleted), on supprime sa progression -> redevient non-vu.
     * Sinon, on le marque comme vu à 100%.
     * Retourne true si désormais VU, false si NON-VU.
     */
    fun toggleEpisodeWatched(
        episodeId: String,
        seriesName: String,
        seasonNum: Int,
        episodeNum: Int,
        episodeTitle: String = "",
        posterUrl: String? = null,
        seriesId: String? = null
    ): Boolean {
        if (!::prefs.isInitialized) return false
        val all = ensureCacheLoaded()
        val cleanSeries = seriesName.replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "").trim().lowercase()
        val seasonEpPattern = if (seasonNum > 0) {
            Regex("""\bS0?${seasonNum}[\s\.:-]*E0?${episodeNum}\b""", RegexOption.IGNORE_CASE)
        } else {
            Regex("""\bE0?${episodeNum}\b""", RegexOption.IGNORE_CASE)
        }

        val existing = synchronized(all) {
            all.firstOrNull { it.streamId == episodeId }
                ?: (if (episodeId.isNotBlank()) all.firstOrNull { it.streamUrl.contains("/$episodeId.") } else null)
                ?: (if (cleanSeries.isNotBlank() && episodeNum > 0) all.firstOrNull { item ->
                    val sTitle = (item.seriesName ?: item.streamName).lowercase()
                    (sTitle.contains(cleanSeries) || cleanSeries.contains(sTitle)) && seasonEpPattern.containsMatchIn(item.episodeText ?: item.streamName)
                } else null)
        }

        val isCurrentlyWatched = existing != null && (existing.isCompleted || (existing.durationMs > 0 && (existing.positionMs.toDouble() / existing.durationMs) >= 0.88))

        if (isCurrentlyWatched) {
            // Passer à non-vu : supprimer tous les éléments correspondants
            val removedIds = mutableListOf<String>()
            synchronized(all) {
                all.removeAll { item ->
                    val matches = item.streamId == episodeId ||
                        (episodeId.isNotBlank() && item.streamUrl.contains("/$episodeId.")) ||
                        item.streamId == existing.streamId ||
                        (cleanSeries.isNotBlank() && episodeNum > 0 &&
                            ((item.seriesName ?: item.streamName).lowercase().let { it.contains(cleanSeries) || cleanSeries.contains(it) }) &&
                            seasonEpPattern.containsMatchIn(item.episodeText ?: item.streamName))
                    if (matches) removedIds.add(item.streamId)
                    matches
                }
                removedIds.forEach { progressById.remove(it) }
            }
            persistCacheAsync()
            return false
        } else {
            // Passer à vu : supprimer les doublons éventuels puis ajouter l'élément vu à 100%
            val dur = if ((existing?.durationMs ?: 0L) > 0) existing!!.durationMs else 3600000L
            val item = PlaybackProgressItem(
                streamId = episodeId,
                streamName = if (episodeTitle.isNotBlank()) episodeTitle else "S%02d:E%02d".format(seasonNum, episodeNum),
                streamType = "series",
                streamUrl = existing?.streamUrl ?: "",
                posterUrl = posterUrl ?: existing?.posterUrl,
                positionMs = dur,
                durationMs = dur,
                lastWatchedTime = System.currentTimeMillis(),
                seriesName = seriesName,
                episodeText = "S%02d:E%02d".format(seasonNum, episodeNum),
                seriesId = seriesId ?: existing?.seriesId
            )
            synchronized(all) {
                all.removeAll { it ->
                    it.streamId == episodeId ||
                    (episodeId.isNotBlank() && it.streamUrl.contains("/$episodeId.")) ||
                    (existing != null && it.streamId == existing.streamId) ||
                    (cleanSeries.isNotBlank() && episodeNum > 0 &&
                        ((it.seriesName ?: it.streamName).lowercase().let { s -> s.contains(cleanSeries) || cleanSeries.contains(s) }) &&
                        seasonEpPattern.containsMatchIn(it.episodeText ?: it.streamName))
                }
                all.add(0, item)
                if (item.streamId.isNotBlank()) progressById[item.streamId] = item
            }
            persistCacheAsync()
            return true
        }
    }

    fun updateSeriesPoster(seriesId: String, seriesName: String, newPosterUrl: String?) {
        if (!::prefs.isInitialized || newPosterUrl.isNullOrBlank()) return
        val all = ensureCacheLoaded()
        val cleanSeries = seriesName
            .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
            .replace(Regex("""\s*\(\d{4}\)"""), "")
            .trim()
            .lowercase()
        var modified = false

        synchronized(all) {
            for (i in all.indices) {
                val item = all[i]
                if (item.isSeries) {
                    val sTitle = (item.seriesName ?: item.streamName)
                        .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                        .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("""\s*\(\d{4}\)"""), "")
                        .trim()
                        .lowercase()
                    val matches = (seriesId.isNotBlank() && item.streamId == seriesId) ||
                                  (cleanSeries.isNotBlank() && (sTitle == cleanSeries || sTitle.contains(cleanSeries) || cleanSeries.contains(sTitle)))
                    if (matches) {
                        val needPosterUpdate = item.posterUrl != newPosterUrl
                        val needSeriesIdUpdate = seriesId.isNotBlank() && seriesId != item.streamId && item.seriesId != seriesId
                        if (needPosterUpdate || needSeriesIdUpdate) {
                            val updated = item.copy(
                                posterUrl = if (needPosterUpdate) newPosterUrl else item.posterUrl,
                                seriesId = if (needSeriesIdUpdate) seriesId else item.seriesId
                            )
                            all[i] = updated
                            if (updated.streamId.isNotBlank()) progressById[updated.streamId] = updated
                            modified = true
                        }
                    }
                }
            }
        }

        if (modified) {
            persistCacheAsync()
        }
    }

    fun updateSeriesId(seriesName: String, seriesId: String) {
        if (!::prefs.isInitialized || seriesName.isBlank() || seriesId.isBlank()) return
        val all = ensureCacheLoaded()
        val cleanSeries = seriesName
            .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
            .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\s*\(\d{4}\)"""), "")
            .trim()
            .lowercase()
        var modified = false

        synchronized(all) {
            for (i in all.indices) {
                val item = all[i]
                if (item.isSeries) {
                    val sTitle = (item.seriesName ?: item.streamName)
                        .replace(Regex("""^\|[a-zA-Z0-9_-]+\|\s*"""), "")
                        .replace(Regex("""[\s\u2013\u2014\-]+S\d{1,2}E\d{1,2}.*""", RegexOption.IGNORE_CASE), "")
                        .replace(Regex("""\s*\(\d{4}\)"""), "")
                        .trim()
                        .lowercase()
                    val matches = cleanSeries.isNotBlank() && (sTitle == cleanSeries || sTitle.contains(cleanSeries) || cleanSeries.contains(sTitle))
                    if (matches && item.seriesId != seriesId) {
                        val updated = item.copy(seriesId = seriesId)
                        all[i] = updated
                        if (updated.streamId.isNotBlank()) progressById[updated.streamId] = updated
                        modified = true
                    }
                }
            }
        }

        if (modified) {
            persistCacheAsync()
        }
    }

    fun clear() {
        if (::prefs.isInitialized) {
            cachedProgressList?.clear()
            progressById.clear()
            prefs.edit().remove(KEY_PROGRESS_LIST).apply()
            IptvRepository.incrementDataVersion()
        }
    }
}
