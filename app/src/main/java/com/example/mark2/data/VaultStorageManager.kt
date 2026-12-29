package com.example.mark2.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import androidx.documentfile.provider.DocumentFile
import com.example.mark2.core.MarkConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

private val Context.markAppPrefsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mark_app_prefs"
)

@Serializable
data class ExternalModelRecord(
    val fileName: String,
    val uriString: String,
    val kindName: String,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val displayLocation: String = "Picked from storage"
)

sealed class VaultFolderSelectionResult {
    data class Success(val uri: Uri, val displayName: String) : VaultFolderSelectionResult()
    data class Error(val userMessage: String, val isSystemRestricted: Boolean) : VaultFolderSelectionResult()
}

data class VaultFolderValidationResult(
    val allowed: Boolean,
    val userMessage: String? = null,
    val isSystemRestricted: Boolean = false
)

/**
 * Manages app-level onboarding state and Scoped Storage / SAF (`ACTION_OPEN_DOCUMENT_TREE`)
 * folder access using Jetpack Preferences DataStore + persisted URI permissions.
 */
object VaultStorageManager {
    private const val TAG = "VaultStorageManager"

    const val RESTRICTED_FOLDER_GUIDANCE =
        "Android won't let apps save directly here—tap 'Create new folder' inside Documents"
    private const val WORKSPACE_PREFS_NAME = "mark_workspace_prefs"
    private const val WRITE_PROBE_FILE_NAME = ".mark_write_probe.tmp"

    private val KEY_ONBOARDING_COMPLETED = booleanPreferencesKey("onboarding_completed")
    private val KEY_VAULT_TREE_URI = stringPreferencesKey("vault_tree_uri")
    private val KEY_VAULT_FOLDER_NAME = stringPreferencesKey("vault_folder_name")
    private val KEY_CUSTOM_MODELS_TREE_URI = stringPreferencesKey("custom_models_tree_uri")
    private val KEY_CUSTOM_MODELS_FOLDER_NAME = stringPreferencesKey("custom_models_folder_name")
    private val KEY_EXTERNAL_PICKED_MODELS_JSON = stringPreferencesKey("external_picked_models_json")
    private val KEY_SEEN_WALKTHROUGH_PAGES = stringSetPreferencesKey("seen_walkthrough_pages")
    private val KEY_SELECTED_CHAT_MODEL = stringPreferencesKey("selected_chat_model_name")

    private val externalModelsJson = Json { ignoreUnknownKeys = true }

    private val CANONICAL_SAF_DIRS = listOf(
        "00_Inbox",
        "01_Weekend_Action",
        "02_Ideas_Goals_Projects",
        "03_Life_Admin",
        "04_Library",
        "04_Library/Recipes",
        "05_Work",
        "10_System",
        "10_System/state",
        "99_Archive",
        "sessions",
        MarkConfig.MODELS_SUBFOLDER_NAME
    )

    private val SYNC_TEXT_EXTENSIONS = setOf("md", "json", "jsonl", "txt", "html")
    private const val MAX_SYNC_FILE_BYTES = 2L * 1024L * 1024L
    private const val MAX_SYNC_DEPTH = 3

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val initialized = AtomicBoolean(false)

    @Volatile
    private var appContext: Context? = null

    private val dirUriCache = ConcurrentHashMap<String, DocumentFile>()

    private val _isLoaded = MutableStateFlow(false)
    val isLoaded: StateFlow<Boolean> = _isLoaded.asStateFlow()

    private val _onboardingCompleted = MutableStateFlow(false)
    val onboardingCompleted: StateFlow<Boolean> = _onboardingCompleted.asStateFlow()

    private val _persistedTreeUri = MutableStateFlow<Uri?>(null)
    val persistedTreeUri: StateFlow<Uri?> = _persistedTreeUri.asStateFlow()

    private val _vaultFolderDisplayName = MutableStateFlow("")
    val vaultFolderDisplayName: StateFlow<String> = _vaultFolderDisplayName.asStateFlow()

    private val _seenWalkthroughPages = MutableStateFlow<Set<String>>(emptySet())
    val seenWalkthroughPages: StateFlow<Set<String>> = _seenWalkthroughPages.asStateFlow()

    private val _selectedChatModelName = MutableStateFlow<String?>(null)
    val selectedChatModelName: StateFlow<String?> = _selectedChatModelName.asStateFlow()

    private val _persistedModelsTreeUri = MutableStateFlow<Uri?>(null)
    val persistedModelsTreeUri: StateFlow<Uri?> = _persistedModelsTreeUri.asStateFlow()

    private val _customModelsFolderDisplayName = MutableStateFlow("")
    val customModelsFolderDisplayName: StateFlow<String> = _customModelsFolderDisplayName.asStateFlow()

    private val _externalPickedModels = MutableStateFlow<List<ExternalModelRecord>>(emptyList())
    val externalPickedModels: StateFlow<List<ExternalModelRecord>> = _externalPickedModels.asStateFlow()

    fun getAppContext(): Context? = appContext

    fun init(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        if (!initialized.compareAndSet(false, true)) return

        scope.launch {
            runCatching {
                ctx.markAppPrefsDataStore.data.collect { prefs ->
                    val completed = prefs[KEY_ONBOARDING_COMPLETED] ?: false
                    _onboardingCompleted.value = completed
                    _seenWalkthroughPages.value = prefs[KEY_SEEN_WALKTHROUGH_PAGES] ?: emptySet()
                    _selectedChatModelName.value = prefs[KEY_SELECTED_CHAT_MODEL]?.takeIf { it.isNotBlank() }

                    val rawUri = prefs[KEY_VAULT_TREE_URI]
                    val storedName = prefs[KEY_VAULT_FOLDER_NAME].orEmpty()
                    if (rawUri.isNullOrBlank()) {
                        _persistedTreeUri.value = null
                        _vaultFolderDisplayName.value = ""
                    } else {
                        val parsed = runCatching { Uri.parse(rawUri) }.getOrNull()
                        if (parsed != null && isUriPermissionPersisted(ctx, parsed)) {
                            _persistedTreeUri.value = parsed
                            val resolvedName = storedName.ifBlank {
                                runCatching { DocumentFile.fromTreeUri(ctx, parsed)?.name }.getOrNull()
                                    ?.takeIf { it.isNotBlank() }
                                    ?: fallbackDisplayName(parsed)
                            }
                            _vaultFolderDisplayName.value = resolvedName
                        } else {
                            _persistedTreeUri.value = null
                            _vaultFolderDisplayName.value = ""
                            dirUriCache.clear()
                        }
                    }

                    val rawModelsUri = prefs[KEY_CUSTOM_MODELS_TREE_URI]
                    val storedModelsName = prefs[KEY_CUSTOM_MODELS_FOLDER_NAME].orEmpty()
                    if (rawModelsUri.isNullOrBlank()) {
                        _persistedModelsTreeUri.value = null
                        _customModelsFolderDisplayName.value = ""
                    } else {
                        val parsedModels = runCatching { Uri.parse(rawModelsUri) }.getOrNull()
                        if (parsedModels != null && isUriPermissionPersisted(ctx, parsedModels)) {
                            _persistedModelsTreeUri.value = parsedModels
                            val resolvedModelsName = storedModelsName.ifBlank {
                                runCatching { DocumentFile.fromTreeUri(ctx, parsedModels)?.name }.getOrNull()
                                    ?.takeIf { it.isNotBlank() }
                                    ?: fallbackDisplayName(parsedModels)
                            }
                            _customModelsFolderDisplayName.value = resolvedModelsName
                        } else {
                            _persistedModelsTreeUri.value = null
                            _customModelsFolderDisplayName.value = ""
                        }
                    }

                    val rawPickedJson = prefs[KEY_EXTERNAL_PICKED_MODELS_JSON]
                    _externalPickedModels.value = if (rawPickedJson.isNullOrBlank()) {
                        emptyList()
                    } else {
                        runCatching {
                            externalModelsJson.decodeFromString<List<ExternalModelRecord>>(rawPickedJson)
                        }.getOrDefault(emptyList())
                    }

                    if (!_isLoaded.value) {
                        _isLoaded.value = true
                    }
                }
            }.onFailure { err ->
                Log.w(TAG, "Failed to read mark_app_prefs DataStore: ${err.message}")
                _isLoaded.value = true
            }
        }
    }

    /**
     * Pure validation check for a chosen SAF folder URI + read/write capabilities.
     * Catches Android system-restricted folders (storage root, Download root, Android/data, Android/obb)
     * or write-denied trees and returns plain-English guidance.
     */
    fun validateTreeUriSelection(
        uriString: String,
        canRead: Boolean,
        canWrite: Boolean,
        probeWriteSucceeded: Boolean
    ): VaultFolderValidationResult {
        val decoded = runCatching {
            java.net.URLDecoder.decode(uriString, Charsets.UTF_8.name())
        }.getOrDefault(uriString)
        val treePart = decoded.substringAfter("/tree/", missingDelimiterValue = decoded)
            .substringBefore("/document/")
            .trim()
        val normalized = treePart.replace('\\', '/').trimEnd('/')
        val lower = normalized.lowercase(Locale.US)
        val isRestrictedRoot =
            lower == "primary:" ||
                lower == "home:" ||
                lower == "primary:download" ||
                lower == "primary:downloads" ||
                lower == "primary:android" ||
                lower == "primary:android/data" ||
                lower.startsWith("primary:android/data/") ||
                lower == "primary:android/obb" ||
                lower.startsWith("primary:android/obb/")

        if (isRestrictedRoot || !canRead || !canWrite || !probeWriteSucceeded) {
            return VaultFolderValidationResult(
                allowed = false,
                userMessage = RESTRICTED_FOLDER_GUIDANCE,
                isSystemRestricted = true
            )
        }
        return VaultFolderValidationResult(allowed = true)
    }

    fun persistTreeUriDetailed(context: Context, uri: Uri): VaultFolderSelectionResult {
        val ctx = context.applicationContext
        appContext = ctx
        return try {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ctx.contentResolver.takePersistableUriPermission(uri, flags)
            val doc = DocumentFile.fromTreeUri(ctx, uri)
            val canRead = doc?.canRead() == true
            val canWrite = doc?.canWrite() == true
            val probeOk = if (doc != null && canRead && canWrite) {
                runCatching {
                    doc.findFile(WRITE_PROBE_FILE_NAME)?.delete()
                    val probe = doc.createFile("text/plain", WRITE_PROBE_FILE_NAME)
                    val wrote = probe != null && runCatching {
                        ctx.contentResolver.openOutputStream(probe.uri, "wt")?.use { out ->
                            out.write("ok".toByteArray(Charsets.UTF_8))
                            out.flush()
                        }
                        true
                    }.getOrDefault(false)
                    runCatching { probe?.delete() }
                    wrote
                }.getOrDefault(false)
            } else {
                false
            }

            val validation = validateTreeUriSelection(
                uriString = uri.toString(),
                canRead = canRead,
                canWrite = canWrite,
                probeWriteSucceeded = probeOk
            )
            if (!validation.allowed) {
                Log.w(TAG, "Rejected restricted/unwritable tree URI: $uri")
                return VaultFolderSelectionResult.Error(
                    userMessage = validation.userMessage ?: RESTRICTED_FOLDER_GUIDANCE,
                    isSystemRestricted = validation.isSystemRestricted
                )
            }

            val displayName = doc?.name?.takeIf { it.isNotBlank() } ?: fallbackDisplayName(uri)
            dirUriCache.clear()
            _persistedTreeUri.value = uri
            _vaultFolderDisplayName.value = displayName
            scope.launch {
                runCatching {
                    ctx.markAppPrefsDataStore.edit { prefs ->
                        prefs[KEY_VAULT_TREE_URI] = uri.toString()
                        prefs[KEY_VAULT_FOLDER_NAME] = displayName
                    }
                }.onFailure { e ->
                    Log.w(TAG, "Failed to save tree URI in DataStore: ${e.message}")
                }
            }
            VaultFolderSelectionResult.Success(uri = uri, displayName = displayName)
        } catch (sec: SecurityException) {
            Log.w(TAG, "SecurityException taking tree URI permission for $uri: ${sec.message}")
            VaultFolderSelectionResult.Error(
                userMessage = RESTRICTED_FOLDER_GUIDANCE,
                isSystemRestricted = true
            )
        } catch (err: Throwable) {
            Log.w(TAG, "Failed to persist tree URI permission for $uri: ${err.message}")
            VaultFolderSelectionResult.Error(
                userMessage = RESTRICTED_FOLDER_GUIDANCE,
                isSystemRestricted = true
            )
        }
    }

    fun persistTreeUri(context: Context, uri: Uri): Boolean =
        persistTreeUriDetailed(context, uri) is VaultFolderSelectionResult.Success

    /**
     * Clears workspace-scoped SharedPreferences & UI walkthrough state on a vault folder switch
     * while strictly preserving installed model selections, custom models folder URIs, and picked
     * external `.litertlm` model URIs.
     */
    fun clearWorkspacePreferences(context: Context? = appContext) {
        dirUriCache.clear()
        val ctx = context?.applicationContext ?: appContext ?: return
        runCatching {
            ctx.getSharedPreferences(WORKSPACE_PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .clear()
                .apply()
        }
    }

    /**
     * Recursively clears all workspace files and folders inside [vaultRoot] while strictly
     * preserving any local `.litertlm` model files or model directories (`Models`, `10_System/models`,
     * `01_System/models`) so switching vault folders never deletes on-device AI models.
     */
    fun clearVaultMirrorPreservingModels(vaultRoot: File) {
        if (!vaultRoot.exists() || !vaultRoot.isDirectory) return
        clearMirrorDirectoryRecursive(vaultRoot, isRoot = true)
    }

    private fun clearMirrorDirectoryRecursive(dir: File, isRoot: Boolean): Boolean {
        val children = dir.listFiles() ?: return !isRoot
        var preservedAny = false
        for (child in children) {
            val nameLower = child.name.lowercase(Locale.US)
            if (child.isDirectory) {
                if (nameLower == "models") {
                    preservedAny = true
                    continue
                }
                val childKept = clearMirrorDirectoryRecursive(child, isRoot = false)
                if (childKept) {
                    preservedAny = true
                } else {
                    runCatching { child.delete() }
                }
            } else {
                if (nameLower.endsWith(".litertlm") || nameLower.endsWith(".litertlm.part")) {
                    preservedAny = true
                } else {
                    runCatching { child.delete() }
                }
            }
        }
        return preservedAny
    }

    fun hasVaultAccess(context: Context? = appContext): Boolean {
        val uri = _persistedTreeUri.value ?: return false
        val ctx = context?.applicationContext ?: appContext ?: return false
        return isUriPermissionPersisted(ctx, uri)
    }

    fun setOnboardingCompleted(context: Context? = appContext, completed: Boolean) {
        _onboardingCompleted.value = completed
        val ctx = context?.applicationContext ?: appContext ?: return
        scope.launch {
            runCatching {
                ctx.markAppPrefsDataStore.edit { prefs ->
                    prefs[KEY_ONBOARDING_COMPLETED] = completed
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to persist onboardingCompleted=$completed: ${e.message}")
            }
        }
    }

    fun markWalkthroughPageSeen(context: Context? = appContext, pageKey: String) {
        val key = pageKey.trim().uppercase(Locale.US)
        if (key.isBlank()) return
        _seenWalkthroughPages.value = _seenWalkthroughPages.value + key
        val ctx = context?.applicationContext ?: appContext ?: return
        scope.launch {
            runCatching {
                ctx.markAppPrefsDataStore.edit { prefs ->
                    val current = prefs[KEY_SEEN_WALKTHROUGH_PAGES] ?: emptySet()
                    prefs[KEY_SEEN_WALKTHROUGH_PAGES] = current + key
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to persist seen walkthrough page $key: ${e.message}")
            }
        }
    }

    fun resetAllWalkthroughTooltips(context: Context? = appContext) {
        _seenWalkthroughPages.value = emptySet()
        val ctx = context?.applicationContext ?: appContext ?: return
        scope.launch {
            runCatching {
                ctx.markAppPrefsDataStore.edit { prefs ->
                    prefs.remove(KEY_SEEN_WALKTHROUGH_PAGES)
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to reset walkthrough tooltips: ${e.message}")
            }
        }
    }

    fun setSelectedChatModelName(context: Context? = appContext, fileName: String?) {
        val clean = fileName?.trim()?.takeIf { it.isNotBlank() }
        _selectedChatModelName.value = clean
        val ctx = context?.applicationContext ?: appContext ?: return
        scope.launch {
            runCatching {
                ctx.markAppPrefsDataStore.edit { prefs ->
                    if (clean == null) {
                        prefs.remove(KEY_SELECTED_CHAT_MODEL)
                    } else {
                        prefs[KEY_SELECTED_CHAT_MODEL] = clean
                    }
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to persist selected chat model '$clean': ${e.message}")
            }
        }
    }

    fun persistCustomModelsTreeUri(context: Context, uri: Uri): Boolean {
        val ctx = context.applicationContext
        appContext = ctx
        return runCatching {
            val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            ctx.contentResolver.takePersistableUriPermission(uri, flags)
            val doc = DocumentFile.fromTreeUri(ctx, uri)
            if (doc == null || !doc.canRead()) {
                Log.w(TAG, "Selected custom models tree URI is unreadable: $uri")
                return@runCatching false
            }
            val displayName = doc.name?.takeIf { it.isNotBlank() } ?: fallbackDisplayName(uri)
            _persistedModelsTreeUri.value = uri
            _customModelsFolderDisplayName.value = displayName
            scope.launch {
                runCatching {
                    ctx.markAppPrefsDataStore.edit { prefs ->
                        prefs[KEY_CUSTOM_MODELS_TREE_URI] = uri.toString()
                        prefs[KEY_CUSTOM_MODELS_FOLDER_NAME] = displayName
                    }
                }.onFailure { e ->
                    Log.w(TAG, "Failed to save custom models tree URI in DataStore: ${e.message}")
                }
            }
            true
        }.onFailure { err ->
            Log.w(TAG, "Failed to persist custom models tree URI permission for $uri: ${err.message}")
        }.getOrDefault(false)
    }

    fun clearCustomModelsTreeUri(context: Context? = appContext) {
        _persistedModelsTreeUri.value = null
        _customModelsFolderDisplayName.value = ""
        val ctx = context?.applicationContext ?: appContext ?: return
        scope.launch {
            runCatching {
                ctx.markAppPrefsDataStore.edit { prefs ->
                    prefs.remove(KEY_CUSTOM_MODELS_TREE_URI)
                    prefs.remove(KEY_CUSTOM_MODELS_FOLDER_NAME)
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to clear custom models tree URI: ${e.message}")
            }
        }
    }

    fun hasCustomModelsFolderAccess(context: Context? = appContext): Boolean {
        val uri = _persistedModelsTreeUri.value ?: return false
        val ctx = context?.applicationContext ?: appContext ?: return false
        return isUriPermissionPersisted(ctx, uri)
    }

    fun upsertExternalPickedModel(context: Context? = appContext, record: ExternalModelRecord) {
        val updated = _externalPickedModels.value
            .filterNot { it.fileName.equals(record.fileName, ignoreCase = true) } + record
        _externalPickedModels.value = updated
        val ctx = context?.applicationContext ?: appContext ?: return
        val encoded = runCatching { externalModelsJson.encodeToString(updated) }.getOrNull() ?: return
        scope.launch {
            runCatching {
                ctx.markAppPrefsDataStore.edit { prefs ->
                    prefs[KEY_EXTERNAL_PICKED_MODELS_JSON] = encoded
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to persist external picked model '${record.fileName}': ${e.message}")
            }
        }
    }

    fun removeExternalPickedModel(context: Context? = appContext, fileName: String) {
        val updated = _externalPickedModels.value
            .filterNot { it.fileName.equals(fileName, ignoreCase = true) }
        _externalPickedModels.value = updated
        val ctx = context?.applicationContext ?: appContext ?: return
        val encoded = runCatching { externalModelsJson.encodeToString(updated) }.getOrNull() ?: return
        scope.launch {
            runCatching {
                ctx.markAppPrefsDataStore.edit { prefs ->
                    if (updated.isEmpty()) {
                        prefs.remove(KEY_EXTERNAL_PICKED_MODELS_JSON)
                    } else {
                        prefs[KEY_EXTERNAL_PICKED_MODELS_JSON] = encoded
                    }
                }
            }.onFailure { e ->
                Log.w(TAG, "Failed to remove external picked model '$fileName': ${e.message}")
            }
        }
    }

    fun resolveActiveModelsLocationLabelForState(
        hasVaultFolder: Boolean,
        vaultFolderName: String,
        hasCustomModelsFolder: Boolean,
        customModelsFolderName: String
    ): String = when {
        hasCustomModelsFolder -> customModelsFolderName.ifBlank { "Custom Models Folder" }
        hasVaultFolder -> "${vaultFolderName.ifBlank { "Selected Folder" }}/${MarkConfig.MODELS_SUBFOLDER_NAME}"
        else -> "Downloads/${MarkConfig.PUBLIC_DOWNLOADS_MODELS_SUBPATH}"
    }

    fun resolveActiveModelsLocationLabel(
        vaultTreeUri: Uri?,
        vaultFolderName: String,
        customModelsTreeUri: Uri?,
        customModelsFolderName: String
    ): String = resolveActiveModelsLocationLabelForState(
        hasVaultFolder = vaultTreeUri != null,
        vaultFolderName = vaultFolderName,
        hasCustomModelsFolder = customModelsTreeUri != null,
        customModelsFolderName = customModelsFolderName
    )

    fun currentModelsLocationLabel(): String = resolveActiveModelsLocationLabel(
        vaultTreeUri = _persistedTreeUri.value,
        vaultFolderName = _vaultFolderDisplayName.value,
        customModelsTreeUri = _persistedModelsTreeUri.value,
        customModelsFolderName = _customModelsFolderDisplayName.value
    )

    fun resolveCustomModelsDir(context: Context): DocumentFile? {
        val ctx = context.applicationContext
        val uri = _persistedModelsTreeUri.value ?: return null
        if (!isUriPermissionPersisted(ctx, uri)) return null
        return runCatching { DocumentFile.fromTreeUri(ctx, uri) }
            .getOrNull()
            ?.takeIf { it.isDirectory && it.canRead() }
    }

    fun resolveUserModelsSubdir(context: Context, createIfMissing: Boolean): DocumentFile? {
        val ctx = context.applicationContext
        val treeUri = _persistedTreeUri.value ?: return null
        if (!isUriPermissionPersisted(ctx, treeUri)) return null
        val rootDoc = runCatching { DocumentFile.fromTreeUri(ctx, treeUri) }.getOrNull() ?: return null
        val existing = runCatching {
            rootDoc.listFiles().firstOrNull {
                it.isDirectory && it.name.equals(MarkConfig.MODELS_SUBFOLDER_NAME, ignoreCase = true)
            }
        }.getOrNull()
        if (existing != null && existing.exists() && existing.isDirectory) {
            dirUriCache[MarkConfig.MODELS_SUBFOLDER_NAME] = existing
            return existing
        }
        if (!createIfMissing) return null
        val created = runCatching { rootDoc.createDirectory(MarkConfig.MODELS_SUBFOLDER_NAME) }.getOrNull()
        if (created != null && created.isDirectory) {
            dirUriCache[MarkConfig.MODELS_SUBFOLDER_NAME] = created
        }
        return created
    }

    fun mimeTypeForFileName(name: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
        return when (ext) {
            "json", "jsonl" -> "application/json"
            "md", "markdown" -> "text/markdown"
            "html", "htm" -> "text/html"
            "txt" -> "text/plain"
            else -> "application/x-binary"
        }
    }

    fun readSafText(relativePath: String): String? {
        val ctx = appContext ?: return null
        if (!hasVaultAccess(ctx)) return null
        val doc = findSafFile(ctx, relativePath) ?: return null
        if (!doc.isFile) return null
        return runCatching {
            ctx.contentResolver.openInputStream(doc.uri)?.bufferedReader(Charsets.UTF_8)?.use {
                it.readText()
            }
        }.onFailure { err ->
            Log.w(TAG, "readSafText failed for $relativePath: ${err.message}")
        }.getOrNull()
    }

    fun writeSafText(relativePath: String, content: String): Boolean {
        val ctx = appContext ?: return false
        if (!hasVaultAccess(ctx)) return false
        val segments = normalizeRelativeSegments(relativePath) ?: return false
        val fileName = segments.last()
        val parentSegments = segments.dropLast(1)

        return runCatching {
            val parent = resolveOrCreateDir(ctx, parentSegments) ?: return@runCatching false
            val existing = parent.findFile(fileName)
            val target = if (existing != null && existing.isFile) {
                existing
            } else {
                val mime = mimeTypeForFileName(fileName)
                parent.createFile(mime, fileName)
            } ?: return@runCatching false

            val bytes = content.toByteArray(Charsets.UTF_8)
            val resolver = ctx.contentResolver
            val stream = runCatching { resolver.openOutputStream(target.uri, "wt") }.getOrNull()
                ?: runCatching { resolver.openOutputStream(target.uri, "rwt") }.getOrNull()
                ?: runCatching { resolver.openOutputStream(target.uri, "w") }.getOrNull()
                ?: return@runCatching false

            stream.use { out ->
                out.write(bytes)
                out.flush()
            }
            true
        }.onFailure { err ->
            Log.w(TAG, "writeSafText failed for $relativePath: ${err.message}")
        }.getOrDefault(false)
    }

    fun existsInSaf(relativePath: String): Boolean {
        val ctx = appContext ?: return false
        if (!hasVaultAccess(ctx)) return false
        return findSafFile(ctx, relativePath)?.isFile == true
    }

    fun ensureCanonicalSafDirectories() {
        val ctx = appContext ?: return
        if (!hasVaultAccess(ctx)) return
        for (dirPath in CANONICAL_SAF_DIRS) {
            val segments = normalizeRelativeSegments(dirPath) ?: continue
            runCatching { resolveOrCreateDir(ctx, segments) }
                .onFailure { err ->
                    Log.w(TAG, "Could not create SAF dir '$dirPath': ${err.message}")
                }
        }
    }

    /**
     * Hydrates text/state files from the persisted SAF folder into [localRoot] directly
     * without echoing writes back to SAF. When [cleanMirrorFirst] is true, removes all prior
     * workspace files from [localRoot] (preserving any model files) before hydrating.
     */
    fun syncFromSafToLocal(localRoot: File, cleanMirrorFirst: Boolean = false) {
        val ctx = appContext ?: return
        val treeUri = _persistedTreeUri.value ?: return
        if (!isUriPermissionPersisted(ctx, treeUri)) return
        val rootDoc = runCatching { DocumentFile.fromTreeUri(ctx, treeUri) }.getOrNull() ?: return
        runCatching {
            if (cleanMirrorFirst) {
                clearVaultMirrorPreservingModels(localRoot)
            }
            localRoot.mkdirs()
            syncDirRecursive(ctx, rootDoc, localRoot, "", depth = 0)
        }.onFailure { err ->
            Log.w(TAG, "syncFromSafToLocal failed: ${err.message}")
        }
    }

    private fun syncDirRecursive(
        ctx: Context,
        dirDoc: DocumentFile,
        localRoot: File,
        relPrefix: String,
        depth: Int
    ) {
        if (depth > MAX_SYNC_DEPTH) return
        val children = runCatching { dirDoc.listFiles() }.getOrNull() ?: return
        for (child in children) {
            val name = child.name?.takeIf { it.isNotBlank() } ?: continue
            if (name == "." || name == ".." || name.contains("..") ||
                name.contains('/') || name.contains('\\') || name.contains('\u0000')
            ) {
                continue
            }
            if (name.startsWith(".") && name != ".artifacts") continue
            if (name.endsWith(".tmp", true) || name.endsWith(".bak", true) || name.contains(".sync-conflict-", true)) {
                continue
            }
            val childRel = if (relPrefix.isEmpty()) name else "$relPrefix/$name"
            if (child.isDirectory) {
                if (name.equals("Models", ignoreCase = true) || name.equals("99_Archive", ignoreCase = true)) {
                    continue
                }
                val localSub = VaultFileStore.resolveWithinRoot(localRoot, childRel) ?: continue
                dirUriCache[childRel] = child
                if (!localSub.exists()) localSub.mkdirs()
                syncDirRecursive(ctx, child, localRoot, childRel, depth + 1)
            } else if (child.isFile) {
                val ext = name.substringAfterLast('.', "").lowercase(Locale.US)
                if (ext !in SYNC_TEXT_EXTENSIONS) continue
                val size = child.length()
                if (size > MAX_SYNC_FILE_BYTES) continue
                val targetFile = VaultFileStore.resolveWithinRoot(localRoot, childRel) ?: continue
                runCatching {
                    ctx.contentResolver.openInputStream(child.uri)?.use { input ->
                        val bytes = input.readBytes()
                        writeLocalMirrorAtomically(targetFile, bytes)
                    }
                }.onFailure { err ->
                    Log.w(TAG, "Skipping SAF file sync for $childRel: ${err.message}")
                }
            }
        }
    }

    private fun writeLocalMirrorAtomically(file: File, bytes: ByteArray) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, ".${file.name}.tmp")
        FileOutputStream(tmp).use { fos ->
            fos.write(bytes)
            fos.flush()
            runCatching { fos.fd.sync() }
        }
        if (!tmp.renameTo(file)) {
            FileOutputStream(file).use { fos ->
                fos.write(bytes)
                fos.flush()
                runCatching { fos.fd.sync() }
            }
            runCatching { tmp.delete() }
        }
    }

    private fun findSafFile(ctx: Context, relativePath: String): DocumentFile? {
        val treeUri = _persistedTreeUri.value ?: return null
        val segments = normalizeRelativeSegments(relativePath) ?: return null
        val rootDoc = runCatching { DocumentFile.fromTreeUri(ctx, treeUri) }.getOrNull() ?: return null
        var current = rootDoc
        var pathAcc = ""
        for (i in 0 until segments.lastIndex) {
            val seg = segments[i]
            pathAcc = if (pathAcc.isEmpty()) seg else "$pathAcc/$seg"
            val cached = dirUriCache[pathAcc]
            val next = if (cached != null && cached.exists() && cached.isDirectory) {
                cached
            } else {
                val found = runCatching { current.findFile(seg) }.getOrNull()
                if (found != null && found.isDirectory) {
                    dirUriCache[pathAcc] = found
                    found
                } else {
                    return null
                }
            }
            current = next
        }
        return runCatching { current.findFile(segments.last()) }.getOrNull()
    }

    private fun resolveOrCreateDir(ctx: Context, dirSegments: List<String>): DocumentFile? {
        val treeUri = _persistedTreeUri.value ?: return null
        val rootDoc = runCatching { DocumentFile.fromTreeUri(ctx, treeUri) }.getOrNull() ?: return null
        if (dirSegments.isEmpty()) return rootDoc

        var current = rootDoc
        var pathAcc = ""
        for (seg in dirSegments) {
            pathAcc = if (pathAcc.isEmpty()) seg else "$pathAcc/$seg"
            val cached = dirUriCache[pathAcc]
            val next = if (cached != null && cached.exists() && cached.isDirectory) {
                cached
            } else {
                val existing = runCatching { current.findFile(seg) }.getOrNull()
                val resolved = when {
                    existing != null && existing.isDirectory -> existing
                    seg.startsWith(".") -> runCatching { current.createDirectory(seg) }.getOrNull()
                    else -> runCatching { current.createDirectory(seg) }.getOrNull()
                } ?: return null
                dirUriCache[pathAcc] = resolved
                resolved
            }
            current = next
        }
        return current
    }

    private fun normalizeRelativeSegments(relativePath: String): List<String>? {
        val trimmed = relativePath.trim().replace('\\', '/').trimStart('/')
        if (trimmed.isEmpty() || trimmed.indexOf('\u0000') >= 0) return null
        val segments = trimmed.split('/').filter { it.isNotEmpty() && it != "." }
        if (segments.isEmpty() || segments.any { it == ".." }) return null
        return segments
    }

    private fun isUriPermissionPersisted(ctx: Context, uri: Uri): Boolean =
        runCatching {
            ctx.contentResolver.persistedUriPermissions.any { perm ->
                perm.uri == uri && perm.isReadPermission && perm.isWritePermission
            }
        }.getOrDefault(false)

    private fun fallbackDisplayName(uri: Uri): String =
        uri.lastPathSegment
            ?.substringAfterLast(':')
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }
            ?: "Selected Folder"
}
