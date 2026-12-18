package com.example.mark2.core

import android.os.Environment
import java.io.File

object MarkConfig {

    // --- 0. CENTRALIZED RELEASE VERSION ---
    const val APP_VERSION_LABEL = "MK-IX"
    const val APP_VERSION_BADGE = "MK-IX ⚡"

    // --- 1. CORE VAULT DIRECTORIES (/sdcard/Second Brain) ---
    val VAULT_ROOT: File = File(
        runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
            ?: File(System.getProperty("java.io.tmpdir", ".")),
        "Second Brain"
    )

    val INBOX_DIR = File(VAULT_ROOT, "00_Inbox")
    val FOLDER_WEEKEND = File(VAULT_ROOT, "01_Weekend_Action")
    val FOLDER_PROJECTS = File(VAULT_ROOT, "02_Ideas_Goals_Projects")
    val FOLDER_LIFE_ADMIN = File(VAULT_ROOT, "03_Life_Admin")
    val FOLDER_LIBRARY = File(VAULT_ROOT, "04_Library")
    val RECIPES_DIR = File(FOLDER_LIBRARY, "Recipes")
    val FOLDER_RECIPES = RECIPES_DIR
    val FOLDER_ARTIFACTS = File(VAULT_ROOT, "06_Artifacts")
    val FOLDER_WORK = File(VAULT_ROOT, "05_Work")
    val FOLDER_SYSTEM = File(VAULT_ROOT, "10_System")
    val SKILLS_DIR = File(FOLDER_SYSTEM, "Skills")
    val STATE_DIR = File(FOLDER_SYSTEM, "state")
    val FOLDER_ARCHIVE = File(VAULT_ROOT, "99_Archive")

    // Legacy compatibility aliases so existing worker files don't break
    val NOTES_DIR = VAULT_ROOT
    val FOLDER_WEEKEND_ACTION = FOLDER_WEEKEND
    val FOLDER_CULINARY = FOLDER_PROJECTS
    val FOLDER_UNCERTAIN = INBOX_DIR

    // Models directory: /sdcard/Second Brain/Models
    val MODELS_DIR = File(VAULT_ROOT, "Models")

    // The 4 canonical Note Capture folders for the UI selector
    val NOTE_CAPTURE_FOLDERS = listOf(
        "02_Ideas_Goals_Projects",
        "03_Life_Admin",
        "04_Library",
        "05_Work"
    )

    // Canonical Sky Graph Star directories (human notes, recipes, briefs, projects)
    val CANONICAL_STAR_DIRS = listOf(
        INBOX_DIR,
        FOLDER_WEEKEND,
        FOLDER_PROJECTS,
        FOLDER_LIFE_ADMIN,
        FOLDER_LIBRARY,
        FOLDER_WORK
    )

    // --- 2. CORE LIVING DOCUMENTS ---
    val USER_INFO_FILE: File
        get() = listOf(
            File(VAULT_ROOT, "User_Information.md"),
            File(VAULT_ROOT, "10_System/User_Information.md"),
            File(VAULT_ROOT, "03_Life_Admin/User_Information.md")
        ).firstOrNull { it.exists() } ?: File(VAULT_ROOT, "User_Information.md")

    val PREFERENCES_FILE: File
        get() = listOf(
            File(VAULT_ROOT, "Preferences.md"),
            File(VAULT_ROOT, "10_System/Preferences.md")
        ).firstOrNull { it.exists() } ?: File(VAULT_ROOT, "Preferences.md")

    val SOUL_FILE = File(VAULT_ROOT, "Mark_Soul.md")
    val SCHEDULE_FILE: File
        get() = listOf(
            File(VAULT_ROOT, "Work_Schedule.md"),
            File(VAULT_ROOT, "05_Work/Work_Schedule.md"),
            File(VAULT_ROOT, "00_Inbox/Work_Schedule.md")
        ).firstOrNull { it.exists() } ?: File(VAULT_ROOT, "Work_Schedule.md")
    val GROCERY_FILE = File(VAULT_ROOT, "Grocery_List.md")
    val MEALS_FILE = File(VAULT_ROOT, "Meal_Plan.md")
    val INVENTORY_FILE = File(VAULT_ROOT, "Household_Inventory.md")
    val ATHLETICS_LOG_FILE = File(FOLDER_LIFE_ADMIN, "Athletics_Log.md")

    // --- 3. JSON STATE & ARTIFACT FILES (All in VAULT_ROOT / 10_System/state / .artifacts) ---
    val PREP_ARTIFACTS_JSON = File(VAULT_ROOT, "prep_artifacts.json")
    val ACTIVE_TASKS_JSON = File(VAULT_ROOT, "active_tasks.json")
    val HABITS_JSON = File(VAULT_ROOT, "Habits.json")
    val CHORES_JSON = File(VAULT_ROOT, "Recurring_Chores.json")
    val CALENDAR_JSON = File(VAULT_ROOT, "calendar_events.json")
    val FOLLOWUPS_JSON = File(VAULT_ROOT, "ai_followups.json")
    val PROPOSALS_JSON = File(VAULT_ROOT, "proposals.json")
    val SPARKS_JSON = File(VAULT_ROOT, "synapse_sparks.json")
    val PREFERENCES_JSON = File(VAULT_ROOT, "mark_preferences.json")
    val MEMORY_CONFLICTS_JSON = File(VAULT_ROOT, "memory_conflicts.json")
    val ACTIVE_MEMORY_JSON = File(VAULT_ROOT, "active_memory.json")
    val ENTITY_CARDS_JSON = File(VAULT_ROOT, "entity_cards.json")
    val TODAY_BOARD_MANIFEST_JSON = File(VAULT_ROOT, "today_board_manifest.json")
    val GREETING_PLAYBOOK_JSON = File(VAULT_ROOT, "greeting_playbook.json")

    val SESSIONS_DIR = File(VAULT_ROOT, "sessions")
    val CHAT_SESSIONS_JSON = File(SESSIONS_DIR, "chat_sessions.json")

    val CRON_JOBS_JSON = File(VAULT_ROOT, "cron_jobs.json")
    val CONTEXT_ZONES_JSON = File(VAULT_ROOT, "context_zones.json")
    val ALERT_LEDGER_JSON = File(VAULT_ROOT, "alert_ledger.json")
    val HEALTH_SNAPSHOT_JSON = File(VAULT_ROOT, "health_snapshot.json")
    val COACH_SUGGESTIONS_JSON = File(VAULT_ROOT, "coach_suggestions.json")
    val COACH_TELEMETRY_JSON = File(VAULT_ROOT, "coach_telemetry.json")
    val STATION_SITREPS_JSON = File(VAULT_ROOT, "station_sitreps.json")
    val PERSISTENT_TRACKERS_JSON = File(VAULT_ROOT, "persistent_trackers.json")
    val ODYSSEUS_PROFILE_JSON = File(VAULT_ROOT, "odysseus_profile.json")
    val EDITORIAL_QUEUE_JSON = File(VAULT_ROOT, "editorial_queue.json")
    val COVERAGE_LEDGER_JSON = File(VAULT_ROOT, "coverage_ledger.json")
    val SEEN_URLS_JSON = File(VAULT_ROOT, "seen_urls.json")
    val ODYSSEUS_CHECKPOINT_JSON = File(VAULT_ROOT, "odysseus_checkpoint.json")

    // Versioned Satellite UI & Wellness State (isolated under 10_System/state/)
    val WELLNESS_CHECKINS_JSON = File(STATE_DIR, "wellness_checkins.json")
    val WORKSPACE_UI_STATE_JSON = File(STATE_DIR, "workspace_ui_state.json")
    val FRIDGE_POSTITS_JSON = File(STATE_DIR, "fridge_postits.json")
    val ACTIVITY_LOG_JSONL = File(STATE_DIR, "activity_log.jsonl")
    val RELEVANCE_STATE_JSON = File(STATE_DIR, "relevance_state.json")

    // Versioned The Desk State (isolated under 10_System/state/)
    val DESK_PILLARS_JSON = File(STATE_DIR, "desk_pillars.json")
    val PORTFOLIO_JSON = File(STATE_DIR, "portfolio.json")
    val DESK_SECTOR_REPORTS_JSON = File(STATE_DIR, "desk_sector_reports.json")

    val ARTIFACTS_ROOT = File(VAULT_ROOT, ".artifacts")
    val TOOL_TELEMETRY_LOG = File(ARTIFACTS_ROOT, "tool_telemetry.jsonl")
    val ROTATION_TIMESTAMPS_JSON = File(ARTIFACTS_ROOT, "rotation_timestamps.json")
    val MEMORY_FLUSH_LEDGER_JSON = File(ARTIFACTS_ROOT, "memory_flush_ledger.json")
    val ODYSSEUS_AUDIT_LOG = File(ARTIFACTS_ROOT, "odysseus_audit.jsonl")

    // Lock file to prevent multi-device Syncthing race conditions
    val LOCK_FILE = File(VAULT_ROOT, "system_locked.tmp")

    /**
     * Canonical Sky Graph Orbit Satellites: all Kotlin-owned operational state files.
     */
    fun canonicalSatelliteFiles(): List<File> = listOf(
        GROCERY_FILE,
        MEALS_FILE,
        INVENTORY_FILE,
        ACTIVE_TASKS_JSON,
        CHORES_JSON,
        HABITS_JSON,
        CALENDAR_JSON,
        ATHLETICS_LOG_FILE,
        CRON_JOBS_JSON,
        CONTEXT_ZONES_JSON,
        ACTIVE_MEMORY_JSON,
        ENTITY_CARDS_JSON,
        TODAY_BOARD_MANIFEST_JSON,
        GREETING_PLAYBOOK_JSON,
        PROPOSALS_JSON,
        PREP_ARTIFACTS_JSON,
        HEALTH_SNAPSHOT_JSON,
        COACH_TELEMETRY_JSON,
        STATION_SITREPS_JSON,
        PERSISTENT_TRACKERS_JSON,
        ODYSSEUS_PROFILE_JSON,
        EDITORIAL_QUEUE_JSON,
        WELLNESS_CHECKINS_JSON,
        WORKSPACE_UI_STATE_JSON,
        FRIDGE_POSTITS_JSON,
        ACTIVITY_LOG_JSONL,
        RELEVANCE_STATE_JSON,
        DESK_PILLARS_JSON,
        PORTFOLIO_JSON,
        DESK_SECTOR_REPORTS_JSON
    )

    // --- 4. LITERT-LM MODELS (Dual-Lane Deep E4B + Fast E2B) ---
    const val DEFAULT_CHAT_MODEL = "Gemma-4-e4b-it.litertlm"
    const val FAST_CHAT_MODEL = "Gemma-4-e2b-it.litertlm"
    const val TABLET_EMBED_MODEL = "EmbeddingGemma-2-740m.litertlm"
    const val PHONE_EMBED_MODEL = "EmbeddingGemma-2-mobile.litertlm"
    const val DEFAULT_EMBED_MODEL = TABLET_EMBED_MODEL

    fun ensureDirectoriesExist() {
        val dirs = listOf(
            VAULT_ROOT, ARTIFACTS_ROOT, INBOX_DIR, MODELS_DIR,
            FOLDER_WEEKEND, FOLDER_PROJECTS, FOLDER_LIFE_ADMIN,
            FOLDER_LIBRARY, RECIPES_DIR, FOLDER_ARTIFACTS, FOLDER_WORK,
            FOLDER_SYSTEM, SKILLS_DIR, STATE_DIR, FOLDER_ARCHIVE, SESSIONS_DIR
        )
        for (dir in dirs) {
            if (!dir.exists()) {
                dir.mkdirs()
            }
        }
    }
}