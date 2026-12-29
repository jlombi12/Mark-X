package com.example.mark2.llm

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech as AndroidTts
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.domain.MarkStation
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech as MediaPipeTts
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

object MarkVoiceEngine {
    private const val TAG = "MarkVoiceEngine"
    private const val DEFAULT_SAMPLE_RATE = 24_000
    const val DEFAULT_VOICE_ID = "am_michael"
    const val ONBOARDING_VOICE_SAMPLE_LINE = "Hi, I'm Mark. I'll keep your day calm and organized."

    data class VoicePreset(
        val id: String,
        val displayName: String,
        val language: String,   // "US English", "UK English", "Japanese", etc.
        val gender: String,     // "Male" or "Female"
        val grade: String,      // Kokoro v1.0 quality grade ("A", "A-", "B-", "C+", etc.)
        val vibe: String = ""
    ) {
        val label: String get() = "$displayName ($language • $gender)"
    }

    /**
     * Full 54-voice Kokoro-82M v1.0 catalog grouped by language/accent, gender, and quality grade.
     */
    val AVAILABLE_VOICES: List<VoicePreset> = listOf(
        // American English — Male (9)
        VoicePreset("am_michael", "Michael", "US English", "Male", "C+", "Grounded, steady"),
        VoicePreset("am_fenrir", "Fenrir", "US English", "Male", "C+", "Deep, crisp"),
        VoicePreset("am_puck", "Puck", "US English", "Male", "C+", "Lively, agile"),
        VoicePreset("am_echo", "Echo", "US English", "Male", "D", "Calm, smooth"),
        VoicePreset("am_eric", "Eric", "US English", "Male", "D", "Neutral, clear"),
        VoicePreset("am_liam", "Liam", "US English", "Male", "D", "Warm, conversational"),
        VoicePreset("am_onyx", "Onyx", "US English", "Male", "D", "Low, resonant"),
        VoicePreset("am_adam", "Adam", "US English", "Male", "F+", "Classic narrator"),
        VoicePreset("am_santa", "Santa", "US English", "Male", "D-", "Jolly, theatrical"),

        // American English — Female (11)
        VoicePreset("af_heart", "Heart", "US English", "Female", "A", "Warm, natural flagship"),
        VoicePreset("af_bella", "Bella", "US English", "Female", "A-", "Expressive, bright"),
        VoicePreset("af_nicole", "Nicole", "US English", "Female", "B-", "Articulate, studio"),
        VoicePreset("af_aoede", "Aoede", "US English", "Female", "C+", "Poised, melodic"),
        VoicePreset("af_kore", "Kore", "US English", "Female", "C+", "Clear, modern"),
        VoicePreset("af_sarah", "Sarah", "US English", "Female", "C+", "Casual, friendly"),
        VoicePreset("af_alloy", "Alloy", "US English", "Female", "C", "Balanced, crisp"),
        VoicePreset("af_nova", "Nova", "US English", "Female", "C", "Dynamic, upbeat"),
        VoicePreset("af_sky", "Sky", "US English", "Female", "C-", "Light, airy"),
        VoicePreset("af_jessica", "Jessica", "US English", "Female", "D", "Direct, brisk"),
        VoicePreset("af_river", "River", "US English", "Female", "D", "Soft, flowing"),

        // British English — Male (4)
        VoicePreset("bm_george", "George", "UK English", "Male", "C", "Refined, composed"),
        VoicePreset("bm_fable", "Fable", "UK English", "Male", "C", "Storyteller, warm"),
        VoicePreset("bm_lewis", "Lewis", "UK English", "Male", "D+", "Crisp, analytical"),
        VoicePreset("bm_daniel", "Daniel", "UK English", "Male", "D", "Measured, steady"),

        // British English — Female (4)
        VoicePreset("bf_emma", "Emma", "UK English", "Female", "B-", "Polished, natural"),
        VoicePreset("bf_isabella", "Isabella", "UK English", "Female", "C", "Warm, articulate"),
        VoicePreset("bf_alice", "Alice", "UK English", "Female", "D", "Bright, clear"),
        VoicePreset("bf_lily", "Lily", "UK English", "Female", "D", "Gentle, calm"),

        // Spanish (3)
        VoicePreset("ef_dora", "Dora", "Spanish", "Female", "C", "Clear Spanish"),
        VoicePreset("em_alex", "Alex", "Spanish", "Male", "C", "Natural Spanish"),
        VoicePreset("em_santa", "Santa (ES)", "Spanish", "Male", "D", "Deep Spanish"),

        // French (1)
        VoicePreset("ff_siwis", "Siwis", "French", "Female", "B-", "Crisp French"),

        // Italian (2)
        VoicePreset("if_sara", "Sara", "Italian", "Female", "C", "Warm Italian"),
        VoicePreset("im_nicola", "Nicola", "Italian", "Male", "C", "Expressive Italian"),

        // Brazilian Portuguese (3)
        VoicePreset("pf_dora", "Dora (PT)", "Portuguese", "Female", "C", "Brazilian Portuguese"),
        VoicePreset("pm_alex", "Alex (PT)", "Portuguese", "Male", "C", "Brazilian Portuguese"),
        VoicePreset("pm_santa", "Santa (PT)", "Portuguese", "Male", "D", "Deep Portuguese"),

        // Japanese (5)
        VoicePreset("jf_alpha", "Alpha", "Japanese", "Female", "C+", "Clear Japanese"),
        VoicePreset("jf_gongitsune", "Gongitsune", "Japanese", "Female", "C", "Narrative Japanese"),
        VoicePreset("jf_tebukuro", "Tebukuro", "Japanese", "Female", "C", "Soft Japanese"),
        VoicePreset("jf_nezumi", "Nezumi", "Japanese", "Female", "C-", "Light Japanese"),
        VoicePreset("jm_kumo", "Kumo", "Japanese", "Male", "C-", "Calm Japanese"),

        // Mandarin Chinese (8)
        VoicePreset("zf_xiaobei", "Xiaobei", "Mandarin", "Female", "D", "Mandarin female"),
        VoicePreset("zf_xiaoni", "Xiaoni", "Mandarin", "Female", "D", "Mandarin female"),
        VoicePreset("zf_xiaoxiao", "Xiaoxiao", "Mandarin", "Female", "D", "Mandarin female"),
        VoicePreset("zf_xiaoyi", "Xiaoyi", "Mandarin", "Female", "D", "Mandarin female"),
        VoicePreset("zm_yunjian", "Yunjian", "Mandarin", "Male", "D", "Mandarin male"),
        VoicePreset("zm_yunxi", "Yunxi", "Mandarin", "Male", "D", "Mandarin male"),
        VoicePreset("zm_yunxia", "Yunxia", "Mandarin", "Male", "D", "Mandarin male"),
        VoicePreset("zm_yunyang", "Yunyang", "Mandarin", "Male", "D", "Mandarin male"),

        // Hindi (4)
        VoicePreset("hf_alpha", "Alpha (HI)", "Hindi", "Female", "C", "Clear Hindi"),
        VoicePreset("hf_beta", "Beta (HI)", "Hindi", "Female", "C", "Warm Hindi"),
        VoicePreset("hm_omega", "Omega (HI)", "Hindi", "Male", "C", "Steady Hindi"),
        VoicePreset("hm_psi", "Psi (HI)", "Hindi", "Male", "C", "Deep Hindi")
    )

    val ONBOARDING_VOICE_PRESETS: List<VoicePreset> = listOfNotNull(
        AVAILABLE_VOICES.firstOrNull { it.id == "am_michael" },
        AVAILABLE_VOICES.firstOrNull { it.id == "af_heart" },
        AVAILABLE_VOICES.firstOrNull { it.id == "bm_george" },
        AVAILABLE_VOICES.firstOrNull { it.id == "af_bella" }
    )

    /**
     * Deterministically resolves a valid non-blank voice ID, always falling back to
     * [DEFAULT_VOICE_ID] (or the first available voice) so Mark never stays silent when
     * no voice was explicitly selected yet.
     */
    fun resolveEffectiveVoiceId(
        requestedVoiceId: String?,
        stationOverrideVoiceId: String? = null,
        availableVoiceIds: Collection<String> = AVAILABLE_VOICES.map { it.id }
    ): String {
        val candidateSet = availableVoiceIds.filter { it.isNotBlank() }
        val fallback = when {
            candidateSet.isEmpty() -> DEFAULT_VOICE_ID
            DEFAULT_VOICE_ID in candidateSet -> DEFAULT_VOICE_ID
            else -> candidateSet.first()
        }
        val overrideClean = stationOverrideVoiceId?.trim().orEmpty()
        if (overrideClean.isNotEmpty() && (candidateSet.isEmpty() || overrideClean in candidateSet)) {
            return overrideClean
        }
        val requestedClean = requestedVoiceId?.trim().orEmpty()
        if (requestedClean.isNotEmpty() && (candidateSet.isEmpty() || requestedClean in candidateSet)) {
            return requestedClean
        }
        return fallback
    }

    fun isDeviceAudioMuted(context: Context): Boolean = runCatching {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return@runCatching false
        val ringerMuted = audioManager.ringerMode == AudioManager.RINGER_MODE_SILENT ||
            audioManager.ringerMode == AudioManager.RINGER_MODE_VIBRATE
        val mediaVolumeZero = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        ringerMuted || mediaVolumeZero
    }.getOrDefault(false)

    data class StationVoiceTone(
        val speedOffset: Float,
        val pitchOffset: Float,
        val label: String,
        val sampleLine: String
    )

    /**
     * Built-in default relative tone offsets per station.
     * All Odysseus subagents (Brigade, Ledger, Synapse, Biomech) route through MarkStation.ODYSSEUS
     * so they always share one unified voice & tone.
     */
    fun defaultToneForStation(station: MarkStation): StationVoiceTone = when (station) {
        MarkStation.MAIN -> StationVoiceTone(
            speedOffset = 0.00f,
            pitchOffset = 0.00f,
            label = "Balanced Baseline",
            sampleLine = "Chief of Staff online. Ready to brief or route whenever you are."
        )
        MarkStation.OPS -> StationVoiceTone(
            speedOffset = 0.08f,
            pitchOffset = -0.02f,
            label = "Crisp & Focused",
            sampleLine = "Ops station online. Tasks, calendar, and shifts are synced and clear."
        )
        MarkStation.SOUS_CHEF -> StationVoiceTone(
            speedOffset = 0.05f,
            pitchOffset = 0.04f,
            label = "Warm & Brisk",
            sampleLine = "Sous Chef here. Your mise en place is prepped and inventory is synced."
        )
        MarkStation.TASKER -> StationVoiceTone(
            speedOffset = 0.08f,
            pitchOffset = -0.02f,
            label = "Crisp & Focused",
            sampleLine = "Tasker checking in. Today's board is prioritized and cleared of clutter."
        )
        MarkStation.COACH -> StationVoiceTone(
            speedOffset = 0.06f,
            pitchOffset = 0.06f,
            label = "Upbeat & Driven",
            sampleLine = "Coach online. Keep your cadence steady and stay locked in on your pace."
        )
        MarkStation.ODYSSEUS -> StationVoiceTone(
            speedOffset = -0.08f,
            pitchOffset = -0.06f,
            label = "Calm Analytical (All Subagents)",
            sampleLine = "Odysseus research core active. Cross-referencing notes and live sources now."
        )
    }

    /**
     * Resolves the effective (voiceId, kokoroBaseSpeed, trackSpeedMult, trackPitchMult) for a station.
     */
    data class ResolvedSpeechParams(
        val voiceId: String,
        val kokoroBaseSpeed: Float,
        val relativeTrackSpeed: Float,
        val effectivePitch: Float,
        val delegateName: String
    )

    fun resolveSpeechParams(station: MarkStation, prefs: MarkPreferences): ResolvedSpeechParams {
        val saved = prefs.stationVoiceProfiles[station.stationId]
        val defaultTone = defaultToneForStation(station)

        val resolvedVoice = resolveEffectiveVoiceId(
            requestedVoiceId = prefs.ttsVoiceId,
            stationOverrideVoiceId = saved?.voiceOverride
        )
        val speedOffset = if (prefs.ttsVaryAgentTones) (saved?.speedOffset ?: defaultTone.speedOffset) else 0f
        val pitchOffset = if (prefs.ttsVaryAgentTones) (saved?.pitchOffset ?: defaultTone.pitchOffset) else 0f

        val baseSpeed = prefs.ttsSpeed.coerceIn(0.60f, 1.60f)
        val relativeTrackSpeed = (1.0f + speedOffset).coerceIn(0.75f, 1.35f)
        val effectivePitch = (prefs.ttsPitch + pitchOffset).coerceIn(0.70f, 1.35f)

        return ResolvedSpeechParams(
            voiceId = resolvedVoice,
            kokoroBaseSpeed = baseSpeed,
            relativeTrackSpeed = relativeTrackSpeed,
            effectivePitch = effectivePitch,
            delegateName = prefs.ttsDelegate
        )
    }

    data class SpeechCaptionProgress(
        val utteranceId: String = "",
        val text: String = "",
        val words: List<String> = emptyList(),
        val activeWordIndex: Int = -1,
        val isSpeaking: Boolean = false,
        val completed: Boolean = false
    )

    data class SlideSpeechState(
        val isListening: Boolean = false,
        val partialText: String = "",
        val rmsLevel: Float = 0f,
        val elapsedSeconds: Int = 0,
        val statusMessage: String = ""
    )

    private data class SpeechTask(
        val streamGeneration: Long,
        val text: String,
        val params: ResolvedSpeechParams,
        val utteranceId: String = ""
    )

    private val ttsDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MarkVoice-Kokoro").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var appContextRef: Context? = null
    @Volatile
    private var androidTtsInitDeferred: CompletableDeferred<Boolean> = CompletableDeferred()
    private var preferredModelRef: String = "kokoro_int8_gpu_fp16.litertlm"

    private var kokoroTts: MediaPipeTts? = null
    private var loadedKokoroFileName: String? = null
    private var loadedSpeakingRate: Float = -1f
    private var loadedDelegateName: String = ""
    private var kokoroFailedSignature: String? = null

    private var androidTts: AndroidTts? = null
    private var isAndroidTtsReady = false
    private var activeAudioTrack: AudioTrack? = null

    private var slideRecognizer: SpeechRecognizer? = null
    private var slideSpeechTimerJob: Job? = null
    private var slideFinalCallback: ((String) -> Unit)? = null
    private var slideLastPartial: String = ""

    private val speechQueue = Channel<SpeechTask>(Channel.UNLIMITED)
    private val streamGeneration = AtomicLong(0L)
    private var consumerStarted = false
    private var consumedVisibleLength = 0

    private val _voiceBackendStatus = MutableStateFlow("Voice Ready (Standby)")
    val voiceBackendStatus: StateFlow<String> = _voiceBackendStatus.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    private val _captionProgress = MutableStateFlow(SpeechCaptionProgress())
    val captionProgress: StateFlow<SpeechCaptionProgress> = _captionProgress.asStateFlow()

    private val _slideSpeechState = MutableStateFlow(SlideSpeechState())
    val slideSpeechState: StateFlow<SlideSpeechState> = _slideSpeechState.asStateFlow()
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _discoveredModelVoices = MutableStateFlow<List<String>>(emptyList())
    val discoveredModelVoices: StateFlow<List<String>> = _discoveredModelVoices.asStateFlow()

    private val ABBREVIATIONS = setOf(
        "mr.", "mrs.", "ms.", "dr.", "st.", "jr.", "sr.", "vs.", "etc.", "e.g.", "i.e.",
        "oz.", "lb.", "lbs.", "tsp.", "tbsp.", "pt.", "qt.", "min.", "hr.", "hrs.", "approx."
    )

    fun initialize(context: Context, preferredModelName: String = MarkConfig.DEFAULT_TTS_MODEL) {
        appContextRef = context.applicationContext
        preferredModelRef = preferredModelName
        startConsumerIfNeeded()
        initAndroidTtsFallback(context.applicationContext)

        val foundHandle = ModelStorageManager.resolveTtsModelHandle(appContextRef, preferredModelName)
        if (foundHandle != null) {
            kokoroFailedSignature = null
        }
        if (kokoroTts == null) {
            _voiceBackendStatus.value = if (foundHandle != null) {
                "Kokoro Ready (Lazy Load) • ${foundHandle.fileName}"
            } else {
                "Offline Neural TTS Ready (Drop ${MarkConfig.DEFAULT_TTS_MODEL} in ${VaultStorageManager.currentModelsLocationLabel()})"
            }
        }
    }

    /**
     * Resolves a local TTS model across the unified [MarkConfig.canonicalModelSearchDirs] priority
     * order (Models/ > 10_System/models > legacy 01_System/models).
     */
    fun resolveLocalTtsModelFile(
        preferredModelName: String = MarkConfig.DEFAULT_TTS_MODEL,
        searchDirs: List<File> = MarkConfig.canonicalModelSearchDirs()
    ): File? {
        val candidates = ModelStorageManager.discoverLocalFileHandles(searchDirs)
            .mapNotNull { it.directFile }
            .filter { file ->
                val n = file.name.lowercase(Locale.US)
                n.endsWith(".litertlm") &&
                    (n.contains("kokoro") || n.contains("phonon") || n.contains("pocket") || n.contains("tts"))
            }
        return candidates.firstOrNull { it.name.equals(preferredModelName, ignoreCase = true) }
            ?: candidates.firstOrNull()
    }

    fun discoverTtsModels(): List<String> {
        return ModelStorageManager.discoverStoredModels(appContextRef)
            .map { it.fileName }
            .filter { name ->
                val n = name.lowercase(Locale.US)
                n.endsWith(".litertlm") &&
                    (n.contains("kokoro") || n.contains("phonon") || n.contains("pocket") || n.contains("tts"))
            }
            .distinct()
            .sorted()
    }

    private suspend fun ensureKokoroLoaded(
        voiceId: String,
        speakingRate: Float,
        preferredDelegate: String
    ): MediaPipeTts? = withContext(ttsDispatcher) {
        val ctx = appContextRef ?: return@withContext null
        val modelHandle = ModelStorageManager.resolveTtsModelHandle(ctx, preferredModelRef) ?: return@withContext null

        val quantizedRate = (kotlin.math.round(speakingRate * 20f) / 20f).coerceIn(0.60f, 1.60f)
        val wantsCpu = preferredDelegate.equals("CPU", true) || !modelHandle.fileName.contains("gpu", ignoreCase = true)
        val targetDelegateName = if (wantsCpu) "CPU" else "GPU"

        val alreadyMatches = kokoroTts != null &&
                loadedKokoroFileName == modelHandle.fileName &&
                abs(loadedSpeakingRate - quantizedRate) < 0.01f &&
                loadedDelegateName == targetDelegateName

        if (alreadyMatches) {
            return@withContext kokoroTts
        }

        val sig = "${modelHandle.fileName}|$quantizedRate|$targetDelegateName"
        if (kokoroFailedSignature == sig && kokoroTts == null) {
            return@withContext null
        }

        runCatching { kokoroTts?.close() }
        kokoroTts = null

        val cacheDir = File(ctx.cacheDir, "kokoro_tts_cache").apply { mkdirs() }.absolutePath
        val delegatesToTry = if (wantsCpu) listOf(Delegate.CPU) else listOf(Delegate.GPU, Delegate.CPU)
        val directReadable = modelHandle.directFile?.takeIf { ModelStorageManager.canOpenPosixRead(it) }

        suspend fun tryInit(
            delegate: Delegate,
            configureSource: (com.google.mediapipe.tasks.core.BaseOptions.Builder) -> com.google.mediapipe.tasks.core.BaseOptions.Builder,
            cleanupOnFail: () -> Unit = {}
        ): MediaPipeTts? {
            return try {
                _voiceBackendStatus.value = "Loading Kokoro (${delegate.name} @ ${String.format(Locale.US, "%.2f", quantizedRate)}x)..."
                val baseOptions = configureSource(BaseOptions.builder())
                    .setDelegate(delegate)
                    .build()

                val options = TextToSpeechOptions(
                    baseOptions,
                    voiceId.ifBlank { "am_michael" },
                    null,
                    quantizedRate,
                    0,
                    cacheDir
                )
                val tts = MediaPipeTts.create(options)
                kokoroTts = tts
                loadedKokoroFileName = modelHandle.fileName
                loadedSpeakingRate = quantizedRate
                loadedDelegateName = delegate.name
                kokoroFailedSignature = null

                // Query bundled voices from the loaded .litertlm container
                runCatching {
                    val ids = tts.listVoices().mapNotNull { info ->
                        runCatching {
                            info.javaClass.methods.firstOrNull {
                                (it.name == "getId" || it.name == "getVoiceId" || it.name == "getName") && it.parameterCount == 0
                            }?.invoke(info)?.toString()
                        }.getOrNull()
                    }.filter { it.isNotBlank() }
                    if (ids.isNotEmpty()) _discoveredModelVoices.value = ids
                }

                _voiceBackendStatus.value = "Kokoro-82M (${delegate.name}) • ${String.format(Locale.US, "%.2f", quantizedRate)}x"
                tts
            } catch (e: Exception) {
                cleanupOnFail()
                Log.w(TAG, "Kokoro init failed on ${delegate.name}: ${e.message}", e)
                null
            }
        }

        if (directReadable != null) {
            val verify = runCatching { ModelIntegrityVerifier.verifyOrPinModel(directReadable) }
                .getOrElse { err ->
                    ModelIntegrityVerifier.VerificationResult(false, 0L, "", err.message ?: "Unreadable")
                }
            if (!verify.ok) {
                Log.e(TAG, "Kokoro TTS integrity check failed for ${modelHandle.fileName}: ${verify.status}")
                kokoroFailedSignature = sig
                _voiceBackendStatus.value = "Offline Neural TTS Fallback"
                return@withContext null
            }
            for (delegate in delegatesToTry) {
                tryInit(delegate, { it.setModelAssetPath(directReadable.absolutePath) })?.let { return@withContext it }
            }
        } else if (modelHandle.contentUri != null) {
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
                Log.e(TAG, "Kokoro TTS URI integrity check failed for ${modelHandle.fileName}: ${uriVerify.status}")
                kokoroFailedSignature = sig
                _voiceBackendStatus.value = "Offline Neural TTS Fallback"
                return@withContext null
            }
            // Prefer zero-copy file descriptor on SAF URIs.
            for (delegate in delegatesToTry) {
                val pfd = ModelStorageManager.openReadOnlyFileDescriptor(ctx, modelHandle) ?: continue
                var detached = false
                val result = tryInit(
                    delegate = delegate,
                    configureSource = { builder ->
                        val fd = pfd.detachFd()
                        detached = true
                        builder.setModelAssetFileDescriptor(fd)
                    },
                    cleanupOnFail = {
                        if (!detached) runCatching { pfd.close() }
                    }
                )
                if (result != null) return@withContext result
            }

            // Fallback: stage into disposable runtime cache if FD init failed.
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
                for (delegate in delegatesToTry) {
                    tryInit(delegate, { it.setModelAssetPath(staged.absolutePath) })?.let { return@withContext it }
                }
            }
        }

        kokoroFailedSignature = sig
        _voiceBackendStatus.value = "Offline Neural TTS Fallback"
        return@withContext null
    }

    private fun initAndroidTtsFallback(appContext: Context) {
        if (androidTts != null) return
        val deferred = CompletableDeferred<Boolean>()
        androidTtsInitDeferred = deferred
        androidTts = AndroidTts(appContext) { status ->
            val ok = status == AndroidTts.SUCCESS
            if (ok) {
                androidTts?.language = Locale.US
                selectBestOfflineNeuralVoice(androidTts)
                isAndroidTtsReady = true
            }
            if (!deferred.isCompleted) deferred.complete(ok)
        }
    }

    private fun selectBestOfflineNeuralVoice(tts: AndroidTts?) {
        val voices = runCatching { tts?.voices }.getOrNull() ?: return
        val best = voices
            .filter { it.locale.language == Locale.US.language && !it.isNetworkConnectionRequired }
            .sortedWith(compareByDescending<Voice> { it.quality }.thenBy { it.latency })
            .firstOrNull()
        if (best != null) {
            runCatching { tts?.voice = best }
        }
    }

    // --- STREAMING SENTENCE PIPELINE ---

    fun beginNewStream() {
        stopSpeaking()
        consumedVisibleLength = 0
    }

    fun feedStreamingVisibleText(
        fullVisibleSoFar: String,
        station: MarkStation,
        preferences: MarkPreferences
    ) {
        if (!preferences.ttsStreamSentences) return
        if (fullVisibleSoFar.length <= consumedVisibleLength) return
        val gen = streamGeneration.get()
        val params = resolveSpeechParams(station, preferences)

        while (consumedVisibleLength < fullVisibleSoFar.length) {
            val remaining = fullVisibleSoFar.substring(consumedVisibleLength)
            val splitOffset = findNextSentenceBoundary(remaining) ?: break
            val rawSentence = remaining.substring(0, splitOffset)
            consumedVisibleLength += splitOffset

            val cleaned = cleanTextForSpeech(rawSentence)
            if (cleaned.length >= 2) {
                speechQueue.trySend(SpeechTask(gen, cleaned, params))
            }
        }
    }

    fun flushStreamingText(
        finalVisibleText: String,
        station: MarkStation,
        preferences: MarkPreferences
    ) {
        val params = resolveSpeechParams(station, preferences)
        if (preferences.ttsStreamSentences) {
            feedStreamingVisibleText(finalVisibleText, station, preferences)
        }
        if (consumedVisibleLength < finalVisibleText.length) {
            val remainder = finalVisibleText.substring(consumedVisibleLength)
            consumedVisibleLength = finalVisibleText.length
            val cleaned = cleanTextForSpeech(remainder)
            if (cleaned.length >= 2) {
                speechQueue.trySend(SpeechTask(streamGeneration.get(), cleaned, params))
            }
        }
    }

    /**
     * Speaks a test phrase using either full station preferences or explicit Voice Studio audition overrides.
     */
    fun speakImmediate(
        text: String,
        station: MarkStation,
        preferences: MarkPreferences,
        overrideVoiceId: String? = null
    ) {
        beginNewStream()
        val baseParams = resolveSpeechParams(station, preferences)
        val params = if (!overrideVoiceId.isNullOrBlank()) {
            baseParams.copy(voiceId = overrideVoiceId)
        } else baseParams

        val cleaned = cleanTextForSpeech(text)
        if (cleaned.isNotBlank()) {
            speechQueue.trySend(SpeechTask(streamGeneration.get(), cleaned, params))
        }
    }

    /**
     * Speaks a short guided prompt while emitting live word-level highlighting progress
     * via [captionProgress] and signaling completion once playback finishes naturally.
     */
    fun speakWithWordTracking(
        text: String,
        station: MarkStation,
        preferences: MarkPreferences,
        respectDeviceMute: Boolean = false
    ): String {
        beginNewStream()
        val utteranceId = "cap_${UUID.randomUUID().toString().take(8)}"
        val cleaned = cleanTextForSpeech(text)
        val words = cleaned.split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty() || (respectDeviceMute && appContextRef?.let { isDeviceAudioMuted(it) } == true)) {
            _captionProgress.value = SpeechCaptionProgress(
                utteranceId = utteranceId,
                text = cleaned.ifBlank { text },
                words = words,
                activeWordIndex = words.lastIndex,
                isSpeaking = false,
                completed = true
            )
            return utteranceId
        }
        _captionProgress.value = SpeechCaptionProgress(
            utteranceId = utteranceId,
            text = cleaned,
            words = words,
            activeWordIndex = 0,
            isSpeaking = true,
            completed = false
        )
        val params = resolveSpeechParams(station, preferences)
        speechQueue.trySend(SpeechTask(streamGeneration.get(), cleaned, params, utteranceId = utteranceId))
        return utteranceId
    }

    // Backward-compatible overloads
    fun feedStreamingVisibleText(fullVisibleSoFar: String, station: MarkStation, voiceId: String, baseSpeed: Float) {
        feedStreamingVisibleText(fullVisibleSoFar, station, MarkPreferences(ttsVoiceId = voiceId, ttsSpeed = baseSpeed))
    }

    fun flushStreamingText(finalVisibleText: String, station: MarkStation, voiceId: String, baseSpeed: Float) {
        flushStreamingText(finalVisibleText, station, MarkPreferences(ttsVoiceId = voiceId, ttsSpeed = baseSpeed))
    }

    fun speakImmediate(text: String, station: MarkStation, voiceId: String, baseSpeed: Float) {
        speakImmediate(text, station, MarkPreferences(ttsVoiceId = voiceId, ttsSpeed = baseSpeed))
    }

    fun stopSpeaking() {
        streamGeneration.incrementAndGet()
        consumedVisibleLength = 0
        while (speechQueue.tryReceive().isSuccess) { /* drain stale queue */ }
        runCatching { kokoroTts?.cancel() }
        runCatching { androidTts?.stop() }
        runCatching {
            activeAudioTrack?.pause()
            activeAudioTrack?.flush()
            activeAudioTrack?.stop()
            activeAudioTrack?.release()
            activeAudioTrack = null
        }
        _isSpeaking.value = false
        val currentCap = _captionProgress.value
        if (currentCap.isSpeaking) {
            _captionProgress.value = currentCap.copy(isSpeaking = false, completed = false)
        }
    }

    fun shutdown() {
        stopSpeaking()
        cancelSlideSpeechRecognition()
        runCatching { kokoroTts?.close() }
        kokoroTts = null
        loadedKokoroFileName = null
        loadedSpeakingRate = -1f
        kokoroFailedSignature = null
        runCatching { androidTts?.shutdown() }
        androidTts = null
        isAndroidTtsReady = false
    }

    // --- TAP-ONLY LIVE SPEECH RECOGNITION FOR PROJECT CREATOR SLIDESHOW ---

    /**
     * Starts live Android SpeechRecognizer transcription (preferring on-device offline STT)
     * with a 25-second safety cap. Must only be triggered by explicit user tap.
     * Streams partial words directly into [onPartialText] and delivers the final string to [onFinalText].
     */
    fun startSlideSpeechRecognition(
        context: Context,
        maxDurationSeconds: Int = OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS,
        onPartialText: (String) -> Unit,
        onFinalText: (String) -> Unit,
        onFallbackToRawAudio: () -> Unit,
        onErrorMessage: (String) -> Unit
    ): Boolean {
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) {
            val msg = "Microphone permission denied — allow mic access or type below."
            _slideSpeechState.value = SlideSpeechState(isListening = false, statusMessage = msg)
            onErrorMessage(msg)
            return false
        }

        stopSpeaking()
        cancelSlideSpeechRecognition()

        val appCtx = context.applicationContext
        val safeMaxSec = maxDurationSeconds.coerceIn(1, OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS)

        mainScope.launch {
            val recognizer = runCatching {
                when {
                    Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        SpeechRecognizer.isOnDeviceRecognitionAvailable(appCtx) -> {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(appCtx)
                    }
                    SpeechRecognizer.isRecognitionAvailable(appCtx) -> {
                        SpeechRecognizer.createSpeechRecognizer(appCtx)
                    }
                    else -> null
                }
            }.getOrNull()

            if (recognizer == null) {
                onFallbackToRawAudio()
                return@launch
            }

            slideRecognizer = recognizer
            slideFinalCallback = onFinalText
            slideLastPartial = ""
            _slideSpeechState.value = SlideSpeechState(
                isListening = true,
                partialText = "",
                rmsLevel = 0f,
                elapsedSeconds = 0,
                statusMessage = "Listening... speak now (tap to stop)"
            )

            slideSpeechTimerJob?.cancel()
            slideSpeechTimerJob = mainScope.launch {
                val startMs = System.currentTimeMillis()
                while (isActive && _slideSpeechState.value.isListening) {
                    delay(250L)
                    val elapsed = ((System.currentTimeMillis() - startMs) / 1000L).toInt()
                    val current = _slideSpeechState.value
                    if (current.elapsedSeconds != elapsed) {
                        _slideSpeechState.value = current.copy(elapsedSeconds = elapsed)
                    }
                    if (elapsed >= safeMaxSec) {
                        stopSlideSpeechRecognition(deliverPartialIfAny = true)
                        break
                    }
                }
            }

            recognizer.setRecognitionListener(object : RecognitionListener {
                override fun onReadyForSpeech(params: Bundle?) {
                    _slideSpeechState.value = _slideSpeechState.value.copy(
                        isListening = true,
                        statusMessage = "Listening... speak now (tap to stop)"
                    )
                }

                override fun onBeginningOfSpeech() {}

                override fun onRmsChanged(rmsdB: Float) {
                    val norm = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                    if (_slideSpeechState.value.isListening) {
                        _slideSpeechState.value = _slideSpeechState.value.copy(rmsLevel = norm)
                    }
                }

                override fun onBufferReceived(buffer: ByteArray?) {}

                override fun onEndOfSpeech() {
                    if (_slideSpeechState.value.isListening) {
                        _slideSpeechState.value = _slideSpeechState.value.copy(
                            statusMessage = "Finishing transcription..."
                        )
                    }
                }

                override fun onPartialResults(partialResults: Bundle?) {
                    val match = partialResults
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                    if (match.isNotBlank()) {
                        slideLastPartial = match
                        _slideSpeechState.value = _slideSpeechState.value.copy(partialText = match)
                        onPartialText(match)
                    }
                }

                override fun onResults(results: Bundle?) {
                    val finalMatch = results
                        ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                        ?.firstOrNull()
                        ?.trim()
                        .orEmpty()
                        .ifBlank { slideLastPartial }
                    cleanupSlideRecognizerOnMain()
                    if (finalMatch.isNotBlank()) {
                        _slideSpeechState.value = SlideSpeechState(
                            isListening = false,
                            partialText = finalMatch,
                            statusMessage = ""
                        )
                        onFinalText(finalMatch)
                    } else {
                        val msg = "No speech heard — tap the mic to try again or type below."
                        _slideSpeechState.value = SlideSpeechState(isListening = false, statusMessage = msg)
                        onErrorMessage(msg)
                    }
                }

                override fun onError(error: Int) {
                    val salvaged = slideLastPartial.trim()
                    cleanupSlideRecognizerOnMain()
                    if (salvaged.isNotBlank()) {
                        _slideSpeechState.value = SlideSpeechState(
                            isListening = false,
                            partialText = salvaged,
                            statusMessage = ""
                        )
                        onFinalText(salvaged)
                        return
                    }
                    when (error) {
                        SpeechRecognizer.ERROR_NO_MATCH,
                        SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> {
                            val msg = "No speech heard — tap the mic to try again or type below."
                            _slideSpeechState.value = SlideSpeechState(isListening = false, statusMessage = msg)
                            onErrorMessage(msg)
                        }
                        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> {
                            val msg = "Microphone permission needed — allow access or type below."
                            _slideSpeechState.value = SlideSpeechState(isListening = false, statusMessage = msg)
                            onErrorMessage(msg)
                        }
                        else -> {
                            _slideSpeechState.value = SlideSpeechState(isListening = false, statusMessage = "")
                            onFallbackToRawAudio()
                        }
                    }
                }

                override fun onEvent(eventType: Int, params: Bundle?) {}
            })

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 2_000L)
                putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 2_000L)
            }
            runCatching { recognizer.startListening(intent) }.onFailure { err ->
                Log.w(TAG, "SpeechRecognizer.startListening failed: ${err.message}", err)
                cleanupSlideRecognizerOnMain()
                onFallbackToRawAudio()
            }
        }
        return true
    }

    fun stopSlideSpeechRecognition(deliverPartialIfAny: Boolean = false) {
        mainScope.launch {
            val active = slideRecognizer
            val salvaged = slideLastPartial.trim()
            val callback = slideFinalCallback
            if (active != null && !deliverPartialIfAny) {
                runCatching { active.stopListening() }
                return@launch
            }
            cleanupSlideRecognizerOnMain()
            _slideSpeechState.value = SlideSpeechState(isListening = false, partialText = salvaged)
            if (deliverPartialIfAny && salvaged.isNotBlank()) {
                callback?.invoke(salvaged)
            }
        }
    }

    fun cancelSlideSpeechRecognition() {
        mainScope.launch {
            cleanupSlideRecognizerOnMain()
            _slideSpeechState.value = SlideSpeechState(isListening = false)
        }
    }

    private fun cleanupSlideRecognizerOnMain() {
        slideSpeechTimerJob?.cancel()
        slideSpeechTimerJob = null
        slideFinalCallback = null
        slideLastPartial = ""
        slideRecognizer?.let { rec ->
            runCatching { rec.cancel() }
            runCatching { rec.destroy() }
        }
        slideRecognizer = null
    }

    // --- FIFO PLAYBACK WORKER ---

    private fun startConsumerIfNeeded() {
        if (consumerStarted) return
        consumerStarted = true
        engineScope.launch {
            for (task in speechQueue) {
                if (task.streamGeneration != streamGeneration.get()) continue
                _isSpeaking.value = true
                try {
                    val p = task.params
                    val tts = ensureKokoroLoaded(
                        voiceId = p.voiceId,
                        speakingRate = p.kokoroBaseSpeed,
                        preferredDelegate = p.delegateName
                    )
                    if (task.streamGeneration != streamGeneration.get()) continue

                    if (tts != null) {
                        val played = synthesizeAndPlayKokoro(
                            tts = tts,
                            text = task.text,
                            voiceId = p.voiceId,
                            relativeTrackSpeed = p.relativeTrackSpeed,
                            effectivePitch = p.effectivePitch,
                            expectedGeneration = task.streamGeneration,
                            captionUtteranceId = task.utteranceId
                        )
                        if (!played && task.streamGeneration == streamGeneration.get()) {
                            val combinedSpeed = (p.kokoroBaseSpeed * p.relativeTrackSpeed).coerceIn(0.60f, 1.80f)
                            speakWithAndroidTtsBlocking(
                                text = task.text,
                                speed = combinedSpeed,
                                pitch = p.effectivePitch,
                                expectedGeneration = task.streamGeneration,
                                captionUtteranceId = task.utteranceId
                            )
                        }
                    } else {
                        val combinedSpeed = (p.kokoroBaseSpeed * p.relativeTrackSpeed).coerceIn(0.60f, 1.80f)
                        speakWithAndroidTtsBlocking(
                            text = task.text,
                            speed = combinedSpeed,
                            pitch = p.effectivePitch,
                            expectedGeneration = task.streamGeneration,
                            captionUtteranceId = task.utteranceId
                        )
                    }
                    if (task.utteranceId.isNotEmpty() && task.streamGeneration == streamGeneration.get()) {
                        val current = _captionProgress.value
                        if (current.utteranceId == task.utteranceId) {
                            _captionProgress.value = current.copy(
                                activeWordIndex = current.words.lastIndex,
                                isSpeaking = false,
                                completed = true
                            )
                        }
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Speech synthesis error: ${e.message}", e)
                } finally {
                    if (speechQueue.isEmpty) {
                        _isSpeaking.value = false
                    }
                }
            }
        }
    }

    private suspend fun synthesizeAndPlayKokoro(
        tts: MediaPipeTts,
        text: String,
        voiceId: String,
        relativeTrackSpeed: Float,
        effectivePitch: Float,
        expectedGeneration: Long,
        captionUtteranceId: String = ""
    ): Boolean = withContext(ttsDispatcher) {
        return@withContext try {
            val safeVoice = resolveEffectiveVoiceId(
                requestedVoiceId = voiceId,
                availableVoiceIds = _discoveredModelVoices.value.ifEmpty { AVAILABLE_VOICES.map { it.id } }
            )
            var result = runCatching { tts.synthesize(text, SynthesisOptions(safeVoice, null)) }.getOrNull()
            if ((result == null || result.samples.isEmpty()) && safeVoice != DEFAULT_VOICE_ID) {
                val fallbackVoice = _discoveredModelVoices.value.firstOrNull() ?: DEFAULT_VOICE_ID
                result = runCatching { tts.synthesize(text, SynthesisOptions(fallbackVoice, null)) }.getOrNull()
            }
            if (streamGeneration.get() != expectedGeneration) return@withContext true
            val samples = result?.samples ?: return@withContext false
            if (samples.isEmpty()) return@withContext false

            playPcm16(
                floatSamples = samples,
                sampleRate = result.sampleRateHz.takeIf { it > 0 } ?: DEFAULT_SAMPLE_RATE,
                relativeSpeed = relativeTrackSpeed,
                pitch = effectivePitch,
                expectedGeneration = expectedGeneration,
                captionUtteranceId = captionUtteranceId,
                captionWords = if (captionUtteranceId.isNotEmpty()) {
                    text.split(Regex("\\s+")).filter { it.isNotBlank() }
                } else emptyList()
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "Kokoro synthesis failed, falling back to Android TTS: ${e.message}", e)
            false
        }
    }

    /**
     * Converts 24 kHz float32 samples into 16-bit PCM so Android AudioTrack reliably honors
     * PlaybackParams (speed + pitch modulation) across Snapdragon/Samsung HALs.
     */
    private fun playPcm16(
        floatSamples: FloatArray,
        sampleRate: Int,
        relativeSpeed: Float,
        pitch: Float,
        expectedGeneration: Long,
        captionUtteranceId: String = "",
        captionWords: List<String> = emptyList()
    ) {
        val pcm16 = ShortArray(floatSamples.size) { i ->
            (floatSamples[i].coerceIn(-1.0f, 1.0f) * 32767.0f).toInt().toShort()
        }

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(8192)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        activeAudioTrack = track

        val needsParams = abs(relativeSpeed - 1.0f) > 0.005f || abs(pitch - 1.0f) > 0.005f
        if (needsParams) {
            runCatching {
                val params = PlaybackParams()
                    .setSpeed(relativeSpeed.coerceIn(0.5f, 2.0f))
                    .setPitch(pitch.coerceIn(0.5f, 2.0f))
                    .setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_DEFAULT)
                track.playbackParams = params
            }.onFailure { err ->
                Log.w(TAG, "AudioTrack PlaybackParams rejected (${err.message}), applying playbackRate fallback")
                runCatching {
                    track.playbackRate = (sampleRate * relativeSpeed).toInt().coerceIn(8000, 48000)
                }
            }
        }

        try {
            track.play()
            var offset = 0
            val chunk = 2048
            var lastEmittedWord = -1
            while (offset < pcm16.size && streamGeneration.get() == expectedGeneration) {
                val count = minOf(chunk, pcm16.size - offset)
                track.write(pcm16, offset, count, AudioTrack.WRITE_BLOCKING)
                offset += count
                if (captionUtteranceId.isNotEmpty() && captionWords.isNotEmpty() && pcm16.isNotEmpty()) {
                    val progress = (offset.toFloat() / pcm16.size.toFloat()).coerceIn(0f, 1f)
                    val wordIdx = (progress * captionWords.size).toInt().coerceIn(0, captionWords.lastIndex)
                    if (wordIdx != lastEmittedWord) {
                        lastEmittedWord = wordIdx
                        val current = _captionProgress.value
                        if (current.utteranceId == captionUtteranceId) {
                            _captionProgress.value = current.copy(activeWordIndex = wordIdx, isSpeaking = true)
                        }
                    }
                }
            }
        } finally {
            runCatching {
                track.stop()
                track.release()
            }
            if (activeAudioTrack === track) activeAudioTrack = null
        }
    }

    private suspend fun speakWithAndroidTtsBlocking(
        text: String,
        speed: Float,
        pitch: Float,
        expectedGeneration: Long,
        captionUtteranceId: String = ""
    ) {
        val tts = androidTts ?: return
        if (!isAndroidTtsReady) {
            withTimeoutOrNull(2500L) { androidTtsInitDeferred.await() }
        }
        if (!isAndroidTtsReady || streamGeneration.get() != expectedGeneration) return

        val done = CompletableDeferred<Unit>()
        val utteranceId = "mark_${UUID.randomUUID()}"
        val captionWords = if (captionUtteranceId.isNotEmpty()) {
            text.split(Regex("\\s+")).filter { it.isNotBlank() }
        } else emptyList()
        val wordStarts = if (captionWords.isNotEmpty()) {
            val starts = mutableListOf<Int>()
            var cursor = 0
            for (word in captionWords) {
                val idx = text.indexOf(word, cursor)
                val resolved = if (idx >= 0) idx else cursor
                starts.add(resolved)
                cursor = (resolved + word.length).coerceAtMost(text.length)
            }
            starts
        } else emptyList()

        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
            override fun onRangeStart(id: String?, start: Int, end: Int, frame: Int) {
                if (id == utteranceId && captionUtteranceId.isNotEmpty() && wordStarts.isNotEmpty()) {
                    val idx = wordStarts.indexOfLast { it <= start }.coerceIn(0, captionWords.lastIndex)
                    val current = _captionProgress.value
                    if (current.utteranceId == captionUtteranceId) {
                        _captionProgress.value = current.copy(activeWordIndex = idx, isSpeaking = true)
                    }
                }
            }
            override fun onDone(id: String?) {
                if (id == utteranceId && !done.isCompleted) done.complete(Unit)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId && !done.isCompleted) done.complete(Unit)
            }
            override fun onError(id: String?, errorCode: Int) {
                if (id == utteranceId && !done.isCompleted) done.complete(Unit)
            }
        })

        tts.setSpeechRate(speed)
        tts.setPitch(pitch)
        tts.speak(text, AndroidTts.QUEUE_FLUSH, null, utteranceId)
        done.await()
    }

    private fun findNextSentenceBoundary(text: String): Int? {
        for (i in text.indices) {
            val ch = text[i]
            if (ch == '\n' && i >= 6) return i + 1
            if (ch == '.' || ch == '!' || ch == '?') {
                val hasFollowingWhitespace = (i + 1 < text.length && text[i + 1].isWhitespace())
                if (!hasFollowingWhitespace) continue
                if (ch == '.' && i > 0 && text[i - 1].isDigit() && i + 1 < text.length && text[i + 1].isDigit()) {
                    continue
                }
                if (ch == '.') {
                    val wordStart = text.lastIndexOf(' ', i).let { if (it == -1) 0 else it + 1 }
                    val token = text.substring(wordStart, i + 1).lowercase(Locale.US)
                    if (token in ABBREVIATIONS) continue
                }
                if (i >= 10) return i + 2
            }
        }
        return null
    }

    private fun cleanTextForSpeech(raw: String): String {
        return raw
            .replace(Regex("<think>[\\s\\S]*?</think>", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""\*\(Executed:[^)]*\)\*"""), "")
            .replace(Regex("""\[FILE:[^\]]+]"""), "")
            .replace(Regex("""\[([^\]]+)]\([^)]*\)"""), "$1")
            .replace(Regex("""https?://\S+"""), "")
            .replace(Regex("""[*_`#~>]+"""), "")
            .replace(Regex("""^\s*[-•]\s*\[[ xX]]\s*""", RegexOption.MULTILINE), "")
            .replace(Regex("""[⚡🍳📋🏃🧭🔎🧠✨📄🛒📦🍽️📅🔁⏳✓✕↗⌃⌄]"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
    }
}