package com.example.mark2.ui.dashboard

import android.content.Context
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.LocalModelImportState
import com.example.mark2.llm.LocalModelSlotKind
import com.example.mark2.llm.ModelCatalogItem
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.llm.ModelDownloadStatus
import com.example.mark2.llm.ModelSlot
import com.example.mark2.llm.ModelStorageBackend
import com.example.mark2.llm.ModelStorageManager
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun isCoreBundleSlot(slot: ModelSlot): Boolean =
    slot == ModelSlot.DEEP_CHAT || slot == ModelSlot.EMBEDDING

/**
 * Advanced & Diagnostics file details and manual download controls for Mark-X's locked-in pair:
 * Gemma 4 E4B + EmbeddingGemma (no user-facing model picker or variant dropdown).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelDownloadSection(
    repository: VaultRepository,
    isPreviewMode: Boolean = false,
    onModelInstalled: (() -> Unit)? = null
) {
    val context = LocalContext.current
    val colors = LocalMarkColors.current
    val scope = rememberCoroutineScope()

    val catalog by ModelDownloadManager.catalog.collectAsState()
    val downloads by ModelDownloadManager.downloads.collectAsState()
    val isRefreshing by ModelDownloadManager.isRefreshingCatalog.collectAsState()
    val refreshError by ModelDownloadManager.catalogRefreshError.collectAsState()
    val localImportState by ModelDownloadManager.localImportState.collectAsState()
    val preferences by repository.preferences.collectAsState()
    var freeBytes by remember { mutableLongStateOf(-1L) }
    var preflightError by remember { mutableStateOf("") }
    var meteredWarning by remember { mutableStateOf("") }

    val localImportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = ModelDownloadManager.importLocalModelFromUri(context, uri)
                res.onSuccess { imported ->
                    when (imported.kind) {
                        LocalModelSlotKind.CHAT, LocalModelSlotKind.FAST_CHAT -> {
                            VaultStorageManager.setSelectedChatModelName(context, imported.fileName)
                            Toast.makeText(
                                context,
                                "Loaded ${imported.fileName.substringBeforeLast('.')} from ${imported.displayLocation}",
                                Toast.LENGTH_SHORT
                            ).show()
                            onModelInstalled?.invoke()
                        }
                        LocalModelSlotKind.EMBEDDING -> {
                            repository.setEmbedModel(imported.fileName)
                            LlmEngine.switchEmbeddingModel(imported.fileName, context)
                            Toast.makeText(
                                context,
                                "Embedding model linked from ${imported.displayLocation}",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                        LocalModelSlotKind.VOICE_TTS -> {
                            Toast.makeText(
                                context,
                                "Voice model ready in Voice Studio (${imported.displayLocation})",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    freeBytes = withContext(Dispatchers.IO) { readModelsDirFreeBytes(context) }
                }.onFailure { err ->
                    Toast.makeText(
                        context,
                        err.message ?: "Could not load selected model file",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    val modelsFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            if (VaultStorageManager.persistCustomModelsTreeUri(context, uri)) {
                scope.launch(Dispatchers.IO) {
                    ModelDownloadManager.refreshLocalScanOnly(context)
                    freeBytes = readModelsDirFreeBytes(context)
                    withContext(Dispatchers.Main) {
                        Toast.makeText(context, "Models folder updated", Toast.LENGTH_SHORT).show()
                    }
                }
            } else {
                Toast.makeText(context, "Could not access selected folder", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val notifiedCompleted = remember { mutableMapOf<String, String>() }
    LaunchedEffect(downloads) {
        var anyNewCompletion = false
        downloads.forEach { (slotId, status) ->
            if (status is ModelDownloadStatus.Completed) {
                if (notifiedCompleted[slotId] != status.fileName) {
                    notifiedCompleted[slotId] = status.fileName
                    anyNewCompletion = true
                }
            }
        }
        if (anyNewCompletion) {
            onModelInstalled?.invoke()
        }
    }

    LaunchedEffect(Unit) {
        ModelDownloadManager.refreshCatalog(context)
    }

    val persistedTreeUri by VaultStorageManager.persistedTreeUri.collectAsState()
    val vaultFolderDisplayName by VaultStorageManager.vaultFolderDisplayName.collectAsState()
    val persistedModelsTreeUri by VaultStorageManager.persistedModelsTreeUri.collectAsState()
    val customModelsFolderDisplayName by VaultStorageManager.customModelsFolderDisplayName.collectAsState()
    val activeModelsLocation = VaultStorageManager.resolveActiveModelsLocationLabel(
        vaultTreeUri = persistedTreeUri,
        vaultFolderName = vaultFolderDisplayName,
        customModelsTreeUri = persistedModelsTreeUri,
        customModelsFolderName = customModelsFolderDisplayName
    )
    val hasStorageAccess = persistedTreeUri != null

    LaunchedEffect(catalog) {
        freeBytes = withContext(Dispatchers.IO) { readModelsDirFreeBytes(context) }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                scope.launch(Dispatchers.IO) {
                    ModelDownloadManager.refreshLocalScanOnly(context)
                    freeBytes = readModelsDirFreeBytes(context)
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val offlineBlocked = preferences.offlineHardGate
    val coreCatalog = remember(catalog) { catalog.filter { isCoreBundleSlot(it.slot) } }
    val unifiedBundle = remember(catalog, downloads) {
        ModelDownloadManager.computeUnifiedBundleState(catalog, downloads)
    }

    fun showPreviewToast() {
        Toast.makeText(context, "Preview mode — downloads disabled", Toast.LENGTH_SHORT).show()
    }

    fun ensureReadyToDownload(): Boolean {
        if (isPreviewMode) {
            showPreviewToast()
            return false
        }
        if (offlineBlocked) {
            Toast.makeText(
                context,
                "Offline Hard-Gate is active — disable Local-Only Lock to download models",
                Toast.LENGTH_LONG
            ).show()
            return false
        }
        return true
    }

    fun startUnifiedBundleDownload(allowMetered: Boolean) {
        if (!ensureReadyToDownload()) return
        when (val preflight = ModelDownloadManager.checkBundlePreflight(context, allowMeteredOverride = allowMetered)) {
            is ModelDownloadManager.DownloadPreflightResult.InsufficientStorage -> {
                meteredWarning = ""
                preflightError = preflight.userMessage
            }
            is ModelDownloadManager.DownloadPreflightResult.MeteredNetworkWarning -> {
                preflightError = ""
                meteredWarning = preflight.warningMessage
            }
            is ModelDownloadManager.DownloadPreflightResult.Ready -> {
                preflightError = ""
                meteredWarning = ""
                scope.launch(Dispatchers.IO) {
                    ModelDownloadManager.enqueueRecommendedPack(context)
                }
            }
        }
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        // 1. Storage & Universal Runtime Header Card
        Surface(
            color = colors.glassCard,
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "ON-DEVICE BRAIN FILES",
                            color = colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "Gemma 4 E4B + Universal Embedding",
                            color = colors.inkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }

                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable(enabled = !isRefreshing) {
                                scope.launch {
                                    ModelDownloadManager.refreshCatalog(context, forceNetwork = true)
                                }
                            }
                    ) {
                        Text(
                            text = if (isRefreshing) "..." else "⟳",
                            color = colors.accentCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ModelBadgePill(
                        text = "Universal CPU / GPU",
                        color = colors.accentViolet
                    )
                    if (freeBytes > 0L) {
                        ModelBadgePill(
                            text = "${ModelDownloadManager.formatBytes(freeBytes)} free",
                            color = colors.accentCyan
                        )
                    }
                }

                Text(
                    text = "Models folder: $activeModelsLocation",
                    color = colors.inkMuted,
                    fontSize = 9.5.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    ActionPill(
                        text = "Change Folder",
                        color = colors.accentCyan,
                        onClick = {
                            if (isPreviewMode) showPreviewToast()
                            else modelsFolderPickerLauncher.launch(null)
                        }
                    )
                    if (persistedModelsTreeUri != null) {
                        ActionPill(
                            text = "Use Default",
                            color = colors.inkSecondary,
                            onClick = {
                                if (!isPreviewMode) {
                                    VaultStorageManager.clearCustomModelsTreeUri(context)
                                    scope.launch(Dispatchers.IO) {
                                        ModelDownloadManager.refreshLocalScanOnly(context)
                                        freeBytes = readModelsDirFreeBytes(context)
                                    }
                                }
                            }
                        )
                    }
                }

                if (!hasStorageAccess && !isPreviewMode) {
                    Text(
                        text = "Connect a vault folder in Settings if you want notes mirrored to a custom folder.",
                        color = colors.inkMuted,
                        fontSize = 10.sp
                    )
                }
                if (offlineBlocked) {
                    Text(
                        text = "Local-Only Lock is on — turn it off in Settings to download.",
                        color = colors.accentAmber,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                if (!refreshError.isNullOrBlank() && !offlineBlocked) {
                    Text(
                        text = refreshError.orEmpty(),
                        color = colors.inkMuted,
                        fontSize = 10.sp
                    )
                }

                val importState = localImportState
                val isImporting = importState is LocalModelImportState.Importing
                if (importState is LocalModelImportState.Importing) {
                    val progress = if (importState.totalBytes > 0L) {
                        (importState.copiedBytes.toFloat() / importState.totalBytes.toFloat()).coerceIn(0f, 1f)
                    } else {
                        -1f
                    }
                    Text(
                        text = "Importing ${importState.fileName} • ${
                            if (importState.totalBytes > 0L) {
                                ModelDownloadManager.formatBundleProgress(importState.copiedBytes, importState.totalBytes)
                            } else {
                                ModelDownloadManager.formatBytes(importState.copiedBytes)
                            }
                        }",
                        color = colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (progress >= 0f) {
                        LinearProgressIndicator(
                            progress = { progress },
                            color = colors.accentCyan,
                            trackColor = colors.borderSubtle,
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50))
                        )
                    } else {
                        LinearProgressIndicator(
                            color = colors.accentCyan,
                            trackColor = colors.borderSubtle,
                            modifier = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(50))
                        )
                    }
                } else if (importState is LocalModelImportState.Failed) {
                    Text(
                        text = importState.message,
                        color = colors.accentCoral,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.accentPrimary.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactilePressScale(enabled = !isImporting)
                        .clickable(enabled = !isImporting) {
                            if (isPreviewMode) {
                                showPreviewToast()
                            } else {
                                ModelDownloadManager.clearLocalImportState()
                                localImportLauncher.launch(arrayOf("*/*"))
                            }
                        }
                ) {
                    Text(
                        text = if (isImporting) "Importing model..." else "Already have a .litertlm file? Select from storage",
                        color = colors.inkPrimary,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                    )
                }
            }
        }

        // 2. Unified Bundle Download Trigger & Progress Bar (Gemma 4 E4B + Universal Embedding)
        if (!unifiedBundle.allInstalled) {
            if (unifiedBundle.isActive) {
                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.70f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = if (unifiedBundle.isVerifying && unifiedBundle.progressFraction >= 0.99f) {
                                    "Finishing setup..."
                                } else {
                                    "Downloading Mark's Private Brain"
                                },
                                color = colors.inkPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = ModelDownloadManager.formatBundleProgress(
                                    unifiedBundle.completedBytes,
                                    unifiedBundle.totalExpectedBytes
                                ),
                                color = colors.accentCyan,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { unifiedBundle.progressFraction },
                            color = colors.accentCyan,
                            trackColor = colors.borderSubtle,
                            modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(50))
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ActionPill("Pause", colors.accentAmber) {
                                if (!isPreviewMode) {
                                    scope.launch(Dispatchers.IO) {
                                        ModelDownloadManager.pauseRecommendedPack(context)
                                    }
                                }
                            }
                            ActionPill("Cancel", colors.accentCoral) {
                                if (!isPreviewMode) {
                                    scope.launch(Dispatchers.IO) {
                                        ModelDownloadManager.cancelRecommendedPack(context)
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                if (meteredWarning.isNotBlank()) {
                    Surface(
                        color = colors.accentAmber.copy(alpha = 0.14f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(11.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = meteredWarning,
                                color = colors.accentAmber,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ActionPill("Wait for Wi-Fi", colors.inkSecondary) {
                                    meteredWarning = ""
                                }
                                ActionPill("Download anyway", colors.accentCyan) {
                                    startUnifiedBundleDownload(allowMetered = true)
                                }
                            }
                        }
                    }
                }
                if (preflightError.isNotBlank()) {
                    Text(
                        text = preflightError,
                        color = colors.accentCoral,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                Surface(
                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.accentCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactilePressScale()
                        .clickable { startUnifiedBundleDownload(allowMetered = false) }
                ) {
                    Text(
                        text = if (unifiedBundle.hasPartial) {
                            "Resume Mark's Private Brain (${ModelDownloadManager.formatBundleProgress(unifiedBundle.completedBytes, unifiedBundle.totalExpectedBytes)})"
                        } else {
                            "Download Mark's Private Brain (~${ModelDownloadManager.formatGigabytesCompact(unifiedBundle.totalExpectedBytes)})"
                        },
                        color = colors.accentCyan,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                    )
                }
            }
        }

        // 3. Core Model File Details & Manual Controls
        coreCatalog.forEach { item ->
            val status = downloads[item.slot.id] ?: ModelDownloadStatus.Idle
            ModelCatalogCard(
                item = item,
                status = status,
                onDownloadOrResume = {
                    if (ensureReadyToDownload()) {
                        scope.launch(Dispatchers.IO) {
                            ModelDownloadManager.enqueueDownload(context, item)
                        }
                    }
                },
                onPause = {
                    if (!isPreviewMode) {
                        scope.launch(Dispatchers.IO) {
                            ModelDownloadManager.cancelDownload(context, item.slot, deletePartial = false)
                        }
                    } else {
                        showPreviewToast()
                    }
                },
                onCancel = {
                    if (!isPreviewMode) {
                        scope.launch(Dispatchers.IO) {
                            ModelDownloadManager.cancelDownload(context, item.slot, deletePartial = true)
                        }
                    } else {
                        showPreviewToast()
                    }
                },
                onDelete = {
                    if (!isPreviewMode) {
                        scope.launch(Dispatchers.IO) {
                            ModelDownloadManager.deleteInstalledModel(context, item)
                            withContext(Dispatchers.Main) {
                                onModelInstalled?.invoke()
                            }
                        }
                    } else {
                        showPreviewToast()
                    }
                }
            )
        }

        Text(
            text = "Models save to $activeModelsLocation and stay intact when you switch vault folders.",
            color = colors.inkMuted,
            fontSize = 10.sp,
            lineHeight = 14.sp
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModelCatalogCard(
    item: ModelCatalogItem,
    status: ModelDownloadStatus,
    onDownloadOrResume: () -> Unit,
    onPause: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit
) {
    val colors = LocalMarkColors.current

    val isInstalled = item.isInstalled
    val isActive = status is ModelDownloadStatus.Queued ||
        status is ModelDownloadStatus.Downloading ||
        status is ModelDownloadStatus.Verifying

    val borderColor = when {
        isInstalled -> colors.accentEmerald.copy(alpha = 0.55f)
        isActive -> colors.accentCyan.copy(alpha = 0.70f)
        status is ModelDownloadStatus.Failed -> colors.accentCoral.copy(alpha = 0.65f)
        else -> colors.borderSubtle
    }

    Surface(
        color = colors.glassCard,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = item.slot.title,
                    color = colors.inkPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Text(
                    text = if (isInstalled) {
                        "✓ Installed • ${ModelDownloadManager.formatBytes(item.installedSizeBytes)}"
                    } else {
                        "~${ModelDownloadManager.formatBytes(item.expectedSizeBytes)}"
                    },
                    color = if (isInstalled) colors.accentEmerald else colors.inkSecondary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                if (item.badge.isNotBlank()) {
                    ModelBadgePill(
                        text = item.badge,
                        color = colors.accentViolet
                    )
                }
            }

            Text(
                text = item.fileName,
                color = colors.inkSecondary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (item.reason.isNotBlank()) {
                Text(
                    text = item.reason,
                    color = colors.inkMuted,
                    fontSize = 10.sp,
                    lineHeight = 13.sp
                )
            }

            when (status) {
                is ModelDownloadStatus.Queued -> {
                    LinearProgressIndicator(
                        color = colors.accentCyan,
                        trackColor = colors.borderSubtle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Queued for background download...",
                            color = colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        ActionPill("Cancel", colors.accentCoral, onCancel)
                    }
                }

                is ModelDownloadStatus.Downloading -> {
                    val total = status.totalBytes.coerceAtLeast(item.expectedSizeBytes)
                    val progress = if (total > 0L) {
                        (status.downloadedBytes.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                    } else 0f
                    val pct = (progress * 100f).toInt().coerceIn(0, 100)
                    LinearProgressIndicator(
                        progress = { progress },
                        color = colors.accentCyan,
                        trackColor = colors.borderSubtle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        val speedSuffix = if (status.speedBytesPerSec > 0L) {
                            " • ${ModelDownloadManager.formatBytes(status.speedBytesPerSec)}/s"
                        } else ""
                        Text(
                            text = "${ModelDownloadManager.formatBytes(status.downloadedBytes)} / ${ModelDownloadManager.formatBytes(total)} ($pct%)$speedSuffix",
                            color = colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f).padding(end = 6.dp)
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ActionPill("Pause", colors.accentAmber, onPause)
                            ActionPill("Cancel", colors.accentCoral, onCancel)
                        }
                    }
                }

                is ModelDownloadStatus.Verifying -> {
                    LinearProgressIndicator(
                        color = colors.accentEmerald,
                        trackColor = colors.borderSubtle,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(5.dp)
                            .clip(RoundedCornerShape(4.dp))
                    )
                    Text(
                        text = "Verifying SHA-256 integrity...",
                        color = colors.accentEmerald,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                is ModelDownloadStatus.Failed -> {
                    Text(
                        text = status.message,
                        color = colors.accentCoral,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ActionPill(
                            text = if (status.canResume && item.hasPartialDownload) {
                                "Resume (${ModelDownloadManager.formatBytes(item.partialBytes)})"
                            } else "Retry",
                            color = colors.accentCyan,
                            onClick = onDownloadOrResume
                        )
                        if (item.hasPartialDownload) {
                            ActionPill("Discard", colors.inkMuted, onCancel)
                        }
                    }
                }

                is ModelDownloadStatus.Idle, is ModelDownloadStatus.Completed -> {
                    if (isInstalled) {
                        val isExternalPicked = item.installedHandle?.backend == ModelStorageBackend.EXTERNAL_PICKED_URI
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Saved in ${item.installedLocationLabel}",
                                color = colors.accentEmerald,
                                fontSize = 10.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            )
                            ActionPill(if (isExternalPicked) "Unlink" else "Delete", colors.accentCoral, onDelete)
                        }
                    } else if (item.hasPartialDownload) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Paused • ${ModelDownloadManager.formatBytes(item.partialBytes)} downloaded",
                                color = colors.accentAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.weight(1f).padding(end = 6.dp)
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                ActionPill("Resume", colors.accentCyan, onDownloadOrResume)
                                ActionPill("Discard", colors.inkMuted, onCancel)
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.End
                        ) {
                            ActionPill("⬇ Download", colors.accentCyan, onDownloadOrResume)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModelBadgePill(
    text: String,
    color: Color
) {
    Surface(
        color = color.copy(alpha = 0.14f),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, color.copy(alpha = 0.45f))
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 9.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun ActionPill(
    text: String,
    color: Color,
    onClick: () -> Unit
) {
    Surface(
        color = color.copy(alpha = 0.16f),
        shape = RoundedCornerShape(8.dp),
        border = BorderStroke(1.dp, color.copy(alpha = 0.65f)),
        modifier = Modifier
            .tactilePressScale()
            .clickable { onClick() }
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 10.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
        )
    }
}

private fun readModelsDirFreeBytes(context: Context): Long =
    ModelStorageManager.readExternalAvailableBytes(context)
