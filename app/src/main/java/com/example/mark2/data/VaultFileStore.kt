package com.example.mark2.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

object VaultFileStore {

    /**
     * Skips hidden files, temp drafts, corrupt backups, and Syncthing conflict copies
     * so they don't show up as duplicate notes, recipes, or search results.
     */
    fun isIgnoredSyncFile(file: File): Boolean {
        val name = file.name
        return name.startsWith(".") ||
            name.endsWith(".tmp", ignoreCase = true) ||
            name.endsWith(".bak", ignoreCase = true) ||
            name.contains(".sync-conflict-", ignoreCase = true)
    }

    /**
     * Resolves [relativePath] strictly within [root], rejecting blank strings, leading slashes,
     * `..` traversal segments, NUL bytes, and any canonical path escaping [root].
     */
    fun resolveWithinRoot(root: File, relativePath: String): File? {
        val trimmed = relativePath.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("/") || trimmed.startsWith("\\")) return null
        if (trimmed.indexOf('\u0000') >= 0) return null
        val segments = trimmed.split('/', '\\')
        if (segments.any { it == ".." }) return null
        return runCatching {
            val canonicalRoot = root.canonicalFile.toPath()
            val candidate = File(root, trimmed).canonicalFile
            if (candidate.toPath().startsWith(canonicalRoot)) candidate else null
        }.getOrNull()
    }

    /**
     * Writes to a sibling hidden `.tmp` file, flushes & fsyncs to disk, then atomically renames
     * over [file] (with safe copy+sync+delete fallback if rename fails across storage mounts).
     * If [allowShrinkToEmpty] is false, refuses to wipe a non-empty file with blank/[]/{} data.
     */
    fun atomicWriteText(
        file: File,
        content: String,
        allowShrinkToEmpty: Boolean = true
    ): Boolean {
        return VaultFileLockManager.withBlockingFileLock(file) {
            if (!allowShrinkToEmpty && content.trim().let { it.isEmpty() || it == "[]" || it == "{}" }) {
                if (file.exists() && file.length() > 4L) return@withBlockingFileLock false
            }
            writeAtomicallyUnlocked(file, content)
        }
    }

    suspend fun atomicWriteTextSuspend(
        file: File,
        content: String,
        allowShrinkToEmpty: Boolean = true
    ): Boolean = withContext(Dispatchers.IO) {
        VaultFileLockManager.withFileLock(file) {
            atomicWriteText(file, content, allowShrinkToEmpty)
        }
    }

    fun atomicAppendLine(file: File, line: String): Boolean {
        return VaultFileLockManager.withBlockingFileLock(file) {
            runCatching {
                file.parentFile?.mkdirs()
                val existing = if (file.exists() && file.canRead()) file.readText(Charsets.UTF_8) else ""
                val needsLeadingNewline = existing.isNotEmpty() && !existing.endsWith("\n")
                val updated = buildString {
                    append(existing)
                    if (needsLeadingNewline) append('\n')
                    append(line.trimEnd('\r', '\n'))
                    append('\n')
                }
                writeAtomicallyUnlocked(file, updated)
            }.getOrDefault(false)
        }
    }

    suspend fun atomicAppendLineSuspend(file: File, line: String): Boolean =
        withContext(Dispatchers.IO) {
            VaultFileLockManager.withFileLock(file) {
                atomicAppendLine(file, line)
            }
        }

    fun readTextSafe(file: File): String {
        return VaultFileLockManager.withBlockingFileLock(file) {
            if (file.exists() && file.canRead()) {
                runCatching { file.readText(Charsets.UTF_8) }.getOrDefault("")
            } else {
                ""
            }
        }
    }

    suspend fun readTextSuspend(file: File): String = withContext(Dispatchers.IO) {
        VaultFileLockManager.withFileLock(file) {
            readTextSafe(file)
        }
    }

    /**
     * Must only be invoked while holding [VaultFileLockManager.blockingLockFor] on [file].
     */
    private fun writeAtomicallyUnlocked(file: File, content: String): Boolean {
        return runCatching {
            file.parentFile?.mkdirs()
            val bytes = content.toByteArray(Charsets.UTF_8)
            val tmp = File(file.parentFile, ".${file.name}.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            if (!tmp.renameTo(file)) {
                // Safe fallback when cross-mount or FUSE storage prevents atomic rename
                FileOutputStream(file).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                    runCatching { fos.fd.sync() }
                }
                runCatching { tmp.delete() }
            }
            true
        }.getOrDefault(false)
    }
}
