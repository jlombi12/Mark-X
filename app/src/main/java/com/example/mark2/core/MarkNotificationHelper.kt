package com.example.mark2.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.Person
import androidx.core.app.RemoteInput
import androidx.core.graphics.drawable.IconCompat
import com.example.mark2.R
import com.example.mark2.data.SessionTurn
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.DayPhase
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.SchedulePhaseResolver
import com.example.mark2.ui.MainActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.time.Clock
import java.util.Calendar
import java.util.TimeZone
import java.util.UUID

object MarkNotificationHelper {
    const val CHANNEL_MESSAGES = "mark_messages"
    const val CHANNEL_REMINDERS = "mark_reminders"

    const val KEY_TEXT_REPLY = "key_mark_inline_reply"
    const val EXTRA_SESSION_ID = "open_session_id"
    const val EXTRA_STATION_ID = "extra_station_id"
    const val EXTRA_OPEN_CHAT_DIRECT = "EXTRA_OPEN_CHAT_DIRECT"
    const val EXTRA_OPEN_LIST_PATH = "extra_open_list_path"

    private const val MARK_BRAND_ORANGE_ARGB = 0xFFDF4716.toInt()
    private const val AVATAR_SIZE_PX = 192

    @Volatile
    var defaultClock: Clock = Clock.systemDefaultZone()

    @Volatile
    private var cachedMarkAvatarIcon: IconCompat? = null

    data class InAppProactiveBanner(
        val id: String = UUID.randomUUID().toString().take(8),
        val title: String = "Mark",
        val message: String,
        val sessionId: String = MarkStation.MAIN.sessionFileName,
        val timestampMs: Long = defaultClock.millis(),
        val actionLabel: String = "",
        val openListPath: String? = null
    )

    data class LibrarianDigestEntry(
        val humanTitle: String,
        val topFolderLabel: String = "",
        val runnerUpFolderLabel: String = ""
    )

    private val _isAppInForeground = MutableStateFlow(false)
    val isAppInForeground: StateFlow<Boolean> = _isAppInForeground.asStateFlow()

    private val _activeInAppBanner = MutableStateFlow<InAppProactiveBanner?>(null)
    val activeInAppBanner: StateFlow<InAppProactiveBanner?> = _activeInAppBanner.asStateFlow()

    private val _pendingOpenListPath = MutableStateFlow<String?>(null)
    val pendingOpenListPath: StateFlow<String?> = _pendingOpenListPath.asStateFlow()

    fun requestOpenList(path: String?) {
        if (!path.isNullOrBlank()) {
            _pendingOpenListPath.value = path
        }
    }

    fun consumePendingOpenList() {
        _pendingOpenListPath.value = null
    }

    fun setAppInForeground(inForeground: Boolean) {
        _isAppInForeground.value = inForeground
    }

    fun emitInAppBanner(banner: InAppProactiveBanner) {
        _activeInAppBanner.value = banner
    }

    fun dismissInAppBanner(id: String? = null) {
        val current = _activeInAppBanner.value ?: return
        if (id == null || current.id == id) {
            _activeInAppBanner.value = null
        }
    }

    /**
     * Single-voice Chief-of-Staff identity: all user-facing notifications come strictly from "Mark".
     */
    fun resolveNotificationSenderName(): String = "Mark"

    /**
     * Routes all proactive alerts through [MarkStation.MAIN] so sub-agents never notify directly.
     */
    fun resolveEffectiveNotificationStation(@Suppress("UNUSED_PARAMETER") requested: MarkStation): MarkStation =
        MarkStation.MAIN

    /**
     * Maps any blank or sub-agent station session ID onto Mark's unified Chief-of-Staff thread.
     */
    fun resolveNotificationTargetSessionId(@Suppress("UNUSED_PARAMETER") requestedSessionId: String?): String =
        MarkStation.MAIN.sessionFileName

    /**
     * Formats one calm digest message for ambiguous librarian captures using human note titles
     * and plain-English folder names (never raw filenames or folder prefixes).
     */
    fun formatLibrarianFollowupDigest(entries: List<LibrarianDigestEntry>): String {
        val cleaned = entries
            .map { it.copy(humanTitle = it.humanTitle.trim().ifBlank { "Untitled note" }) }
            .filter { it.humanTitle.isNotBlank() }
        if (cleaned.isEmpty()) return ""
        if (cleaned.size == 1) {
            val entry = cleaned.first()
            val choiceHint = if (entry.topFolderLabel.isNotBlank() && entry.runnerUpFolderLabel.isNotBlank()) {
                " — ${entry.topFolderLabel} or ${entry.runnerUpFolderLabel}"
            } else {
                ""
            }
            return "Hey, where should I keep \"${entry.humanTitle}\"$choiceHint?"
        }
        val shownTitles = cleaned.take(2).joinToString(", ") { "\"${it.humanTitle}\"" }
        val remainder = cleaned.size - 2
        val preview = if (remainder > 0) "$shownTitles, and $remainder more" else shownTitles
        return "Hey, ${cleaned.size} notes need a folder — $preview. Reply anytime and I'll tuck them away."
    }

    fun initializeChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

            val msgChannel = NotificationChannel(
                CHANNEL_MESSAGES,
                "Mark Messages & Direct Replies",
                NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Direct messages and replies with Mark"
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

    private fun loadCircularMarkAvatar(context: Context): IconCompat? {
        cachedMarkAvatarIcon?.let { return it }
        return runCatching {
            val source = BitmapFactory.decodeResource(context.resources, R.drawable.mark_main_icon)
                ?: return null
            val output = Bitmap.createBitmap(AVATAR_SIZE_PX, AVATAR_SIZE_PX, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(output)
            val path = Path().apply {
                addCircle(
                    AVATAR_SIZE_PX / 2f,
                    AVATAR_SIZE_PX / 2f,
                    AVATAR_SIZE_PX / 2f,
                    Path.Direction.CW
                )
            }
            canvas.clipPath(path)

            // Slight zoom to trim black outer corners cleanly inside the circle mask
            val minDim = minOf(source.width, source.height)
            val cropDim = (minDim / 1.08f).toInt().coerceAtLeast(1)
            val left = ((source.width - cropDim) / 2).coerceAtLeast(0)
            val top = ((source.height - cropDim) / 2).coerceAtLeast(0)
            val srcRect = Rect(left, top, left + cropDim, top + cropDim)
            val dstRect = Rect(0, 0, AVATAR_SIZE_PX, AVATAR_SIZE_PX)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(source, srcRect, dstRect, paint)
            source.recycle()

            IconCompat.createWithBitmap(output).also { cachedMarkAvatarIcon = it }
        }.getOrNull()
    }

    /**
     * Single-voice wrapper routing legacy unread chat notifications directly through Mark.
     */
    fun notifyUnreadChat(
        context: Context,
        @Suppress("UNUSED_PARAMETER") sessionId: String,
        @Suppress("UNUSED_PARAMETER") title: String,
        messagePreview: String,
        clock: Clock = defaultClock
    ) {
        notifyAgentMessage(
            context = context,
            station = MarkStation.MAIN,
            sessionId = MarkStation.MAIN.sessionFileName,
            latestMessage = messagePreview,
            conversationTitleOverride = null,
            clock = clock
        )
    }

    /**
     * Pure helper returning true when a non-time-sensitive proactive alert should be
     * suppressed during [DayPhase.SLEEP_WINDOW] quiet hours.
     */
    fun isSuppressedByQuietHours(
        isTimeSensitive: Boolean,
        workSchedule: Map<String, String>,
        scheduleOverrides: Map<String, String> = emptyMap(),
        clock: Clock = defaultClock
    ): Boolean {
        if (isTimeSensitive) return false
        val nowCal = Calendar.getInstance(TimeZone.getTimeZone(clock.zone)).apply {
            timeInMillis = clock.millis()
        }
        val phase = SchedulePhaseResolver.resolveCurrentPhase(
            workSchedule = workSchedule,
            now = nowCal,
            scheduleOverrides = scheduleOverrides
        ).phase
        return phase == DayPhase.SLEEP_WINDOW
    }

    /**
     * Renders a single-voice MessagingStyle notification from Mark with clean 1:1 header
     * semantics and an inline RemoteInput reply field. When the app is foregrounded, emits
     * a sleek in-app proactive caption banner instead of stacking an OS heads-up banner.
     */
    fun notifyAgentMessage(
        context: Context,
        station: MarkStation,
        sessionId: String = MarkStation.MAIN.sessionFileName,
        latestMessage: String,
        recentTurns: List<SessionTurn> = emptyList(),
        isTimeSensitive: Boolean = false,
        conversationTitleOverride: String? = null,
        pendingUserEcho: String? = null,
        clock: Clock = defaultClock,
        actionLabel: String = "",
        openListPath: String? = null
    ) {
        val effectiveStation = resolveEffectiveNotificationStation(station)
        val effectiveSessionId = resolveNotificationTargetSessionId(sessionId)
        val nowMs = clock.millis()

        // Suppress non-time-sensitive proactive alerts during SLEEP_WINDOW quiet hours.
        if (!isTimeSensitive && pendingUserEcho == null) {
            val quietSuppressed = runCatching {
                val repo = VaultRepository.getInstance(context.applicationContext)
                isSuppressedByQuietHours(
                    isTimeSensitive = false,
                    workSchedule = repo.effectiveWorkSchedule(),
                    scheduleOverrides = repo.effectiveScheduleOverrides(),
                    clock = clock
                )
            }.getOrElse {
                isSuppressedByQuietHours(
                    isTimeSensitive = false,
                    workSchedule = emptyMap(),
                    scheduleOverrides = emptyMap(),
                    clock = clock
                )
            }
            if (quietSuppressed) return
        }

        // While app is open in foreground, deliver proactive alerts as sleek spoken in-app captions.
        if (pendingUserEcho == null && _isAppInForeground.value && latestMessage.isNotBlank()) {
            emitInAppBanner(
                InAppProactiveBanner(
                    title = resolveNotificationSenderName(),
                    message = latestMessage,
                    sessionId = effectiveSessionId,
                    timestampMs = nowMs,
                    actionLabel = actionLabel,
                    openListPath = openListPath
                )
            )
            return
        }

        initializeChannel(context)

        val userPerson = Person.Builder()
            .setKey("user_self")
            .setName("You")
            .build()

        val senderName = resolveNotificationSenderName()
        // Omit Person icon on 1:1 MessagingStyle so Samsung One UI doesn't render overlapping double Mark icons.
        val markPerson = Person.Builder()
            .setKey("mark_chief_of_staff")
            .setName(senderName)
            .build()

        val isGroupConversation = false
        val cleanConvTitle = if (isGroupConversation) {
            conversationTitleOverride
                ?.trim()
                ?.takeIf {
                    it.isNotBlank() &&
                        !it.equals(senderName, ignoreCase = true) &&
                        !it.contains("MARK ", ignoreCase = true)
                }
        } else {
            null
        }

        val style = NotificationCompat.MessagingStyle(userPerson)
            .setConversationTitle(cleanConvTitle)
            .setGroupConversation(isGroupConversation)

        val tailTurns = recentTurns.takeLast(4)
        if (tailTurns.isNotEmpty()) {
            tailTurns.forEach { turn ->
                val clean = turn.text.replace(Regex("<think>[\\s\\S]*?</think>"), "").trim()
                if (clean.isNotBlank()) {
                    val sender = if (turn.role.equals("user", true)) userPerson else markPerson
                    style.addMessage(clean, turn.timestamp, sender)
                }
            }
        }

        val lastTurnText = tailTurns.lastOrNull()?.text
            ?.replace(Regex("<think>[\\s\\S]*?</think>"), "")?.trim()
        if (latestMessage.isNotBlank() && latestMessage != lastTurnText) {
            style.addMessage(latestMessage, nowMs, markPerson)
        }

        if (!pendingUserEcho.isNullOrBlank()) {
            style.addMessage(pendingUserEcho, nowMs + 1, userPerson)
            style.addMessage("Thinking...", nowMs + 2, markPerson)
        }

        // Tap notification -> jump directly into linked list (if arrival store alert) or Mark's unified chat thread
        val openIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_SESSION_ID, effectiveSessionId)
            putExtra(EXTRA_STATION_ID, effectiveStation.stationId)
            if (!openListPath.isNullOrBlank()) {
                putExtra(EXTRA_OPEN_LIST_PATH, openListPath)
            } else {
                putExtra(EXTRA_OPEN_CHAT_DIRECT, true)
            }
        }
        val contentPendingIntent = PendingIntent.getActivity(
            context,
            effectiveSessionId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        // Inline Direct Reply RemoteInput -> routes directly to Mark
        val remoteInput = RemoteInput.Builder(KEY_TEXT_REPLY)
            .setLabel("Reply to Mark...")
            .build()

        val replyIntent = Intent(context, NotificationReplyReceiver::class.java).apply {
            putExtra(EXTRA_SESSION_ID, effectiveSessionId)
            putExtra(EXTRA_STATION_ID, effectiveStation.stationId)
        }
        val replyFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val replyPendingIntent = PendingIntent.getBroadcast(
            context,
            (effectiveSessionId + "_reply").hashCode(),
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
            .setSmallIcon(R.drawable.ic_stat_mark)
            .setColor(MARK_BRAND_ORANGE_ARGB)
            .setStyle(style)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setOnlyAlertOnce(pendingUserEcho != null)
            .setContentIntent(contentPendingIntent)
            .addAction(replyAction)
            .build()

        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(effectiveSessionId.hashCode(), notification)
    }
}
