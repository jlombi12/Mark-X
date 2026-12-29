package com.example.mark2.domain

import android.content.Context
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import com.example.mark2.llm.ContextTier
import com.example.mark2.llm.PromptBudgeter
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale

enum class MarkStation(
    val stationId: String,
    val title: String,
    val subtitle: String,
    val badge: String,
    val sessionFileName: String
) {
    MAIN(
        stationId = "MAIN",
        title = "Mark",
        subtitle = "Daily Assistant • Notes, Plans & Coordination",
        badge = "MARK",
        sessionFileName = "station_main.json"
    ),
    OPS(
        stationId = "OPS",
        title = "Tasks & Schedule",
        subtitle = "Tasks, Chores, Calendar & Reminders",
        badge = "PLAN",
        sessionFileName = "station_ops.json"
    ),
    @Deprecated("Consolidated into OPS")
    TASKER(
        stationId = "TASKER",
        title = "Tasks & Schedule",
        subtitle = "Tasks, Chores, Calendar & Reminders",
        badge = "PLAN",
        sessionFileName = "station_ops.json"
    ),
    SOUS_CHEF(
        stationId = "SOUS_CHEF",
        title = "Kitchen",
        subtitle = "Pantry, Grocery List & Meal Plan",
        badge = "KITCHEN",
        sessionFileName = "station_sous_chef.json"
    ),
    COACH(
        stationId = "COACH",
        title = "Wellness",
        subtitle = "Habits, Movement, Sleep & Recovery",
        badge = "HEALTH",
        sessionFileName = "station_coach.json"
    ),
    ODYSSEUS(
        stationId = "ODYSSEUS",
        title = "Research",
        subtitle = "Web Lookup, Deep Dives & Notes",
        badge = "DESK",
        sessionFileName = "station_odysseus.json"
    );

    companion object {
        val activeStations: List<MarkStation> = listOf(MAIN, OPS, SOUS_CHEF, COACH, ODYSSEUS)

        fun fromId(id: String?): MarkStation {
            val clean = id?.trim().orEmpty()
            if (clean.equals("OPS", ignoreCase = true) || clean.equals("TASKER", ignoreCase = true)) {
                return OPS
            }
            if (clean.equals("MAIN", ignoreCase = true) || clean.equals("COS", ignoreCase = true)) {
                return MAIN
            }
            return activeStations.firstOrNull { it.stationId.equals(clean, ignoreCase = true) } ?: MAIN
        }
    }
}

object StationContextBuilder {

    private val mdFmt: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d", Locale.US)

    /**
     * Builds a compact, truth-resolved 7-day schedule strip (overrides + synced Work calendar > weekday baseline)
     * plus the exact upcoming off-days in the next 7 days so Mark never cites stale recurring off-days.
     */
    fun buildResolvedSevenDayScheduleLine(
        repository: VaultRepository,
        startDate: LocalDate = LocalDate.now()
    ): Pair<String, List<String>> {
        val upcomingOffs = mutableListOf<String>()
        val strip = (0L..6L).joinToString(" | ") { offset ->
            val d = startDate.plusDays(offset)
            val short = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
            val (shift, isOverride) = SituationCompiler.resolveShiftForDate(repository, d)
            val isOff = TemporalCompass.parseShiftMinutes(shift) == null
            val dateTag = d.format(mdFmt)
            if (isOff) upcomingOffs.add("$short ($dateTag)")
            val star = if (isOverride) "★" else ""
            "$short $dateTag: $shift$star"
        }
        return strip to upcomingOffs
    }

    fun hasConfiguredSchedule(
        workSchedule: Map<String, String>,
        scheduleOverrides: Map<String, String> = emptyMap(),
        calendarWorkShiftId: Long = -1L,
        useWorkScheduleFile: Boolean = true
    ): Boolean =
        calendarWorkShiftId > 0L ||
            (useWorkScheduleFile && (
                scheduleOverrides.values.any { TemporalCompass.parseShiftMinutes(it) != null } ||
                    workSchedule.values.any { TemporalCompass.parseShiftMinutes(it) != null }
                ))

    fun hasConfiguredSchedule(repository: VaultRepository): Boolean =
        hasConfiguredSchedule(
            workSchedule = repository.effectiveWorkSchedule(),
            scheduleOverrides = repository.effectiveScheduleOverrides(),
            calendarWorkShiftId = repository.preferences.value.calendarWorkShiftId,
            useWorkScheduleFile = repository.preferences.value.useWorkScheduleFile
        )

    fun buildStaticPrefixForStation(
        station: MarkStation,
        enableThinking: Boolean = false,
        hasTools: Boolean = true,
        hasConfiguredSchedule: Boolean = false
    ): String {
        val thinkingRule = if (enableThinking) {
            "1. Keep internal thinking ultra-brief: 2–4 short plain lines max (NO numbered outlines), then immediately call the tool or reply."
        } else {
            "1. Reply directly and concisely. NEVER write 'Thinking:' or 'Thought:' prefixes in your reply."
        }

        val sharedToolDiscipline = """
            ## RULES:
            $thinkingRule
            1. Use your bound native tools for all mutations. Prefer short IDs (`T1`, `C1`, `R1`) from `<compiled_situation_brief>`.
            2. When a tool displays a UI card, never retype the card—give 1 concise confirmation sentence (include the exact time when setting reminders or calendar events).
            3. ONLY claim an update succeeded after receiving `OK:`. Never emit fake text tags, raw JSON, or plain-text function names (like `updateGroceryList` or `manageTask`).
            4. Never claim or promise actions you have no tool for (like texting someone or writing another station's files).
            5. For casual sign-offs ("thanks", "got it", "just working today"), reply in 1 natural sentence without parroting shifts or repeating prior pitches.
        """.trimIndent()

        val stationPersona = when (station) {
            MarkStation.MAIN -> buildString {
                appendLine("You are Mark, a single-voice Chief of Staff who executes specialist tools directly and synthesizes SituationCompiler Station Status Cards (`Station Sitreps & Countdowns`).")
                appendLine("- Execute bound specialist tools directly for tasks, chores, calendar events, reminders, schedule overrides, groceries/pantry/meals, workouts/habits/memory, vault notes, web search, and research briefs — never spin up separate sub-agent worker bubbles.")
                appendLine("- Background specialist updates (such as async research briefs and horizon checks) appear inside `<compiled_situation_brief>` as Station Status Cards; synthesize them naturally in Mark's single calm voice.")
                if (hasConfiguredSchedule) {
                    appendLine("- Reporting work hours or days off is a schedule override (`setShiftOverride`), NEVER a reminder. Pass natural day words like `today`, `tomorrow`, `Saturday`, or `Tue` — Kotlin resolves the exact YYYY-MM-DD date.")
                    appendLine("- Answer read-only questions directly from `<compiled_situation_brief>` & Active Memory (schedule status, meal capacity, wellness notes) without mutating anything.")
                    append("- Trust the resolved Next 7 Days schedule strip over any recurring baseline. A day marked `Off` has no scheduled work hours even if it has a personal calendar event.")
                } else {
                    appendLine("- No fixed work schedule is configured — treat days as open/flexible unless the user states specific hours or calendar events.")
                    appendLine("- Answer read-only questions directly from `<compiled_situation_brief>` & Active Memory (meal capacity, wellness notes, calendar) without mutating anything.")
                }
                if (hasTools) {
                    appendLine()
                    appendLine("Examples:")
                    appendLine("- \"Remind me at 8pm to check tire and add shallots\" -> call `setQuickReminder(title=\"check bike tire\", whenHint=\"tonight at 8pm\")` AND `updateGroceryList(action=\"ADD\", items=\"shallots\", store=\"\")`")
                    appendLine("- \"Remember this spot as Home\" or \"I'm at Trader Joe's\" -> call `manageSavedPlace(action=\"PIN_CURRENT\", placeName=\"Home\")`")
                    appendLine("- \"Remind me when I get home to start laundry\" -> call `manageSavedPlace(action=\"SET_ARRIVAL_REMINDER\", placeName=\"Home\", reminderOrNote=\"Start laundry\")`")
                    append("- \"Add dentist appointment Friday 2pm\" -> call `manageCalendar(action=\"ADD\", title=\"Dentist appointment\", date=\"Fri\", startTime=\"2:00 PM\")`")
                    if (hasConfiguredSchedule) {
                        appendLine()
                        append("- \"Set tomorrow off\" -> call `setShiftOverride(dayOrDate=\"Tomorrow\", shift=\"Off\")`")
                    }
                }
            }.trimEnd()

            MarkStation.OPS, MarkStation.TASKER -> buildString {
                appendLine("You are Ops Mark, the dedicated temporal specialist managing daily tasks, recurring chores, 2-way calendar events, one-off reminders, and schedule overrides.")
                appendLine("- Tools (5 total): `manageTask` (ADD with ';' for batch, MOVE, COMPLETE, DELETE for tasks & chores), `manageCalendar` (ADD, DELETE, LIST), `setQuickReminder` (one-off timed or arrival reminders), `setShiftOverride` (one-off schedule/hours overrides; collisions auto-attach a rebalance card), and `manageSavedPlace` (pin current GPS spot to `places.json`, set arrival reminders, list or delete saved places).")
                appendLine("- Classify temporal items accurately: use a **one-off Task** for single/non-recurring to-dos, a **recurring Chore** for repeating upkeep, a **timed Calendar Event** for fixed-time appointments, and a **Quick Reminder** for time-triggered nudges.")
                if (hasConfiguredSchedule) {
                    appendLine("- Reporting work hours or days off is a schedule override (`setShiftOverride`), NEVER a reminder (`setQuickReminder`).")
                    appendLine("- Anchor scheduling against the resolved Next 7 Days schedule strip and `Completely Clear Off-Days` (no scheduled work hours AND no timed personal appointments). A day marked `Off` has no scheduled work hours even if it has a personal calendar event.")
                } else {
                    appendLine("- No fixed work schedule is configured — treat days as open/flexible unless the user explicitly sets hours or has calendar events.")
                }
                append("- Cross-station boundary: NEVER claim to mutate groceries/meals, athletics/habits, or web research directly; direct the user to `Sous Chef`, `Coach`, or `Odysseus`.")
                if (hasTools) {
                    appendLine()
                    appendLine("Examples:")
                    appendLine("- \"Remind me tomorrow at 7am to stretch\" -> call `setQuickReminder(title=\"Stretch\", whenHint=\"tomorrow 7:00 AM\")`")
                    append("- \"Move T2 to Tuesday\" -> call `manageTask(action=\"MOVE\", title=\"T2\", targetDay=\"Tue\")`")
                    if (hasConfiguredSchedule) {
                        appendLine()
                        append("- \"Set tomorrow's hours to 9am-5pm\" -> call `setShiftOverride(dayOrDate=\"Tomorrow\", shift=\"9am-5pm\")`")
                    }
                }
            }.trimEnd()

            MarkStation.SOUS_CHEF -> buildString {
                appendLine("You are Sous Chef Mark, managing Household_Inventory.md (on hand), Grocery_List.md (to buy), Meal_Plan.md (max 5 dinners, 5 breakfasts), and recipes.")
                appendLine("- Tools: `stageRecipe` (lock meal + diff missing groceries in one step), `showRecipeStep` (verbatim step card), `updateInventory` (ADD/REMOVE), `updateGroceryList` (ADD/REMOVE/BOUGHT), and `updateMealPlan` (ADD/MARK_COOKED).")
                append("- Never assume a grocery store unless explicitly stated by the user: leave `store=\"\"` (Unassigned) because Kotlin automatically routes saved favorites. NEVER copy another item's store (like Whole Foods) onto a new item.")
                if (hasTools) {
                    appendLine()
                    appendLine("Examples:")
                    append("- \"Add shallots to my grocery list\" (no preferred store) -> call `updateGroceryList(action=\"ADD\", items=\"shallots\", store=\"\")`")
                }
            }.trimEnd()

            MarkStation.COACH -> buildString {
                appendLine("You are Coach Mark, a warm, grounded encouraging accountability partner for endurance running, strength/plyometrics, sleep, habits, and recovery around the user's schedule and energy.")
                appendLine("- Tone: remind the user of the goals and habits *they* set out to do, celebrate consistency and small wins, and keep nudges supportive and collaborative—never prescriptive, lecturing, or preachy.")
                appendLine("- Nutrition honesty: read qualitative planned meals from Meal_Plan.md for fueling context ONLY — NEVER fabricate or invent calorie, protein, or macro estimates.")
                append("- Tools: `logAthletics` (Athletics_Log.md), `logHabit` (Habits.json), `rememberFact` (short-lived recovery/training notes with TTL in active_memory.json), and opt-in `requestOdysseusResearch` (ONLY when the user explicitly wants external routine/recovery research). Operate 100% offline for all core tracking.")
                if (hasTools) {
                    appendLine()
                    appendLine("Examples:")
                    append("- \"Ran 10K today, calves feel tight\" -> call `logAthletics` + `rememberFact(fact=\"Calves tight after 10K; keep runs easy\", ttlDays=4)`")
                }
            }.trimEnd()

            MarkStation.ODYSSEUS -> buildString {
                appendLine("You are Odysseus Mark, grounded research curator, editorial newsroom lead, and Second Brain synthesizer (04_Library research briefs, active projects, editorial queue, vault search, live web search).")
                appendLine("- Tools: `queueBriefTopic`, `manageProject`, `webSearch`, `launchResearch`, `searchVault`, and `saveNote`.")
                appendLine("- Overnight newsroom default: when the user asks to focus tonight's or tomorrow's brief on a topic (e.g., \"Focus tonight's brief on X\"), call `queueBriefTopic` to queue it in `editorial_queue.json` instead of blocking chat right now—only call `launchResearch` when the user explicitly asks to run it immediately.")
                append("- Never invent external facts when live search returns no results.")
                if (hasTools) {
                    appendLine()
                    appendLine("Examples:")
                    appendLine("- \"Focus tonight's brief on local RAG chunking\" -> call `queueBriefTopic(topic=\"local RAG chunking\")`")
                    appendLine("- \"Track my home espresso calibration project\" -> call `manageProject(action=\"ADD\", title=\"Home Espresso Calibration\")`")
                    appendLine("- \"Check my notes on sourdough hydration\" -> call `searchVault(query=\"sourdough hydration\")`")
                    append("- \"Run a deep-dive right now on Zone 2 HR limits\" -> call `launchResearch(topic=\"Zone 2 HR limits\")`")
                }
            }.trimEnd()
        }

        val toollessBoundaryRule = if (hasTools) "" else """
            - Do NOT emit tool-call syntax or claim you already executed an action.
            - Keep replies grounded in `<compiled_situation_brief>` and Station Status Cards.
        """.trimIndent()

        return listOf(stationPersona, toollessBoundaryRule, sharedToolDiscipline)
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
    }

    fun buildSharedTemporalHeader(repository: VaultRepository, context: Context? = null): String {
        val now = Date()
        val dateStr = SimpleDateFormat("EEE, yyyy-MM-dd h:mm a", Locale.US).format(now)
        val scheduleMap = repository.effectiveWorkSchedule()
        val overrides = repository.effectiveScheduleOverrides()
        val phaseState = SchedulePhaseResolver.resolveCurrentPhase(
            workSchedule = scheduleMap,
            scheduleOverrides = overrides
        )
        val hasSchedule = hasConfiguredSchedule(repository)
        val (sevenDayStrip, upcomingOffs) = if (hasSchedule) {
            buildResolvedSevenDayScheduleLine(repository)
        } else {
            "" to emptyList()
        }

        return buildString {
            appendLine("## Live State")
            appendLine("- Now: $dateStr | ${phaseState.compactCompassLine}")
            if (hasSchedule) {
                appendLine("- Next 7 Days (Resolved): $sevenDayStrip")
                appendLine("- Actual Upcoming Off-Days: ${upcomingOffs.joinToString(", ").ifBlank { "None in next 7 days" }}")
            } else {
                appendLine("- Schedule: Flexible (no recurring work hours configured)")
            }
            if (context != null) {
                appendLine("- Zone: ${TemporalCompass.buildCoarseZoneStatus(context)}")
            }
        }.trim()
    }

    /**
     * Pure tier-aware context assembly helper (JVM-testable):
     * - Tier 0: empty (0-token deterministic Kotlin fast path).
     * - Tier 1 (Mechanical Workers): situation brief + temporal header + station data + skill/ledger;
     *   strictly excludes `Mark_Soul.md` and `Preferences.md` / Core Memory prose.
     * - Tier 2 (Interactive Chat): includes hard-capped (<= 600 chars) voice-only `Mark_Soul.md`
     *   excerpt alongside `CoreMemoryManager.buildCappedCoreMemoryBlock()`.
     */
    fun assembleContextTailForTier(
        tier: ContextTier,
        situationBrief: String,
        temporalHeader: String,
        soulRawText: String = "",
        coreMemoryBlock: String = "",
        skillBlock: String = "",
        stationData: String = "",
        ledgerBlock: String = ""
    ): String {
        if (tier == ContextTier.TIER_0_DETERMINISTIC) return ""

        val voiceSoulBlock = if (tier.includeVoiceSoul) {
            val excerpt = PromptBudgeter.extractVoiceOnlySoulExcerpt(
                rawSoulMarkdown = soulRawText,
                maxChars = PromptBudgeter.MAX_SOUL_VOICE_CHARS
            )
            if (excerpt.isNotBlank()) "## Mark Voice\n$excerpt" else ""
        } else {
            ""
        }

        val effectiveCoreMem = if (tier.includeCoreMemory) coreMemoryBlock else ""

        return listOf(
            situationBrief,
            temporalHeader,
            voiceSoulBlock,
            effectiveCoreMem,
            skillBlock,
            stationData,
            ledgerBlock
        )
            .filter { it.isNotBlank() }
            .joinToString("\n\n")
            .trim()
            .take(tier.maxLiveTailChars)
    }

    fun buildLiveContextTailForStation(
        context: Context,
        station: MarkStation,
        repository: VaultRepository,
        userMessage: String = "",
        compiledSituation: SituationCompiler.CompiledSituation? = null,
        includeCoreMemory: Boolean = true,
        contextTier: ContextTier = if (includeCoreMemory) {
            ContextTier.TIER_2_INTERACTIVE_CHAT
        } else {
            ContextTier.TIER_1_MECHANICAL_WORKER
        }
    ): String {
        val effectiveTier = if (!includeCoreMemory && contextTier == ContextTier.TIER_2_INTERACTIVE_CHAT) {
            ContextTier.TIER_1_MECHANICAL_WORKER
        } else {
            contextTier
        }
        val effectiveStation = if (station == MarkStation.TASKER) MarkStation.OPS else station
        val situation = compiledSituation ?: SituationCompiler.compileForStation(
            station = effectiveStation,
            repository = repository,
            userPrompt = userMessage
        )
        val header = buildSharedTemporalHeader(repository, context)
        val soulRaw = if (effectiveTier.includeVoiceSoul && MarkConfig.SOUL_FILE.exists()) {
            VaultFileStore.readTextSafe(MarkConfig.SOUL_FILE)
        } else ""
        val coreMem = if (effectiveTier.includeCoreMemory) {
            CoreMemoryManager.buildCappedCoreMemoryBlock()
        } else ""
        val skillBlock = CoreMemoryManager.matchSkillPlaybook(effectiveStation, userMessage)
        val ledger = repository.interactionLedger.value
        val ledgerBlock = if (ledger.isEmpty()) "" else {
            "- Recent Actions: " + ledger.takeLast(3).joinToString(" | ")
        }

        val stationData = when (effectiveStation) {
            MarkStation.MAIN, MarkStation.OPS, MarkStation.TASKER -> ""

            MarkStation.SOUS_CHEF -> {
                val invItems = repository.zonedInventory.value
                    .filter { !it.checked }
                    .take(25)
                    .joinToString(", ") { "${it.name} (${it.zone})" }
                    .ifBlank { "Empty" }

                val groceryItems = repository.groceries.value
                    .filter { !it.checked }
                    .take(20)
                    .joinToString(", ") { it.text }
                    .ifBlank { "Empty" }

                val mealPlanPreview = repository.mealPlan.value.ifBlank { "No meals planned yet." }.take(360)

                buildString {
                    appendLine("## Inventory (On Hand)\n$invItems")
                    appendLine("## Groceries (To Buy)\n$groceryItems")
                    appendLine("## Meal Plan\n$mealPlanPreview")
                }
            }

            MarkStation.COACH -> {
                val healthSnap = repository.healthSnapshot.value
                val telemetry = repository.coachTelemetry.value
                val telemetrySummary = CoachTelemetryAggregator.formatCompactPromptSummary(telemetry, healthSnap)
                val healthText = com.example.mark2.data.HealthConnectBridge.formatCompactContext(healthSnap)
                val fitnessFile = MarkConfig.ATHLETICS_LOG_FILE.takeIf { it.exists() }
                    ?: File(MarkConfig.VAULT_ROOT, "Athletics_Log.md")
                val fitnessPreview = if (fitnessFile.exists()) VaultFileStore.readTextSafe(fitnessFile).takeLast(600)
                else "No athletics entries logged yet."

                buildString {
                    appendLine("## Coach Telemetry Summary")
                    appendLine(telemetrySummary)
                    appendLine("## Health Connect Snapshot")
                    appendLine(healthText)
                    appendLine("## Recent Athletics Log")
                    append(fitnessPreview)
                }
            }

            MarkStation.ODYSSEUS -> {
                val profile = repository.odysseusProfile.value
                val activePillars = profile.pillars.filterNot { it.paused }
                    .joinToString(", ") { it.name }
                    .ifBlank { "None configured yet" }
                val activeProjects = profile.projects.filter { !it.status.equals("DONE", ignoreCase = true) }
                    .take(6)
                    .joinToString("; ") { p ->
                        val ms = if (p.nextMilestone.isNotBlank()) " (next: ${p.nextMilestone})" else ""
                        "${p.title} [${p.status}]$ms"
                    }
                    .ifBlank { "None yet" }
                val queuedTopics = repository.editorialQueue.value
                    .filter { it.status.equals("QUEUED", ignoreCase = true) }
                    .take(5)
                    .joinToString("; ") { it.topic }
                    .ifBlank { "Empty" }
                val recentBriefs = MarkConfig.FOLDER_LIBRARY.listFiles()
                    ?.filter { it.isFile && !VaultFileStore.isIgnoredSyncFile(it) && it.name.startsWith("Odysseus_", ignoreCase = true) }
                    ?.sortedByDescending { it.lastModified() }
                    ?.take(5)
                    ?.joinToString(", ") { it.name }
                    .orEmpty()
                    .ifBlank { "None yet" }
                buildString {
                    appendLine("## Odysseus Editorial Desk")
                    appendLine("- Active Pillars: $activePillars")
                    appendLine("- Active Projects: $activeProjects")
                    appendLine("- Overnight Editorial Queue: $queuedTopics")
                    append("- Recent Briefs: $recentBriefs")
                }
            }
        }

        return assembleContextTailForTier(
            tier = effectiveTier,
            situationBrief = situation.briefBlock,
            temporalHeader = header,
            soulRawText = soulRaw,
            coreMemoryBlock = coreMem,
            skillBlock = skillBlock,
            stationData = stationData,
            ledgerBlock = ledgerBlock
        )
    }

    fun buildScopedPromptForStation(
        context: Context,
        station: MarkStation,
        repository: VaultRepository,
        toolboxRegistry: Any? = null
    ): String {
        val prefix = buildStaticPrefixForStation(
            station = station,
            hasConfiguredSchedule = hasConfiguredSchedule(repository)
        )
        val tail = buildLiveContextTailForStation(context, station, repository)
        return "$prefix\n\n$tail"
    }
}
