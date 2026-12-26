package com.iptvhub.tv.data.model

import java.io.Serializable
import java.util.Locale

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    ERROR
}

data class DownloadItem(
    val id: String,                         // ex: "movie_123" ou "series_456_s1_e789"
    val streamId: String,                   // Xtream stream_id / episode_id
    val title: String,                      // Titre du film ou de la série
    val subTitle: String = "",              // "S01E02 : Titre épisode" ou vide si film
    val posterUrl: String? = null,          // Affiche / vignette
    val streamUrl: String,                  // URL distante
    var localFilePath: String = "",         // Emplacement physique local du fichier final
    val streamType: String = "movie",       // "movie" ou "series"
    val seasonNumber: Int = 0,
    val episodeNumber: Int = 0,
    val containerExtension: String = "mp4",
    var status: DownloadStatus = DownloadStatus.QUEUED,
    var totalBytes: Long = 0L,
    var downloadedBytes: Long = 0L,
    var progressPercent: Int = 0,
    var speedBytesPerSec: Long = 0L,
    val addedDate: Long = System.currentTimeMillis(),
    var errorMessage: String? = null
) : Serializable {

    fun getFormattedSize(): String {
        val bytes = if (totalBytes > 0) totalBytes else downloadedBytes
        if (bytes <= 0) return "-- Mo"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024) {
            String.format(Locale.US, "%.2f Go", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f Mo", mb)
        }
    }

    fun getFormattedProgress(): String {
        if (streamType == "live") {
            val curMb = downloadedBytes / (1024.0 * 1024.0)
            return if (progressPercent > 0) {
                String.format(Locale.US, "%.1f Mo (%d%%)", curMb, progressPercent)
            } else {
                String.format(Locale.US, "%.1f Mo", curMb)
            }
        }
        if (totalBytes > 0) {
            val curMb = downloadedBytes / (1024.0 * 1024.0)
            val totMb = totalBytes / (1024.0 * 1024.0)
            return if (totMb >= 1024) {
                String.format(Locale.US, "%.2f / %.2f Go (%d%%)", curMb / 1024.0, totMb / 1024.0, progressPercent)
            } else {
                String.format(Locale.US, "%.1f / %.1f Mo (%d%%)", curMb, totMb, progressPercent)
            }
        }
        val curMb = downloadedBytes / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f Mo", curMb)
    }

    fun getFormattedSpeed(): String {
        if (speedBytesPerSec <= 0) return ""
        val kb = speedBytesPerSec / 1024.0
        val mb = kb / 1024.0
        return if (mb >= 1.0) {
            String.format(Locale.US, "%.1f Mo/s", mb)
        } else {
            String.format(Locale.US, "%d Ko/s", kb.toInt())
        }
    }
}
