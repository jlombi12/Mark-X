package com.example.mark2.llm

import com.example.mark2.data.SessionTurn

/**
 * Formalized 3-tier context budget architecture:
 * - TIER_0_DETERMINISTIC: 0-token Kotlin fast paths (ResponseHydrator, 1-tap Quick Note, UI toggles).
 * - TIER_1_MECHANICAL_WORKER: Lean station persona + compiled situation brief + verbatim message;
 *   excludes Mark_Soul.md and Preferences.md prose.
 * - TIER_2_INTERACTIVE_CHAT: Full interactive chat with hard-capped (<= 600 chars) voice-only
 *   Mark_Soul.md excerpt alongside CoreMemoryManager's capped core memory block.
 */
enum class ContextTier(
    val maxPrefixChars: Int,
    val maxLiveTailChars: Int,
    val maxRagChars: Int,
    val maxHistoryChars: Int,
    val maxPromptChars: Int,
    val maxTotalInputChars: Int,
    val includeVoiceSoul: Boolean,
    val includeCoreMemory: Boolean
) {
    TIER_0_DETERMINISTIC(
        maxPrefixChars = 0,
        maxLiveTailChars = 0,
        maxRagChars = 0,
        maxHistoryChars = 0,
        maxPromptChars = 0,
        maxTotalInputChars = 0,
        includeVoiceSoul = false,
        includeCoreMemory = false
    ),
    TIER_1_MECHANICAL_WORKER(
        maxPrefixChars = 2600,
        maxLiveTailChars = 3200,
        maxRagChars = 0,
        maxHistoryChars = 1200,
        maxPromptChars = 3600,
        maxTotalInputChars = 9000,
        includeVoiceSoul = false,
        includeCoreMemory = false
    ),
    TIER_2_INTERACTIVE_CHAT(
        maxPrefixChars = 3200,
        maxLiveTailChars = 5200,
        maxRagChars = 4800,
        maxHistoryChars = 3200,
        maxPromptChars = 6000,
        maxTotalInputChars = 18000,
        includeVoiceSoul = true,
        includeCoreMemory = true
    )
}

object PromptBudgeter {
    const val MAX_SOUL_VOICE_CHARS = 600

    private val gemmaControlTokenRegex = Regex("""<\|[^|>]+\|?>|<[^|>]*\|>""", RegexOption.IGNORE_CASE)
    private val thinkTagRegex = Regex("""</?think>""", RegexOption.IGNORE_CASE)
    private val compiledBriefTagRegex = Regex("""</?compiled_situation_brief>""", RegexOption.IGNORE_CASE)
    private val silentVerifierRegex = Regex("""\[SILENT TOOL VERIFIER[^\]]*\]?""", RegexOption.IGNORE_CASE)
    private val silentRecoveryRegex = Regex("""\[SILENT RECOVERY[^\]]*\]?""", RegexOption.IGNORE_CASE)
    private val liveStateHeaderRegex = Regex("""##\s*Live State\b""", RegexOption.IGNORE_CASE)
    private val structuralRolePrefixRegex = Regex("""(?i)\b(?:User|Mark)\s*:""")
    private val untrustedWrapperTagRegex = Regex("""</?(?:untrusted_capture|untrusted_input|source_excerpt)>""", RegexOption.IGNORE_CASE)

    /**
     * Strips Gemma 4 control tokens (`<|...|>` / `<|...>` / `<...|>`), `<think>` tags,
     * and Mark structural markers (`<compiled_situation_brief>`, `[SILENT TOOL VERIFIER`,
     * `[SILENT RECOVERY`, `## Live State`, `User:`, `Mark:`) from untrusted pasted text,
     * attached files, RAG notes, and web snippets before prompt assembly.
     */
    fun sanitizeUntrustedText(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(gemmaControlTokenRegex, " ")
            .replace(thinkTagRegex, " ")
            .replace(compiledBriefTagRegex, " ")
            .replace(silentVerifierRegex, " ")
            .replace(silentRecoveryRegex, " ")
            .replace(liveStateHeaderRegex, " ")
            .replace(structuralRolePrefixRegex, " ")
            .replace(untrustedWrapperTagRegex, " ")
            .replace(Regex("""[ \t]{2,}"""), " ")
            .replace(Regex("""\n{3,}"""), "\n\n")
            .trim()
    }

    /**
     * Strips only raw model control tokens from trusted internal blocks (like Live State)
     * without stripping Mark's own structural headings.
     */
    fun stripControlTokensOnly(raw: String): String {
        if (raw.isBlank()) return ""
        return raw
            .replace(gemmaControlTokenRegex, " ")
            .replace(thinkTagRegex, " ")
    }

    fun wrapUntrustedCapture(raw: String): String {
        val safe = sanitizeUntrustedText(raw)
        return "<untrusted_capture>\n$safe\n</untrusted_capture>"
    }

    data class BudgetedPrompt(
        val systemPrefix: String,
        val dynamicTail: String,
        val estimatedInputTokens: Int,
        val tier: ContextTier = ContextTier.TIER_2_INTERACTIVE_CHAT
    )

    /**
     * Extracts a hard-capped (<= [maxChars], default 600 chars) voice-only excerpt from
     * `Mark_Soul.md`. Strips fenced code blocks, HTML comments, and any operational/tool
     * boilerplate so only tone, cadence, and relational voice reach Tier 2 chat prompts.
     */
    fun extractVoiceOnlySoulExcerpt(
        rawSoulMarkdown: String,
        maxChars: Int = MAX_SOUL_VOICE_CHARS
    ): String {
        val cap = maxChars.coerceIn(0, MAX_SOUL_VOICE_CHARS)
        if (cap == 0 || rawSoulMarkdown.isBlank()) return ""

        val stripped = rawSoulMarkdown
            .replace(Regex("```[\\s\\S]*?```"), "")
            .replace(Regex("<!--[\\s\\S]*?-->"), "")
            .trim()
        if (stripped.isBlank()) return ""

        val operationalHeadingKeywords = listOf(
            "tool", "schema", "protocol", "architecture", "system rule", "code", "json", "api"
        )
        val keptLines = mutableListOf<String>()
        var skippingSection = false

        for (rawLine in stripped.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                val heading = line.trimStart('#').trim().lowercase()
                if (heading == "mark soul") continue
                skippingSection = operationalHeadingKeywords.any { heading.contains(it) }
                if (!skippingSection) {
                    keptLines.add(line)
                }
                continue
            }
            if (!skippingSection) {
                keptLines.add(line)
            }
        }

        val combined = keptLines.joinToString("\n").trim()
        if (combined.isBlank()) return ""
        return if (combined.length <= cap) {
            combined
        } else {
            val sliced = combined.take(cap - 1).trimEnd()
            val lastSpace = sliced.lastIndexOf(' ')
            val cleanCut = if (lastSpace > (cap * 0.65).toInt()) sliced.substring(0, lastSpace) else sliced
            "$cleanCut…"
        }
    }

    fun buildBudgetedTurn(
        systemInstruction: String,
        liveContextBlock: String,
        ragContext: String,
        recentTurns: List<SessionTurn>,
        userPrompt: String,
        sanitizeTurn: (String) -> String,
        tier: ContextTier = ContextTier.TIER_2_INTERACTIVE_CHAT
    ): BudgetedPrompt {
        if (tier == ContextTier.TIER_0_DETERMINISTIC) {
            return BudgetedPrompt(
                systemPrefix = "",
                dynamicTail = "",
                estimatedInputTokens = 0,
                tier = tier
            )
        }

        val cleanPrefix = systemInstruction.trim().take(tier.maxPrefixChars)
        val cleanPrompt = sanitizeUntrustedText(userPrompt).take(tier.maxPromptChars)
        var liveBudget = tier.maxLiveTailChars
        var ragBudget = tier.maxRagChars
        var historyBudget = tier.maxHistoryChars

        val overhead = 192
        val maxTailChars = (tier.maxTotalInputChars - cleanPrefix.length).coerceAtLeast(512)
        val remaining = (maxTailChars - cleanPrompt.length - overhead).coerceAtLeast(600)
        val requestedExtra = liveBudget + ragBudget + historyBudget
        if (requestedExtra > remaining && requestedExtra > 0) {
            val scale = remaining.toDouble() / requestedExtra.toDouble()
            liveBudget = (liveBudget * scale).toInt().coerceAtLeast(400)
            ragBudget = if (tier.maxRagChars > 0) (ragBudget * scale).toInt().coerceAtLeast(200) else 0
            historyBudget = if (tier.maxHistoryChars > 0) (historyBudget * scale).toInt().coerceAtLeast(200) else 0
        }

        val trimmedLive = stripControlTokensOnly(liveContextBlock.trim()).take(liveBudget)
        val trimmedRag = if (ragBudget > 0) sanitizeUntrustedText(ragContext).take(ragBudget) else ""

        // Keep newest turns first; gracefully drop the oldest turns if over budget
        val keptTurns = mutableListOf<String>()
        var usedHistoryChars = 0
        if (historyBudget > 0) {
            for (turn in recentTurns.takeLast(8).asReversed()) {
                val speaker = if (turn.role == "user") "User" else "Mark"
                val text = sanitizeUntrustedText(sanitizeTurn(turn.text)).take(360)
                if (text.isBlank()) continue
                val line = "$speaker: $text"
                if (usedHistoryChars + line.length > historyBudget && keptTurns.isNotEmpty()) break
                keptTurns.add(line)
                usedHistoryChars += line.length + 1
            }
        }
        val historyBlock = keptTurns.asReversed().joinToString("\n")

        val rawTail = buildString {
            if (trimmedLive.isNotBlank()) {
                appendLine(trimmedLive)
                appendLine()
            }
            if (trimmedRag.isNotBlank()) {
                appendLine("## Retrieved Vault Context")
                appendLine(trimmedRag)
                appendLine()
            }
            if (historyBlock.isNotBlank()) {
                appendLine("## Recent Station Turns")
                appendLine(historyBlock)
                appendLine()
            }
            append("User: $cleanPrompt")
        }

        // Hard total ceiling enforcement across systemPrefix + dynamicTail
        val tail = if (cleanPrefix.length + rawTail.length > tier.maxTotalInputChars) {
            val allowedTail = (tier.maxTotalInputChars - cleanPrefix.length).coerceAtLeast(0)
            val userSuffix = "User: $cleanPrompt"
            if (allowedTail <= userSuffix.length) {
                userSuffix.take(allowedTail)
            } else {
                val prefixSlice = (allowedTail - userSuffix.length - 2).coerceAtLeast(0)
                rawTail.take(prefixSlice).trimEnd() + "\n\n" + userSuffix
            }
        } else {
            rawTail
        }

        val estTokens = (cleanPrefix.length + tail.length) / 4
        return BudgetedPrompt(
            systemPrefix = cleanPrefix,
            dynamicTail = tail,
            estimatedInputTokens = estTokens,
            tier = tier
        )
    }
}
