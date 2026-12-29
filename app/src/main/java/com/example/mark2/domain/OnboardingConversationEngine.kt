package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import com.example.mark2.llm.LlmEngine
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolProvider
import com.google.ai.edge.litertlm.ToolSet
import com.google.ai.edge.litertlm.tool
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

enum class OnboardingGoalKind {
    PILLAR,
    PROJECT
}

data class ClassifiedOnboardingGoal(
    val kind: OnboardingGoalKind,
    val title: String,
    val subtitle: String,
    val suggestedPillarTitle: String = "",
)

data class ParsedUserIntro(
    val name: String,
    val whatYouDo: String,
)

enum class OnboardingSlideToolKind {
    USER_NAME,
    USER_OCCUPATION,
    HABITS,
    GOALS_AND_PILLARS,
    STARTER_CHORES,
    CURRENT_PLACE,
}

data class OnboardingSlideSaveResult(
    val savedFileName: String,
    val usedLlmTool: Boolean,
)

/**
 * Deterministic, zero-LLM classifier that maps broad ongoing life directions to Pillars
 * and concrete/finish-line goals to starter Projects during first-launch onboarding.
 */
object OnboardingGoalClassifier {

    private val learningRegex = Regex("""\b(learn\w*|study\w*|skill\w*|course\w*|education|read more)\b""")
    private val financeRegex = Regex("""\b(money|earn\w*|income|salary|save more|financ\w*|invest\w*|wealth|budget)\b""")
    private val freeTimeRegex = Regex("""\b(free time|hobb\w*|creative|creativity|fun|leisure)\b""")
    private val healthRegex = Regex("""\b(health\w*|fit\w*|sleep|exercise|workout|wellness)\b""")

    private val broadPhraseMarkers = listOf(
        "make more money",
        "earn more",
        "save more",
        "learn new things",
        "do more in my free time",
        "do more with my free time",
        "more free time",
        "spend more time",
        "be more ",
        "stay healthy",
        "get healthier",
        "get fit",
        "improve ",
        "grow my ",
        "better ",
        "work-life balance",
        "work life balance",
        "financial",
        "health & wellness",
        "health and wellness",
        "personal growth",
        "career growth",
        "creativity",
        "read more",
        "exercise more",
        "move more",
        "sleep better",
        "eat better",
        "stress less",
        "focus more",
        "stay organized"
    )

    private val broadSingleOrTwoWordTopics = setOf(
        "fitness",
        "finances",
        "finance",
        "money",
        "health",
        "career",
        "learning",
        "hobbies",
        "wellness",
        "family",
        "mindfulness",
        "creativity",
        "growth",
        "balance",
        "productivity",
        "relationships",
        "free time",
        "personal growth"
    )

    private val concreteProjectPrefixes = listOf(
        "get a new job",
        "find a new job",
        "land a new job",
        "switch careers",
        "change jobs",
        "run a ",
        "run my ",
        "train for ",
        "build ",
        "launch ",
        "finish ",
        "write ",
        "create ",
        "start a ",
        "start my ",
        "remodel ",
        "renovate ",
        "plan ",
        "buy a ",
        "pay off ",
        "pass ",
        "move to ",
        "learn spanish",
        "learn french",
        "learn japanese",
        "learn guitar",
        "learn piano",
        "learn coding",
        "learn python",
        "learn kotlin",
        "prepare for ",
        "complete ",
        "ship ",
        "publish ",
        "organize my "
    )

    fun classify(rawGoal: String): ClassifiedOnboardingGoal {
        val cleaned = rawGoal
            .trim()
            .replace(Regex("""\s+"""), " ")
            .trimEnd('.', '!', '?')
        val lower = cleaned.lowercase(Locale.US)

        if (cleaned.isBlank()) {
            return ClassifiedOnboardingGoal(
                kind = OnboardingGoalKind.PILLAR,
                title = "Personal Focus",
                subtitle = "Ongoing focus area"
            )
        }

        val isConcreteProject = concreteProjectPrefixes.any { lower.startsWith(it) || lower.contains(it) }
        val isBroadPillar = !isConcreteProject &&
            (
                broadPhraseMarkers.any { lower.contains(it) } ||
                    lower in broadSingleOrTwoWordTopics ||
                    cleaned.split(' ').size <= 2
                )

        val formattedTitle = formatGoalTitle(cleaned)

        return if (isBroadPillar) {
            // Check learningRegex BEFORE financeRegex so "learn" never falsely matches "earn".
            val mappedPillar = when {
                learningRegex.containsMatchIn(lower) -> "Learning & Growth"
                financeRegex.containsMatchIn(lower) -> "Finances"
                freeTimeRegex.containsMatchIn(lower) -> "Free Time & Hobbies"
                healthRegex.containsMatchIn(lower) -> "Health & Wellness"
                else -> formattedTitle
            }
            ClassifiedOnboardingGoal(
                kind = OnboardingGoalKind.PILLAR,
                title = mappedPillar,
                subtitle = formattedTitle.takeIf { !it.equals(mappedPillar, ignoreCase = true) }
                    ?: "Ongoing focus area",
                suggestedPillarTitle = mappedPillar
            )
        } else {
            val suggestedPillar = when {
                lower.contains("job") || lower.contains("career") -> "Career"
                lower.contains("marathon") || lower.contains("5k") || lower.contains("run ") || lower.contains("train for") ->
                    "Health & Wellness"
                financeRegex.containsMatchIn(lower) -> "Finances"
                learningRegex.containsMatchIn(lower) -> "Learning & Growth"
                else -> ""
            }
            ClassifiedOnboardingGoal(
                kind = OnboardingGoalKind.PROJECT,
                title = formattedTitle,
                subtitle = "Starter project",
                suggestedPillarTitle = suggestedPillar
            )
        }
    }

    /**
     * Classifies [rawGoals] into deduplicated Pillars and starter Projects (case-insensitive).
     */
    fun classifyAllDeduplicated(
        rawGoals: List<String>
    ): Pair<List<ClassifiedOnboardingGoal>, List<ClassifiedOnboardingGoal>> {
        val pillars = LinkedHashMap<String, ClassifiedOnboardingGoal>()
        val projects = LinkedHashMap<String, ClassifiedOnboardingGoal>()
        rawGoals.map { it.trim() }.filter { it.isNotBlank() }.forEach { raw ->
            val classified = classify(raw)
            val key = classified.title.lowercase(Locale.US)
            if (classified.kind == OnboardingGoalKind.PILLAR) {
                pillars.putIfAbsent(key, classified)
            } else {
                projects.putIfAbsent(key, classified)
            }
        }
        return pillars.values.toList() to projects.values.toList()
    }

    /**
     * Human-readable summary with accurate singular/plural grammar and deduplicated names.
     */
    fun formatSavedSummary(pillars: List<String>, projects: List<String>): String {
        val uniquePillars = pillars.map { it.trim() }.filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.US) }
        val uniqueProjects = projects.map { it.trim() }.filter { it.isNotBlank() }
            .distinctBy { it.lowercase(Locale.US) }
        val pillarLabel = if (uniquePillars.size == 1) "Pillar" else "Pillars"
        val projectLabel = if (uniqueProjects.size == 1) "starter Project" else "starter Projects"
        return when {
            uniquePillars.isNotEmpty() && uniqueProjects.isNotEmpty() ->
                "Saved ${uniquePillars.joinToString(", ")} as $pillarLabel and ${uniqueProjects.joinToString(", ")} as $projectLabel."
            uniquePillars.isNotEmpty() ->
                "Saved ${uniquePillars.joinToString(", ")} as $pillarLabel."
            uniqueProjects.isNotEmpty() ->
                "Saved ${uniqueProjects.joinToString(", ")} as $projectLabel."
            else -> "No goals added yet."
        }
    }

    private fun formatGoalTitle(input: String): String {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return trimmed
        return trimmed.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
        }
    }
}

/**
 * Deterministic parser for onboarding conversational replies (name/role + comma/line lists).
 */
object OnboardingConversationParser {

    private val leadingOccupationFillerRegex = Regex(
        """^(?:i\s*['’]?\s*m\s+(?:an?\s+)?|i\s+am\s+(?:an?\s+)?|i\s+work\s+as\s+(?:an?\s+)?|work\s+as\s+(?:an?\s+)?|my\s+job\s+is\s+(?:an?\s+)?)""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Strips leading filler prefixes like `"I'm a "`, `"Im a "`, `"I am a "`, `"I work as a "`
     * so saved role summaries and confirmations read naturally (e.g., `"Im a chef"` -> `"Chef"`).
     */
    fun cleanOccupationPhrase(raw: String): String {
        var cleaned = raw
            .trim()
            .replace(Regex("""\s+"""), " ")
            .trimEnd('.', '!', '?')
        while (leadingOccupationFillerRegex.containsMatchIn(cleaned)) {
            cleaned = cleaned.replaceFirst(leadingOccupationFillerRegex, "").trim()
        }
        cleaned = cleaned.replace(Regex("""^(?:a|an)\s+""", RegexOption.IGNORE_CASE), "").trim()
        if (cleaned.isEmpty()) return ""
        return cleaned.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
        }
    }

    fun parseNameAndRole(rawInput: String): ParsedUserIntro {
        val cleaned = rawInput
            .trim()
            .replace(Regex("""\s+"""), " ")
            .trimEnd('.', '!')
        if (cleaned.isBlank()) return ParsedUserIntro(name = "", whatYouDo = "")

        val introPatterns = listOf(
            Regex(
                """^(?:i['’]?m|i am|my name is|name is)\s+([A-Za-z][A-Za-z'’-]*)(?:\s*(?:,|—|-|and i['’]?m|and i am|and i work as|and i do|and i)\s*(.*))?$""",
                RegexOption.IGNORE_CASE
            ),
            Regex("""^([A-Za-z][A-Za-z'’-]*)\s*[,—\-:|]\s*(.+)$""")
        )

        for (pattern in introPatterns) {
            val match = pattern.find(cleaned)
            if (match != null) {
                val name = capitalizeFirstWord(match.groupValues[1].trim())
                val role = cleanOccupationPhrase(match.groupValues.getOrNull(2).orEmpty())
                return ParsedUserIntro(name = name, whatYouDo = role)
            }
        }

        val tokens = cleaned.split(' ').filter { it.isNotBlank() }
        return if (tokens.size == 1) {
            ParsedUserIntro(name = capitalizeFirstWord(tokens.first()), whatYouDo = "")
        } else {
            ParsedUserIntro(
                name = capitalizeFirstWord(tokens.first().trimEnd(',', '.')),
                whatYouDo = cleanOccupationPhrase(tokens.asSequence().drop(1).joinToString(" "))
            )
        }
    }

    fun cleanNameOnly(rawInput: String): String {
        val trimmed = rawInput.trim().replace(Regex("""\s+"""), " ").trimEnd('.', '!', '?')
        if (trimmed.isBlank()) return ""
        val stripped = trimmed.replaceFirst(
            Regex("""^(?:i\s*['’]?\s*m|i\s+am|my\s+name\s+is|call\s+me|name\s+is)\s+""", RegexOption.IGNORE_CASE),
            ""
        ).trim()
        val firstToken = stripped.split(Regex("""[\s,;—\-]+""")).firstOrNull().orEmpty()
        return if (firstToken.isNotBlank()) capitalizeFirstWord(firstToken) else ""
    }

    fun parseListItems(rawInput: String, maxItems: Int = 5): List<String> {
        if (rawInput.isBlank() || maxItems <= 0) return emptyList()
        val seen = LinkedHashSet<String>()
        rawInput
            .split(Regex("""[\n,;]+|\s+and\s+""", RegexOption.IGNORE_CASE))
            .map { it.trim().trimStart('-', '*', '•', ' ').trim() }
            .filter { it.isNotBlank() }
            .forEach { entry ->
                val normalized = entry.replaceFirstChar { ch ->
                    if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
                }
                val lower = normalized.lowercase(Locale.US)
                if (seen.none { it.lowercase(Locale.US) == lower }) {
                    seen.add(normalized)
                }
            }
        return seen.take(maxItems)
    }

    private fun capitalizeFirstWord(raw: String): String =
        raw.trim().lowercase(Locale.US).replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
        }
}

// ============================================================================
// STATELESS 1-TOOL-PER-SLIDE ONBOARDING TOOLSETS & DISPATCHER
// ============================================================================

class SaveUserNameToolSet(
    private val onSave: (String) -> String,
) : ToolSet {
    @Tool(description = "Save the user's preferred first name locally.")
    fun save_user_name(
        @ToolParam(description = "First name only, capitalized cleanly.") name: String,
    ): String = "OK: saved to ${onSave(name)}"
}

class SaveUserOccupationToolSet(
    private val onSave: (String) -> String,
) : ToolSet {
    @Tool(description = "Save what the user does for work locally (short noun phrase, no 'I am a').")
    fun save_user_occupation(
        @ToolParam(description = "Short occupation phrase, e.g., Chef or Product designer.") occupation: String,
    ): String = "OK: saved to ${onSave(occupation)}"
}

class SaveHabitsToolSet(
    private val onSave: (String) -> String,
) : ToolSet {
    @Tool(description = "Save starter daily habits locally as a comma-separated list.")
    fun save_habits(
        @ToolParam(description = "Comma-separated habit names, e.g., Walk, Read, Stretch.") habits_csv: String,
    ): String = "OK: saved to ${onSave(habits_csv)}"
}

class SaveGoalsAndPillarsToolSet(
    private val onSave: (String) -> String,
) : ToolSet {
    @Tool(description = "Save the user's goals locally as a comma-separated list.")
    fun save_goals_and_pillars(
        @ToolParam(description = "Comma-separated goals, e.g., Learn new things, Get a new job.") goals_csv: String,
    ): String = "OK: saved to ${onSave(goals_csv)}"
}

class SaveStarterChoresToolSet(
    private val onSave: (String) -> String,
) : ToolSet {
    @Tool(description = "Save 1 to 3 starter household chores locally as a comma-separated list.")
    fun save_starter_chores(
        @ToolParam(description = "Comma-separated chore titles (max 3).") chores_csv: String,
    ): String = "OK: saved to ${onSave(chores_csv)}"
}

class SaveCurrentPlaceToolSet(
    private val onSave: (String) -> String,
) : ToolSet {
    @Tool(description = "Pin the user's current spot locally with a short label like Home, Work, or Gym.")
    fun save_current_place(
        @ToolParam(description = "Short place name like Home, Work, or Gym.") place_name: String,
    ): String = "OK: saved to ${onSave(place_name)}"
}

object OnboardingSlideToolDispatcher {

    fun resolveGoalsSavedFileName(wrotePillars: Boolean, wroteProjects: Boolean): String = when {
        wrotePillars && wroteProjects ->
            "${MarkConfig.DESK_PILLARS_JSON.name} & ${MarkConfig.ODYSSEUS_PROFILE_JSON.name}"
        wrotePillars -> MarkConfig.DESK_PILLARS_JSON.name
        wroteProjects -> MarkConfig.ODYSSEUS_PROFILE_JSON.name
        else -> MarkConfig.DESK_PILLARS_JSON.name
    }

    /**
     * Runs a fresh, stateless single-tool Gemma 4 E4B call when [isModelReady] is true.
     * If the model is offline/warming, fails, times out, or skips calling the tool,
     * deterministically invokes [persist] directly and returns the real saved filename.
     */
    suspend fun executeSingleToolOrFallback(
        kind: OnboardingSlideToolKind,
        rawInput: String,
        isModelReady: Boolean,
        toolExecutor: (suspend (systemPrompt: String, userPrompt: String, toolProvider: ToolProvider) -> Boolean)? = null,
        persist: (String) -> String,
    ): OnboardingSlideSaveResult {
        val toolInvoked = AtomicBoolean(false)
        val savedFileRef = AtomicReference("")

        fun invokePersist(cleanedValue: String): String {
            val effective = cleanedValue.trim().ifBlank { rawInput.trim() }
            val fileName = persist(effective)
            savedFileRef.set(fileName)
            toolInvoked.set(true)
            return fileName
        }

        val (systemPrompt, toolSet) = when (kind) {
            OnboardingSlideToolKind.USER_NAME ->
                "Call save_user_name with the user's clean first name only. Reply briefly." to
                    SaveUserNameToolSet(::invokePersist)
            OnboardingSlideToolKind.USER_OCCUPATION ->
                "Call save_user_occupation with a concise occupation phrase (strip 'I am a' / 'Im a'). Reply briefly." to
                    SaveUserOccupationToolSet(::invokePersist)
            OnboardingSlideToolKind.HABITS ->
                "Call save_habits with a clean comma-separated list of habit names. Reply briefly." to
                    SaveHabitsToolSet(::invokePersist)
            OnboardingSlideToolKind.GOALS_AND_PILLARS ->
                "Call save_goals_and_pillars with a clean comma-separated list of the user's goals. Reply briefly." to
                    SaveGoalsAndPillarsToolSet(::invokePersist)
            OnboardingSlideToolKind.STARTER_CHORES ->
                "Call save_starter_chores with 1 to 3 clean comma-separated chore titles. Reply briefly." to
                    SaveStarterChoresToolSet(::invokePersist)
            OnboardingSlideToolKind.CURRENT_PLACE ->
                "Call save_current_place with the short place label (e.g., Home, Work, Gym). Reply briefly." to
                    SaveCurrentPlaceToolSet(::invokePersist)
        }

        if (isModelReady) {
            val executor = toolExecutor ?: { sys, usr, provider ->
                LlmEngine.runStatelessSingleToolTurn(
                    systemInstruction = sys,
                    userPrompt = usr,
                    toolProvider = provider
                )
            }
            runCatching {
                executor(systemPrompt, rawInput, tool(toolSet))
            }
        }

        if (toolInvoked.get()) {
            return OnboardingSlideSaveResult(
                savedFileName = savedFileRef.get(),
                usedLlmTool = true
            )
        }

        val fallbackFile = persist(rawInput.trim())
        return OnboardingSlideSaveResult(
            savedFileName = fallbackFile,
            usedLlmTool = false
        )
    }
}
