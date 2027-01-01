package com.example.mark2.llm

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.SessionTurn
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.data.synapse.SynapseDatabase
import com.example.mark2.data.synapse.VectorSearch
import com.example.mark2.domain.MarkStation
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.EmbeddingEngine
import com.google.ai.edge.litertlm.EmbeddingEngineConfig
import com.google.ai.edge.litertlm.EmbeddingOptions
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.ExperimentalApi
import com.google.ai.edge.litertlm.ExperimentalFlags
import com.google.ai.edge.litertlm.InputData
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import com.google.ai.edge.litertlm.ToolProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt


enum class BrigadeLane(val label: String) {
    TIER0_FAST_PATH("Tier-0 Kotlin"),
    FAST_E2B("Fast Lane"),
    DEEP_E4B("Deep Lane")
}

enum class ModelEngineState {
    NO_MODEL_INSTALLED,
    WARMING_UP,
    READY,
    ERROR
}

enum class LlmExecutionLane {
    FOREGROUND_USER,
    BACKGROUND_MAINTENANCE
}

/**
 * Serialized two-lane priority coordinator for on-device LLM inference.
 * Guarantees single-owner access to the LiteRT-LM engine (preventing KV-cache /
 * conversation collisions) while strictly prioritizing [LlmExecutionLane.FOREGROUND_USER]
 * ahead of [LlmExecutionLane.BACKGROUND_MAINTENANCE] and cooperatively preempting
 * any active background job the instant foreground inference arrives.
 */
class LlmPriorityCoordinator {
    private val stateLock = Any()
    private var activeLane: LlmExecutionLane? = null
    private var activeBackgroundPreemptHook: (() -> Unit)? = null
    private var activeBackgroundPreempted: AtomicBoolean? = null
    private val foregroundQueue = ArrayDeque<CompletableDeferred<Unit>>()
    private val backgroundQueue = ArrayDeque<CompletableDeferred<Unit>>()
    private val foregroundRequests = AtomicInteger(0)

    fun isForegroundPendingOrActive(): Boolean =
        foregroundRequests.get() > 0 || synchronized(stateLock) {
            activeLane == LlmExecutionLane.FOREGROUND_USER
        }

    fun isIdle(): Boolean = synchronized(stateLock) {
        activeLane == null && foregroundQueue.isEmpty() && backgroundQueue.isEmpty()
    }

    suspend fun <T> withLane(
        lane: LlmExecutionLane,
        onPreemptBackground: (() -> Unit)? = null,
        block: suspend (shouldYield: () -> Boolean) -> T
    ): T {
        val myPreemptFlag = AtomicBoolean(false)
        var preemptToInvoke: (() -> Unit)? = null
        var gate: CompletableDeferred<Unit>? = null
        var acquired = false

        if (lane == LlmExecutionLane.FOREGROUND_USER) {
            foregroundRequests.incrementAndGet()
        }

        synchronized(stateLock) {
            if (lane == LlmExecutionLane.FOREGROUND_USER) {
                if (activeLane == LlmExecutionLane.BACKGROUND_MAINTENANCE) {
                    activeBackgroundPreempted?.set(true)
                    preemptToInvoke = activeBackgroundPreemptHook
                }
                if (activeLane == null) {
                    activeLane = LlmExecutionLane.FOREGROUND_USER
                    acquired = true
                } else {
                    gate = CompletableDeferred<Unit>().also { foregroundQueue.addLast(it) }
                }
            } else {
                if (activeLane == null && foregroundQueue.isEmpty() && foregroundRequests.get() == 0) {
                    activeLane = LlmExecutionLane.BACKGROUND_MAINTENANCE
                    activeBackgroundPreemptHook = onPreemptBackground
                    activeBackgroundPreempted = myPreemptFlag
                    acquired = true
                } else {
                    gate = CompletableDeferred<Unit>().also { backgroundQueue.addLast(it) }
                }
            }
        }

        // Invoke active background cancel hook outside lock so it yields cooperatively
        preemptToInvoke?.let { runCatching { it() } }

        try {
            val myGate = gate
            if (myGate != null) {
                try {
                    myGate.await()
                    acquired = true
                } catch (ce: CancellationException) {
                    synchronized(stateLock) {
                        val removedFromQueue = foregroundQueue.remove(myGate) || backgroundQueue.remove(myGate)
                        if (!removedFromQueue) {
                            // Ownership was already transferred to us before cancellation landed
                            acquired = true
                        }
                    }
                    throw ce
                }
                if (lane == LlmExecutionLane.BACKGROUND_MAINTENANCE) {
                    synchronized(stateLock) {
                        activeBackgroundPreemptHook = onPreemptBackground
                        activeBackgroundPreempted = myPreemptFlag
                        if (foregroundRequests.get() > 0) {
                            myPreemptFlag.set(true)
                        }
                    }
                }
            }

            val shouldYield = {
                lane == LlmExecutionLane.BACKGROUND_MAINTENANCE &&
                    (myPreemptFlag.get() || foregroundRequests.get() > 0)
            }
            return block(shouldYield)
        } finally {
            var nextToWake: CompletableDeferred<Unit>? = null
            synchronized(stateLock) {
                if (lane == LlmExecutionLane.FOREGROUND_USER) {
                    if (foregroundRequests.decrementAndGet() < 0) {
                        foregroundRequests.set(0)
                    }
                }
                if (acquired) {
                    activeBackgroundPreemptHook = null
                    activeBackgroundPreempted = null
                    val nextFg = foregroundQueue.removeFirstOrNull()
                    if (nextFg != null) {
                        activeLane = LlmExecutionLane.FOREGROUND_USER
                        nextToWake = nextFg
                    } else {
                        val nextBg = backgroundQueue.removeFirstOrNull()
                        if (nextBg != null) {
                            activeLane = LlmExecutionLane.BACKGROUND_MAINTENANCE
                            nextToWake = nextBg
                        } else {
                            activeLane = null
                        }
                    }
                }
            }
            nextToWake?.complete(Unit)
        }
    }
}

object LlmEngine {
    private const val TAG = "LlmEngine"
    // Stay well below the 2048-token FP16 GPU rotary-position precision cliff
    private const val ENGINE_MAX_NUM_TOKENS = 8192
    private const val MAX_WARM_TURNS = 4
    private const val MAX_WARM_TOKENS = 2400
    private const val THINKING_TOKEN_BUDGET = -1
    private const val ENGINE_INIT_TIMEOUT_MS = 60_000L
    private const val AUDIO_WAV_HEADER_BYTES = 44
    private const val AUDIO_PCM_BYTES_PER_SEC = 32_000L // 16kHz * 16-bit * mono
    private const val AUDIO_TOKENS_PER_SEC = 25

    internal fun estimateAudioTokensFromWav(wavBytes: ByteArray?): Int {
        if (wavBytes == null || wavBytes.isEmpty()) return 0
        val pcmBytes = (wavBytes.size - AUDIO_WAV_HEADER_BYTES).coerceAtLeast(0).toLong()
        if (pcmBytes <= 0L) return 0
        val estimated = ((pcmBytes * AUDIO_TOKENS_PER_SEC) + (AUDIO_PCM_BYTES_PER_SEC - 1L)) / AUDIO_PCM_BYTES_PER_SEC
        return estimated.toInt().coerceAtLeast(1)
    }

    internal fun shouldEvictWarmPoolForTokens(
        poolEstimatedTokens: Int,
        incomingAudioTokens: Int,
        maxWarmTokens: Int = MAX_WARM_TOKENS
    ): Boolean = (poolEstimatedTokens + incomingAudioTokens.coerceAtLeast(0)) >= maxWarmTokens

    private class RepetitionLoopAbort : CancellationException("Thinking repetition loop aborted")

    private val llmDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val engineInitExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "Mark-EngineInit").apply { isDaemon = true }
    }
    private val inferenceMutex = Mutex()
    private val embeddingMutex = Mutex()
    private val embeddingScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val warmUpInProgress = AtomicBoolean(false)

    // Serialized priority coordinator: FOREGROUND_USER preempts BACKGROUND_MAINTENANCE
    val priorityCoordinator = LlmPriorityCoordinator()
    private val activeBackgroundConversation = AtomicReference<Conversation?>(null)

    @Volatile
    private var baseBackendStatus: String = "Initializing Engine..."

    @Volatile
    private var activeThermalPill: String? = null

    fun isForegroundRequested(): Boolean = priorityCoordinator.isForegroundPendingOrActive()

    private fun setBaseBackendStatus(status: String) {
        baseBackendStatus = status
        refreshBackendStatusFlow()
    }

    private fun refreshBackendStatusFlow() {
        val pill = activeThermalPill
        _backendStatus.value = if (pill.isNullOrBlank()) {
            baseBackendStatus
        } else {
            "$pill • $baseBackendStatus"
        }
    }

    fun updateThermalStatusPill(pill: String?) {
        activeThermalPill = pill?.takeIf { it.isNotBlank() }
        refreshBackendStatusFlow()
    }

    private var chatEngine: Engine? = null       // Deep Lane (Gemma 4 E4B)
    private var fastEngine: Engine? = null       // Optional Fast Lane (Gemma 4 E2B)
    private var embeddingEngine: EmbeddingEngine? = null
    private var loadedEmbeddingModelPath: String? = null
    private var appContext: Context? = null
    private var lastInitDurationMs: Long = 0L

    private val embeddingFileCache = ConcurrentHashMap<String, Pair<Long, List<Float>>>()

    private data class PooledConversation(
        val sessionKey: String,
        val station: MarkStation,
        val lane: BrigadeLane,
        val enableThinking: Boolean,
        val usedFastEngine: Boolean,
        val conversation: Conversation,
        val toolsSignature: String = "",
        var turnCount: Int = 0,
        var estimatedTokens: Int = 0,
        var lastLiveContextHash: Int = 0
    )

    private var activePool: PooledConversation? = null
    private var lastEvictionReason: String = "cold_start"

    private val _backendStatus = MutableStateFlow("Initializing Engine...")
    val backendStatus: StateFlow<String> = _backendStatus.asStateFlow()

    private val _engineState = MutableStateFlow(ModelEngineState.NO_MODEL_INSTALLED)
    val engineState: StateFlow<ModelEngineState> = _engineState.asStateFlow()

    private val _engineErrorMessage = MutableStateFlow<String?>(null)
    val engineErrorMessage: StateFlow<String?> = _engineErrorMessage.asStateFlow()

    fun isWarmUpActive(): Boolean = warmUpInProgress.get()

    private val _activeChatModelName = MutableStateFlow(MarkConfig.DEFAULT_CHAT_MODEL)
    val activeChatModelName: StateFlow<String> = _activeChatModelName.asStateFlow()

    private val _fastChatModelName = MutableStateFlow<String?>(null)
    val fastChatModelName: StateFlow<String?> = _fastChatModelName.asStateFlow()

    private val _activeEmbedModelName = MutableStateFlow(MarkConfig.UNIVERSAL_EMBED_MODEL)
    val activeEmbedModelName: StateFlow<String> = _activeEmbedModelName.asStateFlow()

    private val _isNativeEmbeddingActive = MutableStateFlow(false)
    val isNativeEmbeddingActive: StateFlow<Boolean> = _isNativeEmbeddingActive.asStateFlow()

    private val _embeddingStatus = MutableStateFlow("Hash Fallback")
    val embeddingStatus: StateFlow<String> = _embeddingStatus.asStateFlow()

    data class InferenceMetrics(
        val ttftMs: Long = 0L,
        val tokensPerSec: Double = 0.0,
        val totalTokens: Int = 0,
        val totalDurationMs: Long = 0L,
        val nativeHeapMb: Long = 0L,
        val jvmHeapMb: Long = 0L,
        val estimatedPromptTokens: Int = 0,
        val initDurationMs: Long = 0L,
        val batteryTempC: Float = 0f,
        val laneUsed: String = "Deep E4B",
        val kvCacheHit: Boolean = false,
        val kvMissReason: String = ""
    )

    private val _lastMetrics = MutableStateFlow(InferenceMetrics())
    val lastMetrics: StateFlow<InferenceMetrics> = _lastMetrics.asStateFlow()

    var isChatModelLoaded = false
        private set

    var isFastModelLoaded = false
        private set

    var isEmbedModelLoaded = false
        private set

    var isAudioInputSupported = false
        private set

    /**
     * Pure state machine resolver distinguishing missing model files from an installed model
     * that is currently warming up on-device, errored out, or fully ready.
     */
    fun resolveModelEngineState(
        hasInstalledChatModel: Boolean,
        isChatModelLoaded: Boolean,
        isWarmingUp: Boolean = false,
        lastError: String? = null
    ): ModelEngineState = when {
        isChatModelLoaded -> ModelEngineState.READY
        isWarmingUp -> ModelEngineState.WARMING_UP
        !lastError.isNullOrBlank() -> ModelEngineState.ERROR
        hasInstalledChatModel -> ModelEngineState.WARMING_UP
        else -> ModelEngineState.NO_MODEL_INSTALLED
    }

    /**
     * Plain-English banner label for Today & Mark's Brain UI:
     * - [ModelEngineState.NO_MODEL_INSTALLED] -> tappable setup prompt
     * - [ModelEngineState.WARMING_UP] -> honest warm-up indicator
     * - [ModelEngineState.ERROR] -> plain-English failure with Retry
     * - [ModelEngineState.READY] -> null (silent, zero clutter)
     */
    fun statusBannerLabel(state: ModelEngineState): String? = when (state) {
        ModelEngineState.NO_MODEL_INSTALLED -> "No local model yet · Set up in Settings"
        ModelEngineState.WARMING_UP -> "Waking up Mark on-device…"
        ModelEngineState.ERROR -> "Mark couldn't wake up · Tap to retry"
        ModelEngineState.READY -> null
    }

    const val CRASH_LOOP_QUARANTINE_MESSAGE =
        "This model file couldn't load safely—tap Retry or pick another file"

    private val quarantinedModelHashes = ConcurrentHashMap.newKeySet<String>()

    internal fun computeModelSentinelHash(modelIdentifier: String): String {
        val normalized = File(modelIdentifier.trim()).name
            .ifBlank { modelIdentifier.trim() }
            .lowercase(Locale.US)
        val digest = java.security.MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }

    internal fun initPendingSentinelFile(filesDir: File, modelIdentifier: String): File {
        val hash = computeModelSentinelHash(modelIdentifier)
        return File(filesDir, "init_pending_${hash}.flag")
    }

    internal fun writeInitPendingSentinel(filesDir: File?, modelIdentifier: String): File? {
        val dir = filesDir ?: return null
        return runCatching {
            if (!dir.exists()) dir.mkdirs()
            val sentinel = initPendingSentinelFile(dir, modelIdentifier)
            sentinel.writeText("${System.currentTimeMillis()}|${File(modelIdentifier).name}\n")
            sentinel
        }.getOrNull()
    }

    internal fun deleteInitPendingSentinel(filesDir: File?, modelIdentifier: String) {
        val dir = filesDir ?: return
        runCatching {
            val sentinel = initPendingSentinelFile(dir, modelIdentifier)
            if (sentinel.exists()) sentinel.delete()
        }
        quarantinedModelHashes.remove(computeModelSentinelHash(modelIdentifier))
    }

    internal fun hasInitPendingSentinel(filesDir: File?, modelIdentifier: String): Boolean {
        val dir = filesDir ?: return false
        return runCatching { initPendingSentinelFile(dir, modelIdentifier).exists() }.getOrDefault(false)
    }

    fun quarantineModelIfSentinelExists(
        filesDir: File?,
        modelIdentifier: String
    ): Boolean {
        if (hasInitPendingSentinel(filesDir, modelIdentifier)) {
            quarantinedModelHashes.add(computeModelSentinelHash(modelIdentifier))
            transitionToError(
                userMessage = CRASH_LOOP_QUARANTINE_MESSAGE,
                technicalStatus = "Quarantined after native init crash (${File(modelIdentifier).name})"
            )
            return true
        }
        return false
    }

    fun isModelQuarantined(
        context: Context? = appContext,
        modelIdentifier: String
    ): Boolean {
        val hash = computeModelSentinelHash(modelIdentifier)
        if (quarantinedModelHashes.contains(hash)) return true
        val dir = context?.applicationContext?.filesDir ?: appContext?.filesDir
        return hasInitPendingSentinel(dir, modelIdentifier)
    }

    fun clearModelQuarantine(
        context: Context? = appContext,
        modelIdentifier: String
    ) {
        val dir = context?.applicationContext?.filesDir ?: appContext?.filesDir
        deleteInitPendingSentinel(dir, modelIdentifier)
    }

    private fun transitionToError(userMessage: String, technicalStatus: String) {
        isChatModelLoaded = false
        isAudioInputSupported = false
        _engineErrorMessage.value = userMessage
        setBaseBackendStatus(technicalStatus)
        _engineState.value = ModelEngineState.ERROR
    }

    private fun initializeEngineWithTimeout(
        config: EngineConfig,
        modelIdentifier: String = File(config.modelPath).name,
        sentinelDir: File? = appContext?.filesDir,
        timeoutMs: Long = ENGINE_INIT_TIMEOUT_MS
    ): Engine {
        val future = engineInitExecutor.submit<Engine> {
            val engine = Engine(config)
            try {
                writeInitPendingSentinel(sentinelDir, modelIdentifier)
                engine.initialize()
                engine
            } catch (t: Throwable) {
                runCatching { engine.close() }
                throw t
            } finally {
                deleteInitPendingSentinel(sentinelDir, modelIdentifier)
            }
        }
        return try {
            future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (te: TimeoutException) {
            future.cancel(true)
            deleteInitPendingSentinel(sentinelDir, modelIdentifier)
            throw te
        } catch (ee: ExecutionException) {
            throw (ee.cause ?: ee)
        }
    }

    /**
     * Runs a tracked load attempt with guaranteed exit from [ModelEngineState.WARMING_UP]
     * into either [ModelEngineState.READY] or [ModelEngineState.ERROR].
     */
    internal suspend fun runTrackedLoadLifecycle(
        modelDisplayName: String,
        timeoutMs: Long = ENGINE_INIT_TIMEOUT_MS,
        loader: suspend () -> Unit
    ): Boolean {
        warmUpInProgress.set(true)
        _engineErrorMessage.value = null
        _engineState.value = ModelEngineState.WARMING_UP
        return try {
            withTimeout(timeoutMs) {
                loader()
            }
            isChatModelLoaded = true
            _engineErrorMessage.value = null
            _engineState.value = ModelEngineState.READY
            true
        } catch (_: TimeoutCancellationException) {
            transitionToError(
                userMessage = "Starting $modelDisplayName timed out. Tap Retry to try again.",
                technicalStatus = "Init timeout ($modelDisplayName)"
            )
            false
        } catch (ce: CancellationException) {
            _engineState.value = ModelEngineState.NO_MODEL_INSTALLED
            throw ce
        } catch (t: Throwable) {
            val detail = t.message?.takeIf { it.isNotBlank() }
            transitionToError(
                userMessage = detail ?: "Couldn't start $modelDisplayName on-device. Tap Retry to try again.",
                technicalStatus = "Engine Error: ${detail?.take(48) ?: "load failed"}"
            )
            false
        } finally {
            warmUpInProgress.set(false)
        }
    }

    internal fun resetStateForTesting() {
        warmUpInProgress.set(false)
        isChatModelLoaded = false
        isFastModelLoaded = false
        isAudioInputSupported = false
        quarantinedModelHashes.clear()
        _engineErrorMessage.value = null
        _engineState.value = ModelEngineState.NO_MODEL_INSTALLED
        setBaseBackendStatus("Initializing Engine...")
    }

    /**
     * Inspects local model storage on disk and updates [engineState] accurately without
     * ever reporting "Offline mode" when a model file is already installed or overwriting
     * an explicit [ModelEngineState.ERROR] back into `WARMING_UP`.
     */
    fun refreshEngineStateFromDisk(
        context: Context? = appContext,
        preferredChatModelName: String = VaultStorageManager.selectedChatModelName.value
            ?: MarkConfig.DEFAULT_CHAT_MODEL
    ): Boolean {
        val ctx = context?.applicationContext ?: appContext
        if (isChatModelLoaded) {
            _engineErrorMessage.value = null
            _engineState.value = ModelEngineState.READY
            return true
        }
        val chatHandle = if (ctx != null) {
            if (preferredChatModelName.contains("e2b", ignoreCase = true)) {
                ModelStorageManager.resolveChatModelHandle(ctx, preferredChatModelName)
            } else {
                ModelStorageManager.resolveChatModelHandle(ctx, preferredChatModelName, excludeSubstring = "e2b")
                    ?: ModelStorageManager.resolveChatModelHandle(ctx, preferredChatModelName)
            }
        } else {
            null
        }
        val installed = chatHandle != null
        val sentinelTarget = chatHandle?.fileName ?: preferredChatModelName
        if (installed && (
                quarantineModelIfSentinelExists(ctx?.filesDir, sentinelTarget) ||
                quarantineModelIfSentinelExists(ctx?.filesDir, preferredChatModelName)
            )
        ) {
            return true
        }
        _engineState.value = resolveModelEngineState(
            hasInstalledChatModel = installed,
            isChatModelLoaded = isChatModelLoaded,
            isWarmingUp = warmUpInProgress.get(),
            lastError = _engineErrorMessage.value
        )
        return installed
    }

    fun bindContext(context: Context) {
        appContext = context.applicationContext
    }

    fun readDeviceTempCelsius(context: Context): Float {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = intent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        return if (tenths > 0) tenths / 10f else 0f
    }

    /**
     * Sub-millisecond Dual-Lane Brigade Router:
     * Sends pure conversational turns to Fast Lane (No-Think),
     * and reserves Deep Lane (E4B + capped Thinking) for tool actions, time expressions, planning, or attachments.
     */
    fun classifyLane(
        userPrompt: String,
        station: MarkStation,
        hasAttachment: Boolean = false
    ): BrigadeLane {
        if (hasAttachment || station == MarkStation.ODYSSEUS) return BrigadeLane.DEEP_E4B
        val lower = userPrompt.lowercase(Locale.US).trim()
        if (lower.length > 140) return BrigadeLane.DEEP_E4B

        val hasClockTime = Regex("""\b\d{1,2}(:\d{2})?\s*(a\.?m\.?|p\.?m\.?)\b|\b\d{1,2}:\d{2}\b""")
            .containsMatchIn(lower)
        if (hasClockTime) return BrigadeLane.DEEP_E4B

        val deepAndToolTriggers = listOf(
            "rebalance", "conflict", "collision", "compare", "analyze", "plan my",
            "meal plan", "cross-utilize", "stage ", "override", "strategy",
            "research", "workout plan", "why ", "how should i", "explain", "adjust my",
            "add ", "create ", "make ", "book ", "schedule", "put ", "set ",
            "move ", "reschedule", "shift", "delete ", "remove ", "cancel ", "clear ",
            "complete ", "check off", "mark ", "log ", "remind", "cron", "timer",
            "pin ", "save ", "update ", "change ", "edit ", "propose",
            "calendar", "event", "appointment", "meeting", "dinner", "breakfast",
            "grocery", "groceries", "inventory", "pantry", "fridge", "freezer",
            "recipe", "step ", "chore", "task", "habit", "off day", "off-day",
            "brief", "search ", "look up", "find ", "need to "
        )
        if (deepAndToolTriggers.any { lower.contains(it) }) return BrigadeLane.DEEP_E4B
        return BrigadeLane.FAST_E2B
    }

    fun discoverAvailableModels(): List<String> {
        val found = mutableSetOf(
            MarkConfig.DEFAULT_CHAT_MODEL,
            MarkConfig.FAST_CHAT_MODEL,
            MarkConfig.TABLET_EMBED_MODEL,
            MarkConfig.PHONE_EMBED_MODEL
        )
        ModelStorageManager.discoverStoredModels(appContext).forEach { handle ->
            found.add(handle.fileName)
        }
        return found.toList()
    }

    internal fun isChatModelCandidate(
        fileName: String,
        excludeSubstring: String? = null,
        preferredName: String = MarkConfig.DEFAULT_CHAT_MODEL
    ): Boolean {
        if (!fileName.endsWith(".litertlm", ignoreCase = true)) return false
        if (fileName.contains("embed", ignoreCase = true)) return false
        if (fileName.contains("kokoro", ignoreCase = true) ||
            fileName.contains("phonon", ignoreCase = true) ||
            fileName.contains("pocket", ignoreCase = true) ||
            fileName.contains("tts", ignoreCase = true)
        ) return false
        if (excludeSubstring != null && fileName.contains(excludeSubstring, ignoreCase = true)) return false
        return fileName.equals(preferredName, ignoreCase = true) ||
            fileName.contains("gemma", ignoreCase = true) ||
            fileName.contains("qwen", ignoreCase = true)
    }

    internal fun shouldPreferNpuForEmbeddingFile(fileName: String): Boolean {
        val lower = fileName.lowercase(Locale.US)
        return lower.contains("_qualcomm_") ||
            lower.contains(".qualcomm.") ||
            lower.contains("_sm8") ||
            lower.contains("_mediatek_") ||
            lower.contains(".mediatek.") ||
            lower.contains("_mt6") ||
            lower.contains("_google_tensor_") ||
            lower.contains("_npu")
    }

    private fun resolveModelFile(preferredName: String, excludeSubstring: String? = null): File? {
        val candidateDirs = MarkConfig.canonicalModelSearchDirs() + File("/sdcard/Download")
        for (dir in candidateDirs) {
            if (!dir.exists()) continue
            val exact = File(dir, preferredName)
            if (exact.isFile && exact.exists() && isChatModelCandidate(exact.name, excludeSubstring, preferredName)) {
                return exact
            }
            val match = dir.listFiles()?.firstOrNull {
                it.isFile && isChatModelCandidate(it.name, excludeSubstring, preferredName)
            }
            if (match != null) return match
        }
        return null
    }

    private fun resolveFastE2bFile(primaryFile: File): File? {
        val candidateDirs = MarkConfig.canonicalModelSearchDirs() + File("/sdcard/Download")
        for (dir in candidateDirs) {
            if (!dir.exists()) continue
            val match = dir.listFiles()?.firstOrNull {
                it.isFile &&
                    it.absolutePath != primaryFile.absolutePath &&
                    it.name.endsWith(".litertlm", ignoreCase = true) &&
                    it.name.contains("e2b", ignoreCase = true) &&
                    !it.name.contains("embed", ignoreCase = true) &&
                    !it.name.contains("kokoro", ignoreCase = true)
            }
            if (match != null) return match
        }
        return null
    }

    private fun closePooledConversationLocked(reason: String = "evicted") {
        if (activePool != null) {
            Log.d(TAG, "Closing warm KV pool (reason=$reason)")
        }
        activePool?.let { pool ->
            runCatching { pool.conversation.close() }
        }
        activePool = null
        lastEvictionReason = reason
    }

    suspend fun clearConversationCache() = withContext(llmDispatcher) {
        inferenceMutex.withLock {
            closePooledConversationLocked("clear_cache")
        }
    }

    /**
     * Idempotent silent warm-up hook invoked once storage permission is ready so the first
     * interactive user message avoids cold-start engine initialization latency.
     */
    suspend fun warmUpIfIdle(
        context: Context,
        chatModelName: String = MarkConfig.DEFAULT_CHAT_MODEL,
        embedModelName: String = _activeEmbedModelName.value,
        allowInteractiveOverride: Boolean = false
    ): Boolean {
        if (isChatModelLoaded) {
            _engineState.value = ModelEngineState.READY
            return true
        }
        val chatHandle = if (chatModelName.contains("e2b", ignoreCase = true)) {
            ModelStorageManager.resolveChatModelHandle(context, chatModelName)
        } else {
            ModelStorageManager.resolveChatModelHandle(context, chatModelName, excludeSubstring = "e2b")
                ?: ModelStorageManager.resolveChatModelHandle(context, chatModelName)
        }
        val sentinelTarget = chatHandle?.fileName ?: chatModelName
        if (quarantineModelIfSentinelExists(context.filesDir, sentinelTarget) ||
            quarantineModelIfSentinelExists(context.filesDir, chatModelName)
        ) {
            Log.w(TAG, "Skipping auto-warm-up for quarantined model: $sentinelTarget")
            return false
        }
        if (!priorityCoordinator.isIdle()) return false
        if ((!allowInteractiveOverride && RuntimeHygieneMonitor.shouldDeferNonInteractive()) || RuntimeHygieneMonitor.shouldPauseBackgroundJobs()) {
            return false
        }
        if (!warmUpInProgress.compareAndSet(false, true)) return false
        return try {
            loadModels(context, chatModelName = chatModelName, embedModelName = embedModelName)
            isChatModelLoaded
        } finally {
            warmUpInProgress.set(false)
        }
    }

    /**
     * Trims disposable caches and idle pooled conversation handles on `TRIM_MEMORY_UI_HIDDEN`.
     */
    fun trimDisposableCaches() {
        embeddingFileCache.clear()
        if (priorityCoordinator.isIdle()) {
            embeddingScope.launch(llmDispatcher) {
                if (inferenceMutex.tryLock()) {
                    try {
                        closePooledConversationLocked("trim_ui_hidden")
                    } finally {
                        inferenceMutex.unlock()
                    }
                }
            }
        }
    }

    /**
     * Unloads idle secondary models (Fast E2B + native EmbeddingEngine) and disposable caches
     * under `TRIM_MEMORY_BACKGROUND` low-memory pressure without interrupting active foreground turns.
     */
    fun unloadIdleSecondaryModels() {
        embeddingFileCache.clear()
        if (!priorityCoordinator.isIdle()) return
        embeddingScope.launch(llmDispatcher) {
            if (inferenceMutex.tryLock()) {
                try {
                    closePooledConversationLocked("trim_background_low_ram")
                    runCatching { fastEngine?.close() }
                    fastEngine = null
                    isFastModelLoaded = false
                    _fastChatModelName.value = null
                    if (isChatModelLoaded) {
                        setBaseBackendStatus("GPU (E4B • Secondary unloaded)")
                    }
                } finally {
                    inferenceMutex.unlock()
                }
            }
        }
        embeddingScope.launch {
            embeddingMutex.withLock {
                runCatching { embeddingEngine?.close() }
                embeddingEngine = null
                loadedEmbeddingModelPath = null
                _isNativeEmbeddingActive.value = false
                _embeddingStatus.value = "Hash Fallback (Trimmed)"
            }
        }
    }

    suspend fun retryLoadModels(
        context: Context,
        chatModelName: String? = null,
        embedModelName: String = _activeEmbedModelName.value
    ) {
        val targetChat = chatModelName
            ?: VaultStorageManager.selectedChatModelName.value
            ?: MarkConfig.DEFAULT_CHAT_MODEL
        clearModelQuarantine(context, targetChat)
        val resolvedHandle = if (targetChat.contains("e2b", ignoreCase = true)) {
            ModelStorageManager.resolveChatModelHandle(context, targetChat)
        } else {
            ModelStorageManager.resolveChatModelHandle(context, targetChat, excludeSubstring = "e2b")
                ?: ModelStorageManager.resolveChatModelHandle(context, targetChat)
        }
        resolvedHandle?.let { clearModelQuarantine(context, it.fileName) }
        clearModelQuarantine(context, embedModelName)
        ModelStorageManager.resolveEmbeddingModelHandle(context, embedModelName)?.let {
            clearModelQuarantine(context, it.fileName)
        }
        _engineErrorMessage.value = null
        loadModels(
            context = context,
            chatModelName = targetChat,
            embedModelName = embedModelName,
            forceReload = true
        )
    }

    @OptIn(ExperimentalApi::class)
    suspend fun loadModels(
        context: Context,
        chatModelName: String = MarkConfig.DEFAULT_CHAT_MODEL,
        embedModelName: String = _activeEmbedModelName.value,
        forceReload: Boolean = false
    ) = withContext(llmDispatcher) {
        inferenceMutex.withLock {
            appContext = context.applicationContext
            _activeEmbedModelName.value = embedModelName
            isEmbedModelLoaded = true
            switchEmbeddingModel(embedModelName, context)

            if (!forceReload && isChatModelLoaded && chatEngine != null && _activeChatModelName.value == chatModelName) {
                _engineErrorMessage.value = null
                _engineState.value = ModelEngineState.READY
                return@withLock
            }

            warmUpInProgress.set(true)
            try {
                _engineErrorMessage.value = null
                closePooledConversationLocked()
                chatEngine?.let { runCatching { it.close() } }
                chatEngine = null
                isChatModelLoaded = false
                isAudioInputSupported = false

                fastEngine?.let { runCatching { it.close() } }
                fastEngine = null
                isFastModelLoaded = false
                _fastChatModelName.value = null

                _backendStatus.value = "Locating ${ModelDownloadManager.formatHumanModelName(chatModelName)}..."
                val chatHandle = if (chatModelName.contains("e2b", ignoreCase = true)) {
                    ModelStorageManager.resolveChatModelHandle(context, chatModelName)
                } else {
                    ModelStorageManager.resolveChatModelHandle(context, chatModelName, excludeSubstring = "e2b")
                        ?: ModelStorageManager.resolveChatModelHandle(context, chatModelName)
                }
                if (chatHandle == null) {
                    Log.e(TAG, "No .litertlm model found in ${VaultStorageManager.currentModelsLocationLabel()}")
                    _engineErrorMessage.value = null
                    _engineState.value = ModelEngineState.NO_MODEL_INSTALLED
                    _backendStatus.value = "No local model installed"
                    return@withLock
                }

                if (forceReload) {
                    clearModelQuarantine(context, chatHandle.fileName)
                    clearModelQuarantine(context, chatModelName)
                } else if (
                    quarantineModelIfSentinelExists(context.filesDir, chatHandle.fileName) ||
                    quarantineModelIfSentinelExists(context.filesDir, chatModelName)
                ) {
                    Log.w(TAG, "Quarantined chat model ${chatHandle.fileName} due to pre-init crash sentinel")
                    return@withLock
                }

                val humanName = ModelDownloadManager.formatHumanModelName(chatHandle.fileName)
                _activeChatModelName.value = chatHandle.fileName
                _engineState.value = ModelEngineState.WARMING_UP
                _backendStatus.value = "Preparing $humanName..."

                // Step 1: Resolve POSIX-readable file path FIRST (staging SAF files cleanly once)
                val initialResolution = ModelStorageManager.resolveReadablePathDetailed(
                    context = context,
                    handle = chatHandle,
                    keepActiveFileNames = setOfNotNull(_fastChatModelName.value),
                    forceStageToCache = false,
                    onStatusUpdate = { _backendStatus.value = it }
                )
                if (initialResolution is ModelPathResolution.Failure) {
                    Log.e(TAG, "Could not prepare readable path for ${chatHandle.fileName}: ${initialResolution.technicalDetail}")
                    transitionToError(
                        userMessage = initialResolution.userMessage,
                        technicalStatus = "Path error: ${initialResolution.technicalDetail.take(40)}"
                    )
                    return@withLock
                }
                val initialResolved = initialResolution as ModelPathResolution.Success
                var chatFile = initialResolved.file
                var wasStagedInCache = initialResolved.wasStagedInCache

                // Step 2: Verify integrity on the local POSIX path (avoids double-reading 3.9 GB over SAF)
                _backendStatus.value = "Checking $humanName..."
                val verify = runCatching { ModelIntegrityVerifier.verifyOrPinModel(chatFile) }
                    .getOrElse { err ->
                        ModelIntegrityVerifier.VerificationResult(false, 0L, "", err.message ?: "Unreadable file")
                    }
                if (!verify.ok) {
                    Log.e(TAG, "Model integrity check failed for ${chatHandle.fileName}: ${verify.status}")
                    transitionToError(
                        userMessage = "$humanName looks incomplete or damaged. Try re-downloading or picking the file again.",
                        technicalStatus = "Integrity Error: ${verify.status}"
                    )
                    return@withLock
                }

                val cachePath = context.cacheDir.path
                val initStartMs = System.currentTimeMillis()
                ExperimentalFlags.enableSpeculativeDecoding = false

                fun tryLoadBackends(modelFile: File, includeAudio: Boolean): Pair<Boolean, Throwable?> {
                    var lastErr: Throwable? = null
                    if (includeAudio) {
                        try {
                            _backendStatus.value = "Starting $humanName (GPU + Audio)..."
                            val config = EngineConfig(
                                modelPath = modelFile.absolutePath,
                                backend = Backend.GPU(),
                                audioBackend = Backend.CPU(),
                                maxNumTokens = ENGINE_MAX_NUM_TOKENS,
                                cacheDir = cachePath
                            )
                            val engine = initializeEngineWithTimeout(
                                config = config,
                                modelIdentifier = chatHandle.fileName,
                                sentinelDir = context.filesDir
                            )
                            chatEngine = engine
                            isChatModelLoaded = true
                            isAudioInputSupported = true
                            lastInitDurationMs = System.currentTimeMillis() - initStartMs
                            _engineErrorMessage.value = null
                            _engineState.value = ModelEngineState.READY
                            setBaseBackendStatus("GPU+Audio (${lastInitDurationMs}ms) • ${modelFile.nameWithoutExtension}")
                            return true to null
                        } catch (t: Throwable) {
                            lastErr = t
                            Log.w(TAG, "GPU+Audio init failed (${t.message}), retrying GPU text-only...")
                        }
                    }

                    try {
                        _backendStatus.value = "Starting $humanName (GPU)..."
                        val textOnlyConfig = EngineConfig(
                            modelPath = modelFile.absolutePath,
                            backend = Backend.GPU(),
                            maxNumTokens = ENGINE_MAX_NUM_TOKENS,
                            cacheDir = cachePath
                        )
                        val engine = initializeEngineWithTimeout(
                            config = textOnlyConfig,
                            modelIdentifier = chatHandle.fileName,
                            sentinelDir = context.filesDir
                        )
                        chatEngine = engine
                        isChatModelLoaded = true
                        isAudioInputSupported = false
                        lastInitDurationMs = System.currentTimeMillis() - initStartMs
                        _engineErrorMessage.value = null
                        _engineState.value = ModelEngineState.READY
                        setBaseBackendStatus("GPU (${lastInitDurationMs}ms) • ${modelFile.nameWithoutExtension}")
                        return true to null
                    } catch (t: Throwable) {
                        lastErr = t
                        Log.w(TAG, "GPU init failed (${t.message}), falling back to CPU...")
                    }

                    try {
                        _backendStatus.value = "Starting $humanName (CPU)..."
                        val cpuConfig = EngineConfig(
                            modelPath = modelFile.absolutePath,
                            backend = Backend.CPU(),
                            maxNumTokens = ENGINE_MAX_NUM_TOKENS,
                            cacheDir = cachePath
                        )
                        val engine = initializeEngineWithTimeout(
                            config = cpuConfig,
                            modelIdentifier = chatHandle.fileName,
                            sentinelDir = context.filesDir
                        )
                        chatEngine = engine
                        isChatModelLoaded = true
                        isAudioInputSupported = false
                        lastInitDurationMs = System.currentTimeMillis() - initStartMs
                        _engineErrorMessage.value = null
                        _engineState.value = ModelEngineState.READY
                        setBaseBackendStatus("CPU Fallback (${lastInitDurationMs}ms) • ${modelFile.nameWithoutExtension}")
                        return true to null
                    } catch (t: Throwable) {
                        lastErr = t
                        Log.e(TAG, "CPU fallback failed for ${modelFile.absolutePath}: ${t.message}", t)
                        return false to lastErr
                    }
                }

                var (loaded, lastError) = tryLoadBackends(chatFile, includeAudio = true)

                // Step 3: If direct FUSE/SAF path failed to load, stage into app-private cache and retry once
                if (!loaded && !wasStagedInCache && chatHandle.contentUri != null) {
                    Log.w(TAG, "Direct path failed for SAF model ${chatHandle.fileName}; staging into app-private cache and retrying...")
                    val staged = ModelStorageManager.resolveReadablePathDetailed(
                        context = context,
                        handle = chatHandle,
                        keepActiveFileNames = setOfNotNull(_fastChatModelName.value),
                        forceStageToCache = true,
                        onStatusUpdate = { _backendStatus.value = it }
                    )
                    if (staged is ModelPathResolution.Success) {
                        chatFile = staged.file
                        wasStagedInCache = true
                        val retryResult = tryLoadBackends(chatFile, includeAudio = false)
                        loaded = retryResult.first
                        lastError = retryResult.second ?: lastError
                    } else if (staged is ModelPathResolution.Failure) {
                        transitionToError(
                            userMessage = staged.userMessage,
                            technicalStatus = "Cache stage error: ${staged.technicalDetail.take(40)}"
                        )
                        return@withLock
                    }
                }

                if (!loaded) {
                    val userMsg = if (lastError is TimeoutException) {
                        "Starting $humanName timed out. Tap Retry to try again."
                    } else {
                        "Mark couldn't wake up $humanName. Check storage space or pick the model again, then tap Retry."
                    }
                    transitionToError(
                        userMessage = userMsg,
                        technicalStatus = "Engine Error: ${lastError?.message?.take(48) ?: "load failed"}"
                    )
                    return@withLock
                }

            // Optional Dual-Lane Fast Engine (Gemma 4 E2B): mounts automatically if present on device
            val e2bHandle = ModelStorageManager.resolveFastE2bHandle(context, chatHandle)
            if (e2bHandle != null && isChatModelLoaded) {
                if (!forceReload && hasInitPendingSentinel(context.filesDir, e2bHandle.fileName)) {
                    Log.w(TAG, "Skipping quarantined optional E2B fast lane: ${e2bHandle.fileName}")
                } else {
                if (forceReload) {
                    clearModelQuarantine(context, e2bHandle.fileName)
                }
                val e2bVerify = when {
                    e2bHandle.directFile != null && ModelStorageManager.canOpenPosixRead(e2bHandle.directFile) ->
                        ModelIntegrityVerifier.verifyOrPinModel(e2bHandle.directFile)
                    e2bHandle.contentUri != null ->
                        ModelIntegrityVerifier.verifyOrPinUri(
                            context = context,
                            fileName = e2bHandle.fileName,
                            uri = e2bHandle.contentUri,
                            sizeBytes = e2bHandle.sizeBytes,
                            lastModifiedMs = e2bHandle.lastModifiedMs
                        )
                    else -> ModelIntegrityVerifier.VerificationResult(false, 0L, "", "Unreadable")
                }
                val e2bFile = if (e2bVerify.ok) {
                    ModelStorageManager.resolveReadablePathForNativeEngine(
                        context = context,
                        handle = e2bHandle,
                        keepActiveFileNames = setOf(chatHandle.fileName)
                    )
                } else {
                    null
                }
                if (e2bFile != null && e2bVerify.ok) {
                    runCatching {
                        val e2bConfig = EngineConfig(
                            modelPath = e2bFile.absolutePath,
                            backend = Backend.GPU(),
                            maxNumTokens = 2048,
                            cacheDir = cachePath
                        )
                        val e2b = Engine(e2bConfig)
                        writeInitPendingSentinel(context.filesDir, e2bHandle.fileName)
                        e2b.initialize()
                        deleteInitPendingSentinel(context.filesDir, e2bHandle.fileName)
                        fastEngine = e2b
                        isFastModelLoaded = true
                        _fastChatModelName.value = e2bHandle.fileName
                        setBaseBackendStatus(
                            if (isAudioInputSupported) {
                                "Dual-Lane GPU+Audio (E2B + E4B)"
                            } else {
                                "Dual-Lane GPU (E2B + E4B)"
                            }
                        )
                    }.onFailure { err ->
                        Log.w(TAG, "Optional E2B fast lane skipped: ${err.message}")
                    }
                }
                }
            }
            } catch (ce: CancellationException) {
                if (ce is TimeoutCancellationException) {
                    transitionToError(
                        userMessage = "Starting Mark on-device timed out. Tap Retry to try again.",
                        technicalStatus = "Init timeout"
                    )
                } else {
                    if (!isChatModelLoaded) {
                        _engineState.value = ModelEngineState.NO_MODEL_INSTALLED
                    }
                    throw ce
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Unexpected error loading models: ${t.message}", t)
                transitionToError(
                    userMessage = "Mark couldn't wake up on-device. Tap Retry to try again.",
                    technicalStatus = "Engine Error: ${t.message?.take(48) ?: "load failed"}"
                )
            } finally {
                warmUpInProgress.set(false)
            }
        }
    }

    fun resolveEmbeddingModelFile(modelName: String): File? =
        ModelStorageManager.resolveEmbeddingModelHandle(appContext, modelName)?.directFile

    fun switchEmbeddingModel(modelName: String, context: Context? = null) {
        if (context != null && appContext == null) {
            appContext = context.applicationContext
        }
        _activeEmbedModelName.value = modelName
        isEmbedModelLoaded = true
        embeddingScope.launch {
            embeddingMutex.withLock {
                val modelHandle = ModelStorageManager.resolveEmbeddingModelHandle(appContext, modelName)
                val modelKey = modelHandle?.let {
                    it.contentUri?.toString() ?: it.directFile?.absolutePath ?: it.fileName
                }
                if (
                    modelHandle != null &&
                    embeddingEngine != null &&
                    loadedEmbeddingModelPath == modelKey &&
                    _isNativeEmbeddingActive.value
                ) {
                    return@withLock
                }

                runCatching { embeddingEngine?.close() }
                embeddingEngine = null
                loadedEmbeddingModelPath = null
                _isNativeEmbeddingActive.value = false
                embeddingFileCache.clear()

                if (modelHandle == null) {
                    Log.i(TAG, "Embedding model '$modelName' not found on disk; staying on hash fallback.")
                    _embeddingStatus.value = "Hash Fallback"
                    isEmbedModelLoaded = true
                    return@withLock
                }

                val ctx = appContext
                if (hasInitPendingSentinel(ctx?.filesDir, modelHandle.fileName)) {
                    Log.w(TAG, "Skipping quarantined native EmbeddingEngine: ${modelHandle.fileName}")
                    _embeddingStatus.value = "Hash Fallback (Quarantined)"
                    isEmbedModelLoaded = true
                    return@withLock
                }

                val cachePath = ctx?.cacheDir?.path
                val nativeLibDir = ctx?.applicationInfo?.nativeLibraryDir
                val backendsToTry = buildList {
                    if (shouldPreferNpuForEmbeddingFile(modelHandle.fileName) && !nativeLibDir.isNullOrBlank()) {
                        add("NPU" to Backend.NPU(nativeLibDir))
                    }
                    add("CPU" to Backend.CPU())
                    add("GPU" to Backend.GPU())
                }
                var initialized = false
                var lastErr: Throwable? = null

                val directReadable = modelHandle.directFile
                    ?.takeIf { ModelStorageManager.canOpenPosixRead(it) }

                if (directReadable != null) {
                    val embedVerify = runCatching { ModelIntegrityVerifier.verifyOrPinModel(directReadable) }
                        .getOrElse { err ->
                            ModelIntegrityVerifier.VerificationResult(false, 0L, "", err.message ?: "Unreadable")
                        }
                    if (!embedVerify.ok) {
                        Log.e(TAG, "Embedding model integrity check failed for ${modelHandle.fileName}: ${embedVerify.status}")
                        _embeddingStatus.value = "Hash Fallback (Integrity)"
                        isEmbedModelLoaded = true
                        return@withLock
                    }
                    for ((label, backend) in backendsToTry) {
                        try {
                            val config = EmbeddingEngineConfig(
                                modelPath = directReadable.absolutePath,
                                backend = backend,
                                cacheDir = cachePath
                            )
                            val engine = EmbeddingEngine(config)
                            writeInitPendingSentinel(ctx?.filesDir, modelHandle.fileName)
                            engine.initialize()
                            deleteInitPendingSentinel(ctx?.filesDir, modelHandle.fileName)
                            embeddingEngine = engine
                            loadedEmbeddingModelPath = modelKey
                            _activeEmbedModelName.value = modelHandle.fileName
                            _isNativeEmbeddingActive.value = true
                            _embeddingStatus.value = "EmbeddingGemma ($label)"
                            isEmbedModelLoaded = true
                            initialized = true
                            Log.i(TAG, "Initialized native EmbeddingEngine ($label): ${modelHandle.fileName}")
                            break
                        } catch (err: Throwable) {
                            lastErr = err
                            Log.w(TAG, "EmbeddingEngine init failed on $label for ${modelHandle.fileName}: ${err.message}")
                        }
                    }
                } else if (modelHandle.contentUri != null && ctx != null) {
                    val uriVerify = runCatching {
                        ModelIntegrityVerifier.verifyOrPinUri(
                            context = ctx,
                            fileName = modelHandle.fileName,
                            uri = modelHandle.contentUri,
                            sizeBytes = modelHandle.sizeBytes,
                            lastModifiedMs = modelHandle.lastModifiedMs
                        )
                    }.getOrElse { err ->
                        ModelIntegrityVerifier.VerificationResult(false, 0L, "", err.message ?: "Unreadable")
                    }
                    if (!uriVerify.ok) {
                        Log.e(TAG, "Embedding URI integrity check failed for ${modelHandle.fileName}: ${uriVerify.status}")
                        _embeddingStatus.value = "Hash Fallback (Integrity)"
                        isEmbedModelLoaded = true
                        return@withLock
                    }
                    // Prefer zero-copy modelFd on SAF URIs first.
                    for ((label, backend) in backendsToTry) {
                        val pfd = ModelStorageManager.openReadOnlyFileDescriptor(ctx, modelHandle) ?: continue
                        try {
                            val config = EmbeddingEngineConfig(
                                modelFd = pfd.detachFd(),
                                backend = backend,
                                cacheDir = cachePath
                            )
                            val engine = EmbeddingEngine(config)
                            writeInitPendingSentinel(ctx.filesDir, modelHandle.fileName)
                            engine.initialize()
                            deleteInitPendingSentinel(ctx.filesDir, modelHandle.fileName)
                            embeddingEngine = engine
                            loadedEmbeddingModelPath = modelKey
                            _activeEmbedModelName.value = modelHandle.fileName
                            _isNativeEmbeddingActive.value = true
                            _embeddingStatus.value = "EmbeddingGemma ($label)"
                            isEmbedModelLoaded = true
                            initialized = true
                            Log.i(TAG, "Initialized native EmbeddingEngine via FD ($label): ${modelHandle.fileName}")
                            break
                        } catch (err: Throwable) {
                            lastErr = err
                            runCatching { pfd.close() }
                            Log.w(TAG, "EmbeddingEngine FD init failed on $label for ${modelHandle.fileName}: ${err.message}")
                        }
                    }

                    if (!initialized) {
                        val staged = ModelStorageManager.resolveReadablePathForNativeEngine(ctx, modelHandle)
                        val stagedVerify = if (staged != null && staged.exists()) {
                            runCatching { ModelIntegrityVerifier.verifyOrPinModel(staged) }
                                .getOrElse { err ->
                                    ModelIntegrityVerifier.VerificationResult(false, 0L, "", err.message ?: "Unreadable")
                                }
                        } else {
                            ModelIntegrityVerifier.VerificationResult(false, 0L, "", "Missing staged file")
                        }
                        if (staged != null && staged.exists() && stagedVerify.ok) {
                            for ((label, backend) in backendsToTry) {
                                try {
                                    val config = EmbeddingEngineConfig(
                                        modelPath = staged.absolutePath,
                                        backend = backend,
                                        cacheDir = cachePath
                                    )
                                    val engine = EmbeddingEngine(config)
                                    writeInitPendingSentinel(ctx.filesDir, modelHandle.fileName)
                                    engine.initialize()
                                    deleteInitPendingSentinel(ctx.filesDir, modelHandle.fileName)
                                    embeddingEngine = engine
                                    loadedEmbeddingModelPath = modelKey
                                    _activeEmbedModelName.value = modelHandle.fileName
                                    _isNativeEmbeddingActive.value = true
                                    _embeddingStatus.value = "EmbeddingGemma ($label)"
                                    isEmbedModelLoaded = true
                                    initialized = true
                                    Log.i(TAG, "Initialized native EmbeddingEngine via cache ($label): ${modelHandle.fileName}")
                                    break
                                } catch (err: Throwable) {
                                    lastErr = err
                                    Log.w(TAG, "EmbeddingEngine staged init failed on $label for ${modelHandle.fileName}: ${err.message}")
                                }
                            }
                        }
                    }
                }

                if (!initialized) {
                    Log.w(
                        TAG,
                        "Native EmbeddingEngine unavailable for ${modelHandle.fileName} (${lastErr?.message}); using hash fallback."
                    )
                    embeddingEngine = null
                    loadedEmbeddingModelPath = null
                    _isNativeEmbeddingActive.value = false
                    _embeddingStatus.value = "Hash Fallback"
                    isEmbedModelLoaded = true
                }
            }
        }
    }

    fun unloadEmbeddingModel() {
        embeddingScope.launch {
            embeddingMutex.withLock {
                runCatching { embeddingEngine?.close() }
                embeddingEngine = null
                loadedEmbeddingModelPath = null
                _isNativeEmbeddingActive.value = false
                _embeddingStatus.value = "Hash Fallback"
                embeddingFileCache.clear()
            }
        }
    }

    fun unloadModels() {
        try {
            closePooledConversationLocked()
            fastEngine?.close()
            chatEngine?.close()
        } catch (e: Exception) {
            Log.e(TAG, "Error closing engines: ${e.message}")
        } finally {
            fastEngine = null
            chatEngine = null
            isFastModelLoaded = false
            isChatModelLoaded = false
            isAudioInputSupported = false
            _fastChatModelName.value = null
            _engineState.value = ModelEngineState.NO_MODEL_INSTALLED
            setBaseBackendStatus("Engine Unloaded")
            unloadEmbeddingModel()
        }
    }

    fun sanitizeVisibleOutput(raw: String): String {
        var cleaned = raw
            .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("</?think>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<\\|channel\\|?>[\\s\\S]*?<\\|?channel\\|>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("<\\|tool_call>.*?<tool_call\\|>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)), "")
            .replace(Regex("<\\|tool_call>[\\s\\S]*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\[Stream interrupted:[\s\S]*$""", RegexOption.IGNORE_CASE), "")

        // Kill orphan closing channel tags (keep only visible text after the last <channel|> / <|channel|>)
        val lastOrphanClose = Regex("<\\|?channel\\|>", RegexOption.IGNORE_CASE).findAll(cleaned).lastOrNull()
        if (lastOrphanClose != null) {
            cleaned = cleaned.substring(lastOrphanClose.range.last + 1)
        }

        return cleaned
            .replace(Regex("<\\|channel\\|?>|<\\|?channel\\|>", RegexOption.IGNORE_CASE), "")
            .trim()
    }

    fun splitThoughtAndReply(raw: String): Pair<String, String> {
        val thinkRegex = Regex(
            """(?:<think>([\s\S]*?)</think>|<\|channel>thought\s*([\s\S]*?)<channel\|>)""",
            RegexOption.IGNORE_CASE
        )
        val match = thinkRegex.find(raw)

        return if (match != null) {
            val thought = (match.groupValues.getOrNull(1).orEmpty() + "\n" + match.groupValues.getOrNull(2).orEmpty()).trim()
            val visible = sanitizeVisibleOutput(raw.replace(thinkRegex, ""))
            thought to visible
        } else {
            val openXmlMatch = Regex("<think>", RegexOption.IGNORE_CASE).find(raw)
            val openChannelMatch = Regex("<\\|channel>thought", RegexOption.IGNORE_CASE).find(raw)
            val firstOpen = listOfNotNull(openXmlMatch, openChannelMatch).minByOrNull { it.range.first }

            if (firstOpen != null) {
                val thought = raw.substring(firstOpen.range.last + 1).trim()
                val visible = sanitizeVisibleOutput(raw.substring(0, firstOpen.range.first))
                thought to visible
            } else {
                "" to sanitizeVisibleOutput(raw)
            }
        }
    }

    /**
     * Detects Gemma 4 thinking degeneration loops in real time so we never burn 60s repeating a clause.
     */
    private fun detectThinkingLoop(thought: String): Boolean {
        if (thought.length > 2000) return true

        val lines = thought.split('\n')
            .map { it.trim().lowercase(Locale.US).replace(Regex("""\s+"""), " ") }
            .filter { it.length >= 20 }
        if (lines.size >= 3) {
            val counts = HashMap<String, Int>(lines.size)
            for (line in lines) {
                val c = (counts[line] ?: 0) + 1
                if (c >= 3) return true
                counts[line] = c
            }
        }

        // Catch inline sentence loops even without newlines
        if (thought.length >= 240) {
            val tail = thought.takeLast(360).lowercase(Locale.US).replace(Regex("""\s+"""), " ")
            if (tail.length >= 96) {
                val probe = tail.takeLast(32)
                var occurrences = 0
                var idx = tail.indexOf(probe)
                while (idx >= 0) {
                    occurrences++
                    if (occurrences >= 3) return true
                    idx = tail.indexOf(probe, idx + 16)
                }
            }
        }
        return false
    }

    private fun samplerForMode(enableThinking: Boolean): SamplerConfig =
        if (enableThinking) {
            // Official Gemma 4 thinking sampler (prevents low-temp repetition attractors)
            SamplerConfig(topK = 64, topP = 0.95, temperature = 1.0)
        } else {
            SamplerConfig(topK = 40, topP = 0.95, temperature = 0.8)
        }

    suspend fun buildSelectiveContext(
        db: SynapseDatabase?,
        userPrompt: String
    ): Pair<String, String> = withContext(Dispatchers.IO) {
        if (db == null) return@withContext "" to ""
        val trimmed = userPrompt.trim()
        val lower = trimmed.lowercase(Locale.US)
        val wordCount = trimmed.split(Regex("\\s+")).count { it.isNotBlank() }

        val explicitVaultLookup = listOf(
            "recipe", "ingredients", "steps", "how do i make", "curry", "sauce", "ziti", "stock",
            "note", "notes", "vault", "obsidian", "remember", "what did i", "my research",
            "library", "brief", "article", "read about", "odysseus", "ideas", "project"
        ).any { lower.contains(it) }

        // Never run RAG on short casual replies unless explicitly asking for a note/recipe
        if (wordCount <= 5 && !explicitVaultLookup) {
            return@withContext "" to ""
        }

        // Skip RAG on direct schedule/task/reminder/grocery CRUD — SituationCompiler already injects exact state
        val isDirectActionCrud = listOf(
            "remind me", "set a reminder", "add a task", "add task", "move ", "reschedule",
            "calendar", "appointment", "meeting", "schedule ", "cron", "check off", "complete ",
            "delete ", "remove ", "grocery", "groceries", "shopping list", "pantry", "fridge",
            "freezer", "off day", "off-day", "my shift", "go to work", "need to "
        ).any { lower.contains(it) }
        if (isDirectActionCrud && !explicitVaultLookup) {
            return@withContext "" to ""
        }

        val excludedDocTokens = listOf(
            "mark soul", "mark_soul", "system state", "system_state",
            "work_schedule", "work schedule", "active_tasks", "preferences"
        )

        val toolTraces = mutableListOf<String>()
        val contextBlocks = mutableListOf<String>()
        val isoStampFmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US)

        try {
            val hits = VectorSearch.hybridSearch(db, trimmed, topK = 5)
            val relevantHits = hits
                .filter { hit ->
                    val combinedName = "${hit.folder}/${hit.title}".lowercase(Locale.US)
                    excludedDocTokens.none { combinedName.contains(it) }
                }
                .filter { hit -> hit.cosineScore >= 0.56 && hit.score >= 0.45 }
                .take(2)

            if (relevantHits.isNotEmpty()) {
                val hitSummary = relevantHits.joinToString(" • ") {
                    "${it.folder}/${it.title} (${String.format(Locale.US, "%.2f", it.cosineScore)})"
                }
                toolTraces.add("🧠 ${_activeEmbedModelName.value}: $hitSummary")

                val ragBlock = buildString {
                    appendLine("<temporally_anchored_vault_rag>")
                    appendLine("TEMPORAL RAG RULE: Trust newer Last-Modified timestamps when notes conflict. Preserve recipe quantities verbatim.")
                    relevantHits.forEach { hit ->
                        val fileObj = File(MarkConfig.VAULT_ROOT, "${hit.folder}/${hit.title}.md")
                            .takeIf { it.exists() }
                            ?: File(MarkConfig.VAULT_ROOT, hit.title).takeIf { it.exists() }
                        val modifiedMillis = fileObj?.lastModified()?.takeIf { it > 0L }
                            ?: (System.currentTimeMillis() - (hit.daysAgo * 86_400_000L))
                        val modifiedIso = isoStampFmt.format(Date(modifiedMillis))

                        val charLimit = if (explicitVaultLookup || hit.folder.contains("04_Library", true)) 1000 else 450
                        val safeTitle = PromptBudgeter.sanitizeUntrustedText(hit.title)
                        val safeContent = PromptBudgeter.sanitizeUntrustedText(hit.content).take(charLimit)
                        appendLine("--- ${hit.folder}/$safeTitle (Last-Modified: $modifiedIso) ---")
                        appendLine(safeContent)
                    }
                    appendLine("</temporally_anchored_vault_rag>")
                }
                contextBlocks.add(ragBlock)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Synapse RAG lookup skipped: ${e.message}")
        }

        toolTraces.joinToString("\n") to contextBlocks.joinToString("\n\n")
    }

    val isReadyForStatelessAudio: Boolean
        get() = isChatModelLoaded && chatEngine != null

    /**
     * Stateless, lightweight single-turn helper for the voice-first `+ New Project` slideshow.
     * Supports raw 16kHz WAV audio (<= 25s) or text without touching the pooled Ask Mark session.
     * Returns `null` immediately when the local model is not loaded so deterministic fallback runs instantly.
     */
    suspend fun runStatelessProjectTurn(
        prompt: String,
        systemInstruction: String,
        audioWavBytes: ByteArray? = null
    ): String? {
        val engine = chatEngine
        if (!isChatModelLoaded || engine == null) return null
        return priorityCoordinator.withLane(
            lane = LlmExecutionLane.FOREGROUND_USER,
            onPreemptBackground = null
        ) { _ ->
            withContext(llmDispatcher) {
                inferenceMutex.withLock {
                    val activeEngine = chatEngine
                    if (!isChatModelLoaded || activeEngine == null) return@withLock null
                    var conversation: Conversation? = null
                    try {
                        val convConfig = ConversationConfig(
                            systemInstruction = Contents.of(systemInstruction.take(1600)),
                            tools = emptyList(),
                            thinkingConfig = ThinkingConfig(
                                enableThinking = false,
                                thinkingTokenBudget = 0
                            ),
                            samplerConfig = samplerForMode(enableThinking = false)
                        )
                        conversation = activeEngine.createConversation(convConfig)
                        val reply = if (audioWavBytes != null && audioWavBytes.isNotEmpty()) {
                            conversation.sendMessage(
                                Contents.of(
                                    Content.AudioBytes(audioWavBytes),
                                    Content.Text(prompt.take(2400))
                                )
                            )
                        } else {
                            conversation.sendMessage(prompt.take(2400))
                        }
                        sanitizeVisibleOutput(reply.toString()).takeIf { it.isNotBlank() }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        Log.w(TAG, "Stateless project turn skipped: ${e.message}", e)
                        null
                    } finally {
                        runCatching { conversation?.close() }
                    }
                }
            }
        }
    }

    /**
     * Executes a fresh, stateless Gemma 4 E4B conversation scoped strictly to ONE [ToolProvider]
     * for onboarding slide persistence. Never mutates [activePool].
     * Returns true if inference completed cleanly within [timeoutMs], false otherwise.
     */
    suspend fun runStatelessSingleToolTurn(
        systemInstruction: String,
        userPrompt: String,
        toolProvider: ToolProvider,
        timeoutMs: Long = 12_000L
    ): Boolean {
        val engine = chatEngine
        if (!isChatModelLoaded || engine == null) return false
        return priorityCoordinator.withLane(
            lane = LlmExecutionLane.FOREGROUND_USER
        ) {
            withContext(llmDispatcher) {
                inferenceMutex.withLock {
                    val activeEngine = chatEngine
                    if (!isChatModelLoaded || activeEngine == null) return@withLock false
                    var conversation: Conversation? = null
                    try {
                        val convConfig = ConversationConfig(
                            systemInstruction = Contents.of(systemInstruction.take(1800)),
                            tools = listOf(toolProvider),
                            thinkingConfig = ThinkingConfig(
                                enableThinking = false,
                                thinkingTokenBudget = 0
                            ),
                            samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2)
                        )
                        conversation = activeEngine.createConversation(convConfig)
                        val activeConv = conversation
                        val completed = withTimeoutOrNull(timeoutMs) {
                            activeConv.sendMessage(userPrompt.take(1600))
                            true
                        }
                        if (completed == null) {
                            runCatching { activeConv.cancelProcess() }
                            false
                        } else {
                            true
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (t: Throwable) {
                        Log.w(TAG, "Stateless onboarding tool turn skipped: ${t.message}")
                        false
                    } finally {
                        runCatching { conversation?.close() }
                    }
                }
            }
        }
    }

    suspend fun generateBackgroundChat(
        prompt: String,
        systemInstruction: String = "",
        enableThinking: Boolean = false,
        tools: List<ToolProvider> = emptyList()
    ): String = generateChat(
        prompt = prompt,
        systemInstruction = systemInstruction,
        enableThinking = enableThinking,
        tools = tools,
        isBackground = true
    )

    suspend fun generateChat(
        prompt: String,
        systemInstruction: String = "",
        enableThinking: Boolean = false,
        tools: List<ToolProvider> = emptyList(),
        isBackground: Boolean = false
    ): String {
        if (isBackground && (isForegroundRequested() || RuntimeHygieneMonitor.shouldPauseBackgroundJobs() || RuntimeHygieneMonitor.shouldDeferNonInteractive())) {
            return ""
        }
        val execLane = if (isBackground) LlmExecutionLane.BACKGROUND_MAINTENANCE else LlmExecutionLane.FOREGROUND_USER
        return priorityCoordinator.withLane(
            lane = execLane,
            onPreemptBackground = if (isBackground) {
                { runCatching { activeBackgroundConversation.get()?.cancelProcess() } }
            } else null
        ) { shouldYield ->
            withContext(llmDispatcher) {
                inferenceMutex.withLock {
                    if (isBackground && (shouldYield() || RuntimeHygieneMonitor.shouldPauseBackgroundJobs())) {
                        return@withLock ""
                    }
                    val preferFast = RuntimeHygieneMonitor.shouldPreferFastLane() &&
                        tools.isEmpty() && isFastModelLoaded && fastEngine != null
                    val engine = if (preferFast) fastEngine else chatEngine
                    if (engine == null || (!preferFast && !isChatModelLoaded)) {
                        return@withLock "Model offline: Add your .litertlm model in ${VaultStorageManager.currentModelsLocationLabel()}."
                    }

                    if (activePool?.usedFastEngine == preferFast) {
                        closePooledConversationLocked("background_generate_chat")
                    }

                    var conversation: Conversation? = null
                    return@withLock try {
                        val sysText = systemInstruction.ifBlank {
                            "You are Mark, a sharp executive assistant, sous-chef, and Second Brain organizer. Speak directly to the user as 'you'."
                        }.take(3000)
                        val safePrompt = PromptBudgeter.stripControlTokensOnly(prompt).take(6000)

                        val effectiveThinking = enableThinking && !preferFast
                        val convConfig = ConversationConfig(
                            systemInstruction = Contents.of(sysText),
                            tools = tools,
                            thinkingConfig = ThinkingConfig(
                                enableThinking = effectiveThinking,
                                thinkingTokenBudget = if (effectiveThinking) THINKING_TOKEN_BUDGET else 0
                            ),
                            samplerConfig = samplerForMode(effectiveThinking)
                        )

                        conversation = engine.createConversation(convConfig)
                        if (isBackground) {
                            activeBackgroundConversation.set(conversation)
                            if (shouldYield()) {
                                return@withLock ""
                            }
                        }
                        val reply = conversation.sendMessage(safePrompt)
                        sanitizeVisibleOutput(reply.toString())
                    } catch (ce: CancellationException) {
                        if (isBackground) "" else throw ce
                    } catch (e: Exception) {
                        if (isBackground && shouldYield()) {
                            ""
                        } else {
                            Log.e(TAG, "Error during generateChat: ${e.message}", e)
                            "Inference error: ${e.message}"
                        }
                    } finally {
                        if (isBackground && conversation != null) {
                            activeBackgroundConversation.compareAndSet(conversation, null)
                        }
                        runCatching { conversation?.close() }
                    }
                }
            }
        }
    }

    suspend fun generateConstrainedJson(
        prompt: String,
        systemInstruction: String,
        jsonSchema: String,
        isBackground: Boolean = false
    ): String? {
        if (!isChatModelLoaded || chatEngine == null) return null
        if (isBackground && (isForegroundRequested() || RuntimeHygieneMonitor.shouldPauseBackgroundJobs() || RuntimeHygieneMonitor.shouldDeferNonInteractive())) {
            return null
        }
        val execLane = if (isBackground) LlmExecutionLane.BACKGROUND_MAINTENANCE else LlmExecutionLane.FOREGROUND_USER
        return priorityCoordinator.withLane(
            lane = execLane,
            onPreemptBackground = if (isBackground) {
                { runCatching { activeBackgroundConversation.get()?.cancelProcess() } }
            } else null
        ) { shouldYield ->
            withContext(llmDispatcher) {
                inferenceMutex.withLock {
                    if (isBackground && (shouldYield() || RuntimeHygieneMonitor.shouldPauseBackgroundJobs())) {
                        return@withLock null
                    }
                    val engine = chatEngine
                    if (!isChatModelLoaded || engine == null) return@withLock null

                    if (activePool?.usedFastEngine == false) {
                        closePooledConversationLocked("constrained_json")
                    }

                    var conversation: Conversation? = null
                    try {
                        val convConfig = ConversationConfig(
                            systemInstruction = Contents.of(systemInstruction.take(2400)),
                            tools = emptyList(),
                            enableResponseFormat = true,
                            thinkingConfig = ThinkingConfig(
                                enableThinking = false,
                                thinkingTokenBudget = 0
                            ),
                            samplerConfig = SamplerConfig(topK = 20, topP = 0.9, temperature = 0.2)
                        )
                        conversation = engine.createConversation(convConfig)
                        if (isBackground) {
                            activeBackgroundConversation.set(conversation)
                            if (shouldYield()) return@withLock null
                        }
                        val reply = conversation.sendMessage(
                            text = prompt.take(4000),
                            responseFormat = ResponseFormat.json(jsonSchema)
                        )
                        sanitizeVisibleOutput(reply.toString()).trim().takeIf { it.isNotBlank() }
                    } catch (e: Exception) {
                        if (!isBackground || !shouldYield()) {
                            Log.e(TAG, "Error during generateConstrainedJson: ${e.message}", e)
                        }
                        null
                    } finally {
                        if (isBackground && conversation != null) {
                            activeBackgroundConversation.compareAndSet(conversation, null)
                        }
                        runCatching { conversation?.close() }
                    }
                }
            }
        }
    }

    fun generateChatStream(
        prompt: String,
        systemInstruction: String = "",
        recentTurns: List<SessionTurn> = emptyList(),
        ragAndWebContext: String = "",
        enableThinking: Boolean = false,
        tools: List<ToolProvider> = emptyList(),
        liveContextBlock: String = "",
        sessionKey: String? = null,
        station: MarkStation? = null,
        lane: BrigadeLane = BrigadeLane.DEEP_E4B,
        audioWavBytes: ByteArray? = null,
        contextTier: ContextTier = ContextTier.TIER_2_INTERACTIVE_CHAT,
        toolsSignature: String = ""
    ): Flow<String> = channelFlow {
        priorityCoordinator.withLane(LlmExecutionLane.FOREGROUND_USER) { _ ->
            withContext(llmDispatcher) {
                inferenceMutex.withLock {
                    val hasAudio = audioWavBytes != null && audioWavBytes.isNotEmpty() && isAudioInputSupported
                    val thermalPreferFast = RuntimeHygieneMonitor.shouldPreferFastLane() && !hasAudio && tools.isEmpty()
                    val effectiveLane = if (thermalPreferFast && isFastModelLoaded && fastEngine != null) {
                        BrigadeLane.FAST_E2B
                    } else {
                        lane
                    }
                    val useFastHardware = (!hasAudio && effectiveLane == BrigadeLane.FAST_E2B && isFastModelLoaded && fastEngine != null)
                    val engine = if (useFastHardware) fastEngine else chatEngine
                    if (engine == null || (!useFastHardware && !isChatModelLoaded)) {
                        send("Model offline: Place your `.litertlm` file in `${VaultStorageManager.currentModelsLocationLabel()}`.")
                        return@withLock
                    }

                    val effectiveThinking = when {
                        effectiveLane == BrigadeLane.FAST_E2B -> false
                        else -> enableThinking
                    }
                    val laneDisplay = when {
                        hasAudio && !effectiveThinking -> "Audio + E4B (No-Think)"
                        hasAudio -> "Audio + E4B + Think"
                        useFastHardware && thermalPreferFast -> "Fast E2B GPU (Thermal)"
                        useFastHardware -> "Fast E2B GPU"
                        effectiveLane == BrigadeLane.FAST_E2B -> "Fast E4B (No-Think)"
                        else -> "Deep E4B + Think"
                    }

                    val budgeted = PromptBudgeter.buildBudgetedTurn(
                        systemInstruction = systemInstruction.ifBlank { "You are Mark, a sharp personal assistant." },
                        liveContextBlock = liveContextBlock,
                        ragContext = ragAndWebContext,
                        recentTurns = recentTurns.takeLast(4),
                        userPrompt = prompt,
                        sanitizeTurn = { sanitizeVisibleOutput(it) },
                        tier = contextTier
                    )

                    val audioTokensEstimate = if (hasAudio) estimateAudioTokensFromWav(audioWavBytes) else 0

                    val canPool = !sessionKey.isNullOrBlank() && station != null
                    val existingPool = activePool
                    val kvMissReason = when {
                        !canPool -> "unpooled"
                        existingPool == null -> lastEvictionReason
                        existingPool.sessionKey != sessionKey -> "key_mismatch"
                        existingPool.station != station -> "station_mismatch"
                        existingPool.lane != lane -> "lane_mismatch"
                        existingPool.enableThinking != effectiveThinking -> "think_mismatch"
                        existingPool.usedFastEngine != useFastHardware -> "engine_mismatch"
                        existingPool.toolsSignature != toolsSignature -> "tools_mismatch"
                        existingPool.turnCount >= MAX_WARM_TURNS -> "turn_cap(${existingPool.turnCount})"
                        shouldEvictWarmPoolForTokens(existingPool.estimatedTokens, audioTokensEstimate) ->
                            "token_cap(${existingPool.estimatedTokens}+audio:$audioTokensEstimate)"
                        else -> ""
                    }
                    var usedWarmPool = kvMissReason.isEmpty()

                    val trimmedLiveCtx = liveContextBlock.trim()
                    val liveCtxHash = trimmedLiveCtx.hashCode()

                    val requestStartMs = System.currentTimeMillis()
                    var firstTokenMs = 0L
                    var emittedChunks = 0
                    var inputTokensEstimate = budgeted.estimatedInputTokens + audioTokensEstimate

                    fun createFreshPooledConversation(resetReason: String): Pair<Conversation, String> {
                        closePooledConversationLocked(resetReason)
                        val convConfig = ConversationConfig(
                            systemInstruction = Contents.of(budgeted.systemPrefix),
                            tools = tools,
                            thinkingConfig = ThinkingConfig(
                                enableThinking = effectiveThinking,
                                thinkingTokenBudget = if (effectiveThinking) THINKING_TOKEN_BUDGET else 0
                            ),
                            samplerConfig = samplerForMode(effectiveThinking)
                        )
                        val freshConversation = engine.createConversation(convConfig)
                        val freshEstimate = budgeted.estimatedInputTokens + audioTokensEstimate
                        if (canPool && sessionKey != null && station != null) {
                            activePool = PooledConversation(
                                sessionKey = sessionKey,
                                station = station,
                                lane = lane,
                                enableThinking = effectiveThinking,
                                usedFastEngine = useFastHardware,
                                conversation = freshConversation,
                                toolsSignature = toolsSignature,
                                turnCount = 0,
                                estimatedTokens = freshEstimate,
                                lastLiveContextHash = liveCtxHash
                            )
                        }
                        return freshConversation to budgeted.dynamicTail
                    }

                    try {
                        var activeConversation: Conversation
                        var payloadToSend: String

                        if (usedWarmPool && existingPool != null) {
                            activeConversation = existingPool.conversation
                            val liveCtxChanged = trimmedLiveCtx.isNotBlank() && liveCtxHash != existingPool.lastLiveContextHash
                            val safeRag = PromptBudgeter.sanitizeUntrustedText(ragAndWebContext)
                            val safePrompt = PromptBudgeter.sanitizeUntrustedText(prompt)
                            payloadToSend = buildString {
                                if (liveCtxChanged) {
                                    appendLine(PromptBudgeter.stripControlTokensOnly(trimmedLiveCtx).take(2200))
                                    appendLine()
                                }
                                if (safeRag.isNotBlank()) {
                                    appendLine("## Retrieved Vault Context")
                                    appendLine(safeRag.take(1200))
                                    appendLine()
                                }
                                append("User: ${safePrompt.take(2400)}")
                            }
                            if (liveCtxChanged) existingPool.lastLiveContextHash = liveCtxHash
                            inputTokensEstimate = (payloadToSend.length / 4).coerceAtLeast(1) + audioTokensEstimate
                        } else {
                            val (freshConv, freshPayload) = createFreshPooledConversation("session_reset:$kvMissReason")
                            activeConversation = freshConv
                            payloadToSend = freshPayload
                            inputTokensEstimate = budgeted.estimatedInputTokens + audioTokensEstimate
                        }

                        var openedThought = false
                        var closedThought = false
                        val thoughtBuffer = StringBuilder()
                        var loopAborted = false
                        var retriedWarmAudio = false

                        while (true) {
                            val messageStream = if (hasAudio) {
                                val audioContents = Contents.of(
                                    Content.AudioBytes(audioWavBytes!!),
                                    Content.Text(payloadToSend)
                                )
                                activeConversation.sendMessageAsync(audioContents)
                            } else {
                                activeConversation.sendMessageAsync(payloadToSend)
                            }

                            try {
                                messageStream.collect { chunk ->
                                    val thoughtChunk = chunk.channels["thought"].orEmpty()
                                    val visibleChunk = chunk.toString()

                                    if (thoughtChunk.isNotEmpty()) {
                                        if (!openedThought) {
                                            send("<think>\n")
                                            openedThought = true
                                        }
                                        if (firstTokenMs == 0L) firstTokenMs = System.currentTimeMillis()
                                        emittedChunks++
                                        thoughtBuffer.append(thoughtChunk)
                                        send(thoughtChunk)

                                        if (thoughtBuffer.length >= 220 && detectThinkingLoop(thoughtBuffer.toString())) {
                                            loopAborted = true
                                            throw RepetitionLoopAbort()
                                        }
                                    }
                                    if (visibleChunk.isNotEmpty()) {
                                        if (openedThought && !closedThought) {
                                            send("\n</think>\n")
                                            closedThought = true
                                        }
                                        if (firstTokenMs == 0L) firstTokenMs = System.currentTimeMillis()
                                        emittedChunks++
                                        send(visibleChunk)
                                    }
                                }
                                break
                            } catch (_: RepetitionLoopAbort) {
                                loopAborted = true
                                closePooledConversationLocked("loop_abort")
                                if (openedThought && !closedThought) {
                                    send("\n</think>\n")
                                    closedThought = true
                                }
                                send("\n[Stream interrupted: Thinking repetition loop aborted]")
                                break
                            } catch (ce: CancellationException) {
                                throw ce
                            } catch (e: Exception) {
                                if (hasAudio && usedWarmPool && !retriedWarmAudio && emittedChunks == 0) {
                                    retriedWarmAudio = true
                                    usedWarmPool = false
                                    Log.w(
                                        TAG,
                                        "Warm-pooled audio turn failed before first token (${e.message}); retrying once on fresh Conversation"
                                    )
                                    val (freshConv, freshPayload) = createFreshPooledConversation("audio_warm_retry")
                                    activeConversation = freshConv
                                    payloadToSend = freshPayload
                                    inputTokensEstimate = budgeted.estimatedInputTokens + audioTokensEstimate
                                    continue
                                }
                                throw e
                            }
                        }

                        if (openedThought && !closedThought) {
                            send("\n</think>\n")
                        }

                        if (!loopAborted) {
                            if (canPool) {
                                activePool?.let { pool ->
                                    pool.turnCount += 1
                                    // Fresh conversations already seeded estimatedTokens with inputTokensEstimate
                                    pool.estimatedTokens += if (usedWarmPool) {
                                        inputTokensEstimate + emittedChunks
                                    } else {
                                        emittedChunks
                                    }
                                }
                            } else {
                                runCatching { activeConversation.close() }
                            }
                        }
                    } catch (ce: CancellationException) {
                        closePooledConversationLocked("cancelled")
                        throw ce
                    } catch (e: Exception) {
                        Log.e(TAG, "Stream error: ${e.message}", e)
                        closePooledConversationLocked("stream_error")
                        send("\n[Stream interrupted: ${e.message}]")
                    } finally {
                        val endMs = System.currentTimeMillis()
                        val ttft = if (firstTokenMs > 0L) (firstTokenMs - requestStartMs) else 0L
                        val nativeMb = android.os.Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)
                        val runtime = Runtime.getRuntime()
                        val jvmMb = (runtime.totalMemory() - runtime.freeMemory()) / (1024L * 1024L)
                        val tempC = appContext?.let { readDeviceTempCelsius(it) } ?: 0f
                        val decodeMs = if (firstTokenMs > 0L) (endMs - firstTokenMs) else 0L
                        val tps = if (emittedChunks >= 2 && decodeMs >= 10L) {
                            ((emittedChunks - 1) / (decodeMs / 1000.0))
                        } else 0.0
                        _lastMetrics.value = InferenceMetrics(
                            ttftMs = ttft,
                            tokensPerSec = tps,
                            totalTokens = emittedChunks,
                            totalDurationMs = endMs - requestStartMs,
                            nativeHeapMb = nativeMb,
                            jvmHeapMb = jvmMb,
                            estimatedPromptTokens = inputTokensEstimate,
                            initDurationMs = lastInitDurationMs,
                            batteryTempC = tempC,
                            laneUsed = laneDisplay,
                            kvCacheHit = usedWarmPool,
                            kvMissReason = kvMissReason
                        )
                    }
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    suspend fun generateFileEmbedding(file: File, textProvider: () -> String): List<Float> {
        val lastMod = file.lastModified()
        val cacheKey = "${file.absolutePath}|${_activeEmbedModelName.value}|${_isNativeEmbeddingActive.value}|eg2v2"
        val cached = embeddingFileCache[cacheKey]
        if (cached != null && cached.first == lastMod) {
            return cached.second
        }
        val vec = generateEmbedding(textProvider(), title = file.nameWithoutExtension)
        if (vec.isNotEmpty()) {
            embeddingFileCache[cacheKey] = lastMod to vec
        }
        return vec
    }

    suspend fun generateEmbedding(text: String, title: String = "none"): List<Float> = withContext(Dispatchers.IO) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return@withContext emptyList()

        val nativeVec: List<Float>? = embeddingMutex.withLock {
            val engine = embeddingEngine ?: return@withLock null
            if (!engine.isInitialized()) return@withLock null
            runCatching {
                val cleanTitle = title.trim().ifBlank { "none" }
                val formatted = if (
                    trimmed.startsWith("title:", ignoreCase = true) ||
                    trimmed.startsWith("task:", ignoreCase = true)
                ) {
                    trimmed
                } else {
                    "title: $cleanTitle | text: $trimmed"
                }
                val safeInput = formatted.take(2048)
                val response = engine.computeEmbedding(
                    contents = listOf(InputData.Text(safeInput)),
                    options = EmbeddingOptions(normalize = true)
                )
                val raw = response.embedding
                if (raw.isEmpty()) return@runCatching null
                val out = FloatArray(raw.size)
                var normSq = 0.0f
                for (v in raw) normSq += v * v
                val norm = sqrt(normSq)
                if (norm > 1e-8f) {
                    for (i in raw.indices) out[i] = raw[i] / norm
                } else {
                    raw.copyInto(out)
                }
                out.toList()
            }.onFailure { err ->
                Log.w(TAG, "Native computeEmbedding failed; using hash fallback: ${err.message}")
            }.getOrNull()
        }
        if (nativeVec != null && nativeVec.isNotEmpty()) {
            return@withContext nativeVec
        }

        computeHashEmbedding(trimmed)
    }

    private fun computeHashEmbedding(text: String): List<Float> {
        val dim = 256
        val vec = FloatArray(dim)
        val normalized = text.lowercase(Locale.getDefault()).replace(Regex("[^a-z0-9 ]"), " ")
        val words = normalized.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return emptyList()

        for (word in words) {
            val h = (word.hashCode() and 0x7fffffff) % dim
            vec[h] += 1.0f
            for (i in 0 until word.length - 1) {
                val bg = (word.substring(i, i + 2).hashCode() and 0x7fffffff) % dim
                vec[bg] += 0.5f
            }
        }
        var norm = 0.0f
        for (v in vec) norm += v * v
        norm = sqrt(norm)
        if (norm > 0f) {
            for (i in vec.indices) vec[i] /= norm
        }
        return vec.toList()
    }
}
