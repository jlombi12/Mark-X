package com.example.mark2.domain

import android.content.Context
import com.example.mark2.core.CronJobItem
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.MarkFriendVoice
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.data.AlertLedger
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import java.io.File
import java.time.Clock
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Locale

enum class ArrivalTriggerKind {
    STORE_LIST,
    HOME_OFF_DAY_CHORES,
    ARRIVAL_REMINDER
}

data class ArrivalTriggerResult(
    val kind: ArrivalTriggerKind,
    val placeName: String,
    val message: String,
    val actionLabel: String = "",
    val targetListPath: String? = null,
    val completedJobIds: List<String> = emptyList(),
    val dedupeKey: String
)

/**
 * Local geofence arrival trigger engine routed strictly through Mark (Chief of Staff).
 *
 * Supports:
 * 1. Saved store arrival when a linked list (or open store items in Grocery_List.md) exists
 *    -> tappable notification + in-app/home pop-up card opening that list.
 * 2. Home arrival on an off day when verified due off-day chores exist -> gentle friend-text check-in.
 * 3. Location-pinned reminders ("Remind me when I get home..." / "...get to work...") firing on arrival.
 */
object GeofenceArrivalEngine {

    const val ARRIVAL_COOLDOWN_MS: Long = 2L * 60L * 60L * 1000L // 2 hours per place/trigger

    /**
     * Pure JVM-testable arrival evaluator using Haversine proximity against [places],
     * grounded strictly in real vault lists, chores, work schedule, and arrival reminders.
     */
    fun evaluateArrivals(
        latitude: Double,
        longitude: Double,
        places: List<SavedPlace>,
        repository: VaultRepository,
        cronJobs: List<CronJobItem> = MarkCronScheduler.loadJobs(),
        alertLedger: AlertLedger = repository.loadAlertLedger(),
        clock: Clock = Clock.systemDefaultZone()
    ): List<ArrivalTriggerResult> {
        val (matchedPlace, _) = SavedPlacesManager.findContainingPlace(latitude, longitude, places)
            ?: return emptyList()

        val nowMs = clock.millis()
        val today = LocalDate.now(clock)
        val todayIso = today.toString()
        val todayShort = today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
        val results = mutableListOf<ArrivalTriggerResult>()

        fun isOnCooldown(key: String): Boolean {
            val lastFired = alertLedger.firedKeys[key] ?: return false
            return (nowMs - lastFired) < ARRIVAL_COOLDOWN_MS
        }

        // 1. Location-pinned arrival reminders ("ONLY_IF_AT_ZONE:<PlaceName>")
        val matchingArrivalReminders = cronJobs.filter { job ->
            job.enabled &&
                job.conditionGate.startsWith("ONLY_IF_AT_ZONE:", ignoreCase = true) &&
                ProperNounPlaceTagger.matchesProperNoun(
                    matchedPlace.name,
                    job.conditionGate.substringAfter(":").trim()
                ) &&
                (job.scheduleType.equals("ON_ARRIVAL", ignoreCase = true) ||
                    job.actionMode.equals("REMINDER_TEXT", ignoreCase = true))
        }
        matchingArrivalReminders.forEach { job ->
            val key = "geo:reminder:${job.id}"
            if (!isOnCooldown(key)) {
                val reminderText = job.payload.ifBlank { job.title }.trim()
                val msg = MarkFriendVoice.formatArrivalReminder(
                    placeName = matchedPlace.name,
                    reminderText = reminderText,
                    clock = clock
                )
                if (msg.isNotBlank()) {
                    val autoDisableIds = if (job.scheduleType.equals("ON_ARRIVAL", true) ||
                        job.scheduleType.equals("ONCE", true)
                    ) listOf(job.id) else emptyList()
                    results.add(
                        ArrivalTriggerResult(
                            kind = ArrivalTriggerKind.ARRIVAL_REMINDER,
                            placeName = matchedPlace.name,
                            message = msg,
                            completedJobIds = autoDisableIds,
                            dedupeKey = key
                        )
                    )
                }
            }
        }

        // 2. Saved store arrival -> linked list pop-up & notification
        val refreshedPlace = ProperNounPlaceTagger.autoLinkPlace(
            place = matchedPlace,
            vaultRoot = MarkConfig.VAULT_ROOT,
            tasks = repository.activeTasks.value,
            groceryStores = repository.storeGroupedGroceries.value
                .filter { !it.checked }
                .map { it.store }
                .filter { it.isNotBlank() }
                .distinct(),
            checklistFiles = repository.listVaultChecklistFiles()
        )
        val storeListResolution = resolveActiveLinkedListForPlace(refreshedPlace, repository)
        if (storeListResolution != null) {
            val (listAbsPath, openItemCount) = storeListResolution
            val key = "geo:store:${ProperNounPlaceTagger.toSlugTag(matchedPlace.name)}"
            if (!isOnCooldown(key)) {
                val msg = MarkFriendVoice.formatStoreArrival(
                    placeName = matchedPlace.name,
                    openItemCount = openItemCount,
                    clock = clock
                )
                results.add(
                    ArrivalTriggerResult(
                        kind = ArrivalTriggerKind.STORE_LIST,
                        placeName = matchedPlace.name,
                        message = msg,
                        actionLabel = "Open ${matchedPlace.name} list",
                        targetListPath = listAbsPath,
                        dedupeKey = key
                    )
                )
            }
        }

        // 3. Home arrival on an off day -> gentle check-in surfacing verified due off-day chores
        val isHomePlace = ProperNounPlaceTagger.matchesProperNoun("Home", matchedPlace.name)
        if (isHomePlace) {
            val (shiftToday, _) = SituationCompiler.resolveShiftForDate(repository, today)
            val isOffDay = TemporalCompass.parseShiftMinutes(shiftToday) == null
            if (isOffDay) {
                val planner = Planner(repository, clock)
                val dueChores = repository.chores.value
                    .filter { chore ->
                        planner.isChoreDueForDay(
                            chore = chore,
                            dayShort = todayShort,
                            dateIso = todayIso,
                            isTargetToday = true,
                            isTargetOffDay = true
                        )
                    }
                    .map { it.title.trim() }
                    .filter { it.isNotBlank() }

                val key = "geo:home_offday:$todayIso"
                if (dueChores.isNotEmpty() && !isOnCooldown(key)) {
                    val msg = MarkFriendVoice.formatHomeOffDayChores(dueChores, clock)
                    if (msg.isNotBlank()) {
                        results.add(
                            ArrivalTriggerResult(
                                kind = ArrivalTriggerKind.HOME_OFF_DAY_CHORES,
                                placeName = matchedPlace.name,
                                message = msg,
                                dedupeKey = key
                            )
                        )
                    }
                }
            }
        }

        return results
    }

    /**
     * Checks live device location against saved places and routes every triggered arrival alert
     * strictly through Mark (Chief of Staff).
     */
    fun checkAndDeliverArrivals(
        context: Context,
        repository: VaultRepository,
        clock: Clock = Clock.systemDefaultZone()
    ): List<ArrivalTriggerResult> {
        val (loc, _) = SavedPlacesManager.readCurrentDeviceLocation(context)
        if (loc == null) return emptyList()

        val places = SavedPlacesManager.loadPlaces()
        if (places.isEmpty()) return emptyList()

        val cronJobs = MarkCronScheduler.loadJobs()
        val ledger = repository.loadAlertLedger()
        val triggers = evaluateArrivals(
            latitude = loc.latitude,
            longitude = loc.longitude,
            places = places,
            repository = repository,
            cronJobs = cronJobs,
            alertLedger = ledger,
            clock = clock
        )
        if (triggers.isEmpty()) return emptyList()

        // Record cooldowns & auto-disable one-off arrival reminders
        val nowMs = clock.millis()
        val updatedKeys = ledger.firedKeys.toMutableMap()
        val disableJobIds = LinkedHashSet<String>()
        triggers.forEach { trigger ->
            updatedKeys[trigger.dedupeKey] = nowMs
            disableJobIds.addAll(trigger.completedJobIds)
        }
        val cutoff = nowMs - 60L * 86_400_000L
        repository.saveAlertLedger(ledger.copy(firedKeys = updatedKeys.filterValues { it >= cutoff }))

        if (disableJobIds.isNotEmpty()) {
            val updatedJobs = cronJobs.map { job ->
                if (job.id in disableJobIds) {
                    job.copy(enabled = false, lastRunAt = nowMs, nextRunAt = 0L, lastStatus = "Fired on arrival")
                } else {
                    job
                }
            }
            MarkCronScheduler.saveJobs(updatedJobs)
        }

        // Route every arrival trigger strictly through Mark (Chief of Staff)
        triggers.forEach { trigger ->
            repository.appendAiProactiveMessage(
                sessionId = MarkStation.MAIN.sessionFileName,
                markText = trigger.message,
                title = MarkStation.MAIN.title
            )
            MarkNotificationHelper.notifyAgentMessage(
                context = context,
                station = MarkStation.MAIN,
                sessionId = MarkStation.MAIN.sessionFileName,
                latestMessage = trigger.message,
                isTimeSensitive = trigger.kind == ArrivalTriggerKind.ARRIVAL_REMINDER,
                clock = clock,
                actionLabel = trigger.actionLabel,
                openListPath = trigger.targetListPath
            )
        }
        return triggers
    }

    /**
     * Resolves an existing linked list file + open item count for a saved place.
     * For standalone checklists (e.g. `Trader_Joes.md`), returns it when present (even if items are open).
     * For `Grocery_List.md`, requires at least 1 unchecked item under the matching store section.
     */
    private fun resolveActiveLinkedListForPlace(
        place: SavedPlace,
        repository: VaultRepository
    ): Pair<String, Int>? {
        val groceryCanonical = runCatching { MarkConfig.GROCERY_FILE.canonicalPath }
            .getOrElse { MarkConfig.GROCERY_FILE.absolutePath }

        // Prefer a dedicated store list file (e.g., Trader_Joes.md) over generic Grocery_List.md
        val resolvedFiles = place.linkedListPaths
            .mapNotNull { rel -> VaultFileStore.resolveWithinRoot(MarkConfig.VAULT_ROOT, rel) }
            .filter { it.exists() && it.isFile }
            .sortedBy { f ->
                val c = runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
                if (c == groceryCanonical) 1 else 0
            }

        for (file in resolvedFiles) {
            val canonical = runCatching { file.canonicalPath }.getOrElse { file.absolutePath }
            if (canonical == groceryCanonical) {
                val openInMemory = repository.storeGroupedGroceries.value.count {
                    !it.checked && ProperNounPlaceTagger.matchesProperNoun(place.name, it.store)
                }
                val openInFile = if (openInMemory > 0) {
                    openInMemory
                } else {
                    countOpenStoreItemsInGroceryMarkdown(file, place.name)
                }
                if (openInFile > 0) {
                    return file.absolutePath to openInFile
                }
            } else {
                val raw = VaultFileStore.readTextSafe(file)
                val openCount = raw.lineSequence().count { it.trim().startsWith("- [ ]") }
                // Dedicated place list exists — open it if it has unchecked items OR any content
                if (openCount > 0 || raw.lineSequence().any { it.trim().startsWith("- ") }) {
                    return file.absolutePath to openCount
                }
            }
        }
        return null
    }

    private fun countOpenStoreItemsInGroceryMarkdown(file: File, placeName: String): Int {
        val lines = VaultFileStore.readTextSafe(file).lines()
        var inMatchingStore = false
        var count = 0
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("## ")) {
                inMatchingStore = ProperNounPlaceTagger.matchesProperNoun(
                    placeName,
                    trimmed.removePrefix("## ").trim()
                )
            } else if (inMatchingStore && trimmed.startsWith("- [ ]")) {
                count++
            }
        }
        return count
    }
}
