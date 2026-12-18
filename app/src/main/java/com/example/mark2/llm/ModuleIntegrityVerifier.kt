package com.example.mark2.llm

import java.io.File
import java.io.FileInputStream
import java.security.MessageDigest

object ModelIntegrityVerifier {

    data class VerificationResult(
        val ok: Boolean,
        val fileSizeBytes: Long,
        val sha256: String,
        val status: String
    )

    private const val BUFFER_SIZE = 1024 * 1024 // 1 MiB chunks, 64-bit safe for >2 GiB models

    fun computeSha256Streaming(file: File): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(BUFFER_SIZE)
        var totalBytes = 0L
        FileInputStream(file).use { fis ->
            while (true) {
                val read = fis.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
                totalBytes += read.toLong()
            }
        }
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return totalBytes to hex
    }

    /**
     * Checks the model against its pinned fingerprint, or pins it on first verified load.
     * Uses a fast-path size + timestamp check on warm starts so boot stays instant.
     */
    fun verifyOrPinModel(modelFile: File): VerificationResult {
        if (!modelFile.exists() || !modelFile.isFile) {
            return VerificationResult(false, 0L, "", "Missing file")
        }
        val actualSize = modelFile.length()
        if (actualSize < 10_000_000L) {
            return VerificationResult(false, actualSize, "", "File too small ($actualSize bytes)")
        }

        val sidecar = File(modelFile.parentFile, "${modelFile.name}.sha256")
        val sidecarMeta = File(modelFile.parentFile, "${modelFile.name}.size")

        if (sidecar.exists() && sidecarMeta.exists()) {
            val expectedMeta = runCatching { sidecarMeta.readText().trim() }.getOrDefault("")
            val currentMeta = "$actualSize:${modelFile.lastModified()}"
            if (expectedMeta == currentMeta) {
                val cachedHash = runCatching { sidecar.readText().trim().substringBefore(" ") }.getOrDefault("")
                return VerificationResult(true, actualSize, cachedHash, "Pinned fast-path OK")
            }
        }

        val (bytesRead, sha256) = computeSha256Streaming(modelFile)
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
            runCatching { sidecar.writeText("$sha256  ${modelFile.name}\n") }
        }
        runCatching { sidecarMeta.writeText("$bytesRead:${modelFile.lastModified()}") }
        return VerificationResult(true, bytesRead, sha256, "Verified & pinned (${bytesRead / (1024 * 1024)} MB)")
    }
}