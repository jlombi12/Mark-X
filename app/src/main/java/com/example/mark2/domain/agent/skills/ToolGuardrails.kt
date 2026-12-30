package com.example.mark2.domain.agent.skills

import com.example.mark2.core.MarkConfig
import com.example.mark2.domain.MarkStation
import java.time.Clock
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

/**
 * Canonical identifiers for every native LiteRT-LM tool bound across Mark's stations.
 */
enum class ToolId(val toolName: String, val domain: MarkStation) {
    // Ops (5)
    MANAGE_TASK("manage_task", MarkStation.OPS),
    MANAGE_CALENDAR("manage_calendar", MarkStation.OPS),
    SET_QUICK_REMINDER("set_quick_reminder", MarkStation.OPS),
    SET_SHIFT_OVERRIDE("set_shift_override", MarkStation.OPS),
    MANAGE_SAVED_PLACE("manage_saved_place", MarkStation.OPS),

    // Sous Chef (5)
    STAGE_RECIPE("stage_recipe", MarkStation.SOUS_CHEF),
    SHOW_RECIPE_STEP("show_recipe_step", MarkStation.SOUS_CHEF),
    UPDATE_INVENTORY("update_inventory", MarkStation.SOUS_CHEF),
    UPDATE_GROCERY_LIST("update_grocery_list", MarkStation.SOUS_CHEF),
    UPDATE_MEAL_PLAN("update_meal_plan", MarkStation.SOUS_CHEF),

    // Coach (4)
    LOG_ATHLETICS("log_athletics", MarkStation.COACH),
    LOG_HABIT("log_habit", MarkStation.COACH),
    REMEMBER_FACT("rememberFact", MarkStation.COACH),
    REQUEST_ODYSSEUS_RESEARCH("request_odysseus_research", MarkStation.COACH),

    // Odysseus (6)
    SEARCH_VAULT("search_vault", MarkStation.ODYSSEUS),
    SAVE_NOTE("save_note", MarkStation.ODYSSEUS),
    WEB_SEARCH("web_search", MarkStation.ODYSSEUS),
    LAUNCH_RESEARCH("launch_research", MarkStation.ODYSSEUS),
    QUEUE_BRIEF_TOPIC("queue_brief_topic", MarkStation.ODYSSEUS),
    MANAGE_PROJECT("manage_project", MarkStation.ODYSSEUS),

    // Chief of Staff (1)
    DISPATCH_TICKET("dispatchTicket", MarkStation.MAIN);

    companion object {
        fun toolsForDomain(station: MarkStation): List<ToolId> = when (station) {
            MarkStation.OPS, MarkStation.TASKER -> listOf(
                MANAGE_TASK, MANAGE_CALENDAR, SET_QUICK_REMINDER, SET_SHIFT_OVERRIDE, MANAGE_SAVED_PLACE
            )
            MarkStation.SOUS_CHEF -> listOf(
                STAGE_RECIPE, SHOW_RECIPE_STEP, UPDATE_INVENTORY, UPDATE_GROCERY_LIST, UPDATE_MEAL_PLAN
            )
            MarkStation.COACH -> listOf(
                LOG_ATHLETICS, LOG_HABIT, REMEMBER_FACT, REQUEST_ODYSSEUS_RESEARCH
            )
            MarkStation.ODYSSEUS -> listOf(
                SEARCH_VAULT, SAVE_NOTE, WEB_SEARCH, LAUNCH_RESEARCH, QUEUE_BRIEF_TOPIC, MANAGE_PROJECT
            )
            MarkStation.MAIN -> entries.toList()
        }
    }
}

/**
 * Guardrail 1 — Deterministic Kotlin Pre-Router:
 * Selects 0 tools for purely casual chat/greetings, or the 3–6 most relevant native tool
 * definitions for an actionable intent.
 */
object ToolPreRouter {
    const val MIN_ROUTED_TOOLS = 3
    const val MAX_ROUTED_TOOLS = 6

    data class PreRouteDecision(
        val isCasualChat: Boolean,
        val selectedTools: List<ToolId>,
        val matchedDomains: List<MarkStation>,
        val reason: String
    )

    private val casualExactSet = setOf(
        "hi", "hey", "hello", "yo", "sup", "hiya", "howdy",
        "thanks", "thank you", "thx", "ty", "appreciate it",
        "ok", "okay", "got it", "sounds good", "cool", "nice", "awesome", "great", "perfect", "sweet", "sure", "yep", "yes", "no", "nope",
        "good morning", "good afternoon", "good evening", "good night", "gn", "gm",
        "bye", "goodbye", "see ya", "later", "talk later", "never mind", "nevermind", "all good",
        "how are you", "whats up", "what's up", "how's it going", "hows it going",
        "who are you", "what can you do", "tell me a joke", "make me laugh"
    )

    private val casualPrefixRegex = Regex(
        """^(?:hey|hi|hello|yo|good\s+(?:morning|afternoon|evening|night)|thanks|thank\s+you)(?:\s+mark)?(?:[\s,!.]*(?:how\s+are\s+you|how's\s+it\s+going|what's\s+up|man|buddy|friend|again|so\s+much|a\s+lot))?[!.?]*$""",
        RegexOption.IGNORE_CASE
    )

    private val actionCueRegex = Regex(
        """\b(add|create|make|book|schedule|put|set|move|reschedule|delete|remove|cancel|clear|complete|finish|check\s+off|mark|log|remind|reminder|timer|save|capture|note|remember|update|change|edit|override|shift|off|work|task|chore|todo|calendar|event|appointment|meeting|dinner|breakfast|lunch|meal|grocery|groceries|shopping|pantry|fridge|freezer|inventory|recipe|step|cook|ingredient|run|ran|workout|gym|lift|mile|sleep|habit|read|reading|journal|sore|tight|recovery|search|research|look\s+up|find|brief|queue|project|vault|buy|grab|pick\s+up|bought|plan|organize|rebalance|am|pm|spot|place|location|pin|arrive|get\s+home|get\s+to)\b""",
        RegexOption.IGNORE_CASE
    )

    private val toolKeywordWeights: Map<ToolId, List<Pair<String, Int>>> = mapOf(
        ToolId.MANAGE_TASK to listOf(
            "task" to 5, "todo" to 5, "to-do" to 5, "chore" to 5, "complete" to 4, "finish" to 4,
            "done" to 3, "delete" to 4, "remove" to 3, "move" to 3, "reschedule" to 4, "benched" to 4,
            "rollover" to 4, "add" to 2, "plan" to 2, "errand" to 4, "list" to 1, "clear" to 3, "rebalance" to 4
        ),
        ToolId.MANAGE_CALENDAR to listOf(
            "calendar" to 6, "event" to 5, "appointment" to 6, "meeting" to 5, "dentist" to 5,
            "doctor" to 5, "flight" to 5, "book" to 4, "schedule" to 4, "reschedule" to 4,
            "agenda" to 4, "dinner with" to 4, "sync" to 3, "tomorrow" to 1, "today" to 1, "friday" to 1
        ),
        ToolId.SET_QUICK_REMINDER to listOf(
            "remind" to 7, "reminder" to 7, "alarm" to 5, "nudge" to 5, "alert" to 4,
            "ping" to 4, "timer" to 4, "tonight" to 2, "minutes" to 3, "mins" to 3, "hour" to 2, "hours" to 2
        ),
        ToolId.SET_SHIFT_OVERRIDE to listOf(
            "shift" to 7, "override" to 7, "work hours" to 6, "day off" to 6, "off tomorrow" to 6,
            "off today" to 6, "i work" to 6, "working" to 4, "schedule" to 2, "hours" to 3, "revert" to 4
        ),
        ToolId.MANAGE_SAVED_PLACE to listOf(
            "remember this spot" to 9, "save this spot" to 9, "save place" to 8, "saved place" to 8,
            "saved places" to 8, "pin this spot" to 8, "this spot" to 7, "i'm at" to 7, "im at" to 7,
            "when i get home" to 8, "when i get to" to 8, "when i arrive" to 8, "arrive at" to 7,
            "location" to 5, "geofence" to 6, "place" to 4, "spot" to 5, "home" to 2
        ),
        ToolId.UPDATE_GROCERY_LIST to listOf(
            "grocery" to 7, "groceries" to 7, "shopping" to 5, "buy" to 4, "bought" to 5,
            "store" to 4, "milk" to 3, "eggs" to 3, "bread" to 3, "pick up" to 3, "grab" to 3, "check off" to 4
        ),
        ToolId.UPDATE_INVENTORY to listOf(
            "inventory" to 7, "pantry" to 6, "fridge" to 6, "freezer" to 6, "stock" to 5,
            "on hand" to 5, "ran out" to 5, "leftover" to 4, "have left" to 4
        ),
        ToolId.STAGE_RECIPE to listOf(
            "recipe" to 6, "stage" to 6, "cook" to 4, "make dinner" to 5, "make breakfast" to 5,
            "missing ingredients" to 6, "dinner" to 3, "breakfast" to 3, "meal" to 3
        ),
        ToolId.SHOW_RECIPE_STEP to listOf(
            "step" to 6, "recipe" to 5, "instruction" to 5, "next step" to 6, "direction" to 4, "timer" to 2
        ),
        ToolId.UPDATE_MEAL_PLAN to listOf(
            "meal plan" to 7, "meal" to 5, "dinner" to 5, "breakfast" to 5, "cooked" to 6,
            "lunch" to 4, "menu" to 4, "tonight's dinner" to 5
        ),
        ToolId.LOG_ATHLETICS to listOf(
            "run" to 5, "ran" to 6, "workout" to 6, "gym" to 6, "lift" to 5, "strength" to 5,
            "mile" to 5, "miles" to 5, "pace" to 5, "tempo" to 5, "jog" to 5, "walk" to 3,
            "bike" to 4, "swim" to 5, "training" to 4, "marathon" to 5, "10k" to 6, "5k" to 6
        ),
        ToolId.LOG_HABIT to listOf(
            "habit" to 7, "streak" to 5, "reading" to 4, "journal" to 4, "journaling" to 4,
            "creatine" to 5, "meditate" to 5, "vitamins" to 4, "hydrate" to 4, "log" to 3
        ),
        ToolId.REMEMBER_FACT to listOf(
            "remember" to 6, "memory" to 6, "sore" to 5, "tight" to 5, "injury" to 5,
            "recovery" to 5, "sleep" to 4, "tired" to 4, "calf" to 5, "calves" to 5, "knee" to 4, "fact" to 5
        ),
        ToolId.REQUEST_ODYSSEUS_RESEARCH to listOf(
            "research" to 5, "study" to 4, "evidence" to 4, "science" to 4, "routine" to 3, "protocol" to 4
        ),
        ToolId.SEARCH_VAULT to listOf(
            "vault" to 6, "notes" to 6, "note" to 4, "saved" to 4, "find" to 4, "search" to 4,
            "look up" to 3, "what did i" to 5, "recall" to 5, "library" to 5
        ),
        ToolId.SAVE_NOTE to listOf(
            "save note" to 7, "take a note" to 7, "note" to 5, "capture" to 5, "write down" to 6,
            "save" to 4, "jot" to 5, "archive" to 4, "folder" to 4
        ),
        ToolId.WEB_SEARCH to listOf(
            "web" to 6, "online" to 5, "google" to 5, "search" to 5, "look up" to 6,
            "latest" to 5, "news" to 5, "price" to 4, "current" to 4, "today's" to 2
        ),
        ToolId.LAUNCH_RESEARCH to listOf(
            "deep dive" to 7, "deep-dive" to 7, "research" to 6, "investigate" to 6,
            "report" to 5, "analyze" to 4, "compare" to 4, "right now" to 2
        ),
        ToolId.QUEUE_BRIEF_TOPIC to listOf(
            "brief" to 7, "queue" to 6, "overnight" to 6, "tomorrow's brief" to 7,
            "tonight's brief" to 7, "editorial" to 6, "topic" to 4
        ),
        ToolId.MANAGE_PROJECT to listOf(
            "project" to 7, "milestone" to 6, "pillar" to 5, "roadmap" to 5, "pause" to 3, "archive" to 3
        )
    )

    private val defaultMainTools = listOf(
        ToolId.MANAGE_TASK,
        ToolId.UPDATE_GROCERY_LIST,
        ToolId.MANAGE_CALENDAR,
        ToolId.SET_QUICK_REMINDER,
        ToolId.SAVE_NOTE,
        ToolId.SEARCH_VAULT
    )

    fun isPurelyCasualChat(rawPrompt: String): Boolean {
        val clean = rawPrompt.trim()
        if (clean.isEmpty()) return true
        val normalized = clean.lowercase(Locale.US)
            .replace(Regex("""[^\p{L}\p{N}\s']"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (normalized.isEmpty()) return true
        if (normalized in casualExactSet) return true
        if (casualPrefixRegex.matches(clean)) return true
        if (actionCueRegex.containsMatchIn(normalized)) return false
        if (Regex("""\b\d{1,2}(:\d{2})?\s*(am|pm)\b|\b\d{1,2}:\d{2}\b""").containsMatchIn(normalized)) {
            return false
        }
        val words = normalized.split(' ')
        if (words.size <= 7 && (
                normalized.startsWith("tell me a ") ||
                    normalized.startsWith("how are ") ||
                    normalized.startsWith("what's your ") ||
                    normalized.startsWith("who are ") ||
                    normalized.startsWith("what do you like") ||
                    normalized.startsWith("just chatting") ||
                    normalized.startsWith("just saying")
                )
        ) {
            return true
        }
        return false
    }

    fun route(
        userPrompt: String,
        station: MarkStation,
        hasAttachment: Boolean = false,
        hasAudio: Boolean = false
    ): PreRouteDecision {
        val effectiveStation = if (station == MarkStation.TASKER) MarkStation.OPS else station
        if (!hasAttachment && !hasAudio && isPurelyCasualChat(userPrompt)) {
            return PreRouteDecision(
                isCasualChat = true,
                selectedTools = emptyList(),
                matchedDomains = emptyList(),
                reason = "casual_chat"
            )
        }

        val lower = userPrompt.lowercase(Locale.US)
        val allowed = ToolId.toolsForDomain(effectiveStation)
            .filterNot { effectiveStation == MarkStation.MAIN && it == ToolId.DISPATCH_TICKET }

        val scored = allowed.map { toolId ->
            val score = toolKeywordWeights[toolId].orEmpty().sumOf { (kw, weight) ->
                if (lower.contains(kw)) weight else 0
            }
            toolId to score
        }.sortedWith(compareByDescending<Pair<ToolId, Int>> { it.second }.thenBy { it.first.ordinal })

        val positive = scored.filter { it.second > 0 }

        if (effectiveStation != MarkStation.MAIN) {
            val chosen = LinkedHashSet<ToolId>()
            positive.take(MAX_ROUTED_TOOLS).forEach { chosen.add(it.first) }
            // Keep tool count strictly inside 3..6; for captionless voice on a specialist station,
            // bind all station tools (4..6) so none (e.g. UPDATE_GROCERY_LIST) are silently omitted.
            val targetFloor = if (hasAudio && positive.isEmpty()) MAX_ROUTED_TOOLS else MIN_ROUTED_TOOLS
            for ((toolId, _) in scored) {
                if (chosen.size >= targetFloor) break
                chosen.add(toolId)
            }
            val finalList = chosen.take(MAX_ROUTED_TOOLS)
            return PreRouteDecision(
                isCasualChat = false,
                selectedTools = finalList,
                matchedDomains = listOf(effectiveStation),
                reason = when {
                    positive.isNotEmpty() -> "station_intent"
                    hasAudio -> "station_voice_default"
                    else -> "station_default"
                }
            )
        }

        // On MAIN, pick the 3–6 highest-scoring direct specialist tools across matched domains
        if (positive.isEmpty()) {
            val fallback = when {
                hasAudio -> defaultMainTools
                hasAttachment -> listOf(ToolId.SAVE_NOTE, ToolId.SEARCH_VAULT, ToolId.MANAGE_TASK)
                else -> defaultMainTools
            }
            return PreRouteDecision(
                isCasualChat = false,
                selectedTools = fallback,
                matchedDomains = fallback.map { it.domain }.distinct(),
                reason = when {
                    hasAudio -> "voice_default"
                    hasAttachment -> "attachment_default"
                    else -> "general_default"
                }
            )
        }

        val matchedDomains = positive
            .groupBy { it.first.domain }
            .entries
            .sortedByDescending { entry -> entry.value.sumOf { it.second } }
            .map { it.key }

        val chosen = LinkedHashSet<ToolId>()
        positive.forEach { (toolId, _) ->
            if (chosen.size < MAX_ROUTED_TOOLS) chosen.add(toolId)
        }
        // Pad to at least MIN_ROUTED_TOOLS from the top matched domain first, then defaultMainTools
        val topDomain = matchedDomains.first()
        for (toolId in ToolId.toolsForDomain(topDomain)) {
            if (chosen.size >= MIN_ROUTED_TOOLS) break
            chosen.add(toolId)
        }
        for (toolId in defaultMainTools) {
            if (chosen.size >= MIN_ROUTED_TOOLS) break
            chosen.add(toolId)
        }

        val finalList = chosen.take(MAX_ROUTED_TOOLS)
        return PreRouteDecision(
            isCasualChat = false,
            selectedTools = finalList,
            matchedDomains = matchedDomains,
            reason = "domain_routed:${matchedDomains.joinToString("+") { it.stationId }}"
        )
    }
}

/**
 * Guardrail 2 — Deterministic Kotlin Argument Validation + Trivial Format Auto-Fix.
 * Rejects malformed required arguments with a concise validation message for at most 1 retry.
 */
object ToolArgumentValidator {

    sealed interface ValidationResult {
        data class Valid(
            val args: Map<String, String>,
            val autoFixes: List<String> = emptyList()
        ) : ValidationResult

        data class Invalid(val error: String) : ValidationResult
    }

    private val dayFullToShort = mapOf(
        "mon" to "Mon", "monday" to "Mon",
        "tue" to "Tue", "tues" to "Tue", "tuesday" to "Tue",
        "wed" to "Wed", "weds" to "Wed", "wednesday" to "Wed",
        "thu" to "Thu", "thur" to "Thu", "thurs" to "Thu", "thursday" to "Thu",
        "fri" to "Fri", "friday" to "Fri",
        "sat" to "Sat", "saturday" to "Sat",
        "sun" to "Sun", "sunday" to "Sun"
    )

    private val isoLooseRegex = Regex("""^(\d{4})[-/](\d{1,2})[-/](\d{1,2})$""")
    private val usSlashRegex = Regex("""^(\d{1,2})/(\d{1,2})/(\d{2,4})$""")
    private val shiftRangeRegex = Regex(
        """^(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)\s*[-–to]+\s*(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)$""",
        RegexOption.IGNORE_CASE
    )
    private val time24Regex = Regex("""^(\d{1,2}):(\d{2})$""")
    private val time12Regex = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)$""", RegexOption.IGNORE_CASE)

    fun cleanText(raw: String): String {
        val collapsed = raw.trim()
            .replace(Regex("""[ \t]+"""), " ")
            .trim()
        return if (collapsed.length >= 2 && (
                (collapsed.startsWith('"') && collapsed.endsWith('"')) ||
                    (collapsed.startsWith('\'') && collapsed.endsWith('\''))
                )
        ) {
            collapsed.substring(1, collapsed.length - 1).trim()
        } else {
            collapsed
        }
    }

    fun normalizeAction(
        raw: String,
        allowed: Set<String>,
        synonyms: Map<String, String> = emptyMap()
    ): String? {
        val cleaned = cleanText(raw).uppercase(Locale.US)
        if (cleaned in allowed) return cleaned
        return synonyms[cleaned]?.takeIf { it in allowed }
    }

    fun normalizePriority(raw: String): String {
        return when (cleanText(raw).lowercase(Locale.US)) {
            "high", "hi", "urgent", "important", "p1" -> "high"
            "low", "lo", "minor", "p3" -> "low"
            else -> "medium"
        }
    }

    fun normalizeFolder(raw: String): String {
        val clean = cleanText(raw)
        if (clean in MarkConfig.NOTE_CAPTURE_FOLDERS) return clean
        val lower = clean.lowercase(Locale.US)
        return when {
            lower.contains("idea") || lower.contains("goal") || lower.contains("project") || lower.startsWith("02") ->
                "02_Ideas_Goals_Projects"
            lower.contains("admin") || lower.contains("life") || lower.contains("finance") || lower.startsWith("03") ->
                "03_Life_Admin"
            lower.contains("work") || lower.contains("job") || lower.startsWith("05") ->
                "05_Work"
            else -> "04_Library"
        }
    }

    /**
     * Normalizes casing and date separators ("tmrw" -> "Tomorrow", "2026-4-7" -> "2026-04-07",
     * "2026/04/07" -> "2026-04-07", "tues" -> "Tue") and rejects impossible calendar dates.
     */
    fun normalizeDateOrDay(raw: String): Pair<String?, List<String>> {
        val fixes = mutableListOf<String>()
        val trimmed = cleanText(raw).trimEnd('.')
        if (trimmed.isEmpty()) return "" to fixes

        val lower = trimmed.lowercase(Locale.US)
            .removePrefix("on ")
            .removePrefix("this ")
            .removePrefix("coming ")
            .trim()
        when (lower) {
            "today", "tdy", "tonight" -> {
                if (trimmed != "Today") fixes.add("date:'$trimmed'->'Today'")
                return "Today" to fixes
            }
            "tomorrow", "tmrw", "tmr", "tom" -> {
                if (trimmed != "Tomorrow") fixes.add("date:'$trimmed'->'Tomorrow'")
                return "Tomorrow" to fixes
            }
            "weekend" -> {
                if (trimmed != "Weekend") fixes.add("date:'$trimmed'->'Weekend'")
                return "Weekend" to fixes
            }
            "yesterday", "yest" -> {
                if (trimmed != "Yesterday") fixes.add("date:'$trimmed'->'Yesterday'")
                return "Yesterday" to fixes
            }
            "auto", "unset", "none" -> return trimmed to fixes
        }

        val isNext = lower.startsWith("next ")
        val coreToken = if (isNext) lower.removePrefix("next ").trim() else lower
        dayFullToShort[coreToken]?.let { short ->
            val out = if (isNext) "next $short" else short
            if (trimmed != out) fixes.add("date:'$trimmed'->'$out'")
            return out to fixes
        }

        isoLooseRegex.matchEntire(trimmed)?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return null to fixes
            val mo = m.groupValues[2].toIntOrNull() ?: return null to fixes
            val d = m.groupValues[3].toIntOrNull() ?: return null to fixes
            val parsed = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: return null to fixes
            val iso = parsed.toString()
            if (trimmed != iso) fixes.add("date:'$trimmed'->'$iso'")
            return iso to fixes
        }

        usSlashRegex.matchEntire(trimmed)?.let { m ->
            val mo = m.groupValues[1].toIntOrNull() ?: return null to fixes
            val d = m.groupValues[2].toIntOrNull() ?: return null to fixes
            val yrRaw = m.groupValues[3]
            val y = if (yrRaw.length == 2) 2000 + (yrRaw.toIntOrNull() ?: return null to fixes)
            else yrRaw.toIntOrNull() ?: return null to fixes
            val parsed = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: return null to fixes
            val iso = parsed.toString()
            fixes.add("date:'$trimmed'->'$iso'")
            return iso to fixes
        }

        return null to fixes
    }

    /**
     * Deterministically resolves natural weekday names ("today", "tomorrow", "Saturday", "Tue",
     * "next Fri", "12/26", or ISO dates) into exact `YYYY-MM-DD` strings in Kotlin using [clock].
     */
    fun resolveNaturalDateToIso(
        raw: String,
        clock: Clock = Clock.systemDefaultZone()
    ): Pair<String?, List<String>> {
        val fixes = mutableListOf<String>()
        val trimmed = cleanText(raw).trimEnd('.')
        if (trimmed.isEmpty()) return null to fixes
        val today = LocalDate.now(clock)

        val lower = trimmed.lowercase(Locale.US)
            .removePrefix("on ")
            .removePrefix("this ")
            .removePrefix("coming ")
            .trim()
        when (lower) {
            "today", "tdy", "tonight" -> {
                val iso = today.toString()
                if (trimmed != iso) fixes.add("date:'$trimmed'->'$iso'")
                return iso to fixes
            }
            "tomorrow", "tmrw", "tmr", "tom" -> {
                val iso = today.plusDays(1).toString()
                if (trimmed != iso) fixes.add("date:'$trimmed'->'$iso'")
                return iso to fixes
            }
            "day after tomorrow" -> {
                val iso = today.plusDays(2).toString()
                fixes.add("date:'$trimmed'->'$iso'")
                return iso to fixes
            }
            "yesterday", "yest" -> {
                val iso = today.minusDays(1).toString()
                if (trimmed != iso) fixes.add("date:'$trimmed'->'$iso'")
                return iso to fixes
            }
        }

        val isNext = lower.startsWith("next ")
        val coreToken = if (isNext) lower.removePrefix("next ").trim() else lower
        dayFullToShort[coreToken]?.let { short ->
            val range = if (isNext) 7L..13L else 0L..6L
            val resolved = range
                .map { today.plusDays(it) }
                .firstOrNull { d ->
                    d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US).equals(short, ignoreCase = true)
                }
            if (resolved != null) {
                val iso = resolved.toString()
                if (trimmed != iso) fixes.add("date:'$trimmed'->'$iso'")
                return iso to fixes
            }
        }

        isoLooseRegex.matchEntire(trimmed)?.let { m ->
            val y = m.groupValues[1].toIntOrNull() ?: return null to fixes
            val mo = m.groupValues[2].toIntOrNull() ?: return null to fixes
            val d = m.groupValues[3].toIntOrNull() ?: return null to fixes
            val parsed = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: return null to fixes
            val iso = parsed.toString()
            if (trimmed != iso) fixes.add("date:'$trimmed'->'$iso'")
            return iso to fixes
        }

        usSlashRegex.matchEntire(trimmed)?.let { m ->
            val mo = m.groupValues[1].toIntOrNull() ?: return null to fixes
            val d = m.groupValues[2].toIntOrNull() ?: return null to fixes
            val yrRaw = m.groupValues[3]
            val y = if (yrRaw.length == 2) 2000 + (yrRaw.toIntOrNull() ?: return null to fixes)
            else yrRaw.toIntOrNull() ?: return null to fixes
            val parsed = runCatching { LocalDate.of(y, mo, d) }.getOrNull() ?: return null to fixes
            val iso = parsed.toString()
            fixes.add("date:'$trimmed'->'$iso'")
            return iso to fixes
        }

        Regex("""^(\d{1,2})/(\d{1,2})$""").matchEntire(trimmed)?.let { m ->
            val mo = m.groupValues[1].toIntOrNull() ?: return null to fixes
            val d = m.groupValues[2].toIntOrNull() ?: return null to fixes
            val candidateThisYear = runCatching { LocalDate.of(today.year, mo, d) }.getOrNull() ?: return null to fixes
            val resolved = if (candidateThisYear.isBefore(today.minusMonths(6))) {
                runCatching { LocalDate.of(today.year + 1, mo, d) }.getOrNull() ?: candidateThisYear
            } else candidateThisYear
            val iso = resolved.toString()
            fixes.add("date:'$trimmed'->'$iso'")
            return iso to fixes
        }

        return null to fixes
    }

    /**
     * Normalizes shift strings like "9 AM - 5 PM" / "9am to 5pm" / "day off" / "clear".
     * Rejects gibberish or identical start/end ranges like "1pm-1pm".
     */
    fun normalizeShiftString(raw: String): Pair<String?, List<String>> {
        val fixes = mutableListOf<String>()
        val trimmed = cleanText(raw)
        if (trimmed.isEmpty()) return "Off" to listOf("shift:empty->'Off'")
        val lower = trimmed.lowercase(Locale.US)
        if (lower in setOf("off", "day off", "none", "free", "open", "flexible")) {
            if (trimmed != "Off") fixes.add("shift:'$trimmed'->'Off'")
            return "Off" to fixes
        }
        if (lower in setOf("clear", "reset", "revert", "baseline")) {
            if (trimmed != "CLEAR") fixes.add("shift:'$trimmed'->'CLEAR'")
            return "CLEAR" to fixes
        }

        val match = shiftRangeRegex.matchEntire(trimmed) ?: return null to fixes
        val sH = match.groupValues[1].toIntOrNull() ?: return null to fixes
        val sM = match.groupValues[2].toIntOrNull() ?: 0
        val sMer = match.groupValues[3].lowercase(Locale.US).replace(".", "")
        val eH = match.groupValues[4].toIntOrNull() ?: return null to fixes
        val eM = match.groupValues[5].toIntOrNull() ?: 0
        val eMer = match.groupValues[6].lowercase(Locale.US).replace(".", "")

        if (sH !in 1..12 || eH !in 1..12 || sM !in 0..59 || eM !in 0..59) return null to fixes
        val sTotal = to24HourMinutes(sH, sM, sMer)
        val eTotal = to24HourMinutes(eH, eM, eMer)
        if (sTotal == eTotal) return null to fixes

        val startFmt = if (sM == 0) "$sH$sMer" else String.format(Locale.US, "%d:%02d%s", sH, sM, sMer)
        val endFmt = if (eM == 0) "$eH$eMer" else String.format(Locale.US, "%d:%02d%s", eH, eM, eMer)
        val normalized = "$startFmt-$endFmt"
        if (trimmed != normalized) fixes.add("shift:'$trimmed'->'$normalized'")
        return normalized to fixes
    }

    fun normalizeClockTime(raw: String): Pair<String?, List<String>> {
        val fixes = mutableListOf<String>()
        val trimmed = cleanText(raw)
        if (trimmed.isEmpty()) return "10:00 AM" to listOf("startTime:empty->'10:00 AM'")
        val lower = trimmed.lowercase(Locale.US).replace('-', ' ')
        if (lower == "all day" || lower == "allday") {
            if (trimmed != "All-day") fixes.add("startTime:'$trimmed'->'All-day'")
            return "All-day" to fixes
        }

        time24Regex.matchEntire(trimmed)?.let { m ->
            val h24 = m.groupValues[1].toIntOrNull() ?: return null to fixes
            val min = m.groupValues[2].toIntOrNull() ?: return null to fixes
            if (h24 !in 0..23 || min !in 0..59) return null to fixes
            val mer = if (h24 >= 12) "PM" else "AM"
            val h12 = if (h24 % 12 == 0) 12 else h24 % 12
            val out = String.format(Locale.US, "%d:%02d %s", h12, min, mer)
            fixes.add("startTime:'$trimmed'->'$out'")
            return out to fixes
        }

        time12Regex.matchEntire(trimmed)?.let { m ->
            val h = m.groupValues[1].toIntOrNull() ?: return null to fixes
            val min = m.groupValues[2].toIntOrNull() ?: 0
            val mer = m.groupValues[3].uppercase(Locale.US).replace(".", "")
            if (h !in 1..12 || min !in 0..59) return null to fixes
            val out = String.format(Locale.US, "%d:%02d %s", h, min, mer)
            if (trimmed != out) fixes.add("startTime:'$trimmed'->'$out'")
            return out to fixes
        }

        return null to fixes
    }

    private fun to24HourMinutes(h12: Int, m: Int, merLower: String): Int {
        val h24 = when {
            merLower == "am" && h12 == 12 -> 0
            merLower == "pm" && h12 != 12 -> h12 + 12
            else -> h12
        }
        return h24 * 60 + m
    }

    fun validateManageTask(action: String, title: String, targetDay: String, priority: String): ValidationResult {
        val normAction = normalizeAction(
            action,
            setOf("ADD", "MOVE", "COMPLETE", "DELETE"),
            mapOf("CREATE" to "ADD", "NEW" to "ADD", "RESCHEDULE" to "MOVE", "DONE" to "COMPLETE", "CHECK_OFF" to "COMPLETE", "CHECKOFF" to "COMPLETE", "FINISH" to "COMPLETE", "REMOVE" to "DELETE")
        ) ?: return ValidationResult.Invalid("VALIDATION_ERROR: Invalid manageTask action '$action'. Use ADD, MOVE, COMPLETE, or DELETE.")

        val cleanTitle = cleanText(title)
        if (cleanTitle.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Task title or short ID (e.g. 'T1') is required.")
        }

        val fixes = mutableListOf<String>()
        if (normAction != action.trim()) fixes.add("action:'$action'->'$normAction'")
        val (normDay, dayFixes) = if (targetDay.isBlank()) "" to emptyList() else normalizeDateOrDay(targetDay)
        if (normDay == null) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Invalid targetDay '$targetDay'. Use Today, Tomorrow, Mon..Sun, Weekend, or YYYY-MM-DD.")
        }
        fixes.addAll(dayFixes)
        val normPrio = normalizePriority(priority)
        if (priority.isNotBlank() && normPrio != priority.trim()) fixes.add("priority:'$priority'->'$normPrio'")

        return ValidationResult.Valid(
            args = mapOf("action" to normAction, "title" to cleanTitle, "targetDay" to normDay, "priority" to normPrio),
            autoFixes = fixes
        )
    }

    fun validateManageCalendar(action: String, title: String, date: String, startTime: String): ValidationResult {
        val normAction = normalizeAction(
            action,
            setOf("ADD", "DELETE", "LIST"),
            mapOf("CREATE" to "ADD", "BOOK" to "ADD", "SCHEDULE" to "ADD", "REMOVE" to "DELETE", "SHOW" to "LIST", "GET" to "LIST")
        ) ?: return ValidationResult.Invalid("VALIDATION_ERROR: Invalid manageCalendar action '$action'. Use ADD, DELETE, or LIST.")

        val cleanTitle = cleanText(title)
        if (normAction != "LIST" && cleanTitle.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Event title is required for manageCalendar $normAction.")
        }

        val fixes = mutableListOf<String>()
        val (normDate, dateFixes) = normalizeDateOrDay(date.ifBlank { "Today" })
        if (normDate == null) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Invalid calendar date '$date'. Use Today, Tomorrow, Fri, or YYYY-MM-DD.")
        }
        fixes.addAll(dateFixes)

        val (normTime, timeFixes) = if (normAction == "ADD") {
            normalizeClockTime(startTime)
        } else {
            cleanText(startTime) to emptyList()
        }
        if (normTime == null) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Invalid startTime '$startTime'. Use '2:30 PM', '14:30', or 'All-day'.")
        }
        fixes.addAll(timeFixes)

        return ValidationResult.Valid(
            args = mapOf("action" to normAction, "title" to cleanTitle, "date" to normDate, "startTime" to normTime),
            autoFixes = fixes
        )
    }

    fun validateQuickReminder(title: String, whenHint: String): ValidationResult {
        val cleanTitle = cleanText(title)
        if (cleanTitle.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Reminder title cannot be empty.")
        }
        val cleanWhen = cleanText(whenHint).ifBlank { "tonight" }
        val fixes = mutableListOf<String>()
        if (whenHint.trim() != cleanWhen) fixes.add("whenHint normalized")
        return ValidationResult.Valid(
            args = mapOf("title" to cleanTitle, "whenHint" to cleanWhen),
            autoFixes = fixes
        )
    }

    fun validateShiftOverride(
        dayOrDate: String,
        shift: String,
        clock: Clock = Clock.systemDefaultZone()
    ): ValidationResult {
        val (resolvedIso, dayFixes) = resolveNaturalDateToIso(dayOrDate, clock)
        if (resolvedIso.isNullOrBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Invalid dayOrDate '$dayOrDate'. Use 'today', 'tomorrow', 'Saturday', 'Tue', 'next Fri', or YYYY-MM-DD.")
        }
        val (normShift, shiftFixes) = normalizeShiftString(shift)
        if (normShift == null) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Invalid shift '$shift'. Use distinct hours like '9am-5pm', 'Off', or 'CLEAR'.")
        }
        return ValidationResult.Valid(
            args = mapOf(
                "dayOrDate" to resolvedIso,
                "resolvedDateIso" to resolvedIso,
                "shift" to normShift
            ),
            autoFixes = dayFixes + shiftFixes
        )
    }

    fun validateRecipeStep(recipeQuery: String, stepNumber: Int): ValidationResult {
        val cleanQuery = cleanText(recipeQuery)
        if (cleanQuery.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Recipe title or ID (e.g. 'R1') is required.")
        }
        if (stepNumber <= 0) {
            return ValidationResult.Invalid("VALIDATION_ERROR: stepNumber must be 1 or greater (got $stepNumber).")
        }
        return ValidationResult.Valid(mapOf("recipeQuery" to cleanQuery, "stepNumber" to stepNumber.toString()))
    }

    fun validateStageRecipe(recipeQuery: String, slot: String): ValidationResult {
        val cleanQuery = cleanText(recipeQuery)
        if (cleanQuery.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Recipe title or ID (e.g. 'R1') is required.")
        }
        val normSlot = if (cleanText(slot).equals("breakfast", ignoreCase = true)) "Breakfast" else "Dinner"
        return ValidationResult.Valid(mapOf("recipeQuery" to cleanQuery, "slot" to normSlot))
    }

    fun validateListMutation(
        toolLabel: String,
        action: String,
        items: String,
        allowedActions: Set<String>,
        synonyms: Map<String, String> = emptyMap()
    ): ValidationResult {
        val normAction = normalizeAction(action, allowedActions, synonyms)
            ?: return ValidationResult.Invalid("VALIDATION_ERROR: Invalid $toolLabel action '$action'. Allowed: ${allowedActions.joinToString(", ")}.")
        val cleanItems = cleanText(items)
        if (cleanItems.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Provide at least one item for $toolLabel.")
        }
        return ValidationResult.Valid(mapOf("action" to normAction, "items" to cleanItems))
    }

    fun validateMealPlan(action: String, mealTitle: String, slot: String): ValidationResult {
        val normAction = normalizeAction(
            action,
            setOf("ADD", "MARK_COOKED"),
            mapOf("COOKED" to "MARK_COOKED", "DONE" to "MARK_COOKED", "COMPLETE" to "MARK_COOKED", "STAGE" to "ADD")
        ) ?: return ValidationResult.Invalid("VALIDATION_ERROR: Invalid updateMealPlan action '$action'. Use ADD or MARK_COOKED.")
        val cleanTitle = cleanText(mealTitle)
        if (cleanTitle.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Meal title is required.")
        }
        val normSlot = if (cleanText(slot).equals("breakfast", ignoreCase = true)) "Breakfast" else "Dinner"
        return ValidationResult.Valid(mapOf("action" to normAction, "mealTitle" to cleanTitle, "slot" to normSlot))
    }

    fun validateHabit(habitName: String, day: String): ValidationResult {
        val cleanHabit = cleanText(habitName)
        if (cleanHabit.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Habit name is required.")
        }
        val (normDay, fixes) = normalizeDateOrDay(day.ifBlank { "Today" })
        if (normDay.isNullOrBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Invalid day '$day'. Use Today, Yesterday, or Mon..Sun.")
        }
        return ValidationResult.Valid(mapOf("habitName" to cleanHabit, "day" to normDay), autoFixes = fixes)
    }

    fun validateRequiredText(fieldLabel: String, raw: String): ValidationResult {
        val clean = cleanText(raw)
        if (clean.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: $fieldLabel cannot be empty.")
        }
        return ValidationResult.Valid(mapOf(fieldLabel to clean))
    }

    fun validateSaveNote(title: String, folder: String, body: String): ValidationResult {
        val cleanTitle = cleanText(title)
        val cleanBody = body.trim()
        if (cleanTitle.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Note title cannot be empty.")
        }
        if (cleanBody.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Note body cannot be empty.")
        }
        val normFolder = normalizeFolder(folder)
        val fixes = if (folder.isNotBlank() && normFolder != folder.trim()) {
            listOf("folder:'$folder'->'$normFolder'")
        } else emptyList()
        return ValidationResult.Valid(
            args = mapOf("title" to cleanTitle, "folder" to normFolder, "body" to cleanBody),
            autoFixes = fixes
        )
    }

    fun validateManageProject(action: String, title: String, status: String): ValidationResult {
        val normAction = normalizeAction(
            action,
            setOf("ADD", "UPDATE", "PAUSE", "COMPLETE", "ARCHIVE", "DELETE"),
            mapOf("CREATE" to "ADD", "NEW" to "ADD", "DONE" to "COMPLETE", "REMOVE" to "DELETE")
        ) ?: return ValidationResult.Invalid("VALIDATION_ERROR: Invalid manageProject action '$action'. Use ADD, UPDATE, PAUSE, COMPLETE, ARCHIVE, or DELETE.")
        val cleanTitle = cleanText(title)
        if (cleanTitle.isBlank()) {
            return ValidationResult.Invalid("VALIDATION_ERROR: Project title is required.")
        }
        val normStatus = cleanText(status).uppercase(Locale.US)
            .takeIf { it in setOf("ACTIVE", "PAUSED", "DONE") } ?: "ACTIVE"
        return ValidationResult.Valid(mapOf("action" to normAction, "title" to cleanTitle, "status" to normStatus))
    }
}

/**
 * Guardrail 3 — Deterministic Loop Guard:
 * Enforces hard per-turn caps of max 2 consecutive tool calls, deduplication of identical
 * tool+argument invocations, max 1 self-correction retry, and a deadpan stop after 2 failures.
 */
class ToolLoopGuard(
    private val maxConsecutiveCalls: Int = MAX_CONSECUTIVE_TOOL_CALLS,
    private val maxFailures: Int = MAX_TOOL_FAILURES
) {
    private data class CallRecord(val ok: Boolean, val receipt: String)

    sealed interface GateDecision {
        data object Allow : GateDecision
        data class Deduplicated(val cachedOk: Boolean, val cachedReceipt: String) : GateDecision
        data class Blocked(val reason: String, val isFailureLimit: Boolean) : GateDecision
    }

    private val lock = Any()
    private val seenCalls = LinkedHashMap<String, CallRecord>()
    private var consecutiveCallCount = 0
    private var failureCount = 0
    private var dedupCount = 0

    val consecutiveCalls: Int get() = synchronized(lock) { consecutiveCallCount }
    val failures: Int get() = synchronized(lock) { failureCount }
    val deduplicatedCount: Int get() = synchronized(lock) { dedupCount }
    val isFailureLimitReached: Boolean get() = synchronized(lock) { failureCount >= maxFailures }
    val isCallCapReached: Boolean get() = synchronized(lock) { consecutiveCallCount >= maxConsecutiveCalls }

    fun reset() = synchronized(lock) {
        seenCalls.clear()
        consecutiveCallCount = 0
        failureCount = 0
        dedupCount = 0
    }

    fun beforeCall(toolName: String, normalizedArgs: String): GateDecision = synchronized(lock) {
        if (failureCount >= maxFailures) {
            return GateDecision.Blocked(
                reason = "STOP: Tool failure limit reached ($failureCount/$maxFailures). Do not call more tools.",
                isFailureLimit = true
            )
        }
        val sig = signatureFor(toolName, normalizedArgs)
        val existing = seenCalls[sig]
        if (existing != null) {
            dedupCount++
            if (!existing.ok) {
                failureCount++
                if (failureCount >= maxFailures) {
                    return GateDecision.Blocked(
                        reason = "STOP: Tool failure limit reached ($failureCount/$maxFailures). Do not retry the same failing call.",
                        isFailureLimit = true
                    )
                }
            }
            return GateDecision.Deduplicated(existing.ok, existing.receipt)
        }
        if (consecutiveCallCount >= maxConsecutiveCalls) {
            return GateDecision.Blocked(
                reason = "STOP: Maximum of $maxConsecutiveCalls tool calls per turn reached. Summarize what succeeded without calling more tools.",
                isFailureLimit = false
            )
        }
        return GateDecision.Allow
    }

    fun recordOutcome(
        toolName: String,
        normalizedArgs: String,
        ok: Boolean,
        receipt: String,
        countsAsNewCall: Boolean = true
    ) = synchronized(lock) {
        val sig = signatureFor(toolName, normalizedArgs)
        seenCalls[sig] = CallRecord(ok = ok, receipt = receipt)
        if (countsAsNewCall) {
            consecutiveCallCount++
        }
        if (!ok) {
            failureCount++
        }
    }

    private fun signatureFor(toolName: String, normalizedArgs: String): String {
        val normTool = toolName.trim().lowercase(Locale.US)
        val normArgs = normalizedArgs.lowercase(Locale.US)
            .replace(Regex("""\s+"""), " ")
            .trim()
        return "$normTool|$normArgs"
    }

    companion object {
        const val MAX_CONSECUTIVE_TOOL_CALLS = 2
        const val MAX_TOOL_FAILURES = 2
        const val MAX_SELF_CORRECTION_RETRIES = 1
        const val DEADPAN_FAILURE_FALLBACK =
            "That tool call failed twice, so I stopped trying. Check the details and try again."
    }
}
