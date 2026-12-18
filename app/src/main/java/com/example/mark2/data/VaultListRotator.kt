package com.example.mark2.data

import com.example.mark2.core.MarkConfig
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

object VaultListRotator {

    private const val GROCERY_GRACE_MS = 6L * 60L * 60L * 1000L       // 6 hours
    private const val INVENTORY_GRACE_MS = 6L * 60L * 60L * 1000L     // 6 hours
    private const val TASK_MAX_GRACE_MS = 12L * 60L * 60L * 1000L     // 12 hours (or midnight)
    private const val MEAL_GRACE_MS = 48L * 60L * 60L * 1000L         // 48 hours

    private val lock = Any()
    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
        coerceInputValues = true
        isLenient = true
    }

    private val trackerFile: File
        get() = MarkConfig.ROTATION_TIMESTAMPS_JSON

    data class RotationReport(
        val rotatedTasks: Int = 0,
        val rotatedGroceries: Int = 0,
        val rotatedMeals: Int = 0,
        val rotatedInventory: Int = 0,
        val rotatedEvents: Int = 0
    ) {
        val total: Int get() = rotatedTasks + rotatedGroceries + rotatedMeals + rotatedInventory + rotatedEvents
    }

    fun recordChecked(bucket: String, rawLineText: String, timestampMs: Long = System.currentTimeMillis()) = synchronized(lock) {
        val map = loadTracker().toMutableMap()
        map[buildKey(bucket, rawLineText)] = timestampMs
        saveTracker(map)
    }

    fun clearChecked(bucket: String, rawLineText: String) = synchronized(lock) {
        val map = loadTracker().toMutableMap()
        if (map.remove(buildKey(bucket, rawLineText)) != null) {
            saveTracker(map)
        }
    }

    fun runFullSweep(forceClearChecked: Boolean = false): RotationReport = synchronized(lock) {
        MarkConfig.ensureDirectoriesExist()
        val now = System.currentTimeMillis()
        val today = LocalDate.now()
        val tracker = loadTracker().toMutableMap()

        val tasksCount = rotateTasks(now, today, forceClearChecked)
        val groceriesCount = rotateMarkdownChecklist(
            file = MarkConfig.GROCERY_FILE,
            bucket = "grocery",
            graceMs = GROCERY_GRACE_MS,
            archivePrefix = "Shopping_Log",
            pruneEmptyHeaders = true,
            preserveDefaultHeader = "# Grocery List",
            now = now,
            today = today,
            tracker = tracker,
            forceClear = forceClearChecked
        )
        val mealsCount = rotateMarkdownChecklist(
            file = MarkConfig.MEALS_FILE,
            bucket = "meal",
            graceMs = MEAL_GRACE_MS,
            archivePrefix = "Meal_History",
            pruneEmptyHeaders = false,
            preserveDefaultHeader = "# Meal Plan",
            now = now,
            today = today,
            tracker = tracker,
            forceClear = forceClearChecked
        )
        val inventoryCount = rotateMarkdownChecklist(
            file = MarkConfig.INVENTORY_FILE,
            bucket = "inventory",
            graceMs = INVENTORY_GRACE_MS,
            archivePrefix = null,
            pruneEmptyHeaders = false,
            preserveDefaultHeader = "# Household Inventory",
            now = now,
            today = today,
            tracker = tracker,
            forceClear = forceClearChecked
        )
        val eventsCount = rotatePastCalendarEvents(today)

        saveTracker(tracker)

        RotationReport(
            rotatedTasks = tasksCount,
            rotatedGroceries = groceriesCount,
            rotatedMeals = mealsCount,
            rotatedInventory = inventoryCount,
            rotatedEvents = eventsCount
        )
    }

    private fun rotateTasks(now: Long, today: LocalDate, forceClear: Boolean): Int {
        val file = MarkConfig.ACTIVE_TASKS_JSON
        if (!file.exists()) return 0

        val tasks = runCatching { json.decodeFromString<List<TaskItem>>(file.readText()) }
            .getOrDefault(emptyList())
        if (tasks.isEmpty()) return 0

        val kept = mutableListOf<TaskItem>()
        val archived = mutableListOf<TaskItem>()
        var mutated = false

        for (task in tasks) {
            if (!task.completed) {
                kept.add(task)
                continue
            }

            val normalizedTask = if (task.isBenched) {
                mutated = true
                task.copy(isBenched = false)
            } else task

            val shouldRotate = when {
                forceClear -> true
                normalizedTask.completedAt > 0L -> {
                    val doneDate = Instant.ofEpochMilli(normalizedTask.completedAt)
                        .atZone(ZoneId.systemDefault()).toLocalDate()
                    doneDate.isBefore(today) || (now - normalizedTask.completedAt) >= TASK_MAX_GRACE_MS
                }
                else -> {
                    val fallbackDate = parseDateFlexible(normalizedTask.scheduledDate)
                        ?: parseDateFlexible(normalizedTask.created)
                    fallbackDate != null && fallbackDate.isBefore(today)
                }
            }

            if (shouldRotate) {
                archived.add(normalizedTask)
                mutated = true
            } else if (normalizedTask.completedAt == 0L) {
                kept.add(normalizedTask.copy(completedAt = now))
                mutated = true
            } else {
                kept.add(normalizedTask)
            }
        }

        if (archived.isNotEmpty()) {
            val todayStr = today.toString()
            val lines = archived.map { t ->
                val doneDateStr = if (t.completedAt > 0L) {
                    Instant.ofEpochMilli(t.completedAt).atZone(ZoneId.systemDefault()).toLocalDate().toString()
                } else todayStr
                "- [x] ${t.title.replace("\n", " ").trim()} (Completed: $doneDateStr)"
            }
            appendToMonthlyArchive("Completed_Tasks", today, lines)
        }

        if (mutated) {
            writeAtomically(file, json.encodeToString(kept))
        }
        return archived.size
    }

    private fun rotateMarkdownChecklist(
        file: File,
        bucket: String,
        graceMs: Long,
        archivePrefix: String?,
        pruneEmptyHeaders: Boolean,
        preserveDefaultHeader: String,
        now: Long,
        today: LocalDate,
        tracker: MutableMap<String, Long>,
        forceClear: Boolean
    ): Int {
        if (!file.exists()) return 0
        val lines = runCatching { file.readLines() }.getOrDefault(emptyList())
        if (lines.isEmpty()) return 0

        val checkedRegex = Regex("""^\s*-\s*\[[xX]]\s*(.+)$""")
        val keptLines = mutableListOf<String>()
        val rotatedItems = mutableListOf<String>()
        val activeCheckedKeys = mutableSetOf<String>()

        for (line in lines) {
            val m = checkedRegex.find(line)
            if (m == null) {
                keptLines.add(line)
                continue
            }

            val itemText = m.groupValues[1].trim()
            val key = buildKey(bucket, itemText)
            val checkedAt = tracker[key]

            val shouldRotate = when {
                forceClear -> true
                checkedAt == null -> {
                    val fileDate = Instant.ofEpochMilli(file.lastModified())
                        .atZone(ZoneId.systemDefault()).toLocalDate()
                    if (fileDate.isBefore(today)) {
                        true
                    } else {
                        tracker[key] = now
                        activeCheckedKeys.add(key)
                        false
                    }
                }
                else -> {
                    val checkedDate = Instant.ofEpochMilli(checkedAt)
                        .atZone(ZoneId.systemDefault()).toLocalDate()
                    val expiredByAge = (now - checkedAt) >= graceMs
                    val expiredByNewDay = graceMs <= GROCERY_GRACE_MS && checkedDate.isBefore(today)
                    expiredByAge || expiredByNewDay
                }
            }

            if (shouldRotate) {
                rotatedItems.add(itemText)
                tracker.remove(key)
            } else {
                activeCheckedKeys.add(key)
                keptLines.add(line)
            }
        }

        tracker.keys.filter { it.startsWith("$bucket|") && it !in activeCheckedKeys }
            .forEach { tracker.remove(it) }

        if (rotatedItems.isEmpty()) return 0

        val finalLines = if (pruneEmptyHeaders) pruneEmptyH2Sections(keptLines) else keptLines
        val contentOut = finalLines.joinToString("\n")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
            .ifBlank { preserveDefaultHeader } + "\n"

        writeAtomically(file, contentOut)

        if (!archivePrefix.isNullOrBlank()) {
            val stamp = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(now))
            appendToMonthlyArchive(
                prefix = archivePrefix,
                date = today,
                entries = rotatedItems.map { "- [x] $it ($stamp)" }
            )
        }

        return rotatedItems.size
    }

    private fun rotatePastCalendarEvents(today: LocalDate): Int {
        val file = MarkConfig.CALENDAR_JSON
        if (!file.exists()) return 0

        val events = runCatching { json.decodeFromString<List<CalendarEventItem>>(file.readText()) }
            .getOrDefault(emptyList())
        if (events.isEmpty()) return 0

        val cutoff = today.minusDays(2)
        val kept = mutableListOf<CalendarEventItem>()
        val archived = mutableListOf<CalendarEventItem>()

        for (ev in events) {
            val parsed = parseDateFlexible(ev.date)
            if (parsed != null && parsed.isBefore(cutoff)) {
                archived.add(ev)
            } else {
                kept.add(ev)
            }
        }

        if (archived.isNotEmpty()) {
            val lines = archived.map { ev ->
                val loc = if (ev.location.isNotBlank()) " @ ${ev.location}" else ""
                "- ${ev.date} ${ev.startTime}: ${ev.title}$loc"
            }
            appendToMonthlyArchive("Past_Events", today, lines)
            writeAtomically(file, json.encodeToString(kept))
        }

        return archived.size
    }

    private fun pruneEmptyH2Sections(lines: List<String>): List<String> {
        val result = mutableListOf<String>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            if (line.trim().startsWith("## ")) {
                var j = i + 1
                var hasItem = false
                while (j < lines.size && !lines[j].trim().startsWith("## ")) {
                    if (lines[j].trim().startsWith("- ")) {
                        hasItem = true
                        break
                    }
                    j++
                }
                if (hasItem) {
                    result.add(line)
                }
                i++
            } else {
                result.add(line)
                i++
            }
        }
        return result
    }

    private fun appendToMonthlyArchive(prefix: String, date: LocalDate, entries: List<String>) {
        if (entries.isEmpty()) return
        MarkConfig.FOLDER_ARCHIVE.mkdirs()
        val monthTag = date.format(DateTimeFormatter.ofPattern("yyyy-MM", Locale.US))
        val archiveFile = File(MarkConfig.FOLDER_ARCHIVE, "${prefix}_$monthTag.md")
        val existing = if (archiveFile.exists()) archiveFile.readText().trimEnd() else "# ${prefix.replace("_", " ")} ($monthTag)"
        val updated = buildString {
            appendLine(existing)
            entries.forEach { appendLine(it) }
        }
        writeAtomically(archiveFile, updated)
    }

    private fun parseDateFlexible(raw: String): LocalDate? {
        val clean = raw.trim()
        if (clean.isBlank()) return null
        val formats = listOf("yyyy-MM-dd", "MM/dd/yyyy", "M/d/yyyy")
        for (fmt in formats) {
            val parsed = runCatching { LocalDate.parse(clean, DateTimeFormatter.ofPattern(fmt, Locale.US)) }.getOrNull()
            if (parsed != null) return parsed
        }
        return null
    }

    private fun buildKey(bucket: String, text: String): String =
        "$bucket|${text.trim().lowercase(Locale.US)}"

    private fun loadTracker(): Map<String, Long> {
        if (!trackerFile.exists()) return emptyMap()
        return runCatching {
            val decoded: Map<String, Long> = json.decodeFromString(trackerFile.readText())
            decoded
        }.getOrDefault(emptyMap())
    }

    private fun saveTracker(map: Map<String, Long>) {
        writeAtomically(trackerFile, json.encodeToString(map))
    }

    private fun writeAtomically(target: File, content: String) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, "${target.name}.tmp")
        tmp.writeText(content)
        if (!tmp.renameTo(target)) {
            target.writeText(content)
            tmp.delete()
        }
    }
}