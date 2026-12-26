package com.iptvhub.tv.data.repository

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import com.iptvhub.tv.data.model.RecordingStatus
import com.iptvhub.tv.data.model.ScheduledRecording
import com.iptvhub.tv.service.LiveRecordingService
import com.iptvhub.tv.service.RecordingAlarmReceiver
import kotlinx.coroutines.*

object RecordingManager {

    private lateinit var appContext: Context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private var periodicCheckJob: Job? = null

    sealed class ScheduleResult {
        object Success : ScheduleResult()
        data class WarningSlotLimit(val maxConnections: Int, val overlappingRecordings: List<ScheduledRecording>) : ScheduleResult()
        object AlreadyScheduled : ScheduleResult()
        object InPast : ScheduleResult()
    }

    fun init(context: Context) {
        appContext = context.applicationContext
        startPeriodicCheck()
    }

    private fun startPeriodicCheck() {
        periodicCheckJob?.cancel()
        periodicCheckJob = scope.launch(Dispatchers.IO) {
            while (isActive) {
                checkDueRecordings()
                delay(30_000L) // Vérifier toutes les 30 secondes
            }
        }
    }

    private fun checkDueRecordings() {
        val nowSec = System.currentTimeMillis() / 1000
        val scheduledList = PreferencesManager.getScheduledRecordings()

        for (rec in scheduledList) {
            if (rec.status == RecordingStatus.SCHEDULED) {
                val startMarginSec = PreferencesManager.getRecordingStartMarginMinutes() * 60L
                val endMarginSec = PreferencesManager.getRecordingEndMarginMinutes() * 60L
                val triggerStartSec = rec.startTimestamp - startMarginSec
                val triggerStopSec = rec.stopTimestamp + endMarginSec

                // Déclencher si l'heure de début (avec marge) est atteinte ou imminente (-15s à +10min de retard toléré)
                if (nowSec >= triggerStartSec - 15 && nowSec < triggerStopSec) {
                    mainHandler.post {
                        triggerRecording(appContext, rec)
                    }
                } else if (nowSec >= triggerStopSec) {
                    // Manqué car l'appareil était éteint
                    rec.status = RecordingStatus.ERROR
                    rec.errorMessage = "Programme manqué (appareil inactif)"
                    PreferencesManager.updateScheduledRecording(rec)
                }
            }
        }
    }

    /**
     * Tente de programmer un enregistrement.
     * Renvoie un avertissement si le quota de flux max est saturé sur ce créneau horaire.
     */
    fun scheduleRecording(
        recording: ScheduledRecording,
        forceEvenIfSlotLimit: Boolean = false
    ): ScheduleResult {
        val nowSec = System.currentTimeMillis() / 1000
        val endMarginSec = PreferencesManager.getRecordingEndMarginMinutes() * 60L
        if (recording.stopTimestamp + endMarginSec <= nowSec) {
            return ScheduleResult.InPast
        }

        val existing = getRecordingForProgram(recording.channelId, recording.startTimestamp)
        if (existing != null && (existing.status == RecordingStatus.SCHEDULED || existing.status == RecordingStatus.RECORDING)) {
            return ScheduleResult.AlreadyScheduled
        }

        val maxAllowed = StreamConnectionManager.getMaxConnections()
        val overlaps = PreferencesManager.getScheduledRecordings().filter {
            it.status == RecordingStatus.SCHEDULED && it.overlapsWith(recording.startTimestamp, recording.stopTimestamp)
        }

        if (!forceEvenIfSlotLimit && overlaps.size >= maxAllowed) {
            return ScheduleResult.WarningSlotLimit(maxAllowed, overlaps)
        }

        PreferencesManager.addScheduledRecording(recording)
        scheduleSystemAlarm(appContext, recording)

        return ScheduleResult.Success
    }

    fun cancelScheduledRecording(recordingId: String) {
        val recording = PreferencesManager.getScheduledRecordings().find { it.id == recordingId } ?: return
        cancelSystemAlarm(appContext, recording)

        if (recording.status == RecordingStatus.RECORDING) {
            LiveRecordingService.stopRecording(appContext, recording.id)
        }

        recording.status = RecordingStatus.CANCELLED
        PreferencesManager.removeScheduledRecording(recordingId)
    }

    enum class ProgramRecState {
        NONE,
        SCHEDULED,
        RECORDING_NOW,
        COMPLETED
    }

    fun getProgramRecordingState(channelId: String, startTimestamp: Long): ProgramRecState {
        val rec = getRecordingForProgram(channelId, startTimestamp) ?: return ProgramRecState.NONE
        return when (rec.status) {
            RecordingStatus.RECORDING -> ProgramRecState.RECORDING_NOW
            RecordingStatus.SCHEDULED -> {
                val nowSec = System.currentTimeMillis() / 1000
                val endMarginSec = PreferencesManager.getRecordingEndMarginMinutes() * 60L
                if (nowSec >= rec.stopTimestamp + endMarginSec) ProgramRecState.NONE else ProgramRecState.SCHEDULED
            }
            RecordingStatus.COMPLETED -> ProgramRecState.COMPLETED
            else -> ProgramRecState.NONE
        }
    }

    fun getRecordingForProgram(channelId: String, startTimestamp: Long): ScheduledRecording? {
        val list = PreferencesManager.getScheduledRecordings()
        return list.find { rec ->
            val matchChannel = (rec.channelId == channelId || rec.streamId == channelId)
            val matchTime = (rec.startTimestamp == startTimestamp || kotlin.math.abs(rec.startTimestamp - startTimestamp) <= 120)
            matchChannel && matchTime
        }
    }

    fun isProgramScheduled(channelId: String, startTimestamp: Long): Boolean {
        val rec = getRecordingForProgram(channelId, startTimestamp) ?: return false
        return rec.status == RecordingStatus.SCHEDULED || rec.status == RecordingStatus.RECORDING
    }

    fun getScheduledRecording(channelId: String, startTimestamp: Long): ScheduledRecording? {
        return getRecordingForProgram(channelId, startTimestamp)?.takeIf {
            it.status == RecordingStatus.SCHEDULED || it.status == RecordingStatus.RECORDING
        }
    }

    fun onAlarmTriggered(context: Context, recordingId: String) {
        val list = PreferencesManager.getScheduledRecordings()
        val recording = list.find { it.id == recordingId } ?: return
        if (recording.status != RecordingStatus.SCHEDULED) return

        triggerRecording(context, recording)
    }

    private fun triggerRecording(context: Context, recording: ScheduledRecording) {
        if (recording.status != RecordingStatus.SCHEDULED) return

        // 0. Si un enregistrement actif ne tourne plus que sur sa marge de sécurité de fin (heure nominale stopTimestamp dépassée),
        // on le clôture immédiatement avec succès pour libérer le flux pour le nouveau programme qui commence.
        val nowSec = System.currentTimeMillis() / 1000
        val maxAllowed = StreamConnectionManager.getMaxConnections()
        val activeList = StreamConnectionManager.getActiveLiveRecordings()
        if (activeList.size >= maxAllowed) {
            val pastNominalRec = activeList.firstOrNull { it.stopTimestamp <= nowSec }
            if (pastNominalRec != null) {
                LiveRecordingService.stopRecording(context, pastNominalRec.id)
            }
        }

        // 1. Vérifier si un slot est libre ou récupérable sur les téléchargements VOD
        if (StreamConnectionManager.canStartLiveRecording(recording)) {
            LiveRecordingService.startRecording(context, recording)
            return
        }

        // 2. Conflit strict : tous les slots sont occupés par des visionnages temps réel ou d'autres enregistrements directs
        val conflictListener = StreamConnectionManager.onStreamConflictListener
        if (conflictListener != null) {
            conflictListener.invoke(recording) { proceed ->
                if (proceed) {
                    // L'utilisateur choisit de basculer : lancer l'enregistrement
                    LiveRecordingService.startRecording(context, recording)
                } else {
                    // L'utilisateur choisit de continuer son visionnage actuel : annuler cet enregistrement
                    recording.status = RecordingStatus.CANCELLED
                    recording.errorMessage = "Annulé par l'utilisateur lors du conflit de flux"
                    PreferencesManager.updateScheduledRecording(recording)
                    Toast.makeText(context, "Enregistrement de ${recording.programTitle} ignoré pour continuer la lecture.", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            // Pas d'UI active au premier plan (ou dialogue non disponible) : priorité absolue au direct !
            LiveRecordingService.startRecording(context, recording)
        }
    }

    private fun scheduleSystemAlarm(context: Context, recording: ScheduledRecording) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, RecordingAlarmReceiver::class.java).apply {
                putExtra(RecordingAlarmReceiver.EXTRA_RECORDING_ID, recording.id)
            }
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                recording.id.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )

            val startMarginSec = PreferencesManager.getRecordingStartMarginMinutes() * 60L
            val triggerTimeMillis = ((recording.startTimestamp - startMarginSec) * 1000L).coerceAtLeast(System.currentTimeMillis())

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerTimeMillis, pendingIntent)
            } else {
                alarmManager.setExact(AlarmManager.RTC_WAKEUP, triggerTimeMillis, pendingIntent)
            }
        } catch (_: Exception) {}
    }

    private fun cancelSystemAlarm(context: Context, recording: ScheduledRecording) {
        try {
            val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
            val intent = Intent(context, RecordingAlarmReceiver::class.java)
            val pendingIntent = PendingIntent.getBroadcast(
                context,
                recording.id.hashCode(),
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            alarmManager.cancel(pendingIntent)
        } catch (_: Exception) {}
    }
}
