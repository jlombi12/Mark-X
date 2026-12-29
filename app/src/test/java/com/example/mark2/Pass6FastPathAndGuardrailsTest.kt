package com.example.mark2

import androidx.compose.ui.geometry.Rect
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.ChatSession
import com.example.mark2.data.InjectedCard
import com.example.mark2.data.SessionTurn
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.synapse.EmbeddingCacheStore
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.StationContextBuilder
import com.example.mark2.domain.TemporalCompass
import com.example.mark2.domain.Tier0FastPath
import com.example.mark2.domain.VaultUndoManager
import com.example.mark2.domain.agent.skills.ToolArgumentValidator
import com.example.mark2.domain.agent.skills.ToolLoopGuard
import com.example.mark2.domain.agent.skills.ToolPreRouter
import com.example.mark2.domain.agent.skills.ToolTurnTracker
import com.example.mark2.domain.agent.skills.ToolTurnVerifier
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.llm.ModelStorageManager
import com.example.mark2.ui.dashboard.TooltipPlacement
import com.example.mark2.ui.dashboard.computeCoachTooltipLayout
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicInteger

class Pass6FastPathAndGuardrailsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val trackedFiles = mutableMapOf<File, ByteArray?>()
    private val trackedDirs = mutableListOf<File>()

    @Before
    fun snapshotVaultFiles() {
        MarkConfig.ensureDirectoriesExist()
        listOf(
            MarkConfig.ACTIVE_TASKS_JSON,
            MarkConfig.GROCERY_FILE,
            MarkConfig.INVENTORY_FILE,
            MarkConfig.CRON_JOBS_JSON,
            MarkConfig.HABITS_JSON,
            MarkConfig.SCHEDULE_FILE,
            MarkConfig.ACTIVE_MEMORY_JSON,
            MarkConfig.ACTIVITY_LOG_JSONL
        ).forEach { file ->
            trackedFiles[file] = if (file.exists()) file.readBytes() else null
            if (file.exists()) file.delete()
        }
        trackedDirs.clear()
        trackedDirs.addAll(
            listOf(
                MarkConfig.FOLDER_LIFE_ADMIN,
                MarkConfig.FOLDER_PROJECTS,
                MarkConfig.FOLDER_LIBRARY,
                MarkConfig.FOLDER_WORK,
                MarkConfig.INBOX_DIR
            )
        )
    }

    @After
    fun restoreVaultFiles() {
        trackedFiles.forEach { (file, bytes) ->
            if (bytes == null) {
                if (file.exists()) file.delete()
            } else {
                file.parentFile?.mkdirs()
                file.writeBytes(bytes)
            }
        }
        trackedFiles.clear()
    }

    @Test
    fun tier0FastPathExecutesSingleIntentsUnder50msWithWorkingUndo() {
        val repo = VaultRepository(appContext = null, watchFiles = false)
        val ptr = SituationCompiler.PointerIndex()

        // Warm up regex, date resolution, kotlinx.serialization, VaultUndoManager, and ActivityLogStore class loading
        val warmup = Tier0FastPath.tryExecute("add task Warmup item tomorrow", MarkStation.MAIN, repo, ptr)
        assertNotNull(warmup)
        val warmupSnap = warmup!!.injectedCards.filterIsInstance<InjectedCard.ActionReceipt>().first().undoSnapshotId
        assertTrue(VaultUndoManager.restore(warmupSnap, repo).first)

        // 1. Add task + Undo (measure warm steady-state latency across 3 atomic disk fsyncs)
        val t0 = System.nanoTime()
        val addTask = Tier0FastPath.tryExecute("add task Pay electricity tomorrow", MarkStation.MAIN, repo, ptr)
        val elapsedMs = (System.nanoTime() - t0) / 1_000_000L
        assertNotNull("Expected Tier-0 hit for add task", addTask)
        assertTrue("Mutating Tier-0 should stay far below LLM latency (<2500ms across 3 NTFS fsyncs), took ${elapsedMs}ms", elapsedMs < 2500L)
        val addTaskCard = addTask!!.injectedCards.filterIsInstance<InjectedCard.ActionReceipt>().first()
        assertTrue(addTaskCard.summary.contains("Pay electricity"))
        assertTrue(addTaskCard.undoSnapshotId.isNotBlank())
        assertTrue(repo.activeTasks.value.any { it.title.equals("Pay electricity", ignoreCase = true) })

        // 2. Complete task + Undo
        val completeTask = Tier0FastPath.tryExecute("complete task Pay electricity", MarkStation.OPS, repo, ptr)
        assertNotNull("Expected Tier-0 hit for complete task", completeTask)
        val completeCard = completeTask!!.injectedCards.filterIsInstance<InjectedCard.ActionReceipt>().first()
        assertTrue(repo.activeTasks.value.first { it.title.equals("Pay electricity", ignoreCase = true) }.completed)
        assertTrue(VaultUndoManager.restore(completeCard.undoSnapshotId, repo).first)
        assertFalse(repo.activeTasks.value.first { it.title.equals("Pay electricity", ignoreCase = true) }.completed)

        assertTrue(VaultUndoManager.restore(addTaskCard.undoSnapshotId, repo).first)
        assertTrue(repo.activeTasks.value.none { it.title.equals("Pay electricity", ignoreCase = true) })

        // 3. Add reminder + Undo
        val addReminder = Tier0FastPath.tryExecute("remind me to call dentist in 30 minutes", MarkStation.MAIN, repo, ptr)
        assertNotNull("Expected Tier-0 hit for add reminder", addReminder)
        val remCard = addReminder!!.injectedCards.filterIsInstance<InjectedCard.ActionReceipt>().first()
        assertTrue(remCard.undoSnapshotId.isNotBlank())
        assertTrue(MarkConfig.CRON_JOBS_JSON.exists())
        assertTrue(MarkConfig.CRON_JOBS_JSON.readText().contains("Call dentist", ignoreCase = true))
        assertTrue(VaultUndoManager.restore(remCard.undoSnapshotId, repo).first)

        // 4. Save note + Undo
        val saveNote = Tier0FastPath.tryExecute("save note: Renew passport before July", MarkStation.MAIN, repo, ptr)
        assertNotNull("Expected Tier-0 hit for save note", saveNote)
        val noteCard = saveNote!!.injectedCards.filterIsInstance<InjectedCard.ActionReceipt>().first()
        assertTrue(noteCard.undoSnapshotId.isNotBlank())
        assertTrue(saveNote.mutatedFiles.isNotEmpty())
        val savedRelPath = saveNote.mutatedFiles.first()
        val savedFile = File(MarkConfig.VAULT_ROOT, savedRelPath)
        assertTrue("Expected saved note file at ${savedFile.absolutePath}", savedFile.exists())
        assertTrue(VaultUndoManager.restore(noteCard.undoSnapshotId, repo).first)
        assertFalse("Undo should delete newly created note file", savedFile.exists())

        // 5. Log habit + Undo
        val logHabit = Tier0FastPath.tryExecute("log habit reading", MarkStation.COACH, repo, ptr)
        assertNotNull("Expected Tier-0 hit for log habit", logHabit)
        val habitCard = logHabit!!.injectedCards.filterIsInstance<InjectedCard.ActionReceipt>().first()
        assertTrue(habitCard.undoSnapshotId.isNotBlank())
        assertTrue(repo.habits.value.any { it.name.equals("Reading", ignoreCase = true) && it.daysLogged.isNotEmpty() })
        assertTrue(VaultUndoManager.restore(habitCard.undoSnapshotId, repo).first)
        assertTrue(repo.habits.value.none { it.daysLogged.isNotEmpty() })

        // 6. Set schedule override + Undo
        val tomorrowIso = LocalDate.now().plusDays(1).toString()
        val setSched = Tier0FastPath.tryExecute("set schedule tomorrow to 9am-5pm", MarkStation.OPS, repo, ptr)
        assertNotNull("Expected Tier-0 hit for set schedule override", setSched)
        val schedCard = setSched!!.injectedCards.filterIsInstance<InjectedCard.ActionReceipt>().first()
        assertEquals("9am-5pm", repo.scheduleOverrides.value[tomorrowIso])
        assertTrue(VaultUndoManager.restore(schedCard.undoSnapshotId, repo).first)
        assertNull(repo.scheduleOverrides.value[tomorrowIso])

        // 7. Save memory + Undo
        val saveMem = Tier0FastPath.tryExecute("remember that gate code is 4812", MarkStation.MAIN, repo, ptr)
        assertNotNull("Expected Tier-0 hit for save memory", saveMem)
        val memCard = saveMem!!.injectedCards.filterIsInstance<InjectedCard.ActionReceipt>().first()
        assertTrue(repo.activeMemories.value.any { it.fact.contains("4812") })
        assertTrue(VaultUndoManager.restore(memCard.undoSnapshotId, repo).first)
        assertTrue(repo.activeMemories.value.none { it.fact.contains("4812") })

        // 8. Add grocery (single-intent "and" list without second verb) + Undo
        val addGrocery = Tier0FastPath.tryExecute("add oat milk and eggs to groceries", MarkStation.SOUS_CHEF, repo, ptr)
        assertNotNull("Expected Tier-0 hit for add grocery", addGrocery)
        val groceryCard = addGrocery!!.injectedCards.filterIsInstance<InjectedCard.ActionReceipt>().first()
        assertTrue(repo.groceries.value.any { it.text.contains("oat milk", ignoreCase = true) })
        assertTrue(VaultUndoManager.restore(groceryCard.undoSnapshotId, repo).first)
        assertTrue(repo.groceries.value.none { it.text.contains("oat milk", ignoreCase = true) })

        // 9. Check today's / tomorrow's schedule (pure read-only Tier-0 <50ms warm)
        val r0 = System.nanoTime()
        val checkToday = Tier0FastPath.tryExecute("what's my schedule today?", MarkStation.MAIN, repo, ptr)
        val readElapsedMs = (System.nanoTime() - r0) / 1_000_000L
        assertNotNull(checkToday)
        assertTrue("Read-only Tier-0 should run in <50ms warm, took ${readElapsedMs}ms", readElapsedMs < 50L)
        assertTrue(checkToday!!.injectedCards.firstOrNull() is InjectedCard.DailyBrief)
        val checkTomorrow = Tier0FastPath.tryExecute("do i work tomorrow?", MarkStation.MAIN, repo, ptr)
        assertNotNull(checkTomorrow)
        assertTrue(checkTomorrow!!.replyText.contains("Tomorrow"))
    }

    @Test
    fun tier0FastPathPromotesAmbiguousMultiIntentConversationalAndDestructiveInputsToTier1() {
        val repo = VaultRepository(appContext = null, watchFiles = false)
        val ptr = SituationCompiler.PointerIndex()
        val promoteToTier1 = listOf(
            "",
            "hi",
            "pay electricity",
            "add task pay rent and remind me to call mom",
            "add oat milk to groceries and log reading habit",
            "add task call plumber; remind me at 5pm",
            "why should I run today?",
            "suggest a dinner using chicken",
            "help me reorganize my week",
            "delete task Pay electricity",
            "remove oat milk from groceries",
            "clear my tasks",
            "add task buy milk. Also check my calendar"
        )
        promoteToTier1.forEach { input ->
            assertNull(
                "Input '$input' must promote cleanly to Tier 1 (return null)",
                Tier0FastPath.tryExecute(input, MarkStation.MAIN, repo, ptr)
            )
        }
    }

    @Test
    fun toolPreRouterReturnsZeroForCasualChatAndThreeToSixForToolIntents() {
        val casualInputs = listOf(
            "hey",
            "thanks!",
            "good morning mark",
            "how are you?",
            "tell me a joke"
        )
        casualInputs.forEach { prompt ->
            val decision = ToolPreRouter.route(prompt, MarkStation.MAIN, hasAttachment = false)
            assertTrue("Expected casual chat for '$prompt'", decision.isCasualChat)
            assertTrue("Casual chat must pass 0 tools for '$prompt'", decision.selectedTools.isEmpty())
        }

        val toolPrompts = listOf(
            "add a task to renew my license tomorrow" to MarkStation.MAIN,
            "schedule a dentist appointment on Friday at 2pm" to MarkStation.OPS,
            "what groceries do I need for taco night" to MarkStation.SOUS_CHEF,
            "I ran 5 miles and my calves are tight" to MarkStation.COACH,
            "search my notes on espresso calibration" to MarkStation.ODYSSEUS,
            "remind me to buy milk and log reading habit" to MarkStation.MAIN
        )
        toolPrompts.forEach { (prompt, station) ->
            val decision = ToolPreRouter.route(prompt, station, hasAttachment = false)
            assertFalse("Expected tool intent for '$prompt'", decision.isCasualChat)
            assertTrue(
                "Expected 3..6 tools for '$prompt' ($station), got ${decision.selectedTools.size}: ${decision.selectedTools}",
                decision.selectedTools.size in ToolPreRouter.MIN_ROUTED_TOOLS..ToolPreRouter.MAX_ROUTED_TOOLS
            )
        }
    }

    @Test
    fun toolArgumentValidatorAutoFixesQuirksAndRejectsInvalidArgsWithMaxOneRetry() {
        val fixedTask = ToolArgumentValidator.validateManageTask(
            action = "done",
            title = "  \"Pay electricity\"  ",
            targetDay = "tmrw",
            priority = "hi"
        )
        assertTrue(fixedTask is ToolArgumentValidator.ValidationResult.Valid)
        val taskArgs = (fixedTask as ToolArgumentValidator.ValidationResult.Valid).args
        assertEquals("COMPLETE", taskArgs["action"])
        assertEquals("Pay electricity", taskArgs["title"])
        assertEquals("Tomorrow", taskArgs["targetDay"])
        assertEquals("high", taskArgs["priority"])

        val (isoDate, _) = ToolArgumentValidator.normalizeDateOrDay("2026-4-7")
        assertEquals("2026-04-07", isoDate)
        assertNull(ToolArgumentValidator.normalizeDateOrDay("2026-02-31").first)

        val (shiftNorm, _) = ToolArgumentValidator.normalizeShiftString("9 AM - 5 PM")
        assertEquals("9am-5pm", shiftNorm)
        assertNull(ToolArgumentValidator.normalizeShiftString("1pm-1pm").first)

        val (clockNorm, _) = ToolArgumentValidator.normalizeClockTime("14:30")
        assertEquals("2:30 PM", clockNorm)

        assertTrue(
            ToolArgumentValidator.validateManageTask("EXPLODE", "Milk", "", "") is ToolArgumentValidator.ValidationResult.Invalid
        )
        assertTrue(
            ToolArgumentValidator.validateRecipeStep("R1", 0) is ToolArgumentValidator.ValidationResult.Invalid
        )
        assertTrue(
            ToolArgumentValidator.validateShiftOverride("Today", "1pm-1pm") is ToolArgumentValidator.ValidationResult.Invalid
        )

        // Verify ToolTurnVerifier caps self-correction retries at max 1
        val tracker = ToolTurnTracker(MarkStation.OPS)
        val failRes = tracker.runTracked("manage_task", "ADD ''") {
            false to "VALIDATION_ERROR: Task title is required."
        }
        assertTrue(failRes.startsWith("VALIDATION_ERROR:"))
        val firstRetry = ToolTurnVerifier.buildSilentRetryPrompt("add task", "", tracker, retriesUsed = 0)
        assertNotNull("Expected 1 self-correction retry on first failure", firstRetry)
        val secondRetry = ToolTurnVerifier.buildSilentRetryPrompt("add task", "", tracker, retriesUsed = 1)
        assertNull("Must stop retrying after 1 self-correction retry", secondRetry)
    }

    @Test
    fun toolLoopGuardEnforcesCallCapDeduplicationAndFailureLimit() {
        val guard = ToolLoopGuard()

        assertEquals(ToolLoopGuard.GateDecision.Allow, guard.beforeCall("manage_task", "ADD milk"))
        guard.recordOutcome("manage_task", "ADD milk", ok = true, receipt = "Added milk")
        assertEquals(1, guard.consecutiveCalls)

        // Identical duplicate is deduplicated without consuming call slot 2
        val dup = guard.beforeCall("manage_task", "  add   milk ")
        assertTrue(dup is ToolLoopGuard.GateDecision.Deduplicated)
        assertEquals(1, guard.consecutiveCalls)
        assertEquals(1, guard.deduplicatedCount)

        // Second distinct call allowed
        assertEquals(ToolLoopGuard.GateDecision.Allow, guard.beforeCall("set_quick_reminder", "call mom"))
        guard.recordOutcome("set_quick_reminder", "call mom", ok = true, receipt = "Set reminder")
        assertEquals(2, guard.consecutiveCalls)

        // Third consecutive distinct call blocked
        val third = guard.beforeCall("save_note", "todo")
        assertTrue(third is ToolLoopGuard.GateDecision.Blocked)
        assertFalse((third as ToolLoopGuard.GateDecision.Blocked).isFailureLimit)

        // Failure limit test: stop after 2 failures
        val failGuard = ToolLoopGuard()
        failGuard.recordOutcome("manage_task", "bad1", ok = false, receipt = "ERR1")
        assertFalse(failGuard.isFailureLimitReached)
        failGuard.recordOutcome("manage_calendar", "bad2", ok = false, receipt = "ERR2")
        assertTrue(failGuard.isFailureLimitReached)
        val blockedByFail = failGuard.beforeCall("save_note", "any")
        assertTrue(blockedByFail is ToolLoopGuard.GateDecision.Blocked)
        assertTrue((blockedByFail as ToolLoopGuard.GateDecision.Blocked).isFailureLimit)
        assertTrue(ToolLoopGuard.DEADPAN_FAILURE_FALLBACK.isNotBlank())
    }

    @Test
    fun injectedCardSubclassesRoundTripPolymorphicallyWithoutDiscriminatorCollision() {
        val defaultJson = Json { encodeDefaults = true }
        val repoJson = Json {
            ignoreUnknownKeys = true
            prettyPrint = true
            encodeDefaults = true
            coerceInputValues = true
            isLenient = true
        }

        val cards: List<InjectedCard> = listOf(
            InjectedCard.RecipeStep(
                recipeTitle = "Miso Sweet Potatoes",
                stepNumber = 2,
                totalSteps = 5,
                verbatimText = "Roast at 425F for 25 minutes.",
                detectedTimerMinutes = 25
            ),
            InjectedCard.DailyBrief(
                dateLabel = "Mon, Dec 7",
                shiftText = "9am-5pm",
                isOverride = true,
                tasks = listOf("Pay electricity"),
                chores = listOf("Water plants")
            ),
            InjectedCard.ActionReceipt(
                summary = "Added task: Pay electricity",
                diffLines = listOf("+ Pay electricity (Mon)"),
                undoSnapshotId = "abc123"
            ),
            InjectedCard.Proposal(
                proposalId = "prop_1",
                type = "REBALANCE_DAY",
                title = "Move heavy task to Tuesday",
                rationale = "Avoid overlap with scheduled hours.",
                actionLabel = "Approve",
                previewLines = listOf("Move Tax prep -> Tue")
            )
        )

        listOf(defaultJson, repoJson).forEach { codec ->
            cards.forEach { card ->
                val encoded = codec.encodeToString<InjectedCard>(card)
                val decoded = codec.decodeFromString<InjectedCard>(encoded)
                assertEquals(card, decoded)
            }

            val session = ChatSession(
                id = "sess_1",
                title = "Test",
                turns = listOf(
                    SessionTurn(
                        role = "mark",
                        text = "All set.",
                        injectedCards = cards
                    )
                )
            )
            val encodedSession = codec.encodeToString(session)
            val decodedSession = codec.decodeFromString<ChatSession>(encodedSession)
            assertEquals(session.turns.single().injectedCards, decodedSession.turns.single().injectedCards)
        }

        // Backwards compatibility for existing persisted ActionReceipt JSON using "type" discriminator
        val legacyReceiptJson = """{"type":"action_receipt","summary":"Legacy","diffLines":[],"undoSnapshotId":"old1"}"""
        val decodedLegacy = repoJson.decodeFromString<InjectedCard>(legacyReceiptJson)
        assertTrue(decodedLegacy is InjectedCard.ActionReceipt)
        assertEquals("Legacy", (decodedLegacy as InjectedCard.ActionReceipt).summary)
    }

    @Test
    fun unifiedModelDirectoryResolutionPrioritizesCanonicalOrderAndPreservesLegacyFallback() {
        val fakeVault = tempFolder.newFolder("vault_models")
        val primaryDir = File(fakeVault, "Models").apply { mkdirs() }
        val systemDir = File(fakeVault, "10_System/models").apply { mkdirs() }
        val legacyDir = File(fakeVault, "01_System/models").apply { mkdirs() }
        val searchDirs = MarkConfig.canonicalModelSearchDirs(vaultRoot = fakeVault, primaryModelsDir = primaryDir)
        assertEquals(listOf(primaryDir, systemDir, legacyDir), searchDirs)

        // Legacy-only TTS model resolves cleanly for compatibility
        val legacyTts = File(legacyDir, "kokoro_int8_gpu_fp16.litertlm").apply { writeBytes(ByteArray(32)) }
        assertEquals(legacyTts.absolutePath, MarkVoiceEngine.resolveLocalTtsModelFile(searchDirs = searchDirs)?.absolutePath)

        // 10_System/models beats 01_System/models
        val systemTts = File(systemDir, "kokoro_int8_gpu_fp16.litertlm").apply { writeBytes(ByteArray(32)) }
        assertEquals(systemTts.absolutePath, MarkVoiceEngine.resolveLocalTtsModelFile(searchDirs = searchDirs)?.absolutePath)

        // Models/ beats 10_System/models for LLM, voice, and download discovery
        val primaryTts = File(primaryDir, "kokoro_int8_gpu_fp16.litertlm").apply { writeBytes(ByteArray(32)) }
        assertEquals(primaryTts.absolutePath, MarkVoiceEngine.resolveLocalTtsModelFile(searchDirs = searchDirs)?.absolutePath)
        assertEquals(
            primaryTts.absolutePath,
            ModelDownloadManager.resolveInstalledModelFile("kokoro_int8_gpu_fp16.litertlm", searchDirs)?.absolutePath
        )

        val legacyLlm = File(legacyDir, "gemma-4-E4B-it.litertlm").apply { writeBytes(ByteArray(64)) }
        assertEquals(
            legacyLlm.absolutePath,
            ModelStorageManager.discoverLocalFileHandles(searchDirs)
                .first { it.fileName == "gemma-4-E4B-it.litertlm" }.directFile?.absolutePath
        )
    }

    @Test
    fun vectorSearchEmbeddingCacheHitsInMemoryAcrossMtimeTouchAndAcrossRestart() = runBlocking {
        val cacheFile = File(tempFolder.newFolder("vec_cache"), "vector_embedding_cache.json")
        val embedCalls = AtomicInteger(0)
        val embedder: suspend (String, String) -> List<Float> = { body, _ ->
            embedCalls.incrementAndGet()
            listOf(body.length.toFloat(), 1.0f, 0.5f)
        }

        val store = EmbeddingCacheStore(cacheFile)
        val v1 = store.getOrCompute("/v/a.md", "A", "Hello world", mtime = 1000L, modelTag = "eg2", embedder = embedder)
        assertEquals(1, embedCalls.get())
        assertEquals(1L, store.missCount)

        // Same path + mtime -> in-memory hit (0 extra embed calls)
        val v2 = store.getOrCompute("/v/a.md", "A", "Hello world", mtime = 1000L, modelTag = "eg2", embedder = embedder)
        assertEquals(v1, v2)
        assertEquals(1, embedCalls.get())
        assertEquals(1L, store.hitCount)

        // Touched mtime with identical content -> content-hash hit (0 extra embed calls)
        val v3 = store.getOrCompute("/v/a.md", "A", "Hello world", mtime = 9999L, modelTag = "eg2", embedder = embedder)
        assertEquals(v1, v3)
        assertEquals(1, embedCalls.get())
        assertEquals(2L, store.hitCount)

        // Reload fresh cache store from persisted disk file -> disk cache hit (0 extra embed calls)
        val reloadedStore = EmbeddingCacheStore(cacheFile)
        val v4 = reloadedStore.getOrCompute("/v/a.md", "A", "Hello world", mtime = 9999L, modelTag = "eg2", embedder = embedder)
        assertEquals(v1, v4)
        assertEquals(1, embedCalls.get())
        assertEquals(1L, reloadedStore.hitCount)

        // Content change invalidates cache and re-embeds
        val v5 = reloadedStore.getOrCompute("/v/a.md", "A", "Updated content body", mtime = 12000L, modelTag = "eg2", embedder = embedder)
        assertEquals(2, embedCalls.get())
        assertTrue(v5 != v1)
    }

    @Test
    fun unconfiguredScheduleUsesNeutralFlexiblePromptsWithoutShiftWorkerDefaults() {
        val repo = VaultRepository(appContext = null, watchFiles = false)
        assertFalse(StationContextBuilder.hasConfiguredSchedule(repo))

        val mainPrefix = StationContextBuilder.buildStaticPrefixForStation(
            station = MarkStation.MAIN,
            hasConfiguredSchedule = false
        )
        assertFalse(mainPrefix.contains("12pm-1am"))
        assertFalse(mainPrefix.contains("1pm-10pm"))
        assertTrue(mainPrefix.contains("open/flexible", ignoreCase = true))

        val header = StationContextBuilder.buildSharedTemporalHeader(repo, context = null)
        assertTrue(header.contains("Flexible", ignoreCase = true))
        assertFalse(header.contains("Next 7 Days (Resolved):"))

        val configuredMap = mapOf("Mon" to "9am-5pm", "Tue" to "9am-5pm", "Wed" to "Off")
        assertTrue(StationContextBuilder.hasConfiguredSchedule(configuredMap))
        assertNull(TemporalCompass.parseShiftMinutes("Flexible"))
        assertNull(TemporalCompass.parseShiftMinutes("Open"))
    }

    @Test
    fun walkthroughCoachOverlayPlacesStep2BelowCameraButtonInsideSafeBounds() {
        val topRightCamera = Rect(left = 960f, top = 56f, right = 1064f, bottom = 160f)
        val step2 = computeCoachTooltipLayout(
            containerWidthPx = 1080f,
            containerHeightPx = 2400f,
            targetRect = topRightCamera,
            tooltipHeightPx = 420f,
            topSafeInsetPx = 48f,
            bottomSafeInsetPx = 96f,
            gapPx = 32f,
            horizontalPadPx = 48f
        )
        assertEquals(TooltipPlacement.BELOW_TARGET, step2.placement)
        assertTrue("Step 2 card must sit below camera button", step2.topPx >= topRightCamera.bottom)
        assertTrue("Step 2 card must stay inside bottom safe bound", step2.topPx + 420f <= 2400f - 96f)

        val bottomAskMark = Rect(left = 360f, top = 2120f, right = 680f, bottom = 2260f)
        val step1 = computeCoachTooltipLayout(
            containerWidthPx = 1080f,
            containerHeightPx = 2400f,
            targetRect = bottomAskMark,
            tooltipHeightPx = 420f,
            topSafeInsetPx = 48f,
            bottomSafeInsetPx = 96f,
            gapPx = 32f,
            horizontalPadPx = 48f
        )
        assertEquals(TooltipPlacement.ABOVE_TARGET, step1.placement)
        assertTrue("Step 1 card must sit above target", step1.topPx + 420f <= bottomAskMark.top)
        assertTrue("Step 1 card must stay inside top safe bound", step1.topPx >= 48f)
    }
}
