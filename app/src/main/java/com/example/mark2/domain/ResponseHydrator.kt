package com.example.mark2.domain

import android.content.Context
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.MarkReminderScheduler
import com.example.mark2.data.InjectedCard
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.normalizeHabitName
import com.example.mark2.domain.agent.skills.ToolArgumentValidator
import com.example.mark2.domain.agent.skills.ToolDateHelper
import com.example.mark2.worker.SousChefEngine
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

/**
 * 1. ResponseHydrator: swaps verified {{SLOT}} tokens into Mark's prose before UI render & Kokoro TTS,
 *    and strips accidental repeated shift/time stutters.
 * 2. Tier0FastPath: executes unambiguous single commands in <10ms with 0 GPU tokens.
 */
object ResponseHydrator {

    fun hydrate(rawText: String, slots: Map<String, String>): String {
        if (rawText.isBlank()) return rawText
        var out = rawText
        slots.forEach { (key, value) ->
            if (value.isNotBlank()) {
                out = out.replace("{{$key}}", value, ignoreCase = true)
            }
        }
        // Guard against accidental doubled time ranges like "10am-5pm 10am-5pm"
        out = out.replace(
            Regex("""(\b\d{1,2}(?::\d{2})?\s*(?:am|pm)\s*[-–]\s*\d{1,2}(?::\d{2})?\s*(?:am|pm))\s+\1\b""", RegexOption.IGNORE_CASE),
            "$1"
        )
        // Guard against doubled hour digits like "1010am" -> "10am"
        out = out.replace(
            Regex("""\b(\d{1,2})\1(am|pm)\b""", RegexOption.IGNORE_CASE),
            "$1$2"
        )
        return out.trim()
    }
}

object Tier0FastPath {

    data class FastPathResult(
        val replyText: String,
        val traceLabel: String,
        val mutatedFiles: List<String> = emptyList(),
        val injectedCards: List<InjectedCard> = emptyList()
    )

    data class SortedDumpItem(
        val categoryLabel: String,
        val detailText: String
    )

    data class BrainDumpReceipt(
        val summary: String,
        val items: List<SortedDumpItem>,
        val undoSnapshotId: String,
        val isPreview: Boolean = false
    )

    private val DAY_NAME_MAP = listOf(
        "monday" to ("Mon" to "Monday"),
        "tuesday" to ("Tue" to "Tuesday"),
        "wednesday" to ("Wed" to "Wednesday"),
        "thursday" to ("Thu" to "Thursday"),
        "friday" to ("Fri" to "Friday"),
        "saturday" to ("Sat" to "Saturday"),
        "sunday" to ("Sun" to "Sunday")
    )

    private fun capitalizeSentence(text: String): String {
        val clean = text.trim().trimEnd('.', '!')
        if (clean.isEmpty()) return ""
        return clean.replaceFirstChar { ch ->
            if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
        }
    }

    /**
     * Deterministic first brain dump handler used during onboarding so users get an instant
     * organized receipt with working Undo even while the on-device AI bundle is still downloading.
     */
    fun executeFirstBrainDump(
        rawInput: String,
        repository: VaultRepository,
        isPreviewMode: Boolean = false
    ): BrainDumpReceipt? {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return null

        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val todayShort = SimpleDateFormat("EEE", Locale.US).format(Date())

        // Case 1: Remember / Note saved for safekeeping
        val memoryRegex = Regex(
            """^(?:remember\s*(?::|that)\s*|note\s*:\s*)(.+)$""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        memoryRegex.find(trimmed)?.let { m ->
            val cleanBody = capitalizeSentence(m.groupValues[1])
            if (cleanBody.isBlank()) return null
            val noteTitle = cleanBody.split(Regex("""\s+""")).take(5).joinToString(" ")
                .ifBlank { "Saved Note" }
            val snapId = if (isPreviewMode) {
                "preview_undo"
            } else {
                val targetFile = repository.resolveCaptureTargetFile("03_Life_Admin", noteTitle)?.second
                    ?: File(MarkConfig.INBOX_DIR, "Quick_Memory_${System.currentTimeMillis()}.md")
                val id = VaultUndoManager.capture(listOf(targetFile))
                repository.saveCaptureToFile(targetFile, cleanBody, noteTitle)
                repository.recordFileMutation(targetFile.name)
                ActivityLogStore.recordActivity(
                    station = "MAIN",
                    action = "first_brain_dump_note",
                    summary = "Saved '$noteTitle'",
                    affectedFiles = listOf(targetFile.name),
                    undoSnapshotId = id
                )
                id
            }
            return BrainDumpReceipt(
                summary = "Saved for safekeeping",
                items = listOf(SortedDumpItem(categoryLabel = "Saved Note", detailText = cleanBody)),
                undoSnapshotId = snapId,
                isPreview = isPreviewMode
            )
        }

        // Case 2: Planning thought (e.g., "Plan a calm Saturday morning")
        val planRegex = Regex(
            """^plan\s+(?:a\s+|an\s+|my\s+|the\s+)?(.+)$""",
            RegexOption.IGNORE_CASE
        )
        planRegex.find(trimmed)?.let { m ->
            val cleanDetail = capitalizeSentence(m.groupValues[1])
            if (cleanDetail.isBlank()) return null
            val lower = trimmed.lowercase(Locale.US)
            val matchedDay = DAY_NAME_MAP.firstOrNull { (full, _) -> lower.contains(full) }
            val targetShort = when {
                matchedDay != null -> matchedDay.second.first
                lower.contains("tomorrow") -> SimpleDateFormat("EEE", Locale.US)
                    .format(Date(System.currentTimeMillis() + 86_400_000L))
                else -> todayShort
            }
            val dayLabel = when {
                matchedDay != null -> matchedDay.second.second
                lower.contains("tomorrow") -> "Tomorrow"
                else -> "Today"
            }
            val snapId = if (isPreviewMode) {
                "preview_undo"
            } else {
                val id = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_TASKS_JSON))
                val newTask = TaskItem(
                    title = cleanDetail,
                    priority = "medium",
                    weight = "light",
                    assignedDay = targetShort,
                    day = targetShort,
                    created = todayIso
                )
                repository.saveTasks(repository.activeTasks.value + newTask)
                repository.recordFileMutation("active_tasks.json")
                ActivityLogStore.recordActivity(
                    station = "MAIN",
                    action = "first_brain_dump_plan",
                    summary = "Added '$cleanDetail' to $dayLabel",
                    affectedFiles = listOf("active_tasks.json"),
                    undoSnapshotId = id
                )
                id
            }
            return BrainDumpReceipt(
                summary = "Added to $dayLabel",
                items = listOf(SortedDumpItem(categoryLabel = dayLabel, detailText = cleanDetail)),
                undoSnapshotId = snapId,
                isPreview = isPreviewMode
            )
        }

        // Case 3: Compound or single Reminder / Task / Grocery
        val rawClauses = trimmed
            .split(Regex("""\s+and\s+|[,;\n]+""", RegexOption.IGNORE_CASE))
            .map { it.trim().trimEnd('.', '!') }
            .filter { it.isNotBlank() }

        val groceryVerbRegex = Regex(
            """^(?:grab|buy|pick\s+up|get)\s+(.+)$""",
            RegexOption.IGNORE_CASE
        )
        val addToGroceriesRegex = Regex(
            """^(?:please\s+)?add\s+(.+?)\s+to\s+(?:my\s+|the\s+)?grocer(?:y|ies)(?:\s+list)?$""",
            RegexOption.IGNORE_CASE
        )
        val remindPrefixRegex = Regex(
            """^(?:please\s+)?remind\s+me\s+to\s+(.+)$""",
            RegexOption.IGNORE_CASE
        )

        val tasksToAdd = mutableListOf<String>()
        val groceriesToAdd = mutableListOf<String>()
        val sortedItems = mutableListOf<SortedDumpItem>()

        for (clause in rawClauses) {
            val addGroceryMatch = addToGroceriesRegex.find(clause)
            val groceryVerbMatch = groceryVerbRegex.find(clause)
            val remindMatch = remindPrefixRegex.find(clause)
            when {
                addGroceryMatch != null -> {
                    val item = capitalizeSentence(addGroceryMatch.groupValues[1])
                    if (item.isNotBlank()) {
                        groceriesToAdd.add(item)
                        sortedItems.add(SortedDumpItem(categoryLabel = "Groceries", detailText = item))
                    }
                }
                groceryVerbMatch != null -> {
                    val item = capitalizeSentence(
                        groceryVerbMatch.groupValues[1]
                            .replace(Regex("""\s+at\s+the\s+store$""", RegexOption.IGNORE_CASE), "")
                            .replace(Regex("""\s+from\s+grocer(?:y|ies)$""", RegexOption.IGNORE_CASE), "")
                    )
                    if (item.isNotBlank()) {
                        groceriesToAdd.add(item)
                        sortedItems.add(SortedDumpItem(categoryLabel = "Groceries", detailText = item))
                    }
                }
                remindMatch != null -> {
                    val reminder = capitalizeSentence(remindMatch.groupValues[1])
                    if (reminder.isNotBlank()) {
                        tasksToAdd.add(reminder)
                        sortedItems.add(SortedDumpItem(categoryLabel = "Reminder", detailText = reminder))
                    }
                }
                else -> {
                    val task = capitalizeSentence(clause)
                    if (task.isNotBlank()) {
                        tasksToAdd.add(task)
                        sortedItems.add(SortedDumpItem(categoryLabel = "Task", detailText = task))
                    }
                }
            }
        }

        if (sortedItems.isEmpty()) return null

        val snapId = if (isPreviewMode) {
            "preview_undo"
        } else {
            val snapFiles = listOfNotNull(
                if (tasksToAdd.isNotEmpty()) MarkConfig.ACTIVE_TASKS_JSON else null,
                if (groceriesToAdd.isNotEmpty()) MarkConfig.GROCERY_FILE else null
            )
            val id = VaultUndoManager.capture(snapFiles)
            val affected = mutableListOf<String>()
            if (tasksToAdd.isNotEmpty()) {
                val added = tasksToAdd.map { title ->
                    TaskItem(
                        title = title,
                        priority = "medium",
                        weight = "light",
                        assignedDay = todayShort,
                        day = todayShort,
                        created = todayIso
                    )
                }
                repository.saveTasks(repository.activeTasks.value + added)
                repository.recordFileMutation("active_tasks.json")
                affected.add("active_tasks.json")
            }
            if (groceriesToAdd.isNotEmpty()) {
                groceriesToAdd.forEach { item ->
                    repository.addGroceryItemDirectly(item, "")
                }
                repository.recordFileMutation("Grocery_List.md")
                affected.add("Grocery_List.md")
            }
            ActivityLogStore.recordActivity(
                station = "MAIN",
                action = "first_brain_dump",
                summary = "Sorted ${sortedItems.size} item(s)",
                affectedFiles = affected,
                undoSnapshotId = id
            )
            id
        }

        val summary = when {
            tasksToAdd.isNotEmpty() && groceriesToAdd.isNotEmpty() -> "Sorted into 2 places"
            groceriesToAdd.isNotEmpty() -> "Added to your grocery list"
            sortedItems.size > 1 -> "Sorted ${sortedItems.size} items into your day"
            else -> "Added to your day"
        }

        return BrainDumpReceipt(
            summary = summary,
            items = sortedItems,
            undoSnapshotId = snapId,
            isPreview = isPreviewMode
        )
    }

    private val destructiveIntentRegex = Regex(
        """\b(delete|remove|clear|wipe|purge|erase|drop|trash|cancel\s+all)\b""",
        RegexOption.IGNORE_CASE
    )
    private val multiSentenceRegex = Regex("""[.!?]\s+[A-Za-z]""")
    private val secondActionClauseRegex = Regex(
        """(?:\s+and\s+|,\s*)(?:please\s+)?(?:add|remind|save|note|remember|log|complete|finish|check\s+off|done|set|schedule|move|book|grab|buy|pick\s+up|get|delete|remove|suggest|plan|check|mark)\b""",
        RegexOption.IGNORE_CASE
    )
    private val conversationalOrReasoningMarkers = listOf(
        " also ", " then ", " because ", " if ", " why ", " recommend ", " suggest ",
        " compare ", " explain ", " should i", " help me", " what do you think",
        " how do i", " how should", " brainstorm", " analyze", " summarize", " plan my"
    )
    private val trailingDayRegex = Regex(
        """^(.+?)(?:\s+(?:for|on))?\s+(today|tomorrow|mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?)$""",
        RegexOption.IGNORE_CASE
    )

    /**
     * Strict Tier 0 -> Tier 1 (Gemma 4 E4B) promotion boundary:
     * Returns true for ambiguous, multi-intent, conversational/reasoning, or destructive requests
     * so they fall through cleanly to Tier 1 without force-matching.
     */
    fun shouldPromoteToTier1(rawPrompt: String): Boolean {
        val trimmed = rawPrompt.trim()
        if (trimmed.isBlank() || trimmed.length > 110) return true
        if (trimmed.contains('\n') || trimmed.contains(';')) return true
        if (multiSentenceRegex.containsMatchIn(trimmed)) return true
        if (destructiveIntentRegex.containsMatchIn(trimmed)) return true
        val lower = " ${trimmed.lowercase(Locale.US)} "
        if (conversationalOrReasoningMarkers.any { lower.contains(it) }) return true
        if (secondActionClauseRegex.containsMatchIn(trimmed)) return true
        return false
    }

    /**
     * Attempts to handle high-confidence single-intent commands deterministically (<50ms, 0 LLM tokens).
     * Returns null for anything ambiguous, multi-intent, destructive, or conversational so Gemma 4 handles it.
     */
    fun tryExecute(
        userPrompt: String,
        station: MarkStation,
        repository: VaultRepository,
        pointerIndex: SituationCompiler.PointerIndex,
        context: Context? = null
    ): FastPathResult? {
        val trimmed = userPrompt.trim()
        if (shouldPromoteToTier1(trimmed)) return null

        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val todayShort = SimpleDateFormat("EEE", Locale.US).format(Date())

        // 1. Check today's / tomorrow's schedule (read-only DailyBrief card)
        val scheduleQueryRegex = Regex(
            """^(?:what(?:'s|\s+is)\s+(?:my\s+|on\s+my\s+)?(?:shift|schedule)|do\s+i\s+work|am\s+i\s+working|when\s+do\s+i\s+work|what\s+do\s+i\s+have|check\s+(?:my\s+)?(?:today's|tomorrow's)\s+schedule)(?:\s+(today|tomorrow))?[?!.]?$""",
            RegexOption.IGNORE_CASE
        )
        scheduleQueryRegex.find(trimmed)?.let { m ->
            val explicitWhich = m.groupValues[1].lowercase(Locale.US)
            val which = when {
                explicitWhich == "tomorrow" -> "tomorrow"
                trimmed.contains("tomorrow", ignoreCase = true) -> "tomorrow"
                else -> "today"
            }
            val date = if (which == "tomorrow") LocalDate.now().plusDays(1) else LocalDate.now()
            val briefCard = SituationCompiler.buildDailyBriefCard(repository, date)
            val label = if (which == "tomorrow") "Tomorrow (${briefCard.dateLabel})" else "Today (${briefCard.dateLabel})"
            val ovNote = if (briefCard.isOverride) " *(override)*" else ""
            return FastPathResult(
                replyText = "$label: **${briefCard.shiftText}**$ovNote.",
                traceLabel = "Loaded schedule",
                injectedCards = listOf(briefCard)
            )
        }

        // 2. Verbatim recipe step lookup ("step 3 of miso sweet potatoes" / "what's step 2 on R1")
        val stepRegex = Regex(
            """^(?:what(?:'s|\s+is)\s+|show\s+(?:me\s+)?)?step\s+(\d+)\s+(?:of|on|for)\s+(?:the\s+)?(.+?)[?!.]?$""",
            RegexOption.IGNORE_CASE
        )
        stepRegex.find(trimmed)?.let { m ->
            val stepNum = m.groupValues[1].toIntOrNull() ?: return null
            val rawQuery = pointerIndex.resolveRecipeQuery(m.groupValues[2].trim())
            val engine = SousChefEngine(MarkConfig.VAULT_ROOT)
            val payload = engine.extractRecipeStepVerbatim(rawQuery, stepNum) ?: return null
            val card = InjectedCard.RecipeStep(
                recipeTitle = payload.recipeTitle,
                stepNumber = payload.stepNumber,
                totalSteps = payload.totalSteps,
                verbatimText = payload.verbatimText,
                detectedTimerMinutes = payload.detectedTimerMinutes
            )
            return FastPathResult(
                replyText = "Here is **Step ${payload.stepNumber} of ${payload.totalSteps}** for **${payload.recipeTitle}** verbatim from your recipe card:",
                traceLabel = "Loaded recipe step",
                injectedCards = listOf(card)
            )
        }

        // 3. Add grocery items ("add <item> to groceries")
        val addGroceryRegex = Regex(
            """^(?:please\s+)?add\s+(.+?)\s+to\s+(?:my\s+|the\s+)?grocer(?:y|ies)(?:\s+list)?[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        addGroceryRegex.find(trimmed)?.let { m ->
            val rawItems = m.groupValues[1].trim()
            if (rawItems.isNotBlank() && !rawItems.contains("from ", true)) {
                val items = rawItems.split(Regex("""\s*,\s*|\s+and\s+"""))
                    .map { it.trim() }
                    .filter { it.isNotBlank() }
                if (items.isNotEmpty() && items.size <= 4) {
                    val snapId = VaultUndoManager.capture(listOf(MarkConfig.GROCERY_FILE))
                    items.forEach { repository.addGroceryItemDirectly(it, "") }
                    ActivityLogStore.recordActivity(
                        station = station.stationId,
                        action = "tier0_add_grocery",
                        summary = "Added ${items.joinToString(", ")} to Grocery List",
                        affectedFiles = listOf("Grocery_List.md"),
                        undoSnapshotId = snapId
                    )
                    val label = items.joinToString(", ")
                    val card = InjectedCard.ActionReceipt(
                        summary = "Added to groceries: $label",
                        diffLines = items.map { "+ $it" },
                        undoSnapshotId = snapId
                    )
                    return FastPathResult(
                        replyText = "Added **$label** to your grocery list.",
                        traceLabel = "Added to groceries",
                        mutatedFiles = listOf("Grocery_List.md"),
                        injectedCards = listOf(card)
                    )
                }
            }
        }

        // 4. Add task ("add task Pay electricity tomorrow" / "new task: Call plumber" / "todo: ...")
        val addTaskRegex = Regex(
            """^(?:please\s+)?(?:add\s+(?:a\s+)?task(?:\s+to)?|new\s+task\s*:?|todo\s*:)\s+(.+?)[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        addTaskRegex.find(trimmed)?.let { m ->
            val rawBody = m.groupValues[1].trim()
            val dayMatch = trailingDayRegex.find(rawBody)
            val rawTitle = (dayMatch?.groupValues?.get(1) ?: rawBody).trim().trim(':', '-', ' ')
            if (rawTitle.isBlank()) return null
            val dayToken = dayMatch?.groupValues?.get(2)?.trim().orEmpty()
            val (dayShort, dateIso) = if (dayToken.isNotBlank()) {
                ToolDateHelper.resolveTargetDateAndDay(dayToken)
            } else {
                todayShort to todayIso
            }
            val cleanTitle = capitalizeSentence(rawTitle)
            val snapId = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_TASKS_JSON))
            val newTask = TaskItem(
                title = cleanTitle,
                priority = "medium",
                weight = "auto",
                assignedDay = dayShort,
                day = dayShort,
                scheduledDate = dateIso,
                created = todayIso,
                slotStatus = "CONFIRMED"
            )
            repository.saveTasks(repository.activeTasks.value + newTask)
            repository.recordFileMutation("active_tasks.json")
            ActivityLogStore.recordActivity(
                station = station.stationId,
                action = "tier0_add_task",
                summary = "Added task: $cleanTitle ($dayShort)",
                affectedFiles = listOf("active_tasks.json"),
                undoSnapshotId = snapId
            )
            val card = InjectedCard.ActionReceipt(
                summary = "Added task: $cleanTitle",
                diffLines = listOf("+ $cleanTitle ($dayShort • $dateIso)"),
                undoSnapshotId = snapId
            )
            return FastPathResult(
                replyText = "Added task **$cleanTitle** for $dayShort.",
                traceLabel = "Added task",
                mutatedFiles = listOf("active_tasks.json"),
                injectedCards = listOf(card)
            )
        }

        // 5. Check off grocery or complete task (strictly unambiguous)
        val groceryBoughtRegex = Regex(
            """^(?:mark\s+bought|i\s+bought)\s+(.+?)[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        groceryBoughtRegex.find(trimmed)?.let { m ->
            val query = m.groupValues[1].trim()
            val matches = repository.groceries.value.filter {
                !it.checked && it.text.contains(query, ignoreCase = true)
            }
            if (matches.size == 1) {
                val hit = matches.first()
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.GROCERY_FILE, MarkConfig.INVENTORY_FILE))
                repository.toggleGroceryItemWithInventorySync(hit)
                ActivityLogStore.recordActivity(
                    station = station.stationId,
                    action = "tier0_check_off_grocery",
                    summary = "Checked off ${hit.text} and moved to Inventory",
                    affectedFiles = listOf("Grocery_List.md", "Household_Inventory.md"),
                    undoSnapshotId = snapId
                )
                val card = InjectedCard.ActionReceipt(
                    summary = "Checked off: ${hit.text}",
                    diffLines = listOf("✓ ${hit.text} → Household_Inventory.md"),
                    undoSnapshotId = snapId
                )
                return FastPathResult(
                    replyText = "Checked off **${hit.text}** and moved it into your inventory.",
                    traceLabel = "Updated grocery list",
                    mutatedFiles = listOf("Grocery_List.md", "Household_Inventory.md"),
                    injectedCards = listOf(card)
                )
            }
            return null
        }

        val checkOffGenericRegex = Regex(
            """^(?:please\s+)?check\s+off\s+(.+?)[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        checkOffGenericRegex.find(trimmed)?.let { m ->
            val rawQuery = m.groupValues[1].trim()
            val resolvedTaskQuery = pointerIndex.resolveTaskQuery(rawQuery)
            val groceryHits = repository.groceries.value.filter {
                !it.checked && it.text.contains(rawQuery, ignoreCase = true)
            }
            val taskHits = repository.activeTasks.value.filter {
                !it.completed && it.title.contains(resolvedTaskQuery, ignoreCase = true)
            }
            // Ambiguous across groceries and tasks or multiple items -> promote to Tier 1
            if (groceryHits.isNotEmpty() && taskHits.isNotEmpty()) return null
            if (groceryHits.size == 1) {
                val hit = groceryHits.first()
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.GROCERY_FILE, MarkConfig.INVENTORY_FILE))
                repository.toggleGroceryItemWithInventorySync(hit)
                ActivityLogStore.recordActivity(
                    station = station.stationId,
                    action = "tier0_check_off_grocery",
                    summary = "Checked off ${hit.text} and moved to Inventory",
                    affectedFiles = listOf("Grocery_List.md", "Household_Inventory.md"),
                    undoSnapshotId = snapId
                )
                val card = InjectedCard.ActionReceipt(
                    summary = "Checked off: ${hit.text}",
                    diffLines = listOf("✓ ${hit.text} → Household_Inventory.md"),
                    undoSnapshotId = snapId
                )
                return FastPathResult(
                    replyText = "Checked off **${hit.text}** and moved it into your inventory.",
                    traceLabel = "Updated grocery list",
                    mutatedFiles = listOf("Grocery_List.md", "Household_Inventory.md"),
                    injectedCards = listOf(card)
                )
            }
            if (taskHits.size == 1) {
                val match = taskHits.first()
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_TASKS_JSON))
                repository.completeTask(match)
                repository.recordFileMutation("active_tasks.json")
                ActivityLogStore.recordActivity(
                    station = station.stationId,
                    action = "tier0_complete_task",
                    summary = "Completed task: ${match.title}",
                    affectedFiles = listOf("active_tasks.json"),
                    undoSnapshotId = snapId
                )
                val card = InjectedCard.ActionReceipt(
                    summary = "Completed task: ${match.title}",
                    diffLines = listOf("✓ ${match.title}"),
                    undoSnapshotId = snapId
                )
                return FastPathResult(
                    replyText = "Marked **${match.title}** complete.",
                    traceLabel = "Completed task",
                    mutatedFiles = listOf("active_tasks.json"),
                    injectedCards = listOf(card)
                )
            }
            return null
        }

        val completeTaskRegex = Regex(
            """^(?:please\s+)?(?:complete|finish|mark\s+(?:done|complete))\s+(?:the\s+)?(?:task\s+)?(.+?)(?:\s+as\s+(?:done|complete))?[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        completeTaskRegex.find(trimmed)?.let { m ->
            val rawQuery = m.groupValues[1].trim()
            val resolvedTaskQuery = pointerIndex.resolveTaskQuery(rawQuery)
            val taskHits = repository.activeTasks.value.filter {
                !it.completed && it.title.contains(resolvedTaskQuery, ignoreCase = true)
            }
            if (taskHits.size != 1) return null
            val match = taskHits.first()
            val snapId = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_TASKS_JSON))
            repository.completeTask(match)
            repository.recordFileMutation("active_tasks.json")
            ActivityLogStore.recordActivity(
                station = station.stationId,
                action = "tier0_complete_task",
                summary = "Completed task: ${match.title}",
                affectedFiles = listOf("active_tasks.json"),
                undoSnapshotId = snapId
            )
            val card = InjectedCard.ActionReceipt(
                summary = "Completed task: ${match.title}",
                diffLines = listOf("✓ ${match.title}"),
                undoSnapshotId = snapId
            )
            return FastPathResult(
                replyText = "Marked **${match.title}** complete.",
                traceLabel = "Completed task",
                mutatedFiles = listOf("active_tasks.json"),
                injectedCards = listOf(card)
            )
        }

        // 6. Add reminder with explicit time cue
        val timeCueGroup =
            """(in\s+\d+(?:\.\d+)?\s*(?:min(?:ute)?s?|hr(?:s)?|hour(?:s)?)|(?:today|tomorrow|tonight)(?:\s+at\s+\d{1,2}(?::\d{2})?\s*(?:am|pm))?|at\s+\d{1,2}(?::\d{2})?\s*(?:am|pm))"""
        val reminderAfterRegex = Regex(
            """^(?:please\s+)?(?:remind\s+me\s+(?:to\s+)?|(?:add|set)\s+(?:a\s+)?reminder\s+(?:to\s+|for\s+)?)(.+?)\s+$timeCueGroup[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        val reminderBeforeRegex = Regex(
            """^(?:please\s+)?remind\s+me\s+$timeCueGroup\s+to\s+(.+?)[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        val reminderMatch: Pair<String, String>? =
            reminderAfterRegex.find(trimmed)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: reminderBeforeRegex.find(trimmed)?.let { it.groupValues[2] to it.groupValues[1] }
        if (reminderMatch != null) {
            val cleanTitle = capitalizeSentence(reminderMatch.first)
            val whenHint = reminderMatch.second.trim()
            if (cleanTitle.isBlank() || MarkReminderScheduler.hasUnparsedColonClockTime(whenHint)) {
                return null
            }
            val resolved = MarkReminderScheduler.resolveReminderTime(
                whenHint = whenHint,
                title = cleanTitle,
                now = LocalDateTime.now(),
                shiftForDate = { d -> SituationCompiler.resolveShiftForDate(repository, d).first }
            )
            val snapId = VaultUndoManager.capture(listOf(MarkConfig.CRON_JOBS_JSON))
            val created = MarkCronScheduler.addOrUpdateJob(
                context = context,
                title = cleanTitle,
                station = "MAIN",
                scheduleType = "ONCE",
                timeHhmm = resolved.timeHhmm,
                dayOfWeek = resolved.dateIso,
                actionMode = "REMINDER_TEXT",
                conditionGate = "ALWAYS",
                payload = cleanTitle,
                createdBy = "mark",
                workSchedule = repository.workSchedule.value,
                scheduleOverrides = repository.scheduleOverrides.value
            ) ?: return null
            repository.recordFileMutation("cron_jobs.json")
            ActivityLogStore.recordActivity(
                station = station.stationId,
                action = "tier0_add_reminder",
                summary = "Added reminder: ${created.title}",
                affectedFiles = listOf("cron_jobs.json"),
                undoSnapshotId = snapId
            )
            val card = InjectedCard.ActionReceipt(
                summary = "Added reminder: ${created.title}",
                diffLines = listOf("+ ${created.title}", "Fires ${resolved.dateIso} @ ${resolved.displayTime12h}"),
                undoSnapshotId = snapId
            )
            return FastPathResult(
                replyText = "Reminder set: **${created.title}** for ${resolved.dateIso} at **${resolved.displayTime12h}**.",
                traceLabel = "Added reminder",
                mutatedFiles = listOf("cron_jobs.json"),
                injectedCards = listOf(card)
            )
        }

        // 7. Save memory ("remember that ..." / "save memory: ...")
        val saveMemoryRegex = Regex(
            """^(?:please\s+)?(?:remember\s+that|save\s+(?:to\s+)?memory\s*:?|don't\s+forget\s+that|remember\s*:)\s+(.+?)[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        saveMemoryRegex.find(trimmed)?.let { m ->
            val cleanFact = capitalizeSentence(m.groupValues[1])
            if (cleanFact.isBlank()) return null
            val snapId = VaultUndoManager.capture(listOf(MarkConfig.ACTIVE_MEMORY_JSON))
            val saved = repository.addActiveMemory(
                fact = cleanFact,
                station = station.stationId,
                ttlDays = 30,
                source = "tier0"
            ) ?: return null
            ActivityLogStore.recordActivity(
                station = station.stationId,
                action = "tier0_save_memory",
                summary = "Saved memory: ${saved.fact.take(60)}",
                affectedFiles = listOf("active_memory.json"),
                undoSnapshotId = snapId
            )
            val card = InjectedCard.ActionReceipt(
                summary = "Saved memory: ${saved.fact.take(48)}",
                diffLines = listOf("+ ${saved.fact}"),
                undoSnapshotId = snapId
            )
            return FastPathResult(
                replyText = "Got it — remembered **${saved.fact}**.",
                traceLabel = "Saved memory",
                mutatedFiles = listOf("active_memory.json"),
                injectedCards = listOf(card)
            )
        }

        // 8. Save note / quick capture
        val saveNoteRegex = Regex(
            """^(?:please\s+)?(?:save\s+(?:a\s+)?note|take\s+(?:a\s+)?note|note\s+to\s+self|quick\s+note|capture\s+note)\s*[:\-]?\s+(.+?)[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        saveNoteRegex.find(trimmed)?.let { m ->
            val rawPayload = m.groupValues[1].trim()
            if (rawPayload.isBlank()) return null
            val (noteTitle, cleanBody) = if (rawPayload.contains(':')) {
                val left = rawPayload.substringBefore(':').trim()
                val right = rawPayload.substringAfter(':').trim()
                if (left.isNotBlank() && right.isNotBlank()) {
                    capitalizeSentence(left) to capitalizeSentence(right)
                } else {
                    val body = capitalizeSentence(rawPayload)
                    body.split(Regex("""\s+""")).take(5).joinToString(" ").ifBlank { "Saved Note" } to body
                }
            } else {
                val body = capitalizeSentence(rawPayload)
                body.split(Regex("""\s+""")).take(5).joinToString(" ").ifBlank { "Saved Note" } to body
            }
            val routedFolder = LibrarianRouter.scoreByKeywords("$noteTitle $cleanBody")
                .maxByOrNull { it.value }
                ?.takeIf { it.value > 0f }
                ?.key
                ?: "03_Life_Admin"
            val resolvedPair = repository.resolveCaptureTargetFile(routedFolder, noteTitle)
                ?: return null
            val (resolvedFolder, targetFile) = resolvedPair
            val snapId = VaultUndoManager.capture(listOf(targetFile))
            val savedOk = repository.saveCaptureToFile(targetFile, cleanBody, noteTitle)
            if (!savedOk) return null
            val relPath = "$resolvedFolder/${targetFile.name}"
            repository.recordFileMutation(relPath)
            ActivityLogStore.recordActivity(
                station = station.stationId,
                action = "tier0_save_note",
                summary = "Saved note: $noteTitle",
                affectedFiles = listOf(relPath),
                undoSnapshotId = snapId
            )
            val card = InjectedCard.ActionReceipt(
                summary = "Saved note: $noteTitle",
                diffLines = listOf("+ $relPath"),
                undoSnapshotId = snapId
            )
            return FastPathResult(
                replyText = "Saved note **$noteTitle** to `$resolvedFolder`.",
                traceLabel = "Saved note",
                mutatedFiles = listOf(relPath),
                injectedCards = listOf(card)
            )
        }

        // 9. Log habit (explicit habit phrasing OR exact match to an existing habit)
        val habitExplicitRegex = Regex(
            """^(?:please\s+)?(?:log\s+habit|mark\s+habit|completed?\s+habit|did\s+my\s+habit)\s+(.+?)(?:\s+(?:for\s+)?(today|yesterday|mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?))?[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        val habitSuffixRegex = Regex(
            """^(?:please\s+)?log\s+(.+?)\s+habit(?:\s+(?:for\s+)?(today|yesterday|mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?))?[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        val habitShortRegex = Regex(
            """^(?:please\s+)?log\s+([a-zA-Z][a-zA-Z0-9 -]{1,28}?)(?:\s+(?:for\s+)?(today|yesterday|mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?))?[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        val habitMatch: Triple<String, String, Boolean>? =
            habitExplicitRegex.find(trimmed)?.let { Triple(it.groupValues[1], it.groupValues[2], true) }
                ?: habitSuffixRegex.find(trimmed)?.let { Triple(it.groupValues[1], it.groupValues[2], true) }
                ?: habitShortRegex.find(trimmed)?.let { Triple(it.groupValues[1], it.groupValues[2], false) }
        if (habitMatch != null) {
            val rawHabitName = habitMatch.first.trim()
            val dayToken = habitMatch.second.trim()
            val isExplicitHabit = habitMatch.third
            val normalizedTarget = normalizeHabitName(rawHabitName)
            val existingHabit = repository.habits.value.firstOrNull {
                it.normalizedDisplayName().equals(normalizedTarget, ignoreCase = true)
            }
            if (isExplicitHabit || existingHabit != null) {
                val (dayShort, _) = if (dayToken.equals("yesterday", ignoreCase = true)) {
                    val y = LocalDate.now().minusDays(1)
                    y.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US) to y.toString()
                } else if (dayToken.isNotBlank()) {
                    ToolDateHelper.resolveTargetDateAndDay(dayToken)
                } else {
                    todayShort to todayIso
                }
                val displayName = existingHabit?.normalizedDisplayName() ?: normalizedTarget
                if (existingHabit != null && existingHabit.daysLogged.any { it.equals(dayShort, ignoreCase = true) }) {
                    return FastPathResult(
                        replyText = "**$displayName** is already logged for $dayShort.",
                        traceLabel = "Habit already logged"
                    )
                }
                val snapId = VaultUndoManager.capture(listOf(MarkConfig.HABITS_JSON))
                repository.toggleHabitDay(displayName, dayShort)
                repository.recordFileMutation("Habits.json")
                ActivityLogStore.recordActivity(
                    station = station.stationId,
                    action = "tier0_log_habit",
                    summary = "Logged habit: $displayName ($dayShort)",
                    affectedFiles = listOf("Habits.json"),
                    undoSnapshotId = snapId
                )
                val card = InjectedCard.ActionReceipt(
                    summary = "Logged habit: $displayName ($dayShort)",
                    diffLines = listOf("✓ $displayName ($dayShort)"),
                    undoSnapshotId = snapId
                )
                return FastPathResult(
                    replyText = "Logged **$displayName** for $dayShort.",
                    traceLabel = "Logged habit",
                    mutatedFiles = listOf("Habits.json"),
                    injectedCards = listOf(card)
                )
            }
        }

        // 10. Set schedule / shift override
        val dayTokenPattern = """(today|tomorrow|mon(?:day)?|tue(?:sday)?|wed(?:nesday)?|thu(?:rsday)?|fri(?:day)?|sat(?:urday)?|sun(?:day)?|\d{4}-\d{2}-\d{2})"""
        val shiftValuePattern = """(off|\d{1,2}(?::\d{2})?\s*(?:a\.?m\.?|p\.?m\.?)\s*[-–to]+\s*\d{1,2}(?::\d{2})?\s*(?:a\.?m\.?|p\.?m\.?))"""
        val setOverrideRegex = Regex(
            """^(?:set\s+(?:my\s+)?(?:schedule|shift)(?:\s+override)?\s+(?:for\s+)?|override\s+(?:my\s+)?(?:schedule|shift)\s+(?:for\s+)?)$dayTokenPattern\s+(?:to\s+)?$shiftValuePattern[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        val dayOffRegex = Regex(
            """^(?:i(?:'m|\s+am)\s+off|i\s+have\s+off|off\s+work)\s+$dayTokenPattern[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        val dayWorkRegex = Regex(
            """^$dayTokenPattern\s+i\s+work\s+$shiftValuePattern[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        val workDayRegex = Regex(
            """^i\s+work\s+$shiftValuePattern\s+$dayTokenPattern[.!]?$""",
            RegexOption.IGNORE_CASE
        )
        val overridePair: Pair<String, String>? =
            setOverrideRegex.find(trimmed)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: dayOffRegex.find(trimmed)?.let { it.groupValues[1] to "Off" }
                ?: dayWorkRegex.find(trimmed)?.let { it.groupValues[1] to it.groupValues[2] }
                ?: workDayRegex.find(trimmed)?.let { it.groupValues[2] to it.groupValues[1] }
        if (overridePair != null) {
            val (normShift, _) = ToolArgumentValidator.normalizeShiftString(overridePair.second)
            if (normShift == null) return null
            val (dayShort, dateIso) = ToolDateHelper.resolveTargetDateAndDay(overridePair.first)
            val snapId = VaultUndoManager.capture(listOf(MarkConfig.SCHEDULE_FILE))
            repository.setScheduleOverride(dateIso, normShift)
            ActivityLogStore.recordActivity(
                station = station.stationId,
                action = "tier0_set_schedule",
                summary = "Set schedule: $dayShort ($dateIso) → $normShift",
                affectedFiles = listOf("Work_Schedule.md"),
                undoSnapshotId = snapId
            )
            val card = InjectedCard.ActionReceipt(
                summary = "Set schedule: $dayShort → $normShift",
                diffLines = listOf("• $dayShort ($dateIso) → $normShift"),
                undoSnapshotId = snapId
            )
            return FastPathResult(
                replyText = "Updated schedule for **$dayShort ($dateIso)** to **$normShift**.",
                traceLabel = "Updated schedule",
                mutatedFiles = listOf("Work_Schedule.md"),
                injectedCards = listOf(card)
            )
        }

        return null
    }
}
