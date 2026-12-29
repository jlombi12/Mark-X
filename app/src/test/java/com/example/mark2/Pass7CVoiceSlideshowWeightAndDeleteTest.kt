package com.example.mark2

import com.example.mark2.data.BriefTagMetadata
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.DeskMetadataCodec
import com.example.mark2.data.DeskPillar
import com.example.mark2.data.EffortWeightCodec
import com.example.mark2.data.MilestoneSubStep
import com.example.mark2.data.OdysseusProject
import com.example.mark2.data.ProjectCreatorSlide
import com.example.mark2.data.ProjectCreatorSlideshowEngine
import com.example.mark2.data.ProjectCreatorSlideshowState
import com.example.mark2.data.ProjectDeadline
import com.example.mark2.data.ProjectDetailTab
import com.example.mark2.data.ProjectMilestone
import com.example.mark2.data.ProjectPurposePreset
import com.example.mark2.data.ResolvedProjectNote
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.Planner
import com.example.mark2.llm.OfflineAudioRecorder
import com.example.mark2.ui.theme.DarkMarkColors
import com.example.mark2.ui.theme.LightMarkColors
import com.example.mark2.ui.theme.MarkGlassDefaults
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

class Pass7CVoiceSlideshowWeightAndDeleteTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun deletingVaultListRemovesFileSupportsUndoAndBlocksOutsideVault() {
        val vaultRoot = tempFolder.newFolder("ListDeleteVault")
        val strayList = File(vaultRoot, "2026-12-25.md").apply {
            writeText("# 2026-12-25\n- [ ] Accidental bullet\n")
        }
        val outsideFile = tempFolder.newFile("outside_secret.md").apply {
            writeText("# Outside\nDo not delete.\n")
        }

        val (deleted, backup) = VaultRepository.deleteVaultListFile(vaultRoot, strayList)
        assertTrue(deleted)
        assertFalse(strayList.exists())
        assertTrue(backup.orEmpty().contains("Accidental bullet"))

        // Undo restores the exact deleted content
        strayList.writeText(backup.orEmpty())
        assertTrue(strayList.exists())
        assertTrue(strayList.readText().contains("Accidental bullet"))

        // Path traversal / outside-vault delete must be refused
        val (outsideDeleted, outsideBackup) = VaultRepository.deleteVaultListFile(vaultRoot, outsideFile)
        assertFalse(outsideDeleted)
        assertNull(outsideBackup)
        assertTrue(outsideFile.exists())
    }

    @Test
    fun deletingChoreDirectlyPersistsUpdatedRecurringChoresJson() {
        val choresFile = tempFolder.newFile("Recurring_Chores.json")
        val initial = listOf(
            ChoreItem(title = "Dry Cleaning", location = "OUT_OF_HOUSE").withWeightValue(2.4f),
            ChoreItem(title = "Vacuum Floors", location = "IN_HOUSE").withWeightValue(5.8f)
        )
        choresFile.writeText(json.encodeToString(ListSerializer(ChoreItem.serializer()), initial))

        val remaining = VaultRepository.deleteChoreFromFile(choresFile, "Vacuum Floors")
        assertEquals(1, remaining.size)
        assertEquals("Dry Cleaning", remaining.first().title)
        assertEquals(2.4f, remaining.first().resolvedWeightValue(), 0.001f)

        val reloaded = json.decodeFromString(ListSerializer(ChoreItem.serializer()), choresFile.readText())
        assertEquals(listOf("Dry Cleaning"), reloaded.map { it.title })
    }

    @Test
    fun continuousDecimalWeightsPersistAndMigrateLegacyLabelsBackwardsCompatibly() {
        // Legacy Light / Medium / Heavy JSON without weight_value migrates cleanly to 2.0 / 4.0 / 6.0
        val legacyJson = """
            [
              {"title": "Light Chore", "weight": "light"},
              {"title": "Medium Chore", "weight": "medium"},
              {"title": "Heavy Chore", "weight": "heavy"},
              {"title": "Precise Chore", "weight": "medium", "weight_value": 3.7}
            ]
        """.trimIndent()
        val chores = json.decodeFromString(ListSerializer(ChoreItem.serializer()), legacyJson)
        assertEquals(2.0f, chores[0].resolvedWeightValue(), 0.001f)
        assertEquals(4.0f, chores[1].resolvedWeightValue(), 0.001f)
        assertEquals(6.0f, chores[2].resolvedWeightValue(), 0.001f)
        assertEquals(3.7f, chores[3].resolvedWeightValue(), 0.001f)

        // Clamping & string-decimal parsing
        assertEquals(0.0f, EffortWeightCodec.clamp(-3.2f), 0.001f)
        assertEquals(10.0f, EffortWeightCodec.clamp(14.9f), 0.001f)
        assertEquals(6.4f, EffortWeightCodec.parseWeight("6.4"), 0.001f)

        // Milestone decimal weight round-trips through JSON
        val milestone = ProjectMilestone(id = "ms_1", text = "Replace pads", completed = false, weightValue = 6.4f)
        val encoded = json.encodeToString(ProjectMilestone.serializer(), milestone)
        val decoded = json.decodeFromString(ProjectMilestone.serializer(), encoded)
        assertEquals(6.4f, decoded.resolvedWeightValue(), 0.001f)
    }

    @Test
    fun plannerSumsExactDecimalWeightsInWeekendActionBandwidth() {
        val today = LocalDate.of(2026, 12, 25) // Fri -> Sat Dec 26 & Sun Dec 27 off-days
        val schedule = mapOf(
            "Mon" to "9am-5pm", "Tue" to "9am-5pm", "Wed" to "9am-5pm",
            "Thu" to "9am-5pm", "Fri" to "9am-5pm", "Sat" to "Off", "Sun" to "Off"
        )
        // Sat capacity = 10 (12 - 2 for 1 event).
        // Sat load = Dry Cleaning (3.7) + Grocery Run (2.0) = 5.7 -> remaining = 4.3
        // Sun capacity = 12. Load = Deep Clean (8.2) -> remaining = 3.8
        val chores = listOf(
            ChoreItem(title = "Dry Cleaning", assignedDay = "Sat", location = "OUT_OF_HOUSE").withWeightValue(3.7f),
            ChoreItem(title = "Deep Clean", assignedDay = "Sun", location = "IN_HOUSE").withWeightValue(8.2f)
        )
        val fitsProject = OdysseusProject(
            id = "proj_fits",
            title = "Brake Pads",
            status = "ACTIVE",
            milestones = listOf(
                ProjectMilestone(id = "m1", text = "Swap front pads", completed = false, weightValue = 4.2f)
            )
        )
        val tooHeavyProject = OdysseusProject(
            id = "proj_heavy",
            title = "Garage Epoxy",
            status = "ACTIVE",
            milestones = listOf(
                ProjectMilestone(id = "m2", text = "Grind concrete", completed = false, weightValue = 4.4f)
            )
        )

        val plan = Planner.computeWeekendActionPlan(
            logicalToday = today,
            workSchedule = schedule,
            scheduleOverrides = emptyMap(),
            chores = chores,
            tasks = emptyList(),
            projects = listOf(tooHeavyProject, fitsProject),
            openGroceryCount = 3,
            nonWorkEventsByDate = mapOf("2026-12-26" to listOf(CalendarEventItem(title = "Brunch", date = "2026-12-26")))
        )

        val sat = plan.offDaySlots[0]
        val sun = plan.offDaySlots[1]
        assertEquals(5.7, sat.committedLoadDecimal, 0.01)
        assertEquals(4.3, sat.remainingBandwidthDecimal, 0.01)
        assertEquals(8.2, sun.committedLoadDecimal, 0.01)
        assertEquals(3.8, sun.remainingBandwidthDecimal, 0.01)

        // 4.2 fits inside Sat's 4.3 remaining bandwidth; 4.4 does not fit in 4.3 or 3.8
        val topPush = checkNotNull(plan.topProjectPush)
        assertEquals("Brake Pads", topPush.title)
        assertEquals(4.2, topPush.effortCostDecimal, 0.01)
        assertTrue(topPush.fitsRemainingBandwidth)

        val heavyCandidate = plan.rankedProjects.first { it.projectId == "proj_heavy" }
        assertEquals(4.4, heavyCandidate.effortCostDecimal, 0.01)
        assertFalse(heavyCandidate.fitsRemainingBandwidth)
    }

    @Test
    fun newProjectSlideshowStateMachineHandlesFourSlidesOfflineFallbackAndPurposeMapping() {
        assertEquals(4, ProjectCreatorSlide.entries.size)
        assertEquals("What's this project about?", ProjectCreatorSlide.ABOUT.question)
        assertEquals("What are the key steps to finish this?", ProjectCreatorSlide.STEPS.question)
        assertEquals("Why are you doing this?", ProjectCreatorSlide.WHY.question)
        assertEquals("Pin anything you already have, or set any deadlines?", ProjectCreatorSlide.PIN_AND_DEADLINES.question)

        // Offline fallback when model isn't loaded condenses About deterministically
        val (offlinePair, usedFallback) = ProjectCreatorSlideshowEngine.parseCondensedAboutFromAi(
            aiResponse = null,
            fallbackRawInput = "I need to replace my car's front brake pads and bleed the lines this weekend."
        )
        assertTrue(usedFallback)
        assertTrue(offlinePair.first.isNotBlank())
        assertTrue(offlinePair.first.length <= 56)
        assertTrue(offlinePair.second.contains("brake pads", ignoreCase = true))

        // Valid AI JSON parses cleanly with usedFallback = false
        val (aiPair, aiFallback) = ProjectCreatorSlideshowEngine.parseCondensedAboutFromAi(
            aiResponse = """{"title": "Front Brake Service", "summary": "Replace front brake pads and flush fluid."}""",
            fallbackRawInput = "replace brakes"
        )
        assertFalse(aiFallback)
        assertEquals("Front Brake Service", aiPair.first)
        assertEquals("Replace front brake pads and flush fluid.", aiPair.second)

        // Slide 2: milestones parsing
        val steps = ProjectCreatorSlideshowEngine.parseMilestonesDeterministic(
            "Order OEM brake pads, then lift front axle, and then bed in new pads"
        )
        assertEquals(3, steps.size)
        assertEquals("Order OEM brake pads", steps[0].text)

        // Slide 3: purpose-to-pillar mapping covers all 5 presets
        assertEquals(
            listOf("Make money", "Learn a skill", "Fun", "Side work", "Life admin"),
            ProjectPurposePreset.entries.map { it.label }
        )
        val existingPillars = listOf(
            DeskPillar(id = "pil_admin", title = "Home & Life Admin", subtitle = "Car and house upkeep", accentKey = "amber")
        )
        val (matchedPillar, inferredPurpose) = ProjectCreatorSlideshowEngine.matchOrSuggestPillar(
            purpose = null,
            rawInput = "Life admin car repair",
            existingPillars = existingPillars
        )
        assertEquals(ProjectPurposePreset.LIFE_ADMIN, inferredPurpose)
        assertEquals("pil_admin", matchedPillar?.id)

        // Walk all 4 slides and build project with deadlines
        var draft = ProjectCreatorSlideshowState(
            rawAboutInput = "replace front brakes",
            title = aiPair.first,
            summary = aiPair.second
        )
        assertTrue(draft.canAdvance)
        draft = draft.nextSlide()
        assertEquals(ProjectCreatorSlide.STEPS, draft.currentSlide)
        draft = draft.copy(milestones = steps).nextSlide()
        assertEquals(ProjectCreatorSlide.WHY, draft.currentSlide)
        draft = draft.copy(selectedPurpose = ProjectPurposePreset.LIFE_ADMIN, selectedPillarId = "pil_admin").nextSlide()
        assertEquals(ProjectCreatorSlide.PIN_AND_DEADLINES, draft.currentSlide)

        val deadline = ProjectDeadline(label = "Safety inspection", dateIso = "2026-12-31")
        draft = draft.copy(deadlines = listOf(deadline))
        val built = ProjectCreatorSlideshowEngine.buildProjectFromDraft(draft, resolvedPillarId = "pil_admin")
        assertEquals("Front Brake Service", built.title)
        assertEquals("pil_admin", built.pillarId)
        assertEquals(3, built.milestones.size)
        assertEquals(1, built.deadlines.size)
        assertEquals("Safety inspection", built.deadlines.first().label)
    }

    @Test
    fun voiceCaptureTrackerEnforces25SecondCapAnd2SecondSilenceAutoStop() {
        assertEquals(25, OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS)
        assertTrue(OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS < OfflineAudioRecorder.MAX_RECORDING_SECONDS)
        assertEquals(25, ProjectCreatorSlideshowEngine.clampRecordingCapSeconds(45))

        // Silence auto-stop fires cleanly after ~2s pause following speech
        val silenceTracker = OfflineAudioRecorder.SilenceAndCapTracker(
            maxDurationSeconds = OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS,
            silenceAutoStopMs = OfflineAudioRecorder.DEFAULT_SILENCE_AUTO_STOP_MS
        )
        assertEquals(OfflineAudioRecorder.CaptureStopReason.NONE, silenceTracker.evaluate(nowMs = 0L, amplitude = 0.25f))
        assertTrue(silenceTracker.hasDetectedSpeech)
        assertEquals(OfflineAudioRecorder.CaptureStopReason.NONE, silenceTracker.evaluate(nowMs = 1_500L, amplitude = 0.005f))
        assertEquals(OfflineAudioRecorder.CaptureStopReason.SILENCE_AUTO_STOP, silenceTracker.evaluate(nowMs = 2_050L, amplitude = 0.005f))

        // Continuous speech stops strictly at 25s cap (inside Gemma 4 E4B's 30s audio window)
        val capTracker = OfflineAudioRecorder.SilenceAndCapTracker(
            maxDurationSeconds = OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS,
            silenceAutoStopMs = OfflineAudioRecorder.DEFAULT_SILENCE_AUTO_STOP_MS
        )
        assertEquals(OfflineAudioRecorder.CaptureStopReason.NONE, capTracker.evaluate(nowMs = 0L, amplitude = 0.30f))
        assertEquals(OfflineAudioRecorder.CaptureStopReason.NONE, capTracker.evaluate(nowMs = 24_500L, amplitude = 0.30f))
        assertEquals(OfflineAudioRecorder.CaptureStopReason.MAX_DURATION_CAP, capTracker.evaluate(nowMs = 25_000L, amplitude = 0.30f))
    }

    @Test
    fun projectDetailUsesThreeBubbleTabsUnifiedBillboardAndStrongerGlassContrast() {
        assertEquals(
            listOf("Steps", "Billboard", "Ask Mark"),
            ProjectDetailTab.entries.map { it.label }
        )

        val vaultRoot = tempFolder.newFolder("ProjectContextVault")
        val noteFile = File(vaultRoot, "Parts_List.md").apply {
            writeText("# Parts List\nCeramic front pads + DOT 4 brake fluid.\n")
        }
        val briefFile = File(vaultRoot, "Odysseus_Brake_Guide.md").apply {
            writeText("# Brake Guide\nTorque specs and bedding procedure.\n")
        }
        val project = OdysseusProject(
            id = "proj_brakes",
            title = "Front Brake Service",
            summary = "Swap pads and flush fluid before inspection.",
            milestones = listOf(
                ProjectMilestone(id = "s1", text = "Order pads", completed = false, weightValue = 2.3f)
            ),
            deadlines = listOf(
                ProjectDeadline(id = "d1", label = "State Inspection", dateIso = "2026-12-31")
            )
        )
        val pinned = listOf(
            ResolvedProjectNote("n1", noteFile, "Parts List", "Parts_List.md", noteFile.lastModified())
        )
        val briefs = listOf(
            BriefTagMetadata(
                file = briefFile,
                relativePath = "04_Library/Odysseus_Brake_Guide.md",
                title = "Odysseus Brake Guide",
                topic = "Brake maintenance",
                projectIds = listOf("proj_brakes"),
                projectTitles = listOf("Front Brake Service"),
                pillarIds = emptyList(),
                pillarTitles = emptyList(),
                tags = emptyList(),
                lastModifiedMs = briefFile.lastModified()
            )
        )

        val ctx = DeskMetadataCodec.buildProjectAskMarkContext(
            project = project,
            pillar = DeskPillar("p1", "Life Admin", "Keep things running", "amber"),
            pinnedNotes = pinned,
            relatedBriefs = briefs
        )
        assertTrue(ctx.contains("Front Brake Service"))
        assertTrue(ctx.contains("State Inspection (Due 2026-12-31)"))
        assertTrue(ctx.contains("[2.3 · ~15m est.]"))
        assertTrue(ctx.contains("Parts List"))
        assertTrue(ctx.contains("Odysseus Brake Guide"))

        // Stronger glass contrast & Main Focus wording checks
        assertTrue(MarkGlassDefaults.DARK_BLUR_TINT_ALPHA >= 0.65f)
        assertTrue(MarkGlassDefaults.LIGHT_BLUR_TINT_ALPHA >= 0.72f)
        assertTrue(MarkGlassDefaults.DEFAULT_BLUR_RADIUS_DP >= 26f)
        assertTrue(DarkMarkColors.meniscusTop.alpha >= 0.50f)
        assertTrue(LightMarkColors.glassCard.alpha >= 0.75f)

        val deskVisuals = locateMainFile("ui/dashboard/DeskWorkspaceVisuals.kt").readText(Charsets.UTF_8)
        assertTrue("Desk Bento must use Main Focus wording", deskVisuals.contains("Main Focus"))
        assertFalse("Legacy Hero Project wording must be removed", deskVisuals.contains("Hero Project"))
        assertFalse("Legacy Optional Trackers heading must be replaced", deskVisuals.contains("Optional Trackers"))
        assertNotNull(ProjectDetailTab.BILLBOARD)
    }

    @Test
    fun milestoneChaptersSupportInlineSubStepsAndBackwardsCompatibleJson() {
        // Legacy flat milestone JSON (no sub_steps or weight_confirmed fields)
        val legacyMilestoneJson = """{"id":"m_old","text":"Order hardware","completed":false,"weight_value":2.5}"""
        val decodedLegacy = json.decodeFromString(ProjectMilestone.serializer(), legacyMilestoneJson)
        assertEquals("Order hardware", decodedLegacy.text)
        assertTrue(decodedLegacy.subSteps.isEmpty())
        assertFalse(decodedLegacy.weightConfirmed)
        assertEquals(0, decodedLegacy.completedSubStepsCount())

        // Chapter milestone with inline checkable sub-steps
        val chapter = ProjectMilestone(
            id = "m_mark",
            text = "Finish building Mark",
            completed = false,
            weightValue = 7.4f,
            weightConfirmed = true,
            subSteps = listOf(
                MilestoneSubStep(id = "sub1", text = "Pass 7C", completed = true),
                MilestoneSubStep(id = "sub2", text = "Pass 8", completed = false),
                MilestoneSubStep(id = "sub3", text = "Pass 9", completed = false)
            )
        )
        val encoded = json.encodeToString(ProjectMilestone.serializer(), chapter)
        val roundTripped = json.decodeFromString(ProjectMilestone.serializer(), encoded)
        assertEquals(3, roundTripped.subSteps.size)
        assertEquals(1, roundTripped.completedSubStepsCount())
        assertTrue(roundTripped.weightConfirmed)

        val ctx = DeskMetadataCodec.buildProjectAskMarkContext(
            project = OdysseusProject(
                id = "p_mark",
                title = "Mark App",
                milestones = listOf(roundTripped)
            ),
            pillar = null,
            pinnedNotes = emptyList()
        )
        assertTrue(ctx.contains("Finish building Mark [7.4 · ~1.5h]"))
        assertTrue(ctx.contains("  - [x] Pass 7C"))
        assertTrue(ctx.contains("  - [ ] Pass 8"))
        assertTrue(ctx.contains("  - [ ] Pass 9"))
    }

    @Test
    fun deadlinesSupportMilestoneLinkedAndStandaloneModes() {
        val legacyDeadlineJson = """{"id":"d_old","label":"Legacy target","date_iso":"2026-12-30","completed":false}"""
        val legacyDecoded = json.decodeFromString(ProjectDeadline.serializer(), legacyDeadlineJson)
        assertFalse(legacyDecoded.isLinkedToMilestone)

        val linked = ProjectDeadline(
            id = "d_linked",
            label = "Ship Pass 7C Polish",
            dateIso = "2026-12-28",
            milestoneId = "m_mark",
            milestoneTitle = "Finish building Mark"
        )
        val standalone = ProjectDeadline(
            id = "d_standalone",
            label = "Finish before the holidays",
            dateIso = "2026-12-24"
        )
        assertTrue(linked.isLinkedToMilestone)
        assertFalse(standalone.isLinkedToMilestone)

        val encodedList = json.encodeToString(
            ListSerializer(ProjectDeadline.serializer()),
            listOf(linked, standalone)
        )
        val decodedList = json.decodeFromString(ListSerializer(ProjectDeadline.serializer()), encodedList)
        assertTrue(decodedList[0].isLinkedToMilestone)
        assertEquals("m_mark", decodedList[0].milestoneId)
        assertEquals("Finish building Mark", decodedList[0].milestoneTitle)
        assertFalse(decodedList[1].isLinkedToMilestone)

        val ctx = DeskMetadataCodec.buildProjectAskMarkContext(
            project = OdysseusProject(
                id = "p_mark",
                title = "Mark App",
                deadlines = decodedList
            ),
            pillar = null,
            pinnedNotes = emptyList()
        )
        assertTrue(ctx.contains("Ship Pass 7C Polish (Due 2026-12-28 · Milestone: Finish building Mark)"))
        assertTrue(ctx.contains("Finish before the holidays (Due 2026-12-24)"))
    }

    @Test
    fun weightConfirmedDefaultsFalseTogglesOnConfirmMapsTimeLabelsAndFeedsPlanner() {
        // Time-anchored label mappings
        assertEquals("<10m", EffortWeightCodec.estimateTimeLabel(0.5f))
        assertEquals("2.0 · ~15m", EffortWeightCodec.formatWeightWithTime(2.0f))
        assertEquals("5.0 · ~45m", EffortWeightCodec.formatWeightWithTime(5.0f))
        assertEquals("7.4 · ~1.5h", EffortWeightCodec.formatWeightWithTime(7.4f))
        assertEquals("9.5 · 2h+", EffortWeightCodec.formatWeightWithTime(9.5f))

        // ChoreItem & ProjectMilestone default unconfirmed -> confirmed on drag
        val unconfirmedChore = ChoreItem(title = "Sort Receipts", weightValue = 2.0f, assignedDay = "Sat")
        assertFalse(unconfirmedChore.weightConfirmed)
        val confirmedChore = unconfirmedChore.withWeightValue(3.4f)
        assertTrue(confirmedChore.weightConfirmed)
        assertEquals(3.4f, confirmedChore.resolvedWeightValue(), 0.001f)

        val unconfirmedProj = OdysseusProject(
            id = "p_est",
            title = "Tax Prep",
            milestones = listOf(ProjectMilestone(id = "m1", text = "Collect W2s", weightValue = 2.0f))
        )
        assertFalse(unconfirmedProj.isNextStepWeightConfirmed())

        val confirmedProj = unconfirmedProj.copy(
            milestones = listOf(ProjectMilestone(id = "m1", text = "Collect W2s", weightValue = 3.5f, weightConfirmed = true))
        )
        assertTrue(confirmedProj.isNextStepWeightConfirmed())

        val today = LocalDate.of(2026, 12, 25) // Friday; Sat 2026-12-26 is an off-day
        val schedule = mapOf(
            "Mon" to "09:00-17:00",
            "Tue" to "09:00-17:00",
            "Wed" to "09:00-17:00",
            "Thu" to "09:00-17:00",
            "Fri" to "09:00-17:00",
            "Sat" to "OFF",
            "Sun" to "OFF"
        )
        val planUnconfirmed = Planner.computeWeekendActionPlan(
            logicalToday = today,
            workSchedule = schedule,
            scheduleOverrides = emptyMap(),
            chores = listOf(unconfirmedChore),
            tasks = emptyList(),
            projects = listOf(unconfirmedProj),
            openGroceryCount = 0
        )
        assertTrue(planUnconfirmed.hasUnconfirmedWeights)
        assertTrue(planUnconfirmed.offDaySlots.first().hasUnconfirmedEstimates)
        assertFalse(planUnconfirmed.rankedProjects.first().weightConfirmed)

        val planConfirmed = Planner.computeWeekendActionPlan(
            logicalToday = today,
            workSchedule = schedule,
            scheduleOverrides = emptyMap(),
            chores = listOf(confirmedChore),
            tasks = emptyList(),
            projects = listOf(confirmedProj),
            openGroceryCount = 0
        )
        assertFalse(planConfirmed.hasUnconfirmedWeights)
        assertFalse(planConfirmed.offDaySlots.first().hasUnconfirmedEstimates)
        assertTrue(planConfirmed.rankedProjects.first().weightConfirmed)
    }

    @Test
    fun slideshowVoiceCaptureIsTapOnlyAndTimeAnchoredSliderCopyExists() {
        val deskVisuals = locateMainFile("ui/dashboard/DeskWorkspaceVisuals.kt").readText(Charsets.UTF_8)
        assertFalse(
            "Slideshow must not auto-start the microphone when a slide opens",
            deskVisuals.contains("autoMicConsumedForUtterance")
        )
        assertTrue(
            "Slideshow mic button must wire live speech recognition",
            deskVisuals.contains("MarkVoiceEngine.startSlideSpeechRecognition")
        )

        val glassComponents = locateMainFile("ui/components/MarkGlassComponents.kt").readText(Charsets.UTF_8)
        assertTrue(glassComponents.contains("< 10 min"))
        assertTrue(glassComponents.contains("~45 min"))
        assertTrue(glassComponents.contains("2+ hrs"))
        assertTrue(glassComponents.contains("Est."))
        assertTrue(glassComponents.contains("Slide right for longer effort"))
    }

    private fun locateMainFile(relativeToMainPackage: String): File {
        val rel = "main/java/com/example/mark2/$relativeToMainPackage"
        return listOf(File("src/$rel"), File("app/src/$rel")).first { it.exists() }
    }
}
