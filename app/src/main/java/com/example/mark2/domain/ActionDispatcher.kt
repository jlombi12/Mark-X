package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.*

/**
 * Universal CRUD dispatcher, 17-day temporal horizon compiler (-3d to +14d),
 * and anti-hallucination ground-truth engine for Mark.
 */
object ActionDispatcher {

    fun sanitizeClumpedItems(repository: VaultRepository) {
        val currentTasks = repository.activeTasks.value
        val expandedTasks = mutableListOf<TaskItem>()
        var tasksChanged = false

        for (task in currentTasks) {
            val lines = task.title.lines()
                .map { it.trim().removePrefix("-").removePrefix("•").removePrefix("*").trim() }
                .filter { it.isNotBlank() }

            if (lines.size > 1) {
                tasksChanged = true
                for (line in lines) {
                    expandedTasks.add(task.copy(title = line, created = task.created))
                }
            } else {
                expandedTasks.add(task)
            }
        }
        if (tasksChanged) {
            repository.saveTasks(expandedTasks)
        }
    }

    /**
     * Resolves natural day tokens ("Fri", "Next Wed", "Today", "Tomorrow", "11/25", or "2026-11-25")
     * into (assignedDayShort, scheduledDateIso) across the 14-day forward window.
     */
    private fun resolveTargetDateAndDay(rawDaySpec: String): Pair<String, String> {
        val clean = rawDaySpec.trim().replace("\"", "")
        val isoFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val shortFmt = SimpleDateFormat("EEE", Locale.US)
        val baseCal = Calendar.getInstance()

        if (clean.matches(Regex("\\d{4}-\\d{2}-\\d{2}"))) {
            val parsed = runCatching { isoFmt.parse(clean) }.getOrNull()
            if (parsed != null) {
                return shortFmt.format(parsed) to clean
            }
        }

        val slashMatch = Regex("""^(\d{1,2})/(\d{1,2})(?:/(\d{2,4}))?$""").find(clean)
        if (slashMatch != null) {
            val month = slashMatch.groupValues[1].toIntOrNull()
            val day = slashMatch.groupValues[2].toIntOrNull()
            val yrRaw = slashMatch.groupValues[3]
            if (month != null && day != null) {
                val year = when {
                    yrRaw.length == 4 -> yrRaw.toInt()
                    yrRaw.length == 2 -> 2000 + yrRaw.toInt()
                    else -> baseCal.get(Calendar.YEAR)
                }
                val c = (baseCal.clone() as Calendar).apply { set(year, month - 1, day) }
                return shortFmt.format(c.time) to isoFmt.format(c.time)
            }
        }

        if (clean.equals("Today", ignoreCase = true)) {
            return shortFmt.format(baseCal.time) to isoFmt.format(baseCal.time)
        }
        if (clean.equals("Tomorrow", ignoreCase = true) || clean.equals("Tmrw", ignoreCase = true)) {
            val c = (baseCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
            return shortFmt.format(c.time) to isoFmt.format(c.time)
        }

        val isNextWeek = clean.startsWith("next ", ignoreCase = true)
        val dayToken = clean.removePrefix("next ").removePrefix("Next ").trim().take(3)
        val range = if (isNextWeek) 7..13 else 0..6

        for (offset in range) {
            val c = (baseCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, offset) }
            val candidateShort = shortFmt.format(c.time)
            if (candidateShort.equals(dayToken, ignoreCase = true)) {
                return candidateShort to isoFmt.format(c.time)
            }
        }

        val fallbackShort = dayToken.replaceFirstChar { it.uppercase() }.ifBlank { shortFmt.format(baseCal.time) }
        return fallbackShort to isoFmt.format(baseCal.time)
    }

    /**
     * Strips markdown bullets, backticks, bolding, and stray `COMMAND:` / `ACTION:` / `TOOL:` prefixes
     * so Gemma 4 syntax variations still execute cleanly and never leak into chat bubbles.
     */
    private fun stripCommandWrappers(rawLine: String): String {
        var cur = rawLine.trim()
            .removePrefix("-").removePrefix("*").removePrefix("•").trim()
            .removeSurrounding("`").removeSurrounding("**").trim()
        val wrapperPrefix = Regex("""^(?:COMMAND|ACTION|TOOL)\s*:\s*""", RegexOption.IGNORE_CASE)
        while (wrapperPrefix.containsMatchIn(cur)) {
            cur = cur.replaceFirst(wrapperPrefix, "").trim()
        }
        return cur
    }

    data class ExecutionResult(
        val executedLogs: List<String>,
        val sanitizedModelOutput: String,
        val researchTopicToLaunch: String? = null,
        val webSearchQueryToRun: String? = null
    )

    fun executeActionsFromThought(
        thoughtText: String,
        repository: VaultRepository,
        scope: CoroutineScope,
        appContext: android.content.Context? = null,
        userPrompt: String = "",
        modelOutput: String = ""
    ): ExecutionResult {
        if (thoughtText.isBlank() && modelOutput.isBlank()) {
            return ExecutionResult(emptyList(), modelOutput)
        }
        val executedLog = mutableListOf<String>()
        val todayStr = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val todayDay = SimpleDateFormat("EEE", Locale.US).format(Date())

        var workingTasks = repository.activeTasks.value.toMutableList()
        var tasksMutated = false
        var lastResearchTopic = userPrompt.trim()
        var finalResearchTopic: String? = null
        var finalWebSearchQuery: String? = null

        val allCommandPrefixes = listOf(
            "SCHEDULE_OVERRIDE:", "SCHEDULE_CLEAR_OVERRIDE:", "SCHEDULE_UPDATE:",
            "RESEARCH_START:", "WEB_SEARCH:", "TASK_", "GROCERY_", "INVENTORY_",
            "MEAL_", "CHORE_", "HABIT_", "NOTE_WRITE:", "MASTER_", "MEMORY_",
            "TASTE_LOG:", "ZONE_SAVE:", "ZONE_DELETE:", "CRON_ADD:", "CRON_DELETE:", "TICKET_HANDOFF", "TICKET_UPDATE",
            "ODYSSEUS_QUEUE:", "RECIPE_RETRIEVE:", "SOUS_CHEF_"
        )

        fun normalizeLineIfJson(raw: String): String? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{\"skill\"", ignoreCase = true) && !trimmed.startsWith("{'skill'", ignoreCase = true)) {
                return null
            }
            val skill = Regex(""""skill"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(trimmed)?.groupValues?.get(1)?.uppercase(Locale.US) ?: return ""
            val item = Regex(""""(?:item|title|query|topic|content)"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(trimmed)?.groupValues?.get(1).orEmpty()
            val qty = Regex(""""qty"\s*:\s*"?([^",}]+)"?""", RegexOption.IGNORE_CASE)
                .find(trimmed)?.groupValues?.get(1).orEmpty()
            val unit = Regex(""""unit"\s*:\s*"([^"]+)"""", RegexOption.IGNORE_CASE)
                .find(trimmed)?.groupValues?.get(1).orEmpty()

            if (item.isBlank()) return ""
            return when (skill) {
                "INVENTORY_ADD", "GROCERY_ADD" -> {
                    val qtyPart = if (qty.isNotBlank() && qty != "1") "${qty}x " else ""
                    val unitPart = if (unit.isNotBlank() && unit !in listOf("unit", "whole", "container", "pieces")) "$unit " else ""
                    "$skill: $qtyPart$unitPart$item"
                }
                else -> "$skill: $item"
            }
        }

        val commandsToExecute = mutableListOf<String>()
        for (tLine in thoughtText.lines()) {
            val converted = normalizeLineIfJson(tLine)
            if (converted != null) {
                if (converted.isNotBlank()) commandsToExecute.add(converted)
            } else {
                val stripped = stripCommandWrappers(tLine)
                if (stripped.isNotBlank()) commandsToExecute.add(stripped)
            }
        }

        val sanitizedVisibleLines = mutableListOf<String>()
        for (rawLine in modelOutput.lines()) {
            val trimmed = rawLine.trim()
            val convertedJson = normalizeLineIfJson(trimmed)
            if (convertedJson != null) {
                if (convertedJson.isNotBlank()) commandsToExecute.add(convertedJson)
                continue
            }

            val stripped = stripCommandWrappers(trimmed)
            val upper = stripped.uppercase(Locale.US)
            val rawUpper = trimmed.uppercase(Locale.US)

            val looksLikeLeakedCommand =
                allCommandPrefixes.any { upper.startsWith(it) } ||
                        rawUpper.startsWith("COMMAND:") ||
                        rawUpper.startsWith("TICKET_") ||
                        (rawUpper.contains("TICKET_UPDATE:") && rawUpper.contains("|"))

            if (looksLikeLeakedCommand) {
                commandsToExecute.add(stripped)
            } else {
                sanitizedVisibleLines.add(rawLine)
            }
        }

        val inventoryAdditions = mutableListOf<String>()
        val inventoryRemovals = mutableListOf<String>()
        val groceryAdditions = mutableListOf<String>()
        val groceryRemovals = mutableListOf<String>()

        for (rawLine in commandsToExecute) {
            val line = stripCommandWrappers(rawLine)
            val upper = line.uppercase(Locale.US)

            when {
                upper.startsWith("SCHEDULE_OVERRIDE:") || upper.startsWith("SCHEDULE_UPDATE:") -> {
                    val parts = line.substringAfter(":").split("|", limit = 2).map { it.trim().trim('"') }
                    val daySpec = parts.getOrNull(0).orEmpty()
                    val shiftVal = parts.getOrNull(1).orEmpty().ifBlank { "Off" }
                    if (daySpec.isNotBlank()) {
                        val (dayShort, dateIso) = resolveTargetDateAndDay(daySpec)
                        repository.setScheduleOverride(dateIso, shiftVal)
                        executedLog.add("Set schedule override for $dayShort ($dateIso): $shiftVal [FILE:Work_Schedule.md]")
                    }
                }

                upper.startsWith("SCHEDULE_CLEAR_OVERRIDE:") -> {
                    val daySpec = line.substringAfter(":").trim().trim('"')
                    if (daySpec.isNotBlank()) {
                        val (dayShort, dateIso) = resolveTargetDateAndDay(daySpec)
                        repository.clearScheduleOverride(dateIso)
                        executedLog.add("Cleared schedule override for $dayShort ($dateIso) [FILE:Work_Schedule.md]")
                    }
                }

                upper.startsWith("WEB_SEARCH:") -> {
                    var rawQuery = line.substringAfter(":").trim().removeSurrounding("`").trim().trim('"')
                    if (rawQuery.isBlank() || rawQuery.lowercase(Locale.US) in listOf("that", "it", "this")) {
                        rawQuery = userPrompt.trim()
                    }
                    if (rawQuery.isNotBlank()) {
                        finalWebSearchQuery = rawQuery
                    }
                }

                upper.startsWith("RESEARCH_START:") -> {
                    var rawTopic = line.substringAfter(":").trim().removeSurrounding("`").trim().trim('"')
                    if (rawTopic.isBlank() || rawTopic.lowercase(Locale.US) in listOf("that", "it", "this")) {
                        rawTopic = lastResearchTopic
                    } else {
                        lastResearchTopic = rawTopic
                    }
                    if (rawTopic.isNotBlank()) {
                        finalResearchTopic = rawTopic
                    }
                }

                upper.startsWith("INVENTORY_ADD:") -> {
                    val items = line.substringAfter(":")
                        .split(Regex("""[;,]"""))
                        .map { it.replace("|", " ").replace(Regex("""\s+"""), " ").trim().trim('"') }
                        .filter { it.isNotBlank() }
                    inventoryAdditions.addAll(items)
                }

                upper.startsWith("INVENTORY_REMOVE:") || upper.startsWith("INVENTORY_DELETE:") -> {
                    val items = line.substringAfter(":")
                        .split(Regex("""[;,]"""))
                        .map { it.trim().trim('"') }
                        .filter { it.isNotBlank() }
                    inventoryRemovals.addAll(items)
                }

                upper.startsWith("GROCERY_ADD:") -> {
                    val items = line.substringAfter(":")
                        .split(Regex("""[;,]"""))
                        .map { it.substringBefore("|").trim().trim('"') }
                        .filter { it.isNotBlank() }
                    groceryAdditions.addAll(items)
                }

                upper.startsWith("GROCERY_REMOVE:") || upper.startsWith("GROCERY_DELETE:") -> {
                    val items = line.substringAfter(":")
                        .split(Regex("""[;,]"""))
                        .map { it.trim().trim('"') }
                        .filter { it.isNotBlank() }
                    groceryRemovals.addAll(items)
                }

                upper.startsWith("GROCERY_CHECK_OFF:") -> {
                    val target = line.substringAfter(":").trim().trim('"')
                    if (target.isNotBlank()) {
                        repository.mutateLivingMarkdown(
                            file = MarkConfig.GROCERY_FILE,
                            defaultHeader = "# Grocery List\n",
                            completions = listOf(target)
                        )
                        repository.mutateLivingMarkdown(
                            file = MarkConfig.INVENTORY_FILE,
                            defaultHeader = "# Household Inventory\n",
                            additions = listOf(target)
                        )
                        executedLog.add("Checked off '$target' -> added to Household_Inventory.md [FILE:Household_Inventory.md]")
                    }
                }

                upper.startsWith("MEAL_PLAN_WRITE:") || upper.startsWith("MEAL_PLAN_LOCK:") -> {
                    val parts = line.substringAfter(":").split("|", limit = 2).map { it.trim() }
                    val dayOrSlot = parts.getOrNull(0).orEmpty().ifBlank { "Week Plan" }
                    val mealContent = parts.getOrNull(1).orEmpty().ifBlank { parts.firstOrNull().orEmpty() }
                    if (mealContent.isNotBlank()) {
                        val file = MarkConfig.MEALS_FILE
                        if (!file.exists()) file.writeText("# Meal Plan\n\n")
                        file.appendText("- **$dayOrSlot ($todayStr):** $mealContent\n")
                        repository.recordFileMutation("Meal_Plan.md")
                        executedLog.add("Updated Meal_Plan.md ($dayOrSlot: $mealContent) [FILE:Meal_Plan.md]")
                    }
                }

                upper.startsWith("MEAL_MARK_COOKED:") -> {
                    val target = line.substringAfter(":").trim().trim('"')
                    if (target.isNotBlank()) {
                        val sousChef = com.example.mark2.worker.SousChefEngine(MarkConfig.VAULT_ROOT)
                        val weekAnchor = sousChef.resolveCurrentOrUpcomingWeekAnchor(repository.workSchedule.value)
                        val matchedMeal = sousChef.getActiveWeekMeals(weekAnchor).firstOrNull {
                            it.recipeId.equals(target, true) || it.title.contains(target, true)
                        }
                        if (matchedMeal != null) {
                            sousChef.markMealCooked(weekAnchor, matchedMeal.recipeId, cooked = true)
                        }
                        repository.recordFileMutation("Meal_Plan.md")
                        executedLog.add("Marked '$target' cooked [FILE:Meal_Plan.md]")
                    }
                }

                upper.startsWith("RECIPE_RETRIEVE:") -> {
                    val query = line.substringAfter(":").trim().trim('"')
                    val sousChef = com.example.mark2.worker.SousChefEngine(MarkConfig.VAULT_ROOT)
                    val matched = sousChef.getRecipesRankedByInventory().firstOrNull {
                        it.id.equals(query, true) || it.title.contains(query, true)
                    }
                    if (matched != null) {
                        executedLog.add("Retrieved '${matched.title}' (${matched.matchScorePct}% in stock) [FILE:04_Library/Recipes/${matched.id}.md]")
                    }
                }

                upper.startsWith("TASK_ADD:") -> {
                    val segs = line.substringAfter(":").split("|").map { it.trim().trim('"') }
                    val title = segs.getOrNull(0).orEmpty()
                    val rawDaySpec = segs.getOrNull(1).orEmpty().ifBlank { todayDay }
                    val (resolvedDay, resolvedDate) = resolveTargetDateAndDay(rawDaySpec)
                    val prio = segs.getOrNull(2)?.lowercase(Locale.US) ?: "medium"
                    if (title.isNotBlank()) {
                        workingTasks.add(
                            TaskItem(
                                title = title,
                                priority = if (prio in listOf("low", "medium", "high")) prio else "medium",
                                assignedDay = resolvedDay,
                                day = resolvedDay,
                                scheduledDate = resolvedDate,
                                created = todayStr
                            )
                        )
                        tasksMutated = true
                        executedLog.add("Added task '$title' ($resolvedDay) [FILE:active_tasks.json]")
                    }
                }

                upper.startsWith("TASK_MOVE:") -> {
                    val parts = line.substringAfter(":").split(Regex("""\||->"""))
                    if (parts.size >= 2) {
                        val target = parts[0].trim().trim('"')
                        val (resolvedDay, resolvedDate) = resolveTargetDateAndDay(parts[1].trim())
                        var movedAny = false
                        workingTasks = workingTasks.map {
                            if (it.title.contains(target, ignoreCase = true)) {
                                tasksMutated = true
                                movedAny = true
                                it.copy(assignedDay = resolvedDay, day = resolvedDay, scheduledDate = resolvedDate, isBenched = false)
                            } else it
                        }.toMutableList()
                        if (movedAny) executedLog.add("Moved '$target' to $resolvedDay [FILE:active_tasks.json]")
                    }
                }

                upper.startsWith("TASK_COMPLETE:") -> {
                    val target = line.substringAfter(":").trim().trim('"')
                    val match = workingTasks.find { it.title.contains(target, ignoreCase = true) }
                    if (match != null) {
                        repository.completeTask(match)
                        workingTasks.remove(match)
                        repository.recordFileMutation("active_tasks.json")
                        executedLog.add("Completed task '${match.title}' [FILE:active_tasks.json]")
                    }
                }

                upper.startsWith("TASK_DELETE:") -> {
                    val target = line.substringAfter(":").trim().trim('"')
                    if (target.isNotBlank() && workingTasks.removeAll { it.title.contains(target, ignoreCase = true) }) {
                        tasksMutated = true
                        executedLog.add("Deleted task '$target' [FILE:active_tasks.json]")
                    }
                }

                upper.startsWith("CHORE_COMPLETE:") -> {
                    val target = line.substringAfter(":").trim().trim('"')
                    val currentChores = repository.chores.value
                    var matchedTitle = ""
                    val updated = currentChores.map {
                        if (it.title.contains(target, ignoreCase = true)) {
                            matchedTitle = it.title
                            it.copy(lastCompleted = todayStr)
                        } else it
                    }
                    if (matchedTitle.isNotEmpty()) {
                        repository.saveChores(updated)
                        repository.recordFileMutation("Recurring_Chores.json")
                        executedLog.add("Completed chore '$matchedTitle' for today [FILE:Recurring_Chores.json]")
                    }
                }

                upper.startsWith("CHORE_ADD:") -> {
                    val parts = line.substringAfter(":").split("|").map { it.trim().trim('"') }
                    val title = parts.getOrNull(0).orEmpty()
                    val count = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(1, 31) ?: 1
                    val unit = parts.getOrNull(2)?.takeIf { it.isNotBlank() } ?: "Weeks"
                    val anchor = parts.getOrNull(3)?.take(3) ?: "Sat"
                    if (title.isNotBlank()) {
                        val newChore = ChoreItem(
                            title = title,
                            frequency = "every_${count}_${unit.lowercase(Locale.US)}",
                            intervalCount = count,
                            intervalUnit = unit,
                            anchorDay = anchor,
                            assignedDay = anchor
                        )
                        repository.saveChores(repository.chores.value + newChore)
                        repository.recordFileMutation("Recurring_Chores.json")
                        executedLog.add("Added chore '$title' ($anchor) [FILE:Recurring_Chores.json]")
                    }
                }

                upper.startsWith("ZONE_SAVE:") -> {
                    val parts = line.substringAfter(":").split("|").map { it.trim().trim('"') }
                    val tag = parts.getOrNull(0).orEmpty()
                    val locOrGps = parts.getOrNull(1).orEmpty()
                    val note = parts.getOrNull(2).orEmpty()
                    if (tag.isNotBlank()) {
                        if (locOrGps.isBlank() || locOrGps.equals("current_gps", ignoreCase = true)) {
                            if (appContext != null) {
                                TemporalCompass.pinCurrentLocationAsZone(appContext, tag, note)
                                executedLog.add("Saved zone '$tag' (current GPS) [FILE:context_zones.json]")
                            }
                        } else {
                            TemporalCompass.saveNamedPlace(tag, locOrGps, note)
                            executedLog.add("Saved zone '$tag' at '$locOrGps' [FILE:context_zones.json]")
                        }
                    }
                }

                upper.startsWith("ZONE_DELETE:") -> {
                    val tag = line.substringAfter(":").trim().trim('"')
                    if (tag.isNotBlank()) {
                        TemporalCompass.deleteZone(tag)
                        executedLog.add("Deleted zone '$tag' [FILE:context_zones.json]")
                    }
                }

                upper.startsWith("CRON_ADD:") -> {
                    val parts = line.substringAfter(":").split("|").map { it.trim().trim('"') }
                    val title = parts.getOrNull(0).orEmpty()
                    val scheduleType = parts.getOrNull(1).orEmpty()
                    val timeHhmm = parts.getOrNull(2).orEmpty()
                    val station = parts.getOrNull(3).orEmpty()
                    val payload = parts.getOrNull(4).orEmpty()
                    if (title.isNotBlank() && appContext != null) {
                        com.example.mark2.core.MarkCronScheduler.addOrUpdateJob(
                            context = appContext,
                            title = title,
                            station = station.ifBlank { "MAIN" },
                            scheduleType = scheduleType.ifBlank { "DAILY" },
                            timeHhmm = timeHhmm.ifBlank { "09:00" },
                            payload = payload.ifBlank { title },
                            workSchedule = repository.workSchedule.value,
                            scheduleOverrides = repository.scheduleOverrides.value
                        )
                        executedLog.add("Added CRON job '$title' ($scheduleType @ $timeHhmm) [FILE:cron_jobs.json]")
                    }
                }

                upper.startsWith("CRON_DELETE:") -> {
                    val query = line.substringAfter(":").trim().trim('"')
                    if (query.isNotBlank() && appContext != null) {
                        com.example.mark2.core.MarkCronScheduler.deleteJobByQuery(appContext, query)
                        executedLog.add("Deleted CRON job matching '$query' [FILE:cron_jobs.json]")
                    }
                }

                upper.startsWith("MASTER_APPEND:") || upper.startsWith("MEMORY_APPEND:") -> {
                    val body = line.substringAfter(":")
                    val docName = if (body.contains("|")) body.substringBefore("|").trim() else "Preferences.md"
                    val contentToAdd = (if (body.contains("|")) body.substringAfter("|") else body).trim()
                    if (contentToAdd.isNotBlank()) {
                        val file = repository.resolveVaultFile(docName)
                            ?: VaultFileStore.resolveWithinRoot(MarkConfig.VAULT_ROOT, docName)
                        if (file != null) {
                            file.parentFile?.mkdirs()
                            val prefix = if (file.exists() && !file.readText().endsWith("\n")) "\n" else ""
                            file.appendText("$prefix- [$todayStr] $contentToAdd\n")
                            repository.recordFileMutation(docName)
                            executedLog.add("Updated $docName [FILE:$docName]")
                        }
                    }
                }

                upper.startsWith("TICKET_HANDOFF:") -> {
                    val payload = line.substringAfter(":").trim()
                    val targetStation = payload.substringBefore("|").trim().uppercase(Locale.US)
                    val innerCommand = stripCommandWrappers(payload.substringAfter("|", "").trim())
                    if (innerCommand.isNotBlank()) {
                        val subRes = executeActionsFromThought(
                            thoughtText = innerCommand,
                            repository = repository,
                            scope = scope,
                            appContext = appContext,
                            userPrompt = userPrompt
                        )
                        if (subRes.webSearchQueryToRun != null && finalWebSearchQuery == null) {
                            finalWebSearchQuery = subRes.webSearchQueryToRun
                        }
                        if (subRes.researchTopicToLaunch != null && finalResearchTopic == null) {
                            finalResearchTopic = subRes.researchTopicToLaunch
                        }
                        executedLog.add("📋 [Ticket -> $targetStation]: ${subRes.executedLogs.joinToString("; ").ifBlank { innerCommand }}")
                    }
                }
            }
        }

        if (inventoryAdditions.isNotEmpty() || inventoryRemovals.isNotEmpty()) {
            val distinctAdditions = inventoryAdditions.distinctBy { it.lowercase(Locale.US) }
            repository.mutateLivingMarkdown(
                file = MarkConfig.INVENTORY_FILE,
                defaultHeader = "# Household Inventory\n",
                additions = distinctAdditions,
                removals = inventoryRemovals
            )
            if (distinctAdditions.isNotEmpty()) {
                executedLog.add("Added ${distinctAdditions.joinToString(", ")} to Household_Inventory.md [FILE:Household_Inventory.md]")
            }
            if (inventoryRemovals.isNotEmpty()) {
                executedLog.add("Removed ${inventoryRemovals.joinToString(", ")} from Household_Inventory.md [FILE:Household_Inventory.md]")
            }
        }

        if (groceryAdditions.isNotEmpty() || groceryRemovals.isNotEmpty()) {
            val distinctGroceryAdds = groceryAdditions.distinctBy { it.lowercase(Locale.US) }
            scope.launch(Dispatchers.IO) {
                val resolvedAdds = distinctGroceryAdds.map { raw ->
                    repository.resolveSemanticGroceryItem(
                        rawInput = raw,
                        manualCategory = "Auto",
                        manualStore = "",
                        applySuggestion = true
                    )
                }
                repository.mutateLivingMarkdown(
                    file = MarkConfig.GROCERY_FILE,
                    defaultHeader = "# Grocery List\n",
                    additions = resolvedAdds,
                    removals = groceryRemovals
                )
            }
            repository.recordFileMutation("Grocery_List.md")
            if (distinctGroceryAdds.isNotEmpty()) {
                executedLog.add("Added ${distinctGroceryAdds.joinToString(", ")} to Grocery_List.md [FILE:Grocery_List.md]")
            }
            if (groceryRemovals.isNotEmpty()) {
                executedLog.add("Removed ${groceryRemovals.joinToString(", ")} from Grocery_List.md [FILE:Grocery_List.md]")
            }
        }

        if (tasksMutated) {
            repository.saveTasks(workingTasks)
            repository.recordFileMutation("active_tasks.json")
        }
        if (executedLog.isNotEmpty()) {
            repository.logCrossAppInteraction("Chat/Action", executedLog.joinToString("; "))
        }

        var finalSanitizedModelOutput = sanitizedVisibleLines.joinToString("\n").trim()
        if (finalSanitizedModelOutput.isBlank()) {
            finalSanitizedModelOutput = when {
                finalWebSearchQuery != null -> "Searching for \"$finalWebSearchQuery\"..."
                executedLog.isNotEmpty() -> "Done — updated your vault."
                else -> ""
            }
        }

        return ExecutionResult(
            executedLogs = executedLog,
            sanitizedModelOutput = finalSanitizedModelOutput,
            researchTopicToLaunch = finalResearchTopic,
            webSearchQueryToRun = finalWebSearchQuery
        )
    }

    fun tryHandleRolloverReplyDeterministically(
        sessionTitle: String,
        userMessage: String,
        repository: VaultRepository
    ): List<String> {
        val allTasks = repository.activeTasks.value
        val benchedOrRolled = allTasks.filter { !it.completed && (it.isBenched || it.rolloverCount >= 2) }
        if (benchedOrRolled.isEmpty()) return emptyList()

        val isRolloverThread = sessionTitle.contains("Rollover", ignoreCase = true) ||
                sessionTitle.contains("Follow", ignoreCase = true) ||
                sessionTitle.contains("Benched", ignoreCase = true) ||
                benchedOrRolled.any { sessionTitle.contains(it.title.take(12), ignoreCase = true) }

        val numberedRegex = Regex("""(?:^|[,;\n])\s*(\d+)\s*[:.)-]\s*([^,;\n]+)""")
        val numberedMatches = numberedRegex.findAll(userMessage).toList()

        if (!isRolloverThread && numberedMatches.isEmpty()) return emptyList()

        val logs = mutableListOf<String>()

        if (numberedMatches.isNotEmpty()) {
            for (match in numberedMatches) {
                val idx = (match.groupValues[1].toIntOrNull() ?: continue) - 1
                val directive = match.groupValues[2].trim()
                val targetTask = benchedOrRolled.getOrNull(idx) ?: continue
                applySingleTaskTriageDirective(targetTask, directive, repository)?.let { logs.add(it) }
            }
        } else {
            val matchedByName = benchedOrRolled.firstOrNull { t ->
                userMessage.contains(t.title.take(10), ignoreCase = true)
            } ?: benchedOrRolled.first()

            applySingleTaskTriageDirective(matchedByName, userMessage.trim(), repository)?.let { logs.add(it) }
        }

        return logs
    }

    private fun applySingleTaskTriageDirective(
        task: TaskItem,
        rawDirective: String,
        repository: VaultRepository
    ): String? {
        val clean = rawDirective.trim()
        val lower = clean.lowercase(Locale.US)
        val todayCal = Calendar.getInstance()
        val todayShort = SimpleDateFormat("EEE", Locale.US).format(todayCal.time)
        val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(todayCal.time)

        val tomCal = (todayCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1) }
        val tomorrowShort = SimpleDateFormat("EEE", Locale.US).format(tomCal.time)
        val tomorrowIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(tomCal.time)

        if (lower in setOf("done", "complete", "completed", "finished", "check", "did it")) {
            repository.completeTask(task)
            return "Completed task '${task.title}' [FILE:active_tasks.json]"
        }

        if (lower in setOf("drop", "delete", "remove", "cancel", "trash", "nevermind")) {
            val remaining = repository.activeTasks.value.filterNot { it.title == task.title && it.created == task.created }
            repository.saveTasks(remaining)
            return "Deleted task '${task.title}' [FILE:active_tasks.json]"
        }

        if (lower.startsWith("grocery") || lower.contains("grocery list")) {
            val itemText = task.title
                .replace(Regex("""^(?:add|buy|get|pick up)\s+""", RegexOption.IGNORE_CASE), "")
                .replace(Regex("""\s+(?:to|on|from)\s+(?:the\s+)?grocery(?:\s+list)?$""", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { task.title }
            val sousChef = com.example.mark2.worker.SousChefEngine(MarkConfig.VAULT_ROOT)
            sousChef.addManualGroceryItem(itemText, 1.0, "whole")
            val remaining = repository.activeTasks.value.filterNot { it.title == task.title && it.created == task.created }
            repository.saveTasks(remaining)
            return "Moved '$itemText' from tasks into rolling Grocery_List.md [FILE:Grocery_List.md]"
        }

        val dayPart = clean.substringBefore("-").substringBefore(":").substringBefore("(").trim()
        val notePart = if (clean.contains("-")) clean.substringAfter("-").trim()
        else if (clean.contains(":")) clean.substringAfter(":").trim()
        else ""

        val dayMap = mapOf(
            "mon" to "Mon", "monday" to "Mon",
            "tue" to "Tue", "tuesday" to "Tue",
            "wed" to "Wed", "wednesday" to "Wed",
            "thu" to "Thu", "thursday" to "Thu",
            "fri" to "Fri", "friday" to "Fri",
            "sat" to "Sat", "saturday" to "Sat",
            "sun" to "Sun", "sunday" to "Sun",
            "weekend" to "Weekend", "off" to "Weekend", "off day" to "Weekend",
            "today" to todayShort, "now" to todayShort,
            "tomorrow" to tomorrowShort, "tmrw" to tomorrowShort
        )

        val matchedDay = dayMap[dayPart.lowercase(Locale.US)]
            ?: dayMap.entries.firstOrNull { (k, _) ->
                Regex("""\b$k\b""", RegexOption.IGNORE_CASE).containsMatchIn(dayPart)
            }?.value

        if (matchedDay != null) {
            val newTitle = if (notePart.isNotBlank() && !task.title.contains(notePart, ignoreCase = true)) {
                "${task.title} ($notePart)"
            } else {
                task.title
            }
            val newScheduledDate = when {
                dayPart.equals("today", true) || matchedDay.equals(todayShort, true) -> todayIso
                dayPart.equals("tomorrow", true) -> tomorrowIso
                else -> ""
            }
            val updatedList = repository.activeTasks.value.map { existing ->
                if (existing.title == task.title && existing.created == task.created) {
                    existing.copy(
                        title = newTitle,
                        assignedDay = matchedDay,
                        day = matchedDay,
                        scheduledDate = newScheduledDate,
                        isBenched = false,
                        rolloverCount = 0
                    )
                } else existing
            }
            repository.saveTasks(updatedList)
            return "Rescheduled '$newTitle' to $matchedDay (un-benched) [FILE:active_tasks.json]"
        }

        if (lower.startsWith("note") || clean.split(" ").size >= 4) {
            val cleanNote = clean.replaceFirst(Regex("""^note\s*[:\-]\s*""", RegexOption.IGNORE_CASE), "").trim()
            val mergedTitle = if (!task.title.contains(cleanNote, true)) "${task.title} ($cleanNote)" else task.title
            val updatedList = repository.activeTasks.value.map { existing ->
                if (existing.title == task.title && existing.created == task.created) {
                    existing.copy(
                        title = mergedTitle,
                        assignedDay = todayShort,
                        day = todayShort,
                        scheduledDate = todayIso,
                        isBenched = false,
                        rolloverCount = 0
                    )
                } else existing
            }
            repository.saveTasks(updatedList)
            return "Added note to '$mergedTitle' & moved to Today ($todayShort) [FILE:active_tasks.json]"
        }

        return null
    }
}