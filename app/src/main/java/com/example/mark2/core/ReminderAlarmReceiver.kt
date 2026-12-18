package com.example.mark2.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.MarkStation
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class ReminderAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val pendingResult = goAsync()
        val message = intent.getStringExtra(EXTRA_ALERT_MESSAGE)?.trim().orEmpty()
        if (message.isBlank()) {
            pendingResult.finish()
            return
        }

        val station = MarkStation.fromId(intent.getStringExtra(EXTRA_STATION_ID))
        val sessionId = intent.getStringExtra(EXTRA_SESSION_ID)
            ?.takeIf { it.isNotBlank() } ?: station.sessionFileName

        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val repo = VaultRepository.getInstance(context.applicationContext)
                repo.awaitInitialized()
                repo.appendAiProactiveMessage(
                    sessionId = sessionId,
                    markText = message,
                    title = station.title
                )
                val turns = repo.chatSessions.value
                    .firstOrNull { it.id == sessionId }
                    ?.turns
                    ?.takeLast(4)
                    .orEmpty()

                MarkNotificationHelper.notifyAgentMessage(
                    context = context.applicationContext,
                    station = station,
                    sessionId = sessionId,
                    latestMessage = message,
                    recentTurns = turns,
                    isTimeSensitive = true
                )
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val EXTRA_ALERT_MESSAGE = "extra_alert_message"
        const val EXTRA_STATION_ID = "extra_station_id"
        const val EXTRA_SESSION_ID = "extra_session_id"
    }
}