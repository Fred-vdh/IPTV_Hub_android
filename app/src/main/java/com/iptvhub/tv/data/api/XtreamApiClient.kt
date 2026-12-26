package com.iptvhub.tv.data.api

import android.util.Log
import java.io.BufferedReader
import java.io.BufferedWriter
import java.io.File
import java.io.FileWriter
import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.iptvhub.tv.data.model.*
import com.iptvhub.tv.data.repository.PreferencesManager
import org.json.JSONArray
import org.json.JSONObject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class XtreamApiClient(
    val serverUrl: String,
    val username: String,
    val password: String
) {
    private val tag = "XtreamApiClient"
    private val cleanServer = run {
        var s = serverUrl.trim()
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            s = "http://$s"
        }
        val apiIndex = s.indexOf("/player_api.php", ignoreCase = true)
        if (apiIndex != -1) {
            s = s.substring(0, apiIndex)
        }
        val getIndex = s.indexOf("/get.php", ignoreCase = true)
        if (getIndex != -1) {
            s = s.substring(0, getIndex)
        }
        val xmltvIndex = s.indexOf("/xmltv.php", ignoreCase = true)
        if (xmltvIndex != -1) {
            s = s.substring(0, xmltvIndex)
        }
        s.trimEnd('/')
    }
    private val gson = Gson()
    private val client = OkHttpClient.Builder()
        .dns(AntiCensorshipDns)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val userAgent: String
        get() {
            val custom = try { PreferencesManager.getUserAgent().trim() } catch (_: Exception) { "" }
            return if (custom.isNotBlank() && !custom.contains("Android", ignoreCase = true) && !custom.contains("IPTVSmarters", ignoreCase = true)) {
                custom
            } else {
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36"
            }
        }

    private fun buildApiUrl(action: String? = null, extraParams: Map<String, String>? = null): String {
        val u = URLEncoder.encode(username, "UTF-8")
        val p = URLEncoder.encode(password, "UTF-8")
        var base = "$cleanServer/player_api.php?username=$u&password=$p"
        if (action != null) {
            base += "&action=$action"
        }
        extraParams?.forEach { (k, v) ->
            base += "&$k=${URLEncoder.encode(v, "UTF-8")}"
        }
        return base
    }

    private suspend fun fetchJsonString(url: String): String = withContext(Dispatchers.IO) {
        Log.i(tag, "HTTP GET: $url")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .build()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("Erreur HTTP ${response.code}: ${response.message}")
            }
            val res = response.body?.string()?.removePrefix("\uFEFF")?.trim() ?: ""
            Log.i(tag, "HTTP Response (length ${res.length}): ${res.take(300)}")
            res
        }
    }

    /**
     * Lit un flux JSON en mode streaming directement depuis le socket réseau.
     * Élimine l'allocation de méga-octets de chaînes en mémoire et évite tout OutOfMemoryError sur Android TV.
     */
    private suspend fun <T> fetchAndStream(url: String, transform: (JsonObject) -> T?): List<T> = withContext(Dispatchers.IO) {
        Log.i(tag, "fetchAndStream GET: $url")
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", userAgent)
            .build()
        val result = mutableListOf<T>()
        client.newCall(request).execute().use { response ->
            if (!response.isSuccessful) {
                throw Exception("Erreur HTTP ${response.code}: ${response.message}")
            }
            val body = response.body ?: return@withContext emptyList()
            val rawReader = body.charStream()
            val reader = BufferedReader(rawReader, 32768)
            reader.mark(1)
            val firstChar = reader.read()
            if (firstChar != 0xFEFF && firstChar != -1) {
                reader.reset()
            }
            val jsonReader = com.google.gson.stream.JsonReader(reader)
            jsonReader.isLenient = true

            try {
                val peek = jsonReader.peek()
                Log.i(tag, "fetchAndStream initial peek: $peek for $url")
                if (peek == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                    jsonReader.beginArray()
                    while (jsonReader.hasNext()) {
                        if (jsonReader.peek() == com.google.gson.stream.JsonToken.BEGIN_OBJECT) {
                            val elem = JsonParser.parseReader(jsonReader)
                            if (elem.isJsonObject) {
                                transform(elem.asJsonObject)?.let { result.add(it) }
                            }
                        } else {
                            jsonReader.skipValue()
                        }
                    }
                    jsonReader.endArray()
                } else if (peek == com.google.gson.stream.JsonToken.BEGIN_OBJECT) {
                    jsonReader.beginObject()
                    while (jsonReader.hasNext()) {
                        jsonReader.nextName()
                        val p = jsonReader.peek()
                        if (p == com.google.gson.stream.JsonToken.BEGIN_OBJECT) {
                            val elem = JsonParser.parseReader(jsonReader)
                            if (elem.isJsonObject) {
                                transform(elem.asJsonObject)?.let { result.add(it) }
                            }
                        } else if (p == com.google.gson.stream.JsonToken.BEGIN_ARRAY) {
                            jsonReader.beginArray()
                            while (jsonReader.hasNext()) {
                                if (jsonReader.peek() == com.google.gson.stream.JsonToken.BEGIN_OBJECT) {
                                    val elem = JsonParser.parseReader(jsonReader)
                                    if (elem.isJsonObject) {
                                        transform(elem.asJsonObject)?.let { result.add(it) }
                                    }
                                } else {
                                    jsonReader.skipValue()
                                }
                            }
                            jsonReader.endArray()
                        } else {
                            jsonReader.skipValue()
                        }
                    }
                    jsonReader.endObject()
                } else {
                    Log.w(tag, "fetchAndStream inattendu: peek=$peek, skip value")
                    jsonReader.skipValue()
                }
            } catch (e: Exception) {
                Log.w(tag, "Fin de flux ou exception parsing streaming: ${e.message}", e)
            }
        }
        Log.i(tag, "fetchAndStream SUCCESS: ${result.size} éléments chargés pour $url")
        result
    }

    /**
     * Parse une réponse JSON de manière ultra-tolérante :
     * Gère les tableaux JSON [...], les dictionnaires indexés {"0": {...}, "1": {...}},
     * les enveloppes {"categories": [...]}, et retourne une liste vide si "null" ou vide.
     */
    private fun parseAsArrayOrObjectValues(json: String): List<JsonObject> {
        if (json.isBlank() || json == "null" || json == "[]" || json == "{}") {
            return emptyList()
        }

        val element: JsonElement = try {
            JsonParser.parseString(json)
        } catch (e: Exception) {
            Log.w(tag, "Échec de parsing JSON: ${e.message}")
            return emptyList()
        }

        if (element.isJsonNull) return emptyList()

        val list = mutableListOf<JsonObject>()
        if (element.isJsonArray) {
            element.asJsonArray.forEach { item ->
                if (item.isJsonObject) list.add(item.asJsonObject)
            }
        } else if (element.isJsonObject) {
            val rootObj = element.asJsonObject
            rootObj.entrySet().forEach { (_, value) ->
                if (value.isJsonObject) {
                    list.add(value.asJsonObject)
                } else if (value.isJsonArray) {
                    value.asJsonArray.forEach { arrElem ->
                        if (arrElem.isJsonObject) list.add(arrElem.asJsonObject)
                    }
                }
            }
        }
        return list
    }

    private fun JsonObject.getStringSafe(key: String, default: String = ""): String {
        val elem = get(key) ?: return default
        if (elem.isJsonNull) return default
        return try {
            elem.asString
        } catch (e: Exception) {
            elem.toString().trim('"')
        }
    }

    private fun JsonObject.getIntSafe(key: String, default: Int = 0): Int {
        val elem = get(key) ?: return default
        if (elem.isJsonNull) return default
        return try {
            elem.asInt
        } catch (e: Exception) {
            try {
                elem.asString.toInt()
            } catch (ex: Exception) {
                default
            }
        }
    }

    suspend fun authenticate(): XtreamAuthResponse = withContext(Dispatchers.IO) {
        val url = buildApiUrl()
        val json = fetchJsonString(url)
        if (json.isBlank() || json == "null") {
            throw Exception("Le serveur a retourné une réponse vide.")
        }
        val auth = try {
            gson.fromJson(json, XtreamAuthResponse::class.java)
        } catch (e: Exception) {
            throw Exception("Format de réponse Xtream inattendu : ${e.message}")
        }
        val info = auth?.userInfo
        if (info == null || (info.auth != 1 && !info.status.equals("Active", ignoreCase = true))) {
            val msg = info?.message?.takeIf { it.isNotBlank() } ?: "Compte Xtream invalide ou expiré"
            throw Exception(msg)
        }
        auth
    }

    suspend fun getLiveCategories(): List<Category> = withContext(Dispatchers.IO) {
        val url = buildApiUrl("get_live_categories")
        fetchAndStream(url) { obj ->
            val id = obj.getStringSafe("category_id")
            val name = obj.getStringSafe("category_name", "Général")
            if (id.isNotBlank()) Category(id = id, name = name, type = "live") else null
        }
    }

    suspend fun getVodCategories(): List<Category> = withContext(Dispatchers.IO) {
        val url = buildApiUrl("get_vod_categories")
        fetchAndStream(url) { obj ->
            val id = obj.getStringSafe("category_id")
            val name = obj.getStringSafe("category_name", "Films")
            if (id.isNotBlank()) Category(id = id, name = name, type = "vod") else null
        }
    }

    suspend fun getSeriesCategories(): List<Category> = withContext(Dispatchers.IO) {
        val url = buildApiUrl("get_series_categories")
        fetchAndStream(url) { obj ->
            val id = obj.getStringSafe("category_id")
            val name = obj.getStringSafe("category_name", "Séries")
            if (id.isNotBlank()) Category(id = id, name = name, type = "series") else null
        }
    }

    suspend fun getLiveStreams(categoryId: String? = null): List<StreamItem> = withContext(Dispatchers.IO) {
        val extra = if (!categoryId.isNullOrBlank() && categoryId != "ALL") mapOf("category_id" to categoryId) else null
        val url = buildApiUrl("get_live_streams", extra)
        fetchAndStream(url) { obj ->
            val streamId = obj.getStringSafe("stream_id")
            if (streamId.isNotBlank()) {
                val num = obj.getIntSafe("num")
                val name = obj.getStringSafe("name", "Chaîne")
                val icon = obj.getStringSafe("stream_icon").takeIf { it.isNotBlank() }
                val catId = obj.getStringSafe("category_id")
                val tvArchive = obj.getIntSafe("tv_archive")
                val tvArchiveDuration = obj.getIntSafe("tv_archive_duration")
                val streamUrl = "$cleanServer/live/$username/$password/$streamId.ts"
                StreamItem(
                    id = streamId,
                    num = num,
                    name = name,
                    streamType = "live",
                    streamIcon = icon,
                    categoryId = catId,
                    streamUrl = streamUrl,
                    tvArchive = tvArchive,
                    tvArchiveDuration = tvArchiveDuration
                )
            } else null
        }
    }

    suspend fun getVodStreams(categoryId: String? = null, nameFilter: String? = null): List<StreamItem> = withContext(Dispatchers.IO) {
        val extra = if (!categoryId.isNullOrBlank() && categoryId != "ALL") mapOf("category_id" to categoryId) else null
        val url = buildApiUrl("get_vod_streams", extra)
        val filterQuery = nameFilter?.trim()?.takeIf { it.isNotBlank() }
        fetchAndStream(url) { obj ->
            val streamId = obj.getStringSafe("stream_id")
            if (streamId.isNotBlank()) {
                val name = obj.getStringSafe("name", "Film")
                if (filterQuery != null && !name.contains(filterQuery, ignoreCase = true)) {
                    return@fetchAndStream null
                }
                val icon = obj.getStringSafe("stream_icon").takeIf { it.isNotBlank() }
                val catId = obj.getStringSafe("category_id")
                val ext = obj.getStringSafe("container_extension", "mp4").trimStart('.')
                val rating = obj.getStringSafe("rating")
                val year = obj.getStringSafe("release_date")
                    .ifBlank { obj.getStringSafe("releasedate") }
                    .ifBlank { obj.getStringSafe("added") }
                    .ifBlank { obj.getStringSafe("year") }
                    .ifBlank { Regex("""\((\d{4})\)""").find(name)?.groupValues?.get(1) ?: "" }
                val streamUrl = "$cleanServer/movie/$username/$password/$streamId.$ext"
                StreamItem(
                    id = streamId,
                    name = name,
                    streamType = "movie",
                    streamIcon = icon,
                    categoryId = catId,
                    streamUrl = streamUrl,
                    rating = rating,
                    year = year,
                    containerExtension = ext
                )
            } else null
        }
    }

    suspend fun getSeries(categoryId: String? = null, nameFilter: String? = null): List<StreamItem> = withContext(Dispatchers.IO) {
        val extra = if (!categoryId.isNullOrBlank() && categoryId != "ALL") mapOf("category_id" to categoryId) else null
        val url = buildApiUrl("get_series", extra)
        val filterQuery = nameFilter?.trim()?.takeIf { it.isNotBlank() }
        fetchAndStream(url) { obj ->
            val seriesId = obj.getStringSafe("series_id")
            if (seriesId.isNotBlank()) {
                val name = obj.getStringSafe("name", "Série")
                if (filterQuery != null && !name.contains(filterQuery, ignoreCase = true)) {
                    return@fetchAndStream null
                }
                val cover = obj.getStringSafe("cover").takeIf { it.isNotBlank() }
                val catId = obj.getStringSafe("category_id")
                val rating = obj.getStringSafe("rating")
                val year = obj.getStringSafe("releaseDate")
                    .ifBlank { obj.getStringSafe("release_date") }
                    .ifBlank { obj.getStringSafe("last_modified") }
                    .ifBlank { obj.getStringSafe("added") }
                    .ifBlank { obj.getStringSafe("year") }
                    .ifBlank { Regex("""\((\d{4})\)""").find(name)?.groupValues?.get(1) ?: "" }
                StreamItem(
                    id = seriesId,
                    name = name,
                    streamType = "series",
                    streamIcon = cover,
                    categoryId = catId,
                    streamUrl = "",
                    rating = rating,
                    year = year
                )
            } else null
        }
    }

    private fun cleanTsv(s: String?): String =
        (s ?: "").replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    suspend fun exportVodSearchIndex(targetFile: File): Boolean = withContext(Dispatchers.IO) {
        exportIndexToFile("get_vod_streams", targetFile) { obj ->
            val id = obj.getStringSafe("stream_id")
            if (id.isBlank()) return@exportIndexToFile null
            val name = cleanTsv(obj.getStringSafe("name", "Film"))
            val catId = cleanTsv(obj.getStringSafe("category_id"))
            val icon = cleanTsv(obj.getStringSafe("stream_icon"))
            val ext = cleanTsv(obj.getStringSafe("container_extension", "mp4").trimStart('.'))
            val rating = cleanTsv(obj.getStringSafe("rating"))
            val year = cleanTsv(
                obj.getStringSafe("release_date")
                    .ifBlank { obj.getStringSafe("releasedate") }
                    .ifBlank { obj.getStringSafe("added") }
                    .ifBlank { obj.getStringSafe("year") }
                    .ifBlank { Regex("""\((\d{4})\)""").find(name)?.groupValues?.get(1) ?: "" }
            )
            "$id\t$name\t$catId\t$icon\t$rating\t$year\t$ext"
        }
    }

    suspend fun exportSeriesSearchIndex(targetFile: File): Boolean = withContext(Dispatchers.IO) {
        exportIndexToFile("get_series", targetFile) { obj ->
            val id = obj.getStringSafe("series_id")
            if (id.isBlank()) return@exportIndexToFile null
            val name = cleanTsv(obj.getStringSafe("name", "Série"))
            val catId = cleanTsv(obj.getStringSafe("category_id"))
            val cover = cleanTsv(obj.getStringSafe("cover"))
            val rating = cleanTsv(obj.getStringSafe("rating"))
            val year = cleanTsv(
                obj.getStringSafe("releaseDate")
                    .ifBlank { obj.getStringSafe("release_date") }
                    .ifBlank { obj.getStringSafe("last_modified") }
                    .ifBlank { obj.getStringSafe("added") }
                    .ifBlank { obj.getStringSafe("year") }
                    .ifBlank { Regex("""\((\d{4})\)""").find(name)?.groupValues?.get(1) ?: "" }
            )
            "$id\t$name\t$catId\t$cover\t$rating\t$year\t"
        }
    }

    private suspend fun exportIndexToFile(
        action: String,
        targetFile: File,
        formatLine: (JsonObject) -> String?
    ): Boolean = withContext(Dispatchers.IO) {
        val tmpFile = File(targetFile.parentFile, "${targetFile.name}.tmp")
        var count = 0
        try {
            BufferedWriter(FileWriter(tmpFile, false), 32768).use { writer ->
                fetchAndStream(buildApiUrl(action)) { obj ->
                    val line = formatLine(obj)
                    if (line != null) {
                        writer.write(line)
                        writer.newLine()
                        count++
                    }
                    null // Ne rien garder en RAM !
                }
            }
            if (count > 0) {
                if (targetFile.exists()) targetFile.delete()
                tmpFile.renameTo(targetFile)
                Log.i(tag, "Index recherche $action exporté : $count entrées -> ${targetFile.name}")
                true
            } else {
                tmpFile.delete()
                false
            }
        } catch (e: Exception) {
            Log.e(tag, "Erreur exportIndexToFile($action)", e)
            tmpFile.delete()
            false
        }
    }

    suspend fun getVodInfo(vodId: String): VodDetailResponse = withContext(Dispatchers.IO) {
        val url = buildApiUrl("get_vod_info", mapOf("vod_id" to vodId))
        val json = fetchJsonString(url)
        try {
            gson.fromJson(json, VodDetailResponse::class.java)
        } catch (e: Exception) {
            VodDetailResponse(null, null)
        }
    }

    suspend fun getSeriesInfo(seriesId: String): SeriesDetailResponse = withContext(Dispatchers.IO) {
        val url = buildApiUrl("get_series_info", mapOf("series_id" to seriesId))
        val json = fetchJsonString(url)
        parseSeriesDetailResponse(json)
    }

    private fun parseSeriesDetailResponse(json: String): SeriesDetailResponse {
        val clean = json.removePrefix("\uFEFF").trim()
        if (clean.isBlank() || clean == "null" || clean == "[]") {
            return SeriesDetailResponse(emptyList(), null, emptyMap())
        }
        try {
            val root = JSONObject(clean)

            // 1. Info générale
            var info: SeriesGeneralInfo? = null
            if (root.has("info") && !root.isNull("info")) {
                val iObj = root.optJSONObject("info")
                if (iObj != null) {
                    val backdropRaw: Any? = when {
                        iObj.has("backdrop_path") && !iObj.isNull("backdrop_path") -> {
                            val arr = iObj.optJSONArray("backdrop_path")
                            if (arr != null) {
                                (0 until arr.length()).mapNotNull { idx -> arr.optString(idx).takeIf { it.isNotBlank() } }
                            } else {
                                iObj.optString("backdrop_path").takeIf { it.isNotBlank() }
                                iObj.optString("backdrop_path").takeIf { it.isNotBlank() }?.let { com.iptvhub.tv.util.ImageUtils.normalizeImageUrl(it) }
                            }
                        }
                        else -> null
                    }

                    val coverRaw = com.iptvhub.tv.util.ImageUtils.normalizeImageUrl(
                        (iObj.optString("cover").takeIf { it.isNotBlank() } ?: iObj.optString("movie_image")).takeIf { it.isNotBlank() }
                    )

                    info = SeriesGeneralInfo(
                        name = iObj.optString("name").takeIf { it.isNotBlank() },
                        cover = coverRaw,
                        plot = (iObj.optString("plot").takeIf { it.isNotBlank() } ?: iObj.optString("description")).takeIf { it.isNotBlank() },
                        cast = (iObj.optString("cast").takeIf { it.isNotBlank() } ?: iObj.optString("actors")).takeIf { it.isNotBlank() },
                        director = (iObj.optString("director").takeIf { it.isNotBlank() } ?: iObj.optString("creators")).takeIf { it.isNotBlank() },
                        genre = iObj.optString("genre").takeIf { it.isNotBlank() },
                        releaseDate = (iObj.optString("releaseDate").takeIf { it.isNotBlank() } ?: iObj.optString("year")).takeIf { it.isNotBlank() },
                        rating = (iObj.optString("rating").takeIf { it.isNotBlank() } ?: iObj.optString("rating_5based")).takeIf { it.isNotBlank() },
                        backdropPath = backdropRaw,
                        youtubeTrailer = iObj.optString("youtube_trailer").takeIf { it.isNotBlank() },
                        episodeRunTime = iObj.optString("episode_run_time").takeIf { it.isNotBlank() }
                    )
                }
            }

            // 2. Épisodes
            val episodesMap = mutableMapOf<String, MutableList<SeriesEpisodeItem>>()
            if (root.has("episodes") && !root.isNull("episodes")) {
                val epObj = root.optJSONObject("episodes")
                if (epObj != null) {
                    val keys = epObj.keys()
                    while (keys.hasNext()) {
                        val sKey = keys.next()
                        val list = mutableListOf<SeriesEpisodeItem>()
                        val sVal = epObj.get(sKey)
                        if (sVal is JSONArray) {
                            for (i in 0 until sVal.length()) {
                                val itemObj = sVal.optJSONObject(i) ?: continue
                                val epItem = parseSingleEpisode(itemObj)
                                if (epItem != null) list.add(epItem)
                            }
                        } else if (sVal is JSONObject) {
                            val subKeys = sVal.keys()
                            while (subKeys.hasNext()) {
                                val subK = subKeys.next()
                                val itemObj = sVal.optJSONObject(subK) ?: continue
                                val epItem = parseSingleEpisode(itemObj)
                                if (epItem != null) list.add(epItem)
                            }
                        }
                        if (list.isNotEmpty()) {
                            episodesMap[sKey] = list
                        }
                    }
                } else {
                    val epArr = root.optJSONArray("episodes")
                    if (epArr != null) {
                        for (i in 0 until epArr.length()) {
                            val itemObj = epArr.optJSONObject(i) ?: continue
                            val sNum = (itemObj.optInt("season", itemObj.optInt("season_num", 1))).toString()
                            val epItem = parseSingleEpisode(itemObj) ?: continue
                            episodesMap.getOrPut(sNum) { mutableListOf() }.add(epItem)
                        }
                    }
                }
            }

            // 3. Saisons : ne conserver que les saisons possédant réellement des épisodes sur le serveur IPTV
            val seasonsList = mutableListOf<SeriesSeasonInfo>()
            if (root.has("seasons") && !root.isNull("seasons")) {
                val seasonsArr = root.optJSONArray("seasons")
                if (seasonsArr != null) {
                    for (i in 0 until seasonsArr.length()) {
                        val sObj = seasonsArr.optJSONObject(i) ?: continue
                        val sNum = sObj.optInt("season_number", i + 1)
                        val sName = sObj.optString("name", "Saison $sNum")
                        val actualEps = episodesMap[sNum.toString()]
                        val epCount = actualEps?.size ?: 0
                        // Ignorer les saisons fantômes (ex: Épisodes spéciaux déclarés par TMDB mais sans flux vidéo IPTV)
                        if (epCount > 0) {
                            seasonsList.add(SeriesSeasonInfo(seasonNumber = sNum, name = sName, episodeCount = epCount))
                        }
                    }
                } else {
                    val seasonsObj = root.optJSONObject("seasons")
                    if (seasonsObj != null) {
                        val keys = seasonsObj.keys()
                        while (keys.hasNext()) {
                            val sKey = keys.next()
                            val sObj = seasonsObj.optJSONObject(sKey)
                            val sNum = sObj?.optInt("season_number", sKey.toIntOrNull() ?: 1) ?: (sKey.toIntOrNull() ?: 1)
                            val sName = sObj?.optString("name", "Saison $sNum") ?: "Saison $sNum"
                            val actualEps = episodesMap[sNum.toString()] ?: episodesMap[sKey]
                            val epCount = actualEps?.size ?: 0
                            if (epCount > 0) {
                                seasonsList.add(SeriesSeasonInfo(seasonNumber = sNum, name = sName, episodeCount = epCount))
                            }
                        }
                    }
                }
            }

            // Si aucune saison n'était déclarée avec épisodes mais qu'on a des clés dans episodesMap
            if (seasonsList.isEmpty() && episodesMap.isNotEmpty()) {
                episodesMap.keys.sortedBy { it.toIntOrNull() ?: 0 }.forEach { sKey ->
                    val sNum = sKey.toIntOrNull() ?: 1
                    val epCount = episodesMap[sKey]?.size ?: 0
                    if (epCount > 0) {
                        seasonsList.add(SeriesSeasonInfo(seasonNumber = sNum, name = "Saison $sNum", episodeCount = epCount))
                    }
                }
            }

            return SeriesDetailResponse(
                seasons = seasonsList.sortedBy { it.seasonNumber },
                info = info,
                episodes = episodesMap
            )
        } catch (e: Exception) {
            android.util.Log.e("XtreamApiClient", "Erreur parseSeriesDetailResponse", e)
            return SeriesDetailResponse(emptyList(), null, emptyMap())
        }
    }

    private fun parseSingleEpisode(itemObj: JSONObject): SeriesEpisodeItem? {
        val id = itemObj.optString("id").takeIf { it.isNotBlank() } ?: return null
        val epNum = itemObj.optInt("episode_num", 1)
        val title = itemObj.optString("title", "Épisode $epNum")
        val ext = itemObj.optString("container_extension", "mp4")

        var epInfo: EpisodeInfo? = null
        val infoObj = itemObj.optJSONObject("info")
        var movieImage: String? = null
        var plot: String? = null
        var duration: String? = null

        if (infoObj != null) {
            plot = (infoObj.optString("plot").takeIf { it.isNotBlank() } ?: infoObj.optString("overview")).takeIf { it.isNotBlank() }
            duration = infoObj.optString("duration").takeIf { it.isNotBlank() }
            movieImage = (infoObj.optString("movie_image").takeIf { it.isNotBlank() }
                ?: infoObj.optString("still_path").takeIf { it.isNotBlank() }
                ?: infoObj.optString("cover_big").takeIf { it.isNotBlank() }
                ?: infoObj.optString("cover").takeIf { it.isNotBlank() }
                ?: infoObj.optString("backdrop_path").takeIf { it.isNotBlank() }
            )
        }

        if (movieImage.isNullOrBlank()) {
            movieImage = (itemObj.optString("movie_image").takeIf { it.isNotBlank() }
                ?: itemObj.optString("cover").takeIf { it.isNotBlank() }
                ?: itemObj.optString("cover_big").takeIf { it.isNotBlank() }
                ?: itemObj.optString("stream_icon").takeIf { it.isNotBlank() }
                ?: itemObj.optString("still_path").takeIf { it.isNotBlank() }
            )
        }

        val normalizedImage = com.iptvhub.tv.util.ImageUtils.normalizeImageUrl(movieImage)
        if (normalizedImage != null || plot != null || duration != null) {
            epInfo = EpisodeInfo(
                plot = plot,
                duration = duration,
                movieImage = normalizedImage
            )
        }

        return SeriesEpisodeItem(
            id = id,
            episodeNum = epNum,
            title = title,
            containerExtension = ext,
            info = epInfo
        )
    }

    fun buildVodStreamUrl(vodId: String, containerExtension: String = "mp4"): String {
        val ext = containerExtension.trimStart('.')
        return "$cleanServer/movie/$username/$password/$vodId.$ext"
    }

    fun buildEpisodeStreamUrl(episodeId: String, containerExtension: String = "mp4"): String {
        val ext = containerExtension.trimStart('.')
        return "$cleanServer/series/$username/$password/$episodeId.$ext"
    }

    suspend fun getSimpleDataTable(streamId: String): List<EpgProgram> = withContext(Dispatchers.IO) {
        val url = buildApiUrl("get_simple_data_table", mapOf("stream_id" to streamId))
        val json = fetchJsonString(url)
        parseEpgListings(streamId, json)
    }

    suspend fun getShortEpg(streamId: String, limit: Int = 10): List<EpgProgram> = withContext(Dispatchers.IO) {
        val url = buildApiUrl("get_short_epg", mapOf("stream_id" to streamId, "limit" to limit.toString()))
        val json = fetchJsonString(url)
        parseEpgListings(streamId, json)
    }

    private fun parseEpgListings(streamId: String, json: String): List<EpgProgram> {
        val clean = json.removePrefix("\uFEFF").trim()
        if (clean.isBlank() || clean == "null" || clean == "[]") return emptyList()

        val results = mutableListOf<EpgProgram>()
        try {
            val root = JSONObject(clean)
            val listings = root.optJSONArray("epg_listings") ?: return emptyList()

            val sdf = java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ss", java.util.Locale.US)

            for (i in 0 until listings.length()) {
                val item = listings.optJSONObject(i) ?: continue
                val id = item.optString("id", "")
                val rawTitle = item.optString("title", "")
                val rawDesc = item.optString("description", "")

                val title = decodeBase64OrPlain(rawTitle).ifBlank { "Programme" }
                val desc = decodeBase64OrPlain(rawDesc)

                val startStr = item.optString("start", "")
                val endStr = item.optString("end", "")

                var startTs = item.optLong("start_timestamp", 0L)
                var stopTs = item.optLong("stop_timestamp", 0L)

                if (startTs == 0L && startStr.isNotBlank()) {
                    try {
                        startTs = (sdf.parse(startStr)?.time ?: 0L) / 1000
                    } catch (_: Exception) {}
                }
                if (stopTs == 0L && endStr.isNotBlank()) {
                    try {
                        stopTs = (sdf.parse(endStr)?.time ?: 0L) / 1000
                    } catch (_: Exception) {}
                }

                // Si stopTs est toujours 0, fixer par défaut à +30 min
                if (stopTs <= startTs && startTs > 0) {
                    stopTs = startTs + 1800
                }

                val hasArchive = item.optInt("has_archive", 0) == 1 || item.optString("has_archive") == "1"

                results.add(
                    EpgProgram(
                        id = id,
                        streamId = streamId,
                        title = title,
                        description = desc,
                        startTime = startStr,
                        endTime = endStr,
                        startTimestamp = startTs,
                        stopTimestamp = stopTs,
                        hasArchive = hasArchive
                    )
                )
            }
        } catch (e: Exception) {
            Log.w(tag, "Erreur parsing EPG pour streamId=$streamId: ${e.message}")
        }
        return results
    }

    /**
     * Construit l'URL de streaming Timeshift / Replay au format standard Xtream :
     * {server_url}/timeshift/{username}/{password}/{duration_minutes}/{YYYY-MM-DD:HH-mm}/{stream_id}.ts
     */
    fun getTimeshiftStreamUrl(streamId: String, startFormatted: String, durationMinutes: Int): String {
        val dur = durationMinutes.coerceAtLeast(1)
        return "$cleanServer/timeshift/$username/$password/$dur/$startFormatted/$streamId.ts"
    }

    private fun decodeBase64OrPlain(raw: String): String {
        if (raw.isBlank()) return ""
        val trimmed = raw.trim()
        // Si la chaîne contient des espaces ou des caractères non-ASCII, c'est déjà du texte en clair
        if (trimmed.contains(" ") || trimmed.any { it.code > 127 }) {
            return trimmed
        }
        return try {
            val decodedBytes = android.util.Base64.decode(trimmed, android.util.Base64.DEFAULT)
            val decodedStr = String(decodedBytes, Charsets.UTF_8).trim()
            // S'assurer qu'il ne s'agit pas de données binaires corrompues
            if (decodedStr.isNotBlank() && decodedStr.none { it.code < 32 && it != '\n' && it != '\r' && it != '\t' }) {
                decodedStr
            } else {
                trimmed
            }
        } catch (_: Exception) {
            trimmed
        }
    }
}
