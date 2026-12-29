package com.example.mark2.ui.dashboard

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.domain.MarkStation
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.LocalModelImportState
import com.example.mark2.llm.LocalModelSlotKind
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.llm.ModelEngineState
import com.example.mark2.llm.ModelSlot
import com.example.mark2.llm.StoredModelHandle
import com.example.mark2.ui.components.MarkGlassCard
import com.example.mark2.ui.components.MarkTactileButton
import com.example.mark2.ui.components.MarkTactileButtonVariant
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkAnimatedSkyBackdrop
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkHeroEmblem
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private enum class BrainSubView {
    MAIN,
    MANAGE_MODEL
}

/**
 * Dedicated full-screen "Mark's Brain" destination opened by tapping Mark's avatar.
 * Centralizes on-device model status, human-readable model management, Mark's Voice,
 * spoken in-app captions, and Schedule Source controls cleanly outside Settings.
 */
@Composable
fun MarksBrainScreen(
    repository: VaultRepository,
    preferences: MarkPreferences,
    onOpenVoiceStudio: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val colors = LocalMarkColors.current
    val reducedMotion = rememberReducedMotionEnabled()

    var subView by remember { mutableStateOf(BrainSubView.MAIN) }

    val engineState by LlmEngine.engineState.collectAsState()
    val engineErrorMessage by LlmEngine.engineErrorMessage.collectAsState()
    val activeChatModelName by LlmEngine.activeChatModelName.collectAsState()
    val selectedChatModelName by VaultStorageManager.selectedChatModelName.collectAsState()

    val catalog by ModelDownloadManager.catalog.collectAsState()
    val downloads by ModelDownloadManager.downloads.collectAsState()
    val localImportState by ModelDownloadManager.localImportState.collectAsState()

    val persistedTreeUri by VaultStorageManager.persistedTreeUri.collectAsState()
    val folderDisplayName by VaultStorageManager.vaultFolderDisplayName.collectAsState()
    val persistedModelsTreeUri by VaultStorageManager.persistedModelsTreeUri.collectAsState()
    val customModelsFolderDisplayName by VaultStorageManager.customModelsFolderDisplayName.collectAsState()

    val activeModelsLocation = VaultStorageManager.resolveActiveModelsLocationLabel(
        vaultTreeUri = persistedTreeUri,
        vaultFolderName = folderDisplayName,
        customModelsTreeUri = persistedModelsTreeUri,
        customModelsFolderName = customModelsFolderDisplayName
    )

    var installedChatModels by remember { mutableStateOf<List<StoredModelHandle>>(emptyList()) }
    var preflightError by remember { mutableStateOf("") }

    val unifiedBundle = remember(catalog, downloads) {
        ModelDownloadManager.computeUnifiedBundleState(catalog = catalog, downloads = downloads)
    }

    val effectiveChatFileName = selectedChatModelName?.takeIf { it.isNotBlank() } ?: activeChatModelName
    val activeHandle = remember(installedChatModels, effectiveChatFileName) {
        installedChatModels.firstOrNull { it.fileName.equals(effectiveChatFileName, ignoreCase = true) }
            ?: installedChatModels.firstOrNull()
    }
    val voiceModelItem = remember(catalog) { catalog.firstOrNull { it.slot == ModelSlot.VOICE_TTS } }

    LaunchedEffect(Unit, catalog, localImportState, persistedTreeUri, persistedModelsTreeUri) {
        withContext(Dispatchers.IO) {
            ModelDownloadManager.refreshLocalScanOnly(context)
            installedChatModels = ModelDownloadManager.listInstalledLocalChatModels(context)
        }
    }

    val modelFilePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = ModelDownloadManager.importLocalModelFromUri(context, uri)
                res.onSuccess { imported ->
                    installedChatModels = withContext(Dispatchers.IO) {
                        ModelDownloadManager.listInstalledLocalChatModels(context)
                    }
                    val friendly = ModelDownloadManager.formatHumanModelName(imported.fileName)
                    when (imported.kind) {
                        LocalModelSlotKind.CHAT, LocalModelSlotKind.FAST_CHAT -> {
                            VaultStorageManager.setSelectedChatModelName(context, imported.fileName)
                            Toast.makeText(context, "Loading $friendly…", Toast.LENGTH_SHORT).show()
                            launch(Dispatchers.IO) {
                                LlmEngine.loadModels(
                                    context = context,
                                    chatModelName = imported.fileName,
                                    embedModelName = preferences.embedModel,
                                    forceReload = true
                                )
                            }
                        }
                        LocalModelSlotKind.EMBEDDING -> {
                            repository.setEmbedModel(imported.fileName)
                            LlmEngine.switchEmbeddingModel(imported.fileName, context)
                            Toast.makeText(context, "Memory Indexer updated", Toast.LENGTH_SHORT).show()
                        }
                        LocalModelSlotKind.VOICE_TTS -> {
                            repository.setTtsModelName(imported.fileName)
                            repository.setTtsVoiceId(MarkVoiceEngine.resolveEffectiveVoiceId(preferences.ttsVoiceId))
                            MarkVoiceEngine.initialize(context, imported.fileName)
                            Toast.makeText(context, "Mark's Voice ready", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.onFailure { err ->
                    Toast.makeText(
                        context,
                        err.message ?: "Couldn't open that model file.",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
    }

    val modelsFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            if (VaultStorageManager.persistCustomModelsTreeUri(context, uri)) {
                scope.launch(Dispatchers.IO) {
                    ModelDownloadManager.refreshLocalScanOnly(context)
                    val refreshed = ModelDownloadManager.listInstalledLocalChatModels(context)
                    withContext(Dispatchers.Main) {
                        installedChatModels = refreshed
                        Toast.makeText(context, "Models folder updated", Toast.LENGTH_SHORT).show()
                    }
                    refreshed.firstOrNull()?.let { found ->
                        VaultStorageManager.setSelectedChatModelName(context, found.fileName)
                        LlmEngine.loadModels(
                            context = context,
                            chatModelName = found.fileName,
                            embedModelName = preferences.embedModel,
                            forceReload = true
                        )
                    }
                }
            } else {
                Toast.makeText(context, "Couldn't access that folder.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun startBundleDownload() {
        when (val preflight = ModelDownloadManager.checkBundlePreflight(context, allowMeteredOverride = true)) {
            is ModelDownloadManager.DownloadPreflightResult.InsufficientStorage -> {
                preflightError = preflight.userMessage
            }
            is ModelDownloadManager.DownloadPreflightResult.Ready,
            is ModelDownloadManager.DownloadPreflightResult.MeteredNetworkWarning -> {
                preflightError = ""
                repository.setTtsVoiceId(MarkVoiceEngine.resolveEffectiveVoiceId(preferences.ttsVoiceId))
                scope.launch(Dispatchers.IO) {
                    ModelDownloadManager.enqueueRecommendedPack(context)
                }
            }
        }
    }

    BackHandler {
        if (subView != BrainSubView.MAIN) subView = BrainSubView.MAIN
        else onDismiss()
    }

    Box(modifier = Modifier.fillMaxSize()) {
        MarkAnimatedSkyBackdrop(
            skyProgress = 0.14f,
            colors = colors,
            modifier = Modifier.fillMaxSize()
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // Standard Top App Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(56.dp)
                    .padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Surface(
                    color = colors.glassCard.copy(alpha = 0.72f),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier
                        .size(38.dp)
                        .tactilePressScale()
                        .semantics {
                            contentDescription = "Back"
                            role = Role.Button
                        }
                        .clickable {
                            if (subView != BrainSubView.MAIN) subView = BrainSubView.MAIN
                            else onDismiss()
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = MarkIcons.ArrowBack,
                            contentDescription = null,
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
                Text(
                    text = if (subView == BrainSubView.MAIN) "Mark's Brain" else "Manage Model",
                    color = colors.inkPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            AnimatedContent(
                targetState = subView,
                transitionSpec = {
                    if (reducedMotion) fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                    else fadeIn(tween(240, easing = FastOutSlowInEasing)) togetherWith
                        fadeOut(tween(160, easing = FastOutSlowInEasing))
                },
                label = "marks_brain_subview",
                modifier = Modifier.weight(1f).fillMaxWidth()
            ) { viewMode ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    if (viewMode == BrainSubView.MAIN) {
                        val humanActiveName = ModelDownloadManager.formatHumanModelName(effectiveChatFileName)
                        val statusShort = when {
                            unifiedBundle.isActive -> "Downloading ${(unifiedBundle.progressFraction * 100).toInt()}%"
                            engineState == ModelEngineState.READY -> "Ready"
                            engineState == ModelEngineState.WARMING_UP -> "Waking up"
                            engineState == ModelEngineState.ERROR -> "Error"
                            else -> "Not set up"
                        }
                        val statusColor = when {
                            unifiedBundle.isActive -> colors.accentCyan
                            engineState == ModelEngineState.READY -> colors.accentEmerald
                            engineState == ModelEngineState.WARMING_UP -> colors.accentCyan
                            engineState == ModelEngineState.ERROR -> colors.accentCoral
                            else -> colors.accentAmber
                        }

                        // 1. Live Status Header Card
                        MarkGlassCard(
                            cornerRadius = 20.dp,
                            contentPadding = PaddingValues(18.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    MarkHeroEmblem(
                                        modifier = Modifier.size(54.dp),
                                        isThinking = engineState == ModelEngineState.WARMING_UP || unifiedBundle.isActive,
                                        contentDescription = "Mark"
                                    )
                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Surface(
                                                color = statusColor.copy(alpha = 0.16f),
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, statusColor.copy(alpha = 0.45f))
                                            ) {
                                                Text(
                                                    text = statusShort,
                                                    color = statusColor,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                                )
                                            }
                                            if (engineState == ModelEngineState.WARMING_UP && !unifiedBundle.isActive) {
                                                CircularProgressIndicator(
                                                    strokeWidth = 1.8.dp,
                                                    color = colors.accentCyan,
                                                    modifier = Modifier.size(13.dp)
                                                )
                                            }
                                        }
                                        Text(
                                            text = when {
                                                unifiedBundle.isActive ->
                                                    ModelDownloadManager.formatBundleProgress(
                                                        unifiedBundle.completedBytes,
                                                        unifiedBundle.totalExpectedBytes
                                                    )
                                                engineState == ModelEngineState.READY ->
                                                    "$humanActiveName · Running on-device"
                                                engineState == ModelEngineState.WARMING_UP ->
                                                    "Preparing $humanActiveName on-device…"
                                                engineState == ModelEngineState.ERROR ->
                                                    engineErrorMessage ?: "Mark couldn't wake up on-device."
                                                else ->
                                                    "Download Mark's brain to chat offline."
                                            },
                                            color = colors.inkSecondary,
                                            fontSize = 13.sp,
                                            lineHeight = 18.sp
                                        )
                                    }
                                }

                                if (unifiedBundle.isActive) {
                                    LinearProgressIndicator(
                                        progress = { unifiedBundle.progressFraction.coerceIn(0f, 1f) },
                                        color = colors.accentCyan,
                                        trackColor = colors.borderSubtle,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(50))
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Surface(
                                            color = colors.glassRow,
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, colors.borderSubtle),
                                            modifier = Modifier.clickable {
                                                scope.launch(Dispatchers.IO) {
                                                    ModelDownloadManager.pauseRecommendedPack(context)
                                                }
                                            }
                                        ) {
                                            Text(
                                                "Pause",
                                                color = colors.inkPrimary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                            )
                                        }
                                        Surface(
                                            color = colors.accentCoral.copy(alpha = 0.14f),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.45f)),
                                            modifier = Modifier.clickable {
                                                scope.launch(Dispatchers.IO) {
                                                    ModelDownloadManager.cancelRecommendedPack(context)
                                                }
                                            }
                                        ) {
                                            Text(
                                                "Cancel",
                                                color = colors.accentCoral,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                                            )
                                        }
                                    }
                                } else if (engineState == ModelEngineState.ERROR) {
                                    MarkTactileButton(
                                        onClick = {
                                            scope.launch(Dispatchers.IO) {
                                                LlmEngine.retryLoadModels(context)
                                            }
                                        },
                                        variant = MarkTactileButtonVariant.PRIMARY,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Retry", color = Color.White, fontWeight = FontWeight.Bold)
                                    }
                                } else if (engineState == ModelEngineState.NO_MODEL_INSTALLED) {
                                    MarkTactileButton(
                                        onClick = { startBundleDownload() },
                                        variant = MarkTactileButtonVariant.PRIMARY,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Download Mark's Brain", color = Color.White, fontWeight = FontWeight.Bold)
                                    }
                                }
                            }
                        }

                        // 2. Active Brain Card + Manage Model >
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BrainGroupLabel("ACTIVE BRAIN")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            Text(
                                                text = humanActiveName,
                                                color = colors.inkPrimary,
                                                fontSize = 16.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                            Text(
                                                text = ModelDownloadManager.formatModelSizeAndStatus(
                                                    sizeBytes = activeHandle?.sizeBytes ?: 0L,
                                                    statusLabel = statusShort
                                                ),
                                                color = colors.inkMuted,
                                                fontSize = 12.5.sp
                                            )
                                        }
                                        Surface(
                                            color = statusColor.copy(alpha = 0.14f),
                                            shape = CircleShape,
                                            modifier = Modifier.size(10.dp)
                                        ) {}
                                    }
                                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { subView = BrainSubView.MANAGE_MODEL }
                                            .padding(vertical = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Manage Model",
                                            color = colors.inkPrimary,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.inkMuted,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // 3. Mark's Voice (quick voice picker + spoken in-app captions toggle)
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BrainGroupLabel("MARK'S VOICE")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = if (voiceModelItem?.isInstalled == true) "Mark's Voice · Ready" else "Mark's Voice · Using phone voice",
                                            color = colors.inkMuted,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        if (voiceModelItem != null && !voiceModelItem.isInstalled) {
                                            Text(
                                                text = "Download",
                                                color = MarkBrandPalette.BrandOrange,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.clickable {
                                                    scope.launch(Dispatchers.IO) {
                                                        ModelDownloadManager.enqueueDownload(context, voiceModelItem)
                                                    }
                                                }
                                            )
                                        }
                                    }

                                    FlowRow(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        val currentVoiceId = MarkVoiceEngine.resolveEffectiveVoiceId(preferences.ttsVoiceId)
                                        MarkVoiceEngine.ONBOARDING_VOICE_PRESETS.forEach { preset ->
                                            val isSelected = currentVoiceId == preset.id
                                            Surface(
                                                color = if (isSelected) MarkBrandPalette.BrandOrange else colors.glassRow,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isSelected) MarkBrandPalette.BrandOrange else colors.borderSubtle
                                                ),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable {
                                                        repository.setTtsVoiceId(preset.id)
                                                        MarkVoiceEngine.initialize(context, preferences.ttsModelName)
                                                        MarkVoiceEngine.speakImmediate(
                                                            text = MarkVoiceEngine.ONBOARDING_VOICE_SAMPLE_LINE,
                                                            station = MarkStation.MAIN,
                                                            preferences = preferences.copy(ttsVoiceId = preset.id)
                                                        )
                                                    }
                                            ) {
                                                Text(
                                                    text = preset.displayName,
                                                    color = if (isSelected) Color.White else colors.inkPrimary,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                                                )
                                            }
                                        }
                                    }

                                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)

                                    BrainSwitchRow(
                                        title = "Speak replies aloud",
                                        subtitle = "Read chat answers out loud automatically",
                                        checked = preferences.voiceOutputEnabled,
                                        onCheckedChange = { repository.setVoiceOutputEnabled(it) }
                                    )

                                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)

                                    BrainSwitchRow(
                                        title = "Spoken in-app captions",
                                        subtitle = "Speak foreground alert captions when unmuted",
                                        checked = preferences.spokenInAppCaptions,
                                        onCheckedChange = { repository.setSpokenInAppCaptions(it) }
                                    )

                                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)

                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { onOpenVoiceStudio() }
                                            .padding(vertical = 2.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Browse all 54 voices",
                                            color = colors.inkPrimary,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Icon(
                                            imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                            contentDescription = null,
                                            tint = colors.inkMuted,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    }
                                }
                            }
                        }

                        // 4. Schedule Source Toggle
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BrainGroupLabel("SCHEDULE SOURCE")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        val useFile = preferences.useWorkScheduleFile
                                        listOf(
                                            false to "Calendar App",
                                            true to "work_schedule.md"
                                        ).forEach { (isFileMode, label) ->
                                            val selected = useFile == isFileMode
                                            Surface(
                                                color = if (selected) MarkBrandPalette.BrandOrange else colors.glassRow,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (selected) MarkBrandPalette.BrandOrange else colors.borderSubtle
                                                ),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .tactilePressScale()
                                                    .clickable {
                                                        repository.setUseWorkScheduleFile(isFileMode)
                                                    }
                                            ) {
                                                Text(
                                                    text = label,
                                                    color = if (selected) Color.White else colors.inkPrimary,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    textAlign = TextAlign.Center,
                                                    maxLines = 1,
                                                    modifier = Modifier.padding(vertical = 10.dp)
                                                )
                                            }
                                        }
                                    }
                                    Text(
                                        text = if (preferences.useWorkScheduleFile) {
                                            "Reading your weekly rhythm from work_schedule.md."
                                        } else {
                                            "Reading your schedule directly from your synced Calendar app."
                                        },
                                        color = colors.inkMuted,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        }
                    } else {
                        // =========================================================
                        // MANAGE MODEL SUB-VIEW (Human-readable names only)
                        // =========================================================
                        if (preflightError.isNotBlank()) {
                            Surface(
                                color = colors.accentCoral.copy(alpha = 0.14f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.48f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = preflightError,
                                    color = colors.accentCoral,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(12.dp)
                                )
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BrainGroupLabel("INSTALLED MODELS")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                if (installedChatModels.isEmpty()) {
                                    Text(
                                        text = "No conversation models found yet.",
                                        color = colors.inkMuted,
                                        fontSize = 13.sp,
                                        modifier = Modifier.padding(4.dp)
                                    )
                                } else {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        installedChatModels.forEachIndexed { idx, handle ->
                                            val isSelected = handle.fileName.equals(effectiveChatFileName, ignoreCase = true)
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        VaultStorageManager.setSelectedChatModelName(context, handle.fileName)
                                                        Toast.makeText(
                                                            context,
                                                            "Switching to ${ModelDownloadManager.formatHumanModelName(handle.fileName)}…",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                        scope.launch(Dispatchers.IO) {
                                                            LlmEngine.loadModels(
                                                                context = context,
                                                                chatModelName = handle.fileName,
                                                                embedModelName = preferences.embedModel,
                                                                forceReload = true
                                                            )
                                                        }
                                                    }
                                                    .padding(vertical = 4.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                                                    Text(
                                                        text = ModelDownloadManager.formatHumanModelName(handle.fileName),
                                                        color = colors.inkPrimary,
                                                        fontSize = 14.5.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    Text(
                                                        text = "${ModelDownloadManager.formatGigabytesCompact(handle.sizeBytes)} · ${handle.displayLocation}",
                                                        color = colors.inkMuted,
                                                        fontSize = 11.5.sp,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                }
                                                Surface(
                                                    color = if (isSelected) MarkBrandPalette.BrandOrange else colors.glassRow,
                                                    shape = RoundedCornerShape(50),
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (isSelected) MarkBrandPalette.BrandOrange else colors.borderSubtle
                                                    )
                                                ) {
                                                    Text(
                                                        text = if (isSelected) "Active" else "Use",
                                                        color = if (isSelected) Color.White else colors.inkPrimary,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                            if (idx < installedChatModels.lastIndex) {
                                                HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BrainGroupLabel("MODELS FOLDER")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Text(
                                        text = activeModelsLocation,
                                        color = colors.inkPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Surface(
                                            color = colors.glassRow,
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, colors.borderSubtle),
                                            modifier = Modifier.clickable { modelsFolderLauncher.launch(null) }
                                        ) {
                                            Text(
                                                "Change Folder",
                                                color = colors.inkPrimary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                            )
                                        }
                                        if (persistedModelsTreeUri != null) {
                                            Surface(
                                                color = Color.Transparent,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.clickable {
                                                    VaultStorageManager.clearCustomModelsTreeUri(context)
                                                    scope.launch(Dispatchers.IO) {
                                                        ModelDownloadManager.refreshLocalScanOnly(context)
                                                        val refreshed = ModelDownloadManager.listInstalledLocalChatModels(context)
                                                        withContext(Dispatchers.Main) {
                                                            installedChatModels = refreshed
                                                        }
                                                    }
                                                }
                                            ) {
                                                Text(
                                                    "Reset",
                                                    color = colors.inkMuted,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)
                                    MarkTactileButton(
                                        onClick = {
                                            ModelDownloadManager.clearLocalImportState()
                                            modelFilePickerLauncher.launch(arrayOf("*/*"))
                                        },
                                        enabled = localImportState !is LocalModelImportState.Importing,
                                        variant = MarkTactileButtonVariant.SECONDARY,
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text(
                                            text = if (localImportState is LocalModelImportState.Importing) "Importing model…" else "Pick model from storage",
                                            color = colors.inkPrimary,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            BrainGroupLabel("STARTER PACKAGE")
                            MarkGlassCard(
                                cornerRadius = 18.dp,
                                contentPadding = PaddingValues(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    listOf(
                                        ModelSlot.DEEP_CHAT to "Gemma 4 E4B",
                                        ModelSlot.EMBEDDING to "Memory Indexer",
                                        ModelSlot.VOICE_TTS to "Mark's Voice"
                                    ).forEach { (slot, label) ->
                                        val item = catalog.firstOrNull { it.slot == slot }
                                        val isReady = item?.isInstalled == true
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = label,
                                                color = colors.inkPrimary,
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold
                                            )
                                            Text(
                                                text = ModelDownloadManager.formatModelSizeAndStatus(
                                                    sizeBytes = item?.installedSizeBytes?.takeIf { it > 0L }
                                                        ?: item?.expectedSizeBytes
                                                        ?: slot.fallbackSizeBytes,
                                                    statusLabel = if (isReady) "Ready" else "Missing"
                                                ),
                                                color = if (isReady) colors.accentEmerald else colors.inkMuted,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }

                                    if (!unifiedBundle.allInstalled && !unifiedBundle.isActive) {
                                        MarkTactileButton(
                                            onClick = { startBundleDownload() },
                                            variant = MarkTactileButtonVariant.PRIMARY,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Download Missing Models", color = Color.White, fontWeight = FontWeight.Bold)
                                        }
                                    } else if (unifiedBundle.allInstalled) {
                                        MarkTactileButton(
                                            onClick = {
                                                scope.launch(Dispatchers.IO) {
                                                    LlmEngine.retryLoadModels(context)
                                                }
                                            },
                                            variant = MarkTactileButtonVariant.SECONDARY,
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Verify & Reload", color = colors.inkPrimary, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun BrainGroupLabel(text: String) {
    val colors = LocalMarkColors.current
    Text(
        text = text,
        color = colors.inkMuted,
        fontSize = 10.5.sp,
        fontWeight = FontWeight.ExtraBold,
        letterSpacing = 1.0.sp,
        modifier = Modifier.padding(horizontal = 4.dp)
    )
}

@Composable
private fun BrainSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    val colors = LocalMarkColors.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
            Text(
                text = title,
                color = colors.inkPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = subtitle,
                color = colors.inkMuted,
                fontSize = 11.5.sp
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = Color.White,
                checkedTrackColor = MarkBrandPalette.BrandOrange
            )
        )
    }
}
