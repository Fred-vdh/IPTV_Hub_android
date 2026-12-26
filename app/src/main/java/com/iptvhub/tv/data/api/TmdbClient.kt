package com.iptvhub.tv.data.api

import android.util.Log
import com.google.gson.Gson
import com.google.gson.annotations.SerializedName
import com.iptvhub.tv.data.model.StreamItem
import com.iptvhub.tv.data.repository.IptvRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class TmdbPersonSearchResponse(
    @SerializedName("results") val results: List<TmdbPerson>? = emptyList()
)

data class TmdbPerson(
    @SerializedName("id") val id: Int = 0,
    @SerializedName("name") val name: String = "",
    @SerializedName("profile_path") val profilePath: String? = null,
    @SerializedName("known_for_department") val knownForDepartment: String? = null
)

data class TmdbPersonDetails(
    @SerializedName("id") val id: Int = 0,
    @SerializedName("name") val name: String = "",
    @SerializedName("biography") val biography: String? = "",
    @SerializedName("profile_path") val profilePath: String? = null,
    @SerializedName("known_for_department") val knownForDepartment: String? = null,
    @SerializedName("combined_credits") val combinedCredits: TmdbCombinedCredits? = null
)

data class TmdbCombinedCredits(
    @SerializedName("cast") val cast: List<TmdbCreditItem>? = emptyList(),
    @SerializedName("crew") val crew: List<TmdbCreditItem>? = emptyList()
)

data class TmdbCreditItem(
    @SerializedName("id") val id: Int = 0,
    @SerializedName("media_type") val mediaType: String? = null, // "movie" ou "tv"
    @SerializedName("title") val title: String? = null,
    @SerializedName("name") val name: String? = null,
    @SerializedName("original_title") val originalTitle: String? = null,
    @SerializedName("original_name") val originalName: String? = null,
    @SerializedName("release_date") val releaseDate: String? = null,
    @SerializedName("first_air_date") val firstAirDate: String? = null,
    @SerializedName("vote_average") val voteAverage: Double? = null,
    @SerializedName("poster_path") val posterPath: String? = null,
    @SerializedName("character") val character: String? = null,
    @SerializedName("job") val job: String? = null,
    @SerializedName("department") val department: String? = null
)

object TmdbClient {
    private const val TAG = "TmdbClient"
    private const val TMDB_API_KEY = "f090bb54758cabf231fb605d3e3e0468"
    private const val BASE_URL = "https://api.themoviedb.org/3"

    // Expressions régulières pré-compilées statiquement (100x plus rapides)
    private val REGEX_BRACKETS = Regex("""\[.*?\]|\(.*?\)|\|.*?\|""")
    private val REGEX_PREFIX = Regex("""^(?:(?:FR|VF|VOSTFR|MULTI|EN|US|UK|TRUEFRENCH)\s*[:|\-]\s*|\|[a-zA-Z0-9_-]+\|\s*)""", RegexOption.IGNORE_CASE)
    private val REGEX_TAGS = Regex(
        """\b(MULTI|TRUEFRENCH|FRENCH|VOSTFR|VOST|VF|VFF|VFQ|4K|UHD|HDR|1080P|720P|FHD|HD|HEVC|H265|X265|WEB-DL|BLURAY|DVDRIP|(?:SAISON|SEASON|S)\s*\d+(?:-S?\d+)?)\b""",
        RegexOption.IGNORE_CASE
    )
    private val REGEX_YEAR = Regex("""\b(19\d{2}|20\d{2})\b""")
    private val REGEX_FALLBACK_YEAR = Regex("""\((\d{4})\)""")
    private val REGEX_NON_ALPHANUM = Regex("""[^\p{L}\p{Nd}]""")

    private val gson = Gson()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(6, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .build()

    // Cache d'indexation mémoire du catalogue pour un croisement instantané (0 ms)
    private var lastVodStreamsRef: List<StreamItem>? = null
    private var cachedMoviesByNorm: Map<String, List<StreamItem>> = emptyMap()
    private var cachedMoviesByPrefix6: Map<String, List<StreamItem>> = emptyMap()

    private var lastSeriesListRef: List<StreamItem>? = null
    private var cachedSeriesByNorm: Map<String, List<StreamItem>> = emptyMap()
    private var cachedSeriesByPrefix6: Map<String, List<StreamItem>> = emptyMap()

    suspend fun searchPerson(artistName: String, language: String = "fr-FR"): TmdbPerson? = withContext(Dispatchers.IO) {
        val cleanName = artistName.trim()
        if (cleanName.isBlank()) return@withContext null

        try {
            val encoded = URLEncoder.encode(cleanName, "UTF-8")
            val url = "$BASE_URL/search/person?api_key=$TMDB_API_KEY&query=$encoded&language=$language"
            val request = Request.Builder().url(url).build()

            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string() ?: return@withContext null
                    val searchResult = gson.fromJson(body, TmdbPersonSearchResponse::class.java)
                    val person = searchResult.results?.firstOrNull()
                    if (person != null) return@withContext person
                }
            }

            // Fallback sans filtre de langue si non trouvé
            if (language.isNotBlank()) {
                val urlFallback = "$BASE_URL/search/person?api_key=$TMDB_API_KEY&query=$encoded"
                val reqFb = Request.Builder().url(urlFallback).build()
                httpClient.newCall(reqFb).execute().use { response ->
                    if (response.isSuccessful) {
                        val body = response.body?.string() ?: return@withContext null
                        val searchResult = gson.fromJson(body, TmdbPersonSearchResponse::class.java)
                        return@withContext searchResult.results?.firstOrNull()
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Erreur recherche TMDB person: ${e.message}")
        }
        null
    }

    suspend fun getPersonDetailsAndCredits(personId: Int, language: String = "fr-FR"): TmdbPersonDetails? = withContext(Dispatchers.IO) {
        if (personId <= 0) return@withContext null

        try {
            val url = "$BASE_URL/person/$personId?api_key=$TMDB_API_KEY&language=$language&append_to_response=combined_credits"
            val request = Request.Builder().url(url).build()

            var details: TmdbPersonDetails? = null
            httpClient.newCall(request).execute().use { response ->
                if (response.isSuccessful) {
                    val body = response.body?.string() ?: return@withContext null
                    details = gson.fromJson(body, TmdbPersonDetails::class.java)
                }
            }

            // Si la biographie est vide dans la langue demandée, récupérer la biographie anglaise en secours
            if (details != null && details?.biography.isNullOrBlank() && !language.startsWith("en", ignoreCase = true)) {
                val urlEn = "$BASE_URL/person/$personId?api_key=$TMDB_API_KEY&language=en-US"
                val reqEn = Request.Builder().url(urlEn).build()
                httpClient.newCall(reqEn).execute().use { respEn ->
                    if (respEn.isSuccessful) {
                        val bodyEn = respEn.body?.string() ?: ""
                        val detailsEn = gson.fromJson(bodyEn, TmdbPersonDetails::class.java)
                        if (!detailsEn.biography.isNullOrBlank()) {
                            details = details?.copy(biography = detailsEn.biography)
                        }
                    }
                }
            }

            return@withContext details
        } catch (e: Exception) {
            Log.w(TAG, "Erreur détails TMDB person: ${e.message}")
            null
        }
    }

    fun normalizeTitle(title: String): String {
        if (title.isBlank()) return ""
        var t = title.replace(REGEX_BRACKETS, " ")
        t = t.replace(REGEX_PREFIX, " ")
        t = t.replace(REGEX_TAGS, " ")
        t = t.replace(REGEX_YEAR, " ")
        t = t.replace(REGEX_NON_ALPHANUM, "").lowercase()
        return t.trim()
    }

    fun extractYear(rawYear: String?, fallbackName: String? = null): Int? {
        if (!rawYear.isNullOrBlank()) {
            val m = REGEX_YEAR.find(rawYear)
            if (m != null) return m.groupValues[1].toIntOrNull()
        }
        if (!fallbackName.isNullOrBlank()) {
            val m2 = REGEX_FALLBACK_YEAR.find(fallbackName)
            if (m2 != null) return m2.groupValues[1].toIntOrNull()
        }
        return null
    }

    @Synchronized
    private fun ensureLibraryIndices() {
        val currentVod = if (IptvRepository.vodStreams.isNotEmpty()) IptvRepository.vodStreams else IptvRepository.rawVodStreams
        if (currentVod !== lastVodStreamsRef) {
            val byNorm = mutableMapOf<String, MutableList<StreamItem>>()
            val byPrefix6 = mutableMapOf<String, MutableList<StreamItem>>()
            for (m in currentVod) {
                val norm = normalizeTitle(m.name)
                if (norm.isNotBlank()) {
                    byNorm.getOrPut(norm) { mutableListOf() }.add(m)
                    if (norm.length >= 6) {
                        byPrefix6.getOrPut(norm.substring(0, 6)) { mutableListOf() }.add(m)
                    }
                }
            }
            cachedMoviesByNorm = byNorm
            cachedMoviesByPrefix6 = byPrefix6
            lastVodStreamsRef = currentVod
        }

        val currentSeries = if (IptvRepository.seriesList.isNotEmpty()) IptvRepository.seriesList else IptvRepository.rawSeriesList
        if (currentSeries !== lastSeriesListRef) {
            val byNorm = mutableMapOf<String, MutableList<StreamItem>>()
            val byPrefix6 = mutableMapOf<String, MutableList<StreamItem>>()
            for (s in currentSeries) {
                val norm = normalizeTitle(s.name)
                if (norm.isNotBlank()) {
                    byNorm.getOrPut(norm) { mutableListOf() }.add(s)
                    if (norm.length >= 6) {
                        byPrefix6.getOrPut(norm.substring(0, 6)) { mutableListOf() }.add(s)
                    }
                }
            }
            cachedSeriesByNorm = byNorm
            cachedSeriesByPrefix6 = byPrefix6
            lastSeriesListRef = currentSeries
        }
    }

data class MatchedFilmography(
    val movies: List<StreamItem> = emptyList(),
    val series: List<StreamItem> = emptyList(),
    val directed: List<StreamItem> = emptyList()
) {
    val totalCount: Int get() = movies.size + series.size + directed.size
}

    /**
     * Croise les crédits TMDB d'un artiste avec les films et séries disponibles dans la playlist IPTV.
     * Sépare rigoureusement en 3 catégories :
     * 1. Films (acteur)
     * 2. Séries (acteur)
     * 3. Réalisations (réalisateur)
     * Exécuté en arrière-plan (Dispatchers.Default) en quelques millisecondes sans bloquer l'UI.
     */
    suspend fun matchCreditsWithLibrary(
        credits: TmdbCombinedCredits
    ): MatchedFilmography = withContext(Dispatchers.Default) {
        ensureLibraryIndices()

        val moviesByNorm = cachedMoviesByNorm
        val moviesByPrefix6 = cachedMoviesByPrefix6
        val seriesByNorm = cachedSeriesByNorm
        val seriesByPrefix6 = cachedSeriesByPrefix6

        fun findBest(item: TmdbCreditItem, isMovieTarget: Boolean): StreamItem? {
            val frTitle = item.title ?: item.name ?: ""
            val origTitle = item.originalTitle ?: item.originalName ?: ""
            val date = item.releaseDate ?: item.firstAirDate ?: ""
            val tmdbYear = extractYear(date)

            val normFr = normalizeTitle(frTitle)
            val normOrig = normalizeTitle(origTitle)

            val targetDict = if (isMovieTarget) moviesByNorm else seriesByNorm
            val targetPrefix = if (isMovieTarget) moviesByPrefix6 else seriesByPrefix6

            var candidates = targetDict[normFr] ?: targetDict[normOrig]
            if (candidates.isNullOrEmpty()) {
                if (normFr.length >= 6) candidates = targetPrefix[normFr.substring(0, 6)]
                if (candidates.isNullOrEmpty() && normOrig.length >= 6) candidates = targetPrefix[normOrig.substring(0, 6)]
            }

            if (!candidates.isNullOrEmpty()) {
                val best = if (tmdbYear != null) {
                    val tolerance = if (isMovieTarget) 2 else 5
                    candidates.firstOrNull { c ->
                        val cYear = extractYear(c.year, c.name)
                        cYear == null || Math.abs(cYear - tmdbYear) <= tolerance
                    } ?: candidates.first()
                } else {
                    candidates.first()
                }

                return if (best.streamIcon.isNullOrBlank() && !item.posterPath.isNullOrBlank()) {
                    best.copy(streamIcon = "https://image.tmdb.org/t/p/w500${item.posterPath}")
                } else {
                    best
                }
            }
            return null
        }

        // 1. Acteur (Cast) : Films et Séries
        val matchedMovies = mutableListOf<StreamItem>()
        val seenMovieIds = mutableSetOf<String>()

        val matchedSeries = mutableListOf<StreamItem>()
        val seenSeriesIds = mutableSetOf<String>()

        for (item in credits.cast ?: emptyList()) {
            if (item.mediaType == "movie") {
                val best = findBest(item, isMovieTarget = true)
                if (best != null && seenMovieIds.add(best.id)) {
                    matchedMovies.add(best)
                }
            } else if (item.mediaType == "tv") {
                val best = findBest(item, isMovieTarget = false)
                if (best != null && seenSeriesIds.add(best.id)) {
                    matchedSeries.add(best)
                }
            }
        }

        // 2. Réalisateur / Créateur (Crew) : Réalisations & Créations
        val matchedDirected = mutableListOf<StreamItem>()
        val seenDirectedIds = mutableSetOf<String>()

        val directorCredits = credits.crew?.filter {
            val isMovie = it.mediaType == "movie" || it.mediaType == null
            if (isMovie) {
                it.job.equals("Director", ignoreCase = true) ||
                it.job.equals("Co-Director", ignoreCase = true) ||
                it.department.equals("Directing", ignoreCase = true)
            } else {
                // Pour une série TV : réalisateurs, créateurs, showrunners, auteurs principaux et producteurs exécutifs
                it.job.equals("Director", ignoreCase = true) ||
                it.department.equals("Directing", ignoreCase = true) ||
                it.job.equals("Creator", ignoreCase = true) ||
                it.department.equals("Creator", ignoreCase = true) ||
                it.job.equals("Co-Creator", ignoreCase = true) ||
                it.job.equals("Showrunner", ignoreCase = true) ||
                it.job.equals("Series Director", ignoreCase = true) ||
                it.job.equals("Executive Producer", ignoreCase = true) ||
                it.job.equals("Writer", ignoreCase = true) ||
                it.job.equals("Head Writer", ignoreCase = true) ||
                it.department.equals("Writing", ignoreCase = true)
            }
        } ?: emptyList()

        for (item in directorCredits) {
            val isMovie = item.mediaType == "movie"
            val best = findBest(item, isMovieTarget = isMovie) ?: findBest(item, isMovieTarget = !isMovie)
            if (best != null && seenDirectedIds.add(best.id)) {
                matchedDirected.add(best)
            }
        }

        // Tri par année décroissante
        val sortedMovies = matchedMovies.sortedByDescending { extractYear(it.year, it.name) ?: 0 }
        val sortedSeries = matchedSeries.sortedByDescending { extractYear(it.year, it.name) ?: 0 }
        val sortedDirected = matchedDirected.sortedByDescending { extractYear(it.year, it.name) ?: 0 }

        return@withContext MatchedFilmography(sortedMovies, sortedSeries, sortedDirected)
    }
}
