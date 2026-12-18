package com.example.mark2

import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.BoardLiveSignals
import com.example.mark2.domain.DayPhase
import com.example.mark2.domain.LibrarianRouter
import com.example.mark2.domain.ProjectNoteRecord
import com.example.mark2.domain.RelevanceScorer
import com.example.mark2.domain.RouteDecision
import com.example.mark2.domain.VaultUndoManager
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.LlmExecutionLane
import com.example.mark2.llm.LlmPriorityCoordinator
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class Pass6HardeningTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun priorityCoordinatorPreemptsBlockingBackgroundJobOnSingleThreadExecutor() = runBlocking {
        val coordinator = LlmPriorityCoordinator()
        val executor = Executors.newSingleThreadExecutor()
        val singleThreadDispatcher = executor.asCoroutineDispatcher()
        val bgOnExecutor = CompletableDeferred<Unit>()
        val releaseBgLatch = CountDownLatch(1)
        val preempted = AtomicBoolean(false)
        val bgYieldObserved = AtomicBoolean(false)
        val fgCompleted = AtomicBoolean(false)

        try {
            val bgJob = async(Dispatchers.IO) {
                coordinator.withLane(
                    lane = LlmExecutionLane.BACKGROUND_MAINTENANCE,
                    onPreemptBackground = {
                        preempted.set(true)
                        releaseBgLatch.countDown()
                    }
                ) { shouldYield ->
                    withContext(singleThreadDispatcher) {
                        bgOnExecutor.complete(Unit)
                        releaseBgLatch.await(5, TimeUnit.SECONDS)
                        bgYieldObserved.set(shouldYield())
                        "bg_yielded"
                    }
                }
            }

            bgOnExecutor.await()

            val fgJob = async(Dispatchers.IO) {
                coordinator.withLane(LlmExecutionLane.FOREGROUND_USER) {
                    withContext(singleThreadDispatcher) {
                        fgCompleted.set(true)
                        "fg_done"
                    }
                }
            }

            assertEquals("fg_done", fgJob.await())
            assertEquals("bg_yielded", bgJob.await())
            assertTrue("Foreground arrival must fire onPreemptBackground while background blocks the single-thread executor", preempted.get())
            assertTrue("Background job must observe shouldYield() == true after preemption", bgYieldObserved.get())
            assertTrue("Foreground job must finish cleanly on single-thread executor", fgCompleted.get())
            assertTrue("Coordinator must return idle after both jobs finish", coordinator.isIdle())
        } finally {
            singleThreadDispatcher.close()
            executor.shutdownNow()
        }
    }

    @Test
    fun unloadedEmbeddingGemmaFallsBackToKeywordsTokensAndNormalizesCosine() = runBlocking {
        assertFalse("JVM test environment should report native EmbeddingGemma unloaded", LlmEngine.isNativeEmbeddingActive.value)

        // Default embedder = null must skip 256-dim hash embeddings and route via scoreByKeywords()
        val decision = LibrarianRouter.routeNote(
            title = "Car Insurance Renewal",
            body = "Check DMV registration, tax receipt, and utility bills."
        )
        assertTrue("Expected AutoRoute fallback, got $decision", decision is RouteDecision.AutoRoute)
        assertFalse("routeNote must use keyword fallback when native embedding is inactive", decision.usedEmbeddings)
        assertEquals(LibrarianRouter.FOLDER_LIFE_ADMIN, decision.topFolder)

        // Cluster detector with default embedder = null must fall back cleanly to tokenSimilarity()
        val clusterNotes = listOf(
            ProjectNoteRecord(
                fileName = "Espresso_Water_Chemistry_Guide.md",
                title = "Espresso Water Chemistry Guide",
                content = "espresso extraction water mineral recipe"
            ),
            ProjectNoteRecord(
                fileName = "Espresso_Mineral_Water_Recipe.md",
                title = "Espresso Mineral Water Recipe",
                content = "espresso extraction water mineral"
            ),
            ProjectNoteRecord(
                fileName = "Marathon_Training_Schedule.md",
                title = "Marathon Training Schedule",
                content = "aerobic recovery miles long run"
            )
        )
        val clusterProposal = LibrarianRouter.detectProjectClusterProposal(
            newNoteTitle = "Espresso Water Chemistry",
            newNoteBody = "espresso extraction water mineral recipe",
            existingNotes = clusterNotes
        )
        assertNotNull("Expected tokenSimilarity fallback to detect matching project cluster", clusterProposal)
        assertEquals("PROJECT_CLUSTER", clusterProposal!!.type)

        // RelevanceScorer embedding similarities must return emptyMap() when native EmbeddingGemma is unloaded
        val similarities = RelevanceScorer.computeEmbeddingSimilarities(
            phase = DayPhase.OFF_DAY_MORNING,
            signals = BoardLiveSignals(openActionCount = 2, isWorkday = false)
        )
        assertTrue("computeEmbeddingSimilarities should skip hash fallback when unloaded", similarities.isEmpty())

        // Normalized cosine similarity must normalize non-unit vectors accurately
        assertEquals(1.0f, RelevanceScorer.cosineSimilarity(listOf(3f, 4f), listOf(6f, 8f)), 1e-5f)
        assertEquals(0.0f, RelevanceScorer.cosineSimilarity(listOf(3f, 4f), listOf(-4f, 3f)), 1e-5f)
        assertEquals(0.0f, RelevanceScorer.cosineSimilarity(listOf(0f, 0f), listOf(1f, 2f)), 1e-5f)
    }

    @Test
    fun vaultUndoManagerRestoresPreMutationCalendarJsonAndTriggersRepositoryReload() {
        val vaultDir = tempFolder.newFolder("vault_undo_test")
        val calendarFile = File(vaultDir, "calendar_events.json")
        val codec = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

        val initialEvents = listOf(
            CalendarEventItem(
                id = "ev_initial",
                title = "Dental Checkup",
                date = "2026-12-20",
                startTime = "10:00 AM"
            )
        )
        val originalJson = codec.encodeToString(initialEvents)
        calendarFile.writeText(originalJson)

        val repo = VaultRepository(appContext = null, watchFiles = false)
        val reloadedCallbackFiles = Collections.synchronizedList(mutableListOf<File>())
        repo.onRestoredFilesReloaded = { files ->
            reloadedCallbackFiles.addAll(files)
        }

        // Capture snapshot BEFORE mutating calendar_events.json
        val snapId = VaultUndoManager.capture(listOf(calendarFile))
        assertTrue(snapId.isNotBlank())

        // Simulate post-capture ADD mutation
        val mutatedEvents = initialEvents + CalendarEventItem(
            id = "ev_added",
            title = "Team Sync",
            date = "2026-12-21",
            startTime = "02:00 PM"
        )
        calendarFile.writeText(codec.encodeToString(mutatedEvents))
        assertTrue(calendarFile.readText().contains("Team Sync"))

        // Execute undo and confirm file + repository StateFlow + callback all reflect pre-mutation state
        val (restoredOk, _) = VaultUndoManager.restore(snapId, repo)
        assertTrue("VaultUndoManager.restore should succeed", restoredOk)
        assertEquals(originalJson, calendarFile.readText())
        assertTrue(
            "reloadRestoredFiles callback should receive restored calendar_events.json",
            reloadedCallbackFiles.any { it.absolutePath == calendarFile.absolutePath }
        )
        assertEquals(listOf("Dental Checkup"), repo.calendarEvents.value.map { it.title })
    }
}
