package com.example.mark2.core

import android.content.Context
import java.io.File

object MarkConfig {

    // --- 0. CENTRALIZED RELEASE VERSION ---
    const val APP_VERSION_LABEL = "Mark"
    const val APP_VERSION_BADGE = "Mark"

    @Volatile
    private var appScopedVaultRoot: File? = null

    @Volatile
    private var testVaultRootOverride: File? = null

    @Volatile
    private var appScopedModelsDir: File? = null

    @Volatile
    private var testModelsDirOverride: File? = null

    @Volatile
    private var appRuntimeModelsCacheDir: File? = null

    @Volatile
    private var appModelFingerprintsDir: File? = null

    @Volatile
    private var initializedFlag: Boolean = false

    val isContextInitialized: Boolean
        get() = initializedFlag

    /**
     * Test-only hook to redirect [VAULT_ROOT] between isolated temporary directories in JVM tests
     * without affecting [MODELS_DIR]. Pass `null` to restore normal resolution.
     */
    internal fun setVaultRootForTesting(dir: File?) {
        testVaultRootOverride = dir
    }

    /**
     * Test-only hook to redirect [MODELS_DIR] to an isolated temporary directory in JVM tests.
     */
    internal fun setModelsDirForTesting(dir: File?) {
        testModelsDirOverride = dir
    }

    /**
     * Initializes app-scoped local storage mirror directories (`getExternalFilesDir` with
     * `filesDir` fallback). User-selected folders are accessed via SAF (`VaultStorageManager`).
     */
    fun init(context: Context) {
        val ctx = context.applicationContext
        val vaultRoot = (runCatching { ctx.getExternalFilesDir("SecondBrain") }.getOrNull()
            ?: File(ctx.filesDir, "SecondBrain"))
        vaultRoot.mkdirs()
        appScopedVaultRoot = vaultRoot

        // Legacy app-scoped Models dir (kept as read-only discovery fallback for existing installs).
        val modelsDir = (runCatching { ctx.getExternalFilesDir(MODELS_SUBFOLDER_NAME) }.getOrNull()
            ?: File(ctx.filesDir, MODELS_SUBFOLDER_NAME))
        modelsDir.mkdirs()
        appScopedModelsDir = modelsDir

        val runtimeCacheDir = File(ctx.cacheDir, "models_runtime_cache")
        runtimeCacheDir.mkdirs()
        appRuntimeModelsCacheDir = runtimeCacheDir

        val fingerprintsDir = File(ctx.filesDir, "model_fingerprints")
        fingerprintsDir.mkdirs()
        appModelFingerprintsDir = fingerprintsDir

        initializedFlag = true
    }

    // --- 1. CORE VAULT DIRECTORIES (App-scoped local mirror + SAF-backed sync) ---
    val VAULT_ROOT: File
        get() = testVaultRootOverride ?: appScopedVaultRoot ?: File(
            System.getProperty("java.io.tmpdir", "."),
            "Second Brain"
        )

    val INBOX_DIR: File
        get() = File(VAULT_ROOT, "00_Inbox")
    val FOLDER_WEEKEND: File
        get() = File(VAULT_ROOT, "01_Weekend_Action")
    val FOLDER_PROJECTS: File
        get() = File(VAULT_ROOT, "02_Ideas_Goals_Projects")
    val FOLDER_LIFE_ADMIN: File
        get() = File(VAULT_ROOT, "03_Life_Admin")
    val FOLDER_LIBRARY: File
        get() = File(VAULT_ROOT, "04_Library")
    val RECIPES_DIR: File
        get() = File(FOLDER_LIBRARY, "Recipes")
    val FOLDER_RECIPES: File
        get() = RECIPES_DIR
    val FOLDER_ARTIFACTS: File
        get() = File(VAULT_ROOT, "06_Artifacts")
    val FOLDER_WORK: File
        get() = File(VAULT_ROOT, "05_Work")
    val FOLDER_SYSTEM: File
        get() = File(VAULT_ROOT, "10_System")
    val SKILLS_DIR: File
        get() = File(FOLDER_SYSTEM, "Skills")
    val STATE_DIR: File
        get() = File(FOLDER_SYSTEM, "state")
    val FOLDER_ARCHIVE: File
        get() = File(VAULT_ROOT, "99_Archive")

    // Legacy compatibility aliases so existing worker files don't break
    val NOTES_DIR: File
        get() = VAULT_ROOT
    val FOLDER_WEEKEND_ACTION: File
        get() = FOLDER_WEEKEND
    val FOLDER_CULINARY: File
        get() = FOLDER_PROJECTS
    val FOLDER_UNCERTAIN: File
        get() = INBOX_DIR

    // Legacy app-scoped Models directory (kept as read-only fallback for existing installs/tests;
    // new downloads go to user-selected <Folder>/Models/ or public Downloads/Mark/Models/).
    val MODELS_DIR: File
        get() = testModelsDirOverride ?: appScopedModelsDir ?: File(VAULT_ROOT, MODELS_SUBFOLDER_NAME)

    // Canonical system models directory under 10_System/models (preferred over legacy 01_System/models).
    val SYSTEM_MODELS_DIR: File
        get() = File(FOLDER_SYSTEM, "models")

    // Legacy read-only fallback for existing installs that placed models under 01_System/models.
    val LEGACY_SYSTEM_MODELS_DIR: File
        get() = File(VAULT_ROOT, "01_System/models")

    /**
     * Single canonical priority-ordered list of local model directories shared by LLM, Voice TTS,
     * and download discovery: primary Models/ > 10_System/models > legacy 01_System/models.
     */
    fun canonicalModelSearchDirs(
        vaultRoot: File = VAULT_ROOT,
        primaryModelsDir: File = MODELS_DIR
    ): List<File> {
        val candidates = listOf(
            primaryModelsDir,
            File(vaultRoot, "10_System/models"),
            File(vaultRoot, "01_System/models")
        )
        val seen = LinkedHashSet<String>()
        return candidates.filter { dir ->
            val key = runCatching { dir.canonicalPath }.getOrElse { dir.absolutePath }
            seen.add(key)
        }
    }

    /**
     * Resolves [fileName] across [canonicalModelSearchDirs] in priority order, rejecting traversal
     * paths and empty files so voice and LLM engines never disagree on model directory names.
     */
    fun resolveModelFileAcrossDirs(
        fileName: String,
        vaultRoot: File = VAULT_ROOT,
        primaryModelsDir: File = MODELS_DIR
    ): File? {
        val clean = fileName.trim()
        if (clean.isEmpty() || clean.contains('/') || clean.contains('\\') || clean.contains("..") || clean.indexOf('\u0000') >= 0) {
            return null
        }
        for (dir in canonicalModelSearchDirs(vaultRoot = vaultRoot, primaryModelsDir = primaryModelsDir)) {
            if (!dir.exists() || !dir.isDirectory) continue
            val candidate = File(dir, clean)
            if (candidate.isFile && candidate.exists() && candidate.length() > 0L) {
                return candidate
            }
        }
        return null
    }

    // Disposable runtime cache used only when a native engine requires a POSIX path for a SAF URI.
    val MODELS_RUNTIME_CACHE_DIR: File
        get() = appRuntimeModelsCacheDir ?: File(
            System.getProperty("java.io.tmpdir", "."),
            "mark_models_cache"
        )

    // App-private directory for SHA-256/size fingerprint sidecars so user Models/ stays clean.
    val MODEL_FINGERPRINTS_DIR: File
        get() = appModelFingerprintsDir ?: File(
            System.getProperty("java.io.tmpdir", "."),
            "mark_model_fingerprints"
        )

    // The 4 canonical Note Capture folders for the UI selector
    val NOTE_CAPTURE_FOLDERS = listOf(
        "02_Ideas_Goals_Projects",
        "03_Life_Admin",
        "04_Library",
        "05_Work"
    )

    // Canonical Sky Graph Star directories (human notes, recipes, briefs, projects)
    val CANONICAL_STAR_DIRS: List<File>
        get() = listOf(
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

    val SOUL_FILE: File
        get() = File(VAULT_ROOT, "Mark_Soul.md")
    val SCHEDULE_FILE: File
        get() = listOf(
            File(VAULT_ROOT, "Work_Schedule.md"),
            File(VAULT_ROOT, "05_Work/Work_Schedule.md"),
            File(VAULT_ROOT, "00_Inbox/Work_Schedule.md")
        ).firstOrNull { it.exists() } ?: File(VAULT_ROOT, "Work_Schedule.md")
    val GROCERY_FILE: File
        get() = File(VAULT_ROOT, "Grocery_List.md")
    val MEALS_FILE: File
        get() = File(VAULT_ROOT, "Meal_Plan.md")
    val INVENTORY_FILE: File
        get() = File(VAULT_ROOT, "Household_Inventory.md")
    val ATHLETICS_LOG_FILE: File
        get() = File(FOLDER_LIFE_ADMIN, "Athletics_Log.md")

    // --- 3. JSON STATE & ARTIFACT FILES (All in VAULT_ROOT / 10_System/state / .artifacts) ---
    val PREP_ARTIFACTS_JSON: File
        get() = File(VAULT_ROOT, "prep_artifacts.json")
    val ACTIVE_TASKS_JSON: File
        get() = File(VAULT_ROOT, "active_tasks.json")
    val HABITS_JSON: File
        get() = File(VAULT_ROOT, "Habits.json")
    val CHORES_JSON: File
        get() = File(VAULT_ROOT, "Recurring_Chores.json")
    val CALENDAR_JSON: File
        get() = File(VAULT_ROOT, "calendar_events.json")
    val FOLLOWUPS_JSON: File
        get() = File(VAULT_ROOT, "ai_followups.json")
    val PROPOSALS_JSON: File
        get() = File(VAULT_ROOT, "proposals.json")
    val SPARKS_JSON: File
        get() = File(VAULT_ROOT, "synapse_sparks.json")
    val PREFERENCES_JSON: File
        get() = File(VAULT_ROOT, "mark_preferences.json")
    val MEMORY_CONFLICTS_JSON: File
        get() = File(VAULT_ROOT, "memory_conflicts.json")
    val ACTIVE_MEMORY_JSON: File
        get() = File(VAULT_ROOT, "active_memory.json")
    val ENTITY_CARDS_JSON: File
        get() = File(VAULT_ROOT, "entity_cards.json")
    val TODAY_BOARD_MANIFEST_JSON: File
        get() = File(VAULT_ROOT, "today_board_manifest.json")
    val GREETING_PLAYBOOK_JSON: File
        get() = File(VAULT_ROOT, "greeting_playbook.json")

    val SESSIONS_DIR: File
        get() = File(VAULT_ROOT, "sessions")
    val CHAT_SESSIONS_JSON: File
        get() = File(SESSIONS_DIR, "chat_sessions.json")

    val CRON_JOBS_JSON: File
        get() = File(VAULT_ROOT, "cron_jobs.json")
    val PLACES_JSON: File
        get() = File(VAULT_ROOT, "places.json")
    val CONTEXT_ZONES_JSON: File
        get() = File(VAULT_ROOT, "context_zones.json")
    val ALERT_LEDGER_JSON: File
        get() = File(VAULT_ROOT, "alert_ledger.json")
    val HEALTH_SNAPSHOT_JSON: File
        get() = File(VAULT_ROOT, "health_snapshot.json")
    val COACH_SUGGESTIONS_JSON: File
        get() = File(VAULT_ROOT, "coach_suggestions.json")
    val COACH_TELEMETRY_JSON: File
        get() = File(VAULT_ROOT, "coach_telemetry.json")
    val STATION_SITREPS_JSON: File
        get() = File(VAULT_ROOT, "station_sitreps.json")
    val PERSISTENT_TRACKERS_JSON: File
        get() = File(VAULT_ROOT, "persistent_trackers.json")
    val ODYSSEUS_PROFILE_JSON: File
        get() = File(VAULT_ROOT, "odysseus_profile.json")
    val EDITORIAL_QUEUE_JSON: File
        get() = File(VAULT_ROOT, "editorial_queue.json")
    val COVERAGE_LEDGER_JSON: File
        get() = File(VAULT_ROOT, "coverage_ledger.json")
    val SEEN_URLS_JSON: File
        get() = File(VAULT_ROOT, "seen_urls.json")
    val ODYSSEUS_CHECKPOINT_JSON: File
        get() = File(VAULT_ROOT, "odysseus_checkpoint.json")

    // Versioned Satellite UI & Wellness State (isolated under 10_System/state/)
    val WELLNESS_CHECKINS_JSON: File
        get() = File(STATE_DIR, "wellness_checkins.json")
    val WORKSPACE_UI_STATE_JSON: File
        get() = File(STATE_DIR, "workspace_ui_state.json")
    val FRIDGE_POSTITS_JSON: File
        get() = File(STATE_DIR, "fridge_postits.json")
    val ACTIVITY_LOG_JSONL: File
        get() = File(STATE_DIR, "activity_log.jsonl")
    val RELEVANCE_STATE_JSON: File
        get() = File(STATE_DIR, "relevance_state.json")

    // Versioned The Desk State (isolated under 10_System/state/)
    val DESK_PILLARS_JSON: File
        get() = File(STATE_DIR, "desk_pillars.json")
    val PORTFOLIO_JSON: File
        get() = File(STATE_DIR, "portfolio.json")
    val DESK_SECTOR_REPORTS_JSON: File
        get() = File(STATE_DIR, "desk_sector_reports.json")
    val DAILY_BRIEF_CACHE_JSON: File
        get() = File(STATE_DIR, "daily_brief_cache.json")

    val ARTIFACTS_ROOT: File
        get() = File(VAULT_ROOT, ".artifacts")
    val TOOL_TELEMETRY_LOG: File
        get() = File(ARTIFACTS_ROOT, "tool_telemetry.jsonl")
    val ROTATION_TIMESTAMPS_JSON: File
        get() = File(ARTIFACTS_ROOT, "rotation_timestamps.json")
    val MEMORY_FLUSH_LEDGER_JSON: File
        get() = File(ARTIFACTS_ROOT, "memory_flush_ledger.json")
    val ODYSSEUS_AUDIT_LOG: File
        get() = File(ARTIFACTS_ROOT, "odysseus_audit.jsonl")

    // Lock file to prevent multi-device Syncthing race conditions
    val LOCK_FILE: File
        get() = File(VAULT_ROOT, "system_locked.tmp")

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
        PLACES_JSON,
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
        DESK_SECTOR_REPORTS_JSON,
        DAILY_BRIEF_CACHE_JSON
    )

    // --- 4. LITERT-LM MODELS (Dual-Lane Deep E4B + Fast E2B + Universal Embedding) ---
    const val MODELS_SUBFOLDER_NAME = "Models"
    const val PUBLIC_DOWNLOADS_MODELS_SUBPATH = "Mark/Models"
    const val DEFAULT_CHAT_MODEL = "gemma-4-E4B-it.litertlm"
    const val FAST_CHAT_MODEL = "gemma-4-E2B-it.litertlm"
    const val TABLET_EMBED_MODEL = "embeddinggemma-2-740m.litertlm"
    const val PHONE_EMBED_MODEL = "embeddinggemma-2-text-270m.litertlm"
    const val UNIVERSAL_EMBED_MODEL = PHONE_EMBED_MODEL
    const val DEFAULT_EMBED_MODEL = UNIVERSAL_EMBED_MODEL
    const val DEFAULT_TTS_MODEL = "kokoro_int8_gpu_fp16.litertlm"

    fun ensureDirectoriesExist() {
        val dirs = listOf(
            VAULT_ROOT, ARTIFACTS_ROOT, INBOX_DIR, MODELS_DIR,
            MODELS_RUNTIME_CACHE_DIR, MODEL_FINGERPRINTS_DIR,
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
