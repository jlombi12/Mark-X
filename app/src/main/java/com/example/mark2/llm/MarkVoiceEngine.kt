package com.example.mark2.llm

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import android.speech.tts.TextToSpeech as AndroidTts
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.util.Log
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.StationVoiceProfile
import com.example.mark2.domain.MarkStation
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech as MediaPipeTts
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs

object MarkVoiceEngine {
    private const val TAG = "MarkVoiceEngine"
    private const val DEFAULT_SAMPLE_RATE = 24_000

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

        val resolvedVoice = saved?.voiceOverride?.takeIf { it.isNotBlank() } ?: prefs.ttsVoiceId.ifBlank { "am_michael" }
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

    private data class SpeechTask(
        val streamGeneration: Long,
        val text: String,
        val params: ResolvedSpeechParams
    )

    private val ttsDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "MarkVoice-Kokoro").apply { isDaemon = true }
    }.asCoroutineDispatcher()
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var appContextRef: Context? = null
    private var preferredModelRef: String = "kokoro_int8_gpu_fp16.litertlm"

    private var kokoroTts: MediaPipeTts? = null
    private var loadedKokoroFileName: String? = null
    private var loadedSpeakingRate: Float = -1f
    private var loadedDelegateName: String = ""
    private var kokoroFailedSignature: String? = null

    private var androidTts: AndroidTts? = null
    private var isAndroidTtsReady = false
    private var activeAudioTrack: AudioTrack? = null

    private val speechQueue = Channel<SpeechTask>(Channel.UNLIMITED)
    private val streamGeneration = AtomicLong(0L)
    private var consumerStarted = false
    private var consumedVisibleLength = 0

    private val _voiceBackendStatus = MutableStateFlow("Voice Ready (Standby)")
    val voiceBackendStatus: StateFlow<String> = _voiceBackendStatus.asStateFlow()

    private val _isSpeaking = MutableStateFlow(false)
    val isSpeaking: StateFlow<Boolean> = _isSpeaking.asStateFlow()

    private val _discoveredModelVoices = MutableStateFlow<List<String>>(emptyList())
    val discoveredModelVoices: StateFlow<List<String>> = _discoveredModelVoices.asStateFlow()

    private val ABBREVIATIONS = setOf(
        "mr.", "mrs.", "ms.", "dr.", "st.", "jr.", "sr.", "vs.", "etc.", "e.g.", "i.e.",
        "oz.", "lb.", "lbs.", "tsp.", "tbsp.", "pt.", "qt.", "min.", "hr.", "hrs.", "approx."
    )

    fun initialize(context: Context, preferredModelName: String = "kokoro_int8_gpu_fp16.litertlm") {
        appContextRef = context.applicationContext
        preferredModelRef = preferredModelName
        startConsumerIfNeeded()
        initAndroidTtsFallback(context.applicationContext)

        val foundFile = resolveKokoroFile(preferredModelName)
        if (kokoroTts == null) {
            _voiceBackendStatus.value = if (foundFile != null) {
                "Kokoro Ready (Lazy Load) • ${foundFile.name}"
            } else {
                "Offline Neural TTS Ready (Drop kokoro_int8_gpu_fp16.litertlm in Models/)"
            }
        }
    }

    fun discoverTtsModels(): List<String> {
        val dirs = listOf(
            MarkConfig.MODELS_DIR,
            File(MarkConfig.VAULT_ROOT, "01_System/models"),
            File("/sdcard/Download")
        )
        val found = mutableSetOf<String>()
        dirs.forEach { dir ->
            if (dir.exists()) {
                dir.listFiles()?.forEach { f ->
                    val n = f.name.lowercase(Locale.US)
                    if (f.isFile && n.endsWith(".litertlm") &&
                        (n.contains("kokoro") || n.contains("phonon") || n.contains("pocket") || n.contains("tts"))
                    ) {
                        found.add(f.name)
                    }
                }
            }
        }
        return found.sorted()
    }

    private fun resolveKokoroFile(preferredName: String): File? {
        val dirs = listOf(
            MarkConfig.MODELS_DIR,
            File(MarkConfig.VAULT_ROOT, "01_System/models"),
            File("/sdcard/Download")
        )
        for (dir in dirs) {
            if (!dir.exists()) continue
            val exact = File(dir, preferredName)
            if (exact.exists() && exact.isFile) return exact
            val match = dir.listFiles()?.firstOrNull {
                val n = it.name.lowercase(Locale.US)
                it.isFile && n.endsWith(".litertlm") &&
                        (n.contains("kokoro") || n.contains("phonon") || n.contains("pocket") || n.contains("tts"))
            }
            if (match != null) return match
        }
        return null
    }

    private suspend fun ensureKokoroLoaded(
        voiceId: String,
        speakingRate: Float,
        preferredDelegate: String
    ): MediaPipeTts? = withContext(ttsDispatcher) {
        val ctx = appContextRef ?: return@withContext null
        val modelFile = resolveKokoroFile(preferredModelRef) ?: return@withContext null

        val quantizedRate = (kotlin.math.round(speakingRate * 20f) / 20f).coerceIn(0.60f, 1.60f)
        val wantsCpu = preferredDelegate.equals("CPU", true) || !modelFile.name.contains("gpu", ignoreCase = true)
        val targetDelegateName = if (wantsCpu) "CPU" else "GPU"

        val alreadyMatches = kokoroTts != null &&
                loadedKokoroFileName == modelFile.name &&
                abs(loadedSpeakingRate - quantizedRate) < 0.01f &&
                loadedDelegateName == targetDelegateName

        if (alreadyMatches) {
            return@withContext kokoroTts
        }

        val sig = "${modelFile.name}|$quantizedRate|$targetDelegateName"
        if (kokoroFailedSignature == sig && kokoroTts == null) {
            return@withContext null
        }

        runCatching { kokoroTts?.close() }
        kokoroTts = null

        val cacheDir = File(ctx.cacheDir, "kokoro_tts_cache").apply { mkdirs() }.absolutePath
        val delegatesToTry = if (wantsCpu) listOf(Delegate.CPU) else listOf(Delegate.GPU, Delegate.CPU)

        for (delegate in delegatesToTry) {
            try {
                _voiceBackendStatus.value = "Loading Kokoro (${delegate.name} @ ${String.format(Locale.US, "%.2f", quantizedRate)}x)..."
                val baseOptions = BaseOptions.builder()
                    .setModelAssetPath(modelFile.absolutePath)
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
                loadedKokoroFileName = modelFile.name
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
                return@withContext tts
            } catch (e: Exception) {
                Log.w(TAG, "Kokoro init failed on ${delegate.name}: ${e.message}", e)
            }
        }

        kokoroFailedSignature = sig
        _voiceBackendStatus.value = "Offline Neural TTS Fallback"
        return@withContext null
    }

    private fun initAndroidTtsFallback(appContext: Context) {
        if (androidTts != null) return
        androidTts = AndroidTts(appContext) { status ->
            if (status == AndroidTts.SUCCESS) {
                androidTts?.language = Locale.US
                selectBestOfflineNeuralVoice(androidTts)
                isAndroidTtsReady = true
            }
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
    }

    fun shutdown() {
        stopSpeaking()
        runCatching { kokoroTts?.close() }
        kokoroTts = null
        loadedKokoroFileName = null
        loadedSpeakingRate = -1f
        kokoroFailedSignature = null
        runCatching { androidTts?.shutdown() }
        androidTts = null
        isAndroidTtsReady = false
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
                            expectedGeneration = task.streamGeneration
                        )
                        if (!played && task.streamGeneration == streamGeneration.get()) {
                            val combinedSpeed = (p.kokoroBaseSpeed * p.relativeTrackSpeed).coerceIn(0.60f, 1.80f)
                            speakWithAndroidTtsBlocking(task.text, combinedSpeed, p.effectivePitch, task.streamGeneration)
                        }
                    } else {
                        val combinedSpeed = (p.kokoroBaseSpeed * p.relativeTrackSpeed).coerceIn(0.60f, 1.80f)
                        speakWithAndroidTtsBlocking(task.text, combinedSpeed, p.effectivePitch, task.streamGeneration)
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
        expectedGeneration: Long
    ): Boolean = withContext(ttsDispatcher) {
        return@withContext try {
            val synthOpts = SynthesisOptions(voiceId, null)
            val result = tts.synthesize(text, synthOpts)
            if (streamGeneration.get() != expectedGeneration) return@withContext true
            val samples = result.samples
            if (samples.isEmpty()) return@withContext false

            playPcm16(
                floatSamples = samples,
                sampleRate = result.sampleRateHz.takeIf { it > 0 } ?: DEFAULT_SAMPLE_RATE,
                relativeSpeed = relativeTrackSpeed,
                pitch = effectivePitch,
                expectedGeneration = expectedGeneration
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
        expectedGeneration: Long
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
            while (offset < pcm16.size && streamGeneration.get() == expectedGeneration) {
                val count = minOf(chunk, pcm16.size - offset)
                track.write(pcm16, offset, count, AudioTrack.WRITE_BLOCKING)
                offset += count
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
        expectedGeneration: Long
    ) {
        val tts = androidTts ?: return
        if (!isAndroidTtsReady || streamGeneration.get() != expectedGeneration) return

        val done = CompletableDeferred<Unit>()
        val utteranceId = "mark_${UUID.randomUUID()}"

        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}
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