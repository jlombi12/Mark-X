package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.SessionTurn
import com.example.mark2.domain.DurableActivityLedger
import com.example.mark2.domain.StationContextBuilder
import com.example.mark2.llm.ContextTier
import com.example.mark2.llm.HygieneSnapshot
import com.example.mark2.llm.HygieneTier
import com.example.mark2.llm.LlmExecutionLane
import com.example.mark2.llm.LlmPriorityCoordinator
import com.example.mark2.llm.PromptBudgeter
import com.example.mark2.llm.RuntimeHygieneMonitor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

class Pass3RuntimePlumbingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun foregroundQueuePreemptsActiveAndQueuedBackgroundJobs() = runBlocking {
        val coordinator = LlmPriorityCoordinator()
        val executionOrder = Collections.synchronizedList(mutableListOf<String>())
        val bg1Started = CompletableDeferred<Unit>()
        val bg1Preempted = AtomicBoolean(false)
        val releaseBg1 = CompletableDeferred<Unit>()

        // 1. Start an active BACKGROUND_MAINTENANCE job
        val bg1Job = async(Dispatchers.Default) {
            coordinator.withLane(
                lane = LlmExecutionLane.BACKGROUND_MAINTENANCE,
                onPreemptBackground = {
                    bg1Preempted.set(true)
                    releaseBg1.complete(Unit)
                }
            ) { shouldYield ->
                executionOrder.add("bg1_start")
                bg1Started.complete(Unit)
                releaseBg1.await()
                assertTrue("Background job must observe cooperative yield flag", shouldYield())
                executionOrder.add("bg1_yielded")
            }
        }

        bg1Started.await()

        // 2. Enqueue a second BACKGROUND_MAINTENANCE job BEFORE FOREGROUND_USER arrives
        val bg2Job = async(Dispatchers.Default) {
            coordinator.withLane(LlmExecutionLane.BACKGROUND_MAINTENANCE) {
                executionOrder.add("bg2")
            }
        }
        delay(25)

        // 3. Enqueue FOREGROUND_USER — must preempt bg1 cooperatively and jump ahead of bg2
        val fgJob = async(Dispatchers.Default) {
            coordinator.withLane(LlmExecutionLane.FOREGROUND_USER) {
                executionOrder.add("fg_user")
            }
        }

        bg1Job.await()
        fgJob.await()
        bg2Job.await()

        assertTrue("Active background job should receive preemption hook", bg1Preempted.get())
        assertEquals(listOf("bg1_start", "bg1_yielded", "fg_user", "bg2"), executionOrder)
        assertTrue("Coordinator should return to idle state after draining", coordinator.isIdle())
    }

    @Test
    fun hygienePolicyHandlesApi34TrimLevelsAndThermalHeadroomTransitions() {
        // Normal baseline with NaN headroom (unsupported device) -> stays NORMAL
        val nanBaseline = RuntimeHygieneMonitor.evaluatePolicy(
            HygieneSnapshot(
                trimLevel = 0,
                thermalStatus = RuntimeHygieneMonitor.THERMAL_STATUS_NONE,
                thermalHeadroom = Float.NaN
            )
        )
        assertEquals(HygieneTier.NORMAL, nanBaseline.tier)
        assertFalse(nanBaseline.pauseBackgroundJobs)
        assertFalse(nanBaseline.preferFastLane)
        assertFalse(nanBaseline.deferNonInteractiveInference)
        assertNull(nanBaseline.statusPill)

        // Deprecated TRIM_MEMORY_RUNNING_* (level 15) must NOT trigger backoff
        val deprecatedRunning = RuntimeHygieneMonitor.evaluatePolicy(
            HygieneSnapshot(trimLevel = 15, isLowMemory = true, availableRamMb = 256L)
        )
        assertEquals(HygieneTier.NORMAL, deprecatedRunning.tier)
        assertFalse(deprecatedRunning.clearDisposableCaches)
        assertFalse(deprecatedRunning.unloadIdleSecondaryModels)

        // TRIM_MEMORY_UI_HIDDEN (20) clears disposable caches without unloading secondary models
        val uiHidden = RuntimeHygieneMonitor.evaluatePolicy(
            HygieneSnapshot(trimLevel = RuntimeHygieneMonitor.TRIM_UI_HIDDEN, availableRamMb = 4096L)
        )
        assertEquals(HygieneTier.UI_HIDDEN_TRIM, uiHidden.tier)
        assertTrue(uiHidden.clearDisposableCaches)
        assertFalse(uiHidden.pauseBackgroundJobs)
        assertFalse(uiHidden.unloadIdleSecondaryModels)

        // TRIM_MEMORY_BACKGROUND (40) with low RAM pauses background jobs & unloads idle secondary models
        val bgLowMem = RuntimeHygieneMonitor.evaluatePolicy(
            HygieneSnapshot(
                trimLevel = RuntimeHygieneMonitor.TRIM_BACKGROUND,
                isLowMemory = true,
                availableRamMb = 512L
            )
        )
        assertEquals(HygieneTier.BACKGROUND_MEMORY_BACKOFF, bgLowMem.tier)
        assertTrue(bgLowMem.clearDisposableCaches)
        assertTrue(bgLowMem.pauseBackgroundJobs)
        assertTrue(bgLowMem.unloadIdleSecondaryModels)
        assertNotNull(bgLowMem.statusPill)

        // Thermal headroom >= 0.85 -> moderate backoff, pause background + prefer Fast Lane
        val thermalModerate = RuntimeHygieneMonitor.evaluatePolicy(
            HygieneSnapshot(
                thermalStatus = RuntimeHygieneMonitor.THERMAL_STATUS_NONE,
                thermalHeadroom = 0.85f
            )
        )
        assertEquals(HygieneTier.THERMAL_MODERATE_BACKOFF, thermalModerate.tier)
        assertTrue(thermalModerate.pauseBackgroundJobs)
        assertTrue(thermalModerate.preferFastLane)
        assertFalse(thermalModerate.deferNonInteractiveInference)
        assertNotNull(thermalModerate.statusPill)

        // Thermal headroom >= 0.95 -> severe backoff, defer non-interactive + surface status pill
        val thermalSevere = RuntimeHygieneMonitor.evaluatePolicy(
            HygieneSnapshot(
                thermalStatus = RuntimeHygieneMonitor.THERMAL_STATUS_NONE,
                thermalHeadroom = 0.95f
            )
        )
        assertEquals(HygieneTier.THERMAL_SEVERE_DEFER, thermalSevere.tier)
        assertTrue(thermalSevere.pauseBackgroundJobs)
        assertTrue(thermalSevere.preferFastLane)
        assertTrue(thermalSevere.deferNonInteractiveInference)
        assertTrue(thermalSevere.statusPill!!.contains("Thermal Severe"))
    }

    @Test
    fun durableActivityLogAndUndoSurviveReInstantiationAndCapAt200Entries() {
        val vaultRoot = tempFolder.newFolder("Second Brain")
        val logFile = File(vaultRoot, "10_System/state/activity_log.jsonl")
        val undoRoot = File(vaultRoot, ".artifacts/undo")

        val groceryFile = File(vaultRoot, "Grocery_List.md")
        val originalGrocery = "# Grocery List\n- [ ] Milk\n"
        groceryFile.writeText(originalGrocery)

        val newNoteFile = File(vaultRoot, "04_Library/New_Note.md")
        assertFalse(newNoteFile.exists())

        // Process run #1: capture snapshot, mutate files, append activity entry
        val ledgerBeforeRestart = DurableActivityLedger(vaultRoot, logFile, undoRoot)
        val snapId = ledgerBeforeRestart.captureSnapshot(listOf(groceryFile, newNoteFile))
        groceryFile.writeText("# Grocery List\n- [ ] Milk\n- [ ] Espresso beans\n")
        newNoteFile.parentFile?.mkdirs()
        newNoteFile.writeText("# New Note\nCreated by tool.\n")

        val recorded = ledgerBeforeRestart.appendEntry(
            station = "SOUS_CHEF",
            action = "updateGroceryList",
            summary = "Added Espresso beans and created New_Note.md",
            affectedFiles = listOf("Grocery_List.md", "04_Library/New_Note.md"),
            undoSnapshotId = snapId
        )
        assertFalse(recorded.undone)

        // Simulate app restart by constructing a brand-new DurableActivityLedger on the same directory
        val ledgerAfterRestart = DurableActivityLedger(vaultRoot, logFile, undoRoot)
        assertTrue("Persisted undo snapshot must survive restart", ledgerAfterRestart.hasSnapshot(snapId))
        val loadedEntries = ledgerAfterRestart.readRecentEntries(10)
        assertEquals(1, loadedEntries.size)
        assertEquals(snapId, loadedEntries.first().undoSnapshotId)
        assertFalse(loadedEntries.first().undone)

        // Execute 1-Tap Undo after restart
        val restoreResult = ledgerAfterRestart.restoreSnapshot(snapId)
        assertTrue("Restore should succeed after restart", restoreResult.ok)
        assertEquals(originalGrocery, groceryFile.readText())
        assertFalse("Newly created file should be removed on undo", newNoteFile.exists())

        // Verify activity_log.jsonl entry is marked undone=true
        val afterUndoEntries = ledgerAfterRestart.readRecentEntries(10)
        assertTrue(afterUndoEntries.first().undone)
        assertFalse("Consumed snapshot should not restore twice", ledgerAfterRestart.restoreSnapshot(snapId).ok)

        // Verify JSONL cap/pruning at 200 entries
        repeat(215) { i ->
            ledgerAfterRestart.appendEntry(
                station = "OPS",
                action = "task_$i",
                summary = "Mutated task $i"
            )
        }
        val allEntries = ledgerAfterRestart.readAllEntriesChronological()
        assertEquals(200, allEntries.size)
        assertEquals("task_214", allEntries.last().action)

        // Verify MarkConfig SSOT registration
        assertTrue(MarkConfig.canonicalSatelliteFiles().contains(MarkConfig.ACTIVITY_LOG_JSONL))
    }

    @Test
    fun tieredContextExcludesSoulAndPrefsInTier1AndCapsVoiceOnlySoulInTier2() {
        val longSoul = buildString {
            appendLine("# Mark Soul")
            appendLine("## Voice & Tone")
            appendLine("- Warm, grounded, concise, and practical.")
            appendLine("- Never robotic or preachy.")
            appendLine("## Tool Protocol")
            appendLine("```json")
            appendLine("{\"secret_tool_schema\": true}")
            appendLine("```")
            appendLine("## Cadence")
            repeat(30) {
                appendLine("- Keep sentences crisp and restorative during off-hours cadence check $it.")
            }
        }
        val coreMem = "## Core Memory (Hard-Capped)\n### Learned Preferences (Newest Rules)\n- Prefers Trader Joe's for produce."
        val brief = "<compiled_situation_brief>\nToday: Off Day\n</compiled_situation_brief>"
        val header = "## Live State\n- Now: Mon 09:00 AM"

        // Tier 1 (Mechanical Workers): strictly excludes Mark_Soul.md & Preferences.md prose
        val tier1Tail = StationContextBuilder.assembleContextTailForTier(
            tier = ContextTier.TIER_1_MECHANICAL_WORKER,
            situationBrief = brief,
            temporalHeader = header,
            soulRawText = longSoul,
            coreMemoryBlock = coreMem
        )
        assertTrue(tier1Tail.contains("<compiled_situation_brief>"))
        assertFalse("Tier 1 must exclude Mark_Soul.md voice block", tier1Tail.contains("## Mark Voice"))
        assertFalse("Tier 1 must exclude Mark_Soul.md text", tier1Tail.contains("Warm, grounded"))
        assertFalse("Tier 1 must exclude Preferences.md prose", tier1Tail.contains("Trader Joe's"))

        // Tier 2 (Interactive Chat): includes voice-only Mark_Soul.md <= 600 chars + Core Memory
        val voiceExcerpt = PromptBudgeter.extractVoiceOnlySoulExcerpt(longSoul)
        assertTrue("Voice excerpt must be non-blank", voiceExcerpt.isNotBlank())
        assertTrue(
            "Voice excerpt must be hard-capped <= 600 chars (was ${voiceExcerpt.length})",
            voiceExcerpt.length <= PromptBudgeter.MAX_SOUL_VOICE_CHARS
        )
        assertFalse("Voice excerpt must strip operational tool/code blocks", voiceExcerpt.contains("secret_tool_schema"))

        val tier2Tail = StationContextBuilder.assembleContextTailForTier(
            tier = ContextTier.TIER_2_INTERACTIVE_CHAT,
            situationBrief = brief,
            temporalHeader = header,
            soulRawText = longSoul,
            coreMemoryBlock = coreMem
        )
        assertTrue("Tier 2 must include Mark Voice section", tier2Tail.contains("## Mark Voice"))
        assertTrue("Tier 2 must include voice prose", tier2Tail.contains("Warm, grounded"))
        assertTrue("Tier 2 must include Core Memory / Preferences", tier2Tail.contains("Trader Joe's"))

        // PromptBudgeter enforces strict total input ceiling for Tier 1 and Tier 2
        val hugePrefix = "P".repeat(5000)
        val hugeLive = "L".repeat(20000)
        val hugeRag = "R".repeat(20000)
        val turns = (1..10).map { SessionTurn(role = "user", text = "Turn $it " + "x".repeat(300)) }

        val budgetedTier1 = PromptBudgeter.buildBudgetedTurn(
            systemInstruction = hugePrefix,
            liveContextBlock = hugeLive,
            ragContext = hugeRag,
            recentTurns = turns,
            userPrompt = "Execute task now",
            sanitizeTurn = { it },
            tier = ContextTier.TIER_1_MECHANICAL_WORKER
        )
        assertTrue(
            budgetedTier1.systemPrefix.length + budgetedTier1.dynamicTail.length <= ContextTier.TIER_1_MECHANICAL_WORKER.maxTotalInputChars
        )
        assertFalse("Tier 1 should not inject RAG context", budgetedTier1.dynamicTail.contains("## Retrieved Vault Context"))

        val budgetedTier2 = PromptBudgeter.buildBudgetedTurn(
            systemInstruction = hugePrefix,
            liveContextBlock = hugeLive,
            ragContext = hugeRag,
            recentTurns = turns,
            userPrompt = "Chat with me",
            sanitizeTurn = { it },
            tier = ContextTier.TIER_2_INTERACTIVE_CHAT
        )
        assertTrue(
            budgetedTier2.systemPrefix.length + budgetedTier2.dynamicTail.length <= ContextTier.TIER_2_INTERACTIVE_CHAT.maxTotalInputChars
        )
    }
}
