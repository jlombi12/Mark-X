package com.example.mark2

import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.ui.dashboard.CalendarChipKind
import com.example.mark2.ui.dashboard.buildDayCellChips
import com.example.mark2.ui.dashboard.buildMondayStartMonthGrid
import com.example.mark2.ui.dashboard.computeEndTimeLabel
import com.example.mark2.ui.dashboard.computeWeekOffsetForDate
import com.example.mark2.ui.dashboard.filterChoresForCalendarDate
import com.example.mark2.ui.dashboard.filterTasksForCalendarDate
import com.example.mark2.ui.dashboard.formatCompactShiftTag
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth

class MonthCalendarTest {

    @Test
    fun buildMondayStartMonthGrid_coversFourFiveSixRowsAndLeapYear() {
        // Dec 2026 starts on Tuesday -> Nov 30 (Mon) through Jan 3 (Sun) = 35 cells (5 rows)
        val dec2026 = buildMondayStartMonthGrid(YearMonth.of(2026, 12))
        assertEquals(35, dec2026.size)
        assertEquals(DayOfWeek.MONDAY, dec2026.first().dayOfWeek)
        assertEquals(LocalDate.of(2026, 11, 30), dec2026.first())
        assertEquals(DayOfWeek.SUNDAY, dec2026.last().dayOfWeek)
        assertEquals(LocalDate.of(2027, 1, 3), dec2026.last())

        // Aug 2026 starts on Saturday -> 6 rows (42 cells)
        val aug2026 = buildMondayStartMonthGrid(YearMonth.of(2026, 8))
        assertEquals(42, aug2026.size)
        assertEquals(DayOfWeek.MONDAY, aug2026.first().dayOfWeek)
        assertEquals(DayOfWeek.SUNDAY, aug2026.last().dayOfWeek)

        // Feb 2027 starts on Monday with 28 days -> exactly 4 rows (28 cells)
        val feb2027 = buildMondayStartMonthGrid(YearMonth.of(2027, 2))
        assertEquals(28, feb2027.size)
        assertEquals(LocalDate.of(2027, 2, 1), feb2027.first())
        assertEquals(LocalDate.of(2027, 2, 28), feb2027.last())

        // Feb 2028 is a leap year -> includes Feb 29 (35 cells)
        val feb2028 = buildMondayStartMonthGrid(YearMonth.of(2028, 2))
        assertEquals(35, feb2028.size)
        assertTrue(feb2028.contains(LocalDate.of(2028, 2, 29)))
    }

    @Test
    fun computeWeekOffsetForDate_handlesSameAdjacentAndYearBoundaryWeeks() {
        val today = LocalDate.of(2026, 12, 22) // Tue
        assertEquals(0, computeWeekOffsetForDate(LocalDate.of(2026, 12, 21), today)) // Mon same week
        assertEquals(0, computeWeekOffsetForDate(LocalDate.of(2026, 12, 27), today)) // Sun same week
        assertEquals(1, computeWeekOffsetForDate(LocalDate.of(2026, 12, 28), today)) // Mon next week
        assertEquals(1, computeWeekOffsetForDate(LocalDate.of(2027, 1, 1), today)) // Fri next week across year
        assertEquals(-1, computeWeekOffsetForDate(LocalDate.of(2026, 12, 20), today)) // Sun prev week
    }

    @Test
    fun formatCompactShiftTag_formatsRegularOffAndOverrides() {
        assertEquals("Off", formatCompactShiftTag("Off", isOff = true, isOverride = false))
        assertEquals("★Off", formatCompactShiftTag("Off", isOff = true, isOverride = true))
        assertEquals("8a", formatCompactShiftTag("8a-4p", isOff = false, isOverride = false))
        assertEquals("★10a", formatCompactShiftTag("10a-6p", isOff = false, isOverride = true))
    }

    @Test
    fun filterTasksForCalendarDate_pinsExactDatesAndPreventsLegacyDuplication() {
        val logicalToday = LocalDate.of(2026, 12, 22) // Tue
        val tasks = listOf(
            TaskItem(title = "Pinned", assignedDay = "Thu", scheduledDate = "2026-12-24"),
            TaskItem(title = "Completed", assignedDay = "Thu", scheduledDate = "2026-12-24", completed = true),
            TaskItem(title = "Benched", assignedDay = "Thu", scheduledDate = "2026-12-24", isBenched = true),
            TaskItem(title = "LegacyUndated", assignedDay = "Tue", scheduledDate = "")
        )

        val thuDec24 = filterTasksForCalendarDate(tasks, LocalDate.of(2026, 12, 24), logicalToday)
        assertEquals(listOf("Pinned"), thuDec24.map { it.title })

        val tueCurrentWeek = filterTasksForCalendarDate(tasks, LocalDate.of(2026, 12, 22), logicalToday)
        assertEquals(listOf("LegacyUndated"), tueCurrentWeek.map { it.title })

        val tueNextWeek = filterTasksForCalendarDate(tasks, LocalDate.of(2026, 12, 29), logicalToday)
        assertTrue(tueNextWeek.isEmpty())
    }

    @Test
    fun filterChoresForCalendarDate_surfacesOffDayChoresOnlyFromTodayOnward() {
        val logicalToday = LocalDate.of(2026, 12, 22) // Tue
        val chores = listOf(
            ChoreItem(title = "Laundry", assignedDay = "Weekend", intervalCount = 1, intervalUnit = "Weeks"),
            ChoreItem(title = "DoneToday", assignedDay = "Tue", lastCompleted = "2026-12-22", intervalCount = 1, intervalUnit = "Weeks"),
            ChoreItem(title = "PinnedNextDue", assignedDay = "Thu", nextDue = "2026-12-24", intervalCount = 1, intervalUnit = "Weeks")
        )
        val offDays = listOf("Tue", "Wed")

        // Past off day stays clean
        assertTrue(filterChoresForCalendarDate(chores, LocalDate.of(2026, 12, 16), logicalToday, isOffDay = true, offDays = offDays).isEmpty())

        // Today (off day) shows Laundry, excludes already-completed DoneToday
        val todayChores = filterChoresForCalendarDate(chores, logicalToday, logicalToday, isOffDay = true, offDays = offDays)
        assertEquals(listOf("Laundry"), todayChores.map { it.title })

        // Work day hides generic off-day chores but shows explicitly pinned nextDue chore
        val workDayChores = filterChoresForCalendarDate(chores, LocalDate.of(2026, 12, 24), logicalToday, isOffDay = false, offDays = offDays)
        assertEquals(listOf("PinnedNextDue"), workDayChores.map { it.title })
    }

    @Test
    fun buildDayCellChips_ordersEventsThenTasksThenChores() {
        val chips = buildDayCellChips(
            events = listOf(CalendarEventItem(title = "Dentist")),
            tasks = listOf(TaskItem(title = "Buy milk")),
            chores = listOf(ChoreItem(title = "Laundry"))
        )
        assertEquals(
            listOf(CalendarChipKind.EVENT, CalendarChipKind.TASK, CalendarChipKind.CHORE),
            chips.map { it.kind }
        )
        assertEquals("Laundry", chips.last().label)
    }

    @Test
    fun resolveConcreteWeekdayDate_alwaysEmitsValidIsoDateForTargetWeekday() {
        val ref = LocalDate.of(2026, 12, 22) // Tue
        assertEquals("Tue" to "2026-12-22", VaultRepository.resolveConcreteWeekdayDate("Today", ref))
        assertEquals("Wed" to "2026-12-23", VaultRepository.resolveConcreteWeekdayDate("Wed", ref))
        assertEquals("Mon" to "2026-12-28", VaultRepository.resolveConcreteWeekdayDate("Monday", ref))
        assertEquals("Sat" to "2026-12-26", VaultRepository.resolveConcreteWeekdayDate("Weekend", ref, setOf("Sat", "Sun")))
        assertEquals("Tue" to "2026-12-22", VaultRepository.resolveConcreteWeekdayDate("Weekend", ref, setOf("Tue", "Wed")))
    }

    @Test
    fun resolveEventSortMinutes_sortsAllDayAndMixed12h24hChronologically() {
        val labels = listOf(
            false to "6:30 PM",
            false to "10:00 AM",
            true to "All-day",
            false to "2:00 PM",
            false to "9:00 AM",
            false to "14:15"
        )
        val sorted = labels.sortedBy { (allDay, time) -> VaultRepository.resolveEventSortMinutes(allDay, time) }
            .map { it.second }
        assertEquals(
            listOf("All-day", "9:00 AM", "10:00 AM", "2:00 PM", "14:15", "6:30 PM"),
            sorted
        )
    }

    @Test
    fun computeEndTimeLabel_addsDurationAcrossHourAndMidnight() {
        assertEquals("3:30 PM", computeEndTimeLabel(14, 30, 60, is24Hour = false))
        assertEquals("00:30", computeEndTimeLabel(23, 30, 60, is24Hour = true))
    }
}
