package com.example.mark2.domain

import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.CoachTelemetrySnapshot
import com.example.mark2.data.DailyWellnessCheckIn
import com.example.mark2.data.FridgePostIt
import com.example.mark2.data.FridgePostItsData
import com.example.mark2.data.HealthSnapshot
import com.example.mark2.data.InventoryZoneItem
import com.example.mark2.data.TaskItem
import java.time.LocalDate
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.UUID
import kotlin.random.Random

/**
 * Parsed inventory item that carries an expiration or use-soon cue.
 */
data class ExpiringInventoryItem(
    val item: InventoryZoneItem,
    val cleanName: String,
    val urgencyLabel: String,
    val daysRemaining: Int
)

/**
 * Structured representation of a parsed line in the active meal plan.
 */
data class ParsedMealPlanItem(
    val rawLine: String,
    val title: String,
    val slotLabel: String, // "Dinner" | "Breakfast" | "Meal"
    val dayHint: String?,  // e.g. "Mon", "Tue", ...
    val isCooked: Boolean
)

/**
 * Pure Kotlin deterministic analyzer for Kitchen inventory expiration cues and meal plan lines.
 */
object KitchenInventoryAnalyzer {

    private val isoDateRegex = Regex(
        """(?:\b(?:exp(?:ires?)?|use\s*by|best\s*by|sell\s*by)\b[:\s-]*)?(\d{4}-\d{2}-\d{2})""",
        RegexOption.IGNORE_CASE
    )
    private val slashDateRegex = Regex(
        """(?:\b(?:exp(?:ires?)?|use\s*by|best\s*by|sell\s*by)\b[:\s-]*|[\[(]\s*)(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?\s*[)\]]?""",
        RegexOption.IGNORE_CASE
    )
    private val relativeDaysRegex = Regex(
        """(?:\b(?:exp(?:ires?)?|in|use\s*in)\s*)?(\d+)\s*(?:d\b|days?\b)""",
        RegexOption.IGNORE_CASE
    )
    private val urgentKeywordRegex = Regex(
        """\b(use\s*soon|eat\s*soon|expiring(?:\s*soon)?|use\s*today|eat\s*today|expires?\s*today|tomorrow)\b""",
        RegexOption.IGNORE_CASE
    )
    private val metadataTagStripRegex = Regex(
        """\s*[\[(][^)\]]*(?:exp|use\s*by|best\s*by|sell\s*by|use\s*soon|eat\s*soon|today|tomorrow|\d{4}-\d{2}-\d{2}|\d{1,2}/\d{1,2}|\d+\s*d(?:ays?)?)[^)\]]*[\])]""",
        RegexOption.IGNORE_CASE
    )
    private val dayPrefixRegex = Regex(
        """^(Mon|Tue|Wed|Thu|Fri|Sat|Sun)(?:day|sday|nesday|rsday|urday)?\s*[:\-–]\s*(.+)$""",
        RegexOption.IGNORE_CASE
    )

    fun findExpiringSoon(
        items: List<InventoryZoneItem>,
        today: LocalDate = LocalDate.now(),
        horizonDays: Int = 3
    ): List<ExpiringInventoryItem> {
        val result = mutableListOf<ExpiringInventoryItem>()
        for (item in items) {
            if (item.checked) continue
            val raw = item.name.trim()
            if (raw.isBlank()) continue

            val daysRemaining = extractDaysUntilExpiry(raw, today) ?: continue
            if (daysRemaining > horizonDays) continue

            val urgencyLabel = when {
                daysRemaining < 0 -> "Check today"
                daysRemaining == 0 -> "Today"
                daysRemaining == 1 -> "Tomorrow"
                else -> "In ${daysRemaining}d"
            }

            val cleanName = raw
                .replace(metadataTagStripRegex, "")
                .replace(Regex("""\s*[-•|]\s*(?:exp(?:ires?)?|use\s*by|best\s*by|sell\s*by|use\s*soon|eat\s*soon).*$""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s+"""), " ")
                .trim()
                .ifBlank { raw }

            result.add(
                ExpiringInventoryItem(
                    item = item,
                    cleanName = cleanName,
                    urgencyLabel = urgencyLabel,
                    daysRemaining = daysRemaining
                )
            )
        }
        return result.sortedWith(compareBy<ExpiringInventoryItem> { it.daysRemaining }.thenBy { it.cleanName.lowercase(Locale.US) })
    }

    private fun extractDaysUntilExpiry(raw: String, today: LocalDate): Int? {
        isoDateRegex.find(raw)?.let { match ->
            val parsed = runCatching { LocalDate.parse(match.groupValues[1]) }.getOrNull()
            if (parsed != null) {
                return ChronoUnit.DAYS.between(today, parsed).toInt()
            }
        }

        slashDateRegex.find(raw)?.let { match ->
            val month = match.groupValues[1].toIntOrNull()
            val day = match.groupValues[2].toIntOrNull()
            val rawYear = match.groupValues[3].toIntOrNull()
            if (month != null && day != null && month in 1..12 && day in 1..31) {
                val resolvedYear = when {
                    rawYear == null -> {
                        val candidate = runCatching { LocalDate.of(today.year, month, day) }.getOrNull()
                        if (candidate != null && ChronoUnit.DAYS.between(today, candidate) < -60) {
                            today.year + 1
                        } else {
                            today.year
                        }
                    }
                    rawYear < 100 -> 2000 + rawYear
                    else -> rawYear
                }
                val parsed = runCatching { LocalDate.of(resolvedYear, month, day) }.getOrNull()
                if (parsed != null) {
                    return ChronoUnit.DAYS.between(today, parsed).toInt()
                }
            }
        }

        urgentKeywordRegex.find(raw)?.let { match ->
            val kw = match.groupValues[1].lowercase(Locale.US)
            return when {
                kw.contains("today") -> 0
                kw.contains("tomorrow") -> 1
                else -> 2
            }
        }

        relativeDaysRegex.find(raw)?.let { match ->
            val days = match.groupValues[1].toIntOrNull()
            if (days != null && days in 0..14) {
                return days
            }
        }

        return null
    }

    fun parseMealPlan(mealPlanText: String): List<ParsedMealPlanItem> {
        if (mealPlanText.isBlank()) return emptyList()
        val parsed = mutableListOf<ParsedMealPlanItem>()
        for (line in mealPlanText.lines()) {
            val trimmed = line.trim()
            if (!trimmed.startsWith("- [")) continue
            val isCooked = trimmed.startsWith("- [x]", ignoreCase = true)
            var body = trimmed
                .removePrefix("- [x]")
                .removePrefix("- [X]")
                .removePrefix("- [ ]")
                .trim()
            if (body.isBlank()) continue

            // Strip legacy pipe metadata if present
            body = body.replace(Regex("""\s*\|\s*id:.*$""", RegexOption.IGNORE_CASE), "").trim()

            var slotLabel = "Dinner"
            when {
                body.contains("(Breakfast)", ignoreCase = true) || body.startsWith("[breakfast]", ignoreCase = true) -> {
                    slotLabel = "Breakfast"
                }
                body.contains("(Dinner)", ignoreCase = true) || body.startsWith("[dinner]", ignoreCase = true) -> {
                    slotLabel = "Dinner"
                }
                body.contains("(Lunch)", ignoreCase = true) -> {
                    slotLabel = "Lunch"
                }
            }

            body = body
                .replace(Regex("""^\[(dinner|breakfast|lunch)]\s*""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s*\((dinner|breakfast|lunch)\)\s*$""", RegexOption.IGNORE_CASE), "")
                .trim()

            var dayHint: String? = null
            dayPrefixRegex.find(body)?.let { dm ->
                dayHint = dm.groupValues[1].lowercase(Locale.US)
                    .replaceFirstChar { it.titlecase(Locale.US) }
                body = dm.groupValues[2].trim()
            }

            if (body.isNotBlank()) {
                parsed.add(
                    ParsedMealPlanItem(
                        rawLine = trimmed,
                        title = body,
                        slotLabel = slotLabel,
                        dayHint = dayHint,
                        isCooked = isCooked
                    )
                )
            }
        }
        return parsed
    }
}

/**
 * Read-only local context snapshot passed into [FridgePostItEngine] so Post-Its react
 * organically to real vault state with zero LLM inference calls.
 */
data class FridgePostItContext(
    val inventoryItems: List<InventoryZoneItem> = emptyList(),
    val mealPlanText: String = "",
    val healthSnapshot: HealthSnapshot = HealthSnapshot(),
    val coachTelemetry: CoachTelemetrySnapshot = CoachTelemetrySnapshot(),
    val todayWellness: DailyWellnessCheckIn = DailyWellnessCheckIn(),
    val workSchedule: Map<String, String> = emptyMap(),
    val scheduleOverrides: Map<String, String> = emptyMap(),
    val activeTasks: List<TaskItem> = emptyList(),
    val calendarEvents: List<CalendarEventItem> = emptyList(),
    val odysseusBriefsCount: Int = 0,
    val editorialQueueCount: Int = 0
)

/**
 * Lightweight, deterministic (zero-LLM) engine managing random-encounter agent Post-Its
 * on the Kitchen refrigerator door (`10_System/state/fridge_postits.json`).
 *
 * Guarantees:
 * - Natural 48-hour expiry + one-time gentle tidy notice when an undismissed note expires.
 * - Randomized cooldown of 6 to 18 hours between eligibility rolls.
 * - Low-probability roll (~26%) so quiet 1-2 day stretches happen organically.
 * - Hard caps: max 2 new notes per calendar day, max 2 active notes on the fridge at once.
 */
object FridgePostItEngine {

    const val NOTE_TTL_MS: Long = 48L * 60L * 60L * 1000L
    const val MIN_COOLDOWN_MS: Long = 6L * 60L * 60L * 1000L
    const val MAX_COOLDOWN_MS: Long = 18L * 60L * 60L * 1000L
    const val DROP_PROBABILITY: Double = 0.26
    const val MAX_NEW_PER_DAY: Int = 2
    const val MAX_ACTIVE_NOTES: Int = 2

    data class EvaluationResult(
        val data: FridgePostItsData,
        val changed: Boolean
    )

    private data class AgentCandidate(
        val agentId: String,
        val agentLabel: String,
        val accentKey: String,
        val messages: List<String>
    )

    /**
     * Derives a reproducible randomized cooldown in `[6h, 18h]` from [lastRollAtEpochMs],
     * eliminating extra persistence fields while keeping visit cadence genuinely varied.
     */
    fun cooldownWindowMsFor(lastRollAtEpochMs: Long): Long {
        if (lastRollAtEpochMs <= 0L) return 0L
        val span = (MAX_COOLDOWN_MS - MIN_COOLDOWN_MS) + 1L
        val seeded = Random(lastRollAtEpochMs xor 0x517CC1B727220A95L)
        return MIN_COOLDOWN_MS + seeded.nextLong(span)
    }

    fun evaluateOnVisit(
        current: FridgePostItsData,
        context: FridgePostItContext,
        nowMs: Long = System.currentTimeMillis(),
        today: LocalDate = LocalDate.now(),
        random: Random = Random.Default
    ): EvaluationResult {
        val todayIso = today.toString()

        // 1. Prune expired notes (48h default lifetime) & detect natural expiry tidy-up
        var naturallyExpiredCount = 0
        val survivingNotes = mutableListOf<FridgePostIt>()
        for (note in current.notes) {
            val isExpired = note.expiresAtEpochMs <= nowMs
            if (isExpired) {
                if (!note.dismissed) {
                    naturallyExpiredCount++
                }
            } else {
                survivingNotes.add(note)
            }
        }

        val prunedChanged = survivingNotes.size != current.notes.size
        val nextTidyNotice = when {
            naturallyExpiredCount == 1 ->
                "Sous Chef cleared an old note from the fridge to keep things tidy."
            naturallyExpiredCount > 1 ->
                "Sous Chef cleared a few old notes from the fridge to keep things tidy."
            else -> current.lastTidyNotice
        }

        // Reset daily creation counter on new calendar day
        val isNewDay = current.lastRollIsoDate != todayIso
        var createdTodayCount = if (isNewDay) 0 else current.createdTodayCount

        // 2. Check randomized 6-18h cooldown since last roll
        val requiredCooldown = cooldownWindowMsFor(current.lastRollAtEpochMs)
        val cooldownElapsed = current.lastRollAtEpochMs <= 0L || (nowMs - current.lastRollAtEpochMs) >= requiredCooldown

        if (!cooldownElapsed) {
            val updated = current.copy(
                notes = survivingNotes,
                lastTidyNotice = nextTidyNotice
            )
            return EvaluationResult(updated, changed = prunedChanged || nextTidyNotice != current.lastTidyNotice)
        }

        // Cooldown has elapsed: advance roll timestamp regardless of whether a note spawns
        val activeNotes = survivingNotes.filter { !it.dismissed }

        if (activeNotes.size >= MAX_ACTIVE_NOTES || createdTodayCount >= MAX_NEW_PER_DAY) {
            val updated = current.copy(
                notes = survivingNotes,
                lastRollAtEpochMs = nowMs,
                createdTodayCount = createdTodayCount,
                lastRollIsoDate = todayIso,
                lastTidyNotice = nextTidyNotice
            )
            return EvaluationResult(updated, changed = true)
        }

        // 3. Low-probability random encounter roll (~26%)
        val shouldSpawn = random.nextDouble() < DROP_PROBABILITY
        if (!shouldSpawn) {
            val updated = current.copy(
                notes = survivingNotes,
                lastRollAtEpochMs = nowMs,
                createdTodayCount = createdTodayCount,
                lastRollIsoDate = todayIso,
                lastTidyNotice = nextTidyNotice
            )
            return EvaluationResult(updated, changed = true)
        }

        // 4. Pick a context-aware agent one-liner (preferring an agent not currently on the door)
        val newNote = buildContextAwareNote(
            context = context,
            existingActive = activeNotes,
            nowMs = nowMs,
            today = today,
            random = random
        )

        val finalNotes = if (newNote != null) {
            createdTodayCount++
            survivingNotes + newNote
        } else {
            survivingNotes
        }

        val updated = current.copy(
            notes = finalNotes,
            lastRollAtEpochMs = nowMs,
            createdTodayCount = createdTodayCount,
            lastRollIsoDate = todayIso,
            lastTidyNotice = nextTidyNotice
        )
        return EvaluationResult(updated, changed = true)
    }

    private fun buildContextAwareNote(
        context: FridgePostItContext,
        existingActive: List<FridgePostIt>,
        nowMs: Long,
        today: LocalDate,
        random: Random
    ): FridgePostIt? {
        val candidates = buildAgentCandidates(context, today)
        if (candidates.isEmpty()) return null

        val activeAgentIds = existingActive.map { it.agentId }.toSet()
        val activeMessages = existingActive.map { it.message }.toSet()

        val preferredPool = candidates.filter { it.agentId !in activeAgentIds }.ifEmpty { candidates }
        val chosenAgent = preferredPool[random.nextInt(preferredPool.size)]

        val freshMessages = chosenAgent.messages.filter { it !in activeMessages }.ifEmpty { chosenAgent.messages }
        val chosenMessage = freshMessages[random.nextInt(freshMessages.size)]

        return FridgePostIt(
            id = "postit_${UUID.randomUUID().toString().take(8)}",
            agentId = chosenAgent.agentId,
            agentLabel = chosenAgent.agentLabel,
            accentKey = chosenAgent.accentKey,
            message = chosenMessage,
            createdAtEpochMs = nowMs,
            expiresAtEpochMs = nowMs + NOTE_TTL_MS,
            dismissed = false
        )
    }

    private fun buildAgentCandidates(
        context: FridgePostItContext,
        today: LocalDate
    ): List<AgentCandidate> {
        val expiring = KitchenInventoryAnalyzer.findExpiringSoon(context.inventoryItems, today)
        val activeInventoryCount = context.inventoryItems.count { !it.checked }
        val parsedMeals = KitchenInventoryAnalyzer.parseMealPlan(context.mealPlanText)
        val uncookedMeals = parsedMeals.count { !it.isCooked }

        // 1. Sous Chef (Blue)
        val sousChefLines = buildList {
            expiring.firstOrNull()?.let { exp ->
                add("${exp.cleanName} is up soon—want to fold it into dinner?")
                add("Keeping an eye on ${exp.cleanName} before it turns.")
            }
            if (activeInventoryCount >= 6) {
                add("Maybe we can make one more meal out of what we've got.")
            }
            if (uncookedMeals <= 1) {
                add("Ready whenever you want to line up a few meals for the week.")
            }
            if (isEmpty()) {
                add("Maybe we can make one more meal out of what we've got.")
                add("Quick shelf check—anything hiding in the back worth using tonight?")
                add("Prep once, eat twice—future you will thank you.")
            }
        }

        // 2. Coach (Green)
        val coachLines = buildList {
            val hasRecentRun = context.healthSnapshot.sevenDayRunCount > 0 ||
                context.coachTelemetry.sevenDayRunCount > 0 ||
                context.healthSnapshot.totalSteps7d >= 35_000L
            if (hasRecentRun) {
                add("Solid run—don't forget some protein.")
            }
            if (!context.todayWellness.creatineDone) {
                add("Heading to train? Don't forget creatine.")
            }
            if (context.todayWellness.hydrationCount < 3) {
                add("Grab a tall glass of water while you're at the fridge.")
            }
            if (!context.todayWellness.breakfast && !context.todayWellness.lunch) {
                add("Quick fuel check—even something light keeps energy steady.")
            }
            if (isEmpty()) {
                add("Solid week of movement—keep protein and water in the mix.")
                add("Hydrate before the next coffee.")
            }
        }

        // 3. Odysseus (Purple)
        val odysseusLines = buildList {
            if (context.odysseusBriefsCount > 0 || context.editorialQueueCount > 0) {
                add("Fresh reading waiting at The Desk—grab some brain food first.")
            }
            add("Grab some brain food while you're out.")
            add("Good fuel, sharp focus—stock whatever keeps you curious.")
        }

        // 4. Chief of Staff (Terracotta)
        val tomorrow = today.plusDays(1)
        val tomorrowIso = tomorrow.toString()
        val tomorrowShort = tomorrow.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val tomorrowShift = context.scheduleOverrides[tomorrowIso]
            ?: context.workSchedule.entries.firstOrNull { it.key.equals(tomorrowShort, ignoreCase = true) }?.value
            ?: "Off"
        val isTomorrowBusyShift = tomorrowShift.isNotBlank() &&
            !tomorrowShift.equals("Off", ignoreCase = true) &&
            !tomorrowShift.equals("None", ignoreCase = true)
        val openTasksCount = context.activeTasks.count { !it.completed }
        val upcomingEventsCount = context.calendarEvents.count { it.date == today.toString() || it.date == tomorrowIso }

        val cosLines = buildList {
            if (isTomorrowBusyShift) {
                add("Busy day tomorrow—an easy grab-and-go meal will save you an hour.")
            }
            if (openTasksCount >= 4 || upcomingEventsCount >= 2) {
                add("Full slate ahead—future you will love having dinner half-prepped.")
            }
            if (isEmpty()) {
                add("A two-minute fridge reset tonight makes tomorrow smooth.")
                add("Keep one effortless backup meal on standby for busy stretches.")
            }
        }

        return listOf(
            AgentCandidate(
                agentId = "SOUS_CHEF",
                agentLabel = "Sous Chef",
                accentKey = "blue",
                messages = sousChefLines
            ),
            AgentCandidate(
                agentId = "COACH",
                agentLabel = "Coach",
                accentKey = "green",
                messages = coachLines
            ),
            AgentCandidate(
                agentId = "ODYSSEUS",
                agentLabel = "Odysseus",
                accentKey = "purple",
                messages = odysseusLines
            ),
            AgentCandidate(
                agentId = "MAIN",
                agentLabel = "Chief of Staff",
                accentKey = "terracotta",
                messages = cosLines
            )
        )
    }
}
