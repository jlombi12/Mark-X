package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.agent.skills.ToolId
import com.example.mark2.domain.agent.skills.ToolPreRouter
import com.example.mark2.domain.agent.skills.ToolTurnTracker
import com.example.mark2.domain.agent.skills.ToolTurnVerifier
import com.example.mark2.llm.LlmEngine
import com.example.mark2.ui.dashboard.ChatViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AskMarkVoiceAndGroceryFixTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        MarkConfig.setVaultRootForTesting(null)
    }

    @Test
    fun voiceTurnsBypassCasualChatAndBindDirectWriteToolsWithoutDispatchTicket() {
        val mainVoice = ToolPreRouter.route(
            userPrompt = "",
            station = MarkStation.MAIN,
            hasAttachment = false,
            hasAudio = true
        )
        assertFalse("Captionless voice turn must not classify as casual_chat", mainVoice.isCasualChat)
        assertEquals("voice_default", mainVoice.reason)
        assertTrue(
            "Expected 3..6 tools on MAIN voice turn, got ${mainVoice.selectedTools}",
            mainVoice.selectedTools.size in ToolPreRouter.MIN_ROUTED_TOOLS..ToolPreRouter.MAX_ROUTED_TOOLS
        )
        assertTrue(
            "MAIN voice turn must bind UPDATE_GROCERY_LIST",
            mainVoice.selectedTools.contains(ToolId.UPDATE_GROCERY_LIST)
        )
        assertTrue(
            "MAIN voice turn must bind MANAGE_TASK",
            mainVoice.selectedTools.contains(ToolId.MANAGE_TASK)
        )
        assertTrue(
            "MAIN voice turn must bind MANAGE_CALENDAR",
            mainVoice.selectedTools.contains(ToolId.MANAGE_CALENDAR)
        )
        assertFalse(
            "MAIN voice turn must never bind dead DISPATCH_TICKET",
            mainVoice.selectedTools.contains(ToolId.DISPATCH_TICKET)
        )

        // Specialist stations bind all domain tools (4..6) for captionless voice so UPDATE_GROCERY_LIST is never dropped
        val kitchenVoice = ToolPreRouter.route(
            userPrompt = "",
            station = MarkStation.SOUS_CHEF,
            hasAttachment = false,
            hasAudio = true
        )
        assertFalse(kitchenVoice.isCasualChat)
        assertTrue(kitchenVoice.selectedTools.contains(ToolId.UPDATE_GROCERY_LIST))
        assertTrue(kitchenVoice.selectedTools.contains(ToolId.UPDATE_MEAL_PLAN))

        // Text-only blank or casual prompts still classify as casual chat with 0 tools
        val blankText = ToolPreRouter.route("", MarkStation.MAIN, hasAttachment = false, hasAudio = false)
        assertTrue(blankText.isCasualChat)
        assertTrue(blankText.selectedTools.isEmpty())

        // Direct voice flag is tracked without silently bypassing destructive/web intent guards
        val tracker = ToolTurnTracker(MarkStation.MAIN)
        tracker.resetForNewTurn(SituationCompiler.PointerIndex(), userPrompt = "", isDirectVoiceTurn = true)
        assertTrue(tracker.isDirectVoiceTurn)
        assertFalse(ToolTurnVerifier.hasDirectDestructiveIntent(tracker.activeUserPrompt))
        assertFalse(ToolTurnVerifier.hasDirectWebOrResearchIntent(tracker.activeUserPrompt))
    }

    @Test
    fun chatViewModelFcParseAndVoiceRetryHelpersBehaveAccurately() {
        assertFalse(
            "Status Code: 3 without bound tools must not trigger FC parse recovery",
            ChatViewModel.isFcParseError("[Stream interrupted: Status Code: 3 INVALID_ARGUMENT]", hasBoundTools = false)
        )
        assertTrue(
            "Status Code: 3 with bound tools still triggers FC parse recovery",
            ChatViewModel.isFcParseError("[Stream interrupted: Status Code: 3 INVALID_ARGUMENT]", hasBoundTools = true)
        )
        assertTrue(
            ChatViewModel.isFcParseError("Failed to parse FC tool calls", hasBoundTools = false)
        )

        assertTrue(ChatViewModel.isVoiceRetryFollowUp("try again"))
        assertTrue(ChatViewModel.isVoiceRetryFollowUp("Please try that again!"))
        assertTrue(ChatViewModel.isVoiceRetryFollowUp("retry"))
        assertTrue(ChatViewModel.isVoiceRetryFollowUp("one more time"))
        assertFalse(ChatViewModel.isVoiceRetryFollowUp("add eggs to the grocery list"))
        assertFalse(ChatViewModel.isVoiceRetryFollowUp("try again tomorrow at 5pm to call dentist"))
    }

    @Test
    fun llmEngineAudioTokenEstimationAndWarmPoolEvictionAccountForWavDuration() {
        assertEquals(0, LlmEngine.estimateAudioTokensFromWav(null))
        assertEquals(0, LlmEngine.estimateAudioTokensFromWav(ByteArray(0)))
        assertEquals(0, LlmEngine.estimateAudioTokensFromWav(ByteArray(44)))

        val oneSecWav = ByteArray(44 + 32_000)
        assertEquals(25, LlmEngine.estimateAudioTokensFromWav(oneSecWav))

        val seventeenSecWav = ByteArray(44 + (17 * 32_000))
        assertEquals(425, LlmEngine.estimateAudioTokensFromWav(seventeenSecWav))

        assertTrue(
            "Warm pool near cap + 17s audio must evict before reusing stale KV",
            LlmEngine.shouldEvictWarmPoolForTokens(poolEstimatedTokens = 2000, incomingAudioTokens = 425)
        )
        assertFalse(
            LlmEngine.shouldEvictWarmPoolForTokens(poolEstimatedTokens = 1200, incomingAudioTokens = 425)
        )
    }

    @Test
    fun phantomClaimGuardCatchesPresentProgressiveAndBarePastClaimsWithoutBreakingOffers() {
        val phantomReplies = listOf(
            "Adding eggs to the grocery list now.",
            "Adding eggs to the grocery list.",
            "I'm adding eggs to your grocery list.",
            "I am saving that note now.",
            "Updating your calendar for Friday.",
            "Scheduling dentist appointment for Friday.",
            "Added eggs to the grocery list.",
            "Done — added eggs to your grocery list.",
            "I've added oat milk to your grocery list."
        )
        phantomReplies.forEach { reply ->
            assertTrue(
                "Expected phantom claim detection for: \"$reply\"",
                ToolTurnVerifier.detectPhantomClaim(reply)
            )
        }

        val honestReplies = listOf(
            "I couldn't add eggs because the list was unavailable.",
            "Would you like me to add eggs to your grocery list?",
            "Should I save that note to your library?",
            "I can't update your calendar right now.",
            "What are you thinking of adding for dinner?"
        )
        honestReplies.forEach { reply ->
            assertFalse(
                "Did not expect phantom claim detection for honest reply: \"$reply\"",
                ToolTurnVerifier.detectPhantomClaim(reply)
            )
        }
    }

    @Test
    fun groceryAliasesResolveToCanonicalGroceryListMdAndDoNotAutoMergeLegacyGroceriesMd() {
        val vaultDir = tempFolder.newFolder("vault_grocery_ssot")
        MarkConfig.setVaultRootForTesting(vaultDir)
        MarkConfig.ensureDirectoriesExist()
        val repo = VaultRepository(appContext = null, watchFiles = false)

        // Pre-existing legacy Groceries.md must remain untouched (no auto-merge)
        val legacyFile = File(vaultDir, "Groceries.md")
        val legacyContent = "# Groceries\n\n- [ ] Legacy item\n"
        VaultFileStore.atomicWriteText(legacyFile, legacyContent, allowShrinkToEmpty = true)

        val firstCreate = repo.createOrOpenVaultList("Groceries")
        assertNotNull(firstCreate)
        assertEquals(MarkConfig.GROCERY_FILE.canonicalPath, firstCreate!!.file.canonicalPath)
        assertFalse(firstCreate.alreadyExisted)
        assertEquals("Grocery List", firstCreate.displayTitle)
        assertTrue(MarkConfig.GROCERY_FILE.exists())

        // Write via canonical grocery path and verify subsequent alias calls reuse without overwriting
        repo.addGroceryItemDirectly("Eggs", "")
        val aliases = listOf("groceries", "Grocery", "Grocery List", "my groceries")
        aliases.forEach { alias ->
            val reopened = repo.createOrOpenVaultList(alias)
            assertNotNull("Expected canonical Grocery_List.md for alias '$alias'", reopened)
            assertEquals(MarkConfig.GROCERY_FILE.canonicalPath, reopened!!.file.canonicalPath)
            assertTrue("Expected alreadyExisted=true for alias '$alias'", reopened.alreadyExisted)
            assertEquals("Grocery List", reopened.displayTitle)
        }

        val canonicalRaw = VaultFileStore.readTextSafe(MarkConfig.GROCERY_FILE)
        assertTrue("Canonical Grocery_List.md must retain Eggs", canonicalRaw.contains("Eggs"))
        assertFalse("Legacy Groceries.md items must not be auto-merged", canonicalRaw.contains("Legacy item"))
        assertEquals(legacyContent, VaultFileStore.readTextSafe(legacyFile))

        // Non-grocery custom lists still create their own file
        val packing = repo.createOrOpenVaultList("Packing")
        assertNotNull(packing)
        assertEquals("Packing.md", packing!!.file.name)
        assertFalse(packing.alreadyExisted)
    }
}
