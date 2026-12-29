package com.example.mark2.data

import com.example.mark2.core.MarkConfig
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.io.File
import java.util.Locale
import java.util.UUID

/**
 * Actionable step under a Pillar in The Desk workspace.
 */
@Serializable
data class PillarGoalStep(
    val id: String,
    val text: String,
    val completed: Boolean = false
)

/**
 * Research note or external reference pinned to a Pillar.
 */
@Serializable
data class PillarResearchPin(
    val id: String,
    val title: String,
    val snippet: String,
    @SerialName("vault_path_or_url") val vaultPathOrUrl: String,
    @SerialName("pinned_at_epoch_ms") val pinnedAtEpochMs: Long = System.currentTimeMillis()
)

/**
 * Strategic life/work Pillar persisted in `10_System/state/desk_pillars.json`
 * inside a [VersionedStateEnvelope] (`schema_version = 1`).
 */
@Serializable
data class DeskPillar(
    val id: String,
    val title: String,
    val subtitle: String,
    @SerialName("accent_key") val accentKey: String,
    @SerialName("goal_steps") val goalSteps: List<PillarGoalStep> = emptyList(),
    @SerialName("research_pins") val researchPins: List<PillarResearchPin> = emptyList(),
    @SerialName("updated_at_epoch_ms") val updatedAtEpochMs: Long = System.currentTimeMillis()
)

@Serializable
data class DeskPillarsData(
    val pillars: List<DeskPillar> = emptyList()
)

/**
 * Inline checkable sub-step nested inside a [ProjectMilestone] chapter.
 */
@Serializable
data class MilestoneSubStep(
    val id: String = "sub_${UUID.randomUUID().toString().take(8)}",
    val text: String,
    val completed: Boolean = false
)

/**
 * Checkable milestone/chapter inside an expandable Desk Project workspace.
 * [weightValue] stores a continuous decimal effort weight (`0.0f..10.0f`) when set;
 * [weightConfirmed] distinguishes user-adjusted weights from default estimates;
 * [subSteps] stores optional inline checkable sub-steps (backwards-compatible with flat milestones).
 */
@Serializable
data class ProjectMilestone(
    val id: String = "ms_${UUID.randomUUID().toString().take(8)}",
    val text: String,
    val completed: Boolean = false,
    @SerialName("weight_value") val weightValue: Float? = null,
    @SerialName("weight_confirmed") val weightConfirmed: Boolean = false,
    @SerialName("sub_steps") val subSteps: List<MilestoneSubStep> = emptyList()
) {
    fun resolvedWeightValue(fallback: Float = EffortWeightCodec.DEFAULT_LIGHT_WEIGHT): Float =
        EffortWeightCodec.clamp(weightValue ?: fallback)

    fun completedSubStepsCount(): Int = subSteps.count { it.completed }
}

/**
 * Target deadline attached to a Desk Project — either pinned to an existing milestone
 * ([milestoneId] non-blank) or standing alone as a project/custom deadline.
 */
@Serializable
data class ProjectDeadline(
    val id: String = "dl_${UUID.randomUUID().toString().take(8)}",
    val label: String,
    @SerialName("date_iso") val dateIso: String,
    val completed: Boolean = false,
    @SerialName("milestone_id") val milestoneId: String = "",
    @SerialName("milestone_title") val milestoneTitle: String = ""
) {
    val isLinkedToMilestone: Boolean
        get() = milestoneId.isNotBlank()
}

/**
 * 3 clean bubble tabs inside the redesigned Project Detail view.
 */
enum class ProjectDetailTab(val label: String) {
    STEPS("Steps"),
    BILLBOARD("Billboard"),
    ASK_MARK("Ask Mark")
}

/**
 * Guided 4-slide voice-first New Project creator flow.
 */
enum class ProjectCreatorSlide(
    val index: Int,
    val question: String,
    val helperSubtitle: String
) {
    ABOUT(
        index = 0,
        question = "What's this project about?",
        helperSubtitle = "Anything taking more than a day — a goal, ambition, or life admin like car repairs."
    ),
    STEPS(
        index = 1,
        question = "What are the key steps to finish this?",
        helperSubtitle = "Say or type a few milestones — you can tweak them anytime."
    ),
    WHY(
        index = 2,
        question = "Why are you doing this?",
        helperSubtitle = "Pick a purpose or tell Mark so it links cleanly to a Pillar."
    ),
    PIN_AND_DEADLINES(
        index = 3,
        question = "Pin anything you already have, or set any deadlines?",
        helperSubtitle = "Attach existing vault notes or mark key dates before saving."
    );

    companion object {
        fun fromIndex(index: Int): ProjectCreatorSlide =
            entries.firstOrNull { it.index == index } ?: ABOUT
    }
}

enum class ProjectPurposePreset(
    val label: String,
    val defaultPillarTitle: String,
    val defaultPillarSubtitle: String,
    val accentKey: String,
    val keywords: List<String>
) {
    MAKE_MONEY(
        label = "Make money",
        defaultPillarTitle = "Income & Growth",
        defaultPillarSubtitle = "Build revenue and financial momentum",
        accentKey = "emerald",
        keywords = listOf("money", "income", "sell", "client", "revenue", "business", "profit", "freelance", "pay", "salary")
    ),
    LEARN_SKILL(
        label = "Learn a skill",
        defaultPillarTitle = "Learning & Craft",
        defaultPillarSubtitle = "Master new skills step by step",
        accentKey = "cyan",
        keywords = listOf("learn", "skill", "study", "course", "practice", "cert", "language", "code", "craft", "guitar", "read")
    ),
    FUN(
        label = "Fun",
        defaultPillarTitle = "Fun & Creative",
        defaultPillarSubtitle = "Make time for curiosity and joy",
        accentKey = "violet",
        keywords = listOf("fun", "hobby", "game", "art", "music", "trip", "vacation", "creative", "play", "enjoy")
    ),
    SIDE_WORK(
        label = "Side work",
        defaultPillarTitle = "Side Work",
        defaultPillarSubtitle = "Ship independent side projects",
        accentKey = "orange",
        keywords = listOf("side", "app", "build", "launch", "ship", "startup", "portfolio", "work", "project", "blog")
    ),
    LIFE_ADMIN(
        label = "Life admin",
        defaultPillarTitle = "Life Admin",
        defaultPillarSubtitle = "Keep home, errands, and logistics smooth",
        accentKey = "amber",
        keywords = listOf("admin", "car", "repair", "tax", "taxes", "doctor", "dentist", "move", "clean", "house", "home", "fix", "renew", "insurance", "errand")
    )
}

/**
 * Pure, testable state for the 4-slide voice-first `+ New Project` slideshow.
 */
data class ProjectCreatorSlideshowState(
    val currentSlide: ProjectCreatorSlide = ProjectCreatorSlide.ABOUT,
    val rawAboutInput: String = "",
    val title: String = "",
    val summary: String = "",
    val milestones: List<ProjectMilestone> = emptyList(),
    val selectedPurpose: ProjectPurposePreset? = null,
    val selectedPillarId: String = "",
    val selectedPillarTitle: String = "",
    val pinnedNotePaths: List<String> = emptyList(),
    val deadlines: List<ProjectDeadline> = emptyList(),
    val isMuted: Boolean = false,
    val isProcessingAi: Boolean = false,
    val usedOfflineFallback: Boolean = false
) {
    val canAdvance: Boolean
        get() = when (currentSlide) {
            ProjectCreatorSlide.ABOUT -> title.isNotBlank() || rawAboutInput.isNotBlank()
            ProjectCreatorSlide.STEPS -> true
            ProjectCreatorSlide.WHY -> true
            ProjectCreatorSlide.PIN_AND_DEADLINES -> title.isNotBlank() || rawAboutInput.isNotBlank()
        }

    fun nextSlide(): ProjectCreatorSlideshowState {
        val nextIdx = (currentSlide.index + 1).coerceAtMost(ProjectCreatorSlide.entries.lastIndex)
        return copy(currentSlide = ProjectCreatorSlide.fromIndex(nextIdx))
    }

    fun previousSlide(): ProjectCreatorSlideshowState {
        val prevIdx = (currentSlide.index - 1).coerceAtLeast(0)
        return copy(currentSlide = ProjectCreatorSlide.fromIndex(prevIdx))
    }
}

/**
 * Pure deterministic engine for the 4-slide New Project slideshow (used both as instant offline
 * fallback when the on-device LLM isn't ready and as post-processor for AI JSON replies).
 */
object ProjectCreatorSlideshowEngine {
    const val AUDIO_SAFETY_CAP_SECONDS = 25
    const val SILENCE_AUTO_STOP_MS = 2_000L

    fun clampRecordingCapSeconds(requestedSeconds: Int): Int =
        requestedSeconds.coerceIn(1, AUDIO_SAFETY_CAP_SECONDS)

    fun condenseAboutDeterministic(rawInput: String): Pair<String, String> {
        val cleaned = rawInput.trim().replace(Regex("""\s+"""), " ")
        if (cleaned.isEmpty()) return "" to ""

        val strippedLead = cleaned
            .replace(Regex("""^(i want to|i need to|i'm trying to|im trying to|this project is about|it's about|its about|project to|trying to|want to|need to)\s+""", RegexOption.IGNORE_CASE), "")
            .trim()
            .ifBlank { cleaned }

        val firstClause = strippedLead
            .split(Regex("""[.!?\n;]|,\s+(?:because|so|and then|which)\b"""), limit = 2)
            .firstOrNull()
            ?.trim()
            .orEmpty()
            .ifBlank { strippedLead }

        val titleWords = firstClause.split(" ").filter { it.isNotBlank() }.take(7)
        val rawTitle = titleWords.joinToString(" ").trimEnd(',', ':', '-', '.')
        val cleanTitle = rawTitle
            .take(56)
            .trim()
            .replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString() }
            .ifBlank { "Untitled Project" }

        val cleanSummary = cleaned
            .replaceFirstChar { ch -> if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString() }
            .take(220)
        return cleanTitle to cleanSummary
    }

    fun parseCondensedAboutFromAi(aiResponse: String?, fallbackRawInput: String): Pair<Pair<String, String>, Boolean> {
        val raw = aiResponse?.trim().orEmpty()
        if (raw.isNotEmpty() && !raw.startsWith("Model offline", ignoreCase = true) && !raw.startsWith("Inference error", ignoreCase = true)) {
            val titleMatch = Regex(""""title"\s*:\s*"([^"]{2,90})"""").find(raw)
            val summaryMatch = Regex(""""summary"\s*:\s*"([^"]{2,260})"""").find(raw)
            val parsedTitle = titleMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val parsedSummary = summaryMatch?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (parsedTitle.isNotBlank()) {
                val finalSummary = parsedSummary.ifBlank { fallbackRawInput.trim().take(220) }
                return (parsedTitle to finalSummary) to false
            }
            // Fallback plain-text "Title: ... / Summary: ..." lines
            val lineTitle = Regex("""(?im)^title\s*:\s*(.+)$""").find(raw)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            val lineSummary = Regex("""(?im)^summary\s*:\s*(.+)$""").find(raw)?.groupValues?.getOrNull(1)?.trim().orEmpty()
            if (lineTitle.isNotBlank()) {
                return (lineTitle.take(64) to lineSummary.ifBlank { fallbackRawInput.trim().take(220) }) to false
            }
        }
        return condenseAboutDeterministic(fallbackRawInput) to true
    }

    fun parseMilestonesDeterministic(rawInput: String): List<ProjectMilestone> {
        val cleaned = rawInput.trim()
        if (cleaned.isEmpty()) return emptyList()

        val splitChunks = cleaned
            .replace(Regex("""(?i)\b(first|second|third|fourth|finally|lastly)\s*,?\s*"""), "\n")
            .replace(Regex("""(?i)\b(and then|then|next|after that)\b"""), "\n")
            .split(Regex("""[\n;•]+|,\s+(?=[A-Za-z0-9])"""))
            .map { chunk ->
                chunk.trim()
                    .replace(Regex("""^[-*]\s*(\[[ xX]]\s*)?"""), "")
                    .replace(Regex("""^\d+[.)]\s*"""), "")
                    .trim()
                    .trimEnd('.')
            }
            .filter { it.length >= 2 }
            .distinctBy { it.lowercase(Locale.US) }
            .take(12)

        return splitChunks.map { step ->
            val formatted = step.replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
            }
            ProjectMilestone(
                text = formatted,
                completed = false,
                weightValue = EffortWeightCodec.DEFAULT_LIGHT_WEIGHT
            )
        }
    }

    fun inferPurposePreset(rawInput: String): ProjectPurposePreset? {
        val lower = rawInput.trim().lowercase(Locale.US)
        if (lower.isEmpty()) return null
        return ProjectPurposePreset.entries.firstOrNull { preset ->
            lower.contains(preset.label.lowercase(Locale.US)) ||
                preset.keywords.any { kw -> lower.contains(kw) }
        }
    }

    fun matchOrSuggestPillar(
        purpose: ProjectPurposePreset?,
        rawInput: String,
        existingPillars: List<DeskPillar>
    ): Pair<DeskPillar?, ProjectPurposePreset?> {
        val lower = rawInput.trim().lowercase(Locale.US)
        if (lower.isNotBlank()) {
            val directMatch = existingPillars.firstOrNull { pil ->
                lower.contains(pil.title.lowercase(Locale.US))
            }
            if (directMatch != null) return directMatch to (purpose ?: inferPurposePreset(rawInput))
        }
        val resolvedPurpose = purpose ?: inferPurposePreset(rawInput)
        if (resolvedPurpose != null) {
            val matchedPillar = existingPillars.firstOrNull { pil ->
                val haystack = "${pil.title} ${pil.subtitle}".lowercase(Locale.US)
                haystack.contains(resolvedPurpose.label.lowercase(Locale.US)) ||
                    haystack.contains(resolvedPurpose.defaultPillarTitle.lowercase(Locale.US)) ||
                    resolvedPurpose.keywords.any { kw -> haystack.contains(kw) }
            }
            return matchedPillar to resolvedPurpose
        }
        return null to null
    }

    fun buildProjectFromDraft(
        state: ProjectCreatorSlideshowState,
        resolvedPillarId: String
    ): OdysseusProject {
        val (fallbackTitle, fallbackSummary) = condenseAboutDeterministic(state.rawAboutInput)
        val finalTitle = state.title.trim().ifBlank { fallbackTitle }.ifBlank { "Untitled Project" }
        val finalSummary = state.summary.trim().ifBlank { fallbackSummary }
        val avgWeight = if (state.milestones.isNotEmpty()) {
            EffortWeightCodec.roundToTenth(
                state.milestones.map { it.resolvedWeightValue(EffortWeightCodec.DEFAULT_MEDIUM_WEIGHT) }.average().toFloat()
            )
        } else {
            EffortWeightCodec.DEFAULT_MEDIUM_WEIGHT
        }
        return OdysseusProject(
            id = "proj_${UUID.randomUUID().toString().take(8)}",
            title = finalTitle,
            status = "ACTIVE",
            nextMilestone = state.milestones.firstOrNull { !it.completed }?.text.orEmpty(),
            notes = finalSummary,
            summary = finalSummary,
            pillarId = resolvedPillarId,
            folderSlug = DeskMetadataCodec.sanitizeProjectFolderSlug(finalTitle),
            milestones = state.milestones,
            deadlines = state.deadlines,
            effortWeight = EffortWeightCodec.bucketLabel(avgWeight),
            effortWeightValue = avgWeight
        )
    }
}

/**
 * Stable reference to a note pinned to a Desk Project.
 * Linked by [noteId] (stored in the note's YAML frontmatter as `mark_note_id`)
 * so renaming or moving a note inside the vault never breaks the link.
 */
@Serializable
data class ProjectPinnedNoteRef(
    @SerialName("note_id") val noteId: String,
    @SerialName("fallback_rel_path") val fallbackRelPath: String = "",
    @SerialName("cached_title") val cachedTitle: String = "",
    @SerialName("pinned_at_epoch_ms") val pinnedAtEpochMs: Long = System.currentTimeMillis()
)

/**
 * Opt-in metric tracker scoped to a Desk Project. Can track a custom counter/target
 * or mirror a live Coach metric via [coachMetricKey].
 */
@Serializable
data class ProjectTrackerMetric(
    val id: String = "trk_${UUID.randomUUID().toString().take(8)}",
    val label: String,
    val currentValue: Double = 0.0,
    val targetValue: Double = 100.0,
    val unit: String = "",
    @SerialName("coach_metric_key") val coachMetricKey: String = "",
    @SerialName("show_on_desk") val showOnDesk: Boolean = false
)

data class NoteFrontmatterMeta(
    val noteId: String? = null,
    val projectIds: List<String> = emptyList(),
    val projectTitles: List<String> = emptyList(),
    val pillarIds: List<String> = emptyList(),
    val pillarTitles: List<String> = emptyList(),
    val topic: String = "",
    val tags: List<String> = emptyList(),
    val markType: String = ""
)

data class ResolvedProjectNote(
    val noteId: String,
    val file: File,
    val title: String,
    val relativePath: String,
    val lastModifiedMs: Long
)

data class BriefTagMetadata(
    val file: File,
    val relativePath: String,
    val title: String,
    val topic: String,
    val projectIds: List<String>,
    val projectTitles: List<String>,
    val pillarIds: List<String>,
    val pillarTitles: List<String>,
    val tags: List<String>,
    val lastModifiedMs: Long
)

data class FilteredDeskBriefs(
    val matching: List<BriefTagMetadata>,
    val other: List<BriefTagMetadata>
)

/**
 * Pure, crash-safe codec for YAML frontmatter, stable note IDs, pinned-note resolution,
 * Odysseus brief tagging/filtering, and scoped Ask Mark context formatting.
 */
object DeskMetadataCodec {

    private val HIDDEN_SCAN_FOLDERS = setOf(
        "10_system",
        "01_system",
        "sessions",
        "models",
        "99_archive",
        ".artifacts",
        "chat_attachments",
        "chat-attachments",
        "chat attachments",
        "mark-ui",
        "mark_ui",
        "mark ui",
        "shared_exports",
        "model_fingerprints",
        "models_runtime_cache",
        "legacy_cleanup",
        "undo",
        "synapse",
        ".obsidian",
        ".trash"
    )

    private val FRONTMATTER_KEY_REGEX = Regex("""^([A-Za-z0-9_-]+)\s*:\s*(.*)$""")
    private val LEGACY_PROJECT_META_REGEX = Regex("""\|\s*Project:\s*([^|*\n]+)""", RegexOption.IGNORE_CASE)
    private val LEGACY_TAGS_META_REGEX = Regex("""\|\s*Tags:\s*([^|*\n]+)""", RegexOption.IGNORE_CASE)

    fun sanitizeProjectFolderSlug(title: String): String {
        val cleaned = title.trim()
            .replace(Regex("""[^A-Za-z0-9 _-]+"""), "")
            .trim()
            .replace(Regex("""[\s-]+"""), "_")
            .replace(Regex("""_+"""), "_")
            .trim('_')
            .take(48)
        return cleaned.ifBlank { "Project" }
    }

    private fun extractFrontmatterRange(lines: List<String>): IntRange? {
        if (lines.isEmpty()) return null
        if (lines[0].trim() != "---") return null
        for (i in 1 until lines.size) {
            if (lines[i].trim() == "---") {
                return 0..i
            }
        }
        return null
    }

    private fun unquoteYamlScalar(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.length >= 2) {
            val first = trimmed.first()
            val last = trimmed.last()
            if ((first == '"' && last == '"') || (first == '\'' && last == '\'')) {
                return trimmed.substring(1, trimmed.length - 1).trim()
            }
        }
        return trimmed
    }

    private fun parseYamlListValue(inlineValue: String): List<String> {
        val trimmed = inlineValue.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("[") && trimmed.endsWith("]")) {
            val inner = trimmed.substring(1, trimmed.length - 1)
            return inner.split(",")
                .map { unquoteYamlScalar(it) }
                .filter { it.isNotBlank() }
        }
        return listOf(unquoteYamlScalar(trimmed)).filter { it.isNotBlank() }
    }

    private fun formatYamlList(values: List<String>): String {
        val clean = values.map { it.trim().replace(",", " ").replace("\n", " ") }
            .filter { it.isNotBlank() }
            .distinct()
        return "[${clean.joinToString(", ")}]"
    }

    fun parseFrontmatter(rawContent: String): NoteFrontmatterMeta {
        val lines = rawContent.lines()
        val range = extractFrontmatterRange(lines)
        val scalars = mutableMapOf<String, String>()
        val lists = mutableMapOf<String, MutableList<String>>()

        if (range != null) {
            var currentListKey: String? = null
            for (i in 1 until range.last) {
                val line = lines[i]
                val trimmed = line.trim()
                if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
                if (trimmed.startsWith("- ") && currentListKey != null) {
                    val item = unquoteYamlScalar(trimmed.removePrefix("- "))
                    if (item.isNotBlank()) {
                        lists.getOrPut(currentListKey) { mutableListOf() }.add(item)
                    }
                    continue
                }
                val match = FRONTMATTER_KEY_REGEX.find(trimmed)
                if (match != null) {
                    val key = match.groupValues[1].trim().lowercase(Locale.US)
                    val value = match.groupValues[2].trim()
                    if (value.isEmpty()) {
                        currentListKey = key
                        lists.getOrPut(key) { mutableListOf() }
                    } else if (value.startsWith("[") && value.endsWith("]")) {
                        currentListKey = null
                        lists.getOrPut(key) { mutableListOf() }.addAll(parseYamlListValue(value))
                    } else {
                        currentListKey = null
                        scalars[key] = unquoteYamlScalar(value)
                    }
                } else {
                    currentListKey = null
                }
            }
        }

        val bodyStart = if (range != null) range.last + 1 else 0
        val bodySample = lines.drop(bodyStart).take(8).joinToString("\n")

        val noteId = scalars["mark_note_id"]?.takeIf { it.isNotBlank() }
        val projectIds = (lists["project_ids"].orEmpty() +
            scalars["project_id"]?.let { listOf(it) }.orEmpty() +
            scalars["project_ids"]?.let { parseYamlListValue(it) }.orEmpty())
            .filter { it.isNotBlank() }
            .distinct()

        val legacyProjectTitles = LEGACY_PROJECT_META_REGEX.findAll(bodySample)
            .map { it.groupValues[1].trim() }
            .filter { it.isNotBlank() }
            .toList()
        val projectTitles = (lists["project_titles"].orEmpty() +
            scalars["project_title"]?.let { listOf(it) }.orEmpty() +
            scalars["project_titles"]?.let { parseYamlListValue(it) }.orEmpty() +
            legacyProjectTitles)
            .filter { it.isNotBlank() }
            .distinct()

        val pillarIds = (lists["pillar_ids"].orEmpty() +
            scalars["pillar_id"]?.let { listOf(it) }.orEmpty() +
            scalars["pillar_ids"]?.let { parseYamlListValue(it) }.orEmpty())
            .filter { it.isNotBlank() }
            .distinct()

        val pillarTitles = (lists["pillar_titles"].orEmpty() +
            scalars["pillar_title"]?.let { listOf(it) }.orEmpty() +
            scalars["pillar_titles"]?.let { parseYamlListValue(it) }.orEmpty())
            .filter { it.isNotBlank() }
            .distinct()

        val legacyTags = LEGACY_TAGS_META_REGEX.findAll(bodySample)
            .flatMap { it.groupValues[1].split(Regex("""[\s,]+""")) }
            .map { it.trim().removePrefix("#") }
            .filter { it.isNotBlank() }
            .toList()
        val tags = (lists["tags"].orEmpty() +
            scalars["tags"]?.let { parseYamlListValue(it) }.orEmpty() +
            legacyTags)
            .map { it.trim().removePrefix("#") }
            .filter { it.isNotBlank() }
            .distinct()

        return NoteFrontmatterMeta(
            noteId = noteId,
            projectIds = projectIds,
            projectTitles = projectTitles,
            pillarIds = pillarIds,
            pillarTitles = pillarTitles,
            topic = scalars["topic"].orEmpty(),
            tags = tags,
            markType = scalars["mark_type"].orEmpty()
        )
    }

    fun stripFrontmatter(rawContent: String): String {
        val lines = rawContent.lines()
        val range = extractFrontmatterRange(lines) ?: return rawContent
        return lines.drop(range.last + 1).joinToString("\n").trimStart('\r', '\n')
    }

    fun upsertFrontmatter(rawContent: String, updates: Map<String, String>): String {
        if (updates.isEmpty()) return rawContent
        val normalizedUpdates = LinkedHashMap<String, String>()
        updates.forEach { (k, v) ->
            val key = k.trim().lowercase(Locale.US)
            if (key.isNotBlank()) normalizedUpdates[key] = v.trim()
        }
        if (normalizedUpdates.isEmpty()) return rawContent

        val lines = rawContent.lines()
        val range = extractFrontmatterRange(lines)
        val preservedEntries = LinkedHashMap<String, MutableList<String>>()

        if (range != null) {
            var currentKey: String? = null
            for (i in 1 until range.last) {
                val line = lines[i]
                val trimmed = line.trim()
                if (trimmed.isEmpty()) continue
                if (trimmed.startsWith("- ") && currentKey != null) {
                    preservedEntries.getOrPut(currentKey) { mutableListOf() }.add(line)
                    continue
                }
                val match = FRONTMATTER_KEY_REGEX.find(trimmed)
                if (match != null) {
                    val key = match.groupValues[1].trim().lowercase(Locale.US)
                    currentKey = key
                    preservedEntries[key] = mutableListOf(line)
                } else {
                    currentKey = null
                    preservedEntries.getOrPut("__raw_${i}") { mutableListOf() }.add(line)
                }
            }
        }

        val orderedKeys = LinkedHashSet<String>()
        orderedKeys.addAll(preservedEntries.keys)
        orderedKeys.addAll(normalizedUpdates.keys)

        val frontmatterLines = mutableListOf<String>()
        frontmatterLines.add("---")
        for (key in orderedKeys) {
            if (normalizedUpdates.containsKey(key)) {
                val newVal = normalizedUpdates[key].orEmpty()
                if (newVal.isNotBlank()) {
                    frontmatterLines.add("$key: $newVal")
                }
            } else {
                preservedEntries[key]?.let { frontmatterLines.addAll(it) }
            }
        }
        frontmatterLines.add("---")

        val body = if (range != null) {
            lines.drop(range.last + 1).joinToString("\n")
        } else {
            rawContent
        }
        return if (body.isEmpty()) {
            frontmatterLines.joinToString("\n") + "\n"
        } else {
            frontmatterLines.joinToString("\n") + "\n" + body
        }
    }

    fun ensureStableNoteId(file: File): String {
        val raw = if (file.exists()) VaultFileStore.readTextSafe(file) else ""
        val existing = parseFrontmatter(raw).noteId
        if (!existing.isNullOrBlank()) return existing
        val newId = "note_${UUID.randomUUID().toString().take(8)}"
        val updated = upsertFrontmatter(raw, mapOf("mark_note_id" to newId))
        VaultFileStore.atomicWriteText(file, updated, allowShrinkToEmpty = true)
        return newId
    }

    fun tagNoteWithProject(file: File, projectId: String): String {
        val raw = if (file.exists()) VaultFileStore.readTextSafe(file) else ""
        val meta = parseFrontmatter(raw)
        val noteId = meta.noteId?.takeIf { it.isNotBlank() }
            ?: "note_${UUID.randomUUID().toString().take(8)}"
        val mergedProjectIds = (meta.projectIds + projectId.trim())
            .filter { it.isNotBlank() }
            .distinct()
        val updated = upsertFrontmatter(
            raw,
            mapOf(
                "mark_note_id" to noteId,
                "project_ids" to formatYamlList(mergedProjectIds)
            )
        )
        VaultFileStore.atomicWriteText(file, updated, allowShrinkToEmpty = true)
        return noteId
    }

    fun untagNoteFromProject(file: File, projectId: String) {
        if (!file.exists()) return
        val raw = VaultFileStore.readTextSafe(file)
        val meta = parseFrontmatter(raw)
        if (meta.projectIds.none { it == projectId }) return
        val remaining = meta.projectIds.filterNot { it == projectId }
        val updated = upsertFrontmatter(
            raw,
            mapOf(
                "project_ids" to if (remaining.isEmpty()) "" else formatYamlList(remaining)
            )
        )
        VaultFileStore.atomicWriteText(file, updated, allowShrinkToEmpty = true)
    }

    fun tagBriefFile(
        file: File,
        projectId: String? = null,
        projectTitle: String? = null,
        pillarId: String? = null,
        pillarTitle: String? = null,
        topic: String? = null
    ) {
        if (!file.exists()) return
        val raw = VaultFileStore.readTextSafe(file)
        val meta = parseFrontmatter(raw)
        val updates = LinkedHashMap<String, String>()
        if (!projectId.isNullOrBlank()) {
            updates["project_ids"] = formatYamlList(meta.projectIds + projectId)
        }
        if (!projectTitle.isNullOrBlank()) {
            updates["project_titles"] = formatYamlList(meta.projectTitles + projectTitle)
        }
        if (!pillarId.isNullOrBlank()) {
            updates["pillar_ids"] = formatYamlList(meta.pillarIds + pillarId)
        }
        if (!pillarTitle.isNullOrBlank()) {
            updates["pillar_titles"] = formatYamlList(meta.pillarTitles + pillarTitle)
        }
        if (!topic.isNullOrBlank()) {
            updates["topic"] = topic.trim()
        }
        if (updates.isNotEmpty()) {
            val updated = upsertFrontmatter(raw, updates)
            VaultFileStore.atomicWriteText(file, updated, allowShrinkToEmpty = true)
        }
    }

    fun parseBriefMetadata(vaultRoot: File, file: File): BriefTagMetadata {
        val raw = if (file.exists()) VaultFileStore.readTextSafe(file) else ""
        val meta = parseFrontmatter(raw)
        val relPath = runCatching {
            file.canonicalFile.toRelativeString(vaultRoot.canonicalFile).replace('\\', '/')
        }.getOrElse { "04_Library/${file.name}" }
        val fallbackTitle = file.nameWithoutExtension
            .removePrefix("Odysseus_")
            .removePrefix("odysseus_")
            .replace('_', ' ')
            .trim()
            .ifBlank { file.nameWithoutExtension }
        val headingTitle = stripFrontmatter(raw).lineSequence()
            .map { it.trim() }
            .firstOrNull { it.startsWith("# ") }
            ?.removePrefix("# ")
            ?.removePrefix("Odysseus Brief:")
            ?.trim()
            .orEmpty()
        val displayTitle = headingTitle.ifBlank { meta.topic.ifBlank { fallbackTitle } }
        return BriefTagMetadata(
            file = file,
            relativePath = relPath,
            title = displayTitle,
            topic = meta.topic.ifBlank { displayTitle },
            projectIds = meta.projectIds,
            projectTitles = meta.projectTitles,
            pillarIds = meta.pillarIds,
            pillarTitles = meta.pillarTitles,
            tags = meta.tags,
            lastModifiedMs = file.lastModified()
        )
    }

    fun filterBriefsForFocus(
        briefs: List<BriefTagMetadata>,
        selectedPillar: DeskPillar?,
        selectedProject: OdysseusProject?,
        allProjects: List<OdysseusProject>
    ): FilteredDeskBriefs {
        if (selectedProject != null) {
            val matches = mutableListOf<BriefTagMetadata>()
            val others = mutableListOf<BriefTagMetadata>()
            briefs.forEach { brief ->
                if (briefMatchesProject(brief, selectedProject)) {
                    matches.add(brief)
                } else {
                    others.add(brief)
                }
            }
            return FilteredDeskBriefs(matching = matches, other = others)
        }
        if (selectedPillar != null) {
            val pillarProjects = allProjects.filter { it.pillarId == selectedPillar.id }
            val pillarNorm = selectedPillar.title.trim().lowercase(Locale.US)
            val pillarSlug = sanitizeProjectFolderSlug(selectedPillar.title).lowercase(Locale.US)
            val matches = mutableListOf<BriefTagMetadata>()
            val others = mutableListOf<BriefTagMetadata>()
            briefs.forEach { brief ->
                val directPillarMatch = selectedPillar.id in brief.pillarIds ||
                    brief.pillarTitles.any { it.equals(selectedPillar.title, ignoreCase = true) }
                val projectMatch = pillarProjects.any { proj -> briefMatchesProject(brief, proj) }
                val topicOrTagMatch = pillarNorm.length >= 3 && (
                    brief.tags.any {
                        val t = it.lowercase(Locale.US)
                        t == pillarNorm || t == pillarSlug
                    } || brief.topic.lowercase(Locale.US).contains(pillarNorm)
                )
                if (directPillarMatch || projectMatch || topicOrTagMatch) {
                    matches.add(brief)
                } else {
                    others.add(brief)
                }
            }
            return FilteredDeskBriefs(matching = matches, other = others)
        }
        return FilteredDeskBriefs(matching = briefs, other = emptyList())
    }

    private fun briefMatchesProject(brief: BriefTagMetadata, project: OdysseusProject): Boolean {
        if (project.id in brief.projectIds) return true
        if (project.linkedBriefPaths.any { it.replace('\\', '/').equals(brief.relativePath, ignoreCase = true) }) {
            return true
        }
        if (brief.projectTitles.any { it.equals(project.title, ignoreCase = true) }) return true
        return false
    }

    fun resolvePinnedNotesForProject(
        vaultRoot: File,
        project: OdysseusProject
    ): List<ResolvedProjectNote> {
        if (!vaultRoot.exists() || !vaultRoot.isDirectory) return emptyList()
        val pinnedIds = project.pinnedNotes.map { it.noteId }.filter { it.isNotBlank() }.toSet()
        val fallbackPaths = project.pinnedNotes
            .map { it.fallbackRelPath.replace('\\', '/').lowercase(Locale.US) }
            .filter { it.isNotBlank() }
            .toSet()
        val projectsRoot = VaultFileStore.resolveWithinRoot(vaultRoot, MarkConfig.FOLDER_PROJECTS.name)
        val projectFolder = if (project.folderSlug.isNotBlank() && projectsRoot != null) {
            val safeSlug = sanitizeProjectFolderSlug(project.folderSlug)
            VaultFileStore.resolveWithinRoot(projectsRoot, safeSlug)
        } else {
            null
        }
        val projectFolderCanonical = projectFolder?.let { runCatching { it.canonicalFile.toPath() }.getOrNull() }
        val vaultCanonical = runCatching { vaultRoot.canonicalFile }.getOrElse { vaultRoot }

        val resolvedByCanonical = LinkedHashMap<String, ResolvedProjectNote>()
        val matchedIds = mutableSetOf<String>()

        // Pass 1: Walk visible human markdown files in the vault.
        val candidateFiles = mutableListOf<File>()
        vaultRoot.walkTopDown()
            .onEnter { dir ->
                val name = dir.name.lowercase(Locale.US)
                !dir.name.startsWith(".") && name !in HIDDEN_SCAN_FOLDERS
            }
            .filter { file ->
                file.isFile &&
                    file.extension.equals("md", ignoreCase = true) &&
                    !file.name.startsWith(".") &&
                    !file.name.equals("_Project_Overview.md", ignoreCase = true) &&
                    !VaultFileStore.isIgnoredSyncFile(file)
            }
            .forEach { candidateFiles.add(it) }

        val fallbackMatches = mutableListOf<Triple<File, String, NoteFrontmatterMeta>>()

        for (file in candidateFiles) {
            val raw = VaultFileStore.readTextSafe(file)
            val meta = parseFrontmatter(raw)
            val relPath = runCatching {
                file.canonicalFile.toRelativeString(vaultCanonical).replace('\\', '/')
            }.getOrElse { file.name }
            val inProjectFolder = projectFolderCanonical != null &&
                runCatching { file.canonicalFile.toPath().startsWith(projectFolderCanonical) }.getOrDefault(false)
            val matchesNoteId = meta.noteId != null && meta.noteId in pinnedIds
            val matchesProjectTag = project.id in meta.projectIds

            if (matchesNoteId || matchesProjectTag || inProjectFolder) {
                val canonicalKey = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
                val noteId = meta.noteId ?: "path_${relPath.lowercase(Locale.US)}"
                if (meta.noteId != null) matchedIds.add(meta.noteId)
                resolvedByCanonical[canonicalKey] = ResolvedProjectNote(
                    noteId = noteId,
                    file = file,
                    title = formatReadableNoteTitle(file),
                    relativePath = relPath,
                    lastModifiedMs = file.lastModified()
                )
            } else if (relPath.lowercase(Locale.US) in fallbackPaths) {
                fallbackMatches.add(Triple(file, relPath, meta))
            }
        }

        // Pass 2: Fallback path matches only if not already resolved by stable ID.
        for ((file, relPath, meta) in fallbackMatches) {
            val canonicalKey = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            if (resolvedByCanonical.containsKey(canonicalKey)) continue
            val fallbackRef = project.pinnedNotes.firstOrNull {
                it.fallbackRelPath.replace('\\', '/').equals(relPath, ignoreCase = true)
            }
            if (fallbackRef != null && fallbackRef.noteId in matchedIds) continue
            resolvedByCanonical[canonicalKey] = ResolvedProjectNote(
                noteId = meta.noteId ?: fallbackRef?.noteId ?: "path_${relPath.lowercase(Locale.US)}",
                file = file,
                title = formatReadableNoteTitle(file),
                relativePath = relPath,
                lastModifiedMs = file.lastModified()
            )
        }

        return resolvedByCanonical.values.sortedByDescending { it.lastModifiedMs }
    }

    private fun formatReadableNoteTitle(file: File): String =
        file.nameWithoutExtension
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("""\s{2,}"""), " ")
            .trim()
            .ifBlank { file.nameWithoutExtension }

    fun buildProjectAskMarkContext(
        project: OdysseusProject,
        pillar: DeskPillar?,
        pinnedNotes: List<ResolvedProjectNote>,
        relatedBriefs: List<BriefTagMetadata> = emptyList(),
        maxChars: Int = 2600
    ): String = buildString {
        appendLine("Project: ${project.title} (${project.status})")
        if (pillar != null) {
            append("Pillar: ${pillar.title}")
            if (pillar.subtitle.isNotBlank()) append(" — North Star: ${pillar.subtitle}")
            appendLine()
        }
        val summaryText = project.summary.ifBlank { project.notes }.trim()
        if (summaryText.isNotBlank()) {
            appendLine("Summary: ${summaryText.take(280)}")
        }
        if (project.deadlines.isNotEmpty()) {
            appendLine("Deadlines:")
            project.deadlines.take(8).forEach { dl ->
                val mark = if (dl.completed) "x" else " "
                val linkTag = if (dl.isLinkedToMilestone && dl.milestoneTitle.isNotBlank()) " · Milestone: ${dl.milestoneTitle}" else ""
                appendLine("- [$mark] ${dl.label} (Due ${dl.dateIso}$linkTag)")
            }
        }
        if (project.milestones.isNotEmpty()) {
            appendLine("Steps:")
            project.milestones.take(10).forEach { ms ->
                val wTag = ms.weightValue?.let {
                    val estSuffix = if (ms.weightConfirmed) "" else " est."
                    " [${EffortWeightCodec.formatWeightWithTime(it)}$estSuffix]"
                }.orEmpty()
                appendLine("- [${if (ms.completed) "x" else " "}] ${ms.text}$wTag")
                ms.subSteps.take(6).forEach { sub ->
                    appendLine("  - [${if (sub.completed) "x" else " "}] ${sub.text}")
                }
            }
        } else if (project.nextMilestone.isNotBlank()) {
            appendLine("Next Step: ${project.nextMilestone}")
        }
        if (pinnedNotes.isNotEmpty()) {
            appendLine("Billboard Notes:")
            pinnedNotes.take(5).forEach { note ->
                val body = stripFrontmatter(VaultFileStore.readTextSafe(note.file))
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("*Created:") }
                    .take(2)
                    .joinToString(" ")
                    .take(180)
                if (body.isNotBlank()) {
                    appendLine("- ${note.title}: $body")
                } else {
                    appendLine("- ${note.title}")
                }
            }
        }
        if (relatedBriefs.isNotEmpty()) {
            appendLine("Odysseus Research Briefs:")
            relatedBriefs.take(4).forEach { brief ->
                val topicSuffix = brief.topic.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()
                appendLine("- ${brief.title}$topicSuffix")
            }
        }
    }.trim().take(maxChars)
}
