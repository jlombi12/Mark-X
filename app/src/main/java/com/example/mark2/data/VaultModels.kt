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

@Serializable
data class ChoreItem(
    val title: String = "",
    val frequency: String = "every_1_weeks",
    @SerialName("interval_count") val intervalCount: Int = 1,
    @SerialName("interval_unit") val intervalUnit: String = "Weeks",
    @SerialName("anchor_day") val anchorDay: String = "None",
    @SerialName("assigned_day") val assignedDay: String = "Tue",
    @SerialName("last_completed") val lastCompleted: String = "",
    @SerialName("next_due") val nextDue: String = ""
)

@Serializable
data class HabitItem(
    val name: String = "",
    val target: Int = 7,
    @SerialName("days_logged")
    val daysLogged: List<String> = emptyList(),
    @SerialName("iso_week")
    val isoWeek: String = "",
    @SerialName("last_week_count")
    val lastWeekCount: Int = 0
)

@Serializable
data class FollowupItem(
    val id: String = java.util.UUID.randomUUID().toString(),
    val question: String = "",
    val source: String = "",
    @SerialName("related_task") val relatedTask: String = "",
    val kind: String = "weight_clarification",
    @SerialName("input_type") val inputType: String = "TEXT_INPUT",
    val created: String = ""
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
    @SerialName("offline_hard_gate") val offlineHardGate: Boolean = false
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
        val type: String,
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
    val tier: String = "ROUTINE", // "HIGH_LEAD" | "PREP_HEAVY" | "ROUTINE"
    val leadThresholds: List<Int> = listOf(1),
    val activeThresholdDays: Int? = null,
    val sourceType: String = "CALENDAR", // "CALENDAR" | "TASK"
    val note: String = ""
)

@Serializable
data class AlertLedger(
    val firedKeys: Map<String, Long> = emptyMap()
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
    val updatedAt: Long = System.currentTimeMillis()
)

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
    val queueItemId: String = ""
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
    @SerialName("experimental_fridge_enabled") val experimentalFridgeEnabled: Boolean = false,
    @SerialName("onboarding_completed") val onboardingCompleted: Boolean = false
) {
    /**
     * Kitchen defaults to clean Bento/List layout unless [experimentalFridgeEnabled]
     * is explicitly opted into (OFF by default on fresh installs and legacy state files).
     */
    fun isKitchenListView(): Boolean = !experimentalFridgeEnabled

    fun isPageListView(pageKey: String): Boolean {
        val normalized = pageKey.trim().uppercase(java.util.Locale.US)
        return if (normalized == "KITCHEN") {
            isKitchenListView()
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
    val preferredGroceryStore: String = ""
)

/**
 * Random-encounter agent Post-It note placed on the Kitchen refrigerator door,
 * stored in `10_System/state/fridge_postits.json` inside a [VersionedStateEnvelope] (`schema_version = 1`).
 */
@Serializable
data class FridgePostIt(
    val id: String,
    @SerialName("agent_id") val agentId: String,
    @SerialName("agent_label") val agentLabel: String,
    @SerialName("accent_key") val accentKey: String,
    val message: String,
    @SerialName("created_at_epoch_ms") val createdAtEpochMs: Long,
    @SerialName("expires_at_epoch_ms") val expiresAtEpochMs: Long,
    val dismissed: Boolean = false
)

@Serializable
data class FridgePostItsData(
    val notes: List<FridgePostIt> = emptyList(),
    @SerialName("last_roll_at_epoch_ms") val lastRollAtEpochMs: Long = 0L,
    @SerialName("created_today_count") val createdTodayCount: Int = 0,
    @SerialName("last_roll_iso_date") val lastRollIsoDate: String = "",
    @SerialName("last_tidy_notice") val lastTidyNotice: String? = null
)
