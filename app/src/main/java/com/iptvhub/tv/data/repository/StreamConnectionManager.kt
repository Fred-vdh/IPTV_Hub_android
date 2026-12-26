package com.iptvhub.tv.data.repository

import android.content.Context
import androidx.appcompat.app.AlertDialog
import com.iptvhub.tv.R
import com.iptvhub.tv.data.model.DownloadStatus
import com.iptvhub.tv.data.model.ScheduledRecording
import com.iptvhub.tv.service.LiveRecordingService

object StreamConnectionManager {

    data class PlaybackInfo(
        val type: String, // "live", "vod", "series", "replay"
        val streamId: String? = null,
        val channelId: String? = null,
        val title: String? = null
    )

    private var currentPlayback: PlaybackInfo? = null
    private val activeLiveRecordings = mutableMapOf<String, ScheduledRecording>()

    // Callback pour avertir l'interface en cas de conflit bloquant
    var onStreamConflictListener: ((dueRecording: ScheduledRecording, onUserChoice: (proceed: Boolean) -> Unit) -> Unit)? = null

    /**
     * Retourne le nombre maximum de flux simultanés autorisés par le compte IPTV.
     * Déduit automatiquement du profil actif (max_connections Xtream), minimum 1.
     */
    fun getMaxConnections(): Int {
        val maxStr = PreferencesManager.getActiveProfile()?.maxConnections?.trim() ?: "1"
        return (maxStr.toIntOrNull() ?: 1).coerceAtLeast(1)
    }

    /**
     * Signale le démarrage ou l'arrêt de la lecture d'un flux (Live, VOD, Série, Replay)
     */
    @Synchronized
    fun setPlaybackActive(type: String?, streamId: String? = null, channelId: String? = null, title: String? = null) {
        if (type == null) {
            currentPlayback = null
            // Un slot de lecture s'est libéré : tenter de reprendre un téléchargement VOD en attente
            resumeVodDownloadsIfSlotAvailable()
        } else {
            currentPlayback = PlaybackInfo(type, streamId, channelId, title)
            // Si la lecture s'est lancée et que le quota est dépassé, suspendre les téléchargements VOD
            enforceQuotaLimitsForLive()
        }
    }

    @Synchronized
    fun isPlaybackActive(): Boolean = currentPlayback != null

    @Synchronized
    fun getCurrentPlayback(): PlaybackInfo? = currentPlayback

    /**
     * Enregistre un enregistrement en direct comme actif
     */
    @Synchronized
    fun registerActiveRecording(recording: ScheduledRecording) {
        activeLiveRecordings[recording.id] = recording
        enforceQuotaLimitsForLive()
    }

    /**
     * Libère un enregistrement en direct terminé ou arrêté
     */
    @Synchronized
    fun unregisterActiveRecording(recordingId: String) {
        activeLiveRecordings.remove(recordingId)
        resumeVodDownloadsIfSlotAvailable()
    }

    @Synchronized
    fun getActiveLiveRecordings(): List<ScheduledRecording> = activeLiveRecordings.values.toList()

    @Synchronized
    fun getActiveLiveRecordingsCount(): Int = activeLiveRecordings.size

    /**
     * Nombre de flux temps réel stricts (Lecture active + Enregistrements live actifs)
     */
    @Synchronized
    fun getStrictRealtimeStreamsCount(): Int {
        val playCount = if (currentPlayback != null) 1 else 0
        return playCount + activeLiveRecordings.size
    }

    /**
     * Nombre total de flux IPTV consommés (Direct + VOD en lecture + VOD en téléchargement)
     */
    @Synchronized
    fun getTotalUsedStreamsCount(): Int {
        val realtime = getStrictRealtimeStreamsCount()
        val vodDownloads = getActiveVodDownloadsCount()
        return realtime + vodDownloads
    }

    /**
     * Slots disponibles immédiatement
     */
    @Synchronized
    fun getAvailableSlots(): Int {
        return (getMaxConnections() - getTotalUsedStreamsCount()).coerceAtLeast(0)
    }

    /**
     * Récupère le nombre de téléchargements VOD actifs dans DownloadManager
     */
    private fun getActiveVodDownloadsCount(): Int {
        return DownloadManager.getAllDownloads().count {
            it.status == DownloadStatus.DOWNLOADING && (it.streamType == "movie" || it.streamType == "series")
        }
    }

    /**
     * Règle absolue : LE DIRECT PRIMERA TOUJOURS SUR LA VOD.
     * Si les slots sont saturés et qu'un flux Direct a besoin de démarrer,
     * on met automatiquement et silencieusement en pause les téléchargements VOD.
     */
    @Synchronized
    fun reclaimSlotForLive(): Boolean {
        if (getAvailableSlots() > 0) return true

        // Y a-t-il des téléchargements VOD actifs en fond ?
        val activeVodList = DownloadManager.getAllDownloads().filter {
            it.status == DownloadStatus.DOWNLOADING && (it.streamType == "movie" || it.streamType == "series")
        }

        for (vod in activeVodList) {
            DownloadManager.pauseDownload(vod.id)
            if (getAvailableSlots() > 0) {
                return true
            }
        }

        return getAvailableSlots() > 0
    }

    /**
     * Assure le respect du quota lors du lancement d'un flux Live
     */
    @Synchronized
    private fun enforceQuotaLimitsForLive() {
        val max = getMaxConnections()
        val used = getTotalUsedStreamsCount()
        if (used > max) {
            // Mettre en pause les téléchargements VOD pour respecter le quota
            val excess = used - max
            val vodList = DownloadManager.getAllDownloads().filter {
                it.status == DownloadStatus.DOWNLOADING && (it.streamType == "movie" || it.streamType == "series")
            }
            for (i in 0 until minOf(excess, vodList.size)) {
                DownloadManager.pauseDownload(vodList[i].id)
            }
        }
    }

    /**
     * Dès qu'un flux temps réel se libère, reprend les téléchargements VOD mis en attente
     * s'il reste des slots libres et que le réglage de reprise le permet.
     */
    @Synchronized
    fun resumeVodDownloadsIfSlotAvailable() {
        val available = getAvailableSlots()
        if (available <= 0) return

        if (!PreferencesManager.isPauseDownloadsOnPlayback() || currentPlayback == null) {
            val queuedOrPaused = DownloadManager.getAllDownloads().filter {
                it.status == DownloadStatus.QUEUED || (it.status == DownloadStatus.PAUSED && it.errorMessage == "En pause")
            }
            for (item in queuedOrPaused.take(available)) {
                DownloadManager.resumeDownload(item.id)
            }
        }
    }

    /**
     * Vérifie si un enregistrement direct peut démarrer sans conflit bloquant
     */
    @Synchronized
    fun canStartLiveRecording(recording: ScheduledRecording): Boolean {
        // Cas 1 : On regarde déjà cette même chaîne en direct (partage de flux local possible)
        val playback = currentPlayback
        if (playback != null && playback.type == "live" && playback.channelId == recording.channelId) {
            return true
        }

        // Cas 2 : Un slot est libre ou récupérable sur les VOD
        if (getAvailableSlots() > 0 || reclaimSlotForLive()) {
            return true
        }

        // Cas 3 : Impossible de libérer un slot sans couper un flux en temps réel
        return false
    }

    /**
     * Vérifie le nombre d'enregistrements programmés se chevauchant sur la même plage horaire.
     * Permet d'alerter l'utilisateur dans l'EPG dès la programmation.
     */
    fun countScheduledOverlaps(startSec: Long, stopSec: Long, excludeId: String? = null): Int {
        val list = PreferencesManager.getScheduledRecordings()
        return list.count { item ->
            item.id != excludeId &&
            item.status == com.iptvhub.tv.data.model.RecordingStatus.SCHEDULED &&
            item.overlapsWith(startSec, stopSec)
        }
    }

    /**
     * Vérifie s'il existe un conflit de flux avec un enregistrement en direct actif
     * avant de démarrer un visionnage (Chaîne en direct, Film ou Série).
     * Si le quota est atteint, affiche la boîte de dialogue d'arbitrage.
     */
    fun checkPlaybackConflict(
        context: Context,
        targetChannelId: String? = null,
        onProceed: () -> Unit
    ) {
        val activeRecordings = getActiveLiveRecordings()
        val maxAllowed = getMaxConnections()

        // Pas d'enregistrement direct en cours -> aucun conflit
        if (activeRecordings.isEmpty()) {
            onProceed()
            return
        }

        // Il reste au moins un slot de flux libre
        if (activeRecordings.size < maxAllowed) {
            onProceed()
            return
        }

        // L'utilisateur regarde la même chaîne que celle enregistrée :
        // Valide uniquement si l'abonnement autorise plusieurs flux, car un serveur IPTV compte chaque requête HTTP distincte comme un flux actif.
        if (maxAllowed > 1 && targetChannelId != null && activeRecordings.any { it.channelId == targetChannelId }) {
            onProceed()
            return
        }

        // Conflit strict : tous les flux autorisés sont occupés par des enregistrements en direct
        val conflicting = activeRecordings.firstOrNull { it.channelId != targetChannelId } ?: activeRecordings.first()

        AlertDialog.Builder(context)
            .setTitle(R.string.dialog_recording_conflict_title)
            .setMessage(context.getString(R.string.dialog_recording_conflict_message, conflicting.channelName))
            .setPositiveButton(R.string.dialog_recording_conflict_stop_btn) { _, _ ->
                LiveRecordingService.stopRecording(context, conflicting.id)
                onProceed()
            }
            .setNegativeButton(R.string.dialog_recording_conflict_keep_btn, null)
            .create()
            .apply {
                show()
                getButton(android.content.DialogInterface.BUTTON_POSITIVE)?.requestFocus()
            }
    }
}
