package com.example.mark2.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.llm.LlmEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/**
 * Overnight charging + unmetered Wi-Fi WorkManager worker for Odysseus 2.0.
 * Promotes itself to a silent low-importance DATA_SYNC foreground service so
 * checkpointed single-source reporter runs complete reliably while the user sleeps.
 */
class OdysseusNightlyWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val repository = VaultRepository.getInstance(applicationContext)
        repository.awaitInitialized()

        // Hard gates: respect Offline Hard-Gate, thermal/memory hygiene backoff, and loaded chat model
        com.example.mark2.llm.RuntimeHygieneMonitor.refreshThermalState(applicationContext)
        if (com.example.mark2.llm.RuntimeHygieneMonitor.shouldPauseBackgroundJobs() ||
            com.example.mark2.llm.RuntimeHygieneMonitor.shouldDeferNonInteractive() ||
            LlmEngine.isForegroundRequested()
        ) {
            Log.i(TAG, "Deferring nightly Odysseus run due to thermal/memory backoff or foreground activity.")
            return@withContext Result.retry()
        }
        if (repository.preferences.value.offlineHardGate || !repository.preferences.value.allowWebLookup) {
            Log.i(TAG, "Skipping nightly research run: web lookup disabled or local-only lock enabled.")
            return@withContext Result.success()
        }
        if (!LlmEngine.isChatModelLoaded) {
            Log.i(TAG, "Skipping nightly Odysseus run: Chat model is not loaded.")
            return@withContext Result.success()
        }

        // Promote to foreground DATA_SYNC service with silent low-importance notification
        runCatching {
            setForeground(createForegroundInfo())
        }.onFailure { e ->
            Log.w(TAG, "Foreground promotion skipped/failed: ${e.message}")
        }

        return@withContext try {
            val savedFile = OdysseusEngine.runBriefPipeline(
                context = applicationContext,
                repository = repository,
                spec = null,
                isBackground = true
            )
            if (savedFile != null) {
                Log.i(TAG, "Nightly Odysseus brief completed: ${savedFile.name}")
                Result.success()
            } else if (LlmEngine.isForegroundRequested()) {
                Log.i(TAG, "Nightly Odysseus yielded to foreground request; checkpoint saved for resume.")
                Result.retry()
            } else {
                Result.success()
            }
        } catch (ce: CancellationException) {
            Log.i(TAG, "Nightly Odysseus worker cancelled; checkpoint preserved.")
            throw ce
        } catch (t: Throwable) {
            Log.e(TAG, "Nightly Odysseus worker failed safely: ${t.message}", t)
            Result.success()
        }
    }

    private fun createForegroundInfo(): ForegroundInfo {
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Odysseus Overnight Research",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Silent progress indicator while Odysseus compiles overnight research briefs."
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_popup_sync)
            .setContentTitle("Odysseus researching...")
            .setContentText("Compiling grounded overnight brief on unmetered Wi-Fi.")
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOngoing(true)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(NOTIFICATION_ID, notification)
        }
    }

    companion object {
        private const val TAG = "OdysseusNightlyWorker"
        private const val WORK_NAME = "MarkX_OdysseusNightlyBrief"
        private const val CHANNEL_ID = "mark_odysseus_sync"
        private const val NOTIFICATION_ID = 47219

        /**
         * Registers the periodic charging + unmetered overnight Odysseus research window.
         * Never executes immediately on cold launch; targets the next ~02:00 AM local window.
         */
        fun scheduleNightlyBrief(context: Context) {
            val now = LocalDateTime.now()
            var target = now.toLocalDate().atTime(2, 0)
            if (!target.isAfter(now.plusMinutes(15))) {
                target = target.plusDays(1)
            }
            val initialDelayMins = Duration.between(now, target).toMinutes().coerceAtLeast(15L)

            val constraints = Constraints.Builder()
                .setRequiresCharging(true)
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .build()

            val request = PeriodicWorkRequestBuilder<OdysseusNightlyWorker>(
                24, TimeUnit.HOURS,
                4, TimeUnit.HOURS
            )
                .setInitialDelay(initialDelayMins, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request
            )
        }
    }
}
