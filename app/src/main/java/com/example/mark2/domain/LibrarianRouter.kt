package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.data.FollowupItem
import com.example.mark2.data.ProposalItem
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.llm.LlmEngine
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

sealed class RouteDecision {
    abstract val topFolder: String
    abstract val runnerUpFolder: String
    abstract val topScore: Float
    abstract val runnerUpScore: Float
    abstract val margin: Float
    abstract val usedEmbeddings: Boolean

    data class AutoRoute(
        override val topFolder: String,
        override val runnerUpFolder: String,
        override val topScore: Float,
        override val runnerUpScore: Float,
        override val margin: Float,
        override val usedEmbeddings: Boolean
    ) : RouteDecision()

    data class Clarify(
        override val topFolder: String,
        override val runnerUpFolder: String,
        override val topScore: Float,
        override val runnerUpScore: Float,
        override val margin: Float,
        val prompt: String,
        override val usedEmbeddings: Boolean
    ) : RouteDecision()
}

data class ProjectNoteRecord(
    val fileName: String,
    val title: String,
    val content: String
)

/**
 * Deterministic Librarian Vector Routing & Project Cluster Detector.
 *
 * 1. Routes unfiled raw notes into the 4 canonical Star folders (`02_Ideas_Goals_Projects`,
 *    `03_Life_Admin`, `04_Library`, `05_Work`) using EmbeddingGemma cosine similarity against
 *    folder centroids, falling back cleanly to keyword scoring when embeddings are unavailable.
 * 2. Deterministic Ambiguity Margin: when `top1Score - top2Score < 0.08f`, returns
 *    [RouteDecision.Clarify] so Kotlin asks the user directly instead of letting Gemma 4B guess.
 * 3. Cluster Detection in `02_Ideas_Goals_Projects/`: when saving a note there, compares against
 *    existing project notes and emits a [ProposalItem] whenever `>= 2` related notes exceed
 *    `0.78f` cosine similarity.
 */
object LibrarianRouter {

    const val AMBIGUITY_MARGIN = 0.08f
    const val PROJECT_CLUSTER_SIMILARITY_THRESHOLD = 0.78f
    const val PROJECT_CLUSTER_MIN_RELATED = 2

    val FOLDER_PROJECTS = "02_Ideas_Goals_Projects"
    val FOLDER_LIFE_ADMIN = "03_Life_Admin"
    val FOLDER_LIBRARY = "04_Library"
    val FOLDER_WORK = "05_Work"

    private val folderCentroidDescriptions: Map<String, String> = linkedMapOf(
        FOLDER_PROJECTS to "brainstorm creative idea side project goal architecture prototype app build roadmap milestone design sketch startup concept",
        FOLDER_LIFE_ADMIN to "life administration bills taxes insurance lease rent utilities car registration dmv appointment medical dentist bank warranty household errand",
        FOLDER_LIBRARY to "recipe ingredients cooking instructions culinary guide book summary article reference research brief study notes podcast takeaway quote",
        FOLDER_WORK to "work shift job workplace client meeting manager feedback coworker standup sop company policy schedule handoff performance review"
    )

    private val folderKeywords: Map<String, Set<String>> = mapOf(
        FOLDER_PROJECTS to setOf(
            "idea", "ideas", "project", "goal", "goals", "build", "prototype", "architecture",
            "roadmap", "design", "sketch", "brainstorm", "app", "feature", "milestone", "concept", "plan"
        ),
        FOLDER_LIFE_ADMIN to setOf(
            "tax", "taxes", "insurance", "lease", "rent", "utility", "utilities", "bill", "bills",
            "dmv", "registration", "dentist", "doctor", "medical", "bank", "credit", "warranty",
            "repair", "appointment", "renewal", "budget", "admin", "household"
        ),
        FOLDER_LIBRARY to setOf(
            "recipe", "recipes", "ingredients", "tablespoon", "teaspoon", "simmer", "bake", "roast",
            "book", "article", "summary", "research", "reference", "notes", "study", "podcast",
            "quote", "guide", "tutorial", "cook", "cooking", "sauce", "curry"
        ),
        FOLDER_WORK to setOf(
            "work", "shift", "manager", "coworker", "client", "meeting", "standup", "quarterly",
            "review", "sop", "policy", "handoff", "schedule", "team", "office", "company", "job",
            "deadline", "sprint", "onboarding", "ticket"
        )
    )

    private val defaultCentroidCache = ConcurrentHashMap<String, List<Float>>()

    /**
     * Pure margin evaluator separating confident [RouteDecision.AutoRoute] from ambiguous [RouteDecision.Clarify].
     */
    fun decideFromScores(
        scores: Map<String, Float>,
        usedEmbeddings: Boolean,
        ambiguityMargin: Float = AMBIGUITY_MARGIN
    ): RouteDecision {
        val ranked = MarkConfig.NOTE_CAPTURE_FOLDERS
            .map { folder -> folder to (scores[folder] ?: 0f) }
            .sortedWith(compareByDescending<Pair<String, Float>> { it.second }.thenBy { it.first })

        val top = ranked.getOrElse(0) { FOLDER_PROJECTS to 0f }
        val runnerUp = ranked.getOrElse(1) { FOLDER_LIBRARY to 0f }
        val margin = (top.second - runnerUp.second).coerceAtLeast(0f)

        return if (margin < ambiguityMargin) {
            RouteDecision.Clarify(
                topFolder = top.first,
                runnerUpFolder = runnerUp.first,
                topScore = top.second,
                runnerUpScore = runnerUp.second,
                margin = margin,
                prompt = "This note looks close between ${friendlyFolderName(top.first)} and ${friendlyFolderName(runnerUp.first)}. Which folder should I file it in?",
                usedEmbeddings = usedEmbeddings
            )
        } else {
            RouteDecision.AutoRoute(
                topFolder = top.first,
                runnerUpFolder = runnerUp.first,
                topScore = top.second,
                runnerUpScore = runnerUp.second,
                margin = margin,
                usedEmbeddings = usedEmbeddings
            )
        }
    }

    /**
     * Routes a raw note using EmbeddingGemma cosine similarity against the 4 Star folder centroids,
     * falling back cleanly to keyword scoring if embeddings are unavailable.
     */
    suspend fun routeNote(
        title: String,
        body: String,
        embedder: (suspend (String, String) -> List<Float>)? = null
    ): RouteDecision {
        val combined = listOf(title.trim(), body.trim()).filter { it.isNotBlank() }.joinToString("\n")
        if (combined.isBlank()) {
            return decideFromScores(emptyMap(), usedEmbeddings = false)
        }

        val resolvedEmbedder: (suspend (String, String) -> List<Float>)? = embedder
            ?: if (LlmEngine.isNativeEmbeddingActive.value) {
                { text, t -> LlmEngine.generateEmbedding(text, t) }
            } else {
                null
            }
        val noteVec = resolvedEmbedder?.let { fn ->
            runCatching { fn(combined, title.ifBlank { "note_route" }) }.getOrDefault(emptyList())
        }.orEmpty()

        if (noteVec.isNotEmpty() && resolvedEmbedder != null) {
            val vectorScores = linkedMapOf<String, Float>()
            var allCentroidsReady = true
            for ((folder, centroidDesc) in folderCentroidDescriptions) {
                val centroidVec = if (embedder == null) {
                    defaultCentroidCache[folder]?.takeIf { it.size == noteVec.size }
                        ?: runCatching { resolvedEmbedder(centroidDesc, folder) }
                            .getOrDefault(emptyList())
                            .also { vec -> if (vec.isNotEmpty()) defaultCentroidCache[folder] = vec }
                } else {
                    runCatching { resolvedEmbedder(centroidDesc, folder) }.getOrDefault(emptyList())
                }
                if (centroidVec.isEmpty() || centroidVec.size != noteVec.size) {
                    allCentroidsReady = false
                    break
                }
                vectorScores[folder] = cosineSimilarity(noteVec, centroidVec)
            }
            if (allCentroidsReady && vectorScores.size == MarkConfig.NOTE_CAPTURE_FOLDERS.size) {
                return decideFromScores(vectorScores, usedEmbeddings = true)
            }
        }

        val keywordScores = scoreByKeywords(combined)
        return decideFromScores(keywordScores, usedEmbeddings = false)
    }

    /**
     * Pure cluster detector for `02_Ideas_Goals_Projects/`:
     * Checks cosine similarity of [newNoteTitle]/[newNoteBody] against [existingNotes].
     * When `>= 2` related notes exceed `0.78f` similarity, returns a [ProposalItem] suggesting
     * consolidating/linking them or promoting the cluster into a Desk Pillar for Odysseus.
     */
    suspend fun detectProjectClusterProposal(
        newNoteTitle: String,
        newNoteBody: String,
        existingNotes: List<ProjectNoteRecord>,
        embedder: (suspend (String, String) -> List<Float>)? = null,
        nowMs: Long = System.currentTimeMillis()
    ): ProposalItem? {
        if (existingNotes.size < PROJECT_CLUSTER_MIN_RELATED) return null
        val combinedNew = listOf(newNoteTitle.trim(), newNoteBody.trim())
            .filter { it.isNotBlank() }
            .joinToString("\n")
        if (combinedNew.isBlank()) return null

        val resolvedEmbedder: (suspend (String, String) -> List<Float>)? = embedder
            ?: if (LlmEngine.isNativeEmbeddingActive.value) {
                { text, t -> LlmEngine.generateEmbedding(text, t) }
            } else {
                null
            }
        val newVec = resolvedEmbedder?.let { fn ->
            runCatching { fn(combinedNew, newNoteTitle.ifBlank { "project_note" }) }.getOrDefault(emptyList())
        }.orEmpty()

        val matches = mutableListOf<Pair<ProjectNoteRecord, Float>>()
        for (existing in existingNotes) {
            if (existing.title.equals(newNoteTitle.trim(), ignoreCase = true)) continue
            val existingText = listOf(existing.title, existing.content)
                .filter { it.isNotBlank() }
                .joinToString("\n")
                .take(1600)
            if (existingText.isBlank()) continue

            val sim = if (newVec.isNotEmpty() && resolvedEmbedder != null) {
                val exVec = runCatching { resolvedEmbedder(existingText, existing.title) }
                    .getOrDefault(emptyList())
                if (exVec.size == newVec.size) cosineSimilarity(newVec, exVec) else tokenSimilarity(combinedNew, existingText)
            } else {
                tokenSimilarity(combinedNew, existingText)
            }
            if (sim >= PROJECT_CLUSTER_SIMILARITY_THRESHOLD) {
                matches.add(existing to sim)
            }
        }

        if (matches.size < PROJECT_CLUSTER_MIN_RELATED) return null

        val topMatches = matches.sortedByDescending { it.second }.take(4)
        val labelTitle = newNoteTitle.trim().ifBlank { topMatches.first().first.title }.take(48)
        val relatedTitles = topMatches.joinToString(", ") { it.first.title }
        val avgSimPct = ((topMatches.map { it.second }.average()) * 100.0).toInt().coerceIn(78, 100)
        val normalizedKey = labelTitle.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9]+"), "_")
            .trim('_')
            .take(36)

        return ProposalItem(
            type = "PROJECT_CLUSTER",
            title = "Project cluster: $labelTitle (+${matches.size} notes)",
            content = "Found ${matches.size} closely related notes in 02_Ideas_Goals_Projects (~$avgSimPct% match: $relatedTitles). Link/consolidate them or promote into a Desk Pillar for Odysseus?",
            actionLabel = "Promote to Desk Pillar",
            status = "PENDING",
            params = mapOf(
                "topic" to labelTitle,
                "related_files" to topMatches.joinToString(",") { it.first.fileName },
                "related_titles" to relatedTitles,
                "folder" to FOLDER_PROJECTS
            ),
            dedupeKey = "project_cluster_$normalizedKey",
            createdAt = nowMs
        )
    }

    /**
     * Scans `02_Ideas_Goals_Projects/` on disk and queues a consolidation/Desk Pillar proposal
     * into [repository] if `>= 2` related notes exceed `0.78f` similarity.
     */
    suspend fun detectAndQueueProjectCluster(
        newNoteTitle: String,
        newNoteBody: String,
        repository: VaultRepository,
        projectsDir: File = MarkConfig.FOLDER_PROJECTS,
        excludeFileName: String? = null
    ): ProposalItem? {
        val existingNotes = loadProjectNoteRecords(projectsDir, excludeFileName)
        val proposal = detectProjectClusterProposal(
            newNoteTitle = newNoteTitle,
            newNoteBody = newNoteBody,
            existingNotes = existingNotes
        ) ?: return null

        val existing = repository.proposals.value
        val alreadyQueued = existing.any {
            it.dedupeKey == proposal.dedupeKey && !it.status.equals("DISMISSED", ignoreCase = true)
        }
        if (!alreadyQueued) {
            val nextIdx = (existing.maxOfOrNull { it.index } ?: 0) + 1
            repository.saveProposals(existing + proposal.copy(index = nextIdx))
            repository.recordFileMutation(MarkConfig.PROPOSALS_JSON.name)
            ActivityLogStore.recordActivity(
                station = "LIBRARIAN",
                action = "project_cluster_detected",
                summary = proposal.title,
                affectedFiles = listOf(MarkConfig.PROPOSALS_JSON.name)
            )
        }
        return proposal
    }

    /**
     * Background sweep invoked by `LibrarianWorker`:
     * 1. Routes unfiled markdown notes in `00_Inbox/` via vector similarity (auto-filing high-confidence
     *    notes and queuing a clarifying [FollowupItem] when margin < `0.08f`).
     * 2. Scans recent notes in `02_Ideas_Goals_Projects/` for >= 0.78f project clusters.
     */
    suspend fun sweepInboxAndDetectClusters(
        repository: VaultRepository,
        inboxDir: File = MarkConfig.INBOX_DIR,
        projectsDir: File = MarkConfig.FOLDER_PROJECTS
    ): Int {
        var actionsTaken = 0
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        val inboxNotes = inboxDir.listFiles()
            ?.filter {
                it.isFile &&
                    it.extension.equals("md", ignoreCase = true) &&
                    !VaultFileStore.isIgnoredSyncFile(it) &&
                    !it.name.equals("Work_Schedule.md", ignoreCase = true)
            }
            ?.sortedByDescending { it.lastModified() }
            ?.take(5)
            .orEmpty()

        val pendingFollowups = mutableListOf<FollowupItem>()
        val digestEntries = mutableListOf<MarkNotificationHelper.LibrarianDigestEntry>()

        for (noteFile in inboxNotes) {
            if (LlmEngine.isForegroundRequested()) break
            val content = VaultFileStore.readTextSafe(noteFile).trim()
            if (content.length < 12) continue
            val humanTitle = humanizeNoteTitle(noteFile.name, content)
            when (val decision = routeNote(humanTitle, content)) {
                is RouteDecision.AutoRoute -> {
                    val destDir = VaultFileStore.resolveWithinRoot(MarkConfig.VAULT_ROOT, decision.topFolder)
                        ?: continue
                    destDir.mkdirs()
                    val destFile = VaultFileStore.resolveWithinRoot(destDir, noteFile.name) ?: continue
                    if (!destFile.exists()) {
                        val snapId = ActivityLogStore.captureSnapshot(listOf(noteFile, destFile))
                        if (VaultFileStore.atomicWriteText(destFile, content)) {
                            noteFile.delete()
                            repository.recordFileMutation("${decision.topFolder}/${destFile.name}")
                            ActivityLogStore.recordActivity(
                                station = "LIBRARIAN",
                                action = "auto_route_note",
                                summary = "Auto-routed '$humanTitle' to ${consumerFolderLabel(decision.topFolder)}",
                                affectedFiles = listOf("00_Inbox/${noteFile.name}", "${decision.topFolder}/${destFile.name}"),
                                undoSnapshotId = snapId
                            )
                            actionsTaken++
                            if (decision.topFolder == FOLDER_PROJECTS) {
                                detectAndQueueProjectCluster(humanTitle, content, repository, projectsDir, destFile.name)
                            }
                        }
                    }
                }
                is RouteDecision.Clarify -> {
                    val sourceKey = "librarian_clarify:${noteFile.name}"
                    val alreadyAsked = repository.followups.value.any { it.source == sourceKey }
                    if (!alreadyAsked) {
                        val topLabel = consumerFolderLabel(decision.topFolder)
                        val runnerLabel = consumerFolderLabel(decision.runnerUpFolder)
                        pendingFollowups.add(
                            FollowupItem(
                                question = "Where should I file \"$humanTitle\" — $topLabel or $runnerLabel?",
                                source = sourceKey,
                                relatedTask = humanTitle,
                                kind = "folder_clarification",
                                inputType = "TEXT_INPUT",
                                created = todayIso
                            )
                        )
                        digestEntries.add(
                            MarkNotificationHelper.LibrarianDigestEntry(
                                humanTitle = humanTitle,
                                topFolderLabel = topLabel,
                                runnerUpFolderLabel = runnerLabel
                            )
                        )
                        actionsTaken++
                    }
                }
            }
        }

        if (pendingFollowups.isNotEmpty()) {
            repository.addLibrarianFollowupBatch(
                items = pendingFollowups,
                digestEntries = digestEntries,
                notify = false
            )
        }

        // Also check the newest note in 02_Ideas_Goals_Projects for consolidation clusters
        if (!LlmEngine.isForegroundRequested()) {
            val newestProjectFile = projectsDir.listFiles()
                ?.filter { it.isFile && it.extension.equals("md", true) && !VaultFileStore.isIgnoredSyncFile(it) }
                ?.maxByOrNull { it.lastModified() }
            if (newestProjectFile != null) {
                val content = VaultFileStore.readTextSafe(newestProjectFile)
                val title = newestProjectFile.nameWithoutExtension.replace('_', ' ')
                if (detectAndQueueProjectCluster(title, content, repository, projectsDir, newestProjectFile.name) != null) {
                    actionsTaken++
                }
            }
        }

        return actionsTaken
    }

    fun loadProjectNoteRecords(
        projectsDir: File = MarkConfig.FOLDER_PROJECTS,
        excludeFileName: String? = null
    ): List<ProjectNoteRecord> {
        if (!projectsDir.exists()) return emptyList()
        return projectsDir.listFiles()
            ?.filter {
                it.isFile &&
                    it.extension.equals("md", ignoreCase = true) &&
                    !VaultFileStore.isIgnoredSyncFile(it) &&
                    (excludeFileName == null || !it.name.equals(excludeFileName, ignoreCase = true))
            }
            ?.sortedByDescending { it.lastModified() }
            ?.take(40)
            ?.map { file ->
                ProjectNoteRecord(
                    fileName = file.name,
                    title = file.nameWithoutExtension.replace('_', ' '),
                    content = VaultFileStore.readTextSafe(file).take(1200)
                )
            }
            .orEmpty()
    }

    fun friendlyFolderName(folder: String): String = when (folder) {
        FOLDER_PROJECTS -> "02_Ideas_Goals_Projects"
        FOLDER_LIFE_ADMIN -> "03_Life_Admin"
        FOLDER_LIBRARY -> "04_Library"
        FOLDER_WORK -> "05_Work"
        else -> folder
    }

    /**
     * Plain-English folder label for user-facing follow-ups and notifications
     * (never exposing numeric prefixes like `02_Ideas_Goals_P`).
     */
    fun consumerFolderLabel(folder: String): String = when (folder) {
        FOLDER_PROJECTS -> "Ideas & Projects"
        FOLDER_LIFE_ADMIN -> "Life Admin"
        FOLDER_LIBRARY -> "Library"
        FOLDER_WORK -> "Work"
        else -> folder
            .replaceFirst(Regex("""^\d+_"""), "")
            .replace('_', ' ')
            .trim()
            .ifBlank { "Notes" }
    }

    /**
     * Derives a clean human note title from markdown heading, filename (stripping timestamp prefixes
     * such as `20261020_132559_Capture.md`), or the first readable content line.
     */
    fun humanizeNoteTitle(fileNameOrTitle: String, markdownContent: String = ""): String {
        val bodyLines = markdownContent.lines().toMutableList()
        // Skip optional YAML frontmatter
        if (bodyLines.firstOrNull()?.trim() == "---") {
            val endIdx = bodyLines.drop(1).indexOfFirst { it.trim() == "---" }
            if (endIdx >= 0) {
                repeat(endIdx + 2) { if (bodyLines.isNotEmpty()) bodyLines.removeAt(0) }
            }
        }
        val heading = bodyLines
            .map { it.trim() }
            .firstOrNull { it.startsWith("# ") && it.length > 2 }
            ?.removePrefix("# ")
            ?.trim()
        if (!heading.isNullOrBlank()) {
            return truncateHumanTitle(heading)
        }

        val strippedName = fileNameOrTitle
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .removeSuffix(".md")
            .removeSuffix(".txt")
            .replaceFirst(Regex("""^\d{8}[_-]\d{4,6}[_-]?"""), "")
            .replaceFirst(Regex("""^\d{4}-\d{2}-\d{2}[_-]?"""), "")
            .replace('_', ' ')
            .replace(Regex("""\s+"""), " ")
            .trim()

        val isGeneric = strippedName.isBlank() ||
            strippedName.lowercase(Locale.US) in setOf("capture", "note", "quick note", "untitled", "inbox")
        if (!isGeneric) {
            return truncateHumanTitle(strippedName)
        }

        val firstLine = bodyLines
            .map { line ->
                line.trim()
                    .replaceFirst(Regex("""^[-*+]\s+(\[[ xX]]\s+)?"""), "")
                    .replaceFirst(Regex("""^#+\s*"""), "")
                    .replace(Regex("""[*_`]+"""), "")
                    .trim()
            }
            .firstOrNull { it.isNotBlank() && !it.startsWith("---") }
        if (!firstLine.isNullOrBlank()) {
            return truncateHumanTitle(firstLine)
        }
        return "Untitled note"
    }

    private fun truncateHumanTitle(raw: String, maxChars: Int = 52): String {
        val clean = raw.replace(Regex("""\s+"""), " ").trim()
        if (clean.length <= maxChars) return clean
        val cut = clean.take(maxChars)
        val lastSpace = cut.lastIndexOf(' ')
        return if (lastSpace >= maxChars / 2) "${cut.take(lastSpace).trimEnd()}…" else "${cut.trimEnd()}…"
    }

    internal fun scoreByKeywords(text: String): Map<String, Float> {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) {
            return MarkConfig.NOTE_CAPTURE_FOLDERS.associateWith { 0f }
        }
        val rawHits = folderKeywords.mapValues { (_, keywords) ->
            tokens.count { it in keywords }.toFloat()
        }
        val maxHits = rawHits.values.maxOrNull()?.coerceAtLeast(1f) ?: 1f
        return MarkConfig.NOTE_CAPTURE_FOLDERS.associateWith { folder ->
            val hits = rawHits[folder] ?: 0f
            if (hits <= 0f) 0f else (hits / maxHits) * 0.85f
        }
    }

    private fun tokenize(text: String): List<String> =
        text.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.length >= 3 }

    private fun tokenSimilarity(a: String, b: String): Float {
        val setA = tokenize(a).toSet()
        val setB = tokenize(b).toSet()
        if (setA.isEmpty() || setB.isEmpty()) return 0f
        val intersection = setA.intersect(setB).size.toFloat()
        val denom = sqrt((setA.size * setB.size).toFloat())
        return if (denom > 0f) intersection / denom else 0f
    }

    fun cosineSimilarity(a: List<Float>, b: List<Float>): Float {
        if (a.isEmpty() || a.size != b.size) return 0f
        var dot = 0f
        var normA = 0f
        var normB = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            normA += a[i] * a[i]
            normB += b[i] * b[i]
        }
        val denom = sqrt(normA) * sqrt(normB)
        return if (denom > 1e-8f) dot / denom else 0f
    }
}
