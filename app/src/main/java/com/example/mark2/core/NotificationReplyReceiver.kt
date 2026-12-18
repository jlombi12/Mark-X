package com.example.mark2.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.RemoteInput
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.NotificationReplyWorker

class NotificationReplyReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val remoteInputBundle = RemoteInput.getResultsFromIntent(intent) ?: return
        val replyText = remoteInputBundle.getCharSequence(MarkNotificationHelper.KEY_TEXT_REPLY)
            ?.toString()?.trim()
        if (replyText.isNullOrBlank()) return

        val stationId = intent.getStringExtra(MarkNotificationHelper.EXTRA_STATION_ID)
        val station = MarkStation.fromId(stationId)
        val sessionId = intent.getStringExtra(MarkNotificationHelper.EXTRA_SESSION_ID)
            ?.takeIf { it.isNotBlank() } ?: station.sessionFileName

        // Echo user's reply immediately into the MessagingStyle bubble while the worker generates
        MarkNotificationHelper.notifyAgentMessage(
            context = context,
            station = station,
            sessionId = sessionId,
            latestMessage = "",
            pendingUserEcho = replyText
        )

        val workData = Data.Builder()
            .putString(NotificationReplyWorker.KEY_SESSION_ID, sessionId)
            .putString(NotificationReplyWorker.KEY_STATION_ID, station.stationId)
            .putString(NotificationReplyWorker.KEY_USER_REPLY, replyText)
            .build()

        val request = OneTimeWorkRequestBuilder<NotificationReplyWorker>()
            .setInputData(workData)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()

        WorkManager.getInstance(context).enqueueUniqueWork(
            "mark_notif_reply_${sessionId.hashCode()}",
            ExistingWorkPolicy.APPEND_OR_REPLACE,
            request
        )
    }
}