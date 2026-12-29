package com.example.mark2

import android.app.Application
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.llm.ModelEngineState
import com.example.mark2.llm.RuntimeHygieneMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * Process-wide Application entry point ensuring [MarkConfig], [VaultStorageManager],
 * [LlmEngine], [ModelDownloadManager], and [RuntimeHygieneMonitor] are initialized
 * before any Activity or WorkManager job starts, and immediately warming up any
 * installed on-device model on a background [Dispatchers.IO] coroutine.
 */
class MarkApplication : Application() {
    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        MarkConfig.init(this)
        VaultStorageManager.init(this)
        LlmEngine.bindContext(this)
        MarkVoiceEngine.initialize(this)
        ModelDownloadManager.bindContext(this)
        RuntimeHygieneMonitor.register(this)

        // Start LlmEngine warm-up immediately on cold start without waiting for a UI tab,
        // unless the model was quarantined by a pre-init crash-loop sentinel.
        appScope.launch {
            runCatching { pruneStaleSharedExports(cacheDir) }
            runCatching {
                VaultStorageManager.isLoaded.first { it }
                val preferredChat = VaultStorageManager.selectedChatModelName.value
                    ?: MarkConfig.DEFAULT_CHAT_MODEL
                val hasInstalledModel = LlmEngine.refreshEngineStateFromDisk(
                    context = this@MarkApplication,
                    preferredChatModelName = preferredChat
                )
                if (hasInstalledModel &&
                    LlmEngine.engineState.value != ModelEngineState.ERROR &&
                    !LlmEngine.isModelQuarantined(this@MarkApplication, preferredChat)
                ) {
                    LlmEngine.warmUpIfIdle(
                        context = this@MarkApplication,
                        chatModelName = preferredChat,
                        embedModelName = MarkConfig.UNIVERSAL_EMBED_MODEL
                    )
                }
            }
        }
    }

    companion object {
        const val SHARED_EXPORTS_DIR_NAME = "shared_exports"
        const val SHARED_EXPORTS_MAX_AGE_MS = 10L * 60L * 1000L

        /**
         * Deletes files older than [maxAgeMs] (default 10 minutes) from `cacheDir/shared_exports/`.
         */
        fun pruneStaleSharedExports(
            cacheDir: java.io.File,
            maxAgeMs: Long = SHARED_EXPORTS_MAX_AGE_MS,
            nowMs: Long = System.currentTimeMillis()
        ): Int {
            val exportDir = java.io.File(cacheDir, SHARED_EXPORTS_DIR_NAME)
            if (!exportDir.exists() || !exportDir.isDirectory) return 0
            var deleted = 0
            val children = exportDir.listFiles() ?: return 0
            for (child in children) {
                if (child.isFile && (nowMs - child.lastModified()) > maxAgeMs) {
                    if (runCatching { child.delete() }.getOrDefault(false)) {
                        deleted++
                    }
                }
            }
            return deleted
        }
    }
}
