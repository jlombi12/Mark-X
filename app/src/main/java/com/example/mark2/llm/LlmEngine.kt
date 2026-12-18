package com.example.mark2.llm

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.util.Log
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.SessionTurn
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
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.sqrt


enum class BrigadeLane(val label: String) {
    TIER0_FAST_PATH("Tier-0 Kotlin"),
    FAST_E2B("Fast Lane"),
    DEEP_E4B("Deep Lane")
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

    private class RepetitionLoopAbort : CancellationException("Thinking repetition loop aborted")

    private val llmDispatcher = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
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
        var turnCount: Int = 0,
        var estimatedTokens: Int = 0,
        var lastLiveContextHash: Int = 0
    )

    private var activePool: PooledConversation? = null
    private var lastEvictionReason: String = "cold_start"

    private val _backendStatus = MutableStateFlow("Initializing Engine...")
    val backendStatus: StateFlow<String> = _backendStatus.asStateFlow()

    private val _activeChatModelName = MutableStateFlow(MarkConfig.DEFAULT_CHAT_MODEL)
    val activeChatModelName: StateFlow<String> = _activeChatModelName.asStateFlow()

    private val _fastChatModelName = MutableStateFlow<String?>(null)
    val fastChatModelName: StateFlow<String?> = _fastChatModelName.asStateFlow()

    private val _activeEmbedModelName = MutableStateFlow(MarkConfig.DEFAULT_EMBED_MODEL)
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
        val dirs = listOf(
            MarkConfig.MODELS_DIR,
            File(MarkConfig.VAULT_ROOT, "10_System/models"),
            File("/sdcard/Download")
        )
        dirs.forEach { dir ->
            if (dir.exists()) {
                dir.listFiles()?.forEach { file ->
                    if (file.isFile && (
                                file.name.endsWith(".litertlm", true) ||
                                        file.name.endsWith(".tflite", true) ||
                                        file.name.endsWith(".gguf", true)
                                )
                    ) {
                        found.add(file.name)
                    }
                }
            }
        }
        return found.toList()
    }

    private fun resolveModelFile(preferredName: String, excludeSubstring: String? = null): File? {
        val candidateDirs = listOf(
            MarkConfig.MODELS_DIR,
            File(MarkConfig.VAULT_ROOT, "10_System/models"),
            File("/sdcard/Download")
        )
        for (dir in candidateDirs) {
            if (!dir.exists()) continue
            val exact = File(dir, preferredName)
            if (exact.exists()) return exact
            val match = dir.listFiles()?.firstOrNull {
                it.isFile &&
                        it.name.endsWith(".litertlm", ignoreCase = true) &&
                        (excludeSubstring == null || !it.name.contains(excludeSubstring, ignoreCase = true)) &&
                        (it.name.equals(preferredName, ignoreCase = true) ||
                                it.name.contains("gemma", ignoreCase = true) ||
                                it.name.contains("qwen", ignoreCase = true))
            }
            if (match != null) return match
        }
        return null
    }

    private fun resolveFastE2bFile(primaryFile: File): File? {
        val candidateDirs = listOf(
            MarkConfig.MODELS_DIR,
            File(MarkConfig.VAULT_ROOT, "10_System/models"),
            File("/sdcard/Download")
        )
        for (dir in candidateDirs) {
            if (!dir.exists()) continue
            val match = dir.listFiles()?.firstOrNull {
                it.isFile &&
                        it.absolutePath != primaryFile.absolutePath &&
                        it.name.endsWith(".litertlm", ignoreCase = true) &&
                        it.name.contains("e2b", ignoreCase = true)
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
        embedModelName: String = _activeEmbedModelName.value
    ): Boolean {
        if (isChatModelLoaded) return true
        if (!priorityCoordinator.isIdle()) return false
        if (RuntimeHygieneMonitor.shouldDeferNonInteractive() || RuntimeHygieneMonitor.shouldPauseBackgroundJobs()) {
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

    @OptIn(ExperimentalApi::class)
    suspend fun loadModels(
        context: Context,
        chatModelName: String = MarkConfig.DEFAULT_CHAT_MODEL,
        embedModelName: String = _activeEmbedModelName.value
    ) = withContext(llmDispatcher) {
        inferenceMutex.withLock {
            appContext = context.applicationContext
            _activeEmbedModelName.value = embedModelName
            isEmbedModelLoaded = true
            switchEmbeddingModel(embedModelName)

            if (isChatModelLoaded && chatEngine != null && _activeChatModelName.value == chatModelName) {
                return@withLock
            }

            closePooledConversationLocked()
            chatEngine?.let { runCatching { it.close() } }
            chatEngine = null
            isChatModelLoaded = false
            isAudioInputSupported = false

            fastEngine?.let { runCatching { it.close() } }
            fastEngine = null
            isFastModelLoaded = false
            _fastChatModelName.value = null

            _backendStatus.value = "Locating $chatModelName..."
            val chatFile = resolveModelFile(chatModelName, excludeSubstring = "e2b")
                ?: resolveModelFile(chatModelName)
            if (chatFile == null || !chatFile.exists()) {
                Log.e(TAG, "No .litertlm model found in ${MarkConfig.MODELS_DIR.absolutePath}")
                _backendStatus.value = "Model Offline (Missing .litertlm)"
                return@withLock
            }

            _backendStatus.value = "Verifying ${chatFile.nameWithoutExtension}..."
            val verify = ModelIntegrityVerifier.verifyOrPinModel(chatFile)
            if (!verify.ok) {
                Log.e(TAG, "Model integrity check failed: ${verify.status}")
                _backendStatus.value = "Integrity Error: ${verify.status}"
                return@withLock
            }

            _activeChatModelName.value = chatFile.name
            val cachePath = context.cacheDir.path
            val initStartMs = System.currentTimeMillis()

            // Disable MTP speculative decoding on GPU to prevent Gemma 4 tool-call delimiter drops
            ExperimentalFlags.enableSpeculativeDecoding = false

            try {
                _backendStatus.value = "Mounting GPU + Audio..."
                val config = EngineConfig(
                    modelPath = chatFile.absolutePath,
                    backend = Backend.GPU(),
                    audioBackend = Backend.CPU(),
                    maxNumTokens = ENGINE_MAX_NUM_TOKENS,
                    cacheDir = cachePath
                )
                val engine = Engine(config)
                engine.initialize()
                chatEngine = engine
                isChatModelLoaded = true
                isAudioInputSupported = true
                lastInitDurationMs = System.currentTimeMillis() - initStartMs
                setBaseBackendStatus("GPU+Audio (${lastInitDurationMs}ms) • ${chatFile.nameWithoutExtension}")
            } catch (audioErr: Exception) {
                Log.w(TAG, "GPU+Audio init failed (${audioErr.message}), retrying GPU text-only...")
                try {
                    val textOnlyConfig = EngineConfig(
                        modelPath = chatFile.absolutePath,
                        backend = Backend.GPU(),
                        maxNumTokens = ENGINE_MAX_NUM_TOKENS,
                        cacheDir = cachePath
                    )
                    val engine = Engine(textOnlyConfig)
                    engine.initialize()
                    chatEngine = engine
                    isChatModelLoaded = true
                    isAudioInputSupported = false
                    lastInitDurationMs = System.currentTimeMillis() - initStartMs
                    setBaseBackendStatus("GPU (${lastInitDurationMs}ms) • ${chatFile.nameWithoutExtension}")
                } catch (e: Exception) {
                    Log.e(TAG, "GPU init failed (${e.message}), falling back to CPU...")
                    try {
                        val cpuConfig = EngineConfig(
                            modelPath = chatFile.absolutePath,
                            backend = Backend.CPU(),
                            maxNumTokens = ENGINE_MAX_NUM_TOKENS,
                            cacheDir = cachePath
                        )
                        val engine = Engine(cpuConfig)
                        engine.initialize()
                        chatEngine = engine
                        isChatModelLoaded = true
                        isAudioInputSupported = false
                        lastInitDurationMs = System.currentTimeMillis() - initStartMs
                        setBaseBackendStatus("CPU Fallback (${lastInitDurationMs}ms) • ${chatFile.nameWithoutExtension}")
                    } catch (inner: Exception) {
                        Log.e(TAG, "CPU fallback failed: ${inner.message}", inner)
                        setBaseBackendStatus("Engine Error: ${inner.message?.take(28)}")
                        isChatModelLoaded = false
                        isAudioInputSupported = false
                        return@withLock
                    }
                }
            }

            // Optional Dual-Lane Fast Engine (Gemma 4 E2B): mounts automatically if present on device
            val e2bFile = resolveFastE2bFile(chatFile)
            if (e2bFile != null && isChatModelLoaded) {
                val e2bVerify = ModelIntegrityVerifier.verifyOrPinModel(e2bFile)
                if (e2bVerify.ok) {
                    runCatching {
                        val e2bConfig = EngineConfig(
                            modelPath = e2bFile.absolutePath,
                            backend = Backend.GPU(),
                            maxNumTokens = 2048,
                            cacheDir = cachePath
                        )
                        val e2b = Engine(e2bConfig)
                        e2b.initialize()
                        fastEngine = e2b
                        isFastModelLoaded = true
                        _fastChatModelName.value = e2bFile.name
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
    }

    fun resolveEmbeddingModelFile(modelName: String): File? {
        val candidateDirs = listOf(
            MarkConfig.MODELS_DIR,
            File(MarkConfig.VAULT_ROOT, "10_System/models"),
            File("/sdcard/Download")
        )
        for (dir in candidateDirs) {
            if (!dir.exists()) continue
            val exact = File(dir, modelName)
            if (exact.isFile && exact.exists()) return exact
            val files = dir.listFiles() ?: continue
            val caseInsensitiveExact = files.firstOrNull {
                it.isFile && it.name.equals(modelName, ignoreCase = true)
            }
            if (caseInsensitiveExact != null) return caseInsensitiveExact
        }
        // Fallback pass: locate any on-device EmbeddingGemma / embedding .litertlm model
        for (dir in candidateDirs) {
            if (!dir.exists()) continue
            val match = dir.listFiles()?.firstOrNull {
                it.isFile &&
                    it.name.endsWith(".litertlm", ignoreCase = true) &&
                    it.name.contains("embed", ignoreCase = true)
            }
            if (match != null) return match
        }
        return null
    }

    fun switchEmbeddingModel(modelName: String) {
        _activeEmbedModelName.value = modelName
        isEmbedModelLoaded = true
        embeddingScope.launch {
            embeddingMutex.withLock {
                val modelFile = resolveEmbeddingModelFile(modelName)
                if (
                    modelFile != null &&
                    modelFile.exists() &&
                    embeddingEngine != null &&
                    loadedEmbeddingModelPath == modelFile.absolutePath &&
                    _isNativeEmbeddingActive.value
                ) {
                    return@withLock
                }

                runCatching { embeddingEngine?.close() }
                embeddingEngine = null
                loadedEmbeddingModelPath = null
                _isNativeEmbeddingActive.value = false
                embeddingFileCache.clear()

                if (modelFile == null || !modelFile.exists()) {
                    Log.i(TAG, "Embedding model '$modelName' not found on disk; staying on hash fallback.")
                    _embeddingStatus.value = "Hash Fallback"
                    isEmbedModelLoaded = true
                    return@withLock
                }

                val cachePath = appContext?.cacheDir?.path
                val backendsToTry = listOf(
                    "CPU" to Backend.CPU(),
                    "GPU" to Backend.GPU()
                )
                var initialized = false
                var lastErr: Throwable? = null
                for ((label, backend) in backendsToTry) {
                    try {
                        val config = EmbeddingEngineConfig(
                            modelPath = modelFile.absolutePath,
                            backend = backend,
                            cacheDir = cachePath
                        )
                        val engine = EmbeddingEngine(config)
                        engine.initialize()
                        embeddingEngine = engine
                        loadedEmbeddingModelPath = modelFile.absolutePath
                        _activeEmbedModelName.value = modelFile.name
                        _isNativeEmbeddingActive.value = true
                        _embeddingStatus.value = "EmbeddingGemma ($label)"
                        isEmbedModelLoaded = true
                        initialized = true
                        Log.i(TAG, "Initialized native EmbeddingEngine ($label): ${modelFile.name}")
                        break
                    } catch (err: Throwable) {
                        lastErr = err
                        Log.w(TAG, "EmbeddingEngine init failed on $label for ${modelFile.name}: ${err.message}")
                    }
                }

                if (!initialized) {
                    Log.w(
                        TAG,
                        "Native EmbeddingEngine unavailable for ${modelFile.name} (${lastErr?.message}); using hash fallback."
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
            setBaseBackendStatus("Engine Unloaded")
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
                        appendLine("--- ${hit.folder}/${hit.title} (Last-Modified: $modifiedIso) ---")
                        appendLine(hit.content.take(charLimit))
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
                        return@withLock "Model offline: Drop your .litertlm model into ${MarkConfig.MODELS_DIR.absolutePath}."
                    }

                    if (activePool?.usedFastEngine == preferFast) {
                        closePooledConversationLocked("background_generate_chat")
                    }

                    var conversation: Conversation? = null
                    return@withLock try {
                        val sysText = systemInstruction.ifBlank {
                            "You are Mark, a sharp executive assistant, sous-chef, and Second Brain organizer. Speak directly to the user as 'you'."
                        }.take(3000)
                        val safePrompt = prompt.take(6000)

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
        contextTier: ContextTier = ContextTier.TIER_2_INTERACTIVE_CHAT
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
                        send("Model offline: Place your `.litertlm` file in `${MarkConfig.MODELS_DIR.absolutePath}`.")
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
                        existingPool.turnCount >= MAX_WARM_TURNS -> "turn_cap(${existingPool.turnCount})"
                        existingPool.estimatedTokens >= MAX_WARM_TOKENS -> "token_cap(${existingPool.estimatedTokens})"
                        else -> ""
                    }
                    val isWarmHit = kvMissReason.isEmpty()

                    val trimmedLiveCtx = liveContextBlock.trim()
                    val liveCtxHash = trimmedLiveCtx.hashCode()

                    val requestStartMs = System.currentTimeMillis()
                    var firstTokenMs = 0L
                    var emittedChunks = 0
                    var inputTokensEstimate = budgeted.estimatedInputTokens

                    try {
                        val activeConversation: Conversation
                        val payloadToSend: String

                        if (isWarmHit && existingPool != null) {
                            activeConversation = existingPool.conversation
                            val liveCtxChanged = trimmedLiveCtx.isNotBlank() && liveCtxHash != existingPool.lastLiveContextHash
                            payloadToSend = buildString {
                                if (liveCtxChanged) {
                                    appendLine(trimmedLiveCtx.take(2200))
                                    appendLine()
                                }
                                if (ragAndWebContext.isNotBlank()) {
                                    appendLine("## Retrieved Vault Context")
                                    appendLine(ragAndWebContext.trim().take(1200))
                                    appendLine()
                                }
                                append("User: ${prompt.trim().take(2400)}")
                            }
                            if (liveCtxChanged) existingPool.lastLiveContextHash = liveCtxHash
                            inputTokensEstimate = (payloadToSend.length / 4).coerceAtLeast(1)
                        } else {
                            closePooledConversationLocked("session_reset:$kvMissReason")
                            val convConfig = ConversationConfig(
                                systemInstruction = Contents.of(budgeted.systemPrefix),
                                tools = tools,
                                thinkingConfig = ThinkingConfig(
                                    enableThinking = effectiveThinking,
                                    thinkingTokenBudget = if (effectiveThinking) THINKING_TOKEN_BUDGET else 0
                                ),
                                samplerConfig = samplerForMode(effectiveThinking)
                            )
                            activeConversation = engine.createConversation(convConfig)
                            payloadToSend = budgeted.dynamicTail
                            if (canPool && sessionKey != null && station != null) {
                                activePool = PooledConversation(
                                    sessionKey = sessionKey,
                                    station = station,
                                    lane = lane,
                                    enableThinking = effectiveThinking,
                                    usedFastEngine = useFastHardware,
                                    conversation = activeConversation,
                                    turnCount = 0,
                                    estimatedTokens = budgeted.estimatedInputTokens,
                                    lastLiveContextHash = liveCtxHash
                                )
                            }
                        }

                        var openedThought = false
                        var closedThought = false
                        val thoughtBuffer = StringBuilder()
                        var loopAborted = false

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
                        } catch (_: RepetitionLoopAbort) {
                            loopAborted = true
                            closePooledConversationLocked("loop_abort")
                            if (openedThought && !closedThought) {
                                send("\n</think>\n")
                                closedThought = true
                            }
                            send("\n[Stream interrupted: Thinking repetition loop aborted]")
                        }

                        if (openedThought && !closedThought) {
                            send("\n</think>\n")
                        }

                        if (!loopAborted) {
                            if (canPool) {
                                activePool?.let { pool ->
                                    pool.turnCount += 1
                                    // Turn 1 already seeded estimatedTokens with budgeted.estimatedInputTokens
                                    pool.estimatedTokens += if (isWarmHit) {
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
                            kvCacheHit = isWarmHit,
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