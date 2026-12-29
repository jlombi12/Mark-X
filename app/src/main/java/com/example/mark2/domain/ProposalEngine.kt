package com.example.mark2.domain

import android.content.Context
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.InjectedCard
import com.example.mark2.data.ProposalItem
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultRepository
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Chief of Staff Proposal Engine:
 * - Zero-token deterministic scanner detects high-signal Vault & Calendar opportunities
 * - Pitches typed actions inline as 1-tap Approve/Dismiss InjectedCards in Chief of Staff Mark
 * - Enforces 14-day dismissal cooldowns so Mark never nags twice on rejected ideas
 */
object ProposalEngine {
    private const val DISMISS_COOLDOWN_MS = 14L * 24L * 60L * 60L * 1000L

    fun toInjectedCard(proposal: ProposalItem): InjectedCard.Proposal {
        val preview = buildPreviewLines(proposal)
        return InjectedCard.Proposal(
            proposalId = proposal.id,
            type = proposal.type.uppercase(Locale.US),
            title = proposal.title.ifBlank { proposal.type.replace("_", " ") },
            rationale = proposal.content,
            actionLabel = proposal.actionLabel.ifBlank { "Approve" },
            previewLines = preview
        )
    }

    /**
     * Queues a proposal (respecting active duplicates and 14-day dismiss cooldowns).
     * When [deliverProactively] is true, posts the card into Chief of Staff Mark and notifies.
     */
    fun queueProposal(
        context: Context,
        repository: VaultRepository,
        proposal: ProposalItem,
        deliverProactively: Boolean = true,
        bypassCooldown: Boolean = false
    ): ProposalItem? {
        val now = System.currentTimeMillis()
        val key = proposal.dedupeKey.ifBlank {
            "${proposal.type.uppercase(Locale.US)}:${proposal.title.lowercase(Locale.US).trim()}"
        }
        val current = repository.proposals.value

        if (!bypassCooldown) {
            val blocked = current.any { existing ->
                val sameKey = existing.dedupeKey.equals(key, ignoreCase = true) ||
                        (existing.type.equals(proposal.type, true) && existing.title.equals(proposal.title, true))
                sameKey && (
                        existing.status.equals("PENDING", true) ||
                                (existing.status.equals("DISMISSED", true) && existing.cooldownUntil > now)
                        )
            }
            if (blocked) return null
        }

        val normalized = proposal.copy(
            id = proposal.id.ifBlank { UUID.randomUUID().toString().take(8) },
            type = proposal.type.trim().uppercase(Locale.US),
            status = "PENDING",
            dedupeKey = key,
            createdAt = now
        )

        val pruned = (current.filterNot { it.id == normalized.id } + normalized).takeLast(40)
        repository.saveProposals(pruned)
        repository.recordFileMutation("proposals.json")

        if (deliverProactively) {
            val card = toInjectedCard(normalized)
            val pitchText = com.example.mark2.core.MarkFriendVoice.formatProposalPitch(
                title = normalized.title,
                content = normalized.content,
                actionLabel = normalized.actionLabel
            )
            repository.appendAiProactiveMessage(
                sessionId = MarkStation.MAIN.sessionFileName,
                markText = pitchText,
                title = MarkStation.MAIN.title,
                injectedCards = listOf(card)
            )
            MarkNotificationHelper.notifyAgentMessage(
                context = context,
                station = MarkStation.MAIN,
                sessionId = MarkStation.MAIN.sessionFileName,
                latestMessage = com.example.mark2.core.MarkFriendVoice.formatProposalNotificationPreview(
                    title = normalized.title,
                    content = normalized.content
                )
            )
        }
        return normalized
    }

    /**
     * Zero-token deterministic sweep across synced Calendar, Work Schedule, Tasks, and Meal Plan.
     * Queues only high-signal, concrete proposals and delivers them to Chief of Staff Mark.
     */
    fun scanAndQueueProposals(
        context: Context,
        repository: VaultRepository,
        deliverProactively: Boolean = true
    ): List<ProposalItem> {
        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val (nextOffDay, nextOffIso) = repository.resolveNextConcreteOffDay()
        val newlyQueued = mutableListOf<ProposalItem>()

        // 1. Shift collision detector (Today & Tomorrow)
        listOf(today to "Today", tomorrow to "Tomorrow").forEach { (date, label) ->
            val collisions = SituationCompiler.findCollisionsForDate(repository, date)
            val taskCollisions = collisions.filter { it.startsWith("Task '") }
            if (taskCollisions.isNotEmpty()) {
                val (shiftStr, _) = SituationCompiler.resolveShiftForDate(repository, date)
                val dayShort = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
                val draft = ProposalItem(
                    type = "REBALANCE_DAY",
                    title = "Rebalance $label ($dayShort) → $nextOffDay",
                    content = "${taskCollisions.size} task(s) collide with your $shiftStr shift: ${taskCollisions.joinToString(", ")}.",
                    actionLabel = "Move to $nextOffDay",
                    params = mapOf(
                        "date_iso" to date.toString(),
                        "day_short" to dayShort,
                        "target_day" to nextOffDay,
                        "target_iso" to nextOffIso
                    ),
                    dedupeKey = "rebalance_${date}"
                )
                queueProposal(context, repository, draft, deliverProactively)?.let { newlyQueued.add(it) }
            }
        }

        // 2. Repeatedly rolled-over / benched task rescue
        val stuckTasks = repository.activeTasks.value.filter { !it.completed && (it.isBenched || it.rolloverCount >= 2) }
        if (stuckTasks.size >= 2) {
            val draft = ProposalItem(
                type = "REBALANCE_BENCH",
                title = "Clear ${stuckTasks.size} Benched Tasks → $nextOffDay",
                content = "Stuck items: ${stuckTasks.take(3).joinToString(", ") { it.title }}. Schedule them cleanly onto your next off-day ($nextOffDay $nextOffIso)?",
                actionLabel = "Schedule on $nextOffDay",
                params = mapOf(
                    "target_day" to nextOffDay,
                    "target_iso" to nextOffIso
                ),
                dedupeKey = "bench_rescue_$nextOffIso"
            )
            queueProposal(context, repository, draft, deliverProactively)?.let { newlyQueued.add(it) }
        }

        // 3. Pre-off-day / off-day empty meal plan detector
        val (todayShift, _) = SituationCompiler.resolveShiftForDate(repository, today)
        val (tmrwShift, _) = SituationCompiler.resolveShiftForDate(repository, tomorrow)
        val isTodayOff = TemporalCompass.parseShiftMinutes(todayShift) == null
        val isTmrwOff = TemporalCompass.parseShiftMinutes(tmrwShift) == null
        val uncookedMeals = repository.mealPlan.value.lines().count { it.trim().startsWith("- [ ]") }
        if ((isTodayOff || isTmrwOff) && uncookedMeals == 0) {
            val draft = ProposalItem(
                type = "MEAL_PLAN_NUDGE",
                title = "Draft Weekly Meal Plan with Sous Chef",
                content = "Meal_Plan.md has 0 active meals ahead of your off-day window. Have Sous Chef suggest dinners from your live inventory?",
                actionLabel = "Draft Plan",
                params = mapOf("station" to "SOUS_CHEF"),
                dedupeKey = "meal_plan_empty_$nextOffIso"
            )
            queueProposal(context, repository, draft, deliverProactively)?.let { newlyQueued.add(it) }
        }

        return newlyQueued
    }

    /**
     * Deterministically executes an approved proposal in Kotlin (zero LLM guessing).
     */
    suspend fun approveProposal(
        context: Context,
        proposalId: String,
        repository: VaultRepository,
        onLaunchResearch: (String) -> Unit = {}
    ): Pair<Boolean, String> {
        val current = repository.proposals.value
        val target = current.firstOrNull { it.id == proposalId }
            ?: return false to "Proposal not found."
        if (target.status.equals("APPROVED", true)) {
            return true to "Already approved."
        }

        val (ok, msg) = when (target.type.uppercase(Locale.US)) {
            "CRON_JOB" -> {
                val title = target.params["title"].orEmpty().ifBlank { target.title }
                val station = target.params["station"].orEmpty().ifBlank { "MAIN" }
                val scheduleType = target.params["schedule_type"].orEmpty().ifBlank { "DAILY" }
                val timeHhmm = target.params["time_hhmm"].orEmpty().ifBlank { "09:00" }
                val dayOfWeek = target.params["day_of_week"].orEmpty()
                val actionMode = target.params["action_mode"].orEmpty().ifBlank { "STATION_PROMPT" }
                val conditionGate = target.params["condition_gate"].orEmpty().ifBlank { "ALWAYS" }
                val payload = target.params["payload"].orEmpty().ifBlank { target.content }

                val created = MarkCronScheduler.addOrUpdateJob(
                    context = context,
                    title = title,
                    station = station,
                    scheduleType = scheduleType,
                    timeHhmm = timeHhmm,
                    dayOfWeek = dayOfWeek,
                    actionMode = actionMode,
                    conditionGate = conditionGate,
                    payload = payload,
                    createdBy = "mark",
                    workSchedule = repository.workSchedule.value,
                    scheduleOverrides = repository.scheduleOverrides.value
                )
                if (created != null) {
                    repository.recordFileMutation("cron_jobs.json")
                    true to "Activated cron job '${created.title}' (${created.scheduleType} @ ${created.timeHhmm})"
                } else {
                    false to "Cron job limit reached (max 12 active Mark jobs)."
                }
            }

            "REBALANCE_DAY" -> {
                val srcIso = target.params["date_iso"].orEmpty()
                val srcShort = target.params["day_short"].orEmpty()
                val (fallbackOffDay, fallbackOffIso) = repository.resolveNextConcreteOffDay()
                val dstDay = target.params["target_day"].orEmpty().ifBlank { fallbackOffDay }
                val dstIso = target.params["target_iso"].orEmpty().ifBlank { fallbackOffIso }

                var moved = 0
                val updated = repository.activeTasks.value.map { t ->
                    val matchesDay = (srcIso.isNotBlank() && t.scheduledDate == srcIso) ||
                            (srcShort.isNotBlank() && t.assignedDay.equals(srcShort, true))
                    if (!t.completed && !t.isBenched && matchesDay) {
                        moved++
                        t.copy(assignedDay = dstDay, day = dstDay, scheduledDate = dstIso, rolloverCount = 0)
                    } else t
                }
                if (moved > 0) {
                    repository.saveTasks(updated)
                    repository.recordFileMutation("active_tasks.json")
                    true to "Rebalanced $moved task(s) to $dstDay ($dstIso)"
                } else {
                    true to "No remaining colliding tasks to move."
                }
            }

            "REBALANCE_BENCH" -> {
                val (fallbackOffDay, fallbackOffIso) = repository.resolveNextConcreteOffDay()
                val dstDay = target.params["target_day"].orEmpty().ifBlank { fallbackOffDay }
                val dstIso = target.params["target_iso"].orEmpty().ifBlank { fallbackOffIso }

                var moved = 0
                val updated = repository.activeTasks.value.map { t ->
                    if (!t.completed && (t.isBenched || t.rolloverCount >= 2)) {
                        moved++
                        t.copy(isBenched = false, assignedDay = dstDay, day = dstDay, scheduledDate = dstIso, rolloverCount = 0)
                    } else t
                }
                repository.saveTasks(updated)
                repository.recordFileMutation("active_tasks.json")
                true to "Scheduled $moved benched task(s) onto $dstDay ($dstIso)"
            }

            "CALENDAR_EVENT" -> {
                val evTitle = target.params["title"].orEmpty().ifBlank { target.title }
                val evDate = target.params["date"].orEmpty().ifBlank { LocalDate.now().toString() }
                val evTime = target.params["start_time"].orEmpty().ifBlank { "10:00 AM" }
                val evDuration = target.params["duration_minutes"]?.toIntOrNull() ?: 60
                val evLocation = target.params["location"].orEmpty()
                val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
                val saved = repository.addCalendarEvent(
                    event = CalendarEventItem(
                        title = evTitle,
                        date = evDate,
                        startTime = evTime,
                        allDay = evTime.equals("All-day", true),
                        location = evLocation,
                        notes = target.content,
                        created = todayIso
                    ),
                    durationMinutes = evDuration
                )
                repository.recordFileMutation("calendar_events.json")
                val syncTag = if (saved.androidEventId != null) " (synced to ${saved.calendarName})" else ""
                true to "Added '${saved.title}' on ${saved.date} @ ${saved.startTime}$syncTag"
            }

            "PREFERENCE_RULE" -> {
                val ruleText = target.params["rule"].orEmpty().ifBlank { target.content }.trim()
                val prefFile = MarkConfig.PREFERENCES_FILE
                val existing = if (prefFile.exists()) VaultFileStore.readTextSafe(prefFile).trimEnd() else "# Preferences"
                VaultFileStore.atomicWriteText(prefFile, "$existing\n- [Approved Rule] $ruleText\n")
                repository.recordFileMutation("Preferences.md")
                true to "Saved rule to Preferences.md"
            }

            "ODYSSEUS_RESEARCH" -> {
                val topic = target.params["topic"].orEmpty().ifBlank { target.title }
                onLaunchResearch(topic)
                true to "Queued Odysseus research brief: $topic"
            }

            "PROJECT_CLUSTER" -> {
                val topic = target.params["topic"].orEmpty().ifBlank { target.title }
                val related = target.params["related_titles"].orEmpty()
                if (repository.deskPillars.value.size < 3) {
                    repository.addDeskPillar(
                        title = topic.take(40),
                        subtitle = related.ifBlank { "Promoted from 02_Ideas_Goals_Projects cluster" },
                        accentKey = "cyan"
                    )
                    repository.recordFileMutation(MarkConfig.DESK_PILLARS_JSON.name)
                    true to "Promoted '$topic' to a Desk Pillar"
                } else {
                    onLaunchResearch(topic)
                    true to "Desk has 3 active pillars — queued '$topic' for Odysseus research instead"
                }
            }

            "MEAL_PLAN_NUDGE" -> {
                Planner(repository).triggerSousChefMealPlanPrompt()
                true to "Sent meal-plan request to Sous Chef Mark"
            }

            else -> {
                val prefFile = MarkConfig.PREFERENCES_FILE
                val existing = if (prefFile.exists()) VaultFileStore.readTextSafe(prefFile).trimEnd() else "# Preferences"
                VaultFileStore.atomicWriteText(prefFile, "$existing\n- [Approved] ${target.title}: ${target.content}\n")
                repository.recordFileMutation("Preferences.md")
                true to "Approved '${target.title}'"
            }
        }

        if (ok) {
            val updated = current.map {
                if (it.id == proposalId) it.copy(status = "APPROVED") else it
            }
            repository.saveProposals(updated)
            repository.logCrossAppInteraction("MAIN", "Approved proposal: ${target.title}")
        }
        return ok to msg
    }

    fun dismissProposal(proposalId: String, repository: VaultRepository): Pair<Boolean, String> {
        val current = repository.proposals.value
        val target = current.firstOrNull { it.id == proposalId }
            ?: return false to "Proposal not found."
        val cooldown = System.currentTimeMillis() + DISMISS_COOLDOWN_MS
        val updated = current.map {
            if (it.id == proposalId) it.copy(status = "DISMISSED", cooldownUntil = cooldown) else it
        }
        repository.saveProposals(updated)
        return true to "Dismissed '${target.title}' (snoozed 14 days)"
    }

    private fun buildPreviewLines(p: ProposalItem): List<String> = when (p.type.uppercase(Locale.US)) {
        "CRON_JOB" -> listOfNotNull(
            "⏱️ ${p.params["schedule_type"] ?: "DAILY"} @ ${p.params["time_hhmm"] ?: "09:00"} (${p.params["station"] ?: "MAIN"})",
            p.params["condition_gate"]?.takeIf { it.isNotBlank() && it != "ALWAYS" }?.let { "🔒 Gate: $it" },
            p.params["action_mode"]?.takeIf { it.isNotBlank() }?.let { "⚙️ Mode: $it" }
        )
        "CALENDAR_EVENT" -> listOf(
            "📅 ${p.params["date"] ?: "Today"} • ${p.params["start_time"] ?: "10:00 AM"}" +
                    (p.params["location"]?.takeIf { it.isNotBlank() }?.let { " @ $it" } ?: "")
        )
        "REBALANCE_DAY" -> listOf(
            "→ Move colliding tasks on ${p.params["day_short"] ?: p.params["date_iso"]} to ${p.params["target_day"]}"
        )
        "PREFERENCE_RULE" -> listOf(
            "+ Preferences.md: ${(p.params["rule"] ?: p.content).take(90)}"
        )
        else -> emptyList()
    }
}