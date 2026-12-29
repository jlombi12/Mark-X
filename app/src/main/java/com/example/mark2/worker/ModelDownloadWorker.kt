package com.example.mark2.worker

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.domain.NetworkProofMonitor
import com.example.mark2.domain.WebSearchClient
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.llm.ModelDownloadStatus
import com.example.mark2.llm.ModelIntegrityVerifier
import com.example.mark2.llm.ModelSlot
import com.example.mark2.llm.ModelStorageManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL

/**
 * Resumable WorkManager foreground DATA_SYNC worker that streams `.litertlm` weights
 * from Hugging Face directly into device-accessible storage (`ModelStorageManager`:
 * custom Models folder, `<User Selected Folder>/Models/`, or `Downloads/Mark/Models/`),
 * verifies integrity, and auto-mounts the model into the active runtime.
 */
class ModelDownloadWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val slot = ModelSlot.fromId(inputData.getString(KEY_SLOT_ID)) ?: ModelSlot.DEEP_CHAT
        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel(nm)
        return createForegroundInfo(
            BASE_NOTIFICATION_ID + slot.ordinal,
            friendlySlotTitle(slot),
            0,
            "Preparing download..."
        )
    }

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val slot = ModelSlot.fromId(inputData.getString(KEY_SLOT_ID)) ?: return@withContext Result.failure()
        val fileName = inputData.getString(KEY_FILE_NAME).orEmpty().trim()
        val downloadUrl = inputData.getString(KEY_DOWNLOAD_URL).orEmpty().trim()
        val expectedSize = inputData.getLong(KEY_EXPECTED_SIZE_BYTES, 0L).coerceAtLeast(0L)
        val expectedSha256 = inputData.getString(KEY_EXPECTED_SHA256)?.trim()?.takeIf { it.isNotEmpty() }

        if (!ModelDownloadManager.isModelDownloadAllowed(
                webLookupEnabled = false,
                offlineHardGate = ModelDownloadManager.isOfflineHardGateBlockingDownloads()
            )
        ) {
            ModelDownloadManager.markFailed(
                slot,
                "Local-only lock is turned on. Turn it off in Developer & Diagnostics to download models.",
                canResume = true
            )
            return@withContext Result.failure()
        }

        // Wait for persisted SAF folder URI before selecting the download destination on cold start.
        MarkConfig.init(applicationContext)
        VaultStorageManager.init(applicationContext)
        VaultStorageManager.isLoaded.first { it }
        MarkConfig.ensureDirectoriesExist()
        ModelDownloadManager.bindContext(applicationContext)

        val session = ModelStorageManager.openDownloadSession(applicationContext, fileName)
        if (session == null) {
            ModelDownloadManager.markFailed(slot, "Could not prepare storage for this download.", canResume = false)
            return@withContext Result.failure()
        }

        val initialPublicUrl = WebSearchClient.validatePublicHttpsUrl(downloadUrl)
        if (initialPublicUrl == null) {
            ModelDownloadManager.markFailed(slot, "Download address could not be verified.", canResume = false)
            return@withContext Result.failure()
        }

        val nm = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        ensureChannel(nm)
        val notifId = BASE_NOTIFICATION_ID + slot.ordinal
        val displayTitle = friendlySlotTitle(slot)

        runCatching {
            setForeground(createForegroundInfo(notifId, displayTitle, 0, "Connecting..."))
        }.onFailure { err ->
            Log.w(TAG, "Foreground promotion skipped/failed: ${err.message}")
        }

        NetworkProofMonitor.setActiveWebProvider("Hugging Face")
        try {
            var existingBytes = session.existingPartialBytes().coerceAtLeast(0L)
            var totalBytes = expectedSize

            if (existingBytes > 0L && expectedSize > 0L && existingBytes > expectedSize) {
                session.discardPartial()
                existingBytes = 0L
            }

            var skipDownloadAlreadyComplete = false
            var responseAttempt = openRedirectedConnection(initialPublicUrl, existingBytes)

            if (responseAttempt is ConnectionOutcome.RangeNotSatisfiable) {
                val rangeTotal = responseAttempt.totalSize
                if (existingBytes > 0L && (rangeTotal == existingBytes || (rangeTotal <= 0L && expectedSize > 0L && existingBytes == expectedSize))) {
                    totalBytes = if (rangeTotal > 0L) rangeTotal else expectedSize
                    skipDownloadAlreadyComplete = true
                } else {
                    session.discardPartial()
                    existingBytes = 0L
                    responseAttempt = openRedirectedConnection(initialPublicUrl, 0L)
                }
            }

            if (!skipDownloadAlreadyComplete) {
                var activeConn = when (responseAttempt) {
                    is ConnectionOutcome.Success -> responseAttempt
                    is ConnectionOutcome.Failure -> {
                        ModelDownloadManager.markFailed(slot, responseAttempt.message, canResume = true)
                        nm.cancel(notifId)
                        return@withContext Result.failure()
                    }
                    is ConnectionOutcome.RangeNotSatisfiable -> {
                        ModelDownloadManager.markFailed(slot, "Server rejected range resume (HTTP 416)", canResume = false)
                        nm.cancel(notifId)
                        return@withContext Result.failure()
                    }
                }

                var conn = activeConn.connection
                try {
                    var code = activeConn.responseCode
                    var contentLen = conn.contentLengthLong
                    var resumeOffset: Long
                    var rawOut: OutputStream?

                    if (code == HttpURLConnection.HTTP_PARTIAL && existingBytes > 0L) {
                        val appendStream = session.openWriteStream(append = true)
                        if (appendStream != null) {
                            resumeOffset = existingBytes
                            rawOut = appendStream
                            val contentRangeTotal = parseContentRangeTotal(conn.getHeaderField("Content-Range"))
                            totalBytes = when {
                                contentRangeTotal > 0L -> contentRangeTotal
                                contentLen > 0L -> existingBytes + contentLen
                                else -> expectedSize
                            }
                        } else {
                            // Some SAF providers do not support "wa" append mode; cleanly restart from byte 0.
                            Log.w(TAG, "Provider declined append mode for $fileName; restarting from byte 0")
                            runCatching { conn.disconnect() }
                            session.discardPartial()
                            existingBytes = 0L
                            val freshAttempt = openRedirectedConnection(initialPublicUrl, 0L)
                            activeConn = when (freshAttempt) {
                                is ConnectionOutcome.Success -> freshAttempt
                                is ConnectionOutcome.Failure -> {
                                    ModelDownloadManager.markFailed(slot, freshAttempt.message, canResume = false)
                                    nm.cancel(notifId)
                                    return@withContext Result.failure()
                                }
                                is ConnectionOutcome.RangeNotSatisfiable -> {
                                    ModelDownloadManager.markFailed(slot, "Server rejected fresh download (HTTP 416)", canResume = false)
                                    nm.cancel(notifId)
                                    return@withContext Result.failure()
                                }
                            }
                            conn = activeConn.connection
                            code = activeConn.responseCode
                            contentLen = conn.contentLengthLong
                            resumeOffset = 0L
                            totalBytes = if (contentLen > 0L) contentLen else expectedSize
                            rawOut = session.openWriteStream(append = false)
                        }
                    } else {
                        resumeOffset = 0L
                        totalBytes = if (contentLen > 0L) contentLen else expectedSize
                        rawOut = session.openWriteStream(append = false)
                    }

                    if (rawOut == null) {
                        ModelDownloadManager.markFailed(
                            slot,
                            "Could not write to ${session.destinationLabel}.",
                            canResume = false
                        )
                        nm.cancel(notifId)
                        return@withContext Result.failure()
                    }

                    // Free storage verification (+256 MB safety margin)
                    if (totalBytes > 0L) {
                        val remainingNeeded = (totalBytes - resumeOffset).coerceAtLeast(0L) + STORAGE_MARGIN_BYTES
                        val available = session.availableSpaceBytes()
                        if (available > 0L && available < remainingNeeded) {
                            runCatching { rawOut.close() }
                            ModelDownloadManager.markFailed(
                                slot,
                                "Not enough free space on your phone (need about ${ModelDownloadManager.formatGigabytesCompact(remainingNeeded)} free).",
                                canResume = true
                            )
                            nm.cancel(notifId)
                            return@withContext Result.failure()
                        }
                    }

                    var downloadedBytes = resumeOffset
                    var lastReportTimeMs = System.currentTimeMillis()
                    var lastReportBytes = downloadedBytes
                    var smoothedSpeedBps = 0L

                    ModelDownloadManager.updateProgress(slot, downloadedBytes, totalBytes, 0L)

                    BufferedInputStream(conn.inputStream, BUFFER_BYTES).use { input ->
                        rawOut.use { outStream ->
                            BufferedOutputStream(outStream, BUFFER_BYTES).use { output ->
                                val buf = ByteArray(BUFFER_BYTES)
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    if (isStopped) {
                                        output.flush()
                                        throw CancellationException("Download worker stopped")
                                    }
                                    val read = input.read(buf)
                                    if (read <= 0) break
                                    output.write(buf, 0, read)
                                    downloadedBytes += read.toLong()

                                    val nowMs = System.currentTimeMillis()
                                    val elapsedMs = nowMs - lastReportTimeMs
                                    if (elapsedMs >= PROGRESS_THROTTLE_MS) {
                                        val deltaBytes = (downloadedBytes - lastReportBytes).coerceAtLeast(0L)
                                        val instantBps = if (elapsedMs > 0L) (deltaBytes * 1000L) / elapsedMs else 0L
                                        smoothedSpeedBps = if (smoothedSpeedBps == 0L) instantBps else (smoothedSpeedBps * 3 + instantBps) / 4
                                        ModelDownloadManager.updateProgress(slot, downloadedBytes, totalBytes, smoothedSpeedBps)

                                        val pct = if (totalBytes > 0L) ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100) else 0
                                        val progressLabel = if (totalBytes > 0L) {
                                            "${ModelDownloadManager.formatBundleProgress(downloadedBytes, totalBytes)} ($pct%)"
                                        } else {
                                            ModelDownloadManager.formatGigabytesCompact(downloadedBytes)
                                        }
                                        nm.notify(
                                            notifId,
                                            buildNotification(
                                                title = "Downloading $displayTitle",
                                                text = progressLabel,
                                                progressPercent = pct,
                                                indeterminate = totalBytes <= 0L,
                                                ongoing = true
                                            )
                                        )
                                        lastReportTimeMs = nowMs
                                        lastReportBytes = downloadedBytes
                                    }
                                }
                                output.flush()
                            }
                        }
                    }
                } finally {
                    runCatching { conn.disconnect() }
                }
            }

            // Size & integrity checks
            val actualPartBytes = session.currentWrittenBytes()
            if (actualPartBytes < MIN_MODEL_BYTES) {
                if (actualPartBytes == 0L) session.discardPartial()
                ModelDownloadManager.markFailed(
                    slot,
                    "Download incomplete (${ModelDownloadManager.formatBytes(actualPartBytes)})",
                    canResume = actualPartBytes > 0L
                )
                nm.cancel(notifId)
                return@withContext Result.failure()
            }
            if (totalBytes > 0L && actualPartBytes != totalBytes) {
                val truncated = actualPartBytes < totalBytes
                if (!truncated) session.discardPartial()
                ModelDownloadManager.markFailed(
                    slot,
                    "Downloaded ${ModelDownloadManager.formatBytes(actualPartBytes)} of ${ModelDownloadManager.formatBytes(totalBytes)}. Tap Resume.",
                    canResume = truncated
                )
                nm.cancel(notifId)
                return@withContext Result.failure()
            }

            ModelDownloadManager.updateStatus(slot, ModelDownloadStatus.Verifying(fileName))
            nm.notify(
                notifId,
                buildNotification(
                    title = "Finishing Setup",
                    text = "Verifying downloaded files...",
                    progressPercent = 100,
                    indeterminate = true,
                    ongoing = true
                )
            )

            val verifyStream = session.openVerifyInputStream()
            if (verifyStream == null) {
                ModelDownloadManager.markFailed(
                    slot,
                    "Could not verify the downloaded file in ${session.destinationLabel}.",
                    canResume = true
                )
                nm.cancel(notifId)
                return@withContext Result.failure()
            }
            val (verifiedBytes, computedSha256) = runCatching {
                verifyStream.use { ModelIntegrityVerifier.computeSha256Streaming(it) }
            }.getOrElse {
                session.discardPartial()
                ModelDownloadManager.markFailed(
                    slot,
                    "Downloaded file could not be verified. Tap Retry to try again.",
                    canResume = false
                )
                nm.cancel(notifId)
                return@withContext Result.failure()
            }
            val shaMismatch = expectedSha256 != null && !computedSha256.equals(expectedSha256, ignoreCase = true)
            val invalidPayload = verifiedBytes < 10_000_000L ||
                computedSha256.length != 64 ||
                (totalBytes > 0L && verifiedBytes != totalBytes)
            if (shaMismatch || invalidPayload) {
                session.discardPartial()
                ModelDownloadManager.markFailed(
                    slot,
                    "Downloaded file looked incomplete or corrupted. Tap Retry to try again.",
                    canResume = false
                )
                nm.cancel(notifId)
                return@withContext Result.failure()
            }

            // Atomic commit into device-accessible Models folder
            val committed = session.commitFinal()
            if (committed == null) {
                ModelDownloadManager.markFailed(
                    slot,
                    "Could not save model into ${session.destinationLabel}.",
                    canResume = true
                )
                nm.cancel(notifId)
                return@withContext Result.failure()
            }

            val directFile = committed.directFile
            val committedIsSymlinkOrUnreadable = committed.sizeBytes < 10_000_000L ||
                (directFile != null && (
                    runCatching { java.nio.file.Files.isSymbolicLink(directFile.toPath()) }.getOrDefault(true) ||
                        !ModelStorageManager.canOpenPosixRead(directFile)
                ))
            if (committedIsSymlinkOrUnreadable) {
                runCatching { directFile?.delete() }
                ModelIntegrityVerifier.clearFingerprint(committed.fileName)
                ModelDownloadManager.markFailed(
                    slot,
                    "Downloaded file failed integrity safety checks. Tap Retry to try again.",
                    canResume = false
                )
                nm.cancel(notifId)
                return@withContext Result.failure()
            }

            ModelIntegrityVerifier.pinFingerprint(
                fileName = committed.fileName,
                sizeBytes = committed.sizeBytes,
                lastModifiedMs = committed.lastModifiedMs,
                sha256 = computedSha256
            )

            // Auto-mount into active Mark runtime & persist preference
            val repo = VaultRepository.getInstance(applicationContext)
            repo.awaitInitialized()
            when (slot) {
                ModelSlot.DEEP_CHAT -> {
                    LlmEngine.loadModels(
                        context = applicationContext,
                        chatModelName = committed.fileName,
                        embedModelName = repo.preferences.value.embedModel,
                        forceReload = true
                    )
                }
                ModelSlot.FAST_CHAT -> {
                    LlmEngine.loadModels(
                        context = applicationContext,
                        chatModelName = LlmEngine.activeChatModelName.value,
                        embedModelName = repo.preferences.value.embedModel,
                        forceReload = true
                    )
                }
                ModelSlot.EMBEDDING -> {
                    repo.setEmbedModel(committed.fileName)
                    LlmEngine.switchEmbeddingModel(committed.fileName, applicationContext)
                }
                ModelSlot.VOICE_TTS -> {
                    repo.setTtsModelName(committed.fileName)
                    val defaultVoice = MarkVoiceEngine.resolveEffectiveVoiceId(repo.preferences.value.ttsVoiceId)
                    repo.setTtsVoiceId(defaultVoice)
                    MarkVoiceEngine.initialize(applicationContext, committed.fileName)
                }
            }

            ModelDownloadManager.markCompleted(applicationContext, slot, committed)
            nm.notify(
                notifId + COMPLETE_NOTIF_OFFSET,
                buildNotification(
                    title = if (slot == ModelSlot.DEEP_CHAT || slot == ModelSlot.EMBEDDING) {
                        "Mark's Brain is Ready"
                    } else {
                        "$displayTitle Ready"
                    },
                    text = "Saved to ${committed.displayLocation} — ready for private offline use.",
                    progressPercent = 100,
                    indeterminate = false,
                    ongoing = false
                )
            )
            nm.cancel(notifId)
            Result.success()
        } catch (ce: CancellationException) {
            nm.cancel(notifId)
            if (ModelDownloadManager.downloads.value[slot.id] !is ModelDownloadStatus.Idle) {
                ModelDownloadManager.markFailed(slot, "Download paused", canResume = session.existingPartialBytes() > 0L)
            } else {
                ModelDownloadManager.refreshLocalScanOnly(applicationContext)
            }
            throw ce
        } catch (ioe: IOException) {
            Log.w(TAG, "Network drop while downloading $fileName (attempt=$runAttemptCount): ${ioe.message}")
            nm.cancel(notifId)
            if (runAttemptCount < 2 && !isStopped) {
                ModelDownloadManager.updateStatus(slot, ModelDownloadStatus.Queued)
                Result.retry()
            } else {
                ModelDownloadManager.markFailed(
                    slot,
                    "Connection dropped — your progress is saved. Tap Resume to pick up where you left off.",
                    canResume = session.existingPartialBytes() > 0L
                )
                Result.failure()
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Download error for $fileName: ${t.message}", t)
            nm.cancel(notifId)
            ModelDownloadManager.markFailed(
                slot,
                "Couldn't finish downloading right now. Tap Retry to pick up where you left off.",
                canResume = session.existingPartialBytes() > 0L
            )
            Result.failure()
        } finally {
            NetworkProofMonitor.setActiveWebProvider(null)
        }
    }

    private sealed class ConnectionOutcome {
        data class Success(val connection: HttpURLConnection, val responseCode: Int) : ConnectionOutcome()
        data class RangeNotSatisfiable(val totalSize: Long) : ConnectionOutcome()
        data class Failure(val message: String) : ConnectionOutcome()
    }

    private fun openRedirectedConnection(startUrl: String, rangeStartBytes: Long): ConnectionOutcome {
        var currentUrl = startUrl
        var redirects = 0
        while (redirects <= MAX_REDIRECTS) {
            val conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", "Mark2-Android/1.0")
                setRequestProperty("Accept-Encoding", "identity")
                if (rangeStartBytes > 0L) {
                    setRequestProperty("Range", "bytes=$rangeStartBytes-")
                }
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
            }

            val code = runCatching { conn.responseCode }.getOrElse { err ->
                runCatching { conn.disconnect() }
                return ConnectionOutcome.Failure("Network error: ${err.message ?: "connection failed"}")
            }

            if (code in 300..399) {
                val location = conn.getHeaderField("Location")
                runCatching { conn.disconnect() }
                if (location.isNullOrBlank()) {
                    return ConnectionOutcome.Failure("Redirect missing Location header")
                }
                val resolvedNext = runCatching { URL(URL(currentUrl), location).toString() }.getOrNull()
                val validatedNext = resolvedNext?.let { WebSearchClient.validatePublicHttpsUrl(it) }
                if (validatedNext == null) {
                    return ConnectionOutcome.Failure("Blocked unsafe redirect target")
                }
                currentUrl = validatedNext
                redirects++
                continue
            }

            if (code == 416) {
                val total = parseContentRangeTotal(conn.getHeaderField("Content-Range"))
                runCatching { conn.disconnect() }
                return ConnectionOutcome.RangeNotSatisfiable(total)
            }

            if (code == HttpURLConnection.HTTP_OK || code == HttpURLConnection.HTTP_PARTIAL) {
                return ConnectionOutcome.Success(conn, code)
            }

            runCatching { conn.disconnect() }
            return ConnectionOutcome.Failure("Hugging Face returned HTTP $code")
        }
        return ConnectionOutcome.Failure("Too many redirects while downloading")
    }

    private fun parseContentRangeTotal(header: String?): Long {
        if (header.isNullOrBlank()) return -1L
        val totalPart = header.substringAfter('/', "").trim()
        if (totalPart.isEmpty() || totalPart == "*") return -1L
        return totalPart.toLongOrNull() ?: -1L
    }

    private fun ensureChannel(nm: NotificationManager) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Mark Brain Downloads",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows progress while downloading Mark's private on-device brain"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun friendlySlotTitle(slot: ModelSlot): String = when (slot) {
        ModelSlot.DEEP_CHAT, ModelSlot.EMBEDDING -> "Mark's Brain"
        ModelSlot.FAST_CHAT -> "Quick Reply Pack"
        ModelSlot.VOICE_TTS -> "Mark's Voice"
    }

    private fun createForegroundInfo(
        notifId: Int,
        displayTitle: String,
        percent: Int,
        statusText: String
    ): ForegroundInfo {
        val notification = buildNotification(
            title = "Downloading $displayTitle",
            text = statusText,
            progressPercent = percent,
            indeterminate = percent <= 0,
            ongoing = true
        )
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(
                notifId,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } else {
            ForegroundInfo(notifId, notification)
        }
    }

    private fun buildNotification(
        title: String,
        text: String,
        progressPercent: Int,
        indeterminate: Boolean,
        ongoing: Boolean
    ) = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
        .setSmallIcon(android.R.drawable.stat_sys_download)
        .setContentTitle(title)
        .setContentText(text)
        .setPriority(NotificationCompat.PRIORITY_LOW)
        .setSilent(true)
        .setOngoing(ongoing)
        .setAutoCancel(!ongoing)
        .apply {
            if (ongoing) {
                setProgress(100, progressPercent.coerceIn(0, 100), indeterminate)
            }
        }
        .build()

    companion object {
        private const val TAG = "ModelDownloadWorker"
        private const val CHANNEL_ID = "mark_model_downloads"
        private const val BASE_NOTIFICATION_ID = 48100
        private const val COMPLETE_NOTIF_OFFSET = 100
        private const val CONNECT_TIMEOUT_MS = 15_000
        private const val READ_TIMEOUT_MS = 30_000
        private const val MAX_REDIRECTS = 6
        private const val BUFFER_BYTES = 64 * 1024
        private const val PROGRESS_THROTTLE_MS = 400L
        private const val MIN_MODEL_BYTES = 10_000_000L
        private const val STORAGE_MARGIN_BYTES = 256L * 1024L * 1024L

        const val KEY_SLOT_ID = "slot_id"
        const val KEY_REPO_ID = "repo_id"
        const val KEY_FILE_NAME = "file_name"
        const val KEY_DOWNLOAD_URL = "download_url"
        const val KEY_EXPECTED_SIZE_BYTES = "expected_size_bytes"
        const val KEY_EXPECTED_SHA256 = "expected_sha256"
    }
}
