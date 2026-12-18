package com.example.mark2.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.ContextCompat
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.ui.Modifier
import androidx.lifecycle.lifecycleScope
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.CaptureRouter
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.RuntimeHygieneMonitor
import com.example.mark2.ui.dashboard.DashboardScreen
import com.example.mark2.worker.LibrarianWorker
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

class MainActivity : ComponentActivity() {
    private lateinit var vaultRepository: VaultRepository
    private lateinit var captureRouter: CaptureRouter
    private var storageInitialized = false

    private val requestPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { _ -> }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val hasStorageAccess = Environment.isExternalStorageManager()
        if (!hasStorageAccess) {
            val intent = Intent(
                Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.parse("package:$packageName")
            )
            startActivity(intent)
        }

        vaultRepository = VaultRepository.getInstance(applicationContext)
        captureRouter = CaptureRouter(vaultRepository)
        storageInitialized = hasStorageAccess

        val permissionsToRequest = mutableListOf(
            Manifest.permission.ACCESS_FINE_LOCATION,
            Manifest.permission.ACCESS_COARSE_LOCATION
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permissionsToRequest.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val notGranted = permissionsToRequest.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (notGranted.isNotEmpty()) {
            requestPermissionLauncher.launch(notGranted.toTypedArray())
        }

        handleIntent(intent)

        // Silent idempotent warm-up on background thread once storage access is available
        if (storageInitialized) {
            lifecycleScope.launch {
                vaultRepository.awaitInitialized()
                val prefEmbed = vaultRepository.preferences.value.embedModel
                LlmEngine.warmUpIfIdle(applicationContext, embedModelName = prefEmbed)
            }
        }

        // Schedule background LibrarianWorker periodic sweep (only executes in QUALITY mode)
        val librarianRequest = PeriodicWorkRequestBuilder<LibrarianWorker>(3, TimeUnit.HOURS).build()
        WorkManager.getInstance(applicationContext).enqueueUniquePeriodicWork(
            LibrarianWorker.WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            librarianRequest
        )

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
        RuntimeHygieneMonitor.onForegroundResumed(applicationContext)
        if (!storageInitialized && Environment.isExternalStorageManager()) {
            storageInitialized = true
            vaultRepository.onStoragePermissionGranted()
            lifecycleScope.launch {
                vaultRepository.awaitInitialized()
                val prefEmbed = vaultRepository.preferences.value.embedModel
                LlmEngine.warmUpIfIdle(applicationContext, embedModelName = prefEmbed)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        val openSessionId = intent?.getStringExtra("open_session_id")
        if (openSessionId != null) {
            vaultRepository.selectChatSession(openSessionId)
        }
    }
}