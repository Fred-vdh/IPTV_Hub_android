package com.iptvhub.tv.data.model

import java.io.Serializable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class RecordingStatus {
    SCHEDULED,
    RECORDING,
    COMPLETED,
    CANCELLED,
    ERROR
}

data class ScheduledRecording(
    val id: String,                         // ex: "rec_123_1728394800"
    val channelId: String,
    val channelName: String,
    val channelLogoUrl: String? = null,
    val streamId: String = "",
    var streamUrl: String = "",
    val programTitle: String,
    val programDescription: String? = null,
    val startTimestamp: Long,               // Secondes UTC
    val stopTimestamp: Long,                // Secondes UTC
    var status: RecordingStatus = RecordingStatus.SCHEDULED,
    var localFilePath: String = "",
    val createdDate: Long = System.currentTimeMillis(),
    var fileSizeBytes: Long = 0L,
    var errorMessage: String? = null
) : Serializable {

    fun getDurationMinutes(): Long {
        val diff = stopTimestamp - startTimestamp
        return if (diff > 0) diff / 60 else 0
    }

    fun getFormattedSchedule(): String {
        val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
        val startStr = sdf.format(Date(startTimestamp * 1000))
        val stopStr = sdf.format(Date(stopTimestamp * 1000))
        return "$startStr - $stopStr (${getDurationMinutes()} min)"
    }

    fun getFormattedDate(): String {
        val sdf = SimpleDateFormat("EEEE d MMMM", Locale.FRENCH)
        return sdf.format(Date(startTimestamp * 1000)).replaceFirstChar { it.uppercase() }
    }

    fun overlapsWith(otherStartSec: Long, otherStopSec: Long): Boolean {
        return this.startTimestamp < otherStopSec && this.stopTimestamp > otherStartSec
    }
}
