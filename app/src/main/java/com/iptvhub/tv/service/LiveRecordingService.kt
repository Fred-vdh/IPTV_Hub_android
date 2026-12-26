package com.iptvhub.tv.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.DownloadItem
import com.iptvhub.tv.data.model.DownloadStatus
import com.iptvhub.tv.data.model.RecordingStatus
import com.iptvhub.tv.data.model.ScheduledRecording
import com.iptvhub.tv.data.repository.DownloadManager
import com.iptvhub.tv.data.repository.IptvRepository
import com.iptvhub.tv.data.api.AntiCensorshipDns
import com.iptvhub.tv.data.repository.PreferencesManager
import com.iptvhub.tv.data.repository.StreamConnectionManager
import com.iptvhub.tv.ui.main.MainActivity
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

class LiveRecordingService : Service() {

    companion object {
        const val CHANNEL_ID = "pvr_live_recordings"
        const val ACTION_START_RECORDING = "com.iptvhub.tv.action.START_RECORDING"
        const val ACTION_STOP_RECORDING = "com.iptvhub.tv.action.STOP_RECORDING"
        const val EXTRA_RECORDING_DATA = "extra_recording_data"
        const val EXTRA_RECORDING_ID = "extra_recording_id"

        fun startRecording(context: Context, recording: ScheduledRecording) {
            val intent = Intent(context, LiveRecordingService::class.java).apply {
                action = ACTION_START_RECORDING
                putExtra(EXTRA_RECORDING_DATA, recording)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stopRecording(context: Context, recordingId: String) {
            val intent = Intent(context, LiveRecordingService::class.java).apply {
                action = ACTION_STOP_RECORDING
                putExtra(EXTRA_RECORDING_ID, recordingId)
            }
            context.startService(intent)
        }
    }

    private val serviceScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeRecordings = ConcurrentHashMap<String, ScheduledRecording>()

    private val httpClient = OkHttpClient.Builder()
        .dns(AntiCensorshipDns)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.SECONDS) // Pas de timeout de lecture pour un flux live continu
        .build()

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY

        when (action) {
            ACTION_START_RECORDING -> {
                val recording = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getSerializableExtra(EXTRA_RECORDING_DATA, ScheduledRecording::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getSerializableExtra(EXTRA_RECORDING_DATA) as? ScheduledRecording
                }

                if (recording != null) {
                    startLiveRecordingJob(recording)
                }
            }
            ACTION_STOP_RECORDING -> {
                val recId = intent.getStringExtra(EXTRA_RECORDING_ID)
                if (!recId.isNullOrBlank()) {
                    stopLiveRecordingJob(recId)
                }
            }
        }

        return START_STICKY
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Enregistrements Live TV",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Progression et alertes des enregistrements en direct (PVR)"
            }
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(recording: ScheduledRecording): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            recording.id.hashCode(),
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle("● REC • ${recording.programTitle}")
            .setContentText("${recording.channelName} • Enregistrement en direct en cours...")
            .setContentIntent(pendingIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun startLiveRecordingJob(recording: ScheduledRecording) {
        if (activeJobs.containsKey(recording.id)) return

        // Démarrer en Foreground dès le premier enregistrement
        startForeground(recording.id.hashCode(), buildNotification(recording))

        activeRecordings[recording.id] = recording
        StreamConnectionManager.registerActiveRecording(recording)

        recording.status = RecordingStatus.RECORDING
        PreferencesManager.updateScheduledRecording(recording)

        val job = serviceScope.launch {
            recordStream(recording)
        }
        activeJobs[recording.id] = job
    }

    private fun stopLiveRecordingJob(recordingId: String) {
        activeJobs[recordingId]?.cancel()
        activeJobs.remove(recordingId)
        val rec = activeRecordings.remove(recordingId)
        if (rec != null) {
            StreamConnectionManager.unregisterActiveRecording(rec.id)
        }
        if (activeJobs.isEmpty()) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    private suspend fun recordStream(recording: ScheduledRecording) = withContext(Dispatchers.IO) {
        val marginBefore = PreferencesManager.getRecordingStartMarginMinutes()
        val marginAfter = PreferencesManager.getRecordingEndMarginMinutes()
        val actualStartSec = recording.startTimestamp - (marginBefore * 60L)
        val actualStopSec = recording.stopTimestamp + (marginAfter * 60L)
        val totalDurationSec = (actualStopSec - actualStartSec).coerceAtLeast(1L)

        // Dossier Enregistrements dédié
        val baseDir = DownloadManager.getDownloadDirectory()
        val recordDir = File(baseDir, "Enregistrements").apply { if (!exists()) mkdirs() }

        val sdf = SimpleDateFormat("yyyy-MM-dd_HH'h'mm", Locale.getDefault())
        val datePrefix = sdf.format(Date(recording.startTimestamp * 1000))
        val safeChannel = sanitizeFilename(recording.channelName)
        val safeTitle = sanitizeFilename(recording.programTitle)
        val targetFile = File(recordDir, "${datePrefix}_${safeChannel}_${safeTitle}.ts")
        val partFile = File(recordDir, "${targetFile.name}.part")

        recording.localFilePath = targetFile.absolutePath

        // Résolution de l'URL de streaming Xtream
        var liveUrl = recording.streamUrl
        if (liveUrl.isBlank()) {
            val streamId = recording.streamId.ifBlank { recording.channelId }
            liveUrl = IptvRepository.getLiveStreamUrl(streamId)
        }

        val initialNowSec = System.currentTimeMillis() / 1000
        val initialElapsedSec = (initialNowSec - actualStartSec).coerceAtLeast(0L)
        val initialProgress = ((initialElapsedSec.toFloat() / totalDurationSec.toFloat()) * 100f).toInt().coerceIn(0, 99)

        // 1. Déclarer immédiatement l'enregistrement dans DownloadManager pour visibilité en temps réel
        val liveDlItem = DownloadItem(
            id = recording.id,
            streamId = recording.streamId.ifBlank { recording.channelId },
            title = recording.programTitle,
            subTitle = "${recording.channelName} • ${recording.getFormattedDate()}",
            posterUrl = recording.channelLogoUrl,
            streamUrl = liveUrl,
            localFilePath = targetFile.absolutePath,
            streamType = "live",
            containerExtension = "ts",
            status = DownloadStatus.DOWNLOADING,
            totalBytes = 0L,
            downloadedBytes = if (partFile.exists()) partFile.length() else 0L,
            progressPercent = initialProgress
        )
        DownloadManager.registerActiveLiveRecording(liveDlItem)

        var isSuccess = false
        var outputStream: FileOutputStream? = null
        var inputStream: InputStream? = null
        var bytesWritten = if (partFile.exists()) partFile.length() else 0L

        try {
            outputStream = FileOutputStream(partFile, true)

            while (isActive) {
                val nowSec = System.currentTimeMillis() / 1000
                if (nowSec >= actualStopSec) {
                    isSuccess = true
                    break
                }

                try {
                    val request = Request.Builder()
                        .url(liveUrl)
                        .addHeader("User-Agent", "IPTVSmartersPlayer")
                        .build()

                    val response = httpClient.newCall(request).execute()
                    if (!response.isSuccessful) {
                        throw Exception("Erreur HTTP ${response.code}")
                    }

                    val body = response.body ?: throw Exception("Flux vide")
                    inputStream = body.byteStream()

                    val buffer = ByteArray(64 * 1024)
                    var lastUpdateMillis = System.currentTimeMillis()
                    var lastBytesWritten = bytesWritten

                    while (isActive) {
                        val currentSec = System.currentTimeMillis() / 1000
                        if (currentSec >= actualStopSec) {
                            isSuccess = true
                            break
                        }

                        val read = inputStream.read(buffer)
                        if (read == -1) {
                            // Fin temporaire ou rupture du flux live -> tentative de reconnexion
                            delay(2000L)
                            break
                        }

                        outputStream.write(buffer, 0, read)
                        bytesWritten += read

                        val nowMillis = System.currentTimeMillis()
                        if (nowMillis - lastUpdateMillis >= 1000L) {
                            val intervalSec = ((nowMillis - lastUpdateMillis) / 1000.0).coerceAtLeast(0.2)
                            val speedBytes = ((bytesWritten - lastBytesWritten) / intervalSec).toLong().coerceAtLeast(0L)
                            lastUpdateMillis = nowMillis
                            lastBytesWritten = bytesWritten

                            val elapsedSec = (currentSec - actualStartSec).coerceAtLeast(0L)
                            val progressPercent = ((elapsedSec.toFloat() / totalDurationSec.toFloat()) * 100f).toInt().coerceIn(0, 99)

                            recording.fileSizeBytes = bytesWritten
                            PreferencesManager.updateScheduledRecording(recording)
                            DownloadManager.updateLiveRecordingProgress(
                                id = recording.id,
                                bytesWritten = bytesWritten,
                                progressPercent = progressPercent,
                                speedBytesPerSec = speedBytes
                            )
                        }
                    }

                    if (isSuccess) break

                } catch (e: Exception) {
                    if (!isActive) break
                    val currentSec = System.currentTimeMillis() / 1000
                    if (currentSec >= actualStopSec) {
                        isSuccess = bytesWritten > 1024 * 1024
                        break
                    }
                    delay(3000L) // Délai avant reconnexion
                } finally {
                    try { inputStream?.close() } catch (_: Exception) {}
                }
            }

        } finally {
            try { outputStream?.flush() } catch (_: Exception) {}
            try { outputStream?.close() } catch (_: Exception) {}

            if (partFile.exists() && bytesWritten > 0L) {
                if (partFile.renameTo(targetFile)) {
                    recording.localFilePath = targetFile.absolutePath
                } else {
                    recording.localFilePath = partFile.absolutePath
                }
            }

            val finalFile = File(recording.localFilePath ?: targetFile.absolutePath)
            val finalSize = if (finalFile.exists()) finalFile.length() else bytesWritten
            recording.fileSizeBytes = finalSize

            val isEffectiveSuccess = finalSize > 0L && (isSuccess || finalSize > 500 * 1024 || !isActive)
            recording.status = if (isEffectiveSuccess) {
                RecordingStatus.COMPLETED
            } else {
                RecordingStatus.ERROR
            }
            PreferencesManager.updateScheduledRecording(recording)

            // Si complété avec succès, intégrer directement dans DownloadManager pour consultation et lecture
            if (recording.status == RecordingStatus.COMPLETED) {
                val dlItem = DownloadItem(
                    id = recording.id,
                    streamId = recording.streamId.ifBlank { recording.channelId },
                    title = recording.programTitle,
                    subTitle = "${recording.channelName} • ${recording.getFormattedDate()}",
                    posterUrl = recording.channelLogoUrl,
                    streamUrl = liveUrl,
                    localFilePath = recording.localFilePath ?: targetFile.absolutePath,
                    streamType = "live",
                    containerExtension = "ts",
                    status = DownloadStatus.COMPLETED,
                    totalBytes = finalSize,
                    downloadedBytes = finalSize,
                    progressPercent = 100
                )
                DownloadManager.registerCompletedLiveRecording(dlItem)
            } else {
                DownloadManager.cancelDownload(recording.id)
            }

            StreamConnectionManager.unregisterActiveRecording(recording.id)
            activeRecordings.remove(recording.id)
            activeJobs.remove(recording.id)

            if (activeJobs.isEmpty()) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun sanitizeFilename(input: String): String {
        return input.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
