package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.domain.BoardLiveSignals
import com.example.mark2.domain.DayPhase
import com.example.mark2.domain.LibrarianRouter
import com.example.mark2.domain.ProjectNoteRecord
import com.example.mark2.domain.RelevanceScorer
import com.example.mark2.domain.RelevanceStateData
import com.example.mark2.domain.RouteDecision
import com.example.mark2.domain.TodayCardId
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
import kotlin.math.exp

class Pass4RelevanceAndRoutingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun sevenDayDecayAndAntiJumpHysteresisKeepCardOrderStableUnderSmallDeltas() = runBlocking {
        val nowMs = 1_750_000_000_000L
        val sevenDaysMs = 7L * 86_400_000L
        val fourteenDaysMs = 14L * 86_400_000L

        // 1. Verify exact 7-day exponential decay curve exp(-ageDays / 7.0)
        assertEquals(1.0, RelevanceScorer.computeRecencyDecay(nowMs, nowMs), 1e-6)
        assertEquals(exp(-1.0), RelevanceScorer.computeRecencyDecay(nowMs - sevenDaysMs, nowMs), 1e-6)
        assertEquals(exp(-2.0), RelevanceScorer.computeRecencyDecay(nowMs - fourteenDaysMs, nowMs), 1e-6)
        assertEquals(0.0, RelevanceScorer.computeRecencyDecay(null, nowMs), 1e-6)

        // 2. Verify EmbeddingGemma similarity nudge is strictly capped <= 0.20
        assertEquals(0.20, RelevanceScorer.computeCappedEmbeddingNudge(1.0f), 1e-6)
        assertEquals(0.20, RelevanceScorer.computeCappedEmbeddingNudge(1.5f), 1e-6)
        assertEquals(0.10, RelevanceScorer.computeCappedEmbeddingNudge(0.5f), 1e-6)
        assertEquals(0.0, RelevanceScorer.computeCappedEmbeddingNudge(Float.NaN), 1e-6)

        // 3. Anti-jump hysteresis: small delta (< 0.15) MUST NOT swap existing order
        val baseline = listOf(TodayCardId.ACTIONS, TodayCardId.SCHEDULE, TodayCardId.MEALS)
        val smallDeltaScores = mapOf(
            TodayCardId.ACTIONS to 0.50,
            TodayCardId.SCHEDULE to 0.62, // +0.12 < 0.15 margin -> must stay behind ACTIONS
            TodayCardId.MEALS to 0.45
        )
        val stableOrder = RelevanceScorer.applyAntiJumpHysteresis(baseline, smallDeltaScores)
        assertEquals(baseline, stableOrder)

        // 4. Margin >= 0.15 promotes challenger smoothly to Spotlight
        val largeDeltaScores = mapOf(
            TodayCardId.ACTIONS to 0.50,
            TodayCardId.SCHEDULE to 0.66, // +0.16 >= 0.15 margin -> promotes cleanly
            TodayCardId.MEALS to 0.45
        )
        val promotedOrder = RelevanceScorer.applyAntiJumpHysteresis(baseline, largeDeltaScores)
        assertEquals(listOf(TodayCardId.SCHEDULE, TodayCardId.ACTIONS, TodayCardId.MEALS), promotedOrder)

        // 5. Full TodayBoardSnapshot + satellite state persistence check
        val stateFile = File(tempFolder.root, "10_System/state/relevance_state.json")
        RelevanceScorer.recordInteraction(TodayCardId.ACTIONS.name, nowMs = nowMs, file = stateFile)
        val loadedState = RelevanceScorer.loadState(stateFile)
        assertEquals(nowMs, loadedState.cardInteractions[TodayCardId.ACTIONS.name])

        val snapshot = RelevanceScorer.computeTodayBoardSnapshot(
            phase = DayPhase.PRE_SHIFT_RAMP,
            visibleCards = listOf(TodayCardId.ACTIONS, TodayCardId.SCHEDULE, TodayCardId.MEALS),
            signals = BoardLiveSignals(openActionCount = 0, todayEventCount = 2, isWorkday = true),
            state = RelevanceStateData(lastCardOrder = listOf(TodayCardId.MEALS.name, TodayCardId.SCHEDULE.name, TodayCardId.ACTIONS.name)),
            embeddingSimilarities = mapOf(TodayCardId.SCHEDULE to 0.9f),
            nowMs = nowMs
        )
        assertEquals(TodayCardId.SCHEDULE, snapshot.spotlightCardId)
        assertTrue(snapshot.reorderedFromPrevious)

        // Verify MarkConfig SSOT registration
        assertTrue(MarkConfig.canonicalSatelliteFiles().contains(MarkConfig.RELEVANCE_STATE_JSON))
    }

    @Test
    fun librarianRouterAutoRoutesOnWideMarginAndClarifiesWhenTopTwoMarginUnder008() = runBlocking {
        // Synthetic normalized 4D vectors (1 axis per canonical folder)
        val folderBasis = mapOf(
            LibrarianRouter.FOLDER_PROJECTS to listOf(1f, 0f, 0f, 0f),
            LibrarianRouter.FOLDER_LIFE_ADMIN to listOf(0f, 1f, 0f, 0f),
            LibrarianRouter.FOLDER_LIBRARY to listOf(0f, 0f, 1f, 0f),
            LibrarianRouter.FOLDER_WORK to listOf(0f, 0f, 0f, 1f)
        )

        // Case A: Clear margin (recipe note strongly aligned with 04_Library) -> AutoRoute
        val clearDecision = LibrarianRouter.routeNote(
            title = "Miso Glazed Eggplant",
            body = "Roast eggplant halves with white miso, mirin, sesame oil, and scallions.",
            embedder = { _, label ->
                folderBasis[label] ?: listOf(0.05f, 0.05f, 0.96f, 0.08f)
            }
        )
        assertTrue("Expected AutoRoute on wide margin, got $clearDecision", clearDecision is RouteDecision.AutoRoute)
        val auto = clearDecision as RouteDecision.AutoRoute
        assertEquals(LibrarianRouter.FOLDER_LIBRARY, auto.topFolder)
        assertTrue(auto.usedEmbeddings)
        assertTrue(auto.margin >= LibrarianRouter.AMBIGUITY_MARGIN)

        // Case B: Close margin between 04_Library and 05_Work (< 0.08f) -> Clarify
        val ambiguousDecision = LibrarianRouter.routeNote(
            title = "Catering Menu Prep Recipe",
            body = "Shift recipe scaling notes for the restaurant work menu.",
            embedder = { _, label ->
                folderBasis[label] ?: listOf(0.10f, 0.05f, 0.72f, 0.68f) // margin = 0.04 < 0.08
            }
        )
        assertTrue("Expected Clarify on margin < 0.08f, got $ambiguousDecision", ambiguousDecision is RouteDecision.Clarify)
        val clarify = ambiguousDecision as RouteDecision.Clarify
        assertEquals(LibrarianRouter.FOLDER_LIBRARY, clarify.topFolder)
        assertEquals(LibrarianRouter.FOLDER_WORK, clarify.runnerUpFolder)
        assertTrue(clarify.margin < LibrarianRouter.AMBIGUITY_MARGIN)
        assertTrue(clarify.prompt.contains("04_Library"))
        assertTrue(clarify.prompt.contains("05_Work"))

        // Case C: Graceful keyword fallback when embeddings return empty
        val fallbackDecision = LibrarianRouter.routeNote(
            title = "Car Insurance Renewal",
            body = "Check DMV registration, tax receipt, and utility bills.",
            embedder = { _, _ -> emptyList() }
        )
        assertTrue(fallbackDecision is RouteDecision.AutoRoute)
        assertEquals(LibrarianRouter.FOLDER_LIFE_ADMIN, fallbackDecision.topFolder)
        assertFalse(fallbackDecision.usedEmbeddings)
    }

    @Test
    fun projectClusterDetectionEmitsConsolidationProposalWhenTwoOrMoreNotesExceed078() = runBlocking {
        val existingNotes = listOf(
            ProjectNoteRecord(
                fileName = "Home_Espresso_PID_Mod.md",
                title = "Home Espresso PID Mod",
                content = "Temperature controller wiring and pressure profiling ideas for espresso machine."
            ),
            ProjectNoteRecord(
                fileName = "Espresso_Grinder_Burr_Comparison.md",
                title = "Espresso Grinder Burr Comparison",
                content = "Comparing flat burrs vs conical burrs for light-roast espresso extraction."
            ),
            ProjectNoteRecord(
                fileName = "Marathon_Pacing_Notes.md",
                title = "Marathon Pacing Notes",
                content = "Zone 2 long run progression and fueling strategy."
            )
        )

        // Embedder giving >= 0.85 similarity for espresso cluster and ~0.05 for marathon note
        val clusterEmbedder: suspend (String, String) -> List<Float> = { text, _ ->
            if (text.contains("espresso", ignoreCase = true) || text.contains("coffee", ignoreCase = true)) {
                listOf(0.95f, 0.31f, 0f)
            } else {
                listOf(0.05f, 0.05f, 0.99f)
            }
        }

        val proposal = LibrarianRouter.detectProjectClusterProposal(
            newNoteTitle = "Espresso Water Chemistry Notes",
            newNoteBody = "Mineral balance and espresso extraction clarity experiments.",
            existingNotes = existingNotes,
            embedder = clusterEmbedder
        )
        assertNotNull("Expected cluster ProposalItem when >= 2 notes exceed 0.78f similarity", proposal)
        assertEquals("PROJECT_CLUSTER", proposal!!.type)
        assertTrue(proposal.content.contains("02_Ideas_Goals_Projects"))
        assertTrue(proposal.params["related_files"]!!.contains("Home_Espresso_PID_Mod.md"))
        assertTrue(proposal.params["related_files"]!!.contains("Espresso_Grinder_Burr_Comparison.md"))

        // When only 1 note matches (< 2), must NOT emit a premature cluster proposal
        val singleMatchProposal = LibrarianRouter.detectProjectClusterProposal(
            newNoteTitle = "Half Marathon Recovery Plan",
            newNoteBody = "Easy aerobic miles and marathon tapering schedule.",
            existingNotes = existingNotes,
            embedder = clusterEmbedder
        )
        assertNull("Should not emit cluster proposal when fewer than 2 notes exceed 0.78f", singleMatchProposal)
    }
}
