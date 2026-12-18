package com.example.mark2.domain

import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultFileStore
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class ActivityLogEntry(
    val id: String,
    @SerialName("timestamp_ms") val timestampMs: Long,
    val station: String,
    val action: String,
    val summary: String,
    @SerialName("affected_files") val affectedFiles: List<String> = emptyList(),
    @SerialName("undo_snapshot_id") val undoSnapshotId: String? = null,
    val undone: Boolean = false
)

@Serializable
data class PersistedUndoSnapshot(
    val id: String,
    @SerialName("created_at_ms") val createdAtMs: Long,
    @SerialName("files") val files: Map<String, String?> = emptyMap(),
    @SerialName("created_android_event_id") val createdAndroidEventId: Long? = null
)

data class UndoRestoreResult(
    val ok: Boolean,
    val message: String,
    val restoredFiles: List<String> = emptyList(),
    val createdAndroidEventId: Long? = null
)

/**
 * Durable activity log (`10_System/state/activity_log.jsonl`) + persisted undo snapshot store
 * (`.artifacts/undo/<snapshotId>.json`), strictly root-jailed via [VaultFileStore.resolveWithinRoot].
 * Instantiable directly with custom temp folders for pure JVM restart-survival unit tests.
 */
class DurableActivityLedger(
    private val vaultRoot: File,
    private val logFile: File,
    private val undoRoot: File,
    private val maxEntries: Int = MAX_LOG_ENTRIES,
    private val maxSnapshots: Int = MAX_PERSISTED_SNAPSHOTS
) {
    private val lock = Any()

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    fun captureSnapshot(
        files: List<File>,
        createdAndroidEventId: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ): String {
        val snapshotId = UUID.randomUUID().toString().replace("-", "").take(12)
        val canonicalVaultPath = runCatching { vaultRoot.canonicalFile.toPath() }.getOrNull()
        val fileMap = linkedMapOf<String, String?>()

        files.forEach { file ->
            val relPath = toSafeRelativePath(file, canonicalVaultPath) ?: return@forEach
            fileMap[relPath] = if (file.exists()) VaultFileStore.readTextSafe(file) else null
        }
        if (fileMap.isEmpty() && createdAndroidEventId == null) return ""

        val snapshot = PersistedUndoSnapshot(
            id = snapshotId,
            createdAtMs = nowMs,
            files = fileMap,
            createdAndroidEventId = createdAndroidEventId
        )

        synchronized(lock) {
            undoRoot.mkdirs()
            val targetFile = resolveSnapshotFile(snapshotId) ?: return snapshotId
            VaultFileStore.atomicWriteText(targetFile, json.encodeToString(snapshot))
            pruneOldSnapshotsLocked()
        }
        return snapshotId
    }

    fun appendEntry(
        station: String,
        action: String,
        summary: String,
        affectedFiles: List<String> = emptyList(),
        undoSnapshotId: String? = null,
        timestampMs: Long = System.currentTimeMillis()
    ): ActivityLogEntry {
        val entry = ActivityLogEntry(
            id = UUID.randomUUID().toString().replace("-", "").take(10),
            timestampMs = timestampMs,
            station = station.trim().ifBlank { "SYSTEM" },
            action = action.trim().ifBlank { "mutation" },
            summary = summary.trim().take(240),
            affectedFiles = affectedFiles.map { it.trim() }.filter { it.isNotBlank() }.distinct(),
            undoSnapshotId = undoSnapshotId?.trim()?.takeIf { it.isNotBlank() },
            undone = false
        )

        synchronized(lock) {
            val existing = readAllLocked().toMutableList()
            existing.add(entry)
            val trimmed = if (existing.size > maxEntries) {
                existing.takeLast(maxEntries)
            } else {
                existing
            }
            writeAllLocked(trimmed)
        }
        return entry
    }

    fun readRecentEntries(limit: Int = maxEntries): List<ActivityLogEntry> = synchronized(lock) {
        readAllLocked().takeLast(limit.coerceAtLeast(1)).asReversed()
    }

    fun readAllEntriesChronological(): List<ActivityLogEntry> = synchronized(lock) {
        readAllLocked()
    }

    fun hasSnapshot(snapshotId: String): Boolean = synchronized(lock) {
        resolveSnapshotFile(snapshotId)?.exists() == true
    }

    fun restoreSnapshot(
        snapshotId: String,
        onFileRestored: (File) -> Unit = {}
    ): UndoRestoreResult {
        val cleanId = sanitizeSnapshotId(snapshotId)
            ?: return UndoRestoreResult(false, "Invalid undo snapshot ID.")

        val snapshot: PersistedUndoSnapshot
        val snapFile: File
        synchronized(lock) {
            val resolved = resolveSnapshotFile(cleanId)
                ?: return UndoRestoreResult(false, "Undo snapshot path rejected.")
            if (!resolved.exists()) {
                return UndoRestoreResult(false, "Undo snapshot expired or already used.")
            }
            val raw = VaultFileStore.readTextSafe(resolved)
            snapshot = runCatching { json.decodeFromString<PersistedUndoSnapshot>(raw) }.getOrNull()
                ?: return UndoRestoreResult(false, "Undo snapshot could not be decoded.")
            snapFile = resolved
        }

        val restoredFiles = mutableListOf<String>()
        snapshot.files.forEach { (relPath, originalText) ->
            val target = VaultFileStore.resolveWithinRoot(vaultRoot, relPath) ?: return@forEach
            if (originalText == null) {
                if (target.exists() && target.delete()) {
                    restoredFiles.add(target.name)
                    onFileRestored(target)
                }
            } else {
                if (VaultFileStore.atomicWriteText(target, originalText)) {
                    restoredFiles.add(target.name)
                    onFileRestored(target)
                }
            }
        }

        synchronized(lock) {
            runCatching { snapFile.delete() }
            markSnapshotUndoneLocked(cleanId)
        }

        val hasCalEvent = snapshot.createdAndroidEventId != null
        return when {
            restoredFiles.isNotEmpty() || hasCalEvent -> UndoRestoreResult(
                ok = true,
                message = if (restoredFiles.isNotEmpty()) {
                    "Undid change (${restoredFiles.size} file(s) restored)"
                } else {
                    "Undid calendar event"
                },
                restoredFiles = restoredFiles,
                createdAndroidEventId = snapshot.createdAndroidEventId
            )
            else -> UndoRestoreResult(false, "Nothing to restore.")
        }
    }

    fun markSnapshotUndone(snapshotId: String) {
        val cleanId = sanitizeSnapshotId(snapshotId) ?: return
        synchronized(lock) {
            markSnapshotUndoneLocked(cleanId)
        }
    }

    fun attachCreatedAndroidEventId(snapshotId: String, androidEventId: Long) {
        val cleanId = sanitizeSnapshotId(snapshotId) ?: return
        synchronized(lock) {
            val resolved = resolveSnapshotFile(cleanId) ?: return
            if (!resolved.exists()) return
            val raw = VaultFileStore.readTextSafe(resolved)
            val snapshot = runCatching { json.decodeFromString<PersistedUndoSnapshot>(raw) }.getOrNull() ?: return
            val updated = snapshot.copy(createdAndroidEventId = androidEventId)
            VaultFileStore.atomicWriteText(resolved, json.encodeToString(updated))
        }
    }

    private fun markSnapshotUndoneLocked(cleanId: String) {
        val entries = readAllLocked()
        if (entries.isEmpty()) return
        var changed = false
        val updated = entries.map { e ->
            if (e.undoSnapshotId == cleanId && !e.undone) {
                changed = true
                e.copy(undone = true)
            } else e
        }
        if (changed) {
            writeAllLocked(updated)
        }
    }

    private fun readAllLocked(): List<ActivityLogEntry> {
        if (!logFile.exists()) return emptyList()
        val raw = VaultFileStore.readTextSafe(logFile)
        if (raw.isBlank()) return emptyList()
        return raw.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .mapNotNull { line -> runCatching { json.decodeFromString<ActivityLogEntry>(line) }.getOrNull() }
            .toList()
    }

    private fun writeAllLocked(entries: List<ActivityLogEntry>) {
        logFile.parentFile?.mkdirs()
        val payload = if (entries.isEmpty()) {
            ""
        } else {
            entries.joinToString("\n") { json.encodeToString(it) } + "\n"
        }
        VaultFileStore.atomicWriteText(logFile, payload, allowShrinkToEmpty = true)
    }

    private fun pruneOldSnapshotsLocked() {
        val files = undoRoot.listFiles { f -> f.isFile && f.extension.equals("json", ignoreCase = true) }
            ?: return
        if (files.size <= maxSnapshots) return
        files.sortedBy { it.lastModified() }
            .take(files.size - maxSnapshots)
            .forEach { runCatching { it.delete() } }
    }

    private fun resolveSnapshotFile(snapshotId: String): File? {
        val safeId = sanitizeSnapshotId(snapshotId) ?: return null
        return VaultFileStore.resolveWithinRoot(undoRoot, "$safeId.json")
    }

    private fun sanitizeSnapshotId(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 48) return null
        if (!trimmed.all { it.isLetterOrDigit() || it == '_' || it == '-' }) return null
        return trimmed
    }

    private fun toSafeRelativePath(file: File, canonicalVaultPath: java.nio.file.Path?): String? {
        val rootPath = canonicalVaultPath ?: return null
        val candidatePath = runCatching { file.canonicalFile.toPath() }.getOrNull() ?: return null
        if (!candidatePath.startsWith(rootPath)) return null
        val rel = rootPath.relativize(candidatePath).toString().replace('\\', '/')
        if (rel.isBlank()) return null
        // Verify round-trip through resolveWithinRoot
        return if (VaultFileStore.resolveWithinRoot(vaultRoot, rel) != null) rel else null
    }

    companion object {
        const val MAX_LOG_ENTRIES = 200
        const val MAX_PERSISTED_SNAPSHOTS = 64
    }
}

/**
 * Default process-wide durable activity log bound to [MarkConfig] SSOT paths.
 */
object ActivityLogStore {
    val UNDO_DIR: File
        get() = File(MarkConfig.ARTIFACTS_ROOT, "undo")

    private val ledger: DurableActivityLedger by lazy {
        DurableActivityLedger(
            vaultRoot = MarkConfig.VAULT_ROOT,
            logFile = MarkConfig.ACTIVITY_LOG_JSONL,
            undoRoot = UNDO_DIR
        )
    }

    fun captureSnapshot(files: List<File>, createdAndroidEventId: Long? = null): String =
        ledger.captureSnapshot(files, createdAndroidEventId)

    fun recordActivity(
        station: String,
        action: String,
        summary: String,
        affectedFiles: List<String> = emptyList(),
        undoSnapshotId: String? = null
    ): ActivityLogEntry = ledger.appendEntry(
        station = station,
        action = action,
        summary = summary,
        affectedFiles = affectedFiles,
        undoSnapshotId = undoSnapshotId
    )

    fun readRecentEntries(limit: Int = 50): List<ActivityLogEntry> =
        ledger.readRecentEntries(limit)

    fun hasSnapshot(snapshotId: String): Boolean =
        ledger.hasSnapshot(snapshotId)

    fun restoreSnapshot(
        snapshotId: String,
        onFileRestored: (File) -> Unit = {}
    ): UndoRestoreResult = ledger.restoreSnapshot(snapshotId, onFileRestored)

    fun markSnapshotUndone(snapshotId: String) =
        ledger.markSnapshotUndone(snapshotId)

    fun attachCreatedAndroidEventId(snapshotId: String, androidEventId: Long) =
        ledger.attachCreatedAndroidEventId(snapshotId, androidEventId)
}
