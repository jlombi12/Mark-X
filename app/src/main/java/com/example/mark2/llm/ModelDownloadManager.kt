package com.example.mark2.llm

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.util.Log
import androidx.work.Constraints
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.VaultFileStore
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.domain.NetworkProofMonitor
import com.example.mark2.domain.WebSearchClient
import com.example.mark2.worker.ModelDownloadWorker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Centralized single-bundle download configuration aligned to [MarkConfig] filenames.
 *
 * NOTE: These Hugging Face repository IDs and resolve URLs reuse the existing repository
 * constants already present in this workspace. Please confirm live public availability and
 * licensing/access rules for each target repository before shipping to production.
 */
object ModelDownloadConfig {
    const val CHAT_REPO_ID = "litert-community/gemma-4-E4B-it-litert-lm"
    const val CHAT_FILE_NAME = MarkConfig.DEFAULT_CHAT_MODEL
    const val CHAT_FALLBACK_SIZE_BYTES = 3_930_000_000L

    val EMBED_PHONE_REPO_ID = EmbeddingTier.TEXT_270M.hfRepo
    const val EMBED_PHONE_FILE_NAME = MarkConfig.PHONE_EMBED_MODEL
    val EMBED_TABLET_REPO_ID = EmbeddingTier.MULTIMODAL_740M.hfRepo
    const val EMBED_TABLET_FILE_NAME = MarkConfig.TABLET_EMBED_MODEL

    // Single universal CPU/GPU embedding model used across all Android devices
    val UNIVERSAL_EMBED_REPO_ID = EmbeddingTier.TEXT_270M.hfRepo
    const val UNIVERSAL_EMBED_FILE_NAME = MarkConfig.UNIVERSAL_EMBED_MODEL
    const val UNIVERSAL_EMBED_FALLBACK_SIZE_BYTES = 173_000_000L

    // On-device natural voice model included in the unified starter pack
    const val VOICE_TTS_REPO_ID = "litert-community/Kokoro-82M"
    const val VOICE_TTS_FILE_NAME = MarkConfig.DEFAULT_TTS_MODEL
    const val VOICE_TTS_FALLBACK_SIZE_BYTES = 309_000_000L

    const val MIN_REQUIRED_STORAGE_BYTES = 4_000_000_000L
    const val FREE_SPACE_SAFETY_MARGIN_BYTES = 256L * 1024L * 1024L
    const val METERED_NETWORK_WARNING = "~3.3 GB download — Wi-Fi recommended"

    fun directChatDownloadUrl(): String =
        ModelDownloadManager.buildResolveUrl(CHAT_REPO_ID, CHAT_FILE_NAME)

    fun directUniversalEmbedDownloadUrl(): String =
        ModelDownloadManager.buildResolveUrl(UNIVERSAL_EMBED_REPO_ID, UNIVERSAL_EMBED_FILE_NAME)

    fun directEmbedDownloadUrl(tier: EmbeddingTier): String =
        ModelDownloadManager.buildResolveUrl(tier.hfRepo, tier.universalFallbackFile)

    fun directVoiceTtsDownloadUrl(): String =
        ModelDownloadManager.buildResolveUrl(VOICE_TTS_REPO_ID, VOICE_TTS_FILE_NAME)
}

enum class ModelSlot(
    val id: String,
    val title: String,
    val subtitle: String,
    val hfRepo: String,
    val defaultFileName: String,
    val fallbackSizeBytes: Long,
    val isRecommended: Boolean
) {
    DEEP_CHAT(
        id = "deep_chat",
        title = "Deep Lane • Gemma 4 E4B",
        subtitle = "Primary chat, tools & audio-in",
        hfRepo = ModelDownloadConfig.CHAT_REPO_ID,
        defaultFileName = ModelDownloadConfig.CHAT_FILE_NAME,
        fallbackSizeBytes = ModelDownloadConfig.CHAT_FALLBACK_SIZE_BYTES,
        isRecommended = true
    ),
    EMBEDDING(
        id = "embedding",
        title = "Embeddings • EmbeddingGemma 2",
        subtitle = "Semantic search, relevance & Librarian",
        hfRepo = "litert-community/embeddinggemma-2-text-270m-litert-lm",
        defaultFileName = MarkConfig.PHONE_EMBED_MODEL,
        fallbackSizeBytes = 173_000_000L,
        isRecommended = true
    ),
    FAST_CHAT(
        id = "fast_chat",
        title = "Fast Lane • Gemma 4 E2B",
        subtitle = "Optional dual-lane & thermal backoff",
        hfRepo = "litert-community/gemma-4-E2B-it-litert-lm",
        defaultFileName = MarkConfig.FAST_CHAT_MODEL,
        fallbackSizeBytes = 2_770_000_000L,
        isRecommended = false
    ),
    VOICE_TTS(
        id = "voice_tts",
        title = "Mark's Voice",
        subtitle = "On-device natural voice for Mark",
        hfRepo = ModelDownloadConfig.VOICE_TTS_REPO_ID,
        defaultFileName = ModelDownloadConfig.VOICE_TTS_FILE_NAME,
        fallbackSizeBytes = ModelDownloadConfig.VOICE_TTS_FALLBACK_SIZE_BYTES,
        isRecommended = true
    );

    companion object {
        fun fromId(id: String?): ModelSlot? = entries.firstOrNull { it.id == id }
    }
}

data class ModelCatalogItem(
    val slot: ModelSlot,
    val repoId: String,
    val fileName: String,
    val downloadUrl: String,
    val expectedSizeBytes: Long,
    val expectedSha256: String?,
    val installedFile: File?,
    val installedSizeBytes: Long,
    val hasPartialDownload: Boolean,
    val partialBytes: Long,
    val badge: String = "",
    val reason: String = "",
    val usesNpu: Boolean = false,
    val availableFiles: List<HfRepoFile> = emptyList(),
    val installedHandle: StoredModelHandle? = null
) {
    val isInstalled: Boolean
        get() = installedHandle != null || installedFile != null

    val installedLocationLabel: String
        get() = installedHandle?.displayLocation ?: installedFile?.parentFile?.name.orEmpty()
}

sealed class ModelDownloadStatus {
    data object Idle : ModelDownloadStatus()
    data object Queued : ModelDownloadStatus()
    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val speedBytesPerSec: Long
    ) : ModelDownloadStatus()

    data class Verifying(val fileName: String) : ModelDownloadStatus()
    data class Completed(val fileName: String, val sizeBytes: Long) : ModelDownloadStatus()
    data class Failed(val message: String, val canResume: Boolean) : ModelDownloadStatus()
}

enum class LocalModelSlotKind { CHAT, EMBEDDING, FAST_CHAT, VOICE_TTS }

data class ImportedLocalModel(
    val fileName: String,
    val kind: LocalModelSlotKind,
    val sizeBytes: Long,
    val displayLocation: String,
    val handle: StoredModelHandle,
    val file: File? = handle.directFile
)

sealed class LocalModelImportState {
    data object Idle : LocalModelImportState()
    data class Importing(
        val fileName: String,
        val copiedBytes: Long,
        val totalBytes: Long
    ) : LocalModelImportState()
    data class Completed(
        val fileName: String,
        val kind: LocalModelSlotKind,
        val sizeBytes: Long
    ) : LocalModelImportState()
    data class Failed(val message: String) : LocalModelImportState()
}

/**
 * Coordinates Hugging Face `litert-community` catalog discovery, device-chip EmbeddingGemma 2
 * selection, and resumable WorkManager downloads directly into device-accessible model folders.
 */
object ModelDownloadManager {
    private const val TAG = "ModelDownloadManager"
    private const val TREE_TIMEOUT_MS = 8_000L
    private const val MAX_TREE_JSON_CHARS = 128_000

    private val NON_UNIVERSAL_FILE_MARKERS = listOf(
        "qualcomm", "mediatek", "tensor", "sm8", "mt6", "npu", "intel"
    )

    @Volatile
    private var appContext: Context? = null

    fun bindContext(context: Context) {
        appContext = context.applicationContext
    }

    private val _detectedChip = MutableStateFlow<DetectedDeviceChip?>(null)
    val detectedChip: StateFlow<DetectedDeviceChip?> = _detectedChip.asStateFlow()

    private val _selectedEmbedTier = MutableStateFlow(EmbeddingTier.TEXT_270M)
    val selectedEmbedTier: StateFlow<EmbeddingTier> = _selectedEmbedTier.asStateFlow()

    private val _catalog = MutableStateFlow<List<ModelCatalogItem>>(emptyList())
    val catalog: StateFlow<List<ModelCatalogItem>> = _catalog.asStateFlow()

    private val _downloads = MutableStateFlow<Map<String, ModelDownloadStatus>>(emptyMap())
    val downloads: StateFlow<Map<String, ModelDownloadStatus>> = _downloads.asStateFlow()

    private val _isRefreshingCatalog = MutableStateFlow(false)
    val isRefreshingCatalog: StateFlow<Boolean> = _isRefreshingCatalog.asStateFlow()

    private val _catalogRefreshError = MutableStateFlow<String?>(null)
    val catalogRefreshError: StateFlow<String?> = _catalogRefreshError.asStateFlow()

    private val _localImportState = MutableStateFlow<LocalModelImportState>(LocalModelImportState.Idle)
    val localImportState: StateFlow<LocalModelImportState> = _localImportState.asStateFlow()

    fun clearLocalImportState() {
        _localImportState.value = LocalModelImportState.Idle
    }

    /**
     * Separate gate for explicit, user-approved one-time model downloads.
     * Deliberately decoupled from [WebSearchClient.offlineGateProvider] so keeping
     * "Allow web lookup for current facts" OFF by default never blocks downloading Mark's brain.
     */
    @Volatile
    var offlineHardGateProvider: () -> Boolean = { false }

    fun isOfflineHardGateBlockingDownloads(): Boolean =
        runCatching { offlineHardGateProvider() }.getOrDefault(false)

    /**
     * One-time local model downloads are explicitly user-approved and MUST NOT be blocked
     * when "Allow web lookup for current facts" ([webLookupEnabled]) is OFF.
     */
    fun isModelDownloadAllowed(
        @Suppress("UNUSED_PARAMETER") webLookupEnabled: Boolean,
        offlineHardGate: Boolean = false
    ): Boolean = !offlineHardGate

    private val repoFilesCache = ConcurrentHashMap<String, List<HfRepoFile>>()
    private var tierInitializedFromChip = false
    private var customEmbedFileName: String? = null

    fun workNameForSlot(slot: ModelSlot): String = "MarkX_ModelDownload_${slot.id}"

    fun buildResolveUrl(repoId: String, fileName: String): String =
        "https://huggingface.co/$repoId/resolve/main/$fileName"

    private val treeJson = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    /**
     * Parses `/api/models/<repo>/tree/main` JSON into top-level Android `.litertlm` entries,
     * preserving 64-bit file sizes (> 2 GiB) and LFS SHA-256 hashes while filtering out `-web` builds.
     */
    fun parseHfTreeJson(jsonText: String): List<HfRepoFile> {
        val trimmed = jsonText.trim()
        if (trimmed.isEmpty()) return emptyList()
        return runCatching {
            val arr = treeJson.parseToJsonElement(trimmed).jsonArray
            val results = mutableListOf<HfRepoFile>()
            for (elem in arr) {
                val obj = elem.jsonObject
                val type = obj["type"]?.jsonPrimitive?.contentOrNull.orEmpty()
                if (type.equals("directory", ignoreCase = true)) continue
                val path = obj["path"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
                if (path.isEmpty() || path.contains("/") || path.contains("\\")) continue
                if (!path.endsWith(".litertlm", ignoreCase = true)) continue
                if (path.contains("-web", ignoreCase = true)) continue

                val lfs = runCatching { obj["lfs"]?.jsonObject }.getOrNull()
                val lfsSize = lfs?.get("size")?.jsonPrimitive?.longOrNull?.takeIf { it > 0L }
                val rawSize = obj["size"]?.jsonPrimitive?.longOrNull?.coerceAtLeast(0L) ?: 0L
                val sizeBytes = lfsSize ?: rawSize

                val oid = lfs?.get("oid")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { candidate ->
                    candidate.length == 64 && candidate.all { ch ->
                        ch in '0'..'9' || ch in 'a'..'f' || ch in 'A'..'F'
                    }
                }
                results.add(HfRepoFile(path = path, sizeBytes = sizeBytes, sha256 = oid))
            }
            results
        }.getOrDefault(emptyList())
    }

    /**
     * Strictly jails model filenames inside [modelsDir] (`Second Brain/Models/`).
     */
    fun resolveSafeModelDestination(modelsDir: File, fileName: String): File? {
        val clean = fileName.trim()
        if (clean.isEmpty()) return null
        if (clean.contains("/") || clean.contains("\\")) return null
        if (clean.contains("..") || clean.indexOf('\u0000') >= 0) return null
        if (!clean.endsWith(".litertlm", ignoreCase = true)) return null
        return VaultFileStore.resolveWithinRoot(modelsDir, clean)
    }

    fun resolveSafePartDestination(modelsDir: File, fileName: String): File? {
        val target = resolveSafeModelDestination(modelsDir, fileName) ?: return null
        return VaultFileStore.resolveWithinRoot(modelsDir, "${target.name}.part")
    }

    /**
     * Resolves an installed `.litertlm` model using [MarkConfig.canonicalModelSearchDirs] so
     * download checks, LLM loading, and Kokoro TTS share the exact same SSOT priority order.
     */
    fun resolveInstalledModelFile(
        fileName: String,
        searchDirs: List<File> = MarkConfig.canonicalModelSearchDirs()
    ): File? {
        val clean = sanitizeImportedModelFileName(fileName) ?: return null
        val handles = ModelStorageManager.discoverLocalFileHandles(searchDirs)
        return handles.firstOrNull { it.fileName.equals(clean, ignoreCase = true) }?.directFile
            ?: MarkConfig.resolveModelFileAcrossDirs(clean)
    }

    /**
     * Sanitizes a user-picked document display name into a safe single-segment `.litertlm` filename.
     * Rejects blank names, traversal sequences, control characters, and non-`.litertlm` extensions.
     */
    fun sanitizeImportedModelFileName(rawName: String?): String? {
        val raw = rawName?.trim() ?: return null
        if (raw.isEmpty() || raw.indexOf('\u0000') >= 0) return null
        if (raw.contains("..")) return null
        val tail = raw.substringAfterLast('/').substringAfterLast('\\').trim()
        if (tail.isEmpty() || tail.contains("..")) return null
        if (!tail.endsWith(".litertlm", ignoreCase = true)) return null
        val sanitized = tail
            .map { ch ->
                when {
                    ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == '.' || ch == '_' || ch == '-' -> ch
                    ch.code < 0x20 || ch.code == 0x7F -> return null
                    else -> '_'
                }
            }
            .joinToString("")
            .trim()
        if (sanitized.isEmpty() || sanitized.startsWith('.') || sanitized.contains("..")) return null
        if (!sanitized.endsWith(".litertlm", ignoreCase = true)) return null
        if (sanitized.length <= ".litertlm".length) return null
        return sanitized
    }

    fun classifyImportedModelFileName(fileName: String): LocalModelSlotKind? {
        val clean = sanitizeImportedModelFileName(fileName) ?: return null
        val lower = clean.lowercase(Locale.US)
        return when {
            lower.contains("embed") -> LocalModelSlotKind.EMBEDDING
            lower.contains("kokoro") || lower.contains("phonon") || lower.contains("pocket") || lower.contains("tts") -> LocalModelSlotKind.VOICE_TTS
            lower.contains("e2b") -> LocalModelSlotKind.FAST_CHAT
            else -> LocalModelSlotKind.CHAT
        }
    }

    fun listInstalledLocalChatModels(context: Context? = appContext): List<StoredModelHandle> {
        val ctx = context?.applicationContext ?: appContext ?: VaultStorageManager.getAppContext()
        return ModelStorageManager.discoverStoredModels(ctx)
            .filter { handle ->
                val kind = classifyImportedModelFileName(handle.fileName)
                kind == LocalModelSlotKind.CHAT || kind == LocalModelSlotKind.FAST_CHAT
            }
            .sortedBy { it.fileName.lowercase(Locale.US) }
    }

    /**
     * Registers a user-selected `.litertlm` model file via Android Scoped Storage (SAF `content://`
     * persistable read permission). Only copies into the active device-accessible destination
     * (`<User Folder>/Models/` or `Downloads/Mark/Models/`) when a provider rejects persistable grants.
     */
    suspend fun importLocalModelFromUri(context: Context, uri: Uri): Result<ImportedLocalModel> =
        withContext(Dispatchers.IO) {
            val appCtx = context.applicationContext
            bindContext(appCtx)
            VaultStorageManager.init(appCtx)
            VaultStorageManager.isLoaded.first { it }
            _localImportState.value = LocalModelImportState.Importing(
                fileName = "Selected model",
                copiedBytes = 0L,
                totalBytes = 0L
            )
            val result = ModelStorageManager.registerPickedModelUri(
                context = appCtx,
                uri = uri,
                onProgress = { copiedBytes, totalBytes ->
                    _localImportState.value = LocalModelImportState.Importing(
                        fileName = "Selected model",
                        copiedBytes = copiedBytes,
                        totalBytes = totalBytes
                    )
                }
            )
            result.fold(
                onSuccess = { handle ->
                    val kind = classifyImportedModelFileName(handle.fileName) ?: LocalModelSlotKind.CHAT
                    refreshLocalScanOnly(appCtx)
                    _localImportState.value = LocalModelImportState.Completed(
                        fileName = handle.fileName,
                        kind = kind,
                        sizeBytes = handle.sizeBytes
                    )
                    Result.success(
                        ImportedLocalModel(
                            fileName = handle.fileName,
                            kind = kind,
                            sizeBytes = handle.sizeBytes,
                            displayLocation = handle.displayLocation,
                            handle = handle
                        )
                    )
                },
                onFailure = { err ->
                    val msg = err.message?.takeIf { it.isNotBlank() } ?: "Could not load selected model file."
                    Log.w(TAG, "Local model selection failed: $msg", err)
                    _localImportState.value = LocalModelImportState.Failed(msg)
                    Result.failure(err)
                }
            )
        }

    fun selectPreferredFileForSlot(slot: ModelSlot, files: List<HfRepoFile>): HfRepoFile? {
        val valid = files.filter { file ->
            val p = file.path
            p.endsWith(".litertlm", ignoreCase = true) &&
                !p.contains("-web", ignoreCase = true) &&
                !p.contains("/") &&
                !p.contains("\\")
        }
        if (valid.isEmpty()) return null
        val exact = valid.firstOrNull { it.path.equals(slot.defaultFileName, ignoreCase = true) }
        if (exact != null) return exact
        return valid.firstOrNull { file ->
            val lower = file.path.lowercase(Locale.US)
            NON_UNIVERSAL_FILE_MARKERS.none { marker -> lower.contains(marker) }
        } ?: valid.firstOrNull()
    }

    fun formatBytes(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        return when {
            safe < 1024L -> "$safe B"
            safe < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", safe / 1024.0)
            safe < 1024L * 1024L * 1024L -> {
                val mb = safe / (1024.0 * 1024.0)
                if (mb >= 10.0) String.format(Locale.US, "%.0f MB", mb)
                else String.format(Locale.US, "%.1f MB", mb)
            }
            else -> String.format(Locale.US, "%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
        }
    }

    /**
     * Compact human-readable size (e.g., `4.1 GB`, `1.2 GB`, or `173 MB`).
     */
    fun formatGigabytesCompact(bytes: Long): String {
        val safe = bytes.coerceAtLeast(0L)
        val oneGb = 1024.0 * 1024.0 * 1024.0
        return if (safe >= 100L * 1024L * 1024L) {
            String.format(Locale.US, "%.1f GB", safe / oneGb)
        } else {
            val mb = safe / (1024.0 * 1024.0)
            String.format(Locale.US, "%.0f MB", mb)
        }
    }

    /**
     * Human-readable bundle download progress (e.g., `1.2 / 4.1 GB` or `120 / 450 MB`).
     */
    fun formatBundleProgress(downloadedBytes: Long, totalBytes: Long): String {
        val done = downloadedBytes.coerceAtLeast(0L)
        val total = totalBytes.coerceAtLeast(0L)
        val oneGb = 1024.0 * 1024.0 * 1024.0
        return if (total >= 1_000_000_000L) {
            String.format(
                Locale.US,
                "%.1f / %.1f GB",
                (done / oneGb).coerceAtMost(total / oneGb),
                total / oneGb
            )
        } else {
            val oneMb = 1024.0 * 1024.0
            val doneMb = (done / oneMb).coerceAtMost(if (total > 0L) total / oneMb else done / oneMb)
            val totalMb = (total / oneMb).coerceAtLeast(1.0)
            String.format(Locale.US, "%.0f / %.0f MB", doneMb, totalMb)
        }
    }

    /**
     * Maps raw `.litertlm` filenames and slugs (e.g., `gemma-4-E4B-it.litertlm`) to calm,
     * human-readable display names for consumer UI surfaces.
     * Keep raw filenames strictly inside Developer & Diagnostics.
     */
    fun formatHumanModelName(rawFileName: String?): String {
        val raw = rawFileName?.trim().orEmpty()
        if (raw.isEmpty()) return "On-Device Model"
        val base = raw
            .substringAfterLast('/')
            .substringAfterLast('\\')
            .removeSuffix(".part")
            .removeSuffix(".PART")
            .let { if (it.endsWith(".bin", ignoreCase = true)) it.dropLast(4) else it }
            .let { if (it.endsWith(".litertlm", ignoreCase = true)) it.dropLast(9) else it }
            .trim()
        if (base.isEmpty()) return "On-Device Model"
        val lower = base.lowercase(Locale.US)
        return when {
            lower.contains("gemma") && lower.contains("e4b") -> "Gemma 4 E4B"
            lower.contains("gemma") && lower.contains("e2b") -> "Gemma 4 E2B"
            lower.contains("embeddinggemma") || lower.contains("embed") -> "Memory Indexer"
            lower.contains("kokoro") || lower.contains("phonon") || lower.contains("pocket") || lower.contains("tts") -> "Mark's Voice"
            else -> {
                val stripped = base.replace(
                    Regex("""(?i)[-_](it|instruct|int4|int8|fp16|fp32|gpu|cpu|q4|q8|web)$"""),
                    ""
                )
                val sizeToken = Regex("""^[eE]?\d+[bBmM]$""")
                stripped
                    .split(Regex("""[-_\s]+"""))
                    .filter { it.isNotBlank() }
                    .joinToString(" ") { token ->
                        when {
                            sizeToken.matches(token) -> token.uppercase(Locale.US)
                            token.all { it.isDigit() || it == '.' } -> token
                            else -> token.replaceFirstChar { ch ->
                                if (ch.isLowerCase()) ch.titlecase(Locale.US) else ch.toString()
                            }
                        }
                    }
                    .ifBlank { "On-Device Model" }
            }
        }
    }

    /**
     * Compact human-readable model metadata line, e.g. `"3.7 GB · Ready"` or `"Ready"`.
     */
    fun formatModelSizeAndStatus(sizeBytes: Long, statusLabel: String): String {
        val cleanStatus = statusLabel.trim()
        return if (sizeBytes > 0L) {
            val sizeText = formatGigabytesCompact(sizeBytes)
            if (cleanStatus.isNotEmpty()) "$sizeText · $cleanStatus" else sizeText
        } else {
            cleanStatus
        }
    }

    data class FreeSpaceCheckResult(
        val ok: Boolean,
        val requiredBytes: Long,
        val availableBytes: Long,
        val userMessage: String?
    )

    fun evaluateFreeSpace(requiredBytes: Long, availableBytes: Long): FreeSpaceCheckResult {
        val totalNeeded = requiredBytes.coerceAtLeast(0L) + ModelDownloadConfig.FREE_SPACE_SAFETY_MARGIN_BYTES
        return if (availableBytes >= 0L && requiredBytes > 0L && availableBytes < totalNeeded) {
            FreeSpaceCheckResult(
                ok = false,
                requiredBytes = totalNeeded,
                availableBytes = availableBytes,
                userMessage = "Your phone needs about ${formatGigabytesCompact(totalNeeded)} of free space to download Mark's brain (about ${formatGigabytesCompact(availableBytes)} available). Free up a little space and try again."
            )
        } else {
            FreeSpaceCheckResult(
                ok = true,
                requiredBytes = totalNeeded,
                availableBytes = availableBytes,
                userMessage = null
            )
        }
    }

    sealed class DownloadPreflightResult {
        data object Ready : DownloadPreflightResult()
        data class InsufficientStorage(
            val requiredBytes: Long,
            val availableBytes: Long,
            val userMessage: String
        ) : DownloadPreflightResult()
        data class MeteredNetworkWarning(
            val estimatedDownloadBytes: Long,
            val warningMessage: String
        ) : DownloadPreflightResult()
    }

    data class UnifiedBundleState(
        val allInstalled: Boolean,
        val isActive: Boolean,
        val isVerifying: Boolean,
        val hasPartial: Boolean,
        val completedBytes: Long,
        val totalExpectedBytes: Long,
        val progressFraction: Float,
        val errorMessage: String?
    )

    fun computeUnifiedBundleState(
        catalog: List<ModelCatalogItem>,
        downloads: Map<String, ModelDownloadStatus>,
        fallbackBundleBytes: Long = ModelDownloadConfig.CHAT_FALLBACK_SIZE_BYTES +
            ModelDownloadConfig.UNIVERSAL_EMBED_FALLBACK_SIZE_BYTES +
            ModelDownloadConfig.VOICE_TTS_FALLBACK_SIZE_BYTES
    ): UnifiedBundleState {
        val coreItems = catalog.filter {
            it.slot == ModelSlot.DEEP_CHAT ||
                it.slot == ModelSlot.EMBEDDING ||
                it.slot == ModelSlot.VOICE_TTS
        }
        val totalExpected = coreItems.sumOf { it.expectedSizeBytes.coerceAtLeast(0L) }
            .takeIf { it > 0L } ?: fallbackBundleBytes
        val completed = coreItems.sumOf { item ->
            val st = downloads[item.slot.id]
            when {
                item.isInstalled -> item.installedSizeBytes.takeIf { it > 0L } ?: item.expectedSizeBytes
                st is ModelDownloadStatus.Downloading -> st.downloadedBytes.coerceAtMost(item.expectedSizeBytes)
                st is ModelDownloadStatus.Verifying -> item.expectedSizeBytes
                st is ModelDownloadStatus.Completed -> st.sizeBytes
                item.hasPartialDownload -> item.partialBytes
                else -> 0L
            }
        }.coerceAtMost(totalExpected)

        val allInstalled = coreItems.isNotEmpty() && coreItems.all { it.isInstalled }
        val isActive = coreItems.any { item ->
            val st = downloads[item.slot.id]
            st is ModelDownloadStatus.Queued ||
                st is ModelDownloadStatus.Downloading ||
                st is ModelDownloadStatus.Verifying
        }
        val isVerifying = coreItems.any { downloads[it.slot.id] is ModelDownloadStatus.Verifying }
        val hasPartial = coreItems.any { !it.isInstalled && it.hasPartialDownload }
        val firstError = coreItems.firstNotNullOfOrNull { downloads[it.slot.id] as? ModelDownloadStatus.Failed }
        val fraction = if (totalExpected > 0L) (completed.toFloat() / totalExpected.toFloat()).coerceIn(0f, 1f) else 0f

        return UnifiedBundleState(
            allInstalled = allInstalled,
            isActive = isActive,
            isVerifying = isVerifying,
            hasPartial = hasPartial,
            completedBytes = completed,
            totalExpectedBytes = totalExpected,
            progressFraction = fraction,
            errorMessage = firstError?.message
        )
    }

    /**
     * Pre-flight check combining ~4 GB storage availability and metered/cellular Wi-Fi warning.
     */
    fun evaluateDownloadPreflight(
        requiredBytes: Long,
        availableBytes: Long,
        isMeteredNetwork: Boolean,
        allowMeteredOverride: Boolean = false
    ): DownloadPreflightResult {
        val effectiveRequired = if (requiredBytes >= 2_000_000_000L) {
            maxOf(requiredBytes, ModelDownloadConfig.MIN_REQUIRED_STORAGE_BYTES)
        } else {
            requiredBytes
        }
        val space = evaluateFreeSpace(requiredBytes = effectiveRequired, availableBytes = availableBytes)
        if (!space.ok) {
            return DownloadPreflightResult.InsufficientStorage(
                requiredBytes = space.requiredBytes,
                availableBytes = space.availableBytes,
                userMessage = space.userMessage
                    ?: "Your phone needs about ${formatGigabytesCompact(space.requiredBytes)} of free space first."
            )
        }
        if (isMeteredNetwork && !allowMeteredOverride) {
            return DownloadPreflightResult.MeteredNetworkWarning(
                estimatedDownloadBytes = requiredBytes,
                warningMessage = ModelDownloadConfig.METERED_NETWORK_WARNING
            )
        }
        return DownloadPreflightResult.Ready
    }

    fun isMeteredOrCellularNetwork(context: Context): Boolean = runCatching {
        val cm = context.applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return@runCatching false
        if (cm.isActiveNetworkMetered) return@runCatching true
        val active = cm.activeNetwork ?: return@runCatching false
        val caps = cm.getNetworkCapabilities(active) ?: return@runCatching false
        caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }.getOrDefault(false)

    fun checkBundleFreeSpace(context: Context): FreeSpaceCheckResult {
        if (_catalog.value.isEmpty()) {
            refreshLocalScanOnly(context)
        }
        MarkConfig.ensureDirectoriesExist()
        val remainingBytes = _catalog.value
            .filter {
                (it.slot == ModelSlot.DEEP_CHAT ||
                    it.slot == ModelSlot.EMBEDDING ||
                    it.slot == ModelSlot.VOICE_TTS) && !it.isInstalled
            }
            .sumOf { item ->
                (item.expectedSizeBytes - item.partialBytes).coerceAtLeast(0L)
            }
        val effectiveRequired = if (remainingBytes >= 2_000_000_000L) {
            maxOf(remainingBytes, ModelDownloadConfig.MIN_REQUIRED_STORAGE_BYTES)
        } else {
            remainingBytes
        }
        val availableBytes = ModelStorageManager.readExternalAvailableBytes(context)
        return evaluateFreeSpace(requiredBytes = effectiveRequired, availableBytes = availableBytes)
    }

    fun checkBundlePreflight(
        context: Context,
        allowMeteredOverride: Boolean = false
    ): DownloadPreflightResult {
        if (_catalog.value.isEmpty()) {
            refreshLocalScanOnly(context)
        }
        MarkConfig.ensureDirectoriesExist()
        val remainingBytes = _catalog.value
            .filter {
                (it.slot == ModelSlot.DEEP_CHAT ||
                    it.slot == ModelSlot.EMBEDDING ||
                    it.slot == ModelSlot.VOICE_TTS) && !it.isInstalled
            }
            .sumOf { item ->
                (item.expectedSizeBytes - item.partialBytes).coerceAtLeast(0L)
            }
        val availableBytes = ModelStorageManager.readExternalAvailableBytes(context)
        val metered = isMeteredOrCellularNetwork(context)
        return evaluateDownloadPreflight(
            requiredBytes = remainingBytes,
            availableBytes = availableBytes,
            isMeteredNetwork = metered,
            allowMeteredOverride = allowMeteredOverride
        )
    }

    suspend fun refreshCatalog(context: Context, forceNetwork: Boolean = false) = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        bindContext(appCtx)
        VaultStorageManager.init(appCtx)
        VaultStorageManager.isLoaded.first { it }
        val chip = DeviceChipDetector.detect(appCtx)
        _detectedChip.value = chip
        if (!tierInitializedFromChip) {
            _selectedEmbedTier.value = EmbeddingTier.TEXT_270M
            tierInitializedFromChip = true
        }

        rebuildCatalogSnapshot(appCtx)

        val offline = isOfflineHardGateBlockingDownloads()
        if (offline) {
            _catalogRefreshError.value = "Local-only lock enabled — showing built-in catalog"
            return@withContext
        }

        if (forceNetwork || repoFilesCache.size < 4) {
            _isRefreshingCatalog.value = true
            _catalogRefreshError.value = null
            try {
                val repos = listOf(
                    ModelSlot.DEEP_CHAT.hfRepo,
                    ModelDownloadConfig.UNIVERSAL_EMBED_REPO_ID,
                    ModelSlot.FAST_CHAT.hfRepo,
                    ModelSlot.VOICE_TTS.hfRepo
                ).distinct()

                var anyFailure = false
                coroutineScope {
                    repos.map { repoId ->
                        async {
                            val fetched = fetchHfRepoTree(repoId)
                            if (fetched != null) {
                                repoFilesCache[repoId] = fetched
                            } else {
                                anyFailure = true
                            }
                        }
                    }.awaitAll()
                }
                if (anyFailure && repoFilesCache.isEmpty()) {
                    _catalogRefreshError.value = "Offline or Hugging Face unreachable — using built-in catalog"
                } else if (anyFailure) {
                    _catalogRefreshError.value = "Some model lists failed to refresh — using built-in fallback"
                }
            } finally {
                _isRefreshingCatalog.value = false
                rebuildCatalogSnapshot()
            }
        }
    }

    fun selectEmbeddingTier(context: Context, tier: EmbeddingTier) {
        _selectedEmbedTier.value = tier
        customEmbedFileName = null
        if (_detectedChip.value == null) {
            _detectedChip.value = DeviceChipDetector.detect(context.applicationContext)
        }
        rebuildCatalogSnapshot()
    }

    fun selectEmbeddingFile(context: Context, fileName: String) {
        customEmbedFileName = fileName.trim().takeIf { it.isNotEmpty() }
        if (_detectedChip.value == null) {
            _detectedChip.value = DeviceChipDetector.detect(context.applicationContext)
        }
        rebuildCatalogSnapshot()
    }

    fun refreshLocalScanOnly(context: Context? = null) {
        if (context != null && _detectedChip.value == null) {
            _detectedChip.value = DeviceChipDetector.detect(context.applicationContext)
        }
        rebuildCatalogSnapshot()
    }

    fun enqueueRecommendedPack(context: Context) {
        if (_catalog.value.isEmpty()) {
            refreshLocalScanOnly(context)
        }
        val spaceCheck = checkBundleFreeSpace(context)
        if (!spaceCheck.ok) {
            updateStatus(
                ModelSlot.DEEP_CHAT,
                ModelDownloadStatus.Failed(
                    spaceCheck.userMessage ?: "Not enough free space on your phone.",
                    canResume = true
                )
            )
            return
        }
        val current = _catalog.value
        val deep = current.firstOrNull { it.slot == ModelSlot.DEEP_CHAT }
        val embed = current.firstOrNull { it.slot == ModelSlot.EMBEDDING }
        val voice = current.firstOrNull { it.slot == ModelSlot.VOICE_TTS }
        listOfNotNull(deep, embed, voice)
            .filter { !it.isInstalled }
            .forEach { enqueueDownload(context, it) }
    }

    fun pauseRecommendedPack(context: Context) {
        cancelDownload(context, ModelSlot.DEEP_CHAT, deletePartial = false)
        cancelDownload(context, ModelSlot.EMBEDDING, deletePartial = false)
        cancelDownload(context, ModelSlot.VOICE_TTS, deletePartial = false)
    }

    fun cancelRecommendedPack(context: Context) {
        cancelDownload(context, ModelSlot.DEEP_CHAT, deletePartial = true)
        cancelDownload(context, ModelSlot.EMBEDDING, deletePartial = true)
        cancelDownload(context, ModelSlot.VOICE_TTS, deletePartial = true)
    }

    fun enqueueDownload(context: Context, item: ModelCatalogItem) {
        val appCtx = context.applicationContext
        bindContext(appCtx)
        if (!isModelDownloadAllowed(webLookupEnabled = false, offlineHardGate = isOfflineHardGateBlockingDownloads())) {
            updateStatus(
                item.slot,
                ModelDownloadStatus.Failed(
                    "Local-only lock is turned on. Turn it off in Developer & Diagnostics to download models.",
                    canResume = true
                )
            )
            return
        }
        MarkConfig.ensureDirectoriesExist()
        if (sanitizeImportedModelFileName(item.fileName) == null) {
            updateStatus(item.slot, ModelDownloadStatus.Failed("Invalid model filename", canResume = false))
            return
        }

        val inputData = Data.Builder()
            .putString(ModelDownloadWorker.KEY_SLOT_ID, item.slot.id)
            .putString(ModelDownloadWorker.KEY_REPO_ID, item.repoId)
            .putString(ModelDownloadWorker.KEY_FILE_NAME, item.fileName)
            .putString(ModelDownloadWorker.KEY_DOWNLOAD_URL, item.downloadUrl)
            .putLong(ModelDownloadWorker.KEY_EXPECTED_SIZE_BYTES, item.expectedSizeBytes)
            .apply {
                if (!item.expectedSha256.isNullOrBlank()) {
                    putString(ModelDownloadWorker.KEY_EXPECTED_SHA256, item.expectedSha256)
                }
            }
            .build()

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()

        val request = OneTimeWorkRequestBuilder<ModelDownloadWorker>()
            .setInputData(inputData)
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .build()

        updateStatus(item.slot, ModelDownloadStatus.Queued)
        WorkManager.getInstance(appCtx).enqueueUniqueWork(
            workNameForSlot(item.slot),
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    fun cancelDownload(context: Context, slot: ModelSlot, deletePartial: Boolean = true) {
        val appCtx = context.applicationContext
        bindContext(appCtx)
        WorkManager.getInstance(appCtx).cancelUniqueWork(workNameForSlot(slot))
        if (deletePartial) {
            val item = _catalog.value.firstOrNull { it.slot == slot }
            if (item != null) {
                ModelStorageManager.deletePartialDownload(appCtx, item.fileName)
            }
        }
        updateStatus(slot, ModelDownloadStatus.Idle)
        rebuildCatalogSnapshot(appCtx)
    }

    fun deleteInstalledModel(context: Context, item: ModelCatalogItem) {
        val appCtx = context.applicationContext
        bindContext(appCtx)
        val handle = item.installedHandle
        val targetFile = item.installedFile
        if (handle == null && targetFile == null) return
        when (item.slot) {
            ModelSlot.DEEP_CHAT, ModelSlot.FAST_CHAT -> LlmEngine.unloadModels()
            ModelSlot.EMBEDDING -> LlmEngine.unloadEmbeddingModel()
            ModelSlot.VOICE_TTS -> MarkVoiceEngine.shutdown()
        }
        if (handle != null) {
            ModelStorageManager.deleteStoredModel(appCtx, handle)
        } else if (targetFile != null && targetFile.exists() && targetFile.isFile && targetFile.name.endsWith(".litertlm", ignoreCase = true)) {
            ModelIntegrityVerifier.clearFingerprint(targetFile.name, legacyDir = targetFile.parentFile)
            runCatching { targetFile.delete() }
        }
        updateStatus(item.slot, ModelDownloadStatus.Idle)
        refreshLocalScanOnly(appCtx)
    }

    internal fun updateStatus(slot: ModelSlot, status: ModelDownloadStatus) {
        val next = _downloads.value.toMutableMap()
        next[slot.id] = status
        _downloads.value = next
    }

    internal fun updateProgress(
        slot: ModelSlot,
        downloadedBytes: Long,
        totalBytes: Long,
        speedBytesPerSec: Long
    ) {
        updateStatus(
            slot,
            ModelDownloadStatus.Downloading(
                downloadedBytes = downloadedBytes,
                totalBytes = totalBytes,
                speedBytesPerSec = speedBytesPerSec
            )
        )
    }

    internal fun markCompleted(context: Context, slot: ModelSlot, handle: StoredModelHandle) {
        updateStatus(slot, ModelDownloadStatus.Completed(handle.fileName, handle.sizeBytes))
        refreshLocalScanOnly(context)
    }

    internal fun markFailed(slot: ModelSlot, message: String, canResume: Boolean) {
        updateStatus(slot, ModelDownloadStatus.Failed(message, canResume))
        rebuildCatalogSnapshot()
    }

    private fun rebuildCatalogSnapshot(context: Context? = appContext) {
        val ctx = context?.applicationContext ?: appContext ?: VaultStorageManager.getAppContext()
        val localHandles = ModelStorageManager.discoverStoredModels(ctx)

        // 1. Deep Chat
        val deepRepoFiles = repoFilesCache[ModelSlot.DEEP_CHAT.hfRepo].orEmpty()
        val deepChosen = selectPreferredFileForSlot(ModelSlot.DEEP_CHAT, deepRepoFiles)
        val deepFileName = deepChosen?.path ?: ModelSlot.DEEP_CHAT.defaultFileName
        val deepInstalled = localHandles.firstOrNull { it.fileName.equals(deepFileName, ignoreCase = true) }
            ?: localHandles.firstOrNull {
                LlmEngine.isChatModelCandidate(it.fileName, excludeSubstring = "e2b", preferredName = deepFileName)
            }
        val deepPartBytes = ModelStorageManager.findPartialDownloadBytes(ctx, deepFileName)

        // 2. Single Universal CPU/GPU Embedding Model (no chip-specific variant complexity)
        val universalRepoId = ModelDownloadConfig.UNIVERSAL_EMBED_REPO_ID
        val embedRepoFiles = repoFilesCache[universalRepoId].orEmpty()
        val universalMatch = embedRepoFiles.firstOrNull {
            it.path.equals(ModelDownloadConfig.UNIVERSAL_EMBED_FILE_NAME, ignoreCase = true)
        } ?: selectPreferredFileForSlot(ModelSlot.EMBEDDING, embedRepoFiles)
        val embedFileName = universalMatch?.path ?: ModelDownloadConfig.UNIVERSAL_EMBED_FILE_NAME
        val embedSize = universalMatch?.sizeBytes?.takeIf { it > 0L }
            ?: ModelDownloadConfig.UNIVERSAL_EMBED_FALLBACK_SIZE_BYTES
        val embedSha256 = universalMatch?.sha256
        val embedUsesNpu = false
        val embedReason = "Universal CPU/GPU private search model for all Android devices"
        val embedBadge = "Universal CPU/GPU"
        val embedInstalled = localHandles.firstOrNull { it.fileName.equals(embedFileName, ignoreCase = true) }
            ?: localHandles.firstOrNull { h ->
                h.fileName.lowercase(Locale.US).contains("embed")
            }
        val embedPartBytes = ModelStorageManager.findPartialDownloadBytes(ctx, embedFileName)

        // 3. Fast Chat (Optional)
        val fastRepoFiles = repoFilesCache[ModelSlot.FAST_CHAT.hfRepo].orEmpty()
        val fastChosen = selectPreferredFileForSlot(ModelSlot.FAST_CHAT, fastRepoFiles)
        val fastFileName = fastChosen?.path ?: ModelSlot.FAST_CHAT.defaultFileName
        val fastInstalled = localHandles.firstOrNull { it.fileName.equals(fastFileName, ignoreCase = true) }
            ?: localHandles.firstOrNull {
                LlmEngine.isChatModelCandidate(it.fileName, preferredName = fastFileName) &&
                    it.fileName.contains("e2b", ignoreCase = true)
            }
        val fastPartBytes = ModelStorageManager.findPartialDownloadBytes(ctx, fastFileName)

        // 4. Voice Studio TTS (Kokoro-82M)
        val ttsRepoFiles = repoFilesCache[ModelSlot.VOICE_TTS.hfRepo].orEmpty()
        val ttsChosen = selectPreferredFileForSlot(ModelSlot.VOICE_TTS, ttsRepoFiles)
        val ttsFileName = ttsChosen?.path ?: ModelSlot.VOICE_TTS.defaultFileName
        val ttsInstalled = localHandles.firstOrNull { it.fileName.equals(ttsFileName, ignoreCase = true) }
            ?: localHandles.firstOrNull { h ->
                val lower = h.fileName.lowercase(Locale.US)
                lower.contains("kokoro") || lower.contains("phonon") || lower.contains("pocket") || lower.contains("tts")
            }
        val ttsPartBytes = ModelStorageManager.findPartialDownloadBytes(ctx, ttsFileName)

        _catalog.value = listOf(
            ModelCatalogItem(
                slot = ModelSlot.DEEP_CHAT,
                repoId = ModelSlot.DEEP_CHAT.hfRepo,
                fileName = deepFileName,
                downloadUrl = buildResolveUrl(ModelSlot.DEEP_CHAT.hfRepo, deepFileName),
                expectedSizeBytes = deepChosen?.sizeBytes?.takeIf { it > 0L } ?: ModelSlot.DEEP_CHAT.fallbackSizeBytes,
                expectedSha256 = deepChosen?.sha256,
                installedFile = deepInstalled?.directFile,
                installedSizeBytes = deepInstalled?.sizeBytes ?: 0L,
                hasPartialDownload = deepPartBytes > 0L,
                partialBytes = deepPartBytes,
                badge = "Required for Chat",
                reason = "Primary on-device assistant, tool calls & audio input",
                installedHandle = deepInstalled
            ),
            ModelCatalogItem(
                slot = ModelSlot.EMBEDDING,
                repoId = universalRepoId,
                fileName = embedFileName,
                downloadUrl = buildResolveUrl(universalRepoId, embedFileName),
                expectedSizeBytes = embedSize,
                expectedSha256 = embedSha256,
                installedFile = embedInstalled?.directFile,
                installedSizeBytes = embedInstalled?.sizeBytes ?: 0L,
                hasPartialDownload = embedPartBytes > 0L,
                partialBytes = embedPartBytes,
                badge = embedBadge,
                reason = embedReason,
                usesNpu = embedUsesNpu,
                availableFiles = listOfNotNull(universalMatch),
                installedHandle = embedInstalled
            ),
            ModelCatalogItem(
                slot = ModelSlot.FAST_CHAT,
                repoId = ModelSlot.FAST_CHAT.hfRepo,
                fileName = fastFileName,
                downloadUrl = buildResolveUrl(ModelSlot.FAST_CHAT.hfRepo, fastFileName),
                expectedSizeBytes = fastChosen?.sizeBytes?.takeIf { it > 0L } ?: ModelSlot.FAST_CHAT.fallbackSizeBytes,
                expectedSha256 = fastChosen?.sha256,
                installedFile = fastInstalled?.directFile,
                installedSizeBytes = fastInstalled?.sizeBytes ?: 0L,
                hasPartialDownload = fastPartBytes > 0L,
                partialBytes = fastPartBytes,
                badge = "Optional Fast Lane",
                reason = "Sub-second quick chat & thermal-backoff lane",
                installedHandle = fastInstalled
            ),
            ModelCatalogItem(
                slot = ModelSlot.VOICE_TTS,
                repoId = ModelSlot.VOICE_TTS.hfRepo,
                fileName = ttsFileName,
                downloadUrl = buildResolveUrl(ModelSlot.VOICE_TTS.hfRepo, ttsFileName),
                expectedSizeBytes = ttsChosen?.sizeBytes?.takeIf { it > 0L } ?: ModelSlot.VOICE_TTS.fallbackSizeBytes,
                expectedSha256 = ttsChosen?.sha256,
                installedFile = ttsInstalled?.directFile,
                installedSizeBytes = ttsInstalled?.sizeBytes ?: 0L,
                hasPartialDownload = ttsPartBytes > 0L,
                partialBytes = ttsPartBytes,
                badge = "Included with Mark",
                reason = "On-device natural voice for Mark",
                installedHandle = ttsInstalled
            )
        )
    }

    private suspend fun fetchHfRepoTree(repoId: String): List<HfRepoFile>? = withTimeoutOrNull(TREE_TIMEOUT_MS) {
        val rawUrl = "https://huggingface.co/api/models/$repoId/tree/main"
        val safeUrl = WebSearchClient.validatePublicHttpsUrl(rawUrl) ?: return@withTimeoutOrNull null
        var conn: HttpURLConnection? = null
        NetworkProofMonitor.setActiveWebProvider("Hugging Face")
        try {
            conn = (URL(safeUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "Mark2-Android/1.0")
                connectTimeout = 7_000
                readTimeout = 7_000
            }
            if (conn.responseCode in 200..299) {
                val sb = StringBuilder(4096)
                val buf = CharArray(4096)
                BufferedReader(InputStreamReader(conn.inputStream, Charsets.UTF_8)).use { reader ->
                    var rem = MAX_TREE_JSON_CHARS
                    while (rem > 0) {
                        val read = reader.read(buf, 0, minOf(buf.size, rem))
                        if (read <= 0) break
                        sb.append(buf, 0, read)
                        rem -= read
                    }
                }
                parseHfTreeJson(sb.toString())
            } else {
                Log.w(TAG, "HF tree HTTP ${conn.responseCode} for $repoId")
                null
            }
        } catch (t: Throwable) {
            Log.w(TAG, "HF tree fetch failed for $repoId: ${t.message}")
            null
        } finally {
            runCatching { conn?.disconnect() }
            NetworkProofMonitor.setActiveWebProvider(null)
        }
    }
}
