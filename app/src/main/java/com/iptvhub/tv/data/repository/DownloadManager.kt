package com.iptvhub.tv.data.repository

import android.content.Context
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.os.StatFs
import androidx.core.content.ContextCompat
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.iptvhub.tv.data.api.AntiCensorshipDns
import com.iptvhub.tv.data.model.DownloadItem
import com.iptvhub.tv.data.model.DownloadStatus
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

object DownloadManager {

    private lateinit var appContext: Context
    private val gson = Gson()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val downloadsList = mutableListOf<DownloadItem>()
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val listeners = mutableListOf<DownloadListener>()

    private val downloadScope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private val httpClient = OkHttpClient.Builder()
        .dns(AntiCensorshipDns)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    interface DownloadListener {
        fun onDownloadProgress(item: DownloadItem)
        fun onDownloadStatusChanged(item: DownloadItem)
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        loadSavedDownloads()
    }

    fun getAltPath(path: String): String {
        return if (path.contains("/IPTV_Hub/")) {
            path.replace("/IPTV_Hub/", "/IPTV Hub/")
        } else {
            path.replace("/IPTV Hub/", "/IPTV_Hub/")
        }
    }

    @Synchronized
    private fun loadSavedDownloads() {
        val json = PreferencesManager.getSavedDownloadsJson()
        downloadsList.clear()
        if (!json.isNullOrBlank()) {
            try {
                val type = object : TypeToken<List<DownloadItem>>() {}.type
                val saved: List<DownloadItem> = gson.fromJson(json, type) ?: emptyList()
                for (item in saved) {
                    val finalFile = File(item.localFilePath)
                    val altFinalFile = File(getAltPath(item.localFilePath))
                    val partFile = File("${item.localFilePath}.part")
                    val altPartFile = File("${getAltPath(item.localFilePath)}.part")

                    // Si le chemin physique est dans l'ancien dossier IPTV_Hub mais existe dans IPTV Hub, on met à jour le chemin
                    if (!finalFile.exists() && altFinalFile.exists()) {
                        item.localFilePath = altFinalFile.absolutePath
                    }

                    val effectivePart = if (partFile.exists()) partFile else if (altPartFile.exists()) altPartFile else null
                    val effectiveFinal = if (finalFile.exists()) finalFile else if (altFinalFile.exists()) altFinalFile else null

                    // Cas spécial : Enregistrements en direct (Live TV)
                    if (item.streamType == "live") {
                        if (effectiveFinal != null && effectiveFinal.length() > 0L) {
                            item.localFilePath = effectiveFinal.absolutePath
                            item.status = DownloadStatus.COMPLETED
                            item.downloadedBytes = effectiveFinal.length()
                            item.totalBytes = effectiveFinal.length()
                            item.progressPercent = 100
                            item.errorMessage = null
                            downloadsList.add(item)
                            continue
                        } else if (effectivePart != null && effectivePart.length() > 500 * 1024L) {
                            // Fichier partiel significatif présent sur le disque : le finaliser en .ts lisible !
                            val renamedTarget = File(effectivePart.parentFile, effectivePart.name.removeSuffix(".part"))
                            if (effectivePart.renameTo(renamedTarget)) {
                                item.localFilePath = renamedTarget.absolutePath
                            } else {
                                item.localFilePath = effectivePart.absolutePath
                            }
                            item.status = DownloadStatus.COMPLETED
                            val finalSize = File(item.localFilePath).length()
                            item.downloadedBytes = finalSize
                            item.totalBytes = finalSize
                            item.progressPercent = 100
                            item.errorMessage = null
                            downloadsList.add(item)
                            continue
                        } else {
                            // Pas de fichier significatif sur le disque :
                            // Est-ce un enregistrement programmé pour plus tard ?
                            val scheduledRec = PreferencesManager.getScheduledRecordings().find { it.id == item.id }
                            val nowSec = System.currentTimeMillis() / 1000
                            if (scheduledRec != null && scheduledRec.stopTimestamp > nowSec) {
                                item.status = DownloadStatus.QUEUED
                                item.errorMessage = "En attente de démarrage"
                                item.downloadedBytes = 0L
                                downloadsList.add(item)
                                continue
                            } else {
                                // Programme passé et aucun fichier -> ne pas restaurer un fantôme
                                continue
                            }
                        }
                    }

                    // 1. Si le téléchargement était marqué terminé
                    if (item.status == DownloadStatus.COMPLETED) {
                        val currentFinal = File(item.localFilePath)
                        if (!currentFinal.exists() || currentFinal.length() == 0L) {
                            // Le fichier a été supprimé par l'utilisateur du disque : ne pas le restaurer !
                            continue
                        }
                    }

                    // 2. Si le téléchargement était en erreur
                    if (item.status == DownloadStatus.ERROR) {
                        val hasPart = partFile.exists() && partFile.length() > 0L
                        val hasAltPart = altPartFile.exists() && altPartFile.length() > 0L
                        val hasFinal = finalFile.exists() && finalFile.length() > 0L
                        val hasAltFinal = altFinalFile.exists() && altFinalFile.length() > 0L

                        if (!hasPart && !hasAltPart && !hasFinal && !hasAltFinal) {
                            // Fichier temporaire introuvable ou supprimé : ne pas restaurer un fantôme
                            continue
                        }
                    }

                    // Si l'application a été fermée en cours de téléchargement VOD, on repasse en PAUSED
                    if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.QUEUED) {
                        item.status = DownloadStatus.PAUSED
                        item.errorMessage = "En pause"
                    }

                    downloadsList.add(item)
                }
            } catch (_: Exception) {}
        }
        persistDownloads()
    }

    @Synchronized
    private fun persistDownloads() {
        try {
            val json = gson.toJson(downloadsList)
            PreferencesManager.saveDownloadsJson(json)
        } catch (_: Exception) {}
    }

    fun addListener(listener: DownloadListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: DownloadListener) {
        listeners.remove(listener)
    }

    private fun notifyProgress(item: DownloadItem) {
        mainHandler.post {
            for (l in listeners) {
                l.onDownloadProgress(item)
            }
        }
    }

    private fun notifyStatus(item: DownloadItem) {
        persistDownloads()
        mainHandler.post {
            for (l in listeners) {
                l.onDownloadStatusChanged(item)
            }
        }
    }

    // Répertoire de destination selon le paramètre choisi
    fun getDownloadDirectory(): File {
        val locType = PreferencesManager.getDownloadLocation()
        val baseDir = when (locType) {
            PreferencesManager.DOWNLOAD_LOC_INTERNAL -> {
                appContext.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: appContext.filesDir
            }
            PreferencesManager.DOWNLOAD_LOC_EXTENDED -> {
                val externalDirs = ContextCompat.getExternalFilesDirs(appContext, Environment.DIRECTORY_DOWNLOADS)
                if (externalDirs.size > 1 && externalDirs[1] != null) {
                    externalDirs[1]!!
                } else {
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
                }
            }
            else -> { // DEFAULT : Dossier Téléchargements standard d'Android
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            }
        }
        val iptvHubDir = File(baseDir, "IPTV Hub")
        if (!iptvHubDir.exists()) {
            iptvHubDir.mkdirs()
        }
        return iptvHubDir
    }

    private fun sanitizeFilename(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim()
    }

    @Synchronized
    fun getAllDownloads(): List<DownloadItem> = downloadsList.toList()

    @Synchronized
    fun getOngoingDownloads(): List<DownloadItem> = downloadsList.filter {
        it.status == DownloadStatus.DOWNLOADING ||
        it.status == DownloadStatus.QUEUED ||
        it.status == DownloadStatus.PAUSED ||
        it.status == DownloadStatus.ERROR
    }

    @Synchronized
    fun getCompletedDownloads(): List<DownloadItem> = downloadsList.filter {
        it.status == DownloadStatus.COMPLETED
    }

    @Synchronized
    fun getDownload(id: String): DownloadItem? = downloadsList.find { it.id == id }

    @Synchronized
    fun getDownloadByStreamId(streamId: String): DownloadItem? = downloadsList.find { it.streamId == streamId }

    fun isDownloaded(streamId: String): Boolean {
        val item = getDownloadByStreamId(streamId) ?: return false
        return item.status == DownloadStatus.COMPLETED && File(item.localFilePath).exists()
    }

    fun isDownloading(streamId: String): Boolean {
        val item = getDownloadByStreamId(streamId) ?: return false
        return item.status == DownloadStatus.DOWNLOADING ||
               item.status == DownloadStatus.QUEUED ||
               item.status == DownloadStatus.PAUSED ||
               item.status == DownloadStatus.ERROR
    }

    @Synchronized
    fun enqueueDownload(item: DownloadItem) {
        val existingIndex = downloadsList.indexOfFirst { it.id == item.id }
        if (existingIndex >= 0) {
            val existing = downloadsList[existingIndex]
            if (existing.status == DownloadStatus.COMPLETED && File(existing.localFilePath).exists()) {
                return
            }
            downloadsList[existingIndex] = item
        } else {
            downloadsList.add(item)
        }

        val dir = getDownloadDirectory()
        val safeBaseName = sanitizeFilename(
            if (item.subTitle.isNotBlank()) "${item.title}_${item.subTitle}" else item.title
        )
        val ext = if (item.containerExtension.isNotBlank()) item.containerExtension else "mp4"
        val finalFile = File(dir, "${safeBaseName}_${item.streamId}.$ext")
        item.localFilePath = finalFile.absolutePath

        item.status = DownloadStatus.QUEUED
        item.errorMessage = null
        notifyStatus(item)

        processQueue()
    }

    /**
     * Enregistre un enregistrement Live TV dès son démarrage pour qu'il apparaisse dans les téléchargements en cours
     */
    @Synchronized
    fun registerActiveLiveRecording(item: DownloadItem) {
        val existingIndex = downloadsList.indexOfFirst { it.id == item.id }
        if (existingIndex >= 0) {
            downloadsList[existingIndex] = item
        } else {
            downloadsList.add(0, item)
        }
        persistDownloads()
        notifyStatus(item)
    }

    /**
     * Met à jour la progression d'un enregistrement Live TV en cours (octets écrits, pourcentage temporel et vitesse)
     */
    @Synchronized
    fun updateLiveRecordingProgress(id: String, bytesWritten: Long, progressPercent: Int = 0, speedBytesPerSec: Long = 0L) {
        val item = downloadsList.find { it.id == id } ?: return
        item.downloadedBytes = bytesWritten
        item.progressPercent = progressPercent
        item.speedBytesPerSec = speedBytesPerSec
        notifyProgress(item)
    }

    /**
     * Enregistre un enregistrement Live TV terminé directement dans les téléchargements disponibles
     */
    @Synchronized
    fun registerCompletedLiveRecording(item: DownloadItem) {
        val existingIndex = downloadsList.indexOfFirst { it.id == item.id }
        if (existingIndex >= 0) {
            downloadsList[existingIndex] = item
        } else {
            downloadsList.add(0, item)
        }
        persistDownloads()
        notifyStatus(item)
    }

    @Synchronized
    fun processQueue() {
        // Règle IPTV : Un seul flux de téléchargement à la fois pour ne pas saturer ou couper la connexion
        val isAnyDownloading = downloadsList.any { it.status == DownloadStatus.DOWNLOADING && activeJobs.containsKey(it.id) }
        if (isAnyDownloading) {
            return
        }

        // Sélectionner le prochain élément en attente (QUEUED), par ordre d'ajout (FIFO)
        val nextItem = downloadsList
            .filter { it.status == DownloadStatus.QUEUED }
            .minByOrNull { it.addedDate }

        if (nextItem != null) {
            startDownloadJob(nextItem)
        }
    }

    private val pausedForPlaybackIds = mutableListOf<String>()

    fun pauseAllForPlayback() {
        if (!PreferencesManager.isPauseDownloadsOnPlayback()) return
        synchronized(this) {
            pausedForPlaybackIds.clear()
            for (item in downloadsList.sortedBy { it.addedDate }) {
                // IMPORTANT : Ne jamais mettre en pause un enregistrement en direct !
                if (item.streamType == "live") continue

                if (item.status == DownloadStatus.DOWNLOADING || item.status == DownloadStatus.QUEUED) {
                    pausedForPlaybackIds.add(item.id)
                    activeJobs[item.id]?.cancel()
                    activeJobs.remove(item.id)
                    item.status = DownloadStatus.PAUSED
                    item.errorMessage = "En pause (Visionnage en cours)"
                    item.speedBytesPerSec = 0L
                    notifyStatus(item)
                }
            }
        }
    }

    fun resumeAllAfterPlayback() {
        synchronized(this) {
            if (pausedForPlaybackIds.isEmpty()) return
            for (id in pausedForPlaybackIds) {
                val item = getDownload(id)
                if (item != null && item.status == DownloadStatus.PAUSED) {
                    item.status = DownloadStatus.QUEUED
                    item.errorMessage = null
                    notifyStatus(item)
                }
            }
            pausedForPlaybackIds.clear()
            // Reprendre séquentiellement dans l'ordre : un seul à la fois
            processQueue()
        }
    }

    private fun startDownloadJob(item: DownloadItem) {
        activeJobs[item.id]?.cancel()

        val job = downloadScope.launch {
            val finalFile = File(item.localFilePath)
            val partFile = File("${item.localFilePath}.part")
            var retryCount = 0
            val maxRetries = 3

            while (isActive && retryCount <= maxRetries) {
                var input: InputStream? = null
                var output: FileOutputStream? = null
                var isCompletedNormally = false

                try {
                    var downloadedSoFar = if (partFile.exists()) partFile.length() else 0L
                    item.downloadedBytes = downloadedSoFar
                    item.status = DownloadStatus.DOWNLOADING
                    if (retryCount == 0) {
                        item.errorMessage = null
                    }
                    notifyStatus(item)

                    val requestBuilder = Request.Builder().url(item.streamUrl)
                    if (downloadedSoFar > 0L) {
                        requestBuilder.addHeader("Range", "bytes=$downloadedSoFar-")
                    }

                    val response = httpClient.newCall(requestBuilder.build()).execute()
                    if (!response.isSuccessful && response.code != 206) {
                        throw Exception("Erreur HTTP ${response.code}: ${response.message}")
                    }

                    val body = response.body ?: throw Exception("Réponse vide du serveur")
                    val contentLength = body.contentLength()
                    if (contentLength > 0L) {
                        item.totalBytes = if (response.code == 206) contentLength + downloadedSoFar else contentLength
                    }

                    input = body.byteStream()
                    output = FileOutputStream(partFile, response.code == 206)

                    // Connexion active établie avec succès : effacer tout message de reconnexion
                    item.errorMessage = null
                    retryCount = 0
                    notifyProgress(item)

                    val buffer = ByteArray(32 * 1024)
                    var lastNotifyTime = System.currentTimeMillis()
                    var bytesSinceLastNotify = 0L
                    var smoothedSpeed = 0L

                    // Régulation de débit (Throttling / Rate limiter)
                    var rateLimitStartTime = System.currentTimeMillis()
                    var bytesInRateWindow = 0L

                    while (isActive) {
                        val bytesRead = input.read(buffer)
                        if (bytesRead == -1) {
                            isCompletedNormally = true
                            break
                        }

                        output.write(buffer, 0, bytesRead)
                        downloadedSoFar += bytesRead
                        bytesSinceLastNotify += bytesRead
                        bytesInRateWindow += bytesRead
                        item.downloadedBytes = downloadedSoFar

                        if (item.totalBytes > 0L) {
                            item.progressPercent = ((downloadedSoFar.toDouble() / item.totalBytes) * 100).toInt().coerceIn(0, 100)
                        }

                        // Application du régulateur de débit pour ne pas saturer le serveur
                        val speedLimit = PreferencesManager.getDownloadSpeedLimit()
                        if (speedLimit > 0) {
                            val elapsedInWindow = System.currentTimeMillis() - rateLimitStartTime
                            val expectedTime = (bytesInRateWindow * 1000L) / speedLimit
                            if (expectedTime > elapsedInWindow) {
                                val waitMs = expectedTime - elapsedInWindow
                                if (waitMs > 10) {
                                    kotlinx.coroutines.delay(waitMs.coerceAtMost(500))
                                }
                            }
                            if (System.currentTimeMillis() - rateLimitStartTime >= 1000) {
                                rateLimitStartTime = System.currentTimeMillis()
                                bytesInRateWindow = 0L
                            }
                        }

                        val now = System.currentTimeMillis()
                        val delta = now - lastNotifyTime
                        if (delta >= 600) {
                            val instantSpeed = (bytesSinceLastNotify * 1000L) / delta
                            smoothedSpeed = if (smoothedSpeed == 0L) instantSpeed else (smoothedSpeed * 0.7 + instantSpeed * 0.3).toLong()
                            item.speedBytesPerSec = smoothedSpeed
                            lastNotifyTime = now
                            bytesSinceLastNotify = 0L
                            notifyProgress(item)
                        }
                    }

                    output.flush()

                    if (isActive && isCompletedNormally) {
                        // Téléchargement réussi, renommer le fichier temporaire .part en fichier final
                        if (finalFile.exists()) finalFile.delete()
                        val renamed = partFile.renameTo(finalFile)
                        if (!renamed) {
                            // Fallback copie si renameTo échoue
                            partFile.copyTo(finalFile, overwrite = true)
                            partFile.delete()
                        }

                        item.status = DownloadStatus.COMPLETED
                        item.progressPercent = 100
                        item.speedBytesPerSec = 0L
                        item.errorMessage = null
                        item.downloadedBytes = finalFile.length()
                        if (item.totalBytes <= 0L) item.totalBytes = finalFile.length()
                        item.localFilePath = finalFile.absolutePath
                        notifyStatus(item)

                        // Lancer automatiquement le téléchargement suivant dans la file
                        processQueue()
                        break
                    }

                } catch (e: CancellationException) {
                    // Annulé ou mis en pause volontairement : on ne tente pas de retry
                    break
                } catch (e: Exception) {
                    if (isActive) {
                        retryCount++
                        if (retryCount <= maxRetries) {
                            item.speedBytesPerSec = 0L
                            item.errorMessage = "Reconnexion ($retryCount/$maxRetries)..."
                            notifyProgress(item)
                            kotlinx.coroutines.delay(3000L * retryCount)
                        } else {
                            item.status = DownloadStatus.ERROR
                            item.errorMessage = "Interrompu • Relancer"
                            item.speedBytesPerSec = 0L
                            notifyStatus(item)
                            // En cas d'échec définitif, libérer le slot et lancer le suivant dans la file
                            processQueue()
                            break
                        }
                    }
                } finally {
                    try { input?.close() } catch (_: Exception) {}
                    try { output?.close() } catch (_: Exception) {}
                }
            }

            activeJobs.remove(item.id)
        }

        activeJobs[item.id] = job
    }

    fun pauseDownload(id: String) {
        val item = getDownload(id) ?: return
        if (item.streamType == "live") return // Un flux live ne peut pas être mis en pause

        activeJobs[item.id]?.cancel()
        activeJobs.remove(item.id)
        item.status = DownloadStatus.PAUSED
        item.speedBytesPerSec = 0L
        item.errorMessage = "En pause"
        notifyStatus(item)
        processQueue()
    }

    fun resumeDownload(id: String) {
        val item = getDownload(id) ?: return
        if (item.streamType == "live") return

        if (item.status == DownloadStatus.PAUSED || item.status == DownloadStatus.ERROR) {
            item.status = DownloadStatus.QUEUED
            item.errorMessage = null
            notifyStatus(item)
            processQueue()
        }
    }

    fun cancelDownload(id: String) {
        val item = getDownload(id) ?: return
        activeJobs[item.id]?.cancel()
        activeJobs.remove(item.id)

        val partFile = File("${item.localFilePath}.part")
        if (partFile.exists()) partFile.delete()
        val altPartFile = File("${getAltPath(item.localFilePath)}.part")
        if (altPartFile.exists()) altPartFile.delete()

        val finalFile = File(item.localFilePath)
        if (finalFile.exists()) finalFile.delete()
        val altFinalFile = File(getAltPath(item.localFilePath))
        if (altFinalFile.exists()) altFinalFile.delete()

        synchronized(this) {
            downloadsList.remove(item)
        }
        persistDownloads()
        notifyStatus(item)
        processQueue()
    }

    fun deleteDownload(id: String) {
        cancelDownload(id)
    }

    fun clearAllCompleted() {
        val completed = getCompletedDownloads()
        for (item in completed) {
            deleteDownload(item.id)
        }
    }

    // Statistiques stockage (en Mo/Go)
    fun getDiskStats(): StorageStats {
        return try {
            val dir = getDownloadDirectory()
            val stat = StatFs(dir.path)
            val available = stat.availableBytes
            val total = stat.totalBytes
            val usedByDownloads = downloadsList.filter { it.status == DownloadStatus.COMPLETED }.sumOf {
                val f = File(it.localFilePath)
                if (f.exists()) f.length() else 0L
            }
            StorageStats(totalBytes = total, availableBytes = available, downloadsOccupiedBytes = usedByDownloads)
        } catch (_: Exception) {
            StorageStats(0L, 0L, 0L)
        }
    }

    data class StorageStats(
        val totalBytes: Long,
        val availableBytes: Long,
        val downloadsOccupiedBytes: Long
    ) {
        fun getFormattedAvailable(): String {
            val gb = availableBytes / (1024.0 * 1024.0 * 1024.0)
            return String.format(java.util.Locale.US, "%.1f Go libres", gb)
        }

        fun getFormattedOccupied(): String {
            val mb = downloadsOccupiedBytes / (1024.0 * 1024.0)
            return if (mb >= 1024) {
                String.format(java.util.Locale.US, "%.2f Go utilisés par IPTV Hub", mb / 1024.0)
            } else {
                String.format(java.util.Locale.US, "%.1f Mo utilisés par IPTV Hub", mb)
            }
        }
    }
}
