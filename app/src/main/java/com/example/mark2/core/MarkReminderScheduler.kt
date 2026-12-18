package com.example.mark2.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.TaskItem
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.TemporalCompass
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

data class ResolvedReminderTime(
    val fireAt: LocalDateTime,
    val dateIso: String,
    val timeHhmm: String,
    val displayTime12h: String,
    val wasPastBumped: Boolean = false,
    val isRelativeDuration: Boolean = false
)

object MarkReminderScheduler {

    private val hhmmFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.US)
    private val time12hFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("h:mm a", Locale.US)

    private val compoundDurationRegex = Regex(
        """\b(?:in\s+)?(\d+(?:\.\d+)?)\s*(?:hours?|hrs?|hr|h)\s*(?:and\s+)?(\d+)\s*(?:minutes?|mins?|min|m)\b""",
        RegexOption.IGNORE_CASE
    )
    private val halfHourRegex = Regex(
        """\b(?:in\s+)?(?:a\s+)?half\s+(?:an\s+)?hour\b""",
        RegexOption.IGNORE_CASE
    )
    private val anHourRegex = Regex(
        """\b(?:in\s+)?an?\s+hour\b""",
        RegexOption.IGNORE_CASE
    )
    private val aMinuteRegex = Regex(
        """\b(?:in\s+)?a\s+minute\b""",
        RegexOption.IGNORE_CASE
    )
    private val hoursOnlyRegex = Regex(
        """\b(?:in\s+)?(\d+(?:\.\d+)?)\s*(?:hours?|hrs?|hr|h)\b""",
        RegexOption.IGNORE_CASE
    )
    private val minutesOnlyRegex = Regex(
        """\b(?:in\s+)?(\d+(?:\.\d+)?)\s*(?:minutes?|mins?|min|m)\b""",
        RegexOption.IGNORE_CASE
    )
    private val secondsOnlyRegex = Regex(
        """\b(?:in\s+)?(\d+)\s*(?:seconds?|secs?|sec|s)\b""",
        RegexOption.IGNORE_CASE
    )
    private val clockTimeRegex = Regex(
        """\b(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)\b|\b(\d{1,2}):(\d{2})\b""",
        RegexOption.IGNORE_CASE
    )
    private val malformedTrailingZeroMinutesRegex = Regex("""\b(\d{1,2}):(\d{2})0+(?!\d)""")
    private val colonClockLikeRegex = Regex("""\b\d{1,2}:\d+""")
    private val explicitDayRegex = Regex(
        """\b(today|tonight|tomorrow|tmrw|next\s+\w+|mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?|\d{4}-\d{2}-\d{2}|\d{1,2}/\d{1,2}(?:/\d{2,4})?)\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Normalizes malformed extra trailing zeros in clock minutes (e.g. "1:000 PM" -> "1:00 PM",
     * "7:300am" -> "7:30am") prior to regex clock matching.
     */
    fun normalizeClockHint(raw: String): String =
        malformedTrailingZeroMinutesRegex.replace(raw) { m ->
            "${m.groupValues[1]}:${m.groupValues[2]}"
        }

    /**
     * Returns true if [whenHint] contains a colon-formatted clock pattern (like "1:75 PM" or "1:005 PM")
     * that still fails to parse into a valid hour/minute clock time after trailing-zero normalization.
     */
    fun hasUnparsedColonClockTime(whenHint: String): Boolean {
        val normalized = normalizeClockHint(whenHint.lowercase(Locale.US).trim())
        if (!colonClockLikeRegex.containsMatchIn(normalized)) return false
        val match = clockTimeRegex.find(normalized) ?: return true
        val h1 = match.groupValues[1].toIntOrNull()
        val m1 = match.groupValues[2].toIntOrNull() ?: 0
        val h2 = match.groupValues[4].toIntOrNull()
        val m2 = match.groupValues[5].toIntOrNull() ?: 0
        return if (h1 != null) {
            h1 !in 1..12 || m1 !in 0..59
        } else {
            h2 == null || h2 !in 0..23 || m2 !in 0..59
        }
    }

    /**
     * Extracts an explicit relative duration (e.g. "in 30 minutes", "30m", "in 1.5 hours", "1h 30m")
     * returning `(totalMinutes, matchedPhrase)` or `null` if no relative duration is present.
     */
    fun extractExplicitRelativeDuration(text: String): Pair<Long, String>? {
        val clean = text.trim()
        if (clean.isBlank()) return null

        compoundDurationRegex.find(clean)?.let { m ->
            val hrs = m.groupValues[1].toDoubleOrNull() ?: 0.0
            val mins = m.groupValues[2].toLongOrNull() ?: 0L
            val total = (hrs * 60.0).roundToLong() + mins
            if (total > 0L) return total to m.value.trim()
        }

        halfHourRegex.find(clean)?.let { m ->
            return 30L to m.value.trim()
        }

        hoursOnlyRegex.find(clean)?.let { m ->
            val hrs = m.groupValues[1].toDoubleOrNull() ?: 0.0
            val total = (hrs * 60.0).roundToLong()
            if (total > 0L) return total to m.value.trim()
        }

        anHourRegex.find(clean)?.let { m ->
            return 60L to m.value.trim()
        }

        minutesOnlyRegex.find(clean)?.let { m ->
            val mins = m.groupValues[1].toDoubleOrNull() ?: 0.0
            val total = mins.roundToLong()
            if (total > 0L) return total to m.value.trim()
        }

        aMinuteRegex.find(clean)?.let { m ->
            return 1L to m.value.trim()
        }

        secondsOnlyRegex.find(clean)?.let { m ->
            val secs = m.groupValues[1].toLongOrNull() ?: 0L
            if (secs > 0L) return ((secs + 59L) / 60L).coerceAtLeast(1L) to m.value.trim()
        }

        return null
    }

    /**
     * Deterministically resolves a reminder fire time:
     * 1. Relative durations FIRST ("in 30 minutes", "30m", "2h", "1 hour 30 minutes", "in 1.5 hours").
     * 2. Explicit clock times ("8pm", "8:30 AM", "20:00", "tomorrow 7am").
     * 3. Keyword / shift-aware fallbacks ("tonight", "morning", "when I get home").
     * 4. Past-time guard: NEVER returns a timestamp <= [now] (bumps past "tonight" to now + 30m,
     *    and bumps passed explicit clock/day-period times to tomorrow at that clock time).
     */
    fun resolveReminderTime(
        whenHint: String,
        title: String = "",
        now: LocalDateTime = LocalDateTime.now(),
        shiftForDate: ((LocalDate) -> String)? = null
    ): ResolvedReminderTime {
        val hintLower = normalizeClockHint(whenHint.lowercase(Locale.US).trim())
        val titleLower = normalizeClockHint(title.lowercase(Locale.US).trim())

        // 1. Deterministic relative duration parsing FIRST (before clock/keyword fallbacks)
        val hintRelative = extractExplicitRelativeDuration(hintLower)
        val hintHasExplicitClock = clockTimeRegex.containsMatchIn(hintLower)
        val hintIsGenericOrBlank = hintLower.isBlank() || hintLower == "tonight" || hintLower == "today"
        val relativeMatch = hintRelative ?: if (!hintHasExplicitClock && hintIsGenericOrBlank) {
            extractExplicitRelativeDuration(titleLower)
        } else {
            null
        }

        if (relativeMatch != null) {
            val offsetMins = relativeMatch.first.coerceAtLeast(1L)
            var fireAt = now.plusMinutes(offsetMins).withSecond(0).withNano(0)
            if (!fireAt.isAfter(now)) {
                fireAt = fireAt.plusMinutes(1L)
            }
            return ResolvedReminderTime(
                fireAt = fireAt,
                dateIso = fireAt.toLocalDate().toString(),
                timeHhmm = fireAt.format(hhmmFormatter),
                displayTime12h = fireAt.format(time12hFormatter),
                wasPastBumped = false,
                isRelativeDuration = true
            )
        }

        // 2. Resolve target date relative to [now]
        val dayToken = explicitDayRegex.find(hintLower)?.value
            ?: explicitDayRegex.find(titleLower)?.value
            ?: "today"
        var targetDate = resolveDateRelativeTo(dayToken, now.toLocalDate())

        // 3. Explicit clock times ("8pm", "8:30 AM", "20:00", "tomorrow 7am")
        val hintClock = clockTimeRegex.find(hintLower)
        val titleClock = if (hintClock == null) clockTimeRegex.find(titleLower) else null
        val activeClock = hintClock ?: titleClock

        if (activeClock != null) {
            val h1 = activeClock.groupValues[1].toIntOrNull()
            val m1 = activeClock.groupValues[2].toIntOrNull() ?: 0
            val mer = activeClock.groupValues[3].lowercase(Locale.US).replace(".", "")
            val h2 = activeClock.groupValues[4].toIntOrNull()
            val m2 = activeClock.groupValues[5].toIntOrNull() ?: 0
            var hour = h1 ?: h2 ?: 20
            val minute = if (h1 != null) m1 else m2
            if (mer == "pm" && hour in 1..11) hour += 12
            if (mer == "am" && hour == 12) hour = 0
            var totalMins = (hour.coerceIn(0, 23) * 60) + minute.coerceIn(0, 59)

            // If clock time came from "wake up for <event> at 8am", fire 60m earlier (7:00 AM)
            val isLeadTimeEvent = hintClock == null &&
                    Regex("""\b(wake up|get ready|prep|leave)\s+for\b""").containsMatchIn(titleLower)
            if (isLeadTimeEvent && totalMins >= 60) {
                totalMins -= 60
            }

            var fireAt = LocalDateTime.of(targetDate, LocalTime.of(totalMins / 60, totalMins % 60))
            var bumped = false
            while (!fireAt.isAfter(now)) {
                fireAt = fireAt.plusDays(1L)
                bumped = true
            }
            return ResolvedReminderTime(
                fireAt = fireAt,
                dateIso = fireAt.toLocalDate().toString(),
                timeHhmm = fireAt.format(hhmmFormatter),
                displayTime12h = fireAt.format(time12hFormatter),
                wasPastBumped = bumped,
                isRelativeDuration = false
            )
        }

        // 4. Keyword & shift-aware fallbacks
        val wantsPostShift = listOf("get home", "after shift", "post shift", "after work", "tonight", "night")
            .any { hintLower.contains(it) }
        val shiftWin = shiftForDate?.invoke(targetDate)?.let { TemporalCompass.parseShiftMinutes(it) }

        val resolvedTime: LocalTime = when {
            wantsPostShift && shiftWin != null && (
                    hintLower.contains("home") ||
                            hintLower.contains("shift") ||
                            hintLower.contains("work") ||
                            shiftWin.second <= shiftWin.first ||
                            shiftWin.second >= 20 * 60
                    ) -> {
                val wraps = shiftWin.second <= shiftWin.first
                val totalEndMin = (if (wraps) shiftWin.second + 1440 else shiftWin.second) + 30
                if (totalEndMin >= 1440) {
                    targetDate = targetDate.plusDays((totalEndMin / 1440).toLong())
                }
                val mod = totalEndMin % 1440
                LocalTime.of(mod / 60, mod % 60)
            }
            hintLower.contains("morning") -> LocalTime.of(8, 30)
            hintLower.contains("noon") -> LocalTime.of(12, 0)
            hintLower.contains("afternoon") -> LocalTime.of(14, 0)
            else -> LocalTime.of(20, 0)
        }

        var fireAt = LocalDateTime.of(targetDate, resolvedTime)
        var bumped = false
        if (!fireAt.isAfter(now)) {
            bumped = true
            val isTonightOrGenericToday = targetDate == now.toLocalDate() && (
                    hintLower.isBlank() ||
                            hintLower.contains("tonight") ||
                            hintLower.contains("night") ||
                            hintLower == "today" ||
                            hintLower.contains("evening")
                    )
            if (isTonightOrGenericToday) {
                fireAt = now.plusMinutes(30L).withSecond(0).withNano(0)
                if (!fireAt.isAfter(now)) {
                    fireAt = fireAt.plusMinutes(1L)
                }
            } else {
                while (!fireAt.isAfter(now)) {
                    fireAt = fireAt.plusDays(1L)
                }
            }
        }

        return ResolvedReminderTime(
            fireAt = fireAt,
            dateIso = fireAt.toLocalDate().toString(),
            timeHhmm = fireAt.format(hhmmFormatter),
            displayTime12h = fireAt.format(time12hFormatter),
            wasPastBumped = bumped,
            isRelativeDuration = false
        )
    }

    /**
     * Formats a fired reminder notification/message cleanly without duplicating identical title & body.
     */
    fun formatFiredReminderText(title: String, body: String): String {
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        return when {
            cleanTitle.isBlank() && cleanBody.isBlank() -> "⏰ Reminder"
            cleanBody.isBlank() || cleanBody.equals(cleanTitle, ignoreCase = true) -> "⏰ $cleanTitle"
            cleanTitle.isBlank() -> "⏰ $cleanBody"
            else -> "⏰ $cleanTitle: $cleanBody"
        }
    }

    private fun resolveDateRelativeTo(rawDaySpec: String, baseDate: LocalDate): LocalDate {
        val clean = rawDaySpec.trim().replace("\"", "")
        if (clean.isBlank() || clean.equals("today", ignoreCase = true) || clean.equals("tonight", ignoreCase = true)) {
            return baseDate
        }
        if (clean.equals("tomorrow", ignoreCase = true) || clean.equals("tmrw", ignoreCase = true)) {
            return baseDate.plusDays(1L)
        }
        if (clean.matches(Regex("""\d{4}-\d{2}-\d{2}"""))) {
            runCatching { return LocalDate.parse(clean) }
        }
        val slashMatch = Regex("""^(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?$""").find(clean)
        if (slashMatch != null) {
            val month = slashMatch.groupValues[1].toIntOrNull()
            val day = slashMatch.groupValues[2].toIntOrNull()
            val yrRaw = slashMatch.groupValues[3]
            if (month != null && day != null) {
                val year = when {
                    yrRaw.length == 4 -> yrRaw.toInt()
                    yrRaw.length == 2 -> 2000 + yrRaw.toInt()
                    else -> baseDate.year
                }
                runCatching { return LocalDate.of(year, month, day) }
            }
        }

        val isNextWeek = clean.startsWith("next ", ignoreCase = true)
        val dayToken = clean.removePrefix("next ").removePrefix("Next ").trim().take(3).lowercase(Locale.US)
        val targetDow = when (dayToken) {
            "mon" -> DayOfWeek.MONDAY
            "tue" -> DayOfWeek.TUESDAY
            "wed" -> DayOfWeek.WEDNESDAY
            "thu" -> DayOfWeek.THURSDAY
            "fri" -> DayOfWeek.FRIDAY
            "sat" -> DayOfWeek.SATURDAY
            "sun" -> DayOfWeek.SUNDAY
            else -> null
        }
        if (targetDow != null) {
            val range = if (isNextWeek) 7L..13L else 0L..6L
            for (offset in range) {
                val candidate = baseDate.plusDays(offset)
                if (candidate.dayOfWeek == targetDow) return candidate
            }
        }
        return baseDate
    }

    fun scheduleAlertsForUpcomingItems(
        context: Context,
        tasks: List<TaskItem>,
        events: List<CalendarEventItem>
    ) {
        val now = System.currentTimeMillis()
        val windowEnd = now + 24L * 60L * 60L * 1000L // Next 24 hours

        // 1. Timed tasks (fires 10 minutes before scheduledTime)
        tasks.filter { !it.completed && !it.isBenched && it.scheduledDate.isNotBlank() && it.scheduledTime.isNotBlank() }
            .forEach { task ->
                val triggerAt = parseDateTimeMillis(task.scheduledDate, task.scheduledTime) ?: return@forEach
                val alertTime = (triggerAt - 10L * 60L * 1000L).coerceAtLeast(now + 5_000L)
                if (triggerAt in now..windowEnd) {
                    scheduleAlarm(
                        context = context,
                        alarmKey = "task_${task.title}_${task.scheduledDate}_${task.scheduledTime}",
                        triggerAtMillis = alertTime,
                        station = MarkStation.OPS,
                        message = "Heads up — \"${task.title}\" is coming up at ${task.scheduledTime}. Reply here if you want me to check it off or push it."
                    )
                }
            }

        // 2. Timed calendar events (fires 15 minutes before startTime)
        events.filter { !it.allDay && it.date.isNotBlank() && it.startTime.isNotBlank() }
            .forEach { ev ->
                val triggerAt = parseDateTimeMillis(ev.date, ev.startTime) ?: return@forEach
                val alertTime = (triggerAt - 15L * 60L * 1000L).coerceAtLeast(now + 5_000L)
                if (triggerAt in now..windowEnd) {
                    val locSuffix = if (ev.location.isNotBlank()) " at ${ev.location}" else ""
                    scheduleAlarm(
                        context = context,
                        alarmKey = "event_${ev.title}_${ev.date}_${ev.startTime}",
                        triggerAtMillis = alertTime,
                        station = MarkStation.OPS,
                        message = "Reminder: \"${ev.title}\" starts at ${ev.startTime}$locSuffix."
                    )
                }
            }
    }

    fun scheduleAlarm(
        context: Context,
        alarmKey: String,
        triggerAtMillis: Long,
        station: MarkStation,
        message: String
    ) {
        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, ReminderAlarmReceiver::class.java).apply {
            putExtra(ReminderAlarmReceiver.EXTRA_ALERT_MESSAGE, message)
            putExtra(ReminderAlarmReceiver.EXTRA_STATION_ID, station.stationId)
            putExtra(ReminderAlarmReceiver.EXTRA_SESSION_ID, station.sessionFileName)
        }
        val pi = PendingIntent.getBroadcast(
            context,
            alarmKey.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val canUseExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else true

        if (canUseExact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAtMillis, pi)
        }
    }

    private fun parseDateTimeMillis(dateStr: String, timeStr: String): Long? {
        val dateFormats = listOf("yyyy-MM-dd", "MM/dd/yyyy")
        val timeFormats = listOf("h:mm a", "hh:mm a", "H:mm", "HH:mm")
        for (df in dateFormats) {
            for (tf in timeFormats) {
                val parsed = runCatching {
                    SimpleDateFormat("$df $tf", Locale.US).apply { isLenient = false }
                        .parse("${dateStr.trim()} ${timeStr.trim()}")?.time
                }.getOrNull()
                if (parsed != null) return parsed
            }
        }
        return null
    }
}