package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.ChoreRecurrencePreset
import com.example.mark2.data.DeskMetadataCodec
import com.example.mark2.data.DeskPillar
import com.example.mark2.data.DeskPillarsData
import com.example.mark2.data.OdysseusProject
import com.example.mark2.data.ProjectMilestone
import com.example.mark2.data.ProjectPinnedNoteRef
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultMarkdownListCodec
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultSatelliteStateStore
import com.example.mark2.domain.Planner
import com.example.mark2.ui.dashboard.isHiddenConsumerLibraryFolder
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class Pass7BDeskLibraryPlannerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun deletingAllDeskPillarsPersistsEmptyWithoutResurrectingFiller() = runBlocking {
        val vaultRoot = tempFolder.newFolder("DeskPillarsVault")
        val stateDir = File(vaultRoot, "10_System/state").apply { mkdirs() }
        val pillarsFile = File(stateDir, "desk_pillars.json")

        VaultSatelliteStateStore.writeState(
            file = pillarsFile,
            serializer = DeskPillarsData.serializer(),
            data = DeskPillarsData(
                pillars = listOf(
                    DeskPillar(id = "p_craft", title = "Craft", subtitle = "Ship weekly", accentKey = "violet"),
                    DeskPillar(id = "p_health", title = "Health", subtitle = "Train steadily", accentKey = "emerald")
                )
            )
        )

        val edited = VaultRepository.updateDeskPillarInFile(
            file = pillarsFile,
            pillarId = "p_craft",
            title = "Writing & Craft",
            subtitle = "Finish draft v1",
            accentKey = "amber"
        )
        assertEquals("Writing & Craft", edited.pillars.first { it.id == "p_craft" }.title)
        assertEquals("Finish draft v1", edited.pillars.first { it.id == "p_craft" }.subtitle)

        val afterFirstDelete = VaultRepository.deleteDeskPillarFromFile(pillarsFile, "p_craft")
        assertEquals(listOf("p_health"), afterFirstDelete.pillars.map { it.id })

        val afterLastDelete = VaultRepository.deleteDeskPillarFromFile(pillarsFile, "p_health")
        assertTrue(afterLastDelete.pillars.isEmpty())

        val reloaded = VaultRepository.loadDeskPillarsDataFromFile(pillarsFile)
        assertTrue("Reloading after deleting the last Pillar must stay empty with no filler", reloaded.pillars.isEmpty())
    }

    @Test
    fun pinnedNotePersistsAcrossNoteRenamesViaStableNoteIdAndFrontmatter() {
        val vaultRoot = tempFolder.newFolder("PinnedRenameVault")
        val libDir = File(vaultRoot, "04_Library").apply { mkdirs() }
        val original = File(libDir, "Draft_Plan.md").apply {
            writeText("# Draft Plan\nInitial outline for launch.\n")
        }

        val noteId = DeskMetadataCodec.tagNoteWithProject(original, "proj_launch")
        val project = OdysseusProject(
            id = "proj_launch",
            title = "Launch",
            folderSlug = "Launch",
            pinnedNotes = listOf(
                ProjectPinnedNoteRef(
                    noteId = noteId,
                    fallbackRelPath = "04_Library/Draft_Plan.md",
                    cachedTitle = "Draft Plan"
                )
            )
        )

        val beforeRename = DeskMetadataCodec.resolvePinnedNotesForProject(vaultRoot, project)
        assertEquals(1, beforeRename.size)
        assertEquals(noteId, beforeRename.first().noteId)
        assertEquals("Draft Plan", beforeRename.first().title)

        // Rename note on disk to simulate user rename
        val renamed = File(libDir, "Final_Strategy.md")
        assertTrue(original.renameTo(renamed))

        val afterRename = DeskMetadataCodec.resolvePinnedNotesForProject(vaultRoot, project)
        assertEquals(1, afterRename.size)
        assertEquals(noteId, afterRename.first().noteId)
        assertEquals("Final Strategy", afterRename.first().title)
        assertEquals("04_Library/Final_Strategy.md", afterRename.first().relativePath)
    }

    @Test
    fun odysseusBriefsFilterDynamicallyByActivePillarAndProject() {
        val vaultRoot = tempFolder.newFolder("BriefFilterVault")
        val libDir = File(vaultRoot, "04_Library").apply { mkdirs() }

        val pillarA = DeskPillar(id = "pil_a", title = "Energy", subtitle = "Home solar", accentKey = "amber")
        val proj1 = OdysseusProject(id = "proj_1", title = "Solar Roof", pillarId = "pil_a")
        val proj2 = OdysseusProject(id = "proj_2", title = "Essay Book", pillarId = "pil_b")

        val briefA = File(libDir, "Odysseus_Solar_Batteries.md").apply {
            writeText(
                """
                ---
                topic: Solar Batteries
                pillar_ids: [pil_a]
                pillar_titles: [Energy]
                project_ids: [proj_1]
                project_titles: [Solar Roof]
                tags: [odysseus, brief, energy]
                ---
                # Odysseus Brief: Solar Batteries
                """.trimIndent()
            )
        }
        val briefB = File(libDir, "Odysseus_Longform_Pacing.md").apply {
            writeText(
                """
                ---
                topic: Longform Pacing
                pillar_ids: [pil_b]
                pillar_titles: [Writing]
                project_ids: [proj_2]
                project_titles: [Essay Book]
                tags: [odysseus, brief, writing]
                ---
                # Odysseus Brief: Longform Pacing
                """.trimIndent()
            )
        }
        val briefGeneral = File(libDir, "Odysseus_General_News.md").apply {
            writeText("# Odysseus Brief: General News\n*Compiled: 2026-12-26 | Tags: #odysseus #brief*\n")
        }

        val allMeta = listOf(briefA, briefB, briefGeneral).map {
            DeskMetadataCodec.parseBriefMetadata(vaultRoot, it)
        }

        val allFilter = DeskMetadataCodec.filterBriefsForFocus(allMeta, null, null, listOf(proj1, proj2))
        assertEquals(3, allFilter.matching.size)
        assertTrue(allFilter.other.isEmpty())

        val pillarAFilter = DeskMetadataCodec.filterBriefsForFocus(allMeta, pillarA, null, listOf(proj1, proj2))
        assertEquals(listOf("Solar Batteries"), pillarAFilter.matching.map { it.topic })
        assertEquals(2, pillarAFilter.other.size)

        val proj2Filter = DeskMetadataCodec.filterBriefsForFocus(allMeta, pillarA, proj2, listOf(proj1, proj2))
        assertEquals(listOf("Longform Pacing"), proj2Filter.matching.map { it.topic })
        assertEquals(2, proj2Filter.other.size)
    }

    @Test
    fun markdownListCodecRoundTripsStoreSubgroupsAndArbitraryManualEditsSafely() {
        val raw = """
            ---
            mark_type: list
            ---
            # Groceries
            > Weekly household restock note — keep receipts!

            - [ ] Oat milk

            ## Trader Joe's
            - [ ] Sourdough
            - [x] Eggs

            ## Costco
            - [ ] Olive oil

            ## Amazon
            - [ ] Dishwasher pods

            Random manual prose line without brackets [unclosed
        """.trimIndent()

        val parsed = VaultMarkdownListCodec.parse(raw, "Groceries")
        assertEquals("Groceries", parsed.title)
        assertEquals(1, parsed.ungroupedItems.size)
        assertEquals(listOf("Trader Joe's", "Costco", "Amazon"), parsed.groupHeaders)
        assertEquals(4, parsed.openCount)
        assertEquals(5, parsed.totalCount)

        // Toggle "Sourdough"
        val sourdoughLine = parsed.groups.first { it.header == "Trader Joe's" }.items.first { it.text == "Sourdough" }.lineIndex
        val toggled = VaultMarkdownListCodec.toggleItemAtLine(raw, sourdoughLine)
        val afterToggle = VaultMarkdownListCodec.parse(toggled, "Groceries")
        assertEquals(3, afterToggle.openCount)
        assertTrue(toggled.contains("Random manual prose line without brackets [unclosed"))

        // Add item under Costco and add new Target section + item
        val withCostcoItem = VaultMarkdownListCodec.addItem(toggled, "Paper towels", "Costco")
        val withTargetGroup = VaultMarkdownListCodec.addGroupHeader(withCostcoItem, "Target")
        val withTargetItem = VaultMarkdownListCodec.addItem(withTargetGroup, "Hand soap", "Target")
        val finalParsed = VaultMarkdownListCodec.parse(withTargetItem, "Groceries")
        assertEquals(listOf("Trader Joe's", "Costco", "Amazon", "Target"), finalParsed.groupHeaders)
        assertEquals(2, finalParsed.groups.first { it.header == "Costco" }.items.size)
        assertEquals(1, finalParsed.groups.first { it.header == "Target" }.items.size)
        assertTrue(withTargetItem.contains("> Weekly household restock note — keep receipts!"))

        // Delete item safely
        val podsLine = finalParsed.groups.first { it.header == "Amazon" }.items.first().lineIndex
        val afterDelete = VaultMarkdownListCodec.deleteItemAtLine(withTargetItem, podsLine)
        assertEquals(0, VaultMarkdownListCodec.parse(afterDelete, "Groceries").groups.first { it.header == "Amazon" }.items.size)

        // Arbitrary/empty/malformed inputs never crash
        val emptyParsed = VaultMarkdownListCodec.parse("", "Fallback")
        assertEquals("Fallback", emptyParsed.title)
        assertEquals(0, emptyParsed.totalCount)
        val messy = VaultMarkdownListCodec.parse("---\nunclosed frontmatter\n- [z] not a box\n##   \n", "Messy")
        assertEquals("Messy", messy.title)
        assertEquals(0, messy.totalCount)
    }

    @Test
    fun choreMetadataAndHiddenConsumerFoldersBehaveDeterministically() {
        val legacy = json.decodeFromString<ChoreItem>("""{"title":"Vacuum","interval_count":1,"interval_unit":"Weeks"}""")
        assertFalse(legacy.isOutOfHouse())
        assertEquals("light", legacy.normalizedWeight())
        assertEquals(ChoreRecurrencePreset.WEEKLY, legacy.recurrencePreset())
        assertEquals("Weekly", legacy.recurrenceLabel())

        val biweekly = legacy.withRecurrence(ChoreRecurrencePreset.BIWEEKLY)
        assertEquals("Bi-weekly", biweekly.recurrenceLabel())
        assertEquals(2, biweekly.intervalCount)

        val monthly = legacy.withRecurrence(ChoreRecurrencePreset.MONTHLY)
        assertEquals("Monthly", monthly.recurrenceLabel())

        val every5 = legacy.withRecurrence(ChoreRecurrencePreset.EVERY_X_DAYS, customDays = 5)
        assertEquals("Every 5 days", every5.recurrenceLabel())
        assertEquals(5, every5.intervalCount)

        val errandHeavy = every5.copy(location = "OUT_OF_HOUSE", weight = "heavy")
        assertTrue(errandHeavy.isOutOfHouse())
        assertEquals("heavy", errandHeavy.normalizedWeight())

        // Hidden internal/system folders filtered from consumer Notes chips
        assertTrue(isHiddenConsumerLibraryFolder("chat_attachments"))
        assertTrue(isHiddenConsumerLibraryFolder("chat attachments"))
        assertTrue(isHiddenConsumerLibraryFolder("mark-ui"))
        assertTrue(isHiddenConsumerLibraryFolder("mark_ui"))
        assertTrue(isHiddenConsumerLibraryFolder("10_System"))
        assertTrue(isHiddenConsumerLibraryFolder("sessions"))
        assertTrue(isHiddenConsumerLibraryFolder("models"))
        assertTrue(isHiddenConsumerLibraryFolder(".artifacts"))

        // User-facing folders stay visible
        assertFalse(isHiddenConsumerLibraryFolder(MarkConfig.INBOX_DIR.name))
        assertFalse(isHiddenConsumerLibraryFolder(MarkConfig.FOLDER_PROJECTS.name))
        assertFalse(isHiddenConsumerLibraryFolder(MarkConfig.FOLDER_LIFE_ADMIN.name))
        assertFalse(isHiddenConsumerLibraryFolder(MarkConfig.FOLDER_LIBRARY.name))
        assertFalse(isHiddenConsumerLibraryFolder(MarkConfig.FOLDER_WORK.name))
    }

    @Test
    fun weekendActionBandwidthScoringAppliesWeightsDaySplittingFinishLineBonusAndTradeOff() {
        assertEquals(2, Planner.weightToPoints("light"))
        assertEquals(4, Planner.weightToPoints("medium"))
        assertEquals(6, Planner.weightToPoints("heavy"))

        val today = LocalDate.of(2026, 12, 25) // Fri -> Sat Dec 26 & Sun Dec 27 are off-days
        val schedule = mapOf(
            "Mon" to "9am-5pm", "Tue" to "9am-5pm", "Wed" to "9am-5pm",
            "Thu" to "9am-5pm", "Fri" to "9am-5pm", "Sat" to "Off", "Sun" to "Off"
        )
        val chores = listOf(
            ChoreItem(title = "Dry Cleaning", assignedDay = "Weekend", location = "OUT_OF_HOUSE", weight = "light"),
            ChoreItem(title = "Vacuum Floors", assignedDay = "Weekend", location = "IN_HOUSE", weight = "medium")
        )
        val finishingProject = OdysseusProject(
            id = "proj_finish",
            title = "Tax Folder",
            status = "ACTIVE",
            effortWeight = "medium",
            milestones = listOf(
                ProjectMilestone(id = "m1", text = "Gather W2", completed = true),
                ProjectMilestone(id = "m2", text = "Upload PDFs", completed = true),
                ProjectMilestone(id = "m3", text = "Submit return", completed = false)
            )
        )
        val midProject = OdysseusProject(
            id = "proj_mid",
            title = "Garden Plan",
            status = "ACTIVE",
            effortWeight = "medium",
            milestones = listOf(
                ProjectMilestone(id = "g1", text = "Sketch beds", completed = true),
                ProjectMilestone(id = "g2", text = "Buy lumber", completed = false),
                ProjectMilestone(id = "g3", text = "Build frame", completed = false),
                ProjectMilestone(id = "g4", text = "Plant seeds", completed = false)
            )
        )

        val plan = Planner.computeWeekendActionPlan(
            logicalToday = today,
            workSchedule = schedule,
            scheduleOverrides = emptyMap(),
            chores = chores,
            tasks = listOf(TaskItem(title = "Call Mom", assignedDay = "Sun", weight = "light")),
            projects = listOf(midProject, finishingProject),
            openGroceryCount = 4,
            nonWorkEventsByDate = mapOf("2026-12-26" to listOf(CalendarEventItem(title = "Lunch", date = "2026-12-26")))
        )

        assertEquals(2, plan.offDaySlots.size)
        val sat = plan.offDaySlots[0]
        val sun = plan.offDaySlots[1]

        // Day 1 batches out-of-house errands + grocery run; Day 2 batches in-house chores
        assertTrue(sat.includesGroceryRun)
        assertEquals(listOf("Dry Cleaning"), sat.chores.map { it.title })
        assertEquals(10, sat.capacity) // 12 - 2 (1 event)
        assertEquals(4, sat.committedLoad) // Dry Cleaning (2) + Grocery Run (2)
        assertEquals(6, sat.remainingBandwidth)

        assertFalse(sun.includesGroceryRun)
        assertEquals(listOf("Vacuum Floors"), sun.chores.map { it.title })
        assertEquals(12, sun.capacity)
        assertEquals(6, sun.committedLoad) // Vacuum (4) + Call Mom (2)
        assertEquals(6, sun.remainingBandwidth)

        // Finish-Line Bonus lifts Tax Folder over Garden Plan
        val topPush = checkNotNull(plan.topProjectPush)
        assertEquals("Tax Folder", topPush.title)
        assertTrue(topPush.isFinishLine)
        assertEquals(Planner.FINISH_LINE_BONUS, topPush.finishLineBonus)
        val tradeOff = checkNotNull(plan.tradeOffChoice)
        assertEquals("Tax Folder", tradeOff.primary.title)
        assertEquals("Garden Plan", tradeOff.alternative.title)

        // Exhausted bandwidth excludes Medium/Heavy projects cleanly
        val tightPlan = Planner.computeWeekendActionPlan(
            logicalToday = today,
            workSchedule = schedule,
            scheduleOverrides = emptyMap(),
            chores = listOf(
                ChoreItem(title = "Heavy Errand", assignedDay = "Sat", location = "OUT_OF_HOUSE", weight = "heavy"),
                ChoreItem(title = "Deep Clean", assignedDay = "Sun", location = "IN_HOUSE", weight = "heavy")
            ),
            tasks = listOf(
                TaskItem(title = "Move Boxes", assignedDay = "Sat", weight = "heavy"),
                TaskItem(title = "Paint Hallway", assignedDay = "Sun", weight = "heavy")
            ),
            projects = listOf(finishingProject),
            openGroceryCount = 3
        )
        assertNull(tightPlan.topProjectPush)
        assertFalse(tightPlan.rankedProjects.first().fitsRemainingBandwidth)
    }
}
