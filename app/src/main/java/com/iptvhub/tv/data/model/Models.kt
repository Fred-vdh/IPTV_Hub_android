package com.iptvhub.tv.data.model

import com.google.gson.annotations.SerializedName
import java.io.Serializable
import java.util.UUID

data class PlaylistProfile(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "Ma Playlist",
    var serverUrl: String = "",
    var username: String = "",
    var password: String = "",
    var expDate: String? = null,
    var isDefault: Boolean = false,
    var playlistType: String = "xtream",
    var accountStatus: String? = "Active",
    var maxConnections: String? = "1",
    var activeCons: String? = "0",
    var liveCount: Int = 0,
    var movieCount: Int = 0,
    var seriesCount: Int = 0
) : Serializable

data class CustomChannelListItem(
    val channelId: String = "",
    val channelName: String = "",
    val streamUrl: String = "",
    val streamType: String = "live",
    val logoUrl: String = "",
    val groupTitle: String = "",
    val orderIndex: Int = 0,
    val addedAt: String = ""
) : Serializable

data class CustomChannelList(
    val id: String = UUID.randomUUID().toString(),
    var name: String = "",
    var playlistProfileId: String = "",
    var playlistName: String = "",
    var createdAt: String = "",
    var sortOrder: Int = 0,
    val items: MutableList<CustomChannelListItem> = mutableListOf()
) : Serializable {
    fun containsChannel(streamId: String, channelName: String): Boolean {
        return items.any {
            (streamId.isNotBlank() && it.channelId == streamId) ||
            (channelName.isNotBlank() && it.channelName.equals(channelName, ignoreCase = true))
        }
    }
}

data class XtreamAuthResponse(
    @SerializedName("user_info") val userInfo: UserInfo?,
    @SerializedName("server_info") val serverInfo: ServerInfo?
) : Serializable

data class UserInfo(
    @SerializedName("username") val username: String? = "",
    @SerializedName("status") val status: String? = "",
    @SerializedName("exp_date") val expDate: String? = null,
    @SerializedName("is_trial") val isTrial: String? = "0",
    @SerializedName("active_cons") val activeCons: String? = "0",
    @SerializedName("max_connections") val maxConnections: String? = "1",
    @SerializedName("auth") val auth: Int? = 0,
    @SerializedName("message") val message: String? = ""
) : Serializable

data class ServerInfo(
    @SerializedName("url") val url: String? = "",
    @SerializedName("port") val port: String? = "",
    @SerializedName("server_protocol") val serverProtocol: String? = "http",
    @SerializedName("time_now") val timeNow: String? = ""
) : Serializable

data class Category(
    @SerializedName("category_id") val id: String = "",
    @SerializedName("category_name") val name: String = "",
    val type: String = "live", // "live", "vod", "series"
    var count: Int = 0,
    var isCustomList: Boolean = false,
    var customListId: String? = null
) : Serializable

data class StreamItem(
    val id: String = "",
    val num: Int = 0,
    val name: String = "",
    val streamType: String = "live", // "live", "movie", "series"
    var streamIcon: String? = null,
    val categoryId: String = "",
    val streamUrl: String = "",
    val rating: String = "",
    val year: String = "",
    val containerExtension: String = "mp4",
    var isFavorite: Boolean = false,
    var currentEpgTitle: String = "",
    val tvArchive: Int = 0,
    val tvArchiveDuration: Int = 0
) : Serializable

data class VodDetailResponse(
    @SerializedName("info") val info: VodInfo?,
    @SerializedName("movie_data") val movieData: VodMovieData?
) : Serializable

data class VodInfo(
    @SerializedName("name") val name: String? = "",
    @SerializedName("plot") val plot: String? = "",
    @SerializedName("cast") val cast: String? = "",
    @SerializedName("director") val director: String? = "",
    @SerializedName("genre") val genre: String? = "",
    @SerializedName("release_date") val releaseDate: String? = "",
    @SerializedName("rating") val rating: String? = "",
    @SerializedName("duration_secs") val durationSecs: Long? = 0,
    @SerializedName("duration") val duration: String? = "",
    @SerializedName("movie_image") val movieImage: String? = "",
    @SerializedName("backdrop_path") val backdropPath: Any? = null,
    @SerializedName("youtube_trailer") val youtubeTrailer: String? = ""
) : Serializable

data class VodMovieData(
    @SerializedName("stream_id") val streamId: Any? = null,
    @SerializedName("name") val name: String? = "",
    @SerializedName("container_extension") val containerExtension: String? = "mp4"
) : Serializable

data class SeriesDetailResponse(
    @SerializedName("seasons") val seasons: List<SeriesSeasonInfo>? = emptyList(),
    @SerializedName("info") val info: SeriesGeneralInfo?,
    @SerializedName("episodes") val episodes: Map<String, List<SeriesEpisodeItem>>? = emptyMap()
) : Serializable

data class SeriesSeasonInfo(
    @SerializedName("season_number") val seasonNumber: Int = 1,
    @SerializedName("name") val name: String = "Saison 1",
    @SerializedName("episode_count") val episodeCount: Int = 0
) : Serializable

data class SeriesGeneralInfo(
    @SerializedName("name") val name: String? = "",
    @SerializedName("cover") val cover: String? = "",
    @SerializedName("plot") val plot: String? = "",
    @SerializedName("cast") val cast: String? = "",
    @SerializedName("director") val director: String? = "",
    @SerializedName("genre") val genre: String? = "",
    @SerializedName("releaseDate") val releaseDate: String? = "",
    @SerializedName("rating") val rating: String? = "",
    @SerializedName("backdrop_path") val backdropPath: Any? = null,
    @SerializedName("youtube_trailer") val youtubeTrailer: String? = "",
    @SerializedName("episode_run_time") val episodeRunTime: String? = ""
) : Serializable

data class SeriesEpisodeItem(
    @SerializedName("id") val id: String = "",
    @SerializedName("episode_num") val episodeNum: Int = 1,
    @SerializedName("title") val title: String = "",
    @SerializedName("container_extension") val containerExtension: String = "mp4",
    @SerializedName("info") val info: EpisodeInfo?
) : Serializable

data class EpisodeInfo(
    @SerializedName("plot") val plot: String? = "",
    @SerializedName("duration") val duration: String? = "",
    @SerializedName("movie_image") val movieImage: String? = ""
) : Serializable
