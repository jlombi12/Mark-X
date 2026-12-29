package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.ui.dashboard.ASK_MARK_STARTER_CHIPS
import com.example.mark2.ui.dashboard.LibraryAddOnPack
import com.example.mark2.ui.dashboard.MarkBottomTab
import com.example.mark2.ui.dashboard.MarkMemoryEditor
import com.example.mark2.ui.dashboard.RememberedFactSource
import com.example.mark2.ui.dashboard.folderFriendlyLabel
import com.example.mark2.ui.dashboard.formatLibraryNoteTitle
import com.example.mark2.ui.dashboard.isSystemHiddenLibraryFile
import com.example.mark2.ui.dashboard.stripBracketFileTokensForDisplay
import com.example.mark2.ui.theme.MarkMotionTokens
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class Prompt3LiquidNavShellTest {

    @Test
    fun bottomNavDefinesExactThreeTabsInOrder() {
        assertEquals(
            listOf(MarkBottomTab.TODAY, MarkBottomTab.ASK_MARK, MarkBottomTab.LIBRARY),
            MarkBottomTab.tabs
        )
        assertEquals(listOf("Today", "Ask Mark", "Library"), MarkBottomTab.tabs.map { it.label })
        assertEquals(MarkBottomTab.TODAY, MarkBottomTab.fromIndex(0))
        assertEquals(MarkBottomTab.ASK_MARK, MarkBottomTab.fromIndex(1))
        assertEquals(MarkBottomTab.LIBRARY, MarkBottomTab.fromIndex(2))
        assertEquals(MarkBottomTab.TODAY, MarkBottomTab.fromIndex(99))
    }

    @Test
    fun addOnPacksSurfaceOnlyWhenEnabledInSettings() {
        assertTrue(LibraryAddOnPack.enabledPacks(false, false, false).isEmpty())
        assertEquals(
            listOf(LibraryAddOnPack.KITCHEN),
            LibraryAddOnPack.enabledPacks(true, false, false)
        )
        assertEquals(
            listOf(LibraryAddOnPack.WELLNESS, LibraryAddOnPack.RESEARCH),
            LibraryAddOnPack.enabledPacks(false, true, true)
        )
        assertEquals(
            listOf(LibraryAddOnPack.KITCHEN, LibraryAddOnPack.WELLNESS, LibraryAddOnPack.RESEARCH),
            LibraryAddOnPack.enabledPacks(true, true, true)
        )
    }

    @Test
    fun liquidDropletMotionTokensAndStretchCurveMatchPhysicsSpec() {
        assertEquals(520, MarkMotionTokens.LIQUID_DROPLET_SLIDE_MS)
        assertEquals(1.12f, MarkMotionTokens.LIQUID_DROPLET_PEAK_SCALE_X, 0.0001f)
        assertEquals(0.88f, MarkMotionTokens.LIQUID_DROPLET_PEAK_SCALE_Y, 0.0001f)
        assertEquals(0.91f, MarkMotionTokens.LIQUID_TAB_PRESS_SCALE_Y, 0.0001f)

        val start = MarkMotionTokens.computeLiquidDropletStretch(0f)
        val mid = MarkMotionTokens.computeLiquidDropletStretch(0.5f)
        val end = MarkMotionTokens.computeLiquidDropletStretch(1f)
        assertEquals(1f, start.first, 0.0001f)
        assertEquals(1f, start.second, 0.0001f)
        assertEquals(1.12f, mid.first, 0.0001f)
        assertEquals(0.88f, mid.second, 0.0001f)
        assertEquals(1f, end.first, 0.0001f)
        assertEquals(1f, end.second, 0.0001f)

        val q1 = MarkMotionTokens.computeLiquidDropletStretch(0.25f)
        val q3 = MarkMotionTokens.computeLiquidDropletStretch(0.75f)
        assertEquals(q1.first, q3.first, 0.0001f)
        assertEquals(q1.second, q3.second, 0.0001f)
    }

    @Test
    fun memoryEditorParsesAppendsUpdatesAndDeletesCleanlyWhileSkippingPlaceholders() {
        val sample = """
            # Preferences

            ## Operational Preferences
            - Add recurring workflow, kitchen, scheduling, or communication preferences here.
            - Prefer oat milk in coffee
            - [2026-12-01] Keep Fridays open for rest
        """.trimIndent() + "\n"

        val parsed = MarkMemoryEditor.parseBulletFacts(
            markdown = sample,
            source = RememberedFactSource.PREFERENCE,
            categoryLabel = "Your preferences"
        )
        assertEquals(2, parsed.size)
        assertEquals("Prefer oat milk in coffee", parsed[0].text)
        assertEquals("Keep Fridays open for rest", parsed[1].text)

        val appended = MarkMemoryEditor.appendBulletFact(
            markdown = sample,
            newFact = "Walk every morning at 7am",
            defaultHeader = "# Preferences"
        )
        assertTrue(appended.contains("- Walk every morning at 7am"))
        assertTrue(appended.contains("- Prefer oat milk in coffee"))

        val updated = MarkMemoryEditor.updateBulletFactAtLine(
            markdown = sample,
            lineIndex = parsed[1].lineIndex,
            updatedFact = "Keep Friday evenings open for rest"
        )
        assertTrue(updated.contains("- [2026-12-01] Keep Friday evenings open for rest"))
        assertTrue(updated.contains("- Prefer oat milk in coffee"))

        val deleted = MarkMemoryEditor.deleteBulletFactAtLine(
            markdown = updated,
            lineIndex = parsed[0].lineIndex
        )
        assertFalse(deleted.contains("Prefer oat milk in coffee"))
        assertTrue(deleted.contains("Keep Friday evenings open for rest"))
    }

    @Test
    fun libraryHelpersHideSystemFilesAndFormatFriendlyTitles() {
        assertTrue(isSystemHiddenLibraryFile(File(MarkConfig.SOUL_FILE.name)))
        assertTrue(isSystemHiddenLibraryFile(File(MarkConfig.USER_INFO_FILE.name)))
        assertTrue(isSystemHiddenLibraryFile(File(MarkConfig.PREFERENCES_FILE.name)))
        assertTrue(isSystemHiddenLibraryFile(File("active_tasks.json")))
        assertTrue(isSystemHiddenLibraryFile(File(".hidden.md")))
        assertFalse(isSystemHiddenLibraryFile(File("Grocery_List.md")))
        assertFalse(isSystemHiddenLibraryFile(File("Weekend_Trip.md")))

        assertEquals("Grocery List", formatLibraryNoteTitle(File("Grocery_List.md")))
        assertEquals("Pantry & Home", formatLibraryNoteTitle(File("Household_Inventory.md")))
        assertEquals("Daily Schedule", formatLibraryNoteTitle(File("Work_Schedule.md")))
        assertEquals("Weekend Trip", formatLibraryNoteTitle(File("Weekend_Trip.md")))

        assertEquals("Inbox", folderFriendlyLabel("00_Inbox"))
        assertEquals("Ideas & Projects", folderFriendlyLabel("02_Ideas_Goals_Projects"))
        assertEquals("Reading & Recipes", folderFriendlyLabel("04_Library"))
        assertEquals(
            "Added 2 items to your list",
            stripBracketFileTokensForDisplay("Added 2 items to your list [FILE:Grocery_List.md]")
        )
    }

    @Test
    fun askMarkProvidesThreeExpectedStarterChips() {
        assertEquals(
            listOf(
                "Plan my day from a brain dump",
                "What did I save about...?",
                "Turn this into a checklist"
            ),
            ASK_MARK_STARTER_CHIPS.map { it.first }
        )
    }

    @Test
    fun touchedUiFilesRemoveLegacyEmojisFilenamesAndFocusClutter() {
        val dashboardFile = locateUiFile("DashboardScreen.kt")
        val drawerFile = locateUiFile("StationChatDrawer.kt")
        val brainVaultFile = locateUiFile("BrainVaultUI.kt")
        val todayFile = locateUiFile("TodayOverviewPane.kt")
        val dropFile = locateUiFile("TodayBrainDumpBar.kt")

        assertFalse(
            "DashboardScreen.kt must replace '⏹ Send' with a vector Stop icon",
            dashboardFile.readText(Charsets.UTF_8).contains("⏹ Send")
        )

        val noFilenameTargets = listOf(dashboardFile, drawerFile, brainVaultFile, todayFile, dropFile)
        val bannedFilenames = listOf("Mark_Soul.md", "User_Information.md")
        noFilenameTargets.forEach { file ->
            val content = file.readText(Charsets.UTF_8)
            bannedFilenames.forEach { name ->
                assertFalse(
                    "${file.name} must not leak raw filename literal '$name'",
                    content.contains(name, ignoreCase = true)
                )
            }
        }

        val todayText = todayFile.readText(Charsets.UTF_8)
        assertFalse(todayText.contains("Today's Focus", ignoreCase = true))

        listOf(todayFile, dropFile).forEach { file ->
            val content = file.readText(Charsets.UTF_8)
            assertFalse("${file.name} must not contain '1-TAP SAVE TO STAR FOLDER'", content.contains("1-TAP SAVE TO STAR FOLDER"))
            assertFalse("${file.name} must not contain '⚡ Auto'", content.contains("⚡ Auto"))
            assertFalse("${file.name} must not contain '📝 Note'", content.contains("📝 Note"))
        }
    }

    private fun locateUiFile(fileName: String): File {
        val rel = "main/java/com/example/mark2/ui/dashboard/$fileName"
        return listOf(File("src/$rel"), File("app/src/$rel")).first { it.exists() }
    }
}
