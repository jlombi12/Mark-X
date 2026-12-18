package com.example.mark2.ui.dashboard

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.mark2.data.ChatSession
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.SessionTurn
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.DayPhase
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.NetworkProofMonitor
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.domain.SchedulePhaseResolver
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.llm.OfflineAudioRecorder
import kotlinx.coroutines.delay
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkColors
import com.example.mark2.ui.theme.MarkLogoIcon
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import java.util.Calendar
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

fun stationAccentColor(station: MarkStation, colors: MarkColors): Color = when (station) {
    MarkStation.MAIN -> if (colors.isDark) colors.accentCyan else colors.accentPrimary
    MarkStation.OPS, MarkStation.TASKER -> colors.accentViolet
    MarkStation.SOUS_CHEF -> colors.accentEmerald
    MarkStation.COACH -> colors.accentAmber
    MarkStation.ODYSSEUS -> colors.accentCyan
}

private fun stationRoleShort(station: MarkStation): String = when (station) {
    MarkStation.MAIN -> "Chief of Staff"
    MarkStation.OPS, MarkStation.TASKER -> "Ops & Schedule"
    MarkStation.SOUS_CHEF -> "Kitchen & Provisioning"
    MarkStation.COACH -> "Training & Habits"
    MarkStation.ODYSSEUS -> "Research & Second Brain"
}

@Composable
fun StationChatTriggerPill(
    label: String,
    accentColor: Color = LocalMarkColors.current.accentCyan,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    Surface(
        color = colors.drawerSurface.copy(alpha = 0.88f),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.65f)),
        modifier = modifier
            .tactilePressScale()
            .clickable { onClick() }
    ) {
        Text(
            text = label,
            color = accentColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
        )
    }
}

@Composable
fun StationSlideOverDrawer(
    visible: Boolean,
    station: MarkStation,
    repository: VaultRepository,
    preferences: MarkPreferences,
    backendStatus: String,
    chatSessions: List<ChatSession>,
    activeSessionId: String?,
    recentSession: List<SessionTurn>,
    resolvedProposalStates: Map<String, String> = emptyMap(),
    initialShowHistory: Boolean = false,
    initialDraft: String = "",
    onDraftConsumed: () -> Unit = {},
    onSelectStation: (MarkStation) -> Unit = {},
    onOpenVaultFile: (String) -> Unit = {},
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val scope = rememberCoroutineScope()

    BackHandler(enabled = visible) {
        onDismiss()
    }

    // Keep last active station rendered smoothly during exit transition
    var renderedStation by remember { mutableStateOf(station) }
    val dragOffsetPx = remember { Animatable(0f) }
    var drawerWidthPx by remember { mutableFloatStateOf(1000f) }

    LaunchedEffect(visible, station) {
        if (visible) {
            val effective = if (station == MarkStation.TASKER) MarkStation.OPS else station
            renderedStation = effective
            dragOffsetPx.snapTo(0f)
            repository.selectStation(effective)
        }
    }

    val dragProgress = if (drawerWidthPx > 0f) {
        (dragOffsetPx.value / drawerWidthPx).coerceIn(0f, 1f)
    } else 0f

    Box(modifier = Modifier.fillMaxSize()) {
        // Dim tap-to-dismiss scrim — completely unmounted when closed so it never steals scroll gestures
        AnimatedVisibility(
            visible = visible,
            enter = fadeIn(animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)),
            exit = fadeOut(animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing))
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .graphicsLayer { alpha = (1f - dragProgress).coerceIn(0f, 1f) }
                    .background(colors.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = onDismiss
                    )
            )
        }

        // Right-edge slide-over panel (~88% screen width) with 1:1 swipe-right-to-close
        AnimatedVisibility(
            visible = visible,
            enter = slideInHorizontally(
                animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)
            ) { fullWidth -> fullWidth },
            exit = slideOutHorizontally(
                animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)
            ) { fullWidth -> fullWidth },
            modifier = Modifier.align(Alignment.CenterEnd)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .fillMaxWidth(0.88f)
                    .onSizeChanged { size ->
                        if (size.width > 0) drawerWidthPx = size.width.toFloat()
                    }
                    .graphicsLayer {
                        translationX = dragOffsetPx.value
                    }
                    .pointerInput(Unit) {
                        var velocityTracker = VelocityTracker()
                        detectHorizontalDragGestures(
                            onDragStart = {
                                velocityTracker = VelocityTracker()
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                velocityTracker.addPosition(change.uptimeMillis, change.position)
                                val current = dragOffsetPx.value
                                val next = if (current + dragAmount >= 0f) {
                                    (current + dragAmount).coerceAtMost(drawerWidthPx)
                                } else {
                                    // Light rubber-band damping if pulled left past 0f
                                    (current + dragAmount * 0.18f).coerceAtLeast(-42f)
                                }
                                scope.launch { dragOffsetPx.snapTo(next) }
                            },
                            onDragEnd = {
                                val velocityX = velocityTracker.calculateVelocity().x
                                val shouldDismiss = dragOffsetPx.value > drawerWidthPx * 0.28f || velocityX > 900f
                                scope.launch {
                                    if (shouldDismiss) {
                                        dragOffsetPx.animateTo(
                                            targetValue = drawerWidthPx,
                                            animationSpec = tween(
                                                durationMillis = MarkMotionTokens.EXIT_MS,
                                                easing = FastOutSlowInEasing
                                            )
                                        )
                                        onDismiss()
                                    } else {
                                        dragOffsetPx.animateTo(
                                            targetValue = 0f,
                                            animationSpec = MarkMotionTokens.DrawerSnapSpring
                                        )
                                    }
                                }
                            },
                            onDragCancel = {
                                scope.launch {
                                    dragOffsetPx.animateTo(
                                        targetValue = 0f,
                                        animationSpec = MarkMotionTokens.DrawerSnapSpring
                                    )
                                }
                            }
                        )
                    }
            ) {
                StationSlideOverContent(
                    visible = visible,
                    station = renderedStation,
                    repository = repository,
                    preferences = preferences,
                    backendStatus = backendStatus,
                    chatSessions = chatSessions,
                    activeSessionId = activeSessionId,
                    recentSession = recentSession,
                    resolvedProposalStates = resolvedProposalStates,
                    initialShowHistory = initialShowHistory,
                    initialDraft = initialDraft,
                    onDraftConsumed = onDraftConsumed,
                    onSwitchStation = { next ->
                        val effective = if (next == MarkStation.TASKER) MarkStation.OPS else next
                        renderedStation = effective
                        repository.selectStation(effective)
                        onSelectStation(effective)
                    },
                    onOpenVaultFile = { path ->
                        onDismiss()
                        onOpenVaultFile(path)
                    },
                    onDismiss = onDismiss
                )
            }
        }
    }
}

@Composable
private fun StationSlideOverContent(
    visible: Boolean,
    station: MarkStation,
    repository: VaultRepository,
    preferences: MarkPreferences,
    backendStatus: String,
    chatSessions: List<ChatSession>,
    activeSessionId: String?,
    recentSession: List<SessionTurn>,
    resolvedProposalStates: Map<String, String>,
    initialShowHistory: Boolean,
    initialDraft: String,
    onDraftConsumed: () -> Unit,
    onSwitchStation: (MarkStation) -> Unit,
    onOpenVaultFile: (String) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    val effectiveStation = if (station == MarkStation.TASKER) MarkStation.OPS else station
    val accentColor = stationAccentColor(effectiveStation, colors)
    val stationSubtitle = stationRoleShort(effectiveStation)

    val chatViewModel: ChatViewModel = androidx.lifecycle.viewmodel.compose.viewModel(
        factory = ChatViewModel.Factory(context, repository)
    )
    val chatState by chatViewModel.uiState.collectAsState()
    val researchStatus by OdysseusEngine.activeResearchStatus.collectAsState()
    val isRecordingAudio by OfflineAudioRecorder.isRecording.collectAsState()
    val audioElapsedSec by OfflineAudioRecorder.elapsedSeconds.collectAsState()
    val audioAmp by OfflineAudioRecorder.amplitudeLevel.collectAsState()
    val audioInputReady = remember(backendStatus) { LlmEngine.isAudioInputSupported }
    val proposals by repository.proposals.collectAsState()
    val workSchedule by repository.workSchedule.collectAsState()
    val scheduleOverrides by repository.scheduleOverrides.collectAsState()
    val liveProposalStates = remember(proposals, resolvedProposalStates) {
        resolvedProposalStates + proposals.associate { it.id to it.status }
    }

    var messageText by remember { mutableStateOf("") }
    var attachedFileRef by remember { mutableStateOf<File?>(null) }
    var showStationSwitcher by remember { mutableStateOf(false) }
    var showHistoryCatalog by remember { mutableStateOf(initialShowHistory) }
    val followups by repository.followups.collectAsState()

    LaunchedEffect(visible, initialShowHistory, initialDraft) {
        if (visible) {
            showHistoryCatalog = initialShowHistory
            if (initialDraft.isNotBlank()) {
                messageText = initialDraft
                onDraftConsumed()
            }
        } else {
            showHistoryCatalog = false
        }
    }

    val toneGenerator = remember {
        runCatching {
            android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 35)
        }.getOrNull()
    }

    LaunchedEffect(activeSessionId, recentSession) {
        chatViewModel.syncFromSession(activeSessionId, recentSession)
    }

    LaunchedEffect(chatState.messages.size, chatState.messages.lastOrNull()?.visibleText?.length) {
        if (chatState.messages.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(chatState.messages.size - 1) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            runCatching { toneGenerator?.release() }
        }
    }

    fun dispatchAudioClip(clip: OfflineAudioRecorder.RecordedClip) {
        scope.launch(Dispatchers.Main) {
            val caption = messageText.trim()
            messageText = ""
            val fileToSend = attachedFileRef
            attachedFileRef = null
            runCatching { toneGenerator?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 35) }

            chatViewModel.sendMessage(
                rawUserPrompt = caption,
                activeStation = effectiveStation,
                activeSessionId = activeSessionId,
                recentSession = recentSession,
                preferences = preferences,
                attachedFile = fileToSend,
                audioWavBytes = clip.wavBytes,
                audioDurationSec = clip.durationSec,
                onFinishedAck = {
                    runCatching { toneGenerator?.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 60) }
                }
            )
        }
    }

    fun startOfflineCapture() {
        MarkVoiceEngine.stopSpeaking()
        val started = OfflineAudioRecorder.startRecording(
            onMaxDurationReached = { clip -> dispatchAudioClip(clip) }
        )
        if (!started) {
            Toast.makeText(context, "Unable to open microphone", Toast.LENGTH_SHORT).show()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startOfflineCapture()
        } else {
            Toast.makeText(context, "Microphone permission required for offline voice", Toast.LENGTH_SHORT).show()
        }
    }

    val sttLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            val matches = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
            if (!matches.isNullOrEmpty()) {
                messageText = matches[0]
            }
        }
    }

    val attachLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri ->
        if (uri != null) {
            attachedFileRef = repository.copyAttachmentToVault(context, uri, "chat_attachments")
        }
    }

    val activeSession = chatSessions.find { it.id == activeSessionId }
    val headerTitle = if (activeSession == null || activeSession.kind == "station") {
        effectiveStation.title
    } else {
        activeSession.title
    }

    Surface(
        color = colors.drawerBg,
        shape = RoundedCornerShape(topStart = 24.dp, bottomStart = 24.dp),
        border = BorderStroke(1.dp, accentColor.copy(alpha = if (colors.isDark) 0.45f else 0.35f)),
        shadowElevation = if (colors.isDark) 0.dp else 12.dp,
        modifier = Modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {}
            )
    ) {
        Box(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .statusBarsPadding()
                    .navigationBarsPadding()
                    .imePadding()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.SpaceBetween
            ) {
                // --- DRAWER HEADER WITH TAPPABLE AGENT SWITCHER ---
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .tactilePressScale(pressedScale = 0.98f)
                            .clickable { showStationSwitcher = !showStationSwitcher }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = "✦ ${stationSubtitle.uppercase()}",
                            color = accentColor,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Text(
                                text = headerTitle,
                                color = colors.inkPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            Text(
                                text = if (showStationSwitcher) "▴" else "▾",
                                color = accentColor,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = if (showHistoryCatalog) colors.activePillBg else colors.drawerSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(
                                1.dp,
                                if (showHistoryCatalog) colors.activePillBg else colors.borderSubtle
                            ),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable {
                                    showStationSwitcher = false
                                    showHistoryCatalog = !showHistoryCatalog
                                }
                        ) {
                            Text(
                                text = if (showHistoryCatalog) "Chat" else "🕒 History",
                                color = if (showHistoryCatalog) colors.activePillInk else colors.inkSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                            )
                        }

                        Surface(
                            color = colors.drawerSurface,
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable {
                                    showHistoryCatalog = false
                                    if (effectiveStation == MarkStation.ODYSSEUS) {
                                        repository.startNewOdysseusThread()
                                    } else {
                                        repository.resetStationContext(effectiveStation)
                                        Toast.makeText(
                                            context,
                                            "Context cleared (archived) • ${effectiveStation.title}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                                }
                        ) {
                            Text(
                                text = if (effectiveStation == MarkStation.ODYSSEUS) "+ New" else "Clear",
                                color = if (effectiveStation == MarkStation.ODYSSEUS) accentColor else colors.inkSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            )
                        }

                        Surface(
                            color = colors.drawerSurface,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier
                                .size(30.dp)
                                .tactilePressScale()
                                .clickable { onDismiss() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = "✕",
                                    color = colors.inkPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                }

                if (showHistoryCatalog) {
                    Surface(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        shape = RoundedCornerShape(16.dp),
                        color = colors.drawerSurface.copy(alpha = if (colors.isDark) 0.72f else 0.84f),
                        border = BorderStroke(1.dp, colors.borderSubtle)
                    ) {
                        ChatCatalogScreen(
                            sessions = chatSessions,
                            followups = followups,
                            repository = repository,
                            onStepBack = { showHistoryCatalog = false },
                            onSelect = { sessionId ->
                                val matchedStation = MarkStation.activeStations.firstOrNull {
                                    it.sessionFileName == sessionId
                                }
                                if (matchedStation != null) {
                                    onSwitchStation(matchedStation)
                                } else {
                                    repository.selectChatSession(sessionId)
                                }
                                showHistoryCatalog = false
                            },
                            onTogglePin = { repository.togglePinChatSession(it) },
                            onDelete = { repository.deleteChatSession(it) }
                        )
                    }
                } else {

                // --- LIVE STATUS PILL ---
                AnimatedVisibility(
                    visible = chatState.isGenerating || researchStatus != null,
                    modifier = Modifier.padding(bottom = 8.dp)
                ) {
                    Surface(
                        color = colors.drawerSurface,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                color = accentColor,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = researchStatus ?: chatState.liveStatusText,
                                color = accentColor,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }

                // --- MESSAGE STREAM OR DYNAMIC EMPTY-CHAT WELCOME ---
                Surface(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(16.dp),
                    color = colors.drawerSurface.copy(alpha = if (colors.isDark) 0.72f else 0.78f),
                    border = BorderStroke(1.dp, colors.borderSubtle)
                ) {
                    if (chatState.messages.isEmpty() && !chatState.isGenerating && researchStatus == null) {
                        EmptyStationWelcomeCanvas(
                            station = effectiveStation,
                            accentColor = accentColor,
                            workSchedule = workSchedule,
                            scheduleOverrides = scheduleOverrides
                        )
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(chatState.messages, key = { it.id }) { msg ->
                                GlassChatBubble(
                                    msg = msg,
                                    undoneSnapshotIds = chatState.undoneSnapshotIds,
                                    onUndoAction = { snapId -> chatViewModel.undoAction(snapId) },
                                    resolvedProposalStates = liveProposalStates,
                                    onApproveProposal = { proposalId ->
                                        chatViewModel.approveProposal(proposalId) { toastMsg ->
                                            Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onDismissProposal = { proposalId ->
                                        chatViewModel.dismissProposal(proposalId) { toastMsg ->
                                            Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
                                        }
                                    },
                                    onOpenVaultFile = onOpenVaultFile
                                )
                            }

                            if (chatState.isGenerating || researchStatus != null) {
                                item {
                                    TypingIndicatorRow(
                                        statusText = if (chatState.isGenerating) chatState.liveStatusText else researchStatus ?: ""
                                    )
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // --- LIVE OFFLINE AUDIO CAPTURE BAR ---
                AnimatedVisibility(visible = isRecordingAudio) {
                    Surface(
                        color = colors.accentCoral.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, colors.accentCoral),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size((8f + (audioAmp * 5f)).dp)
                                        .clip(CircleShape)
                                        .background(colors.accentCoral)
                                )
                                Column {
                                    Text(
                                        text = "🎙️ Offline Audio • ${audioElapsedSec}s / 30s",
                                        color = colors.inkPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    LinearProgressIndicator(
                                        progress = { audioAmp.coerceIn(0.08f, 1f) },
                                        color = colors.accentCoral,
                                        trackColor = colors.borderSubtle,
                                        modifier = Modifier
                                            .fillMaxWidth(0.85f)
                                            .height(3.dp)
                                            .padding(top = 2.dp)
                                    )
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Surface(
                                    color = colors.drawerSurface,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable { OfflineAudioRecorder.cancelRecording() }
                                ) {
                                    Text(
                                        text = "✕",
                                        color = colors.inkSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    color = colors.accentCoral,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable {
                                            val clip = OfflineAudioRecorder.stopAndBuildWav()
                                            if (clip != null) {
                                                dispatchAudioClip(clip)
                                            } else {
                                                Toast.makeText(context, "Hold a little longer to capture voice", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                ) {
                                    Text(
                                        text = "⏹ Send",
                                        color = colors.heroInk,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // --- PENDING BACKGROUND TICKET PILL ---
                AnimatedVisibility(visible = chatState.pendingBackgroundTickets > 0) {
                    val extraCount = chatState.pendingBackgroundTickets - 1
                    val pillLabel = buildString {
                        append("⚡ ")
                        append(chatState.activeTicketLabel.ifBlank { "Running station ticket..." })
                        if (extraCount > 0) append("  +$extraCount")
                    }
                    Surface(
                        color = colors.drawerSurface,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.55f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.8.dp,
                                color = accentColor
                            )
                            Text(
                                text = pillLabel,
                                color = colors.inkPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }

                // --- UNLOCKED TEXT / ATTACHMENT COMPOSER ---
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        if (attachedFileRef != null) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(accentColor.copy(alpha = 0.14f))
                                    .border(1.dp, accentColor.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "📎 ${attachedFileRef?.name}",
                                    color = accentColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                Text(
                                    text = "✕",
                                    color = accentColor,
                                    fontSize = 11.sp,
                                    modifier = Modifier.clickable { attachedFileRef = null }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = messageText,
                            onValueChange = { messageText = it },
                            placeholder = {
                                Text(
                                    "Ask ${effectiveStation.title}...",
                                    color = colors.inkMuted,
                                    fontSize = 13.sp
                                )
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 46.dp)
                                .heightIn(min = 46.dp, max = 130.dp),
                            shape = RoundedCornerShape(22.dp),
                            singleLine = false,
                            maxLines = 4,
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedTextColor = colors.inkPrimary,
                                unfocusedTextColor = colors.inkPrimary,
                                focusedContainerColor = colors.glassInput,
                                unfocusedContainerColor = colors.glassInput,
                                focusedBorderColor = accentColor.copy(alpha = 0.8f),
                                unfocusedBorderColor = colors.borderSubtle,
                                cursorColor = accentColor
                            ),
                            trailingIcon = {
                                Box(
                                    modifier = Modifier
                                        .padding(end = 4.dp)
                                        .size(30.dp)
                                        .clip(CircleShape)
                                        .background(colors.borderSubtle)
                                        .tactilePressScale()
                                        .clickable { attachLauncher.launch("*/*") },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text("+", color = colors.inkPrimary, fontSize = 17.sp)
                                }
                            }
                        )
                    }

                    Surface(
                        color = if (colors.isDark) accentColor.copy(alpha = 0.22f) else colors.activePillBg,
                        shape = CircleShape,
                        border = BorderStroke(
                            1.dp,
                            if (colors.isDark) accentColor.copy(alpha = 0.75f) else colors.activePillBg
                        ),
                        modifier = Modifier
                            .height(46.dp)
                            .clip(CircleShape)
                            .tactilePressScale()
                            .clickable(enabled = !chatState.isGenerating) {
                                val rawUserPrompt = messageText.trim()
                                if (rawUserPrompt.isNotEmpty() || attachedFileRef != null) {
                                    messageText = ""
                                    val fileToSend = attachedFileRef
                                    attachedFileRef = null
                                    runCatching {
                                        toneGenerator?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 35)
                                    }

                                    chatViewModel.sendMessage(
                                        rawUserPrompt = rawUserPrompt,
                                        activeStation = effectiveStation,
                                        activeSessionId = activeSessionId,
                                        recentSession = recentSession,
                                        preferences = preferences,
                                        attachedFile = fileToSend,
                                        onFinishedAck = {
                                            runCatching {
                                                toneGenerator?.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 60)
                                            }
                                        }
                                    )
                                }
                            }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .fillMaxHeight()
                                .padding(horizontal = 14.dp)
                        ) {
                            Text(
                                text = if (chatState.isGenerating) "..." else "Send",
                                color = if (colors.isDark) colors.inkPrimary else colors.activePillInk,
                                fontWeight = FontWeight.Bold,
                                fontSize = 13.sp
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                // --- ZERO-NETWORK PROOF PILL + VOICE & AUDIO CONTROLS ---
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ZeroNetworkProofPill(
                        repository = repository,
                        preferences = preferences,
                        compact = false
                    )

                    Row(
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                    Surface(
                        color = when {
                            isRecordingAudio -> colors.accentCoral
                            audioInputReady -> colors.accentEmerald.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                            else -> colors.drawerSurface
                        },
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(
                            1.dp,
                            when {
                                isRecordingAudio -> colors.accentCoral
                                audioInputReady -> colors.accentEmerald
                                else -> colors.borderStrong
                            }
                        ),
                        modifier = Modifier
                            .height(34.dp)
                            .tactilePressScale()
                            .clickable(enabled = !chatState.isGenerating) {
                                if (isRecordingAudio) {
                                    val clip = OfflineAudioRecorder.stopAndBuildWav()
                                    if (clip != null) {
                                        dispatchAudioClip(clip)
                                    } else {
                                        Toast.makeText(context, "Hold a little longer to capture voice", Toast.LENGTH_SHORT).show()
                                    }
                                } else if (audioInputReady) {
                                    val granted = ContextCompat.checkSelfPermission(
                                        context,
                                        Manifest.permission.RECORD_AUDIO
                                    ) == PackageManager.PERMISSION_GRANTED
                                    if (granted) {
                                        startOfflineCapture()
                                    } else {
                                        micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                    }
                                } else {
                                    val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                        putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                                        putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to ${effectiveStation.title}...")
                                    }
                                    try {
                                        sttLauncher.launch(intent)
                                    } catch (_: Exception) {
                                        Toast.makeText(context, "Speech recognition unavailable", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.padding(horizontal = 11.dp)
                        ) {
                            Text(
                                text = when {
                                    isRecordingAudio -> "⏹ Send"
                                    audioInputReady -> "🎙️ Offline"
                                    else -> "🎤"
                                },
                                color = if (isRecordingAudio) colors.heroInk else colors.inkPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    Surface(
                        color = if (preferences.voiceOutputEnabled) accentColor else colors.drawerSurface,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, if (preferences.voiceOutputEnabled) accentColor else colors.borderStrong),
                        modifier = Modifier
                            .size(34.dp)
                            .tactilePressScale()
                            .clickable {
                                val nextEnabled = !preferences.voiceOutputEnabled
                                repository.setVoiceOutputEnabled(nextEnabled)
                                if (!nextEnabled) MarkVoiceEngine.stopSpeaking()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text(if (preferences.voiceOutputEnabled) "🔊" else "🔇", fontSize = 12.sp)
                        }
                    }
                    } // Closes inner voice controls Row
                }
                } // Closes else (!showHistoryCatalog)
            }

            // --- ANCHORED GLASS AGENT SWITCHER DROPDOWN OVERLAY ---
            if (showStationSwitcher) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = { showStationSwitcher = false }
                        )
                )
            }

            AnimatedVisibility(
                visible = showStationSwitcher,
                enter = MarkMotionTokens.anchoredMenuEnter(MarkMotionTokens.AnchoredMenuOriginTopLeft),
                exit = MarkMotionTokens.anchoredMenuExit(MarkMotionTokens.AnchoredMenuOriginTopLeft),
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .statusBarsPadding()
                    .padding(start = 14.dp, top = 62.dp, end = 24.dp)
            ) {
                Surface(
                    color = colors.glassCardElevated.copy(alpha = if (colors.isDark) 0.96f else 0.96f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colors.borderStrong),
                    shadowElevation = 10.dp,
                    modifier = Modifier.widthIn(min = 240.dp, max = 300.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(6.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "SWITCH SPECIALIST",
                            color = colors.inkMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 1.sp,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                        MarkStation.activeStations.forEach { candidate ->
                            val isSelected = candidate == effectiveStation
                            val candidateAccent = stationAccentColor(candidate, colors)
                            Surface(
                                color = if (isSelected) candidateAccent.copy(alpha = 0.14f) else Color.Transparent,
                                shape = RoundedCornerShape(11.dp),
                                border = if (isSelected) {
                                    BorderStroke(1.dp, candidateAccent.copy(alpha = 0.45f))
                                } else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .tactilePressScale(pressedScale = 0.98f)
                                    .clickable {
                                        showStationSwitcher = false
                                        onSwitchStation(candidate)
                                    }
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .clip(CircleShape)
                                            .background(candidateAccent)
                                    )
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = candidate.title,
                                            color = colors.inkPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        Text(
                                            text = stationRoleShort(candidate),
                                            color = colors.inkMuted,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (isSelected) {
                                        Text(
                                            text = "✓",
                                            color = candidateAccent,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.ExtraBold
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
}

/**
 * Dynamic empty-chat welcome canvas rendered strictly inside the drawer surface
 * (outside any hazeSource capture subtree) so the 14-second ambient radial-gradient drift
 * remains GPU-cheap and never triggers Haze re-blurring.
 */
@Composable
private fun EmptyStationWelcomeCanvas(
    station: MarkStation,
    accentColor: Color,
    workSchedule: Map<String, String>,
    scheduleOverrides: Map<String, String>
) {
    val colors = LocalMarkColors.current
    val now = remember { Calendar.getInstance() }
    val resolvedPhase = remember(workSchedule, scheduleOverrides) {
        SchedulePhaseResolver.resolveCurrentPhase(
            workSchedule = workSchedule,
            now = now,
            scheduleOverrides = scheduleOverrides
        )
    }
    val dayOfYear = remember { now.get(Calendar.DAY_OF_YEAR) }
    val greetingPair = remember(station, resolvedPhase.phase, dayOfYear) {
        pickCuratedStationGreeting(
            station = station,
            phase = resolvedPhase.phase,
            daySeed = dayOfYear
        )
    }

    val infiniteTransition = rememberInfiniteTransition(label = "empty_chat_ambient")
    val driftPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 14_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "ambient_radial_drift"
    )

    Box(
        modifier = Modifier.fillMaxSize(),
        contentAlignment = Alignment.Center
    ) {
        // Calm drifting ambient radial gradients inside drawer surface
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val primaryCenter = Offset(
                x = w * (0.50f + 0.16f * cos(driftPhase)),
                y = h * (0.42f + 0.10f * sin(driftPhase))
            )
            val secondaryCenter = Offset(
                x = w * (0.50f - 0.18f * sin(driftPhase * 0.8f)),
                y = h * (0.58f - 0.10f * cos(driftPhase * 0.8f))
            )

            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        accentColor.copy(alpha = if (colors.isDark) 0.22f else 0.16f),
                        Color.Transparent
                    ),
                    center = primaryCenter,
                    radius = minOf(w, h) * 0.68f
                )
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        colors.accentPrimary.copy(alpha = if (colors.isDark) 0.12f else 0.10f),
                        Color.Transparent
                    ),
                    center = secondaryCenter,
                    radius = minOf(w, h) * 0.56f
                )
            )
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Surface(
                color = accentColor.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                shape = CircleShape,
                border = BorderStroke(1.dp, accentColor.copy(alpha = 0.42f)),
                modifier = Modifier.size(54.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    MarkLogoIcon(
                        tint = accentColor,
                        modifier = Modifier.size(28.dp)
                    )
                }
            }

            Surface(
                color = colors.drawerBg.copy(alpha = if (colors.isDark) 0.7f else 0.85f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, colors.borderSubtle)
            ) {
                Text(
                    text = "${resolvedPhase.phaseBadgeLabel} • ${station.title.uppercase()}",
                    color = accentColor,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                )
            }

            Text(
                text = greetingPair.first,
                color = colors.inkPrimary,
                fontSize = 19.sp,
                lineHeight = 25.sp,
                fontWeight = FontWeight.ExtraBold,
                textAlign = TextAlign.Center
            )

            Text(
                text = greetingPair.second,
                color = colors.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
                textAlign = TextAlign.Center
            )
        }
    }
}

private fun pickCuratedStationGreeting(
    station: MarkStation,
    phase: DayPhase,
    daySeed: Int
): Pair<String, String> {
    val effective = if (station == MarkStation.TASKER) MarkStation.OPS else station
    val variants: List<Pair<String, String>> = when (effective) {
        MarkStation.MAIN -> when (phase) {
            DayPhase.SLEEP_WINDOW -> listOf(
                "Still awake? Drop the thought." to "Tell me what's looping in your head and I'll park it cleanly for tomorrow.",
                "Late-night capture ready." to "One line is enough — I'll route tasks, reminders, or notes while you rest.",
                "Quiet hours on deck." to "Hand off anything you don't want to carry into sleep."
            )
            DayPhase.MORNING_WINDOW -> listOf(
                "Morning briefing is open." to "What's the single priority that makes today feel won?",
                "Fresh slate this morning." to "Ask for your shift outlook, quick captures, or a tightened top-three.",
                "Ready when you are." to "We can clear friction before the day picks up speed."
            )
            DayPhase.PRE_SHIFT_RAMP -> listOf(
                "Pre-shift runway is tight." to "Let's lock what matters before you clock in and defer the rest.",
                "Shift starts soon." to "Need a quick check on logistics, errands, or anything waiting after work?",
                "Cleared for launch." to "Drop any last-minute reminder before your shift begins."
            )
            DayPhase.ACTIVE_SHIFT -> listOf(
                "On shift — keeping it crisp." to "Give me a quick voice note or one-liner and I'll file it cleanly.",
                "Short-form mode active." to "Capture anything mid-shift without losing momentum.",
                "Holding down the desk." to "Send whatever pops up — I'll triage it for your wind-down."
            )
            DayPhase.POST_SHIFT_WIND_DOWN -> listOf(
                "Shift's in the books." to "Want to offload loose ends or set up tomorrow before you unplug?",
                "Time to decompress." to "Drop anything lingering from today so it doesn't follow you to bed.",
                "Evening wrap-up ready." to "Let's sweep today's leftovers and keep tomorrow light."
            )
            DayPhase.OFF_DAY_MORNING -> listOf(
                "Unrushed off-day morning." to "Want a light plan for today or just tackle one high-leverage item?",
                "No shift on the board." to "Pick your pace — errands, rest, or resetting the week ahead.",
                "Open runway today." to "Tell me what you'd love finished by tonight and we'll shape the day."
            )
            DayPhase.OFF_DAY_AFTERNOON -> listOf(
                "Midday check-in." to "How's the off-day flowing? We can rebalance tasks or leave space open.",
                "Afternoon reset available." to "Need a quick status sweep across home, errands, and tonight's plan?",
                "Halfway through the day off." to "Say the word if you want to knock out one clean win."
            )
            DayPhase.OFF_DAY_EVENING -> listOf(
                "Off-day evening check-in." to "Want to stage tomorrow's essentials so the next shift feels effortless?",
                "Winding down your day off." to "Let's lock any reminders or prep notes before tomorrow morning.",
                "Quiet evening desk." to "Capture what's next and enjoy the rest of your night."
            )
        }

        MarkStation.OPS, MarkStation.TASKER -> when (phase) {
            DayPhase.SLEEP_WINDOW -> listOf(
                "Park the schedule thought." to "Tell me what needs moving or reminding and I'll file it for morning.",
                "Overnight ops queue." to "Drop any deadline, shift change, or chore — zero friction.",
                "Night-desk intake open." to "Capture the errand now so you don't have to remember it at 8 AM."
            )
            DayPhase.MORNING_WINDOW, DayPhase.PRE_SHIFT_RAMP -> listOf(
                "Schedule & tasks aligned." to "Need to move a task, check calendar gaps, or log a shift override?",
                "Ops board is live." to "Tell me what's shifting today and I'll rebalance the week around it.",
                "Tightening today's queue." to "Ask to defer non-essentials or set a timed reminder before shift."
            )
            DayPhase.ACTIVE_SHIFT -> listOf(
                "Fast ops capture." to "Log a task, reminder, or shift tweak in one sentence.",
                "Mid-shift queue ready." to "Send it over — I'll assign the right day and protect your bandwidth.",
                "Zero-clutter triage." to "Tell me what just came up and where it should land."
            )
            DayPhase.POST_SHIFT_WIND_DOWN -> listOf(
                "Close out today's board." to "Want to roll unfinished tasks to your next off-day or check tomorrow's calendar?",
                "Post-shift sweep." to "Mark off wins and stage tomorrow's alarms or reminders.",
                "Clean slate for tomorrow." to "Let's tidy the task roster in thirty seconds."
            )
            DayPhase.OFF_DAY_MORNING -> listOf(
                "Off-day logistics ready." to "Want to batch errands, knock out weekly chores, or rebalance the week?",
                "Full calendar clarity." to "Ask what's due today or pull benched tasks back into play.",
                "Ops sprint or light day?" to "Tell me how much energy you have and I'll sequence the chores."
            )
            DayPhase.OFF_DAY_AFTERNOON, DayPhase.OFF_DAY_EVENING -> listOf(
                "Week-ahead checkpoint." to "Ready to inspect upcoming shifts, chores, or calendar events?",
                "Ops tune-up." to "Move anything that slipped today so Monday doesn't ambush you.",
                "Locking the next few days." to "Ask for a quick audit of open tasks and due chores."
            )
        }

        MarkStation.SOUS_CHEF -> when (phase) {
            DayPhase.SLEEP_WINDOW -> listOf(
                "Midnight kitchen note." to "Remembered something you're out of? I'll add it to the right store list.",
                "Pantry log is open." to "Drop a grocery item or meal idea now for tomorrow's run.",
                "Quiet kitchen desk." to "Jot down what's running low before you forget."
            )
            DayPhase.MORNING_WINDOW, DayPhase.PRE_SHIFT_RAMP -> listOf(
                "Morning mise en place." to "Need a fast breakfast idea from inventory or a shift-friendly prep plan?",
                "Kitchen inventory ready." to "Check what's thawed, log a quick grocery item, or plan tonight's plate.",
                "Fuel before the shift." to "Tell me what you're craving and I'll match it to what's on hand."
            )
            DayPhase.ACTIVE_SHIFT -> listOf(
                "Quick grocery capture." to "Running low on something? Name it and I'll route it to the right store.",
                "Thinking about dinner?" to "Ask what's fastest to pull together once you get home.",
                "Pantry desk on standby." to "Drop any ingredient note mid-shift."
            )
            DayPhase.POST_SHIFT_WIND_DOWN -> listOf(
                "Post-shift dinner ideas." to "Want the lowest-effort meal from what's already in the fridge?",
                "Late-night kitchen check." to "Mark what you cooked so I can decrement inventory automatically.",
                "Easy landing in the kitchen." to "Ask for a 15-minute plate or log leftovers."
            )
            DayPhase.OFF_DAY_MORNING -> listOf(
                "Off-day provisioning." to "Ready to lock this week's 5 dinners and build your store-grouped grocery run?",
                "Fresh prep window." to "Let's audit fridge inventory first so nothing goes to waste.",
                "Sous Chef on the line." to "Want recipe ideas from what you have or a clean meal plan draft?"
            )
            DayPhase.OFF_DAY_AFTERNOON, DayPhase.OFF_DAY_EVENING -> listOf(
                "Dinner & prep station." to "Ready to cook a step-by-step recipe or finalize tomorrow's meal prep?",
                "Evening kitchen check." to "Log groceries you just unpacked or check what's next on the meal plan.",
                "Batch-prep ready." to "Ask how to stretch tonight's cooking into easy shift lunches."
            )
        }

        MarkStation.COACH -> when (phase) {
            DayPhase.SLEEP_WINDOW -> listOf(
                "Recovery starts with sleep." to "Log a quick check-in or note how the body feels before lights out.",
                "Late-night recovery note." to "Want to dial tomorrow's session back if sleep is short?",
                "Rest is training too." to "Drop any soreness note and we'll adjust tomorrow's load."
            )
            DayPhase.MORNING_WINDOW, DayPhase.PRE_SHIFT_RAMP -> listOf(
                "Morning readiness check." to "How's energy and soreness? Let's scale today's habits or session to fit your shift.",
                "Protect the streak." to "Even a 15-minute mobility or zone-2 hit counts on a shift day.",
                "Coach is on deck." to "Log morning habits or tune your warm-up before work."
            )
            DayPhase.ACTIVE_SHIFT -> listOf(
                "Hydration & posture check." to "Drop a quick habit log or note how energy is holding up on shift.",
                "Micro-win mode." to "Tell me what habit you just knocked out and I'll update your streak.",
                "Steady pacing." to "Track water, steps, or recovery cues in one line."
            )
            DayPhase.POST_SHIFT_WIND_DOWN -> listOf(
                "Post-shift recovery." to "Want a 5-minute decompression stretch or to log today's habits?",
                "Log the day's effort." to "Check off your streaks and note sleep readiness for tonight.",
                "Downshift cleanly." to "Tell me how your legs and focus feel after the shift."
            )
            DayPhase.OFF_DAY_MORNING -> listOf(
                "Prime training window." to "No shift today — want to push a quality workout or lock in deep recovery?",
                "Off-day energy check." to "Let's check your weekly habit streaks and set today's target.",
                "Green light for movement." to "Tell me what you're training today and I'll track the progress."
            )
            DayPhase.OFF_DAY_AFTERNOON, DayPhase.OFF_DAY_EVENING -> listOf(
                "Afternoon movement & habits." to "Still time to close out today's streaks or hit a light recovery session.",
                "Weekly momentum check." to "Want a snapshot of your habit consistency so far this week?",
                "Evening stretch & review." to "Log today's training and set up strong recovery before tomorrow."
            )
        }

        MarkStation.ODYSSEUS -> when (phase) {
            DayPhase.SLEEP_WINDOW -> listOf(
                "Late-night curiosity." to "Drop a topic or link — I'll research it and file a clean Vault note.",
                "Quiet lab bench." to "Park a rabbit hole now and read the synthesis with fresh eyes tomorrow.",
                "Vault archive ready." to "Ask a question across your notes or queue a deep dive."
            )
            DayPhase.MORNING_WINDOW, DayPhase.PRE_SHIFT_RAMP -> listOf(
                "Research desk is live." to "Need a sharp comparison, web lookup, or synthesis from your Vault?",
                "Morning deep-dive." to "Queue a topic for tonight's brief, update a project, or ask anything.",
                "Second brain online." to "Surface past notes or kick off a clean research brief."
            )
            DayPhase.ACTIVE_SHIFT -> listOf(
                "Fast research capture." to "Drop a question mid-shift and I'll synthesize a crisp brief.",
                "On-demand lookup." to "Need a quick fact, comparison, or Vault reference? Fire away.",
                "Odysseus standing by." to "Send a URL or topic to explore without breaking focus."
            )
            DayPhase.POST_SHIFT_WIND_DOWN -> listOf(
                "Evening exploration." to "Unwind with a deep dive or connect dots across your recent Vault notes.",
                "Synthesis window." to "Ask me to summarize a topic or turn rough notes into a clean doc.",
                "Calm research bench." to "What's been sparking your curiosity today?"
            )
            DayPhase.OFF_DAY_MORNING -> listOf(
                "Deep-work runway." to "Great morning for a focused research brief, project milestone, or interactive mini-app.",
                "Open lab session." to "Let's dig into a big question and save structured findings to your Vault.",
                "Odysseus ready to sail." to "Point me at a topic, project, or Vault folder to investigate."
            )
            DayPhase.OFF_DAY_AFTERNOON, DayPhase.OFF_DAY_EVENING -> listOf(
                "Afternoon research sprint." to "Compare options, dig into source material, or map connections in your Vault.",
                "Second-brain synthesis." to "Ask what your Vault already knows or launch a fresh web sweep.",
                "Lab bench open." to "Drop a question and I'll bring back signal, not noise."
            )
        }
    }

    val index = ((daySeed + effective.ordinal * 7 + phase.ordinal * 3) and 0x7FFFFFFF) % variants.size
    return variants[index]
}

internal data class ParsedChatContent(
    val cleanedText: String,
    val fileTokens: List<String>
)

private val CHAT_FILE_TOKEN_REGEX = Regex("""\[FILE:([^\]]+)]""")
private val INLINE_MD_TOKEN_REGEX = Regex("""(\[[^\]\n]+\]\(https?://[^)\s]+\)|\*\*[^*\n]+\*\*|`[^`\n]+`|\*[^*\n]+\*)""")
private val MD_HTTP_LINK_REGEX = Regex("""^\[([^\]\n]+)\]\((https?://[^)\s]+)\)$""")

/**
 * Extracts `[FILE:path]` tokens out of an assistant reply so they render as tappable glass chips
 * instead of raw inline markers.
 */
internal fun parseChatMarkdownAndFiles(rawText: String): ParsedChatContent {
    val files = CHAT_FILE_TOKEN_REGEX
        .findAll(rawText)
        .map { it.groupValues[1].trim() }
        .filter { it.isNotBlank() }
        .distinct()
        .toList()
    val cleaned = rawText
        .replace(CHAT_FILE_TOKEN_REGEX, "")
        .replace(Regex("""[ \t]+\."""), ".")
        .replace(Regex("""[ \t]{2,}"""), " ")
        .replace(Regex("""\n{3,}"""), "\n\n")
        .trim()
    return ParsedChatContent(cleanedText = cleaned, fileTokens = files)
}

/**
 * Renders lightweight Markdown (`## Headings`, `**bold**`, `*italic*`, bullet lists, inline `` `code` ``)
 * cleanly into a Compose [AnnotatedString] for drawer and chat bubbles.
 */
internal fun buildChatMarkdownAnnotatedString(
    text: String,
    colors: MarkColors,
    baseTextColor: Color
): AnnotatedString {
    return buildAnnotatedString {
        val lines = text.lines()
        lines.forEachIndexed { lineIdx, rawLine ->
            val trimmed = rawLine.trimStart()
            when {
                trimmed.startsWith("### ") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.accentCyan,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    ) {
                        appendInlineMarkdown(trimmed.removePrefix("### ").trim(), colors, colors.accentCyan)
                    }
                }
                trimmed.startsWith("## ") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.inkPrimary,
                            fontSize = 14.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    ) {
                        appendInlineMarkdown(trimmed.removePrefix("## ").trim(), colors, colors.inkPrimary)
                    }
                }
                trimmed.startsWith("# ") -> {
                    withStyle(
                        SpanStyle(
                            color = colors.inkPrimary,
                            fontSize = 15.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    ) {
                        appendInlineMarkdown(trimmed.removePrefix("# ").trim(), colors, colors.inkPrimary)
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    withStyle(SpanStyle(color = colors.accentPrimary, fontWeight = FontWeight.Bold)) {
                        append("  • ")
                    }
                    appendInlineMarkdown(trimmed.drop(2).trim(), colors, baseTextColor)
                }
                else -> {
                    appendInlineMarkdown(rawLine, colors, baseTextColor)
                }
            }
            if (lineIdx < lines.lastIndex) append("\n")
        }
    }
}

private fun AnnotatedString.Builder.appendInlineMarkdown(
    line: String,
    colors: MarkColors,
    baseTextColor: Color
) {
    var cursor = 0
    for (match in INLINE_MD_TOKEN_REGEX.findAll(line)) {
        if (match.range.first > cursor) {
            withStyle(SpanStyle(color = baseTextColor)) {
                append(line.substring(cursor, match.range.first))
            }
        }
        val token = match.value
        val linkMatch = MD_HTTP_LINK_REGEX.matchEntire(token)
        when {
            linkMatch != null -> {
                val label = linkMatch.groupValues[1]
                val url = linkMatch.groupValues[2]
                if (url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)) {
                    withLink(
                        LinkAnnotation.Url(
                            url = url,
                            styles = TextLinkStyles(
                                style = SpanStyle(
                                    color = colors.accentCyan,
                                    fontWeight = FontWeight.SemiBold,
                                    textDecoration = TextDecoration.Underline
                                )
                            )
                        )
                    ) {
                        append(label)
                    }
                } else {
                    withStyle(SpanStyle(color = baseTextColor)) { append(label) }
                }
            }
            token.startsWith("**") && token.endsWith("**") && token.length > 4 -> {
                withStyle(SpanStyle(color = baseTextColor, fontWeight = FontWeight.Bold)) {
                    append(token.substring(2, token.length - 2))
                }
            }
            token.startsWith("`") && token.endsWith("`") && token.length > 2 -> {
                withStyle(
                    SpanStyle(
                        color = colors.accentCyan,
                        fontFamily = FontFamily.Monospace,
                        fontSize = 12.sp,
                        background = colors.drawerBg.copy(alpha = if (colors.isDark) 0.72f else 0.60f)
                    )
                ) {
                    append(" ${token.substring(1, token.length - 1)} ")
                }
            }
            token.startsWith("*") && token.endsWith("*") && token.length > 2 -> {
                withStyle(SpanStyle(color = baseTextColor, fontStyle = FontStyle.Italic)) {
                    append(token.substring(1, token.length - 1))
                }
            }
            else -> {
                withStyle(SpanStyle(color = baseTextColor)) {
                    append(token)
                }
            }
        }
        cursor = match.range.last + 1
    }
    if (cursor < line.length) {
        withStyle(SpanStyle(color = baseTextColor)) {
            append(line.substring(cursor))
        }
    }
}

@Composable
internal fun ZeroNetworkProofPill(
    repository: VaultRepository,
    preferences: MarkPreferences,
    compact: Boolean = false,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val colors = LocalMarkColors.current
    val activeProvider by NetworkProofMonitor.activeWebProvider.collectAsState()
    var sessionTx by remember { mutableLongStateOf(NetworkProofMonitor.sessionTxBytes()) }
    var sessionRx by remember { mutableLongStateOf(NetworkProofMonitor.sessionRxBytes()) }
    var airGapped by remember { mutableStateOf(NetworkProofMonitor.isAirGapped(context)) }
    var showProofPopover by remember { mutableStateOf(false) }

    LaunchedEffect(activeProvider, preferences.offlineHardGate, showProofPopover) {
        while (true) {
            sessionTx = NetworkProofMonitor.sessionTxBytes()
            sessionRx = NetworkProofMonitor.sessionRxBytes()
            airGapped = NetworkProofMonitor.isAirGapped(context)
            delay(if (activeProvider != null || showProofPopover) 800L else 2500L)
        }
    }

    val isSearchingWeb = !activeProvider.isNullOrBlank()
    val pulseTransition = rememberInfiniteTransition(label = "net_proof_pulse")
    val pulseAlpha by pulseTransition.animateFloat(
        initialValue = 0.45f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "net_proof_dot_alpha"
    )

    val txFormatted = NetworkProofMonitor.formatBytes(sessionTx)
    val dotColor = when {
        isSearchingWeb -> colors.accentAmber
        preferences.offlineHardGate -> colors.accentEmerald
        airGapped -> colors.accentEmerald
        sessionTx == 0L -> colors.accentEmerald
        else -> colors.accentCyan
    }
    val pillLabel = when {
        isSearchingWeb -> "Web • $activeProvider"
        preferences.offlineHardGate -> "Local Lock • $txFormatted"
        airGapped -> "Air-Gapped • $txFormatted"
        else -> "Local • $txFormatted"
    }

    Surface(
        color = when {
            isSearchingWeb -> colors.accentAmber.copy(alpha = if (colors.isDark) 0.18f else 0.14f)
            preferences.offlineHardGate -> colors.accentEmerald.copy(alpha = if (colors.isDark) 0.16f else 0.12f)
            else -> colors.drawerSurface.copy(alpha = if (colors.isDark) 0.88f else 0.92f)
        },
        shape = RoundedCornerShape(50),
        border = BorderStroke(
            1.dp,
            when {
                isSearchingWeb -> colors.accentAmber.copy(alpha = 0.70f)
                preferences.offlineHardGate || sessionTx == 0L -> colors.accentEmerald.copy(alpha = 0.55f)
                else -> colors.borderSubtle
            }
        ),
        modifier = modifier
            .height(if (compact) 26.dp else 32.dp)
            .widthIn(max = if (compact) 96.dp else 184.dp)
            .tactilePressScale()
            .clickable { showProofPopover = true }
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 6.dp),
            modifier = Modifier.padding(horizontal = if (compact) 7.dp else 10.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(if (compact) 6.dp else 7.dp)
                    .clip(CircleShape)
                    .background(dotColor.copy(alpha = if (isSearchingWeb) pulseAlpha else 1f))
            )
            if (compact) {
                Text(
                    text = when {
                        isSearchingWeb -> "Web"
                        preferences.offlineHardGate -> "Lock"
                        else -> txFormatted
                    },
                    color = if (isSearchingWeb) colors.accentAmber else colors.inkPrimary,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            } else {
                Text(
                    text = pillLabel,
                    color = if (isSearchingWeb) colors.accentAmber else colors.inkPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }

    if (showProofPopover) {
        ZeroNetworkProofPopoverDialog(
            repository = repository,
            preferences = preferences,
            sessionTxBytes = sessionTx,
            sessionRxBytes = sessionRx,
            airGapped = airGapped,
            activeProvider = activeProvider,
            onDismiss = { showProofPopover = false }
        )
    }
}

@Composable
private fun ZeroNetworkProofPopoverDialog(
    repository: VaultRepository,
    preferences: MarkPreferences,
    sessionTxBytes: Long,
    sessionRxBytes: Long,
    airGapped: Boolean,
    activeProvider: String?,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val chatModel by LlmEngine.activeChatModelName.collectAsState()
    val embedModel by LlmEngine.activeEmbedModelName.collectAsState()

    val statusHeadline = when {
        !activeProvider.isNullOrBlank() -> "Outbound Web Search Active ($activeProvider)"
        preferences.offlineHardGate -> "Offline Hard-Gate Engaged (Local-Only Lock)"
        airGapped -> "Device Air-Gapped • Zero Active Network"
        sessionTxBytes == 0L -> "Verified Local-Only Session • 0 B Sent"
        else -> "Local Inference • User-Initiated Web Used"
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.modalBg,
        titleContentColor = colors.inkPrimary,
        textContentColor = colors.inkSecondary,
        title = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(
                            if (!activeProvider.isNullOrBlank()) colors.accentAmber else colors.accentEmerald
                        )
                )
                Text(
                    text = "Zero-Network Proof",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = statusHeadline,
                    color = if (!activeProvider.isNullOrBlank()) colors.accentAmber else colors.accentEmerald,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )

                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = "KERNEL TRAFFICSTATS (THIS SESSION)",
                            color = colors.inkMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "Tx: ${NetworkProofMonitor.formatBytes(sessionTxBytes)}  •  Rx: ${NetworkProofMonitor.formatBytes(sessionRxBytes)}",
                            color = colors.inkPrimary,
                            fontSize = 13.sp,
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }

                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "ACTIVE LOCAL ON-DEVICE MODELS",
                            color = colors.inkMuted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = "• Chat: Gemma 4 E4B ($chatModel)",
                            color = colors.inkPrimary,
                            fontSize = 11.sp
                        )
                        Text(
                            text = "• Embeddings: EmbeddingGemma 2 ($embedModel)",
                            color = colors.inkPrimary,
                            fontSize = 11.sp
                        )
                    }
                }

                HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "Offline Hard-Gate",
                            color = colors.inkPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Blocks every HttpURLConnection inside WebSearchClient before opening a socket.",
                            color = colors.inkMuted,
                            fontSize = 10.sp
                        )
                    }
                    Switch(
                        checked = preferences.offlineHardGate,
                        onCheckedChange = { enabled -> repository.setOfflineHardGate(enabled) },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = colors.heroInk,
                            checkedTrackColor = colors.accentEmerald
                        )
                    )
                }

                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = "Outbound allowlist: WebSearchClient only — 0 analytics, 0 crash reporters, 0 cloud LLM SDKs.",
                        color = colors.inkSecondary,
                        fontSize = 10.sp,
                        modifier = Modifier.padding(9.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done", color = colors.accentCyan, fontWeight = FontWeight.Bold)
            }
        }
    )
}


