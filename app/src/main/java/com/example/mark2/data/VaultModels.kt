package com.example.mark2.data

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@OptIn(ExperimentalSerializationApi::class)
@Serializable
data class TaskItem(
    @kotlinx.serialization.json.JsonNames("title", "task")
    val title: String = "",
    val kind: String = "task",
    val source: String = "",
    val priority: String = "medium",
    val weight: String = "auto",
    @SerialName("assigned_day") val assignedDay: String = "",
    val day: String = "",
    @SerialName("scheduled_date") val scheduledDate: String = "",
    @SerialName("scheduled_time") val scheduledTime: String = "",
    val created: String = "",
    val completed: Boolean = false,
    @SerialName("completed_at") val completedAt: Long = 0L,
    @SerialName("is_benched") val isBenched: Boolean = false,
    @SerialName("rollover_count") val rolloverCount: Int = 0,
    @SerialName("linked_artifact_id") val linkedArtifactId: String? = null,
    val slotStatus: String = "CONFIRMED", // "PROPOSED" | "CONFIRMED"
    val proposedAt: Long = 0L,
    val proposedSlotReason: String = "",
    val leadTimeDays: Int = 0
)

/**
 * Continuous effort weight codec (`0.0..10.0`) with backwards-compatible mapping
 * from legacy `"light"` / `"medium"` / `"heavy"` labels (`2.0`, `4.0`, `6.0`).
 */
object EffortWeightCodec {
    const val MIN_WEIGHT = 0.0f
    const val MAX_WEIGHT = 10.0f
    const val DEFAULT_LIGHT_WEIGHT = 2.0f
    const val DEFAULT_MEDIUM_WEIGHT = 4.0f
    const val DEFAULT_HEAVY_WEIGHT = 6.0f

    fun clamp(value: Float): Float =
        if (value.isFinite()) value.coerceIn(MIN_WEIGHT, MAX_WEIGHT) else DEFAULT_LIGHT_WEIGHT

    fun roundToTenth(value: Float): Float =
        (kotlin.math.round(clamp(value) * 10f) / 10f).coerceIn(MIN_WEIGHT, MAX_WEIGHT)

    fun parseWeight(
        rawWeight: String?,
        explicitValue: Float? = null,
        defaultValue: Float = DEFAULT_LIGHT_WEIGHT
    ): Float {
        if (explicitValue != null && explicitValue.isFinite()) {
            return clamp(explicitValue)
        }
        val clean = rawWeight?.trim()?.lowercase(java.util.Locale.US).orEmpty()
        clean.toFloatOrNull()?.takeIf { it.isFinite() }?.let { return clamp(it) }
        return when (clean) {
            "heavy", "high" -> DEFAULT_HEAVY_WEIGHT
            "medium", "med" -> DEFAULT_MEDIUM_WEIGHT
            "light", "low" -> DEFAULT_LIGHT_WEIGHT
            else -> clamp(defaultValue)
        }
    }

    fun bucketLabel(value: Float): String {
        val v = clamp(value)
        return when {
            v <= 3.3f -> "light"
            v < 5.8f -> "medium"
            else -> "heavy"
        }
    }

    fun formatWeight(value: Float): String =
        String.format(java.util.Locale.US, "%.1f", roundToTenth(value))

    /**
     * Plain-English duration estimate anchored at `< 10 min` (0.0) · `~45 min` (5.0) · `2+ hrs` (10.0).
     */
    fun estimateTimeLabel(value: Float): String {
        val v = roundToTenth(value)
        return when {
            v <= 1.0f -> "<10m"
            v < 2.5f -> "~15m"
            v < 3.8f -> "~30m"
            v < 5.6f -> "~45m"
            v < 6.8f -> "~1h"
            v < 8.5f -> "~1.5h"
            v < 9.4f -> "~2h"
            else -> "2h+"
        }
    }

    fun formatWeightWithTime(value: Float): String =
        "${formatWeight(value)} · ${estimateTimeLabel(value)}"

    fun formatCompactNumber(value: Double): String {
        val safe = if (value.isFinite()) value.coerceAtLeast(0.0) else 0.0
        val rounded = kotlin.math.round(safe)
        return if (kotlin.math.abs(safe - rounded) < 0.05) {
            rounded.toInt().toString()
        } else {
            String.format(java.util.Locale.US, "%.1f", safe)
        }
    }
}

enum class ChoreRecurrencePreset(val label: String) {
    WEEKLY("Weekly"),
    BIWEEKLY("Bi-weekly"),
    MONTHLY("Monthly"),
    EVERY_X_DAYS("Every X days")
}

@Serializable
data class ChoreItem(
    val title: String = "",
    val frequency: String = "every_1_weeks",
    @SerialName("interval_count") val intervalCount: Int = 1,
    @SerialName("interval_unit") val intervalUnit: String = "Weeks",
    @SerialName("anchor_day") val anchorDay: String = "None",
    @SerialName("assigned_day") val assignedDay: String = "Tue",
    @SerialName("last_completed") val lastCompleted: String = "",
    @SerialName("next_due") val nextDue: String = "",
    val location: String = "IN_HOUSE", // "IN_HOUSE" | "OUT_OF_HOUSE"
    val weight: String = "light", // legacy "light" | "medium" | "heavy" or decimal string
    @SerialName("weight_value") val weightValue: Float? = null,
    @SerialName("weight_confirmed") val weightConfirmed: Boolean = false
) {
    fun isOutOfHouse(): Boolean {
        val loc = location.trim().uppercase(java.util.Locale.US)
        return loc == "OUT_OF_HOUSE" || loc == "ERRAND" || loc == "OUT"
    }

    fun resolvedWeightValue(): Float =
        EffortWeightCodec.parseWeight(
            rawWeight = weight,
            explicitValue = weightValue,
            defaultValue = EffortWeightCodec.DEFAULT_LIGHT_WEIGHT
        )

    fun normalizedWeight(): String = EffortWeightCodec.bucketLabel(resolvedWeightValue())

    fun withWeightValue(value: Float, confirmed: Boolean = true): ChoreItem {
        val safe = EffortWeightCodec.roundToTenth(value)
        return copy(
            weight = EffortWeightCodec.bucketLabel(safe),
            weightValue = safe,
            weightConfirmed = confirmed
        )
    }

    fun recurrencePreset(): ChoreRecurrencePreset {
        val unit = intervalUnit.trim().lowercase(java.util.Locale.US)
        val freq = frequency.trim().lowercase(java.util.Locale.US)
        return when {
            unit.startsWith("month") || freq.contains("month") -> ChoreRecurrencePreset.MONTHLY
            unit.contains("bi") || freq.contains("biweek") || freq.contains("every_2_week") ||
                (unit.startsWith("week") && intervalCount == 2) -> ChoreRecurrencePreset.BIWEEKLY
            unit.startsWith("day") || unit == "today" || unit == "daily" || freq.contains("day") ->
                ChoreRecurrencePreset.EVERY_X_DAYS
            else -> ChoreRecurrencePreset.WEEKLY
        }
    }

    fun recurrenceLabel(): String = when (recurrencePreset()) {
        ChoreRecurrencePreset.WEEKLY -> if (intervalCount <= 1) "Weekly" else "Every $intervalCount wks"
        ChoreRecurrencePreset.BIWEEKLY -> "Bi-weekly"
        ChoreRecurrencePreset.MONTHLY -> if (intervalCount <= 1) "Monthly" else "Every $intervalCount mos"
        ChoreRecurrencePreset.EVERY_X_DAYS -> if (intervalCount <= 1) "Daily" else "Every $intervalCount days"
    }

    fun withRecurrence(preset: ChoreRecurrencePreset, customDays: Int = 3): ChoreItem = when (preset) {
        ChoreRecurrencePreset.WEEKLY -> copy(
            frequency = "every_1_weeks",
            intervalCount = 1,
            intervalUnit = "Weeks"
        )
        ChoreRecurrencePreset.BIWEEKLY -> copy(
            frequency = "every_2_weeks",
            intervalCount = 2,
            intervalUnit = "Weeks"
        )
        ChoreRecurrencePreset.MONTHLY -> copy(
            frequency = "every_1_months",
            intervalCount = 1,
            intervalUnit = "Months"
        )
        ChoreRecurrencePreset.EVERY_X_DAYS -> {
            val safeDays = customDays.coerceIn(1, 365)
            copy(
                frequency = "every_${safeDays}_days",
                intervalCount = safeDays,
                intervalUnit = "Days"
            )
        }
    }

    companion object {
        fun formatIntervalPhrase(intervalCount: Int, intervalUnit: String): String {
            val count = intervalCount.coerceAtLeast(1)
            val raw = intervalUnit.trim().lowercase(java.util.Locale.US)
            val singular = when {
                raw.startsWith("day") || raw == "daily" -> "day"
                raw.startsWith("week") -> "week"
                raw.startsWith("month") -> "month"
                raw.endsWith("s") && raw.length > 1 -> raw.dropLast(1)
                raw.isNotBlank() -> raw
                else -> "week"
            }
            return "$count ${if (count == 1) singular else "${singular}s"}"
        }
    }
}

fun normalizeHabitName(raw: String): String {
    val collapsed = raw.trim().replace(Regex("\\s+"), " ")
    if (collapsed.isEmpty()) return ""
    val locale = java.util.Locale.getDefault()
    return collapsed.split(" ").joinToString(" ") { word ->
        word.split("-").joinToString("-") { segment ->
            segment.lowercase(locale).replaceFirstChar { ch ->
                if (ch.isLowerCase()) ch.titlecase(locale) else ch.toString()
            }
        }
    }
}

@Serializable
data class HabitItem(
    val name: String = "",
    val target: Int = 7,
    @SerialName("days_logged")
    val daysLogged: List<String> = emptyList(),
    @SerialName("iso_week")
    val isoWeek: String = "",
    @SerialName("last_week_count")
    val lastWeekCount: Int = 0,
    @SerialName("reminder_time")
    val reminderTime: String = ""
) {
    fun normalizedDisplayName(): String = normalizeHabitName(name)
}

@Serializable
data class FollowupItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val question: String = "",
    val source: String = "",
    @SerialName("related_task") val relatedTask: String = "",
    val kind: String = "weight_clarification",
    @SerialName("input_type") val inputType: String = "TEXT_INPUT",
    val created: String = "",
    @SerialName("last_notified_at") val lastNotifiedAt: Long = 0L
)

@Serializable
data class ProposalItem(
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val index: Int = 0,
    val type: String = "PREFERENCE_RULE", // CRON_JOB, REBALANCE_DAY, CALENDAR_EVENT, PREFERENCE_RULE, ODYSSEUS_RESEARCH, MEAL_PLAN_NUDGE
    val title: String = "",
    val content: String = "",
    val actionLabel: String = "Approve",
    val status: String = "PENDING",       // PENDING, APPROVED, DISMISSED
    val params: Map<String, String> = emptyMap(),
    @SerialName("dedupe_key") val dedupeKey: String = "",
    @SerialName("created_at") val createdAt: Long = System.currentTimeMillis(),
    @SerialName("cooldown_until") val cooldownUntil: Long = 0L
)

@Serializable
data class CalendarEventItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String = "",
    val date: String = "",
    @SerialName("start_time") val startTime: String = "10:00 AM",
    @SerialName("end_time") val endTime: String = "",
    @SerialName("all_day") val allDay: Boolean = false,
    val location: String = "",
    val notes: String = "",
    val created: String = "",
    @SerialName("android_event_id") val androidEventId: Long? = null,
    @SerialName("calendar_id") val calendarId: Long? = null,
    @SerialName("calendar_name") val calendarName: String = ""
)

@Serializable
data class SparkItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val title: String = "",
    val insight: String = "",
    @SerialName("source_notes") val sourceNotes: List<String> = emptyList(),
    val created: String = ""
)

@Serializable
data class GroceryPrefItem(
    val keyword: String = "",
    @SerialName("preferred_item") val preferredItem: String = "",
    val category: String = "Pantry",
    @SerialName("preferred_store") val preferredStore: String = ""
)

@Serializable
data class StationVoiceProfile(
    @SerialName("voice_override") val voiceOverride: String = "",
    @SerialName("speed_offset") val speedOffset: Float = 0.0f,
    @SerialName("pitch_offset") val pitchOffset: Float = 0.0f
)

@Serializable
data class MarkPreferences(
    @SerialName("power_mode") val powerMode: String = "QUALITY",
    @SerialName("embed_model") val embedModel: String = "EmbeddingGemma-2-740m.litertlm",
    @SerialName("voice_output_enabled") val voiceOutputEnabled: Boolean = false,
    @SerialName("tts_voice_id") val ttsVoiceId: String = "am_michael",
    @SerialName("tts_speed") val ttsSpeed: Float = 1.0f,
    @SerialName("tts_pitch") val ttsPitch: Float = 1.0f,
    @SerialName("tts_model_name") val ttsModelName: String = "kokoro_int8_gpu_fp16.litertlm",
    @SerialName("tts_delegate") val ttsDelegate: String = "GPU",
    @SerialName("tts_vary_agent_tones") val ttsVaryAgentTones: Boolean = true,
    @SerialName("tts_stream_sentences") val ttsStreamSentences: Boolean = true,
    @SerialName("station_voice_profiles") val stationVoiceProfiles: Map<String, StationVoiceProfile> = emptyMap(),
    @SerialName("learned_task_weights") val learnedTaskWeights: Map<String, String> = emptyMap(),
    @SerialName("grocery_preferences") val groceryPreferences: List<GroceryPrefItem> = emptyList(),
    @SerialName("calendar_sync_enabled") val calendarSyncEnabled: Boolean = true,
    @SerialName("calendar_write_id") val calendarWriteId: Long = -1L,
    @SerialName("calendar_read_ids") val calendarReadIds: List<Long> = emptyList(),
    @SerialName("calendar_work_shift_id") val calendarWorkShiftId: Long = -1L,
    @SerialName("calendar_work_shift_keyword") val calendarWorkShiftKeyword: String = "",
    @SerialName("last_iso_week_rollover") val lastIsoWeekRollover: String = "",
    @SerialName("theme_mode") val themeMode: String = "SYSTEM",
    @SerialName("offline_hard_gate") val offlineHardGate: Boolean = false,
    @SerialName("allow_web_lookup") val allowWebLookup: Boolean = false,
    @SerialName("enable_kitchen_pack") val enableKitchenPack: Boolean = false,
    @SerialName("enable_health_pack") val enableHealthPack: Boolean = false,
    @SerialName("enable_desk_pack") val enableDeskPack: Boolean = false,
    @SerialName("show_today_briefings") val showTodayBriefings: Boolean = true,
    @SerialName("use_work_schedule_file") val useWorkScheduleFile: Boolean = true,
    @SerialName("spoken_in_app_captions") val spokenInAppCaptions: Boolean = true,
    @SerialName("horizon_tier_overrides") val horizonTierOverrides: Map<String, String> = emptyMap()
)

/**
 * Controlled GenUI cards injected deterministically by Kotlin so Gemma 4
 * never has to retype verbatim recipes, schedules, or tool diffs.
 */
@Serializable
sealed interface InjectedCard {
    @Serializable
    @SerialName("recipe_step")
    data class RecipeStep(
        val recipeTitle: String,
        val stepNumber: Int,
        val totalSteps: Int,
        val verbatimText: String,
        val detectedTimerMinutes: Int? = null
    ) : InjectedCard

    @Serializable
    @SerialName("daily_brief")
    data class DailyBrief(
        val dateLabel: String,
        val shiftText: String,
        val isOverride: Boolean = false,
        val tasks: List<String> = emptyList(),
        val chores: List<String> = emptyList()
    ) : InjectedCard

    @Serializable
    @SerialName("action_receipt")
    data class ActionReceipt(
        val summary: String,
        val diffLines: List<String> = emptyList(),
        val undoSnapshotId: String = ""
    ) : InjectedCard
    @Serializable
    @SerialName("proposal")
    data class Proposal(
        val proposalId: String,
        @SerialName("proposal_type") val type: String,
        val title: String,
        val rationale: String,
        val actionLabel: String = "Approve",
        val previewLines: List<String> = emptyList()
    ) : InjectedCard

}

@Serializable
data class SessionTurn(
    val role: String, // "user" or "mark"
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val toolTraceSummary: String = "",
    val mutatedFiles: List<String> = emptyList(),
    val injectedCards: List<InjectedCard> = emptyList()
)

@Serializable
data class ChatSession(
    val id: String,
    val title: String = "New Chat",
    val lastMessagePreview: String = "",
    val updatedAt: Long = System.currentTimeMillis(),
    val isPinned: Boolean = false,
    val unreadCount: Int = 0,
    val kind: String = "chat",
    val referenceContext: String? = null,
    val turns: List<SessionTurn> = emptyList()
)

data class MarkdownListItem(
    val text: String,
    val checked: Boolean
)

@Serializable
data class InventoryZoneItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val zone: String,
    val checked: Boolean = false
)

@Serializable
data class StoreGroupedGroceryItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val name: String,
    val store: String,
    val checked: Boolean = false
)

@Serializable
data class PrepArtifact(
    val id: String = java.util.UUID.randomUUID().toString(),
    val taskTitle: String = "",
    val summary: String = "",
    val steps: List<String> = emptyList(),
    val links: List<String> = emptyList(),
    val jsonSchema: String = "{}",
    val created: Long = System.currentTimeMillis(),
    val artifactType: String = "PREP", // "PREP" | "WEB_APP"
    val htmlContent: String = "",
    val filePath: String = ""
)

@Serializable
data class ActiveMemoryItem(
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val station: String = "MAIN",
    val fact: String = "",
    @SerialName("created_at") val createdAt: Long = System.currentTimeMillis(),
    @SerialName("expires_at") val expiresAt: Long = 0L,
    val source: String = "user",
    val importance: Int = 1, // 1..3
    val mentionCount: Int = 1,
    val promoted: Boolean = false
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean =
        expiresAt in 1L..nowMs
}

@Serializable
data class EntityDate(
    val label: String = "",
    val mmDd: String = "",
    val leadTimeDays: Int = 14
)

@Serializable
data class EntityFact(
    val text: String = "",
    val recordedDate: String = "",
    val supersededAt: String? = null
)

@Serializable
data class EntityUpdate(
    val text: String = "",
    val date: String = "",
    val source: String = "chat"
)

@Serializable
data class EntityCardItem(
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val name: String = "",
    val kind: String = "person",
    val aliases: List<String> = emptyList(),
    val summary: String = "",
    val stations: List<String> = listOf("ALL"),
    @SerialName("updated_at") val updatedAt: Long = System.currentTimeMillis(),
    val relationship: String = "",
    val importance: Int = 1,
    val keyDates: List<EntityDate> = emptyList(),
    val facts: List<EntityFact> = emptyList(),
    val recentUpdates: List<EntityUpdate> = emptyList()
)

@Serializable
data class MemoryConflictItem(
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val targetFile: String = "",
    val existingText: String = "",
    val proposedText: String = "",
    val similarity: Float = 0f,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class TodayBoardManifest(
    val dateIso: String = "",
    val headline: String = "",
    val widgets: List<String> = emptyList(),
    val rationale: String = "",
    @SerialName("generated_at") val generatedAt: Long = System.currentTimeMillis(),
    val source: String = "deterministic"
)

@Serializable
data class GreetingPlaybook(
    val phrasesByPhase: Map<String, List<String>> = emptyMap(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
data class HorizonRadarItem(
    val id: String = "",
    val title: String = "",
    val dateIso: String = "",
    val daysOut: Int = 0,
    val tier: String = TIER_NORMAL, // "HIGH_LEAD" | "PREP_HEAVY" | "ROUTINE"
    val leadThresholds: List<Int> = listOf(1),
    val activeThresholdDays: Int? = null,
    val sourceType: String = "CALENDAR", // "CALENDAR" | "TASK"
    val note: String = ""
) {
    companion object {
        const val TIER_NORMAL = "ROUTINE"
        const val TIER_NEEDS_PREP = "PREP_HEAVY"
        const val TIER_EARLY_HEADS_UP = "HIGH_LEAD"

        val ALL_TIERS: List<String> = listOf(TIER_NORMAL, TIER_NEEDS_PREP, TIER_EARLY_HEADS_UP)

        fun normalizeTier(raw: String): String {
            val clean = raw.trim().uppercase(java.util.Locale.US)
            return when {
                clean == TIER_EARLY_HEADS_UP || clean.contains("EARLY") || clean.contains("HIGH") -> TIER_EARLY_HEADS_UP
                clean == TIER_NEEDS_PREP || clean.contains("PREP") -> TIER_NEEDS_PREP
                else -> TIER_NORMAL
            }
        }

        fun plainEnglishTierLabel(tier: String): String = when (normalizeTier(tier)) {
            TIER_EARLY_HEADS_UP -> "Early Heads-Up"
            TIER_NEEDS_PREP -> "Needs Prep"
            else -> "Normal"
        }

        fun thresholdsForTier(tier: String): List<Int> = when (normalizeTier(tier)) {
            TIER_EARLY_HEADS_UP -> listOf(14, 7, 3, 1)
            TIER_NEEDS_PREP -> listOf(7, 2, 1)
            else -> listOf(1)
        }

        fun tierDescription(tier: String): String = when (normalizeTier(tier)) {
            TIER_EARLY_HEADS_UP -> "14, 7, 3 & 1 day before"
            TIER_NEEDS_PREP -> "7, 2 & 1 day before"
            else -> "1 day before"
        }
    }
}

@Serializable
data class AlertLedger(
    val firedKeys: Map<String, Long> = emptyMap(),
    @SerialName("last_morning_brief_date_iso") val lastMorningBriefDateIso: String = "",
    @SerialName("last_squeeze_prompt_week") val lastSqueezePromptWeek: String = ""
)

@Serializable
data class HealthWorkoutSummary(
    val dateIso: String = "",
    val type: String = "",
    val title: String = "",
    val durationMinutes: Int = 0,
    val distanceMiles: Double = 0.0
)

@Serializable
data class HealthSnapshot(
    val sevenDayRunCount: Int = 0,
    val sevenDayWorkoutCount: Int = 0,
    val totalDistanceMiles: Double = 0.0,
    val totalSteps7d: Long = 0L,
    val recentSessions: List<HealthWorkoutSummary> = emptyList(),
    val avgSleepHours: Double = 0.0,
    val lastNightSleepHours: Double = 0.0,
    val heightInches: Double = 0.0,
    val weightLbs: Double = 0.0,
    val activeCalories7d: Int = 0,
    val permissionsGranted: Boolean = false,
    val lastSyncedAt: Long = 0L
)

@Serializable
data class CoachResearchSuggestion(
    val id: String = java.util.UUID.randomUUID().toString().take(8),
    val triggerReason: String = "",
    val topic: String = "",
    val summary: String = "",
    val briefFilePath: String = "",
    val status: String = "PENDING", // "PENDING" | "READY" | "SAVED" | "DISMISSED"
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class StationSitrep(
    val id: String,
    val station: String,
    val forDate: String,
    val kind: String, // "NEW_DELTA" | "PERSISTENT_TRACKER"
    val headline: String,
    val summary: String,
    val sourceRef: String = "",
    val targetDate: String = "",
    val priority: Int = 2,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class PersistentTrackerItem(
    val id: String,
    val title: String,
    val category: String = "milestone",
    val targetDate: String,
    val importance: Int = 2,
    val source: String = "manual",
    val notes: String = "",
    val dismissed: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class OdysseusPillar(
    val id: String,
    val name: String,
    val description: String = "",
    val sourceHints: List<String> = emptyList(),
    val paused: Boolean = false
)

@Serializable
data class OdysseusProject(
    val id: String,
    val title: String,
    val status: String = "ACTIVE",
    val nextMilestone: String = "",
    val notes: String = "",
    val linkedBriefPaths: List<String> = emptyList(),
    val linkedArtifactIds: List<String> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis(),
    @SerialName("pillar_id") val pillarId: String = "",
    @SerialName("folder_slug") val folderSlug: String = "",
    val summary: String = "",
    val milestones: List<ProjectMilestone> = emptyList(),
    @SerialName("pinned_notes") val pinnedNotes: List<ProjectPinnedNoteRef> = emptyList(),
    val trackers: List<ProjectTrackerMetric> = emptyList(),
    @SerialName("effort_weight") val effortWeight: String = "medium",
    @SerialName("effort_weight_value") val effortWeightValue: Float? = null,
    val deadlines: List<ProjectDeadline> = emptyList()
) {
    fun progressFraction(): Float {
        if (milestones.isEmpty()) {
            return if (status.equals("DONE", ignoreCase = true)) 1f else 0f
        }
        val done = milestones.count { it.completed }
        return (done.toFloat() / milestones.size.toFloat()).coerceIn(0f, 1f)
    }

    fun resolvedNextStep(): String =
        milestones.firstOrNull { !it.completed }?.text?.trim().orEmpty()
            .ifBlank { nextMilestone.trim() }

    fun resolvedEffortWeightValue(): Float =
        EffortWeightCodec.parseWeight(
            rawWeight = effortWeight,
            explicitValue = effortWeightValue,
            defaultValue = EffortWeightCodec.DEFAULT_MEDIUM_WEIGHT
        )

    fun resolvedNextStepWeightValue(): Float {
        val nextOpen = milestones.firstOrNull { !it.completed }
        val stepWeight = nextOpen?.weightValue
        if (stepWeight != null && stepWeight.isFinite()) {
            return EffortWeightCodec.clamp(stepWeight)
        }
        return resolvedEffortWeightValue()
    }

    fun isNextStepWeightConfirmed(): Boolean {
        val nextOpen = milestones.firstOrNull { !it.completed }
        return nextOpen?.weightConfirmed == true
    }

    fun isOnFinalMilestone(): Boolean =
        !status.equals("DONE", ignoreCase = true) &&
            milestones.size >= 2 &&
            milestones.count { !it.completed } == 1
}

@Serializable
data class OdysseusProfile(
    val pillars: List<OdysseusPillar> = emptyList(),
    val projects: List<OdysseusProject> = emptyList(),
    val onboarded: Boolean = false
)

@Serializable
data class EditorialQueueItem(
    val id: String,
    val topic: String,
    val angle: String = "",
    val projectId: String = "",
    val sourceHints: List<String> = emptyList(),
    val status: String = "QUEUED",
    val createdAt: Long = System.currentTimeMillis()
)

@Serializable
data class BriefSpec(
    val topic: String,
    val angle: String = "",
    val pillarId: String = "",
    val projectTitle: String = "",
    val sourceHints: List<String> = emptyList(),
    val queueItemId: String = "",
    val projectId: String = "",
    val pillarTitle: String = ""
)

@Serializable
data class ReporterNote(
    val url: String,
    val title: String,
    val domain: String,
    val keyClaims: String,
    val concreteApplication: String
)

@Serializable
data class BriefCheckpoint(
    val spec: BriefSpec,
    val candidateUrls: List<Pair<String, String>> = emptyList(),
    val completedNotes: List<ReporterNote> = emptyList(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Serializable
data class CoachTelemetrySnapshot(
    val manualHeightInches: Double = 0.0,
    val manualWeightLbs: Double = 0.0,
    val activityTier: String = "Moderate",
    val sevenDayRunMiles: Double = 0.0,
    val sevenDayRunCount: Int = 0,
    val avgRunPaceMinPerMile: String = "",
    val avgSleepHours7d: Double = 0.0,
    val lastNightSleepHours: Double = 0.0,
    val steps7d: Long = 0L,
    val activeCalories7d: Int = 0,
    val habitCompletionPct7d: Int = 0,
    val plannedMealsToday: List<String> = emptyList(),
    val workShiftsInWindow: Int = 0,
    val patternAlert: String? = null,
    val patternTopicSuggestion: String = "",
    val lastHealthSyncAt: Long = 0L,
    val updatedAt: Long = 0L
)

/**
 * Daily self-care & wellness check-in record stored in `10_System/state/wellness_checkins.json`
 * wrapped in a [VersionedStateEnvelope] (`schema_version = 1`), keyed by ISO date (`YYYY-MM-DD`).
 */
@Serializable
data class DailyWellnessCheckIn(
    val breakfast: Boolean = false,
    val lunch: Boolean = false,
    val dinner: Boolean = false,
    @SerialName("mindfulness_done") val mindfulnessDone: Boolean = false,
    @SerialName("mindfulness_minutes") val mindfulnessMinutes: Int = 0,
    @SerialName("hydration_count") val hydrationCount: Int = 0,
    @SerialName("creatine_done") val creatineDone: Boolean = false,
    @SerialName("stretch_done") val stretchDone: Boolean = false,
    @SerialName("energy_note") val energyNote: String? = null
)

@Serializable
data class WellnessCheckInsData(
    val records: Map<String, DailyWellnessCheckIn> = emptyMap()
)

/**
 * Per-workspace UI view preferences stored in `10_System/state/workspace_ui_state.json`
 * wrapped in a [VersionedStateEnvelope] (`schema_version = 1`).
 */
@Serializable
data class WorkspaceUiStateData(
    @SerialName("page_list_view") val pageListView: Map<String, Boolean> = emptyMap(),
    @SerialName("onboarding_completed") val onboardingCompleted: Boolean = false
) {
    /**
     * Kitchen always uses the clean Bento/List layout.
     */
    fun isKitchenListView(): Boolean = true

    fun isPageListView(pageKey: String): Boolean {
        val normalized = pageKey.trim().uppercase(java.util.Locale.US)
        return if (normalized == "KITCHEN") {
            true
        } else {
            pageListView[normalized] == true
        }
    }
}

data class OnboardingTriggerDecision(
    val shouldShowOnboarding: Boolean,
    val silentlyMarkedCompleted: Boolean,
    val onboardingCompletedPersisted: Boolean
)

data class OnboardingIntakeSubmission(
    val weeklySchedule: Map<String, String>? = null,
    val firecrawlApiKey: String = "",
    val tavilyApiKey: String = "",
    val exaApiKey: String = "",
    val firstDeskPillarTitle: String = "",
    val firstDeskPillarSubtitle: String = "",
    val firstHabitName: String = "",
    val firstHabitTargetPerWeek: Int = 5,
    val firstHabitReminderTime: String = "",
    val preferredGroceryStore: String = "",
    val selectedEmbedModel: String = "",
    val userName: String = "",
    val userRoleSummary: String = "",
    val starterHabits: List<String> = emptyList(),
    val starterGoals: List<String> = emptyList(),
    val starterChores: List<String> = emptyList(),
    val favoriteGroceryStores: List<String> = emptyList()
)

data class MarkdownChecklistEntry(
    val lineIndex: Int,
    val text: String,
    val checked: Boolean,
    val groupHeader: String = ""
)

data class MarkdownChecklistGroup(
    val header: String,
    val items: List<MarkdownChecklistEntry>
)

data class ParsedMarkdownList(
    val title: String,
    val ungroupedItems: List<MarkdownChecklistEntry>,
    val groups: List<MarkdownChecklistGroup>
) {
    val allItems: List<MarkdownChecklistEntry>
        get() = ungroupedItems + groups.flatMap { it.items }

    val openCount: Int
        get() = allItems.count { !it.checked }

    val totalCount: Int
        get() = allItems.size

    val groupHeaders: List<String>
        get() = groups.map { it.header }
}

data class VaultChecklistDocument(
    val file: java.io.File,
    val relativePath: String,
    val parsed: ParsedMarkdownList,
    val lastModifiedMs: Long
)

/**
 * Pure, line-surgical codec for Markdown checklist files with optional `##` store/sub-group headers.
 * Preserves arbitrary user Markdown prose, YAML frontmatter, and manual edits without crashing.
 */
object VaultMarkdownListCodec {
    private val CHECKLIST_LINE_REGEX = Regex("""^(\s*[-*+]\s*\[)([ xX])(]\s*)(.*)$""")
    private val H2_REGEX = Regex("""^##\s+(.+)$""")
    private val H1_REGEX = Regex("""^#\s+(.+)$""")

    private fun frontmatterEndIndex(lines: List<String>): Int {
        if (lines.isEmpty() || lines[0].trim() != "---") return -1
        for (i in 1 until lines.size) {
            if (lines[i].trim() == "---") return i
        }
        return -1
    }

    fun parse(rawMarkdown: String, fallbackTitle: String): ParsedMarkdownList {
        val lines = rawMarkdown.lines()
        val fmEnd = frontmatterEndIndex(lines)
        var title = fallbackTitle.trim().ifBlank { "List" }
        val ungrouped = mutableListOf<MarkdownChecklistEntry>()
        val groupOrder = mutableListOf<String>()
        val groupItems = LinkedHashMap<String, MutableList<MarkdownChecklistEntry>>()
        var currentGroup: String? = null

        for (index in lines.indices) {
            if (index <= fmEnd) continue
            val line = lines[index]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue

            val h1Match = H1_REGEX.find(trimmed)
            if (h1Match != null && !trimmed.startsWith("##")) {
                title = h1Match.groupValues[1].trim().ifBlank { title }
                continue
            }

            val h2Match = H2_REGEX.find(trimmed)
            if (h2Match != null) {
                val header = h2Match.groupValues[1].trim()
                if (header.isNotEmpty()) {
                    val existingKey = groupOrder.firstOrNull { it.equals(header, ignoreCase = true) }
                    if (existingKey == null) {
                        groupOrder.add(header)
                        groupItems[header] = mutableListOf()
                        currentGroup = header
                    } else {
                        currentGroup = existingKey
                    }
                }
                continue
            }

            val itemMatch = CHECKLIST_LINE_REGEX.find(line)
            if (itemMatch != null) {
                val isChecked = itemMatch.groupValues[2].equals("x", ignoreCase = true)
                val text = itemMatch.groupValues[4].trim()
                if (text.isNotEmpty()) {
                    val entry = MarkdownChecklistEntry(
                        lineIndex = index,
                        text = text,
                        checked = isChecked,
                        groupHeader = currentGroup.orEmpty()
                    )
                    if (currentGroup == null) {
                        ungrouped.add(entry)
                    } else {
                        groupItems.getOrPut(currentGroup) { mutableListOf() }.add(entry)
                    }
                }
            }
        }

        val groups = groupOrder.map { header ->
            MarkdownChecklistGroup(
                header = header,
                items = groupItems[header].orEmpty()
            )
        }
        return ParsedMarkdownList(
            title = title,
            ungroupedItems = ungrouped,
            groups = groups
        )
    }

    fun toggleItemAtLine(rawMarkdown: String, lineIndex: Int): String {
        val lines = rawMarkdown.lines().toMutableList()
        if (lineIndex !in lines.indices) return rawMarkdown
        val match = CHECKLIST_LINE_REGEX.find(lines[lineIndex]) ?: return rawMarkdown
        val nextMark = if (match.groupValues[2].equals("x", ignoreCase = true)) " " else "x"
        lines[lineIndex] = "${match.groupValues[1]}$nextMark${match.groupValues[3]}${match.groupValues[4]}"
        return lines.joinToString("\n")
    }

    fun deleteItemAtLine(rawMarkdown: String, lineIndex: Int): String {
        val lines = rawMarkdown.lines().toMutableList()
        if (lineIndex !in lines.indices) return rawMarkdown
        if (!CHECKLIST_LINE_REGEX.matches(lines[lineIndex])) return rawMarkdown
        lines.removeAt(lineIndex)
        return lines.joinToString("\n")
    }

    fun addItem(
        rawMarkdown: String,
        itemText: String,
        groupHeader: String = "",
        defaultTitle: String = ""
    ): String {
        val cleanItem = itemText.trim().replace("\n", " ")
        if (cleanItem.isEmpty()) return rawMarkdown
        val newLine = "- [ ] $cleanItem"
        val cleanGroup = groupHeader.trim()

        val base = if (rawMarkdown.isBlank() && defaultTitle.isNotBlank()) {
            "# ${defaultTitle.trim()}\n"
        } else {
            rawMarkdown
        }
        val lines = base.lines().toMutableList()
        val fmEnd = frontmatterEndIndex(lines)

        if (cleanGroup.isEmpty()) {
            // Insert after last ungrouped checklist line before first ## header, or right after # Title
            val firstH2Idx = (fmEnd + 1 until lines.size).firstOrNull {
                H2_REGEX.matches(lines[it].trim())
            } ?: lines.size
            val lastUngroupedItemIdx = (fmEnd + 1 until firstH2Idx).lastOrNull {
                CHECKLIST_LINE_REGEX.matches(lines[it])
            }
            if (lastUngroupedItemIdx != null) {
                lines.add(lastUngroupedItemIdx + 1, newLine)
            } else {
                val h1Idx = (fmEnd + 1 until firstH2Idx).firstOrNull {
                    H1_REGEX.matches(lines[it].trim()) && !lines[it].trim().startsWith("##")
                }
                val insertAt = when {
                    h1Idx != null -> h1Idx + 1
                    fmEnd >= 0 -> fmEnd + 1
                    else -> 0
                }
                lines.add(insertAt, newLine)
                if (firstH2Idx < lines.size && insertAt + 1 < lines.size && lines[insertAt + 1].isNotBlank()) {
                    lines.add(insertAt + 1, "")
                }
            }
            return lines.joinToString("\n")
        }

        // Group header requested: locate matching ## header (case-insensitive)
        val headerIdx = (fmEnd + 1 until lines.size).firstOrNull { idx ->
            val m = H2_REGEX.find(lines[idx].trim())
            m != null && m.groupValues[1].trim().equals(cleanGroup, ignoreCase = true)
        }
        if (headerIdx != null) {
            val nextH2Idx = (headerIdx + 1 until lines.size).firstOrNull { idx ->
                H2_REGEX.matches(lines[idx].trim())
            } ?: lines.size
            val lastItemInSection = (headerIdx + 1 until nextH2Idx).lastOrNull { idx ->
                CHECKLIST_LINE_REGEX.matches(lines[idx])
            }
            if (lastItemInSection != null) {
                lines.add(lastItemInSection + 1, newLine)
            } else {
                lines.add(headerIdx + 1, newLine)
            }
            return lines.joinToString("\n")
        }

        // Append a new ## group section
        while (lines.isNotEmpty() && lines.last().isBlank()) {
            lines.removeAt(lines.lastIndex)
        }
        if (lines.isNotEmpty()) lines.add("")
        lines.add("## $cleanGroup")
        lines.add(newLine)
        return lines.joinToString("\n") + "\n"
    }

    fun addGroupHeader(
        rawMarkdown: String,
        groupHeader: String,
        defaultTitle: String = ""
    ): String {
        val cleanGroup = groupHeader.trim().replace("\n", " ")
        if (cleanGroup.isEmpty()) return rawMarkdown
        val base = if (rawMarkdown.isBlank() && defaultTitle.isNotBlank()) {
            "# ${defaultTitle.trim()}\n"
        } else {
            rawMarkdown
        }
        val lines = base.lines().toMutableList()
        val fmEnd = frontmatterEndIndex(lines)
        val exists = (fmEnd + 1 until lines.size).any { idx ->
            val m = H2_REGEX.find(lines[idx].trim())
            m != null && m.groupValues[1].trim().equals(cleanGroup, ignoreCase = true)
        }
        if (exists) return rawMarkdown
        while (lines.isNotEmpty() && lines.last().isBlank()) {
            lines.removeAt(lines.lastIndex)
        }
        if (lines.isNotEmpty()) lines.add("")
        lines.add("## $cleanGroup")
        return lines.joinToString("\n") + "\n"
    }

    fun createNewListMarkdown(
        title: String,
        initialGroups: List<String> = emptyList()
    ): String = buildString {
        val cleanTitle = title.trim().ifBlank { "New List" }
        appendLine("---")
        appendLine("mark_type: list")
        appendLine("---")
        appendLine("# $cleanTitle")
        initialGroups.map { it.trim() }.filter { it.isNotEmpty() }.distinct().forEach { group ->
            appendLine()
            appendLine("## $group")
        }
    }
}
