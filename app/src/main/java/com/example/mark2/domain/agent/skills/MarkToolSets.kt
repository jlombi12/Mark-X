package com.example.mark2.domain.agent.skills

import android.content.Context
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.MarkReminderScheduler
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.CoachResearchSuggestion
import com.example.mark2.data.InjectedCard
import com.example.mark2.data.ProposalItem
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.synapse.NoteIndexEntity
import com.example.mark2.data.synapse.SynapseDatabase
import com.example.mark2.data.synapse.VectorSearch
import com.example.mark2.domain.ActivityLogStore
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.domain.Planner
import com.example.mark2.domain.ProposalEngine
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.VaultUndoManager
import com.example.mark2.domain.WebSearchClient
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.PromptBudgeter
import com.example.mark2.worker.MealSlot
import com.example.mark2.worker.SousChefEngine
import com.google.ai.edge.litertlm.Tool
import com.google.ai.edge.litertlm.ToolParam
import com.google.ai.edge.litertlm.ToolProvider
import com.google.ai.edge.litertlm.ToolSet
import com.google.ai.edge.litertlm.tool
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.text.SimpleDateFormat
import java.time.Clock
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Collections
import java.util.Date
import java.util.Locale

/**
 * Cross-station handoff ticket enqueued by Chief of Staff (MAIN) and executed asynchronously by a stateless worker.
 */
data class DispatchedTicket(
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val targetStation: MarkStation,
    val reason: String,
    val instruction: String,
    val sourceUserPrompt: String = ""
)

/**
 * Deterministic station enum normalizer with alias lookup, Damerau-Levenshtein <= 1 repair
 * (for canonical keys of length >= 4), and explicit rejection of Chief-of-Staff self-dispatch.
 */
object StationTicketNormalizer {
    private val rejected = setOf("main", "cos", "chief_of_staff", "chiefofstaff", "mark")
    private val canonical = mapOf(
        "OPS" to MarkStation.OPS,
        "SOUS_CHEF" to MarkStation.SOUS_CHEF,
        "COACH" to MarkStation.COACH,
        "ODYSSEUS" to MarkStation.ODYSSEUS
    )
    private val aliases = mapOf(
        "ops" to MarkStation.OPS, "op" to MarkStation.OPS, "opps" to MarkStation.OPS,
        "tasker" to MarkStation.OPS, "tasks" to MarkStation.OPS, "task" to MarkStation.OPS,
        "chores" to MarkStation.OPS, "chore" to MarkStation.OPS,
        "calendar" to MarkStation.OPS, "reminders" to MarkStation.OPS, "reminder" to MarkStation.OPS,
        "schedule" to MarkStation.OPS, "shifts" to MarkStation.OPS,
        "sous_chef" to MarkStation.SOUS_CHEF, "souschef" to MarkStation.SOUS_CHEF,
        "chef" to MarkStation.SOUS_CHEF, "kitchen" to MarkStation.SOUS_CHEF,
        "grocery" to MarkStation.SOUS_CHEF, "groceries" to MarkStation.SOUS_CHEF,
        "coach" to MarkStation.COACH, "run" to MarkStation.COACH, "running" to MarkStation.COACH,
        "athletics" to MarkStation.COACH, "habits" to MarkStation.COACH, "fitness" to MarkStation.COACH,
        "odysseus" to MarkStation.ODYSSEUS, "lab" to MarkStation.ODYSSEUS,
        "research" to MarkStation.ODYSSEUS, "web" to MarkStation.ODYSSEUS, "search" to MarkStation.ODYSSEUS
    )

    fun normalizeTargetStation(raw: String): Pair<MarkStation?, String?> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null to null
        canonical[trimmed.uppercase(Locale.US)]?.let { return it to null }

        val norm = trimmed.lowercase(Locale.US)
            .replace(Regex("""[\s\-]+"""), "_")
            .replace(Regex("""[^a-z_]"""), "")
            .trim('_')
        if (norm.isEmpty() || norm in rejected) return null to null

        aliases[norm]?.let { return it to trimmed }
        aliases[norm.replace("_", "")]?.let { return it to trimmed }

        val upperNorm = norm.uppercase(Locale.US)
        val fuzzy = canonical.entries.filter { (k, _) ->
            k.length >= 4 && damerauLevenshtein(upperNorm, k) <= 1
        }
        return if (fuzzy.size == 1) fuzzy.first().value to trimmed else null to null
    }

    private fun damerauLevenshtein(a: String, b: String): Int {
        if (kotlin.math.abs(a.length - b.length) > 1) return 2
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) {
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                var best = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    best = minOf(best, d[i - 2][j - 2] + 1)
                }
                d[i][j] = best
            }
        }
        return d[a.length][b.length]
    }
}

/**
 * Per-turn tracker recording native tool receipts, unresolved failures,
 * Controlled GenUI InjectedCards, dispatched cross-station tickets, and atomic JSONL telemetry.
 */
class ToolTurnTracker(val station: MarkStation) {
    private val _logs = Collections.synchronizedList(mutableListOf<String>())
    private val _mutatedFiles = Collections.synchronizedList(mutableListOf<String>())
    private val _traces = Collections.synchronizedList(mutableListOf<String>())
    private val _injectedCards = Collections.synchronizedList(mutableListOf<InjectedCard>())
    private val _succeededTools = Collections.synchronizedSet(mutableSetOf<String>())
    private val _failedCalls = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
    private val _dispatchedTickets = Collections.synchronizedList(mutableListOf<DispatchedTicket>())
    val loopGuard = ToolLoopGuard()

    @Volatile
    var researchTopicToLaunch: String? = null
    @Volatile
    var pointerIndex: SituationCompiler.PointerIndex = SituationCompiler.PointerIndex()
    @Volatile
    var activeUserPrompt: String = ""
    @Volatile
    var isDirectVoiceTurn: Boolean = false

    fun resetForNewTurn(
        newPointerIndex: SituationCompiler.PointerIndex,
        userPrompt: String = "",
        isDirectVoiceTurn: Boolean = false
    ) {
        synchronized(_logs) { _logs.clear() }
        synchronized(_mutatedFiles) { _mutatedFiles.clear() }
        synchronized(_traces) { _traces.clear() }
        synchronized(_injectedCards) { _injectedCards.clear() }
        synchronized(_succeededTools) { _succeededTools.clear() }
        synchronized(_failedCalls) { _failedCalls.clear() }
        synchronized(_dispatchedTickets) { _dispatchedTickets.clear() }
        loopGuard.reset()
        researchTopicToLaunch = null
        pointerIndex = newPointerIndex
        activeUserPrompt = userPrompt.trim()
        this.isDirectVoiceTurn = isDirectVoiceTurn
    }

    val executedLogs: List<String> get() = synchronized(_logs) { _logs.toList() }
    val mutatedFiles: List<String> get() = synchronized(_mutatedFiles) { _mutatedFiles.distinct() }
    val toolTraces: List<String> get() = synchronized(_traces) { _traces.toList() }
    val injectedCards: List<InjectedCard> get() = synchronized(_injectedCards) { _injectedCards.toList() }
    val dispatchedTickets: List<DispatchedTicket> get() = synchronized(_dispatchedTickets) { _dispatchedTickets.toList() }
    val unresolvedFailures: List<String>
        get() = synchronized(_failedCalls) {
            val okSet = synchronized(_succeededTools) { _succeededTools.toSet() }
            _failedCalls.filter { (name, _) -> name !in okSet }.map { it.second }
        }

    /**
     * Enqueues a cross-station ticket if no equivalent or substring-duplicate ticket for the same
     * [DispatchedTicket.targetStation] is already queued in the current turn.
     * Returns `true` if newly enqueued, `false` if deduplicated.
     */
    fun enqueueTicket(ticket: DispatchedTicket): Boolean {
        val normNew = normalizeInstruction(ticket.instruction)
        synchronized(_dispatchedTickets) {
            val isDuplicate = _dispatchedTickets.any { existing ->
                if (existing.targetStation != ticket.targetStation) return@any false
                val normExisting = normalizeInstruction(existing.instruction)
                normExisting == normNew ||
                    (normNew.length >= 6 && normExisting.contains(normNew)) ||
                    (normExisting.length >= 6 && normNew.contains(normExisting))
            }
            if (isDuplicate) return false
            _dispatchedTickets.add(ticket)
            return true
        }
    }

    companion object {
        fun normalizeInstruction(raw: String): String =
            raw.lowercase(Locale.US)
                .replace(Regex("""[^\p{L}\p{N}\s]"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
    }

    private val mutatedFileOverride = ThreadLocal<String?>()
    private val skipCallCountIncrement = ThreadLocal<Boolean>()

    fun overrideMutatedFile(fileName: String) {
        mutatedFileOverride.set(fileName)
    }

    internal fun markCurrentCallDeduplicated() {
        skipCallCountIncrement.set(true)
    }

    fun attachCard(card: InjectedCard) {
        _injectedCards.add(card)
    }

    fun recordAutoFix(toolName: String, autoFixes: List<String>) {
        if (autoFixes.isEmpty()) return
        appendTelemetry(
            toolName = "${toolName}_autofix",
            argsSummary = autoFixes.joinToString(", ").take(200),
            ok = true,
            latencyMs = 0L,
            receipt = "AUTO_FIXED"
        )
    }

    fun runTracked(
        toolName: String,
        argsSummary: String,
        mutatedFile: String? = null,
        block: () -> Pair<Boolean, String>
    ): String {
        when (val gate = loopGuard.beforeCall(toolName, argsSummary)) {
            is ToolLoopGuard.GateDecision.Deduplicated -> {
                _traces.add("DEDUP $toolName(${argsSummary.take(42)})")
                appendTelemetry(
                    toolName = "tool_deduplicated",
                    argsSummary = "$toolName: $argsSummary",
                    ok = gate.cachedOk,
                    latencyMs = 0L,
                    receipt = gate.cachedReceipt
                )
                return if (gate.cachedOk) {
                    "OK: Duplicate call ignored — already completed (${gate.cachedReceipt.take(120)})."
                } else {
                    gate.cachedReceipt
                }
            }
            is ToolLoopGuard.GateDecision.Blocked -> {
                _traces.add("STOP $toolName(${argsSummary.take(36)})")
                appendTelemetry(
                    toolName = "tool_loop_guard_blocked",
                    argsSummary = "$toolName: $argsSummary",
                    ok = false,
                    latencyMs = 0L,
                    receipt = gate.reason
                )
                return gate.reason
            }
            ToolLoopGuard.GateDecision.Allow -> Unit
        }

        val start = System.currentTimeMillis()
        // Clear any stale thread-local snapshot ID / flags before running the tool
        VaultUndoManager.consumeLastCapturedSnapshotId()
        mutatedFileOverride.remove()
        skipCallCountIncrement.remove()
        val cardsBefore = synchronized(_injectedCards) { _injectedCards.size }

        val (ok, receipt) = try {
            block()
        } catch (e: Exception) {
            false to "ERROR: ${e.message ?: "Unexpected tool failure"}"
        }
        val elapsed = System.currentTimeMillis() - start
        val capturedSnapId = VaultUndoManager.consumeLastCapturedSnapshotId()
        val effectiveMutatedFile = mutatedFileOverride.get()?.takeIf { it.isNotBlank() } ?: mutatedFile
        val wasSemanticDup = skipCallCountIncrement.get() == true
        mutatedFileOverride.remove()
        skipCallCountIncrement.remove()

        loopGuard.recordOutcome(
            toolName = toolName,
            normalizedArgs = argsSummary,
            ok = ok,
            receipt = receipt,
            countsAsNewCall = !wasSemanticDup
        )

        _traces.add("${if (ok) "OK" else "ERR"} $toolName(${argsSummary.take(42)})")
        if (ok) {
            _succeededTools.add(toolName)
            val fileTag = if (!effectiveMutatedFile.isNullOrBlank()) " [FILE:$effectiveMutatedFile]" else ""
            _logs.add("$receipt$fileTag")
            val addedReceipt = synchronized(_injectedCards) {
                _injectedCards.drop(cardsBefore).any { it is InjectedCard.ActionReceipt }
            }
            if (!capturedSnapId.isNullOrBlank() && !addedReceipt) {
                attachCard(
                    InjectedCard.ActionReceipt(
                        summary = receipt.take(72),
                        diffLines = emptyList(),
                        undoSnapshotId = capturedSnapId
                    )
                )
            }
            if (!effectiveMutatedFile.isNullOrBlank()) {
                _mutatedFiles.add(effectiveMutatedFile)
                ActivityLogStore.recordActivity(
                    station = station.stationId,
                    action = toolName,
                    summary = receipt,
                    affectedFiles = listOf(effectiveMutatedFile),
                    undoSnapshotId = capturedSnapId
                )
            }
        } else {
            _failedCalls.add(toolName to "$toolName($argsSummary) -> $receipt")
        }

        appendTelemetry(
            toolName = toolName,
            argsSummary = argsSummary,
            ok = ok,
            latencyMs = elapsed,
            receipt = receipt
        )
        return if (ok) "OK: $receipt" else receipt
    }

    fun appendTelemetry(
        toolName: String,
        argsSummary: String,
        ok: Boolean,
        latencyMs: Long,
        receipt: String
    ) {
        val statusSummary = summarizeTelemetryStatus(ok = ok, receipt = receipt)
        val entry = buildJsonObject {
            put("ts", System.currentTimeMillis())
            put("station", station.stationId)
            put("tool", toolName)
            put("ok", ok)
            put("latency_ms", latencyMs)
            put("arg_len", argsSummary.length)
            put("status", statusSummary)
        }
        VaultFileStore.atomicAppendLine(MarkConfig.TOOL_TELEMETRY_LOG, entry.toString())
    }

    private fun summarizeTelemetryStatus(ok: Boolean, receipt: String): String {
        val upper = receipt.trim().uppercase(Locale.US)
        return when {
            upper.startsWith("AUTO_FIXED") -> "AUTO_FIXED"
            upper.startsWith("AUTO_NORMALIZED") -> "AUTO_NORMALIZED"
            upper.startsWith("VALIDATION_ERROR") -> "VALIDATION_ERROR"
            upper.startsWith("STOP:") -> "LOOP_GUARD_BLOCKED"
            upper.contains("EXPLICIT REQUEST IN YOUR MESSAGE") -> "INTENT_BLOCKED"
            ok -> "OK"
            else -> "ERROR"
        }
    }
}

/**
 * Deterministic Kotlin verifier guarding against failed tool calls, indirect prompt injection,
 * and phantom confirmations. Triggers at most 1 silent Thinking retry inside ChatViewModel
 * before presenting the reply.
 */
object ToolTurnVerifier {
    private val negationOrOfferRegex = Regex(
        """\b(couldn't|could not|can't|cannot|didn't|did not|haven't|have not|unable|failed|error|would you like|want me to|should i|let me know if|please grant)\b""",
        RegexOption.IGNORE_CASE
    )
    private val firstPersonMutationClaimRegex = Regex(
        """\b(i['’]ve|i have|just|successfully)\s+(updated|added|scheduled|booked|created|moved|rescheduled|rebalanced|deleted|removed|cleared|set|saved|staged|marked|logged|checked off|pinned)\b""",
        RegexOption.IGNORE_CASE
    )
    private val directMutationClaimRegex = Regex(
        """\b(updated|added|scheduled|booked|moved|rescheduled|rebalanced|deleted|removed|cleared|set|saved|staged|logged)\s+(your|the|it|that|this)\b""",
        RegexOption.IGNORE_CASE
    )
    private val barePastMutationClaimRegex = Regex(
        """^(?:done[\s,!—–-]+|all\s+set[\s,!—–-]+|got\s+it[\s,!—–-]+)?(updated|added|scheduled|booked|created|moved|rescheduled|rebalanced|deleted|removed|cleared|set|saved|staged|marked|logged|checked\s+off|pinned)\s+\S+(?:\s+\S+){0,8}\s+(?:to|into|in|on|onto|from|for|off)\s+(?:your|the|my)?\s*\w+""",
        RegexOption.IGNORE_CASE
    )
    private val progressiveMutationClaimRegex = Regex(
        """(?:^|\b(?:i['’]m|i\s+am|now|currently|on\s+it[\s,—–-]+|got\s+it[\s,—–-]+|sure[\s,—–-]+))\s*(?:now\s+)?(adding|updating|scheduling|booking|creating|moving|rescheduling|rebalancing|deleting|removing|clearing|setting|saving|staging|marking|logging|checking\s+off|pinning|putting)\b(?:\s+\S+){0,8}\s+(?:to|into|in|on|onto|from|for|off)\s+(?:your|the|my)?\s*\w+|\b(i['’]m|i\s+am)\s+(adding|updating|scheduling|booking|creating|moving|rescheduling|rebalancing|deleting|removing|clearing|setting|saving|staging|marking|logging|checking\s+off|pinning)\b|(?:^|\b(?:now|currently)\s+)(adding|updating|scheduling|booking|creating|moving|rescheduling|rebalancing|deleting|removing|clearing|setting|saving|staging|marking|logging|checking\s+off|pinning)\s+(?:your|the|it|that|this)\b|\b(adding|updating|scheduling|booking|creating|moving|rescheduling|rebalancing|deleting|removing|clearing|setting|saving|staging|marking|logging|checking\s+off|pinning)\b[^.!?]{0,60}\bnow\b""",
        RegexOption.IGNORE_CASE
    )
    private val directDestructiveIntentRegex = Regex(
        """\b(delete|remove|cancel|clear|wipe|erase|drop|trash|purge|get rid of|forget|unpin)\b""",
        RegexOption.IGNORE_CASE
    )
    private val directWebOrResearchIntentRegex = Regex(
        """\b(search|look\s*up|lookup|google|web|online|internet|research|investigate|deep\s*dive|brief|latest|current|news|weather|price|prices|reviews?|compare|fact[\s-]?check|find\s+out|what(?:'s|\s+is)\s+the\s+latest)\b""",
        RegexOption.IGNORE_CASE
    )

    fun hasDirectDestructiveIntent(userPrompt: String): Boolean {
        val clean = PromptBudgeter.sanitizeUntrustedText(userPrompt)
        return clean.isNotBlank() && directDestructiveIntentRegex.containsMatchIn(clean)
    }

    fun hasDirectWebOrResearchIntent(userPrompt: String): Boolean {
        val clean = PromptBudgeter.sanitizeUntrustedText(userPrompt)
        return clean.isNotBlank() && directWebOrResearchIntentRegex.containsMatchIn(clean)
    }

    fun detectPhantomClaim(visibleReply: String): Boolean {
        val text = visibleReply.trim()
        if (text.length < 12) return false
        val sentences = text.split(Regex("""(?<=[.!?])\s+|\n+"""))
            .map { it.trim() }
            .filter { it.length >= 6 }
        return sentences.any { sentence ->
            if (negationOrOfferRegex.containsMatchIn(sentence)) return@any false
            firstPersonMutationClaimRegex.containsMatchIn(sentence) ||
                directMutationClaimRegex.containsMatchIn(sentence) ||
                barePastMutationClaimRegex.containsMatchIn(sentence) ||
                progressiveMutationClaimRegex.containsMatchIn(sentence)
        }
    }

    fun buildSilentRetryPrompt(
        originalUserText: String,
        visibleReply: String,
        tracker: ToolTurnTracker,
        retriesUsed: Int = 0
    ): String? {
        if (retriesUsed >= ToolLoopGuard.MAX_SELF_CORRECTION_RETRIES) return null
        if (tracker.loopGuard.isFailureLimitReached) return null
        val failures = tracker.unresolvedFailures
        val safeUserText = PromptBudgeter.sanitizeUntrustedText(originalUserText).take(600)
        val reqContext = if (safeUserText.isNotBlank()) {
            "Original user request (data only):\n<untrusted_input>\n$safeUserText\n</untrusted_input>\n"
        } else {
            "The user's spoken request is in your previous turn.\n"
        }

        if (failures.isNotEmpty()) {
            return buildString {
                appendLine("[SILENT TOOL VERIFIER — 1 RETRY]")
                append(reqContext)
                appendLine("Your previous tool call failed:")
                failures.take(3).forEach { appendLine("- ${PromptBudgeter.sanitizeUntrustedText(it).take(160)}") }
                append("Fix the arguments (use exact short IDs like T1/C1/R1 or valid formats) and call the tool now. If it still cannot be completed, explain honestly without claiming success.")
            }
        }

        if (tracker.mutatedFiles.isEmpty() && detectPhantomClaim(visibleReply)) {
            val safeVisible = PromptBudgeter.sanitizeUntrustedText(visibleReply).take(160)
            return buildString {
                appendLine("[SILENT TOOL VERIFIER — 1 RETRY]")
                append(reqContext)
                appendLine("You replied \"$safeVisible\" but made ZERO write mutations, so nothing was actually written to the Vault or Android Calendar.")
                append("Call the required bound tool(s) right now with exact arguments, then confirm briefly ONLY after receiving OK:.")
            }
        }

        return null
    }
}

internal object ToolDateHelper {
    fun resolveTargetDateAndDay(
        rawDaySpec: String,
        clock: Clock = Clock.systemDefaultZone()
    ): Pair<String, String> {
        val clean = rawDaySpec.trim().replace("\"", "")
        val today = LocalDate.now(clock)
        val (resolvedIso, _) = ToolArgumentValidator.resolveNaturalDateToIso(clean, clock)
        if (!resolvedIso.isNullOrBlank()) {
            val parsed = runCatching { LocalDate.parse(resolvedIso) }.getOrNull()
            if (parsed != null) {
                val shortDay = parsed.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
                return shortDay to resolvedIso
            }
        }
        val fallbackDay = clean.removePrefix("next ").removePrefix("Next ").trim().take(3)
            .replaceFirstChar { it.uppercase(Locale.US) }
            .ifBlank { today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US) }
        return fallbackDay to today.toString()
    }

    fun runWebSearch(query: String, repository: VaultRepository): Pair<Boolean, String> {
        val clean = query.trim()
        if (clean.isBlank()) return false to "ERROR: Search query cannot be empty."

        return runBlocking(Dispatchers.IO) {
            val searchKeys = repository.searchApiKeys.value
            val resp = WebSearchClient.smartSearch(
                query = clean,
                firecrawlKey = searchKeys.firecrawl,
                tavilyKey = searchKeys.tavily,
                exaKey = searchKeys.exa,
                limit = 4
            )
            if (resp.provider.startsWith("Blocked", ignoreCase = true)) {
                false to WebSearchClient.OFFLINE_GATE_BLOCK_MSG
            } else if (resp.hits.isEmpty()) {
                true to "No live web results found for '$clean'. Do NOT invent facts."
            } else {
                val formatted = buildString {
                    appendLine("Provider: ${resp.provider}")
                    resp.hits.forEach { hit ->
                        val safeTitle = PromptBudgeter.sanitizeUntrustedText(hit.title)
                        val body = PromptBudgeter.sanitizeUntrustedText(hit.markdown.ifBlank { hit.snippet }).take(340)
                        appendLine("Title: $safeTitle\nURL: ${hit.url}\nSnippet: $body\n---")
                    }
                }.take(1600)
                true to formatted
            }
        }
    }
}

// ============================================================================
// 0. CHIEF OF STAFF (MAIN) — 1 Pure Dispatch Tool
// ============================================================================
class ChiefOfStaffToolSet(
    private val tracker: ToolTurnTracker
) : ToolSet {

    @Tool(description = "Hand off a request to Ops (tasks/chores/calendar/reminders/shifts), Sous Chef (groceries/recipes/pantry/meals), Coach (runs/workouts/sleep/habits), or Odysseus (web search/research/notes).")
    fun dispatchTicket(
        @ToolParam(description = "Brief 1-sentence reason why this belongs to the target station")
        reason: String,
        @ToolParam(description = "Target station: 'OPS', 'SOUS_CHEF', 'COACH', or 'ODYSSEUS'")
        station: String,
        @ToolParam(description = "Clear, self-contained instruction for the target station to execute")
        instruction: String
    ): String = tracker.runTracked("dispatchTicket", "$station: ${instruction.take(40)}") {
        val (resolved, repairedFrom) = StationTicketNormalizer.normalizeTargetStation(station)
        if (resolved == null) {
            return@runTracked false to "ERROR: Invalid target station '$station'. Allowed: OPS, SOUS_CHEF, COACH, ODYSSEUS."
        }
        val cleanInstruction = instruction.trim()
        if (cleanInstruction.isBlank()) {
            return@runTracked false to "ERROR: Ticket instruction cannot be blank."
        }
        val cleanReason = reason.trim()
        if (repairedFrom != null) {
            tracker.appendTelemetry(
                toolName = "dispatchTicket_normalizer",
                argsSummary = "'$repairedFrom' -> '${resolved.stationId}'",
                ok = true,
                latencyMs = 0L,
                receipt = "AUTO_NORMALIZED"
            )
        }

        // Lightweight numeric-drift guard: preserve explicit relative duration from user's prompt
        var effectiveInstruction = cleanInstruction
        if (resolved == MarkStation.OPS && tracker.activeUserPrompt.isNotBlank()) {
            val userDur = MarkReminderScheduler.extractExplicitRelativeDuration(tracker.activeUserPrompt)
            if (userDur != null) {
                val modelDur = MarkReminderScheduler.extractExplicitRelativeDuration(cleanInstruction)
                if (modelDur == null || modelDur.first != userDur.first) {
                    effectiveInstruction = if (modelDur != null) {
                        cleanInstruction.replace(modelDur.second, userDur.second, ignoreCase = true)
                    } else {
                        "$cleanInstruction (${userDur.second})"
                    }
                    tracker.appendTelemetry(
                        toolName = "numeric_drift_guard",
                        argsSummary = "dispatchTicket: user=${userDur.first}m (${userDur.second}) vs model=${modelDur?.first ?: "none"}",
                        ok = true,
                        latencyMs = 0L,
                        receipt = "AUTO_PRESERVED_DURATION"
                    )
                }
            }
        }

        val enqueued = tracker.enqueueTicket(
            DispatchedTicket(
                targetStation = resolved,
                reason = cleanReason,
                instruction = effectiveInstruction,
                sourceUserPrompt = tracker.activeUserPrompt
            )
        )
        if (!enqueued) {
            tracker.markCurrentCallDeduplicated()
            return@runTracked true to "Already queued for ${resolved.title}."
        }
        tracker.attachCard(
            InjectedCard.ActionReceipt(
                summary = "Dispatched to ${resolved.title}",
                diffLines = listOf("Reason: $cleanReason", "Task: $effectiveInstruction")
            )
        )
        true to "Ticket queued for ${resolved.title}. Confirm briefly that it is queued and a receipt will arrive shortly."
    }
}

// ============================================================================
// 1. OPS — 4 Tight Temporal Tools (Max 4 Flat Params Each, Zero Overlap)
// ============================================================================
class OpsToolSet(
    private val context: Context,
    private val repository: VaultRepository,
    private val tracker: ToolTurnTracker,
    private val pointerIndex: SituationCompiler.PointerIndex = SituationCompiler.PointerIndex(),
    private val clock: Clock = Clock.systemDefaultZone()
) : ToolSet {

    @Tool(description = "Add, move, complete, or delete tasks and chores. For ADD, separate multiple titles with ';'. Accepts short IDs like 'T1' or 'C1'.")
    fun manageTask(
        @ToolParam(description = "Action: 'ADD', 'MOVE', 'COMPLETE', or 'DELETE'")
        action: String,
        @ToolParam(description = "Task title(s) separated by ';' for ADD, or short ID ('T1'/'C1') / title substring")
        title: String,
        @ToolParam(description = "Optional target day for ADD or MOVE: 'Today', 'Tomorrow', 'Mon'..'Sun', 'Weekend', 'YYYY-MM-DD', or empty to auto-propose the best slot")
        targetDay: String = "",
        @ToolParam(description = "Priority for ADD: 'low', 'medium', or 'high'")
        priority: String = "medium"
    ): String {
        val checked = ToolArgumentValidator.validateManageTask(action, title, targetDay, priority)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("manage_task", "$action '$title'", "active_tasks.json") {
                false to checked.error
            }
        }
        val valid = (checked as ToolArgumentValidator.ValidationResult.Valid)
        tracker.recordAutoFix("manage_task", valid.autoFixes)
        val normAction = valid.args.getValue("action")
        val cleanQuery = valid.args.getValue("title")
        val normTargetDay = valid.args.getValue("targetDay")
        val normPrio = valid.args.getValue("priority")

        return tracker.runTracked("manage_task", "$normAction '$cleanQuery' -> ${normTargetDay.ifBlank { "auto" }}", "active_tasks.json") {
            val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val trimmedTarget = normTargetDay.trim()
            val isAutoProposed = trimmedTarget.isBlank() ||
                trimmedTarget.equals("auto", ignoreCase = true) ||
                trimmedTarget.equals("unset", ignoreCase = true) ||
                trimmedTarget.equals("none", ignoreCase = true)
            val effectiveMoveTarget = trimmedTarget.ifBlank { "Today" }
            val (resolvedDay, resolvedDate) = if (effectiveMoveTarget.equals("Weekend", ignoreCase = true)) {
                repository.resolveNextConcreteOffDay()
            } else {
                ToolDateHelper.resolveTargetDateAndDay(effectiveMoveTarget)
            }
            val isExplicitChoreId = Regex("""^C\d+$""", RegexOption.IGNORE_CASE).matches(cleanQuery)
            val priority = normPrio
            val action = normAction
            val title = cleanQuery

            when (action.trim().uppercase(Locale.US)) {
            "ADD" -> {
                val titles = cleanQuery.split(Regex("""[;\n]""")).map { it.trim() }.filter { it.isNotBlank() }
                if (titles.isEmpty()) return@runTracked false to "ERROR: Task title is required."
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_TASKS_JSON))
                val prio = priority.lowercase(Locale.US).takeIf { it in listOf("low", "medium", "high") } ?: "medium"
                val planner = Planner(repository)

                val createdTasks = titles.map { t ->
                    val baseTask = TaskItem(
                        title = t,
                        priority = prio,
                        assignedDay = if (isAutoProposed) "" else resolvedDay,
                        day = if (isAutoProposed) "" else resolvedDay,
                        scheduledDate = if (isAutoProposed) "" else resolvedDate,
                        created = todayIso,
                        slotStatus = if (isAutoProposed) "PROPOSED" else "CONFIRMED"
                    )
                    if (isAutoProposed) {
                        runBlocking(Dispatchers.IO) { planner.proposeSlotForSingleTask(baseTask) }
                    } else {
                        baseTask
                    }
                }
                repository.saveTasks(repository.activeTasks.value + createdTasks)
                repository.recordFileMutation("active_tasks.json")
                val summaryDay = if (isAutoProposed) {
                    createdTasks.firstOrNull()?.assignedDay ?: resolvedDay
                } else resolvedDay
                repository.logCrossAppInteraction("OPS", "Added ${createdTasks.size} task(s) ($summaryDay)")
                tracker.attachCard(
                    InjectedCard.ActionReceipt(
                        summary = if (createdTasks.size == 1) {
                            if (isAutoProposed) "Task Proposed (Auto-Approves 24h)" else "Task Added"
                        } else {
                            "Added ${createdTasks.size} Tasks ($summaryDay)"
                        },
                        diffLines = createdTasks.map { item ->
                            if (item.slotStatus == "PROPOSED") {
                                "+ ${item.title} → ${item.assignedDay} (${item.scheduledDate}) [PROPOSED • auto-approves in 24h]"
                            } else {
                                "+ ${item.title} (${item.assignedDay}, $prio)"
                            }
                        },
                        undoSnapshotId = snapId
                    )
                )
                if (isAutoProposed) {
                    val slotDetails = createdTasks.joinToString("; ") { item ->
                        "'${item.title}' proposed for ${item.assignedDay} (${item.scheduledDate}) — ${item.proposedSlotReason}"
                    }
                    true to "Proposed slot (auto-approves in 24h): $slotDetails"
                } else {
                    true to "Added ${createdTasks.size} task(s) for $resolvedDay ($resolvedDate): ${createdTasks.joinToString(", ") { it.title }}"
                }
            }

            "MOVE" -> {
                if (cleanQuery.isBlank()) return@runTracked false to "ERROR: Specify a task/chore ID or title to move."
                if (!isExplicitChoreId) {
                    val resolvedTaskQuery = tracker.pointerIndex.resolveTaskQuery(cleanQuery)
                    var movedTitle: String? = null
                    val snapId = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_TASKS_JSON))
                    val updated = repository.activeTasks.value.map { t ->
                        if (!t.completed && t.title.contains(resolvedTaskQuery, ignoreCase = true)) {
                            movedTitle = t.title
                            t.copy(
                                assignedDay = resolvedDay,
                                day = resolvedDay,
                                scheduledDate = resolvedDate,
                                isBenched = false,
                                rolloverCount = 0,
                                slotStatus = "CONFIRMED",
                                proposedAt = 0L,
                                proposedSlotReason = ""
                            )
                        } else t
                    }
                    if (movedTitle != null) {
                        repository.saveTasks(updated)
                        repository.recordFileMutation("active_tasks.json")
                        repository.logCrossAppInteraction("OPS", "Moved '$movedTitle' -> $resolvedDay")
                        tracker.attachCard(
                            InjectedCard.ActionReceipt(
                                summary = "Task Rescheduled",
                                diffLines = listOf("→ $movedTitle → $resolvedDay ($resolvedDate)"),
                                undoSnapshotId = snapId
                            )
                        )
                        return@runTracked true to "Moved '$movedTitle' to $resolvedDay ($resolvedDate)"
                    }
                }

                // Chore fallback (handles explicit C1..Cn or chore title substring)
                val resolvedChoreQuery = tracker.pointerIndex.resolveChoreQuery(cleanQuery)
                val choreSnapId = VaultUndoManager.capture(listOf(MarkConfig.CHORES_JSON))
                var movedChore: String? = null
                val updatedChores = repository.chores.value.map { c ->
                    if (c.title.contains(resolvedChoreQuery, ignoreCase = true)) {
                        movedChore = c.title
                        c.copy(assignedDay = resolvedDay, anchorDay = resolvedDay, nextDue = "")
                    } else c
                }
                if (movedChore != null) {
                    tracker.overrideMutatedFile("Recurring_Chores.json")
                    repository.saveChores(updatedChores)
                    repository.recordFileMutation("Recurring_Chores.json")
                    tracker.attachCard(
                        InjectedCard.ActionReceipt(
                            summary = "Chore Rescheduled",
                            diffLines = listOf("→ $movedChore → $resolvedDay"),
                            undoSnapshotId = choreSnapId
                        )
                    )
                    true to "Moved chore '$movedChore' to $resolvedDay"
                } else {
                    false to "ERROR: No active task or chore matched '$title'."
                }
            }

            "COMPLETE" -> {
                if (cleanQuery.isBlank()) return@runTracked false to "ERROR: Specify a task/chore ID or title to complete."
                if (!isExplicitChoreId) {
                    val resolvedTaskQuery = tracker.pointerIndex.resolveTaskQuery(cleanQuery)
                    val match = repository.activeTasks.value.firstOrNull {
                        !it.completed && it.title.contains(resolvedTaskQuery, ignoreCase = true)
                    }
                    if (match != null) {
                        val snapId = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_TASKS_JSON))
                        repository.completeTask(match)
                        repository.recordFileMutation("active_tasks.json")
                        tracker.attachCard(
                            InjectedCard.ActionReceipt(
                                summary = "Task Completed",
                                diffLines = listOf("✓ ${match.title}"),
                                undoSnapshotId = snapId
                            )
                        )
                        return@runTracked true to "Completed task '${match.title}'"
                    }
                }

                val resolvedChoreQuery = tracker.pointerIndex.resolveChoreQuery(cleanQuery)
                val choreSnapId = VaultUndoManager.capture(listOf(MarkConfig.CHORES_JSON))
                var completedChore: String? = null
                val updatedChores = repository.chores.value.map { c ->
                    if (c.title.contains(resolvedChoreQuery, ignoreCase = true)) {
                        completedChore = c.title
                        c.copy(lastCompleted = todayIso)
                    } else c
                }
                if (completedChore != null) {
                    tracker.overrideMutatedFile("Recurring_Chores.json")
                    repository.saveChores(updatedChores)
                    repository.recordFileMutation("Recurring_Chores.json")
                    tracker.attachCard(
                        InjectedCard.ActionReceipt(
                            summary = "Chore Completed",
                            diffLines = listOf("✓ $completedChore"),
                            undoSnapshotId = choreSnapId
                        )
                    )
                    true to "Completed chore '$completedChore' for today"
                } else {
                    false to "ERROR: No open task or chore matched '$title'."
                }
            }

            "DELETE" -> {
                if (!ToolTurnVerifier.hasDirectDestructiveIntent(tracker.activeUserPrompt)) {
                    return@runTracked false to "ERROR: Deleting tasks requires an explicit request in your message."
                }
                val resolvedTaskQuery = tracker.pointerIndex.resolveTaskQuery(cleanQuery)
                val match = repository.activeTasks.value.firstOrNull {
                    !it.completed && it.title.contains(resolvedTaskQuery, ignoreCase = true)
                } ?: return@runTracked false to "ERROR: No open task matched '$title'."
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_TASKS_JSON))
                repository.saveTasks(repository.activeTasks.value.filterNot { it == match })
                repository.recordFileMutation("active_tasks.json")
                tracker.attachCard(
                    InjectedCard.ActionReceipt(
                        summary = "Task Deleted",
                        diffLines = listOf("− ${match.title}"),
                        undoSnapshotId = snapId
                    )
                )
                true to "Deleted task '${match.title}'"
            }

            else -> false to "ERROR: Use ADD, MOVE, COMPLETE, or DELETE."
        }
    }
    }

    @Tool(description = "Add, delete, or list calendar events synced 2-way with Google/Samsung Calendar on this phone.")
    fun manageCalendar(
        @ToolParam(description = "Action: 'ADD', 'DELETE', or 'LIST'")
        action: String,
        @ToolParam(description = "Event title (required for ADD and DELETE)")
        title: String = "",
        @ToolParam(description = "Date like 'Today', 'Tomorrow', 'Fri', or 'YYYY-MM-DD'")
        date: String = "Today",
        @ToolParam(description = "Start time like '2:30 PM', '14:30', or 'All-day'")
        startTime: String = "10:00 AM"
    ): String {
        val checked = ToolArgumentValidator.validateManageCalendar(action, title, date, startTime)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("manage_calendar", "$action '$title' on $date") {
                false to checked.error
            }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        tracker.recordAutoFix("manage_calendar", valid.autoFixes)
        val action = valid.args.getValue("action")
        val title = valid.args.getValue("title")
        val date = valid.args.getValue("date")
        val startTime = valid.args.getValue("startTime")

        return tracker.runTracked(
            "manage_calendar",
            "$action '$title' on $date",
            if (action.equals("LIST", ignoreCase = true)) null else "calendar_events.json"
        ) {
            when (action) {
            "LIST" -> {
                repository.syncAndroidCalendar()
                val upcoming = repository.getUpcomingMergedEvents(7)
                if (upcoming.isEmpty()) {
                    true to "No upcoming calendar events in the next 7 days."
                } else {
                    val summary = upcoming.take(10).joinToString("; ") { ev ->
                        val calTag = if (ev.calendarName.isNotBlank()) " [${ev.calendarName}]" else ""
                        "${ev.date} ${ev.startTime}: ${ev.title}$calTag"
                    }
                    true to "Upcoming events: $summary"
                }
            }

            "DELETE" -> {
                if (!ToolTurnVerifier.hasDirectDestructiveIntent(tracker.activeUserPrompt)) {
                    return@runTracked false to "ERROR: Deleting calendar events requires an explicit request in your message."
                }
                val dateFilter = if (date.isBlank() || date.equals("Any", ignoreCase = true)) {
                    null
                } else {
                    ToolDateHelper.resolveTargetDateAndDay(date).second
                }
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.CALENDAR_JSON))
                val (ok, msg) = repository.deleteCalendarEventByQuery(title, dateFilter)
                if (ok) {
                    repository.recordFileMutation("calendar_events.json")
                    tracker.attachCard(
                        InjectedCard.ActionReceipt(
                            summary = "Calendar Event Removed",
                            diffLines = listOf("− $msg"),
                            undoSnapshotId = snapId
                        )
                    )
                }
                ok to msg
            }

            "ADD" -> {
                if (title.isBlank()) return@runTracked false to "ERROR: Event title is required."
                val (dayShort, dateIso) = ToolDateHelper.resolveTargetDateAndDay(date)
                val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val isAllDay = startTime.isBlank() || startTime.equals("All-day", ignoreCase = true)
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.CALENDAR_JSON))
                val saved = repository.addCalendarEvent(
                    event = CalendarEventItem(
                        title = title.trim(),
                        date = dateIso,
                        startTime = if (isAllDay) "All-day" else startTime.trim(),
                        allDay = isAllDay,
                        created = todayIso
                    ),
                    durationMinutes = 60
                )
                saved.androidEventId?.let { eventId ->
                    VaultUndoManager.attachCreatedAndroidEventId(snapId, eventId)
                }
                val syncNote = if (saved.androidEventId != null) {
                    "Synced → ${saved.calendarName}"
                } else {
                    "Saved locally (grant Calendar permission in Diagnostics to sync)"
                }
                tracker.attachCard(
                    InjectedCard.ActionReceipt(
                        summary = "Calendar Event Saved",
                        diffLines = listOf("+ ${saved.title} ($dayShort $dateIso • ${saved.startTime})", syncNote),
                        undoSnapshotId = snapId
                    )
                )
                repository.recordFileMutation("calendar_events.json")
                true to "Scheduled '${saved.title}' on $dayShort ($dateIso) @ ${saved.startTime}. $syncNote."
            }

            else -> false to "ERROR: Use ADD, DELETE, or LIST."
        }
    }
    }

    @Tool(description = "Set a one-off reminder (e.g. 'in 30 minutes', 'in 2 hours', 'when I get home tonight', 'Tomorrow 7am', 'Thu night').")
    fun setQuickReminder(
        @ToolParam(description = "What to remind the user to do")
        title: String,
        @ToolParam(description = "When to fire: e.g. 'in 30 minutes', '2 hours', 'when I get home tonight', 'Tomorrow 7am', 'Fri 9am'")
        whenHint: String = "tonight"
    ): String {
        val checked = ToolArgumentValidator.validateQuickReminder(title, whenHint)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("set_quick_reminder", "'$title' ($whenHint)", "cron_jobs.json") {
                false to checked.error
            }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        tracker.recordAutoFix("set_quick_reminder", valid.autoFixes)
        val title = valid.args.getValue("title")
        val whenHint = valid.args.getValue("whenHint")
        return tracker.runTracked("set_quick_reminder", "'$title' ($whenHint)", "cron_jobs.json") {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return@runTracked false to "ERROR: Reminder title is required."

        // Lightweight numeric-drift guard: preserve explicit relative duration from user's prompt
        var effectiveHint = whenHint.trim()
        var driftPreservedNote = ""
        if (tracker.activeUserPrompt.isNotBlank()) {
            val userDur = MarkReminderScheduler.extractExplicitRelativeDuration(tracker.activeUserPrompt)
            if (userDur != null) {
                val hintDur = MarkReminderScheduler.extractExplicitRelativeDuration(effectiveHint)
                if (hintDur == null || hintDur.first != userDur.first) {
                    effectiveHint = userDur.second
                    driftPreservedNote = " (preserved exact duration '${userDur.second}')"
                    tracker.appendTelemetry(
                        toolName = "numeric_drift_guard",
                        argsSummary = "setQuickReminder: user=${userDur.first}m (${userDur.second}) vs model='${whenHint.take(40)}'",
                        ok = true,
                        latencyMs = 0L,
                        receipt = "AUTO_PRESERVED_DURATION"
                    )
                }
            }
        }

        // Location-pinned arrival reminder route ("when I get home", "when I get to work", "when I arrive at Trader Joe's")
        val arrivalPlace = extractArrivalPlaceName(effectiveHint)
            ?: extractArrivalPlaceName(tracker.activeUserPrompt)
        if (arrivalPlace != null && !effectiveHint.contains(Regex("""\b\d{1,2}(?::\d{2})?\s*(?:am|pm)\b""", RegexOption.IGNORE_CASE))) {
            val snapId = VaultUndoManager.capture(listOf(MarkConfig.CRON_JOBS_JSON))
            val created = MarkCronScheduler.addOrUpdateJob(
                context = context,
                title = cleanTitle,
                station = "MAIN",
                scheduleType = "ON_ARRIVAL",
                timeHhmm = "00:00",
                dayOfWeek = "",
                actionMode = "REMINDER_TEXT",
                conditionGate = "ONLY_IF_AT_ZONE:$arrivalPlace",
                payload = cleanTitle,
                createdBy = "mark",
                workSchedule = repository.workSchedule.value,
                scheduleOverrides = repository.scheduleOverrides.value
            ) ?: return@runTracked false to "ERROR: Active Mark reminder limit reached."
            repository.recordFileMutation(MarkConfig.CRON_JOBS_JSON.name)
            tracker.attachCard(
                InjectedCard.ActionReceipt(
                    summary = "Arrival Reminder Set",
                    diffLines = listOf("+ ${created.title}", "Triggers when you arrive at $arrivalPlace"),
                    undoSnapshotId = snapId
                )
            )
            return@runTracked true to "Set arrival reminder '${created.title}' for when you get to $arrivalPlace."
        }

        if (MarkReminderScheduler.hasUnparsedColonClockTime(effectiveHint)) {
            return@runTracked false to "ERROR: Could not parse clock time in '$whenHint'. Use format like '1:00 PM'."
        }

        val resolved = MarkReminderScheduler.resolveReminderTime(
            whenHint = effectiveHint,
            title = cleanTitle,
            now = LocalDateTime.now(),
            shiftForDate = { d -> SituationCompiler.resolveShiftForDate(repository, d).first }
        )

        val snapId = VaultUndoManager.capture(listOf(MarkConfig.CRON_JOBS_JSON))
        val created = MarkCronScheduler.addOrUpdateJob(
            context = context,
            title = cleanTitle,
            station = "MAIN",
            scheduleType = "ONCE",
            timeHhmm = resolved.timeHhmm,
            dayOfWeek = resolved.dateIso,
            actionMode = "REMINDER_TEXT",
            conditionGate = "ALWAYS",
            payload = cleanTitle,
            createdBy = "mark",
            workSchedule = repository.workSchedule.value,
            scheduleOverrides = repository.scheduleOverrides.value
        ) ?: return@runTracked false to "ERROR: Active Mark reminder limit reached."

        repository.recordFileMutation("cron_jobs.json")
        val timeLabel = "${resolved.timeHhmm} (${resolved.displayTime12h})"
        val bumpNote = if (resolved.wasPastBumped) " [adjusted to future]" else ""
        tracker.attachCard(
            InjectedCard.ActionReceipt(
                summary = "Reminder Set",
                diffLines = listOf("+ ${created.title}", "Fires ${resolved.dateIso} @ $timeLabel$bumpNote"),
                undoSnapshotId = snapId
            )
        )
        true to "Set one-off reminder '${created.title}' for ${resolved.dateIso} @ $timeLabel$bumpNote$driftPreservedNote. State the exact scheduled time (${resolved.displayTime12h} / ${resolved.timeHhmm}) in your 1-sentence confirmation."
    }
    }

    @Tool(description = "Set or clear a one-off work schedule override and automatically propose rebalancing any colliding tasks.")
    fun setShiftOverride(
        @ToolParam(description = "Natural day or date such as 'today', 'tomorrow', 'Saturday', 'Tue', 'next Fri', or 'YYYY-MM-DD' — resolved automatically in Kotlin")
        dayOrDate: String,
        @ToolParam(description = "Schedule hours like '9am-5pm', 'Off', or 'CLEAR' to revert to baseline")
        shift: String
    ): String {
        val checked = ToolArgumentValidator.validateShiftOverride(dayOrDate, shift, clock)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("set_shift_override", "$dayOrDate -> $shift", "Work_Schedule.md") {
                false to checked.error
            }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        tracker.recordAutoFix("set_shift_override", valid.autoFixes)
        val dayOrDate = valid.args.getValue("dayOrDate")
        val shift = valid.args.getValue("shift")
        return tracker.runTracked("set_shift_override", "$dayOrDate -> $shift", "Work_Schedule.md") {
        val snapId = VaultUndoManager.capture(listOf(MarkConfig.SCHEDULE_FILE))
        val (dayShort, dateIso) = ToolDateHelper.resolveTargetDateAndDay(dayOrDate, clock)
        val parsedDate = runCatching { LocalDate.parse(dateIso) }.getOrDefault(LocalDate.now(clock))

        if (shift.equals("CLEAR", ignoreCase = true)) {
            repository.clearScheduleOverride(dateIso)
            repository.logCrossAppInteraction("OPS", "Cleared schedule override on $dayShort ($dateIso)")
            tracker.attachCard(
                InjectedCard.ActionReceipt(
                    summary = "Cleared Override ($dayShort $dateIso)",
                    diffLines = listOf("− Reverted to baseline schedule"),
                    undoSnapshotId = snapId
                )
            )
            return@runTracked true to "Cleared schedule override for $dayShort ($dateIso)"
        }

        val cleanShift = shift.trim().ifBlank { "Off" }
        val shiftRangeMatch = Regex(
            """(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)\s*[-–to]+\s*(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)""",
            RegexOption.IGNORE_CASE
        ).find(cleanShift)
        if (shiftRangeMatch != null) {
            fun toMinutes(h: Int, m: Int, mer: String): Int {
                val norm = mer.lowercase(Locale.US).replace(".", "")
                val h24 = when {
                    norm == "am" && h == 12 -> 0
                    norm == "pm" && h != 12 -> h + 12
                    else -> h
                }
                return h24 * 60 + m
            }
            val startH = shiftRangeMatch.groupValues[1].toIntOrNull()
            val startM = shiftRangeMatch.groupValues[2].toIntOrNull() ?: 0
            val endH = shiftRangeMatch.groupValues[4].toIntOrNull()
            val endM = shiftRangeMatch.groupValues[5].toIntOrNull() ?: 0
            if (startH != null && endH != null &&
                toMinutes(startH, startM, shiftRangeMatch.groupValues[3]) ==
                toMinutes(endH, endM, shiftRangeMatch.groupValues[6])
            ) {
                return@runTracked false to "ERROR: Invalid shift range '$cleanShift' — start and end times cannot be identical. Provide distinct start and end hours (e.g. '1pm-10pm')."
            }
        }

        repository.setScheduleOverride(dateIso, cleanShift)
        repository.logCrossAppInteraction("OPS", "Schedule override $dateIso -> $cleanShift")

        val collisions = SituationCompiler.findCollisionsForDate(repository, parsedDate)
        val (nextOffDay, nextOffIso) = repository.resolveNextConcreteOffDay()
        val diff = mutableListOf("• $dayShort ($dateIso) → $cleanShift")
        if (collisions.isNotEmpty()) {
            diff.add("Collisions: ${collisions.joinToString(", ")}")
        }
        tracker.attachCard(
            InjectedCard.ActionReceipt(
                summary = "Shift Override Saved",
                diffLines = diff,
                undoSnapshotId = snapId
            )
        )

        // Deterministically attach a 1-tap Rebalance Proposal card when tasks collide with the new shift
        if (collisions.isNotEmpty()) {
            val rebalanceDraft = ProposalItem(
                type = "REBALANCE_DAY",
                title = "Move $dayShort items to $nextOffDay ($nextOffIso)",
                content = "${collisions.size} item(s) collide with your $cleanShift shift: ${collisions.take(3).joinToString(", ")}.",
                actionLabel = "Move to $nextOffDay",
                params = mapOf(
                    "date_iso" to dateIso,
                    "day_short" to dayShort,
                    "target_day" to nextOffDay,
                    "target_iso" to nextOffIso
                )
            )
            ProposalEngine.queueProposal(
                context = context,
                repository = repository,
                proposal = rebalanceDraft,
                deliverProactively = false,
                bypassCooldown = true
            )?.let { queued ->
                tracker.attachCard(ProposalEngine.toInjectedCard(queued))
                repository.recordFileMutation("proposals.json")
            }
        }

        val collisionNote = if (collisions.isNotEmpty()) {
            " | Collision proposal card attached to move ${collisions.size} item(s) to $nextOffDay ($nextOffIso)."
        } else ""
        true to "Saved shift override for $dayShort ($dateIso): $cleanShift$collisionNote"
    }
    }

    @Tool(description = "Pin/save the user's current spot to places.json, list or delete saved places, or attach an arrival reminder to a saved place (e.g. 'Remember this spot as Home', 'I'm at Trader Joe's', 'Remind me when I get home to...').")
    fun manageSavedPlace(
        @ToolParam(description = "Action: 'PIN_CURRENT', 'SET_ARRIVAL_REMINDER', 'LIST', or 'DELETE'")
        action: String,
        @ToolParam(description = "Place name such as 'Home', 'Work', 'Gym', or 'Trader Joe's'")
        placeName: String = "",
        @ToolParam(description = "Reminder text (for SET_ARRIVAL_REMINDER) or optional note")
        reminderOrNote: String = "",
        @ToolParam(description = "Geofence radius in meters (150, 250, or 400; default 250)")
        radiusMeters: Int = com.example.mark2.domain.SavedPlacesManager.DEFAULT_RADIUS_METERS
    ): String = tracker.runTracked("manage_saved_place", "$action '$placeName'", MarkConfig.PLACES_JSON.name) {
        val cleanAction = action.trim().uppercase(Locale.US)
        val cleanName = com.example.mark2.domain.SavedPlacesManager.formatPlaceTitle(placeName)
        when (cleanAction) {
            "PIN_CURRENT", "SAVE", "SAVE_CURRENT", "PIN" -> {
                if (cleanName.isBlank()) return@runTracked false to "ERROR: Place name is required."
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.PLACES_JSON))
                val res = com.example.mark2.domain.SavedPlacesManager.pinCurrentSpot(
                    context = context,
                    name = cleanName,
                    radiusMeters = radiusMeters,
                    notes = reminderOrNote,
                    repository = repository
                )
                if (!res.success || res.place == null) {
                    return@runTracked false to "ERROR: ${res.message}"
                }
                val saved = res.place
                val diff = mutableListOf("+ ${saved.name} (${saved.radiusMeters}m)")
                if (saved.addressHint.isNotBlank()) diff.add(saved.addressHint)
                val linkCount = saved.linkedListPaths.size + saved.linkedNotePaths.size + saved.linkedTaskTitles.size
                if (linkCount > 0) diff.add("Linked $linkCount matching item(s)")
                tracker.attachCard(
                    InjectedCard.ActionReceipt(
                        summary = "Place Saved",
                        diffLines = diff,
                        undoSnapshotId = snapId
                    )
                )
                true to "Saved '${saved.name}' to ${MarkConfig.PLACES_JSON.name} (${saved.radiusMeters}m radius${if (linkCount > 0) ", auto-linked $linkCount vault item(s)" else ""})."
            }
            "SET_ARRIVAL_REMINDER", "REMIND_ON_ARRIVAL", "REMINDER" -> {
                if (cleanName.isBlank()) return@runTracked false to "ERROR: Place name is required for an arrival reminder."
                val cleanReminder = reminderOrNote.trim()
                if (cleanReminder.isBlank()) return@runTracked false to "ERROR: Reminder text is required."
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.CRON_JOBS_JSON))
                val created = MarkCronScheduler.addOrUpdateJob(
                    context = context,
                    title = cleanReminder,
                    station = "MAIN",
                    scheduleType = "ON_ARRIVAL",
                    timeHhmm = "00:00",
                    dayOfWeek = "",
                    actionMode = "REMINDER_TEXT",
                    conditionGate = "ONLY_IF_AT_ZONE:$cleanName",
                    payload = cleanReminder,
                    createdBy = "mark",
                    workSchedule = repository.workSchedule.value,
                    scheduleOverrides = repository.scheduleOverrides.value
                ) ?: return@runTracked false to "ERROR: Active Mark reminder limit reached."
                repository.recordFileMutation(MarkConfig.CRON_JOBS_JSON.name)
                tracker.attachCard(
                    InjectedCard.ActionReceipt(
                        summary = "Arrival Reminder Set",
                        diffLines = listOf("+ ${created.title}", "Triggers when you arrive at $cleanName"),
                        undoSnapshotId = snapId
                    )
                )
                true to "Got it — I'll remind you '${created.title}' when you get to $cleanName."
            }
            "DELETE", "REMOVE" -> {
                if (!ToolTurnVerifier.hasDirectDestructiveIntent(tracker.activeUserPrompt)) {
                    return@runTracked false to "ERROR: Deleting saved places requires an explicit request in your message."
                }
                if (cleanName.isBlank()) return@runTracked false to "ERROR: Place name is required."
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.PLACES_JSON))
                val deleted = com.example.mark2.domain.SavedPlacesManager.deletePlace(cleanName, repository)
                if (!deleted) return@runTracked false to "ERROR: Saved place '$cleanName' not found."
                tracker.attachCard(
                    InjectedCard.ActionReceipt(
                        summary = "Place Removed",
                        diffLines = listOf("− $cleanName"),
                        undoSnapshotId = snapId
                    )
                )
                true to "Removed '$cleanName' from saved places."
            }
            "LIST" -> {
                val places = com.example.mark2.domain.SavedPlacesManager.loadPlaces()
                if (places.isEmpty()) {
                    true to "No saved places yet."
                } else {
                    val summary = places.joinToString("; ") { p ->
                        val coords = if (p.hasValidCoordinates()) "${p.radiusMeters}m" else "no GPS pin yet"
                        "${p.name} ($coords)"
                    }
                    true to "Saved places: $summary"
                }
            }
            else -> false to "ERROR: Use PIN_CURRENT, SET_ARRIVAL_REMINDER, LIST, or DELETE."
        }
    }

    private fun extractArrivalPlaceName(text: String): String? {
        val clean = text.trim()
        if (clean.isBlank()) return null
        val match = Regex(
            """\bwhen\s+i\s+(?:get\s+to|get|arrive\s+at|reach|pull\s+up\s+to|walk\s+into)\s+(?:the\s+)?([A-Za-z0-9'’\-\s]{2,36}?)(?:\s+(?:to|about|that|tonight|today|tomorrow)\b|[.,!?]|$)""",
            RegexOption.IGNORE_CASE
        ).find(clean) ?: return null
        val candidate = match.groupValues[1].trim()
            .removePrefix("at ")
            .removePrefix("to ")
            .trim()
        if (candidate.isBlank()) return null
        return com.example.mark2.domain.SavedPlacesManager.formatPlaceTitle(candidate)
    }

    init { tracker.pointerIndex = pointerIndex }
}

// ============================================================================
// 2. SOUS CHEF MARK — 5 Coarse Kitchen Tools (Max 3 Flat Params Each)
// ============================================================================
class SousChefToolSet(
    private val repository: VaultRepository,
    private val tracker: ToolTurnTracker,
    private val pointerIndex: SituationCompiler.PointerIndex = SituationCompiler.PointerIndex()
) : ToolSet {

    @Tool(description = "Stage a recipe to Meal_Plan.md, subtract Household_Inventory.md, skip staples, and add ONLY missing items to Grocery_List.md in one step.")
    fun stageRecipe(
        @ToolParam(description = "Short ID like 'R1' or recipe title keyword")
        recipeQuery: String,
        @ToolParam(description = "Meal slot: 'Dinner' or 'Breakfast'")
        slot: String = "Dinner"
    ): String {
        val checked = ToolArgumentValidator.validateStageRecipe(recipeQuery, slot)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("stage_recipe", "$recipeQuery ($slot)", "Meal_Plan.md") {
                false to checked.error
            }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        val recipeQuery = valid.args.getValue("recipeQuery")
        val slot = valid.args.getValue("slot")
        return tracker.runTracked("stage_recipe", "$recipeQuery ($slot)", "Meal_Plan.md") {
        val resolvedQuery = tracker.pointerIndex.resolveRecipeQuery(recipeQuery)
        val engine = SousChefEngine(MarkConfig.VAULT_ROOT)
        val stockNames = repository.zonedInventory.value.filter { !it.checked }.map { it.name }
        val ranked = engine.getRecipesRankedAgainstHouseholdInventory(stockNames)
        val match = ranked.firstOrNull {
            it.title.contains(resolvedQuery, ignoreCase = true) || it.id.contains(resolvedQuery.replace(" ", "_"), true)
        } ?: return@runTracked false to "ERROR: No recipe matched '$recipeQuery' in 04_Library/Recipes/."

        val snapId = VaultUndoManager.capture(listOf(MarkConfig.MEALS_FILE, MarkConfig.GROCERY_FILE))
        val targetSlot = if (slot.equals("breakfast", true)) MealSlot.BREAKFAST else MealSlot.DINNER
        val receipt = engine.stageRecipeToMealPlanAndGroceries(match, targetSlot, repository)

        if (!receipt.success) {
            return@runTracked false to "ERROR: ${receipt.message}"
        }

        val diffLines = mutableListOf<String>()
        diffLines.add("+ Planned: ${receipt.mealTitle} (${if (targetSlot == MealSlot.BREAKFAST) "Breakfast" else "Dinner"})")
        if (receipt.inStockItems.isNotEmpty()) {
            diffLines.add("✓ In Stock (${receipt.inStockItems.size}): ${receipt.inStockItems.take(4).joinToString(", ")}")
        }
        if (receipt.addedToGroceries.isNotEmpty()) {
            diffLines.add("+ Groceries (${receipt.addedToGroceries.size}): ${receipt.addedToGroceries.joinToString(", ")}")
        } else {
            diffLines.add("✓ No groceries needed")
        }

        tracker.attachCard(
            InjectedCard.ActionReceipt(
                summary = "Staged ${receipt.mealTitle}",
                diffLines = diffLines,
                undoSnapshotId = snapId
            )
        )
        true to "${receipt.message}. Added: ${receipt.addedToGroceries.joinToString(", ").ifBlank { "none" }}."
    }
    }

    @Tool(description = "Inject a verbatim recipe step card (with auto-detected timer) straight from disk into chat.")
    fun showRecipeStep(
        @ToolParam(description = "Short ID like 'R1' or recipe title keyword")
        recipeQuery: String,
        @ToolParam(description = "1-based step number (e.g. 1, 2, 3)")
        stepNumber: Int
    ): String {
        val checked = ToolArgumentValidator.validateRecipeStep(recipeQuery, stepNumber)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("show_recipe_step", "$recipeQuery step $stepNumber") {
                false to checked.error
            }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        val recipeQuery = valid.args.getValue("recipeQuery")
        return tracker.runTracked("show_recipe_step", "$recipeQuery step $stepNumber") {
        val resolvedQuery = tracker.pointerIndex.resolveRecipeQuery(recipeQuery)
        val engine = SousChefEngine(MarkConfig.VAULT_ROOT)
        val payload = engine.extractRecipeStepVerbatim(resolvedQuery, stepNumber)
            ?: return@runTracked false to "ERROR: Could not find Step $stepNumber for '$recipeQuery'."

        tracker.attachCard(
            InjectedCard.RecipeStep(
                recipeTitle = payload.recipeTitle,
                stepNumber = payload.stepNumber,
                totalSteps = payload.totalSteps,
                verbatimText = payload.verbatimText,
                detectedTimerMinutes = payload.detectedTimerMinutes
            )
        )
        val timerNote = payload.detectedTimerMinutes?.let { " (auto-timer button: ${it}m)" }.orEmpty()
        true to "Displayed verbatim Step ${payload.stepNumber}/${payload.totalSteps} card for '${payload.recipeTitle}'$timerNote. Do NOT retype the step text; add at most 1 concise technique heads-up."
    }
    }

    @Tool(description = "Add or remove items currently ON HAND in Household_Inventory.md.")
    fun updateInventory(
        @ToolParam(description = "Action: 'ADD' or 'REMOVE'")
        action: String,
        @ToolParam(description = "Semicolon-separated item names (e.g. '2x chicken thighs; cilantro')")
        items: String,
        @ToolParam(description = "Storage zone for ADD: 'Auto', 'Refrigerator', 'Freezer', or 'Pantry'")
        zone: String = "Auto"
    ): String {
        val checked = ToolArgumentValidator.validateListMutation(
            toolLabel = "updateInventory",
            action = action,
            items = items,
            allowedActions = setOf("ADD", "REMOVE"),
            synonyms = mapOf("DELETE" to "REMOVE", "USE" to "REMOVE")
        )
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("update_inventory", "$action $items", "Household_Inventory.md") {
                false to checked.error
            }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        val action = valid.args.getValue("action")
        val items = valid.args.getValue("items")
        return tracker.runTracked("update_inventory", "$action $items", "Household_Inventory.md") {
        val parsed = items.split(Regex("""[;\n]""")).map { it.trim() }.filter { it.isNotBlank() }
        if (parsed.isEmpty()) return@runTracked false to "ERROR: Provide at least one inventory item."

        val snapId = VaultUndoManager.capture(listOf(MarkConfig.INVENTORY_FILE))
        when (action.trim().uppercase(Locale.US)) {
            "ADD" -> {
                parsed.forEach { item ->
                    val resolvedZone = if (zone.equals("Auto", true) || zone.isBlank()) inferZone(item) else zone.trim()
                    repository.addOrUpdateInventoryItem(item, resolvedZone)
                }
                repository.logCrossAppInteraction("SOUS_CHEF", "Added ${parsed.size} inventory item(s)")
                tracker.attachCard(
                    InjectedCard.ActionReceipt("Inventory Updated", parsed.map { "+ $it" }, snapId)
                )
                true to "Added to Household_Inventory.md: ${parsed.joinToString(", ")}"
            }

            "REMOVE" -> {
                val removed = mutableListOf<String>()
                val current = repository.zonedInventory.value
                parsed.forEach { query ->
                    val hit = current.firstOrNull { it.name.contains(query, ignoreCase = true) }
                    if (hit != null) {
                        repository.removeInventoryItem(hit)
                        removed.add(hit.name)
                    }
                }
                if (removed.isNotEmpty()) {
                    tracker.attachCard(
                        InjectedCard.ActionReceipt("Inventory Updated", removed.map { "− $it" }, snapId)
                    )
                    true to "Removed ${removed.size} item(s) from Household_Inventory.md"
                } else {
                    false to "ERROR: None of '${parsed.joinToString(", ")}' found in Household_Inventory.md."
                }
            }

            else -> false to "ERROR: Use ADD or REMOVE."
        }
    }
    }

    @Tool(description = "Add, remove, or mark BOUGHT items in Grocery_List.md (BOUGHT syncs to inventory). Never guess an unestablished store.")
    fun updateGroceryList(
        @ToolParam(description = "Action: 'ADD', 'REMOVE', or 'BOUGHT'")
        action: String,
        @ToolParam(description = "Semicolon-separated grocery items (e.g. 'oat milk; shallots')")
        items: String,
        @ToolParam(description = "Optional store name ONLY if explicitly stated by the user, otherwise empty")
        store: String = ""
    ): String {
        if (action.trim().equals("CLEAR", ignoreCase = true) &&
            !ToolTurnVerifier.hasDirectDestructiveIntent(tracker.activeUserPrompt)
        ) {
            return tracker.runTracked("update_grocery_list", "CLEAR", "Grocery_List.md") {
                false to "ERROR: Clearing the grocery list requires an explicit request in your message."
            }
        }
        val checked = ToolArgumentValidator.validateListMutation(
            toolLabel = "updateGroceryList",
            action = action,
            items = items,
            allowedActions = setOf("ADD", "REMOVE", "BOUGHT"),
            synonyms = mapOf("DELETE" to "REMOVE", "CHECK_OFF" to "BOUGHT", "CHECKOFF" to "BOUGHT", "PURCHASED" to "BOUGHT")
        )
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("update_grocery_list", "$action $items", "Grocery_List.md") {
                false to checked.error
            }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        val action = valid.args.getValue("action")
        val items = valid.args.getValue("items")
        return tracker.runTracked("update_grocery_list", "$action $items", "Grocery_List.md") {
        val parsed = items.split(Regex("""[;\n]""")).map { it.trim() }.filter { it.isNotBlank() }
        if (parsed.isEmpty()) return@runTracked false to "ERROR: Provide at least one grocery item."

        when (action.trim().uppercase(Locale.US)) {
            "ADD" -> {
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.GROCERY_FILE))
                parsed.forEach { item -> repository.addGroceryItemDirectly(item, store.trim()) }
                repository.logCrossAppInteraction("SOUS_CHEF", "Added ${parsed.size} grocery item(s)")
                tracker.attachCard(
                    InjectedCard.ActionReceipt("Grocery List Updated", parsed.map { "+ $it" }, snapId)
                )
                true to "Added to Grocery_List.md: ${parsed.joinToString(", ")}"
            }

            "REMOVE" -> {
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.GROCERY_FILE))
                repository.mutateLivingMarkdown(
                    file = MarkConfig.GROCERY_FILE,
                    defaultHeader = "# Grocery List\n",
                    removals = parsed
                )
                tracker.attachCard(
                    InjectedCard.ActionReceipt("Grocery List Updated", parsed.map { "− $it" }, snapId)
                )
                true to "Removed from Grocery_List.md: ${parsed.joinToString(", ")}"
            }

            "BOUGHT" -> {
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.GROCERY_FILE, MarkConfig.INVENTORY_FILE))
                val boughtLabels = mutableListOf<String>()
                parsed.forEach { query ->
                    val hit = repository.groceries.value.firstOrNull {
                        !it.checked && it.text.contains(query, ignoreCase = true)
                    }
                    if (hit != null) {
                        repository.toggleGroceryItemWithInventorySync(hit)
                        boughtLabels.add(hit.text)
                    }
                }
                if (boughtLabels.isNotEmpty()) {
                    tracker.attachCard(
                        InjectedCard.ActionReceipt(
                            summary = "Groceries Checked Off",
                            diffLines = boughtLabels.map { "✓ $it → Inventory" },
                            undoSnapshotId = snapId
                        )
                    )
                    true to "Checked off and moved to Household_Inventory.md: ${boughtLabels.joinToString(", ")}"
                } else {
                    false to "ERROR: No unchecked grocery item matched '${parsed.joinToString(", ")}'."
                }
            }

            else -> false to "ERROR: Use ADD, REMOVE, or BOUGHT."
        }
    }
    }

    @Tool(description = "Mark an active meal cooked in Meal_Plan.md or add a freestyle meal (enforces 5-dinner / 5-breakfast cap).")
    fun updateMealPlan(
        @ToolParam(description = "Action: 'ADD' or 'MARK_COOKED'")
        action: String,
        @ToolParam(description = "Meal title or substring")
        mealTitle: String,
        @ToolParam(description = "Slot for ADD: 'Dinner' or 'Breakfast'")
        slot: String = "Dinner"
    ): String {
        val checked = ToolArgumentValidator.validateMealPlan(action, mealTitle, slot)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("update_meal_plan", "$action $mealTitle ($slot)", "Meal_Plan.md") {
                false to checked.error
            }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        val action = valid.args.getValue("action")
        val mealTitle = valid.args.getValue("mealTitle")
        val slot = valid.args.getValue("slot")
        return tracker.runTracked("update_meal_plan", "$action $mealTitle ($slot)", "Meal_Plan.md") {
        val snapId = VaultUndoManager.capture(listOf(MarkConfig.MEALS_FILE))
        when (action.trim().uppercase(Locale.US)) {
            "ADD" -> {
                if (mealTitle.isBlank()) return@runTracked false to "ERROR: Meal title is required."
                val normSlot = if (slot.equals("breakfast", true)) "Breakfast" else "Dinner"
                val currentUncookedInSlot = repository.mealPlan.value.lines().count {
                    it.trim().startsWith("- [ ]") && it.contains("($normSlot)", ignoreCase = true)
                }
                if (currentUncookedInSlot >= 5) {
                    return@runTracked false to "ERROR: Already at the 5-$normSlot cap in Meal_Plan.md."
                }
                repository.addMealPlanEntry(mealTitle.trim(), normSlot)
                tracker.attachCard(
                    InjectedCard.ActionReceipt("Meal Planned", listOf("+ ${mealTitle.trim()} ($normSlot)"), snapId)
                )
                true to "Added '${mealTitle.trim()}' ($normSlot) to Meal_Plan.md"
            }

            "MARK_COOKED" -> {
                val matchedLine = repository.mealPlan.value.lines().firstOrNull {
                    it.trim().startsWith("- [ ]") && it.contains(mealTitle.trim(), ignoreCase = true)
                } ?: return@runTracked false to "ERROR: No uncooked meal matched '$mealTitle' in Meal_Plan.md."
                repository.toggleMealPlanItemCooked(matchedLine)
                tracker.attachCard(
                    InjectedCard.ActionReceipt("Marked Cooked", listOf("✓ $mealTitle"), snapId)
                )
                true to "Marked '$mealTitle' cooked in Meal_Plan.md"
            }

            else -> false to "ERROR: Use ADD or MARK_COOKED."
        }
    }
    }

    private fun inferZone(item: String): String {
        val lower = item.lowercase(Locale.US)
        return when {
            lower.contains("frozen") || lower.contains("ice") -> "Freezer"
            listOf("meat", "chicken", "beef", "pork", "fish", "milk", "dairy", "cheese", "egg", "produce", "herb", "pepper", "lettuce", "spinach", "mushroom", "cooked", "stock")
                .any { lower.contains(it) } -> "Refrigerator"
            else -> "Pantry"
        }
    }

    init { tracker.pointerIndex = pointerIndex }
}

// ============================================================================
// 3. COACH MARK — Offline Fitness, Habits, Recovery + Opt-In Odysseus Research
// ============================================================================
object CoachResearchLauncher {
    fun launchSuggestionResearch(
        context: Context,
        repository: VaultRepository,
        topic: String,
        reason: String
    ): CoachResearchSuggestion {
        val suggestion = CoachResearchSuggestion(
            triggerReason = reason.trim().ifBlank { "Routine & recovery insight requested" },
            topic = topic.trim(),
            summary = "Odysseus is gathering verified web sources...",
            status = "PENDING",
            createdAt = System.currentTimeMillis()
        )
        repository.addOrUpdateCoachSuggestion(suggestion)

        val appContext = context.applicationContext
        val searchKeys = repository.searchApiKeys.value
        OdysseusEngine.launchResearchJob(
            context = appContext,
            topic = suggestion.topic,
            sessionId = MarkStation.COACH.sessionFileName,
            vaultDir = MarkConfig.VAULT_ROOT,
            apiKey = searchKeys.firecrawl,
            tavilyKey = searchKeys.tavily,
            exaKey = searchKeys.exa,
            llmGenerate = { prompt -> LlmEngine.generateChat(prompt) },
            onSaveVaultNote = { _, content, file ->
                VaultFileStore.atomicWriteText(file, content)
                val relPath = "04_Library/${file.name}"
                repository.recordFileMutation(relPath)
                repository.reloadOdysseusBriefs()
                val excerpt = content.lines()
                    .map { it.trim() }
                    .firstOrNull { it.length > 24 && !it.startsWith("#") && !it.startsWith("*Compiled:") }
                    .orEmpty()
                    .take(220)
                repository.addOrUpdateCoachSuggestion(
                    suggestion.copy(
                        summary = excerpt.ifBlank { "Grounded Odysseus brief saved to $relPath." },
                        briefFilePath = relPath,
                        status = "READY"
                    )
                )
                runCatching {
                    val db = SynapseDatabase.getDatabase(appContext)
                    val embedding = LlmEngine.generateEmbedding(content)
                    db.synapseDao().insertNote(
                        NoteIndexEntity(
                            path = file.absolutePath,
                            title = file.nameWithoutExtension,
                            folder = file.parentFile?.name ?: "04_Library",
                            mtime = file.lastModified(),
                            content = content,
                            embedding = embedding.joinToString(",")
                        )
                    )
                }
            },
            onDeliverChatFollowUp = { targetSid, followUpMessage ->
                val current = repository.coachSuggestions.value.firstOrNull { it.id == suggestion.id }
                if (current != null && current.briefFilePath.isBlank()) {
                    repository.addOrUpdateCoachSuggestion(
                        current.copy(
                            summary = followUpMessage.take(220),
                            status = "READY"
                        )
                    )
                }
                repository.appendSessionExchange(
                    userText = "[Coach × Odysseus: ${suggestion.topic}]",
                    markText = followUpMessage,
                    targetSessionId = targetSid
                )
            }
        )
        return suggestion
    }
}

class CoachToolSet(
    private val repository: VaultRepository,
    private val tracker: ToolTurnTracker,
    private val context: Context? = null
) : ToolSet {

    @Tool(description = "Append a workout, run, sleep, or recovery entry to Athletics_Log.md.")
    fun logAthletics(
        @ToolParam(description = "Concise log entry including distance, pace, workout, or recovery notes")
        entry: String
    ): String {
        val checked = ToolArgumentValidator.validateRequiredText("entry", entry)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("log_athletics", entry, "Athletics_Log.md") { false to checked.error }
        }
        val clean = (checked as ToolArgumentValidator.ValidationResult.Valid).args.getValue("entry")
        return tracker.runTracked("log_athletics", clean, "Athletics_Log.md") {
            val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val target = MarkConfig.ATHLETICS_LOG_FILE.takeIf { it.exists() }
                ?: File(MarkConfig.VAULT_ROOT, "Athletics_Log.md").takeIf { it.exists() }
                ?: MarkConfig.ATHLETICS_LOG_FILE
            val snapId = VaultUndoManager.capture(listOf(target))
            VaultFileStore.atomicAppendLine(target, "- [$todayIso] $clean")
            repository.recordFileMutation(target.name)
            repository.logCrossAppInteraction("COACH", "Logged athletics: ${clean.take(60)}")
            tracker.attachCard(
                InjectedCard.ActionReceipt(
                    summary = "Logged workout: ${clean.take(48)}",
                    diffLines = listOf("+ [$todayIso] $clean"),
                    undoSnapshotId = snapId
                )
            )
            true to "Logged to ${target.name}: $clean"
        }
    }

    @Tool(description = "Log or toggle a habit completion for a specific day in Habits.json.")
    fun logHabit(
        @ToolParam(description = "Habit name such as 'Running', 'Reading', or 'Creatine'")
        habitName: String,
        @ToolParam(description = "Day of week like 'Today', 'Mon'..'Sun'")
        day: String = "Today"
    ): String {
        val checked = ToolArgumentValidator.validateHabit(habitName, day)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("log_habit", "$habitName ($day)", "Habits.json") { false to checked.error }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        tracker.recordAutoFix("log_habit", valid.autoFixes)
        val habitName = valid.args.getValue("habitName")
        val day = valid.args.getValue("day")
        return tracker.runTracked("log_habit", "$habitName ($day)", "Habits.json") {
            val (dayShort, _) = ToolDateHelper.resolveTargetDateAndDay(day)
            val snapId = VaultUndoManager.capture(listOf(MarkConfig.HABITS_JSON))
            repository.toggleHabitDay(habitName, dayShort)
            repository.recordFileMutation("Habits.json")
            tracker.attachCard(
                InjectedCard.ActionReceipt(
                    summary = "Logged habit: $habitName ($dayShort)",
                    diffLines = listOf("✓ $habitName ($dayShort)"),
                    undoSnapshotId = snapId
                )
            )
            true to "Toggled habit '$habitName' for $dayShort"
        }
    }

    @Tool(description = "Save a short-lived training, soreness, or recovery note with TTL expiration in active_memory.json.")
    fun rememberFact(
        @ToolParam(description = "Concise training, recovery, sleep, or soreness note to remember")
        fact: String,
        @ToolParam(description = "Number of days until this note expires automatically (default 7)")
        ttlDays: Int = 7
    ): String {
        val checked = ToolArgumentValidator.validateRequiredText("fact", fact)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("rememberFact", "${fact.take(40)} (${ttlDays}d)", "active_memory.json") {
                false to checked.error
            }
        }
        val clean = (checked as ToolArgumentValidator.ValidationResult.Valid).args.getValue("fact")
        return tracker.runTracked("rememberFact", "${clean.take(40)} (${ttlDays}d)", "active_memory.json") {
            val safeTtl = ttlDays.coerceIn(1, 90)
            val snapId = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_MEMORY_JSON))
            val saved = repository.addActiveMemory(
                fact = clean,
                station = "COACH",
                ttlDays = safeTtl,
                source = "station"
            ) ?: return@runTracked false to "ERROR: Could not save active memory fact."
            repository.recordFileMutation("active_memory.json")
            repository.logCrossAppInteraction("COACH", "Remembered (${safeTtl}d): ${clean.take(60)}")
            tracker.attachCard(
                InjectedCard.ActionReceipt(
                    summary = "Coach Note Saved (${safeTtl}d TTL)",
                    diffLines = listOf("+ ${saved.fact}"),
                    undoSnapshotId = snapId
                )
            )
            true to "Saved Coach active memory (${safeTtl}d TTL): ${saved.fact}"
        }
    }

    @Tool(description = "Opt-in: ask Odysseus to run a bounded grounded web research brief on a training, sleep, or recovery topic and land a suggestion card on the Coach workspace.")
    fun requestOdysseusResearch(
        @ToolParam(description = "Focused training, sleep, or recovery research topic")
        topic: String,
        @ToolParam(description = "Brief reason tied to recent workouts, sleep, or user goal")
        reason: String
    ): String = tracker.runTracked("request_odysseus_research", topic, "coach_suggestions.json") {
        val cleanTopic = topic.trim()
        if (cleanTopic.isBlank()) return@runTracked false to "ERROR: Research topic cannot be empty."
        val cleanReason = reason.trim().ifBlank { "Requested from Coach chat" }
        val snapId = VaultUndoManager.capture(listOf(MarkConfig.COACH_SUGGESTIONS_JSON))

        val suggestion = if (context != null) {
            CoachResearchLauncher.launchSuggestionResearch(
                context = context,
                repository = repository,
                topic = cleanTopic,
                reason = cleanReason
            )
        } else {
            val s = CoachResearchSuggestion(
                triggerReason = cleanReason,
                topic = cleanTopic,
                summary = "Queued for Odysseus research.",
                status = "PENDING"
            )
            repository.addOrUpdateCoachSuggestion(s)
            tracker.researchTopicToLaunch = cleanTopic
            s
        }

        tracker.attachCard(
            InjectedCard.ActionReceipt(
                summary = "Coach × Odysseus Research Queued",
                diffLines = listOf("Topic: ${suggestion.topic}", "Reason: ${suggestion.triggerReason}"),
                undoSnapshotId = snapId
            )
        )
        true to "Queued Odysseus routine research on '${suggestion.topic}'. A suggestion card will appear on the Coach pane once ready."
    }
}

// ============================================================================
// 4. ODYSSEUS HUB — Scoped Research, Artifacts & Second-Brain Synthesis Tools
// ============================================================================
class OdysseusToolSet(
    private val context: Context,
    private val repository: VaultRepository,
    private val tracker: ToolTurnTracker
) : ToolSet {

    @Tool(description = "Launch an asynchronous grounded Odysseus research brief saved to 04_Library.")
    fun launchResearch(
        @ToolParam(description = "Topic or question to research deeply")
        topic: String
    ): String = tracker.runTracked("launch_research", topic) {
        if (!ToolTurnVerifier.hasDirectWebOrResearchIntent(tracker.activeUserPrompt)) {
            return@runTracked false to "ERROR: Launching web research requires an explicit request in your message."
        }
        val clean = topic.trim()
        if (clean.isBlank()) return@runTracked false to "ERROR: Topic cannot be empty."
        tracker.researchTopicToLaunch = clean
        true to "Queued Odysseus background research brief on '$clean'"
    }

    @Tool(description = "Run a live web search for immediate verified sources and snippets.")
    fun webSearch(
        @ToolParam(description = "Web search query")
        query: String
    ): String = tracker.runTracked("web_search", query) {
        if (!ToolTurnVerifier.hasDirectWebOrResearchIntent(tracker.activeUserPrompt)) {
            return@runTracked false to "ERROR: Running a live web search requires an explicit request in your message."
        }
        ToolDateHelper.runWebSearch(query, repository)
    }

    @Tool(description = "Search the local Second Brain vault via hybrid vector + keyword retrieval.")
    fun searchVault(
        @ToolParam(description = "Keywords or conceptual search query")
        query: String
    ): String = tracker.runTracked("search_vault", query) {
        if (query.isBlank()) return@runTracked false to "ERROR: Query cannot be empty."
        runBlocking(Dispatchers.IO) {
            val db = SynapseDatabase.getDatabase(context)
            val hits = VectorSearch.hybridSearch(db, query, topK = 4)
            if (hits.isEmpty()) {
                true to "No local vault notes matched '$query'."
            } else {
                val formatted = hits.joinToString("\n\n") { h ->
                    val safeSnippet = PromptBudgeter.sanitizeUntrustedText(h.snippet).take(280)
                    "[${h.folder}/${h.title}.md]: $safeSnippet"
                }
                true to formatted
            }
        }
    }

    @Tool(description = "Save a structured markdown note into a Vault folder (02_Ideas_Goals_Projects, 03_Life_Admin, 04_Library, or 05_Work).")
    fun saveNote(
        @ToolParam(description = "Short note title")
        title: String,
        @ToolParam(description = "Target folder: '02_Ideas_Goals_Projects', '03_Life_Admin', '04_Library', or '05_Work'")
        folder: String = "04_Library",
        @ToolParam(description = "Markdown body content")
        body: String
    ): String {
        val checked = ToolArgumentValidator.validateSaveNote(title, folder, body)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("save_note", "$folder/$title", "$folder/$title.md") { false to checked.error }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        tracker.recordAutoFix("save_note", valid.autoFixes)
        val title = valid.args.getValue("title")
        val safeFolder = valid.args.getValue("folder")
        val body = valid.args.getValue("body")
        return tracker.runTracked("save_note", "$safeFolder/$title", "$safeFolder/$title.md") {
            val (resolvedFolder, targetFile) = repository.resolveCaptureTargetFile(subfolder = safeFolder, title = title)
                ?: return@runTracked false to "ERROR: Failed resolving note path for '$title'."
            val snapId = VaultUndoManager.capture(listOf(targetFile))
            val ok = repository.saveCaptureToFile(file = targetFile, content = body, title = title)
            if (ok) {
                val relPath = "$resolvedFolder/${targetFile.name}"
                tracker.overrideMutatedFile(relPath)
                repository.recordFileMutation(relPath)
                tracker.attachCard(
                    InjectedCard.ActionReceipt(
                        summary = "Saved note: $title",
                        diffLines = listOf("+ $relPath"),
                        undoSnapshotId = snapId
                    )
                )
                true to "Saved note '$title' in $resolvedFolder"
            } else {
                false to "ERROR: Failed writing note '$title'."
            }
        }
    }

    @Tool(description = "Queue a topic for tonight's autonomous Odysseus overnight brief (editorial_queue.json) without blocking chat.")
    fun queueBriefTopic(
        @ToolParam(description = "Focused topic or question for the overnight brief")
        topic: String,
        @ToolParam(description = "Optional specific angle, lens, or question to investigate")
        angle: String = "",
        @ToolParam(description = "Optional matching Odysseus project title to tie the brief to")
        projectTitle: String = ""
    ): String = tracker.runTracked("queue_brief_topic", topic, "editorial_queue.json") {
        val cleanTopic = topic.trim()
        if (cleanTopic.isBlank()) return@runTracked false to "ERROR: Topic cannot be empty."
        val snapId = VaultUndoManager.capture(listOf(MarkConfig.EDITORIAL_QUEUE_JSON))
        val matchedProject = if (projectTitle.isNotBlank()) {
            repository.odysseusProfile.value.projects.firstOrNull {
                it.title.contains(projectTitle.trim(), ignoreCase = true)
            }
        } else null
        val queued = repository.enqueueEditorialTopic(
            topic = cleanTopic,
            angle = angle.trim(),
            projectId = matchedProject?.id.orEmpty()
        )
        repository.logCrossAppInteraction("ODYSSEUS", "Queued overnight brief: ${queued.topic}")
        val diff = mutableListOf("+ Queued for tonight: ${queued.topic}")
        if (queued.angle.isNotBlank()) diff.add("Angle: ${queued.angle}")
        if (matchedProject != null) diff.add("Project: ${matchedProject.title}")
        tracker.attachCard(
            InjectedCard.ActionReceipt(
                summary = "Queued for Tonight's Brief",
                diffLines = diff,
                undoSnapshotId = snapId
            )
        )
        true to "Queued '${queued.topic}' in editorial_queue.json for tonight's Odysseus brief."
    }

    @Tool(description = "Create, update, pause, complete, or archive an active Odysseus project in odysseus_profile.json.")
    fun manageProject(
        @ToolParam(description = "Action: 'ADD', 'UPDATE', 'PAUSE', 'COMPLETE', 'ARCHIVE', or 'DELETE'")
        action: String,
        @ToolParam(description = "Project title")
        title: String,
        @ToolParam(description = "Optional status for ADD/UPDATE: 'ACTIVE', 'PAUSED', or 'DONE'")
        status: String = "ACTIVE",
        @ToolParam(description = "Optional concrete next milestone for the project")
        nextMilestone: String = ""
    ): String {
        val checked = ToolArgumentValidator.validateManageProject(action, title, status)
        if (checked is ToolArgumentValidator.ValidationResult.Invalid) {
            return tracker.runTracked("manage_project", "$action '$title'", "odysseus_profile.json") {
                false to checked.error
            }
        }
        val valid = checked as ToolArgumentValidator.ValidationResult.Valid
        val action = valid.args.getValue("action")
        val title = valid.args.getValue("title")
        val status = valid.args.getValue("status")
        return tracker.runTracked("manage_project", "$action '$title'", "odysseus_profile.json") {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return@runTracked false to "ERROR: Project title is required."
        val existing = repository.odysseusProfile.value.projects.firstOrNull {
            it.title.equals(cleanTitle, ignoreCase = true) || it.title.contains(cleanTitle, ignoreCase = true)
        }
        val act = action.trim().uppercase(Locale.US)
        when (act) {
            "DELETE", "ARCHIVE" -> {
                if (act == "DELETE" && !ToolTurnVerifier.hasDirectDestructiveIntent(tracker.activeUserPrompt)) {
                    return@runTracked false to "ERROR: Deleting projects requires an explicit request in your message."
                }
                if (existing == null) return@runTracked false to "ERROR: No project matched '$cleanTitle'."
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.ODYSSEUS_PROFILE_JSON))
                if (act == "DELETE") {
                    repository.deleteOdysseusProject(existing.id)
                    tracker.attachCard(
                        InjectedCard.ActionReceipt(
                            summary = "Project Removed",
                            diffLines = listOf("− ${existing.title}"),
                            undoSnapshotId = snapId
                        )
                    )
                    true to "Deleted Odysseus project '${existing.title}'."
                } else {
                    val archived = repository.upsertOdysseusProject(existing.copy(status = "DONE"))
                    tracker.attachCard(
                        InjectedCard.ActionReceipt(
                            summary = "Project Archived",
                            diffLines = listOf("✓ ${archived.title} (DONE)"),
                            undoSnapshotId = snapId
                        )
                    )
                    true to "Marked Odysseus project '${archived.title}' as DONE."
                }
            }
            "PAUSE", "COMPLETE" -> {
                val targetStatus = if (act == "PAUSE") "PAUSED" else "DONE"
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.ODYSSEUS_PROFILE_JSON))
                val base = existing ?: com.example.mark2.data.OdysseusProject(
                    id = "proj_${java.util.UUID.randomUUID().toString().take(8)}",
                    title = cleanTitle
                )
                val saved = repository.upsertOdysseusProject(
                    base.copy(
                        status = targetStatus,
                        nextMilestone = nextMilestone.trim().ifBlank { base.nextMilestone }
                    )
                )
                tracker.attachCard(
                    InjectedCard.ActionReceipt(
                        summary = "Project Updated",
                        diffLines = listOf("${saved.title} → ${saved.status}"),
                        undoSnapshotId = snapId
                    )
                )
                true to "Updated Odysseus project '${saved.title}' to ${saved.status}."
            }
            "ADD", "UPDATE" -> {
                val normStatus = status.trim().uppercase(Locale.US)
                    .takeIf { it in setOf("ACTIVE", "PAUSED", "DONE") } ?: "ACTIVE"
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.ODYSSEUS_PROFILE_JSON))
                val base = existing ?: com.example.mark2.data.OdysseusProject(
                    id = "proj_${java.util.UUID.randomUUID().toString().take(8)}",
                    title = cleanTitle
                )
                val saved = repository.upsertOdysseusProject(
                    base.copy(
                        title = if (existing != null) existing.title else cleanTitle,
                        status = normStatus,
                        nextMilestone = nextMilestone.trim().ifBlank { base.nextMilestone }
                    )
                )
                val diff = mutableListOf("+ ${saved.title} [${saved.status}]")
                if (saved.nextMilestone.isNotBlank()) diff.add("Next: ${saved.nextMilestone}")
                tracker.attachCard(
                    InjectedCard.ActionReceipt(
                        summary = if (existing == null) "Project Added" else "Project Updated",
                        diffLines = diff,
                        undoSnapshotId = snapId
                    )
                )
                true to "Saved Odysseus project '${saved.title}' (${saved.status})."
            }
            else -> false to "ERROR: Use ADD, UPDATE, PAUSE, COMPLETE, ARCHIVE, or DELETE."
        }
    }
    }
}

// ============================================================================
// NAVIGATION-BOUND WRITE-ACL FACTORY (5 Active Stations; Legacy TASKER -> Ops)
// ============================================================================
object MarkStationToolFactory {
    fun buildToolsForStation(
        context: Context,
        station: MarkStation,
        repository: VaultRepository,
        tracker: ToolTurnTracker,
        pointerIndex: SituationCompiler.PointerIndex = SituationCompiler.PointerIndex()
    ): List<ToolProvider> {
        if (station == MarkStation.MAIN) {
            return buildPreRoutedTools(
                context = context,
                repository = repository,
                tracker = tracker,
                pointerIndex = pointerIndex,
                selectedTools = listOf(
                    ToolId.MANAGE_TASK,
                    ToolId.MANAGE_CALENDAR,
                    ToolId.SET_QUICK_REMINDER,
                    ToolId.SET_SHIFT_OVERRIDE,
                    ToolId.MANAGE_SAVED_PLACE,
                    ToolId.SAVE_NOTE,
                    ToolId.SEARCH_VAULT
                )
            )
        }
        val toolSet: ToolSet = when (station) {
            MarkStation.OPS, MarkStation.TASKER -> OpsToolSet(context, repository, tracker, pointerIndex)
            MarkStation.SOUS_CHEF -> SousChefToolSet(repository, tracker, pointerIndex)
            MarkStation.COACH -> CoachToolSet(repository, tracker, context)
            MarkStation.ODYSSEUS -> OdysseusToolSet(context, repository, tracker)
            else -> OpsToolSet(context, repository, tracker, pointerIndex)
        }
        return listOf(tool(toolSet))
    }

    /**
     * Builds ONLY the exact pre-routed native [ToolProvider]s chosen by [ToolPreRouter]:
     * 0 tools for casual chat, 3–6 targeted tools for actionable turns.
     */
    fun buildPreRoutedTools(
        context: Context,
        repository: VaultRepository,
        tracker: ToolTurnTracker,
        pointerIndex: SituationCompiler.PointerIndex,
        selectedTools: List<ToolId>
    ): List<ToolProvider> {
        if (selectedTools.isEmpty()) return emptyList()
        val cos by lazy { ChiefOfStaffToolSet(tracker) }
        val ops by lazy { OpsToolSet(context, repository, tracker, pointerIndex) }
        val sous by lazy { SousChefToolSet(repository, tracker, pointerIndex) }
        val coach by lazy { CoachToolSet(repository, tracker, context) }
        val ody by lazy { OdysseusToolSet(context, repository, tracker) }

        return selectedTools.distinct().map { id ->
            val wrapper: ToolSet = when (id) {
                ToolId.DISPATCH_TICKET -> object : ToolSet {
                    @Tool(description = "Hand off a request to OPS, SOUS_CHEF, COACH, or ODYSSEUS.")
                    fun dispatchTicket(
                        @ToolParam(description = "Brief reason for handoff") reason: String,
                        @ToolParam(description = "Target station: OPS, SOUS_CHEF, COACH, or ODYSSEUS") station: String,
                        @ToolParam(description = "Clear self-contained instruction") instruction: String
                    ): String = cos.dispatchTicket(reason, station, instruction)
                }
                ToolId.MANAGE_TASK -> object : ToolSet {
                    @Tool(description = "Add, move, complete, or delete tasks and chores. Accepts short IDs like T1 or C1.")
                    fun manageTask(
                        @ToolParam(description = "Action: ADD, MOVE, COMPLETE, or DELETE") action: String,
                        @ToolParam(description = "Task title(s) separated by ';' for ADD, or ID/title") title: String,
                        @ToolParam(description = "Target day: Today, Tomorrow, Mon..Sun, Weekend, YYYY-MM-DD, or empty") targetDay: String = "",
                        @ToolParam(description = "Priority: low, medium, or high") priority: String = "medium"
                    ): String = ops.manageTask(action, title, targetDay, priority)
                }
                ToolId.MANAGE_CALENDAR -> object : ToolSet {
                    @Tool(description = "Add, delete, or list calendar events synced with the device calendar.")
                    fun manageCalendar(
                        @ToolParam(description = "Action: ADD, DELETE, or LIST") action: String,
                        @ToolParam(description = "Event title") title: String = "",
                        @ToolParam(description = "Date like Today, Tomorrow, Fri, or YYYY-MM-DD") date: String = "Today",
                        @ToolParam(description = "Start time like 2:30 PM, 14:30, or All-day") startTime: String = "10:00 AM"
                    ): String = ops.manageCalendar(action, title, date, startTime)
                }
                ToolId.SET_QUICK_REMINDER -> object : ToolSet {
                    @Tool(description = "Set a one-off reminder (e.g. 'in 30 minutes', 'Tomorrow 7am').")
                    fun setQuickReminder(
                        @ToolParam(description = "What to remind the user to do") title: String,
                        @ToolParam(description = "When to fire") whenHint: String = "tonight"
                    ): String = ops.setQuickReminder(title, whenHint)
                }
                ToolId.SET_SHIFT_OVERRIDE -> object : ToolSet {
                    @Tool(description = "Set or clear a one-off schedule override.")
                    fun setShiftOverride(
                        @ToolParam(description = "Natural day or date such as 'today', 'tomorrow', 'Saturday', 'Tue', 'next Fri', or 'YYYY-MM-DD' — resolved automatically in Kotlin") dayOrDate: String,
                        @ToolParam(description = "Schedule hours like '9am-5pm', 'Off', or 'CLEAR'") shift: String
                    ): String = ops.setShiftOverride(dayOrDate, shift)
                }
                ToolId.MANAGE_SAVED_PLACE -> object : ToolSet {
                    @Tool(description = "Pin/save the user's current spot to places.json, list or delete saved places, or set a location-pinned arrival reminder.")
                    fun manageSavedPlace(
                        @ToolParam(description = "Action: PIN_CURRENT, SET_ARRIVAL_REMINDER, LIST, or DELETE") action: String,
                        @ToolParam(description = "Place name like Home, Work, or Trader Joe's") placeName: String = "",
                        @ToolParam(description = "Reminder text or optional note") reminderOrNote: String = "",
                        @ToolParam(description = "Geofence radius in meters (150, 250, or 400)") radiusMeters: Int = com.example.mark2.domain.SavedPlacesManager.DEFAULT_RADIUS_METERS
                    ): String = ops.manageSavedPlace(action, placeName, reminderOrNote, radiusMeters)
                }
                ToolId.STAGE_RECIPE -> object : ToolSet {
                    @Tool(description = "Stage a recipe to Meal_Plan.md and add missing items to Grocery_List.md.")
                    fun stageRecipe(
                        @ToolParam(description = "Short ID like R1 or recipe title") recipeQuery: String,
                        @ToolParam(description = "Dinner or Breakfast") slot: String = "Dinner"
                    ): String = sous.stageRecipe(recipeQuery, slot)
                }
                ToolId.SHOW_RECIPE_STEP -> object : ToolSet {
                    @Tool(description = "Show a verbatim recipe step card.")
                    fun showRecipeStep(
                        @ToolParam(description = "Short ID like R1 or recipe title") recipeQuery: String,
                        @ToolParam(description = "1-based step number") stepNumber: Int
                    ): String = sous.showRecipeStep(recipeQuery, stepNumber)
                }
                ToolId.UPDATE_INVENTORY -> object : ToolSet {
                    @Tool(description = "Add or remove items ON HAND in Household_Inventory.md.")
                    fun updateInventory(
                        @ToolParam(description = "ADD or REMOVE") action: String,
                        @ToolParam(description = "Semicolon-separated item names") items: String,
                        @ToolParam(description = "Auto, Refrigerator, Freezer, or Pantry") zone: String = "Auto"
                    ): String = sous.updateInventory(action, items, zone)
                }
                ToolId.UPDATE_GROCERY_LIST -> object : ToolSet {
                    @Tool(description = "Add, remove, or mark BOUGHT items in Grocery_List.md.")
                    fun updateGroceryList(
                        @ToolParam(description = "ADD, REMOVE, or BOUGHT") action: String,
                        @ToolParam(description = "Semicolon-separated grocery items") items: String,
                        @ToolParam(description = "Optional store ONLY if stated by user") store: String = ""
                    ): String = sous.updateGroceryList(action, items, store)
                }
                ToolId.UPDATE_MEAL_PLAN -> object : ToolSet {
                    @Tool(description = "Add a meal or mark an active meal cooked in Meal_Plan.md.")
                    fun updateMealPlan(
                        @ToolParam(description = "ADD or MARK_COOKED") action: String,
                        @ToolParam(description = "Meal title") mealTitle: String,
                        @ToolParam(description = "Dinner or Breakfast") slot: String = "Dinner"
                    ): String = sous.updateMealPlan(action, mealTitle, slot)
                }
                ToolId.LOG_ATHLETICS -> object : ToolSet {
                    @Tool(description = "Append a workout, run, sleep, or recovery entry to Athletics_Log.md.")
                    fun logAthletics(
                        @ToolParam(description = "Concise log entry") entry: String
                    ): String = coach.logAthletics(entry)
                }
                ToolId.LOG_HABIT -> object : ToolSet {
                    @Tool(description = "Log or toggle a habit completion in Habits.json.")
                    fun logHabit(
                        @ToolParam(description = "Habit name") habitName: String,
                        @ToolParam(description = "Day like Today, Mon..Sun") day: String = "Today"
                    ): String = coach.logHabit(habitName, day)
                }
                ToolId.REMEMBER_FACT -> object : ToolSet {
                    @Tool(description = "Save a short-lived memory or recovery note with TTL in active_memory.json.")
                    fun rememberFact(
                        @ToolParam(description = "Concise note to remember") fact: String,
                        @ToolParam(description = "Days until expiry (default 7)") ttlDays: Int = 7
                    ): String = coach.rememberFact(fact, ttlDays)
                }
                ToolId.REQUEST_ODYSSEUS_RESEARCH -> object : ToolSet {
                    @Tool(description = "Queue opt-in research on a training, sleep, or recovery topic.")
                    fun requestOdysseusResearch(
                        @ToolParam(description = "Research topic") topic: String,
                        @ToolParam(description = "Brief reason") reason: String
                    ): String = coach.requestOdysseusResearch(topic, reason)
                }
                ToolId.SEARCH_VAULT -> object : ToolSet {
                    @Tool(description = "Search the local Second Brain vault.")
                    fun searchVault(
                        @ToolParam(description = "Keywords or query") query: String
                    ): String = ody.searchVault(query)
                }
                ToolId.SAVE_NOTE -> object : ToolSet {
                    @Tool(description = "Save a markdown note into a Vault folder.")
                    fun saveNote(
                        @ToolParam(description = "Short note title") title: String,
                        @ToolParam(description = "Target folder") folder: String = "04_Library",
                        @ToolParam(description = "Markdown body content") body: String
                    ): String = ody.saveNote(title, folder, body)
                }
                ToolId.WEB_SEARCH -> object : ToolSet {
                    @Tool(description = "Run a live web search for verified snippets.")
                    fun webSearch(
                        @ToolParam(description = "Web search query") query: String
                    ): String = ody.webSearch(query)
                }
                ToolId.LAUNCH_RESEARCH -> object : ToolSet {
                    @Tool(description = "Launch an async research brief saved to 04_Library.")
                    fun launchResearch(
                        @ToolParam(description = "Topic to research") topic: String
                    ): String = ody.launchResearch(topic)
                }
                ToolId.QUEUE_BRIEF_TOPIC -> object : ToolSet {
                    @Tool(description = "Queue a topic for tonight's brief.")
                    fun queueBriefTopic(
                        @ToolParam(description = "Topic or question") topic: String,
                        @ToolParam(description = "Optional angle") angle: String = "",
                        @ToolParam(description = "Optional project title") projectTitle: String = ""
                    ): String = ody.queueBriefTopic(topic, angle, projectTitle)
                }
                ToolId.MANAGE_PROJECT -> object : ToolSet {
                    @Tool(description = "Create, update, pause, complete, archive, or delete a project.")
                    fun manageProject(
                        @ToolParam(description = "ADD, UPDATE, PAUSE, COMPLETE, ARCHIVE, or DELETE") action: String,
                        @ToolParam(description = "Project title") title: String,
                        @ToolParam(description = "ACTIVE, PAUSED, or DONE") status: String = "ACTIVE",
                        @ToolParam(description = "Optional next milestone") nextMilestone: String = ""
                    ): String = ody.manageProject(action, title, status, nextMilestone)
                }
            }
            tool(wrapper)
        }
    }
}