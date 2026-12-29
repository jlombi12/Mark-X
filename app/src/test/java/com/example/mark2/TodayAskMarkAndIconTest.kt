package com.example.mark2

import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.ChatSession
import com.example.mark2.data.SessionTurn
import com.example.mark2.domain.MarkStation
import com.example.mark2.ui.dashboard.ChatBubbleItem
import com.example.mark2.ui.dashboard.buildFlowingHistoryEntries
import com.example.mark2.ui.dashboard.computeHistoryFadeAlpha
import com.example.mark2.ui.dashboard.sanitizeWeekAheadSummary
import com.example.mark2.ui.dashboard.selectTopNextEvents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate

class TodayAskMarkAndIconTest {

    @Test
    fun selectTopNextEventsFiltersPastTodayEventsAndCapsAtThreeAcrossWeek() {
        val today = LocalDate.of(2026, 12, 25) // Fri
        val eventsByDate = mapOf(
            "2026-12-25" to listOf(
                CalendarEventItem(
                    id = "past",
                    title = "Morning Coffee",
                    date = "2026-12-25",
                    startTime = "8:00 AM",
                    endTime = "9:00 AM"
                ),
                CalendarEventItem(
                    id = "allday",
                    title = "Holiday",
                    date = "2026-12-25",
                    startTime = "All-day",
                    allDay = true
                ),
                CalendarEventItem(
                    id = "later",
                    title = "Family Dinner",
                    date = "2026-12-25",
                    startTime = "6:30 PM",
                    endTime = "8:00 PM"
                )
            ),
            "2026-12-26" to listOf(
                CalendarEventItem(
                    id = "tmr",
                    title = "Brunch",
                    date = "2026-12-26",
                    startTime = "11:00 AM"
                )
            ),
            "2026-12-27" to listOf(
                CalendarEventItem(
                    id = "sun",
                    title = "Flight Home",
                    date = "2026-12-27",
                    startTime = "3:15 PM"
                )
            )
        )

        val top3 = selectTopNextEvents(
            todayDate = today,
            nowMinutesOfDay = 14 * 60, // 2:00 PM
            eventsByDate = eventsByDate,
            is24Hour = false,
            maxItems = 3,
            horizonDays = 7
        )
        assertEquals(3, top3.size)
        assertEquals("Holiday", top3[0].event.title)
        assertEquals("Today", top3[0].dayLabel)
        assertEquals("All-day", top3[0].timeLabel)
        assertTrue(top3[0].isToday)

        assertEquals("Family Dinner", top3[1].event.title)
        assertEquals("Today", top3[1].dayLabel)
        assertEquals("6:30 PM", top3[1].timeLabel)

        assertEquals("Brunch", top3[2].event.title)
        assertEquals("Tomorrow", top3[2].dayLabel)
        assertFalse(top3[2].isToday)

        // When today has no remaining events, Sunday label formats cleanly as "Sun, Dec 27"
        val futureOnly = selectTopNextEvents(
            todayDate = today,
            nowMinutesOfDay = 23 * 60,
            eventsByDate = mapOf("2026-12-27" to eventsByDate["2026-12-27"].orEmpty()),
            is24Hour = false,
            maxItems = 3,
            horizonDays = 7
        )
        assertEquals(1, futureOnly.size)
        assertEquals("Sun, Dec 27", futureOnly[0].dayLabel)

        assertTrue(
            selectTopNextEvents(
                todayDate = today,
                nowMinutesOfDay = 600,
                eventsByDate = emptyMap(),
                is24Hour = false
            ).isEmpty()
        )
    }

    @Test
    fun sanitizeWeekAheadSummaryPreservesAiTextAndProvidesCleanOfflineFallback() {
        val aiText = "A calm weekend ahead, with Brunch on Saturday and your flight home Sunday afternoon."
        assertEquals(
            aiText,
            sanitizeWeekAheadSummary(
                raw = aiText,
                upcomingEventCount = 2,
                upcomingMilestoneCount = 0,
                upcomingTaskCount = 1,
                nextHighlightLabel = "Brunch (Tomorrow)"
            )
        )

        val rawOffline = "Model offline: Drop your .litertlm model into /storage/emulated/0/Android/data/com.example.mark2/files/Models"
        val offlineEmpty = sanitizeWeekAheadSummary(
            raw = rawOffline,
            upcomingEventCount = 0,
            upcomingMilestoneCount = 0,
            upcomingTaskCount = 0,
            nextHighlightLabel = null
        )
        assertEquals("Next 7 days look wide open — tap to browse your week.", offlineEmpty)
        assertFalse(offlineEmpty.contains("/storage/emulated"))

        val offlineSingle = sanitizeWeekAheadSummary(
            raw = rawOffline,
            upcomingEventCount = 1,
            upcomingMilestoneCount = 0,
            upcomingTaskCount = 0,
            nextHighlightLabel = "Dentist (Mon)"
        )
        assertEquals("Coming up: Dentist (Mon).", offlineSingle)

        val offlineMulti = sanitizeWeekAheadSummary(
            raw = "",
            upcomingEventCount = 2,
            upcomingMilestoneCount = 1,
            upcomingTaskCount = 0,
            nextHighlightLabel = "Dentist (Mon)"
        )
        assertEquals("Next up: Dentist (Mon), plus 2 more items over the next 7 days.", offlineMulti)

        val offlineCountsOnly = sanitizeWeekAheadSummary(
            raw = rawOffline,
            upcomingEventCount = 2,
            upcomingMilestoneCount = 0,
            upcomingTaskCount = 3,
            nextHighlightLabel = null
        )
        assertEquals("2 events and 3 tasks coming up over the next 7 days.", offlineCountsOnly)
    }

    @Test
    fun buildFlowingHistoryEntriesUnifiesGreetingAndNewChatHistoryStream() {
        val archivedSession = ChatSession(
            id = "mark_archived_1",
            title = "Weekend errands",
            kind = "mark_history",
            updatedAt = 100L,
            turns = listOf(
                SessionTurn(role = "user", text = "Remind me about groceries", timestamp = 10L),
                SessionTurn(role = "mark", text = "Added groceries to your list.", timestamp = 11L)
            )
        )
        val activeBubbles = listOf(
            ChatBubbleItem(id = 200L, sender = "You", visibleText = "Plan Sunday morning"),
            ChatBubbleItem(id = 201L, sender = "Mark", visibleText = "Start slow with coffee and a walk.")
        )

        // Greeting landing includes archived + active turns so initial open and post-New-Chat match
        val onGreeting = buildFlowingHistoryEntries(
            chatSessions = listOf(archivedSession),
            activeSessionId = MarkStation.MAIN.sessionFileName,
            activeMessages = activeBubbles,
            showGreetingLanding = true,
            maxHistoryBubbles = 10
        )
        assertEquals(4, onGreeting.size)
        assertTrue(onGreeting[0].isFromArchivedHistory)
        assertTrue(onGreeting[1].isFromArchivedHistory)
        assertFalse(onGreeting[2].isFromArchivedHistory)
        assertEquals("Start slow with coffee and a walk.", onGreeting[3].bubble.visibleText)
        assertTrue(onGreeting[0].bubble.id < 0L)

        // Active chat (greeting dismissed) keeps archived turns above "Earlier" divider
        val duringActive = buildFlowingHistoryEntries(
            chatSessions = listOf(archivedSession),
            activeSessionId = MarkStation.MAIN.sessionFileName,
            activeMessages = activeBubbles,
            showGreetingLanding = false,
            maxHistoryBubbles = 10
        )
        assertEquals(2, duringActive.size)
        assertTrue(duringActive.all { it.isFromArchivedHistory })

        // Synthetic empty placeholder bubble (id = 1L) is filtered out
        val placeholderOnly = buildFlowingHistoryEntries(
            chatSessions = emptyList(),
            activeSessionId = MarkStation.MAIN.sessionFileName,
            activeMessages = listOf(
                ChatBubbleItem(id = 1L, sender = "Mark", visibleText = "Ready when you are. What's on your mind?")
            ),
            showGreetingLanding = true
        )
        assertTrue(placeholderOnly.isEmpty())

        // Cap enforced cleanly
        val capped = buildFlowingHistoryEntries(
            chatSessions = listOf(archivedSession),
            activeSessionId = MarkStation.MAIN.sessionFileName,
            activeMessages = activeBubbles,
            showGreetingLanding = true,
            maxHistoryBubbles = 2
        )
        assertEquals(2, capped.size)
        assertEquals("Plan Sunday morning", capped[0].bubble.visibleText)

        // Non-main archived session selection does not prepend unrelated history
        val nonMain = buildFlowingHistoryEntries(
            chatSessions = listOf(archivedSession),
            activeSessionId = "mark_archived_1",
            activeMessages = activeBubbles,
            showGreetingLanding = true
        )
        assertTrue(nonMain.isEmpty())
    }

    @Test
    fun computeHistoryFadeAlphaFadesSmoothlyFromRestingGreetingToScrolledHistory() {
        val atRest = computeHistoryFadeAlpha(
            itemOffsetPx = -40,
            itemSizePx = 120,
            viewportStartPx = 0,
            viewportEndPx = 800,
            greetingOffsetPx = 0
        )
        assertEquals(0f, atRest, 0.0001f)

        val partiallyRevealed = computeHistoryFadeAlpha(
            itemOffsetPx = 20,
            itemSizePx = 120,
            viewportStartPx = 0,
            viewportEndPx = 800,
            greetingOffsetPx = 45
        )
        val moreRevealed = computeHistoryFadeAlpha(
            itemOffsetPx = 20,
            itemSizePx = 120,
            viewportStartPx = 0,
            viewportEndPx = 800,
            greetingOffsetPx = 90
        )
        assertTrue("Expected partial fade in (0,1), got $partiallyRevealed", partiallyRevealed > 0f && partiallyRevealed < 1f)
        assertTrue("Expected monotonic fade increase ($partiallyRevealed -> $moreRevealed)", moreRevealed > partiallyRevealed)

        val fullyInHistory = computeHistoryFadeAlpha(
            itemOffsetPx = 200,
            itemSizePx = 120,
            viewportStartPx = 0,
            viewportEndPx = 800,
            greetingOffsetPx = null
        )
        assertEquals(1f, fullyInHistory, 0.0001f)

        val nearTopEdge = computeHistoryFadeAlpha(
            itemOffsetPx = -90,
            itemSizePx = 120,
            viewportStartPx = 0,
            viewportEndPx = 800,
            greetingOffsetPx = null
        )
        assertTrue("Expected soft top-edge fade in (0,1), got $nearTopEdge", nearTopEdge > 0f && nearTopEdge < 1f)
    }

    @Test
    fun todayMinimalistFrontPageAndAppIconContractsHold() {
        val todayText = locateMainFile("java/com/example/mark2/ui/dashboard/TodayOverviewPane.kt").readText(Charsets.UTF_8)
        assertTrue("Today must show Looking ahead at the week bar", todayText.contains("Looking ahead at the week"))
        assertTrue("Today must show UP NEXT section", todayText.contains("UP NEXT"))
        assertTrue("Today must show DAILY BRIEF section", todayText.contains("DAILY BRIEF"))
        assertFalse("Today must remove TODAY'S HABITS clutter", todayText.contains("TODAY'S HABITS"))
        assertFalse("Today must remove ACTION LIST clutter", todayText.contains("ACTION LIST"))
        assertFalse("Today must remove BRIEFINGS & COUNTDOWNS clutter", todayText.contains("BRIEFINGS & COUNTDOWNS"))
        assertFalse("Today must remove GROCERY RUN TODAY tile", todayText.contains("GROCERY RUN TODAY"))

        val fgXml = locateMainFile("res/drawable/ic_launcher_foreground.xml").readText(Charsets.UTF_8)
        assertTrue("ic_launcher_foreground.xml must reference @drawable/mark_main_icon", fgXml.contains("@drawable/mark_main_icon"))

        val bgXml = locateMainFile("res/drawable/ic_launcher_background.xml").readText(Charsets.UTF_8)
        assertFalse("ic_launcher_background.xml must replace legacy green #3DDC84", bgXml.contains("#3DDC84", ignoreCase = true))

        val monoFile = locateMainFile("res/drawable/ic_launcher_monochrome.xml")
        assertTrue("ic_launcher_monochrome.xml must exist", monoFile.exists())

        listOf("res/mipmap-anydpi/ic_launcher.xml", "res/mipmap-anydpi/ic_launcher_round.xml").forEach { path ->
            val xml = locateMainFile(path).readText(Charsets.UTF_8)
            assertTrue("$path must wire ic_launcher_background", xml.contains("@drawable/ic_launcher_background"))
            assertTrue("$path must wire ic_launcher_foreground", xml.contains("@drawable/ic_launcher_foreground"))
            assertTrue("$path must wire ic_launcher_monochrome", xml.contains("@drawable/ic_launcher_monochrome"))
        }
    }

    private fun locateMainFile(relativeToMain: String): File {
        return listOf(File("src/main/$relativeToMain"), File("app/src/main/$relativeToMain"))
            .first { it.exists() }
    }
}
