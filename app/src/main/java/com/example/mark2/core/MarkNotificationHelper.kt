package com.example.mark2.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import com.example.mark2.data.SessionTurn
import com.example.mark2.domain.MarkStation
import com.example.mark2.ui.MainActivity

object MarkNotificationHelper {
    const val CHANNEL_MESSAGES = "mark_messages"
    const val CHANNEL_REMINDERS = "mark_reminders"

    const val KEY_TEXT_REPLY = "key_mark_inline_reply"
    const val EXTRA_SESSION_ID = "open_session_id"
    const val EXTRA_STATION_ID = "extra_station_id"
    const val EXTRA_OPEN_CHAT_DIRECT = "EXTRA_OPEN_CHAT_DIRECT"

    fun initializeChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val msgChannel = NotificationChannel(
                CHANNEL_MESSAGES,
                "Agent Messages & Direct Replies",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Direct text-style messages from Mark's specialist agents"
            }

            val reminderChannel = NotificationChannel(
                CHANNEL_REMINDERS,
                "Tasks, Events & Time-Sensitive Alerts",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Scheduled task, calendar event, and reminder alerts"
            }

            nm.createNotificationChannel(msgChannel)
            nm.createNotificationChannel(reminderChannel)
        }
    }

    /**
     * Backward-compatible wrapper used by existing callers (e.g. VaultRepository).
     */
    fun notifyUnreadChat(
        context: Context,
        sessionId: String,
        title: String,
        messagePreview: String
    ) {
        val matchedStation = MarkStation.entries.firstOrNull {
            it.sessionFileName == sessionId || it.title.equals(title, ignoreCase = true)
        } ?: MarkStation.MAIN

        notifyAgentMessage(
            context = context,
            station = matchedStation,
            sessionId = sessionId,
            latestMessage = messagePreview,
            conversationTitleOverride = title.takeIf { it.isNotBlank() && it != matchedStation.title }
        )
    }

    /**
     * Renders a MessagingStyle notification from a specific agent with an inline RemoteInput reply field.
     */
    fun notifyAgentMessage(
        context: Context,
        station: MarkStation,
        sessionId: String = station.sessionFileName,
        latestMessage: String,
        recentTurns: List<SessionTurn> = emptyList(),
        isTimeSensitive: Boolean = false,
        conversationTitleOverride: String? = null,
        pendingUserEcho: String? = null
    ) {
        initializeChannel(context)

        val userPerson = Person.Builder()
            .setKey("user_self")
            .setName("You")
            .build()

        val agentDisplayName = "${station.badge} ${station.title}"
        val agentPerson = Person.Builder()
            .setKey(station.stationId)
            .setName(agentDisplayName)
            .build()

        val style = NotificationCompat.MessagingStyle(userPerson)
            .setConversationTitle(conversationTitleOverride ?: agentDisplayName)
            .setGroupConversation(false)

        val tailTurns = recentTurns.takeLast(4)
        if (tailTurns.isNotEmpty()) {
            tailTurns.forEach { turn ->
                val clean = turn.text.replace(Regex("<think>[\\s\\S]*?</think>"), "").trim()
                if (clean.isNotBlank()) {
                    val sender = if (turn.role.equals("user", true)) userPerson else agentPerson
                    style.addMessage(clean, turn.timestamp, sender)
                }
            }
        }

        val lastTurnText = tailTurns.lastOrNull()?.text
            ?.replace(Regex("<think>[\\s\\S]*?</think>"), "")?.trim()
        if (latestMessage.isNotBlank() && latestMessage != lastTurnText) {
            style.addMessage(latestMessage, System.currentTimeMillis(), agentPerson)
        }

        if (!pendingUserEcho.isNullOrBlank()) {
            style.addMessage(pendingUserEcho, System.currentTimeMillis() + 1, userPerson)
            style.addMessage("Thinking...", System.currentTimeMillis() + 2, agentPerson)
        }

        // Tap notification -> jump directly into that agent's chat thread
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_SESSION_ID, sessionId)
            putExtra(EXTRA_STATION_ID, station.stationId)
            putExtra(EXTRA_OPEN_CHAT_DIRECT, true)
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            sessionId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Inline Direct Reply RemoteInput -> routes directly to this agent's station thread
        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Reply to ${station.title}...")
            .build()

        val replyIntent = Intent(context, NotificationReplyReceiver::class.java).apply {
            putExtra(EXTRA_SESSION_ID, sessionId)
            putExtra(EXTRA_STATION_ID, station.stationId)
        }
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            (sessionId + "_reply").hashCode(),
            replyIntent,
            replyFlags
        )

        val replyAction = NotificationCompat.Action.Builder(
            android.R.drawable.ic_menu_send,
            "Reply",
            replyPendingIntent
        )
            .addRemoteInput(remoteInput)
            .setAllowGeneratedReplies(true)
            .build()

        val channelId = if (isTimeSensitive) CHANNEL_REMINDERS else CHANNEL_MESSAGES
        val notification = NotificationCompat.Builder(context, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(pendingUserEcho != null)
            .setContentIntent(contentPendingIntent)
            .addAction(replyAction)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(sessionId.hashCode(), notification)
    }
}