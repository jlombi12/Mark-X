package com.example.mark2.domain

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.data.BriefCheckpoint
import com.example.mark2.data.BriefSpec
import com.example.mark2.data.ReporterNote
import com.example.mark2.data.StationSitrep
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.synapse.NoteIndexEntity
import com.example.mark2.data.synapse.SynapseDatabase
import com.example.mark2.llm.LlmEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalTime
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Odysseus 2.0: Stateless Memento Newsroom & Anti-Loop Research Engine.
 * - Never mines 04_Library/Odysseus_*.md to pick topics (hard anti-loop).
 * - Deduplicates against seen_urls.json (400-URL rolling cap).
 * - Runs 1 fresh bounded Conversation per source URL, checkpointing after each reporter
 *   and yielding cooperatively if LlmEngine.isForegroundRequested() triggers in background mode.
 * - Synthesizes strictly from compact ReporterNote objects and appends verified clickable
 *   Markdown source links `- [Title](url)` directly from Kotlin.
 * - Emits a morning-stamped StationSitrep NEW_DELTA for Chief of Staff synthesis.
 */
object OdysseusEngine {

    private const val TAG = "OdysseusEngine"
    private const val PER_FETCH_TIMEOUT_MS = 12_000L
    private const val MAX_REPORTER_EXCERPT_CHARS = 2_800
    private const val MAX_FRESH_SOURCES = 4
    private const val CHECKPOINT_TTL_MS = 12L * 3_600_000L

    private val exceptionHandler = CoroutineExceptionHandler { _, throwable ->
        Log.e(TAG, "Uncaught Odysseus coroutine failure: ${throwable.message}", throwable)
        _activeResearchStatus.value = null
        isPipelineRunning.set(false)
        runCatching {
            appendAuditEntry(
                action = "UNCAUGHT_ERROR",
                topic = "background_job",
                provider = "None",
                detail = "${throwable.javaClass.simpleName}: ${throwable.message ?: "unknown"}"
            )
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO + exceptionHandler)
    private val auditLogFile by lazy { MarkConfig.ODYSSEUS_AUDIT_LOG }
    private val stagedMemoryInboxFile by lazy { File(MarkConfig.FOLDER_SYSTEM, "Staged_Memory_Inbox.md") }
    private val isPipelineRunning = AtomicBoolean(false)

    private val _activeResearchStatus = MutableStateFlow<String?>(null)
    val activeResearchStatus: StateFlow<String?> = _activeResearchStatus.asStateFlow()

    private val USER_RESEARCH_TRIGGERS = listOf(
        "do some research", "research ", "look into ", "dig into ",
        "find out about ", "investigate ", "look up ", "see what you can find"
    )

    private val MARK_PROMISE_TRIGGERS = listOf(
        "i'll start looking into", "i will start looking into",
        "i'll circle back", "i will circle back",
        "i'll do some research", "i'll look into", "i'll dig into"
    )

    private val SENTENCE_PERIOD_REGEX = Regex("""(?<!\d)\.(?!\d)""")

    fun clearStaleStartupState() {
        _activeResearchStatus.value = null
        isPipelineRunning.set(false)
        runCatching {
            val ledgerFile = File(MarkConfig.VAULT_ROOT, ".odysseus_pulse_ledger.json")
            if (!ledgerFile.exists()) return
            val raw = VaultFileStore.readTextSafe(ledgerFile)
            if (raw.isBlank()) return
            val ledger = runCatching { JSONObject(raw) }.getOrNull() ?: return
            if (ledger.optBoolean("inProgress", false) || ledger.has("pendingTopic")) {
                ledger.put("inProgress", false)
                ledger.remove("pendingTopic")
                ledger.put("lastAbortedAtMs", System.currentTimeMillis())
                VaultFileStore.atomicWriteText(ledgerFile, ledger.toString(2))
            }
        }
    }

    private fun appendAuditEntry(action: String, topic: String, provider: String, detail: String) {
        val entry = JSONObject().apply {
            put("timestamp", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).format(Date()))
            put("action", action)
            put("topic", topic)
            put("provider", provider)
            put("detail", detail.take(240))
        }
        VaultFileStore.atomicAppendLine(auditLogFile, entry.toString())
    }

    /**
     * Computes the upcoming morning's logical date so overnight / pre-4AM briefs
     * land in that morning's Chief of Staff brief & Today Sitrep Bus.
     */
    fun resolveUpcomingMorningForDate(
        isBackground: Boolean,
        nowDate: LocalDate = LocalDate.now(),
        nowTime: LocalTime = LocalTime.now()
    ): String {
        return when {
            nowTime.hour < 4 -> nowDate.toString()
            isBackground && nowTime.hour >= 19 -> nowDate.plusDays(1).toString()
            else -> nowDate.toString()
        }
    }

    /**
     * Stateless Memento Newsroom Pipeline:
     * 1. Anti-loop topic selection (explicit spec -> editorial_queue -> least-recently-covered Pillar/Project).
     * 2. Focused web search + seen_urls.json deduplication (hard-abort on 0 fresh sources or offlineHardGate).
     * 3. Stateless Single-Source Reporters (1 URL = 1 fresh Conversation, checkpointed, foreground-yielding).
     * 4. Stateless Editor-in-Chief Compiler + deterministic verified Markdown links `- [Title](url)`.
     * 5. Atomic publish to 04_Library/Odysseus_<slug>.md + seen_urls + coverage_ledger + StationSitrep.
     */
    suspend fun runBriefPipeline(
        context: Context,
        repository: VaultRepository,
        spec: BriefSpec? = null,
        isBackground: Boolean = false
    ): File? = withContext(Dispatchers.IO) {
        if (!isPipelineRunning.compareAndSet(false, true)) {
            Log.d(TAG, "Odysseus brief pipeline already running; skipping duplicate invocation.")
            return@withContext null
        }

        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val wakeLock = runCatching {
            powerManager?.newWakeLock(
                PowerManager.PARTIAL_WAKE_LOCK,
                "MarkX:OdysseusNewsroomWakeLock"
            )?.apply { acquire(5 * 60_000L) }
        }.getOrNull()

        try {
            // Hard Gate 1: Offline lock or Web lookup disabled
            if (repository.preferences.value.offlineHardGate || !repository.preferences.value.allowWebLookup) {
                appendAuditEntry("ABORT_OFFLINE_GATE", spec?.topic ?: "auto", "Blocked", WebSearchClient.OFFLINE_GATE_BLOCK_MSG)
                if (!isBackground) {
                    repository.appendAiProactiveMessage(
                        sessionId = MarkStation.MAIN.sessionFileName,
                        markText = "Web lookup is turned off in Settings. Turn on 'Allow web lookup for current facts' to run live web research.",
                        title = MarkStation.MAIN.title
                    )
                }
                return@withContext null
            }

            // Hard Gate 2: Require chat model loaded
            if (!LlmEngine.isChatModelLoaded) {
                if (isBackground) return@withContext null
                withTimeoutOrNull(15_000L) { LlmEngine.loadModels(context) }
                if (!LlmEngine.isChatModelLoaded) {
                    repository.appendAiProactiveMessage(
                        sessionId = MarkStation.MAIN.sessionFileName,
                        markText = "Research brief paused — Mark's on-device brain is still loading.",
                        title = MarkStation.MAIN.title
                    )
                    return@withContext null
                }
            }

            // STEP 1: Hard Anti-Loop Topic Selection (NEVER mines 04_Library/Odysseus_*.md)
            _activeResearchStatus.value = "Selecting research brief..."
            val resolved = selectBriefSpec(repository, spec)
            if (resolved == null) {
                val msg = "No research topics, projects, or pillars set up yet. Add one in The Desk to run briefs."
                appendAuditEntry("ABORT_EMPTY_PROFILE", "none", "None", msg)
                if (!isBackground) {
                    repository.appendAiProactiveMessage(
                        sessionId = MarkStation.MAIN.sessionFileName,
                        markText = msg,
                        title = MarkStation.MAIN.title
                    )
                }
                return@withContext null
            }
            val (briefSpec, coverageKey) = resolved

            // Check checkpoint resume (same topic within 12 hours)
            val nowMs = System.currentTimeMillis()
            val savedCheckpoint = repository.loadOdysseusCheckpoint()
                ?.takeIf {
                    it.spec.topic.equals(briefSpec.topic, ignoreCase = true) &&
                        (nowMs - it.updatedAt) <= CHECKPOINT_TTL_MS
                }

            val completedNotes = savedCheckpoint?.completedNotes?.toMutableList() ?: mutableListOf()
            var candidatePairs: List<Pair<String, String>> = savedCheckpoint?.candidateUrls.orEmpty()
            val cachedBodiesByUrl = mutableMapOf<String, String>()
            var providerUsed = "WebSearch"

            // STEP 2: Search & Dedupe (Kotlin)
            if (candidatePairs.isEmpty()) {
                _activeResearchStatus.value = "Odysseus: Searching fresh sources for \"${briefSpec.topic}\"..."
                val searchKeys = repository.searchApiKeys.value
                val seenUrls = repository.loadSeenUrls().map { normalizeUrl(it) }.toSet()
                val queries = buildFocusedQueries(briefSpec)

                val freshPairs = mutableListOf<Pair<String, String>>()
                val seenInRun = mutableSetOf<String>()

                for (q in queries) {
                    if (isBackground && LlmEngine.isForegroundRequested()) {
                        return@withContext null
                    }
                    val resp = withTimeoutOrNull(PER_FETCH_TIMEOUT_MS) {
                        runCatching {
                            WebSearchClient.smartSearch(
                                query = q,
                                firecrawlKey = searchKeys.firecrawl,
                                tavilyKey = searchKeys.tavily,
                                exaKey = searchKeys.exa,
                                limit = 4
                            )
                        }.getOrNull()
                    } ?: continue

                    if (resp.provider.startsWith("Blocked", ignoreCase = true)) {
                        appendAuditEntry("ABORT_OFFLINE_GATE", briefSpec.topic, resp.provider, WebSearchClient.OFFLINE_GATE_BLOCK_MSG)
                        return@withContext null
                    }
                    if (resp.hits.isNotEmpty()) providerUsed = resp.provider

                    for (hit in resp.hits) {
                        val cleanUrl = hit.url.trim()
                        if (!isSafeHttpUrl(cleanUrl)) continue
                        val normUrl = normalizeUrl(cleanUrl)
                        if (normUrl in seenUrls || !seenInRun.add(normUrl)) continue
                        val cleanTitle = hit.title.trim().ifBlank { extractDomain(cleanUrl) }
                        freshPairs.add(cleanUrl to cleanTitle)
                        val body = hit.markdown.ifBlank { hit.snippet }.trim()
                        if (body.isNotBlank()) cachedBodiesByUrl[cleanUrl] = body
                        if (freshPairs.size >= MAX_FRESH_SOURCES) break
                    }
                    if (freshPairs.size >= MAX_FRESH_SOURCES) break
                }

                if (freshPairs.isEmpty()) {
                    appendAuditEntry(
                        action = "ABORT_ZERO_FRESH_SOURCES",
                        topic = briefSpec.topic,
                        provider = providerUsed,
                        detail = "Zero unseen live web sources returned; aborted without inventing facts."
                    )
                    repository.saveOdysseusCheckpoint(null)
                    if (!isBackground) {
                        repository.appendAiProactiveMessage(
                            sessionId = MarkStation.MAIN.sessionFileName,
                            markText = "Research found 0 fresh unseen web sources for **${briefSpec.topic}** right now, so no brief was generated.",
                            title = MarkStation.MAIN.title
                        )
                    }
                    return@withContext null
                }

                candidatePairs = freshPairs
                repository.saveOdysseusCheckpoint(
                    BriefCheckpoint(
                        spec = briefSpec,
                        candidateUrls = candidatePairs,
                        completedNotes = completedNotes,
                        updatedAt = System.currentTimeMillis()
                    )
                )
            }

            // STEP 3: Stateless Single-Source Reporters (1 URL = 1 Fresh Conversation, Checkpointed)
            val completedUrls = completedNotes.map { normalizeUrl(it.url) }.toMutableSet()
            for ((idx, pair) in candidatePairs.withIndex()) {
                val (url, title) = pair
                if (normalizeUrl(url) in completedUrls) continue

                if (isBackground && LlmEngine.isForegroundRequested()) {
                    repository.saveOdysseusCheckpoint(
                        BriefCheckpoint(
                            spec = briefSpec,
                            candidateUrls = candidatePairs,
                            completedNotes = completedNotes,
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    return@withContext null
                }

                _activeResearchStatus.value = "Odysseus Reporter ${idx + 1}/${candidatePairs.size}: ${extractDomain(url)}..."
                val rawBody = cachedBodiesByUrl[url]
                    ?.takeIf { it.length >= 260 }
                    ?: withTimeoutOrNull(PER_FETCH_TIMEOUT_MS) {
                        runCatching { WebSearchClient.fetchJinaReaderMarkdown(url) }.getOrNull()
                    }
                    ?: cachedBodiesByUrl[url].orEmpty()

                val excerpt = sanitizeSourceExcerpt(rawBody).take(MAX_REPORTER_EXCERPT_CHARS)
                if (excerpt.length < 40) continue

                val domain = extractDomain(url)
                val appTarget = briefSpec.projectTitle.ifBlank { briefSpec.topic }
                val reporterPrompt = buildString {
                    appendLine("Topic: ${briefSpec.topic}")
                    if (briefSpec.angle.isNotBlank()) appendLine("Editorial Angle: ${briefSpec.angle}")
                    appendLine("Target Application Context: $appTarget")
                    appendLine("Source Title: ${sanitizeSourceExcerpt(title)} ($domain)")
                    appendLine()
                    appendLine("<source_excerpt>")
                    appendLine(excerpt)
                    appendLine("</source_excerpt>")
                    appendLine()
                    appendLine("Extract ONLY verifiable facts from <source_excerpt>. Do NOT invent numbers, dates, or URLs.")
                    appendLine("Output ONLY 2 flat lines:")
                    appendLine("CLAIMS: <2-3 concise factual claims with concrete numbers/mechanisms>")
                    append("APPLICATION: <1 specific practical application to $appTarget>")
                }

                val reporterSys = "You are a disciplined single-source reporter. Summarize strictly from the provided excerpt in 2 flat lines (CLAIMS and APPLICATION). Never fabricate facts or emit URLs."
                val rawReporter = if (isBackground) {
                    LlmEngine.generateBackgroundChat(reporterPrompt, systemInstruction = reporterSys)
                } else {
                    LlmEngine.generateChat(reporterPrompt, systemInstruction = reporterSys)
                }
                val cleanReporter = LlmEngine.sanitizeVisibleOutput(rawReporter)

                if (cleanReporter.isBlank() ||
                    cleanReporter.contains("Model offline", ignoreCase = true) ||
                    cleanReporter.contains("Inference error", ignoreCase = true)
                ) {
                    if (isBackground && LlmEngine.isForegroundRequested()) {
                        repository.saveOdysseusCheckpoint(
                            BriefCheckpoint(
                                spec = briefSpec,
                                candidateUrls = candidatePairs,
                                completedNotes = completedNotes,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        return@withContext null
                    }
                    continue
                }

                var keyClaims = ""
                var application = ""
                for (line in cleanReporter.lines()) {
                    val t = line.trim()
                    when {
                        t.startsWith("CLAIMS:", true) -> keyClaims = t.substringAfter(":").trim()
                        t.startsWith("APPLICATION:", true) -> application = t.substringAfter(":").trim()
                    }
                }
                if (keyClaims.isBlank()) keyClaims = cleanReporter.replace("\n", " ").take(280)
                if (application.isBlank()) application = "Apply findings directly to $appTarget."

                completedNotes.add(
                    ReporterNote(
                        url = url,
                        title = title,
                        domain = domain,
                        keyClaims = keyClaims.take(420),
                        concreteApplication = application.take(260)
                    )
                )
                completedUrls.add(normalizeUrl(url))

                // Checkpoint after every single reporter
                repository.saveOdysseusCheckpoint(
                    BriefCheckpoint(
                        spec = briefSpec,
                        candidateUrls = candidatePairs,
                        completedNotes = completedNotes,
                        updatedAt = System.currentTimeMillis()
                    )
                )

                if (isBackground && LlmEngine.isForegroundRequested()) {
                    return@withContext null
                }
            }

            if (completedNotes.isEmpty()) {
                repository.saveOdysseusCheckpoint(null)
                appendAuditEntry("ABORT_NO_REPORTER_NOTES", briefSpec.topic, providerUsed, "No readable source excerpts produced reporter notes.")
                return@withContext null
            }

            // STEP 4: Stateless Editor-in-Chief Compiler (ONLY over compact ReporterNote objects)
            _activeResearchStatus.value = "Odysseus Editor-in-Chief: Compiling brief..."
            val notesBlock = completedNotes.mapIndexed { idx, note ->
                """
                [Source ${idx + 1}: ${note.title} (${note.domain})]
                - Claims: ${note.keyClaims}
                - Application: ${note.concreteApplication}
                """.trimIndent()
            }.joinToString("\n\n")

            val editorPrompt = buildString {
                appendLine("Compile a crisp editorial research brief on: \"${briefSpec.topic}\"")
                if (briefSpec.angle.isNotBlank()) appendLine("Requested Angle: ${briefSpec.angle}")
                if (briefSpec.projectTitle.isNotBlank()) appendLine("Linked Project: ${briefSpec.projectTitle}")
                appendLine()
                appendLine("<reporter_notes>")
                appendLine(notesBlock)
                appendLine("</reporter_notes>")
                appendLine()
                appendLine("STRICT RULES:")
                appendLine("- Use ONLY facts present in <reporter_notes>. Do NOT invent URLs, stats, or citations.")
                appendLine("- Do NOT add a Sources section (verified clickable links are appended automatically).")
                appendLine("- Structure with these exact 4 Markdown headings:")
                appendLine("## Bottom Line")
                appendLine("## Key Developments")
                appendLine("## Application")
                append("## Suggested Next Move")
            }

            val editorSys = "You are Odysseus's Editor-in-Chief. Synthesize reporter notes into a tight, high-signal, zero-fluff brief. Never invent facts or URLs."
            val rawEditorial = if (isBackground) {
                LlmEngine.generateBackgroundChat(editorPrompt, systemInstruction = editorSys)
            } else {
                LlmEngine.generateChat(editorPrompt, systemInstruction = editorSys)
            }
            val cleanEditorial = LlmEngine.sanitizeVisibleOutput(rawEditorial)
            if (cleanEditorial.isBlank() ||
                cleanEditorial.contains("Model offline", ignoreCase = true) ||
                cleanEditorial.contains("Inference error", ignoreCase = true)
            ) {
                return@withContext null
            }

            // STEP 5: Publish, Link, Index & Emit Morning-Stamped Sitrep
            val timestamp = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
            val safeSlug = toSafeTopicSlug(briefSpec.topic)
            val fileName = "Odysseus_${safeSlug}.md"
            val relPath = "04_Library/$fileName"
            val libraryDir = MarkConfig.FOLDER_LIBRARY.apply { mkdirs() }
            val finalFile = File(libraryDir, fileName)

            val matchedProjectForTag = repository.odysseusProfile.value.projects.firstOrNull { proj ->
                (briefSpec.projectId.isNotBlank() && proj.id == briefSpec.projectId) ||
                    (briefSpec.projectTitle.isNotBlank() && proj.title.equals(briefSpec.projectTitle, ignoreCase = true))
            }
            val matchedPillarForTag = repository.deskPillars.value.firstOrNull { pil ->
                (briefSpec.pillarId.isNotBlank() && pil.id == briefSpec.pillarId) ||
                    (matchedProjectForTag?.pillarId?.isNotBlank() == true && pil.id == matchedProjectForTag.pillarId)
            }
            val effectivePillarTitle = matchedPillarForTag?.title?.ifBlank { briefSpec.pillarTitle }.orEmpty()
                .ifBlank { briefSpec.pillarTitle }

            val fullMarkdown = buildString {
                appendLine("---")
                appendLine("topic: ${briefSpec.topic.replace("\n", " ").trim()}")
                if (matchedProjectForTag != null) {
                    appendLine("project_ids: [${matchedProjectForTag.id}]")
                    appendLine("project_titles: [${matchedProjectForTag.title.replace(",", " ")}]")
                } else if (briefSpec.projectTitle.isNotBlank()) {
                    appendLine("project_titles: [${briefSpec.projectTitle.replace(",", " ")}]")
                }
                if (matchedPillarForTag != null) {
                    appendLine("pillar_ids: [${matchedPillarForTag.id}]")
                }
                if (effectivePillarTitle.isNotBlank()) {
                    appendLine("pillar_titles: [${effectivePillarTitle.replace(",", " ")}]")
                }
                appendLine("tags: [odysseus, brief, $safeSlug]")
                appendLine("---")
                appendLine("# Odysseus Brief: ${briefSpec.topic}")
                val projectMeta = if (briefSpec.projectTitle.isNotBlank()) " | Project: ${briefSpec.projectTitle}" else ""
                appendLine("*Compiled: $timestamp | Sources: ${completedNotes.size} ($providerUsed)$projectMeta | Tags: #odysseus #brief #$safeSlug*")
                appendLine()
                appendLine(cleanEditorial.trim())
                appendLine()
                appendLine("## Verified Sources")
                completedNotes.forEach { note ->
                    val safeTitle = note.title.replace("[", "(").replace("]", ")").ifBlank { note.domain }
                    appendLine("- [$safeTitle](${note.url})")
                }
            }

            val undoSnapId = ActivityLogStore.captureSnapshot(listOf(finalFile))
            VaultFileStore.atomicWriteText(finalFile, fullMarkdown)
            repository.recordFileMutation(relPath)
            ActivityLogStore.recordActivity(
                station = MarkStation.ODYSSEUS.stationId,
                action = if (isBackground) "nightly_brief_saved" else "brief_saved",
                summary = "Saved Odysseus brief: ${briefSpec.topic}",
                affectedFiles = listOf(relPath),
                undoSnapshotId = undoSnapId
            )
            repository.recordSeenUrls(completedNotes.map { it.url }, maxCap = 400)
            if (coverageKey.isNotBlank()) {
                repository.updateCoverageLedger(coverageKey, System.currentTimeMillis())
            }
            if (briefSpec.queueItemId.isNotBlank()) {
                repository.markEditorialQueueItemDone(briefSpec.queueItemId)
            }
            repository.saveOdysseusCheckpoint(null)

            // Link brief to matching OdysseusProject if applicable
            if (matchedProjectForTag != null) {
                repository.linkBriefToOdysseusProject(matchedProjectForTag.id, relPath)
            }

            repository.reloadOdysseusBriefs()

            // Index into SynapseDatabase
            runCatching {
                val db = SynapseDatabase.getDatabase(context.applicationContext)
                val embedding = LlmEngine.generateEmbedding(fullMarkdown.take(2400))
                db.synapseDao().insertNote(
                    NoteIndexEntity(
                        path = finalFile.absolutePath,
                        title = finalFile.nameWithoutExtension,
                        folder = "04_Library",
                        mtime = finalFile.lastModified(),
                        content = fullMarkdown,
                        embedding = embedding.joinToString(",")
                    )
                )
            }

            // Emit NEW_DELTA StationSitrep stamped with upcoming morning's forDate
            val forDate = resolveUpcomingMorningForDate(isBackground = isBackground)
            val bottomLineSummary = extractBottomLinePreview(cleanEditorial)
            repository.upsertStationSitrep(
                StationSitrep(
                    id = "odysseus_brief_$safeSlug",
                    station = "ODYSSEUS",
                    forDate = forDate,
                    kind = "NEW_DELTA",
                    headline = "Odysseus Brief: ${briefSpec.topic}",
                    summary = bottomLineSummary,
                    sourceRef = relPath,
                    priority = 3
                )
            )

            val chatSummary = buildString {
                appendLine("**${briefSpec.topic}**")
                appendLine(bottomLineSummary)
                appendLine()
                append("Saved brief: [FILE:$relPath] • ${completedNotes.size} verified source(s)")
            }
            repository.appendAiProactiveMessage(
                sessionId = MarkStation.MAIN.sessionFileName,
                markText = chatSummary,
                title = MarkStation.MAIN.title
            )
            if (!isBackground) {
                MarkNotificationHelper.notifyAgentMessage(
                    context = context,
                    station = MarkStation.MAIN,
                    sessionId = MarkStation.MAIN.sessionFileName,
                    latestMessage = com.example.mark2.core.MarkFriendVoice.formatResearchReady(
                        topic = briefSpec.topic,
                        summary = bottomLineSummary
                    )
                )
            }

            appendAuditEntry(
                action = "PUBLISHED_BRIEF_V2",
                topic = briefSpec.topic,
                provider = providerUsed,
                detail = "Saved $relPath (${completedNotes.size} verified sources, forDate=$forDate)."
            )
            repository.logCrossAppInteraction("Odysseus", "Compiled brief '${briefSpec.topic}' (${completedNotes.size} sources)")
            finalFile
        } catch (ce: CancellationException) {
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Odysseus brief pipeline failed safely: ${t.message}", t)
            runCatching {
                appendAuditEntry("PIPELINE_ERROR", spec?.topic ?: "auto", "None", "${t.javaClass.simpleName}: ${t.message}")
            }
            null
        } finally {
            _activeResearchStatus.value = null
            isPipelineRunning.set(false)
            if (wakeLock?.isHeld == true) {
                runCatching { wakeLock.release() }
            }
        }
    }

    private fun selectBriefSpec(
        repository: VaultRepository,
        explicitSpec: BriefSpec?
    ): Pair<BriefSpec, String>? {
        if (explicitSpec != null && explicitSpec.topic.isNotBlank()) {
            val key = when {
                explicitSpec.pillarId.isNotBlank() -> "pillar:${explicitSpec.pillarId}"
                explicitSpec.projectTitle.isNotBlank() -> "project:${explicitSpec.projectTitle.lowercase(Locale.US)}"
                else -> "topic:${toSafeTopicSlug(explicitSpec.topic)}"
            }
            return explicitSpec to key
        }

        val profile = repository.odysseusProfile.value

        // Priority 1: Oldest QUEUED item from editorial_queue.json
        val queued = repository.editorialQueue.value
            .filter { it.status.equals("QUEUED", ignoreCase = true) && it.topic.isNotBlank() }
            .minByOrNull { it.createdAt }
        if (queued != null) {
            val linkedProject = profile.projects.firstOrNull { it.id == queued.projectId }
            val spec = BriefSpec(
                topic = queued.topic,
                angle = queued.angle,
                projectTitle = linkedProject?.title.orEmpty(),
                sourceHints = queued.sourceHints,
                queueItemId = queued.id
            )
            val key = linkedProject?.let { "project:${it.id}" } ?: "queue:${queued.id}"
            return spec to key
        }

        // Priority 2: Least-recently-covered non-paused Pillar or ACTIVE Project
        val ledger = repository.loadCoverageLedger()
        val candidates = mutableListOf<Triple<BriefSpec, String, Long>>()

        profile.pillars.filter { !it.paused && it.name.isNotBlank() }.forEach { pillar ->
            val key = "pillar:${pillar.id}"
            val lastCovered = ledger[key] ?: 0L
            candidates.add(
                Triple(
                    BriefSpec(
                        topic = pillar.name,
                        angle = pillar.description,
                        pillarId = pillar.id,
                        sourceHints = pillar.sourceHints
                    ),
                    key,
                    lastCovered
                )
            )
        }

        profile.projects.filter { it.status.equals("ACTIVE", ignoreCase = true) && it.title.isNotBlank() }.forEach { project ->
            val key = "project:${project.id}"
            val lastCovered = ledger[key] ?: 0L
            val topicQuery = if (project.nextMilestone.isNotBlank()) {
                "${project.title}: ${project.nextMilestone}"
            } else {
                project.title
            }
            candidates.add(
                Triple(
                    BriefSpec(
                        topic = topicQuery,
                        angle = project.notes.take(160),
                        projectTitle = project.title
                    ),
                    key,
                    lastCovered
                )
            )
        }

        val chosen = candidates.minByOrNull { it.third } ?: return null
        return chosen.first to chosen.second
    }

    private fun buildFocusedQueries(spec: BriefSpec): List<String> {
        val base = spec.topic.trim()
        val queries = mutableListOf<String>()
        if (spec.angle.isNotBlank()) {
            queries.add("$base ${spec.angle.take(60)}".trim())
        }
        queries.add(base)
        spec.sourceHints.take(2).forEach { hint ->
            val cleanHint = hint.trim()
            if (cleanHint.isNotBlank()) {
                queries.add("$base $cleanHint")
            }
        }
        return queries.distinct().take(3)
    }

    internal fun isSafeHttpUrl(url: String): Boolean {
        val lower = url.trim().lowercase(Locale.US)
        return lower.startsWith("https://")
    }

    private fun normalizeUrl(url: String): String =
        url.trim().substringBefore("#").trimEnd('/').lowercase(Locale.US)

    private fun extractDomain(url: String): String =
        runCatching { URI(url).host?.removePrefix("www.") }.getOrNull().orEmpty().ifBlank { "web" }

    private fun extractBottomLinePreview(editorialMarkdown: String): String {
        val lines = editorialMarkdown.lines().map { it.trim() }
        val blIndex = lines.indexOfFirst { it.startsWith("## Bottom Line", ignoreCase = true) }
        val candidate = if (blIndex >= 0) {
            lines.drop(blIndex + 1).firstOrNull { it.isNotBlank() && !it.startsWith("#") }
        } else {
            lines.firstOrNull { it.length > 20 && !it.startsWith("#") }
        }
        return candidate.orEmpty().removePrefix("- ").removePrefix("* ").take(200)
            .ifBlank { "New Odysseus research brief compiled and saved to 04_Library." }
    }

    /**
     * Backward-compatible public signature delegating into Odysseus 2.0 [runBriefPipeline].
     * NEVER runs automatically on cold launch.
     */
    fun runAutonomousSecondBrainPulse(
        context: Context,
        repository: VaultRepository,
        forceTrigger: Boolean = false,
        allowScheduledCron: Boolean = false
    ) {
        if (!forceTrigger && !allowScheduledCron) {
            Log.d(TAG, "Ignoring non-explicit autonomous pulse request (cold-launch guard).")
            return
        }
        scope.launch {
            runBriefPipeline(
                context = context,
                repository = repository,
                spec = null,
                isBackground = !forceTrigger
            )
        }
    }

    /**
     * Backward-compatible public signature for explicit research triggers (ChatViewModel, CoachResearchLauncher, OdysseusPane).
     * Delegates directly into the Stateless Memento [runBriefPipeline].
     */
    fun launchResearchJob(
        context: Context,
        topic: String,
        sessionId: String,
        vaultDir: File,
        apiKey: String,
        tavilyKey: String = "",
        exaKey: String = "",
        llmGenerate: suspend (prompt: String) -> String,
        onSaveVaultNote: suspend (title: String, markdownContent: String, file: File) -> Unit,
        onDeliverChatFollowUp: suspend (sessionId: String, followUpMessage: String) -> Unit
    ) {
        if (isPipelineRunning.get()) {
            scope.launch {
                runCatching {
                    onDeliverChatFollowUp(
                        sessionId,
                        "Odysseus is already compiling a research brief — wait a moment before starting **$topic**."
                    )
                }
            }
            return
        }

        scope.launch {
            val cleanTopic = cleanTopicText(topic).ifBlank { topic.trim() }
            val repo = VaultRepository.getInstance(context.applicationContext)
            repo.awaitInitialized()
            val savedFile = runBriefPipeline(
                context = context.applicationContext,
                repository = repo,
                spec = BriefSpec(topic = cleanTopic),
                isBackground = false
            )

            if (savedFile != null && savedFile.exists()) {
                val content = VaultFileStore.readTextSafe(savedFile)
                runCatching { onSaveVaultNote("Odysseus: $cleanTopic", content, savedFile) }
                val preview = extractBottomLinePreview(content)
                val followUp = buildString {
                    appendLine("Finished grounded brief on **$cleanTopic** — saved to `04_Library/${savedFile.name}` [FILE:04_Library/${savedFile.name}].")
                    appendLine()
                    append(preview)
                }
                runCatching { onDeliverChatFollowUp(sessionId, followUp) }
            } else {
                runCatching {
                    onDeliverChatFollowUp(
                        sessionId,
                        "Odysseus couldn't find fresh verified web sources for **$cleanTopic** right now (or Offline Hard-Gate is active), so no brief was saved."
                    )
                }
            }
        }
    }

    /**
     * Memory Consolidation (preserved for SleepTimeWorker).
     */
    suspend fun consolidateRecentChatsIntoMemory(
        context: Context,
        repository: VaultRepository
    ) = withContext(Dispatchers.IO) {
        val sessions = repository.chatSessions.value.take(4)
        if (sessions.isEmpty()) return@withContext

        val db = SynapseDatabase.getDatabase(context)
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val stampFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

        for (session in sessions) {
            if (session.turns.size < 2) continue
            val archiveKeyPath = "chat_archive://${session.id}"
            val existingNotes = runCatching { db.synapseDao().getAllNotes() }.getOrDefault(emptyList())
            val alreadyIndexed = existingNotes.any { it.path == archiveKeyPath && it.mtime >= session.updatedAt }
            if (alreadyIndexed) continue

            val sessionStamp = stampFmt.format(Date(session.updatedAt))
            val transcript = session.turns.takeLast(10).joinToString("\n") { turn ->
                val who = if (turn.role == "user") "User" else "Mark"
                val clean = LlmEngine.sanitizeVisibleOutput(turn.text)
                "$who: $clean"
            }

            runCatching {
                val stampedTranscript = "[Chat Session: ${session.title} | Timestamp: $sessionStamp]\n$transcript"
                val embedding = LlmEngine.generateEmbedding(stampedTranscript)
                if (embedding.isNotEmpty()) {
                    db.synapseDao().insertNote(
                        NoteIndexEntity(
                            path = archiveKeyPath,
                            title = "Chat ($todayIso): ${session.title}",
                            folder = "Recall_Memory",
                            mtime = session.updatedAt,
                            content = stampedTranscript.take(1800),
                            embedding = embedding.joinToString(",")
                        )
                    )
                }
            }

            runCatching {
                val extractPrompt = """
                    Review this conversation transcript ($sessionStamp):
                    $transcript

                    Did the user explicitly state a permanent personal rule, schedule boundary, or store preference?
                    Ignore one-off meal cravings or single-day tasks.
                    If YES, output ONLY:
                    PREF_CANDIDATE: <1 concise rule>
                    If NO, output ONLY:
                    NONE
                """.trimIndent()
                val res = LlmEngine.sanitizeVisibleOutput(LlmEngine.generateBackgroundChat(extractPrompt))
                if (res.isBlank()) return@runCatching
                val existingInbox = VaultFileStore.readTextSafe(stagedMemoryInboxFile)
                val existingPrefs = VaultFileStore.readTextSafe(MarkConfig.PREFERENCES_FILE)

                for (line in res.lines()) {
                    if (line.trim().startsWith("PREF_CANDIDATE:", true)) {
                        val fact = line.substringAfter(":").trim()
                        if (fact.length > 6 && !fact.equals("NONE", true) &&
                            !existingInbox.contains(fact, ignoreCase = true) &&
                            !existingPrefs.contains(fact, ignoreCase = true)
                        ) {
                            if (!stagedMemoryInboxFile.exists()) {
                                VaultFileStore.atomicWriteText(
                                    stagedMemoryInboxFile,
                                    "# Staged Memory Inbox (Pending Approval)\n\n"
                                )
                            }
                            VaultFileStore.atomicAppendLine(
                                stagedMemoryInboxFile,
                                "- [ ] [$todayIso | ${session.title}] $fact"
                            )
                            appendAuditEntry("STAGED_MEMORY", session.title, "Local", fact)
                        }
                    }
                }
            }
        }
    }

    fun cleanTopicText(raw: String): String {
        val clause = raw
            .split(SENTENCE_PERIOD_REGEX, limit = 2).first()
            .split(Regex("""[?!;\n]"""), limit = 2).first()
            .substringBefore(",")
            .trim()
            .trim('"', '\'', ' ')
        return clause.replace(Regex("""\s+"""), " ").trim()
    }

    fun toSafeTopicSlug(topic: String, maxLength: Int = 44): String =
        topic.lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9]+"""), "_")
            .trim('_')
            .take(maxLength)
            .ifEmpty { "research_topic" }

    fun detectResearchTopic(
        userMessage: String,
        markReply: String,
        recentHistoryContext: String = ""
    ): String? {
        val tagMatch = Regex("""<research_task>([\s\S]*?)</research_task>""", RegexOption.IGNORE_CASE)
            .find(markReply)
        if (tagMatch != null) {
            val taggedTopic = cleanTopicText(tagMatch.groupValues[1])
            if (taggedTopic.isNotEmpty()) return taggedTopic
        }

        val userLower = userMessage.lowercase(Locale.US)
        val markLower = markReply.lowercase(Locale.US)

        val userAsked = USER_RESEARCH_TRIGGERS.any { userLower.contains(it) }
        val markPromised = MARK_PROMISE_TRIGGERS.any { markLower.contains(it) }

        if (!userAsked && !markPromised) return null

        val quotedInMark = Regex(""""([^"]{3,65})"""").find(markReply)?.groupValues?.get(1)
        if (!quotedInMark.isNullOrBlank()) return cleanTopicText(quotedInMark)

        val quotedInUser = Regex(""""([^"]{3,65})"""").find("$userMessage $recentHistoryContext")
            ?.groupValues?.get(1)
        if (!quotedInUser.isNullOrBlank()) return cleanTopicText(quotedInUser)

        for (trigger in USER_RESEARCH_TRIGGERS) {
            val idx = userLower.indexOf(trigger)
            if (idx != -1) {
                val candidate = cleanTopicText(userMessage.substring(idx + trigger.length))
                if (candidate.length > 3 && !candidate.equals("it", ignoreCase = true) &&
                    !candidate.startsWith("on it", ignoreCase = true)
                ) {
                    return candidate.take(65)
                }
            }
        }

        val cleanedFallback = recentHistoryContext
            .replace(Regex("""[^\w\s".-]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
            .takeLast(80)
        return cleanTopicText(cleanedFallback).ifEmpty { cleanTopicText(userMessage).take(60) }
    }

    internal fun sanitizeSourceExcerpt(raw: String): String {
        return raw
            .replace(Regex("""</?\s*source_excerpt\s*>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""</?\s*think\s*>""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""<\|[^|]{0,128}\|>"""), "")
            .trim()
    }
}
