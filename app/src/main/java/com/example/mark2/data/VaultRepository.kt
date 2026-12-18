package com.example.mark2.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.FileObserver
import android.provider.OpenableColumns
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.core.MarkSecretStore
import com.example.mark2.core.SearchApiKeys
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.temporal.WeekFields
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

class VaultRepository internal constructor(
    private val appContext: Context? = null,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val watchFiles: Boolean = false
) {
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
        coerceInputValues = true
        isLenient = true
    }

    // Lock protecting every read/write of sessions/chat_sessions.json across cold-start & background workers
    private val chatSessionsLock = Any()

    // Core Vault State Flows
    private val _activeTasks = MutableStateFlow<List<TaskItem>>(emptyList())
    val activeTasks: StateFlow<List<TaskItem>> = _activeTasks.asStateFlow()

    private val _chores = MutableStateFlow<List<ChoreItem>>(emptyList())
    val chores: StateFlow<List<ChoreItem>> = _chores.asStateFlow()

    private val _habits = MutableStateFlow<List<HabitItem>>(emptyList())
    val habits: StateFlow<List<HabitItem>> = _habits.asStateFlow()

    private val _groceries = MutableStateFlow<List<MarkdownListItem>>(emptyList())
    val groceries: StateFlow<List<MarkdownListItem>> = _groceries.asStateFlow()

    private val _workSchedule = MutableStateFlow(emptyMap<String, String>())
    val workSchedule = _workSchedule.asStateFlow()

    private val _scheduleOverrides = MutableStateFlow(emptyMap<String, String>())
    val scheduleOverrides = _scheduleOverrides.asStateFlow()

    private val _followups = MutableStateFlow<List<FollowupItem>>(emptyList())
    val followups: StateFlow<List<FollowupItem>> = _followups.asStateFlow()

    private val _proposals = MutableStateFlow<List<ProposalItem>>(emptyList())
    val proposals: StateFlow<List<ProposalItem>> = _proposals.asStateFlow()

    private val _artifacts = MutableStateFlow<List<PrepArtifact>>(emptyList())
    val artifacts: StateFlow<List<PrepArtifact>> = _artifacts.asStateFlow()

    private val activeMemoryFile = MarkConfig.ACTIVE_MEMORY_JSON
    private val entityCardsFile = MarkConfig.ENTITY_CARDS_JSON
    private val todayBoardManifestFile = MarkConfig.TODAY_BOARD_MANIFEST_JSON
    private val greetingPlaybookFile = MarkConfig.GREETING_PLAYBOOK_JSON

    private val _activeMemories = MutableStateFlow<List<ActiveMemoryItem>>(emptyList())
    val activeMemories: StateFlow<List<ActiveMemoryItem>> = _activeMemories.asStateFlow()

    private val _entityCards = MutableStateFlow<List<EntityCardItem>>(emptyList())
    val entityCards: StateFlow<List<EntityCardItem>> = _entityCards.asStateFlow()

    private val _memoryConflicts = MutableStateFlow<List<MemoryConflictItem>>(emptyList())
    val memoryConflicts: StateFlow<List<MemoryConflictItem>> = _memoryConflicts.asStateFlow()

    private val _syncConflicts = MutableStateFlow<List<File>>(emptyList())
    val syncConflicts: StateFlow<List<File>> = _syncConflicts.asStateFlow()

    private val _todayBoardManifest = MutableStateFlow<TodayBoardManifest?>(null)
    val todayBoardManifest: StateFlow<TodayBoardManifest?> = _todayBoardManifest.asStateFlow()

    private val _greetingPlaybook = MutableStateFlow(defaultGreetingPlaybook())
    val greetingPlaybook: StateFlow<GreetingPlaybook> = _greetingPlaybook.asStateFlow()

    private val _horizonRadar = MutableStateFlow<List<HorizonRadarItem>>(emptyList())
    val horizonRadar: StateFlow<List<HorizonRadarItem>> = _horizonRadar.asStateFlow()

    private val _healthSnapshot = MutableStateFlow(HealthSnapshot())
    val healthSnapshot: StateFlow<HealthSnapshot> = _healthSnapshot.asStateFlow()

    private val _coachSuggestions = MutableStateFlow<List<CoachResearchSuggestion>>(emptyList())
    val coachSuggestions: StateFlow<List<CoachResearchSuggestion>> = _coachSuggestions.asStateFlow()

    private val _coachTelemetry = MutableStateFlow(CoachTelemetrySnapshot())
    val coachTelemetry: StateFlow<CoachTelemetrySnapshot> = _coachTelemetry.asStateFlow()

    private val _wellnessCheckIns = MutableStateFlow<Map<String, DailyWellnessCheckIn>>(emptyMap())
    val wellnessCheckIns: StateFlow<Map<String, DailyWellnessCheckIn>> = _wellnessCheckIns.asStateFlow()

    private val _workspaceListViewModes = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    val workspaceListViewModes: StateFlow<Map<String, Boolean>> = _workspaceListViewModes.asStateFlow()

    private val _experimentalFridgeEnabled = MutableStateFlow(false)
    val experimentalFridgeEnabled: StateFlow<Boolean> = _experimentalFridgeEnabled.asStateFlow()

    private val _onboardingCompleted = MutableStateFlow(true)
    val onboardingCompleted: StateFlow<Boolean> = _onboardingCompleted.asStateFlow()

    private val _shouldAutoShowOnboarding = MutableStateFlow(false)
    val shouldAutoShowOnboarding: StateFlow<Boolean> = _shouldAutoShowOnboarding.asStateFlow()

    private val _fridgePostIts = MutableStateFlow(FridgePostItsData())
    val fridgePostIts: StateFlow<FridgePostItsData> = _fridgePostIts.asStateFlow()

    private val _deskPillars = MutableStateFlow<List<DeskPillar>>(emptyList())
    val deskPillars: StateFlow<List<DeskPillar>> = _deskPillars.asStateFlow()

    private val _portfolioSnapshot = MutableStateFlow(PortfolioSnapshot())
    val portfolioSnapshot: StateFlow<PortfolioSnapshot> = _portfolioSnapshot.asStateFlow()

    private val _deskSectorReports = MutableStateFlow<List<DeskSectorReport>>(emptyList())
    val deskSectorReports: StateFlow<List<DeskSectorReport>> = _deskSectorReports.asStateFlow()

    private val _isPortfolioRefreshing = MutableStateFlow(false)
    val isPortfolioRefreshing: StateFlow<Boolean> = _isPortfolioRefreshing.asStateFlow()

    private val portfolioRefreshMutex = Mutex()
    private val deskSectorReporter =
        com.example.mark2.domain.DeskSectorReporter(MarkConfig.DESK_SECTOR_REPORTS_JSON)

    private val _stationSitreps = MutableStateFlow<List<StationSitrep>>(emptyList())
    val stationSitreps: StateFlow<List<StationSitrep>> = _stationSitreps.asStateFlow()

    private val _persistentTrackers = MutableStateFlow<List<PersistentTrackerItem>>(emptyList())
    val persistentTrackers: StateFlow<List<PersistentTrackerItem>> = _persistentTrackers.asStateFlow()

    private val _odysseusProfile = MutableStateFlow(OdysseusProfile())
    val odysseusProfile: StateFlow<OdysseusProfile> = _odysseusProfile.asStateFlow()

    private val _editorialQueue = MutableStateFlow<List<EditorialQueueItem>>(emptyList())
    val editorialQueue: StateFlow<List<EditorialQueueItem>> = _editorialQueue.asStateFlow()

    private val _athleticsLogEntries = MutableStateFlow<List<String>>(emptyList())
    val athleticsLogEntries: StateFlow<List<String>> = _athleticsLogEntries.asStateFlow()

    private val _projectNotes = MutableStateFlow<List<File>>(emptyList())
    val projectNotes: StateFlow<List<File>> = _projectNotes.asStateFlow()

    private val _odysseusBriefs = MutableStateFlow<List<File>>(emptyList())
    val odysseusBriefs: StateFlow<List<File>> = _odysseusBriefs.asStateFlow()

    private val _groceryRunTodayDate = MutableStateFlow<String?>(null)
    val groceryRunTodayDate: StateFlow<String?> = _groceryRunTodayDate.asStateFlow()

    fun setGroceryRunToday(logicalDateIso: String, enabled: Boolean) {
        _groceryRunTodayDate.value = if (enabled) logicalDateIso else null
    }

    private val _calendarEvents = MutableStateFlow<List<CalendarEventItem>>(emptyList())
    val calendarEvents: StateFlow<List<CalendarEventItem>> = _calendarEvents.asStateFlow()

    private val _deviceCalendarEvents = MutableStateFlow<List<DeviceCalendarEvent>>(emptyList())
    val deviceCalendarEvents: StateFlow<List<DeviceCalendarEvent>> = _deviceCalendarEvents.asStateFlow()

    private val _availableCalendars = MutableStateFlow<List<DeviceCalendarInfo>>(emptyList())
    val availableCalendars: StateFlow<List<DeviceCalendarInfo>> = _availableCalendars.asStateFlow()

    private val _sparks = MutableStateFlow<List<SparkItem>>(emptyList())
    val sparks: StateFlow<List<SparkItem>> = _sparks.asStateFlow()

    private val _preferences = MutableStateFlow(MarkPreferences())
    val preferences: StateFlow<MarkPreferences> = _preferences.asStateFlow()

    val searchApiKeys: StateFlow<SearchApiKeys> = MarkSecretStore.searchKeys

    private val _chatSessions = MutableStateFlow<List<ChatSession>>(emptyList())
    val chatSessions: StateFlow<List<ChatSession>> = _chatSessions.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>(
        com.example.mark2.domain.MarkStation.MAIN.sessionFileName
    )
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    private val _recentSession = MutableStateFlow<List<SessionTurn>>(emptyList())
    val recentSession: StateFlow<List<SessionTurn>> = _recentSession.asStateFlow()

    private val _activeStation = MutableStateFlow(com.example.mark2.domain.MarkStation.MAIN)
    val activeStation: StateFlow<com.example.mark2.domain.MarkStation> = _activeStation.asStateFlow()

    private val _markSoul = MutableStateFlow("")
    val markSoul: StateFlow<String> = _markSoul.asStateFlow()

    private val _mealPlan = MutableStateFlow("")
    val mealPlan: StateFlow<String> = _mealPlan.asStateFlow()

    private val _householdInventory = MutableStateFlow<List<MarkdownListItem>>(emptyList())
    val householdInventory: StateFlow<List<MarkdownListItem>> = _householdInventory.asStateFlow()

    private val _zonedInventory = MutableStateFlow<List<InventoryZoneItem>>(emptyList())
    val zonedInventory: StateFlow<List<InventoryZoneItem>> = _zonedInventory.asStateFlow()

    private val _storeGroupedGroceries = MutableStateFlow<List<StoreGroupedGroceryItem>>(emptyList())
    val storeGroupedGroceries: StateFlow<List<StoreGroupedGroceryItem>> = _storeGroupedGroceries.asStateFlow()

    private val _interactionLedger = MutableStateFlow<List<String>>(emptyList())
    val interactionLedger: StateFlow<List<String>> = _interactionLedger.asStateFlow()

    private val _recentMutations = MutableStateFlow(emptyMap<String, Long>())
    val recentMutations = _recentMutations.asStateFlow()

    fun recordFileMutation(relativePath: String) {
        val updated = _recentMutations.value.toMutableMap()
        updated[relativePath] = System.currentTimeMillis()
        _recentMutations.value = updated
    }

    fun logCrossAppInteraction(surface: String, summary: String) {
        val stamp = SimpleDateFormat("EEE h:mm a", Locale.US).format(Date())
        val entry = "[$stamp | $surface] ${summary.replace("\n", " ").take(140)}"
        _interactionLedger.value = (_interactionLedger.value + entry).takeLast(6)
    }

    private val startupInitiated = AtomicBoolean(false)
    private val initialLoadComplete = CompletableDeferred<Unit>()
    internal var onRestoredFilesReloaded: ((List<File>) -> Unit)? = null
    @Volatile
    private var observersStarted = false

    @Suppress("DEPRECATION")
    private val vaultObserver by lazy {
        object : FileObserver(MarkConfig.VAULT_ROOT.absolutePath, MODIFY or CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == null || path.startsWith(".") || path.contains(".sync-conflict-", true)) return
                scope.launch {
                    when (path) {
                        "active_tasks.json" -> reloadTasks()
                        "Recurring_Chores.json" -> reloadChores()
                        "Habits.json" -> reloadHabits()
                        "ai_followups.json" -> reloadFollowups()
                        "calendar_events.json" -> reloadCalendarEvents()
                        "synapse_sparks.json" -> reloadSparks()
                        "mark_preferences.json" -> reloadPreferences()
                        "recent_session.json" -> { /* deprecated */ }
                        "chat_sessions.json" -> reloadChatSessions()
                        "Grocery_List.md" -> reloadGroceries()
                        "Meal_Plan.md" -> reloadMealPlan()
                        "Household_Inventory.md" -> reloadInventory()
                        "Work_Schedule.md" -> reloadWorkSchedule()
                        "Mark_Soul.md", "User_Information.md", "Preferences.md" -> reloadMarkSoul()
                        "proposals.json" -> reloadProposals()
                        "prep_artifacts.json" -> reloadArtifacts()
                        "active_memory.json" -> reloadActiveMemories()
                        "entity_cards.json" -> reloadEntityCards()
                        "memory_conflicts.json" -> reloadMemoryConflicts()
                        "today_board_manifest.json" -> reloadTodayBoardManifest()
                        "greeting_playbook.json" -> reloadGreetingPlaybook()
                        "health_snapshot.json" -> reloadHealthSnapshot()
                        "coach_suggestions.json" -> reloadCoachSuggestions()
                        "coach_telemetry.json" -> reloadCoachTelemetry()
                        "station_sitreps.json" -> reloadStationSitreps()
                        "persistent_trackers.json" -> reloadPersistentTrackers()
                        "odysseus_profile.json" -> reloadOdysseusProfile()
                        "editorial_queue.json" -> reloadEditorialQueue()
                        "Athletics_Log.md" -> reloadAthleticsLog()
                    }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private val lifeAdminObserver by lazy {
        object : FileObserver(MarkConfig.FOLDER_LIFE_ADMIN.absolutePath, MODIFY or CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path.equals("Athletics_Log.md", ignoreCase = true)) {
                    scope.launch { reloadAthleticsLog() }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private val projectsObserver by lazy {
        object : FileObserver(MarkConfig.FOLDER_PROJECTS.absolutePath, CLOSE_WRITE or MOVED_TO or DELETE) {
            override fun onEvent(event: Int, path: String?) {
                if (path != null && path.endsWith(".md", ignoreCase = true)) {
                    scope.launch { reloadProjectNotes() }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private val libraryObserver by lazy {
        object : FileObserver(MarkConfig.FOLDER_LIBRARY.absolutePath, CLOSE_WRITE or MOVED_TO or DELETE) {
            override fun onEvent(event: Int, path: String?) {
                if (path != null && path.startsWith("Odysseus_", ignoreCase = true) && path.endsWith(".md", ignoreCase = true)) {
                    scope.launch { reloadOdysseusBriefs() }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private val sessionsObserver by lazy {
        object : FileObserver(MarkConfig.SESSIONS_DIR.absolutePath, CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == "chat_sessions.json") {
                    scope.launch { reloadChatSessions() }
                }
            }
        }
    }

    @Suppress("DEPRECATION")
    private val stateDirObserver by lazy {
        object : FileObserver(MarkConfig.STATE_DIR.absolutePath, CLOSE_WRITE or MOVED_TO) {
            override fun onEvent(event: Int, path: String?) {
                if (path == null || path.startsWith(".") || path.endsWith(".bak", ignoreCase = true)) return
                scope.launch {
                    when (path) {
                        "wellness_checkins.json" -> reloadWellnessCheckIns()
                        "workspace_ui_state.json" -> reloadWorkspaceUiState()
                        "fridge_postits.json" -> reloadFridgePostIts()
                        "desk_pillars.json" -> reloadDeskPillars()
                        "portfolio.json" -> reloadPortfolioSnapshot()
                        "desk_sector_reports.json" -> reloadDeskSectorReports()
                    }
                }
            }
        }
    }

    private fun hasExternalStorageAccess(): Boolean =
        runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)

    private fun stopFileObservers() {
        if (!observersStarted) return
        observersStarted = false
        runCatching { vaultObserver.stopWatching() }
        runCatching { sessionsObserver.stopWatching() }
        runCatching { lifeAdminObserver.stopWatching() }
        runCatching { projectsObserver.stopWatching() }
        runCatching { libraryObserver.stopWatching() }
        runCatching { stateDirObserver.stopWatching() }
    }

    private fun restartFileObservers() {
        if (!watchFiles) return
        stopFileObservers()
        runCatching { vaultObserver.startWatching() }
        runCatching { sessionsObserver.startWatching() }
        runCatching { lifeAdminObserver.startWatching() }
        runCatching { projectsObserver.startWatching() }
        runCatching { libraryObserver.startWatching() }
        runCatching { stateDirObserver.startWatching() }
        observersStarted = true
    }

    init {
        // Bind WebSearchClient Offline Hard-Gate to live preferences before any network call
        com.example.mark2.domain.WebSearchClient.offlineGateProvider = { _preferences.value.offlineHardGate }
        // Hydrate encrypted app-private API keys immediately (does not require external storage permission)
        appContext?.let { ctx ->
            scope.launch(Dispatchers.IO) {
                runCatching { MarkSecretStore.loadSearchKeys(ctx) }
            }
        }
        if (hasExternalStorageAccess()) {
            onStoragePermissionGranted()
        }
    }

    /**
     * Deterministically awaits completion of the initial disk reload once external storage
     * permission is available. Safe to call repeatedly from background workers or Activity startup.
     */
    suspend fun awaitInitialized() {
        if (!hasExternalStorageAccess()) return
        if (!startupInitiated.get()) {
            onStoragePermissionGranted()
        }
        initialLoadComplete.await()
    }

    /**
     * Safely initializes vault directories, runs startup migrations/reloads once, and restarts all 6
     * [FileObserver]s (when [watchFiles] is enabled) once [Environment.isExternalStorageManager] is granted.
     */
    fun onStoragePermissionGranted() {
        if (!hasExternalStorageAccess()) return
        if (!startupInitiated.compareAndSet(false, true)) return
        MarkConfig.ensureDirectoriesExist()
        // Hydrate chat sessions synchronously first so cold-start notification taps never see an empty list
        reloadChatSessions()
        seedAgentStations()

        scope.launch {
            try {
                appContext?.let { ctx ->
                    runCatching { MarkSecretStore.loadSearchKeys(ctx) }
                }
                VaultListRotator.runFullSweep(forceClearChecked = false)
                repairAndSanitizeVaultOnStartup()
                reloadPreferences()
                reloadTasks()
                reloadChores()
                reloadHabits()
                reloadFollowups()
                reloadCalendarEvents()
                syncAndroidCalendar()
                reloadSparks()
                reloadChatSessions()
                seedAgentStations()
                reloadGroceries()
                reloadMealPlan()
                reloadInventory()
                reloadWorkSchedule()
                reloadMarkSoul()
                reloadProposals()
                reloadArtifacts()
                reloadActiveMemories()
                reloadEntityCards()
                reloadMemoryConflicts()
                refreshSyncConflicts()
                reloadTodayBoardManifest()
                reloadGreetingPlaybook()
                reloadHealthSnapshot()
                reloadCoachSuggestions()
                reloadCoachTelemetry()
                reloadWellnessCheckIns()
                reloadWorkspaceUiState()
                reloadFridgePostIts()
                reloadDeskPillars()
                evaluateOnboardingAutoTrigger()
                reloadPortfolioSnapshot()
                reloadDeskSectorReports()
                reloadStationSitreps()
                reloadPersistentTrackers()
                reloadOdysseusProfile()
                reloadEditorialQueue()
                reloadAthleticsLog()
                reloadProjectNotes()
                reloadOdysseusBriefs()
                runIsoWeekRolloverIfNeeded()
                refreshHorizonRadar(notifyNewMilestones = false)
                runCatching {
                    com.example.mark2.domain.CoachTelemetryAggregator.refresh(this@VaultRepository)
                    com.example.mark2.domain.Planner(this@VaultRepository).compileStationSitreps(LocalDate.now())
                }

                appContext?.let { ctx ->
                    com.example.mark2.domain.SleepTimeWorker.scheduleIdleCompute(ctx)
                    com.example.mark2.core.MarkCronScheduler.ensureDefaultJobsAndArm(
                        ctx,
                        _workSchedule.value,
                        _scheduleOverrides.value
                    )
                    com.example.mark2.worker.OdysseusNightlyWorker.scheduleNightlyBrief(ctx)
                    // Clear any stale/poisoned Odysseus research state on startup without launching background search.
                    com.example.mark2.domain.OdysseusEngine.clearStaleStartupState()
                }

                val existingFollowups = _followups.value
                if (existingFollowups.isNotEmpty()) {
                    existingFollowups.forEach { item ->
                        createFollowupChatSession(
                            title = item.relatedTask.ifBlank { "Follow-up" }.take(30),
                            openingQuestion = item.question,
                            referenceContext = "Task: ${item.relatedTask} | Kind: ${item.kind} | Source: ${item.source}"
                        )
                    }
                    _followups.value = emptyList()
                    if (MarkConfig.FOLLOWUPS_JSON.exists()) {
                        VaultFileStore.atomicWriteText(MarkConfig.FOLLOWUPS_JSON, "[]")
                    }
                }
            } finally {
                initialLoadComplete.complete(Unit)
            }
        }
        restartFileObservers()
    }

    // --- READERS ---

    private fun reloadTasks() {
        _activeTasks.value = loadJsonListSafe(MarkConfig.ACTIVE_TASKS_JSON)
    }

    private fun reloadChores() {
        _chores.value = loadJsonListSafe(MarkConfig.CHORES_JSON)
    }

    private fun reloadHabits() {
        val loaded = loadJsonListSafe<HabitItem>(MarkConfig.HABITS_JSON)
        val (rolled, changed) = applyIsoWeekRolloverToHabits(loaded)
        _habits.value = rolled
        if (changed) {
            saveJsonSafe(MarkConfig.HABITS_JSON, rolled)
        }
    }

    private fun reloadFollowups() {
        _followups.value = loadJsonListSafe(MarkConfig.FOLLOWUPS_JSON)
    }

    private fun reloadCalendarEvents(file: File = MarkConfig.CALENDAR_JSON) {
        _calendarEvents.value = loadJsonListSafe(file)
    }

    /**
     * Immediately reloads in-memory StateFlows for files restored by [com.example.mark2.domain.VaultUndoManager]
     * so UI reflects 1-Tap Undo even before any asynchronous [FileObserver] callback lands.
     */
    fun reloadRestoredFiles(files: List<File>) {
        if (files.isEmpty()) return
        files.forEach { file ->
            val parentName = file.parentFile?.name
            when {
                parentName == MarkConfig.FOLDER_PROJECTS.name && file.name.endsWith(".md", ignoreCase = true) ->
                    reloadProjectNotes()
                parentName == MarkConfig.FOLDER_LIBRARY.name &&
                    file.name.startsWith("Odysseus_", ignoreCase = true) &&
                    file.name.endsWith(".md", ignoreCase = true) ->
                    reloadOdysseusBriefs()
                parentName == MarkConfig.FOLDER_ARTIFACTS.name ->
                    reloadArtifacts()
                parentName == MarkConfig.STATE_DIR.name -> scope.launch {
                    when (file.name) {
                        "wellness_checkins.json" -> reloadWellnessCheckIns()
                        "workspace_ui_state.json" -> reloadWorkspaceUiState()
                        "fridge_postits.json" -> reloadFridgePostIts()
                        "desk_pillars.json" -> reloadDeskPillars()
                        "portfolio.json" -> reloadPortfolioSnapshot()
                        "desk_sector_reports.json" -> reloadDeskSectorReports()
                    }
                }
                else -> when (file.name) {
                    "active_tasks.json" -> reloadTasks()
                    "Recurring_Chores.json" -> reloadChores()
                    "Habits.json" -> reloadHabits()
                    "ai_followups.json" -> reloadFollowups()
                    "calendar_events.json" -> reloadCalendarEvents(file)
                    "synapse_sparks.json" -> reloadSparks()
                    "mark_preferences.json" -> scope.launch { reloadPreferences() }
                    "chat_sessions.json" -> reloadChatSessions()
                    "Grocery_List.md" -> reloadGroceries()
                    "Meal_Plan.md" -> reloadMealPlan()
                    "Household_Inventory.md" -> reloadInventory()
                    "Work_Schedule.md" -> reloadWorkSchedule()
                    "Mark_Soul.md", "User_Information.md", "Preferences.md" -> reloadMarkSoul()
                    "proposals.json" -> reloadProposals()
                    "prep_artifacts.json" -> reloadArtifacts()
                    "active_memory.json" -> reloadActiveMemories()
                    "entity_cards.json" -> reloadEntityCards()
                    "memory_conflicts.json" -> reloadMemoryConflicts()
                    "today_board_manifest.json" -> reloadTodayBoardManifest()
                    "greeting_playbook.json" -> reloadGreetingPlaybook()
                    "health_snapshot.json" -> reloadHealthSnapshot()
                    "coach_suggestions.json" -> reloadCoachSuggestions()
                    "coach_telemetry.json" -> reloadCoachTelemetry()
                    "station_sitreps.json" -> reloadStationSitreps()
                    "persistent_trackers.json" -> reloadPersistentTrackers()
                    "odysseus_profile.json" -> reloadOdysseusProfile()
                    "editorial_queue.json" -> reloadEditorialQueue()
                    "Athletics_Log.md" -> reloadAthleticsLog()
                }
            }
        }
        onRestoredFilesReloaded?.invoke(files)
    }

    private fun reloadSparks() {
        _sparks.value = loadJsonListSafe(MarkConfig.SPARKS_JSON)
    }

    /**
     * Reads chat sessions straight from disk (with legacy root migration).
     * Must always be called under chatSessionsLock.
     */
    private fun readChatSessionsFromDiskLocked(): MutableList<ChatSession> {
        val primaryFile = MarkConfig.CHAT_SESSIONS_JSON
        val legacyRootFile = File(MarkConfig.VAULT_ROOT, "chat_sessions.json")
        primaryFile.parentFile?.mkdirs()

        if ((!primaryFile.exists() || primaryFile.length() <= 4L) &&
            legacyRootFile.exists() && legacyRootFile.length() > 4L
        ) {
            val legacyRaw = VaultFileStore.readTextSafe(legacyRootFile)
            if (legacyRaw.isNotBlank()) {
                VaultFileStore.atomicWriteText(primaryFile, legacyRaw, allowShrinkToEmpty = false)
            }
        }
        val loaded = loadJsonListSafe<ChatSession>(primaryFile).ifEmpty {
            if (legacyRootFile.exists()) loadJsonListSafe(legacyRootFile) else emptyList()
        }
        return loaded.toMutableList()
    }

    private fun reloadChatSessions() {
        synchronized(chatSessionsLock) {
            val loaded = readChatSessionsFromDiskLocked()
            if (loaded.isNotEmpty() || _chatSessions.value.isEmpty()) {
                updateChatSessionsState(loaded)
            }
        }
    }

    /**
     * Disk-first atomic chat session mutator:
     * 1. Locks chatSessionsLock so UI taps and background workers never collide.
     * 2. Reads the latest sessions directly off disk before applying transform.
     * 3. Refuses to overwrite a non-empty message history with 0-turn shells unless allowMessageDrop = true.
     * 4. Atomically swaps sessions/chat_sessions.json via VaultFileStore.
     */
    private fun mutateChatSessions(
        allowMessageDrop: Boolean = false,
        transform: (MutableList<ChatSession>) -> Boolean
    ) {
        synchronized(chatSessionsLock) {
            val diskSessions = readChatSessionsFromDiskLocked()
            val working = if (diskSessions.isNotEmpty()) {
                diskSessions
            } else {
                _chatSessions.value.toMutableList()
            }
            val diskTurnCount = diskSessions.sumOf { it.turns.size }

            val changed = transform(working)
            if (!changed) {
                if (working.isNotEmpty()) updateChatSessionsState(working)
                return
            }

            val newTurnCount = working.sumOf { it.turns.size }
            if (!allowMessageDrop && diskTurnCount > 0 && newTurnCount < diskTurnCount) {
                // Guardrail: never silently drop existing conversation turns
                updateChatSessionsState(diskSessions)
                return
            }

            updateChatSessionsState(working)
            val encoded = json.encodeToString(working.toList())
            VaultFileStore.atomicWriteText(
                file = MarkConfig.CHAT_SESSIONS_JSON,
                content = encoded,
                allowShrinkToEmpty = allowMessageDrop
            )
        }
    }

    private fun updateChatSessionsState(sessions: List<ChatSession>) {
        val sorted = sessions.sortedWith(
            compareByDescending<ChatSession> { it.unreadCount > 0 }
                .thenByDescending { it.isPinned }
                .thenByDescending { it.updatedAt }
        )
        _chatSessions.value = sorted

        val activeId = _activeSessionId.value
        if (activeId == null) {
            _recentSession.value = emptyList()
        } else {
            val activeSession = sorted.find { it.id == activeId }
            _recentSession.value = activeSession?.turns?.takeLast(6) ?: emptyList()
        }
    }

    private fun resolveStationForSession(sessionId: String?, kind: String? = null): com.example.mark2.domain.MarkStation {
        if (sessionId.isNullOrBlank()) return com.example.mark2.domain.MarkStation.MAIN
        val direct = com.example.mark2.domain.MarkStation.activeStations.firstOrNull { it.sessionFileName == sessionId }
        if (direct != null) return direct
        if (sessionId.startsWith("odysseus_") || kind.equals("odysseus", ignoreCase = true)) {
            return com.example.mark2.domain.MarkStation.ODYSSEUS
        }
        return com.example.mark2.domain.MarkStation.MAIN
    }

    private fun seedAgentStations() {
        mutateChatSessions { currentSessions ->
            var changed = false

            // Migrate legacy station_tasker.json turns into Mark (Ops) and drop the stale shell
            val legacyTaskerIdx = currentSessions.indexOfFirst { it.id == "station_tasker.json" }
            if (legacyTaskerIdx != -1) {
                val legacyTasker = currentSessions.removeAt(legacyTaskerIdx)
                val mainIdx = currentSessions.indexOfFirst { it.id == com.example.mark2.domain.MarkStation.MAIN.sessionFileName }
                if (legacyTasker.turns.isNotEmpty()) {
                    if (mainIdx != -1) {
                        val mergedTurns = (currentSessions[mainIdx].turns + legacyTasker.turns)
                            .sortedBy { it.timestamp }
                        currentSessions[mainIdx] = currentSessions[mainIdx].copy(turns = mergedTurns)
                    } else {
                        currentSessions.add(
                            legacyTasker.copy(
                                id = com.example.mark2.domain.MarkStation.MAIN.sessionFileName,
                                title = com.example.mark2.domain.MarkStation.MAIN.title,
                                kind = "station"
                            )
                        )
                    }
                }
                changed = true
            }

            // Ensure all active stations exist with up-to-date titles
            com.example.mark2.domain.MarkStation.activeStations.forEach { station ->
                val idx = currentSessions.indexOfFirst { it.id == station.sessionFileName }
                if (idx == -1) {
                    currentSessions.add(
                        ChatSession(
                            id = station.sessionFileName,
                            title = station.title,
                            kind = "station",
                            updatedAt = System.currentTimeMillis()
                        )
                    )
                    changed = true
                } else {
                    val existing = currentSessions[idx]
                    if (existing.kind != "station" || existing.title != station.title) {
                        currentSessions[idx] = existing.copy(kind = "station", title = station.title)
                        changed = true
                    }
                }
            }
            changed
        }

        // Guarantee fresh launch never lands on an unpinned null session
        val currentActive = _activeSessionId.value
        if (currentActive.isNullOrBlank() || currentActive == "station_tasker.json") {
            selectStation(com.example.mark2.domain.MarkStation.MAIN)
        }
    }

    private fun buildDeterministicChatTitle(userText: String): String {
        val cleaned = userText
            .replace(Regex("^(hey|hi|hello|yo|mark|please|can you|could you|help me|i need to)\\b[,\\s]*", RegexOption.IGNORE_CASE), "")
            .replace(Regex("[^a-zA-Z0-9\\s'-]"), " ")
            .trim()
        val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }.take(5)
        if (words.isEmpty()) return "New Chat"
        return words.joinToString(" ") { w ->
            w.replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.US) else it.toString() }
        }.take(42)
    }

    private suspend fun reloadPreferences() {
        if (!MarkConfig.PREFERENCES_JSON.exists()) {
            val isTablet = Build.MODEL.contains("SM-X", ignoreCase = true) ||
                    Build.MODEL.contains("Tab", ignoreCase = true)
            val initial = MarkPreferences(
                powerMode = if (isTablet) "QUALITY" else "PERFORMANCE",
                embedModel = if (isTablet) MarkConfig.TABLET_EMBED_MODEL else MarkConfig.PHONE_EMBED_MODEL
            )
            _preferences.value = initial
            savePreferences(initial)
            return
        }
        try {
            val raw = VaultFileStore.readTextSafe(MarkConfig.PREFERENCES_JSON)
            if (raw.isNotBlank()) {
                val decoded: MarkPreferences = json.decodeFromString(raw)
                _preferences.value = decoded

                // One-time migration: move legacy plaintext API keys into encrypted MarkSecretStore
                // and strip them from mark_preferences.json atomically.
                val legacyObj = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                val legacyFirecrawl = legacyObj?.get("firecrawl_api_key")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val legacyTavily = legacyObj?.get("tavily_api_key")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                val legacyExa = legacyObj?.get("exa_api_key")?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (legacyFirecrawl.isNotBlank() || legacyTavily.isNotBlank() || legacyExa.isNotBlank()) {
                    val ctx = appContext
                    if (ctx != null) {
                        val existing = runCatching { MarkSecretStore.loadSearchKeys(ctx) }
                            .getOrDefault(MarkSecretStore.searchKeys.value)
                        val migrated = runCatching {
                            MarkSecretStore.saveSearchKeys(
                                context = ctx,
                                firecrawl = existing.firecrawl.ifBlank { legacyFirecrawl },
                                tavily = existing.tavily.ifBlank { legacyTavily },
                                exa = existing.exa.ifBlank { legacyExa }
                            )
                            true
                        }.getOrDefault(false)
                        if (migrated) {
                            VaultFileStore.atomicWriteText(
                                MarkConfig.PREFERENCES_JSON,
                                json.encodeToString(decoded)
                            )
                        }
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun reloadGroceries() {
        _groceries.value = parseMarkdownChecklist(MarkConfig.GROCERY_FILE)

        val file = MarkConfig.GROCERY_FILE
        if (!file.exists()) return

        val lines = VaultFileStore.readTextSafe(file).lines()
        val storeItems = mutableListOf<StoreGroupedGroceryItem>()
        var currentStore = "General"
        var hasHeaders = false

        for (line in lines) {
            val h2Match = Regex("^##\\s+(.+)$").find(line)
            if (h2Match != null) {
                currentStore = h2Match.groupValues[1].trim()
                hasHeaders = true
                continue
            }
            val match = Regex("^\\s*-\\s*\\[([ xX])\\]\\s*(.+)$").find(line)
            if (match != null) {
                val isChecked = match.groupValues[1].equals("x", ignoreCase = true)
                val text = match.groupValues[2].trim()
                storeItems.add(StoreGroupedGroceryItem(name = text, store = currentStore, checked = isChecked))
            }
        }

        if (!hasHeaders && storeItems.isNotEmpty()) {
            val prefs = _preferences.value.groceryPreferences
            val updatedStoreItems = storeItems.map { item ->
                val lowerName = item.name.lowercase()
                val pref = prefs.find { lowerName.contains(it.keyword.lowercase()) }
                val inferredStore = pref?.preferredStore?.ifBlank { "Unassigned" } ?: "Unassigned"
                item.copy(store = inferredStore)
            }
            _storeGroupedGroceries.value = updatedStoreItems

            val stores = updatedStoreItems.groupBy { it.store }
            val newContent = buildString {
                appendLine("# Grocery List")
                stores.forEach { (store, items) ->
                    appendLine()
                    appendLine("## $store")
                    items.forEach {
                        val box = if (it.checked) "[x]" else "[ ]"
                        appendLine("- $box ${it.name}")
                    }
                }
            }
            VaultFileStore.atomicWriteText(file, newContent)
        } else {
            _storeGroupedGroceries.value = storeItems
        }
    }

    private fun reloadMealPlan() {
        _mealPlan.value = if (MarkConfig.MEALS_FILE.exists()) {
            VaultFileStore.readTextSafe(MarkConfig.MEALS_FILE).trim()
        } else ""
    }

    private fun reloadInventory() {
        _householdInventory.value = parseMarkdownChecklist(MarkConfig.INVENTORY_FILE)

        val file = MarkConfig.INVENTORY_FILE
        if (!file.exists()) return

        val lines = VaultFileStore.readTextSafe(file).lines()
        val zonedItems = mutableListOf<InventoryZoneItem>()
        var currentZone = "Pantry"
        var hasHeaders = false
        val zoneCounts = mutableMapOf<String, Int>()

        for (line in lines) {
            val h2Match = Regex("^##\\s+(.+)$").find(line)
            if (h2Match != null) {
                currentZone = h2Match.groupValues[1].trim()
                hasHeaders = true
                continue
            }
            val match = Regex("^\\s*-\\s*\\[([ xX])\\]\\s*(.+)$").find(line)
            if (match != null) {
                val isChecked = match.groupValues[1].equals("x", ignoreCase = true)
                val text = match.groupValues[2].trim()
                val occurrenceIndex = zoneCounts.getOrDefault(currentZone, 0)
                zoneCounts[currentZone] = occurrenceIndex + 1
                val id = "${currentZone.lowercase()}|${text.lowercase()}|$occurrenceIndex"
                zonedItems.add(InventoryZoneItem(id = id, name = text, zone = currentZone, checked = isChecked))
            }
        }

        if (!hasHeaders && zonedItems.isNotEmpty()) {
            val updatedZonedItems = zonedItems.map { item ->
                val lower = item.name.lowercase()
                val inferredZone = when {
                    lower.contains("frozen") || lower.contains("ice") -> "Freezer"
                    listOf("meat", "chicken", "milk", "dairy", "cheese", "egg", "produce", "pepper", "jalapeno", "sauce", "cooked").any { lower.contains(it) } -> "Refrigerator"
                    else -> "Pantry"
                }
                item.copy(zone = inferredZone)
            }
            _zonedInventory.value = updatedZonedItems

            val refrigerator = updatedZonedItems.filter { it.zone.equals("Refrigerator", ignoreCase = true) }
            val freezer = updatedZonedItems.filter { it.zone.equals("Freezer", ignoreCase = true) }
            val pantry = updatedZonedItems.filter { it.zone.equals("Pantry", ignoreCase = true) }

            val newContent = buildString {
                appendLine("# Household Inventory")
                appendLine()
                appendLine("## Refrigerator")
                refrigerator.forEach {
                    val box = if (it.checked) "[x]" else "[ ]"
                    appendLine("- $box ${it.name}")
                }
                appendLine()
                appendLine("## Freezer")
                freezer.forEach {
                    val box = if (it.checked) "[x]" else "[ ]"
                    appendLine("- $box ${it.name}")
                }
                appendLine()
                appendLine("## Pantry")
                pantry.forEach {
                    val box = if (it.checked) "[x]" else "[ ]"
                    appendLine("- $box ${it.name}")
                }
            }
            VaultFileStore.atomicWriteText(file, newContent)
        } else {
            _zonedInventory.value = zonedItems
        }
    }

    private fun reloadWorkSchedule() {
        val parsedSched = mutableMapOf(
            "Mon" to "Off", "Tue" to "Off", "Wed" to "Off",
            "Thu" to "Off", "Fri" to "Off", "Sat" to "Off", "Sun" to "Off"
        )
        val parsedOverrides = mutableMapOf<String, String>()

        if (!MarkConfig.SCHEDULE_FILE.exists()) {
            _workSchedule.value = parsedSched
            _scheduleOverrides.value = parsedOverrides
            return
        }

        try {
            val lines = VaultFileStore.readTextSafe(MarkConfig.SCHEDULE_FILE).lines()
            val days = listOf(
                "Monday" to "Mon", "Tuesday" to "Tue", "Wednesday" to "Wed",
                "Thursday" to "Thu", "Friday" to "Fri", "Saturday" to "Sat", "Sunday" to "Sun",
                "Mon" to "Mon", "Tue" to "Tue", "Wed" to "Wed",
                "Thu" to "Thu", "Fri" to "Fri", "Sat" to "Sat", "Sun" to "Sun"
            )
            for (line in lines) {
                if (!line.contains(":")) continue
                val keyPart = line.substringBefore(":").trim()
                val valStr = line.substringAfter(":").trim()
                if (valStr.isEmpty()) continue

                val overrideDates = extractOverrideDates(keyPart)
                if (overrideDates.isNotEmpty()) {
                    overrideDates.forEach { d -> parsedOverrides[d.toString()] = valStr }
                    continue
                }

                for ((token, short) in days) {
                    if (Regex("\\b$token\\b", RegexOption.IGNORE_CASE).containsMatchIn(keyPart)) {
                        parsedSched[short] = valStr
                        break
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        _workSchedule.value = parsedSched
        _scheduleOverrides.value = parsedOverrides
    }

    private fun extractOverrideDates(rawKey: String): List<LocalDate> {
        val today = LocalDate.now()
        val found = mutableListOf<LocalDate>()

        Regex("""(\d{4})-(\d{1,2})-(\d{1,2})""").findAll(rawKey).forEach { m ->
            runCatching {
                LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
            }.getOrNull()?.let { found.add(it) }
        }

        if (found.isEmpty()) {
            Regex("""(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?""").findAll(rawKey).forEach { m ->
                val month = m.groupValues[1].toIntOrNull() ?: return@forEach
                val day = m.groupValues[2].toIntOrNull() ?: return@forEach
                val yrStr = m.groupValues[3]
                val year = when {
                    yrStr.length == 4 -> yrStr.toInt()
                    yrStr.length == 2 -> 2000 + yrStr.toInt()
                    else -> inferNearestYear(month, day, today)
                }
                runCatching { LocalDate.of(year, month, day) }.getOrNull()?.let { found.add(it) }
            }
        }

        if (found.isEmpty()) {
            val monthMap = mapOf(
                "jan" to 1, "feb" to 2, "mar" to 3, "apr" to 4, "may" to 5, "jun" to 6,
                "jul" to 7, "aug" to 8, "sep" to 9, "oct" to 10, "nov" to 11, "dec" to 12
            )
            Regex(
                """\b(jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z]*\.?\s+(\d{1,2})(?:st|nd|rd|th)?(?:,?\s*(\d{4}))?\b""",
                RegexOption.IGNORE_CASE
            ).findAll(rawKey).forEach { m ->
                val month = monthMap[m.groupValues[1].lowercase(Locale.US)] ?: return@forEach
                val day = m.groupValues[2].toIntOrNull() ?: return@forEach
                val year = m.groupValues[3].toIntOrNull() ?: inferNearestYear(month, day, today)
                runCatching { LocalDate.of(year, month, day) }.getOrNull()?.let { found.add(it) }
            }
        }

        if (found.size == 2 && !found[1].isBefore(found[0])) {
            val expanded = mutableListOf<LocalDate>()
            var cursor = found[0]
            while (!cursor.isAfter(found[1]) && expanded.size < 14) {
                expanded.add(cursor)
                cursor = cursor.plusDays(1)
            }
            return expanded
        }
        return found
    }

    private fun inferNearestYear(month: Int, day: Int, today: LocalDate): Int {
        val thisYear = runCatching { LocalDate.of(today.year, month, day) }.getOrNull() ?: return today.year
        return if (thisYear.isBefore(today.minusMonths(6))) today.year + 1 else today.year
    }

    private fun reloadMarkSoul() {
        val candidates = listOf(
            MarkConfig.SOUL_FILE,
            File(MarkConfig.VAULT_ROOT, "10_System/Mark_Soul.md")
        )
        val found = candidates.firstOrNull { it.exists() }
        var soulText = if (found != null) VaultFileStore.readTextSafe(found).trim() else ""

        val userInfoFile = MarkConfig.USER_INFO_FILE
        if (userInfoFile.exists()) {
            val userInfoContent = VaultFileStore.readTextSafe(userInfoFile).trim()
            if (userInfoContent.isNotEmpty()) {
                soulText += "\n\n--- USER INFORMATION ---\n$userInfoContent"
            }
        }

        val prefFile = MarkConfig.PREFERENCES_FILE
        if (prefFile.exists()) {
            val prefContent = VaultFileStore.readTextSafe(prefFile).trim()
            if (prefContent.isNotEmpty()) {
                soulText += "\n\n--- LEARNED PREFERENCES ---\n$prefContent"
            }
        }

        _markSoul.value = soulText
    }

    private fun reloadProposals() {
        val file = MarkConfig.PROPOSALS_JSON
        _proposals.value = loadJsonListSafe(file)
    }

    private fun resolveArtifactFile(rawPath: String): File? {
        val trimmed = rawPath.trim()
        if (trimmed.isEmpty()) return null
        val artifactsRoot = MarkConfig.FOLDER_ARTIFACTS
        val rawFile = File(trimmed)
        if (rawFile.isAbsolute) {
            val canonicalRoot = runCatching { artifactsRoot.canonicalFile.toPath() }.getOrNull() ?: return null
            val canonicalTarget = runCatching { rawFile.canonicalFile.toPath() }.getOrNull() ?: return null
            if (!canonicalTarget.startsWith(canonicalRoot) || canonicalTarget == canonicalRoot) return null
            val rel = canonicalRoot.relativize(canonicalTarget).toString().replace('\\', '/')
            return VaultFileStore.resolveWithinRoot(artifactsRoot, rel)
        }
        val normalizedRel = trimmed.removePrefix("${artifactsRoot.name}/")
        return VaultFileStore.resolveWithinRoot(artifactsRoot, normalizedRel)
    }

    private fun reloadArtifacts() {
        val file = MarkConfig.PREP_ARTIFACTS_JSON
        val loaded = loadJsonListSafe<PrepArtifact>(file).map { artifact ->
            if (artifact.filePath.isNotBlank()) {
                val diskFile = resolveArtifactFile(artifact.filePath)
                if (diskFile != null && diskFile.exists() && diskFile.isFile) {
                    val diskHtml = VaultFileStore.readTextSafe(diskFile)
                    if (diskHtml.isNotBlank()) {
                        return@map artifact.copy(
                            artifactType = "WEB_APP",
                            htmlContent = diskHtml,
                            filePath = diskFile.absolutePath
                        )
                    }
                } else if (diskFile == null) {
                    return@map artifact.copy(filePath = "")
                }
            }
            artifact
        }
        _artifacts.value = loaded
    }

    private fun reloadHealthSnapshot() {
        val file = MarkConfig.HEALTH_SNAPSHOT_JSON
        if (!file.exists()) return
        val raw = VaultFileStore.readTextSafe(file).trim()
        if (raw.isBlank()) return
        runCatching { json.decodeFromString<HealthSnapshot>(raw) }
            .getOrNull()
            ?.let { _healthSnapshot.value = it }
    }

    private fun reloadCoachSuggestions() {
        _coachSuggestions.value = loadJsonListSafe(MarkConfig.COACH_SUGGESTIONS_JSON)
    }

    private fun reloadCoachTelemetry() {
        val file = MarkConfig.COACH_TELEMETRY_JSON
        if (!file.exists()) return
        val raw = VaultFileStore.readTextSafe(file).trim()
        if (raw.isBlank()) return
        runCatching { json.decodeFromString<CoachTelemetrySnapshot>(raw) }
            .getOrNull()
            ?.let { _coachTelemetry.value = it }
    }

    private fun reloadStationSitreps() {
        _stationSitreps.value = loadJsonListSafe(MarkConfig.STATION_SITREPS_JSON)
    }

    private fun reloadPersistentTrackers() {
        _persistentTrackers.value = loadJsonListSafe(MarkConfig.PERSISTENT_TRACKERS_JSON)
    }

    private fun reloadOdysseusProfile() {
        val file = MarkConfig.ODYSSEUS_PROFILE_JSON
        if (!file.exists()) return
        val raw = VaultFileStore.readTextSafe(file).trim()
        if (raw.isBlank()) return
        runCatching { json.decodeFromString<OdysseusProfile>(raw) }
            .getOrNull()
            ?.let { _odysseusProfile.value = it }
    }

    private fun reloadEditorialQueue() {
        _editorialQueue.value = loadJsonListSafe(MarkConfig.EDITORIAL_QUEUE_JSON)
    }

    fun loadAllActiveMemoriesRaw(): List<ActiveMemoryItem> =
        loadJsonListSafe(activeMemoryFile)

    private fun reloadActiveMemories() {
        val loaded = loadJsonListSafe<ActiveMemoryItem>(activeMemoryFile)
        val now = System.currentTimeMillis()
        val live = loaded.filterNot { it.isExpired(now) }
        _activeMemories.value = live
        if (live.size != loaded.size && activeMemoryFile.exists()) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    VaultFileStore.atomicWriteText(
                        file = activeMemoryFile,
                        content = json.encodeToString(live),
                        allowShrinkToEmpty = true
                    )
                }
            }
        }
    }

    private fun reloadEntityCards() {
        _entityCards.value = loadJsonListSafe(entityCardsFile)
    }

    private fun reloadMemoryConflicts() {
        _memoryConflicts.value = loadJsonListSafe(MarkConfig.MEMORY_CONFLICTS_JSON)
    }

    fun scanSyncConflicts(): List<File> {
        val archiveCleanupDir = File(MarkConfig.FOLDER_ARCHIVE, "Legacy_Cleanup").absolutePath
        val results = mutableListOf<File>()
        if (!MarkConfig.VAULT_ROOT.exists()) return emptyList()
        MarkConfig.VAULT_ROOT.walkTopDown()
            .onEnter { dir ->
                val name = dir.name
                !name.startsWith(".") &&
                    !dir.absolutePath.startsWith(archiveCleanupDir)
            }
            .forEach { f ->
                if (f.isFile && f.name.contains(".sync-conflict-", ignoreCase = true)) {
                    results.add(f)
                }
            }
        return results.sortedBy { it.absolutePath.lowercase(Locale.US) }
    }

    fun refreshSyncConflicts(): List<File> {
        val found = scanSyncConflicts()
        _syncConflicts.value = found
        return found
    }

    /**
     * Safe Vault Clean-Room Sweep:
     * Archives dead legacy files and Syncthing `.sync-conflict-*` copies into
     * `99_Archive/Legacy_Cleanup/` without ever hard-deleting user data.
     */
    fun runVaultHygieneSweep(): String {
        val cleanupDir = File(MarkConfig.FOLDER_ARCHIVE, "Legacy_Cleanup").apply { mkdirs() }
        var archivedCount = 0

        fun moveSafelyToCleanup(source: File, prefix: String = ""): Boolean {
            if (!source.exists()) return false
            val baseName = if (prefix.isNotBlank()) "${prefix}_${source.name}" else source.name
            var dest = File(cleanupDir, baseName)
            if (dest.exists()) {
                val stamp = System.currentTimeMillis()
                val nameNoExt = dest.nameWithoutExtension
                val ext = dest.extension
                dest = if (ext.isNotBlank()) {
                    File(cleanupDir, "${nameNoExt}_$stamp.$ext")
                } else {
                    File(cleanupDir, "${baseName}_$stamp")
                }
            }
            return runCatching {
                if (source.isDirectory) {
                    if (source.renameTo(dest)) {
                        true
                    } else {
                        source.copyRecursively(dest, overwrite = true) && source.deleteRecursively()
                    }
                } else {
                    if (source.renameTo(dest)) {
                        true
                    } else {
                        source.copyTo(dest, overwrite = true)
                        source.delete()
                    }
                }
            }.getOrDefault(false)
        }

        // Migrate legacy User_Profile.md once if User_Information.md does not exist yet
        val legacyProfile = File(MarkConfig.VAULT_ROOT, "User_Profile.md")
        if (legacyProfile.exists() && !MarkConfig.USER_INFO_FILE.exists()) {
            runCatching {
                val target = MarkConfig.USER_INFO_FILE
                target.parentFile?.mkdirs()
                VaultFileStore.atomicWriteText(target, VaultFileStore.readTextSafe(legacyProfile))
            }
        }

        // Archive dead legacy root files
        val legacyFiles = listOf(
            File(MarkConfig.VAULT_ROOT, "deletions.json"),
            File(MarkConfig.VAULT_ROOT, "review.json"),
            File(MarkConfig.VAULT_ROOT, "proposed_rules.json"),
            File(MarkConfig.VAULT_ROOT, "System_State.md"),
            legacyProfile
        )
        for (f in legacyFiles) {
            if (f.exists() && f.isFile && moveSafelyToCleanup(f)) {
                archivedCount++
            }
        }

        // Archive empty 98_Uncertain_Review/ directory if present and empty
        val legacyUncertainDir = File(MarkConfig.VAULT_ROOT, "98_Uncertain_Review")
        if (legacyUncertainDir.exists() && legacyUncertainDir.isDirectory) {
            val children = legacyUncertainDir.listFiles().orEmpty()
            if (children.isEmpty() && moveSafelyToCleanup(legacyUncertainDir)) {
                archivedCount++
            }
        }

        // Archive all *.sync-conflict-* files anywhere in the vault
        val conflicts = scanSyncConflicts()
        for (conflictFile in conflicts) {
            val relParent = runCatching {
                conflictFile.parentFile?.relativeTo(MarkConfig.VAULT_ROOT)?.path
                    ?.replace(File.separatorChar, '_')
                    ?.replace("/", "_")
                    .orEmpty()
            }.getOrDefault("")
            if (moveSafelyToCleanup(conflictFile, prefix = relParent)) {
                archivedCount++
            }
        }

        refreshSyncConflicts()
        if (archivedCount > 0) {
            recordFileMutation("99_Archive/Legacy_Cleanup")
            logCrossAppInteraction("VaultHygiene", "Archived $archivedCount legacy/conflict item(s)")
        }
        return if (archivedCount > 0) {
            "Archived $archivedCount legacy/conflict item(s) to 99_Archive/Legacy_Cleanup/"
        } else {
            "Vault is already clean — 0 legacy or conflict files found."
        }
    }

    private fun reloadTodayBoardManifest() {
        if (!todayBoardManifestFile.exists()) {
            _todayBoardManifest.value = null
            return
        }
        val raw = VaultFileStore.readTextSafe(todayBoardManifestFile).trim()
        if (raw.isBlank()) {
            _todayBoardManifest.value = null
            return
        }
        _todayBoardManifest.value = runCatching {
            json.decodeFromString<TodayBoardManifest>(raw)
        }.getOrNull()
    }

    private fun reloadGreetingPlaybook() {
        val defaults = defaultGreetingPlaybook()
        if (!greetingPlaybookFile.exists()) {
            _greetingPlaybook.value = defaults
            runCatching {
                VaultFileStore.atomicWriteText(
                    file = greetingPlaybookFile,
                    content = json.encodeToString(defaults),
                    allowShrinkToEmpty = true
                )
            }
            return
        }
        val raw = VaultFileStore.readTextSafe(greetingPlaybookFile).trim()
        val parsed = runCatching { json.decodeFromString<GreetingPlaybook>(raw) }.getOrNull()
        if (parsed == null || parsed.phrasesByPhase.isEmpty()) {
            _greetingPlaybook.value = defaults
            runCatching {
                VaultFileStore.atomicWriteText(
                    file = greetingPlaybookFile,
                    content = json.encodeToString(defaults),
                    allowShrinkToEmpty = true
                )
            }
            return
        }
        val mergedMap = defaults.phrasesByPhase.toMutableMap()
        parsed.phrasesByPhase.forEach { (k, v) ->
            val cleaned = v.map { it.trim() }.filter { it.isNotBlank() }
            if (cleaned.isNotEmpty()) mergedMap[k] = cleaned
        }
        _greetingPlaybook.value = parsed.copy(phrasesByPhase = mergedMap)
    }

    private fun resolveAthleticsLogFile(): File {
        val lifeAdminLog = MarkConfig.ATHLETICS_LOG_FILE
        val rootLog = File(MarkConfig.VAULT_ROOT, "Athletics_Log.md")
        return when {
            lifeAdminLog.exists() -> lifeAdminLog
            rootLog.exists() -> rootLog
            else -> lifeAdminLog
        }
    }

    fun reloadAthleticsLog() {
        val file = resolveAthleticsLogFile()
        if (!file.exists()) {
            _athleticsLogEntries.value = emptyList()
            return
        }
        val raw = VaultFileStore.readTextSafe(file)
        val entries = raw.lines()
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") }
            .takeLast(25)
            .reversed()
        _athleticsLogEntries.value = entries
    }

    fun appendAthleticsLogEntry(entry: String) {
        val clean = entry.trim()
        if (clean.isBlank()) return
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val line = if (clean.startsWith("-")) clean else "- [$todayIso] $clean"
        scope.launch(Dispatchers.IO) {
            val target = resolveAthleticsLogFile()
            target.parentFile?.mkdirs()
            if (!target.exists()) {
                VaultFileStore.atomicWriteText(target, "# Athletics Log\n\n$line\n", allowShrinkToEmpty = true)
            } else {
                VaultFileStore.atomicAppendLine(target, line)
            }
            reloadAthleticsLog()
            recordFileMutation("03_Life_Admin/Athletics_Log.md")
            logCrossAppInteraction("CoachPane", "Logged athletics: ${clean.take(60)}")
            runCatching {
                com.example.mark2.domain.CoachTelemetryAggregator.refresh(this@VaultRepository)
                com.example.mark2.domain.Planner(this@VaultRepository).compileStationSitreps(LocalDate.now())
            }
        }
    }

    fun reloadProjectNotes() {
        val dir = MarkConfig.FOLDER_PROJECTS
        if (!dir.exists()) {
            _projectNotes.value = emptyList()
            return
        }
        val files = dir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".md", ignoreCase = true) && !it.name.startsWith(".") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
        _projectNotes.value = files
    }

    fun reloadOdysseusBriefs() {
        val dir = MarkConfig.FOLDER_LIBRARY
        if (!dir.exists()) {
            _odysseusBriefs.value = emptyList()
            return
        }
        val files = dir.listFiles()
            ?.filter {
                it.isFile &&
                    it.name.startsWith("Odysseus_", ignoreCase = true) &&
                    it.name.endsWith(".md", ignoreCase = true)
            }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
        _odysseusBriefs.value = files
    }

    fun refreshWorkspaceFiles() {
        scope.launch(Dispatchers.IO) {
            reloadAthleticsLog()
            reloadProjectNotes()
            reloadOdysseusBriefs()
        }
    }

    fun createProjectOrInspirationNote(title: String, body: String): File? {
        val cleanTitle = title.trim()
        val cleanBody = body.trim()
        if (cleanTitle.isBlank() && cleanBody.isBlank()) return null
        val effectiveTitle = cleanTitle.ifBlank { cleanBody.lines().first().take(42) }
        val safeSlug = effectiveTitle
            .replace(Regex("""[^A-Za-z0-9 _-]+"""), "")
            .trim()
            .replace(Regex("""\s+"""), "_")
            .take(48)
            .ifBlank { "Note_${System.currentTimeMillis()}" }
        val dir = MarkConfig.FOLDER_PROJECTS.apply { mkdirs() }
        var target = File(dir, "$safeSlug.md")
        if (target.exists()) {
            val stamp = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
            target = File(dir, "${safeSlug}_$stamp.md")
        }
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val content = buildString {
            appendLine("# $effectiveTitle")
            appendLine("*Created: $todayIso | Workspace: Odysseus*")
            appendLine()
            if (cleanBody.isNotBlank()) {
                appendLine(cleanBody)
            }
        }
        VaultFileStore.atomicWriteText(target, content, allowShrinkToEmpty = true)
        reloadProjectNotes()
        recordFileMutation("02_Ideas_Goals_Projects/${target.name}")
        logCrossAppInteraction("OdysseusPane", "Captured project/inspiration: $effectiveTitle")
        return target
    }

    /**
     * Runs once per ISO-8601 week (Monday 00:00 rollover):
     * - Rolls weekly habits and archives prior week counts.
     * - Sweeps checked (- [x]) meals from Meal_Plan.md while preserving unchecked (- [ ]) items.
     */
    fun runIsoWeekRolloverIfNeeded(today: LocalDate = LocalDate.now()): Boolean {
        val currentWeek = currentIsoWeekKey(today)
        val (rolledHabits, habitsChanged) = applyIsoWeekRolloverToHabits(_habits.value, today)
        if (habitsChanged) {
            saveHabits(rolledHabits)
        }

        if (_preferences.value.lastIsoWeekRollover == currentWeek) {
            return habitsChanged
        }

        if (MarkConfig.MEALS_FILE.exists()) {
            val lines = VaultFileStore.readTextSafe(MarkConfig.MEALS_FILE).lines()
            val checkedMealRegex = Regex("^\\s*-\\s*\\[[xX]]\\s*.*$")
            if (lines.any { checkedMealRegex.matches(it) }) {
                val kept = lines.filterNot { checkedMealRegex.matches(it) }
                val updatedText = kept.joinToString("\n").trimEnd().let { if (it.isEmpty()) "" else "$it\n" }
                VaultFileStore.atomicWriteText(
                    file = MarkConfig.MEALS_FILE,
                    content = updatedText,
                    allowShrinkToEmpty = true
                )
                reloadMealPlan()
                recordFileMutation("Meal_Plan.md")
            }
        }

        savePreferences(_preferences.value.copy(lastIsoWeekRollover = currentWeek))
        return true
    }

    // --- TTL ACTIVE MEMORY & ENTITY CARDS ---

    fun saveActiveMemories(items: List<ActiveMemoryItem>) {
        val now = System.currentTimeMillis()
        val live = items.filterNot { it.isExpired(now) }
        _activeMemories.value = live
        scope.launch(Dispatchers.IO) {
            runCatching {
                VaultFileStore.atomicWriteText(
                    file = activeMemoryFile,
                    content = json.encodeToString(live),
                    allowShrinkToEmpty = true
                )
            }
        }
        recordFileMutation("active_memory.json")
    }

    fun addActiveMemory(
        fact: String,
        station: String = "MAIN",
        ttlDays: Int = 14,
        source: String = "user",
        importance: Int = 1
    ): ActiveMemoryItem? {
        val cleanFact = fact.trim()
        if (cleanFact.isBlank()) return null
        val now = System.currentTimeMillis()
        val expiresAt = if (ttlDays > 0) now + ttlDays * 86_400_000L else 0L
        val normalizedStation = station.trim().uppercase(Locale.US).ifBlank { "MAIN" }
        val clampedImportance = importance.coerceIn(1, 3)

        val liveExisting = _activeMemories.value.filterNot { it.isExpired(now) }
        val matchIdx = liveExisting.indexOfFirst { existing ->
            existing.station.equals(normalizedStation, ignoreCase = true) &&
                areActiveFactsSimilar(existing.fact, cleanFact)
        }

        val updatedList = if (matchIdx >= 0) {
            val prev = liveExisting[matchIdx]
            val mergedExpiry = when {
                prev.expiresAt == 0L || expiresAt == 0L -> 0L
                else -> maxOf(prev.expiresAt, expiresAt)
            }
            val reinforced = prev.copy(
                fact = if (cleanFact.length >= prev.fact.length) cleanFact else prev.fact,
                createdAt = now,
                expiresAt = mergedExpiry,
                source = source.trim().ifBlank { prev.source },
                importance = maxOf(prev.importance, clampedImportance),
                mentionCount = prev.mentionCount + 1
            )
            listOf(reinforced) + liveExisting.filterIndexed { i, _ -> i != matchIdx }
        } else {
            val entry = ActiveMemoryItem(
                station = normalizedStation,
                fact = cleanFact,
                createdAt = now,
                expiresAt = expiresAt,
                source = source.trim().ifBlank { "user" },
                importance = clampedImportance,
                mentionCount = 1,
                promoted = false
            )
            listOf(entry) + liveExisting
        }

        saveActiveMemories(updatedList)
        return updatedList.first()
    }

    private fun areActiveFactsSimilar(a: String, b: String): Boolean {
        val normA = a.trim().lowercase(Locale.US).replace(Regex("""[^\p{L}\p{N}\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
        val normB = b.trim().lowercase(Locale.US).replace(Regex("""[^\p{L}\p{N}\s]"""), " ").replace(Regex("""\s+"""), " ").trim()
        if (normA == normB) return true
        if (normA.length >= 12 && normB.length >= 12 && (normA.contains(normB) || normB.contains(normA))) {
            return true
        }
        val stopWords = setOf("the", "and", "for", "with", "that", "this", "from", "have", "are", "was", "not", "but", "you", "your")
        val tokensA = normA.split(" ").filter { it.length >= 3 && it !in stopWords }.toSet()
        val tokensB = normB.split(" ").filter { it.length >= 3 && it !in stopWords }.toSet()
        if (tokensA.size < 2 || tokensB.size < 2) return false
        val intersection = tokensA.intersect(tokensB).size
        val union = tokensA.union(tokensB).size
        return union > 0 && (intersection.toDouble() / union.toDouble()) >= 0.65
    }

    fun removeActiveMemory(idOrFact: String): Boolean {
        val query = idOrFact.trim()
        if (query.isBlank()) return false
        val current = _activeMemories.value
        val remaining = current.filterNot {
            it.id.equals(query, ignoreCase = true) || it.fact.equals(query, ignoreCase = true)
        }
        if (remaining.size == current.size) return false
        saveActiveMemories(remaining)
        return true
    }

    fun saveEntityCards(cards: List<EntityCardItem>) {
        _entityCards.value = cards
        scope.launch(Dispatchers.IO) {
            runCatching {
                VaultFileStore.atomicWriteText(
                    file = entityCardsFile,
                    content = json.encodeToString(cards),
                    allowShrinkToEmpty = true
                )
            }
        }
        recordFileMutation("entity_cards.json")
    }

    fun upsertEntityCard(card: EntityCardItem): EntityCardItem {
        val cleanName = card.name.trim()
        if (cleanName.isBlank()) return card
        val normalized = card.copy(
            name = cleanName,
            kind = card.kind.trim().ifBlank { "person" },
            aliases = card.aliases.map { it.trim() }.filter { it.isNotBlank() }.distinct(),
            summary = card.summary.trim(),
            stations = card.stations.map { it.trim().uppercase(Locale.US) }.filter { it.isNotBlank() }.ifEmpty { listOf("ALL") },
            updatedAt = System.currentTimeMillis()
        )
        val current = _entityCards.value.toMutableList()
        val idx = current.indexOfFirst {
            it.id == normalized.id || it.name.equals(normalized.name, ignoreCase = true)
        }
        val saved = if (idx >= 0) {
            normalized.copy(id = current[idx].id).also { current[idx] = it }
        } else {
            normalized.also { current.add(it) }
        }
        saveEntityCards(current)
        return saved
    }

    fun removeEntityCard(idOrName: String): Boolean {
        val query = idOrName.trim()
        if (query.isBlank()) return false
        val current = _entityCards.value
        val remaining = current.filterNot {
            it.id.equals(query, ignoreCase = true) || it.name.equals(query, ignoreCase = true)
        }
        if (remaining.size == current.size) return false
        saveEntityCards(remaining)
        return true
    }

    fun findEntityCardByNameOrAlias(query: String): EntityCardItem? {
        val clean = query.trim()
        if (clean.isBlank()) return null
        val cards = _entityCards.value
        // 1. Exact name or alias match (case-insensitive)
        cards.firstOrNull { card ->
            card.name.equals(clean, ignoreCase = true) ||
                card.aliases.any { it.equals(clean, ignoreCase = true) }
        }?.let { return it }

        // 2. Word-boundary match when query is a phrase or sentence referencing the person/entity
        return cards.firstOrNull { card ->
            val terms = (listOf(card.name) + card.aliases).filter { it.trim().length >= 3 }
            terms.any { term ->
                Regex("""\b${Regex.escape(term.trim())}\b""", RegexOption.IGNORE_CASE).containsMatchIn(clean)
            }
        }
    }

    fun attachEntityUpdate(
        nameOrAlias: String,
        factOrUpdate: String,
        isDurableFact: Boolean,
        dateIso: String,
        source: String = "chat"
    ): EntityCardItem? {
        val cleanText = factOrUpdate.trim()
        if (cleanText.isBlank()) return null
        val matched = findEntityCardByNameOrAlias(nameOrAlias) ?: return null
        val updated = if (isDurableFact) {
            val alreadyPresent = matched.facts.any {
                it.supersededAt == null && it.text.equals(cleanText, ignoreCase = true)
            }
            if (alreadyPresent) matched else matched.copy(
                facts = matched.facts + EntityFact(
                    text = cleanText,
                    recordedDate = dateIso
                )
            )
        } else {
            val alreadyPresent = matched.recentUpdates.any {
                it.text.equals(cleanText, ignoreCase = true) && it.date == dateIso
            }
            if (alreadyPresent) matched else matched.copy(
                recentUpdates = (matched.recentUpdates + EntityUpdate(
                    text = cleanText,
                    date = dateIso,
                    source = source
                )).takeLast(12)
            )
        }
        return upsertEntityCard(updated)
    }

    fun saveMemoryConflicts(items: List<MemoryConflictItem>) {
        _memoryConflicts.value = items
        scope.launch(Dispatchers.IO) {
            runCatching {
                VaultFileStore.atomicWriteText(
                    file = MarkConfig.MEMORY_CONFLICTS_JSON,
                    content = json.encodeToString(items),
                    allowShrinkToEmpty = true
                )
            }
        }
        recordFileMutation("memory_conflicts.json")
    }

    fun queueMemoryConflict(item: MemoryConflictItem): MemoryConflictItem {
        val current = _memoryConflicts.value.toMutableList()
        val exists = current.any {
            it.targetFile.equals(item.targetFile, ignoreCase = true) &&
                it.proposedText.equals(item.proposedText, ignoreCase = true)
        }
        if (exists) return item
        current.add(0, item)
        saveMemoryConflicts(current.take(25))
        return item
    }

    fun resolveMemoryConflict(id: String, keepNew: Boolean): Boolean {
        val current = _memoryConflicts.value
        val target = current.firstOrNull { it.id == id } ?: return false
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        if (keepNew) {
            when {
                target.targetFile.equals("User_Information.md", ignoreCase = true) ||
                    target.targetFile.equals("Mark_Soul.md", ignoreCase = true) ||
                    target.targetFile.equals("Preferences.md", ignoreCase = true) -> {
                    val file = when {
                        target.targetFile.equals("User_Information.md", true) -> MarkConfig.USER_INFO_FILE
                        target.targetFile.equals("Mark_Soul.md", true) -> MarkConfig.SOUL_FILE
                        else -> MarkConfig.PREFERENCES_FILE
                    }
                    val existingContent = if (file.exists()) VaultFileStore.readTextSafe(file) else "# ${file.nameWithoutExtension}\n"
                    val lines = existingContent.lines().toMutableList()
                    val existingNeedle = target.existingText.trim()
                    if (existingNeedle.isNotBlank()) {
                        val idx = lines.indexOfFirst { it.contains(existingNeedle, ignoreCase = true) }
                        if (idx >= 0 && !lines[idx].contains("[superseded", ignoreCase = true)) {
                            lines[idx] = "${lines[idx].trimEnd()} [superseded $todayIso]"
                        }
                    }
                    val nextContent = buildString {
                        append(lines.joinToString("\n").trimEnd())
                        appendLine()
                        appendLine("- [$todayIso] ${target.proposedText.trim()}")
                    }
                    file.parentFile?.mkdirs()
                    VaultFileStore.atomicWriteText(file, nextContent)
                    recordFileMutation(file.name)
                    reloadMarkSoul()
                }
                target.targetFile.startsWith("entity_cards.json", ignoreCase = true) -> {
                    val entityHint = target.targetFile.substringAfter(":", "").trim()
                    val card = findEntityCardByNameOrAlias(entityHint)
                        ?: findEntityCardByNameOrAlias(target.proposedText)
                    if (card != null) {
                        val updatedFacts = card.facts.map { f ->
                            if (f.supersededAt == null && target.existingText.isNotBlank() &&
                                f.text.contains(target.existingText, ignoreCase = true)
                            ) {
                                f.copy(supersededAt = todayIso)
                            } else f
                        } + EntityFact(text = target.proposedText.trim(), recordedDate = todayIso)
                        upsertEntityCard(card.copy(facts = updatedFacts))
                    }
                }
            }
        }

        saveMemoryConflicts(current.filterNot { it.id == id })
        logCrossAppInteraction(
            "GuardMem",
            "Resolved conflict (${if (keepNew) "kept new" else "kept existing"}) for ${target.targetFile}"
        )
        return true
    }

    fun saveTodayBoardManifest(manifest: TodayBoardManifest) {
        _todayBoardManifest.value = manifest
        scope.launch(Dispatchers.IO) {
            runCatching {
                VaultFileStore.atomicWriteText(
                    file = todayBoardManifestFile,
                    content = json.encodeToString(manifest),
                    allowShrinkToEmpty = true
                )
            }
        }
        recordFileMutation("today_board_manifest.json")
    }

    // --- WRITERS & MUTATORS ---

    fun runListRotationSweep(forceClearChecked: Boolean = false): VaultListRotator.RotationReport {
        val report = VaultListRotator.runFullSweep(forceClearChecked = forceClearChecked)
        if (report.rotatedTasks > 0) reloadTasks()
        if (report.rotatedGroceries > 0) reloadGroceries()
        if (report.rotatedMeals > 0) reloadMealPlan()
        if (report.rotatedInventory > 0) reloadInventory()
        if (report.rotatedEvents > 0) reloadCalendarEvents()
        return report
    }

    fun saveTasks(tasks: List<TaskItem>) {
        val now = System.currentTimeMillis()
        val stamped = tasks.map { t ->
            when {
                t.completed && t.completedAt == 0L -> t.copy(completedAt = now, isBenched = false)
                t.completed && t.isBenched -> t.copy(isBenched = false)
                !t.completed && t.completedAt != 0L -> t.copy(completedAt = 0L)
                else -> t
            }
        }
        _activeTasks.value = stamped
        saveJsonSafe(MarkConfig.ACTIVE_TASKS_JSON, stamped)
        appContext?.let {
            com.example.mark2.core.MarkReminderScheduler.scheduleAlertsForUpcomingItems(
                context = it,
                tasks = _activeTasks.value,
                events = _calendarEvents.value
            )
        }
    }

    fun saveChores(chores: List<ChoreItem>) {
        _chores.value = chores
        saveJsonSafe(MarkConfig.CHORES_JSON, chores)
    }

    fun saveHabits(habits: List<HabitItem>) {
        _habits.value = habits
        saveJsonSafe(MarkConfig.HABITS_JSON, habits)
    }

    fun addHabit(name: String, target: Int = 7) {
        val clean = name.trim()
        if (clean.isBlank()) return
        val existing = _habits.value
        if (existing.any { it.name.equals(clean, ignoreCase = true) }) return
        saveHabits(existing + HabitItem(name = clean, target = target.coerceIn(1, 7)))
    }

    fun saveFollowups(items: List<FollowupItem>) {
        _followups.value = items
        saveJsonSafe(MarkConfig.FOLLOWUPS_JSON, items)
    }

    fun addFollowup(item: FollowupItem) {
        createFollowupChatSession(
            title = item.relatedTask.ifBlank { "Follow-up" }.take(30),
            openingQuestion = item.question,
            referenceContext = "Task: ${item.relatedTask} | Kind: ${item.kind} | Source: ${item.source}"
        )
        val ctx = appContext ?: return
        val channelId = "mark_followups"
        val notificationManager = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as android.app.NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = android.app.NotificationChannel(
                channelId,
                "Mark Follow-ups",
                android.app.NotificationManager.IMPORTANCE_HIGH
            ).apply {
                description = "Clarifications and follow-ups from Mark"
            }
            notificationManager.createNotificationChannel(channel)
        }
        val intent = android.content.Intent(ctx, com.example.mark2.ui.MainActivity::class.java).apply {
            flags = android.content.Intent.FLAG_ACTIVITY_NEW_TASK or android.content.Intent.FLAG_ACTIVITY_CLEAR_TASK
            putExtra("EXTRA_OPEN_CHAT_CATALOG", true)
        }
        val pendingIntent = android.app.PendingIntent.getActivity(
            ctx, 0, intent, android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE
        )
        val notification = androidx.core.app.NotificationCompat.Builder(ctx, channelId)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("Mark: Follow-up needed")
            .setContentText(item.question)
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pendingIntent)
            .build()
        notificationManager.notify(item.id.hashCode(), notification)
    }

    fun saveCalendarEvents(events: List<CalendarEventItem>) {
        _calendarEvents.value = events
        saveJsonSafe(MarkConfig.CALENDAR_JSON, events)
        appContext?.let {
            com.example.mark2.core.MarkReminderScheduler.scheduleAlertsForUpcomingItems(
                context = it,
                tasks = _activeTasks.value,
                events = _calendarEvents.value
            )
        }
    }

    // --- 2-WAY ANDROID CALENDAR SYNC (GOOGLE + SAMSUNG CALENDAR, 30-DAY HORIZON) ---

    fun syncAndroidCalendar(daysBack: Int = 1, daysAhead: Int = 30) {
        val ctx = appContext ?: return
        if (!AndroidCalendarBridge.hasReadPermission(ctx)) {
            _availableCalendars.value = emptyList()
            _deviceCalendarEvents.value = emptyList()
            return
        }
        val calendars = AndroidCalendarBridge.listCalendars(ctx)
        _availableCalendars.value = calendars

        val prefs = _preferences.value
        if (!prefs.calendarSyncEnabled) {
            _deviceCalendarEvents.value = emptyList()
            return
        }

        val allowedIds = prefs.calendarReadIds.toSet()
        _deviceCalendarEvents.value = AndroidCalendarBridge.fetchEventsWindow(
            context = ctx,
            daysBack = daysBack,
            daysAhead = daysAhead,
            allowedCalendarIds = allowedIds
        )
    }

    // --- 30-DAY HORIZON RADAR & ALERT LEDGER ---

    fun loadAlertLedger(): AlertLedger {
        val file = MarkConfig.ALERT_LEDGER_JSON
        if (!file.exists()) return AlertLedger()
        val raw = VaultFileStore.readTextSafe(file).trim()
        if (raw.isBlank()) return AlertLedger()
        return runCatching { json.decodeFromString<AlertLedger>(raw) }.getOrDefault(AlertLedger())
    }

    fun saveAlertLedger(ledger: AlertLedger) {
        runCatching {
            VaultFileStore.atomicWriteText(
                file = MarkConfig.ALERT_LEDGER_JSON,
                content = json.encodeToString(ledger),
                allowShrinkToEmpty = true
            )
        }
    }

    fun refreshHorizonRadar(notifyNewMilestones: Boolean = false): List<HorizonRadarItem> {
        val items = com.example.mark2.domain.Planner(this).scanHorizonRadar(LocalDate.now())
        _horizonRadar.value = items

        if (notifyNewMilestones && items.isNotEmpty()) {
            val ledger = loadAlertLedger()
            val updatedKeys = ledger.firedKeys.toMutableMap()
            val nowMs = System.currentTimeMillis()
            val newlyTriggered = mutableListOf<HorizonRadarItem>()

            for (item in items) {
                val threshold = item.activeThresholdDays ?: continue
                val key = "${item.id}_${threshold}"
                if (key !in updatedKeys) {
                    updatedKeys[key] = nowMs
                    newlyTriggered.add(item)
                }
            }

            if (newlyTriggered.isNotEmpty()) {
                // Prune ledger entries older than 60 days to keep alert_ledger.json compact
                val cutoff = nowMs - 60L * 86_400_000L
                val pruned = updatedKeys.filterValues { it >= cutoff }
                saveAlertLedger(AlertLedger(firedKeys = pruned))
                recordFileMutation("alert_ledger.json")

                val opsStation = com.example.mark2.domain.MarkStation.OPS
                val summaryLines = newlyTriggered.take(3).joinToString(" • ") { item ->
                    val timing = when (item.daysOut) {
                        0 -> "today"
                        1 -> "tomorrow"
                        else -> "in ${item.daysOut}d (${item.dateIso})"
                    }
                    "${item.title} $timing"
                }
                val alertMsg = "Horizon Radar (${newlyTriggered.size}): $summaryLines."
                appendAiProactiveMessage(
                    sessionId = opsStation.sessionFileName,
                    markText = alertMsg,
                    title = opsStation.title
                )
                appContext?.let { ctx ->
                    MarkNotificationHelper.notifyAgentMessage(
                        context = ctx,
                        station = opsStation,
                        sessionId = opsStation.sessionFileName,
                        latestMessage = alertMsg,
                        isTimeSensitive = false
                    )
                }
            }
        }
        return items
    }

    // --- SAMSUNG HEALTH (HEALTH CONNECT) & COACH x ODYSSEUS SUGGESTIONS ---

    suspend fun syncHealthConnect(): HealthSnapshot = withContext(Dispatchers.IO) {
        val ctx = appContext ?: return@withContext _healthSnapshot.value
        val snap = HealthConnectBridge.readSevenDaySnapshot(ctx)
        _healthSnapshot.value = snap
        runCatching {
            VaultFileStore.atomicWriteText(
                file = MarkConfig.HEALTH_SNAPSHOT_JSON,
                content = json.encodeToString(snap),
                allowShrinkToEmpty = true
            )
            recordFileMutation("health_snapshot.json")
        }
        runCatching {
            com.example.mark2.domain.CoachTelemetryAggregator.refresh(this@VaultRepository)
            com.example.mark2.domain.Planner(this@VaultRepository).compileStationSitreps(LocalDate.now())
        }
        snap
    }

    fun saveCoachTelemetry(snapshot: CoachTelemetrySnapshot) {
        _coachTelemetry.value = snapshot
        scope.launch(Dispatchers.IO) {
            runCatching {
                VaultFileStore.atomicWriteText(
                    file = MarkConfig.COACH_TELEMETRY_JSON,
                    content = json.encodeToString(snapshot),
                    allowShrinkToEmpty = true
                )
                recordFileMutation("coach_telemetry.json")
            }
        }
    }

    fun updateCoachBaseline(
        manualHeightInches: Double,
        manualWeightLbs: Double,
        activityTier: String
    ) {
        val updated = _coachTelemetry.value.copy(
            manualHeightInches = manualHeightInches.coerceAtLeast(0.0),
            manualWeightLbs = manualWeightLbs.coerceAtLeast(0.0),
            activityTier = activityTier.trim().ifBlank { "Moderate" },
            updatedAt = System.currentTimeMillis()
        )
        saveCoachTelemetry(updated)
    }

    // --- VERSIONED SATELLITE STATE (10_System/state/): WELLNESS CHECK-INS & WORKSPACE VIEW MODES ---

    private suspend fun reloadWellnessCheckIns() {
        val envelope = VaultSatelliteStateStore.readState(
            file = MarkConfig.WELLNESS_CHECKINS_JSON,
            serializer = WellnessCheckInsData.serializer(),
            defaultProvider = { WellnessCheckInsData() }
        )
        _wellnessCheckIns.value = envelope.data.records
    }

    private suspend fun reloadWorkspaceUiState() {
        val envelope = VaultSatelliteStateStore.readState(
            file = MarkConfig.WORKSPACE_UI_STATE_JSON,
            serializer = WorkspaceUiStateData.serializer(),
            defaultProvider = { WorkspaceUiStateData() }
        )
        val data = envelope.data
        _experimentalFridgeEnabled.value = data.experimentalFridgeEnabled
        _workspaceListViewModes.value = data.pageListView + ("KITCHEN" to data.isKitchenListView())
        _onboardingCompleted.value = data.onboardingCompleted
    }

    fun updateDailyWellnessCheckIn(
        dateIso: String,
        transform: (DailyWellnessCheckIn) -> DailyWellnessCheckIn
    ) {
        val key = dateIso.trim()
        if (key.isBlank()) return

        // Optimistic UI update
        val currentMap = _wellnessCheckIns.value
        val nextRecord = transform(currentMap[key] ?: DailyWellnessCheckIn())
        _wellnessCheckIns.value = currentMap + (key to nextRecord)

        // Serialized read-modify-write under VaultFileLockManager + atomic write
        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.WELLNESS_CHECKINS_JSON,
                serializer = WellnessCheckInsData.serializer(),
                defaultProvider = { WellnessCheckInsData() }
            ) { existing ->
                val updated = transform(existing.records[key] ?: DailyWellnessCheckIn())
                // Keep rolling 180-day window so file stays lean while preserving history
                val trimmed = (existing.records + (key to updated))
                    .entries
                    .sortedByDescending { it.key }
                    .take(180)
                    .associate { it.key to it.value }
                existing.copy(records = trimmed)
            }
            _wellnessCheckIns.value = envelope.data.records
            recordFileMutation("10_System/state/wellness_checkins.json")
        }
    }

    fun toggleWellnessMeal(dateIso: String, meal: String) {
        updateDailyWellnessCheckIn(dateIso) { current ->
            when (meal.trim().lowercase(Locale.US)) {
                "breakfast" -> current.copy(breakfast = !current.breakfast)
                "lunch" -> current.copy(lunch = !current.lunch)
                "dinner" -> current.copy(dinner = !current.dinner)
                else -> current
            }
        }
    }

    fun incrementWellnessHydration(dateIso: String, maxCount: Int = 8) {
        updateDailyWellnessCheckIn(dateIso) { current ->
            val next = if (current.hydrationCount >= maxCount) 0 else current.hydrationCount + 1
            current.copy(hydrationCount = next)
        }
    }

    fun decrementWellnessHydration(dateIso: String) {
        updateDailyWellnessCheckIn(dateIso) { current ->
            current.copy(hydrationCount = (current.hydrationCount - 1).coerceAtLeast(0))
        }
    }

    fun toggleWellnessCreatine(dateIso: String) {
        updateDailyWellnessCheckIn(dateIso) { current ->
            current.copy(creatineDone = !current.creatineDone)
        }
    }

    fun toggleWellnessStretch(dateIso: String) {
        updateDailyWellnessCheckIn(dateIso) { current ->
            current.copy(stretchDone = !current.stretchDone)
        }
    }

    fun logWellnessMindfulness(dateIso: String, minutes: Int) {
        val addMinutes = minutes.coerceAtLeast(1)
        updateDailyWellnessCheckIn(dateIso) { current ->
            current.copy(
                mindfulnessDone = true,
                mindfulnessMinutes = current.mindfulnessMinutes + addMinutes
            )
        }
    }

    fun setWellnessEnergyNote(dateIso: String, note: String?) {
        val clean = note?.trim()?.take(180).takeUnless { it.isNullOrBlank() }
        updateDailyWellnessCheckIn(dateIso) { current ->
            current.copy(energyNote = clean)
        }
    }

    fun setWorkspaceListView(pageKey: String, isListView: Boolean) {
        val normalizedKey = pageKey.trim().uppercase(Locale.US)
        if (normalizedKey.isBlank()) return

        if (normalizedKey == "KITCHEN") {
            setExperimentalFridgeEnabled(!isListView)
            return
        }

        _workspaceListViewModes.value = _workspaceListViewModes.value + (normalizedKey to isListView)
        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.WORKSPACE_UI_STATE_JSON,
                serializer = WorkspaceUiStateData.serializer(),
                defaultProvider = { WorkspaceUiStateData() }
            ) { existing ->
                existing.copy(pageListView = existing.pageListView + (normalizedKey to isListView))
            }
            _experimentalFridgeEnabled.value = envelope.data.experimentalFridgeEnabled
            _workspaceListViewModes.value = envelope.data.pageListView + ("KITCHEN" to envelope.data.isKitchenListView())
            recordFileMutation("10_System/state/workspace_ui_state.json")
        }
    }

    fun setExperimentalFridgeEnabled(enabled: Boolean) {
        val kitchenListView = !enabled
        _experimentalFridgeEnabled.value = enabled
        _workspaceListViewModes.value = _workspaceListViewModes.value + ("KITCHEN" to kitchenListView)
        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.WORKSPACE_UI_STATE_JSON,
                serializer = WorkspaceUiStateData.serializer(),
                defaultProvider = { WorkspaceUiStateData() }
            ) { existing ->
                existing.copy(
                    experimentalFridgeEnabled = enabled,
                    pageListView = existing.pageListView + ("KITCHEN" to kitchenListView)
                )
            }
            _experimentalFridgeEnabled.value = envelope.data.experimentalFridgeEnabled
            _workspaceListViewModes.value = envelope.data.pageListView + ("KITCHEN" to envelope.data.isKitchenListView())
            recordFileMutation("10_System/state/workspace_ui_state.json")
        }
    }

    fun isWorkspaceListView(pageKey: String): Boolean {
        val normalized = pageKey.trim().uppercase(Locale.US)
        return if (normalized == "KITCHEN") {
            !_experimentalFridgeEnabled.value
        } else {
            _workspaceListViewModes.value[normalized] == true
        }
    }

    private suspend fun evaluateOnboardingAutoTrigger() {
        val decision = resolveOnboardingAutoTrigger(
            uiStateFile = MarkConfig.WORKSPACE_UI_STATE_JSON,
            tasks = _activeTasks.value,
            workSchedule = _workSchedule.value,
            scheduleOverrides = _scheduleOverrides.value,
            deskPillars = _deskPillars.value
        )
        _onboardingCompleted.value = decision.onboardingCompletedPersisted
        _shouldAutoShowOnboarding.value = decision.shouldShowOnboarding
        if (decision.silentlyMarkedCompleted) {
            recordFileMutation("10_System/state/workspace_ui_state.json")
        }
    }

    fun completeOnboarding() {
        _onboardingCompleted.value = true
        _shouldAutoShowOnboarding.value = false
        scope.launch(Dispatchers.IO) {
            markOnboardingCompletedInFile(MarkConfig.WORKSPACE_UI_STATE_JSON)
            recordFileMutation("10_System/state/workspace_ui_state.json")
        }
    }

    /**
     * Unified SSOT intake entry point for [com.example.mark2.ui.dashboard.OnboardingModal].
     * When [isPreviewMode] is true, performs zero mutations so existing vault data stays untouched.
     */
    fun applyOnboardingIntake(
        submission: OnboardingIntakeSubmission,
        isPreviewMode: Boolean = false
    ) {
        if (isPreviewMode) return

        submission.weeklySchedule?.let { schedule ->
            val hasAnyShift = schedule.values.any { v ->
                val clean = v.trim()
                clean.isNotEmpty() && !clean.equals("Off", ignoreCase = true)
            }
            if (hasAnyShift) {
                saveWeeklyWorkSchedule(schedule)
            }
        }

        if (
            submission.firecrawlApiKey.isNotBlank() ||
            submission.tavilyApiKey.isNotBlank() ||
            submission.exaApiKey.isNotBlank()
        ) {
            val currentKeys = searchApiKeys.value
            setSearchApiKeys(
                firecrawlApiKey = submission.firecrawlApiKey.trim().ifBlank { currentKeys.firecrawl },
                tavilyApiKey = submission.tavilyApiKey.trim().ifBlank { currentKeys.tavily },
                exaApiKey = submission.exaApiKey.trim().ifBlank { currentKeys.exa }
            )
        }

        if (submission.firstDeskPillarTitle.isNotBlank()) {
            addDeskPillar(
                title = submission.firstDeskPillarTitle,
                subtitle = submission.firstDeskPillarSubtitle
            )
        }

        if (submission.firstHabitName.isNotBlank()) {
            addHabit(
                name = submission.firstHabitName,
                target = submission.firstHabitTargetPerWeek
            )
        }

        if (submission.preferredGroceryStore.isNotBlank()) {
            setPreferredGroceryStore(submission.preferredGroceryStore)
        }

        completeOnboarding()
    }

    // --- VERSIONED SATELLITE STATE (10_System/state/): RANDOM-ENCOUNTER FRIDGE POST-ITS ---

    private suspend fun reloadFridgePostIts() {
        val envelope = VaultSatelliteStateStore.readState(
            file = MarkConfig.FRIDGE_POSTITS_JSON,
            serializer = FridgePostItsData.serializer(),
            defaultProvider = { FridgePostItsData() }
        )
        _fridgePostIts.value = envelope.data
    }

    fun evaluateFridgePostIts() {
        scope.launch(Dispatchers.IO) {
            val today = LocalDate.now()
            val todayIso = today.toString()
            val context = com.example.mark2.domain.FridgePostItContext(
                inventoryItems = _zonedInventory.value,
                mealPlanText = _mealPlan.value,
                healthSnapshot = _healthSnapshot.value,
                coachTelemetry = _coachTelemetry.value,
                todayWellness = _wellnessCheckIns.value[todayIso] ?: DailyWellnessCheckIn(),
                workSchedule = _workSchedule.value,
                scheduleOverrides = _scheduleOverrides.value,
                activeTasks = _activeTasks.value,
                calendarEvents = _calendarEvents.value,
                odysseusBriefsCount = _odysseusBriefs.value.size,
                editorialQueueCount = _editorialQueue.value.count { it.status == "QUEUED" }
            )

            var didMutate = false
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.FRIDGE_POSTITS_JSON,
                serializer = FridgePostItsData.serializer(),
                defaultProvider = { FridgePostItsData() }
            ) { existing ->
                val result = com.example.mark2.domain.FridgePostItEngine.evaluateOnVisit(
                    current = existing,
                    context = context,
                    nowMs = System.currentTimeMillis(),
                    today = today
                )
                didMutate = result.changed
                result.data
            }
            _fridgePostIts.value = envelope.data
            if (didMutate) {
                recordFileMutation("10_System/state/fridge_postits.json")
            }
        }
    }

    fun dismissFridgePostIt(id: String) {
        val cleanId = id.trim()
        if (cleanId.isBlank()) return

        // Optimistic UI update so 1-tap dismissal feels immediate
        val current = _fridgePostIts.value
        _fridgePostIts.value = current.copy(
            notes = current.notes.map { note ->
                if (note.id == cleanId) note.copy(dismissed = true) else note
            }
        )

        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.FRIDGE_POSTITS_JSON,
                serializer = FridgePostItsData.serializer(),
                defaultProvider = { FridgePostItsData() }
            ) { existing ->
                val nowMs = System.currentTimeMillis()
                existing.copy(
                    notes = existing.notes
                        .filter { it.expiresAtEpochMs > nowMs }
                        .map { note ->
                            if (note.id == cleanId) note.copy(dismissed = true) else note
                        }
                )
            }
            _fridgePostIts.value = envelope.data
            recordFileMutation("10_System/state/fridge_postits.json")
        }
    }

    fun clearFridgeTidyNotice() {
        val current = _fridgePostIts.value
        if (current.lastTidyNotice == null) return

        _fridgePostIts.value = current.copy(lastTidyNotice = null)
        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.FRIDGE_POSTITS_JSON,
                serializer = FridgePostItsData.serializer(),
                defaultProvider = { FridgePostItsData() }
            ) { existing ->
                existing.copy(lastTidyNotice = null)
            }
            _fridgePostIts.value = envelope.data
            recordFileMutation("10_System/state/fridge_postits.json")
        }
    }

    // --- VERSIONED SATELLITE STATE (10_System/state/): THE DESK (PILLARS, PORTFOLIO, SECTOR REPORTS) ---

    private suspend fun reloadDeskPillars() {
        val envelope = VaultSatelliteStateStore.readState(
            file = MarkConfig.DESK_PILLARS_JSON,
            serializer = DeskPillarsData.serializer(),
            defaultProvider = { DeskPillarsData() }
        )
        _deskPillars.value = envelope.data.pillars
    }

    fun addDeskPillar(
        title: String,
        subtitle: String = "",
        accentKey: String = "violet"
    ) {
        val cleanTitle = title.trim()
        if (cleanTitle.isBlank()) return
        val cleanSubtitle = subtitle.trim()
        val cleanAccent = accentKey.trim().lowercase(Locale.US).ifBlank { "violet" }
        val nowMs = System.currentTimeMillis()
        val newPillar = DeskPillar(
            id = "pillar_${java.util.UUID.randomUUID().toString().take(8)}",
            title = cleanTitle,
            subtitle = cleanSubtitle,
            accentKey = cleanAccent,
            goalSteps = emptyList(),
            researchPins = emptyList(),
            updatedAtEpochMs = nowMs
        )

        fun applyCreate(pillars: List<DeskPillar>): List<DeskPillar> {
            if (pillars.size >= 3) return pillars
            return pillars + newPillar
        }

        _deskPillars.value = applyCreate(_deskPillars.value)

        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.DESK_PILLARS_JSON,
                serializer = DeskPillarsData.serializer(),
                defaultProvider = { DeskPillarsData() }
            ) { existing ->
                existing.copy(pillars = applyCreate(existing.pillars))
            }
            _deskPillars.value = envelope.data.pillars
            recordFileMutation("10_System/state/desk_pillars.json")
        }
    }

    private suspend fun reloadPortfolioSnapshot() {
        val envelope = if (!MarkConfig.PORTFOLIO_JSON.exists()) {
            VaultSatelliteStateStore.writeState(
                file = MarkConfig.PORTFOLIO_JSON,
                serializer = PortfolioSnapshot.serializer(),
                data = PortfolioSnapshot()
            )
        } else {
            VaultSatelliteStateStore.readState(
                file = MarkConfig.PORTFOLIO_JSON,
                serializer = PortfolioSnapshot.serializer(),
                defaultProvider = { PortfolioSnapshot() }
            )
        }
        _portfolioSnapshot.value = com.example.mark2.domain.DeskMarketCollector.buildPortfolioSnapshot(
            holdings = envelope.data.holdings,
            lastSyncedEpochMs = envelope.data.lastSyncedEpochMs
        )
    }

    private suspend fun reloadDeskSectorReports() {
        val envelope = if (!MarkConfig.DESK_SECTOR_REPORTS_JSON.exists()) {
            VaultSatelliteStateStore.writeState(
                file = MarkConfig.DESK_SECTOR_REPORTS_JSON,
                serializer = DeskSectorReportsData.serializer(),
                data = DeskSectorReportsData()
            )
        } else {
            VaultSatelliteStateStore.readState(
                file = MarkConfig.DESK_SECTOR_REPORTS_JSON,
                serializer = DeskSectorReportsData.serializer(),
                defaultProvider = { DeskSectorReportsData() }
            )
        }
        _deskSectorReports.value = envelope.data.reports.map { it.copy(isReadOnly = true) }
    }

    fun togglePillarGoalStep(pillarId: String, stepId: String) {
        val cleanPillarId = pillarId.trim()
        val cleanStepId = stepId.trim()
        if (cleanPillarId.isBlank() || cleanStepId.isBlank()) return

        val nowMs = System.currentTimeMillis()
        fun applyToggle(pillars: List<DeskPillar>): List<DeskPillar> =
            pillars.map { pillar ->
                if (pillar.id != cleanPillarId) {
                    pillar
                } else {
                    var stepChanged = false
                    val nextSteps = pillar.goalSteps.map { step ->
                        if (step.id == cleanStepId) {
                            stepChanged = true
                            step.copy(completed = !step.completed)
                        } else {
                            step
                        }
                    }
                    if (stepChanged) {
                        pillar.copy(goalSteps = nextSteps, updatedAtEpochMs = nowMs)
                    } else {
                        pillar
                    }
                }
            }

        // Optimistic UI update
        _deskPillars.value = applyToggle(_deskPillars.value)

        // Serialized read-modify-write under VaultFileLockManager + atomic write
        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.DESK_PILLARS_JSON,
                serializer = DeskPillarsData.serializer(),
                defaultProvider = { DeskPillarsData() }
            ) { existing ->
                existing.copy(pillars = applyToggle(existing.pillars))
            }
            _deskPillars.value = envelope.data.pillars
            recordFileMutation("10_System/state/desk_pillars.json")
        }
    }

    fun addPillarGoalStep(pillarId: String, text: String) {
        val cleanPillarId = pillarId.trim()
        val cleanText = text.trim()
        if (cleanPillarId.isBlank() || cleanText.isBlank()) return

        val nowMs = System.currentTimeMillis()
        val newStep = PillarGoalStep(
            id = "step_${java.util.UUID.randomUUID().toString().take(8)}",
            text = cleanText,
            completed = false
        )

        fun applyAdd(pillars: List<DeskPillar>): List<DeskPillar> =
            pillars.map { pillar ->
                if (pillar.id != cleanPillarId) {
                    pillar
                } else if (pillar.goalSteps.any { it.id == newStep.id }) {
                    pillar
                } else {
                    pillar.copy(
                        goalSteps = pillar.goalSteps + newStep,
                        updatedAtEpochMs = nowMs
                    )
                }
            }

        // Optimistic UI update
        _deskPillars.value = applyAdd(_deskPillars.value)

        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.DESK_PILLARS_JSON,
                serializer = DeskPillarsData.serializer(),
                defaultProvider = { DeskPillarsData() }
            ) { existing ->
                existing.copy(pillars = applyAdd(existing.pillars))
            }
            _deskPillars.value = envelope.data.pillars
            recordFileMutation("10_System/state/desk_pillars.json")
        }
    }

    fun addPillarResearchPin(pillarId: String, pin: PillarResearchPin) {
        val cleanPillarId = pillarId.trim()
        val cleanTitle = pin.title.trim()
        val cleanTarget = pin.vaultPathOrUrl.trim()
        if (cleanPillarId.isBlank() || (cleanTitle.isBlank() && cleanTarget.isBlank())) return

        val nowMs = System.currentTimeMillis()
        val normalizedPin = pin.copy(
            id = pin.id.trim().ifBlank { "pin_${java.util.UUID.randomUUID().toString().take(8)}" },
            title = cleanTitle.ifBlank { cleanTarget },
            snippet = pin.snippet.trim(),
            vaultPathOrUrl = cleanTarget,
            pinnedAtEpochMs = if (pin.pinnedAtEpochMs > 0L) pin.pinnedAtEpochMs else nowMs
        )

        fun applyPin(pillars: List<DeskPillar>): List<DeskPillar> =
            pillars.map { pillar ->
                if (pillar.id != cleanPillarId) {
                    pillar
                } else {
                    val deduped = pillar.researchPins.filterNot { it.id == normalizedPin.id }
                    pillar.copy(
                        researchPins = listOf(normalizedPin) + deduped,
                        updatedAtEpochMs = nowMs
                    )
                }
            }

        // Optimistic UI update
        _deskPillars.value = applyPin(_deskPillars.value)

        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.DESK_PILLARS_JSON,
                serializer = DeskPillarsData.serializer(),
                defaultProvider = { DeskPillarsData() }
            ) { existing ->
                existing.copy(pillars = applyPin(existing.pillars))
            }
            _deskPillars.value = envelope.data.pillars
            recordFileMutation("10_System/state/desk_pillars.json")
        }
    }

    fun upsertPortfolioHolding(
        symbol: String,
        name: String,
        assetType: AssetType,
        shares: Double
    ) {
        val cleanSymbol = com.example.mark2.domain.DeskMarketCollector.normalizeSymbol(symbol)
        if (cleanSymbol.isBlank() || !shares.isFinite() || shares < 0.0) return
        val cleanName = name.trim()

        fun applyUpsert(current: PortfolioSnapshot): PortfolioSnapshot {
            val existing = current.holdings.firstOrNull {
                com.example.mark2.domain.DeskMarketCollector.normalizeSymbol(it.symbol) == cleanSymbol
            }
            val resolvedName = cleanName.ifBlank { existing?.name?.ifBlank { cleanSymbol } ?: cleanSymbol }
            val updatedHolding = if (existing != null) {
                val seedCashPrice = assetType == AssetType.CASH_MMF && existing.lastPrice <= 0.0
                existing.copy(
                    symbol = cleanSymbol,
                    name = resolvedName,
                    assetType = assetType,
                    shares = shares,
                    lastPrice = if (seedCashPrice) 1.0 else existing.lastPrice,
                    previousClose = if (seedCashPrice) 1.0 else existing.previousClose,
                    isStale = if (seedCashPrice) false else existing.isStale
                )
            } else {
                val isCash = assetType == AssetType.CASH_MMF
                PortfolioHolding(
                    symbol = cleanSymbol,
                    name = resolvedName,
                    assetType = assetType,
                    shares = shares,
                    lastPrice = if (isCash) 1.0 else 0.0,
                    previousClose = if (isCash) 1.0 else 0.0,
                    sevenDayHistory = emptyList(),
                    lastUpdatedEpochMs = 0L,
                    isStale = !isCash
                )
            }

            val nextHoldings = if (existing != null) {
                current.holdings.map {
                    if (com.example.mark2.domain.DeskMarketCollector.normalizeSymbol(it.symbol) == cleanSymbol) {
                        updatedHolding
                    } else {
                        it
                    }
                }
            } else {
                current.holdings + updatedHolding
            }

            return com.example.mark2.domain.DeskMarketCollector.buildPortfolioSnapshot(
                holdings = nextHoldings,
                lastSyncedEpochMs = current.lastSyncedEpochMs
            )
        }

        // Optimistic UI update
        _portfolioSnapshot.value = applyUpsert(_portfolioSnapshot.value)

        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.PORTFOLIO_JSON,
                serializer = PortfolioSnapshot.serializer(),
                defaultProvider = { PortfolioSnapshot() }
            ) { existing ->
                applyUpsert(existing)
            }
            _portfolioSnapshot.value = envelope.data
            recordFileMutation("10_System/state/portfolio.json")
        }
    }

    fun removePortfolioHolding(symbol: String) {
        val cleanSymbol = com.example.mark2.domain.DeskMarketCollector.normalizeSymbol(symbol)
        if (cleanSymbol.isBlank()) return

        fun applyRemove(current: PortfolioSnapshot): PortfolioSnapshot {
            val remaining = current.holdings.filterNot {
                com.example.mark2.domain.DeskMarketCollector.normalizeSymbol(it.symbol) == cleanSymbol
            }
            return com.example.mark2.domain.DeskMarketCollector.buildPortfolioSnapshot(
                holdings = remaining,
                lastSyncedEpochMs = current.lastSyncedEpochMs
            )
        }

        // Optimistic UI update
        _portfolioSnapshot.value = applyRemove(_portfolioSnapshot.value)

        scope.launch(Dispatchers.IO) {
            val envelope = VaultSatelliteStateStore.updateState(
                file = MarkConfig.PORTFOLIO_JSON,
                serializer = PortfolioSnapshot.serializer(),
                defaultProvider = { PortfolioSnapshot() }
            ) { existing ->
                applyRemove(existing)
            }
            _portfolioSnapshot.value = envelope.data
            recordFileMutation("10_System/state/portfolio.json")
        }
    }

    fun refreshPortfolioQuotes(
        onlySymbol: String? = null,
        forceDailyNav: Boolean = true
    ) {
        val normalizedOnly = onlySymbol
            ?.let { com.example.mark2.domain.DeskMarketCollector.normalizeSymbol(it) }
            ?.takeIf { it.isNotBlank() }

        // Active-chart intraday polling guard: strictly skip non-EQUITY holdings (daily-NAV funds / CASH_MMF)
        if (normalizedOnly != null) {
            val candidate = _portfolioSnapshot.value.holdings.firstOrNull {
                com.example.mark2.domain.DeskMarketCollector.normalizeSymbol(it.symbol) == normalizedOnly
            } ?: return
            if (!com.example.mark2.domain.DeskMarketCollector.isIntradayPollEligible(candidate)) {
                return
            }
        }

        scope.launch(Dispatchers.IO) {
            portfolioRefreshMutex.withLock {
                val persistedEnvelope = VaultSatelliteStateStore.readState(
                    file = MarkConfig.PORTFOLIO_JSON,
                    serializer = PortfolioSnapshot.serializer(),
                    defaultProvider = { PortfolioSnapshot() }
                )
                val persistedHoldings = persistedEnvelope.data.holdings
                if (persistedHoldings.isEmpty()) return@withLock

                val nowMs = System.currentTimeMillis()
                val targets = if (normalizedOnly != null) {
                    persistedHoldings.filter {
                        com.example.mark2.domain.DeskMarketCollector.normalizeSymbol(it.symbol) == normalizedOnly &&
                            com.example.mark2.domain.DeskMarketCollector.isIntradayPollEligible(it)
                    }
                } else {
                    persistedHoldings.filter {
                        com.example.mark2.domain.DeskMarketCollector.shouldRefreshForSync(
                            holding = it,
                            nowEpochMs = nowMs,
                            forceManual = forceDailyNav
                        )
                    }
                }

                if (targets.isEmpty()) return@withLock

                _isPortfolioRefreshing.value = true
                try {
                    // Fetch quotes outside file lock so local portfolio mutations never block on network I/O
                    val outcomes = com.example.mark2.domain.DeskMarketCollector.fetchQuotesForHoldings(
                        holdings = targets,
                        nowEpochMs = nowMs
                    )
                    val anySucceeded = outcomes.values.any { it.succeeded }

                    val updatedEnvelope = VaultSatelliteStateStore.updateState(
                        file = MarkConfig.PORTFOLIO_JSON,
                        serializer = PortfolioSnapshot.serializer(),
                        defaultProvider = { PortfolioSnapshot() }
                    ) { latest ->
                        val mergedHoldings = latest.holdings.map { holding ->
                            val key = com.example.mark2.domain.DeskMarketCollector.normalizeSymbol(holding.symbol)
                            val outcome = outcomes[key]
                            if (outcome != null) {
                                holding.copy(
                                    name = holding.name.ifBlank { outcome.holding.name },
                                    lastPrice = outcome.holding.lastPrice,
                                    previousClose = outcome.holding.previousClose,
                                    sevenDayHistory = outcome.holding.sevenDayHistory,
                                    lastUpdatedEpochMs = outcome.holding.lastUpdatedEpochMs,
                                    isStale = outcome.holding.isStale
                                )
                            } else {
                                holding
                            }
                        }
                        val nextSyncedAt = if (anySucceeded) nowMs else latest.lastSyncedEpochMs
                        com.example.mark2.domain.DeskMarketCollector.buildPortfolioSnapshot(
                            holdings = mergedHoldings,
                            lastSyncedEpochMs = nextSyncedAt
                        )
                    }
                    _portfolioSnapshot.value = updatedEnvelope.data
                    recordFileMutation("10_System/state/portfolio.json")
                } finally {
                    _isPortfolioRefreshing.value = false
                }
            }
        }
    }

    /**
     * Triggers the sandboxed read-only [com.example.mark2.domain.DeskSectorReporter] using ONLY
     * immutable symbol/sector snapshots — never passing write handles for `portfolio.json` or `desk_pillars.json`.
     */
    fun refreshDeskSectorReports(sectorGroups: Map<String, List<String>> = emptyMap()) {
        val trackedSymbolsSnapshot: List<String> = _portfolioSnapshot.value.holdings
            .map { it.symbol }
            .distinct()
        val keysSnapshot = searchApiKeys.value
        val credentialsSnapshot = com.example.mark2.domain.SectorSearchCredentials(
            firecrawlApiKey = keysSnapshot.firecrawl,
            tavilyApiKey = keysSnapshot.tavily,
            exaApiKey = keysSnapshot.exa
        )

        scope.launch(Dispatchers.IO) {
            val reports = deskSectorReporter.refreshAndPersist(
                trackedSymbols = trackedSymbolsSnapshot,
                sectorGroups = sectorGroups,
                credentials = credentialsSnapshot
            )
            _deskSectorReports.value = reports
            recordFileMutation("10_System/state/desk_sector_reports.json")
        }
    }

    // --- STATION SITREP BUS & PERSISTENT COUNTDOWN TRACKERS ---

    fun upsertStationSitrep(sitrep: StationSitrep) {
        val current = _stationSitreps.value.toMutableList()
        val idx = current.indexOfFirst { it.id == sitrep.id }
        if (idx >= 0) current[idx] = sitrep else current.add(0, sitrep)
        val trimmed = current.sortedWith(
            compareByDescending<StationSitrep> { it.priority }
                .thenByDescending { it.createdAt }
        ).take(40)
        _stationSitreps.value = trimmed
        saveJsonSafeAllowEmpty(MarkConfig.STATION_SITREPS_JSON, trimmed)
        recordFileMutation("station_sitreps.json")
    }

    fun replaceStationSitrepsForStationAndKind(
        station: String,
        kind: String,
        replacements: List<StationSitrep>
    ) {
        val kept = _stationSitreps.value.filterNot {
            it.station.equals(station, ignoreCase = true) && it.kind.equals(kind, ignoreCase = true)
        }
        val combined = (kept + replacements).sortedWith(
            compareByDescending<StationSitrep> { it.priority }
                .thenByDescending { it.createdAt }
        ).take(40)
        _stationSitreps.value = combined
        saveJsonSafeAllowEmpty(MarkConfig.STATION_SITREPS_JSON, combined)
        recordFileMutation("station_sitreps.json")
    }

    fun upsertPersistentTracker(item: PersistentTrackerItem) {
        val current = _persistentTrackers.value.toMutableList()
        val idx = current.indexOfFirst { it.id == item.id }
        if (idx >= 0) {
            val existing = current[idx]
            // Respect manual dismissal on auto-mirrored items unless explicitly re-added manually
            val preserveDismissed = existing.dismissed && item.source != "manual"
            current[idx] = item.copy(dismissed = preserveDismissed || item.dismissed)
        } else {
            current.add(item)
        }
        val sorted = current.sortedWith(
            compareBy<PersistentTrackerItem> { it.targetDate }
                .thenByDescending { it.importance }
        )
        _persistentTrackers.value = sorted
        saveJsonSafeAllowEmpty(MarkConfig.PERSISTENT_TRACKERS_JSON, sorted)
        recordFileMutation("persistent_trackers.json")
    }

    fun dismissPersistentTracker(id: String) {
        val updated = _persistentTrackers.value.map { item ->
            if (item.id == id) item.copy(dismissed = true) else item
        }
        _persistentTrackers.value = updated
        saveJsonSafeAllowEmpty(MarkConfig.PERSISTENT_TRACKERS_JSON, updated)
        val filteredSitreps = _stationSitreps.value.filterNot {
            it.kind == "PERSISTENT_TRACKER" && (it.id == "tracker_$id" || it.sourceRef == id)
        }
        if (filteredSitreps.size != _stationSitreps.value.size) {
            _stationSitreps.value = filteredSitreps
            saveJsonSafeAllowEmpty(MarkConfig.STATION_SITREPS_JSON, filteredSitreps)
        }
        recordFileMutation("persistent_trackers.json")
    }

    fun pruneExpiredSitrepsAndTrackers(logicalTodayIso: String) {
        val keptTrackers = _persistentTrackers.value.filter { item ->
            item.targetDate.isNotBlank() && item.targetDate >= logicalTodayIso
        }
        if (keptTrackers.size != _persistentTrackers.value.size) {
            _persistentTrackers.value = keptTrackers
            saveJsonSafeAllowEmpty(MarkConfig.PERSISTENT_TRACKERS_JSON, keptTrackers)
        }

        val keptSitreps = _stationSitreps.value.filter { sitrep ->
            when (sitrep.kind) {
                "PERSISTENT_TRACKER" -> sitrep.targetDate.isNotBlank() && sitrep.targetDate >= logicalTodayIso
                else -> sitrep.forDate.isNotBlank() && sitrep.forDate >= logicalTodayIso
            }
        }
        if (keptSitreps.size != _stationSitreps.value.size) {
            _stationSitreps.value = keptSitreps
            saveJsonSafeAllowEmpty(MarkConfig.STATION_SITREPS_JSON, keptSitreps)
        }
    }

    fun activeSitrepsForDate(logicalTodayIso: String): List<StationSitrep> {
        return _stationSitreps.value.filter { s ->
            (s.kind == "NEW_DELTA" && s.forDate == logicalTodayIso) ||
                (s.kind == "PERSISTENT_TRACKER" && s.targetDate.isNotBlank() && s.targetDate >= logicalTodayIso)
        }.sortedWith(
            compareByDescending<StationSitrep> { it.priority }
                .thenBy { if (it.kind == "NEW_DELTA") 0 else 1 }
                .thenBy { it.targetDate.ifBlank { "9999-12-31" } }
                .thenByDescending { it.createdAt }
        )
    }

    // --- ODYSSEUS 2.0 EDITORIAL STATE (ANTI-LOOP PROFILE, QUEUE, LEDGER, SEEN URLS, CHECKPOINT) ---

    fun saveOdysseusProfile(profile: OdysseusProfile) {
        val resolved = profile.copy(
            onboarded = profile.onboarded || profile.pillars.isNotEmpty() || profile.projects.isNotEmpty()
        )
        _odysseusProfile.value = resolved
        scope.launch(Dispatchers.IO) {
            runCatching {
                VaultFileStore.atomicWriteText(
                    file = MarkConfig.ODYSSEUS_PROFILE_JSON,
                    content = json.encodeToString(resolved),
                    allowShrinkToEmpty = true
                )
                recordFileMutation("odysseus_profile.json")
            }
        }
    }

    fun upsertOdysseusPillar(pillar: OdysseusPillar) {
        val current = _odysseusProfile.value
        val updated = current.pillars.toMutableList()
        val idx = updated.indexOfFirst { it.id == pillar.id || it.name.equals(pillar.name, ignoreCase = true) }
        if (idx >= 0) updated[idx] = pillar else updated.add(pillar)
        saveOdysseusProfile(current.copy(pillars = updated, onboarded = true))
    }

    fun toggleOdysseusPillarPaused(pillarId: String) {
        val current = _odysseusProfile.value
        val updated = current.pillars.map { p ->
            if (p.id == pillarId) p.copy(paused = !p.paused) else p
        }
        saveOdysseusProfile(current.copy(pillars = updated))
    }

    fun deleteOdysseusPillar(pillarId: String) {
        val current = _odysseusProfile.value
        saveOdysseusProfile(current.copy(pillars = current.pillars.filterNot { it.id == pillarId }))
    }

    fun upsertOdysseusProject(project: OdysseusProject): OdysseusProject {
        val current = _odysseusProfile.value
        val updated = current.projects.toMutableList()
        val idx = updated.indexOfFirst {
            it.id == project.id || it.title.equals(project.title, ignoreCase = true)
        }
        val stamped = project.copy(updatedAt = System.currentTimeMillis())
        if (idx >= 0) {
            val prev = updated[idx]
            updated[idx] = stamped.copy(
                id = prev.id,
                linkedBriefPaths = (prev.linkedBriefPaths + stamped.linkedBriefPaths).distinct(),
                linkedArtifactIds = (prev.linkedArtifactIds + stamped.linkedArtifactIds).distinct()
            )
        } else {
            updated.add(0, stamped)
        }
        saveOdysseusProfile(current.copy(projects = updated, onboarded = true))
        return if (idx >= 0) updated[idx] else stamped
    }

    fun deleteOdysseusProject(projectId: String) {
        val current = _odysseusProfile.value
        saveOdysseusProfile(current.copy(projects = current.projects.filterNot { it.id == projectId }))
    }

    fun linkBriefToOdysseusProject(projectId: String, briefRelPath: String) {
        val current = _odysseusProfile.value
        val updated = current.projects.map { p ->
            if (p.id == projectId) {
                p.copy(
                    linkedBriefPaths = (p.linkedBriefPaths + briefRelPath).distinct(),
                    updatedAt = System.currentTimeMillis()
                )
            } else p
        }
        saveOdysseusProfile(current.copy(projects = updated))
    }

    fun enqueueEditorialTopic(
        topic: String,
        angle: String = "",
        projectId: String = "",
        sourceHints: List<String> = emptyList()
    ): EditorialQueueItem {
        val cleanTopic = topic.trim()
        val existing = _editorialQueue.value.firstOrNull {
            it.status.equals("QUEUED", ignoreCase = true) && it.topic.equals(cleanTopic, ignoreCase = true)
        }
        if (existing != null) return existing
        val item = EditorialQueueItem(
            id = "eq_${java.util.UUID.randomUUID().toString().take(8)}",
            topic = cleanTopic,
            angle = angle.trim(),
            projectId = projectId.trim(),
            sourceHints = sourceHints.filter { it.isNotBlank() },
            status = "QUEUED",
            createdAt = System.currentTimeMillis()
        )
        val updated = _editorialQueue.value + item
        _editorialQueue.value = updated
        saveJsonSafeAllowEmpty(MarkConfig.EDITORIAL_QUEUE_JSON, updated)
        recordFileMutation("editorial_queue.json")
        return item
    }

    fun removeEditorialQueueItem(id: String) {
        val updated = _editorialQueue.value.filterNot { it.id == id }
        _editorialQueue.value = updated
        saveJsonSafeAllowEmpty(MarkConfig.EDITORIAL_QUEUE_JSON, updated)
        recordFileMutation("editorial_queue.json")
    }

    fun markEditorialQueueItemDone(id: String) {
        if (id.isBlank()) return
        val updated = _editorialQueue.value.map { item ->
            if (item.id == id) item.copy(status = "DONE") else item
        }
        _editorialQueue.value = updated
        saveJsonSafeAllowEmpty(MarkConfig.EDITORIAL_QUEUE_JSON, updated)
        recordFileMutation("editorial_queue.json")
    }

    fun loadCoverageLedger(): Map<String, Long> {
        val file = MarkConfig.COVERAGE_LEDGER_JSON
        if (!file.exists()) return emptyMap()
        val raw = VaultFileStore.readTextSafe(file).trim()
        if (raw.isBlank()) return emptyMap()
        return runCatching { json.decodeFromString<Map<String, Long>>(raw) }.getOrDefault(emptyMap())
    }

    fun updateCoverageLedger(key: String, timestampMs: Long = System.currentTimeMillis()) {
        if (key.isBlank()) return
        val updated = loadCoverageLedger().toMutableMap()
        updated[key] = timestampMs
        runCatching {
            VaultFileStore.atomicWriteText(
                file = MarkConfig.COVERAGE_LEDGER_JSON,
                content = json.encodeToString(updated),
                allowShrinkToEmpty = true
            )
            recordFileMutation("coverage_ledger.json")
        }
    }

    fun loadSeenUrls(): List<String> {
        return loadJsonListSafe(MarkConfig.SEEN_URLS_JSON)
    }

    fun recordSeenUrls(newUrls: List<String>, maxCap: Int = 400) {
        if (newUrls.isEmpty()) return
        val merged = (loadSeenUrls() + newUrls.map { it.trim() }.filter { it.isNotBlank() })
            .distinct()
            .takeLast(maxCap)
        runCatching {
            VaultFileStore.atomicWriteText(
                file = MarkConfig.SEEN_URLS_JSON,
                content = json.encodeToString(merged),
                allowShrinkToEmpty = true
            )
        }
    }

    fun loadOdysseusCheckpoint(): BriefCheckpoint? {
        val file = MarkConfig.ODYSSEUS_CHECKPOINT_JSON
        if (!file.exists()) return null
        val raw = VaultFileStore.readTextSafe(file).trim()
        if (raw.isBlank()) return null
        return runCatching { json.decodeFromString<BriefCheckpoint>(raw) }.getOrNull()
    }

    fun saveOdysseusCheckpoint(checkpoint: BriefCheckpoint?) {
        val file = MarkConfig.ODYSSEUS_CHECKPOINT_JSON
        if (checkpoint == null) {
            runCatching { if (file.exists()) file.delete() }
            return
        }
        runCatching {
            VaultFileStore.atomicWriteText(
                file = file,
                content = json.encodeToString(checkpoint),
                allowShrinkToEmpty = true
            )
        }
    }

    private inline fun <reified T> saveJsonSafeAllowEmpty(file: File, data: List<T>) {
        val snapshot = data.toList()
        scope.launch(Dispatchers.IO) {
            runCatching {
                VaultFileStore.atomicWriteText(
                    file = file,
                    content = json.encodeToString(snapshot),
                    allowShrinkToEmpty = true
                )
            }
        }
    }

    fun saveCoachSuggestions(items: List<CoachResearchSuggestion>) {
        _coachSuggestions.value = items
        saveJsonSafe(MarkConfig.COACH_SUGGESTIONS_JSON, items)
        recordFileMutation("coach_suggestions.json")
    }

    fun addOrUpdateCoachSuggestion(suggestion: CoachResearchSuggestion) {
        val current = _coachSuggestions.value.toMutableList()
        val idx = current.indexOfFirst { it.id == suggestion.id }
        if (idx >= 0) {
            current[idx] = suggestion
        } else {
            current.add(0, suggestion)
        }
        saveCoachSuggestions(current.take(20))
    }

    fun updateCoachSuggestionStatus(id: String, status: String) {
        val updated = _coachSuggestions.value.map { item ->
            if (item.id == id) item.copy(status = status) else item
        }
        saveCoachSuggestions(updated)
    }

    suspend fun runForegroundMaintenance() = withContext(Dispatchers.IO) {
        runListRotationSweep(forceClearChecked = false)
        syncAndroidCalendar(daysBack = 1, daysAhead = 30)
        refreshWorkspaceFiles()
        com.example.mark2.domain.Planner(this@VaultRepository).autoApproveExpiredProposals()
        refreshHorizonRadar(notifyNewMilestones = true)
        runCatching {
            com.example.mark2.domain.CoachTelemetryAggregator.refresh(this@VaultRepository)
            com.example.mark2.domain.Planner(this@VaultRepository).compileStationSitreps(LocalDate.now())
        }
    }

    fun addCalendarEvent(event: CalendarEventItem, durationMinutes: Int = 60): CalendarEventItem {
        var finalEvent = event
        val ctx = appContext
        val prefs = _preferences.value

        if (finalEvent.androidEventId == null &&
            prefs.calendarSyncEnabled &&
            ctx != null &&
            AndroidCalendarBridge.hasWritePermission(ctx)
        ) {
            val targetCalId = AndroidCalendarBridge.findDefaultWritableCalendarId(
                context = ctx,
                preferredId = prefs.calendarWriteId.takeIf { it > 0L }
            )
            if (targetCalId != null) {
                val insertedId = AndroidCalendarBridge.insertEventFromStrings(
                    context = ctx,
                    calendarId = targetCalId,
                    title = finalEvent.title,
                    dateStr = finalEvent.date,
                    startTimeStr = finalEvent.startTime,
                    durationMinutes = durationMinutes,
                    allDay = finalEvent.allDay,
                    location = finalEvent.location,
                    description = finalEvent.notes
                )
                if (insertedId != null) {
                    val calName = _availableCalendars.value
                        .firstOrNull { it.id == targetCalId }?.displayName
                        ?: AndroidCalendarBridge.listCalendars(ctx).firstOrNull { it.id == targetCalId }?.displayName
                        ?: "Android Calendar"
                    finalEvent = finalEvent.copy(
                        androidEventId = insertedId,
                        calendarId = targetCalId,
                        calendarName = calName
                    )
                }
            }
        }

        val updated = _calendarEvents.value + finalEvent
        saveCalendarEvents(updated)
        scope.launch(Dispatchers.IO) { syncAndroidCalendar() }
        return finalEvent
    }

    fun deleteDeviceCalendarEventById(androidEventId: Long): Boolean {
        val localRemaining = _calendarEvents.value.filterNot { it.androidEventId == androidEventId }
        if (localRemaining.size != _calendarEvents.value.size) {
            saveCalendarEvents(localRemaining)
        }
        val ctx = appContext ?: return false
        val deleted = AndroidCalendarBridge.deleteEvent(ctx, androidEventId)
        if (deleted) {
            scope.launch(Dispatchers.IO) { syncAndroidCalendar() }
        }
        return deleted
    }

    fun deleteCalendarEventByQuery(titleQuery: String, dateIso: String? = null): Pair<Boolean, String> {
        val q = titleQuery.trim()
        if (q.isBlank()) return false to "ERROR: Event title query is required."

        val localHit = _calendarEvents.value.firstOrNull { ev ->
            ev.title.contains(q, ignoreCase = true) &&
                    (dateIso.isNullOrBlank() || normalizeDateToIso(ev.date) == dateIso)
        }
        if (localHit != null) {
            saveCalendarEvents(_calendarEvents.value.filterNot { it.id == localHit.id })
            val androidDeleted = localHit.androidEventId?.let { deleteDeviceCalendarEventById(it) } == true
            val suffix = if (androidDeleted) " (removed from Android Calendar too)" else ""
            return true to "Deleted event '${localHit.title}' on ${localHit.date}$suffix"
        }

        val deviceHit = _deviceCalendarEvents.value.firstOrNull { ev ->
            ev.title.contains(q, ignoreCase = true) &&
                    (dateIso.isNullOrBlank() || ev.dateIso == dateIso)
        }
        if (deviceHit != null) {
            val ok = deleteDeviceCalendarEventById(deviceHit.androidEventId)
            return if (ok) {
                true to "Deleted '${deviceHit.title}' (${deviceHit.dateIso}) from ${deviceHit.calendarName}"
            } else {
                false to "ERROR: Could not delete '${deviceHit.title}' — check calendar write permission or read-only calendar."
            }
        }

        return false to "ERROR: No upcoming calendar event matched '$titleQuery'."
    }

    /**
     * Returns deduplicated events for a single ISO date (yyyy-MM-dd),
     * merging Android Calendar + local calendar_events.json without duplicates.
     */
    fun getMergedEventsForDate(dateIso: String): List<CalendarEventItem> {
        val localForDate = _calendarEvents.value.filter { normalizeDateToIso(it.date) == dateIso }
        val localAndroidIds = localForDate.mapNotNull { it.androidEventId }.toSet()

        val deviceForDate = _deviceCalendarEvents.value
            .filter { it.dateIso == dateIso && it.androidEventId !in localAndroidIds }
            .map { dev ->
                CalendarEventItem(
                    id = "android_${dev.androidEventId}_${dev.startMillis}",
                    title = dev.title,
                    date = dev.dateIso,
                    startTime = dev.startTimeLabel,
                    endTime = dev.endTimeLabel,
                    allDay = dev.allDay,
                    location = dev.location,
                    notes = dev.description,
                    androidEventId = dev.androidEventId,
                    calendarId = dev.calendarId,
                    calendarName = dev.calendarName
                )
            }
        return (localForDate + deviceForDate).sortedBy { if (it.allDay) "00:00" else it.startTime }
    }

    fun getUpcomingMergedEvents(daysAhead: Int = 7): List<CalendarEventItem> {
        val today = LocalDate.now()
        return (0..daysAhead).flatMap { offset ->
            getMergedEventsForDate(today.plusDays(offset.toLong()).toString())
        }
    }

    private fun normalizeDateToIso(raw: String): String {
        val clean = raw.trim()
        if (clean.matches(Regex("""\d{4}-\d{2}-\d{2}"""))) return clean
        Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})$""").matchEntire(clean)?.let { m ->
            return String.format(
                Locale.US,
                "%04d-%02d-%02d",
                m.groupValues[3].toInt(),
                m.groupValues[1].toInt(),
                m.groupValues[2].toInt()
            )
        }
        return clean
    }

    fun setCalendarSyncEnabled(enabled: Boolean) {
        savePreferences(_preferences.value.copy(calendarSyncEnabled = enabled))
        scope.launch(Dispatchers.IO) { syncAndroidCalendar() }
    }

    fun setCalendarWriteId(calendarId: Long) {
        savePreferences(_preferences.value.copy(calendarWriteId = calendarId))
    }

    fun setCalendarReadIds(calendarIds: List<Long>) {
        savePreferences(_preferences.value.copy(calendarReadIds = calendarIds.distinct()))
        scope.launch(Dispatchers.IO) { syncAndroidCalendar() }
    }

    fun setCalendarWorkShiftId(calendarId: Long) {
        savePreferences(_preferences.value.copy(calendarWorkShiftId = calendarId))
        scope.launch(Dispatchers.IO) { syncAndroidCalendar() }
    }
    fun setCalendarWorkShiftKeyword(keyword: String) {
        savePreferences(_preferences.value.copy(calendarWorkShiftKeyword = keyword.trim()))
    }

    fun saveSparks(sparks: List<SparkItem>) {
        _sparks.value = sparks
        saveJsonSafe(MarkConfig.SPARKS_JSON, sparks)
    }

    fun addSpark(spark: SparkItem) {
        val existing = _sparks.value.filterNot { it.title.equals(spark.title, ignoreCase = true) }
        val updated = (listOf(spark) + existing).take(12)
        saveSparks(updated)
    }

    fun dismissSpark(spark: SparkItem) {
        saveSparks(_sparks.value.filterNot { it.id == spark.id })
    }

    fun savePreferences(prefs: MarkPreferences) {
        _preferences.value = prefs
        scope.launch(Dispatchers.IO) {
            runCatching {
                VaultFileStore.atomicWriteText(MarkConfig.PREFERENCES_JSON, json.encodeToString(prefs))
            }
        }
    }

    fun setPowerMode(mode: String) {
        savePreferences(_preferences.value.copy(powerMode = mode))
    }

    fun setOfflineHardGate(enabled: Boolean) {
        savePreferences(_preferences.value.copy(offlineHardGate = enabled))
        com.example.mark2.domain.WebSearchClient.offlineGateProvider = { _preferences.value.offlineHardGate }
        logCrossAppInteraction("Privacy", "Offline Hard-Gate ${if (enabled) "ENABLED (Local-Only)" else "disabled"}")
    }

    fun setThemeMode(mode: com.example.mark2.ui.theme.MarkThemeMode) {
        savePreferences(_preferences.value.copy(themeMode = mode.name))
    }

    fun setEmbedModel(modelName: String) {
        savePreferences(_preferences.value.copy(embedModel = modelName))
    }

    fun setVoiceOutputEnabled(enabled: Boolean) {
        savePreferences(_preferences.value.copy(voiceOutputEnabled = enabled))
    }

    fun setTtsVoiceId(voiceId: String) {
        savePreferences(_preferences.value.copy(ttsVoiceId = voiceId))
    }

    fun setTtsSpeed(speed: Float) {
        savePreferences(_preferences.value.copy(ttsSpeed = speed.coerceIn(0.60f, 1.60f)))
    }

    fun setTtsModelName(modelName: String) {
        savePreferences(_preferences.value.copy(ttsModelName = modelName))
    }

    fun setTtsPitch(pitch: Float) {
        savePreferences(_preferences.value.copy(ttsPitch = pitch.coerceIn(0.80f, 1.20f)))
    }

    fun setTtsDelegate(delegate: String) {
        val norm = if (delegate.equals("CPU", true)) "CPU" else "GPU"
        savePreferences(_preferences.value.copy(ttsDelegate = norm))
    }

    fun setTtsVaryAgentTones(enabled: Boolean) {
        savePreferences(_preferences.value.copy(ttsVaryAgentTones = enabled))
    }

    fun setTtsStreamSentences(enabled: Boolean) {
        savePreferences(_preferences.value.copy(ttsStreamSentences = enabled))
    }

    fun updateStationVoiceProfile(stationId: String, profile: StationVoiceProfile) {
        val updated = _preferences.value.stationVoiceProfiles.toMutableMap()
        updated[stationId] = profile
        savePreferences(_preferences.value.copy(stationVoiceProfiles = updated))
    }

    fun resetAllStationVoiceProfiles() {
        savePreferences(_preferences.value.copy(stationVoiceProfiles = emptyMap()))
    }

    fun setSearchApiKeys(
        firecrawlApiKey: String,
        tavilyApiKey: String,
        exaApiKey: String = searchApiKeys.value.exa
    ) {
        val cleanFirecrawl = firecrawlApiKey.trim()
        val cleanTavily = tavilyApiKey.trim()
        val cleanExa = exaApiKey.trim()
        val ctx = appContext
        if (ctx != null) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    MarkSecretStore.saveSearchKeys(
                        context = ctx,
                        firecrawl = cleanFirecrawl,
                        tavily = cleanTavily,
                        exa = cleanExa
                    )
                }
            }
        } else {
            MarkSecretStore.updateInMemoryFallback(cleanFirecrawl, cleanTavily, cleanExa)
        }
    }

    fun resolveTaskWeightFollowup(followup: FollowupItem, chosenWeight: String) {
        val normWeight = chosenWeight.lowercase(Locale.getDefault())
        if (followup.relatedTask.isNotBlank()) {
            val updatedTasks = _activeTasks.value.map { t ->
                if (t.title.equals(followup.relatedTask, ignoreCase = true)) {
                    t.copy(weight = normWeight)
                } else t
            }
            saveTasks(updatedTasks)

            val updatedWeights = _preferences.value.learnedTaskWeights.toMutableMap()
            updatedWeights[followup.relatedTask.lowercase(Locale.getDefault())] = normWeight
            savePreferences(_preferences.value.copy(learnedTaskWeights = updatedWeights))
        }
        saveFollowups(_followups.value.filterNot { it.id == followup.id })
    }

    fun appendSessionExchange(
        userText: String,
        markText: String,
        targetSessionId: String? = null,
        toolTraceSummary: String = "",
        mutatedFiles: List<String> = emptyList(),
        injectedCards: List<InjectedCard> = emptyList()
    ) {
        val now = System.currentTimeMillis()
        val userTurn = SessionTurn(role = "user", text = userText.take(2000), timestamp = now)
        val markTurn = SessionTurn(
            role = "mark",
            text = markText.take(2000),
            timestamp = now + 1,
            toolTraceSummary = toolTraceSummary,
            mutatedFiles = mutatedFiles,
            injectedCards = injectedCards
        )
        val cleanMarkText = markText.replace(Regex("<think>[\\s\\S]*?</think>"), "").trim()
        val preview = cleanMarkText.take(100).replace("\n", " ").trim()

        mutateChatSessions { sessions ->
            val fallbackStation = if (_activeStation.value == com.example.mark2.domain.MarkStation.TASKER) {
                com.example.mark2.domain.MarkStation.OPS
            } else {
                _activeStation.value
            }
            val resolvedId = (targetSessionId ?: _activeSessionId.value)
                ?.takeIf { it.isNotBlank() && it != "station_tasker.json" }
                ?: fallbackStation.sessionFileName
            val idx = sessions.indexOfFirst { it.id == resolvedId }

            if (idx == -1) {
                val stationMatch = com.example.mark2.domain.MarkStation.activeStations.find { it.sessionFileName == resolvedId }
                val isOdysseusThread = resolvedId.startsWith("odysseus_")
                val initialTitle = stationMatch?.title ?: buildDeterministicChatTitle(userText)
                val newSession = ChatSession(
                    id = resolvedId,
                    title = initialTitle,
                    lastMessagePreview = preview,
                    updatedAt = now,
                    isPinned = false,
                    unreadCount = 0,
                    kind = when {
                        stationMatch != null -> "station"
                        isOdysseusThread -> "odysseus"
                        else -> "chat"
                    },
                    referenceContext = null,
                    turns = listOf(userTurn, markTurn)
                )
                sessions.add(newSession)
                _activeSessionId.value = resolvedId
            } else {
                val existing = sessions[idx]
                val autoTitle = if (existing.kind == "odysseus" && existing.turns.isEmpty() && existing.title == "New Research") {
                    buildDeterministicChatTitle(userText)
                } else {
                    existing.title
                }
                sessions[idx] = existing.copy(
                    title = autoTitle,
                    turns = existing.turns + listOf(userTurn, markTurn),
                    lastMessagePreview = preview,
                    updatedAt = now
                )
            }
            true
        }
    }

    fun appendAiProactiveMessage(
        sessionId: String,
        markText: String,
        title: String? = null,
        injectedCards: List<InjectedCard> = emptyList(),
        toolTraceSummary: String = "",
        mutatedFiles: List<String> = emptyList()
    ) {
        val now = System.currentTimeMillis()
        val cleanMarkText = markText.replace(Regex("<think>[\\s\\S]*?</think>"), "").trim()
        val preview = cleanMarkText.take(100).replace("\n", " ").trim()
        val markTurn = SessionTurn(
            role = "mark",
            text = markText.take(2000),
            timestamp = now,
            toolTraceSummary = toolTraceSummary,
            mutatedFiles = mutatedFiles,
            injectedCards = injectedCards
        )
        val normalizedId = if (sessionId == "station_tasker.json") {
            com.example.mark2.domain.MarkStation.MAIN.sessionFileName
        } else sessionId
        val shouldIncrementUnread = normalizedId != _activeSessionId.value

        mutateChatSessions { sessions ->
            val idx = sessions.indexOfFirst { it.id == normalizedId }
            val stationMatch = com.example.mark2.domain.MarkStation.activeStations.find { it.sessionFileName == normalizedId }
            if (idx == -1) {
                val newSession = ChatSession(
                    id = normalizedId,
                    title = title ?: stationMatch?.title ?: "Mark (Ops)",
                    lastMessagePreview = preview,
                    updatedAt = now,
                    isPinned = false,
                    unreadCount = if (shouldIncrementUnread) 1 else 0,
                    kind = if (stationMatch != null) "station" else "chat",
                    turns = listOf(markTurn)
                )
                sessions.add(newSession)
            } else {
                val existing = sessions[idx]
                sessions[idx] = existing.copy(
                    title = if (stationMatch != null) stationMatch.title else (title ?: existing.title),
                    turns = existing.turns + listOf(markTurn),
                    lastMessagePreview = preview,
                    updatedAt = now,
                    unreadCount = if (shouldIncrementUnread) existing.unreadCount + 1 else existing.unreadCount
                )
            }
            true
        }
    }

    /**
     * Archives the current rolling history of a persistent station (Ops, Sous Chef, Coach)
     * and resets its live context window while staying strictly pinned to that station.
     */
    fun resetStationContext(station: com.example.mark2.domain.MarkStation) {
        val effective = if (station == com.example.mark2.domain.MarkStation.TASKER) {
            com.example.mark2.domain.MarkStation.OPS
        } else station

        mutateChatSessions(allowMessageDrop = true) { sessions ->
            val idx = sessions.indexOfFirst { it.id == effective.sessionFileName }
            if (idx != -1) {
                val existing = sessions[idx]
                if (existing.turns.isNotEmpty()) {
                    val archiveDir = File(MarkConfig.SESSIONS_DIR, "archive").apply { mkdirs() }
                    val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val archiveFile = File(archiveDir, "${effective.stationId.lowercase(Locale.US)}_$stamp.json")
                    runCatching {
                        VaultFileStore.atomicWriteText(archiveFile, json.encodeToString(existing))
                    }
                }
                sessions[idx] = existing.copy(
                    title = effective.title,
                    turns = emptyList(),
                    lastMessagePreview = "",
                    unreadCount = 0,
                    updatedAt = System.currentTimeMillis()
                )
                true
            } else {
                sessions.add(
                    ChatSession(
                        id = effective.sessionFileName,
                        title = effective.title,
                        kind = "station",
                        updatedAt = System.currentTimeMillis()
                    )
                )
                true
            }
        }
        _activeStation.value = effective
        _activeSessionId.value = effective.sessionFileName
        _recentSession.value = emptyList()
    }

    /**
     * Creates a new multi-thread research session strictly pinned to Odysseus.
     */
    fun startNewOdysseusThread(initialTitle: String = "New Research"): String {
        val now = System.currentTimeMillis()
        val newId = "odysseus_${java.util.UUID.randomUUID()}"
        mutateChatSessions { sessions ->
            sessions.add(
                ChatSession(
                    id = newId,
                    title = initialTitle,
                    lastMessagePreview = "",
                    updatedAt = now,
                    isPinned = false,
                    unreadCount = 0,
                    kind = "odysseus",
                    turns = emptyList()
                )
            )
            true
        }
        _activeStation.value = com.example.mark2.domain.MarkStation.ODYSSEUS
        _activeSessionId.value = newId
        _recentSession.value = emptyList()
        return newId
    }

    /**
     * Backwards-compatible shim: never creates an unpinned blank chat.
     */
    fun startNewChatSession() {
        val current = _activeStation.value
        if (current == com.example.mark2.domain.MarkStation.ODYSSEUS) {
            startNewOdysseusThread()
        } else {
            resetStationContext(current)
        }
    }

    fun selectStation(station: com.example.mark2.domain.MarkStation) {
        val effective = if (station == com.example.mark2.domain.MarkStation.TASKER) {
            com.example.mark2.domain.MarkStation.OPS
        } else station
        _activeStation.value = effective
        mutateChatSessions { currentSessions ->
            val exists = currentSessions.any { it.id == effective.sessionFileName }
            if (!exists) {
                currentSessions.add(
                    ChatSession(
                        id = effective.sessionFileName,
                        title = effective.title,
                        kind = "station",
                        turns = emptyList()
                    )
                )
                true
            } else {
                false
            }
        }
        selectChatSession(effective.sessionFileName)
    }

    fun selectChatSession(sessionId: String) {
        val normalizedId = if (sessionId == "station_tasker.json") {
            com.example.mark2.domain.MarkStation.MAIN.sessionFileName
        } else sessionId

        _activeSessionId.value = normalizedId
        val existingKind = _chatSessions.value.firstOrNull { it.id == normalizedId }?.kind
        _activeStation.value = resolveStationForSession(normalizedId, existingKind)

        mutateChatSessions { sessions ->
            val idx = sessions.indexOfFirst { it.id == normalizedId }
            if (idx != -1 && sessions[idx].unreadCount != 0) {
                sessions[idx] = sessions[idx].copy(unreadCount = 0)
                true
            } else {
                false
            }
        }
    }

    fun togglePinChatSession(sessionId: String) {
        mutateChatSessions { sessions ->
            val idx = sessions.indexOfFirst { it.id == sessionId }
            if (idx != -1) {
                sessions[idx] = sessions[idx].copy(isPinned = !sessions[idx].isPinned)
                true
            } else false
        }
    }

    fun deleteChatSession(sessionId: String) {
        val coreStation = com.example.mark2.domain.MarkStation.activeStations.find { it.sessionFileName == sessionId }
        if (coreStation != null) {
            resetStationContext(coreStation)
            return
        }
        val fallbackStation = if (_activeStation.value == com.example.mark2.domain.MarkStation.TASKER) {
            com.example.mark2.domain.MarkStation.OPS
        } else _activeStation.value

        mutateChatSessions(allowMessageDrop = true) { sessions ->
            sessions.removeAll { it.id == sessionId }
        }
        if (_activeSessionId.value == sessionId) {
            selectStation(fallbackStation)
        }
    }

    fun createFollowupChatSession(title: String, openingQuestion: String, referenceContext: String) {
        val now = System.currentTimeMillis()
        val newId = java.util.UUID.randomUUID().toString()
        val markTurn = SessionTurn(role = "mark", text = openingQuestion.take(2000), timestamp = now)
        val preview = openingQuestion.take(100).replace("\n", " ").trim()

        mutateChatSessions { sessions ->
            sessions.add(
                ChatSession(
                    id = newId,
                    title = title,
                    lastMessagePreview = preview,
                    updatedAt = now,
                    isPinned = false,
                    unreadCount = 1,
                    kind = "followup",
                    referenceContext = "<in_reference_to>$referenceContext</in_reference_to>",
                    turns = listOf(markTurn)
                )
            )
            true
        }

        appContext?.let { ctx ->
            MarkNotificationHelper.notifyUnreadChat(ctx, newId, title, preview)
        }
    }

    fun clearRecentSession() {
        startNewChatSession()
    }

    // --- TASK, HABIT & CHORE UI HELPERS ---

    fun completeTask(task: TaskItem) {
        val now = System.currentTimeMillis()
        val updated = _activeTasks.value.map {
            if (it.title == task.title && it.assignedDay == task.assignedDay) {
                it.copy(completed = true, isBenched = false, completedAt = now)
            } else {
                it
            }
        }
        saveTasks(updated)
    }

    fun resolveNextConcreteOffDay(): Pair<String, String> {
        val today = LocalDate.now()
        for (offset in 0L..13L) {
            val candidate = today.plusDays(offset)
            val (shift, _) = com.example.mark2.domain.SituationCompiler.resolveShiftForDate(this, candidate)
            if (com.example.mark2.domain.TemporalCompass.parseShiftMinutes(shift) == null) {
                val shortDay = candidate.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.US)
                return Pair(shortDay, candidate.toString())
            }
        }
        val fallback = today.plusDays(1)
        return Pair(
            fallback.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.US),
            fallback.toString()
        )
    }

    fun updateTaskDay(task: TaskItem, newDay: String) {
        val cleanInput = newDay.trim()
        val validDayMap = mapOf(
            "mon" to "Mon", "monday" to "Mon",
            "tue" to "Tue", "tuesday" to "Tue",
            "wed" to "Wed", "wednesday" to "Wed",
            "thu" to "Thu", "thursday" to "Thu",
            "fri" to "Fri", "friday" to "Fri",
            "sat" to "Sat", "saturday" to "Sat",
            "sun" to "Sun", "sunday" to "Sun",
            "weekend" to "Weekend",
            "today" to SimpleDateFormat("EEE", Locale.US).format(Date())
        )

        val extractedDay = validDayMap.entries.firstOrNull { (k, _) ->
            cleanInput.equals(k, ignoreCase = true) ||
                    Regex("\\b$k\\b", RegexOption.IGNORE_CASE).containsMatchIn(cleanInput)
        }?.value

        val todayShort = SimpleDateFormat("EEE", Locale.US).format(Date())
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

        val resolvedTargetDay: String
        val resolvedIsoDate: String
        if (extractedDay == "Weekend") {
            val (offDay, offIso) = resolveNextConcreteOffDay()
            resolvedTargetDay = offDay
            resolvedIsoDate = offIso
        } else {
            resolvedTargetDay = extractedDay ?: todayShort
            resolvedIsoDate = if (resolvedTargetDay == todayShort) todayIso else task.scheduledDate
        }

        val updated = _activeTasks.value.map { existing ->
            if (existing.title == task.title && existing.created == task.created) {
                if (extractedDay != null && cleanInput.length <= 12) {
                    existing.copy(
                        assignedDay = resolvedTargetDay,
                        day = resolvedTargetDay,
                        scheduledDate = resolvedIsoDate,
                        isBenched = false,
                        rolloverCount = 0
                    )
                } else {
                    val updatedTitle = if (cleanInput.isNotBlank() && !existing.title.contains(cleanInput, true)) {
                        "${existing.title} — $cleanInput"
                    } else {
                        existing.title
                    }
                    existing.copy(
                        title = updatedTitle,
                        assignedDay = resolvedTargetDay,
                        day = resolvedTargetDay,
                        scheduledDate = resolvedIsoDate,
                        isBenched = false,
                        rolloverCount = 0
                    )
                }
            } else {
                existing
            }
        }
        saveTasks(updated)
    }

    fun approveTaskSlot(title: String): Boolean {
        val query = title.trim()
        if (query.isBlank()) return false
        var matched = false
        val updated = _activeTasks.value.map { existing ->
            if (!existing.completed &&
                (existing.title.equals(query, ignoreCase = true) || existing.title.contains(query, ignoreCase = true))
            ) {
                matched = true
                existing.copy(
                    slotStatus = "CONFIRMED",
                    proposedAt = 0L,
                    proposedSlotReason = ""
                )
            } else {
                existing
            }
        }
        if (matched) {
            saveTasks(updated)
            recordFileMutation("active_tasks.json")
            logCrossAppInteraction("Planner", "Approved slot for '$query'")
        }
        return matched
    }

    fun moveTaskSlot(title: String, newDay: String): Boolean {
        val query = title.trim()
        val dayInput = newDay.trim()
        if (query.isBlank() || dayInput.isBlank()) return false

        val (resolvedDay, resolvedDate) = if (dayInput.equals("Weekend", ignoreCase = true)) {
            resolveNextConcreteOffDay()
        } else {
            val isoMatch = Regex("""^\d{4}-\d{2}-\d{2}$""").matches(dayInput)
            if (isoMatch) {
                val parsed = runCatching { LocalDate.parse(dayInput) }.getOrNull()
                val shortDay = parsed?.dayOfWeek?.getDisplayName(java.time.format.TextStyle.SHORT, Locale.US)
                    ?: SimpleDateFormat("EEE", Locale.US).format(Date())
                shortDay to dayInput
            } else {
                val today = LocalDate.now()
                val cleanToken = dayInput.lowercase(Locale.US)
                val targetDate = when {
                    cleanToken == "today" -> today
                    cleanToken == "tomorrow" || cleanToken == "tmrw" -> today.plusDays(1)
                    else -> {
                        val prefix = cleanToken.removePrefix("next ").take(3)
                        val startOffset = if (cleanToken.startsWith("next ")) 7L else 0L
                        (startOffset..(startOffset + 6L)).firstOrNull { offset ->
                            today.plusDays(offset).dayOfWeek
                                .getDisplayName(java.time.format.TextStyle.SHORT, Locale.US)
                                .equals(prefix, ignoreCase = true)
                        }?.let { today.plusDays(it) } ?: today
                    }
                }
                val shortDay = targetDate.dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, Locale.US)
                shortDay to targetDate.toString()
            }
        }

        var matched = false
        val updated = _activeTasks.value.map { existing ->
            if (!existing.completed &&
                (existing.title.equals(query, ignoreCase = true) || existing.title.contains(query, ignoreCase = true))
            ) {
                matched = true
                existing.copy(
                    assignedDay = resolvedDay,
                    day = resolvedDay,
                    scheduledDate = resolvedDate,
                    isBenched = false,
                    rolloverCount = 0,
                    slotStatus = "CONFIRMED",
                    proposedAt = 0L,
                    proposedSlotReason = ""
                )
            } else {
                existing
            }
        }
        if (matched) {
            saveTasks(updated)
            recordFileMutation("active_tasks.json")
            logCrossAppInteraction("Planner", "Moved '$query' to $resolvedDay ($resolvedDate)")
        }
        return matched
    }

    fun cycleTaskPriority(task: TaskItem) {
        val nextPriority = when (task.priority.lowercase(Locale.getDefault())) {
            "low" -> "medium"
            "medium", "med" -> "high"
            else -> "low"
        }
        val updated = _activeTasks.value.map {
            if (it.title == task.title && it.assignedDay == task.assignedDay) {
                it.copy(priority = nextPriority)
            } else it
        }
        saveTasks(updated)
    }

    fun toggleHabitDay(habitName: String, dayCode: String) {
        val normalize = { s: String ->
            s.replace(Regex("\\btracker\\b", RegexOption.IGNORE_CASE), "").trim()
        }
        val targetClean = normalize(habitName)
        val currentWeek = currentIsoWeekKey()
        val (rolledList, _) = applyIsoWeekRolloverToHabits(_habits.value)
        val currentList = rolledList.toMutableList()

        if (currentList.isEmpty()) {
            currentList.add(HabitItem(name = "Reading", target = 7, isoWeek = currentWeek))
            currentList.add(HabitItem(name = "Journaling", target = 7, isoWeek = currentWeek))
        }

        var matched = false
        val updated = currentList.map { habit ->
            if (normalize(habit.name).equals(targetClean, ignoreCase = true)) {
                matched = true
                val days = habit.daysLogged.toMutableList()
                if (days.contains(dayCode)) days.remove(dayCode) else days.add(dayCode)
                habit.copy(daysLogged = days, isoWeek = currentWeek)
            } else habit
        }.toMutableList()

        if (!matched && targetClean.isNotBlank()) {
            updated.add(HabitItem(name = targetClean, target = 7, daysLogged = listOf(dayCode), isoWeek = currentWeek))
        }

        saveHabits(updated)
        scope.launch(Dispatchers.IO) {
            runCatching {
                com.example.mark2.domain.CoachTelemetryAggregator.refresh(this@VaultRepository)
                com.example.mark2.domain.Planner(this@VaultRepository).compileStationSitreps(LocalDate.now())
            }
        }
    }

    fun updateChoreDay(chore: ChoreItem, newDay: String) {
        val updated = _chores.value.map {
            if (it.title == chore.title) it.copy(assignedDay = newDay, anchorDay = newDay, nextDue = "") else it
        }
        saveChores(updated)
    }

    fun computeNextChoreDueDate(chore: ChoreItem, completedDate: LocalDate): LocalDate {
        val count = chore.intervalCount.coerceAtLeast(1).toLong()
        val unit = chore.intervalUnit.trim().lowercase(Locale.US)
        val freq = chore.frequency.trim().lowercase(Locale.US)
        return when {
            unit.startsWith("day") || unit == "today" || unit == "daily" ->
                completedDate.plusDays(count)
            unit.contains("bi") || freq.contains("biweek") || freq.contains("every_2_week") ->
                completedDate.plusWeeks(2L * count)
            unit.startsWith("month") ->
                completedDate.plusMonths(count)
            unit.startsWith("year") ->
                completedDate.plusYears(count)
            else ->
                completedDate.plusWeeks(count)
        }
    }

    fun toggleChoreCompletion(chore: ChoreItem, completed: Boolean? = null) {
        val logicalDate = com.example.mark2.domain.SchedulePhaseResolver.resolveCurrentPhase(
            workSchedule = _workSchedule.value,
            now = java.util.Calendar.getInstance(),
            scheduleOverrides = _scheduleOverrides.value
        ).logicalDate
        val logicalIso = logicalDate.toString()
        val currentlyDone = chore.lastCompleted.trim() == logicalIso
        val targetDone = completed ?: !currentlyDone
        val nextDueIso = if (targetDone) computeNextChoreDueDate(chore, logicalDate).toString() else ""

        val updated = _chores.value.map { existing ->
            if (existing.title.equals(chore.title, ignoreCase = true)) {
                if (targetDone) {
                    existing.copy(lastCompleted = logicalIso, nextDue = nextDueIso)
                } else {
                    existing.copy(lastCompleted = "", nextDue = "")
                }
            } else {
                existing
            }
        }
        saveChores(updated)
        recordFileMutation("Recurring_Chores.json")
    }

    fun saveProposals(items: List<ProposalItem>) {
        _proposals.value = items
        saveJsonSafe(MarkConfig.PROPOSALS_JSON, items)
    }

    fun saveArtifacts(items: List<PrepArtifact>) {
        _artifacts.value = items
        saveJsonSafe(MarkConfig.PREP_ARTIFACTS_JSON, items)
    }

    fun resolveInteractiveArtifactFile(
        title: String,
        existingId: String? = null
    ): File? {
        val cleanTitle = title.trim().ifBlank { "Mini App" }
        val safeSlug = cleanTitle
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9]+"""), "_")
            .trim('_')
            .take(44)
            .ifBlank { "artifact_${cleanTitle.hashCode().toUInt()}" }

        val dir = MarkConfig.FOLDER_ARTIFACTS.apply { mkdirs() }
        val current = _artifacts.value
        val matchIdx = current.indexOfFirst { item ->
            (existingId != null && item.id == existingId) ||
                item.taskTitle.equals(cleanTitle, ignoreCase = true) ||
                item.filePath.endsWith("/$safeSlug.html", ignoreCase = true)
        }
        val existingSafeFile = if (matchIdx >= 0 && current[matchIdx].filePath.isNotBlank()) {
            resolveArtifactFile(current[matchIdx].filePath)
        } else {
            null
        }
        return existingSafeFile?.also { it.parentFile?.mkdirs() }
            ?: VaultFileStore.resolveWithinRoot(dir, "$safeSlug.html")
    }

    fun saveInteractiveArtifact(
        title: String,
        summary: String,
        htmlContent: String,
        existingId: String? = null
    ): PrepArtifact {
        val cleanTitle = title.trim().ifBlank { "Mini App" }
        val cleanSummary = summary.trim().ifBlank { "Interactive HTML mini-app" }
        val safeSlug = cleanTitle
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9]+"""), "_")
            .trim('_')
            .take(44)
            .ifBlank { "artifact_${cleanTitle.hashCode().toUInt()}" }

        val current = _artifacts.value.toMutableList()
        val matchIdx = current.indexOfFirst { item ->
            (existingId != null && item.id == existingId) ||
                item.taskTitle.equals(cleanTitle, ignoreCase = true) ||
                item.filePath.endsWith("/$safeSlug.html", ignoreCase = true)
        }
        val targetFile = resolveInteractiveArtifactFile(cleanTitle, existingId)
            ?: throw SecurityException("Artifact file path escapes 06_Artifacts/")

        VaultFileStore.atomicWriteText(targetFile, htmlContent, allowShrinkToEmpty = true)

        val record = if (matchIdx >= 0) {
            current[matchIdx].copy(
                taskTitle = cleanTitle,
                summary = cleanSummary,
                artifactType = "WEB_APP",
                htmlContent = htmlContent,
                filePath = targetFile.absolutePath,
                created = System.currentTimeMillis()
            ).also { current[matchIdx] = it }
        } else {
            PrepArtifact(
                taskTitle = cleanTitle,
                summary = cleanSummary,
                artifactType = "WEB_APP",
                htmlContent = htmlContent,
                filePath = targetFile.absolutePath,
                created = System.currentTimeMillis()
            ).also { current.add(0, it) }
        }

        saveArtifacts(current)
        recordFileMutation("06_Artifacts/${targetFile.name}")
        recordFileMutation("prep_artifacts.json")
        logCrossAppInteraction("Artifacts", "Saved interactive artifact '$cleanTitle'")
        return record
    }

    fun deleteArtifact(artifactId: String) {
        val target = _artifacts.value.firstOrNull { it.id == artifactId }
        if (target != null && target.filePath.isNotBlank()) {
            val safeFile = resolveArtifactFile(target.filePath)
            if (safeFile != null) {
                runCatching { safeFile.delete() }
            }
        }
        val updated = _artifacts.value.filterNot { it.id == artifactId }
        saveArtifacts(updated)
    }

    fun unbenchTask(task: TaskItem, newDay: String) {
        val resolvedTargetDay: String
        val resolvedIsoDate: String
        if (newDay.equals("Weekend", ignoreCase = true)) {
            val (offDay, offIso) = resolveNextConcreteOffDay()
            resolvedTargetDay = offDay
            resolvedIsoDate = offIso
        } else {
            resolvedTargetDay = newDay
            resolvedIsoDate = task.scheduledDate
        }

        val updated = _activeTasks.value.map {
            if (it.title == task.title) {
                it.copy(
                    isBenched = false,
                    assignedDay = resolvedTargetDay,
                    day = resolvedTargetDay,
                    scheduledDate = resolvedIsoDate
                )
            } else it
        }
        saveTasks(updated)
    }

    fun resolveFollowup(followup: FollowupItem, answer: String, context: Context? = null) {
        when (followup.kind) {
            "weight_clarification" -> {
                resolveTaskWeightFollowup(followup, answer)
                return
            }
            "learning" -> {
                val prefsFile = MarkConfig.PREFERENCES_FILE
                val cleanRule = "- [Learned] ${answer.trim()}"
                val existing = if (prefsFile.exists()) VaultFileStore.readTextSafe(prefsFile).trimEnd() else "# Preferences"
                VaultFileStore.atomicWriteText(prefsFile, "$existing\n$cleanRule\n")
            }
            else -> {
                if (followup.relatedTask.isNotBlank()) {
                    val updated = _activeTasks.value.map { t ->
                        if (t.title.equals(followup.relatedTask, ignoreCase = true)) {
                            t.copy(assignedDay = answer, day = answer)
                        } else t
                    }
                    saveTasks(updated)
                }
            }
        }
        saveFollowups(_followups.value.filterNot { it.id == followup.id })
    }

    // --- SEMANTIC GROCERY PREFERENCE & STORE ROUTING ---

    fun findGrocerySuggestion(rawInput: String): GroceryPrefItem? {
        val clean = rawInput.trim().lowercase(Locale.getDefault())
        if (clean.length < 2) return null
        val prefs = _preferences.value.groceryPreferences

        return prefs.firstOrNull { pref ->
            val kw = pref.keyword.lowercase(Locale.getDefault())
            !kw.startsWith("__") && (clean == kw || (kw.startsWith(clean) && clean.length >= 3))
        }
    }

    suspend fun resolveSemanticGroceryItem(
        rawInput: String,
        manualCategory: String = "Auto",
        manualStore: String = "",
        applySuggestion: Boolean = false
    ): String = withContext(Dispatchers.IO) {
        val clean = rawInput.trim()
        if (clean.isEmpty()) return@withContext ""

        val exactPref = _preferences.value.groceryPreferences.firstOrNull {
            it.keyword.equals(clean, ignoreCase = true)
        }

        val resolvedName = if (exactPref != null && (applySuggestion || clean.equals(exactPref.keyword, ignoreCase = true))) {
            exactPref.preferredItem
        } else {
            clean
        }

        val resolvedCategory = when {
            manualCategory != "Auto" && manualCategory.isNotBlank() -> manualCategory
            exactPref != null -> exactPref.category
            else -> inferGroceryCategory(clean)
        }

        val resolvedStore = when {
            manualStore.isNotBlank() -> manualStore.trim()
            exactPref != null -> exactPref.preferredStore
            else -> ""
        }

        if (manualStore.isNotBlank()) {
            upsertGroceryPreference(
                keyword = clean.lowercase(Locale.getDefault()),
                preferredItem = resolvedName,
                category = resolvedCategory,
                preferredStore = manualStore.trim()
            )
        }

        buildString {
            append(resolvedName)
            if (resolvedStore.isNotBlank()) append(" [$resolvedStore]")
            if (resolvedCategory.isNotBlank()) append(" • $resolvedCategory")
        }
    }

    fun upsertGroceryPreference(
        keyword: String,
        preferredItem: String,
        category: String,
        preferredStore: String
    ) {
        val current = _preferences.value.groceryPreferences.toMutableList()
        val idx = current.indexOfFirst { it.keyword.equals(keyword, ignoreCase = true) }
        val newEntry = GroceryPrefItem(
            keyword = keyword.trim(),
            preferredItem = preferredItem.trim().ifEmpty { keyword.trim() },
            category = category.trim().ifEmpty { "Pantry" },
            preferredStore = preferredStore.trim()
        )
        if (idx >= 0) {
            current[idx] = newEntry
        } else {
            current.add(newEntry)
        }
        savePreferences(_preferences.value.copy(groceryPreferences = current))
    }

    fun setPreferredGroceryStore(storeName: String) {
        val cleanStore = storeName.trim()
        if (cleanStore.isBlank()) return
        upsertGroceryPreference(
            keyword = "__default_store__",
            preferredItem = "Default Store",
            category = "Default Store",
            preferredStore = cleanStore
        )
    }

    private fun inferGroceryCategory(item: String): String {
        val l = item.lowercase(Locale.getDefault())
        return when {
            listOf("milk", "cheese", "butter", "yogurt", "cream", "egg").any { l.contains(it) } -> "Dairy & Eggs"
            listOf("apple", "onion", "garlic", "herb", "basil", "lemon", "lime", "greens", "produce", "mushroom").any { l.contains(it) } -> "Produce"
            listOf("chicken", "beef", "pork", "fish", "salmon", "steak", "meat").any { l.contains(it) } -> "Meat & Seafood"
            listOf("coffee", "espresso", "tea", "bean").any { l.contains(it) } -> "Pantry & Coffee"
            else -> "Pantry"
        }
    }

    fun mutateLivingMarkdown(
        file: File,
        defaultHeader: String,
        additions: List<String> = emptyList(),
        completions: List<String> = emptyList(),
        removals: List<String> = emptyList()
    ) {
        val bannedPhrases = listOf(
            "specific grocery", "household or pantry",
            "currently in stock", "finished shopping"
        )

        var content = if (file.exists()) VaultFileStore.readTextSafe(file) else defaultHeader

        for (item in additions) {
            var cleanItem = item.trim()
            if (cleanItem.isEmpty() || bannedPhrases.any { cleanItem.contains(it, true) }) continue

            if (file.name == "Grocery_List.md") {
                val matchedPref = _preferences.value.groceryPreferences.firstOrNull {
                    it.keyword.equals(cleanItem, ignoreCase = true)
                }
                if (matchedPref != null) {
                    val storeTag = if (matchedPref.preferredStore.isNotBlank()) " [${matchedPref.preferredStore}]" else ""
                    val catTag = if (matchedPref.category.isNotBlank()) " • ${matchedPref.category}" else ""
                    cleanItem = "${matchedPref.preferredItem}$storeTag$catTag"
                }
            }

            if (!content.contains(cleanItem, ignoreCase = true)) {
                content = content.trimEnd() + "\n- [ ] $cleanItem\n"
            }
        }

        for (item in completions) {
            val cleanItem = item.trim()
            if (cleanItem.isEmpty()) continue
            val pattern = Pattern.compile(
                "-\\s*\\[\\s*\\]\\s*(.*${Pattern.quote(cleanItem)}.*)",
                Pattern.CASE_INSENSITIVE
            )
            val matcher = pattern.matcher(content)
            if (matcher.find()) {
                content = matcher.replaceAll("- [x] $1")
            }
        }

        for (item in removals) {
            val cleanItem = item.trim()
            if (cleanItem.isEmpty()) continue
            val lines = content.lines()
            content = lines.filterNot { it.contains(cleanItem, ignoreCase = true) }.joinToString("\n") + "\n"
        }

        VaultFileStore.atomicWriteText(file, content)
        if (file.name == "Grocery_List.md") reloadGroceries()
        if (file.name == "Household_Inventory.md") reloadInventory()
        if (file.name == "Meal_Plan.md") reloadMealPlan()
        recordFileMutation(file.name)
    }

    // --- SHREDDER LOGIC ---

    fun shredCompletedAndArchived(clearSessionBuffer: Boolean = false): String {
        var shreddedTasks = 0
        var shreddedGroceries = 0
        var shreddedArchives = 0

        val remainingTasks = _activeTasks.value.filter {
            if (it.completed) {
                shreddedTasks++
                false
            } else true
        }
        if (shreddedTasks > 0) saveTasks(remainingTasks)

        if (MarkConfig.GROCERY_FILE.exists()) {
            val lines = VaultFileStore.readTextSafe(MarkConfig.GROCERY_FILE).lines()
            val kept = lines.filterNot { line ->
                val isChecked = Regex("^\\s*-\\s*\\[[xX]\\]\\s*.+$").matches(line)
                if (isChecked) shreddedGroceries++
                isChecked
            }
            VaultFileStore.atomicWriteText(MarkConfig.GROCERY_FILE, kept.joinToString("\n") + "\n")
            reloadGroceries()
        }

        if (MarkConfig.FOLDER_ARCHIVE.exists()) {
            MarkConfig.FOLDER_ARCHIVE.listFiles()?.forEach { f ->
                if (f.isFile && f.delete()) shreddedArchives++
            }
        }

        if (clearSessionBuffer) {
            clearRecentSession()
        }

        return "Shredded $shreddedTasks task(s), $shreddedGroceries checked grocery item(s), and $shreddedArchives archive file(s)."
    }

    data class ShredCandidate(
        val id: String,
        val title: String,
        val kind: String,
        val detail: String
    )

    fun getShredCandidates(): List<ShredCandidate> {
        val candidates = mutableListOf<ShredCandidate>()

        if (MarkConfig.FOLDER_ARCHIVE.exists()) {
            MarkConfig.FOLDER_ARCHIVE.listFiles()?.forEach { f ->
                if (f.isFile && !VaultFileStore.isIgnoredSyncFile(f)) {
                    candidates.add(
                        ShredCandidate(
                            id = "file:${f.absolutePath}",
                            title = f.name,
                            kind = "archive_file",
                            detail = "99_Archive • ${f.length() / 1024} KB"
                        )
                    )
                }
            }
        }

        _activeTasks.value.filter { it.completed }.forEach { t ->
            candidates.add(
                ShredCandidate(
                    id = "task:${t.title}",
                    title = t.title,
                    kind = "completed_task",
                    detail = "Completed Task (${t.assignedDay})"
                )
            )
        }

        _groceries.value.filter { it.checked }.forEach { g ->
            candidates.add(
                ShredCandidate(
                    id = "grocery:${g.text}",
                    title = g.text,
                    kind = "checked_grocery",
                    detail = "Checked off in Grocery_List.md"
                )
            )
        }

        return candidates
    }

    fun executeApprovedShred(approvedIds: Set<String>): String {
        var deletedCount = 0

        approvedIds.filter { it.startsWith("file:") }.forEach { id ->
            val f = File(id.removePrefix("file:"))
            if (f.exists() && f.delete()) deletedCount++
        }

        val taskTitles = approvedIds.filter { it.startsWith("task:") }.map { it.removePrefix("task:") }.toSet()
        if (taskTitles.isNotEmpty()) {
            val remaining = _activeTasks.value.filterNot { it.completed && it.title in taskTitles }
            deletedCount += (_activeTasks.value.size - remaining.size)
            saveTasks(remaining)
        }

        val groceryTexts = approvedIds.filter { it.startsWith("grocery:") }.map { it.removePrefix("grocery:") }.toSet()
        if (groceryTexts.isNotEmpty() && MarkConfig.GROCERY_FILE.exists()) {
            val kept = VaultFileStore.readTextSafe(MarkConfig.GROCERY_FILE).lines().filterNot { line ->
                groceryTexts.any { g -> line.contains(g, ignoreCase = true) && line.contains("[x]", ignoreCase = true) }
            }
            VaultFileStore.atomicWriteText(MarkConfig.GROCERY_FILE, kept.joinToString("\n") + "\n")
            deletedCount += groceryTexts.size
            reloadGroceries()
        }

        return "Shredded $deletedCount approved item(s)."
    }

    // --- NOTE & ATTACHMENT SAVING ---

    fun resolveCaptureTargetFile(
        subfolder: String = "00_Inbox",
        title: String = ""
    ): Pair<String, File>? {
        val allowedFolders = MarkConfig.NOTE_CAPTURE_FOLDERS + "00_Inbox"
        val safeSubfolder = subfolder.trim().takeIf { it in allowedFolders } ?: "00_Inbox"
        val targetDir = VaultFileStore.resolveWithinRoot(MarkConfig.VAULT_ROOT, safeSubfolder)
            ?: return null
        if (!targetDir.exists()) {
            targetDir.mkdirs()
        }
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
        val safeTitle = title.trim().replace(Regex("[^a-zA-Z0-9_-]"), "_").take(35)
        val fileName = if (safeTitle.isNotEmpty()) "${safeTitle}_$timeStamp.md" else "capture_$timeStamp.md"
        val file = VaultFileStore.resolveWithinRoot(targetDir, fileName) ?: return null
        return safeSubfolder to file
    }

    fun saveCaptureToFile(
        file: File,
        content: String,
        title: String = ""
    ): Boolean {
        return try {
            val body = if (title.isNotBlank() && !content.trimStart().startsWith("# ")) {
                "# ${title.trim()}\n\n$content"
            } else {
                content
            }
            VaultFileStore.atomicWriteText(file, body)
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    fun saveCapture(
        content: String,
        subfolder: String = "00_Inbox",
        title: String = ""
    ): Boolean {
        val (_, file) = resolveCaptureTargetFile(subfolder, title) ?: return false
        return saveCaptureToFile(file, content, title)
    }

    fun copyAttachmentToVault(context: Context, uri: Uri, subfolder: String): File? {
        return try {
            val subDir = VaultFileStore.resolveWithinRoot(MarkConfig.VAULT_ROOT, subfolder)
                ?: return null
            val attachDir = VaultFileStore.resolveWithinRoot(subDir, "attachments")
                ?: return null
            if (!attachDir.exists()) attachDir.mkdirs()

            var rawDisplayName = "attachment_${System.currentTimeMillis()}"
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (nameIndex != -1 && cursor.moveToFirst()) {
                    cursor.getString(nameIndex)?.let { rawDisplayName = it }
                }
            }
            val displayName = rawDisplayName
                .replace("/", "_")
                .replace("\\", "_")
                .replace("..", "_")
                .replace(Regex("[^a-zA-Z0-9._-]"), "_")
                .trimStart('.')
                .ifBlank { "attachment_${System.currentTimeMillis()}" }

            val destFile = VaultFileStore.resolveWithinRoot(attachDir, displayName) ?: return null
            context.contentResolver.openInputStream(uri)?.use { input ->
                destFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            runCatching {
                val internalMirrorDir = File(context.filesDir, "chat_attachments").apply { mkdirs() }
                val mirrorFile = VaultFileStore.resolveWithinRoot(internalMirrorDir, displayName)
                if (mirrorFile != null) {
                    destFile.copyTo(mirrorFile, overwrite = true)
                }
            }
            val captureRouter = com.example.mark2.domain.CaptureRouter(this)
            captureRouter.triggerRecipeFolderAutoIngest(context)
            com.example.mark2.domain.SleepTimeWorker.triggerImmediatePass(context)
            destFile
        } catch (e: Exception) {
            e.printStackTrace()
            null
        }
    }

    fun resolveVaultFile(fileName: String): File? {
        val direct = VaultFileStore.resolveWithinRoot(MarkConfig.VAULT_ROOT, fileName) ?: return null
        if (direct.exists() && direct.isFile) return direct
        val targetName = fileName.trim().substringAfterLast("/").substringAfterLast("\\")
        if (targetName.isBlank() || targetName == "." || targetName == "..") return null
        val found = MarkConfig.VAULT_ROOT.walkTopDown()
            .maxDepth(3)
            .firstOrNull {
                it.isFile && !VaultFileStore.isIgnoredSyncFile(it) && it.name.equals(targetName, ignoreCase = true)
            } ?: return null
        val canonicalRoot = runCatching { MarkConfig.VAULT_ROOT.canonicalFile.toPath() }.getOrNull() ?: return null
        val canonicalFound = runCatching { found.canonicalFile.toPath() }.getOrNull() ?: return null
        return if (canonicalFound.startsWith(canonicalRoot)) found.canonicalFile else null
    }

    /**
     * Resolves [relPath] strictly within [MarkConfig.VAULT_ROOT]. For canonical living docs
     * (`Grocery_List.md`, `Meal_Plan.md`, `Household_Inventory.md`, `Work_Schedule.md`,
     * `03_Life_Admin/Athletics_Log.md`), atomically initializes the file with a clean `# <Title>\n`
     * header if it does not exist yet so fresh-vault taps open the editor directly.
     */
    fun resolveOrCreateLivingDoc(relPath: String): File? {
        val existedBefore = VaultFileStore.resolveWithinRoot(MarkConfig.VAULT_ROOT, relPath)?.exists() == true
        val resolved = resolveOrCreateLivingDocInRoot(MarkConfig.VAULT_ROOT, relPath)
        if (resolved != null && !existedBefore && resolved.exists()) {
            val normalizedRel = relPath.trim().replace('\\', '/')
            recordFileMutation(normalizedRel)
        }
        return resolved ?: resolveVaultFile(relPath)
    }

    // --- INTERNAL SERIALIZATION HELPERS ---

    private inline fun <reified T> loadJsonListSafe(file: File): List<T> {
        if (!file.exists()) return emptyList()
        return try {
            val raw = VaultFileStore.readTextSafe(file)
            if (raw.isBlank()) emptyList() else json.decodeFromString(raw)
        } catch (e: Exception) {
            e.printStackTrace()
            emptyList()
        }
    }

    private inline fun <reified T> saveJsonSafe(file: File, data: List<T>) {
        val snapshot = data.toList()
        scope.launch(Dispatchers.IO) {
            runCatching {
                VaultFileStore.atomicWriteText(file, json.encodeToString(snapshot))
            }
        }
    }

    private fun parseMarkdownChecklist(file: File): List<MarkdownListItem> {
        if (!file.exists()) return emptyList()
        val banned = listOf(
            "specific grocery", "household or pantry",
            "currently in stock", "finished shopping"
        )
        val items = mutableListOf<MarkdownListItem>()
        try {
            VaultFileStore.readTextSafe(file).lines().forEach { line ->
                val match = Regex("^\\s*-\\s*\\[([ xX])\\]\\s*(.+)$").find(line)
                if (match != null) {
                    val checked = match.groupValues[1].equals("x", ignoreCase = true)
                    val text = match.groupValues[2].trim()
                    if (text.isNotEmpty() && !banned.any { text.contains(it, true) }) {
                        items.add(MarkdownListItem(text, checked))
                    }
                }
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
        return items
    }

    private fun migrateLegacyVaultPathsOnStartup() {
        // 1. Migrate 05_Artifacts -> 06_Artifacts cleanly and rewrite prep_artifacts.json paths
        val legacyArtifactsDir = File(MarkConfig.VAULT_ROOT, "05_Artifacts")
        if (legacyArtifactsDir.exists() && legacyArtifactsDir.isDirectory) {
            val newArtifactsDir = MarkConfig.FOLDER_ARTIFACTS.apply { mkdirs() }
            legacyArtifactsDir.listFiles()?.forEach { child ->
                if (child.isFile) {
                    val dest = File(newArtifactsDir, child.name)
                    runCatching {
                        if (!dest.exists()) {
                            if (!child.renameTo(dest)) {
                                child.copyTo(dest, overwrite = true)
                                child.delete()
                            }
                        } else {
                            // Keep newer copy in 06_Artifacts and archive duplicate safely
                            if (child.lastModified() > dest.lastModified()) {
                                child.copyTo(dest, overwrite = true)
                            }
                            val cleanupDir = File(MarkConfig.FOLDER_ARCHIVE, "Legacy_Cleanup").apply { mkdirs() }
                            val archivedDup = File(cleanupDir, "05_Artifacts_${System.currentTimeMillis()}_${child.name}")
                            if (!child.renameTo(archivedDup)) {
                                child.copyTo(archivedDup, overwrite = true)
                                child.delete()
                            }
                        }
                    }
                }
            }

            if (MarkConfig.PREP_ARTIFACTS_JSON.exists()) {
                runCatching {
                    val loaded = loadJsonListSafe<PrepArtifact>(MarkConfig.PREP_ARTIFACTS_JSON)
                    var pathRewritten = false
                    val migrated = loaded.map { art ->
                        if (art.filePath.contains("05_Artifacts", ignoreCase = true)) {
                            pathRewritten = true
                            val fileName = File(art.filePath).name
                            art.copy(filePath = File(newArtifactsDir, fileName).absolutePath)
                        } else {
                            art
                        }
                    }
                    if (pathRewritten) {
                        VaultFileStore.atomicWriteText(
                            MarkConfig.PREP_ARTIFACTS_JSON,
                            json.encodeToString(migrated)
                        )
                    }
                }
            }

            // Remove empty 05_Artifacts folder only when empty
            runCatching {
                if (legacyArtifactsDir.listFiles().isNullOrEmpty()) {
                    legacyArtifactsDir.delete()
                }
            }
        }

        // 2. One-time canonical migration: User_Profile.md -> User_Information.md (if canonical missing)
        val legacyProfile = File(MarkConfig.VAULT_ROOT, "User_Profile.md")
        if (legacyProfile.exists() && legacyProfile.isFile && !MarkConfig.USER_INFO_FILE.exists()) {
            runCatching {
                val target = MarkConfig.USER_INFO_FILE
                target.parentFile?.mkdirs()
                VaultFileStore.atomicWriteText(target, VaultFileStore.readTextSafe(legacyProfile))
                val cleanupDir = File(MarkConfig.FOLDER_ARCHIVE, "Legacy_Cleanup").apply { mkdirs() }
                val archived = File(cleanupDir, "User_Profile.md")
                if (!legacyProfile.renameTo(archived)) {
                    legacyProfile.copyTo(archived, overwrite = true)
                    legacyProfile.delete()
                }
            }
        }

        // 3. Seed clean, code-agnostic Core-3 templates only when missing or blank
        com.example.mark2.domain.CoreMemoryManager.ensureCoreThreeFilesExist()
    }

    private fun repairAndSanitizeVaultOnStartup() {
        migrateLegacyVaultPathsOnStartup()

        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val todayShort = SimpleDateFormat("EEE", Locale.US).format(Date())
        val validDays = setOf("mon", "tue", "wed", "thu", "fri", "sat", "sun", "weekend", "today")

        if (MarkConfig.ACTIVE_TASKS_JSON.exists()) {
            runCatching {
                var raw = VaultFileStore.readTextSafe(MarkConfig.ACTIVE_TASKS_JSON)
                if (raw.contains("\"task\":")) {
                    raw = raw.replace("\"task\":", "\"title\":")
                    VaultFileStore.atomicWriteText(MarkConfig.ACTIVE_TASKS_JSON, raw)
                }

                val loaded = loadJsonListSafe<TaskItem>(MarkConfig.ACTIVE_TASKS_JSON)
                var modified = false
                val cleaned = loaded.map { t ->
                    val dayTrim = t.day.trim()
                    if (dayTrim.length > 9 && !validDays.contains(dayTrim.lowercase(Locale.US))) {
                        modified = true
                        val mergedTitle = if (t.title.contains(dayTrim, ignoreCase = true)) {
                            t.title
                        } else {
                            "${t.title} ($dayTrim)"
                        }
                        t.copy(
                            title = mergedTitle,
                            assignedDay = todayShort,
                            day = todayShort,
                            scheduledDate = todayIso,
                            isBenched = false,
                            rolloverCount = 0
                        )
                    } else {
                        t
                    }
                }
                if (modified) {
                    VaultFileStore.atomicWriteText(MarkConfig.ACTIVE_TASKS_JSON, json.encodeToString(cleaned))
                }
            }
        }
    }

    private fun normalizeStoreName(raw: String): String = raw.trim()

    private fun saveZonedInventory(items: List<InventoryZoneItem>) {
        val file = MarkConfig.INVENTORY_FILE
        val refrigerator = items.filter { it.zone.equals("Refrigerator", ignoreCase = true) }
        val freezer = items.filter { it.zone.equals("Freezer", ignoreCase = true) }
        val pantry = items.filter { it.zone.equals("Pantry", ignoreCase = true) }

        val newContent = buildString {
            appendLine("# Household Inventory")
            appendLine()
            appendLine("## Refrigerator")
            refrigerator.forEach {
                val box = if (it.checked) "[x]" else "[ ]"
                appendLine("- $box ${it.name}")
            }
            appendLine()
            appendLine("## Freezer")
            freezer.forEach {
                val box = if (it.checked) "[x]" else "[ ]"
                appendLine("- $box ${it.name}")
            }
            appendLine()
            appendLine("## Pantry")
            pantry.forEach {
                val box = if (it.checked) "[x]" else "[ ]"
                appendLine("- $box ${it.name}")
            }
        }
        VaultFileStore.atomicWriteText(file, newContent)
        reloadInventory()
        recordFileMutation("Household_Inventory.md")
    }

    private fun saveStoreGroupedGroceries(items: List<StoreGroupedGroceryItem>) {
        val file = MarkConfig.GROCERY_FILE
        val stores = items.groupBy { normalizeStoreName(it.store).ifBlank { "Unassigned" } }
        val newContent = buildString {
            appendLine("# Grocery List")
            stores.forEach { (store, storeItems) ->
                if (storeItems.isNotEmpty()) {
                    appendLine()
                    appendLine("## $store")
                    storeItems.forEach {
                        val box = if (it.checked) "[x]" else "[ ]"
                        appendLine("- $box ${it.name}")
                    }
                }
            }
        }
        VaultFileStore.atomicWriteText(file, newContent)
        reloadGroceries()
        recordFileMutation("Grocery_List.md")
    }

    fun addOrUpdateInventoryItem(name: String, zone: String) {
        val clean = name.trim()
        if (clean.isEmpty()) return
        val current = _zonedInventory.value.toMutableList()
        val existingIdx = current.indexOfFirst { it.name.equals(clean, ignoreCase = true) }
        if (existingIdx >= 0) {
            current[existingIdx] = current[existingIdx].copy(zone = zone, checked = false)
        } else {
            val id = "${zone.lowercase(Locale.US)}|${clean.lowercase(Locale.US)}|${current.size}"
            current.add(InventoryZoneItem(id = id, name = clean, zone = zone, checked = false))
        }
        saveZonedInventory(current)
    }

    fun renameInventoryItem(oldName: String, newName: String, zone: String, itemId: String? = null) {
        val cleanNew = newName.trim()
        if (cleanNew.isEmpty()) return
        val current = _zonedInventory.value.toMutableList()
        val idx = when {
            !itemId.isNullOrBlank() -> current.indexOfFirst { it.id == itemId }
            else -> -1
        }.takeIf { it >= 0 }
            ?: current.indexOfFirst {
                it.name.equals(oldName.trim(), ignoreCase = true) && it.zone.equals(zone, ignoreCase = true)
            }
        if (idx >= 0) {
            current[idx] = current[idx].copy(name = cleanNew)
            saveZonedInventory(current)
        }
    }

    fun cycleInventoryItemZone(item: InventoryZoneItem) {
        val nextZone = when (item.zone.lowercase(Locale.US)) {
            "refrigerator", "fridge" -> "Freezer"
            "freezer" -> "Pantry"
            else -> "Refrigerator"
        }
        val current = _zonedInventory.value.toMutableList()
        val idx = current.indexOfFirst { it.id == item.id }.takeIf { it >= 0 }
            ?: current.indexOfFirst { it.zone.equals(item.zone, true) && it.name.equals(item.name, true) }
        if (idx >= 0) {
            current[idx] = current[idx].copy(zone = nextZone)
            saveZonedInventory(current)
        }
    }

    fun removeInventoryItem(item: InventoryZoneItem) {
        val current = _zonedInventory.value.toMutableList()
        val idx = current.indexOfFirst { it.id == item.id }.takeIf { it >= 0 }
            ?: current.indexOfFirst { it.zone.equals(item.zone, true) && it.name.equals(item.name, true) }
        if (idx >= 0) {
            current.removeAt(idx)
            saveZonedInventory(current)
        }
    }

    fun moveInventoryItemToGrocery(item: InventoryZoneItem) {
        removeInventoryItem(item)
        val cleanName = item.name
            .replace(Regex("\\[.*?]"), "")
            .replace(Regex("•.*$"), "")
            .trim()
        val exactPref = _preferences.value.groceryPreferences.firstOrNull {
            it.keyword.equals(cleanName, ignoreCase = true)
        }
        val store = exactPref?.preferredStore?.let { normalizeStoreName(it) }.orEmpty()
        addGroceryItemDirectly(cleanName, store)
    }

    private fun normalizeGroceryBaseName(raw: String): String = raw
        .replace(Regex("\\[.*?]"), "")
        .replace(Regex("•.*$"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    fun addGroceryItemDirectly(itemName: String, selectedStore: String) {
        val cleanInput = normalizeGroceryBaseName(itemName)
        if (cleanInput.isEmpty()) return

        val normalizedManualStore = normalizeStoreName(selectedStore)
        val exactPref = _preferences.value.groceryPreferences.firstOrNull {
            it.keyword.equals(cleanInput, ignoreCase = true)
        }

        val resolvedName = if (normalizedManualStore.isBlank() && exactPref != null) {
            exactPref.preferredItem
        } else {
            cleanInput
        }
        val resolvedCategory = exactPref?.category?.takeIf { it.isNotBlank() } ?: inferGroceryCategory(resolvedName)
        val resolvedStore = when {
            normalizedManualStore.isNotBlank() -> normalizedManualStore
            exactPref != null && exactPref.preferredStore.isNotBlank() -> normalizeStoreName(exactPref.preferredStore)
            else -> ""
        }

        if (normalizedManualStore.isNotBlank()) {
            upsertGroceryPreference(
                keyword = cleanInput.lowercase(Locale.US),
                preferredItem = resolvedName,
                category = resolvedCategory,
                preferredStore = normalizedManualStore
            )
        }

        val formattedLine = buildString {
            append(resolvedName)
            if (resolvedStore.isNotBlank()) append(" [$resolvedStore]")
            if (resolvedCategory.isNotBlank()) append(" • $resolvedCategory")
        }

        val targetBaseName = normalizeGroceryBaseName(resolvedName)
        val current = _storeGroupedGroceries.value.toMutableList()
        val hasActiveMatch = current.any {
            !it.checked && normalizeGroceryBaseName(it.name).equals(targetBaseName, ignoreCase = true)
        }
        if (hasActiveMatch) return

        val checkedIdx = current.indexOfFirst {
            it.checked && normalizeGroceryBaseName(it.name).equals(targetBaseName, ignoreCase = true)
        }
        if (checkedIdx >= 0) {
            val oldItem = current[checkedIdx]
            VaultListRotator.clearChecked("grocery", oldItem.name)
            val updatedStore = if (resolvedStore.isNotBlank()) resolvedStore else oldItem.store
            val updatedName = if (resolvedStore.isNotBlank()) formattedLine else oldItem.name
            current[checkedIdx] = oldItem.copy(
                name = updatedName,
                store = updatedStore,
                checked = false
            )
            saveStoreGroupedGroceries(current)
            return
        }

        current.add(
            StoreGroupedGroceryItem(
                name = formattedLine,
                store = resolvedStore.ifBlank { "Unassigned" },
                checked = false
            )
        )
        saveStoreGroupedGroceries(current)
    }

    fun toggleGroceryItemWithInventorySync(item: MarkdownListItem) {
        val targetName = item.text
        val currentGroceries = _storeGroupedGroceries.value.toMutableList()
        val idx = currentGroceries.indexOfFirst { it.name == targetName }
        if (idx >= 0) {
            val grocery = currentGroceries[idx]
            val isNowChecked = !grocery.checked
            if (isNowChecked) {
                VaultListRotator.recordChecked("grocery", targetName)
            } else {
                VaultListRotator.clearChecked("grocery", targetName)
            }
            currentGroceries[idx] = grocery.copy(checked = isNowChecked)
            saveStoreGroupedGroceries(currentGroceries)

            val cleanName = targetName
                .replace(Regex("\\[.*?]"), "")
                .replace(Regex("•.*$"), "")
                .trim()
            if (isNowChecked) {
                val lower = cleanName.lowercase(Locale.US)
                val inferredZone = when {
                    lower.contains("frozen") || lower.contains("ice") -> "Freezer"
                    listOf("meat", "chicken", "milk", "dairy", "cheese", "egg", "produce", "pepper", "jalapeno", "sauce", "cooked")
                        .any { lower.contains(it) } -> "Refrigerator"
                    else -> "Pantry"
                }
                addOrUpdateInventoryItem(cleanName, inferredZone)
            } else {
                val invCurrent = _zonedInventory.value.toMutableList()
                val invIdx = invCurrent.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
                if (invIdx >= 0) {
                    invCurrent.removeAt(invIdx)
                    saveZonedInventory(invCurrent)
                }
            }
        }
    }

    fun removeGroceryItem(item: MarkdownListItem) {
        val current = _storeGroupedGroceries.value.toMutableList()
        val idx = current.indexOfFirst { it.name == item.text }
        if (idx >= 0) {
            current.removeAt(idx)
            saveStoreGroupedGroceries(current)
        }
    }

    fun renameMealPlanEntry(oldTitle: String, newTitle: String) {
        val cleanOld = oldTitle.trim()
        val cleanNew = newTitle.trim()
        if (cleanOld.isBlank() || cleanNew.isBlank() || cleanOld == cleanNew) return
        val file = MarkConfig.MEALS_FILE
        if (!file.exists()) return
        val existing = VaultFileStore.readTextSafe(file)
        if (!existing.contains(cleanOld, ignoreCase = true)) return
        val updated = existing.lines().joinToString("\n") { line ->
            if (line.contains(cleanOld, ignoreCase = true)) {
                line.replace(cleanOld, cleanNew, ignoreCase = true)
            } else line
        } + "\n"
        VaultFileStore.atomicWriteText(file, updated)
        reloadMealPlan()
        recordFileMutation("Meal_Plan.md")
    }

    fun assignStoreToGroceryLine(rawLineText: String, chosenStore: String, savePreference: Boolean) {
        val normalizedStore = normalizeStoreName(chosenStore)
        if (normalizedStore.isBlank()) return

        val match = Regex("^\\s*-\\s*\\[([ xX])\\]\\s*(.+)$").find(rawLineText.trim())
        val targetName = if (match != null) match.groupValues[2].trim() else rawLineText.trim()
        val cleanName = targetName
            .replace(Regex("\\[.*?]"), "")
            .replace(Regex("•.*$"), "")
            .trim()

        if (savePreference) {
            upsertGroceryPreference(
                keyword = cleanName.lowercase(Locale.US),
                preferredItem = cleanName,
                category = inferGroceryCategory(cleanName),
                preferredStore = normalizedStore
            )
        }

        val currentGroceries = _storeGroupedGroceries.value.toMutableList()
        val idx = currentGroceries.indexOfFirst { it.name.equals(targetName, ignoreCase = true) }.takeIf { it >= 0 }
            ?: currentGroceries.indexOfFirst { it.name.contains(cleanName, ignoreCase = true) }

        if (idx >= 0) {
            val oldName = currentGroceries[idx].name
            val categoryMatch = Regex("•(.+)$").find(oldName)
            val category = if (categoryMatch != null) " •" + categoryMatch.groupValues[1] else ""
            val baseName = oldName
                .replace(Regex("\\[.*?]"), "")
                .replace(Regex("•.*$"), "")
                .trim()

            val newName = "$baseName [$normalizedStore]$category".trim()
            currentGroceries[idx] = currentGroceries[idx].copy(name = newName, store = normalizedStore)
            saveStoreGroupedGroceries(currentGroceries)
        }
    }

    fun addMealPlanEntry(mealTitle: String, slot: String = "Dinner") {
        val clean = mealTitle.trim()
        if (clean.isEmpty()) return
        val file = MarkConfig.MEALS_FILE
        val existing = if (file.exists()) VaultFileStore.readTextSafe(file) else "# Meal Plan\n\n"
        val entryLine = "- [ ] $clean ($slot)"
        if (!existing.contains(clean, ignoreCase = true)) {
            val prefix = if (existing.endsWith("\n")) "" else "\n"
            VaultFileStore.atomicWriteText(file, "$existing$prefix$entryLine\n")
        }
        reloadMealPlan()
        recordFileMutation("Meal_Plan.md")
    }

    fun toggleMealPlanItemCooked(rawLine: String): Boolean {
        val file = MarkConfig.MEALS_FILE
        if (!file.exists()) return false
        var nowCooked = false
        val updated = VaultFileStore.readTextSafe(file).lines().map { line ->
            if (line.trim() == rawLine.trim()) {
                when {
                    line.contains("- [ ]") -> {
                        nowCooked = true
                        line.replaceFirst("- [ ]", "- [x]")
                    }
                    line.contains("- [x]", ignoreCase = true) -> {
                        nowCooked = false
                        line.replaceFirst(Regex("- \\[x]", RegexOption.IGNORE_CASE), "- [ ]")
                    }
                    else -> line
                }
            } else line
        }
        VaultFileStore.atomicWriteText(file, updated.joinToString("\n") + "\n")
        reloadMealPlan()
        recordFileMutation("Meal_Plan.md")
        val cleanMealText = rawLine.trim().replace(Regex("""^-\s*\[[ xX]]\s*"""), "").trim()
        if (nowCooked) {
            VaultListRotator.recordChecked("meal", cleanMealText)
        } else {
            VaultListRotator.clearChecked("meal", cleanMealText)
        }
        return nowCooked
    }

    fun setScheduleOverride(dateIso: String, shiftValue: String) {
        val cleanDate = dateIso.trim()
        val cleanShift = shiftValue.trim().ifBlank { "Off" }
        if (!cleanDate.matches(Regex("""\d{4}-\d{2}-\d{2}"""))) return

        val file = MarkConfig.SCHEDULE_FILE
        val existingText = if (file.exists()) {
            VaultFileStore.readTextSafe(file)
        } else {
            "# Work Schedule\n\n- Monday: Off\n- Tuesday: Off\n- Wednesday: Off\n- Thursday: Off\n- Friday: Off\n- Saturday: Off\n- Sunday: Off\n"
        }

        val lines = existingText.lines().toMutableList()
        val existingIdx = lines.indexOfFirst { it.contains(cleanDate) && it.contains(":") }
        val formattedLine = "- $cleanDate: $cleanShift"

        if (existingIdx >= 0) {
            lines[existingIdx] = formattedLine
        } else {
            val overridesHeaderIdx = lines.indexOfFirst {
                it.trim().equals("## Overrides", ignoreCase = true)
            }
            if (overridesHeaderIdx >= 0) {
                lines.add(overridesHeaderIdx + 1, formattedLine)
            } else {
                if (lines.isNotEmpty() && lines.last().isNotBlank()) lines.add("")
                lines.add("## Overrides")
                lines.add(formattedLine)
            }
        }

        VaultFileStore.atomicWriteText(file, lines.joinToString("\n") + "\n")
        reloadWorkSchedule()
        recordFileMutation("Work_Schedule.md")
    }

    fun clearScheduleOverride(dateIso: String) {
        val cleanDate = dateIso.trim()
        val file = MarkConfig.SCHEDULE_FILE
        if (!file.exists() || cleanDate.isBlank()) return
        val kept = VaultFileStore.readTextSafe(file).lines().filterNot { it.contains(cleanDate) && it.contains(":") }
        VaultFileStore.atomicWriteText(file, kept.joinToString("\n") + "\n")
        reloadWorkSchedule()
        recordFileMutation("Work_Schedule.md")
    }

    fun saveWeeklyWorkSchedule(weeklySchedule: Map<String, String>) {
        val normalized = normalizeWeeklySchedule(weeklySchedule)
        _workSchedule.value = normalized
        scope.launch(Dispatchers.IO) {
            val written = writeWeeklyWorkScheduleToFile(MarkConfig.SCHEDULE_FILE, normalized)
            if (written) {
                reloadWorkSchedule()
                recordFileMutation("Work_Schedule.md")
                appContext?.let { ctx ->
                    runCatching {
                        com.example.mark2.core.MarkCronScheduler.ensureDefaultJobsAndArm(
                            ctx,
                            _workSchedule.value,
                            _scheduleOverrides.value
                        )
                    }
                }
            }
        }
    }

    companion object {
        @Volatile
        private var INSTANCE: VaultRepository? = null

        fun getInstance(context: Context): VaultRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: VaultRepository(
                    appContext = context.applicationContext,
                    scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                    watchFiles = true
                ).also { INSTANCE = it }
            }
        }

        fun greetingPlaybookKey(
            phase: com.example.mark2.domain.DayPhase,
            isOffDay: Boolean
        ): String = when (phase) {
            com.example.mark2.domain.DayPhase.SLEEP_WINDOW -> if (isOffDay) "LATE_NIGHT_OFF" else "LATE_NIGHT_WORK"
            com.example.mark2.domain.DayPhase.MORNING_WINDOW -> if (isOffDay) "OFF_DAY_MORNING" else "MORNING_WORK"
            com.example.mark2.domain.DayPhase.PRE_SHIFT_RAMP -> "PRE_SHIFT_WORK"
            com.example.mark2.domain.DayPhase.ACTIVE_SHIFT -> "ACTIVE_SHIFT_WORK"
            com.example.mark2.domain.DayPhase.POST_SHIFT_WIND_DOWN -> "POST_SHIFT_WORK"
            com.example.mark2.domain.DayPhase.OFF_DAY_MORNING -> "OFF_DAY_MORNING"
            com.example.mark2.domain.DayPhase.OFF_DAY_AFTERNOON -> "OFF_DAY_AFTERNOON"
            com.example.mark2.domain.DayPhase.OFF_DAY_EVENING -> "OFF_DAY_EVENING"
        }

        fun defaultGreetingPlaybook(): GreetingPlaybook = GreetingPlaybook(
            phrasesByPhase = mapOf(
                "LATE_NIGHT_OFF" to listOf(
                    "Quiet hours.",
                    "Long day. Wind it down.",
                    "Still up? Nothing urgent left.",
                    "Late night. Tomorrow's yours.",
                    "Off-day nightcap.",
                    "Lights low. Rest up."
                ),
                "LATE_NIGHT_WORK" to listOf(
                    "Quiet hours.",
                    "Late night. Save fuel for tomorrow.",
                    "Nothing urgent left tonight.",
                    "Past midnight. Wind it down.",
                    "Close the tabs and recharge."
                ),
                "MORNING_WORK" to listOf(
                    "Good morning.",
                    "Clear runway before shift.",
                    "Fresh morning. Light lift.",
                    "Morning check-in.",
                    "Steady start today.",
                    "One clean win before work."
                ),
                "PRE_SHIFT_WORK" to listOf(
                    "Pre-shift runway.",
                    "Shift's up soon.",
                    "Lock the essentials first.",
                    "Almost game time.",
                    "Tight window before clock-in."
                ),
                "ACTIVE_SHIFT_WORK" to listOf(
                    "On the line.",
                    "On shift. Keep it crisp.",
                    "Holding steady mid-shift.",
                    "Short-form mode.",
                    "In service. Rest can wait."
                ),
                "POST_SHIFT_WORK" to listOf(
                    "Shift's in the books.",
                    "Long day. Wind it down.",
                    "Off the clock. Exhale.",
                    "Post-shift decompression.",
                    "Work's done. Ease into night.",
                    "Good evening. Earned quiet."
                ),
                "OFF_DAY_MORNING" to listOf(
                    "Unrushed morning.",
                    "No shift on the board.",
                    "Off-day morning. Set your pace.",
                    "Wide-open morning.",
                    "Fresh off-day slate.",
                    "Easy start today."
                ),
                "OFF_DAY_AFTERNOON" to listOf(
                    "Midday check-in.",
                    "Easy afternoon.",
                    "Halfway through your day off.",
                    "Good afternoon. Plenty of room.",
                    "Afternoon reset."
                ),
                "OFF_DAY_EVENING" to listOf(
                    "Good evening.",
                    "Winding down your day off.",
                    "Quiet evening ahead.",
                    "Off-day evening. Take it slow.",
                    "Smooth landing tonight."
                )
            )
        )

        fun currentIsoWeekKey(date: LocalDate = LocalDate.now()): String {
            val wf = WeekFields.ISO
            val weekYear = date.get(wf.weekBasedYear())
            val weekNum = date.get(wf.weekOfWeekBasedYear())
            return String.format(Locale.US, "%04d-W%02d", weekYear, weekNum)
        }

        private fun dayCodeToIsoOrder(dayCode: String): Int? =
            when (dayCode.trim().lowercase(Locale.US).take(3)) {
                "mon" -> 1
                "tue" -> 2
                "wed" -> 3
                "thu" -> 4
                "fri" -> 5
                "sat" -> 6
                "sun" -> 7
                else -> null
            }

        fun applyIsoWeekRolloverToHabits(
            habits: List<HabitItem>,
            today: LocalDate = LocalDate.now()
        ): Pair<List<HabitItem>, Boolean> {
            if (habits.isEmpty()) return emptyList<HabitItem>() to false
            val targetWeek = currentIsoWeekKey(today)
            val todayDow = today.dayOfWeek.value
            var changed = false

            val rolled = habits.map { habit ->
                when {
                    habit.isoWeek == targetWeek -> habit
                    habit.isoWeek.isNotBlank() -> {
                        changed = true
                        habit.copy(
                            daysLogged = emptyList(),
                            isoWeek = targetWeek,
                            lastWeekCount = habit.daysLogged.size
                        )
                    }
                    else -> {
                        changed = true
                        val hasLaterWeekday = habit.daysLogged
                            .mapNotNull(::dayCodeToIsoOrder)
                            .any { it > todayDow }
                        val isPriorWeekCarryover = habit.daysLogged.size > todayDow || hasLaterWeekday
                        if (isPriorWeekCarryover) {
                            habit.copy(
                                daysLogged = emptyList(),
                                isoWeek = targetWeek,
                                lastWeekCount = habit.daysLogged.size
                            )
                        } else {
                            habit.copy(isoWeek = targetWeek)
                        }
                    }
                }
            }
            return rolled to changed
        }

        fun filterActiveMemoriesForStation(
            memories: List<ActiveMemoryItem>,
            stationId: String,
            nowMs: Long = System.currentTimeMillis(),
            includeAllForOps: Boolean = true,
            limit: Int = if (stationId.equals("MAIN", ignoreCase = true)) 6 else 4
        ): List<ActiveMemoryItem> {
            val normStation = stationId.trim().uppercase(Locale.US).ifBlank { "MAIN" }
            val isMain = normStation == "MAIN"
            val isOps = normStation == "OPS" || normStation == "TASKER"
            return memories
                .asSequence()
                .filter { it.fact.isNotBlank() && !it.isExpired(nowMs) }
                .filter { item ->
                    val itemStation = item.station.trim().uppercase(Locale.US)
                    itemStation == "ALL" ||
                        itemStation == normStation ||
                        (isOps && (itemStation == "OPS" || itemStation == "TASKER")) ||
                        (isMain && includeAllForOps)
                }
                .sortedByDescending { it.createdAt }
                .take(limit.coerceAtLeast(0))
                .toList()
        }

        fun filterEntityCardsForStation(
            cards: List<EntityCardItem>,
            stationId: String,
            limit: Int = 6
        ): List<EntityCardItem> {
            val normStation = stationId.trim().uppercase(Locale.US).ifBlank { "MAIN" }
            val isOps = normStation == "OPS" || normStation == "TASKER"
            return cards
                .asSequence()
                .filter { it.name.isNotBlank() }
                .filter { card ->
                    card.stations.isEmpty() || card.stations.any { s ->
                        val norm = s.trim().uppercase(Locale.US)
                        norm == "ALL" ||
                            norm == normStation ||
                            (isOps && (norm == "OPS" || norm == "TASKER"))
                    }
                }
                .sortedByDescending { it.updatedAt }
                .take(limit.coerceAtLeast(0))
                .toList()
        }

        private val CANONICAL_LIVING_DOC_TITLES: Map<String, String> = mapOf(
            "grocery_list.md" to "Grocery List",
            "meal_plan.md" to "Meal Plan",
            "household_inventory.md" to "Household Inventory",
            "work_schedule.md" to "Work Schedule",
            "03_life_admin/athletics_log.md" to "Athletics Log",
            "athletics_log.md" to "Athletics Log"
        )

        /**
         * Resolves [relPath] strictly inside [vaultRoot] via [VaultFileStore.resolveWithinRoot].
         * If [relPath] targets a canonical living doc that does not yet exist on a fresh vault,
         * atomically writes its clean `# <Title>\n` header and returns the created [File].
         */
        fun resolveOrCreateLivingDocInRoot(vaultRoot: File, relPath: String): File? {
            val resolved = VaultFileStore.resolveWithinRoot(vaultRoot, relPath) ?: return null
            if (resolved.exists() && resolved.isFile) return resolved

            val normalizedKey = relPath.trim().replace('\\', '/').lowercase(Locale.US)
            val title = CANONICAL_LIVING_DOC_TITLES[normalizedKey] ?: return null

            val created = VaultFileStore.atomicWriteText(
                file = resolved,
                content = "# $title\n",
                allowShrinkToEmpty = true
            )
            return if (created && resolved.exists()) resolved else null
        }

        suspend fun loadDeskPillarsDataFromFile(file: File): DeskPillarsData {
            return VaultSatelliteStateStore.readState(
                file = file,
                serializer = DeskPillarsData.serializer(),
                defaultProvider = { DeskPillarsData() }
            ).data
        }

        suspend fun loadWorkspaceUiStateFromFile(file: File): WorkspaceUiStateData {
            return VaultSatelliteStateStore.readState(
                file = file,
                serializer = WorkspaceUiStateData.serializer(),
                defaultProvider = { WorkspaceUiStateData() }
            ).data
        }

        private val CANONICAL_DAYS = listOf(
            "Mon" to "Monday",
            "Tue" to "Tuesday",
            "Wed" to "Wednesday",
            "Thu" to "Thursday",
            "Fri" to "Friday",
            "Sat" to "Saturday",
            "Sun" to "Sunday"
        )

        fun isVaultFreshForOnboarding(
            tasks: List<TaskItem>,
            workSchedule: Map<String, String>,
            scheduleOverrides: Map<String, String> = emptyMap(),
            deskPillars: List<DeskPillar>
        ): Boolean {
            if (tasks.isNotEmpty()) return false
            if (deskPillars.isNotEmpty()) return false
            if (scheduleOverrides.isNotEmpty()) return false
            val hasWorkShift = workSchedule.values.any { value ->
                val clean = value.trim()
                clean.isNotEmpty() && !clean.equals("Off", ignoreCase = true)
            }
            return !hasWorkShift
        }

        suspend fun resolveOnboardingAutoTrigger(
            uiStateFile: File,
            tasks: List<TaskItem>,
            workSchedule: Map<String, String>,
            scheduleOverrides: Map<String, String> = emptyMap(),
            deskPillars: List<DeskPillar>
        ): OnboardingTriggerDecision {
            val current = loadWorkspaceUiStateFromFile(uiStateFile)
            if (current.onboardingCompleted) {
                return OnboardingTriggerDecision(
                    shouldShowOnboarding = false,
                    silentlyMarkedCompleted = false,
                    onboardingCompletedPersisted = true
                )
            }

            val isFresh = isVaultFreshForOnboarding(
                tasks = tasks,
                workSchedule = workSchedule,
                scheduleOverrides = scheduleOverrides,
                deskPillars = deskPillars
            )
            return if (isFresh) {
                OnboardingTriggerDecision(
                    shouldShowOnboarding = true,
                    silentlyMarkedCompleted = false,
                    onboardingCompletedPersisted = false
                )
            } else {
                markOnboardingCompletedInFile(uiStateFile)
                OnboardingTriggerDecision(
                    shouldShowOnboarding = false,
                    silentlyMarkedCompleted = true,
                    onboardingCompletedPersisted = true
                )
            }
        }

        suspend fun markOnboardingCompletedInFile(uiStateFile: File): WorkspaceUiStateData {
            return VaultSatelliteStateStore.updateState(
                file = uiStateFile,
                serializer = WorkspaceUiStateData.serializer(),
                defaultProvider = { WorkspaceUiStateData() }
            ) { existing ->
                existing.copy(onboardingCompleted = true)
            }.data
        }

        fun normalizeWeeklySchedule(raw: Map<String, String>): Map<String, String> {
            val out = linkedMapOf<String, String>()
            for ((short, full) in CANONICAL_DAYS) {
                val matched = raw.entries.firstOrNull { (k, _) ->
                    k.trim().equals(short, ignoreCase = true) ||
                        k.trim().equals(full, ignoreCase = true)
                }?.value?.trim().orEmpty()
                out[short] = matched.ifBlank { "Off" }
            }
            return out
        }

        fun writeWeeklyWorkScheduleToFile(
            file: File,
            weeklySchedule: Map<String, String>
        ): Boolean {
            val normalized = normalizeWeeklySchedule(weeklySchedule)
            val existingOverrides = if (file.exists()) {
                val lines = VaultFileStore.readTextSafe(file).lines()
                val headerIdx = lines.indexOfFirst { it.trim().equals("## Overrides", ignoreCase = true) }
                if (headerIdx >= 0) {
                    lines.drop(headerIdx).dropLastWhile { it.isBlank() }
                } else {
                    emptyList()
                }
            } else {
                emptyList()
            }

            val content = buildString {
                appendLine("# Work Schedule")
                appendLine()
                for ((short, full) in CANONICAL_DAYS) {
                    appendLine("- $full: ${normalized[short] ?: "Off"}")
                }
                if (existingOverrides.isNotEmpty()) {
                    appendLine()
                    existingOverrides.forEach { appendLine(it) }
                }
            }

            return VaultFileStore.atomicWriteText(
                file = file,
                content = content,
                allowShrinkToEmpty = true
            )
        }

        fun parseWeeklyWorkScheduleMarkdown(content: String): Map<String, String> {
            val parsed = linkedMapOf(
                "Mon" to "Off", "Tue" to "Off", "Wed" to "Off",
                "Thu" to "Off", "Fri" to "Off", "Sat" to "Off", "Sun" to "Off"
            )
            val days = listOf(
                "Monday" to "Mon", "Tuesday" to "Tue", "Wednesday" to "Wed",
                "Thursday" to "Thu", "Friday" to "Fri", "Saturday" to "Sat", "Sunday" to "Sun",
                "Mon" to "Mon", "Tue" to "Tue", "Wed" to "Wed",
                "Thu" to "Thu", "Fri" to "Fri", "Sat" to "Sat", "Sun" to "Sun"
            )
            for (line in content.lines()) {
                if (!line.contains(":")) continue
                val keyPart = line.substringBefore(":").trim()
                val valStr = line.substringAfter(":").trim()
                if (valStr.isEmpty()) continue
                for ((token, short) in days) {
                    if (Regex("\\b$token\\b", RegexOption.IGNORE_CASE).containsMatchIn(keyPart)) {
                        parsed[short] = valStr
                        break
                    }
                }
            }
            return parsed
        }

        /**
         * Pure file-targeted onboarding intake executor mirroring [applyOnboardingIntake]
         * for deterministic JVM verification without touching `/sdcard/Second Brain/`.
         */
        suspend fun applyOnboardingIntakeToFiles(
            submission: OnboardingIntakeSubmission,
            scheduleFile: File,
            preferencesFile: File,
            uiStateFile: File,
            persistSecrets: (firecrawl: String, tavily: String, exa: String) -> Unit
        ) {
            val codec = Json {
                ignoreUnknownKeys = true
                prettyPrint = true
                encodeDefaults = true
            }

            submission.weeklySchedule?.let { schedule ->
                val hasAnyShift = schedule.values.any { v ->
                    val clean = v.trim()
                    clean.isNotEmpty() && !clean.equals("Off", ignoreCase = true)
                }
                if (hasAnyShift) {
                    writeWeeklyWorkScheduleToFile(scheduleFile, schedule)
                }
            }

            if (
                submission.firecrawlApiKey.isNotBlank() ||
                submission.tavilyApiKey.isNotBlank() ||
                submission.exaApiKey.isNotBlank()
            ) {
                persistSecrets(
                    submission.firecrawlApiKey.trim(),
                    submission.tavilyApiKey.trim(),
                    submission.exaApiKey.trim()
                )
            }

            val existingPrefs = if (preferencesFile.exists()) {
                runCatching {
                    codec.decodeFromString<MarkPreferences>(VaultFileStore.readTextSafe(preferencesFile))
                }.getOrDefault(MarkPreferences())
            } else {
                MarkPreferences()
            }

            val updatedPrefs = if (submission.preferredGroceryStore.isNotBlank()) {
                val cleanStore = submission.preferredGroceryStore.trim()
                val list = existingPrefs.groceryPreferences.toMutableList()
                val idx = list.indexOfFirst { it.keyword.equals("__default_store__", ignoreCase = true) }
                val entry = GroceryPrefItem(
                    keyword = "__default_store__",
                    preferredItem = "Default Store",
                    category = "Default Store",
                    preferredStore = cleanStore
                )
                if (idx >= 0) list[idx] = entry else list.add(entry)
                existingPrefs.copy(groceryPreferences = list)
            } else {
                existingPrefs
            }

            VaultFileStore.atomicWriteText(
                file = preferencesFile,
                content = codec.encodeToString(updatedPrefs),
                allowShrinkToEmpty = true
            )

            markOnboardingCompletedInFile(uiStateFile)
        }
    }
}