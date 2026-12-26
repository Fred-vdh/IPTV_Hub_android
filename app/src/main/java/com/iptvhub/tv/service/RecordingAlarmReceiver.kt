package com.iptvhub.tv.service

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.iptvhub.tv.data.repository.RecordingManager

class RecordingAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val recordingId = intent?.getStringExtra(EXTRA_RECORDING_ID) ?: return
        RecordingManager.onAlarmTriggered(context, recordingId)
    }

    companion object {
        const val EXTRA_RECORDING_ID = "extra_recording_id"
    }
}
