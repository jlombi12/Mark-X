package com.example.mark2.domain

import android.annotation.SuppressLint
import android.content.Context
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL
import java.net.URLDecoder
import java.util.Locale
import java.util.UUID
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class PlaceRadiusPreset(val label: String, val meters: Int) {
    SMALL("Small", 150),
    MEDIUM("Medium", 250),
    WIDE("Wide", 400);

    companion object {
        fun fromMeters(meters: Int): PlaceRadiusPreset = when {
            meters <= 180 -> SMALL
            meters >= 340 -> WIDE
            else -> MEDIUM
        }
    }
}

@Serializable
data class SavedPlace(
    val id: String = "place_${UUID.randomUUID().toString().take(8)}",
    val name: String = "",
    val latitude: Double = 0.0,
    val longitude: Double = 0.0,
    @SerialName("radius_meters") val radiusMeters: Int = SavedPlacesManager.DEFAULT_RADIUS_METERS,
    @SerialName("address_hint") val addressHint: String = "",
    val notes: String = "",
    @SerialName("linked_tags") val linkedTags: List<String> = emptyList(),
    @SerialName("linked_list_paths") val linkedListPaths: List<String> = emptyList(),
    @SerialName("linked_note_paths") val linkedNotePaths: List<String> = emptyList(),
    @SerialName("linked_task_titles") val linkedTaskTitles: List<String> = emptyList(),
    @SerialName("created_at_ms") val createdAtMs: Long = System.currentTimeMillis()
) {
    fun hasValidCoordinates(): Boolean =
        (latitude != 0.0 || longitude != 0.0) &&
            latitude in -90.0..90.0 &&
            longitude in -180.0..180.0

    fun toLegacyContextZone(): ContextZone = ContextZone(
        tag = name,
        lat = latitude,
        lng = longitude,
        radiusMeters = radiusMeters.toFloat(),
        addressHint = addressHint,
        notes = notes
    )
}

data class GeocodedPlaceCandidate(
    val displayName: String,
    val addressLine: String,
    val latitude: Double,
    val longitude: Double
)

data class PinSpotResult(
    val success: Boolean,
    val place: SavedPlace? = null,
    val message: String = "",
    val usedGpsCoordinates: Boolean = false
)

data class ParsedMapsLink(
    val isMapsLink: Boolean,
    val suggestedName: String = "",
    val latitude: Double? = null,
    val longitude: Double? = null,
    val rawUrl: String? = null,
    val needsRedirectLookup: Boolean = false
) {
    val hasCoordinates: Boolean
        get() = latitude != null && longitude != null &&
            latitude in -90.0..90.0 && longitude in -180.0..180.0 &&
            (latitude != 0.0 || longitude != 0.0)
}

/**
 * Pure JVM-testable proper-noun matcher that links saved places (e.g. "Trader Joe's")
 * to matching lists, store headings, notes, and active tasks across the active vault.
 */
object ProperNounPlaceTagger {

    private val hiddenDirs = setOf(
        "10_system", "01_system", "sessions", "models", "99_archive",
        ".artifacts", "chat_attachments", "chat-attachments", "chat attachments",
        "mark-ui", "mark_ui", "mark ui", "shared_exports", "synapse", ".obsidian", ".trash"
    )

    private val excludedSystemMd = setOf(
        "work_schedule.md",
        "meal_plan.md",
        "mark_soul.md",
        "user_information.md",
        "preferences.md"
    )

    /**
     * Normalizes a proper noun for case- and punctuation-insensitive matching:
     * "Trader Joe's" / "Trader Joe’s" / "Trader_Joes.md" / "Trader Joe's List" -> "trader joes".
     */
    fun normalizeProperNoun(raw: String): String {
        val noExt = raw.trim()
            .replace(Regex("""\.md$""", RegexOption.IGNORE_CASE), "")
            .replace('\u2019', '\'')
            .replace('\u2018', '\'')
            .replace("'", "")
            .replace('_', ' ')
            .replace('-', ' ')
            .lowercase(Locale.US)
            .replace(Regex("""[^a-z0-9\s]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        return noExt
            .removeSuffix(" list")
            .removeSuffix(" notes")
            .removeSuffix(" note")
            .trim()
    }

    fun toSlugTag(raw: String): String =
        normalizeProperNoun(raw).replace(' ', '-').take(48)

    fun matchesProperNoun(placeName: String, candidateText: String): Boolean {
        val needle = normalizeProperNoun(placeName)
        if (needle.length < 2) return false
        val hay = normalizeProperNoun(candidateText)
        if (hay.isBlank()) return false
        if (hay == needle) return true
        if (needle.length < 3) return false
        // Whole-word / phrase boundary match so "Work" doesn't match "Network"
        val pattern = Regex("""(^|\s)${Regex.escape(needle)}(\s|$)""")
        return pattern.containsMatchIn(hay)
    }

    /**
     * Scans vault lists, store sections inside Grocery_List.md, markdown notes, and active tasks
     * to link any item sharing [place.name]'s proper noun.
     */
    fun autoLinkPlace(
        place: SavedPlace,
        vaultRoot: File = MarkConfig.VAULT_ROOT,
        tasks: List<TaskItem> = emptyList(),
        groceryStores: List<String> = emptyList(),
        checklistFiles: List<File>? = null
    ): SavedPlace {
        val cleanName = place.name.trim()
        if (cleanName.isBlank()) return place

        val tags = LinkedHashSet<String>()
        place.linkedTags.forEach { if (it.isNotBlank()) tags.add(it.trim()) }
        val canonicalTag = toSlugTag(cleanName)
        if (canonicalTag.isNotBlank()) tags.add(canonicalTag)

        val linkedLists = LinkedHashSet<String>()
        val linkedNotes = LinkedHashSet<String>()
        val linkedTasks = LinkedHashSet<String>()

        fun relativeVaultPath(file: File): String = runCatching {
            file.canonicalFile.toRelativeString(vaultRoot.canonicalFile).replace('\\', '/')
        }.getOrElse { file.name }

        // 1. Check grocery store headings in Grocery_List.md + in-memory store names
        val groceryFile = File(vaultRoot, MarkConfig.GROCERY_FILE.name)
        val matchedGroceryStore = groceryStores.any { matchesProperNoun(cleanName, it) } ||
            (groceryFile.exists() && groceryFile.isFile && runCatching {
                VaultFileStore.readTextSafe(groceryFile).lineSequence().any { line ->
                    val trimmed = line.trim()
                    (trimmed.startsWith("## ") && matchesProperNoun(cleanName, trimmed.removePrefix("## ").trim())) ||
                        (trimmed.startsWith("- [") && matchesProperNoun(cleanName, trimmed))
                }
            }.getOrDefault(false))
        if (matchedGroceryStore && groceryFile.exists()) {
            linkedLists.add(relativeVaultPath(groceryFile))
            tags.add("list:${toSlugTag(cleanName)}")
        }

        // 2. Scan checklist files & vault markdown notes
        val knownChecklistPaths = LinkedHashSet<String>()
        checklistFiles.orEmpty().forEach { f ->
            knownChecklistPaths.add(runCatching { f.canonicalPath }.getOrElse { f.absolutePath })
        }

        if (vaultRoot.exists() && vaultRoot.isDirectory) {
            vaultRoot.walkTopDown()
                .onEnter { dir ->
                    if (dir == vaultRoot) true
                    else !dir.name.startsWith(".") && dir.name.lowercase(Locale.US) !in hiddenDirs
                }
                .filter { f ->
                    f.isFile &&
                        f.extension.equals("md", ignoreCase = true) &&
                        !f.name.startsWith(".") &&
                        !VaultFileStore.isIgnoredSyncFile(f) &&
                        f.name.lowercase(Locale.US) !in excludedSystemMd
                }
                .forEach { file ->
                    val canonical = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
                    val rel = relativeVaultPath(file)
                    val isRootFile = file.parentFile?.canonicalFile == vaultRoot.canonicalFile
                    val content = runCatching { VaultFileStore.readTextSafe(file) }.getOrDefault("")
                    val firstHeading = content.lineSequence()
                        .firstOrNull { it.trim().startsWith("# ") }
                        ?.trim()
                        ?.removePrefix("# ")
                        .orEmpty()
                    val isListFile = canonical in knownChecklistPaths ||
                        isRootFile ||
                        content.lineSequence().take(12).any { it.contains("mark_type: list", ignoreCase = true) }

                    val nameMatch = matchesProperNoun(cleanName, file.nameWithoutExtension) ||
                        matchesProperNoun(cleanName, firstHeading)
                    val bodyMatch = !isListFile && cleanName.length >= 4 && matchesProperNoun(cleanName, content.take(4000))

                    if (nameMatch || bodyMatch) {
                        if (isListFile) {
                            linkedLists.add(rel)
                            tags.add("list:${toSlugTag(file.nameWithoutExtension)}")
                        } else {
                            linkedNotes.add(rel)
                            tags.add("note:${toSlugTag(file.nameWithoutExtension)}")
                        }
                    }
                }
        }

        // 3. Scan active tasks
        tasks.filter { !it.completed }.forEach { task ->
            if (matchesProperNoun(cleanName, task.title)) {
                linkedTasks.add(task.title.trim())
                tags.add("task:${toSlugTag(cleanName)}")
            }
        }

        return place.copy(
            linkedTags = tags.toList(),
            linkedListPaths = linkedLists.toList(),
            linkedNotePaths = linkedNotes.toList(),
            linkedTaskTitles = linkedTasks.toList()
        )
    }
}

/**
 * Pure JVM-testable parser for shared Google Maps links and `geo:` URIs.
 * Detects shortened `maps.app.goo.gl` links that require explicit user consent before resolving redirects.
 */
object GoogleMapsLinkParser {

    private val urlRegex = Regex("""https?://[^\s<>")\]]+""", RegexOption.IGNORE_CASE)
    private val geoRegex = Regex(
        """geo:(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)(?:\?([^\s]+))?""",
        RegexOption.IGNORE_CASE
    )
    private val exactPinRegex = Regex("""!3d(-?\d+(?:\.\d+)?)!4d(-?\d+(?:\.\d+)?)""")
    private val atCoordsRegex = Regex("""@(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)""")
    private val queryCoordsRegex = Regex(
        """[?&](?:q|ll|center|destination|query)=(-?\d+(?:\.\d+)?),(-?\d+(?:\.\d+)?)""",
        RegexOption.IGNORE_CASE
    )
    private val placeSegmentRegex = Regex("""/maps/place/([^/@?]+)""", RegexOption.IGNORE_CASE)

    /**
     * Strict Google Maps host allowlist replacing wildcard `google.*` matching.
     * Enforced on both initial shared URLs and every redirect hop.
     */
    val ALLOWED_MAPS_HOSTS: Set<String> = setOf(
        "maps.app.goo.gl",
        "goo.gl",
        "maps.google.com",
        "www.google.com"
    )

    fun isAllowedGoogleMapsUrl(rawUrl: String, requireHttps: Boolean = false): Boolean {
        val trimmed = rawUrl.trim()
        if (trimmed.isBlank()) return false
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return false
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return false
        if (requireHttps && scheme != "https") return false
        if (scheme != "https" && scheme != "http") return false
        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        if (host !in ALLOWED_MAPS_HOSTS) return false
        val path = uri.rawPath.orEmpty().lowercase(Locale.US)
        return when (host) {
            "maps.app.goo.gl" -> path.length > 1
            "goo.gl" -> path.startsWith("/maps/")
            "maps.google.com" -> true
            "www.google.com" -> path == "/maps" || path.startsWith("/maps/")
            else -> false
        }
    }

    private fun isShortMapsHostUrl(rawUrl: String): Boolean {
        val uri = runCatching { URI(rawUrl.trim()) }.getOrNull() ?: return false
        val host = uri.host?.lowercase(Locale.US)?.trimEnd('.') ?: return false
        val path = uri.rawPath.orEmpty().lowercase(Locale.US)
        return (host == "maps.app.goo.gl" && path.length > 1) ||
            (host == "goo.gl" && path.startsWith("/maps/"))
    }

    fun parseSharedText(subject: String?, sharedText: String): ParsedMapsLink {
        val cleanText = sharedText.replace("\u0000", "").trim()
        val cleanSubject = subject.orEmpty().replace("\u0000", "").trim()

        // 1. Check `geo:` URI first
        geoRegex.find(cleanText)?.let { m ->
            val lat = m.groupValues[1].toDoubleOrNull()
            val lng = m.groupValues[2].toDoubleOrNull()
            val query = m.groupValues.getOrNull(3).orEmpty()
            var effectiveLat = lat
            var effectiveLng = lng
            var label = cleanSubject
            if (query.isNotBlank()) {
                val decoded = decodeUrlPart(query)
                val qParam = decoded.substringAfter("q=", "").substringBefore("&")
                // Handle geo:0,0?q=37.7749,-122.4194(Trader Joe's)
                val parenCoords = Regex("""(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)\s*\(([^)]+)\)""").find(qParam)
                val plainCoords = Regex("""^(-?\d+(?:\.\d+)?)\s*,\s*(-?\d+(?:\.\d+)?)$""").find(qParam.trim())
                when {
                    parenCoords != null -> {
                        effectiveLat = parenCoords.groupValues[1].toDoubleOrNull() ?: effectiveLat
                        effectiveLng = parenCoords.groupValues[2].toDoubleOrNull() ?: effectiveLng
                        if (label.isBlank()) label = parenCoords.groupValues[3].trim()
                    }
                    plainCoords != null -> {
                        effectiveLat = plainCoords.groupValues[1].toDoubleOrNull() ?: effectiveLat
                        effectiveLng = plainCoords.groupValues[2].toDoubleOrNull() ?: effectiveLng
                    }
                    qParam.isNotBlank() && label.isBlank() -> {
                        label = qParam.trim()
                    }
                }
            }
            val validLat = effectiveLat?.takeIf { it in -90.0..90.0 }
            val validLng = effectiveLng?.takeIf { it in -180.0..180.0 }
            val nonZero = validLat != null && validLng != null && (validLat != 0.0 || validLng != 0.0)
            return ParsedMapsLink(
                isMapsLink = true,
                suggestedName = cleanSuggestedName(label.ifBlank { extractLeadingName(cleanText, m.value) }),
                latitude = if (nonZero) validLat else null,
                longitude = if (nonZero) validLng else null,
                rawUrl = m.value,
                needsRedirectLookup = false
            )
        }

        // 2. Check Google Maps links against explicit host allowlist
        val url = urlRegex.find(cleanText)?.value?.trimEnd('.', ',', ';', ')', ']')
        if (url == null) return ParsedMapsLink(isMapsLink = false)

        if (!isAllowedGoogleMapsUrl(url, requireHttps = false)) {
            return ParsedMapsLink(isMapsLink = false)
        }
        val isShort = isShortMapsHostUrl(url)

        val coords = extractCoordsFromMapsUrl(url)
        val urlPlaceName = extractPlaceNameFromUrl(url)
        val textLeadingName = extractLeadingName(cleanText, url)
        val chosenName = cleanSuggestedName(
            listOf(cleanSubject, urlPlaceName, textLeadingName).firstOrNull { it.isNotBlank() }.orEmpty()
        )

        return ParsedMapsLink(
            isMapsLink = true,
            suggestedName = chosenName,
            latitude = coords?.first,
            longitude = coords?.second,
            rawUrl = url,
            needsRedirectLookup = isShort && coords == null
        )
    }

    /**
     * One-time HTTPS redirect lookup for shortened `maps.app.goo.gl` links.
     * ONLY called after explicit user confirmation ("Look up coordinates from this link?").
     * Respects [offlineHardGate] (local-only lock) and enforces both [isAllowedGoogleMapsUrl]
     * and SSRF protection via [WebSearchClient.validatePublicHttpsUrl] on initial and every redirect target.
     */
    fun resolveShortMapsLinkOnce(
        shortUrl: String,
        offlineHardGate: Boolean = com.example.mark2.llm.ModelDownloadManager.isOfflineHardGateBlockingDownloads()
    ): ParsedMapsLink? {
        if (offlineHardGate) return null
        var currentUrl = shortUrl.trim()
        val maxHops = 5
        for (hop in 0 until maxHops) {
            if (!isAllowedGoogleMapsUrl(currentUrl, requireHttps = true)) return null
            val validated = WebSearchClient.validatePublicHttpsUrl(currentUrl) ?: return null
            val parsedSoFar = parseSharedText(subject = null, sharedText = validated)
            if (parsedSoFar.hasCoordinates) return parsedSoFar

            var conn: HttpURLConnection? = null
            try {
                conn = (URL(validated).openConnection() as HttpURLConnection).apply {
                    instanceFollowRedirects = false
                    requestMethod = "GET"
                    connectTimeout = 8_000
                    readTimeout = 8_000
                    setRequestProperty("User-Agent", "Mozilla/5.0 (Android) Mark/1.0")
                }
                val code = conn.responseCode
                val locationHeader = conn.getHeaderField("Location")
                if (code in 300..399 && !locationHeader.isNullOrBlank()) {
                    val nextUrl = if (locationHeader.startsWith("http", ignoreCase = true)) {
                        locationHeader
                    } else {
                        URL(URL(validated), locationHeader).toString()
                    }
                    if (!isAllowedGoogleMapsUrl(nextUrl, requireHttps = true)) return null
                    if (WebSearchClient.validatePublicHttpsUrl(nextUrl) == null) return null
                    currentUrl = nextUrl
                    continue
                }
                // Fallback: inspect small prefix of HTML body for embedded Google Maps coordinates
                val body = runCatching {
                    conn.inputStream.bufferedReader().use { r ->
                        val buf = CharArray(16_384)
                        val n = r.read(buf)
                        if (n > 0) String(buf, 0, n) else ""
                    }
                }.getOrDefault("")
                val embeddedCoords = extractCoordsFromMapsUrl(body)
                if (embeddedCoords != null) {
                    return ParsedMapsLink(
                        isMapsLink = true,
                        suggestedName = parsedSoFar.suggestedName,
                        latitude = embeddedCoords.first,
                        longitude = embeddedCoords.second,
                        rawUrl = validated,
                        needsRedirectLookup = false
                    )
                }
                return parsedSoFar.copy(needsRedirectLookup = false)
            } catch (_: Exception) {
                return null
            } finally {
                conn?.disconnect()
            }
        }
        return if (isAllowedGoogleMapsUrl(currentUrl, requireHttps = true)) {
            parseSharedText(subject = null, sharedText = currentUrl).copy(needsRedirectLookup = false)
        } else {
            null
        }
    }

    private fun extractCoordsFromMapsUrl(raw: String): Pair<Double, Double>? {
        val candidates = listOfNotNull(
            exactPinRegex.find(raw)?.let { it.groupValues[1].toDoubleOrNull() to it.groupValues[2].toDoubleOrNull() },
            queryCoordsRegex.find(raw)?.let { it.groupValues[1].toDoubleOrNull() to it.groupValues[2].toDoubleOrNull() },
            atCoordsRegex.find(raw)?.let { it.groupValues[1].toDoubleOrNull() to it.groupValues[2].toDoubleOrNull() }
        )
        return candidates.firstOrNull { (lat, lng) ->
            lat != null && lng != null &&
                lat in -90.0..90.0 && lng in -180.0..180.0 &&
                (lat != 0.0 || lng != 0.0)
        }?.let { (lat, lng) -> lat!! to lng!! }
    }

    private fun extractPlaceNameFromUrl(url: String): String {
        placeSegmentRegex.find(url)?.groupValues?.getOrNull(1)?.let { seg ->
            val decoded = decodeUrlPart(seg).replace('+', ' ').trim()
            if (decoded.isNotBlank() && !decoded.matches(Regex("""^-?\d+(\.\d+)?,\s*-?\d+(\.\d+)?$"""))) {
                return decoded
            }
        }
        val qParam = Regex("""[?&](?:q|query)=([^&]+)""", RegexOption.IGNORE_CASE).find(url)?.groupValues?.getOrNull(1)
        if (!qParam.isNullOrBlank()) {
            val decoded = decodeUrlPart(qParam).replace('+', ' ').trim()
            if (decoded.isNotBlank() && !decoded.matches(Regex("""^-?\d+(\.\d+)?,\s*-?\d+(\.\d+)?$"""))) {
                return decoded
            }
        }
        return ""
    }

    private fun extractLeadingName(fullText: String, url: String): String {
        val stripped = fullText.replace(url, "").trim()
        val firstLine = stripped.lineSequence()
            .map { it.trim() }
            .firstOrNull { it.isNotBlank() && !it.startsWith("http", ignoreCase = true) }
            .orEmpty()
        return firstLine.take(64)
    }

    private fun cleanSuggestedName(raw: String): String = raw
        .trim()
        .removePrefix("Shared location:")
        .removePrefix("Dropped pin")
        .trim()
        .take(64)

    private fun decodeUrlPart(raw: String): String =
        runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
}

/**
 * Single Source of Truth for vault-isolated Saved Places (`places.json`),
 * Haversine proximity matching, 1-tap offline GPS pinning, and optional one-shot Geocoder lookup.
 */
object SavedPlacesManager {
    const val DEFAULT_RADIUS_METERS = 250
    const val MIN_RADIUS_METERS = 50
    const val MAX_RADIUS_METERS = 1500

    private val ioLock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
        coerceInputValues = true
        isLenient = true
    }

    private val placesFile: File get() = MarkConfig.PLACES_JSON
    private val legacyZonesFile: File get() = MarkConfig.CONTEXT_ZONES_JSON

    private val _placesFlow = MutableStateFlow<List<SavedPlace>>(emptyList())
    val placesFlow: StateFlow<List<SavedPlace>> = _placesFlow.asStateFlow()

    fun loadPlaces(): List<SavedPlace> = synchronized(ioLock) {
        val primary = placesFile
        if (primary.exists() && primary.isFile) {
            val loaded = runCatching {
                val raw = VaultFileStore.readTextSafe(primary)
                if (raw.isBlank()) emptyList() else json.decodeFromString<List<SavedPlace>>(raw)
            }.getOrDefault(emptyList())
            _placesFlow.value = loaded
            return@synchronized loaded
        }

        // Seamless one-time read migration from legacy context_zones.json if present in active vault
        val legacy = legacyZonesFile
        if (legacy.exists() && legacy.isFile) {
            val migrated = runCatching {
                val raw = VaultFileStore.readTextSafe(legacy)
                if (raw.isBlank()) emptyList()
                else json.decodeFromString<List<ContextZone>>(raw).map { z ->
                    SavedPlace(
                        name = z.tag.trim(),
                        latitude = z.lat,
                        longitude = z.lng,
                        radiusMeters = z.radiusMeters.toInt().takeIf { it in MIN_RADIUS_METERS..MAX_RADIUS_METERS }
                            ?: DEFAULT_RADIUS_METERS,
                        addressHint = z.addressHint.trim(),
                        notes = z.notes.trim()
                    )
                }.filter { it.name.isNotBlank() }
            }.getOrDefault(emptyList())
            if (migrated.isNotEmpty()) {
                writePlacesUnlocked(migrated)
            }
            _placesFlow.value = migrated
            return@synchronized migrated
        }

        _placesFlow.value = emptyList()
        emptyList()
    }

    fun reloadPlacesFromDisk(): List<SavedPlace> = loadPlaces()

    fun savePlace(
        place: SavedPlace,
        repository: VaultRepository? = null,
        runAutoTagging: Boolean = true
    ): SavedPlace = synchronized(ioLock) {
        val cleanName = place.name.trim()
        val clampedRadius = place.radiusMeters.coerceIn(MIN_RADIUS_METERS, MAX_RADIUS_METERS)
        val normalized = place.copy(
            id = place.id.ifBlank { "place_${UUID.randomUUID().toString().take(8)}" },
            name = cleanName,
            radiusMeters = clampedRadius,
            addressHint = place.addressHint.trim(),
            notes = place.notes.trim()
        )
        val enriched = if (runAutoTagging && cleanName.isNotBlank()) {
            ProperNounPlaceTagger.autoLinkPlace(
                place = normalized,
                vaultRoot = MarkConfig.VAULT_ROOT,
                tasks = repository?.activeTasks?.value.orEmpty(),
                groceryStores = repository?.storeGroupedGroceries?.value
                    ?.map { it.store }
                    ?.filter { it.isNotBlank() }
                    ?.distinct()
                    .orEmpty(),
                checklistFiles = repository?.listVaultChecklistFiles()
            )
        } else {
            normalized
        }

        val current = loadPlaces().filterNot {
            it.id == enriched.id || it.name.equals(enriched.name, ignoreCase = true)
        }
        val updated = current + enriched
        writePlacesUnlocked(updated)
        _placesFlow.value = updated
        repository?.recordFileMutation(MarkConfig.PLACES_JSON.name)
        enriched
    }

    fun deletePlace(nameOrId: String, repository: VaultRepository? = null): Boolean = synchronized(ioLock) {
        val target = nameOrId.trim()
        if (target.isBlank()) return@synchronized false
        val current = loadPlaces()
        val kept = current.filterNot {
            it.id.equals(target, ignoreCase = true) || it.name.equals(target, ignoreCase = true)
        }
        if (kept.size == current.size) return@synchronized false
        writePlacesUnlocked(kept)
        _placesFlow.value = kept
        repository?.recordFileMutation(MarkConfig.PLACES_JSON.name)
        true
    }

    fun refreshAutoTagsForAllPlaces(repository: VaultRepository? = null): List<SavedPlace> = synchronized(ioLock) {
        val current = loadPlaces()
        if (current.isEmpty()) return@synchronized emptyList()
        val tasks = repository?.activeTasks?.value.orEmpty()
        val stores = repository?.storeGroupedGroceries?.value
            ?.map { it.store }
            ?.filter { it.isNotBlank() }
            ?.distinct()
            .orEmpty()
        val lists = repository?.listVaultChecklistFiles()
        val refreshed = current.map { place ->
            ProperNounPlaceTagger.autoLinkPlace(
                place = place,
                vaultRoot = MarkConfig.VAULT_ROOT,
                tasks = tasks,
                groceryStores = stores,
                checklistFiles = lists
            )
        }
        if (refreshed != current) {
            writePlacesUnlocked(refreshed)
            _placesFlow.value = refreshed
        }
        refreshed
    }

    fun pinCurrentSpot(
        context: Context,
        name: String,
        radiusMeters: Int = DEFAULT_RADIUS_METERS,
        notes: String = "",
        repository: VaultRepository? = null
    ): PinSpotResult {
        val cleanName = formatPlaceTitle(name)
        if (cleanName.isBlank()) {
            return PinSpotResult(success = false, message = "Enter a name for this place first.")
        }
        val (loc, areaHint) = readCurrentDeviceLocation(context)
        return if (loc != null) {
            val saved = savePlace(
                place = SavedPlace(
                    name = cleanName,
                    latitude = loc.latitude,
                    longitude = loc.longitude,
                    radiusMeters = radiusMeters,
                    addressHint = areaHint,
                    notes = notes
                ),
                repository = repository
            )
            PinSpotResult(
                success = true,
                place = saved,
                message = "Saved ${saved.name} (${saved.radiusMeters}m) to ${MarkConfig.PLACES_JSON.name}.",
                usedGpsCoordinates = true
            )
        } else {
            val saved = savePlace(
                place = SavedPlace(
                    name = cleanName,
                    latitude = 0.0,
                    longitude = 0.0,
                    radiusMeters = radiusMeters,
                    addressHint = "",
                    notes = notes
                ),
                repository = repository
            )
            PinSpotResult(
                success = true,
                place = saved,
                message = "Saved ${saved.name} to ${MarkConfig.PLACES_JSON.name} (GPS fix unavailable right now).",
                usedGpsCoordinates = false
            )
        }
    }

    /**
     * Optional one-shot place/address lookup using Android's built-in Geocoder.
     * ONLY called when the user explicitly submits a search inside Saved Places.
     */
    fun searchAddressOneShot(
        context: Context,
        query: String,
        maxResults: Int = 5
    ): List<GeocodedPlaceCandidate> {
        val cleanQuery = query.trim()
        if (cleanQuery.isBlank() || !Geocoder.isPresent()) return emptyList()
        return runCatching {
            @Suppress("DEPRECATION")
            val addresses = Geocoder(context, Locale.getDefault())
                .getFromLocationName(cleanQuery, maxResults.coerceIn(1, 5))
                .orEmpty()
            addresses.mapNotNull { addr ->
                if (!addr.hasLatitude() || !addr.hasLongitude()) return@mapNotNull null
                val fullLine = (0..addr.maxAddressLineIndex)
                    .mapNotNull { idx -> addr.getAddressLine(idx)?.takeIf { it.isNotBlank() } }
                    .joinToString(", ")
                val shortName = addr.featureName
                    ?.takeIf { it.isNotBlank() && !it.all { ch -> ch.isDigit() } }
                    ?: cleanQuery
                GeocodedPlaceCandidate(
                    displayName = shortName,
                    addressLine = fullLine.ifBlank { listOfNotNull(addr.locality, addr.adminArea).joinToString(", ") },
                    latitude = addr.latitude,
                    longitude = addr.longitude
                )
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Pure Haversine distance in meters between two WGS84 lat/lng coordinates.
     */
    fun haversineDistanceMeters(
        lat1: Double,
        lon1: Double,
        lat2: Double,
        lon2: Double
    ): Double {
        val earthRadiusM = 6_371_000.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2.0).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2.0).pow(2)
        val c = 2.0 * atan2(sqrt(a), sqrt((1.0 - a).coerceAtLeast(0.0)))
        return earthRadiusM * c
    }

    /**
     * Returns the closest saved place whose geofence radius contains `(lat, lng)`, or `null` if outside all places.
     */
    fun findContainingPlace(
        lat: Double,
        lng: Double,
        places: List<SavedPlace> = loadPlaces()
    ): Pair<SavedPlace, Double>? {
        return places
            .filter { it.hasValidCoordinates() }
            .map { place -> place to haversineDistanceMeters(lat, lng, place.latitude, place.longitude) }
            .filter { (place, dist) -> dist <= place.radiusMeters.toDouble() }
            .minByOrNull { it.second }
    }

    fun detectCurrentSavedPlace(context: Context, places: List<SavedPlace> = loadPlaces()): SavedPlace? {
        val (loc, _) = readCurrentDeviceLocation(context)
        if (loc == null) return null
        return findContainingPlace(loc.latitude, loc.longitude, places)?.first
    }

    @SuppressLint("MissingPermission")
    fun readCurrentDeviceLocation(context: Context): Pair<Location?, String> {
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return null to ""
            val providers = listOf(
                LocationManager.GPS_PROVIDER,
                LocationManager.NETWORK_PROVIDER,
                LocationManager.PASSIVE_PROVIDER
            )
            val bestLoc = providers.mapNotNull { p ->
                runCatching { lm.getLastKnownLocation(p) }.getOrNull()
            }.maxByOrNull { it.time } ?: return null to ""

            val areaName = runCatching {
                if (!Geocoder.isPresent()) return@runCatching ""
                @Suppress("DEPRECATION")
                val addr = Geocoder(context, Locale.getDefault())
                    .getFromLocation(bestLoc.latitude, bestLoc.longitude, 1)
                    ?.firstOrNull()
                listOfNotNull(addr?.thoroughfare, addr?.subLocality ?: addr?.locality)
                    .joinToString(", ")
                    .ifBlank { addr?.locality.orEmpty() }
            }.getOrDefault("")

            bestLoc to areaName
        } catch (_: Exception) {
            null to ""
        }
    }

    fun formatPlaceTitle(raw: String): String {
        val trimmed = raw.trim().replace(Regex("""\s+"""), " ")
        if (trimmed.isBlank()) return ""
        return trimmed.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
        }
    }

    private fun writePlacesUnlocked(places: List<SavedPlace>) {
        runCatching {
            val target = placesFile
            target.parentFile?.mkdirs()
            VaultFileStore.atomicWriteText(
                file = target,
                content = json.encodeToString(places),
                allowShrinkToEmpty = true
            )
        }
    }
}
