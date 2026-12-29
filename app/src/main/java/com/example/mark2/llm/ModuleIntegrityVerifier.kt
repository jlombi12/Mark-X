package com.example.mark2.llm

import android.content.Context
import android.net.Uri
import com.example.mark2.core.MarkConfig
import java.io.File
import java.io.FileInputStream
import java.io.InputStream
import java.nio.file.Files
import java.security.MessageDigest

object ModelIntegrityVerifier {

    data class VerificationResult(
        val ok: Boolean,
        val fileSizeBytes: Long,
        val sha256: String,
        val status: String
    )

    private const val BUFFER_SIZE = 1024 * 1024 // 1 MiB chunks, 64-bit safe for >2 GiB models
    private const val MIN_MODEL_BYTES = 10_000_000L

    fun computeSha256Streaming(inputStream: InputStream): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var totalBytes = 0L
        while (true) {
            val read = inputStream.read(buffer)
            if (read <= 0) break
            digest.update(buffer, 0, read)
            totalBytes += read.toLong()
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return totalBytes to hex
    }

    fun computeSha256Streaming(file: File): Pair<Long, String> {
        FileInputStream(file).use { fis ->
            return computeSha256Streaming(fis)
        }
    }

    private fun sidecarPairForKey(keyName: String, fallbackDir: File?): Pair<File, File> {
        val safeKey = keyName
            .replace('/', '_')
            .replace('\\', '_')
            .replace(':', '_')
            .replace("..", "_")
        val baseDir = if (MarkConfig.isContextInitialized) {
            MarkConfig.MODEL_FINGERPRINTS_DIR.apply { if (!exists()) mkdirs() }
        } else {
            fallbackDir ?: MarkConfig.MODEL_FINGERPRINTS_DIR.apply { if (!exists()) mkdirs() }
        }
        return File(baseDir, "$safeKey.sha256") to File(baseDir, "$safeKey.size")
    }

    fun pinFingerprint(
        fileName: String,
        sizeBytes: Long,
        lastModifiedMs: Long,
        sha256: String
    ) {
        val (sidecar, sidecarMeta) = sidecarPairForKey(fileName, fallbackDir = null)
        runCatching { sidecar.writeText("$sha256  $fileName\n") }
        runCatching { sidecarMeta.writeText("$sizeBytes:$lastModifiedMs") }
    }

    fun clearFingerprint(fileName: String, legacyDir: File? = null) {
        val (sidecar, sidecarMeta) = sidecarPairForKey(fileName, legacyDir)
        runCatching { if (sidecar.exists()) sidecar.delete() }
        runCatching { if (sidecarMeta.exists()) sidecarMeta.delete() }
        if (legacyDir != null) {
            runCatching { File(legacyDir, "$fileName.sha256").takeIf { it.exists() }?.delete() }
            runCatching { File(legacyDir, "$fileName.size").takeIf { it.exists() }?.delete() }
        }
    }

    /**
     * Checks a SAF/MediaStore model URI against its pinned fingerprint in app-private storage,
     * or pins it on first verified load without writing sidecar files to user folders.
     */
    fun verifyOrPinUri(
        context: Context,
        fileName: String,
        uri: Uri,
        sizeBytes: Long,
        lastModifiedMs: Long
    ): VerificationResult {
        if (sizeBytes in 1L until MIN_MODEL_BYTES) {
            return VerificationResult(false, sizeBytes, "", "File too small ($sizeBytes bytes)")
        }

        val (sidecar, sidecarMeta) = sidecarPairForKey(fileName, fallbackDir = null)
        if (sidecar.exists() && sidecarMeta.exists() && sizeBytes > 0L) {
            val expectedMeta = runCatching { sidecarMeta.readText().trim() }.getOrDefault("")
            val currentMeta = "$sizeBytes:$lastModifiedMs"
            if (expectedMeta == currentMeta) {
                val cachedHash = runCatching { sidecar.readText().trim().substringBefore(" ") }.getOrDefault("")
                return VerificationResult(true, sizeBytes, cachedHash, "Pinned fast-path OK")
            }
        }

        val stream = runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
            ?: return VerificationResult(false, 0L, "", "Could not open model URI")
        val (bytesRead, sha256) = stream.use { computeSha256Streaming(it) }
        if (bytesRead < MIN_MODEL_BYTES) {
            return VerificationResult(false, bytesRead, sha256, "File too small ($bytesRead bytes)")
        }
        if (sidecar.exists()) {
            val expectedHash = runCatching { sidecar.readText().trim().substringBefore(" ") }.getOrDefault("")
            if (expectedHash.isNotBlank() && !expectedHash.equals(sha256, ignoreCase = true)) {
                return VerificationResult(
                    ok = false,
                    fileSizeBytes = bytesRead,
                    sha256 = sha256,
                    status = "SHA-256 mismatch (file may be corrupted)"
                )
            }
        } else {
            runCatching { sidecar.writeText("$sha256  $fileName\n") }
        }
        runCatching { sidecarMeta.writeText("$bytesRead:$lastModifiedMs") }
        return VerificationResult(true, bytesRead, sha256, "Verified & pinned (${bytesRead / (1024 * 1024)} MB)")
    }

    /**
     * Checks the model against its pinned fingerprint, or pins it on first verified load.
     * Uses a fast-path size + timestamp check on warm starts so boot stays instant.
     */
    fun verifyOrPinModel(modelFile: File): VerificationResult {
        if (!modelFile.exists() || !modelFile.isFile) {
            return VerificationResult(false, 0L, "", "Missing file")
        }
        val isSymlink = runCatching { Files.isSymbolicLink(modelFile.toPath()) }.getOrDefault(true)
        if (isSymlink) {
            return VerificationResult(false, 0L, "", "Symbolic link rejected")
        }
        val actualSize = modelFile.length()
        if (actualSize < MIN_MODEL_BYTES) {
            return VerificationResult(false, actualSize, "", "File too small ($actualSize bytes)")
        }

        val (sidecar, sidecarMeta) = sidecarPairForKey(modelFile.name, modelFile.parentFile)
        // Check legacy sibling sidecar if private sidecar isn't pinned yet.
        val legacySidecar = File(modelFile.parentFile, "${modelFile.name}.sha256")
        val effectiveSidecar = if (sidecar.exists()) sidecar else legacySidecar

        if (sidecar.exists() && sidecarMeta.exists()) {
            val expectedMeta = runCatching { sidecarMeta.readText().trim() }.getOrDefault("")
            val currentMeta = "$actualSize:${modelFile.lastModified()}"
            if (expectedMeta == currentMeta) {
                val cachedHash = runCatching { sidecar.readText().trim().substringBefore(" ") }.getOrDefault("")
                return VerificationResult(true, actualSize, cachedHash, "Pinned fast-path OK")
            }
        }

        val (bytesRead, sha256) = computeSha256Streaming(modelFile)
        if (effectiveSidecar.exists()) {
            val expectedHash = runCatching { effectiveSidecar.readText().trim().substringBefore(" ") }.getOrDefault("")
            if (expectedHash.isNotBlank() && !expectedHash.equals(sha256, ignoreCase = true)) {
                return VerificationResult(
                    ok = false,
                    fileSizeBytes = bytesRead,
                    sha256 = sha256,
                    status = "SHA-256 mismatch (file may be corrupted)"
                )
            }
        }
        if (!sidecar.exists()) {
            runCatching { sidecar.writeText("$sha256  ${modelFile.name}\n") }
        }
        runCatching { sidecarMeta.writeText("$bytesRead:${modelFile.lastModified()}") }
        return VerificationResult(true, bytesRead, sha256, "Verified & pinned (${bytesRead / (1024 * 1024)} MB)")
    }
}
