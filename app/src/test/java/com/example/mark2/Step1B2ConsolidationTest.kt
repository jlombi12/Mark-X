package com.example.mark2

import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkReminderScheduler
import com.example.mark2.domain.Planner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime

class Step1B2ConsolidationTest {

    @Test
    fun reminderSchedulerNormalizesExtraTrailingZeroMinutes() {
        val baseNow = LocalDateTime.of(2026, 12, 16, 10, 0)

        val resolvedPm = MarkReminderScheduler.resolveReminderTime(
            whenHint = "1:000 PM",
            title = "Start prep",
            now = baseNow
        )
        assertEquals("13:00", resolvedPm.timeHhmm)
        assertNotEquals("20:00", resolvedPm.timeHhmm)
        assertFalse(MarkReminderScheduler.hasUnparsedColonClockTime("1:000 PM"))

        val resolvedAm = MarkReminderScheduler.resolveReminderTime(
            whenHint = "tomorrow 7:300am",
            title = "Stretch",
            now = baseNow
        )
        assertEquals("07:30", resolvedAm.timeHhmm)
        assertFalse(MarkReminderScheduler.hasUnparsedColonClockTime("tomorrow 7:300am"))

        assertTrue(MarkReminderScheduler.hasUnparsedColonClockTime("1:005 PM"))
        assertTrue(MarkReminderScheduler.hasUnparsedColonClockTime("1:75 PM"))
        assertFalse(MarkReminderScheduler.hasUnparsedColonClockTime("tonight"))
    }

    @Test
    fun canonicalSatelliteFilesIncludeAllSixSystemStateJsonSatellites() {
        val satellites = MarkConfig.canonicalSatelliteFiles()
        val expectedStateFiles = listOf(
            MarkConfig.WELLNESS_CHECKINS_JSON,
            MarkConfig.WORKSPACE_UI_STATE_JSON,
            MarkConfig.FRIDGE_POSTITS_JSON,
            MarkConfig.DESK_PILLARS_JSON,
            MarkConfig.PORTFOLIO_JSON,
            MarkConfig.DESK_SECTOR_REPORTS_JSON
        )

        expectedStateFiles.forEach { stateFile ->
            assertTrue(
                "Expected ${stateFile.path} in canonicalSatelliteFiles()",
                satellites.any { it.path == stateFile.path }
            )
            assertEquals("state", stateFile.parentFile?.name)
            assertEquals("10_System", stateFile.parentFile?.parentFile?.name)
        }
    }

    @Test
    fun plannerRoutesIdeasNotesToCanonicalFolder() {
        assertEquals("02_Ideas_Goals_Projects", MarkConfig.FOLDER_PROJECTS.name)
        assertEquals("02_Ideas_Goals_Projects", Planner.resolveCanonicalNoteFolder(null))
        assertEquals("02_Ideas_Goals_Projects", Planner.resolveCanonicalNoteFolder("02_Ideas_Projects_Goals"))
        assertEquals("02_Ideas_Goals_Projects", Planner.resolveCanonicalNoteFolder("Ideas"))
        assertEquals("04_Library", Planner.resolveCanonicalNoteFolder("04_Library"))
    }
}
