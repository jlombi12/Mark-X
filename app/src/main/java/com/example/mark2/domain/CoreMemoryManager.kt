package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.EntityCardItem
import com.example.mark2.data.EntityFact
import com.example.mark2.data.MemoryConflictItem
import com.example.mark2.data.SessionTurn
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.llm.LlmEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt

object CoreMemoryManager {

    private const val MAX_USER_INFO_CHARS = 1400
    private const val MAX_PREFS_CHARS = 2200
    private const val MAX_SKILL_CHARS = 1400
    private const val FLUSH_EVERY_N_TURNS = 6
    private const val GUARDMEM_SIMILARITY_THRESHOLD = 0.72f

    // Clean, 100% code-agnostic Core-3 seed templates (used ONLY when missing or empty)
    val DEFAULT_MARK_SOUL_TEMPLATE: String = """
        # Mark Soul
        
        ## Voice & Tone
        - Warm, grounded, concise, and practical.
        - Speak directly to the user as "you" without filler or hype.
        
        ## Cadence & Relational Stance
        - Match energy to the time of day: crisp during work ramps, calm and restorative during off-hours.
        - Offer clear options and collaborative nudges rather than lecturing.
    """.trimIndent() + "\n"

    val DEFAULT_USER_INFO_TEMPLATE: String = """
        # User Information
        
        ## Identity & Life Pillars
        - Core priorities: (add your key life pillars here)
        
        ## Work Baseline
        - Role & rhythm: (summarize your typical schedule or energy pattern)
        
        ## Long-Term Goals
        - Health & fitness: (add long-term training or habit goals)
        - Personal & creative: (add ongoing projects or milestones)
    """.trimIndent() + "\n"

    val DEFAULT_PREFERENCES_TEMPLATE: String = """
        # Preferences
        
        ## Operational Preferences
        - Add recurring workflow, kitchen, scheduling, or communication preferences here.
        
        ## Muse-Promoted Rules
        <!-- Timestamped [yyyy-MM-dd] durable preferences are appended below -->
    """.trimIndent() + "\n"

    private val flushLedgerFile: File
        get() = MarkConfig.MEMORY_FLUSH_LEDGER_JSON

    data class SkillPlaybook(
        val fileName: String,
        val stationId: String,
        val triggers: List<String>,
        val body: String
    )

    data class TelemetryEntry(
        val timestampMs: Long,
        val station: String,
        val tool: String,
        val args: String,
        val ok: Boolean,
        val latencyMs: Long,
        val receipt: String
    )

    /**
     * Ensures the canonical Core-3 files exist with clean, non-overlapping, code-agnostic
     * seed templates if and only if they are missing or completely empty.
     */
    fun ensureCoreThreeFilesExist() {
        val pairs = listOf(
            MarkConfig.SOUL_FILE to DEFAULT_MARK_SOUL_TEMPLATE,
            MarkConfig.USER_INFO_FILE to DEFAULT_USER_INFO_TEMPLATE,
            MarkConfig.PREFERENCES_FILE to DEFAULT_PREFERENCES_TEMPLATE
        )
        pairs.forEach { (file, template) ->
            runCatching {
                if (!file.exists() || VaultFileStore.readTextSafe(file).isBlank()) {
                    file.parentFile?.mkdirs()
                    VaultFileStore.atomicWriteText(file, template, allowShrinkToEmpty = true)
                }
            }
        }
    }

    /**
     * Hard-capped core memory snapshot (Hermes-style character budgets)
     * so E4B gets durable identity & rules without context bloat or duplication.
     */
    fun buildCappedCoreMemoryBlock(): String {
        val userInfoText = if (MarkConfig.USER_INFO_FILE.exists()) {
            VaultFileStore.readTextSafe(MarkConfig.USER_INFO_FILE).trim()
        } else ""

        val prefsText = if (MarkConfig.PREFERENCES_FILE.exists()) {
            VaultFileStore.readTextSafe(MarkConfig.PREFERENCES_FILE).trim()
        } else ""

        if (userInfoText.isBlank() && prefsText.isBlank()) return ""

        return buildString {
            appendLine("## Core Memory (Hard-Capped)")
            if (userInfoText.isNotBlank()) {
                appendLine("### User Profile")
                appendLine(userInfoText.take(MAX_USER_INFO_CHARS))
            }
            if (prefsText.isNotBlank()) {
                appendLine("### Learned Preferences (Newest Rules)")
                appendLine(prefsText.takeLast(MAX_PREFS_CHARS))
            }
        }.trim()
    }

    /**
     * Seeds 3 starter procedural playbooks into /Second Brain/10_System/Skills/
     * on first run so the user can edit or add custom SKILL.md routines in Obsidian.
     */
    fun ensureStarterSkillsExist() {
        val dir = MarkConfig.SKILLS_DIR
        if (!dir.exists()) dir.mkdirs()
        val existing = dir.listFiles { f -> f.isFile && f.extension.equals("md", true) }
        if (!existing.isNullOrEmpty()) return

        val starters = mapOf(
            "weekly_meal_diff.md" to """
                station: SOUS_CHEF
                triggers: meal plan, weekly meals, dinner ideas, what to cook, grocery diff, stage groceries
                ---
                # Playbook: Weekly Meal & Inventory Diff
                1. Respect the hard cap: max 5 dinners and max 5 breakfasts in Meal_Plan.md.
                2. Check Household_Inventory.md first and prioritize recipes/meals that burn down perishable items already on hand.
                3. Before calling `updateGroceryList`, subtract anything already in stock and NEVER assume a store for an item unless already established or explicitly stated by the user.
                4. Keep suggestions concrete: dish name, what it uses from inventory, and only the missing items to buy.
            """.trimIndent(),

            "offday_triage.md" to """
                station: OPS
                triggers: off day, weekend, rollover, benched, reschedule, backlog, triage
                ---
                # Playbook: Off-Day & Backlog Triage
                1. Protect workday shifts from heavy errands; route multi-step chores and admin tasks onto the user's configured off-days.
                2. When multiple benched or rolled-over tasks pile up, propose a tight ranked top-3 for the next off-day rather than dumping everything onto Today.
                3. Always check active schedule overrides before assuming a recurring weekday is still an off-day.
            """.trimIndent(),

            "schedule_conflict_dispatch.md" to """
                station: MAIN
                triggers: schedule, shift, work tomorrow, working, off tomorrow, hours changed, cron, brief
                ---
                # Playbook: Schedule Override & Cron Dispatch
                1. For any one-off shift change ("work tomorrow 10am-5pm", "off Friday"), dispatch to `OPS` with the exact date/day and shift hours.
                2. Never overwrite recurring weekday baselines for a temporary change.
                3. If the new shift collides with tasks already scheduled on that day, coordinate moving non-urgent errands to the next open off-day and report both receipts clearly.
            """.trimIndent()
        )

        starters.forEach { (name, content) ->
            runCatching { File(dir, name).writeText(content + "\n") }
        }
    }

    /**
     * Loads at most ONE matching procedural playbook from 10_System/Skills/
     * for the active station + latest user message.
     */
    fun matchSkillPlaybook(station: MarkStation, userMessage: String): String {
        ensureStarterSkillsExist()
        val cleanMsg = userMessage.trim().lowercase(Locale.US)
        if (cleanMsg.length < 4) return ""

        val files = MarkConfig.SKILLS_DIR.listFiles { f ->
            f.isFile && f.extension.equals("md", true) && !f.name.startsWith(".")
        } ?: return ""

        val parsed = files.mapNotNull { parseSkillFile(it) }
        val best = parsed
            .filter {
                it.stationId == "ANY" ||
                    it.stationId.equals(station.stationId, ignoreCase = true) ||
                    (station == MarkStation.OPS && it.stationId.equals("TASKER", ignoreCase = true))
            }
            .map { skill ->
                val hits = skill.triggers.count { trig -> trig.isNotBlank() && cleanMsg.contains(trig) }
                skill to hits
            }
            .filter { it.second > 0 }
            .maxByOrNull { it.second }
            ?.first ?: return ""

        return "## Active Skill Playbook (${best.fileName})\n${best.body.take(MAX_SKILL_CHARS)}"
    }

    private fun parseSkillFile(file: File): SkillPlaybook? {
        val raw = runCatching { file.readText() }.getOrDefault("").trim()
        if (raw.isBlank()) return null

        val parts = raw.split(Regex("""\r?\n---\r?\n"""), limit = 2)
        val header = if (parts.size == 2) parts[0] else ""
        val body = if (parts.size == 2) parts[1].trim() else raw

        val stationId = Regex("""^station\s*:\s*(\S+)""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
            .find(header)?.groupValues?.get(1)?.uppercase(Locale.US) ?: "ANY"

        val triggers = Regex("""^triggers\s*:\s*(.+)$""", setOf(RegexOption.MULTILINE, RegexOption.IGNORE_CASE))
            .find(header)?.groupValues?.get(1)
            ?.split(",")
            ?.map { it.trim().lowercase(Locale.US) }
            ?.filter { it.isNotBlank() }
            ?: listOf(file.nameWithoutExtension.replace("_", " ").lowercase(Locale.US))

        return SkillPlaybook(
            fileName = file.name,
            stationId = stationId,
            triggers = triggers,
            body = body
        )
    }

    /**
     * Pre-Compaction Memory Flush:
     * Runs asynchronously every 6 turns in a session to extract durable facts/rules
     * from turns about to slide out of the active prompt window into Preferences.md.
     */
    suspend fun maybeRunPreCompactionFlush(
        sessionId: String,
        turns: List<SessionTurn>,
        repository: VaultRepository
    ): Int = withContext(Dispatchers.IO) {
        if (turns.size < FLUSH_EVERY_N_TURNS ||
            !LlmEngine.isChatModelLoaded ||
            LlmEngine.isForegroundRequested() ||
            com.example.mark2.llm.RuntimeHygieneMonitor.shouldPauseBackgroundJobs()
        ) {
            return@withContext 0
        }

        val ledger = runCatching {
            if (flushLedgerFile.exists()) JSONObject(flushLedgerFile.readText()) else JSONObject()
        }.getOrDefault(JSONObject())

        val lastFlushedCount = ledger.optInt(sessionId, 0)
        if (turns.size - lastFlushedCount < FLUSH_EVERY_N_TURNS) return@withContext 0

        val sliceStart = lastFlushedCount.coerceAtLeast(0).coerceAtMost(turns.size)
        val batch = turns.subList(sliceStart, turns.size).takeLast(8)
        if (batch.size < 2) return@withContext 0

        val transcript = batch.joinToString("\n") { t ->
            val who = if (t.role == "user") "User" else "Mark"
            "$who: ${LlmEngine.sanitizeVisibleOutput(t.text).take(320)}"
        }

        val prompt = """
            Extract ONLY durable personal preferences, schedule rules, store/brand choices, or workflow corrections stated by the User below.
            Ignore one-off tasks, temporary shifts, or casual chat.
            If there are durable rules to remember permanently, output 1 to 3 flat lines starting with `FACT: `.
            If nothing is worth saving permanently, output ONLY `NONE`.

            Transcript:
            $transcript
        """.trimIndent()

        val raw = runCatching {
            LlmEngine.generateBackgroundChat(
                prompt = prompt,
                systemInstruction = "You are a strict memory-flush extractor. Output ONLY `FACT: ...` lines or `NONE`."
            )
        }.getOrDefault("NONE")

        if (raw.isBlank()) return@withContext 0

        val extracted = raw.lines()
            .map { it.trim() }
            .filter { it.startsWith("FACT:", ignoreCase = true) }
            .map { it.substringAfter(":").trim().trim('"') }
            .filter { it.length >= 6 && !it.equals("NONE", ignoreCase = true) }
            .take(3)

        var appended = 0
        if (extracted.isNotEmpty()) {
            val prefsFile = MarkConfig.PREFERENCES_FILE
            val existing = if (prefsFile.exists()) VaultFileStore.readTextSafe(prefsFile) else DEFAULT_PREFERENCES_TEMPLATE
            val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
            val toAdd = extracted.filterNot { fact -> existing.contains(fact, ignoreCase = true) }

            if (toAdd.isNotEmpty()) {
                val updated = buildString {
                    append(existing.trimEnd())
                    appendLine()
                    toAdd.forEach { fact ->
                        appendLine("- [$todayIso] $fact")
                    }
                }
                prefsFile.parentFile?.mkdirs()
                VaultFileStore.atomicWriteText(prefsFile, updated)
                repository.recordFileMutation("Preferences.md")
                appended = toAdd.size
            }
        }

        ledger.put(sessionId, turns.size)
        runCatching {
            flushLedgerFile.parentFile?.mkdirs()
            flushLedgerFile.writeText(ledger.toString(2))
        }
        appended
    }

    private fun cosineSimilarity(a: List<Float>, b: List<Float>): Float {
        if (a.isEmpty() || b.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            val av = a[i]
            val bv = b[i]
            dot += av * bv
            normA += av * av
            normB += bv * bv
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 1e-8f) (dot / denom).coerceIn(-1f, 1f) else 0f
    }

    private fun extractActiveBulletLines(markdown: String): List<Pair<Int, String>> {
        return markdown.lines().mapIndexedNotNull { idx, raw ->
            val trimmed = raw.trim()
            if (
                trimmed.startsWith("- ") &&
                !trimmed.contains("[superseded", ignoreCase = true) &&
                !trimmed.contains("(superseded", ignoreCase = true)
            ) {
                val clean = trimmed.removePrefix("- ")
                    .replace(Regex("""^\[\d{4}-\d{2}-\d{2}\]\s*"""), "")
                    .trim()
                if (clean.length >= 6) idx to clean else null
            } else null
        }
    }

    private val dateTokenRegex = Regex(
        """\b(?:\d{1,2}[/-]\d{1,2}|(?:jan|feb|mar|apr|may|jun|jul|aug|sep|sept|oct|nov|dec)[a-z]*\s+\d{1,2})\b""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Muse Short-Term -> Long-Term Memory Promotion with GuardMem Risk-Gated Conflict Resolution:
     * Runs in single-item micro-batches (cooperatively yielding when [isBackground] and foreground is requested).
     * - Low risk (< 0.72f similarity): auto-commit with `[yyyy-MM-dd]` timestamp.
     * - Medium risk (>= 0.72f on Preferences.md or EntityFact): supersede prior entry cleanly with `[superseded yyyy-MM-dd]` / `supersededAt`.
     * - High risk (>= 0.72f against anchor identity `User_Information.md` / `Mark_Soul.md` or conflicting keyDate on `importance >= 2` person):
     *   queue in `memory_conflicts.json` instead of mutating silently.
     */
    suspend fun promoteDurableActiveMemories(
        repository: VaultRepository,
        nowMs: Long = System.currentTimeMillis(),
        isBackground: Boolean = false
    ): Int = withContext(Dispatchers.IO) {
        val rawMemories = repository.loadAllActiveMemoriesRaw()
        if (rawMemories.isEmpty()) return@withContext 0

        val soonWindowMs = 48L * 3_600_000L
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))

        val updatedMemories = rawMemories.toMutableList()
        var promotedCount = 0
        var queuedConflicts = 0

        val prefsFile = MarkConfig.PREFERENCES_FILE
        var prefsContent = if (prefsFile.exists()) {
            VaultFileStore.readTextSafe(prefsFile).ifBlank { DEFAULT_PREFERENCES_TEMPLATE }
        } else {
            DEFAULT_PREFERENCES_TEMPLATE
        }
        var prefsMutated = false

        // Pre-load anchor identity lines (User_Information.md + Mark_Soul.md) for High-Risk GuardMem checks
        val anchorSources: List<Pair<String, String>> = buildList {
            if (MarkConfig.USER_INFO_FILE.exists()) {
                extractActiveBulletLines(VaultFileStore.readTextSafe(MarkConfig.USER_INFO_FILE))
                    .forEach { (_, text) -> add("User_Information.md" to text) }
            }
            if (MarkConfig.SOUL_FILE.exists()) {
                extractActiveBulletLines(VaultFileStore.readTextSafe(MarkConfig.SOUL_FILE))
                    .forEach { (_, text) -> add("Mark_Soul.md" to text) }
            }
        }
        val anchorEmbeddings = HashMap<String, List<Float>>()

        for (i in updatedMemories.indices) {
            if (isBackground && LlmEngine.isForegroundRequested()) {
                break
            }

            val mem = updatedMemories[i]
            if (mem.promoted || mem.fact.isBlank()) continue

            val expiresSoonAndImportant = mem.importance >= 2 &&
                mem.expiresAt > 0L &&
                (mem.expiresAt - nowMs) <= soonWindowMs

            val eligible = mem.importance >= 3 || mem.mentionCount >= 2 || expiresSoonAndImportant
            if (!eligible) continue

            val factClean = mem.fact.trim()
            val factEmbedding = LlmEngine.generateEmbedding(factClean, title = "memory_promotion")

            // 0. HIGH-RISK GUARDMEM CHECK: Anchor identity files (User_Information.md / Mark_Soul.md)
            var highRiskHit: Triple<String, String, Float>? = null
            if (factEmbedding.isNotEmpty() && anchorSources.isNotEmpty()) {
                for ((targetFileName, anchorLine) in anchorSources) {
                    if (anchorLine.equals(factClean, ignoreCase = true)) continue
                    val anchorVec = anchorEmbeddings.getOrPut("$targetFileName|$anchorLine") {
                        LlmEngine.generateEmbedding(anchorLine, title = targetFileName)
                    }
                    val sim = cosineSimilarity(factEmbedding, anchorVec)
                    if (sim >= GUARDMEM_SIMILARITY_THRESHOLD) {
                        if (highRiskHit == null || sim > highRiskHit.third) {
                            highRiskHit = Triple(targetFileName, anchorLine, sim)
                        }
                    }
                }
            }

            if (highRiskHit != null) {
                repository.queueMemoryConflict(
                    MemoryConflictItem(
                        targetFile = highRiskHit.first,
                        existingText = highRiskHit.second,
                        proposedText = factClean,
                        similarity = highRiskHit.third,
                        createdAt = nowMs
                    )
                )
                updatedMemories[i] = mem.copy(promoted = true)
                queuedConflicts++
                continue
            }

            // 1. Check whether this memory references an existing EntityCard (alias-aware)
            val matchedEntity = repository.findEntityCardByNameOrAlias(factClean)
            if (matchedEntity != null) {
                // HIGH-RISK GUARDMEM CHECK: Conflicting keyDate on an importance >= 2 person
                val hasDateCue = dateTokenRegex.containsMatchIn(factClean)
                if (matchedEntity.importance >= 2 && matchedEntity.keyDates.isNotEmpty() && hasDateCue) {
                    var bestDateConflict: Pair<String, Float>? = null
                    for (kd in matchedEntity.keyDates) {
                        val kdDesc = "${matchedEntity.name} ${kd.label} ${kd.mmDd}"
                        val kdVec = LlmEngine.generateEmbedding(kdDesc, title = matchedEntity.name)
                        val sim = cosineSimilarity(factEmbedding, kdVec)
                        val mentionsLabel = kd.label.length >= 3 && factClean.contains(kd.label, ignoreCase = true)
                        if (sim >= GUARDMEM_SIMILARITY_THRESHOLD || (mentionsLabel && !factClean.contains(kd.mmDd, ignoreCase = true))) {
                            val effectiveSim = maxOf(sim, if (mentionsLabel) GUARDMEM_SIMILARITY_THRESHOLD else sim)
                            if (bestDateConflict == null || effectiveSim > bestDateConflict.second) {
                                bestDateConflict = "${kd.label}: ${kd.mmDd}" to effectiveSim
                            }
                        }
                    }
                    if (bestDateConflict != null) {
                        repository.queueMemoryConflict(
                            MemoryConflictItem(
                                targetFile = "entity_cards.json:${matchedEntity.name}",
                                existingText = bestDateConflict.first,
                                proposedText = factClean,
                                similarity = bestDateConflict.second,
                                createdAt = nowMs
                            )
                        )
                        updatedMemories[i] = mem.copy(promoted = true)
                        queuedConflicts++
                        continue
                    }
                }

                // MEDIUM / LOW RISK on EntityCardItem.facts: supersede >= 0.72f, else append cleanly
                val alreadyExists = matchedEntity.facts.any {
                    it.supersededAt == null && it.text.equals(factClean, ignoreCase = true)
                }
                if (!alreadyExists) {
                    val updatedFacts = matchedEntity.facts.map { existingFact ->
                        if (existingFact.supersededAt != null || factEmbedding.isEmpty()) {
                            existingFact
                        } else {
                            val exVec = LlmEngine.generateEmbedding(existingFact.text, title = matchedEntity.name)
                            val sim = cosineSimilarity(factEmbedding, exVec)
                            if (sim >= GUARDMEM_SIMILARITY_THRESHOLD) {
                                existingFact.copy(supersededAt = todayIso)
                            } else {
                                existingFact
                            }
                        }
                    } + EntityFact(text = factClean, recordedDate = todayIso)

                    val mergedStations = if ("ALL" in matchedEntity.stations) {
                        matchedEntity.stations
                    } else {
                        (matchedEntity.stations + mem.station).distinct()
                    }
                    val updatedSummary = if (matchedEntity.summary.isBlank()) {
                        "[$todayIso] $factClean".take(280)
                    } else {
                        matchedEntity.summary
                    }
                    repository.upsertEntityCard(
                        matchedEntity.copy(
                            summary = updatedSummary,
                            facts = updatedFacts,
                            stations = mergedStations,
                            updatedAt = nowMs
                        )
                    )
                }
            } else {
                val inferredEntity = extractNamedEntityCandidate(factClean, mem.station, todayIso)
                if (inferredEntity != null) {
                    repository.upsertEntityCard(inferredEntity)
                } else {
                    // Promote into Preferences.md with GuardMem embedding similarity superseding
                    val (nextPrefs, didMutate) = appendWithGuardMemSuperseding(
                        existingPrefs = prefsContent,
                        fact = factClean,
                        factEmbedding = factEmbedding,
                        todayIso = todayIso
                    )
                    if (didMutate) {
                        prefsContent = nextPrefs
                        prefsMutated = true
                    }
                }
            }

            updatedMemories[i] = mem.copy(promoted = true)
            promotedCount++
        }

        if (prefsMutated) {
            runCatching {
                prefsFile.parentFile?.mkdirs()
                VaultFileStore.atomicWriteText(prefsFile, prefsContent)
                repository.recordFileMutation("Preferences.md")
            }
        }

        if (promotedCount > 0 || queuedConflicts > 0) {
            repository.saveActiveMemories(updatedMemories)
            val detail = buildString {
                if (promotedCount > 0) append("Promoted $promotedCount durable item(s)")
                if (queuedConflicts > 0) {
                    if (isNotEmpty()) append(" • ")
                    append("Queued $queuedConflicts high-risk conflict(s)")
                }
            }
            repository.logCrossAppInteraction("MuseMemory", detail)
        }

        promotedCount
    }

    private fun extractNamedEntityCandidate(
        fact: String,
        station: String,
        todayIso: String
    ): EntityCardItem? {
        val clean = fact.trim()
        val personMatch = Regex(
            """^([A-Z][a-z]+(?:\s+[A-Z][a-z]+)?)\s+(?:is|works|lives|prefers|likes|hates|runs|owns)\b"""
        ).find(clean)
        if (personMatch != null) {
            val name = personMatch.groupValues[1].trim()
            val excludedStarts = setOf(
                "User", "Mark", "Coach", "Sous", "Odysseus",
                "Monday", "Tuesday", "Wednesday", "Thursday", "Friday", "Saturday", "Sunday",
                "Today", "Tomorrow", "Always", "Never"
            )
            if (name !in excludedStarts) {
                return EntityCardItem(
                    name = name,
                    kind = "person",
                    summary = clean.take(240),
                    stations = listOf(station.uppercase(Locale.US)),
                    facts = listOf(EntityFact(text = clean.take(240), recordedDate = todayIso))
                )
            }
        }

        val projectMatch = Regex(
            """\b(?:project|restaurant|shop|store|gym|clinic)\s+([A-Z][A-Za-z0-9'& -]{2,32})"""
        ).find(clean)
        if (projectMatch != null) {
            val name = projectMatch.groupValues[1].trim().trimEnd('.', ',', ';')
            val kind = when {
                clean.contains("project", true) -> "project"
                clean.contains("store", true) || clean.contains("shop", true) -> "store"
                else -> "place"
            }
            if (name.length >= 3) {
                return EntityCardItem(
                    name = name,
                    kind = kind,
                    summary = clean.take(240),
                    stations = listOf(station.uppercase(Locale.US)),
                    facts = listOf(EntityFact(text = clean.take(240), recordedDate = todayIso))
                )
            }
        }
        return null
    }

    private suspend fun appendWithGuardMemSuperseding(
        existingPrefs: String,
        fact: String,
        factEmbedding: List<Float>,
        todayIso: String
    ): Pair<String, Boolean> {
        val cleanFact = fact.trim()
        if (cleanFact.isBlank()) return existingPrefs to false
        if (existingPrefs.contains(cleanFact, ignoreCase = true)) {
            return existingPrefs to false
        }

        val lines = existingPrefs.lines().toMutableList()
        val activeBullets = extractActiveBulletLines(existingPrefs)

        for ((idx, existingBulletText) in activeBullets) {
            if (factEmbedding.isNotEmpty()) {
                val exVec = LlmEngine.generateEmbedding(existingBulletText, title = "Preferences.md")
                val sim = cosineSimilarity(factEmbedding, exVec)
                if (sim >= GUARDMEM_SIMILARITY_THRESHOLD) {
                    lines[idx] = "${lines[idx].trimEnd()} [superseded $todayIso]"
                }
            }
        }

        val baseText = lines.joinToString("\n").trimEnd()
        val updated = buildString {
            append(if (baseText.isBlank()) DEFAULT_PREFERENCES_TEMPLATE.trimEnd() else baseText)
            appendLine()
            appendLine("- [$todayIso] $cleanFact")
        }
        return updated to true
    }

    /**
     * Reads the most recent tool calls from .artifacts/tool_telemetry.jsonl for the in-app inspector.
     */
    fun readRecentToolTelemetry(limit: Int = 15): List<TelemetryEntry> {
        val file = MarkConfig.TOOL_TELEMETRY_LOG
        if (!file.exists()) return emptyList()
        return runCatching {
            file.readLines()
                .filter { it.isNotBlank() }
                .takeLast(limit)
                .asReversed()
                .mapNotNull { line ->
                    runCatching {
                        val obj = JSONObject(line)
                        TelemetryEntry(
                            timestampMs = obj.optLong("ts", 0L),
                            station = obj.optString("station", "MAIN"),
                            tool = obj.optString("tool", "unknown"),
                            args = obj.optString("args", ""),
                            ok = obj.optBoolean("ok", false),
                            latencyMs = obj.optLong("latency_ms", 0L),
                            receipt = obj.optString("receipt", "")
                        )
                    }.getOrNull()
                }
        }.getOrDefault(emptyList())
    }
}
