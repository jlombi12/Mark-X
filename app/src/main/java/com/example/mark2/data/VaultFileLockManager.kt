package com.example.mark2.data

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/**
 * Centralized per-file lock registry keyed by canonical path.
 * Ensures concurrent UI edits, station agents, and background workers never
 * corrupt or race on the same Markdown or JSON file inside the Vault.
 */
object VaultFileLockManager {
    private val coroutineMutexes = ConcurrentHashMap<String, Mutex>()
    private val blockingLocks = ConcurrentHashMap<String, Any>()

    fun canonicalKey(file: File): String =
        runCatching { file.canonicalPath }.getOrElse { file.absolutePath }

    fun mutexFor(file: File): Mutex =
        coroutineMutexes.computeIfAbsent(canonicalKey(file)) { Mutex() }

    fun blockingLockFor(file: File): Any =
        blockingLocks.computeIfAbsent(canonicalKey(file)) { Any() }

    suspend fun <T> withFileLock(file: File, action: suspend () -> T): T =
        mutexFor(file).withLock { action() }

    inline fun <T> withBlockingFileLock(file: File, action: () -> T): T =
        synchronized(blockingLockFor(file)) { action() }
}
