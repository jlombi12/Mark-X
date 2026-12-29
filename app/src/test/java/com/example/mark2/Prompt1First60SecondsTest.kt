package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.Tier0FastPath
import com.example.mark2.llm.ModelDownloadConfig
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.ui.theme.MarkMotionTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Prompt1First60SecondsTest {

    private val bannedConsumerJargon = Regex(
        """\b(llm|tokens|vault|soul|litertlm|deep lane|fast lane|firecrawl|tavily|exa|android keystore|shifts|workday shift)\b|work_schedule\.md|\.md\b""",
        RegexOption.IGNORE_CASE
    )

    @Test
    fun firstBrainDumpPreviewHandlesAllThreeExamplesWithZeroMutationsOrJargon() {
        val repo = VaultRepository(appContext = null, watchFiles = false)

        val rentAndMilk = Tier0FastPath.executeFirstBrainDump(
            rawInput = "Remind me to pay rent on the 1st and grab oat milk",
            repository = repo,
            isPreviewMode = true
        )
        assertNotNull(rentAndMilk)
        assertEquals(2, rentAndMilk!!.items.size)
        assertEquals("Reminder", rentAndMilk.items[0].categoryLabel)
        assertEquals("Pay rent on the 1st", rentAndMilk.items[0].detailText)
        assertEquals("Groceries", rentAndMilk.items[1].categoryLabel)
        assertEquals("Oat milk", rentAndMilk.items[1].detailText)
        assertTrue(repo.activeTasks.value.isEmpty())
        assertTrue(repo.groceries.value.isEmpty())

        val saturdayPlan = Tier0FastPath.executeFirstBrainDump(
            rawInput = "Plan a calm Saturday morning",
            repository = repo,
            isPreviewMode = true
        )
        assertNotNull(saturdayPlan)
        assertEquals(1, saturdayPlan!!.items.size)
        assertEquals("Saturday", saturdayPlan.items[0].categoryLabel)
        assertEquals("Calm Saturday morning", saturdayPlan.items[0].detailText)

        val keyMemory = Tier0FastPath.executeFirstBrainDump(
            rawInput = "Remember: spare key is in the kitchen drawer",
            repository = repo,
            isPreviewMode = true
        )
        assertNotNull(keyMemory)
        assertEquals(1, keyMemory!!.items.size)
        assertEquals("Saved Note", keyMemory.items[0].categoryLabel)
        assertEquals("Spare key is in the kitchen drawer", keyMemory.items[0].detailText)

        // Ensure zero AI or developer jargon leaks into receipt copy
        listOf(rentAndMilk, saturdayPlan, keyMemory).forEach { receipt ->
            assertFalse("Jargon in summary: ${receipt.summary}", bannedConsumerJargon.containsMatchIn(receipt.summary))
            receipt.items.forEach { item ->
                assertFalse("Jargon in category: ${item.categoryLabel}", bannedConsumerJargon.containsMatchIn(item.categoryLabel))
                assertFalse("Jargon in detail: ${item.detailText}", bannedConsumerJargon.containsMatchIn(item.detailText))
            }
        }
    }

    @Test
    fun modelDownloadProgressAndFreeSpaceCheckFormatPlainEnglish() {
        val onePointTwoGb = (1.2 * 1024 * 1024 * 1024).toLong()
        val fourPointOneGb = (4.1 * 1024 * 1024 * 1024).toLong()
        assertEquals("1.2 / 4.1 GB", ModelDownloadManager.formatBundleProgress(onePointTwoGb, fourPointOneGb))

        val smallDone = 120L * 1024L * 1024L
        val smallTotal = 450L * 1024L * 1024L
        assertEquals("120 / 450 MB", ModelDownloadManager.formatBundleProgress(smallDone, smallTotal))

        val lowSpace = ModelDownloadManager.evaluateFreeSpace(
            requiredBytes = fourPointOneGb,
            availableBytes = 2L * 1024L * 1024L * 1024L
        )
        assertFalse(lowSpace.ok)
        assertNotNull(lowSpace.userMessage)
        assertFalse(bannedConsumerJargon.containsMatchIn(lowSpace.userMessage!!))

        val ampleSpace = ModelDownloadManager.evaluateFreeSpace(
            requiredBytes = fourPointOneGb,
            availableBytes = 10L * 1024L * 1024L * 1024L
        )
        assertTrue(ampleSpace.ok)
        assertNull(ampleSpace.userMessage)
    }

    @Test
    fun modelDownloadConfigAlignsWithMarkConfigFilenames() {
        assertEquals(MarkConfig.DEFAULT_CHAT_MODEL, ModelDownloadConfig.CHAT_FILE_NAME)
        assertEquals(MarkConfig.PHONE_EMBED_MODEL, ModelDownloadConfig.EMBED_PHONE_FILE_NAME)
        assertEquals(MarkConfig.TABLET_EMBED_MODEL, ModelDownloadConfig.EMBED_TABLET_FILE_NAME)
        assertTrue(ModelDownloadConfig.directChatDownloadUrl().endsWith(MarkConfig.DEFAULT_CHAT_MODEL))
    }

    @Test
    fun motionTokensMatchPrecisionSpec() {
        assertEquals(0.968f, MarkMotionTokens.TACTILE_PRESSED_SCALE, 0.0001f)
        assertEquals(85, MarkMotionTokens.TACTILE_PRESS_IN_MS)
        assertEquals(90L, MarkMotionTokens.TACTILE_PRESS_FLOOR_MS)
        assertEquals(240, MarkMotionTokens.TACTILE_RELEASE_MS)
        assertEquals(30, MarkMotionTokens.STAGGER_STEP_MS)
    }

    @Test
    fun mainActivityRemovesLaunchPermissionsAndAllFilesRedirect() {
        val candidates = listOf(
            File("src/main/java/com/example/mark2/ui/MainActivity.kt"),
            File("app/src/main/java/com/example/mark2/ui/MainActivity.kt")
        )
        val mainActivity = candidates.firstOrNull { it.exists() && it.isFile }
        assertNotNull("MainActivity.kt must exist", mainActivity)
        val text = mainActivity!!.readText(Charsets.UTF_8)
        assertFalse(text.contains("ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION"))
        assertFalse(text.contains("MANAGE_EXTERNAL_STORAGE"))
        assertFalse(text.contains("requestOptionalPermissionsOnce"))
        assertFalse(text.contains("ACCESS_FINE_LOCATION"))
        assertFalse(text.contains("ACCESS_COARSE_LOCATION"))
        assertFalse(text.contains("POST_NOTIFICATIONS"))
    }
}
