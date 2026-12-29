package com.example.mark2.data

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import android.util.Log
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

data class DeviceCalendarInfo(
    val id: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val color: Int,
    val isPrimary: Boolean,
    val isWritable: Boolean
)

data class DeviceCalendarEvent(
    val androidEventId: Long,
    val calendarId: Long,
    val calendarName: String,
    val title: String,
    val dateIso: String,         // yyyy-MM-dd
    val dayShort: String,        // Mon, Tue, ...
    val startTimeLabel: String,  // "All-day" or "2:30 PM"
    val endTimeLabel: String,    // "" or "3:30 PM"
    val startMillis: Long,
    val endMillis: Long,
    val allDay: Boolean,
    val location: String,
    val description: String
)

data class RecurringShiftCandidate(
    val title: String,
    val calendarId: Long,
    val calendarName: String,
    val occurrenceCount: Int
)

/**
 * 100% offline 2-way bridge to Android's CalendarContract provider.
 * Syncs automatically with both Google Calendar and Samsung Calendar on-device
 * (plus any subscribed .ics feeds like Sling).
 */
object AndroidCalendarBridge {
    private const val TAG = "AndroidCalendarBridge"

    fun hasReadPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED

    fun hasWritePermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) ==
                PackageManager.PERMISSION_GRANTED

    fun hasFullPermissions(context: Context): Boolean =
        hasReadPermission(context) && hasWritePermission(context)

    fun listCalendars(context: Context): List<DeviceCalendarInfo> {
        if (!hasReadPermission(context)) return emptyList()

        val projection = arrayOf(
            CalendarContract.Calendars._ID,
            CalendarContract.Calendars.CALENDAR_DISPLAY_NAME,
            CalendarContract.Calendars.ACCOUNT_NAME,
            CalendarContract.Calendars.ACCOUNT_TYPE,
            CalendarContract.Calendars.CALENDAR_COLOR,
            CalendarContract.Calendars.IS_PRIMARY,
            CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL,
            CalendarContract.Calendars.VISIBLE
        )

        val result = mutableListOf<DeviceCalendarInfo>()
        runCatching {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                projection,
                "${CalendarContract.Calendars.VISIBLE} = 1",
                null,
                "${CalendarContract.Calendars.IS_PRIMARY} DESC, ${CalendarContract.Calendars.CALENDAR_DISPLAY_NAME} ASC"
            )?.use { cursor ->
                val idxId = cursor.getColumnIndex(CalendarContract.Calendars._ID)
                val idxName = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_DISPLAY_NAME)
                val idxAccount = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_NAME)
                val idxType = cursor.getColumnIndex(CalendarContract.Calendars.ACCOUNT_TYPE)
                val idxColor = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_COLOR)
                val idxPrimary = cursor.getColumnIndex(CalendarContract.Calendars.IS_PRIMARY)
                val idxAccess = cursor.getColumnIndex(CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL)

                while (cursor.moveToNext()) {
                    val access = if (idxAccess >= 0) cursor.getInt(idxAccess) else 0
                    result.add(
                        DeviceCalendarInfo(
                            id = cursor.getLong(idxId),
                            displayName = cursor.getString(idxName).orEmpty().ifBlank { "Calendar" },
                            accountName = cursor.getString(idxAccount).orEmpty(),
                            accountType = cursor.getString(idxType).orEmpty(),
                            color = if (idxColor >= 0) cursor.getInt(idxColor) else 0xFF38BDF8.toInt(),
                            isPrimary = idxPrimary >= 0 && cursor.getInt(idxPrimary) == 1,
                            isWritable = access >= CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR
                        )
                    )
                }
            }
        }.onFailure { e ->
            Log.e(TAG, "Failed listing device calendars: ${e.message}", e)
        }
        return result
    }

    fun findDefaultWritableCalendarId(context: Context, preferredId: Long? = null): Long? {
        val writable = listCalendars(context).filter { it.isWritable }
        if (writable.isEmpty()) return null
        if (preferredId != null && preferredId > 0L) {
            writable.firstOrNull { it.id == preferredId }?.let { return it.id }
        }
        return writable.firstOrNull { it.isPrimary }?.id
            ?: writable.firstOrNull { it.accountType.contains("google", ignoreCase = true) }?.id
            ?: writable.first().id
    }

    /**
     * Reads expanded event instances (including recurring events) across [daysBack] to [daysAhead].
     * If [allowedCalendarIds] is empty, reads all visible calendars on the device.
     */
    fun fetchEventsWindow(
        context: Context,
        daysBack: Int = 1,
        daysAhead: Int = 30,
        allowedCalendarIds: Set<Long> = emptySet()
    ): List<DeviceCalendarEvent> {
        if (!hasReadPermission(context)) return emptyList()

        val startCal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -daysBack)
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val endCal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, daysAhead)
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 59)
            set(Calendar.SECOND, 59)
            set(Calendar.MILLISECOND, 999)
        }

        return fetchEventsRange(
            context = context,
            startMillis = startCal.timeInMillis,
            endMillis = endCal.timeInMillis,
            allowedCalendarIds = allowedCalendarIds
        )
    }

    /**
     * Fetches expanded event instances for the full Monday-start visible month grid of [yearMonth].
     * Pads query range by +-1 day so UTC-midnight all-day events are never dropped across timezones,
     * then filters strictly to the visible grid ISO dates.
     */
    fun fetchEventsForMonthGrid(
        context: Context,
        yearMonth: YearMonth,
        allowedCalendarIds: Set<Long> = emptySet()
    ): List<DeviceCalendarEvent> {
        if (!hasReadPermission(context)) return emptyList()

        val gridStart = yearMonth.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
        val gridEnd = yearMonth.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
        val zone = ZoneId.systemDefault()
        val queryStartMs = gridStart.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val queryEndMs = gridEnd.plusDays(2).atStartOfDay(zone).toInstant().toEpochMilli() - 1L
        val gridStartIso = gridStart.toString()
        val gridEndIso = gridEnd.toString()

        return fetchEventsRange(
            context = context,
            startMillis = queryStartMs,
            endMillis = queryEndMs,
            allowedCalendarIds = allowedCalendarIds
        ).filter { it.dateIso in gridStartIso..gridEndIso }
    }

    /**
     * Reads expanded event instances (including recurring events) between [startMillis] and [endMillis].
     * If [allowedCalendarIds] is empty, reads all visible calendars on the device.
     */
    fun fetchEventsRange(
        context: Context,
        startMillis: Long,
        endMillis: Long,
        allowedCalendarIds: Set<Long> = emptySet()
    ): List<DeviceCalendarEvent> {
        if (!hasReadPermission(context)) return emptyList()

        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().apply {
            ContentUris.appendId(this, startMillis)
            ContentUris.appendId(this, endMillis)
        }.build()

        val projection = arrayOf(
            CalendarContract.Instances.EVENT_ID,
            CalendarContract.Instances.CALENDAR_ID,
            CalendarContract.Instances.CALENDAR_DISPLAY_NAME,
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END,
            CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.EVENT_LOCATION,
            CalendarContract.Instances.DESCRIPTION,
            CalendarContract.Instances.STATUS
        )

        val localIsoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val localDayFmt = SimpleDateFormat("EEE", Locale.US)
        val localTimeFmt = SimpleDateFormat("h:mm a", Locale.US)

        val utcTz = TimeZone.getTimeZone("UTC")
        val utcIsoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = utcTz }
        val utcDayFmt = SimpleDateFormat("EEE", Locale.US).apply { timeZone = utcTz }

        val events = mutableListOf<DeviceCalendarEvent>()
        runCatching {
            context.contentResolver.query(
                uri,
                projection,
                null,
                null,
                "${CalendarContract.Instances.BEGIN} ASC"
            )?.use { cursor ->
                val idxEventId = cursor.getColumnIndex(CalendarContract.Instances.EVENT_ID)
                val idxCalId = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_ID)
                val idxCalName = cursor.getColumnIndex(CalendarContract.Instances.CALENDAR_DISPLAY_NAME)
                val idxTitle = cursor.getColumnIndex(CalendarContract.Instances.TITLE)
                val idxBegin = cursor.getColumnIndex(CalendarContract.Instances.BEGIN)
                val idxEnd = cursor.getColumnIndex(CalendarContract.Instances.END)
                val idxAllDay = cursor.getColumnIndex(CalendarContract.Instances.ALL_DAY)
                val idxLocation = cursor.getColumnIndex(CalendarContract.Instances.EVENT_LOCATION)
                val idxDesc = cursor.getColumnIndex(CalendarContract.Instances.DESCRIPTION)
                val idxStatus = cursor.getColumnIndex(CalendarContract.Instances.STATUS)

                while (cursor.moveToNext()) {
                    val status = if (idxStatus >= 0) cursor.getInt(idxStatus) else CalendarContract.Events.STATUS_CONFIRMED
                    if (status == CalendarContract.Events.STATUS_CANCELED) continue

                    val calId = cursor.getLong(idxCalId)
                    if (allowedCalendarIds.isNotEmpty() && calId !in allowedCalendarIds) continue

                    val title = cursor.getString(idxTitle).orEmpty().trim()
                    if (title.isBlank()) continue

                    val beginMs = cursor.getLong(idxBegin)
                    val endMs = cursor.getLong(idxEnd)
                    val isAllDay = idxAllDay >= 0 && cursor.getInt(idxAllDay) == 1

                    val beginDate = Date(beginMs)
                    val dateIso = if (isAllDay) utcIsoFmt.format(beginDate) else localIsoFmt.format(beginDate)
                    val dayShort = if (isAllDay) utcDayFmt.format(beginDate) else localDayFmt.format(beginDate)
                    val startLabel = if (isAllDay) "All-day" else localTimeFmt.format(beginDate)
                    val endLabel = if (isAllDay || endMs <= beginMs) "" else localTimeFmt.format(Date(endMs))

                    events.add(
                        DeviceCalendarEvent(
                            androidEventId = cursor.getLong(idxEventId),
                            calendarId = calId,
                            calendarName = cursor.getString(idxCalName).orEmpty().ifBlank { "Calendar" },
                            title = title,
                            dateIso = dateIso,
                            dayShort = dayShort,
                            startTimeLabel = startLabel,
                            endTimeLabel = endLabel,
                            startMillis = beginMs,
                            endMillis = endMs,
                            allDay = isAllDay,
                            location = cursor.getString(idxLocation).orEmpty().trim(),
                            description = cursor.getString(idxDesc).orEmpty().trim()
                        )
                    )
                }
            }
        }.onFailure { e ->
            Log.e(TAG, "Failed fetching calendar instances: ${e.message}", e)
        }

        return events.distinctBy { "${it.androidEventId}_${it.startMillis}" }
    }

    /**
     * Inserts a new event into the specified Android calendar.
     * Returns the new Android event ID on success (used for deduplication & 1-Tap Undo), or null on failure.
     */
    fun insertEvent(
        context: Context,
        calendarId: Long,
        title: String,
        startMillis: Long,
        endMillis: Long,
        allDay: Boolean = false,
        location: String = "",
        description: String = ""
    ): Long? {
        if (!hasWritePermission(context) || calendarId <= 0L || title.isBlank()) return null

        val safeEnd = if (endMillis > startMillis) endMillis else {
            startMillis + if (allDay) 86_400_000L else 3_600_000L
        }

        val values = ContentValues().apply {
            put(CalendarContract.Events.CALENDAR_ID, calendarId)
            put(CalendarContract.Events.TITLE, title.trim())
            put(CalendarContract.Events.DTSTART, startMillis)
            put(CalendarContract.Events.DTEND, safeEnd)
            put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
            put(CalendarContract.Events.EVENT_TIMEZONE, if (allDay) "UTC" else TimeZone.getDefault().id)
            if (location.isNotBlank()) put(CalendarContract.Events.EVENT_LOCATION, location.trim())
            if (description.isNotBlank()) put(CalendarContract.Events.DESCRIPTION, description.trim())
        }

        return runCatching {
            val insertedUri = context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)
            insertedUri?.lastPathSegment?.toLongOrNull()
        }.onFailure { e ->
            Log.e(TAG, "Failed inserting calendar event: ${e.message}", e)
        }.getOrNull()
    }

    /**
     * Convenience writer accepting Mark's standard date/time strings
     * (date: "yyyy-MM-dd" or "MM/dd/yyyy", time: "2:30 PM", "14:30", or blank/"All-day").
     */
    fun insertEventFromStrings(
        context: Context,
        calendarId: Long,
        title: String,
        dateStr: String,
        startTimeStr: String = "",
        durationMinutes: Int = 60,
        allDay: Boolean = false,
        location: String = "",
        description: String = ""
    ): Long? {
        val ymd = parseDateYmd(dateStr) ?: return null
        val isAllDay = allDay || startTimeStr.isBlank() || startTimeStr.equals("All-day", ignoreCase = true)

        return if (isAllDay) {
            val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(ymd.first, ymd.second - 1, ymd.third, 0, 0, 0)
            }
            val startMs = utcCal.timeInMillis
            utcCal.add(Calendar.DAY_OF_MONTH, 1)
            val endMs = utcCal.timeInMillis
            insertEvent(
                context = context,
                calendarId = calendarId,
                title = title,
                startMillis = startMs,
                endMillis = endMs,
                allDay = true,
                location = location,
                description = description
            )
        } else {
            val (hm, parsedDuration) = parseTimeRange(startTimeStr) ?: ((9 to 0) to null)
            val effectiveDuration = (parsedDuration ?: durationMinutes).coerceIn(15, 720)
            val localCal = Calendar.getInstance().apply {
                set(ymd.first, ymd.second - 1, ymd.third, hm.first, hm.second, 0)
                set(Calendar.MILLISECOND, 0)
            }
            val startMs = localCal.timeInMillis
            val endMs = startMs + (effectiveDuration * 60_000L)
            insertEvent(
                context = context,
                calendarId = calendarId,
                title = title,
                startMillis = startMs,
                endMillis = endMs,
                allDay = false,
                location = location,
                description = description
            )
        }
    }

    fun updateEvent(
        context: Context,
        androidEventId: Long,
        title: String? = null,
        startMillis: Long? = null,
        endMillis: Long? = null,
        allDay: Boolean? = null,
        location: String? = null,
        description: String? = null
    ): Boolean {
        if (!hasWritePermission(context) || androidEventId <= 0L) return false
        val values = ContentValues().apply {
            title?.let { put(CalendarContract.Events.TITLE, it.trim()) }
            startMillis?.let { put(CalendarContract.Events.DTSTART, it) }
            endMillis?.let { put(CalendarContract.Events.DTEND, it) }
            allDay?.let {
                put(CalendarContract.Events.ALL_DAY, if (it) 1 else 0)
                put(CalendarContract.Events.EVENT_TIMEZONE, if (it) "UTC" else TimeZone.getDefault().id)
            }
            location?.let { put(CalendarContract.Events.EVENT_LOCATION, it.trim()) }
            description?.let { put(CalendarContract.Events.DESCRIPTION, it.trim()) }
        }
        if (values.size() == 0) return false

        return runCatching {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, androidEventId)
            context.contentResolver.update(uri, values, null, null) > 0
        }.onFailure { e ->
            Log.e(TAG, "Failed updating calendar event $androidEventId: ${e.message}", e)
        }.getOrDefault(false)
    }

    fun deleteEvent(context: Context, androidEventId: Long): Boolean {
        if (!hasWritePermission(context) || androidEventId <= 0L) return false
        return runCatching {
            val uri = ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, androidEventId)
            context.contentResolver.delete(uri, null, null) > 0
        }.onFailure { e ->
            Log.e(TAG, "Failed deleting calendar event $androidEventId: ${e.message}", e)
        }.getOrDefault(false)
    }

    private fun parseDateYmd(raw: String): Triple<Int, Int, Int>? {
        val clean = raw.trim()
        Regex("""^(\d{4})-(\d{1,2})-(\d{1,2})$""").matchEntire(clean)?.let { m ->
            return Triple(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt())
        }
        Regex("""^(\d{1,2})/(\d{1,2})/(\d{4})$""").matchEntire(clean)?.let { m ->
            return Triple(m.groupValues[3].toInt(), m.groupValues[1].toInt(), m.groupValues[2].toInt())
        }
        return null
    }

    private fun parseTimeRange(raw: String): Pair<Pair<Int, Int>, Int?>? {
        val clean = raw.trim()
            .replace(Regex("""(?i)a\.m\.?"""), "AM")
            .replace(Regex("""(?i)p\.m\.?"""), "PM")
        val parts = clean.split(Regex("""\s*(?:-|–|—|\bto\b)\s*""", RegexOption.IGNORE_CASE))
        if (parts.size == 2) {
            val endHm = parseTimeHm(parts[1])
            val endMeridiem = Regex("""(?i)(AM|PM)\b""").find(parts[1])?.groupValues?.get(1)
            val startHasMeridiem = Regex("""(?i)(AM|PM)\b""").containsMatchIn(parts[0])

            val startHm = if (endMeridiem != null && !startHasMeridiem) {
                val inherited = parseTimeHm("${parts[0].trim()} $endMeridiem")
                val rawStart = parseTimeHm(parts[0])
                if (inherited != null && endHm != null &&
                    (inherited.first * 60 + inherited.second) < (endHm.first * 60 + endHm.second)
                ) {
                    inherited
                } else {
                    rawStart ?: inherited
                }
            } else {
                parseTimeHm(parts[0])
            } ?: return null

            val startMin = startHm.first * 60 + startHm.second
            val endMin = endHm?.let { it.first * 60 + it.second }
            val duration = if (endMin != null && endMin > startMin) (endMin - startMin) else null
            return startHm to duration
        }
        val single = parseTimeHm(clean) ?: return null
        return single to null
    }

    private fun parseTimeHm(raw: String): Pair<Int, Int>? {
        val clean = raw.trim()
            .replace(Regex("""\d{4}-\d{1,2}-\d{1,2}[T\s]+"""), "")
            .replace(Regex("""(?i)a\.m\.?"""), "AM")
            .replace(Regex("""(?i)p\.m\.?"""), "PM")
            .uppercase(Locale.US)

        if (clean.contains("NOON")) return 12 to 0
        if (clean.contains("MIDNIGHT")) return 0 to 0

        val m = Regex("""\b(\d{1,2})(?::(\d{2}))?(?::\d{2})?\s*(AM|PM)?\b""").find(clean) ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val minute = m.groupValues[2].toIntOrNull() ?: 0
        val amPm = m.groupValues[3]
        if (amPm == "PM" && hour in 1..11) hour += 12
        if (amPm == "AM" && hour == 12) hour = 0
        if (hour !in 0..23 || minute !in 0..59) return null
        return hour to minute
    }

    /**
     * Scans [events] and returns the top recurring event titles (occurring on >= 2 distinct days),
     * sorted descending by occurrence count (tie-breaking timed events ahead of all-day, then A–Z).
     * One-off events (count == 1) are strictly excluded.
     */
    fun detectRecurringShiftCandidates(
        events: List<DeviceCalendarEvent>,
        maxCandidates: Int = 5
    ): List<RecurringShiftCandidate> {
        if (maxCandidates <= 0 || events.isEmpty()) return emptyList()
        data class GroupedCandidate(
            val title: String,
            val calendarId: Long,
            val calendarName: String,
            val distinctDays: Int,
            val hasTimedEvent: Boolean
        )
        return events
            .filter { it.title.isNotBlank() && it.dateIso.isNotBlank() }
            .groupBy { it.calendarId to it.title.trim().lowercase(Locale.US) }
            .mapNotNull { (_, group) ->
                val distinctDays = group.map { it.dateIso }.distinct().size
                if (distinctDays < 2) return@mapNotNull null
                val preferredTitle = group
                    .groupingBy { it.title.trim() }
                    .eachCount()
                    .maxByOrNull { it.value }
                    ?.key
                    ?: group.first().title.trim()
                val calName = group.firstOrNull { it.calendarName.isNotBlank() }?.calendarName.orEmpty()
                GroupedCandidate(
                    title = preferredTitle,
                    calendarId = group.first().calendarId,
                    calendarName = calName,
                    distinctDays = distinctDays,
                    hasTimedEvent = group.any { !it.allDay }
                )
            }
            .sortedWith(
                compareByDescending<GroupedCandidate> { it.distinctDays }
                    .thenByDescending { it.hasTimedEvent }
                    .thenBy { it.title.lowercase(Locale.US) }
            )
            .take(maxCandidates)
            .map {
                RecurringShiftCandidate(
                    title = it.title,
                    calendarId = it.calendarId,
                    calendarName = it.calendarName,
                    occurrenceCount = it.distinctDays
                )
            }
    }

    /**
     * Convenience wrapper scanning the next 30 days on-device for recurring work-shift titles.
     */
    fun detectRecurringShiftCandidatesInNext30Days(
        context: Context,
        maxCandidates: Int = 5
    ): List<RecurringShiftCandidate> {
        val events = fetchEventsWindow(context = context, daysBack = 0, daysAhead = 30)
        return detectRecurringShiftCandidates(events = events, maxCandidates = maxCandidates)
    }
}