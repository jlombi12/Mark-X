package com.example.mark2.domain

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.MarkReminderScheduler
import com.example.mark2.data.VaultListRotator
import com.example.mark2.data.VaultRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * SleepTimeWorker: Background safety-net worker for DocumentGatekeeper OCR pre-warming,
 * Vault list rotation, reminder alarm syncing, and keeping the cron_jobs.json alarm chain armed.
 */
class SleepTimeWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        return@withContext try {
            MarkConfig.VAULT_ROOT.apply { mkdirs() }

            val repository = VaultRepository.getInstance(applicationContext)
            repository.awaitInitialized()

            // 1. Muse Short-Term -> Long-Term Memory Promotion in cooperative single-item micro-batches
            com.example.mark2.llm.RuntimeHygieneMonitor.refreshThermalState(applicationContext)
            if (!com.example.mark2.llm.LlmEngine.isForegroundRequested() &&
                !com.example.mark2.llm.RuntimeHygieneMonitor.shouldPauseBackgroundJobs()
            ) {
                runCatching {
                    CoreMemoryManager.promoteDurableActiveMemories(
                        repository = repository,
                        isBackground = true
                    )
                }
            }

            // 2. Deterministic list rotation sweep (tasks, groceries, meals, inventory, past events)
            VaultListRotator.runFullSweep(forceClearChecked = false)

            // 3. Auto-approve expired 24h task slot proposals & scan 30-day Horizon Radar
            if (!com.example.mark2.llm.LlmEngine.isForegroundRequested() &&
                !com.example.mark2.llm.RuntimeHygieneMonitor.shouldPauseBackgroundJobs()
            ) {
                runCatching {
                    Planner(repository).autoApproveExpiredProposals()
                    val isQuietSleepWindow = SchedulePhaseResolver.resolveCurrentPhase(
                        workSchedule = repository.effectiveWorkSchedule(),
                        scheduleOverrides = repository.effectiveScheduleOverrides()
                    ).phase == DayPhase.SLEEP_WINDOW
                    repository.refreshHorizonRadar(notifyNewMilestones = !isQuietSleepWindow)
                }
            }

            // 4. Re-arm exact alarms for timed reminders & cron_jobs.json
            syncAlarmsAndCronChain(applicationContext, repository)

            Result.success()
        } catch (e: Exception) {
            e.printStackTrace()
            Result.retry()
        }
    }

    private fun syncAlarmsAndCronChain(context: Context, repository: VaultRepository) {
        MarkReminderScheduler.scheduleAlertsForUpcomingItems(
            context = context,
            tasks = repository.activeTasks.value,
            events = repository.calendarEvents.value
        )

        MarkCronScheduler.ensureDefaultJobsAndArm(
            context = context,
            workSchedule = repository.workSchedule.value,
            scheduleOverrides = repository.scheduleOverrides.value
        )
    }


    companion object {
        private const val PERIODIC_WORK_NAME = "MarkVII_SleepTimeCompute_Periodic"
        private const val IMMEDIATE_WORK_NAME = "MarkVII_SleepTimeCompute_Immediate"

        fun scheduleIdleCompute(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.NOT_REQUIRED)
                .build()

            val periodicRequest = PeriodicWorkRequestBuilder<SleepTimeWorker>(1, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                PERIODIC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                periodicRequest
            )
        }

        fun triggerImmediatePass(context: Context) {
            val oneTime = OneTimeWorkRequestBuilder<SleepTimeWorker>().build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                IMMEDIATE_WORK_NAME,
                androidx.work.ExistingWorkPolicy.REPLACE,
                oneTime
            )
        }
    }
}