package com.example.mark2

import com.example.mark2.core.ScheduleTimeFormatter
import com.example.mark2.data.HabitItem
import com.example.mark2.data.normalizeHabitName
import com.example.mark2.domain.SchedulePhaseResolver
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.util.Locale

class P0P1FixesTest {

    @Test
    fun androidManifestRemovesManageExternalStorageAndLegacyStoragePermissions() {
        val candidates = listOf(
            File("src/main/AndroidManifest.xml"),
            File("app/src/main/AndroidManifest.xml")
        )
        val manifestFile = candidates.firstOrNull { it.exists() && it.isFile }
        assertNotNull("AndroidManifest.xml must exist", manifestFile)

        val content = manifestFile!!.readText(Charsets.UTF_8)
        assertFalse(
            "MANAGE_EXTERNAL_STORAGE must be removed in favor of Scoped Storage SAF",
            content.contains("android.permission.MANAGE_EXTERNAL_STORAGE")
        )
        assertFalse(content.contains("android.permission.READ_EXTERNAL_STORAGE"))
        assertFalse(content.contains("android.permission.WRITE_EXTERNAL_STORAGE"))
    }

    @Test
    fun normalizeHabitNameProducesConsistentTitleCaseAndHabitItemRoundTripsReminderTime() {
        assertEquals("Reading", normalizeHabitName("reading"))
        assertEquals("Reading", normalizeHabitName("READING"))
        assertEquals("Reading", normalizeHabitName("rEaDiNg"))
        assertEquals("Reading", normalizeHabitName("  reading  "))
        assertEquals("Morning Walk", normalizeHabitName("morning   walk"))
        assertEquals("Check-In", normalizeHabitName("check-in"))
        assertEquals("", normalizeHabitName("   "))

        val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }
        val legacy = json.decodeFromString<HabitItem>("""{"name":"reading","target":5}""")
        assertEquals("Reading", legacy.normalizedDisplayName())
        assertEquals("", legacy.reminderTime)

        val withTime = HabitItem(name = "Reading", target = 7, reminderTime = "08:30")
        val encoded = json.encodeToString(withTime)
        val decoded = json.decodeFromString<HabitItem>(encoded)
        assertEquals("Reading", decoded.name)
        assertEquals("08:30", decoded.reminderTime)
    }

    @Test
    fun scheduleTimeFormatterHandles12hAnd24hLocalesAndCanonicalShiftWindows() {
        assertEquals("08:30", ScheduleTimeFormatter.formatCanonical24h(8, 30))
        assertEquals("00:05", ScheduleTimeFormatter.formatCanonical24h(0, 5))
        assertEquals("20:15", ScheduleTimeFormatter.formatTimeForDisplay(20, 15, is24Hour = true, locale = Locale.US))
        assertEquals("8:15 PM", ScheduleTimeFormatter.formatTimeForDisplay(20, 15, is24Hour = false, locale = Locale.US))
        assertEquals("12:00 AM", ScheduleTimeFormatter.formatTimeForDisplay(0, 0, is24Hour = false, locale = Locale.US))
        assertEquals("12:30 PM", ScheduleTimeFormatter.formatTimeForDisplay(12, 30, is24Hour = false, locale = Locale.US))

        assertEquals(8 to 30, ScheduleTimeFormatter.parseTimeString("08:30"))
        assertEquals(20 to 15, ScheduleTimeFormatter.parseTimeString("8:15 PM"))
        assertEquals(0 to 0, ScheduleTimeFormatter.parseTimeString("12:00 AM"))
        assertEquals(12 to 30, ScheduleTimeFormatter.parseTimeString("12:30 PM"))
        assertEquals(20 to 0, ScheduleTimeFormatter.parseTimeString("8 PM"))
        assertNull(ScheduleTimeFormatter.parseTimeString("invalid"))
        assertNull(ScheduleTimeFormatter.parseTimeString("25:00"))

        assertEquals("8:30 AM", ScheduleTimeFormatter.formatTimeStringForDisplay("08:30", is24Hour = false, locale = Locale.US))
        assertEquals("20:15", ScheduleTimeFormatter.formatTimeStringForDisplay("8:15 PM", is24Hour = true, locale = Locale.US))

        val canonicalShift = ScheduleTimeFormatter.formatShiftWindowCanonical(9, 0, 17, 0)
        assertEquals("9:00 AM - 5:00 PM", canonicalShift)
        assertNotNull(
            "Canonical shift window must parse cleanly in SchedulePhaseResolver",
            SchedulePhaseResolver.parseShiftWindow(canonicalShift)
        )
    }
}
