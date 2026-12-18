package com.example.mark2.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

/**
 * Versioned JSON envelope for structured satellite state files stored inside the Vault
 * (`10_System/state/`). Guarantees forward-compatible schema evolution and audit timestamps.
 */
@Serializable
data class VersionedStateEnvelope<T>(
    @SerialName("schema_version") val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    @SerialName("updated_at") val updatedAt: Long = System.currentTimeMillis(),
    val data: T
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

/**
 * Reusable, coroutine-safe satellite JSON state store backed by [VaultFileLockManager] and
 * [VaultFileStore] atomic writes.
 *
 * - Wraps every payload in [VersionedStateEnvelope] (`schema_version`, `updated_at`, `data`).
 * - Handles missing or malformed files gracefully: logs a warning, backs up corrupt files
 *   with a `.bak` suffix, and initializes clean defaults without crashing.
 */
object VaultSatelliteStateStore {
    private const val TAG = "VaultSatelliteState"

    val json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
        encodeDefaults = true
        coerceInputValues = true
        isLenient = true
    }

    suspend fun <T> readState(
        file: File,
        serializer: KSerializer<T>,
        defaultProvider: () -> T
    ): VersionedStateEnvelope<T> = withContext(Dispatchers.IO) {
        VaultFileLockManager.withFileLock(file) {
            readStateUnlocked(file, serializer, defaultProvider)
        }
    }

    suspend fun <T> writeState(
        file: File,
        serializer: KSerializer<T>,
        data: T,
        schemaVersion: Int = VersionedStateEnvelope.CURRENT_SCHEMA_VERSION
    ): VersionedStateEnvelope<T> = withContext(Dispatchers.IO) {
        VaultFileLockManager.withFileLock(file) {
            writeStateUnlocked(file, serializer, data, schemaVersion)
        }
    }

    /**
     * Holds the per-file coroutine [kotlinx.coroutines.sync.Mutex] across the entire
     * read -> transform -> atomic write cycle so concurrent toggles never overwrite each other.
     */
    suspend fun <T> updateState(
        file: File,
        serializer: KSerializer<T>,
        defaultProvider: () -> T,
        schemaVersion: Int = VersionedStateEnvelope.CURRENT_SCHEMA_VERSION,
        transform: (T) -> T
    ): VersionedStateEnvelope<T> = withContext(Dispatchers.IO) {
        VaultFileLockManager.withFileLock(file) {
            val current = readStateUnlocked(file, serializer, defaultProvider)
            val updatedData = transform(current.data)
            writeStateUnlocked(file, serializer, updatedData, schemaVersion)
        }
    }

    private fun <T> readStateUnlocked(
        file: File,
        serializer: KSerializer<T>,
        defaultProvider: () -> T
    ): VersionedStateEnvelope<T> {
        if (!file.exists()) {
            return VersionedStateEnvelope(
                schemaVersion = VersionedStateEnvelope.CURRENT_SCHEMA_VERSION,
                updatedAt = System.currentTimeMillis(),
                data = defaultProvider()
            )
        }

        val raw = VaultFileStore.readTextSafe(file).trim()
        if (raw.isBlank()) {
            logWarn("Empty satellite state file ${file.name}; initializing clean defaults.")
            val fresh = defaultProvider()
            return writeStateUnlocked(file, serializer, fresh, VersionedStateEnvelope.CURRENT_SCHEMA_VERSION)
        }

        return runCatching {
            val envelopeSerializer = VersionedStateEnvelope.serializer(serializer)
            val decoded = json.decodeFromString(envelopeSerializer, raw)
            if (decoded.schemaVersion < 1) {
                logWarn("Invalid schema_version=${decoded.schemaVersion} in ${file.name}; upgrading to v1.")
                decoded.copy(schemaVersion = VersionedStateEnvelope.CURRENT_SCHEMA_VERSION)
            } else {
                decoded
            }
        }.getOrElse { err ->
            logWarn("Malformed satellite state file ${file.name} (${err.message}); backing up to .bak and resetting.")
            backupCorruptFile(file)
            val fresh = defaultProvider()
            writeStateUnlocked(file, serializer, fresh, VersionedStateEnvelope.CURRENT_SCHEMA_VERSION)
        }
    }

    private fun <T> writeStateUnlocked(
        file: File,
        serializer: KSerializer<T>,
        data: T,
        schemaVersion: Int
    ): VersionedStateEnvelope<T> {
        val envelope = VersionedStateEnvelope(
            schemaVersion = schemaVersion,
            updatedAt = System.currentTimeMillis(),
            data = data
        )
        val envelopeSerializer = VersionedStateEnvelope.serializer(serializer)
        val encoded = json.encodeToString(envelopeSerializer, envelope)
        VaultFileStore.atomicWriteText(file = file, content = encoded, allowShrinkToEmpty = true)
        return envelope
    }

    private fun backupCorruptFile(file: File) {
        runCatching {
            if (!file.exists()) return
            val bakFile = File(file.parentFile, "${file.name}.bak")
            val raw = VaultFileStore.readTextSafe(file)
            VaultFileStore.atomicWriteText(bakFile, raw, allowShrinkToEmpty = true)
        }.onFailure { e ->
            logWarn("Could not write corrupt backup for ${file.name}: ${e.message}")
        }
    }

    private fun logWarn(message: String) {
        runCatching { Log.w(TAG, message) }
    }
}
