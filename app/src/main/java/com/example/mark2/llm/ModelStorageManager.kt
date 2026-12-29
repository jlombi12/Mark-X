package com.example.mark2.llm

import android.content.ContentResolver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import androidx.documentfile.provider.DocumentFile
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.ExternalModelRecord
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultStorageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

enum class ModelStorageBackend {
    EXTERNAL_PICKED_URI,
    CUSTOM_MODELS_SAF,
    USER_VAULT_MODELS_SAF,
    PUBLIC_DOWNLOADS_MEDIASTORE,
    LEGACY_APP_SCOPED
}

data class StoredModelHandle(
    val fileName: String,
    val sizeBytes: Long,
    val lastModifiedMs: Long,
    val backend: ModelStorageBackend,
    val contentUri: Uri? = null,
    val directFile: File? = null,
    val displayLocation: String
)

data class ActiveDownloadDestination(
    val backend: ModelStorageBackend,
    val displayLocation: String,
    val safModelsDir: DocumentFile? = null,
    val mediaStoreRelativePath: String? = null
)

interface ModelDownloadSession {
    val destinationLabel: String
    val backend: ModelStorageBackend
    fun existingPartialBytes(): Long
    fun availableSpaceBytes(): Long
    fun openWriteStream(append: Boolean): OutputStream?
    fun currentWrittenBytes(): Long
    fun openVerifyInputStream(): InputStream?
    fun commitFinal(): StoredModelHandle?
    fun discardPartial()
}

sealed class ModelPathResolution {
    data class Success(val file: File, val wasStagedInCache: Boolean) : ModelPathResolution()
    data class Failure(val userMessage: String, val technicalDetail: String = "") : ModelPathResolution()
}

/**
 * Single storage bridge for on-device `.litertlm` model files under Android 14/15 Scoped Storage.
 *
 * Storage priority for new downloads:
 * 1. User-chosen custom Models SAF folder (`VaultStorageManager.persistedModelsTreeUri`).
 * 2. `<User Selected Folder>/Models/` inside `VaultStorageManager.persistedTreeUri`.
 * 3. Device-accessible `Downloads/Mark/Models/` via `MediaStore.Downloads`.
 *
 * Files selected via `ACTION_OPEN_DOCUMENT` persist their `content://` read permission and are
 * referenced in place whenever possible instead of copying multi-GB files into app-private storage.
 */
object ModelStorageManager {
    private const val TAG = "ModelStorageManager"
    private const val MIME_LITERTLM = "application/x-litertlm"
    private const val MIME_MODEL_PART = "application/x-mark-model-part"
    private const val MIME_OCTET_STREAM = "application/octet-stream"
    private const val COPY_BUFFER_BYTES = 256 * 1024
    private const val PROGRESS_EMIT_INTERVAL_MS = 150L
    private const val RUNTIME_CACHE_MARGIN_BYTES = 256L * 1024L * 1024L
    private const val PRIMARY_EXTERNAL_PREFIX = "primary:"
    private const val EXTERNAL_STORAGE_AUTHORITY = "com.android.externalstorage.documents"

    private val latestDiscoveredModels = AtomicReference<List<StoredModelHandle>>(emptyList())

    fun cachedDiscoveredModels(): List<StoredModelHandle> = latestDiscoveredModels.get()

    // --- Pure, JVM-unit-testable helpers ---

    /**
     * Normalizes `.litertlm` display names (including MediaProvider `.litertlm.bin` fallbacks)
     * and rejects traversal sequences, non-model extensions, and control characters.
     */
    fun normalizeModelDisplayName(rawName: String?): String? {
        val raw = rawName?.trim() ?: return null
        if (raw.isEmpty() || raw.indexOf('\u0000') >= 0) return null
        val adjusted = if (raw.endsWith(".litertlm.bin", ignoreCase = true)) {
            raw.dropLast(".bin".length)
        } else {
            raw
        }
        return ModelDownloadManager.sanitizeImportedModelFileName(adjusted)
    }

    /**
     * Parses `"primary:<relative/path>"` SAF document IDs safely, rejecting traversal sequences
     * and non-primary volumes.
     */
    fun parsePrimaryExternalRelativePath(documentId: String?): String? {
        val raw = documentId?.trim() ?: return null
        if (!raw.startsWith(PRIMARY_EXTERNAL_PREFIX, ignoreCase = true)) return null
        if (raw.indexOf('\u0000') >= 0) return null
        val rel = raw.substring(PRIMARY_EXTERNAL_PREFIX.length)
            .replace('\\', '/')
            .trimStart('/')
        if (rel.isEmpty()) return null
        if (rel.startsWith('/')) return null
        val segments = rel.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return segments.joinToString("/")
    }

    /**
     * Deduplicates discovered model handles by lowercase filename, keeping the highest-priority
     * backend (`EXTERNAL_PICKED_URI` < `CUSTOM_MODELS_SAF` < `USER_VAULT_MODELS_SAF` <
     * `PUBLIC_DOWNLOADS_MEDIASTORE` < `LEGACY_APP_SCOPED`).
     */
    fun deduplicateHandlesByPriority(handles: List<StoredModelHandle>): List<StoredModelHandle> {
        val seen = HashSet<String>()
        val result = mutableListOf<StoredModelHandle>()
        handles
            .sortedBy { it.backend.ordinal }
            .forEach { handle ->
                val key = handle.fileName.lowercase(Locale.US)
                if (seen.add(key)) {
                    result.add(handle)
                }
            }
        return result
    }

    fun buildRuntimeCacheStamp(handle: StoredModelHandle): String =
        "${handle.contentUri ?: handle.directFile?.absolutePath}|${handle.sizeBytes}|${handle.lastModifiedMs}"

    // --- Destination resolution & active download sessions ---

    fun resolveDownloadDestination(context: Context): ActiveDownloadDestination {
        val ctx = context.applicationContext
        if (VaultStorageManager.hasCustomModelsFolderAccess(ctx)) {
            val customDir = VaultStorageManager.resolveCustomModelsDir(ctx)
            if (customDir != null && customDir.canWrite()) {
                val label = VaultStorageManager.customModelsFolderDisplayName.value
                    .ifBlank { customDir.name.orEmpty().ifBlank { "Custom Models Folder" } }
                return ActiveDownloadDestination(
                    backend = ModelStorageBackend.CUSTOM_MODELS_SAF,
                    displayLocation = label,
                    safModelsDir = customDir
                )
            }
        }

        if (VaultStorageManager.hasVaultAccess(ctx)) {
            val userModelsDir = VaultStorageManager.resolveUserModelsSubdir(ctx, createIfMissing = true)
            if (userModelsDir != null && userModelsDir.canWrite()) {
                val vaultName = VaultStorageManager.vaultFolderDisplayName.value
                    .ifBlank { "Selected Folder" }
                val modelsFolderName = userModelsDir.name?.takeIf { it.isNotBlank() }
                    ?: MarkConfig.MODELS_SUBFOLDER_NAME
                return ActiveDownloadDestination(
                    backend = ModelStorageBackend.USER_VAULT_MODELS_SAF,
                    displayLocation = "$vaultName/$modelsFolderName",
                    safModelsDir = userModelsDir
                )
            }
        }

        val relPath = "${Environment.DIRECTORY_DOWNLOADS}/${MarkConfig.PUBLIC_DOWNLOADS_MODELS_SUBPATH}"
        return ActiveDownloadDestination(
            backend = ModelStorageBackend.PUBLIC_DOWNLOADS_MEDIASTORE,
            displayLocation = "Downloads/${MarkConfig.PUBLIC_DOWNLOADS_MODELS_SUBPATH}",
            mediaStoreRelativePath = relPath
        )
    }

    fun openDownloadSession(context: Context, fileName: String): ModelDownloadSession? {
        val cleanName = ModelDownloadManager.sanitizeImportedModelFileName(fileName) ?: return null
        val ctx = context.applicationContext
        val destination = resolveDownloadDestination(ctx)
        return when (destination.backend) {
            ModelStorageBackend.CUSTOM_MODELS_SAF, ModelStorageBackend.USER_VAULT_MODELS_SAF -> {
                val dir = destination.safModelsDir ?: return null
                SafDownloadSession(
                    context = ctx,
                    modelsDir = dir,
                    fileName = cleanName,
                    backend = destination.backend,
                    destinationLabel = destination.displayLocation
                )
            }
            ModelStorageBackend.PUBLIC_DOWNLOADS_MEDIASTORE -> {
                val relPath = destination.mediaStoreRelativePath
                    ?: "${Environment.DIRECTORY_DOWNLOADS}/${MarkConfig.PUBLIC_DOWNLOADS_MODELS_SUBPATH}"
                MediaStoreDownloadSession(
                    context = ctx,
                    relativePath = relPath,
                    fileName = cleanName,
                    destinationLabel = destination.displayLocation
                )
            }
            else -> null
        }
    }

    // --- Discovery, partial tracking & deletion ---

    fun discoverStoredModels(context: Context?): List<StoredModelHandle> {
        val ctx = context?.applicationContext ?: VaultStorageManager.getAppContext()
        val found = mutableListOf<StoredModelHandle>()

        // 1. User-picked external model URIs (persisted read grants)
        if (ctx != null) {
            VaultStorageManager.externalPickedModels.value.forEach { rec ->
                val uri = runCatching { Uri.parse(rec.uriString) }.getOrNull() ?: return@forEach
                val meta = queryAccessibleUriMeta(ctx, uri) ?: return@forEach
                val normalizedName = normalizeModelDisplayName(rec.fileName)
                    ?: normalizeModelDisplayName(meta.displayName)
                    ?: return@forEach
                val direct = tryResolveDirectReadableFile(ctx, uri)
                found.add(
                    StoredModelHandle(
                        fileName = normalizedName,
                        sizeBytes = meta.sizeBytes.takeIf { it > 0L } ?: rec.sizeBytes,
                        lastModifiedMs = meta.lastModifiedMs.takeIf { it > 0L } ?: rec.lastModifiedMs,
                        backend = ModelStorageBackend.EXTERNAL_PICKED_URI,
                        contentUri = uri,
                        directFile = direct,
                        displayLocation = rec.displayLocation.ifBlank { describePickedUriLocation(uri) }
                    )
                )
            }
        }

        // 2. Custom Models SAF folder override
        if (ctx != null && VaultStorageManager.hasCustomModelsFolderAccess(ctx)) {
            val customDir = VaultStorageManager.resolveCustomModelsDir(ctx)
            if (customDir != null) {
                val label = VaultStorageManager.customModelsFolderDisplayName.value
                    .ifBlank { customDir.name.orEmpty().ifBlank { "Custom Models Folder" } }
                scanSafModelsDir(ctx, customDir, ModelStorageBackend.CUSTOM_MODELS_SAF, label, found)
            }
        }

        // 3. Default <User Selected Folder>/Models/
        if (ctx != null && VaultStorageManager.hasVaultAccess(ctx)) {
            val userModelsDir = VaultStorageManager.resolveUserModelsSubdir(ctx, createIfMissing = false)
            if (userModelsDir != null) {
                val vaultName = VaultStorageManager.vaultFolderDisplayName.value
                    .ifBlank { "Selected Folder" }
                val subName = userModelsDir.name?.takeIf { it.isNotBlank() }
                    ?: MarkConfig.MODELS_SUBFOLDER_NAME
                scanSafModelsDir(
                    ctx,
                    userModelsDir,
                    ModelStorageBackend.USER_VAULT_MODELS_SAF,
                    "$vaultName/$subName",
                    found
                )
            }
        }

        // 4. Public Downloads/Mark/Models/ via MediaStore.Downloads
        if (ctx != null) {
            scanMediaStoreDownloadsModels(ctx, found)
        }

        // 5. Canonical local/legacy directories (Models/ > 10_System/models > 01_System/models)
        found.addAll(discoverLocalFileHandles())

        val deduplicated = deduplicateHandlesByPriority(found)
        latestDiscoveredModels.set(deduplicated)
        return deduplicated
    }

    /**
     * Scans [searchDirs] in strict priority order for non-empty `.litertlm` files and deduplicates
     * case-insensitively by filename so canonical folders always win over legacy fallbacks.
     */
    fun discoverLocalFileHandles(
        searchDirs: List<File> = MarkConfig.canonicalModelSearchDirs()
    ): List<StoredModelHandle> {
        val found = mutableListOf<StoredModelHandle>()
        val seenNames = mutableSetOf<String>()
        searchDirs.forEach { dir ->
            if (dir.exists() && dir.isDirectory) {
                runCatching { dir.listFiles() }.getOrNull()?.forEach { file ->
                    if (file.isFile &&
                        file.length() > 0L &&
                        file.name.endsWith(".litertlm", ignoreCase = true)
                    ) {
                        val key = file.name.lowercase(Locale.US)
                        if (seenNames.add(key)) {
                            found.add(
                                StoredModelHandle(
                                    fileName = file.name,
                                    sizeBytes = file.length(),
                                    lastModifiedMs = file.lastModified(),
                                    backend = ModelStorageBackend.LEGACY_APP_SCOPED,
                                    directFile = file,
                                    displayLocation = "App storage (${dir.name})"
                                )
                            )
                        }
                    }
                }
            }
        }
        return found
    }

    fun findPartialDownloadBytes(context: Context?, fileName: String): Long {
        val cleanName = ModelDownloadManager.sanitizeImportedModelFileName(fileName) ?: return 0L
        val ctx = context?.applicationContext ?: VaultStorageManager.getAppContext()
        var best = 0L

        if (ctx != null) {
            val partName = "$cleanName.part"
            if (VaultStorageManager.hasCustomModelsFolderAccess(ctx)) {
                VaultStorageManager.resolveCustomModelsDir(ctx)?.let { dir ->
                    best = maxOf(best, findSafPartBytes(dir, partName))
                }
            }
            if (VaultStorageManager.hasVaultAccess(ctx)) {
                VaultStorageManager.resolveUserModelsSubdir(ctx, createIfMissing = false)?.let { dir ->
                    best = maxOf(best, findSafPartBytes(dir, partName))
                }
            }
            val pending = findPendingMediaStoreEntry(
                ctx,
                "${Environment.DIRECTORY_DOWNLOADS}/${MarkConfig.PUBLIC_DOWNLOADS_MODELS_SUBPATH}",
                cleanName
            )
            if (pending != null) {
                best = maxOf(best, readUriSize(ctx, pending))
            }
        }

        // Legacy partial check
        ModelDownloadManager.resolveSafePartDestination(MarkConfig.MODELS_DIR, cleanName)
            ?.takeIf { it.exists() && it.isFile }
            ?.let { best = maxOf(best, it.length()) }

        return best
    }

    fun deletePartialDownload(context: Context, fileName: String) {
        val cleanName = ModelDownloadManager.sanitizeImportedModelFileName(fileName) ?: return
        val ctx = context.applicationContext
        val partName = "$cleanName.part"

        if (VaultStorageManager.hasCustomModelsFolderAccess(ctx)) {
            VaultStorageManager.resolveCustomModelsDir(ctx)?.let { dir ->
                deleteSafFileByCandidates(ctx, dir, listOf(partName, "$partName.bin"))
            }
        }
        if (VaultStorageManager.hasVaultAccess(ctx)) {
            VaultStorageManager.resolveUserModelsSubdir(ctx, createIfMissing = false)?.let { dir ->
                deleteSafFileByCandidates(ctx, dir, listOf(partName, "$partName.bin"))
            }
        }

        val relPath = "${Environment.DIRECTORY_DOWNLOADS}/${MarkConfig.PUBLIC_DOWNLOADS_MODELS_SUBPATH}"
        findPendingMediaStoreEntry(ctx, relPath, cleanName)?.let { pendingUri ->
            runCatching { ctx.contentResolver.delete(pendingUri, null, null) }
        }

        ModelDownloadManager.resolveSafePartDestination(MarkConfig.MODELS_DIR, cleanName)?.let { part ->
            runCatching { if (part.exists()) part.delete() }
        }
    }

    fun deleteStoredModel(context: Context, handle: StoredModelHandle) {
        val ctx = context.applicationContext
        when (handle.backend) {
            ModelStorageBackend.EXTERNAL_PICKED_URI -> {
                // Unlink external file without deleting user data stored elsewhere on the device.
                VaultStorageManager.removeExternalPickedModel(ctx, handle.fileName)
                clearRuntimeCacheForFile(handle.fileName)
            }
            ModelStorageBackend.CUSTOM_MODELS_SAF, ModelStorageBackend.USER_VAULT_MODELS_SAF -> {
                handle.contentUri?.let { uri ->
                    val deleted = runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, uri) }
                        .getOrDefault(false)
                    if (!deleted) {
                        runCatching { DocumentFile.fromSingleUri(ctx, uri)?.delete() }
                    }
                }
                ModelIntegrityVerifier.clearFingerprint(handle.fileName)
                clearRuntimeCacheForFile(handle.fileName)
            }
            ModelStorageBackend.PUBLIC_DOWNLOADS_MEDIASTORE -> {
                handle.contentUri?.let { uri ->
                    runCatching { ctx.contentResolver.delete(uri, null, null) }
                }
                ModelIntegrityVerifier.clearFingerprint(handle.fileName)
                clearRuntimeCacheForFile(handle.fileName)
            }
            ModelStorageBackend.LEGACY_APP_SCOPED -> {
                handle.directFile?.let { f ->
                    ModelIntegrityVerifier.clearFingerprint(f.name, legacyDir = f.parentFile)
                    runCatching { if (f.exists()) f.delete() }
                }
                clearRuntimeCacheForFile(handle.fileName)
            }
        }
    }

    fun readExternalAvailableBytes(context: Context?): Long {
        val ctx = context?.applicationContext ?: VaultStorageManager.getAppContext()
        val candidates = listOfNotNull(
            runCatching { Environment.getExternalStorageDirectory() }.getOrNull()?.takeIf { it.exists() },
            MarkConfig.MODELS_DIR.takeIf { it.exists() },
            ctx?.filesDir?.takeIf { it.exists() },
            MarkConfig.VAULT_ROOT.takeIf { it.exists() }
        )
        for (dir in candidates) {
            val avail = runCatching { StatFs(dir.absolutePath).availableBytes }.getOrNull()
            if (avail != null && avail > 0L) return avail
        }
        return -1L
    }

    // --- File picker registration (persistable URI grant; device-accessible copy fallback) ---

    suspend fun registerPickedModelUri(
        context: Context,
        uri: Uri,
        onProgress: (copiedBytes: Long, totalBytes: Long) -> Unit = { _, _ -> }
    ): Result<StoredModelHandle> = withContext(Dispatchers.IO) {
        val ctx = context.applicationContext
        val meta = queryAccessibleUriMeta(ctx, uri)
            ?: return@withContext Result.failure(IllegalStateException("Could not read the selected model file."))

        val cleanName = normalizeModelDisplayName(meta.displayName ?: uri.lastPathSegment)
            ?: return@withContext Result.failure(IllegalArgumentException("Please select a .litertlm model file."))

        // Verify the picked URI is readable and non-empty.
        val nonEmpty = runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { it.read() >= 0 } ?: false
        }.getOrDefault(false)
        if (!nonEmpty) {
            return@withContext Result.failure(IllegalStateException("The selected file appears to be empty or unreadable."))
        }

        val kind = ModelDownloadManager.classifyImportedModelFileName(cleanName) ?: LocalModelSlotKind.CHAT

        // Prefer persistable URI permission so we reference the file in place with zero copy.
        val persisted = runCatching {
            ctx.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            true
        }.getOrDefault(false)

        if (persisted) {
            val locationLabel = describePickedUriLocation(uri)
            val record = ExternalModelRecord(
                fileName = cleanName,
                uriString = uri.toString(),
                kindName = kind.name,
                sizeBytes = meta.sizeBytes,
                lastModifiedMs = meta.lastModifiedMs,
                displayLocation = locationLabel
            )
            VaultStorageManager.upsertExternalPickedModel(ctx, record)
            ModelIntegrityVerifier.clearFingerprint(cleanName)
            clearRuntimeCacheForFile(cleanName)
            val direct = tryResolveDirectReadableFile(ctx, uri)
            return@withContext Result.success(
                StoredModelHandle(
                    fileName = cleanName,
                    sizeBytes = meta.sizeBytes,
                    lastModifiedMs = meta.lastModifiedMs,
                    backend = ModelStorageBackend.EXTERNAL_PICKED_URI,
                    contentUri = uri,
                    directFile = direct,
                    displayLocation = locationLabel
                )
            )
        }

        // Third-party/cloud providers that refuse persistable grants: copy into device-accessible
        // destination (<User Folder>/Models/ or Downloads/Mark/Models/), NEVER Android/data/.
        val session = openDownloadSession(ctx, cleanName)
            ?: return@withContext Result.failure(IllegalStateException("Could not open model destination folder."))

        val availableBytes = session.availableSpaceBytes()
        val spaceCheck = ModelDownloadManager.evaluateFreeSpace(meta.sizeBytes, availableBytes)
        if (!spaceCheck.ok) {
            return@withContext Result.failure(
                IllegalStateException(spaceCheck.userMessage ?: "Not enough free storage space.")
            )
        }

        var copiedBytes = 0L
        var lastEmitMs = 0L
        val copiedOk = runCatching {
            session.discardPartial()
            val input = ctx.contentResolver.openInputStream(uri)
                ?: throw IllegalStateException("Could not open the selected model file.")
            val output = session.openWriteStream(append = false)
                ?: throw IllegalStateException("Could not write to ${session.destinationLabel}.")
            input.use { inp ->
                output.use { out ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val read = inp.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        copiedBytes += read
                        val nowMs = System.currentTimeMillis()
                        if (nowMs - lastEmitMs >= PROGRESS_EMIT_INTERVAL_MS) {
                            lastEmitMs = nowMs
                            onProgress(copiedBytes, meta.sizeBytes)
                        }
                    }
                    out.flush()
                }
            }
            if (copiedBytes <= 0L) {
                throw IllegalStateException("The selected file appears to be empty.")
            }
            true
        }.onFailure {
            session.discardPartial()
        }.getOrElse { err ->
            return@withContext Result.failure(err)
        }

        if (!copiedOk) {
            return@withContext Result.failure(IllegalStateException("Could not copy model file."))
        }

        val committed = session.commitFinal()
            ?: run {
                session.discardPartial()
                return@withContext Result.failure(
                    IllegalStateException("Could not finish saving model to ${session.destinationLabel}.")
                )
            }
        ModelIntegrityVerifier.clearFingerprint(committed.fileName)
        clearRuntimeCacheForFile(committed.fileName)
        Result.success(committed)
    }

    // --- Runtime native loading bridge ---

    fun canOpenPosixRead(file: File?): Boolean {
        if (file == null) return false
        return runCatching {
            !java.nio.file.Files.isSymbolicLink(file.toPath()) &&
                file.exists() && file.isFile && file.length() > 0L &&
                FileInputStream(file).use { it.read() >= 0 }
        }.getOrDefault(false)
    }

    fun tryResolveDirectReadableFile(context: Context, uri: Uri): File? {
        return runCatching {
            if (!DocumentsContract.isDocumentUri(context, uri)) return@runCatching null
            if (uri.authority != EXTERNAL_STORAGE_AUTHORITY) return@runCatching null
            val rel = parsePrimaryExternalRelativePath(DocumentsContract.getDocumentId(uri))
                ?: return@runCatching null
            val root = Environment.getExternalStorageDirectory()
            val resolved = VaultFileStore.resolveWithinRoot(root, rel) ?: return@runCatching null
            if (resolved.name.endsWith(".litertlm", ignoreCase = true) && canOpenPosixRead(resolved)) {
                resolved
            } else {
                null
            }
        }.getOrNull()
    }

    /**
     * Pure cache-hit predicate verifying that a staged runtime cache copy exists, matches the
     * source size and source stamp (URI/path + size + mtime), and is POSIX-readable.
     */
    fun isRuntimeCacheHit(
        cachedFile: File,
        expectedSizeBytes: Long,
        expectedStamp: String,
        storedStamp: String
    ): Boolean {
        if (!cachedFile.exists() || !cachedFile.isFile || cachedFile.length() <= 0L) return false
        if (expectedSizeBytes > 0L && cachedFile.length() != expectedSizeBytes) return false
        if (storedStamp.trim() != expectedStamp.trim()) return false
        return canOpenPosixRead(cachedFile)
    }

    /**
     * Resolves a POSIX-readable `.litertlm` path for LiteRT-LM's path-only `EngineConfig`,
     * returning a structured [ModelPathResolution] with plain-English failure diagnostics
     * so callers never silently hang in `WARMING_UP`.
     */
    fun resolveReadablePathDetailed(
        context: Context,
        handle: StoredModelHandle,
        keepActiveFileNames: Set<String> = emptySet(),
        forceStageToCache: Boolean = false,
        onStatusUpdate: ((String) -> Unit)? = null
    ): ModelPathResolution {
        val humanName = ModelDownloadManager.formatHumanModelName(handle.fileName)
        if (!forceStageToCache &&
            handle.directFile != null &&
            handle.directFile.name.endsWith(".litertlm", ignoreCase = true) &&
            canOpenPosixRead(handle.directFile)
        ) {
            return ModelPathResolution.Success(handle.directFile, wasStagedInCache = false)
        }

        val uri = handle.contentUri
            ?: return ModelPathResolution.Failure(
                userMessage = "Mark couldn't open $humanName from storage. Re-select it in Mark's Brain and tap Retry.",
                technicalDetail = "Missing directFile and contentUri for ${handle.fileName}"
            )
        if (!forceStageToCache) {
            tryResolveDirectReadableFile(context, uri)?.let {
                return ModelPathResolution.Success(it, wasStagedInCache = false)
            }
        }

        val cacheDir = MarkConfig.MODELS_RUNTIME_CACHE_DIR.apply { if (!exists()) mkdirs() }
        val targetFile = VaultFileStore.resolveWithinRoot(cacheDir, handle.fileName)
            ?: return ModelPathResolution.Failure(
                userMessage = "Mark couldn't prepare cache storage for $humanName.",
                technicalDetail = "Unsafe cache path for ${handle.fileName}"
            )
        val stampFile = File(cacheDir, "${targetFile.name}.source")
        val expectedStamp = buildRuntimeCacheStamp(handle)
        val existingStamp = runCatching { stampFile.readText().trim() }.getOrDefault("")

        if (isRuntimeCacheHit(targetFile, handle.sizeBytes, expectedStamp, existingStamp)) {
            return ModelPathResolution.Success(targetFile, wasStagedInCache = true)
        }

        val keepLower = (keepActiveFileNames + targetFile.name)
            .map { it.lowercase(Locale.US) }
            .toSet()
        evictInactiveCacheFiles(cacheDir, keepLower)

        val available = runCatching { StatFs(cacheDir.absolutePath).availableBytes }.getOrDefault(-1L)
        val required = handle.sizeBytes.coerceAtLeast(0L) + RUNTIME_CACHE_MARGIN_BYTES
        if (available > 0L && handle.sizeBytes > 0L && available < required) {
            val msg = "Not enough temporary space on your phone to prepare $humanName (needs ${ModelDownloadManager.formatGigabytesCompact(required)})."
            onStatusUpdate?.invoke(msg)
            return ModelPathResolution.Failure(userMessage = msg, technicalDetail = "avail=$available req=$required")
        }

        onStatusUpdate?.invoke("Preparing $humanName...")
        val tmpFile = File(cacheDir, "${targetFile.name}.stage.tmp")
        return try {
            if (tmpFile.exists()) runCatching { tmpFile.delete() }
            val input = context.contentResolver.openInputStream(uri)
                ?: return ModelPathResolution.Failure(
                    userMessage = "Mark couldn't read $humanName from your models folder. Re-select the folder in Mark's Brain and tap Retry.",
                    technicalDetail = "openInputStream returned null for $uri"
                )
            input.use { inp ->
                FileOutputStream(tmpFile).use { out ->
                    val buffer = ByteArray(COPY_BUFFER_BYTES)
                    while (true) {
                        val read = inp.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                    }
                    out.flush()
                    runCatching { out.fd.sync() }
                }
            }
            if (tmpFile.length() <= 0L) {
                runCatching { tmpFile.delete() }
                return ModelPathResolution.Failure(
                    userMessage = "$humanName appears empty or unreadable. Try re-downloading or picking it again.",
                    technicalDetail = "Staged file length was 0 for ${handle.fileName}"
                )
            }
            if (targetFile.exists()) runCatching { targetFile.delete() }
            if (!tmpFile.renameTo(targetFile)) {
                tmpFile.copyTo(targetFile, overwrite = true)
                runCatching { tmpFile.delete() }
            }
            runCatching { stampFile.writeText(expectedStamp) }
            ModelPathResolution.Success(targetFile, wasStagedInCache = true)
        } catch (se: SecurityException) {
            runCatching { if (tmpFile.exists()) tmpFile.delete() }
            Log.w(TAG, "Lost SAF access staging ${handle.fileName}: ${se.message}")
            ModelPathResolution.Failure(
                userMessage = "Mark lost access to your models folder. Re-select it in Mark's Brain and tap Retry.",
                technicalDetail = se.message.orEmpty()
            )
        } catch (t: Throwable) {
            runCatching { if (tmpFile.exists()) tmpFile.delete() }
            Log.w(TAG, "Failed staging SAF model ${handle.fileName} into runtime cache: ${t.message}")
            ModelPathResolution.Failure(
                userMessage = "Mark couldn't prepare $humanName for on-device use. Tap Retry to try again.",
                technicalDetail = t.message.orEmpty()
            )
        }
    }

    /**
     * Resolves a POSIX-readable `.litertlm` path for LiteRT-LM's path-only `EngineConfig`.
     * Uses direct zero-copy paths whenever POSIX `open()` succeeds (e.g., app-owned
     * `Downloads/Mark/Models/` or readable legacy files). Only stages into disposable
     * `cacheDir/models_runtime_cache/` when Android FUSE blocks POSIX access on a SAF URI.
     */
    fun resolveReadablePathForNativeEngine(
        context: Context,
        handle: StoredModelHandle,
        keepActiveFileNames: Set<String> = emptySet(),
        onStatusUpdate: ((String) -> Unit)? = null
    ): File? = (resolveReadablePathDetailed(
        context = context,
        handle = handle,
        keepActiveFileNames = keepActiveFileNames,
        forceStageToCache = false,
        onStatusUpdate = onStatusUpdate
    ) as? ModelPathResolution.Success)?.file

    fun openReadOnlyFileDescriptor(context: Context, handle: StoredModelHandle): ParcelFileDescriptor? {
        return runCatching {
            when {
                handle.contentUri != null -> context.contentResolver.openFileDescriptor(handle.contentUri, "r")
                handle.directFile != null && handle.directFile.exists() ->
                    ParcelFileDescriptor.open(handle.directFile, ParcelFileDescriptor.MODE_READ_ONLY)
                else -> null
            }
        }.onFailure { err ->
            Log.w(TAG, "openReadOnlyFileDescriptor failed for ${handle.fileName}: ${err.message}")
        }.getOrNull()
    }

    // --- Slot resolvers for LlmEngine & MarkVoiceEngine ---

    fun resolveChatModelHandle(
        context: Context?,
        preferredName: String,
        excludeSubstring: String? = null
    ): StoredModelHandle? {
        val handles = discoverStoredModels(context)
        val exact = handles.firstOrNull {
            it.fileName.equals(preferredName, ignoreCase = true) &&
                LlmEngine.isChatModelCandidate(it.fileName, excludeSubstring, preferredName)
        }
        if (exact != null) return exact
        return handles.firstOrNull {
            LlmEngine.isChatModelCandidate(it.fileName, excludeSubstring, preferredName)
        }
    }

    fun resolveFastE2bHandle(context: Context?, primaryHandle: StoredModelHandle): StoredModelHandle? {
        val handles = discoverStoredModels(context)
        return handles.firstOrNull {
            !it.fileName.equals(primaryHandle.fileName, ignoreCase = true) &&
                it.fileName.endsWith(".litertlm", ignoreCase = true) &&
                it.fileName.contains("e2b", ignoreCase = true) &&
                !it.fileName.contains("embed", ignoreCase = true) &&
                !it.fileName.contains("kokoro", ignoreCase = true)
        }
    }

    fun resolveEmbeddingModelHandle(context: Context?, modelName: String): StoredModelHandle? {
        val handles = discoverStoredModels(context)
        handles.firstOrNull { it.fileName.equals(modelName, ignoreCase = true) }?.let { return it }
        return handles.firstOrNull {
            it.fileName.endsWith(".litertlm", ignoreCase = true) &&
                it.fileName.contains("embed", ignoreCase = true)
        }
    }

    fun resolveTtsModelHandle(context: Context?, preferredName: String): StoredModelHandle? {
        val handles = discoverStoredModels(context)
        handles.firstOrNull { it.fileName.equals(preferredName, ignoreCase = true) }?.let { return it }
        return handles.firstOrNull {
            val n = it.fileName.lowercase(Locale.US)
            n.endsWith(".litertlm") &&
                (n.contains("kokoro") || n.contains("phonon") || n.contains("pocket") || n.contains("tts"))
        }
    }

    // --- Internal SAF & MediaStore download sessions ---

    private class SafDownloadSession(
        private val context: Context,
        private val modelsDir: DocumentFile,
        private val fileName: String,
        override val backend: ModelStorageBackend,
        override val destinationLabel: String
    ) : ModelDownloadSession {
        private val partName = "$fileName.part"
        private var activePartDoc: DocumentFile? = findPartDoc()

        private fun findPartDoc(): DocumentFile? = runCatching {
            modelsDir.findFile(partName)
                ?: modelsDir.findFile("$partName.bin")
                ?: modelsDir.listFiles().firstOrNull {
                    it.isFile && (
                        it.name.equals(partName, ignoreCase = true) ||
                            it.name.equals("$partName.bin", ignoreCase = true)
                        )
                }
        }.getOrNull()

        private fun ensurePartDoc(): DocumentFile? {
            val current = activePartDoc
            if (current != null && current.exists() && current.isFile) return current
            val existing = findPartDoc()
            if (existing != null && existing.exists() && existing.isFile) {
                activePartDoc = existing
                return existing
            }
            val created = createSafDocumentExactName(modelsDir, partName, MIME_MODEL_PART)
            activePartDoc = created
            return created
        }

        override fun existingPartialBytes(): Long {
            val doc = activePartDoc ?: findPartDoc()?.also { activePartDoc = it } ?: return 0L
            return readUriSize(context, doc.uri)
        }

        override fun availableSpaceBytes(): Long = readExternalAvailableBytes(context)

        override fun openWriteStream(append: Boolean): OutputStream? {
            return if (append) {
                val doc = activePartDoc ?: findPartDoc()?.also { activePartDoc = it } ?: return null
                runCatching { context.contentResolver.openOutputStream(doc.uri, "wa") }.getOrNull()
            } else {
                // Recreate part file for non-append writes so stale trailing bytes never persist.
                discardPartial()
                val doc = ensurePartDoc() ?: return null
                val resolver = context.contentResolver
                runCatching { resolver.openOutputStream(doc.uri, "wt") }.getOrNull()
                    ?: runCatching { resolver.openOutputStream(doc.uri, "rwt") }.getOrNull()
                    ?: runCatching { resolver.openOutputStream(doc.uri, "w") }.getOrNull()
            }
        }

        override fun currentWrittenBytes(): Long {
            val doc = activePartDoc ?: findPartDoc()?.also { activePartDoc = it } ?: return 0L
            return readUriSize(context, doc.uri)
        }

        override fun openVerifyInputStream(): InputStream? {
            val doc = activePartDoc ?: findPartDoc()?.also { activePartDoc = it } ?: return null
            return runCatching { context.contentResolver.openInputStream(doc.uri) }.getOrNull()
        }

        override fun commitFinal(): StoredModelHandle? {
            val partDoc = activePartDoc ?: findPartDoc() ?: return null
            deleteSafFileByCandidates(context, modelsDir, listOf(fileName, "$fileName.bin"))

            val renamedOk = runCatching { partDoc.renameTo(fileName) }.getOrDefault(false)
            var finalDoc = if (renamedOk) {
                runCatching { modelsDir.findFile(fileName) }.getOrNull()
                    ?.takeIf { it.isFile }
                    ?: partDoc.takeIf { it.name.equals(fileName, ignoreCase = true) }
            } else {
                null
            }

            if (finalDoc == null) {
                // Fallback for DocumentsProviders that reject renameTo across extensions.
                val created = createSafDocumentExactName(modelsDir, fileName, MIME_LITERTLM) ?: return null
                val copied = runCatching {
                    val inp = context.contentResolver.openInputStream(partDoc.uri) ?: return@runCatching false
                    val out = context.contentResolver.openOutputStream(created.uri, "wt")
                        ?: context.contentResolver.openOutputStream(created.uri, "w")
                        ?: return@runCatching false
                    inp.use { i -> out.use { o -> i.copyTo(o, COPY_BUFFER_BYTES); o.flush() } }
                    true
                }.getOrDefault(false)
                if (!copied) {
                    runCatching { DocumentsContract.deleteDocument(context.contentResolver, created.uri) }
                    return null
                }
                runCatching { DocumentsContract.deleteDocument(context.contentResolver, partDoc.uri) }
                finalDoc = created
            }

            activePartDoc = null
            val meta = queryAccessibleUriMeta(context, finalDoc.uri)
            val resolvedSize = meta?.sizeBytes?.takeIf { it > 0L } ?: finalDoc.length().coerceAtLeast(0L)
            val resolvedMtime = meta?.lastModifiedMs?.takeIf { it > 0L } ?: finalDoc.lastModified().coerceAtLeast(0L)
            val direct = tryResolveDirectReadableFile(context, finalDoc.uri)
            return StoredModelHandle(
                fileName = fileName,
                sizeBytes = resolvedSize,
                lastModifiedMs = resolvedMtime,
                backend = backend,
                contentUri = finalDoc.uri,
                directFile = direct,
                displayLocation = destinationLabel
            )
        }

        override fun discardPartial() {
            activePartDoc?.let { doc ->
                val deleted = runCatching { DocumentsContract.deleteDocument(context.contentResolver, doc.uri) }
                    .getOrDefault(false)
                if (!deleted) runCatching { doc.delete() }
            }
            deleteSafFileByCandidates(context, modelsDir, listOf(partName, "$partName.bin"))
            activePartDoc = null
        }
    }

    private class MediaStoreDownloadSession(
        private val context: Context,
        private val relativePath: String,
        private val fileName: String,
        override val destinationLabel: String
    ) : ModelDownloadSession {
        override val backend: ModelStorageBackend = ModelStorageBackend.PUBLIC_DOWNLOADS_MEDIASTORE
        private var pendingUri: Uri? = findPendingMediaStoreEntry(context, relativePath, fileName)

        private fun ensurePendingUri(): Uri? {
            pendingUri?.let { return it }
            findPendingMediaStoreEntry(context, relativePath, fileName)?.let {
                pendingUri = it
                return it
            }
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            val normalizedRelPath = if (relativePath.endsWith('/')) relativePath else "$relativePath/"
            val candidates = listOf(MIME_LITERTLM, MIME_OCTET_STREAM)
            for (mime in candidates) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, fileName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mime)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, normalizedRelPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val inserted = runCatching { context.contentResolver.insert(collection, values) }.getOrNull()
                if (inserted != null) {
                    pendingUri = inserted
                    return inserted
                }
            }
            return null
        }

        override fun existingPartialBytes(): Long {
            val uri = pendingUri ?: findPendingMediaStoreEntry(context, relativePath, fileName)
                ?.also { pendingUri = it }
                ?: return 0L
            return readUriSize(context, uri)
        }

        override fun availableSpaceBytes(): Long = readExternalAvailableBytes(context)

        override fun openWriteStream(append: Boolean): OutputStream? {
            return if (append) {
                val uri = pendingUri ?: findPendingMediaStoreEntry(context, relativePath, fileName)
                    ?.also { pendingUri = it }
                    ?: return null
                runCatching { context.contentResolver.openOutputStream(uri, "wa") }.getOrNull()
            } else {
                discardPartial()
                val uri = ensurePendingUri() ?: return null
                val resolver = context.contentResolver
                runCatching { resolver.openOutputStream(uri, "wt") }.getOrNull()
                    ?: runCatching { resolver.openOutputStream(uri, "rwt") }.getOrNull()
                    ?: runCatching { resolver.openOutputStream(uri, "w") }.getOrNull()
            }
        }

        override fun currentWrittenBytes(): Long {
            val uri = pendingUri ?: findPendingMediaStoreEntry(context, relativePath, fileName)
                ?.also { pendingUri = it }
                ?: return 0L
            return readUriSize(context, uri)
        }

        override fun openVerifyInputStream(): InputStream? {
            val uri = pendingUri ?: findPendingMediaStoreEntry(context, relativePath, fileName)
                ?.also { pendingUri = it }
                ?: return null
            return runCatching { context.contentResolver.openInputStream(uri) }.getOrNull()
        }

        override fun commitFinal(): StoredModelHandle? {
            val uri = pendingUri ?: findPendingMediaStoreEntry(context, relativePath, fileName) ?: return null

            // Remove any prior non-pending duplicate with the same name in Download/Mark/Models/
            deleteExistingNonPendingMediaStoreEntries(context, relativePath, fileName, excludeUri = uri)

            val commitValues = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            val updatedRows = runCatching {
                context.contentResolver.update(uri, commitValues, null, null)
            }.getOrDefault(0)
            if (updatedRows <= 0) {
                Log.w(TAG, "MediaStore commit update returned $updatedRows rows for $uri")
                return null
            }

            pendingUri = null
            val finalMeta = queryMediaStoreHandleMeta(context, uri)
            val directFile = finalMeta?.dataPath
                ?.takeIf { it.isNotBlank() }
                ?.let { File(it) }
                ?.takeIf { it.name.endsWith(".litertlm", ignoreCase = true) && canOpenPosixRead(it) }

            return StoredModelHandle(
                fileName = fileName,
                sizeBytes = finalMeta?.sizeBytes ?: readUriSize(context, uri),
                lastModifiedMs = finalMeta?.lastModifiedMs ?: 0L,
                backend = ModelStorageBackend.PUBLIC_DOWNLOADS_MEDIASTORE,
                contentUri = uri,
                directFile = directFile,
                displayLocation = destinationLabel
            )
        }

        override fun discardPartial() {
            pendingUri?.let { uri ->
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
            findPendingMediaStoreEntry(context, relativePath, fileName)?.let { uri ->
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
            pendingUri = null
        }
    }

    // --- Internal helper queries ---

    private data class AccessibleUriMeta(
        val displayName: String?,
        val sizeBytes: Long,
        val lastModifiedMs: Long
    )

    private data class MediaStoreMeta(
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val dataPath: String?
    )

    private fun scanSafModelsDir(
        ctx: Context,
        dir: DocumentFile,
        backend: ModelStorageBackend,
        locationLabel: String,
        out: MutableList<StoredModelHandle>
    ) {
        val children = runCatching { dir.listFiles() }.getOrNull() ?: return
        for (child in children) {
            if (!child.isFile) continue
            val rawName = child.name ?: continue
            if (rawName.endsWith(".part", ignoreCase = true) ||
                rawName.endsWith(".part.bin", ignoreCase = true) ||
                rawName.endsWith(".tmp", ignoreCase = true)
            ) {
                continue
            }
            val normalizedName = normalizeModelDisplayName(rawName) ?: continue
            if (!child.canRead()) continue
            val docSize = child.length().coerceAtLeast(0L)
            val meta = if (docSize <= 0L) queryAccessibleUriMeta(ctx, child.uri) else null
            val size = if (docSize > 0L) docSize else (meta?.sizeBytes ?: 0L)
            if (size <= 0L) continue
            val mtime = child.lastModified().takeIf { it > 0L } ?: (meta?.lastModifiedMs ?: 0L)
            val direct = tryResolveDirectReadableFile(ctx, child.uri)
            out.add(
                StoredModelHandle(
                    fileName = normalizedName,
                    sizeBytes = size,
                    lastModifiedMs = mtime.coerceAtLeast(0L),
                    backend = backend,
                    contentUri = child.uri,
                    directFile = direct,
                    displayLocation = locationLabel
                )
            )
        }
    }

    private fun scanMediaStoreDownloadsModels(ctx: Context, out: MutableList<StoredModelHandle>) {
        val relBase = "${Environment.DIRECTORY_DOWNLOADS}/${MarkConfig.PUBLIC_DOWNLOADS_MODELS_SUBPATH}"
        val relWithSlash = "$relBase/"
        val projection = arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATA
        )
        val selection = "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?) " +
            "AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        val selectionArgs = arrayOf(relWithSlash, relBase)
        runCatching {
            ctx.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                selectionArgs,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idIdx)
                    val rawName = cursor.getString(nameIdx) ?: continue
                    val normalizedName = normalizeModelDisplayName(rawName) ?: continue
                    val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                    if (size <= 0L) continue
                    val mtimeMs = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) * 1000L else 0L
                    val dataPath = if (dataIdx >= 0 && !cursor.isNull(dataIdx)) cursor.getString(dataIdx) else null
                    val contentUri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                    val directFile = dataPath
                        ?.takeIf { it.isNotBlank() }
                        ?.let { File(it) }
                        ?.takeIf { it.name.endsWith(".litertlm", ignoreCase = true) && canOpenPosixRead(it) }
                    out.add(
                        StoredModelHandle(
                            fileName = normalizedName,
                            sizeBytes = size,
                            lastModifiedMs = mtimeMs,
                            backend = ModelStorageBackend.PUBLIC_DOWNLOADS_MEDIASTORE,
                            contentUri = contentUri,
                            directFile = directFile,
                            displayLocation = "Downloads/${MarkConfig.PUBLIC_DOWNLOADS_MODELS_SUBPATH}"
                        )
                    )
                }
            }
        }.onFailure { err ->
            Log.w(TAG, "MediaStore model scan failed: ${err.message}")
        }
    }

    private fun findPendingMediaStoreEntry(ctx: Context, relativePath: String, fileName: String): Uri? {
        val relBase = relativePath.trimEnd('/')
        val relWithSlash = "$relBase/"
        val queryArgs = Bundle().apply {
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, MediaStore.MATCH_INCLUDE)
            putString(
                ContentResolver.QUERY_ARG_SQL_SELECTION,
                "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?) " +
                    "AND (${MediaStore.MediaColumns.DISPLAY_NAME} = ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} = ?) " +
                    "AND ${MediaStore.MediaColumns.IS_PENDING} = 1"
            )
            putStringArray(
                ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                arrayOf(relWithSlash, relBase, fileName, "$fileName.bin")
            )
        }
        return runCatching {
            ctx.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID),
                queryArgs,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val id = cursor.getLong(cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID))
                    ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id)
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    private fun deleteExistingNonPendingMediaStoreEntries(
        ctx: Context,
        relativePath: String,
        fileName: String,
        excludeUri: Uri
    ) {
        val relBase = relativePath.trimEnd('/')
        val relWithSlash = "$relBase/"
        val selection = "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} = ?) " +
            "AND (${MediaStore.MediaColumns.DISPLAY_NAME} = ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} = ?) " +
            "AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        val args = arrayOf(relWithSlash, relBase, fileName, "$fileName.bin")
        runCatching {
            ctx.contentResolver.query(
                MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                arrayOf(MediaStore.MediaColumns._ID),
                selection,
                args,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                while (cursor.moveToNext()) {
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Downloads.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idIdx)
                    )
                    if (uri != excludeUri) {
                        runCatching { ctx.contentResolver.delete(uri, null, null) }
                    }
                }
            }
        }
    }

    private fun queryMediaStoreHandleMeta(ctx: Context, uri: Uri): MediaStoreMeta? {
        val projection = arrayOf(
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.DATA
        )
        return runCatching {
            ctx.contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val sizeIdx = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val modIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val dataIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                MediaStoreMeta(
                    sizeBytes = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx).coerceAtLeast(0L) else 0L,
                    lastModifiedMs = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx) * 1000L else 0L,
                    dataPath = if (dataIdx >= 0 && !cursor.isNull(dataIdx)) cursor.getString(dataIdx) else null
                )
            }
        }.getOrNull()
    }

    private fun queryAccessibleUriMeta(ctx: Context, uri: Uri): AccessibleUriMeta? {
        return runCatching {
            ctx.contentResolver.query(
                uri,
                arrayOf(
                    OpenableColumns.DISPLAY_NAME,
                    OpenableColumns.SIZE,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED
                ),
                null,
                null,
                null
            )?.use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                val modIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null
                val size = if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) cursor.getLong(sizeIdx).coerceAtLeast(0L) else 0L
                val mtime = if (modIdx >= 0 && !cursor.isNull(modIdx)) cursor.getLong(modIdx).coerceAtLeast(0L) else 0L
                AccessibleUriMeta(name, size, mtime)
            }
        }.getOrNull()
    }

    private fun readUriSize(ctx: Context, uri: Uri): Long {
        val pfdSize = runCatching {
            ctx.contentResolver.openFileDescriptor(uri, "r")?.use { it.statSize }
        }.getOrNull()
        if (pfdSize != null && pfdSize >= 0L) return pfdSize
        return queryAccessibleUriMeta(ctx, uri)?.sizeBytes ?: 0L
    }

    private fun createSafDocumentExactName(
        dir: DocumentFile,
        desiredName: String,
        mimeType: String
    ): DocumentFile? {
        val created = runCatching { dir.createFile(mimeType, desiredName) }.getOrNull()
            ?: runCatching { dir.createFile(MIME_OCTET_STREAM, desiredName) }.getOrNull()
            ?: return null
        if (created.name == desiredName) return created
        val renamed = runCatching { created.renameTo(desiredName) }.getOrDefault(false)
        if (renamed) {
            return runCatching { dir.findFile(desiredName) }.getOrNull()?.takeIf { it.isFile } ?: created
        }
        return created
    }

    private fun findSafPartBytes(dir: DocumentFile, partName: String): Long {
        val doc = runCatching {
            dir.findFile(partName) ?: dir.findFile("$partName.bin")
        }.getOrNull() ?: return 0L
        return if (doc.isFile) doc.length().coerceAtLeast(0L) else 0L
    }

    private fun deleteSafFileByCandidates(ctx: Context, dir: DocumentFile, names: List<String>) {
        names.forEach { name ->
            val doc = runCatching { dir.findFile(name) }.getOrNull() ?: return@forEach
            val deleted = runCatching { DocumentsContract.deleteDocument(ctx.contentResolver, doc.uri) }
                .getOrDefault(false)
            if (!deleted) runCatching { doc.delete() }
        }
    }

    private fun clearRuntimeCacheForFile(fileName: String) {
        val cacheDir = MarkConfig.MODELS_RUNTIME_CACHE_DIR
        if (!cacheDir.exists()) return
        runCatching { File(cacheDir, fileName).takeIf { it.exists() }?.delete() }
        runCatching { File(cacheDir, "$fileName.source").takeIf { it.exists() }?.delete() }
        runCatching { File(cacheDir, "$fileName.stage.tmp").takeIf { it.exists() }?.delete() }
    }

    private fun evictInactiveCacheFiles(cacheDir: File, keepLowerNames: Set<String>) {
        runCatching { cacheDir.listFiles() }.getOrNull()?.forEach { f ->
            if (!f.isFile) return@forEach
            val baseName = when {
                f.name.endsWith(".source") -> f.name.removeSuffix(".source")
                f.name.endsWith(".stage.tmp") -> f.name.removeSuffix(".stage.tmp")
                else -> f.name
            }.lowercase(Locale.US)
            if (baseName !in keepLowerNames) {
                runCatching { f.delete() }
            }
        }
    }

    private fun describePickedUriLocation(uri: Uri): String {
        if (uri.authority == EXTERNAL_STORAGE_AUTHORITY) {
            val rel = runCatching {
                parsePrimaryExternalRelativePath(DocumentsContract.getDocumentId(uri))
            }.getOrNull()
            if (!rel.isNullOrBlank()) {
                val parent = rel.substringBeforeLast('/', "")
                return if (parent.isNotBlank()) parent else "Internal Storage"
            }
        }
        return "Picked from storage"
    }
}
