package com.iptvhub.tv.data.model

import android.content.Context
import com.iptvhub.tv.R
import java.io.Serializable
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class EpgProgram(
    val id: String = "",
    val streamId: String = "",
    val title: String = "",
    val description: String = "",
    val startTime: String = "",
    val endTime: String = "",
    val startTimestamp: Long = 0L, // Epoch en secondes
    val stopTimestamp: Long = 0L,  // Epoch en secondes
    val category: String = "",
    val iconUrl: String? = null,
    val hasArchive: Boolean = false
) : Serializable {

    fun timeshiftStartFormatted(): String {
        val clean = startTime.trim()
        if (clean.length >= 16 && clean.contains(" ")) {
            val parts = clean.split(" ")
            val datePart = parts[0]
            val timeParts = parts[1].split(":")
            if (timeParts.size >= 2) {
                return "$datePart:${timeParts[0]}-${timeParts[1]}"
            }
        }
        return try {
            val sdf = SimpleDateFormat("yyyy-MM-dd:HH-mm", Locale.US)
            if (startTimestamp > 0) {
                sdf.format(Date(startTimestamp * 1000))
            } else {
                clean.replace(" ", ":").replace("/", "-")
            }
        } catch (_: Exception) {
            clean.replace(" ", ":").replace("/", "-")
        }
    }

    fun isCurrent(): Boolean {
        val nowSec = System.currentTimeMillis() / 1000
        return nowSec in startTimestamp..stopTimestamp
    }

    fun durationMinutes(): Int {
        if (stopTimestamp > startTimestamp) {
            val diff = (stopTimestamp - startTimestamp) / 60
            if (diff > 0) return diff.toInt()
        }
        try {
            val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)
            val d1 = sdf.parse(startTime)
            val d2 = sdf.parse(endTime)
            if (d1 != null && d2 != null) {
                val diff = (d2.time - d1.time) / 60000
                if (diff > 0) return diff.toInt()
            }
        } catch (_: Exception) {}
        return 60
    }

    fun progressPercentage(): Int {
        val nowSec = System.currentTimeMillis() / 1000
        if (nowSec <= startTimestamp) return 0
        if (nowSec >= stopTimestamp) return 100
        val total = stopTimestamp - startTimestamp
        if (total <= 0) return 0
        val elapsed = nowSec - startTimestamp
        return ((elapsed.toFloat() / total) * 100).toInt().coerceIn(0, 100)
    }

    fun formattedTimeRange(): String {
        return try {
            val sdf = SimpleDateFormat("HH:mm", Locale.getDefault())
            val stStr = if (startTimestamp > 0) sdf.format(Date(startTimestamp * 1000)) else startTime.takeLast(5)
            val etStr = if (stopTimestamp > 0) sdf.format(Date(stopTimestamp * 1000)) else endTime.takeLast(5)
            "$stStr - $etStr"
        } catch (e: Exception) {
            ""
        }
    }

    fun formattedDuration(context: Context): String {
        val durMins = durationMinutes()
        val durStr = if (durMins >= 60) {
            val h = durMins / 60
            val m = durMins % 60
            if (m > 0) "${h}h${String.format(Locale.getDefault(), "%02d", m)}" else "${h}h"
        } else {
            "$durMins min"
        }
        return context.getString(R.string.epg_duration_format, durStr)
    }
}
