package com.example.mark2.core

import android.content.Context
import android.text.format.DateFormat
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Shared time parsing and locale-aware formatting helper for schedule pickers
 * (onboarding shift hours, habit schedules, event creation, and automations).
 */
object ScheduleTimeFormatter {

    private val TIME_24H_REGEX = Regex("""^(\d{1,2}):(\d{2})$""")
    private val TIME_12H_REGEX = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(am|pm)$""", RegexOption.IGNORE_CASE)

    fun isDevice24Hour(context: Context): Boolean =
        runCatching { DateFormat.is24HourFormat(context) }.getOrDefault(false)

    fun formatCanonical24h(hour24: Int, minute: Int): String {
        val h = hour24.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        return String.format(Locale.US, "%02d:%02d", h, m)
    }

    fun formatTimeForDisplay(
        hour24: Int,
        minute: Int,
        is24Hour: Boolean,
        locale: Locale = Locale.getDefault()
    ): String {
        val h = hour24.coerceIn(0, 23)
        val m = minute.coerceIn(0, 59)
        return if (is24Hour) {
            String.format(Locale.US, "%02d:%02d", h, m)
        } else {
            val time = LocalTime.of(h, m)
            time.format(DateTimeFormatter.ofPattern("h:mm a", locale))
        }
    }

    fun parseTimeString(raw: String): Pair<Int, Int>? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null

        TIME_24H_REGEX.matchEntire(trimmed)?.let { m ->
            val hour = m.groupValues[1].toIntOrNull() ?: return null
            val minute = m.groupValues[2].toIntOrNull() ?: return null
            if (hour in 0..23 && minute in 0..59) {
                return hour to minute
            }
            return null
        }

        TIME_12H_REGEX.matchEntire(trimmed)?.let { m ->
            val hour12 = m.groupValues[1].toIntOrNull() ?: return null
            val minute = m.groupValues[2].ifEmpty { "0" }.toIntOrNull() ?: return null
            val amPm = m.groupValues[3].lowercase(Locale.US)
            if (hour12 !in 1..12 || minute !in 0..59) return null
            val hour24 = when {
                amPm == "am" && hour12 == 12 -> 0
                amPm == "pm" && hour12 != 12 -> hour12 + 12
                else -> hour12
            }
            return hour24 to minute
        }

        return null
    }

    fun formatTimeStringForDisplay(
        raw: String,
        is24Hour: Boolean,
        locale: Locale = Locale.getDefault()
    ): String {
        val parsed = parseTimeString(raw) ?: return raw.trim()
        return formatTimeForDisplay(parsed.first, parsed.second, is24Hour, locale)
    }

    /**
     * Canonical shift window string compatible with SchedulePhaseResolver.parseShiftWindow
     * (e.g., "9:00 AM - 5:00 PM").
     */
    fun formatShiftWindowCanonical(
        startHour: Int,
        startMinute: Int,
        endHour: Int,
        endMinute: Int
    ): String {
        val start = formatTimeForDisplay(startHour, startMinute, is24Hour = false, locale = Locale.US)
        val end = formatTimeForDisplay(endHour, endMinute, is24Hour = false, locale = Locale.US)
        return "$start - $end"
    }

    fun formatShiftWindowForDisplay(
        startHour: Int,
        startMinute: Int,
        endHour: Int,
        endMinute: Int,
        is24Hour: Boolean,
        locale: Locale = Locale.getDefault()
    ): String {
        val start = formatTimeForDisplay(startHour, startMinute, is24Hour, locale)
        val end = formatTimeForDisplay(endHour, endMinute, is24Hour, locale)
        return "$start – $end"
    }
}
