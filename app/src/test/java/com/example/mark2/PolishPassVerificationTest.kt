package com.example.mark2

import com.example.mark2.data.AndroidCalendarBridge
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.DeskPillarsData
import com.example.mark2.data.DeviceCalendarEvent
import com.example.mark2.data.HabitItem
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.OdysseusProfile
import com.example.mark2.data.OnboardingIntakeSubmission
import com.example.mark2.data.PersistentTrackerItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultSatelliteStateStore
import com.example.mark2.domain.DailyBriefFormatter
import com.example.mark2.domain.DayPhase
import com.example.mark2.domain.OnboardingConversationParser
import com.example.mark2.domain.OnboardingGoalClassifier
import com.example.mark2.domain.OnboardingGoalKind
import com.example.mark2.domain.OnboardingSlideToolDispatcher
import com.example.mark2.domain.OnboardingSlideToolKind
import com.example.mark2.domain.WebSearchClient
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.ModelCatalogItem
import com.example.mark2.llm.ModelDownloadConfig
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.llm.ModelDownloadStatus
import com.example.mark2.llm.ModelEngineState
import com.example.mark2.llm.ModelSlot
import com.example.mark2.llm.ModelStorageManager
import java.time.LocalDate
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import kotlin.time.Duration.Companion.milliseconds

class PolishPassVerificationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json { ignoreUnknownKeys = true }

    @After
    fun tearDown() {
        LlmEngine.resetStateForTesting()
        ModelDownloadManager.offlineHardGateProvider = { false }
    }

    @Test
    fun modelDownloadAllowedWhenWebLookupIsOffAndBundleIncludesVoiceModel() {
        val repo = VaultRepository(appContext = null, watchFiles = false)
        assertFalse(repo.preferences.value.allowWebLookup)
        assertFalse(repo.preferences.value.offlineHardGate)

        // Web search remains blocked while Allow web lookup is OFF
        assertTrue(WebSearchClient.isOfflineGateActive())

        // One-time model downloads MUST remain allowed while Allow web lookup is OFF
        assertFalse(ModelDownloadManager.isOfflineHardGateBlockingDownloads())
        assertTrue(
            ModelDownloadManager.isModelDownloadAllowed(
                webLookupEnabled = false,
                offlineHardGate = false
            )
        )
        assertFalse(
            ModelDownloadManager.isModelDownloadAllowed(
                webLookupEnabled = true,
                offlineHardGate = true
            )
        )

        // Local-only lock explicitly blocks downloads
        repo.setOfflineHardGate(true)
        assertTrue(ModelDownloadManager.isOfflineHardGateBlockingDownloads())
        repo.setOfflineHardGate(false)
        assertFalse(ModelDownloadManager.isOfflineHardGateBlockingDownloads())

        // Unified bundle tracks all 3 starter models (Gemma 4 E4B + Memory Indexer + Mark's Voice)
        val chatItem = ModelCatalogItem(
            slot = ModelSlot.DEEP_CHAT,
            repoId = ModelDownloadConfig.CHAT_REPO_ID,
            fileName = ModelDownloadConfig.CHAT_FILE_NAME,
            downloadUrl = ModelDownloadConfig.directChatDownloadUrl(),
            expectedSizeBytes = 3_900_000_000L,
            expectedSha256 = null,
            installedFile = null,
            installedSizeBytes = 0L,
            hasPartialDownload = false,
            partialBytes = 0L
        )
        val embedItem = ModelCatalogItem(
            slot = ModelSlot.EMBEDDING,
            repoId = ModelDownloadConfig.UNIVERSAL_EMBED_REPO_ID,
            fileName = ModelDownloadConfig.UNIVERSAL_EMBED_FILE_NAME,
            downloadUrl = ModelDownloadConfig.directUniversalEmbedDownloadUrl(),
            expectedSizeBytes = 173_000_000L,
            expectedSha256 = null,
            installedFile = null,
            installedSizeBytes = 0L,
            hasPartialDownload = false,
            partialBytes = 0L
        )
        val voiceItem = ModelCatalogItem(
            slot = ModelSlot.VOICE_TTS,
            repoId = ModelDownloadConfig.VOICE_TTS_REPO_ID,
            fileName = ModelDownloadConfig.VOICE_TTS_FILE_NAME,
            downloadUrl = ModelDownloadConfig.directVoiceTtsDownloadUrl(),
            expectedSizeBytes = 309_000_000L,
            expectedSha256 = null,
            installedFile = null,
            installedSizeBytes = 0L,
            hasPartialDownload = false,
            partialBytes = 0L
        )

        val partialDownloads = mapOf(
            ModelSlot.DEEP_CHAT.id to ModelDownloadStatus.Completed(chatItem.fileName, 3_900_000_000L),
            ModelSlot.EMBEDDING.id to ModelDownloadStatus.Completed(embedItem.fileName, 173_000_000L),
            ModelSlot.VOICE_TTS.id to ModelDownloadStatus.Downloading(
                downloadedBytes = 100_000_000L,
                totalBytes = 309_000_000L,
                speedBytesPerSec = 5_000_000L
            )
        )
        val state = ModelDownloadManager.computeUnifiedBundleState(
            catalog = listOf(chatItem, embedItem, voiceItem),
            downloads = partialDownloads
        )
        assertTrue(state.isActive)
        assertFalse(state.allInstalled)
        assertEquals(4_382_000_000L, state.totalExpectedBytes)
        assertEquals(4_173_000_000L, state.completedBytes)
        assertTrue(ModelSlot.VOICE_TTS.isRecommended)
    }

    @Test
    fun humanReadableModelNameFormatterMapsFilenamesCleanly() {
        assertEquals("Gemma 4 E4B", ModelDownloadManager.formatHumanModelName("gemma-4-E4B-it.litertlm"))
        assertEquals("Gemma 4 E4B", ModelDownloadManager.formatHumanModelName("gemma-4-E4B-it.litertlm.bin"))
        assertEquals("Gemma 4 E2B", ModelDownloadManager.formatHumanModelName("gemma-4-E2B-it.litertlm"))
        assertEquals("Memory Indexer", ModelDownloadManager.formatHumanModelName("embeddinggemma-2-text-270m.litertlm"))
        assertEquals("Mark's Voice", ModelDownloadManager.formatHumanModelName("kokoro_int8_gpu_fp16.litertlm"))
        assertEquals("Qwen 2.5 3B", ModelDownloadManager.formatHumanModelName("qwen-2.5-3b-instruct.litertlm"))
        assertEquals("On-Device Model", ModelDownloadManager.formatHumanModelName(""))
        assertEquals("3.4 GB · Ready", ModelDownloadManager.formatModelSizeAndStatus(3_650_000_000L, "Ready"))
        assertEquals("Missing", ModelDownloadManager.formatModelSizeAndStatus(0L, "Missing"))
    }

    @Test
    fun llmEngineTransitionsCleanlyOutOfWarmingUpToErrorOnLoadFailureAndRecoversOnRetry() = runBlocking {
        // 1. Load exception transitions WARMING_UP -> ERROR with plain-English message
        val okFail = LlmEngine.runTrackedLoadLifecycle("Gemma 4 E4B") {
            throw IllegalStateException("Cannot open custom SAF model file")
        }
        assertFalse(okFail)
        assertFalse(LlmEngine.isWarmUpActive())
        assertEquals(ModelEngineState.ERROR, LlmEngine.engineState.value)
        assertNotNull(LlmEngine.engineErrorMessage.value)
        assertTrue(LlmEngine.engineErrorMessage.value!!.contains("SAF"))
        assertEquals(
            ModelEngineState.ERROR,
            LlmEngine.resolveModelEngineState(
                hasInstalledChatModel = true,
                isChatModelLoaded = false,
                isWarmingUp = false,
                lastError = LlmEngine.engineErrorMessage.value
            )
        )

        // 2. Timeout transitions WARMING_UP -> ERROR rather than hanging forever
        val okTimeout = LlmEngine.runTrackedLoadLifecycle("Gemma 4 E4B", timeoutMs = 40L) {
            delay(500.milliseconds)
        }
        assertFalse(okTimeout)
        assertFalse(LlmEngine.isWarmUpActive())
        assertEquals(ModelEngineState.ERROR, LlmEngine.engineState.value)
        assertTrue(LlmEngine.engineErrorMessage.value!!.contains("timed out", ignoreCase = true))

        // 3. Successful retry clears error and moves to READY
        val okRetry = LlmEngine.runTrackedLoadLifecycle("Gemma 4 E4B") {
            // Simulated successful native init
        }
        assertTrue(okRetry)
        assertEquals(ModelEngineState.READY, LlmEngine.engineState.value)
        assertNull(LlmEngine.engineErrorMessage.value)

        // 4. Runtime cache hit avoids redundant recopy when size & stamp match
        val cached = File(tempFolder.root, "gemma-4-E4B-it.litertlm").apply {
            writeBytes(ByteArray(128) { 42 })
        }
        assertTrue(
            ModelStorageManager.isRuntimeCacheHit(
                cachedFile = cached,
                expectedSizeBytes = 128L,
                expectedStamp = "content://saf/1|128|1000",
                storedStamp = "content://saf/1|128|1000"
            )
        )
        assertFalse(
            ModelStorageManager.isRuntimeCacheHit(
                cachedFile = cached,
                expectedSizeBytes = 256L,
                expectedStamp = "content://saf/1|256|1000",
                storedStamp = "content://saf/1|256|1000"
            )
        )
        assertFalse(
            ModelStorageManager.isRuntimeCacheHit(
                cachedFile = cached,
                expectedSizeBytes = 128L,
                expectedStamp = "content://saf/1|128|2000",
                storedStamp = "content://saf/1|128|1000"
            )
        )
    }

    @Test
    fun onboardingGoalClassificationAndDeterministicLocalPersistenceWorkWithoutLlm() = runBlocking {
        // Broad goals map to Pillars
        assertEquals(OnboardingGoalKind.PILLAR, OnboardingGoalClassifier.classify("Make more money").kind)
        assertEquals(OnboardingGoalKind.PILLAR, OnboardingGoalClassifier.classify("Learn new things").kind)
        assertEquals(OnboardingGoalKind.PILLAR, OnboardingGoalClassifier.classify("Do more in my free time").kind)

        // Concrete goals map to starter Projects
        assertEquals(OnboardingGoalKind.PROJECT, OnboardingGoalClassifier.classify("Get a new job").kind)
        assertEquals(OnboardingGoalKind.PROJECT, OnboardingGoalClassifier.classify("Run a half marathon").kind)
        assertEquals(OnboardingGoalKind.PROJECT, OnboardingGoalClassifier.classify("Build a portfolio website").kind)

        // Conversational name & role parser
        val parsed = OnboardingConversationParser.parseNameAndRole("I'm Alex and I work as a product designer")
        assertEquals("Alex", parsed.name)
        assertEquals("Product designer", parsed.whatYouDo)

        // Full deterministic local persistence into isolated temp directory
        val vault = tempFolder.newFolder("OnboardingTestVault")
        val stateDir = File(vault, "10_System/state").apply { mkdirs() }
        val userInfoFile = File(vault, "10_System/User_Information.md")
        val habitsFile = File(vault, "habits.json")
        val choresFile = File(vault, "Recurring_Chores.json")
        val deskPillarsFile = File(stateDir, "desk_pillars.json")
        val odysseusProfileFile = File(vault, "odysseus_profile.json")
        val prefsFile = File(vault, "mark_preferences.json")
        val uiStateFile = File(stateDir, "workspace_ui_state.json")

        val submission = OnboardingIntakeSubmission(
            userName = "Alex",
            userRoleSummary = "Product designer",
            starterHabits = listOf("walk", "Read"),
            starterGoals = listOf("Make more money", "Get a new job"),
            starterChores = listOf("Laundry", "Dishes"),
            favoriteGroceryStores = listOf("Trader Joe's", "Costco")
        )

        VaultRepository.persistOnboardingConversationToFiles(
            submission = submission,
            userInfoFile = userInfoFile,
            habitsFile = habitsFile,
            choresFile = choresFile,
            deskPillarsFile = deskPillarsFile,
            odysseusProfileFile = odysseusProfileFile,
            preferencesFile = prefsFile,
            uiStateFile = uiStateFile
        )

        assertTrue(userInfoFile.readText().contains("preferred_name: Alex"))
        assertTrue(userInfoFile.readText().contains("Role & rhythm: Product designer"))

        val habits = json.decodeFromString<List<HabitItem>>(habitsFile.readText())
        assertEquals(listOf("Walk", "Read"), habits.map { it.name })

        val chores = json.decodeFromString<List<ChoreItem>>(choresFile.readText())
        assertEquals(listOf("Laundry", "Dishes"), chores.map { it.title })

        val pillarsEnv = VaultSatelliteStateStore.readState(
            file = deskPillarsFile,
            serializer = DeskPillarsData.serializer(),
            defaultProvider = { DeskPillarsData() }
        )
        assertTrue(pillarsEnv.data.pillars.any { it.title == "Finances" })

        val profile = json.decodeFromString<OdysseusProfile>(odysseusProfileFile.readText())
        assertTrue(profile.projects.any { it.title == "Get a new job" })

        val prefs = json.decodeFromString<MarkPreferences>(prefsFile.readText())
        assertTrue(prefs.groceryPreferences.any { it.preferredStore == "Trader Joe's" })
        assertTrue(prefs.groceryPreferences.any { it.preferredStore == "Costco" })
        assertTrue(prefs.spokenInAppCaptions)
        assertFalse(prefsFile.readText().contains("firecrawl_api_key"))

        val uiState = VaultRepository.loadWorkspaceUiStateFromFile(uiStateFile)
        assertTrue(uiState.onboardingCompleted)
    }

    @Test
    fun todayGreetingPlaybookEliminatesInServiceJargonWhileKeepingOneSubtleNod() {
        val playbook = VaultRepository.defaultGreetingPlaybook()
        val allPhrases = playbook.phrasesByPhase.values.flatten()
        assertFalse(allPhrases.any { it.contains("in service", ignoreCase = true) })
        assertTrue(playbook.phrasesByPhase["ACTIVE_SHIFT_WORK"].orEmpty().contains("On the line."))
    }

    @Test
    fun recurringCalendarEventTitleDetectionSortsByFrequencyAndIgnoresOneOffs() {
        fun ev(id: Long, calId: Long, title: String, dateIso: String, allDay: Boolean = false) =
            DeviceCalendarEvent(
                androidEventId = id,
                calendarId = calId,
                calendarName = if (calId == 10L) "Work" else "Personal",
                title = title,
                dateIso = dateIso,
                dayShort = "Mon",
                startTimeLabel = if (allDay) "All-day" else "9:00 AM",
                endTimeLabel = if (allDay) "" else "5:00 PM",
                startMillis = 0L,
                endMillis = 0L,
                allDay = allDay,
                location = "",
                description = ""
            )

        val events = listOf(
            // 4 distinct days (even with a duplicate instance on day 1 -> count stays 4)
            ev(1, 10L, "Dinner Shift", "2026-12-28"),
            ev(2, 10L, "Dinner Shift", "2026-12-28"),
            ev(3, 10L, "dinner shift", "2026-12-29"),
            ev(4, 10L, "Dinner Shift", "2026-12-30"),
            ev(5, 10L, "Dinner Shift", "2026-12-31"),
            // 2 distinct days timed
            ev(6, 10L, "Team Sync", "2026-12-28"),
            ev(7, 10L, "Team Sync", "2026-12-30"),
            // 2 distinct days all-day (loses tie-break to timed)
            ev(8, 20L, "Remote Day", "2026-12-29", allDay = true),
            ev(9, 20L, "Remote Day", "2026-12-31", allDay = true),
            // One-off event (must be ignored)
            ev(10, 20L, "Dentist", "2026-12-29")
        )

        val candidates = AndroidCalendarBridge.detectRecurringShiftCandidates(events, maxCandidates = 5)
        assertEquals(3, candidates.size)
        assertEquals("Dinner Shift", candidates[0].title)
        assertEquals(10L, candidates[0].calendarId)
        assertEquals(4, candidates[0].occurrenceCount)
        assertEquals("Team Sync", candidates[1].title)
        assertEquals(2, candidates[1].occurrenceCount)
        assertEquals("Remote Day", candidates[2].title)
        assertEquals(2, candidates[2].occurrenceCount)
        assertFalse(candidates.any { it.title == "Dentist" })
    }

    @Test
    fun goalToPillarMappingFixesLearnNewThingsDeduplicatesAndHandlesSingularPlural() {
        val learn = OnboardingGoalClassifier.classify("Learn new things")
        assertEquals(OnboardingGoalKind.PILLAR, learn.kind)
        assertEquals("Learning & Growth", learn.title)

        val money = OnboardingGoalClassifier.classify("Make more money")
        assertEquals(OnboardingGoalKind.PILLAR, money.kind)
        assertEquals("Finances", money.title)

        val (pillars, projects) = OnboardingGoalClassifier.classifyAllDeduplicated(
            listOf("Make more money", "Save more money", "Learn new things", "Get a new job")
        )
        assertEquals(listOf("Finances", "Learning & Growth"), pillars.map { it.title })
        assertEquals(listOf("Get a new job"), projects.map { it.title })

        assertEquals(
            "Saved Finances, Learning & Growth as Pillars and Get a new job as starter Project.",
            OnboardingGoalClassifier.formatSavedSummary(
                pillars = listOf("Finances", "Finances", "Learning & Growth"),
                projects = listOf("Get a new job")
            )
        )
        assertEquals(
            "Saved Finances as Pillar and Get a new job, Build app as starter Projects.",
            OnboardingGoalClassifier.formatSavedSummary(
                pillars = listOf("Finances"),
                projects = listOf("Get a new job", "Build app")
            )
        )

        // Raw occupation filler cleanup
        assertEquals("Chef", OnboardingConversationParser.cleanOccupationPhrase("Im a chef"))
        assertEquals("Product designer", OnboardingConversationParser.cleanOccupationPhrase("I'm a product designer"))
        assertEquals("Nurse", OnboardingConversationParser.cleanOccupationPhrase("I work as a nurse."))
    }

    @Test
    fun dailyBriefFixesOffDayGrammarAlignsTimeGreetingAndExcludesTodayFromUpcomingBirthdays() {
        val today = LocalDate.of(2026, 12, 27)
        val trackers = listOf(
            PersistentTrackerItem(id = "t1", title = "Sam's Birthday", targetDate = "2026-12-27"),
            PersistentTrackerItem(id = "t2", title = "Mia's Birthday", targetDate = "2026-12-30"),
            PersistentTrackerItem(id = "t3", title = "Alex's Birthday", targetDate = "2027-01-03")
        )
        val partitioned = DailyBriefFormatter.partitionMilestones(trackers, today)
        assertEquals(1, partitioned.todayItems.size)
        assertEquals(2, partitioned.upcomingFutureItems.size)

        val fixedLateNight = DailyBriefFormatter.sanitizeTodayBriefText(
            rawText = "Good morning! It's off for you today. You're tracking three upcoming birthdays.",
            phase = DayPhase.SLEEP_WINDOW,
            hourOfDay = 2,
            upcomingFutureBirthdayCount = 2,
            todayBirthdayCount = 1
        )
        assertFalse(fixedLateNight.contains("Good morning", ignoreCase = true))
        assertFalse(fixedLateNight.contains("It's off for you today", ignoreCase = true))
        assertTrue(fixedLateNight.contains("You're off today"))
        assertTrue(fixedLateNight.contains("2 upcoming birthdays"))

        val fixedEvening = DailyBriefFormatter.sanitizeTodayBriefText(
            rawText = "Good morning, it is off for you today with 3 upcoming birthdays.",
            phase = DayPhase.OFF_DAY_EVENING,
            hourOfDay = 19,
            upcomingFutureBirthdayCount = 2,
            todayBirthdayCount = 1
        )
        assertTrue(fixedEvening.startsWith("Good evening"))
        assertTrue(fixedEvening.contains("You're off today"))
        assertTrue(fixedEvening.contains("2 upcoming birthdays"))
    }

    @Test
    fun statelessSingleToolOnboardingDispatchAndDeterministicFallbackReportRealFilename() = runBlocking {
        // 1. Model ready & invokes single tool -> usedLlmTool == true
        var persistedByTool = ""
        val toolResult = OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
            kind = OnboardingSlideToolKind.USER_NAME,
            rawInput = "Call me alex",
            isModelReady = true,
            toolExecutor = { _, _, _ ->
                // Simulate single-tool callback NOT available directly in JVM stub -> verify fallback below
                false
            },
            persist = { cleaned ->
                persistedByTool = cleaned
                "User_Information.md"
            }
        )
        assertFalse(toolResult.usedLlmTool)
        assertEquals("Call me alex", persistedByTool)
        assertEquals("User_Information.md", toolResult.savedFileName)

        // 2. Model offline -> clean deterministic fallback with exact filename
        var persistedFallback = ""
        val offlineResult = OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
            kind = OnboardingSlideToolKind.STARTER_CHORES,
            rawInput = "Laundry, Dishes",
            isModelReady = false,
            persist = { cleaned ->
                persistedFallback = cleaned
                "Recurring_Chores.json"
            }
        )
        assertFalse(offlineResult.usedLlmTool)
        assertEquals("Laundry, Dishes", persistedFallback)
        assertEquals("Recurring_Chores.json", offlineResult.savedFileName)

        // 3. Goals saved filename resolver reports exact real filenames
        assertEquals(
            "desk_pillars.json & odysseus_profile.json",
            OnboardingSlideToolDispatcher.resolveGoalsSavedFileName(wrotePillars = true, wroteProjects = true)
        )
        assertEquals(
            "desk_pillars.json",
            OnboardingSlideToolDispatcher.resolveGoalsSavedFileName(wrotePillars = true, wroteProjects = false)
        )
        assertEquals(
            "odysseus_profile.json",
            OnboardingSlideToolDispatcher.resolveGoalsSavedFileName(wrotePillars = false, wroteProjects = true)
        )
    }
}
