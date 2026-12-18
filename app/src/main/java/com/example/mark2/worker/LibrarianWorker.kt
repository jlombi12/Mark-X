package com.example.mark2.worker

import android.content.Context
import android.os.PowerManager
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.synapse.SynapseDatabase
import com.example.mark2.data.synapse.VaultIndexer
import com.example.mark2.domain.ActivityLogStore
import com.example.mark2.domain.Planner
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.RuntimeHygieneMonitor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class LibrarianWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    companion object {
        private const val TAG = "LibrarianWorker"
        const val WORK_NAME = "LibrarianBackgroundSweep"
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        RuntimeHygieneMonitor.refreshThermalState(applicationContext)
        if (RuntimeHygieneMonitor.shouldPauseBackgroundJobs() || RuntimeHygieneMonitor.shouldDeferNonInteractive() || LlmEngine.isForegroundRequested()) {
            Log.i(TAG, "Skipping background sweep due to active foreground request or thermal/memory backoff.")
            return@withContext Result.retry()
        }

        val powerManager = applicationContext.getSystemService(Context.POWER_SERVICE) as PowerManager
        val wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Mark2::BackgroundBrainWakeLock")
        wakeLock.acquire(10 * 60 * 1000L) // 10 minutes timeout

        try {
            val repository = VaultRepository.getInstance(applicationContext)
            repository.awaitInitialized()

            // 1. Respect Battery / Performance Mode: Only run background sweeps in QUALITY mode (Tablet)
            if (repository.preferences.value.powerMode == "PERFORMANCE") {
                Log.d(TAG, "Device is in PERFORMANCE mode. Skipping background sweep to preserve battery.")
                return@withContext Result.success()
            }

            if (MarkConfig.LOCK_FILE.exists()) {
                val lastModified = MarkConfig.LOCK_FILE.lastModified()
                if (System.currentTimeMillis() - lastModified > 5 * 60 * 1000) {
                    MarkConfig.LOCK_FILE.delete()
                } else {
                    Log.d(TAG, "Vault locked by another device. Skipping sweep.")
                    return@withContext Result.success()
                }
            }

            acquireLock()
            val wasAlreadyLoaded = LlmEngine.isChatModelLoaded

            try {
                val prefEmbed = repository.preferences.value.embedModel
                LlmEngine.loadModels(applicationContext, embedModelName = prefEmbed)

                // 2. Sync Synapse Vector Index across 00_Inbox..05_Work
                val db = SynapseDatabase.getDatabase(applicationContext)
                VaultIndexer(db).syncVaultIndex()

                if (RuntimeHygieneMonitor.shouldPauseBackgroundJobs() || LlmEngine.isForegroundRequested()) {
                    Log.i(TAG, "Yielding LibrarianWorker after index sync due to foreground/thermal priority.")
                    return@withContext Result.retry()
                }

                // 3. Evaluate any "auto" task weights, route unfiled inbox notes, detect project clusters & generate Sparks
                val snapshotId = ActivityLogStore.captureSnapshot(
                    listOf(MarkConfig.ACTIVE_TASKS_JSON, MarkConfig.SPARKS_JSON, MarkConfig.PROPOSALS_JSON)
                )
                val planner = Planner(repository)
                planner.evaluatePendingAutoWeights()
                planner.runDailyOdysseusRollover()
                planner.generateSynapseSparks(db)
                val routedCount = com.example.mark2.domain.LibrarianRouter.sweepInboxAndDetectClusters(repository)

                ActivityLogStore.recordActivity(
                    station = "LIBRARIAN",
                    action = "background_sweep",
                    summary = "Synced Synapse index, refreshed weights/sparks, and processed $routedCount Librarian routing action(s)",
                    affectedFiles = listOf(MarkConfig.ACTIVE_TASKS_JSON.name, MarkConfig.SPARKS_JSON.name),
                    undoSnapshotId = snapshotId
                )

            } catch (e: Exception) {
                Log.e(TAG, "LibrarianWorker error: ${e.message}", e)
                return@withContext Result.failure()
            } finally {
                if (!wasAlreadyLoaded) {
                    LlmEngine.unloadModels()
                }
                releaseLock()
            }

            return@withContext Result.success()
        } finally {
            if (wakeLock.isHeld) {
                wakeLock.release()
            }
        }
    }

    private fun acquireLock() {
        val timestamp = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.getDefault()).format(Calendar.getInstance().time)
        MarkConfig.LOCK_FILE.writeText(timestamp)
    }

    private fun releaseLock() {
        if (MarkConfig.LOCK_FILE.exists()) {
            MarkConfig.LOCK_FILE.delete()
        }
    }
}
