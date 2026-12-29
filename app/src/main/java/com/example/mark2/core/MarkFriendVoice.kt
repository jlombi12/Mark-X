package com.example.mark2.core

import java.time.Clock
import java.time.LocalDate
import java.util.Locale
import kotlin.math.abs

/**
 * Single-voice "texting one friend" notification & proactive check-in formatter.
 *
 * Rules:
 * - Warm, natural, concise phrasing — never robotic prefixes like "Verified brief attached:",
 *   "Chief of Staff proposal:", "Horizon Radar (N):", or raw bracketed tags.
 * - 100% grounded in verified vault/schedule inputs passed in by callers — never invents
 *   tasks, events, chores, or lists.
 */
object MarkFriendVoice {

    private fun pickVariant(seedKey: String, options: List<String>, clock: Clock = Clock.systemDefaultZone()): String {
        if (options.isEmpty()) return ""
        val daySeed = LocalDate.now(clock).toEpochDay()
        val idx = abs((seedKey.hashCode().toLong() + daySeed).toInt()) % options.size
        return options[idx]
    }

    fun formatStoreArrival(
        placeName: String,
        openItemCount: Int = 0,
        clock: Clock = Clock.systemDefaultZone()
    ): String {
        val cleanPlace = placeName.trim()
        if (cleanPlace.isBlank()) return ""
        val countTail = when {
            openItemCount == 1 -> " (1 item waiting)"
            openItemCount > 1 -> " ($openItemCount items on it)"
            else -> ""
        }
        return pickVariant(
            seedKey = "store_$cleanPlace",
            options = listOf(
                "Saw you pulled up to $cleanPlace — want your list?$countTail",
                "Looks like you're at $cleanPlace — want me to pull up your list?$countTail",
                "Hey, since you're at $cleanPlace, I've got your list ready whenever you want it$countTail."
            ),
            clock = clock
        )
    }

    fun formatHomeOffDayChores(
        dueChores: List<String>,
        clock: Clock = Clock.systemDefaultZone()
    ): String {
        val cleaned = dueChores.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (cleaned.isEmpty()) return ""
        val choreSummary = when (cleaned.size) {
            1 -> cleaned[0].replaceFirstChar { it.lowercase(Locale.US) }
            2 -> "${cleaned[0].replaceFirstChar { it.lowercase(Locale.US) }} and ${cleaned[1].replaceFirstChar { it.lowercase(Locale.US) }}"
            else -> "${cleaned[0].replaceFirstChar { it.lowercase(Locale.US) }}, ${cleaned[1].replaceFirstChar { it.lowercase(Locale.US) }}, and ${cleaned.size - 2} more"
        }
        return pickVariant(
            seedKey = "home_offday_${cleaned.joinToString()}",
            options = listOf(
                "You're off today and home, quick nudge on $choreSummary whenever you're ready.",
                "Home on an off day — whenever you feel like it, $choreSummary is up next.",
                "Welcome back home! Since you're off today, just a light nudge on $choreSummary when you have a minute."
            ),
            clock = clock
        )
    }

    fun formatArrivalReminder(
        placeName: String,
        reminderText: String,
        clock: Clock = Clock.systemDefaultZone()
    ): String {
        val cleanPlace = placeName.trim()
        val cleanReminder = reminderText.trim()
        if (cleanReminder.isBlank()) return ""
        if (cleanPlace.isBlank()) return formatFiredReminder(cleanReminder, "")
        return pickVariant(
            seedKey = "arrival_${cleanPlace}_$cleanReminder",
            options = listOf(
                "Saw you just got to $cleanPlace — quick reminder: $cleanReminder",
                "Hey, now that you're at $cleanPlace, don't forget: $cleanReminder",
                "You made it to $cleanPlace — here's your reminder to $cleanReminder"
            ),
            clock = clock
        )
    }

    fun formatMorningBriefFallback(
        todayShort: String,
        hasSchedule: Boolean,
        isOffDay: Boolean,
        shiftText: String,
        eventTitles: List<String>,
        taskTitles: List<String>,
        choreTitles: List<String>,
        clock: Clock = Clock.systemDefaultZone()
    ): String {
        val cleanEvents = eventTitles.map { it.trim() }.filter { it.isNotBlank() }
        val cleanTasks = taskTitles.map { it.trim() }.filter { it.isNotBlank() }
        val cleanChores = choreTitles.map { it.trim() }.filter { it.isNotBlank() }

        val opener = when {
            hasSchedule && isOffDay -> "Morning! Happy $todayShort — you're off today."
            hasSchedule && shiftText.isNotBlank() -> "Morning! You've got $shiftText on $todayShort."
            else -> "Morning! Happy $todayShort."
        }

        val parts = mutableListOf<String>()
        if (cleanEvents.isNotEmpty()) {
            val evText = if (cleanEvents.size == 1) {
                "\"${cleanEvents.first()}\" on your calendar"
            } else {
                "${cleanEvents.size} things on your calendar (starting with \"${cleanEvents.first()}\")"
            }
            parts.add(evText)
        }
        if (cleanTasks.isNotEmpty()) {
            val tText = if (cleanTasks.size == 1) {
                "1 task (\"${cleanTasks.first()}\")"
            } else {
                "${cleanTasks.size} tasks lined up"
            }
            parts.add(tText)
        }
        if (cleanChores.isNotEmpty()) {
            val cText = if (cleanChores.size == 1) {
                "1 chore (${cleanChores.first().lowercase(Locale.US)})"
            } else {
                "${cleanChores.size} chores on deck"
            }
            parts.add(cText)
        }

        val body = when (parts.size) {
            0 -> pickVariant(
                seedKey = "morning_clear_$todayShort",
                options = listOf(
                    "Your slate looks pretty open today.",
                    "Nothing pressing on your list yet — take the day at your own pace."
                ),
                clock = clock
            )
            1 -> "You've got ${parts[0]} today."
            2 -> "You've got ${parts[0]} and ${parts[1]} today."
            else -> "You've got ${parts[0]}, ${parts[1]}, and ${parts[2]} today."
        }
        return "$opener $body"
    }

    fun formatMealPlanCheck(
        totalPlanned: Int,
        clock: Clock = Clock.systemDefaultZone()
    ): String {
        val countPhrase = when (totalPlanned) {
            0 -> "nothing penciled in for meals yet"
            1 -> "just 1 meal penciled in"
            else -> "$totalPlanned meals penciled in"
        }
        return pickVariant(
            seedKey = "meal_check_$totalPlanned",
            options = listOf(
                "Hey, quick kitchen check — you've got $countPhrase. Want a few dinner ideas from what's on hand?",
                "Quick check on dinner this week — looks like $countPhrase so far. Reply if you want to plan a couple meals together."
            ),
            clock = clock
        )
    }

    fun formatUpcomingTaskNudge(taskTitle: String, scheduledTime: String): String {
        val cleanTitle = taskTitle.trim()
        val cleanTime = scheduledTime.trim()
        return "Quick heads-up — \"$cleanTitle\" is coming up at $cleanTime. Reply if you want me to check it off or push it."
    }

    fun formatUpcomingEventNudge(eventTitle: String, startTime: String, location: String = ""): String {
        val cleanTitle = eventTitle.trim()
        val cleanTime = startTime.trim()
        val locSuffix = if (location.isNotBlank()) " at ${location.trim()}" else ""
        return "Heads up — \"$cleanTitle\" starts at $cleanTime$locSuffix."
    }

    fun formatFiredReminder(title: String, body: String): String {
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        return when {
            cleanTitle.isBlank() && cleanBody.isBlank() -> "Quick reminder from earlier."
            cleanBody.isBlank() || cleanBody.equals(cleanTitle, ignoreCase = true) -> "Quick reminder — $cleanTitle"
            cleanTitle.isBlank() -> "Quick reminder — $cleanBody"
            else -> "Quick reminder — $cleanTitle: $cleanBody"
        }
    }

    fun formatProposalPitch(title: String, content: String, actionLabel: String): String {
        val cleanTitle = title.trim()
        val cleanContent = content.trim()
        val cleanAction = actionLabel.trim().ifBlank { "Approve" }
        return if (cleanContent.isNotBlank()) {
            "Quick thought: $cleanTitle. $cleanContent Tap $cleanAction below if you want me to handle it."
        } else {
            "Quick thought: $cleanTitle — tap $cleanAction below if you want me to handle it."
        }
    }

    fun formatProposalNotificationPreview(title: String, content: String): String {
        val cleanTitle = title.trim()
        val cleanContent = content.trim().take(90)
        return if (cleanContent.isNotBlank()) {
            "Quick thought on $cleanTitle — $cleanContent"
        } else {
            "Quick thought — $cleanTitle"
        }
    }

    fun formatHorizonRadarAlert(summaryLines: String): String {
        val clean = summaryLines.trim()
        if (clean.isBlank()) return ""
        return "Quick heads-up on what's coming up — $clean."
    }

    fun formatResearchReady(topic: String, summary: String): String {
        val cleanTopic = topic.trim().take(48)
        val cleanSummary = summary.trim().take(110)
        return if (cleanSummary.isNotBlank()) {
            "Put together your notes on $cleanTopic — $cleanSummary"
        } else {
            "Your notes on $cleanTopic are ready whenever you want a look."
        }
    }
}
