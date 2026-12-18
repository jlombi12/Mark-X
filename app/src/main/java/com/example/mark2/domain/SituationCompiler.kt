package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.InjectedCard
import com.example.mark2.data.TodayBoardManifest
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.llm.LlmEngine
import com.example.mark2.worker.SousChefEngine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.TemporalAdjusters
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Durable + in-memory transactional snapshot store powering 1-Tap Undo on ActionReceipt cards
 * and the Recent Activity viewer. Persists snapshots under `MarkConfig.ARTIFACTS_ROOT/undo/`
 * (strictly root-jailed via [VaultFileStore.resolveWithinRoot]) so Undo survives app restarts.
 */
object VaultUndoManager {
    private data class Snapshot(
        val id: String,
        val createdAt: Long,
        val files: Map<String, String?>, // absolutePath -> original text (null if file didn't exist)
        val createdAndroidEventId: Long? = null
    )

    private val snapshots = ConcurrentHashMap<String, Snapshot>()
    private val lastCapturedOnThread = ThreadLocal<String?>()
    private const val MAX_SNAPSHOTS = 24

    fun capture(files: List<File>, createdAndroidEventId: Long? = null): String {
        val persistedId = runCatching {
            ActivityLogStore.captureSnapshot(files, createdAndroidEventId)
        }.getOrNull()
        val id = persistedId?.takeIf { it.isNotBlank() } ?: UUID.randomUUID().toString().take(8)
        val map = linkedMapOf<String, String?>()
        files.forEach { f ->
            map[f.absolutePath] = if (f.exists()) VaultFileStore.readTextSafe(f) else null
        }
        snapshots[id] = Snapshot(id, System.currentTimeMillis(), map, createdAndroidEventId)
        lastCapturedOnThread.set(id)

        if (snapshots.size > MAX_SNAPSHOTS) {
            snapshots.values.sortedBy { it.createdAt }
                .take(snapshots.size - MAX_SNAPSHOTS)
                .forEach { snapshots.remove(it.id) }
        }
        return id
    }

    fun attachCreatedAndroidEventId(snapshotId: String, androidEventId: Long) {
        if (snapshotId.isBlank()) return
        snapshots[snapshotId]?.let { existing ->
            snapshots[snapshotId] = existing.copy(createdAndroidEventId = androidEventId)
        }
        runCatching { ActivityLogStore.attachCreatedAndroidEventId(snapshotId, androidEventId) }
    }

    fun consumeLastCapturedSnapshotId(): String? {
        val id = lastCapturedOnThread.get()
        lastCapturedOnThread.remove()
        return id
    }

    fun restore(snapshotId: String, repository: VaultRepository): Pair<Boolean, String> {
        val snap = snapshots.remove(snapshotId)
        if (snap != null) {
            val restoredFiles = mutableListOf<File>()
            snap.files.forEach { (path, originalText) ->
                val file = File(path)
                if (originalText == null) {
                    if (file.exists() && file.delete()) {
                        restoredFiles.add(file)
                        repository.recordFileMutation(file.name)
                    }
                } else {
                    if (VaultFileStore.atomicWriteText(file, originalText)) {
                        restoredFiles.add(file)
                        repository.recordFileMutation(file.name)
                    }
                }
            }
            if (restoredFiles.isNotEmpty()) {
                repository.reloadRestoredFiles(restoredFiles)
            }
            val calendarUndone = snap.createdAndroidEventId?.let {
                repository.deleteDeviceCalendarEventById(it)
            } == true
            runCatching { ActivityLogStore.markSnapshotUndone(snapshotId) }
            runCatching {
                val diskSnap = VaultFileStore.resolveWithinRoot(ActivityLogStore.UNDO_DIR, "$snapshotId.json")
                if (diskSnap != null && diskSnap.exists()) diskSnap.delete()
            }

            val restoredCount = restoredFiles.size
            return when {
                restoredCount > 0 && calendarUndone -> true to "Undid change ($restoredCount file(s) + Android Calendar event removed)"
                calendarUndone -> true to "Removed event from Android Calendar"
                restoredCount > 0 -> true to "Undid change ($restoredCount file(s) restored)"
                else -> false to "Nothing to restore."
            }
        }

        // Disk fallback for snapshots captured before an app restart
        val diskRestoredFiles = mutableListOf<File>()
        val diskResult = ActivityLogStore.restoreSnapshot(snapshotId) { restoredFile ->
            diskRestoredFiles.add(restoredFile)
            repository.recordFileMutation(restoredFile.name)
        }
        if (diskRestoredFiles.isNotEmpty()) {
            repository.reloadRestoredFiles(diskRestoredFiles)
        }
        val calendarUndone = diskResult.createdAndroidEventId?.let {
            repository.deleteDeviceCalendarEventById(it)
        } == true

        return when {
            diskResult.restoredFiles.isNotEmpty() && calendarUndone ->
                true to "Undid change (${diskResult.restoredFiles.size} file(s) + Android Calendar event removed)"
            calendarUndone -> true to "Removed event from Android Calendar"
            diskResult.ok -> true to diskResult.message
            else -> false to diskResult.message
        }
    }
}

/**
 * Deterministic Kotlin "Situation Compiler":
 * Pre-computes shift collisions, resolved 7-day shift strips, completely clear off-days,
 * synced Google/Samsung Calendar events, compact Blackboard station summaries,
 * cook-now recipe matches, short-ID pointers ([T1]/[C1]/[R1]), and exact hydration slots
 * so Gemma 4 E4B spends zero tokens doing calendar or inventory math.
 */
object SituationCompiler {

    private val shortMonthDayFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d", Locale.US)

    data class PointerIndex(
        val taskIds: Map<String, String> = emptyMap(),   // "T1" -> exact TaskItem.title
        val choreIds: Map<String, String> = emptyMap(),  // "C1" -> exact ChoreItem.title
        val recipeIds: Map<String, String> = emptyMap()  // "R1" -> exact RecipeCard.title
    ) {
        fun resolveTaskQuery(input: String): String {
            val key = input.trim().removePrefix("[").removeSuffix("]").uppercase(Locale.US)
            return taskIds[key] ?: input.trim()
        }

        fun resolveChoreQuery(input: String): String {
            val key = input.trim().removePrefix("[").removeSuffix("]").uppercase(Locale.US)
            return choreIds[key] ?: input.trim()
        }

        fun resolveRecipeQuery(input: String): String {
            val key = input.trim().removePrefix("[").removeSuffix("]").uppercase(Locale.US)
            return recipeIds[key] ?: input.trim()
        }
    }

    data class CompiledSituation(
        val briefBlock: String,
        val pointerIndex: PointerIndex,
        val hydrationSlots: Map<String, String>
    )

    /**
     * Single source of truth deciding whether an Android Calendar event is a Work/Sling shift.
     * - Blank keyword: dedicated shift calendar (every event on calendarWorkShiftId is a shift).
     * - Non-blank keyword (supports comma-separated terms, e.g. "Acme Kitchen"): mixed calendar mode;
     *   only matching titles count as shifts, leaving personal events untouched.
     */
    fun isWorkShiftEvent(
        calendarId: Long?,
        title: String,
        preferences: com.example.mark2.data.MarkPreferences
    ): Boolean {
        val workCalId = preferences.calendarWorkShiftId
        if (workCalId <= 0L || calendarId != workCalId) return false
        val rawKeyword = preferences.calendarWorkShiftKeyword.trim()
        if (rawKeyword.isEmpty()) return true
        return rawKeyword.split(",")
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .any { token -> title.contains(token, ignoreCase = true) }
    }

    /**
     * Compact 7-day resolved shift strip honoring overrides > Sling week > baseline.
     */
    fun buildResolvedSevenDayStrip(
        repository: VaultRepository,
        startDate: LocalDate = LocalDate.now(),
        days: Int = 7
    ): String {
        return (0L until days.toLong()).joinToString(" | ") { offset ->
            val d = startDate.plusDays(offset)
            val dow = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
            val (shiftStr, isOv) = resolveShiftForDate(repository, d)
            val star = if (isOv) "★" else ""
            "$dow ${d.format(shortMonthDayFmt)}: $shiftStr$star"
        }
    }

    /**
     * Deterministic PM-05 guardrail: pre-computes days in the upcoming window that have
     * ZERO work shift AND ZERO timed personal calendar appointments so Gemma 4 never has
     * to perform a 3-way mental join across schedule strips, calendars, and tasks.
     */
    fun findClearOffDays(
        repository: VaultRepository,
        startDate: LocalDate = LocalDate.now(),
        days: Int = 7
    ): List<LocalDate> {
        val prefs = repository.preferences.value
        return (0L until days.toLong()).mapNotNull { offset ->
            val d = startDate.plusDays(offset)
            val (shiftStr, _) = resolveShiftForDate(repository, d)
            val isWorkDay = TemporalCompass.parseShiftMinutes(shiftStr) != null
            if (isWorkDay) return@mapNotNull null

            val hasTimedPersonalEvent = repository.getMergedEventsForDate(d.toString())
                .filterNot { isWorkShiftEvent(it.calendarId, it.title, prefs) }
                .any { !it.allDay }
            if (hasTimedPersonalEvent) null else d
        }
    }

    fun compileForStation(
        station: MarkStation,
        repository: VaultRepository,
        today: LocalDate = LocalDate.now(),
        userPrompt: String = ""
    ): CompiledSituation {
        val effectiveStation = if (station == MarkStation.TASKER) MarkStation.OPS else station
        val todayShort = today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val todayIso = today.toString()
        val tomorrow = today.plusDays(1)
        val tomorrowShort = tomorrow.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)

        val (todayShift, todayIsOverride) = resolveShiftForDate(repository, today)
        val (tomorrowShift, tomorrowIsOverride) = resolveShiftForDate(repository, tomorrow)
        val (nextOffDay, nextOffIso) = repository.resolveNextConcreteOffDay()
        val sevenDayStrip = buildResolvedSevenDayStrip(repository, today, 7)
        val clearOffDays = findClearOffDays(repository, today, 7)
        val clearOffDaysLabel = clearOffDays.joinToString(", ") { d ->
            val dow = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
            "$dow ${d.format(shortMonthDayFmt)} ($d)"
        }.ifBlank { "none in next 7d" }

        // 1. Ephemeral Short-ID pointers for open tasks & chores
        val openTasks = repository.activeTasks.value.filter { !it.completed }.take(12)
        val taskMap = linkedMapOf<String, String>()
        openTasks.forEachIndexed { idx, t -> taskMap["T${idx + 1}"] = t.title }

        val chores = repository.chores.value.take(10)
        val choreMap = linkedMapOf<String, String>()
        chores.forEachIndexed { idx, c -> choreMap["C${idx + 1}"] = c.title }

        // 2. Short-ID pointers for recipes ONLY on Sous Chef (keeps Ops context lean)
        val recipeMap = linkedMapOf<String, String>()
        val rankedRecipes = if (effectiveStation == MarkStation.SOUS_CHEF) {
            val sousChefEngine = SousChefEngine(MarkConfig.VAULT_ROOT)
            val liveStockNames = repository.zonedInventory.value.filter { !it.checked }.map { it.name }
            sousChefEngine.getRecipesRankedAgainstHouseholdInventory(liveStockNames)
                .filter { !it.needsParsing }
                .take(8)
        } else emptyList()
        rankedRecipes.forEachIndexed { idx, r -> recipeMap["R${idx + 1}"] = r.title }

        val pointerIndex = PointerIndex(taskIds = taskMap, choreIds = choreMap, recipeIds = recipeMap)

        // 3. Today's tasks/chores, synced calendar events & shift collision detection
        val prefs = repository.preferences.value
        val todayTasks = openTasks.filter {
            it.scheduledDate == todayIso || it.assignedDay.equals(todayShort, true)
        }
        val todayChores = chores.filter { it.assignedDay.equals(todayShort, true) }
        val todayEvents = repository.getMergedEventsForDate(todayIso)
            .filterNot { isWorkShiftEvent(it.calendarId, it.title, prefs) }
        val upcomingEvents = repository.getUpcomingMergedEvents(7)
            .filterNot { isWorkShiftEvent(it.calendarId, it.title, prefs) }
            .take(8)
        val todayCollisions = findCollisionsForDate(repository, today)
        val tomorrowCollisions = findCollisionsForDate(repository, tomorrow)

        // 4. Exact slot hydration map (guarantees zero "1010am-5pm" typos in briefs or TTS)
        val slots = linkedMapOf(
            "SHIFT_TODAY" to todayShift,
            "SHIFT_TOMORROW" to tomorrowShift,
            "NEXT_OFF_DAY" to "$nextOffDay ($nextOffIso)",
            "CLEAR_OFF_DAYS" to clearOffDaysLabel,
            "TASKS_TODAY" to (todayTasks.joinToString(", ") { it.title }.ifBlank { "none scheduled" }),
            "CHORES_TODAY" to (todayChores.joinToString(", ") { it.title }.ifBlank { "none scheduled" }),
            "EVENTS_TODAY" to (todayEvents.joinToString(", ") { "${it.title} (${it.startTime})" }.ifBlank { "none" })
        )

        // 5. Compile tight cognitive-compression brief
        val brief = buildString {
            appendLine("<compiled_situation_brief>")
            val ovTag = if (todayIsOverride) " [OVERRIDE]" else ""
            val tmrwOvTag = if (tomorrowIsOverride) " [OVERRIDE]" else ""
            appendLine("Today ($todayShort $todayIso): Shift = $todayShift$ovTag | Tomorrow ($tomorrowShort): $tomorrowShift$tmrwOvTag | Next Off-Day: $nextOffDay ($nextOffIso)")
            appendLine("Next 7 Days (Resolved): $sevenDayStrip")
            appendLine("Completely Clear Off-Days (No Shift & No Timed Appts, Next 7d): $clearOffDaysLabel")

            if (effectiveStation == MarkStation.MAIN) {
                // Compact deterministic 3-station Blackboard pulse (~45 tokens, 0 disk I/O)
                val activeDinners = repository.mealPlan.value.lines().count {
                    it.trim().startsWith("- [ ]") && !it.contains("(Breakfast)", true)
                }
                val activeBreakfasts = repository.mealPlan.value.lines().count {
                    it.trim().startsWith("- [ ]") && it.contains("(Breakfast)", true)
                }
                val dinnersLeft = (5 - activeDinners).coerceAtLeast(0)
                val breakfastsLeft = (5 - activeBreakfasts).coerceAtLeast(0)
                val openGroceries = repository.groceries.value.count { !it.checked }
                val onHandStock = repository.zonedInventory.value.count { !it.checked }
                val habitPulse = repository.habits.value.take(4).joinToString(", ") {
                    "${it.name} ${it.daysLogged.size}/${it.target}d"
                }.ifBlank { "none logged" }
                appendLine("Station Blackboard (Read-Only Pulse):")
                appendLine("  Ops: ${openTasks.size} open tasks (${todayTasks.size} today), ${chores.size} chores, ${upcomingEvents.size} upcoming events (collisions today: ${todayCollisions.size})")
                appendLine("  Sous Chef: $activeDinners/5 dinners ($dinnersLeft left), $activeBreakfasts/5 breakfasts ($breakfastsLeft left) | $openGroceries open groceries | $onHandStock on-hand items")
                appendLine("  Coach: $habitPulse")

                val activeRadar = repository.horizonRadar.value
                    .ifEmpty { Planner(repository).scanHorizonRadar(today) }
                    .filter { it.activeThresholdDays != null }
                    .take(3)
                if (activeRadar.isNotEmpty()) {
                    val radarLine = activeRadar.joinToString(" • ") { item ->
                        val whenStr = when (item.daysOut) {
                            0 -> "today"
                            1 -> "tomorrow"
                            else -> "in ${item.daysOut}d"
                        }
                        "${item.title} $whenStr (${item.dateIso}, ${item.tier})"
                    }
                    appendLine("Horizon Radar (Next 30d): $radarLine")
                }

                val activeSitreps = repository.activeSitrepsForDate(todayIso).take(5)
                if (activeSitreps.isNotEmpty()) {
                    appendLine("Station Sitreps & Countdowns:")
                    activeSitreps.forEach { s ->
                        val kindTag = if (s.kind == "PERSISTENT_TRACKER") "COUNTDOWN" else s.station
                        appendLine("  - [$kindTag] ${s.headline}")
                    }
                }
            }

            if (effectiveStation == MarkStation.OPS) {
                if (todayCollisions.isNotEmpty()) {
                    appendLine("SHIFT COLLISION TODAY: ${todayCollisions.joinToString(", ")} overlap a work shift.")
                }
                if (tomorrowCollisions.isNotEmpty()) {
                    appendLine("SHIFT COLLISION TOMORROW: ${tomorrowCollisions.joinToString(", ")} overlap a work shift.")
                }
                val activeRadar = repository.horizonRadar.value
                    .ifEmpty { Planner(repository).scanHorizonRadar(today) }
                    .filter { it.activeThresholdDays != null }
                    .take(3)
                if (activeRadar.isNotEmpty()) {
                    val radarLine = activeRadar.joinToString(" • ") { item ->
                        val whenStr = when (item.daysOut) {
                            0 -> "today"
                            1 -> "tomorrow"
                            else -> "in ${item.daysOut}d"
                        }
                        "${item.title} $whenStr (${item.dateIso}, ${item.tier})"
                    }
                    appendLine("Horizon Radar (Next 30d): $radarLine")
                }
                if (upcomingEvents.isNotEmpty()) {
                    val calLines = upcomingEvents.joinToString(" • ") { ev ->
                        val timeTag = if (ev.allDay) "All-day" else ev.startTime
                        val locTag = if (ev.location.isNotBlank()) " @ ${ev.location}" else ""
                        "${ev.date} $timeTag: ${ev.title}$locTag"
                    }
                    appendLine("Synced Calendar (Next 7d): $calLines")
                }
                if (openTasks.isNotEmpty()) {
                    appendLine("Open Tasks (use short IDs like T1 in manageTask):")
                    openTasks.forEachIndexed { idx, t ->
                        val tag = if (t.isBenched) "Benched" else t.assignedDay.ifBlank { t.day }
                        appendLine("  [T${idx + 1}] ${t.title} ($tag, ${t.priority})")
                    }
                }
                if (chores.isNotEmpty()) {
                    val dueLine = chores.mapIndexed { idx, c -> "[C${idx + 1}] ${c.title} (${c.assignedDay})" }.joinToString(" • ")
                    appendLine("Chores (use short IDs like C1 in manageTask): $dueLine")
                }
            }

            if (effectiveStation == MarkStation.SOUS_CHEF) {
                val activeDinners = repository.mealPlan.value.lines().count {
                    it.trim().startsWith("- [ ]") && !it.contains("(Breakfast)", true)
                }
                val activeBreakfasts = repository.mealPlan.value.lines().count {
                    it.trim().startsWith("- [ ]") && it.contains("(Breakfast)", true)
                }
                val dinnersLeft = (5 - activeDinners).coerceAtLeast(0)
                val breakfastsLeft = (5 - activeBreakfasts).coerceAtLeast(0)
                appendLine("Meal Plan Capacity: $activeDinners/5 Dinners ($dinnersLeft left), $activeBreakfasts/5 Breakfasts ($breakfastsLeft left) | Groceries Open: ${repository.groceries.value.count { !it.checked }}")
                if (rankedRecipes.isNotEmpty()) {
                    appendLine("Recipes (use short IDs like R1 with stageRecipe / showRecipeStep):")
                    rankedRecipes.take(5).forEachIndexed { idx, r ->
                        val miss = r.missingIngredients.take(3).joinToString(", ").ifBlank { "none" }
                        appendLine("  [R${idx + 1}] ${r.title} (${r.matchScorePct}% in stock; missing: $miss)")
                    }
                }
            }

            if (effectiveStation == MarkStation.COACH) {
                val habitLine = repository.habits.value.joinToString(" • ") {
                    "${it.name}: ${it.daysLogged.size}/${it.target}d"
                }.ifBlank { "No habits logged yet" }
                appendLine("Weekly Habits: $habitLine")
                val snap = repository.healthSnapshot.value
                if (snap.lastSyncedAt > 0L) {
                    val healthLine = com.example.mark2.data.HealthConnectBridge.formatCompactContext(snap)
                        .lines().firstOrNull().orEmpty()
                    if (healthLine.isNotBlank()) {
                        appendLine(healthLine)
                    }
                }
            }

            val activeMemLimit = if (effectiveStation == MarkStation.MAIN) 6 else 4
            val stationMemories = VaultRepository.filterActiveMemoriesForStation(
                memories = repository.activeMemories.value,
                stationId = effectiveStation.stationId,
                includeAllForOps = (effectiveStation == MarkStation.MAIN),
                limit = activeMemLimit
            )
            if (stationMemories.isNotEmpty()) {
                appendLine("Active Memory (TTL-Verified):")
                stationMemories.forEach { mem ->
                    val scopeTag = if (effectiveStation == MarkStation.MAIN && !mem.station.equals("MAIN", true)) {
                        " [${mem.station}]"
                    } else ""
                    appendLine("  - ${mem.fact}$scopeTag")
                }
            }

            val stationEntities = VaultRepository.filterEntityCardsForStation(
                cards = repository.entityCards.value,
                stationId = effectiveStation.stationId,
                limit = 6
            )
            if (stationEntities.isNotEmpty()) {
                val relevanceCorpus = buildString {
                    append(userPrompt)
                    append(' ')
                    todayEvents.forEach { append(it.title).append(' ') }
                    upcomingEvents.forEach { append(it.title).append(' ') }
                }
                appendLine("Entity Cards:")
                stationEntities.forEach { card ->
                    val aliasTag = if (card.aliases.isNotEmpty()) " (aka ${card.aliases.joinToString(", ")})" else ""
                    val relTag = if (card.relationship.isNotBlank()) ", ${card.relationship}" else ""
                    val terms = (listOf(card.name) + card.aliases).filter { it.trim().length >= 3 }
                    val isRelevant = card.importance >= 2 || (
                        relevanceCorpus.isNotBlank() && terms.any { term ->
                            Regex("""\b${Regex.escape(term.trim())}\b""", RegexOption.IGNORE_CASE)
                                .containsMatchIn(relevanceCorpus)
                        }
                    )
                    val detailParts = mutableListOf<String>()
                    if (card.summary.isNotBlank()) detailParts.add(card.summary)
                    if (isRelevant) {
                        if (card.keyDates.isNotEmpty()) {
                            val kdStr = card.keyDates.take(2).joinToString(", ") { "${it.label} ${it.mmDd}" }
                            detailParts.add("Dates: $kdStr")
                        }
                        val activeFacts = card.facts.filter { it.supersededAt == null }.takeLast(2).map { it.text }
                        if (activeFacts.isNotEmpty()) {
                            detailParts.add("Facts: ${activeFacts.joinToString("; ")}")
                        }
                        val latestUpdates = card.recentUpdates.takeLast(2).map { "${it.date}: ${it.text}" }
                        if (latestUpdates.isNotEmpty()) {
                            detailParts.add("Recent: ${latestUpdates.joinToString("; ")}")
                        }
                    }
                    val detailSuffix = if (detailParts.isNotEmpty()) ": ${detailParts.joinToString(" | ")}" else ""
                    appendLine("  - ${card.name}$aliasTag [${card.kind}$relTag]$detailSuffix")
                }
            }

            val toolHint = when (effectiveStation) {
                MarkStation.MAIN ->
                    "Use dispatchTicket to OPS, SOUS_CHEF, COACH, or ODYSSEUS for mutations, or answer read-only questions directly."
                MarkStation.OPS, MarkStation.TASKER ->
                    "Use manageTask (T1/C1), manageCalendar, setQuickReminder, or setShiftOverride."
                MarkStation.SOUS_CHEF ->
                    "Use stageRecipe (R1), showRecipeStep (R1), updateInventory, updateGroceryList, or updateMealPlan."
                MarkStation.COACH ->
                    "Use logAthletics, logHabit, rememberFact, or requestOdysseusResearch (opt-in)."
                MarkStation.ODYSSEUS ->
                    "Use webSearch, launchResearch, searchVault, saveNote, or createInteractiveArtifact."
            }
            appendLine("RULE: $toolHint")
            append("</compiled_situation_brief>")
        }

        return CompiledSituation(
            briefBlock = brief,
            pointerIndex = pointerIndex,
            hydrationSlots = slots
        )
    }

    /**
     * Precedence stack:
     * 1. Manual override in Work_Schedule.md (always wins).
     * 2. Work/Sling calendar at the Mon-Sun week level (filtered by optional calendarWorkShiftKeyword):
     *    - Published week (>=1 matching shift in that Mon-Sun week): matched events = work, empty days = Off.
     *    - Open-ended/placeholder shifts (<2h duration or missing end time): keep calendar start time and
     *      inherit typical shift duration from Work_Schedule.md so POST_SHIFT math stays accurate.
     * 3. Baseline Work_Schedule.md (used when no work calendar is linked or future week is unposted).
     */
    fun resolveShiftForDate(repository: VaultRepository, date: LocalDate): Pair<String, Boolean> {
        val iso = date.toString()
        val shortDay = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val baselineMap = repository.workSchedule.value
        val base = baselineMap[shortDay]?.trim().orEmpty().ifBlank { "Off" }

        // 1. Explicit manual override in Work_Schedule.md always wins
        val overrideVal = repository.scheduleOverrides.value[iso]
        if (!overrideVal.isNullOrBlank()) {
            return overrideVal.trim() to true
        }

        // 2. Week-level Work/Sling calendar authority (honors optional shift title keyword)
        val prefs = repository.preferences.value
        if (prefs.calendarWorkShiftId > 0L) {
            val monday = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            val weekIsoSet = (0L..6L).map { monday.plusDays(it).toString() }.toSet()
            val weekWorkEvents = repository.deviceCalendarEvents.value.filter {
                it.dateIso in weekIsoSet && isWorkShiftEvent(it.calendarId, it.title, prefs)
            }

            if (weekWorkEvents.isNotEmpty()) {
                val shiftEvent = weekWorkEvents.firstOrNull { it.dateIso == iso }
                val baseWin = TemporalCompass.parseShiftMinutes(base)

                if (shiftEvent == null) {
                    return "Off" to (baseWin != null)
                }

                val startMin = if (!shiftEvent.allDay) {
                    parseClockMinutes(shiftEvent.startTimeLabel) ?: extractClockMinutesFromTitle(shiftEvent.title)
                } else {
                    extractClockMinutesFromTitle(shiftEvent.title)
                }
                val endMin = if (!shiftEvent.allDay) parseClockMinutes(shiftEvent.endTimeLabel) else null

                val durationMins = if (startMin != null && endMin != null) {
                    if (endMin >= startMin) endMin - startMin else (endMin + 1440) - startMin
                } else 0

                val resolvedLabel = when {
                    startMin != null && endMin != null && durationMins >= 120 -> {
                        "${formatMinutesCompact(startMin)}-${formatMinutesCompact(endMin)}"
                    }
                    startMin != null -> {
                        val typicalDur = inferTypicalShiftDurationMinutes(baselineMap, shortDay)
                        val inferredEnd = (startMin + typicalDur) % 1440
                        "${formatMinutesCompact(startMin)}-${formatMinutesCompact(inferredEnd)}"
                    }
                    baseWin != null -> base
                    else -> {
                        val fallbackBase = baselineMap.values.firstOrNull { TemporalCompass.parseShiftMinutes(it) != null }
                        fallbackBase ?: shiftEvent.title
                    }
                }

                val resolvedWin = TemporalCompass.parseShiftMinutes(resolvedLabel)
                val differsFromBaseline = resolvedWin != baseWin
                return resolvedLabel to differsFromBaseline
            }
        }

        // 3. Baseline weekly schedule (unposted future week or no work calendar selected)
        return base to false
    }

    private fun inferTypicalShiftDurationMinutes(workSchedule: Map<String, String>, preferredDay: String): Int {
        val candidateShift = workSchedule[preferredDay]
            ?.takeIf { TemporalCompass.parseShiftMinutes(it) != null }
            ?: workSchedule.values.firstOrNull { TemporalCompass.parseShiftMinutes(it) != null }
        val win = candidateShift?.let { TemporalCompass.parseShiftMinutes(it) } ?: return 8 * 60
        val dur = if (win.second <= win.first) (win.second + 1440) - win.first else win.second - win.first
        return dur.coerceIn(4 * 60, 16 * 60)
    }

    private fun parseClockMinutes(raw: String): Int? {
        val clean = raw.trim().lowercase(Locale.US)
        if (clean.isBlank() || clean == "all-day") return null
        val m = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)?$""").find(clean) ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: 0
        val mer = m.groupValues[3].replace(".", "")
        if (mer == "pm" && hour in 1..11) hour += 12
        if (mer == "am" && hour == 12) hour = 0
        if (hour !in 0..23 || min !in 0..59) return null
        return (hour * 60) + min
    }

    private fun extractClockMinutesFromTitle(title: String): Int? {
        val m = Regex("""\b(\d{1,2})(?::(\d{2}))?\s*(a\.?m\.?|p\.?m\.?)\b""", RegexOption.IGNORE_CASE).find(title)
            ?: return null
        var hour = m.groupValues[1].toIntOrNull() ?: return null
        val min = m.groupValues[2].toIntOrNull() ?: 0
        val mer = m.groupValues[3].lowercase(Locale.US).replace(".", "")
        if (mer == "pm" && hour in 1..11) hour += 12
        if (mer == "am" && hour == 12) hour = 0
        if (hour !in 0..23 || min !in 0..59) return null
        return (hour * 60) + min
    }

    private fun formatMinutesCompact(totalMins: Int): String {
        val mod = ((totalMins % 1440) + 1440) % 1440
        val h24 = mod / 60
        val m = mod % 60
        val amPm = if (h24 >= 12) "pm" else "am"
        val h12 = if (h24 % 12 == 0) 12 else h24 % 12
        return if (m == 0) "$h12$amPm" else String.format(Locale.US, "%d:%02d%s", h12, m, amPm)
    }

    /**
     * Deterministic Collision Engine: flags open tasks, chores, or timed synced calendar events
     * scheduled on a workday with a real shift.
     */
    fun findCollisionsForDate(repository: VaultRepository, date: LocalDate): List<String> {
        val (shiftStr, _) = resolveShiftForDate(repository, date)
        val isWorkShift = TemporalCompass.parseShiftMinutes(shiftStr) != null
        if (!isWorkShift) return emptyList()

        val iso = date.toString()
        val shortDay = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val prefs = repository.preferences.value
        val hits = mutableListOf<String>()

        repository.activeTasks.value
            .filter { !it.completed && !it.isBenched }
            .filter { it.scheduledDate == iso || it.assignedDay.equals(shortDay, true) }
            .filter { it.weight.equals("heavy", true) || it.priority.equals("high", true) || it.scheduledTime.isNotBlank() }
            .forEach { hits.add("Task '${it.title}'") }

        repository.chores.value
            .filter { it.assignedDay.equals(shortDay, true) }
            .forEach { hits.add("Chore '${it.title}'") }

        repository.getMergedEventsForDate(iso)
            .filterNot { isWorkShiftEvent(it.calendarId, it.title, prefs) }
            .filterNot { it.allDay }
            .forEach { hits.add("Event '${it.title}' (${it.startTime})") }

        return hits
    }

    /**
     * Builds a 100% verified DailyBrief InjectedCard straight from Vault + synced Calendar state.
     */
    fun buildDailyBriefCard(repository: VaultRepository, date: LocalDate = LocalDate.now()): InjectedCard.DailyBrief {
        val iso = date.toString()
        val shortDay = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val niceLabel = date.format(DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US))
        val (shiftStr, isOverride) = resolveShiftForDate(repository, date)
        val prefs = repository.preferences.value

        val dayEvents = repository.getMergedEventsForDate(iso)
            .filterNot { isWorkShiftEvent(it.calendarId, it.title, prefs) }
            .map { ev ->
                val timeTag = if (ev.allDay) "All-day" else ev.startTime
                "${ev.title} ($timeTag)"
            }

        val dayTasks = repository.activeTasks.value
            .filter { !it.completed && !it.isBenched }
            .filter { it.scheduledDate == iso || it.assignedDay.equals(shortDay, true) }
            .map { t -> if (t.scheduledTime.isNotBlank()) "${t.title} (${t.scheduledTime})" else t.title }

        val dayChores = repository.chores.value
            .filter { it.assignedDay.equals(shortDay, true) }
            .map { it.title }

        return InjectedCard.DailyBrief(
            dateLabel = niceLabel,
            shiftText = shiftStr,
            isOverride = isOverride,
            tasks = dayEvents + dayTasks,
            chores = dayChores
        )
    }

    val ALLOWED_WIDGETS: Set<String> = setOf(
        "GROCERY_BY_STORE",
        "MEAL_PLAN_TODAY",
        "HABIT_STREAK",
        "ACTIVE_MEMORY"
    )

    const val MANIFEST_JSON_SCHEMA: String =
        """{"type":"object","properties":{"headline":{"type":"string"},"widgets":{"type":"array","items":{"type":"string","enum":["GROCERY_BY_STORE","MEAL_PLAN_TODAY","HABIT_STREAK","ACTIVE_MEMORY"]},"maxItems":4},"rationale":{"type":"string"}},"required":["headline","widgets","rationale"],"additionalProperties":false}"""

    private val manifestJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val shoppingCueRegex = Regex(
        """grocer|shop|store|costco|whole foods|trader joe|safeway|99 ranch|market""",
        RegexOption.IGNORE_CASE
    )

    private fun countOpenGroceries(repository: VaultRepository): Int {
        val groupedCount = repository.storeGroupedGroceries.value.count { !it.checked }
        return if (groupedCount > 0) groupedCount else repository.groceries.value.count { !it.checked }
    }

    private fun shouldGuaranteeGroceryWidget(
        repository: VaultRepository,
        today: LocalDate
    ): Boolean {
        if (countOpenGroceries(repository) <= 0) return false
        val (todayShift, _) = resolveShiftForDate(repository, today)
        val isOffDay = TemporalCompass.parseShiftMinutes(todayShift) == null
        if (isOffDay) return true

        val todayIso = today.toString()
        val todayShort = today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val prefs = repository.preferences.value

        val hasShoppingTask = repository.activeTasks.value
            .filter { !it.completed && !it.isBenched }
            .filter {
                it.scheduledDate == todayIso ||
                    it.assignedDay.equals("Today", ignoreCase = true) ||
                    it.assignedDay.equals(todayShort, ignoreCase = true)
            }
            .any { shoppingCueRegex.containsMatchIn(it.title) }
        if (hasShoppingTask) return true

        val hasShoppingEvent = repository.getMergedEventsForDate(todayIso)
            .filterNot { isWorkShiftEvent(it.calendarId, it.title, prefs) }
            .any { shoppingCueRegex.containsMatchIn("${it.title} ${it.location} ${it.notes}") }
        return hasShoppingEvent
    }

    fun buildDeterministicManifest(
        repository: VaultRepository,
        today: LocalDate = LocalDate.now()
    ): TodayBoardManifest {
        val todayIso = today.toString()
        val todayShort = today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val (todayShift, _) = resolveShiftForDate(repository, today)
        val isOffDay = TemporalCompass.parseShiftMinutes(todayShift) == null

        val openGroceries = countOpenGroceries(repository)
        val openMeals = repository.mealPlan.value.lines().count { it.trim().startsWith("- [ ]") }
        val hasHabits = repository.habits.value.isNotEmpty()
        val hasMemories = VaultRepository.filterActiveMemoriesForStation(
            memories = repository.activeMemories.value,
            stationId = "MAIN"
        ).isNotEmpty()

        val widgets = mutableListOf<String>()
        if (shouldGuaranteeGroceryWidget(repository, today)) {
            widgets.add("GROCERY_BY_STORE")
        }
        if (openMeals > 0) {
            widgets.add("MEAL_PLAN_TODAY")
        }
        if (hasHabits) {
            widgets.add("HABIT_STREAK")
        }
        if (hasMemories) {
            widgets.add("ACTIVE_MEMORY")
        }

        val headline = when {
            isOffDay && openGroceries > 0 -> "$todayShort Off-Day • Errands & Kitchen Focus"
            isOffDay -> "$todayShort Off-Day Board"
            else -> "$todayShort Shift Board ($todayShift)"
        }
        val rationale = if (widgets.isEmpty()) {
            "Minimal board for $todayShort with no open grocery, meal, habit, or memory modules."
        } else {
            "Selected ${widgets.size} active module(s) from live vault state ($openGroceries open groceries, $openMeals open meals)."
        }

        return TodayBoardManifest(
            dateIso = todayIso,
            headline = headline,
            widgets = widgets.distinct().take(4),
            rationale = rationale,
            generatedAt = System.currentTimeMillis(),
            source = "deterministic"
        )
    }

    suspend fun compileAndSaveTodayBoardManifest(
        repository: VaultRepository,
        today: LocalDate = LocalDate.now()
    ): TodayBoardManifest {
        val fallback = buildDeterministicManifest(repository, today)
        val guaranteeGroceries = shouldGuaranteeGroceryWidget(repository, today)

        val compiled = compileForStation(MarkStation.MAIN, repository, today)
        val openGroceries = countOpenGroceries(repository)
        val openMealLines = repository.mealPlan.value.lines().count { it.trim().startsWith("- [ ]") }
        val habitsCount = repository.habits.value.size
        val memoriesCount = VaultRepository.filterActiveMemoriesForStation(
            memories = repository.activeMemories.value,
            stationId = "MAIN"
        ).size

        val manifest = if (LlmEngine.isChatModelLoaded) {
            val slots = compiled.hydrationSlots
            val compactSnapshot = buildString {
                appendLine("Date: $today (${today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)})")
                appendLine("Shift: ${slots["SHIFT_TODAY"].orEmpty()} | Tomorrow: ${slots["SHIFT_TOMORROW"].orEmpty()}")
                appendLine("Events: ${slots["EVENTS_TODAY"].orEmpty().take(120)}")
                appendLine("Tasks: ${slots["TASKS_TODAY"].orEmpty().take(160)}")
                appendLine("Chores: ${slots["CHORES_TODAY"].orEmpty().take(100)}")
                appendLine("Open groceries: $openGroceries | Open meals: $openMealLines | Habits: $habitsCount | Active memories: $memoriesCount")
                append("Choose the best Today board widgets (up to 4) and a concise headline + rationale.")
            }
            val systemInstruction =
                "You curate Mark's Today dashboard manifest. Return ONLY valid JSON matching the schema. " +
                    "Use only allowed widget IDs: GROCERY_BY_STORE, MEAL_PLAN_TODAY, HABIT_STREAK, ACTIVE_MEMORY. " +
                    "Keep headline <= 8 words and rationale <= 18 words."

            val raw = LlmEngine.generateConstrainedJson(
                prompt = compactSnapshot,
                systemInstruction = systemInstruction,
                jsonSchema = MANIFEST_JSON_SCHEMA
            )

            parseConstrainedManifestOrFallback(
                rawJson = raw,
                today = today,
                guaranteeGroceries = guaranteeGroceries,
                fallback = fallback
            )
        } else {
            fallback
        }

        repository.saveTodayBoardManifest(manifest)
        return manifest
    }

    private fun parseConstrainedManifestOrFallback(
        rawJson: String?,
        today: LocalDate,
        guaranteeGroceries: Boolean,
        fallback: TodayBoardManifest
    ): TodayBoardManifest {
        if (rawJson.isNullOrBlank()) return fallback
        return runCatching {
            val obj = manifestJson.parseToJsonElement(rawJson).jsonObject
            val parsedHeadline = obj["headline"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val parsedRationale = obj["rationale"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
            val parsedWidgets = obj["widgets"]?.jsonArray
                ?.mapNotNull { it.jsonPrimitive.contentOrNull?.trim()?.uppercase(Locale.US) }
                ?.filter { it in ALLOWED_WIDGETS }
                ?.distinct()
                ?.toMutableList()
                ?: mutableListOf()

            if (guaranteeGroceries && "GROCERY_BY_STORE" !in parsedWidgets) {
                parsedWidgets.add(0, "GROCERY_BY_STORE")
            }

            TodayBoardManifest(
                dateIso = today.toString(),
                headline = parsedHeadline.ifBlank { fallback.headline }.take(120),
                widgets = parsedWidgets.distinct().take(4),
                rationale = parsedRationale.ifBlank { fallback.rationale }.take(180),
                generatedAt = System.currentTimeMillis(),
                source = "llguidance"
            )
        }.getOrElse { fallback }
    }
}