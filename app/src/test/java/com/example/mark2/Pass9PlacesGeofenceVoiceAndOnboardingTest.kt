package com.example.mark2

import com.example.mark2.core.CronJobItem
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.MarkFriendVoice
import com.example.mark2.data.AlertLedger
import com.example.mark2.data.AndroidCalendarBridge
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.DeviceCalendarEvent
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.ArrivalTriggerKind
import com.example.mark2.domain.GeofenceArrivalEngine
import com.example.mark2.domain.GoogleMapsLinkParser
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.PlaceRadiusPreset
import com.example.mark2.domain.ProperNounPlaceTagger
import com.example.mark2.domain.SavedPlace
import com.example.mark2.domain.SavedPlacesManager
import com.example.mark2.domain.agent.skills.ToolId
import com.example.mark2.domain.agent.skills.ToolPreRouter
import org.junit.After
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
import java.time.ZoneId
import java.time.ZonedDateTime

class Pass9PlacesGeofenceVoiceAndOnboardingTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private val zone: ZoneId = ZoneId.of("America/Los_Angeles")
    private val satMorningClock: Clock = Clock.fixed(
        ZonedDateTime.of(2026, 12, 26, 9, 30, 0, 0, zone).toInstant(),
        zone
    )
    private val sunMorningClock: Clock = Clock.fixed(
        ZonedDateTime.of(2026, 12, 27, 9, 30, 0, 0, zone).toInstant(),
        zone
    )

    @After
    fun tearDown() {
        MarkConfig.setVaultRootForTesting(null)
    }

    @Test
    fun recurringCalendarShiftDetectionSortsDescendingAndIgnoresOneOffEvents() {
        fun ev(id: Long, calId: Long, title: String, dateIso: String, allDay: Boolean = false) =
            DeviceCalendarEvent(
                androidEventId = id,
                calendarId = calId,
                calendarName = if (calId == 1L) "Work" else "Personal",
                title = title,
                dateIso = dateIso,
                dayShort = "Mon",
                startTimeLabel = if (allDay) "All-day" else "9:00 AM",
                endTimeLabel = if (allDay) "" else "5:00 PM",
                startMillis = 0L,
                endMillis = 0L,
                allDay = allDay,
                location = "",
                description = ""
            )

        val events = listOf(
            // 5 distinct days -> #1
            ev(1, 1L, "Hospital Shift", "2026-12-01"),
            ev(2, 1L, "Hospital Shift", "2026-12-03"),
            ev(3, 1L, "Hospital Shift", "2026-12-05"),
            ev(4, 1L, "Hospital Shift", "2026-12-08"),
            ev(5, 1L, "Hospital Shift", "2026-12-10"),
            // 3 distinct days -> #2
            ev(6, 1L, "Morning Standup", "2026-12-02"),
            ev(7, 1L, "Morning Standup", "2026-12-04"),
            ev(8, 1L, "Morning Standup", "2026-12-09"),
            // 2 distinct days -> #3
            ev(9, 2L, "Gym Class", "2026-12-06"),
            ev(10, 2L, "Gym Class", "2026-12-13"),
            // One-off events -> MUST be ignored
            ev(11, 2L, "Dentist", "2026-12-07"),
            ev(12, 2L, "Flight to NYC", "2026-12-11")
        )

        val detected = AndroidCalendarBridge.detectRecurringShiftCandidates(events, maxCandidates = 5)
        assertEquals(3, detected.size)
        assertEquals("Hospital Shift", detected[0].title)
        assertEquals(5, detected[0].occurrenceCount)
        assertEquals(1L, detected[0].calendarId)
        assertEquals("Morning Standup", detected[1].title)
        assertEquals(3, detected[1].occurrenceCount)
        assertEquals("Gym Class", detected[2].title)
        assertEquals(2, detected[2].occurrenceCount)
        assertFalse(detected.any { it.title == "Dentist" || it.title == "Flight to NYC" })
    }

    @Test
    fun savedPlacesPersistToPlacesJsonWithDefault250mRadiusAndVaultIsolation() {
        val vaultA = tempFolder.newFolder("vault_a")
        val vaultB = tempFolder.newFolder("vault_b")

        MarkConfig.setVaultRootForTesting(vaultA)
        val savedHome = SavedPlacesManager.savePlace(
            SavedPlace(name = "Home", latitude = 37.7749, longitude = -122.4194),
            runAutoTagging = false
        )
        assertEquals(250, savedHome.radiusMeters)
        assertEquals(PlaceRadiusPreset.MEDIUM, PlaceRadiusPreset.fromMeters(savedHome.radiusMeters))
        assertEquals(150, PlaceRadiusPreset.SMALL.meters)
        assertEquals(250, PlaceRadiusPreset.MEDIUM.meters)
        assertEquals(400, PlaceRadiusPreset.WIDE.meters)
        assertTrue(File(vaultA, "places.json").exists())
        assertEquals(1, SavedPlacesManager.loadPlaces().size)

        // Switching vault root isolates places completely
        MarkConfig.setVaultRootForTesting(vaultB)
        assertTrue("Vault B must not inherit Vault A places", SavedPlacesManager.loadPlaces().isEmpty())
        SavedPlacesManager.savePlace(
            SavedPlace(name = "Work", latitude = 37.7890, longitude = -122.4010, radiusMeters = 400),
            runAutoTagging = false
        )
        assertEquals(listOf("Work"), SavedPlacesManager.loadPlaces().map { it.name })
        assertEquals(400, SavedPlacesManager.loadPlaces().first().radiusMeters)

        // Switching back to Vault A restores Vault A places intact
        MarkConfig.setVaultRootForTesting(vaultA)
        assertEquals(listOf("Home"), SavedPlacesManager.loadPlaces().map { it.name })
    }

    @Test
    fun properNounAutoTaggingMatchesTraderJoesPlaceToListsNotesAndTasks() {
        val vaultDir = tempFolder.newFolder("vault_autotag")
        MarkConfig.setVaultRootForTesting(vaultDir)
        MarkConfig.ensureDirectoriesExist()

        val tjList = File(vaultDir, "Trader_Joes.md").apply {
            writeText("# Trader Joe's\n\n- [ ] Chili onion crunch\n- [ ] Frozen mandarin chicken\n")
        }
        File(MarkConfig.FOLDER_LIBRARY, "Trader_Joes_Favorites.md").apply {
            writeText("# Favorite Snacks\n\nAlways grab dark chocolate peanut butter cups from Trader Joe's.\n")
        }
        val repo = VaultRepository(appContext = null, watchFiles = false, clock = satMorningClock)
        repo.saveTasks(
            listOf(
                TaskItem(title = "Pick up olive oil at Trader Joe's"),
                TaskItem(title = "Pay water bill")
            )
        )

        val saved = SavedPlacesManager.savePlace(
            place = SavedPlace(
                name = "Trader Joe's",
                latitude = 37.7715,
                longitude = -122.4030,
                radiusMeters = 250
            ),
            repository = repo,
            runAutoTagging = true
        )

        assertTrue(ProperNounPlaceTagger.matchesProperNoun("Trader Joe's", "Trader Joes"))
        assertTrue(ProperNounPlaceTagger.matchesProperNoun("Trader Joe’s", "trader_joes_list.md"))
        assertTrue(
            "Expected Trader_Joes.md to be linked: ${saved.linkedListPaths}",
            saved.linkedListPaths.any { it.equals(tjList.name, ignoreCase = true) }
        )
        assertTrue(
            "Expected library note mentioning Trader Joe's to be linked: ${saved.linkedNotePaths}",
            saved.linkedNotePaths.any { it.contains("Trader_Joes_Favorites.md") }
        )
        assertEquals(listOf("Pick up olive oil at Trader Joe's"), saved.linkedTaskTitles)
        assertTrue(saved.linkedTags.contains("trader-joes"))
    }

    @Test
    fun googleMapsLinkAndGeoUriParserHandlesDirectAndShortenedLinks() {
        // 1. geo: URI with coordinates and label
        val geo = GoogleMapsLinkParser.parseSharedText(
            subject = null,
            sharedText = "geo:37.7749,-122.4194?q=37.7749,-122.4194(Trader+Joe%27s)"
        )
        assertTrue(geo.isMapsLink)
        assertTrue(geo.hasCoordinates)
        assertFalse(geo.needsRedirectLookup)
        assertEquals("Trader Joe's", geo.suggestedName)
        assertEquals(37.7749, geo.latitude!!, 1e-4)
        assertEquals(-122.4194, geo.longitude!!, 1e-4)

        // 2. Full Google Maps place URL prefers exact !3d/!4d pin over @ camera center
        val full = GoogleMapsLinkParser.parseSharedText(
            subject = null,
            sharedText = "https://www.google.com/maps/place/Trader+Joe's/@37.7700,-122.4000,17z/data=!3m1!4b1!8m2!3d37.7715!4d-122.4030"
        )
        assertTrue(full.isMapsLink)
        assertTrue(full.hasCoordinates)
        assertFalse(full.needsRedirectLookup)
        assertEquals("Trader Joe's", full.suggestedName)
        assertEquals(37.7715, full.latitude!!, 1e-4)
        assertEquals(-122.4030, full.longitude!!, 1e-4)

        // 3. Shortened maps.app.goo.gl link without coordinates asks for one-time redirect lookup
        val short = GoogleMapsLinkParser.parseSharedText(
            subject = null,
            sharedText = "Trader Joe's\nhttps://maps.app.goo.gl/AbCdEf12345"
        )
        assertTrue(short.isMapsLink)
        assertFalse(short.hasCoordinates)
        assertTrue(short.needsRedirectLookup)
        assertEquals("Trader Joe's", short.suggestedName)
        assertEquals("https://maps.app.goo.gl/AbCdEf12345", short.rawUrl)

        // 4. Non-maps URL is ignored
        val normal = GoogleMapsLinkParser.parseSharedText(null, "https://example.com/article")
        assertFalse(normal.isMapsLink)
        assertNull(normal.latitude)
    }

    @Test
    fun geofenceArrivalsTriggerStoreListHomeOffDayChoresAndArrivalReminderWithFriendVoice() {
        val vaultDir = tempFolder.newFolder("vault_geofence")
        MarkConfig.setVaultRootForTesting(vaultDir)
        MarkConfig.ensureDirectoriesExist()

        val tjListFile = File(vaultDir, "Trader_Joes.md").apply {
            writeText("# Trader Joe's\n\n- [ ] Almond butter\n- [ ] Sparkling water\n")
        }
        File(vaultDir, "Work_Schedule.md").writeText(
            "# Weekly Schedule\n- Mon: 9am-5pm\n- Tue: 9am-5pm\n- Wed: 9am-5pm\n- Thu: 9am-5pm\n- Fri: 9am-5pm\n- Sat: Off\n- Sun: Off\n"
        )

        val repo = VaultRepository(appContext = null, watchFiles = false, clock = satMorningClock)
        repo.saveChores(
            listOf(
                ChoreItem(
                    title = "Laundry",
                    assignedDay = "Sat",
                    nextDue = "2026-12-26",
                    intervalCount = 1,
                    intervalUnit = "Weeks"
                )
            )
        )

        val tjPlace = SavedPlacesManager.savePlace(
            SavedPlace(name = "Trader Joe's", latitude = 37.7715, longitude = -122.4030, radiusMeters = 250),
            repository = repo
        )
        val homePlace = SavedPlacesManager.savePlace(
            SavedPlace(name = "Home", latitude = 37.7600, longitude = -122.4350, radiusMeters = 250),
            repository = repo
        )
        val places = listOf(tjPlace, homePlace)

        val arrivalReminderJob = CronJobItem(
            id = "rem_home_1",
            title = "Start the dishwasher",
            station = "MAIN",
            scheduleType = "ON_ARRIVAL",
            actionMode = "REMINDER_TEXT",
            conditionGate = "ONLY_IF_AT_ZONE:Home",
            payload = "Start the dishwasher",
            enabled = true
        )

        // 1. Arriving at Trader Joe's -> STORE_LIST trigger with tappable path + warm friend phrasing
        val storeTriggers = GeofenceArrivalEngine.evaluateArrivals(
            latitude = 37.7716,
            longitude = -122.4031,
            places = places,
            repository = repo,
            cronJobs = listOf(arrivalReminderJob),
            alertLedger = AlertLedger(),
            clock = satMorningClock
        )
        val storeTrigger = storeTriggers.firstOrNull { it.kind == ArrivalTriggerKind.STORE_LIST }
        assertNotNull("Expected STORE_LIST trigger at Trader Joe's", storeTrigger)
        assertEquals(tjListFile.canonicalPath, File(storeTrigger!!.targetListPath!!).canonicalPath)
        assertTrue(storeTrigger.message.contains("Trader Joe's"))
        assertFalse(storeTrigger.message.contains("Verified brief", ignoreCase = true))
        assertEquals("Open Trader Joe's list", storeTrigger.actionLabel)

        // 2. Arriving at Home on Saturday (off day) -> both HOME_OFF_DAY_CHORES (Laundry) & ARRIVAL_REMINDER
        val homeTriggers = GeofenceArrivalEngine.evaluateArrivals(
            latitude = 37.7601,
            longitude = -122.4351,
            places = places,
            repository = repo,
            cronJobs = listOf(arrivalReminderJob),
            alertLedger = AlertLedger(),
            clock = satMorningClock
        )
        val choreTrigger = homeTriggers.firstOrNull { it.kind == ArrivalTriggerKind.HOME_OFF_DAY_CHORES }
        assertNotNull("Expected off-day chore check-in at Home", choreTrigger)
        assertTrue(choreTrigger!!.message.contains("laundry", ignoreCase = true))
        assertFalse("Must never hallucinate unrelated chores", choreTrigger.message.contains("vacuum", ignoreCase = true))

        val reminderTrigger = homeTriggers.firstOrNull { it.kind == ArrivalTriggerKind.ARRIVAL_REMINDER }
        assertNotNull("Expected location-pinned reminder at Home", reminderTrigger)
        assertTrue(reminderTrigger!!.message.contains("Start the dishwasher"))
        assertEquals(listOf("rem_home_1"), reminderTrigger.completedJobIds)

        // 3. Cooldown deduplication prevents duplicate spam within 2 hours
        val ledgerAfterFire = AlertLedger(
            firedKeys = homeTriggers.associate { it.dedupeKey to satMorningClock.millis() }
        )
        val repeated = GeofenceArrivalEngine.evaluateArrivals(
            latitude = 37.7601,
            longitude = -122.4351,
            places = places,
            repository = repo,
            cronJobs = listOf(arrivalReminderJob),
            alertLedger = ledgerAfterFire,
            clock = satMorningClock
        )
        assertTrue("Expected cooldown to block duplicate arrival triggers", repeated.isEmpty())

        // 4. Friend-text morning brief fallback has zero robotic stock strings & zero hallucinated items
        val morningMsg = MarkFriendVoice.formatMorningBriefFallback(
            todayShort = "Sat",
            hasSchedule = true,
            isOffDay = true,
            shiftText = "Off",
            eventTitles = listOf("Dentist"),
            taskTitles = emptyList(),
            choreTitles = listOf("Laundry"),
            clock = satMorningClock
        )
        assertFalse(morningMsg.contains("Verified brief attached", ignoreCase = true))
        assertTrue(morningMsg.contains("Dentist"))
        assertTrue(morningMsg.contains("laundry", ignoreCase = true))
        assertFalse("Must not mention tasks when task list is empty", morningMsg.contains("task", ignoreCase = true))
    }

    @Test
    fun cronJobWindowDeduplicationUsesInjectableClockAcrossDaysAndWeeks() {
        val vaultDir = tempFolder.newFolder("vault_cron_dedupe")
        MarkConfig.setVaultRootForTesting(vaultDir)
        MarkConfig.ensureDirectoriesExist()

        val repo = VaultRepository(appContext = null, watchFiles = false, clock = satMorningClock)
        val dailyJob = CronJobItem(
            id = "job_meal_check",
            title = "Meal Prep Check",
            scheduleType = "DAILY",
            timeHhmm = "10:00",
            actionMode = "MEAL_PREP_CHECK"
        )
        val weeklyJob = CronJobItem(
            id = "job_weekly_sync",
            title = "Weekly Sync",
            scheduleType = "WEEKLY",
            timeHhmm = "09:00",
            dayOfWeek = "Sat",
            actionMode = "PROPOSAL_SCAN"
        )

        // First claim on Saturday succeeds; immediate duplicate on Saturday is blocked
        assertTrue(MarkCronScheduler.tryClaimJobWindow(dailyJob, repo, clock = satMorningClock))
        assertFalse(MarkCronScheduler.tryClaimJobWindow(dailyJob, repo, clock = satMorningClock))
        assertTrue(MarkCronScheduler.shouldSkipJobInWindow(dailyJob, repo.loadAlertLedger(), clock = satMorningClock))

        // Manual force always bypasses window deduplication
        assertFalse(
            MarkCronScheduler.shouldSkipJobInWindow(
                dailyJob,
                repo.loadAlertLedger(),
                clock = satMorningClock,
                isManualForce = true
            )
        )

        // Next calendar day (Sunday) allows DAILY job to claim again
        assertTrue(MarkCronScheduler.tryClaimJobWindow(dailyJob, repo, clock = sunMorningClock))
        assertFalse(MarkCronScheduler.tryClaimJobWindow(dailyJob, repo, clock = sunMorningClock))

        // WEEKLY job claimed on Saturday (ISO week 52) stays deduplicated on Sunday of same ISO week
        assertTrue(MarkCronScheduler.tryClaimJobWindow(weeklyJob, repo, clock = satMorningClock))
        assertFalse(MarkCronScheduler.tryClaimJobWindow(weeklyJob, repo, clock = sunMorningClock))
    }

    @Test
    fun naturalPlaceCommandsRouteToExplicitSavedPlaceToolOwnership() {
        val saveSpot = ToolPreRouter.route("Remember this spot as Home", MarkStation.MAIN)
        assertFalse(saveSpot.isCasualChat)
        assertTrue(
            "Expected MANAGE_SAVED_PLACE for 'Remember this spot as Home', got ${saveSpot.selectedTools}",
            saveSpot.selectedTools.contains(ToolId.MANAGE_SAVED_PLACE)
        )

        val arriveReminder = ToolPreRouter.route("Remind me when I get home to start laundry", MarkStation.MAIN)
        assertFalse(arriveReminder.isCasualChat)
        assertTrue(
            "Expected MANAGE_SAVED_PLACE or SET_QUICK_REMINDER, got ${arriveReminder.selectedTools}",
            arriveReminder.selectedTools.contains(ToolId.MANAGE_SAVED_PLACE) &&
                arriveReminder.selectedTools.contains(ToolId.SET_QUICK_REMINDER)
        )
    }
}
