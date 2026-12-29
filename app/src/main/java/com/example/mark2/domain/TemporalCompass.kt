package com.example.mark2.domain

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import com.example.mark2.core.MarkConfig
import kotlinx.serialization.Serializable
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.roundToInt

@Serializable
data class ContextZone(
    val tag: String,               // e.g. "Home", "Work", "Gym", "Favorite Cafe"
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    val radiusMeters: Float = 250f,
    val addressHint: String = "",
    val notes: String = ""
)

data class TemporalSnapshot(
    val currentClock: String,
    val biologicalDayCode: String,
    val phaseName: String,
    val phaseDetail: String,
    val nextRestWindow: String,
    val locationStatus: String,
    val rawLat: Double?,
    val rawLng: Double?,
    val areaHint: String,
    val missingCoreZones: List<String>,
    val cadenceRule: String
)

object TemporalCompass {

    fun loadSavedZones(): List<ContextZone> =
        SavedPlacesManager.loadPlaces().map { it.toLegacyContextZone() }

    fun saveZone(zone: ContextZone) {
        SavedPlacesManager.savePlace(
            SavedPlace(
                name = zone.tag.trim(),
                latitude = zone.lat,
                longitude = zone.lng,
                radiusMeters = zone.radiusMeters.toInt().takeIf {
                    it in SavedPlacesManager.MIN_RADIUS_METERS..SavedPlacesManager.MAX_RADIUS_METERS
                } ?: SavedPlacesManager.DEFAULT_RADIUS_METERS,
                addressHint = zone.addressHint,
                notes = zone.notes
            )
        )
    }

    fun deleteZone(tag: String): Boolean = SavedPlacesManager.deletePlace(tag)

    fun saveNamedPlace(tag: String, addressHint: String, notes: String = ""): String {
        val cleanTag = SavedPlacesManager.formatPlaceTitle(tag)
        if (cleanTag.isBlank()) return "Skipped blank zone name."
        val saved = SavedPlacesManager.savePlace(
            SavedPlace(
                name = cleanTag,
                latitude = 0.0,
                longitude = 0.0,
                radiusMeters = SavedPlacesManager.DEFAULT_RADIUS_METERS,
                addressHint = addressHint.trim(),
                notes = notes.trim()
            )
        )
        return "Saved place '${saved.name}' (${addressHint.trim().ifBlank { "no address" }})"
    }

    fun pinCurrentLocationAsZone(
        context: Context,
        tag: String,
        notes: String = "",
        radiusMeters: Int = SavedPlacesManager.DEFAULT_RADIUS_METERS
    ): String {
        val result = SavedPlacesManager.pinCurrentSpot(
            context = context,
            name = tag,
            radiusMeters = radiusMeters,
            notes = notes
        )
        val place = result.place
        return if (result.success && result.usedGpsCoordinates && place != null) {
            "Pinned '${place.name}' at ${place.addressHint.ifBlank { "current spot" }} (${String.format(Locale.US, "%.4f, %.4f", place.latitude, place.longitude)})"
        } else {
            "Could not read device location to pin '$tag' (check location permissions)."
        }
    }

    /**
     * Pure helper returning only coarse zone status (`"At [Home]"` or `"Away"`) with zero
     * street addresses, GPS coordinates, or raw URLs.
     */
    fun formatCoarseZoneStatus(matchedZoneTag: String?): String {
        val cleanTag = matchedZoneTag?.trim().orEmpty()
        return if (cleanTag.isNotBlank()) "At [$cleanTag]" else "Away"
    }

    /**
     * Resolves coarse live zone status (`"At [Home]"` or `"Away"`) without leaking street
     * addresses or GPS coordinates into LLM context.
     */
    fun buildCoarseZoneStatus(context: Context): String {
        val savedZones = loadSavedZones()
        val (deviceLoc, _) = readPassiveDeviceLocation(context)
        val matchedTag = if (deviceLoc != null) {
            val withCoords = savedZones.filter { it.lat != 0.0 || it.lng != 0.0 }
            val nearest = withCoords.map { zone ->
                val dist = FloatArray(1)
                Location.distanceBetween(deviceLoc.latitude, deviceLoc.longitude, zone.lat, zone.lng, dist)
                zone to dist[0]
            }.minByOrNull { it.second }
            if (nearest != null && nearest.second <= nearest.first.radiusMeters) {
                nearest.first.tag
            } else {
                null
            }
        } else {
            null
        }
        return formatCoarseZoneStatus(matchedTag)
    }

    /**
     * Compact, privacy-safe location summary injected into LLM context: exposes ONLY coarse
     * zone status (`"At [Home]"` or `"Away"`) and saved zone tag names (no street addresses or GPS URLs).
     */
    fun buildCompactLocationSummary(context: Context): String {
        val savedZones = loadSavedZones()
        val liveStatus = buildCoarseZoneStatus(context)
        val zonesText = if (savedZones.isEmpty()) {
            "None saved yet"
        } else {
            savedZones.joinToString("; ") { it.tag }
        }

        return "- Location Now: $liveStatus\n- Saved Zones: $zonesText"
    }

    fun buildTemporalCompassPrompt(
        context: Context,
        workSchedule: Map<String, String>,
        scheduleOverrides: Map<String, String> = emptyMap()
    ): String {
        val snap = evaluateNow(context, workSchedule, scheduleOverrides)
        val savedZones = loadSavedZones()
        val savedZonesSummary = if (savedZones.isEmpty()) {
            "None"
        } else {
            savedZones.joinToString("; ") { z ->
                val note = if (z.notes.isNotBlank()) " (${z.notes})" else ""
                "${z.tag}: ${z.addressHint.ifBlank { "GPS pinned" }}$note"
            }
        }

        val blueprintLine = if (snap.missingCoreZones.isNotEmpty() && snap.rawLat != null) {
            "LOCATION LEARNING BLUEPRINT: Core zone(s) [${snap.missingCoreZones.joinToString(", ")}] are not yet saved in context_zones.json. " +
                    "When natural, ask if they are at ${snap.missingCoreZones.first()} (near ${snap.areaHint}). " +
                    "When confirmed, emit inside <think>: ZONE_SAVE: <Tag Name> | current_gps"
        } else {
            "LOCATION BLUEPRINT: To save current GPS as a zone emit `ZONE_SAVE: <Tag> | current_gps | <optional note>`, or `ZONE_SAVE: <Tag> | <address> | <note>`."
        }

        return """
            <temporal_compass>
            Current Clock: ${snap.currentClock} (Active Biological Day: ${snap.biologicalDayCode})
            Schedule Phase: ${snap.phaseName} — ${snap.phaseDetail}
            Upcoming Rest Window: ${snap.nextRestWindow}
            Physical Location: ${snap.locationStatus}
            Saved Zones: $savedZonesSummary
            User Communication Cadence: ${snap.cadenceRule}
            $blueprintLine
            </temporal_compass>
        """.trimIndent()
    }

    fun evaluateNow(
        context: Context,
        workSchedule: Map<String, String>,
        scheduleOverrides: Map<String, String> = emptyMap()
    ): TemporalSnapshot {
        val nowCal = Calendar.getInstance()
        val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val clockStr = SimpleDateFormat("EEEE, MMM d, yyyy 'at' h:mm a", Locale.US).format(nowCal.time)
        val calDayCode = SimpleDateFormat("EEE", Locale.US).format(nowCal.time)
        val todayIso = isoFmt.format(nowCal.time)

        val yesterdayCal = (nowCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }
        val yesterdayCode = SimpleDateFormat("EEE", Locale.US).format(yesterdayCal.time)
        val yesterdayIso = isoFmt.format(yesterdayCal.time)

        val nowMinutes = nowCal.get(Calendar.HOUR_OF_DAY) * 60 + nowCal.get(Calendar.MINUTE)

        val yesterdayRaw = scheduleOverrides[yesterdayIso] ?: workSchedule[yesterdayCode].orEmpty()
        val yesterdayWindow = parseShiftMinutes(yesterdayRaw)
        val isOvernightCarryover = yesterdayWindow != null &&
                yesterdayWindow.second < yesterdayWindow.first &&
                nowMinutes <= (yesterdayWindow.second + 120)

        val effectiveDayCode = if (isOvernightCarryover) yesterdayCode else calDayCode
        val hasSchedule = StationContextBuilder.hasConfiguredSchedule(workSchedule, scheduleOverrides)
        val todayRawShift = if (isOvernightCarryover) yesterdayRaw else (scheduleOverrides[todayIso] ?: workSchedule[calDayCode] ?: "Off")
        val shiftWindow = parseShiftMinutes(todayRawShift)

        var phaseName = if (hasSchedule) "REST_BLOCK" else "OPEN_DAY"
        var phaseDetail = if (hasSchedule) {
            "Scheduled off / open block ($todayRawShift)."
        } else {
            "Flexible schedule (no fixed work hours configured)."
        }

        if (shiftWindow != null) {
            val (startMin, endMinRaw) = shiftWindow
            val crossesMidnight = endMinRaw < startMin
            val adjustedEndMin = if (crossesMidnight) endMinRaw + 1440 else endMinRaw
            val adjustedNowMin = if (isOvernightCarryover && nowMinutes < startMin) nowMinutes + 1440 else nowMinutes

            when {
                adjustedNowMin in (startMin - 120) until startMin -> {
                    phaseName = "PRE_ACTIVE_RAMP"
                    phaseDetail = "Active block ($todayRawShift) starts in ${formatDuration(startMin - adjustedNowMin)}."
                }
                adjustedNowMin in startMin..adjustedEndMin -> {
                    phaseName = "ACTIVE_BLOCK"
                    phaseDetail = "Currently in scheduled active block ($todayRawShift). Ends in ${formatDuration(adjustedEndMin - adjustedNowMin)}."
                }
                adjustedNowMin in (adjustedEndMin + 1)..(adjustedEndMin + 120) -> {
                    phaseName = "POST_ACTIVE_COOLDOWN"
                    phaseDetail = "Wrapped up active block ($todayRawShift) ${formatDuration(adjustedNowMin - adjustedEndMin)} ago."
                }
                adjustedNowMin < startMin -> {
                    phaseName = "PRE_BLOCK_OPEN_WINDOW"
                    phaseDetail = "Open daytime window (${formatDuration(startMin - adjustedNowMin)} until $todayRawShift block)."
                }
                else -> {
                    phaseName = "POST_BLOCK_REST"
                    phaseDetail = "Completed today's active block ($todayRawShift)."
                }
            }
        }

        var nextRestWindow = if (hasSchedule) "Check Work_Schedule.md" else "Flexible (no fixed work hours configured)"
        if (hasSchedule) {
            for (offset in 0..7) {
                val c = (nowCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offset) }
                val dCode = SimpleDateFormat("EEE", Locale.US).format(c.time)
                val dIso = isoFmt.format(c.time)
                val s = scheduleOverrides[dIso] ?: workSchedule[dCode] ?: "Off"
                if (parseShiftMinutes(s) == null) {
                    nextRestWindow = when (offset) {
                        0 -> "Today ($dCode is Off)"
                        1 -> "Tomorrow ($dCode is Off)"
                        else -> "In $offset days ($dCode is Off)"
                    }
                    break
                }
            }
        }

        val savedZones = loadSavedZones()
        val missingCore = listOf("Home", "Work").filter { core ->
            savedZones.none { it.tag.equals(core, ignoreCase = true) }
        }
        val (deviceLoc, areaHint) = readPassiveDeviceLocation(context)
        val locationStatus = if (deviceLoc != null) {
            val matchedZone = savedZones.filter { it.lat != 0.0 || it.lng != 0.0 }.firstOrNull { zone ->
                val dist = FloatArray(1)
                Location.distanceBetween(deviceLoc.latitude, deviceLoc.longitude, zone.lat, zone.lng, dist)
                dist[0] <= zone.radiusMeters
            }
            if (matchedZone != null) {
                "At saved zone [${matchedZone.tag}] (${matchedZone.addressHint.ifBlank { areaHint }})"
            } else {
                val savedList = savedZones.joinToString(", ") { it.tag }.ifEmpty { "None saved yet" }
                "Unmapped location near $areaHint (Saved zones: $savedList)"
            }
        } else {
            "Location sensor unavailable / permission not granted"
        }

        val cadenceRule = readMarkdownCadenceRule()

        return TemporalSnapshot(
            currentClock = clockStr,
            biologicalDayCode = effectiveDayCode,
            phaseName = phaseName,
            phaseDetail = phaseDetail,
            nextRestWindow = nextRestWindow,
            locationStatus = locationStatus,
            rawLat = deviceLoc?.latitude,
            rawLng = deviceLoc?.longitude,
            areaHint = areaHint,
            missingCoreZones = missingCore,
            cadenceRule = cadenceRule
        )
    }

    fun parseShiftMinutes(shiftRaw: String): Pair<Int, Int>? {
        val clean = shiftRaw.trim()
        if (clean.isEmpty() ||
            clean.equals("off", true) ||
            clean.equals("none", true) ||
            clean.equals("free", true) ||
            clean.equals("open", true) ||
            clean.equals("flexible", true)
        ) {
            return null
        }
        val regex = Regex(
            """(\d{1,2})(?::(\d{2}))?\s*(am|pm)?\s*[-–to]+\s*(\d{1,2})(?::(\d{2}))?\s*(am|pm)?""",
            RegexOption.IGNORE_CASE
        )
        val match = regex.find(clean) ?: return null
        val startMin = toMinutesOfDay(match.groupValues[1], match.groupValues[2], match.groupValues[3])
        val endMin = toMinutesOfDay(match.groupValues[4], match.groupValues[5], match.groupValues[6])
        return startMin to endMin
    }

    private fun toMinutesOfDay(hourStr: String, minStr: String, ampm: String): Int {
        var h = hourStr.toIntOrNull() ?: 0
        val m = minStr.toIntOrNull() ?: 0
        val mer = ampm.lowercase(Locale.US)
        if (mer == "pm" && h < 12) h += 12
        if (mer == "am" && h == 12) h = 0
        return (h.coerceIn(0, 23) * 60) + m.coerceIn(0, 59)
    }

    private fun formatDuration(totalMinutes: Int): String {
        val h = totalMinutes / 60
        val m = totalMinutes % 60
        return when {
            h > 0 && m > 0 -> "${h}h ${m}m"
            h > 0 -> "${h}h"
            else -> "${m}m"
        }
    }

    @SuppressLint("MissingPermission")
    private fun readPassiveDeviceLocation(context: Context): Pair<Location?, String> {
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return null to "Unknown area"
            val providers = listOf(
                LocationManager.PASSIVE_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.GPS_PROVIDER
            )
            val bestLoc = providers.mapNotNull { p ->
                runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            }.maxByOrNull { it.time } ?: return null to "Unknown area"

            val areaName = runCatching {
                @Suppress("DEPRECATION")
                val addr = Geocoder(context, Locale.getDefault())
                    .getFromLocation(bestLoc.latitude, bestLoc.longitude, 1)
                    ?.firstOrNull()
                listOfNotNull(addr?.thoroughfare, addr?.subLocality ?: addr?.locality)
                    .joinToString(", ")
                    .ifBlank { addr?.locality ?: "Current coordinates" }
            }.getOrDefault("Current coordinates")

            bestLoc to areaName
        } catch (_: Exception) {
            null to "Unknown area"
        }
    }

    private fun readMarkdownCadenceRule(): String {
        val files = listOf(
            MarkConfig.USER_INFO_FILE,
            MarkConfig.PREFERENCES_FILE
        )
        for (f in files) {
            if (!f.exists()) continue
            val lines = runCatching { f.readLines() }.getOrDefault(emptyList())
            val cadenceLines = lines.filter { l ->
                l.contains("cadence", true) ||
                        l.contains("check-in", true) ||
                        l.contains("quiet hours", true) ||
                        l.contains("notification", true)
            }
            if (cadenceLines.isNotEmpty()) {
                return cadenceLines.joinToString(" | ") { it.trim().removePrefix("-").trim() }
            }
        }
        return "Adaptive (Proactive check-ins during REST_BLOCK and POST_ACTIVE_COOLDOWN; quiet during ACTIVE_BLOCK unless urgent)"
    }
}