package com.example.mark2

import com.example.mark2.capture.OutsideAppCaptureRouter
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.data.AlertLedger
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.FollowupItem
import com.example.mark2.data.HorizonRadarItem
import com.example.mark2.data.OdysseusProject
import com.example.mark2.data.ProjectMilestone
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.LibrarianRouter
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.Planner
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.StationContextBuilder
import com.example.mark2.domain.agent.skills.ToolArgumentValidator
import com.example.mark2.domain.agent.skills.ToolDateHelper
import com.example.mark2.domain.agent.skills.ToolId
import com.example.mark2.domain.agent.skills.ToolPreRouter
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.ui.dashboard.formatChatDayDividerLabel
import com.example.mark2.ui.dashboard.formatChatMessageTime
import com.example.mark2.ui.dashboard.shouldShowDayDividerBefore
import com.example.mark2.ui.theme.MarkLogoMotion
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
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import org.junit.After

class Pass8ChiefOfStaffAndClockTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @After
    fun tearDown() {
        MarkConfig.setVaultRootForTesting(null)
    }

    private val zone: ZoneId = ZoneId.of("America/Los_Angeles")
    private val wedClock: Clock = Clock.fixed(
        ZonedDateTime.of(2026, 12, 23, 10, 0, 0, 0, zone).toInstant(),
        zone
    )
    private val satClock: Clock = Clock.fixed(
        ZonedDateTime.of(2026, 12, 26, 9, 0, 0, 0, zone).toInstant(),
        zone
    )
    private val sunClock: Clock = Clock.fixed(
        ZonedDateTime.of(2026, 12, 27, 9, 0, 0, 0, zone).toInstant(),
        zone
    )

    @Test
    fun offDayContingenciesHandleZeroOneAndThreePlusOffDays() {
        val today = LocalDate.now(wedClock) // Wed 2026-12-23
        val chores = listOf(
            ChoreItem(title = "Grocery Run", location = "OUT_OF_HOUSE", weight = "heavy"),
            ChoreItem(title = "Laundry", location = "IN_HOUSE", weight = "medium"),
            ChoreItem(title = "Deep Clean Kitchen", location = "IN_HOUSE", weight = "heavy"),
            ChoreItem(title = "Post Office", location = "OUT_OF_HOUSE", weight = "light")
        )
        val tasks = listOf(
            TaskItem(title = "Organize Closet", assignedDay = "Weekend", weight = "medium")
        )
        val project = OdysseusProject(
            id = "p1",
            title = "Home Office",
            status = "ACTIVE",
            effortWeight = "medium",
            milestones = listOf(ProjectMilestone(id = "m1", text = "Mount shelf", completed = false))
        )

        // 0 off days -> NO_OFF_DAYS with squeeze prompt and zero fabricated slots
        val allWork = mapOf(
            "Mon" to "9am-5pm", "Tue" to "9am-5pm", "Wed" to "9am-5pm",
            "Thu" to "9am-5pm", "Fri" to "9am-5pm", "Sat" to "9am-5pm", "Sun" to "9am-5pm"
        )
        val zeroPlan = Planner.computeWeekendActionPlan(
            logicalToday = today,
            workSchedule = allWork,
            scheduleOverrides = emptyMap(),
            chores = chores,
            tasks = tasks,
            projects = listOf(project),
            openGroceryCount = 3
        )
        assertEquals(Planner.OffDayContingencyMode.NO_OFF_DAYS, zeroPlan.contingencyMode)
        assertEquals(0, zeroPlan.offDayCountInWindow)
        assertTrue(zeroPlan.offDaySlots.isEmpty())
        val zeroPrompt = checkNotNull(zeroPlan.squeezePrompt)
        assertTrue(zeroPrompt.headline.contains("0 off days"))
        assertTrue(zeroPrompt.options.any { it.contains("Combine errands", ignoreCase = true) })
        assertTrue(zeroPrompt.options.any { it.contains("Defer low-priority", ignoreCase = true) })
        assertTrue(zeroPrompt.options.any { it.contains("workday evening", ignoreCase = true) })

        // 1 off day under heavy load -> SINGLE_OFF_DAY, never silently overloaded past capacity
        val oneOff = mapOf(
            "Mon" to "9am-5pm", "Tue" to "9am-5pm", "Wed" to "9am-5pm",
            "Thu" to "9am-5pm", "Fri" to "9am-5pm", "Sat" to "Off", "Sun" to "9am-5pm"
        )
        val onePlan = Planner.computeWeekendActionPlan(
            logicalToday = today,
            workSchedule = oneOff,
            scheduleOverrides = emptyMap(),
            chores = chores,
            tasks = tasks,
            projects = listOf(project),
            openGroceryCount = 3
        )
        assertEquals(Planner.OffDayContingencyMode.SINGLE_OFF_DAY, onePlan.contingencyMode)
        assertEquals(1, onePlan.offDaySlots.size)
        val onlySlot = onePlan.offDaySlots.first()
        assertTrue(
            "Single off day must not be silently overloaded past capacity",
            onlySlot.committedLoadDecimal <= onlySlot.capacity.toDouble() + 1e-6
        )
        assertTrue(onePlan.deferredOverflowCount > 0)
        assertNotNull(onePlan.squeezePrompt)

        // 3+ off days -> EXTENDED_THREE_PLUS, chores spread lightly with Project Push room
        val threeOff = mapOf(
            "Mon" to "9am-5pm", "Tue" to "9am-5pm", "Wed" to "Off",
            "Thu" to "9am-5pm", "Fri" to "Off", "Sat" to "Off", "Sun" to "9am-5pm"
        )
        val threePlan = Planner.computeWeekendActionPlan(
            logicalToday = today,
            workSchedule = threeOff,
            scheduleOverrides = emptyMap(),
            chores = chores,
            tasks = tasks,
            projects = listOf(project),
            openGroceryCount = 2
        )
        assertEquals(Planner.OffDayContingencyMode.EXTENDED_THREE_PLUS, threePlan.contingencyMode)
        assertEquals(3, threePlan.offDaySlots.size)
        assertNull(threePlan.squeezePrompt)
        assertTrue(threePlan.offDaySlots.any { it.focusLabel.contains("Project Push") })
        assertTrue(threePlan.topProjectPush?.fitsRemainingBandwidth == true)
    }

    @Test
    fun naturalWeekdayParsingResolvesDeterministicIsoDatesWithFixedClock() {
        assertEquals("2026-12-23", ToolArgumentValidator.resolveNaturalDateToIso("today", wedClock).first)
        assertEquals("2026-12-24", ToolArgumentValidator.resolveNaturalDateToIso("tomorrow", wedClock).first)
        assertEquals("2026-12-26", ToolArgumentValidator.resolveNaturalDateToIso("Saturday", wedClock).first)
        assertEquals("2026-12-29", ToolArgumentValidator.resolveNaturalDateToIso("Tue", wedClock).first)
        assertEquals("2027-01-01", ToolArgumentValidator.resolveNaturalDateToIso("next Fri", wedClock).first)
        assertNull(ToolArgumentValidator.resolveNaturalDateToIso("2026-02-31", wedClock).first)

        val validOverride = ToolArgumentValidator.validateShiftOverride("Saturday", "Off", wedClock)
        assertTrue(validOverride is ToolArgumentValidator.ValidationResult.Valid)
        val args = (validOverride as ToolArgumentValidator.ValidationResult.Valid).args
        assertEquals("2026-12-26", args["dayOrDate"])
        assertEquals("2026-12-26", args["resolvedDateIso"])
        assertEquals("Off", args["shift"])

        assertTrue(ToolArgumentValidator.validateShiftOverride("Today", "1pm-1pm", wedClock) is ToolArgumentValidator.ValidationResult.Invalid)
        assertEquals("Sat" to "2026-12-26", ToolDateHelper.resolveTargetDateAndDay("Saturday", wedClock))
    }

    @Test
    fun morningBriefDedupLibrarianDigestSingleVoiceAndHorizonNonDoublingPhrasing() {
        val vaultDir = tempFolder.newFolder("pass8_vault")
        MarkConfig.setVaultRootForTesting(vaultDir)
        val repo = VaultRepository(appContext = null, watchFiles = false, clock = satClock)

        // Once-per-day MORNING_BRIEF deduplication
        assertFalse(MarkCronScheduler.shouldSkipMorningBriefToday(AlertLedger(), satClock, isManualForce = false))
        assertTrue(MarkCronScheduler.tryClaimMorningBriefForToday(repo, satClock, isManualForce = false))
        assertFalse(MarkCronScheduler.tryClaimMorningBriefForToday(repo, satClock, isManualForce = false))
        assertTrue(MarkCronScheduler.tryClaimMorningBriefForToday(repo, sunClock, isManualForce = false))

        // Single-voice sender identity & session routing
        assertEquals("Mark", MarkNotificationHelper.resolveNotificationSenderName())
        assertFalse(MarkNotificationHelper.resolveNotificationSenderName().contains("MARK Mark"))
        assertEquals(MarkStation.MAIN, MarkNotificationHelper.resolveEffectiveNotificationStation(MarkStation.ODYSSEUS))
        assertEquals("station_main.json", MarkNotificationHelper.resolveNotificationTargetSessionId("station_ops.json"))

        // Human note titles & plain-English folder labels in batched librarian digest
        val titleFromBody = LibrarianRouter.humanizeNoteTitle("20261020_132559_Capture.md", "Sourdough hydration notes for winter baking")
        assertFalse(titleFromBody.contains("20261020"))
        assertFalse(titleFromBody.contains(".md"))
        assertTrue(titleFromBody.contains("Sourdough hydration"))

        val folderLabel = LibrarianRouter.consumerFolderLabel("02_Ideas_Goals_Projects")
        assertEquals("Ideas & Projects", folderLabel)
        assertFalse(folderLabel.contains("02_"))

        val digest = MarkNotificationHelper.formatLibrarianFollowupDigest(
            listOf(
                MarkNotificationHelper.LibrarianDigestEntry(titleFromBody, folderLabel, "Library"),
                MarkNotificationHelper.LibrarianDigestEntry("Bike tuneup list", "Life Admin", "Ideas & Projects"),
                MarkNotificationHelper.LibrarianDigestEntry("Gift ideas for Mom", "Life Admin", "Library")
            )
        )
        assertTrue(digest.contains("3 notes need a folder"))
        assertTrue(digest.contains("and 1 more"))
        assertFalse(digest.contains("20261020_132559_Capture.md"))

        val batchOut = repo.addLibrarianFollowupBatch(
            items = listOf(
                FollowupItem(id = "f1", question = "Where?", source = "librarian_clarify:a.md"),
                FollowupItem(id = "f2", question = "Where?", source = "librarian_clarify:b.md")
            ),
            digestEntries = listOf(
                MarkNotificationHelper.LibrarianDigestEntry("Coffee beans", "Library", "Life Admin"),
                MarkNotificationHelper.LibrarianDigestEntry("Shelf sketch", "Ideas & Projects", "Work")
            ),
            notify = false
        )
        assertTrue(batchOut.contains("2 notes need a folder"))
        assertEquals(2, repo.followups.value.size)

        // Horizon Radar phrasing never doubles "today" or "tomorrow"
        assertEquals("Im off today", VaultRepository.formatHorizonRadarItemPhrase("Im off today", 0, "2026-12-26"))
        assertEquals("Im off today", VaultRepository.formatHorizonRadarItemPhrase("Im off today.", 0, "2026-12-26"))
        assertEquals("Dentist today", VaultRepository.formatHorizonRadarItemPhrase("Dentist", 0, "2026-12-26"))
        assertEquals("Flight tomorrow", VaultRepository.formatHorizonRadarItemPhrase("Flight tomorrow", 1, "2026-12-27"))
        assertEquals("Checkup in 5d (2026-12-31)", VaultRepository.formatHorizonRadarItemPhrase("Checkup", 5, "2026-12-31"))
    }

    @Test
    fun workScheduleToggleIsolatesScheduleFileFromCalendarSource() {
        val vaultDir = tempFolder.newFolder("pass8_sched_vault")
        MarkConfig.setVaultRootForTesting(vaultDir)
        File(vaultDir, "Work_Schedule.md").writeText(
            """
            # Weekly Schedule
            Sat: 9am-5pm
            Sun: Off
            """.trimIndent()
        )
        val repo = VaultRepository(appContext = null, watchFiles = false, clock = satClock)
        repo.saveWeeklyWorkSchedule(mapOf("Sat" to "9am-5pm", "Sun" to "Off"))
        assertTrue(StationContextBuilder.hasConfiguredSchedule(repo))
        assertEquals("9am-5pm", SituationCompiler.resolveShiftForDate(repo, LocalDate.of(2026, 12, 26)).first)

        // Turning off work_schedule.md clears conflict immediately
        repo.setUseWorkScheduleFile(false)
        assertFalse(StationContextBuilder.hasConfiguredSchedule(repo))
        assertEquals("Off", SituationCompiler.resolveShiftForDate(repo, LocalDate.of(2026, 12, 26)).first)

        // Re-enabling restores file without losing saved Work_Schedule.md contents
        repo.setUseWorkScheduleFile(true)
        assertTrue(StationContextBuilder.hasConfiguredSchedule(repo))
        assertEquals("9am-5pm", SituationCompiler.resolveShiftForDate(repo, LocalDate.of(2026, 12, 26)).first)
    }

    @Test
    fun plainEnglishRadarLabelsRecurrenceGrammarVoiceFallbackChatDividersMotionPromptAndShareRouter() = runBlocking {
        // Plain-English Horizon Radar labels + editable tier override
        assertEquals("Normal", HorizonRadarItem.plainEnglishTierLabel("ROUTINE"))
        assertEquals("Needs Prep", HorizonRadarItem.plainEnglishTierLabel("PREP_HEAVY"))
        assertEquals("Early Heads-Up", HorizonRadarItem.plainEnglishTierLabel("HIGH_LEAD"))

        val vaultDir = tempFolder.newFolder("pass8_radar_vault")
        MarkConfig.setVaultRootForTesting(vaultDir)
        val repo = VaultRepository(appContext = null, watchFiles = false, clock = satClock)
        repo.saveCalendarEvents(listOf(CalendarEventItem(title = "Dentist", date = "2026-12-30", startTime = "2:00 PM")))
        val initial = Planner(repo, satClock).scanHorizonRadar(LocalDate.now(satClock))
        val dentistItem = initial.first { it.title == "Dentist" }
        repo.setHorizonItemTier(dentistItem.id, HorizonRadarItem.TIER_EARLY_HEADS_UP)
        val updated = Planner(repo, satClock).scanHorizonRadar(LocalDate.now(satClock))
        val overridden = updated.first { it.id == dentistItem.id }
        assertEquals(HorizonRadarItem.TIER_EARLY_HEADS_UP, overridden.tier)
        assertEquals("Early Heads-Up", HorizonRadarItem.plainEnglishTierLabel(overridden.tier))
        assertEquals(listOf(14, 7, 3, 1), overridden.leadThresholds)

        // Singular/plural recurrence grammar
        assertEquals("1 week", ChoreItem.formatIntervalPhrase(1, "Weeks"))
        assertEquals("1 month", ChoreItem.formatIntervalPhrase(1, "Months"))
        assertEquals("2 weeks", ChoreItem.formatIntervalPhrase(2, "Weeks"))
        assertEquals("1 day", ChoreItem.formatIntervalPhrase(1, "Days"))

        // Default TTS voice fallback
        assertEquals(MarkVoiceEngine.DEFAULT_VOICE_ID, MarkVoiceEngine.resolveEffectiveVoiceId(""))
        assertEquals(MarkVoiceEngine.DEFAULT_VOICE_ID, MarkVoiceEngine.resolveEffectiveVoiceId("nonexistent_voice_xyz"))
        assertEquals("af_heart", MarkVoiceEngine.resolveEffectiveVoiceId("af_heart"))

        // Chat day dividers & timestamps
        val todayMs = ZonedDateTime.of(2026, 12, 26, 21, 23, 0, 0, zone).toInstant().toEpochMilli()
        val yestMs = ZonedDateTime.of(2026, 12, 25, 14, 5, 0, 0, zone).toInstant().toEpochMilli()
        val earlierMs = ZonedDateTime.of(2026, 12, 23, 8, 10, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals("Today", formatChatDayDividerLabel(todayMs, satClock))
        assertEquals("Yesterday", formatChatDayDividerLabel(yestMs, satClock))
        assertEquals("Dec 23", formatChatDayDividerLabel(earlierMs, satClock))
        assertEquals("9:23 PM", formatChatMessageTime(todayMs, is24Hour = false, zoneId = zone))
        assertTrue(shouldShowDayDividerBefore(yestMs, todayMs, zone))
        assertFalse(shouldShowDayDividerBefore(todayMs - 60_000L, todayMs, zone))

        // Deadpan turret scan respects reducedMotion
        assertEquals(0f, MarkLogoMotion.computeTurretScanOffset(0, reducedMotion = true), 1e-6f)
        assertEquals(0f, MarkLogoMotion.computeTurretScanOffset(1, reducedMotion = true), 1e-6f)
        assertEquals(-1f, MarkLogoMotion.computeTurretScanOffset(0, reducedMotion = false), 1e-6f)
        assertEquals(1f, MarkLogoMotion.computeTurretScanOffset(1, reducedMotion = false), 1e-6f)

        // MAIN prompt drift fix + zero DISPATCH_TICKET routing
        val mainPrompt = StationContextBuilder.buildStaticPrefixForStation(MarkStation.MAIN, hasConfiguredSchedule = false)
        assertFalse(mainPrompt.contains("Single tool: `dispatchTicket`"))
        assertTrue(mainPrompt.contains("Station Status Cards"))
        assertTrue(mainPrompt.contains("open/flexible", ignoreCase = true))
        val routed = ToolPreRouter.route("add task buy milk and add shallots to groceries", MarkStation.MAIN)
        assertFalse(routed.selectedTools.contains(ToolId.DISPATCH_TICKET))

        // Outside-app share routing
        val shared = OutsideAppCaptureRouter.prepareSharedTextCapture(
            subject = null,
            sharedText = "Check out this great recipe https://example.com/recipes/miso-pasta\u0000"
        )
        assertTrue(shared.isUrl)
        assertFalse(shared.body.contains("\u0000"))
        assertTrue(shared.body.contains("[https://example.com/recipes/miso-pasta](https://example.com/recipes/miso-pasta)"))
    }
}
