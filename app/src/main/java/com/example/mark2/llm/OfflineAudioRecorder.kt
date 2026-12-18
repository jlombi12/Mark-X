package com.example.mark2.llm

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * 100% offline 16kHz 16-bit mono WAV recorder feeding Gemma 4 E4B's native audio encoder
 * via LiteRT-LM Content.AudioBytes (zero cloud STT, zero Whisper).
 */
object OfflineAudioRecorder {
    private const val SAMPLE_RATE = 16_000
    private const val CHANNEL_CONFIG = AudioFormat.CHANNEL_IN_MONO
    private const val AUDIO_FORMAT = AudioFormat.ENCODING_PCM_16BIT
    private const val MAX_RECORDING_SECONDS = 30

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pcmLock = Any()

    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null
    private var pcmBuffer = ByteArrayOutputStream()
    private var recordStartMs: Long = 0L

    private val _isRecording = MutableStateFlow(false)
    val isRecording: StateFlow<Boolean> = _isRecording.asStateFlow()

    private val _elapsedSeconds = MutableStateFlow(0)
    val elapsedSeconds: StateFlow<Int> = _elapsedSeconds.asStateFlow()

    private val _amplitudeLevel = MutableStateFlow(0f)
    val amplitudeLevel: StateFlow<Float> = _amplitudeLevel.asStateFlow()

    data class RecordedClip(
        val wavBytes: ByteArray,
        val durationSec: Int
    )

    @SuppressLint("MissingPermission")
    fun startRecording(onMaxDurationReached: (RecordedClip) -> Unit = {}): Boolean {
        if (_isRecording.value) return true

        val minBuf = AudioRecord.getMinBufferSize(SAMPLE_RATE, CHANNEL_CONFIG, AUDIO_FORMAT)
        if (minBuf <= 0) return false
        val bufferSize = (minBuf * 2).coerceAtLeast(4096)

        val recorder = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                CHANNEL_CONFIG,
                AUDIO_FORMAT,
                bufferSize
            )
        }.getOrNull() ?: return false

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { recorder.release() }
            return false
        }

        synchronized(pcmLock) {
            pcmBuffer = ByteArrayOutputStream()
        }
        audioRecord = recorder
        recordStartMs = System.currentTimeMillis()
        _elapsedSeconds.value = 0
        _amplitudeLevel.value = 0f
        _isRecording.value = true

        recorder.startRecording()

        captureJob = scope.launch {
            val readBuf = ByteArray(bufferSize)
            while (isActive && _isRecording.value) {
                val read = recorder.read(readBuf, 0, readBuf.size)
                if (read > 0) {
                    synchronized(pcmLock) {
                        pcmBuffer.write(readBuf, 0, read)
                    }
                    var maxSample = 0
                    var i = 0
                    while (i + 1 < read) {
                        val low = readBuf[i].toInt() and 0xFF
                        val high = readBuf[i + 1].toInt()
                        val sample = abs((high shl 8) or low)
                        if (sample > maxSample) maxSample = sample
                        i += 4
                    }
                    _amplitudeLevel.value = (maxSample / 32768f).coerceIn(0f, 1f)
                }

                val elapsed = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt()
                _elapsedSeconds.value = elapsed
                if (elapsed >= MAX_RECORDING_SECONDS) {
                    val clip = stopAndBuildWavInternal()
                    if (clip != null) onMaxDurationReached(clip)
                    break
                }
            }
        }
        return true
    }

    fun stopAndBuildWav(): RecordedClip? {
        if (!_isRecording.value) return null
        return stopAndBuildWavInternal()
    }

    fun cancelRecording() {
        _isRecording.value = false
        captureJob?.cancel()
        captureJob = null
        releaseRecorder()
        synchronized(pcmLock) { pcmBuffer.reset() }
        _elapsedSeconds.value = 0
        _amplitudeLevel.value = 0f
    }

    private fun stopAndBuildWavInternal(): RecordedClip? {
        _isRecording.value = false
        captureJob?.cancel()
        captureJob = null
        releaseRecorder()

        val pcmBytes = synchronized(pcmLock) {
            val raw = pcmBuffer.toByteArray()
            pcmBuffer.reset()
            raw
        }
        val duration = ((System.currentTimeMillis() - recordStartMs) / 1000L).toInt().coerceAtLeast(1)
        _elapsedSeconds.value = 0
        _amplitudeLevel.value = 0f

        // Ignore ultra-short accidental taps (< 0.25s = 8000 bytes at 16kHz 16-bit mono)
        if (pcmBytes.size < 8000) return null
        return RecordedClip(
            wavBytes = wrapPcmAsWav(pcmBytes, SAMPLE_RATE, channels = 1, bitsPerSample = 16),
            durationSec = duration
        )
    }

    private fun releaseRecorder() {
        audioRecord?.let { rec ->
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        audioRecord = null
    }

    private fun wrapPcmAsWav(
        pcmData: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        val byteRate = sampleRate * channels * bitsPerSample / 8
        val blockAlign = (channels * bitsPerSample / 8).toShort()
        val dataSize = pcmData.size
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(chunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        return ByteArray(44 + dataSize).also { out ->
            System.arraycopy(header, 0, out, 0, 44)
            System.arraycopy(pcmData, 0, out, 44, dataSize)
        }
    }
}