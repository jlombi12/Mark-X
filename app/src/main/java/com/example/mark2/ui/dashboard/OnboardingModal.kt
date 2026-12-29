package com.example.mark2.ui.dashboard

import android.Manifest
import android.content.pm.PackageManager
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.AndroidCalendarBridge
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.RecurringShiftCandidate
import com.example.mark2.data.VaultFolderSelectionResult
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.domain.OnboardingConversationParser
import com.example.mark2.domain.OnboardingGoalClassifier
import com.example.mark2.domain.OnboardingGoalKind
import com.example.mark2.domain.OnboardingSlideToolDispatcher
import com.example.mark2.domain.OnboardingSlideToolKind
import com.example.mark2.domain.TemporalCompass
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.LocalModelImportState
import com.example.mark2.llm.LocalModelSlotKind
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.llm.ModelDownloadConfig
import com.example.mark2.llm.ModelDownloadManager
import com.example.mark2.llm.ModelEngineState
import com.example.mark2.llm.ModelSlot
import com.example.mark2.ui.components.MarkGlassCard
import com.example.mark2.ui.components.MarkTactileButton
import com.example.mark2.ui.components.MarkTactileButtonVariant
import com.example.mark2.ui.theme.LocalHazeState
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.LocalQualityMode
import com.example.mark2.ui.theme.MarkAnimatedSkyBackdrop
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.sin

private enum class OnboardingEditorialSlide {
    NAME,
    WORK,
    CALENDAR_SHIFTS,
    HABITS,
    GOALS,
    CHORES,
    LOCATION_SPOT,
}

private sealed class SlideVisualState {
    data object Input : SlideVisualState()
    data object Processing : SlideVisualState()
    data class Saved(val fileName: String) : SlideVisualState()
}

private val STARTER_HABIT_CARDS = listOf(
    "Walk" to "Short daily movement",
    "Read" to "Ten quiet minutes",
    "Stretch" to "Reset posture & mobility",
    "Workout" to "Strength or cardio session",
    "Hydrate" to "Steady water check-in",
    "Journal" to "Capture quick reflections",
    "Meditate" to "Calm breathing break"
)

private val STARTER_GOAL_CARDS = listOf(
    "Make more money" to "Pillar · Finances",
    "Learn new things" to "Pillar · Learning & Growth",
    "Do more in my free time" to "Pillar · Free Time & Hobbies",
    "Get a new job" to "Project · Career move"
)

private val STARTER_CHORE_CARDS = listOf(
    "Laundry" to "Wash & put away",
    "Dishes" to "Reset the sink",
    "Vacuum" to "Quick floor sweep",
    "Take out trash" to "Bins & recycling",
    "Clean kitchen" to "Wipe counters & stove",
    "Water plants" to "Keep greens healthy",
    "Grocery run" to "Weekly essentials"
)

private val PREVIEW_SHIFT_CANDIDATES = listOf(
    RecurringShiftCandidate("Work Shift", 1L, "Work Calendar", 14),
    RecurringShiftCandidate("Team Standup", 1L, "Work Calendar", 10),
    RecurringShiftCandidate("Evening Service", 2L, "Schedule", 8)
)

private data class ExplainerSlide(
    val index: Int,
    val caption: String,
)

private val BOOT_EXPLAINER_SLIDES = listOf(
    ExplainerSlide(0, "Tracks your schedule & protects your off-time"),
    ExplainerSlide(1, "Paces chores and tasks across your week"),
    ExplainerSlide(2, "Keeps daily habits calm and consistent"),
    ExplainerSlide(3, "Organizes lists cleanly by place or store"),
    ExplainerSlide(4, "Saves recipes and pulls meal ideas together"),
    ExplainerSlide(5, "Files quick thoughts where you'll find them"),
    ExplainerSlide(6, "Turns big goals into clear next steps")
)

/**
 * Calm 5-step first-launch walkthrough ("The First-Minute Hook"):
 * 1. Meet Mark (powered off / sleeping faithful `mark_main_icon` trapezoidal turret)
 * 2. Mark Needs a Place to Operate (private SAF folder setup)
 * 3. Give Mark His Brain (unified one-time human-readable download incl. Mark's Voice)
 * 4. Booting Up (faithful Canvas turret animation + auto-advance when Ready)
 * 5. Introduce Yourself (7 full-screen editorial slides + stateless 1-tool-per-slide Gemma 4 calls)
 */
@Composable
fun OnboardingModal(
    repository: VaultRepository,
    isPreviewMode: Boolean = false,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val view = LocalView.current
    val colors = LocalMarkColors.current
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotionEnabled()
    val onboardingHazeState = rememberHazeState()

    val preferences by repository.preferences.collectAsState()
    val isQualityMode = preferences.powerMode == "QUALITY"
    val persistedTreeUri by VaultStorageManager.persistedTreeUri.collectAsState()
    val folderDisplayName by VaultStorageManager.vaultFolderDisplayName.collectAsState()
    val persistedModelsTreeUri by VaultStorageManager.persistedModelsTreeUri.collectAsState()
    val customModelsFolderDisplayName by VaultStorageManager.customModelsFolderDisplayName.collectAsState()

    val catalog by ModelDownloadManager.catalog.collectAsState()
    val downloads by ModelDownloadManager.downloads.collectAsState()
    val localImportState by ModelDownloadManager.localImportState.collectAsState()
    val engineState by LlmEngine.engineState.collectAsState()
    val engineErrorMessage by LlmEngine.engineErrorMessage.collectAsState()

    var currentStep by rememberSaveable { mutableIntStateOf(0) } // 0..4
    var folderError by remember { mutableStateOf("") }
    var downloadInlineError by remember { mutableStateOf("") }
    var meteredWarningText by remember { mutableStateOf("") }
    var previewBootComplete by remember { mutableStateOf(false) }

    val saveDestinationLabel = remember(
        persistedTreeUri,
        folderDisplayName,
        persistedModelsTreeUri,
        customModelsFolderDisplayName
    ) {
        when {
            persistedModelsTreeUri != null ->
                "/${customModelsFolderDisplayName.ifBlank { "Models" }}"
            persistedTreeUri != null ->
                "/${folderDisplayName.ifBlank { "Selected Folder" }}/Models"
            else -> "App Storage"
        }
    }

    val unifiedBundle = remember(catalog, downloads) {
        ModelDownloadManager.computeUnifiedBundleState(catalog = catalog, downloads = downloads)
    }

    val chatModelItem = remember(catalog) { catalog.firstOrNull { it.slot == ModelSlot.DEEP_CHAT } }
    val embedModelItem = remember(catalog) { catalog.firstOrNull { it.slot == ModelSlot.EMBEDDING } }
    val voiceModelItem = remember(catalog) { catalog.firstOrNull { it.slot == ModelSlot.VOICE_TTS } }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            ModelDownloadManager.refreshLocalScanOnly(context)
        }
    }

    val folderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            when (val selection = VaultStorageManager.persistTreeUriDetailed(context, uri)) {
                is VaultFolderSelectionResult.Success -> {
                    folderError = ""
                    repository.onVaultTreeUriGranted(selection.uri)
                    scope.launch(Dispatchers.IO) {
                        ModelDownloadManager.refreshLocalScanOnly(context)
                        val foundChat = ModelDownloadManager.listInstalledLocalChatModels(context).firstOrNull()
                        if (foundChat != null) {
                            VaultStorageManager.setSelectedChatModelName(context, foundChat.fileName)
                            LlmEngine.loadModels(
                                context = context,
                                chatModelName = foundChat.fileName,
                                embedModelName = preferences.embedModel,
                                forceReload = true
                            )
                        }
                    }
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                }
                is VaultFolderSelectionResult.Error -> {
                    folderError = selection.userMessage
                    Toast.makeText(context, selection.userMessage, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    val localModelPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val res = ModelDownloadManager.importLocalModelFromUri(context, uri)
                res.onSuccess { imported ->
                    val friendly = ModelDownloadManager.formatHumanModelName(imported.fileName)
                    when (imported.kind) {
                        LocalModelSlotKind.CHAT, LocalModelSlotKind.FAST_CHAT -> {
                            VaultStorageManager.setSelectedChatModelName(context, imported.fileName)
                            Toast.makeText(context, "Loaded $friendly", Toast.LENGTH_SHORT).show()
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
                            Toast.makeText(context, "Loaded Memory Indexer", Toast.LENGTH_SHORT).show()
                        }
                        LocalModelSlotKind.VOICE_TTS -> {
                            repository.setTtsModelName(imported.fileName)
                            repository.setTtsVoiceId(MarkVoiceEngine.resolveEffectiveVoiceId(preferences.ttsVoiceId))
                            MarkVoiceEngine.initialize(context, imported.fileName)
                            Toast.makeText(context, "Loaded Mark's Voice", Toast.LENGTH_SHORT).show()
                        }
                    }
                }.onFailure { err ->
                    downloadInlineError = err.message ?: "Couldn't open that file from storage."
                }
            }
        }
    }

    fun startUnifiedDownload(allowMetered: Boolean) {
        if (isPreviewMode) {
            previewBootComplete = false
            currentStep = 3
            return
        }
        when (val preflight = ModelDownloadManager.checkBundlePreflight(context, allowMeteredOverride = allowMetered)) {
            is ModelDownloadManager.DownloadPreflightResult.InsufficientStorage -> {
                meteredWarningText = ""
                downloadInlineError = preflight.userMessage
            }
            is ModelDownloadManager.DownloadPreflightResult.MeteredNetworkWarning -> {
                downloadInlineError = ""
                meteredWarningText = preflight.warningMessage
            }
            is ModelDownloadManager.DownloadPreflightResult.Ready -> {
                downloadInlineError = ""
                meteredWarningText = ""
                repository.setTtsVoiceId(MarkVoiceEngine.resolveEffectiveVoiceId(preferences.ttsVoiceId))
                scope.launch(Dispatchers.IO) {
                    ModelDownloadManager.enqueueRecommendedPack(context)
                }
                currentStep = 3
            }
        }
    }

    fun finishOnboarding() {
        if (!isPreviewMode) {
            repository.setTtsVoiceId(MarkVoiceEngine.resolveEffectiveVoiceId(preferences.ttsVoiceId))
            repository.completeOnboarding()
            VaultStorageManager.setOnboardingCompleted(context, true)
        }
        view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
        onDismiss()
    }

    BackHandler(enabled = currentStep > 0 || isPreviewMode) {
        if (currentStep > 0) {
            currentStep -= 1
        } else if (isPreviewMode) {
            onDismiss()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        MarkAnimatedSkyBackdrop(
            skyProgress = (0.08f + currentStep * 0.04f).coerceIn(0f, 0.25f),
            colors = colors,
            modifier = Modifier
                .fillMaxSize()
                .hazeSource(state = onboardingHazeState)
        )

        CompositionLocalProvider(
            LocalHazeState provides onboardingHazeState,
            LocalQualityMode provides isQualityMode
        ) {
            // Single imePadding() at the outer container so keyboard never pushes slides off-screen.
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                contentAlignment = Alignment.Center
            ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = 560.dp)
                        .fillMaxSize()
                ) {
                    if (isPreviewMode) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(bottom = 6.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = colors.glassCard.copy(alpha = 0.85f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, colors.borderStrong)
                            ) {
                                Text(
                                    text = "PREVIEW",
                                    color = colors.inkPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.8.sp,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                            Spacer(modifier = Modifier.size(8.dp))
                            Surface(
                                color = colors.glassCard.copy(alpha = 0.72f),
                                shape = CircleShape,
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                modifier = Modifier
                                    .size(34.dp)
                                    .tactilePressScale()
                                    .semantics {
                                        contentDescription = "Close preview"
                                        role = Role.Button
                                    }
                                    .clickable { onDismiss() }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = MarkIcons.Close,
                                        contentDescription = null,
                                        tint = colors.inkPrimary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                }
                            }
                        }
                    }

                    AnimatedContent(
                        targetState = currentStep,
                        transitionSpec = {
                            if (reducedMotion) {
                                fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                            } else {
                                (fadeIn(tween(340, easing = FastOutSlowInEasing)) +
                                    slideInVertically(tween(340, easing = FastOutSlowInEasing)) { it / 16 }) togetherWith
                                    fadeOut(tween(220, easing = FastOutSlowInEasing))
                            }
                        },
                        label = "onboarding_walkthrough",
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                    ) { step ->
                        when (step) {
                            0 -> MeetMarkSleepingStep(
                                reducedMotion = reducedMotion,
                                onContinue = { currentStep = 1 }
                            )
                            1 -> PrivateFolderSetupStep(
                                folderConnected = persistedTreeUri != null,
                                folderDisplayName = folderDisplayName.ifBlank { "Selected Folder" },
                                errorMessage = folderError,
                                onPickFolder = { folderPickerLauncher.launch(null) },
                                onContinue = { currentStep = 2 }
                            )
                            2 -> GiveMarkHisBrainStep(
                                saveDestinationLabel = saveDestinationLabel,
                                chatSizeBytes = chatModelItem?.expectedSizeBytes ?: ModelDownloadConfig.CHAT_FALLBACK_SIZE_BYTES,
                                embedSizeBytes = embedModelItem?.expectedSizeBytes ?: ModelDownloadConfig.UNIVERSAL_EMBED_FALLBACK_SIZE_BYTES,
                                voiceSizeBytes = voiceModelItem?.expectedSizeBytes ?: ModelDownloadConfig.VOICE_TTS_FALLBACK_SIZE_BYTES,
                                allInstalled = unifiedBundle.allInstalled,
                                isDownloading = unifiedBundle.isActive,
                                progressFraction = unifiedBundle.progressFraction,
                                progressText = ModelDownloadManager.formatBundleProgress(
                                    unifiedBundle.completedBytes,
                                    unifiedBundle.totalExpectedBytes
                                ),
                                isImporting = localImportState is LocalModelImportState.Importing,
                                inlineError = downloadInlineError.ifBlank { unifiedBundle.errorMessage.orEmpty() },
                                meteredWarning = meteredWarningText,
                                onDownload = { allowMetered -> startUnifiedDownload(allowMetered) },
                                onDismissMetered = { meteredWarningText = "" },
                                onPickFromStorage = {
                                    if (isPreviewMode) {
                                        Toast.makeText(context, "Preview mode — file picking is paused here.", Toast.LENGTH_SHORT).show()
                                    } else {
                                        ModelDownloadManager.clearLocalImportState()
                                        localModelPickerLauncher.launch(arrayOf("*/*"))
                                    }
                                },
                                onContinue = { currentStep = 3 }
                            )
                            3 -> BootingUpExplainerStep(
                                allInstalled = unifiedBundle.allInstalled,
                                isDownloading = unifiedBundle.isActive,
                                engineState = engineState,
                                engineErrorMessage = engineErrorMessage,
                                downloadError = unifiedBundle.errorMessage,
                                progressFraction = if (isPreviewMode && previewBootComplete) 1f else unifiedBundle.progressFraction,
                                progressText = when {
                                    isPreviewMode && previewBootComplete -> "Mark is awake and ready."
                                    isPreviewMode -> "Previewing boot animation…"
                                    unifiedBundle.allInstalled && engineState == ModelEngineState.READY ->
                                        "Mark is awake and ready."
                                    unifiedBundle.allInstalled && engineState == ModelEngineState.WARMING_UP ->
                                        "Waking up Mark on-device…"
                                    unifiedBundle.allInstalled && engineState == ModelEngineState.ERROR ->
                                        engineErrorMessage ?: "Mark couldn't wake up on-device."
                                    unifiedBundle.isActive ->
                                        "Downloading ${(unifiedBundle.progressFraction * 100).toInt()}% · ${
                                            ModelDownloadManager.formatBundleProgress(
                                                unifiedBundle.completedBytes,
                                                unifiedBundle.totalExpectedBytes
                                            )
                                        }"
                                    else -> "Preparing on-device brain…"
                                },
                                reducedMotion = reducedMotion,
                                isPreviewMode = isPreviewMode,
                                previewComplete = previewBootComplete,
                                onPreviewWake = { previewBootComplete = true },
                                onRetryLoad = {
                                    scope.launch(Dispatchers.IO) {
                                        if (!unifiedBundle.allInstalled) {
                                            ModelDownloadManager.enqueueRecommendedPack(context)
                                        } else {
                                            LlmEngine.retryLoadModels(context)
                                        }
                                    }
                                },
                                onAutoAdvance = { currentStep = 4 },
                                onSkipForNow = { currentStep = 4 }
                            )
                            else -> EditorialOnboardingSlidesStep(
                                repository = repository,
                                isModelReady = engineState == ModelEngineState.READY,
                                isPreviewMode = isPreviewMode,
                                reducedMotion = reducedMotion,
                                onFinish = { finishOnboarding() }
                            )
                        }
                    }
                }
            }
        }
    }
}

// ============================================================================
// FAITHFUL `mark_main_icon.jpg` TRAPEZOIDAL ANGLED OBSIDIAN TURRET MASCOT
// ============================================================================

/**
 * Draws Mark's faithful trapezoidal angled obsidian turret chassis matching `mark_main_icon.jpg`:
 * flat top with cream rim, sloped sides with cream edge stripes, upper-right vertical antenna,
 * bottom burnt-orange + cream stripes, 4 lower angled panels (outer burnt-orange, inner dark),
 * centered burnt-orange rounded-square optical housing with subtle notch & side tab, and glowing
 * navy-cyan lens aperture.
 */
private fun DrawScope.drawMarkTrapezoidTurret(
    cx: Float,
    baseY: Float,
    turretWidth: Float,
    turretHeight: Float,
    panX: Float = 0f,
    eyeScaleY: Float = 1f,
    flapAngleDeg: Float = 0f,
    isSleeping: Boolean = false,
    wakeGlow: Float = 1f,
) {
    val topW = turretWidth * 0.56f
    val bottomW = turretWidth
    val topY = baseY - turretHeight
    val shoulderY = topY + turretHeight * 0.06f
    val baseLipY = baseY - turretHeight * 0.10f

    val orange = if (isSleeping) MarkBrandPalette.BrandOrange.copy(alpha = 0.36f) else MarkBrandPalette.BrandOrange
    val orangeBright = if (isSleeping) MarkBrandPalette.BrandOrangeBright.copy(alpha = 0.32f) else MarkBrandPalette.BrandOrangeBright
    val cream = if (isSleeping) MarkBrandPalette.CreamTrim.copy(alpha = 0.24f) else MarkBrandPalette.CreamTrim
    val bodyBrush = Brush.verticalGradient(
        colors = listOf(Color(0xFF23262C), Color(0xFF14161A), MarkBrandPalette.ChassisBlack),
        startY = topY,
        endY = baseY
    )

    // Soft grounded shadow under base
    drawOval(
        color = Color.Black.copy(alpha = 0.32f),
        topLeft = Offset(cx - bottomW * 0.48f, baseY - turretHeight * 0.05f),
        size = Size(bottomW * 0.96f, turretHeight * 0.12f)
    )

    // Upper-right thin vertical antenna & mounting bracket (matching mark_main_icon.jpg)
    val antX = cx + topW * 0.50f + turretWidth * 0.095f
    val antMountY = topY + turretHeight * 0.30f
    drawRoundRect(
        color = Color(0xFF1D1F24),
        topLeft = Offset(antX - turretWidth * 0.032f, antMountY - turretHeight * 0.03f),
        size = Size(turretWidth * 0.042f, turretHeight * 0.13f),
        cornerRadius = CornerRadius(4f, 4f)
    )
    drawLine(
        color = Color(0xFF2A2D33),
        start = Offset(antX, antMountY),
        end = Offset(antX, topY - turretHeight * 0.16f),
        strokeWidth = (turretWidth * 0.014f).coerceAtLeast(2.2f),
        cap = StrokeCap.Round
    )

    // Dark internal bay revealed when hinged top flap opens
    val bayLeft = cx - topW * 0.42f
    val bayWidth = topW * 0.84f
    if (flapAngleDeg > 2f && !isSleeping) {
        drawRoundRect(
            color = Color(0xFF06131D),
            topLeft = Offset(bayLeft, topY - 4f),
            size = Size(bayWidth, turretHeight * 0.18f),
            cornerRadius = CornerRadius(6f, 6f)
        )
        drawLine(
            color = MarkBrandPalette.LensCyan.copy(alpha = 0.55f),
            start = Offset(bayLeft + 6f, topY + 3f),
            end = Offset(bayLeft + bayWidth - 6f, topY + 3f),
            strokeWidth = 3f,
            cap = StrokeCap.Round
        )
    }

    // Main trapezoidal obsidian chassis silhouette
    val bodyPath = Path().apply {
        moveTo(cx - topW * 0.50f, topY + turretHeight * 0.04f)
        lineTo(cx + topW * 0.50f, topY + turretHeight * 0.04f)
        lineTo(cx + bottomW * 0.48f, baseLipY)
        quadraticTo(cx + bottomW * 0.50f, baseY - turretHeight * 0.01f, cx + bottomW * 0.44f, baseY)
        lineTo(cx - bottomW * 0.44f, baseY)
        quadraticTo(cx - bottomW * 0.50f, baseY - turretHeight * 0.01f, cx - bottomW * 0.48f, baseLipY)
        close()
    }
    drawPath(path = bodyPath, brush = bodyBrush)
    drawPath(
        path = bodyPath,
        color = Color(0xFF2F333B).copy(alpha = if (isSleeping) 0.4f else 0.72f),
        style = Stroke(width = 2.2f)
    )

    // Left angled warm-cream side shoulder stripe
    val leftCreamStripe = Path().apply {
        moveTo(cx - topW * 0.49f, shoulderY + turretHeight * 0.03f)
        lineTo(cx - topW * 0.39f, shoulderY + turretHeight * 0.03f)
        lineTo(cx - bottomW * 0.35f, topY + turretHeight * 0.46f)
        lineTo(cx - bottomW * 0.43f, topY + turretHeight * 0.46f)
        close()
    }
    drawPath(leftCreamStripe, cream)

    // Right angled warm-cream side shoulder stripe
    val rightCreamStripe = Path().apply {
        moveTo(cx + topW * 0.49f, shoulderY + turretHeight * 0.03f)
        lineTo(cx + topW * 0.39f, shoulderY + turretHeight * 0.03f)
        lineTo(cx + bottomW * 0.35f, topY + turretHeight * 0.46f)
        lineTo(cx + bottomW * 0.43f, topY + turretHeight * 0.46f)
        close()
    }
    drawPath(rightCreamStripe, cream)

    // Four lower angled face panels (outer burnt-orange, inner matte charcoal)
    val pTopY = topY + turretHeight * 0.52f
    val pBotY = topY + turretHeight * 0.69f

    fun drawSlantedPanel(topX1: Float, topX2: Float, botX1: Float, botX2: Float, fill: Color) {
        val p = Path().apply {
            moveTo(topX1, pTopY)
            lineTo(topX2, pTopY)
            lineTo(botX2, pBotY)
            lineTo(botX1, pBotY)
            close()
        }
        drawPath(p, fill)
        drawPath(p, Color.Black.copy(alpha = 0.45f), style = Stroke(width = 1.6f))
    }

    drawSlantedPanel(cx - bottomW * 0.40f, cx - bottomW * 0.31f, cx - bottomW * 0.43f, cx - bottomW * 0.33f, orange)
    drawSlantedPanel(cx - bottomW * 0.21f, cx - bottomW * 0.11f, cx - bottomW * 0.22f, cx - bottomW * 0.11f, Color(0xFF1D2025))
    drawSlantedPanel(cx + bottomW * 0.11f, cx + bottomW * 0.21f, cx + bottomW * 0.11f, cx + bottomW * 0.22f, Color(0xFF1D2025))
    drawSlantedPanel(cx + bottomW * 0.31f, cx + bottomW * 0.40f, cx + bottomW * 0.33f, cx + bottomW * 0.43f, orange)

    // Bottom horizontal burnt-orange + warm-cream accent bands
    val orangeBandY = topY + turretHeight * 0.77f
    val orangeBandH = turretHeight * 0.055f
    drawRect(
        color = orange,
        topLeft = Offset(cx - bottomW * 0.475f, orangeBandY),
        size = Size(bottomW * 0.95f, orangeBandH)
    )
    drawRect(
        color = cream,
        topLeft = Offset(cx - bottomW * 0.48f, orangeBandY + orangeBandH + 2f),
        size = Size(bottomW * 0.96f, turretHeight * 0.052f)
    )
    drawRect(
        color = Color(0xFF0A0B0D),
        topLeft = Offset(cx - bottomW * 0.46f, orangeBandY + orangeBandH + turretHeight * 0.058f),
        size = Size(bottomW * 0.92f, turretHeight * 0.065f)
    )

    // Hinged flat top mechanical flap with warm-cream edge trim
    val lidLeft = cx - topW * 0.49f
    val lidW = topW * 0.98f
    val lidH = (turretHeight * 0.048f).coerceAtLeast(6f)
    rotate(degrees = -flapAngleDeg, pivot = Offset(lidLeft, topY + turretHeight * 0.04f)) {
        drawRoundRect(
            color = Color(0xFF1A1D22),
            topLeft = Offset(lidLeft, topY - lidH * 0.25f),
            size = Size(lidW, lidH),
            cornerRadius = CornerRadius(5f, 5f)
        )
        drawLine(
            color = cream,
            start = Offset(lidLeft + 4f, topY + lidH * 0.05f),
            end = Offset(lidLeft + lidW - 4f, topY + lidH * 0.05f),
            strokeWidth = (lidH * 0.34f).coerceAtLeast(2.4f),
            cap = StrokeCap.Round
        )
    }

    // Centered burnt-orange rounded-square optical housing with subtle side tab
    val hSize = turretWidth * 0.30f
    val hCenterX = cx + panX
    val hCenterY = topY + turretHeight * 0.30f
    val hLeft = hCenterX - hSize * 0.50f
    val hTop = hCenterY - hSize * 0.46f

    // Subtle right side lug matching mark_main_icon.jpg
    drawRoundRect(
        color = orange,
        topLeft = Offset(hLeft + hSize * 0.90f, hTop + hSize * 0.16f),
        size = Size(hSize * 0.18f, hSize * 0.62f),
        cornerRadius = CornerRadius(6f, 6f)
    )
    // Main burnt-orange square housing
    drawRoundRect(
        brush = Brush.verticalGradient(
            colors = listOf(orangeBright, orange),
            startY = hTop,
            endY = hTop + hSize
        ),
        topLeft = Offset(hLeft, hTop),
        size = Size(hSize, hSize * 0.94f),
        cornerRadius = CornerRadius(hSize * 0.16f, hSize * 0.16f)
    )
    drawRoundRect(
        color = Color(0xFF8C2A09).copy(alpha = 0.55f),
        topLeft = Offset(hLeft, hTop),
        size = Size(hSize, hSize * 0.94f),
        cornerRadius = CornerRadius(hSize * 0.16f, hSize * 0.16f),
        style = Stroke(width = 2.0f)
    )

    // Recessed circular optical aperture
    val lensCenter = Offset(hCenterX, hTop + hSize * 0.46f)
    val lensR = hSize * 0.31f
    drawCircle(
        color = Color(0xFF101116),
        radius = lensR * 1.15f,
        center = lensCenter
    )
    if (isSleeping) {
        drawCircle(
            color = Color(0xFF191C24),
            radius = lensR * 0.96f,
            center = lensCenter
        )
        drawArc(
            color = cream.copy(alpha = 0.7f),
            startAngle = 15f,
            sweepAngle = 150f,
            useCenter = false,
            topLeft = Offset(lensCenter.x - lensR * 0.58f, lensCenter.y - lensR * 0.18f),
            size = Size(lensR * 1.16f, lensR * 0.54f),
            style = Stroke(width = 3.2f, cap = StrokeCap.Round)
        )
    } else {
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(Color(0xFF281F85), MarkBrandPalette.LensNavy, Color(0xFF070520)),
                center = Offset(lensCenter.x - lensR * 0.15f, lensCenter.y - lensR * 0.15f),
                radius = lensR * 1.1f
            ),
            radius = lensR,
            center = lensCenter
        )
        withTransform({
            scale(scaleX = 1f, scaleY = eyeScaleY, pivot = lensCenter)
        }) {
            drawCircle(
                color = Color(0xFF071130),
                radius = lensR * 0.44f,
                center = lensCenter
            )
            // Upper-left large cyan catchlight
            drawCircle(
                color = MarkBrandPalette.LensCyan.copy(alpha = wakeGlow),
                radius = lensR * 0.24f,
                center = Offset(lensCenter.x - lensR * 0.34f, lensCenter.y - lensR * 0.30f)
            )
            // Lower-right crisp glint
            drawCircle(
                color = Color(0xFF66FFFF).copy(alpha = 0.92f * wakeGlow),
                radius = lensR * 0.11f,
                center = Offset(lensCenter.x + lensR * 0.34f, lensCenter.y + lensR * 0.34f)
            )
        }
    }
}

// ============================================================================
// STEP 1 — MEET MARK (POWERED OFF / SLEEPING)
// ============================================================================

@Composable
private fun MeetMarkSleepingStep(
    reducedMotion: Boolean,
    onContinue: () -> Unit,
) {
    val colors = LocalMarkColors.current
    var revealedLines by remember { mutableIntStateOf(if (reducedMotion) 4 else 1) }

    LaunchedEffect(reducedMotion) {
        if (reducedMotion) {
            revealedLines = 4
            return@LaunchedEffect
        }
        delay(320L)
        revealedLines = 2
        delay(420L)
        revealedLines = 3
        delay(480L)
        revealedLines = 4
    }

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Spacer(modifier = Modifier.height(24.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            MarkSleepingMascot(
                reducedMotion = reducedMotion,
                modifier = Modifier.size(width = 168.dp, height = 136.dp)
            )

            Spacer(modifier = Modifier.height(28.dp))

            AnimatedFadeSlideLine(visible = revealedLines >= 1, reducedMotion = reducedMotion) {
                Text(
                    text = "Meet Mark.",
                    color = colors.inkPrimary,
                    fontSize = 32.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = (-0.6).sp,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            AnimatedFadeSlideLine(visible = revealedLines >= 2, reducedMotion = reducedMotion) {
                Text(
                    text = "A calm, private assistant that lives right on your phone.",
                    color = colors.inkSecondary,
                    fontSize = 16.sp,
                    lineHeight = 23.sp,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            AnimatedFadeSlideLine(visible = revealedLines >= 3, reducedMotion = reducedMotion) {
                Text(
                    text = "He tracks your schedule, chores, habits, and projects—all in normal files you own.",
                    color = colors.inkMuted,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            AnimatedFadeSlideLine(visible = revealedLines >= 4, reducedMotion = reducedMotion) {
                Surface(
                    color = colors.glassCard.copy(alpha = 0.64f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle)
                ) {
                    Text(
                        text = "This is what Mark needs from you before we get started.",
                        color = colors.inkPrimary,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            MarkTactileButton(
                onClick = onContinue,
                variant = MarkTactileButtonVariant.PRIMARY,
                contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "Tap to Continue",
                    color = Color.White,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}

@Composable
private fun AnimatedFadeSlideLine(
    visible: Boolean,
    reducedMotion: Boolean,
    content: @Composable () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = if (reducedMotion) {
            fadeIn(tween(1))
        } else {
            fadeIn(tween(420, easing = FastOutSlowInEasing)) +
                slideInVertically(tween(420, easing = FastOutSlowInEasing)) { it / 2 }
        },
        exit = fadeOut(tween(120))
    ) {
        content()
    }
}

@Composable
private fun MarkSleepingMascot(
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "sleeping_breath")
    val breathAlpha = if (reducedMotion) {
        0.74f
    } else {
        infiniteTransition.animateFloat(
            initialValue = 0.64f,
            targetValue = 0.84f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "sleep_alpha"
        ).value
    }

    Canvas(modifier = modifier.alpha(breathAlpha)) {
        drawMarkTrapezoidTurret(
            cx = size.width / 2f,
            baseY = size.height * 0.92f,
            turretWidth = size.width * 0.88f,
            turretHeight = size.height * 0.72f,
            isSleeping = true,
            wakeGlow = 0f
        )
    }
}

// ============================================================================
// STEP 2 — "MARK NEEDS A PLACE TO OPERATE" (PRIVATE FOLDER SETUP)
// ============================================================================

@Composable
private fun PrivateFolderSetupStep(
    folderConnected: Boolean,
    folderDisplayName: String,
    errorMessage: String,
    onPickFolder: () -> Unit,
    onContinue: () -> Unit,
) {
    val colors = LocalMarkColors.current

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(16.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Surface(
                color = MarkBrandPalette.BrandOrange.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                shape = CircleShape,
                border = BorderStroke(1.dp, MarkBrandPalette.BrandOrange.copy(alpha = 0.45f)),
                modifier = Modifier.size(68.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = MarkIcons.Folder,
                        contentDescription = null,
                        tint = MarkBrandPalette.BrandOrange,
                        modifier = Modifier.size(30.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(22.dp))

            Text(
                text = "Mark Needs a Place to Operate",
                color = colors.inkPrimary,
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.5).sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Choose or create a new folder for Mark's brain to live on.",
                color = colors.inkSecondary,
                fontSize = 15.5.sp,
                lineHeight = 22.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(18.dp))

            MarkGlassCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    verticalAlignment = Alignment.Top,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = MarkIcons.Shield,
                        contentDescription = null,
                        tint = colors.accentEmerald,
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .size(20.dp)
                    )
                    Text(
                        text = "Your notes, tasks, and memories live as normal files in a folder you own and can read—never on our servers.",
                        color = colors.inkSecondary,
                        fontSize = 13.5.sp,
                        lineHeight = 19.5.sp
                    )
                }
            }

            if (folderConnected) {
                Spacer(modifier = Modifier.height(16.dp))
                Surface(
                    color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.50f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = MarkIcons.Check,
                            contentDescription = null,
                            tint = colors.accentEmerald,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Saving to /$folderDisplayName",
                            color = colors.inkPrimary,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Change",
                            color = colors.accentEmerald,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clickable { onPickFolder() }
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            if (errorMessage.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = colors.accentCoral.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.48f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = errorMessage,
                        color = colors.accentCoral,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (folderConnected) {
                MarkTactileButton(
                    onClick = onContinue,
                    variant = MarkTactileButtonVariant.PRIMARY,
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Tap to Continue",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            } else {
                MarkTactileButton(
                    onClick = onPickFolder,
                    variant = MarkTactileButtonVariant.PRIMARY,
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Choose or Create Folder",
                        color = Color.White,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
                QuietTextAction(
                    label = "Use App Storage for now",
                    color = colors.inkMuted,
                    onClick = onContinue
                )
            }
        }
    }
}

// ============================================================================
// STEP 3 — "GIVE MARK HIS BRAIN" (UNIFIED ONE-TIME DOWNLOAD)
// ============================================================================

@Composable
private fun GiveMarkHisBrainStep(
    saveDestinationLabel: String,
    chatSizeBytes: Long,
    embedSizeBytes: Long,
    voiceSizeBytes: Long,
    allInstalled: Boolean,
    isDownloading: Boolean,
    progressFraction: Float,
    progressText: String,
    isImporting: Boolean,
    inlineError: String,
    meteredWarning: String,
    onDownload: (allowMetered: Boolean) -> Unit,
    onDismissMetered: () -> Unit,
    onPickFromStorage: () -> Unit,
    onContinue: () -> Unit,
) {
    val colors = LocalMarkColors.current

    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.SpaceBetween,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = "Give Mark His Brain",
                color = colors.inkPrimary,
                fontSize = 27.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.5).sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(10.dp))

            Text(
                text = "One-time private download so Mark works offline right on your phone.",
                color = colors.inkSecondary,
                fontSize = 14.5.sp,
                lineHeight = 20.5.sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(18.dp))

            MarkGlassCard(
                cornerRadius = 20.dp,
                contentPadding = PaddingValues(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    BrainPackageItemRow(
                        title = "Gemma 4 E4B",
                        subtitle = "Conversation & reasoning",
                        sizeLabel = ModelDownloadManager.formatGigabytesCompact(chatSizeBytes)
                    )
                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)
                    BrainPackageItemRow(
                        title = "Memory Indexer",
                        subtitle = "Local embedding model",
                        sizeLabel = ModelDownloadManager.formatGigabytesCompact(embedSizeBytes)
                    )
                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)
                    BrainPackageItemRow(
                        title = "Mark's Voice",
                        subtitle = "On-device natural voice",
                        sizeLabel = ModelDownloadManager.formatGigabytesCompact(voiceSizeBytes)
                    )
                    HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Saves to: $saveDestinationLabel",
                            color = colors.inkMuted,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (allInstalled) {
                            Text(
                                text = "Ready",
                                color = colors.accentEmerald,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (isDownloading) {
                Spacer(modifier = Modifier.height(14.dp))
                MarkGlassCard(
                    cornerRadius = 16.dp,
                    contentPadding = PaddingValues(14.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Downloading Mark's Brain…",
                                color = colors.inkPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "${(progressFraction * 100).toInt()}% · $progressText",
                                color = colors.accentCyan,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                        LinearProgressIndicator(
                            progress = { progressFraction.coerceIn(0f, 1f) },
                            color = colors.accentCyan,
                            trackColor = colors.borderSubtle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50))
                        )
                    }
                }
            }

            if (meteredWarning.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = colors.accentAmber.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.48f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = meteredWarning,
                            color = colors.inkPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Surface(
                                color = colors.accentAmber,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.clickable { onDownload(true) }
                            ) {
                                Text(
                                    text = "Download anyway",
                                    color = Color.Black,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                )
                            }
                            QuietTextAction(
                                label = "Wait for Wi-Fi",
                                color = colors.inkSecondary,
                                onClick = onDismissMetered
                            )
                        }
                    }
                }
            }

            if (inlineError.isNotBlank()) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    color = colors.accentCoral.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.48f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = inlineError,
                        color = colors.accentCoral,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))
            QuietTextAction(
                label = if (isImporting) "Opening selected model…" else "Already have the model on your phone? Pick from storage",
                color = colors.inkMuted,
                enabled = !isImporting,
                onClick = onPickFromStorage
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            when {
                allInstalled || isDownloading -> {
                    MarkTactileButton(
                        onClick = onContinue,
                        variant = MarkTactileButtonVariant.PRIMARY,
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Tap to Continue",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
                else -> {
                    MarkTactileButton(
                        onClick = { onDownload(false) },
                        variant = MarkTactileButtonVariant.PRIMARY,
                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Download Mark's Brain",
                            color = Color.White,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                    QuietTextAction(
                        label = "Skip download for now",
                        color = colors.inkMuted,
                        onClick = onContinue
                    )
                }
            }
        }
    }
}

@Composable
private fun BrainPackageItemRow(
    title: String,
    subtitle: String,
    sizeLabel: String,
) {
    val colors = LocalMarkColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(end = 12.dp)
        ) {
            Text(
                text = title,
                color = colors.inkPrimary,
                fontSize = 14.5.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = subtitle,
                color = colors.inkMuted,
                fontSize = 12.sp
            )
        }
        Text(
            text = sizeLabel,
            color = colors.inkSecondary,
            fontSize = 12.5.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

// ============================================================================
// STEP 4 — "BOOTING UP" SINGLE-STATE EXPLAINER + AUTO-ADVANCE
// ============================================================================

@Composable
private fun BootingUpExplainerStep(
    allInstalled: Boolean,
    isDownloading: Boolean,
    engineState: ModelEngineState,
    engineErrorMessage: String?,
    downloadError: String?,
    progressFraction: Float,
    progressText: String,
    reducedMotion: Boolean,
    isPreviewMode: Boolean,
    previewComplete: Boolean,
    onPreviewWake: () -> Unit,
    onRetryLoad: () -> Unit,
    onAutoAdvance: () -> Unit,
    onSkipForNow: () -> Unit,
) {
    val colors = LocalMarkColors.current
    var activeSlideIdx by remember { mutableIntStateOf(0) }
    val dropProgress = remember { Animatable(0f) }

    val isModelFullyReady = (allInstalled && engineState == ModelEngineState.READY) ||
        (isPreviewMode && previewComplete)
    val hasError = !isPreviewMode && (
        (!downloadError.isNullOrBlank() && !isDownloading) ||
            (allInstalled && engineState == ModelEngineState.ERROR)
        )

    LaunchedEffect(isModelFullyReady, reducedMotion) {
        if (isModelFullyReady) {
            delay(if (reducedMotion) 250L else 1100L)
            onAutoAdvance()
        }
    }

    LaunchedEffect(isModelFullyReady, reducedMotion) {
        if (isModelFullyReady) return@LaunchedEffect
        while (!isModelFullyReady) {
            if (reducedMotion) {
                dropProgress.snapTo(0.45f)
                delay(2400L)
                activeSlideIdx = (activeSlideIdx + 1) % BOOT_EXPLAINER_SLIDES.size
            } else {
                dropProgress.snapTo(0f)
                dropProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(durationMillis = 2050, easing = FastOutSlowInEasing)
                )
                activeSlideIdx = (activeSlideIdx + 1) % BOOT_EXPLAINER_SLIDES.size
                delay(180L)
            }
        }
    }

    val slide = BOOT_EXPLAINER_SLIDES[activeSlideIdx]

    Column(
        modifier = Modifier.fillMaxSize(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        Spacer(modifier = Modifier.height(10.dp))

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = if (isModelFullyReady) "Mark Is Awake" else "Booting Up",
                color = colors.inkPrimary,
                fontSize = 27.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-0.5).sp,
                textAlign = TextAlign.Center
            )

            Spacer(modifier = Modifier.height(8.dp))

            MarkBootingExplainerAnimation(
                iconIndex = slide.index,
                dropProgress = dropProgress.value,
                isBootComplete = isModelFullyReady,
                reducedMotion = reducedMotion,
                modifier = Modifier.size(width = 256.dp, height = 224.dp)
            )

            Spacer(modifier = Modifier.height(8.dp))

            AnimatedContent(
                targetState = if (isModelFullyReady) "Mark is awake and ready." else slide.caption,
                transitionSpec = {
                    if (reducedMotion) {
                        fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                    } else {
                        (fadeIn(tween(260)) + slideInVertically(tween(260)) { it / 2 }) togetherWith
                            fadeOut(tween(180))
                    }
                },
                label = "boot_explainer_caption"
            ) { caption ->
                Text(
                    text = caption,
                    color = if (isModelFullyReady) colors.accentEmerald else colors.inkSecondary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                )
            }

            Spacer(modifier = Modifier.height(22.dp))

            MarkGlassCard(
                cornerRadius = 16.dp,
                contentPadding = PaddingValues(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (allInstalled && engineState == ModelEngineState.WARMING_UP && !isPreviewMode) {
                        LinearProgressIndicator(
                            color = colors.accentCyan,
                            trackColor = colors.borderSubtle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50))
                        )
                    } else {
                        LinearProgressIndicator(
                            progress = { if (isModelFullyReady) 1f else progressFraction.coerceIn(0f, 1f) },
                            color = when {
                                isModelFullyReady -> colors.accentEmerald
                                hasError -> colors.accentCoral
                                else -> colors.accentCyan
                            },
                            trackColor = colors.borderSubtle,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50))
                        )
                    }

                    Text(
                        text = if (hasError) {
                            downloadError ?: engineErrorMessage ?: "Couldn't finish starting Mark on-device."
                        } else {
                            progressText
                        },
                        color = if (hasError) colors.accentCoral else colors.inkMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.fillMaxWidth()
                    )

                    if (hasError) {
                        MarkTactileButton(
                            onClick = onRetryLoad,
                            variant = MarkTactileButtonVariant.PRIMARY,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Retry", color = Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }

            if (isPreviewMode && !isModelFullyReady) {
                Spacer(modifier = Modifier.height(8.dp))
                QuietTextAction(
                    label = "Preview wake-up",
                    color = colors.inkMuted,
                    onClick = onPreviewWake
                )
            }
        }

        // Single quiet muted escape hatch at the bottom (no duplicate buttons or Background tag).
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            QuietTextAction(
                label = "Skip setup for now",
                color = colors.inkMuted,
                onClick = onSkipForNow
            )
        }
    }
}

@Composable
private fun MarkBootingExplainerAnimation(
    iconIndex: Int,
    dropProgress: Float,
    isBootComplete: Boolean,
    reducedMotion: Boolean,
    modifier: Modifier = Modifier,
) {
    val infinite = rememberInfiniteTransition(label = "boot_head")
    val turnPhase = if (reducedMotion || isBootComplete) 0f else {
        infinite.animateFloat(
            initialValue = -1f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2600, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "turret_turn"
        ).value
    }
    val blinkClock = if (reducedMotion || isBootComplete) 0f else {
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(2400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "turret_blink"
        ).value
    }
    val flapAngle by animateFloatAsState(
        targetValue = if (isBootComplete) 0f else 62f,
        animationSpec = if (reducedMotion) tween(1) else spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "hatch_flap_angle"
    )
    val wakeGlow by animateFloatAsState(
        targetValue = if (isBootComplete) 1f else 0.56f,
        animationSpec = if (reducedMotion) tween(1) else tween(420, easing = FastOutSlowInEasing),
        label = "wake_glow"
    )

    val eyeScaleY = when {
        isBootComplete || reducedMotion -> 1f
        blinkClock in 0.86f..0.93f -> 0.12f
        else -> 1f
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val cx = w / 2f
        val baseY = h * 0.90f
        val turretW = w * 0.72f
        val turretH = h * 0.48f
        val panX = turnPhase * (turretW * 0.055f)

        // Blue-cyan optical wake halo behind Mark when ready
        if (wakeGlow > 0.5f) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF00C2FF).copy(alpha = (if (isBootComplete) 0.36f else 0.16f) * wakeGlow),
                        Color(0xFF1D4ED8).copy(alpha = (if (isBootComplete) 0.18f else 0.06f) * wakeGlow),
                        Color.Transparent
                    ),
                    center = Offset(cx, baseY - turretH * 0.52f),
                    radius = w * 0.48f
                ),
                radius = w * 0.48f,
                center = Offset(cx, baseY - turretH * 0.52f)
            )
        }

        // Falling drawn vector icons dropping smoothly into Mark's open top bay
        if (!isBootComplete) {
            val t = dropProgress.coerceIn(0f, 1f)
            val startY = h * 0.10f
            val endY = baseY - turretH * 0.96f
            val y = startY + (endY - startY) * (t * t)
            val arcX = cx + sin(t * PI).toFloat() * (if (iconIndex % 2 == 0) -w * 0.08f else w * 0.08f)
            val alpha = when {
                t < 0.18f -> t / 0.18f
                t > 0.80f -> ((1f - t) / 0.20f).coerceIn(0f, 1f)
                else -> 1f
            }
            val scale = when {
                t < 0.72f -> 1f
                else -> (1f - (t - 0.72f) / 0.28f * 0.55f).coerceIn(0.35f, 1f)
            }
            withTransform({
                translate(left = arcX, top = y)
                scale(scaleX = scale, scaleY = scale, pivot = Offset.Zero)
            }) {
                drawExplainerVectorIcon(
                    index = iconIndex,
                    radius = w * 0.095f,
                    alpha = alpha
                )
            }
        }

        drawMarkTrapezoidTurret(
            cx = cx,
            baseY = baseY,
            turretWidth = turretW,
            turretHeight = turretH,
            panX = panX,
            eyeScaleY = eyeScaleY,
            flapAngleDeg = flapAngle,
            isSleeping = false,
            wakeGlow = wakeGlow
        )
    }
}

private fun DrawScope.drawExplainerVectorIcon(
    index: Int,
    radius: Float,
    alpha: Float,
) {
    val bgColor = MarkBrandPalette.ChassisBlack.copy(alpha = 0.92f * alpha)
    val orange = MarkBrandPalette.BrandOrangeBright.copy(alpha = alpha)
    val cyan = MarkBrandPalette.LensCyan.copy(alpha = alpha)
    val cream = MarkBrandPalette.CreamTrim.copy(alpha = alpha)
    val green = Color(0xFF10B981).copy(alpha = alpha)
    val amber = Color(0xFFF59E0B).copy(alpha = alpha)

    drawCircle(color = bgColor, radius = radius, center = Offset.Zero)
    drawCircle(color = orange.copy(alpha = 0.65f * alpha), radius = radius, center = Offset.Zero, style = Stroke(width = 2.5f))

    val r = radius * 0.48f
    when (index % 7) {
        0 -> { // Calendar
            drawRoundRect(cream, Offset(-r, -r * 0.7f), Size(r * 2f, r * 1.6f), CornerRadius(4f, 4f), style = Stroke(2.8f))
            drawLine(orange, Offset(-r, -r * 0.25f), Offset(r, -r * 0.25f), strokeWidth = 3f)
            drawLine(cream, Offset(-r * 0.5f, -r * 0.95f), Offset(-r * 0.5f, -r * 0.5f), strokeWidth = 2.8f, cap = StrokeCap.Round)
            drawLine(cream, Offset(r * 0.5f, -r * 0.95f), Offset(r * 0.5f, -r * 0.5f), strokeWidth = 2.8f, cap = StrokeCap.Round)
        }
        1 -> { // Checklist / Chores
            listOf(-r * 0.5f, 0f, r * 0.5f).forEach { yy ->
                drawCircle(green, radius = 3.2f, center = Offset(-r * 0.65f, yy))
                drawLine(cream, Offset(-r * 0.2f, yy), Offset(r * 0.78f, yy), strokeWidth = 2.8f, cap = StrokeCap.Round)
            }
        }
        2 -> { // Habit ring
            drawCircle(cream.copy(alpha = 0.28f * alpha), radius = r * 0.85f, center = Offset.Zero, style = Stroke(4.5f))
            drawArc(
                color = cyan,
                startAngle = -90f,
                sweepAngle = 250f,
                useCenter = false,
                topLeft = Offset(-r * 0.85f, -r * 0.85f),
                size = Size(r * 1.7f, r * 1.7f),
                style = Stroke(4.5f, cap = StrokeCap.Round)
            )
        }
        3 -> { // List / bag
            val bag = Path().apply {
                moveTo(-r * 0.68f, -r * 0.2f)
                lineTo(r * 0.68f, -r * 0.2f)
                lineTo(r * 0.82f, r * 0.85f)
                lineTo(-r * 0.82f, r * 0.85f)
                close()
            }
            drawPath(bag, orange, style = Stroke(2.8f))
            drawArc(
                color = cream,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(-r * 0.36f, -r * 0.82f),
                size = Size(r * 0.72f, r * 1.1f),
                style = Stroke(2.6f, cap = StrokeCap.Round)
            )
        }
        4 -> { // Meal card
            drawRoundRect(cream, Offset(-r, -r * 0.75f), Size(r * 2f, r * 1.5f), CornerRadius(5f, 5f), style = Stroke(2.6f))
            drawCircle(amber, radius = r * 0.34f, center = Offset(-r * 0.32f, 0f), style = Stroke(2.4f))
            drawLine(cream, Offset(r * 0.22f, -r * 0.22f), Offset(r * 0.68f, -r * 0.22f), strokeWidth = 2.4f, cap = StrokeCap.Round)
            drawLine(cream, Offset(r * 0.22f, r * 0.22f), Offset(r * 0.68f, r * 0.22f), strokeWidth = 2.4f, cap = StrokeCap.Round)
        }
        5 -> { // Post-it note
            val note = Path().apply {
                moveTo(-r * 0.75f, -r * 0.75f)
                lineTo(r * 0.75f, -r * 0.75f)
                lineTo(r * 0.75f, r * 0.32f)
                lineTo(r * 0.32f, r * 0.75f)
                lineTo(-r * 0.75f, r * 0.75f)
                close()
            }
            drawPath(note, amber.copy(alpha = 0.24f * alpha))
            drawPath(note, amber, style = Stroke(2.6f))
            drawLine(cream, Offset(-r * 0.42f, -r * 0.18f), Offset(r * 0.42f, -r * 0.18f), strokeWidth = 2.2f, cap = StrokeCap.Round)
        }
        else -> { // Project billboard
            drawRoundRect(cyan, Offset(-r, -r * 0.72f), Size(r * 2f, r * 1.15f), CornerRadius(4f, 4f), style = Stroke(2.6f))
            drawLine(cream, Offset(-r * 0.4f, r * 0.43f), Offset(-r * 0.4f, r * 0.88f), strokeWidth = 2.6f, cap = StrokeCap.Round)
            drawLine(cream, Offset(r * 0.4f, r * 0.43f), Offset(r * 0.4f, r * 0.88f), strokeWidth = 2.6f, cap = StrokeCap.Round)
            drawLine(orange, Offset(-r * 0.55f, -r * 0.14f), Offset(r * 0.55f, -r * 0.14f), strokeWidth = 2.8f, cap = StrokeCap.Round)
        }
    }
}

// ============================================================================
// STEP 5 — 7 FULL-SCREEN EDITORIAL SLIDES (STATELESS 1-TOOL-PER-SLIDE)
// ============================================================================

@Composable
private fun EditorialOnboardingSlidesStep(
    repository: VaultRepository,
    isModelReady: Boolean,
    isPreviewMode: Boolean,
    reducedMotion: Boolean,
    onFinish: () -> Unit,
) {
    val context = LocalContext.current
    val colors = LocalMarkColors.current
    val scope = rememberCoroutineScope()

    var activeSlide by rememberSaveable { mutableStateOf(OnboardingEditorialSlide.NAME) }
    var visualState by remember { mutableStateOf<SlideVisualState>(SlideVisualState.Input) }

    var draft by remember { mutableStateOf("") }
    var savedUserName by rememberSaveable { mutableStateOf("") }
    val selectedHabits = remember { mutableStateListOf<String>() }
    val selectedGoals = remember { mutableStateListOf<String>() }
    val selectedChores = remember { mutableStateListOf<String>() }

    // Calendar & auto-detected recurring shift state
    var calendarGranted by remember { mutableStateOf(AndroidCalendarBridge.hasReadPermission(context)) }
    var shiftCandidates by remember { mutableStateOf<List<RecurringShiftCandidate>>(emptyList()) }
    var scanningCalendar by remember { mutableStateOf(false) }

    // Location & optional current spot state
    var locationGranted by remember {
        mutableStateOf(
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED
        )
    }
    var askSpotName by remember { mutableStateOf(false) }

    fun advanceToNextSlide() {
        draft = ""
        val nextIdx = activeSlide.ordinal + 1
        if (nextIdx >= OnboardingEditorialSlide.entries.size) {
            onFinish()
        } else {
            activeSlide = OnboardingEditorialSlide.entries[nextIdx]
            visualState = SlideVisualState.Input
        }
    }

    fun runSaveBeat(
        action: suspend () -> String,
    ) {
        visualState = SlideVisualState.Processing
        scope.launch {
            val savedFileName = withContext(Dispatchers.IO) { action() }
            visualState = SlideVisualState.Saved(savedFileName)
            delay(if (reducedMotion) 280L else 1100L)
            advanceToNextSlide()
        }
    }

    fun scanCalendarShifts() {
        scanningCalendar = true
        scope.launch {
            val detected = if (isPreviewMode) {
                delay(280L)
                PREVIEW_SHIFT_CANDIDATES
            } else {
                withContext(Dispatchers.IO) {
                    AndroidCalendarBridge.detectRecurringShiftCandidatesInNext30Days(context, maxCandidates = 5)
                }
            }
            shiftCandidates = detected
            scanningCalendar = false
        }
    }

    LaunchedEffect(activeSlide, calendarGranted) {
        if (activeSlide == OnboardingEditorialSlide.CALENDAR_SHIFTS && calendarGranted && shiftCandidates.isEmpty()) {
            scanCalendarShifts()
        }
    }

    val calendarPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val ok = grants[Manifest.permission.READ_CALENDAR] == true ||
            AndroidCalendarBridge.hasReadPermission(context)
        calendarGranted = ok
        if (ok) {
            if (!isPreviewMode) {
                repository.setCalendarSyncEnabled(true)
                repository.refreshCalendarPermissionState()
            }
            scanCalendarShifts()
        } else {
            advanceToNextSlide()
        }
    }

    val locationPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val ok = grants[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            grants[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        locationGranted = ok
        if (!ok) {
            onFinish()
        }
    }

    AnimatedContent(
        targetState = Triple(activeSlide, visualState, Unit),
        transitionSpec = {
            if (reducedMotion) fadeIn(tween(1)) togetherWith fadeOut(tween(1))
            else (fadeIn(tween(300, easing = FastOutSlowInEasing)) +
                slideInVertically(tween(300, easing = FastOutSlowInEasing)) { it / 18 }) togetherWith
                fadeOut(tween(200, easing = FastOutSlowInEasing))
        },
        label = "editorial_slide",
        modifier = Modifier.fillMaxSize()
    ) { (slide, state, _) ->
        when (state) {
            SlideVisualState.Processing -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        CircularProgressIndicator(
                            color = MarkBrandPalette.BrandOrange,
                            strokeWidth = 3.dp,
                            modifier = Modifier.size(40.dp)
                        )
                        Text(
                            text = "Saving…",
                            color = colors.inkSecondary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            is SlideVisualState.Saved -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        AnimatedVisibility(
                            visible = true,
                            enter = if (reducedMotion) fadeIn(tween(1)) else scaleIn(spring(dampingRatio = Spring.DampingRatioMediumBouncy)) + fadeIn(tween(240))
                        ) {
                            Surface(
                                color = colors.accentEmerald.copy(alpha = 0.16f),
                                shape = CircleShape,
                                border = BorderStroke(1.5.dp, colors.accentEmerald),
                                modifier = Modifier.size(68.dp)
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = MarkIcons.Check,
                                        contentDescription = "Saved",
                                        tint = colors.accentEmerald,
                                        modifier = Modifier.size(34.dp)
                                    )
                                }
                            }
                        }
                        Text(
                            text = "Information saved to ${state.fileName}",
                            color = colors.inkPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 24.dp)
                        )
                    }
                }
            }

            SlideVisualState.Input -> {
                val totalSlides = OnboardingEditorialSlide.entries.size
                val slideHeader: @Composable (String, String) -> Unit = { title, explainer ->
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "${slide.ordinal + 1} OF $totalSlides",
                            color = MarkBrandPalette.BrandOrange,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.4.sp
                        )
                        Text(
                            text = title,
                            color = colors.inkPrimary,
                            fontSize = 28.sp,
                            lineHeight = 33.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = (-0.6).sp
                        )
                        Text(
                            text = explainer,
                            color = colors.inkSecondary,
                            fontSize = 14.5.sp,
                            lineHeight = 20.5.sp
                        )
                    }
                }

                Column(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(top = 28.dp, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(24.dp)
                    ) {
                        when (slide) {
                            OnboardingEditorialSlide.NAME -> {
                                slideHeader(
                                    "What's your name?",
                                    "Used to personalize your daily briefs and reminders locally."
                                )
                                EditorialTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    placeholder = "Your first name",
                                    onSubmit = {
                                        val input = draft.trim()
                                        if (input.isBlank()) {
                                            advanceToNextSlide()
                                        } else {
                                            runSaveBeat {
                                                val res = OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
                                                    kind = OnboardingSlideToolKind.USER_NAME,
                                                    rawInput = input,
                                                    isModelReady = isModelReady && !isPreviewMode,
                                                    persist = { cleaned ->
                                                        val name = OnboardingConversationParser.cleanNameOnly(cleaned)
                                                        savedUserName = name
                                                        if (!isPreviewMode && name.isNotBlank()) {
                                                            repository.saveUserOnboardingProfile(name = name, whatYouDo = "")
                                                        }
                                                        MarkConfig.USER_INFO_FILE.name
                                                    }
                                                )
                                                res.savedFileName
                                            }
                                        }
                                    }
                                )
                            }

                            OnboardingEditorialSlide.WORK -> {
                                slideHeader(
                                    "What do you do for work?",
                                    "Helps Mark understand your routine and respect your busy hours."
                                )
                                EditorialTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    placeholder = "e.g., Chef, Product designer, Nurse",
                                    onSubmit = {
                                        val input = draft.trim()
                                        if (input.isBlank()) {
                                            advanceToNextSlide()
                                        } else {
                                            runSaveBeat {
                                                val res = OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
                                                    kind = OnboardingSlideToolKind.USER_OCCUPATION,
                                                    rawInput = input,
                                                    isModelReady = isModelReady && !isPreviewMode,
                                                    persist = { cleaned ->
                                                        val role = OnboardingConversationParser.cleanOccupationPhrase(cleaned)
                                                        if (!isPreviewMode && role.isNotBlank()) {
                                                            repository.saveUserOnboardingProfile(name = savedUserName, whatYouDo = role)
                                                        }
                                                        MarkConfig.USER_INFO_FILE.name
                                                    }
                                                )
                                                res.savedFileName
                                            }
                                        }
                                    }
                                )
                            }

                            OnboardingEditorialSlide.CALENDAR_SHIFTS -> {
                                slideHeader(
                                    "Are your work shifts on your phone's calendar?",
                                    "Mark checks your calendar to see which days you're off so he can organize your free time without bothering you at work."
                                )
                                if (calendarGranted) {
                                    when {
                                        scanningCalendar -> {
                                            Row(
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                                            ) {
                                                CircularProgressIndicator(
                                                    strokeWidth = 2.dp,
                                                    color = colors.accentCyan,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                                Text(
                                                    text = "Checking the next 30 days for recurring shifts…",
                                                    color = colors.inkSecondary,
                                                    fontSize = 13.5.sp
                                                )
                                            }
                                        }
                                        shiftCandidates.isEmpty() -> {
                                            MarkGlassCard(
                                                cornerRadius = 16.dp,
                                                contentPadding = PaddingValues(16.dp),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = "No repeating events found in the next 30 days. You can pick a work calendar anytime in Settings.",
                                                    color = colors.inkSecondary,
                                                    fontSize = 13.5.sp,
                                                    lineHeight = 19.sp
                                                )
                                            }
                                        }
                                        else -> {
                                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                                Text(
                                                    text = "Tap the event that represents your work shift:",
                                                    color = colors.inkMuted,
                                                    fontSize = 12.5.sp,
                                                    fontWeight = FontWeight.Medium
                                                )
                                                shiftCandidates.forEach { candidate ->
                                                    MarkGlassCard(
                                                        cornerRadius = 16.dp,
                                                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
                                                        onClick = {
                                                            runSaveBeat {
                                                                if (!isPreviewMode) {
                                                                    repository.setCalendarSyncEnabled(true)
                                                                    repository.setUseWorkScheduleFile(false)
                                                                    repository.setCalendarWorkShiftId(candidate.calendarId)
                                                                    repository.setCalendarWorkShiftKeyword(candidate.title)
                                                                }
                                                                MarkConfig.PREFERENCES_JSON.name
                                                            }
                                                        },
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.fillMaxWidth(),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                                                                Text(
                                                                    text = candidate.title,
                                                                    color = colors.inkPrimary,
                                                                    fontSize = 15.sp,
                                                                    fontWeight = FontWeight.Bold
                                                                )
                                                                if (candidate.calendarName.isNotBlank()) {
                                                                    Text(
                                                                        text = candidate.calendarName,
                                                                        color = colors.inkMuted,
                                                                        fontSize = 12.sp
                                                                    )
                                                                }
                                                            }
                                                            Surface(
                                                                color = MarkBrandPalette.BrandOrange.copy(alpha = 0.16f),
                                                                shape = RoundedCornerShape(50),
                                                                border = BorderStroke(1.dp, MarkBrandPalette.BrandOrange.copy(alpha = 0.45f))
                                                            ) {
                                                                Text(
                                                                    text = "${candidate.occurrenceCount}×",
                                                                    color = MarkBrandPalette.BrandOrange,
                                                                    fontSize = 11.5.sp,
                                                                    fontWeight = FontWeight.ExtraBold,
                                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }

                            OnboardingEditorialSlide.HABITS -> {
                                slideHeader(
                                    "Which habits do you want to track?",
                                    "Mark keeps a light daily ticker on your Today screen to help build momentum."
                                )
                                EditorialSelectableCards(
                                    options = STARTER_HABIT_CARDS,
                                    selected = selectedHabits,
                                    maxSelection = null,
                                    onToggle = { key ->
                                        if (key in selectedHabits) selectedHabits.remove(key)
                                        else selectedHabits.add(key)
                                    }
                                )
                                EditorialTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    placeholder = "Add a custom habit (optional)",
                                    onSubmit = {}
                                )
                            }

                            OnboardingEditorialSlide.GOALS -> {
                                slideHeader(
                                    "What are a few goals you're working toward?",
                                    "Broad goals become Pillars on your Desk; specific ones become starter Projects you can break into steps."
                                )
                                EditorialSelectableCards(
                                    options = STARTER_GOAL_CARDS,
                                    selected = selectedGoals,
                                    maxSelection = null,
                                    onToggle = { key ->
                                        if (key in selectedGoals) selectedGoals.remove(key)
                                        else selectedGoals.add(key)
                                    }
                                )
                                EditorialTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    placeholder = "Or write your own goal (optional)",
                                    onSubmit = {}
                                )
                            }

                            OnboardingEditorialSlide.CHORES -> {
                                slideHeader(
                                    "What are 1–3 regular chores you want Mark to track?",
                                    "Mark tracks your chore schedule over time and slots them cleanly onto your off days."
                                )
                                EditorialSelectableCards(
                                    options = STARTER_CHORE_CARDS,
                                    selected = selectedChores,
                                    maxSelection = 3,
                                    onToggle = { key ->
                                        if (key in selectedChores) selectedChores.remove(key)
                                        else if (selectedChores.size < 3) selectedChores.add(key)
                                    }
                                )
                                EditorialTextField(
                                    value = draft,
                                    onValueChange = { draft = it },
                                    placeholder = "Or type 1–3 chores (optional)",
                                    onSubmit = {}
                                )
                            }

                            OnboardingEditorialSlide.LOCATION_SPOT -> {
                                if (!locationGranted) {
                                    slideHeader(
                                        "Share location for arrival reminders?",
                                        "Lets Mark pull up relevant reminders or lists when you arrive somewhere. 100% of this stays privately in your own folder, nowhere else."
                                    )
                                } else if (!askSpotName) {
                                    slideHeader(
                                        "Are you somewhere you'd like to save right now?",
                                        "Mark pins your current spot's coordinates privately in your own folder."
                                    )
                                } else {
                                    slideHeader(
                                        "What should Mark call this spot?",
                                        "Pinned privately on-device so location-aware reminders feel effortless."
                                    )
                                    FlowRowChips(
                                        labels = listOf("Home", "Work", "Gym"),
                                        selectedLabel = draft,
                                        onSelect = { draft = it }
                                    )
                                    EditorialTextField(
                                        value = draft,
                                        onValueChange = { draft = it },
                                        placeholder = "e.g., Home, Work, Gym",
                                        onSubmit = {}
                                    )
                                }
                            }
                        }
                    }

                    // Bottom Action Bar
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        when (slide) {
                            OnboardingEditorialSlide.NAME -> {
                                MarkTactileButton(
                                    onClick = {
                                        val input = draft.trim()
                                        if (input.isBlank()) {
                                            advanceToNextSlide()
                                        } else {
                                            runSaveBeat {
                                                OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
                                                    kind = OnboardingSlideToolKind.USER_NAME,
                                                    rawInput = input,
                                                    isModelReady = isModelReady && !isPreviewMode,
                                                    persist = { cleaned ->
                                                        val name = OnboardingConversationParser.cleanNameOnly(cleaned)
                                                        savedUserName = name
                                                        if (!isPreviewMode && name.isNotBlank()) {
                                                            repository.saveUserOnboardingProfile(name = name, whatYouDo = "")
                                                        }
                                                        MarkConfig.USER_INFO_FILE.name
                                                    }
                                                ).savedFileName
                                            }
                                        }
                                    },
                                    variant = MarkTactileButtonVariant.PRIMARY,
                                    contentPadding = PaddingValues(vertical = 14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (draft.isBlank()) "Continue" else "Send", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                QuietTextAction("Skip", colors.inkMuted) { advanceToNextSlide() }
                            }

                            OnboardingEditorialSlide.WORK -> {
                                MarkTactileButton(
                                    onClick = {
                                        val input = draft.trim()
                                        if (input.isBlank()) {
                                            advanceToNextSlide()
                                        } else {
                                            runSaveBeat {
                                                OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
                                                    kind = OnboardingSlideToolKind.USER_OCCUPATION,
                                                    rawInput = input,
                                                    isModelReady = isModelReady && !isPreviewMode,
                                                    persist = { cleaned ->
                                                        val role = OnboardingConversationParser.cleanOccupationPhrase(cleaned)
                                                        if (!isPreviewMode && role.isNotBlank()) {
                                                            repository.saveUserOnboardingProfile(name = savedUserName, whatYouDo = role)
                                                        }
                                                        MarkConfig.USER_INFO_FILE.name
                                                    }
                                                ).savedFileName
                                            }
                                        }
                                    },
                                    variant = MarkTactileButtonVariant.PRIMARY,
                                    contentPadding = PaddingValues(vertical = 14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(if (draft.isBlank()) "Continue" else "Send", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                QuietTextAction("Skip", colors.inkMuted) { advanceToNextSlide() }
                            }

                            OnboardingEditorialSlide.CALENDAR_SHIFTS -> {
                                if (!calendarGranted) {
                                    MarkTactileButton(
                                        onClick = {
                                            if (isPreviewMode) {
                                                calendarGranted = true
                                                scanCalendarShifts()
                                            } else {
                                                calendarPermLauncher.launch(
                                                    arrayOf(
                                                        Manifest.permission.READ_CALENDAR,
                                                        Manifest.permission.WRITE_CALENDAR
                                                    )
                                                )
                                            }
                                        },
                                        variant = MarkTactileButtonVariant.PRIMARY,
                                        contentPadding = PaddingValues(vertical = 14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Text("Sync Calendar", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                    }
                                    QuietTextAction("Not on my calendar / Skip", colors.inkMuted) { advanceToNextSlide() }
                                } else {
                                    QuietTextAction("None of these / Skip", colors.inkMuted) { advanceToNextSlide() }
                                }
                            }

                            OnboardingEditorialSlide.HABITS -> {
                                MarkTactileButton(
                                    onClick = {
                                        val combined = (selectedHabits.toList() + OnboardingConversationParser.parseListItems(draft, 4))
                                            .distinctBy { it.lowercase() }
                                        if (combined.isEmpty()) {
                                            advanceToNextSlide()
                                        } else {
                                            runSaveBeat {
                                                OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
                                                    kind = OnboardingSlideToolKind.HABITS,
                                                    rawInput = combined.joinToString(", "),
                                                    isModelReady = isModelReady && !isPreviewMode,
                                                    persist = { csv ->
                                                        val items = OnboardingConversationParser.parseListItems(csv, 6)
                                                        if (!isPreviewMode) {
                                                            items.forEach { repository.addHabit(name = it, target = 5) }
                                                        }
                                                        MarkConfig.HABITS_JSON.name
                                                    }
                                                ).savedFileName
                                            }
                                        }
                                    },
                                    variant = MarkTactileButtonVariant.PRIMARY,
                                    contentPadding = PaddingValues(vertical = 14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Continue", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                QuietTextAction("Skip", colors.inkMuted) { advanceToNextSlide() }
                            }

                            OnboardingEditorialSlide.GOALS -> {
                                MarkTactileButton(
                                    onClick = {
                                        val combined = (selectedGoals.toList() + OnboardingConversationParser.parseListItems(draft, 4))
                                            .distinctBy { it.lowercase() }
                                        if (combined.isEmpty()) {
                                            advanceToNextSlide()
                                        } else {
                                            runSaveBeat {
                                                OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
                                                    kind = OnboardingSlideToolKind.GOALS_AND_PILLARS,
                                                    rawInput = combined.joinToString(", "),
                                                    isModelReady = isModelReady && !isPreviewMode,
                                                    persist = { csv ->
                                                        val rawList = OnboardingConversationParser.parseListItems(csv, 6)
                                                        val (uniquePillars, uniqueProjects) = OnboardingGoalClassifier.classifyAllDeduplicated(rawList)
                                                        if (!isPreviewMode) {
                                                            rawList.forEach { repository.persistOnboardingGoal(it) }
                                                        }
                                                        OnboardingSlideToolDispatcher.resolveGoalsSavedFileName(
                                                            wrotePillars = uniquePillars.isNotEmpty(),
                                                            wroteProjects = uniqueProjects.isNotEmpty()
                                                        )
                                                    }
                                                ).savedFileName
                                            }
                                        }
                                    },
                                    variant = MarkTactileButtonVariant.PRIMARY,
                                    contentPadding = PaddingValues(vertical = 14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Continue", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                QuietTextAction("Skip", colors.inkMuted) { advanceToNextSlide() }
                            }

                            OnboardingEditorialSlide.CHORES -> {
                                MarkTactileButton(
                                    onClick = {
                                        val combined = (selectedChores.toList() + OnboardingConversationParser.parseListItems(draft, 3))
                                            .distinctBy { it.lowercase() }
                                            .take(3)
                                        if (combined.isEmpty()) {
                                            advanceToNextSlide()
                                        } else {
                                            runSaveBeat {
                                                OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
                                                    kind = OnboardingSlideToolKind.STARTER_CHORES,
                                                    rawInput = combined.joinToString(", "),
                                                    isModelReady = isModelReady && !isPreviewMode,
                                                    persist = { csv ->
                                                        val items = OnboardingConversationParser.parseListItems(csv, 3)
                                                        if (!isPreviewMode) {
                                                            items.forEach {
                                                                repository.upsertChore(ChoreItem(title = it, frequency = "weekly", location = "IN_HOUSE"))
                                                            }
                                                        }
                                                        MarkConfig.CHORES_JSON.name
                                                    }
                                                ).savedFileName
                                            }
                                        }
                                    },
                                    variant = MarkTactileButtonVariant.PRIMARY,
                                    contentPadding = PaddingValues(vertical = 14.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text("Continue", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                }
                                QuietTextAction("Skip", colors.inkMuted) { advanceToNextSlide() }
                            }

                            OnboardingEditorialSlide.LOCATION_SPOT -> {
                                when {
                                    !locationGranted -> {
                                        MarkTactileButton(
                                            onClick = {
                                                if (isPreviewMode) {
                                                    locationGranted = true
                                                } else {
                                                    locationPermLauncher.launch(
                                                        arrayOf(
                                                            Manifest.permission.ACCESS_COARSE_LOCATION,
                                                            Manifest.permission.ACCESS_FINE_LOCATION
                                                        )
                                                    )
                                                }
                                            },
                                            variant = MarkTactileButtonVariant.PRIMARY,
                                            contentPadding = PaddingValues(vertical = 14.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Allow Location", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                        }
                                        QuietTextAction("Not now", colors.inkMuted) { onFinish() }
                                    }
                                    !askSpotName -> {
                                        MarkTactileButton(
                                            onClick = { askSpotName = true },
                                            variant = MarkTactileButtonVariant.PRIMARY,
                                            contentPadding = PaddingValues(vertical = 14.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Yes, save this spot", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                        }
                                        QuietTextAction("No / Not now", colors.inkMuted) { onFinish() }
                                    }
                                    else -> {
                                        MarkTactileButton(
                                            onClick = {
                                                val spotLabel = draft.trim()
                                                if (spotLabel.isBlank()) {
                                                    onFinish()
                                                } else {
                                                    runSaveBeat {
                                                        OnboardingSlideToolDispatcher.executeSingleToolOrFallback(
                                                            kind = OnboardingSlideToolKind.CURRENT_PLACE,
                                                            rawInput = spotLabel,
                                                            isModelReady = isModelReady && !isPreviewMode,
                                                            persist = { cleanedName ->
                                                                if (!isPreviewMode && cleanedName.isNotBlank()) {
                                                                    com.example.mark2.domain.SavedPlacesManager.pinCurrentSpot(
                                                                        context = context,
                                                                        name = cleanedName,
                                                                        repository = repository
                                                                    )
                                                                }
                                                                MarkConfig.PLACES_JSON.name
                                                            }
                                                        ).savedFileName
                                                    }
                                                }
                                            },
                                            variant = MarkTactileButtonVariant.PRIMARY,
                                            contentPadding = PaddingValues(vertical = 14.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text("Save Spot", color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                                        }
                                        QuietTextAction("No / Not now", colors.inkMuted) { onFinish() }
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
private fun EditorialSelectableCards(
    options: List<Pair<String, String>>,
    selected: List<String>,
    maxSelection: Int?,
    onToggle: (String) -> Unit,
) {
    val colors = LocalMarkColors.current
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        options.forEach { (title, subtitle) ->
            val isSelected = title in selected
            val isDisabled = !isSelected && maxSelection != null && selected.size >= maxSelection
            Surface(
                color = if (isSelected) {
                    MarkBrandPalette.BrandOrange.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                } else {
                    colors.glassCard.copy(alpha = if (colors.isDark) 0.68f else 0.78f)
                },
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(
                    width = if (isSelected) 1.4.dp else 1.dp,
                    color = if (isSelected) MarkBrandPalette.BrandOrange else colors.borderSubtle
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .alpha(if (isDisabled) 0.45f else 1f)
                    .tactilePressScale(enabled = !isDisabled)
                    .clickable(enabled = !isDisabled) { onToggle(title) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 13.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(
                            text = title,
                            color = colors.inkPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = subtitle,
                            color = colors.inkMuted,
                            fontSize = 12.sp
                        )
                    }
                    Surface(
                        color = if (isSelected) MarkBrandPalette.BrandOrange else Color.Transparent,
                        shape = CircleShape,
                        border = BorderStroke(
                            1.25.dp,
                            if (isSelected) MarkBrandPalette.BrandOrange else colors.borderStrong
                        ),
                        modifier = Modifier.size(22.dp)
                    ) {
                        if (isSelected) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = MarkIcons.Check,
                                    contentDescription = null,
                                    tint = Color.White,
                                    modifier = Modifier.size(13.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlowRowChips(
    labels: List<String>,
    selectedLabel: String,
    onSelect: (String) -> Unit,
) {
    val colors = LocalMarkColors.current
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        labels.forEach { label ->
            val selected = selectedLabel.equals(label, ignoreCase = true)
            Surface(
                color = if (selected) MarkBrandPalette.BrandOrange else colors.glassCard,
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, if (selected) MarkBrandPalette.BrandOrange else colors.borderSubtle),
                modifier = Modifier
                    .tactilePressScale()
                    .clickable { onSelect(label) }
            ) {
                Text(
                    text = label,
                    color = if (selected) Color.White else colors.inkPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 9.dp)
                )
            }
        }
    }
}

@Composable
private fun EditorialTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    onSubmit: () -> Unit,
) {
    val colors = LocalMarkColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, color = colors.inkMuted, fontSize = 14.sp) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { onSubmit() }),
        textStyle = LocalTextStyle.current.copy(color = colors.inkPrimary, fontSize = 16.sp),
        shape = RoundedCornerShape(16.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.inkPrimary,
            unfocusedTextColor = colors.inkPrimary,
            focusedContainerColor = colors.glassCard.copy(alpha = 0.72f),
            unfocusedContainerColor = colors.glassCard.copy(alpha = 0.56f),
            focusedBorderColor = MarkBrandPalette.BrandOrange,
            unfocusedBorderColor = colors.borderSubtle
        ),
        modifier = Modifier.fillMaxWidth()
    )
}

@Composable
private fun QuietTextAction(
    label: String,
    color: Color,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .tactilePressScale(interactionSource = interactionSource, enabled = enabled)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                enabled = enabled,
                onClick = onClick
            )
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 13.sp,
            fontWeight = FontWeight.SemiBold,
            textAlign = TextAlign.Center
        )
    }
}
