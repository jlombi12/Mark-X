package com.example.mark2.ui

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkCronScheduler
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.domain.CaptureRouter
import com.example.mark2.domain.GeofenceArrivalEngine
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.ModelEngineState
import com.example.mark2.llm.RuntimeHygieneMonitor
import com.example.mark2.ui.dashboard.DashboardScreen
import com.example.mark2.worker.LibrarianWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private lateinit var vaultRepository: VaultRepository
    private lateinit var captureRouter: CaptureRouter
    private var storageInitialized = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        // Default to zero-friction app-private storage so new users can start immediately.
        MarkConfig.init(applicationContext)
        VaultStorageManager.init(applicationContext)

        vaultRepository = VaultRepository.getInstance(applicationContext)
        captureRouter = CaptureRouter(vaultRepository)
        storageInitialized = true

        handleIntent(intent)

        // Silent idempotent warm-up on a background thread (deduped with MarkApplication.onCreate),
        // skipping quarantined models that crashed natively during a previous init.
        lifecycleScope.launch {
            vaultRepository.awaitInitialized()
            VaultStorageManager.isLoaded.first { it }
            val preferredChatModel = VaultStorageManager.selectedChatModelName.value ?: MarkConfig.DEFAULT_CHAT_MODEL
            val hasModel = LlmEngine.refreshEngineStateFromDisk(applicationContext, preferredChatModel)
            if (hasModel &&
                LlmEngine.engineState.value != ModelEngineState.ERROR &&
                !LlmEngine.isModelQuarantined(applicationContext, preferredChatModel)
            ) {
                LlmEngine.warmUpIfIdle(
                    applicationContext,
                    chatModelName = preferredChatModel,
                    embedModelName = MarkConfig.UNIVERSAL_EMBED_MODEL
                )
            }
        }

        // Schedule background LibrarianWorker periodic sweep (only executes in QUALITY mode)
        val librarianRequest = PeriodicWorkRequestBuilder<LibrarianWorker>(3, TimeUnit.HOURS).build()
        WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            LibrarianWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            librarianRequest
        )
        // Schedule WorkManager periodic safety net for cron jobs & geofence arrival triggers
        MarkCronScheduler.schedulePeriodicSafetyNet(applicationContext)

        setContent {
            MaterialTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    DashboardScreen(
                        repository = vaultRepository,
                        captureRouter = captureRouter
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        MarkNotificationHelper.setAppInForeground(true)
        RuntimeHygieneMonitor.onForegroundResumed(applicationContext)
        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                vaultRepository.awaitInitialized()
                runCatching {
                    GeofenceArrivalEngine.checkAndDeliverArrivals(applicationContext, vaultRepository)
                }
            }
        }
        if (!storageInitialized) {
            storageInitialized = true
            vaultRepository.onStoragePermissionGranted()
        }
            lifecycleScope.launch {
                vaultRepository.awaitInitialized()
                VaultStorageManager.isLoaded.first { it }
                val preferredChatModel = VaultStorageManager.selectedChatModelName.value ?: MarkConfig.DEFAULT_CHAT_MODEL
                val hasModel = LlmEngine.refreshEngineStateFromDisk(applicationContext, preferredChatModel)
                if (hasModel &&
                    LlmEngine.engineState.value != ModelEngineState.ERROR &&
                    !LlmEngine.isModelQuarantined(applicationContext, preferredChatModel)
                ) {
                    LlmEngine.warmUpIfIdle(
                        applicationContext,
                        chatModelName = preferredChatModel,
                        embedModelName = MarkConfig.UNIVERSAL_EMBED_MODEL,
                        allowInteractiveOverride = true
                    )
                }
            }
    }

    override fun onPause() {
        MarkNotificationHelper.setAppInForeground(false)
        super.onPause()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val openListPath = intent?.getStringExtra(MarkNotificationHelper.EXTRA_OPEN_LIST_PATH)
        if (!openListPath.isNullOrBlank()) {
            MarkNotificationHelper.requestOpenList(openListPath)
        }
        val openSessionId = intent?.getStringExtra("open_session_id")
        if (openSessionId != null) {
            vaultRepository.selectChatSession(openSessionId)
        }
    }
}
