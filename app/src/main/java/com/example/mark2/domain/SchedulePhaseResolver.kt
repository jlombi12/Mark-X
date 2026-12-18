package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Calendar
import java.util.Locale

enum class DayPhase {
    SLEEP_WINDOW,
    MORNING_WINDOW,
    PRE_SHIFT_RAMP,
    ACTIVE_SHIFT,
    POST_SHIFT_WIND_DOWN,
    OFF_DAY_MORNING,
    OFF_DAY_AFTERNOON,
    OFF_DAY_EVENING
}

data class ResolvedScheduleState(
    val phase: DayPhase,
    val logicalDayShort: String,
    val isSpilloverFromYesterday: Boolean,
    val uiGreeting: String,
    val compactCompassLine: String,
    val phaseBadgeLabel: String = "",
    val activeShiftText: String = "Off",
    val isOverrideActive: Boolean = false,
    val logicalDate: LocalDate = LocalDate.now()
)

object SchedulePhaseResolver {

    private val shiftRegex = Regex(
        """(\d{1,2})(?::(\d{2}))?\s*(am|pm)\s*[-–to]+\s*(\d{1,2})(?::(\d{2}))?\s*(am|pm)""",
        RegexOption.IGNORE_CASE
    )

    fun parseShiftWindow(rawShift: String?): Pair<Int, Int>? {
        if (rawShift.isNullOrBlank()) return null
        val match = shiftRegex.find(rawShift.trim()) ?: return null

        val sHour = match.groupValues[1].toIntOrNull() ?: return null
        val sMin = match.groupValues[2].toIntOrNull() ?: 0
        val sAmPm = match.groupValues[3].lowercase(Locale.US)

        val eHour = match.groupValues[4].toIntOrNull() ?: return null
        val eMin = match.groupValues[5].toIntOrNull() ?: 0
        val eAmPm = match.groupValues[6].lowercase(Locale.US)

        val startMin = toMinutesOfDay(sHour, sMin, sAmPm)
        var endMin = toMinutesOfDay(eHour, eMin, eAmPm)
        if (endMin <= startMin) endMin += 1440
        return startMin to endMin
    }

    private fun toMinutesOfDay(hour12: Int, minute: Int, amPm: String): Int {
        val h24 = when {
            amPm == "am" && hour12 == 12 -> 0
            amPm == "pm" && hour12 != 12 -> hour12 + 12
            else -> hour12
        }
        return (h24 * 60) + minute
    }

    private fun extractUserPhasePreferences(
        phase: DayPhase,
        preferencesFile: File = MarkConfig.PREFERENCES_FILE
    ): Pair<String?, String?> {
        if (!preferencesFile.exists()) return null to null
        val content = runCatching { com.example.mark2.data.VaultFileStore.readTextSafe(preferencesFile) }.getOrDefault("")
        val lineRegex = Regex(
            """-\s*(?:phase\s*rule\s*)?\[${Regex.escape(phase.name)}]\s*[:\-]?\s*(.+)""",
            RegexOption.IGNORE_CASE
        )
        val rawRule = lineRegex.find(content)?.groupValues?.get(1)?.trim() ?: return null to null

        val customGreeting = Regex("""greeting\s*:\s*([^|\n]+)""", RegexOption.IGNORE_CASE)
            .find(rawRule)?.groupValues?.get(1)?.trim()
        val customDirective = Regex("""directive\s*:\s*([^|\n]+)""", RegexOption.IGNORE_CASE)
            .find(rawRule)?.groupValues?.get(1)?.trim()
            ?: if (customGreeting == null) rawRule else null

        return customGreeting to customDirective
    }

    private fun extractUserNameFromVault(): String? {
        val file = MarkConfig.USER_INFO_FILE
        if (!file.exists()) return null
        val text = runCatching { com.example.mark2.data.VaultFileStore.readTextSafe(file) }.getOrDefault("")
        val match = Regex("""(?:name|preferred_name)\s*:\s*([A-Za-z]+)""", RegexOption.IGNORE_CASE).find(text)
        return match?.groupValues?.get(1)?.trim()?.takeIf { it.isNotBlank() }
    }

    fun resolveCurrentPhase(
        workSchedule: Map<String, String>,
        now: Calendar = Calendar.getInstance(),
        scheduleOverrides: Map<String, String> = emptyMap()
    ): ResolvedScheduleState {
        val dayFmt = SimpleDateFormat("EEE", Locale.US)
        val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        val wallToday = LocalDate.of(
            now.get(Calendar.YEAR),
            now.get(Calendar.MONTH) + 1,
            now.get(Calendar.DAY_OF_MONTH)
        )
        val todayShort = dayFmt.format(now.time)
        val todayIso = isoFmt.format(now.time)

        val yestCal = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val yesterdayShort = dayFmt.format(yestCal.time)
        val yesterdayIso = isoFmt.format(yestCal.time)

        val curMin = now.get(Calendar.HOUR_OF_DAY) * 60 + now.get(Calendar.MINUTE)
        val curMinFromYesterday = curMin + 1440

        val yestOverride = scheduleOverrides[yesterdayIso]
        val yestShiftText = yestOverride ?: workSchedule[yesterdayShort] ?: "Off"
        val yestWindow = parseShiftWindow(yestShiftText)

        val todayOverride = scheduleOverrides[todayIso]
        val todayShiftText = todayOverride ?: workSchedule[todayShort] ?: "Off"
        val todayWindow = parseShiftWindow(todayShiftText)

        var resolvedPhase = DayPhase.MORNING_WINDOW
        var logicalDay = todayShort
        var isSpillover = false
        var defaultGreetingPrefix = "Hello"
        var activeShift = todayShiftText
        var overrideActive = todayOverride != null

        // 1. Check yesterday's late-night / cross-midnight shift spillover (only if shift ended >= 10:00 PM)
        if (yestWindow != null && yestWindow.second >= 22 * 60) {
            val (yStart, yEnd) = yestWindow
            val windDownEnd = yEnd + 120 // 2-hour post-shift wind-down (e.g. 1:01 AM - 3:00 AM)

            // Cap post-shift sleep so it NEVER bleeds past 8:00 AM or within 2h of today's shift start
            val todayWakeCap = if (todayWindow != null) {
                minOf(1440 + (todayWindow.first - 120).coerceAtLeast(300), 1440 + 8 * 60)
            } else {
                1440 + 8 * 60
            }
            val sleepEnd = minOf(windDownEnd + 300, todayWakeCap)

            when (curMinFromYesterday) {
                in yStart..yEnd -> {
                    resolvedPhase = DayPhase.ACTIVE_SHIFT
                    logicalDay = yesterdayShort
                    isSpillover = true
                    activeShift = yestShiftText
                    overrideActive = yestOverride != null
                    defaultGreetingPrefix = "On shift"
                }
                in (yEnd + 1)..windDownEnd -> {
                    resolvedPhase = DayPhase.POST_SHIFT_WIND_DOWN
                    logicalDay = yesterdayShort
                    isSpillover = true
                    activeShift = yestShiftText
                    overrideActive = yestOverride != null
                    defaultGreetingPrefix = "Winding down"
                }
                in (windDownEnd + 1)..sleepEnd -> {
                    resolvedPhase = DayPhase.SLEEP_WINDOW
                    logicalDay = todayShort
                    isSpillover = false
                    defaultGreetingPrefix = if (curMin < 300) "Late night" else "Early morning"
                }
            }
        }

        // 2. If not handled by yesterday's active/wind-down/sleep window, resolve today's workday or off-day
        val handledByYestSleep = resolvedPhase == DayPhase.SLEEP_WINDOW && !isSpillover && curMin < 480
        if (!isSpillover && !handledByYestSleep) {
            if (todayWindow != null) {
                val (tStart, tEnd) = todayWindow
                val preShiftStart = (tStart - 120).coerceAtLeast(0)
                val sleepNightStart = if (tEnd < 22 * 60) maxOf(tEnd + 150, 22 * 60 + 30) else tEnd + 120

                when {
                    curMin < 300 && tStart >= 480 -> {
                        resolvedPhase = DayPhase.SLEEP_WINDOW
                        defaultGreetingPrefix = "Late night"
                    }
                    curMin < preShiftStart -> {
                        resolvedPhase = DayPhase.MORNING_WINDOW
                        defaultGreetingPrefix = if (curMin < 420) "Early morning" else "Good morning"
                    }
                    curMin in preShiftStart until tStart -> {
                        resolvedPhase = DayPhase.PRE_SHIFT_RAMP
                        defaultGreetingPrefix = if (curMin < 720) "Good morning" else "Pre-shift"
                    }
                    curMin in tStart..tEnd -> {
                        resolvedPhase = DayPhase.ACTIVE_SHIFT
                        defaultGreetingPrefix = "On shift"
                    }
                    curMin in (tEnd + 1)..sleepNightStart -> {
                        resolvedPhase = DayPhase.POST_SHIFT_WIND_DOWN
                        defaultGreetingPrefix = if (curMin < 1320) "Good evening" else "Winding down"
                    }
                    else -> {
                        resolvedPhase = DayPhase.SLEEP_WINDOW
                        defaultGreetingPrefix = "Late night"
                    }
                }
            } else {
                // 3. Off-day: clean, predictable local-clock phases
                when (curMin) {
                    in 0..299 -> {
                        resolvedPhase = DayPhase.SLEEP_WINDOW
                        defaultGreetingPrefix = "Late night"
                    }
                    in 300..479 -> {
                        resolvedPhase = DayPhase.OFF_DAY_MORNING
                        defaultGreetingPrefix = "Early morning"
                    }
                    in 480..719 -> {
                        resolvedPhase = DayPhase.OFF_DAY_MORNING
                        defaultGreetingPrefix = "Good morning"
                    }
                    in 720..1019 -> {
                        resolvedPhase = DayPhase.OFF_DAY_AFTERNOON
                        defaultGreetingPrefix = "Good afternoon"
                    }
                    in 1020..1379 -> {
                        resolvedPhase = DayPhase.OFF_DAY_EVENING
                        defaultGreetingPrefix = "Good evening"
                    }
                    else -> {
                        resolvedPhase = DayPhase.SLEEP_WINDOW
                        defaultGreetingPrefix = "Late night"
                    }
                }
            }
        }

        // 4:00 AM logical day rollover: 00:00–03:59 AM (or active post-midnight shift spillover)
        // stays anchored to yesterday so midnight cleanly closes out the prior day.
        val isBeforeLogicalRollover = isSpillover || curMin < 240
        val resolvedLogicalDate = if (isBeforeLogicalRollover) wallToday.minusDays(1) else wallToday
        if (isBeforeLogicalRollover) {
            logicalDay = yesterdayShort
        }

        val badgeLabel = when (resolvedPhase) {
            DayPhase.SLEEP_WINDOW -> "LATE NIGHT"
            DayPhase.MORNING_WINDOW -> "MORNING WINDOW"
            DayPhase.PRE_SHIFT_RAMP -> "PRE-SHIFT RAMP"
            DayPhase.ACTIVE_SHIFT -> "ACTIVE SHIFT"
            DayPhase.POST_SHIFT_WIND_DOWN -> "POST-SHIFT WIND-DOWN"
            DayPhase.OFF_DAY_MORNING -> "OFF-DAY MORNING"
            DayPhase.OFF_DAY_AFTERNOON -> "OFF-DAY AFTERNOON"
            DayPhase.OFF_DAY_EVENING -> "OFF-DAY EVENING"
        }

        val (customGreeting, customDirective) = extractUserPhasePreferences(resolvedPhase)
        val userName = extractUserNameFromVault()
        val baseGreeting = customGreeting ?: defaultGreetingPrefix
        val uiGreeting = if (!userName.isNullOrBlank() && !baseGreeting.contains(userName, true)) {
            "$baseGreeting, $userName."
        } else {
            "${baseGreeting.trimEnd('.')}."
        }

        val compactCompassLine = buildString {
            append("Current Phase: `${resolvedPhase.name}` (Logical Day: $logicalDay)")
            if (overrideActive) append(" [Schedule Override: $activeShift]")
            if (!customDirective.isNullOrBlank()) {
                append(" | User Phase Preference: $customDirective")
            }
        }

        return ResolvedScheduleState(
            phase = resolvedPhase,
            logicalDayShort = logicalDay,
            isSpilloverFromYesterday = isSpillover,
            uiGreeting = uiGreeting,
            compactCompassLine = compactCompassLine,
            phaseBadgeLabel = badgeLabel,
            activeShiftText = activeShift,
            isOverrideActive = overrideActive,
            logicalDate = resolvedLogicalDate
        )
    }
}