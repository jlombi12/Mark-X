package com.example.mark2.core

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.mark2.data.InjectedCard
import com.example.mark2.data.ProposalItem
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultListRotator
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.Planner
import com.example.mark2.domain.ProposalEngine
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.StationContextBuilder
import com.example.mark2.domain.TemporalCompass
import com.example.mark2.domain.agent.skills.MarkStationToolFactory
import com.example.mark2.domain.agent.skills.ToolTurnTracker
import com.example.mark2.llm.ContextTier
import com.example.mark2.llm.LlmEngine
import com.example.mark2.worker.SousChefEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.text.SimpleDateFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Date
import java.util.Locale
import java.util.UUID

@Serializable
data class CronJobItem(
    val id: String = "job_${UUID.randomUUID().toString().take(8)}",
    val title: String = "",
    val station: String = "MAIN",                 // MAIN, TASKER, SOUS_CHEF, COACH, ODYSSEUS
    @SerialName("schedule_type") val scheduleType: String = "DAILY", // DAILY, WEEKLY, ONCE, OFF_DAY_MORNING, PRE_SHIFT, POST_SHIFT, PRE_OFF_DAY_EVE
    @SerialName("time_hhmm") val timeHhmm: String = "08:30",         // 24h HH:mm (or offset mins for PRE_SHIFT / POST_SHIFT)
    @SerialName("day_of_week") val dayOfWeek: String = "",           // Mon..Sun for WEEKLY, or YYYY-MM-DD for ONCE
    @SerialName("action_mode") val actionMode: String = "REMINDER_TEXT", // MORNING_BRIEF, MEAL_PREP_CHECK, LIST_ROTATION, PROPOSAL_SCAN, PROPOSAL_PITCH, STATION_PROMPT, REMINDER_TEXT, LLM_PROMPT
    @SerialName("condition_gate") val conditionGate: String = "ALWAYS",  // ALWAYS, ONLY_IF_MEAL_PLAN_EMPTY, ONLY_IF_SHIFT_COLLISION, ONLY_IF_OFF_DAY, ONLY_IF_OFF_DAY_TOMORROW, ONLY_IF_WORKDAY, ONLY_IF_GROCERIES_OPEN, ONLY_IF_AT_ZONE:<Tag>
    val payload: String = "",
    @SerialName("respect_shift_quiet") val respectShiftQuiet: Boolean = true,
    @SerialName("created_by") val createdBy: String = "system",
    val enabled: Boolean = true,
    @SerialName("last_run_at") val lastRunAt: Long = 0L,
    @SerialName("next_run_at") val nextRunAt: Long = 0L,
    @SerialName("last_status") val lastStatus: String = ""
)

object MarkCronScheduler {

    const val ACTION_RUN_CRON = "com.example.mark2.ACTION_RUN_CRON"
    const val KEY_FORCE_JOB_ID = "FORCE_JOB_ID"
    private const val CRON_REQUEST_CODE = 88421
    private const val MAX_SELF_CREATED_JOBS = 12
    private val ioLock = Any()

    private val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
        coerceInputValues = true
        isLenient = true
    }

    fun loadJobs(): List<CronJobItem> = synchronized(ioLock) {
        val file = MarkConfig.CRON_JOBS_JSON
        if (!file.exists()) return emptyList()
        return runCatching {
            val raw = VaultFileStore.readTextSafe(file)
            if (raw.isBlank()) return emptyList()
            val loaded: List<CronJobItem> = json.decodeFromString(raw)
            loaded
        }.getOrDefault(emptyList())
    }

    fun saveJobs(jobs: List<CronJobItem>) = synchronized(ioLock) {
        val file = MarkConfig.CRON_JOBS_JSON
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(json.encodeToString(jobs))
        if (!tmp.renameTo(file)) {
            file.writeText(json.encodeToString(jobs))
            tmp.delete()
        }
    }

    fun ensureDefaultJobsAndArm(
        context: Context,
        workSchedule: Map<String, String> = emptyMap(),
        scheduleOverrides: Map<String, String> = emptyMap()
    ) {
        val existing = loadJobs().toMutableList()
        var changed = false

        val defaults = listOf(
            CronJobItem(
                id = "job_morning_brief",
                title = "Daily Morning Brief",
                station = "MAIN",
                scheduleType = "DAILY",
                timeHhmm = "08:30",
                actionMode = "MORNING_BRIEF",
                conditionGate = "ALWAYS",
                payload = "Send daily morning check-in with shift, synced calendar events, tasks, and chores.",
                respectShiftQuiet = false,
                createdBy = "system",
                enabled = true
            ),
            CronJobItem(
                id = "job_chief_proposal_sweep",
                title = "Chief of Staff Proposal Sweep",
                station = "MAIN",
                scheduleType = "DAILY",
                timeHhmm = "09:15",
                actionMode = "PROPOSAL_SCAN",
                conditionGate = "ALWAYS",
                payload = "Scan shifts, synced calendar collisions, benched tasks, and meal gaps; pitch 1-tap proposals only if actionable.",
                respectShiftQuiet = true,
                createdBy = "system",
                enabled = true
            ),
            CronJobItem(
                id = "job_offday_sous_chef",
                title = "Off-Day Meal & Grocery Check",
                station = "SOUS_CHEF",
                scheduleType = "OFF_DAY_MORNING",
                timeHhmm = "09:30",
                actionMode = "MEAL_PREP_CHECK",
                conditionGate = "ONLY_IF_MEAL_PLAN_EMPTY",
                payload = "Check Meal_Plan.md and inventory, nudge if under 5 planned meals.",
                respectShiftQuiet = true,
                createdBy = "system",
                enabled = true
            ),
            CronJobItem(
                id = "job_nightly_rotation",
                title = "Overnight Vault Rotation & Rollover",
                station = "TASKER",
                scheduleType = "DAILY",
                timeHhmm = "03:30",
                actionMode = "LIST_ROTATION",
                conditionGate = "ALWAYS",
                payload = "Sweep checked lists, sync Android Calendar, run rollover, and arm upcoming reminders.",
                respectShiftQuiet = false,
                createdBy = "system",
                enabled = true
            )
        )

        if (existing.isEmpty()) {
            existing.addAll(defaults)
            changed = true
        } else if (existing.none { it.id == "job_chief_proposal_sweep" }) {
            existing.add(defaults[1])
            changed = true
        }

        val now = System.currentTimeMillis()
        val refreshed = existing.map { job ->
            if (job.enabled && job.nextRunAt <= 0L) {
                changed = true
                job.copy(nextRunAt = computeNextRunMillis(job, now, workSchedule, scheduleOverrides))
            } else job
        }

        if (changed) saveJobs(refreshed)
        armNextAlarm(context, refreshed)
    }

    fun addOrUpdateJob(
        context: Context,
        title: String,
        station: String,
        scheduleType: String,
        timeHhmm: String,
        dayOfWeek: String = "",
        actionMode: String = "REMINDER_TEXT",
        conditionGate: String = "ALWAYS",
        payload: String = "",
        createdBy: String = "mark",
        workSchedule: Map<String, String> = emptyMap(),
        scheduleOverrides: Map<String, String> = emptyMap()
    ): CronJobItem? {
        val current = loadJobs().toMutableList()
        val markCreatedCount = current.count { it.createdBy == "mark" && it.enabled }
        val existingIdx = current.indexOfFirst { it.title.equals(title.trim(), ignoreCase = true) }

        if (existingIdx == -1 && createdBy == "mark" && markCreatedCount >= MAX_SELF_CREATED_JOBS) {
            return null
        }

        val normType = scheduleType.trim().uppercase(Locale.US).ifBlank { "DAILY" }
        val normStation = MarkStation.fromId(station).stationId
        val normTime = normalizeTimeHhmm(timeHhmm, normType)
        val normGate = normalizeGate(conditionGate)
        val now = System.currentTimeMillis()

        val draft = CronJobItem(
            id = if (existingIdx >= 0) current[existingIdx].id else "job_${UUID.randomUUID().toString().take(8)}",
            title = title.trim(),
            station = normStation,
            scheduleType = normType,
            timeHhmm = normTime,
            dayOfWeek = dayOfWeek.trim(),
            actionMode = actionMode.trim().uppercase(Locale.US).ifBlank { "REMINDER_TEXT" },
            conditionGate = normGate,
            payload = payload.trim().ifBlank { title.trim() },
            createdBy = createdBy,
            enabled = true
        )
        val scheduled = draft.copy(
            nextRunAt = computeNextRunMillis(draft, now, workSchedule, scheduleOverrides)
        )

        if (existingIdx >= 0) current[existingIdx] = scheduled else current.add(scheduled)
        saveJobs(current)
        armNextAlarm(context, current)
        return scheduled
    }

    fun deleteJobByQuery(context: Context, query: String): String? {
        val clean = query.trim()
        if (clean.isBlank()) return null
        val current = loadJobs()
        val match = current.firstOrNull {
            it.id.equals(clean, ignoreCase = true) || it.title.contains(clean, ignoreCase = true)
        } ?: return null

        val remaining = current.filterNot { it.id == match.id }
        saveJobs(remaining)
        armNextAlarm(context, remaining)
        return match.title
    }

    fun buildCompactCronSummary(): String {
        val jobs = loadJobs().filter { it.enabled }
        if (jobs.isEmpty()) return "None active"
        val fmt = SimpleDateFormat("EEE h:mm a", Locale.US)
        return jobs.sortedBy { it.nextRunAt }.take(8).joinToString("; ") { j ->
            val nextStr = if (j.nextRunAt > 0L) fmt.format(Date(j.nextRunAt)) else j.timeHhmm
            val gateTag = if (j.conditionGate != "ALWAYS") ", gate=${j.conditionGate}" else ""
            "${j.title} [${j.station}/${j.actionMode} • ${j.scheduleType} @ ${j.timeHhmm}$gateTag, next: $nextStr]"
        }
    }

    fun armNextAlarm(context: Context, jobsInput: List<CronJobItem>? = null) {
        val jobs = (jobsInput ?: loadJobs()).filter { it.enabled && it.nextRunAt > 0L }
        val soonest = jobs.minByOrNull { it.nextRunAt } ?: return

        val alarmManager = context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val intent = Intent(context, MarkCronAlarmReceiver::class.java).apply {
            action = ACTION_RUN_CRON
        }
        val pi = PendingIntent.getBroadcast(
            context,
            CRON_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val triggerAt = soonest.nextRunAt.coerceAtLeast(System.currentTimeMillis() + 5_000L)
        val canExact = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            alarmManager.canScheduleExactAlarms()
        } else true

        if (canExact) {
            alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        } else {
            alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pi)
        }
    }

    fun enqueueImmediateCronExecution(context: Context) {
        val request = OneTimeWorkRequestBuilder<MarkCronWorker>()
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "MarkVIII_CronExecutor",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun toggleJobEnabled(
        context: Context,
        jobId: String,
        workSchedule: Map<String, String> = emptyMap(),
        scheduleOverrides: Map<String, String> = emptyMap()
    ): List<CronJobItem> {
        val now = System.currentTimeMillis()
        val updated = loadJobs().map { job ->
            if (job.id == jobId) {
                val nextEnabled = !job.enabled
                job.copy(
                    enabled = nextEnabled,
                    nextRunAt = if (nextEnabled) computeNextRunMillis(job, now, workSchedule, scheduleOverrides) else 0L
                )
            } else job
        }
        saveJobs(updated)
        armNextAlarm(context, updated)
        return updated
    }

    fun triggerJobNow(context: Context, jobId: String) {
        val data = androidx.work.workDataOf(KEY_FORCE_JOB_ID to jobId)
        val request = OneTimeWorkRequestBuilder<MarkCronWorker>()
            .setInputData(data)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()
        WorkManager.getInstance(context).enqueueUniqueWork(
            "MarkIX_ForceCron_$jobId",
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun computeNextRunMillis(
        job: CronJobItem,
        afterMillis: Long,
        workSchedule: Map<String, String> = emptyMap(),
        scheduleOverrides: Map<String, String> = emptyMap()
    ): Long {
        val zone = ZoneId.systemDefault()
        val nowZdt = java.time.Instant.ofEpochMilli(afterMillis).atZone(zone)
        val targetTime = parseLocalTime(job.timeHhmm)

        return when (job.scheduleType.uppercase(Locale.US)) {
            "ONCE" -> {
                val targetDate = runCatching { LocalDate.parse(job.dayOfWeek.trim()) }.getOrNull()
                    ?: nowZdt.toLocalDate()
                var candidate = LocalDateTime.of(targetDate, targetTime).atZone(zone)
                while (!candidate.isAfter(nowZdt)) {
                    candidate = candidate.plusDays(1)
                }
                candidate.toInstant().toEpochMilli()
            }

            "WEEKLY" -> {
                val desiredDow = parseDayOfWeek(job.dayOfWeek) ?: nowZdt.dayOfWeek
                val date = nowZdt.toLocalDate()
                for (offset in 0L..7L) {
                    val d = date.plusDays(offset)
                    if (d.dayOfWeek == desiredDow) {
                        val candidate = LocalDateTime.of(d, targetTime).atZone(zone)
                        if (candidate.isAfter(nowZdt)) {
                            return candidate.toInstant().toEpochMilli()
                        }
                    }
                }
                LocalDateTime.of(date.plusDays(7), targetTime).atZone(zone).toInstant().toEpochMilli()
            }

            "OFF_DAY_MORNING" -> {
                val baseDate = nowZdt.toLocalDate()
                for (offset in 0L..14L) {
                    val d = baseDate.plusDays(offset)
                    val short = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
                    val shift = scheduleOverrides[d.toString()] ?: workSchedule[short] ?: "Off"
                    val isOff = TemporalCompass.parseShiftMinutes(shift) == null
                    if (isOff) {
                        val candidate = LocalDateTime.of(d, targetTime).atZone(zone)
                        if (candidate.isAfter(nowZdt)) {
                            return candidate.toInstant().toEpochMilli()
                        }
                    }
                }
                LocalDateTime.of(baseDate.plusDays(1), targetTime).atZone(zone).toInstant().toEpochMilli()
            }

            "PRE_OFF_DAY_EVE" -> {
                val baseDate = nowZdt.toLocalDate()
                for (offset in 0L..14L) {
                    val d = baseDate.plusDays(offset)
                    val nextDay = d.plusDays(1)
                    val nextShort = nextDay.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
                    val nextShift = scheduleOverrides[nextDay.toString()] ?: workSchedule[nextShort] ?: "Off"
                    val isNextOff = TemporalCompass.parseShiftMinutes(nextShift) == null
                    if (isNextOff) {
                        val candidate = LocalDateTime.of(d, targetTime).atZone(zone)
                        if (candidate.isAfter(nowZdt)) {
                            return candidate.toInstant().toEpochMilli()
                        }
                    }
                }
                LocalDateTime.of(baseDate.plusDays(1), targetTime).atZone(zone).toInstant().toEpochMilli()
            }

            "PRE_SHIFT" -> {
                val offsetMins = job.timeHhmm.toIntOrNull()?.coerceIn(15, 240) ?: 90
                val baseDate = nowZdt.toLocalDate()
                for (offset in 0L..14L) {
                    val d = baseDate.plusDays(offset)
                    val short = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
                    val shift = scheduleOverrides[d.toString()] ?: workSchedule[short] ?: "Off"
                    val win = TemporalCompass.parseShiftMinutes(shift)
                    if (win != null) {
                        val triggerMin = (win.first - offsetMins).coerceAtLeast(0)
                        val t = LocalTime.of(triggerMin / 60, triggerMin % 60)
                        val candidate = LocalDateTime.of(d, t).atZone(zone)
                        if (candidate.isAfter(nowZdt)) {
                            return candidate.toInstant().toEpochMilli()
                        }
                    }
                }
                LocalDateTime.of(baseDate.plusDays(1), LocalTime.of(9, 0)).atZone(zone).toInstant().toEpochMilli()
            }

            "POST_SHIFT" -> {
                val offsetMins = job.timeHhmm.toIntOrNull()?.coerceIn(10, 180) ?: 30
                val baseDate = nowZdt.toLocalDate()
                // Start at -1 so an active overnight shift (e.g. 12pm-1am) catches tonight's shift-end
                for (offset in -1L..14L) {
                    val d = baseDate.plusDays(offset)
                    val short = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
                    val shift = scheduleOverrides[d.toString()] ?: workSchedule[short] ?: "Off"
                    val win = TemporalCompass.parseShiftMinutes(shift)
                    if (win != null) {
                        val wrapsNextDay = win.second <= win.first
                        val totalEndMin = if (wrapsNextDay) win.second + 1440 else win.second
                        val triggerTotalMin = totalEndMin + offsetMins
                        val extraDays = (triggerTotalMin / 1440).toLong()
                        val modMin = triggerTotalMin % 1440
                        val t = LocalTime.of(modMin / 60, modMin % 60)
                        val candidate = LocalDateTime.of(d.plusDays(extraDays), t).atZone(zone)
                        if (candidate.isAfter(nowZdt)) {
                            return candidate.toInstant().toEpochMilli()
                        }
                    }
                }
                LocalDateTime.of(baseDate.plusDays(1), LocalTime.of(22, 0)).atZone(zone).toInstant().toEpochMilli()
            }

            else -> { // DAILY
                var candidate = LocalDateTime.of(nowZdt.toLocalDate(), targetTime).atZone(zone)
                if (!candidate.isAfter(nowZdt)) {
                    candidate = candidate.plusDays(1)
                }
                candidate.toInstant().toEpochMilli()
            }
        }
    }

    private fun normalizeGate(raw: String): String {
        val clean = raw.trim()
        if (clean.isBlank()) return "ALWAYS"
        if (clean.startsWith("ONLY_IF_AT_ZONE:", ignoreCase = true)) {
            return "ONLY_IF_AT_ZONE:${clean.substringAfter(":").trim()}"
        }
        return clean.uppercase(Locale.US)
    }

    private fun normalizeTimeHhmm(raw: String, scheduleType: String): String {
        val clean = raw.trim().lowercase(Locale.US)
        if (scheduleType == "PRE_SHIFT" || scheduleType == "POST_SHIFT") {
            val digits = Regex("""\d{1,3}""").find(clean)?.value
            if (!digits.isNullOrBlank()) return digits
        }
        if (clean.matches(Regex("""^\d{1,3}$"""))) return clean
        val amPmMatch = Regex("""^(\d{1,2})(?::(\d{2}))?\s*(am|pm)$""").find(clean)
        if (amPmMatch != null) {
            var h = amPmMatch.groupValues[1].toIntOrNull() ?: 8
            val m = amPmMatch.groupValues[2].toIntOrNull() ?: 0
            val mer = amPmMatch.groupValues[3]
            if (mer == "pm" && h < 12) h += 12
            if (mer == "am" && h == 12) h = 0
            return String.format(Locale.US, "%02d:%02d", h.coerceIn(0, 23), m.coerceIn(0, 59))
        }
        val t = parseLocalTime(clean)
        return String.format(Locale.US, "%02d:%02d", t.hour, t.minute)
    }

    private fun parseLocalTime(raw: String): LocalTime {
        val parts = raw.trim().split(":")
        val h = parts.getOrNull(0)?.toIntOrNull()?.coerceIn(0, 23) ?: 8
        val m = parts.getOrNull(1)?.toIntOrNull()?.coerceIn(0, 59) ?: 30
        return LocalTime.of(h, m)
    }

    private fun parseDayOfWeek(raw: String): DayOfWeek? = when (raw.trim().take(3).lowercase(Locale.US)) {
        "mon" -> DayOfWeek.MONDAY
        "tue" -> DayOfWeek.TUESDAY
        "wed" -> DayOfWeek.WEDNESDAY
        "thu" -> DayOfWeek.THURSDAY
        "fri" -> DayOfWeek.FRIDAY
        "sat" -> DayOfWeek.SATURDAY
        "sun" -> DayOfWeek.SUNDAY
        else -> null
    }
}

class MarkCronBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        when (action) {
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_TIME_CHANGED,
            Intent.ACTION_TIMEZONE_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED -> {
                MarkCronScheduler.ensureDefaultJobsAndArm(context)
            }
        }
    }
}

class MarkCronAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action == MarkCronScheduler.ACTION_RUN_CRON) {
            MarkCronScheduler.enqueueImmediateCronExecution(context)
        }
    }
}

class MarkCronWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val repository = VaultRepository.getInstance(applicationContext)
        repository.awaitInitialized()
        repository.syncAndroidCalendar(daysBack = 1, daysAhead = 30)
        runCatching {
            Planner(repository).autoApproveExpiredProposals()
            repository.refreshHorizonRadar(notifyNewMilestones = true)
        }

        val workSchedule = repository.workSchedule.value
        val overrides = repository.scheduleOverrides.value
        val now = System.currentTimeMillis()
        val graceWindowMs = 2L * 60L * 1000L

        val jobs = MarkCronScheduler.loadJobs().toMutableList()
        if (jobs.isEmpty()) {
            MarkCronScheduler.ensureDefaultJobsAndArm(applicationContext, workSchedule, overrides)
            return@withContext Result.success()
        }

        val forcedJobId = inputData.getString(MarkCronScheduler.KEY_FORCE_JOB_ID)
        if (!forcedJobId.isNullOrBlank()) {
            val idx = jobs.indexOfFirst { it.id == forcedJobId }
            if (idx >= 0) {
                val target = jobs[idx]
                val statusMsg = runCatching {
                    executeCronJob(target, repository, workSchedule, overrides, isManualForce = true)
                }.getOrElse { "Error: ${it.message?.take(48)}" }
                jobs[idx] = target.copy(lastRunAt = now, lastStatus = statusMsg)
                MarkCronScheduler.saveJobs(jobs)
            }
            return@withContext Result.success()
        }

        val snap = TemporalCompass.evaluateNow(applicationContext, workSchedule, overrides)
        var mutated = false

        for (i in jobs.indices) {
            val job = jobs[i]
            if (!job.enabled || job.nextRunAt <= 0L) continue
            if (job.nextRunAt > now + graceWindowMs) continue
            if (job.lastRunAt > 0L && (now - job.lastRunAt) < 5L * 60L * 1000L) continue

            val quietBlocked = job.respectShiftQuiet && snap.phaseName == "ACTIVE_BLOCK"
            val statusResult = if (quietBlocked) {
                "Skipped (shift quiet)"
            } else {
                val (gatePassed, gateReason) = evaluateConditionGate(job.conditionGate, repository, snap)
                if (!gatePassed) {
                    "Skipped ($gateReason)"
                } else {
                    runCatching {
                        executeCronJob(job, repository, workSchedule, overrides, isManualForce = false)
                    }.getOrElse {
                        it.printStackTrace()
                        "Error: ${it.message?.take(48)}"
                    }
                }
            }

            mutated = true
            jobs[i] = if (job.scheduleType.equals("ONCE", ignoreCase = true)) {
                job.copy(enabled = false, lastRunAt = now, nextRunAt = 0L, lastStatus = statusResult)
            } else {
                job.copy(
                    lastRunAt = now,
                    nextRunAt = MarkCronScheduler.computeNextRunMillis(job, now + 60_000L, workSchedule, overrides),
                    lastStatus = statusResult
                )
            }
        }

        if (mutated) {
            MarkCronScheduler.saveJobs(jobs)
        }
        MarkCronScheduler.armNextAlarm(applicationContext, jobs)
        Result.success()
    }

    /**
     * Zero-token Kotlin condition gatekeeper: stops unnecessary AI wakes and noisy pings.
     */
    private fun evaluateConditionGate(
        gate: String,
        repository: VaultRepository,
        compassSnap: Any
    ): Pair<Boolean, String> {
        val clean = gate.trim()
        if (clean.isBlank() || clean.equals("ALWAYS", ignoreCase = true)) return true to ""

        val today = LocalDate.now()
        val tomorrow = today.plusDays(1)
        val (todayShift, _) = SituationCompiler.resolveShiftForDate(repository, today)
        val (tmrwShift, _) = SituationCompiler.resolveShiftForDate(repository, tomorrow)
        val isTodayOff = TemporalCompass.parseShiftMinutes(todayShift) == null
        val isTmrwOff = TemporalCompass.parseShiftMinutes(tmrwShift) == null

        if (clean.startsWith("ONLY_IF_AT_ZONE:", ignoreCase = true)) {
            val wantedZone = clean.substringAfter(":").trim()
            val atZone = wantedZone.isNotBlank() && compassSnap.toString().contains(wantedZone, ignoreCase = true)
            return if (atZone) true to "" else false to "not at zone $wantedZone"
        }

        return when (clean.uppercase(Locale.US)) {
            "ONLY_IF_MEAL_PLAN_EMPTY" -> {
                val uncooked = repository.mealPlan.value.lines().count { it.trim().startsWith("- [ ]") }
                if (uncooked < 3) true to "" else false to "meal plan has $uncooked meals"
            }
            "ONLY_IF_SHIFT_COLLISION" -> {
                val hits = SituationCompiler.findCollisionsForDate(repository, today) +
                        SituationCompiler.findCollisionsForDate(repository, tomorrow)
                if (hits.isNotEmpty()) true to "" else false to "no shift collisions"
            }
            "ONLY_IF_OFF_DAY" -> if (isTodayOff) true to "" else false to "workday today"
            "ONLY_IF_OFF_DAY_TOMORROW" -> if (isTmrwOff) true to "" else false to "workday tomorrow"
            "ONLY_IF_WORKDAY" -> if (!isTodayOff) true to "" else false to "off-day today"
            "ONLY_IF_GROCERIES_OPEN" -> {
                val open = repository.groceries.value.count { !it.checked }
                if (open > 0) true to "" else false to "grocery list empty"
            }
            else -> true to ""
        }
    }

    private suspend fun executeCronJob(
        job: CronJobItem,
        repository: VaultRepository,
        workSchedule: Map<String, String>,
        overrides: Map<String, String>,
        isManualForce: Boolean
    ): String {
        val station = MarkStation.fromId(job.station)
        val today = LocalDate.now()
        val todayIso = today.toString()
        val todayShort = today.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)

        return when (job.actionMode.uppercase(Locale.US)) {
            "LIST_ROTATION" -> {
                // Promote durable active memories BEFORE nightly rotation/pruning
                runCatching { com.example.mark2.domain.CoreMemoryManager.promoteDurableActiveMemories(repository) }
                VaultListRotator.runFullSweep(forceClearChecked = false)
                val planner = Planner(repository)
                planner.runDailyOdysseusRollover()
                repository.syncAndroidCalendar(daysBack = 1, daysAhead = 30)
                repository.refreshHorizonRadar(notifyNewMilestones = true)
                runCatching {
                    com.example.mark2.domain.CoachTelemetryAggregator.refresh(repository, today)
                    planner.compileStationSitreps(today)
                }
                MarkReminderScheduler.scheduleAlertsForUpcomingItems(
                    context = applicationContext,
                    tasks = repository.activeTasks.value,
                    events = repository.getUpcomingMergedEvents(7)
                )
                "Ran rotation, telemetry, sitreps + 30d radar sync"
            }

            "PROPOSAL_SCAN" -> {
                val created = ProposalEngine.scanAndQueueProposals(
                    context = applicationContext,
                    repository = repository,
                    deliverProactively = true
                )
                if (created.isNotEmpty()) {
                    "Pitched ${created.size} proposal(s)"
                } else {
                    if (isManualForce) {
                        val clearMsg = "Chief of Staff sweep complete — no shift collisions, stuck backlogs, or meal-plan gaps detected."
                        repository.appendAiProactiveMessage(MarkStation.MAIN.sessionFileName, clearMsg, MarkStation.MAIN.title)
                    }
                    "Board clear (0 proposals)"
                }
            }

            "PROPOSAL_PITCH" -> {
                val prop = ProposalItem(
                    type = "PREFERENCE_RULE",
                    title = job.title,
                    content = job.payload.ifBlank { job.title },
                    actionLabel = "Approve",
                    dedupeKey = "cron_pitch_${job.id}_$todayIso"
                )
                val queued = ProposalEngine.queueProposal(
                    context = applicationContext,
                    repository = repository,
                    proposal = prop,
                    deliverProactively = true,
                    bypassCooldown = isManualForce
                )
                if (queued != null) "Pitched proposal card" else "Proposal already active/snoozed"
            }

            "MORNING_BRIEF" -> {
                VaultListRotator.runFullSweep(forceClearChecked = false)
                val planner = Planner(repository)
                planner.runDailyOdysseusRollover()
                runCatching {
                    com.example.mark2.domain.CoachTelemetryAggregator.refresh(repository, today)
                    planner.compileStationSitreps(today)
                    SituationCompiler.compileAndSaveTodayBoardManifest(repository, today)
                }

                val rawBriefCard = SituationCompiler.buildDailyBriefCard(repository, today)
                val isOff = TemporalCompass.parseShiftMinutes(rawBriefCard.shiftText) == null
                val filteredChores = repository.chores.value
                    .filter {
                        planner.isChoreDueForDay(
                            chore = it,
                            dayShort = todayShort,
                            dateIso = todayIso,
                            isTargetToday = true,
                            isTargetOffDay = isOff
                        )
                    }
                    .map { it.title }
                val briefCard = rawBriefCard.copy(chores = filteredChores)

                val prefs = repository.preferences.value
                val todayEvents = repository.getMergedEventsForDate(todayIso)
                    .filterNot {
                        SituationCompiler.isWorkShiftEvent(
                            calendarId = it.calendarId,
                            title = it.title,
                            preferences = prefs
                        )
                    }
                val todayTaskCount = repository.activeTasks.value
                    .filter { !it.completed && !it.isBenched }
                    .count { it.scheduledDate == todayIso || (it.scheduledDate.isBlank() && it.assignedDay.equals(todayShort, true)) }

                val briefText = if (LlmEngine.isChatModelLoaded) {
                    runCatching { planner.generateMorningRoutine() }
                        .getOrNull()
                        ?.takeIf { it.isNotBlank() && !it.contains("Model offline", true) }
                } else null

                val finalMessage = briefText ?: buildString {
                    append("Good morning ($todayShort")
                    append(if (isOff) " — Off Day" else " — Shift: ${briefCard.shiftText}")
                    append("). ")
                    val evCount = todayEvents.size
                    val choreCount = briefCard.chores.size
                    if (evCount == 0 && todayTaskCount == 0 && choreCount == 0) {
                        append("Your board is clear today.")
                    } else {
                        val evLabel = if (evCount == 1) "calendar event" else "calendar events"
                        val taskLabel = if (todayTaskCount == 1) "task" else "tasks"
                        val choreLabel = if (choreCount == 1) "chore" else "chores"
                        append("Verified brief attached: $evCount $evLabel • $todayTaskCount $taskLabel • $choreCount $choreLabel.")
                    }
                }

                repository.appendAiProactiveMessage(
                    sessionId = station.sessionFileName,
                    markText = finalMessage,
                    title = station.title,
                    injectedCards = listOf(briefCard)
                )
                MarkNotificationHelper.notifyAgentMessage(
                    context = applicationContext,
                    station = station,
                    sessionId = station.sessionFileName,
                    latestMessage = finalMessage,
                    isTimeSensitive = true
                )
                "Sent verified morning brief"
            }

            "MEAL_PREP_CHECK" -> {
                val totalPlanned = repository.mealPlan.value.lines().count { it.trim().startsWith("- [ ]") }

                if (totalPlanned < 5 || isManualForce) {
                    val countPhrase = when (totalPlanned) {
                        0 -> "no meals planned yet"
                        1 -> "only 1 meal planned"
                        else -> "$totalPlanned meals planned"
                    }
                    val nudge = "Off-day kitchen check: you have $countPhrase in Meal_Plan.md. Reply here if you want dinner ideas from your inventory so we can stage the grocery list."
                    repository.appendAiProactiveMessage(
                        sessionId = MarkStation.SOUS_CHEF.sessionFileName,
                        markText = nudge,
                        title = MarkStation.SOUS_CHEF.title
                    )
                    MarkNotificationHelper.notifyAgentMessage(
                        context = applicationContext,
                        station = MarkStation.SOUS_CHEF,
                        sessionId = MarkStation.SOUS_CHEF.sessionFileName,
                        latestMessage = nudge
                    )
                    "Sent Sous Chef nudge ($totalPlanned meals)"
                } else {
                    "Skipped (already at $totalPlanned meals)"
                }
            }

            "STATION_PROMPT", "LLM_PROMPT" -> {
                val situation = SituationCompiler.compileForStation(station, repository, today)
                val tracker = ToolTurnTracker(station)
                val tools = MarkStationToolFactory.buildToolsForStation(
                    context = applicationContext,
                    station = station,
                    repository = repository,
                    tracker = tracker,
                    pointerIndex = situation.pointerIndex
                )
                val sysPrefix = StationContextBuilder.buildStaticPrefixForStation(station)
                val liveTail = StationContextBuilder.buildLiveContextTailForStation(
                    context = applicationContext,
                    station = station,
                    repository = repository,
                    userMessage = job.payload,
                    compiledSituation = situation,
                    includeCoreMemory = false,
                    contextTier = ContextTier.TIER_1_MECHANICAL_WORKER
                )

                val fallbackText = MarkReminderScheduler.formatFiredReminderText(job.title, job.payload)
                val reply = if (LlmEngine.isChatModelLoaded) {
                    runCatching {
                        LlmEngine.sanitizeVisibleOutput(
                            LlmEngine.generateChat(
                                prompt = "$liveTail\n\n[SCHEDULED AUTOMATION: ${job.title}]\n${job.payload}",
                                systemInstruction = sysPrefix,
                                enableThinking = (station != MarkStation.MAIN),
                                tools = tools
                            )
                        )
                    }.getOrDefault(fallbackText)
                } else {
                    "$fallbackText (Model offline — open Mark to run live)"
                }

                repository.appendAiProactiveMessage(
                    sessionId = station.sessionFileName,
                    markText = reply,
                    title = station.title,
                    injectedCards = tracker.injectedCards
                )
                MarkNotificationHelper.notifyAgentMessage(
                    context = applicationContext,
                    station = station,
                    sessionId = station.sessionFileName,
                    latestMessage = reply
                )
                if (LlmEngine.isChatModelLoaded) "Ran station prompt (${tracker.toolTraces.size} tools)" else "Sent offline fallback"
            }

            else -> { // REMINDER_TEXT
                val text = MarkReminderScheduler.formatFiredReminderText(job.title, job.payload)
                repository.appendAiProactiveMessage(station.sessionFileName, text, station.title)
                MarkNotificationHelper.notifyAgentMessage(
                    context = applicationContext,
                    station = station,
                    sessionId = station.sessionFileName,
                    latestMessage = text,
                    isTimeSensitive = true
                )
                "Sent reminder"
            }
        }
    }
}