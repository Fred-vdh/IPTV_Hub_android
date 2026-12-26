package com.iptvhub.tv.data.repository

import com.iptvhub.tv.data.model.EpgProgram
import com.iptvhub.tv.data.model.StreamItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

object EpgRepository {

    private val epgMemoryCache = ConcurrentHashMap<String, List<EpgProgram>>()

    fun clearCache() {
        epgMemoryCache.clear()
    }

    fun getCachedPrograms(streamId: String): List<EpgProgram>? {
        return epgMemoryCache[streamId]
    }

    fun getCurrentProgram(streamId: String): EpgProgram? {
        val list = epgMemoryCache[streamId] ?: return null
        val nowSec = System.currentTimeMillis() / 1000
        return list.firstOrNull { nowSec in it.startTimestamp..it.stopTimestamp }
            ?: list.firstOrNull { it.isCurrent() }
    }

    suspend fun getEpgForChannel(channel: StreamItem, targetDate: Date = Date()): List<EpgProgram> = withContext(Dispatchers.IO) {
        val streamId = channel.id
        val cached = epgMemoryCache[streamId]
        if (!cached.isNullOrEmpty()) {
            return@withContext cached
        }

        val client = IptvRepository.getOrInitClient()
        var programs = emptyList<EpgProgram>()
        try {
            programs = client.getSimpleDataTable(streamId)
        } catch (_: Exception) {}

        if (programs.isEmpty()) {
            try {
                programs = client.getShortEpg(streamId, limit = 15)
            } catch (_: Exception) {}
        }

        if (programs.isNotEmpty()) {
            epgMemoryCache[streamId] = programs
            return@withContext programs
        }

        // Si aucun programme n'est fourni par le serveur, on génère les créneaux de secours pour la journée
        val fallback = generateFallbackPrograms(channel, targetDate)
        epgMemoryCache[streamId] = fallback
        return@withContext fallback
    }

    /**
     * Génère des créneaux horaires réguliers pour une journée si le serveur n'a pas d'EPG
     * afin de ne pas laisser de trou dans la grille.
     */
    fun generateFallbackPrograms(channel: StreamItem, targetDate: Date): List<EpgProgram> {
        val cal = Calendar.getInstance()
        cal.time = targetDate
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)

        val programs = mutableListOf<EpgProgram>()
        val baseTitle = channel.currentEpgTitle.ifBlank { channel.name }
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US)

        for (hour in 0 until 24) {
            val startCal = cal.clone() as Calendar
            startCal.set(Calendar.HOUR_OF_DAY, hour)
            val endCal = cal.clone() as Calendar
            endCal.set(Calendar.HOUR_OF_DAY, hour + 1)

            val startTs = startCal.timeInMillis / 1000
            val stopTs = endCal.timeInMillis / 1000

            programs.add(
                EpgProgram(
                    id = "fb_${channel.id}_$hour",
                    streamId = channel.id,
                    title = baseTitle,
                    description = "",
                    startTime = sdf.format(startCal.time),
                    endTime = sdf.format(endCal.time),
                    startTimestamp = startTs,
                    stopTimestamp = stopTs
                )
            )
        }
        return programs
    }
}
