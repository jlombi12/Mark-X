package com.example.mark2.ui.dashboard

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.*
import com.example.mark2.domain.CaptureRouter
import com.example.mark2.domain.MarkEvalHarness
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.domain.SchedulePhaseResolver
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.OfflineAudioRecorder
import com.example.mark2.ui.theme.LocalHazeState
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.LocalQualityMode
import com.example.mark2.ui.theme.MarkAnimatedSkyBackdrop
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.MarkTheme
import com.example.mark2.ui.theme.MarkThemeMode
import com.example.mark2.ui.theme.UniversalMarkChatButton
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.markGlass
import com.example.mark2.ui.theme.tactilePressScale
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
// --- FROSTED CERULEAN GLASSMORPHIC PALETTE (Legacy tokens for secondary dialogs) ---
private val GlassLightTop = Color(0xFF86C2F0)
private val GlassMid = Color(0xFF6AA6D8)

private val GlassPanelDark = Color(0xFF1A1130)      // Deep Purple Frosted Glass
private val GlassInputDark = Color(0xFF241842)      // Deep Purple Input Surface
private val ObsidianPurple = Color(0xFFC084FC)      // Crisp Lavender-Purple Accent

private val GlassBorderWhite = Color.White.copy(alpha = 0.42f)
private val GlassBorderSubtle = Color.White.copy(alpha = 0.22f)
private val GlassRowSurface = Color.White.copy(alpha = 0.16f)
private val OffDayTeal = Color(0xFF4CA6A8)
private val CyanHighlight = Color(0xFF38BDF8)
private val GoldPrep = Color(0xFFFBBF24)
private val EmeraldOff = Color(0xFF34D399)
private val ShredCoral = Color(0xFFF87171)
private val SynapseDarkPill = Color(0xFF1E293B)
private val TextCrispWhite = Color(0xFFF8FAFC)
private val TextSoftWhite = Color.White.copy(alpha = 0.82f)
private val TextMutedWhite = Color.White.copy(alpha = 0.62f)
// ---

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun DashboardScreen(
    repository: VaultRepository,
    captureRouter: CaptureRouter
) {
    val activeTasks by repository.activeTasks.collectAsState()
    val chores by repository.chores.collectAsState()
    val habits by repository.habits.collectAsState()
    val groceries by repository.groceries.collectAsState()
    val workSchedule: Map<String, String> by repository.workSchedule.collectAsState()
    val scheduleOverrides by repository.scheduleOverrides.collectAsState()
    val followups by repository.followups.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val recentSession by repository.recentSession.collectAsState()
    val backendStatus by LlmEngine.backendStatus.collectAsState()
    
    val chatSessions by repository.chatSessions.collectAsState()
    val activeSessionId by repository.activeSessionId.collectAsState()
    val activeStation by repository.activeStation.collectAsState()
    val proposals by repository.proposals.collectAsState()
    val resolvedProposalStates = remember(proposals) {
        proposals.associate { it.id to it.status }
    }
    // 4 Specialist Workspaces: 0 = Sous Chef, 1 = Ops (Today + Week Ahead), 2 = Coach, 3 = Odysseus
    val pagerState = rememberPagerState(initialPage = 1, pageCount = { 4 })
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var selectedSousChefTab by rememberSaveable { mutableIntStateOf(0) }
    var isGlobalAddOpen by remember { mutableStateOf(false) }

    val skyProgress = remember { Animatable(0f) }
    val isSkyVaultOpen by remember { derivedStateOf { skyProgress.value > 0.02f } }
    val isSkyVaultSettledOpen by remember { derivedStateOf { skyProgress.value > 0.5f } }
    var rootHeightPx by remember { mutableFloatStateOf(2000f) }
    var brainVaultTargetFile by remember { mutableStateOf<java.io.File?>(null) }
    var brainVaultInitialTab by remember { mutableStateOf("Nodes") }
    var showMarkVModal by remember { mutableStateOf(false) }
    var showVoiceStudio by remember { mutableStateOf(false) }
    var showAutomationsModal by remember { mutableStateOf(false) }
    var showOnboardingPreview by rememberSaveable { mutableStateOf(false) }
    val shouldAutoShowOnboarding by repository.shouldAutoShowOnboarding.collectAsState()

    fun openSkyVault(targetFile: File? = null, initialTab: String = "Nodes") {
        brainVaultTargetFile = targetFile
        brainVaultInitialTab = initialTab
        scope.launch {
            skyProgress.animateTo(1f, animationSpec = MarkMotionTokens.DrawerSnapSpring)
        }
    }

    fun closeSkyVault(clearTargetFile: Boolean = true) {
        if (clearTargetFile) brainVaultTargetFile = null
        scope.launch {
            skyProgress.animateTo(0f, animationSpec = MarkMotionTokens.DrawerSnapSpring)
        }
    }

    var activeArtifact by remember { mutableStateOf<PrepArtifact?>(null) }
    var activeArtifactEditMode by remember { mutableStateOf(false) }
    var slideOverStation by remember { mutableStateOf<MarkStation?>(null) }
    var drawerInitialShowHistory by remember { mutableStateOf(false) }
    var drawerPrefillDraft by remember { mutableStateOf("") }

    fun openStationDrawer(
        station: MarkStation,
        openHistory: Boolean = false,
        prefillDraft: String = ""
    ) {
        drawerInitialShowHistory = openHistory
        if (prefillDraft.isNotBlank()) drawerPrefillDraft = prefillDraft
        repository.selectStation(station)
        slideOverStation = station
    }

    // Foreground sync: 30d calendar, 24h proposal auto-approve, and 30d Horizon Radar
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
            if (event == androidx.lifecycle.Lifecycle.Event.ON_RESUME) {
                scope.launch { repository.runForegroundMaintenance() }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Vertical Pager for Ops workspace: Page 0 = Today Overview, Page 1 = Week Ahead
    val briefingVerticalPager = rememberPagerState(initialPage = 0, pageCount = { 2 })

    // Collapse back to compact card when switching horizontal panes
    LaunchedEffect(pagerState.currentPage) {
        isGlobalAddOpen = false
        if (pagerState.currentPage != 1 && briefingVerticalPager.currentPage != 0) {
            briefingVerticalPager.scrollToPage(0)
        }
    }

    // Continuous 0f..1f parallax expansion progress driven directly by the Ops vertical swipe
    val expansionProgress = if (pagerState.currentPage == 1) {
        (briefingVerticalPager.currentPage + briefingVerticalPager.currentPageOffsetFraction).coerceIn(0f, 1f)
    } else {
        0f
    }

    val horizontalPeekPadding = (24f * (1f - expansionProgress)).dp

// Automatically split any multi-line clumped tasks in tasks.json on startup
    LaunchedEffect(activeTasks.size) {
        com.example.mark2.domain.ActionDispatcher.sanitizeClumpedItems(repository)
    }

    LaunchedEffect(Unit) {
        val activity = context as? Activity
        val openDirect = activity?.intent?.getBooleanExtra(
            com.example.mark2.core.MarkNotificationHelper.EXTRA_OPEN_CHAT_DIRECT,
            false
        ) == true
        val openSessionId = activity?.intent?.getStringExtra(
            com.example.mark2.core.MarkNotificationHelper.EXTRA_SESSION_ID
        )
        if (openDirect && !openSessionId.isNullOrBlank()) {
            val matchedStation = MarkStation.activeStations.firstOrNull {
                it.sessionFileName == openSessionId
            } ?: MarkStation.MAIN
            repository.selectChatSession(openSessionId)
            drawerInitialShowHistory = false
            slideOverStation = matchedStation
            activity?.intent?.removeExtra(com.example.mark2.core.MarkNotificationHelper.EXTRA_OPEN_CHAT_DIRECT)
            activity?.intent?.removeExtra(com.example.mark2.core.MarkNotificationHelper.EXTRA_SESSION_ID)
        } else if (activity?.intent?.getBooleanExtra("EXTRA_OPEN_CHAT_CATALOG", false) == true) {
            openStationDrawer(MarkStation.MAIN, openHistory = true)
            activity.intent?.removeExtra("EXTRA_OPEN_CHAT_CATALOG")
        }
        if (repository.activeSessionId.value.isNullOrBlank()) {
            repository.selectStation(MarkStation.MAIN)
        }
    }
    val hazeState = rememberHazeState()
    val isQualityMode = preferences.powerMode == "QUALITY"
    val themeMode = remember(preferences.themeMode) {
        MarkThemeMode.fromStorage(preferences.themeMode)
    }

    val contextualStation = when {
        isSkyVaultOpen -> MarkStation.ODYSSEUS
        pagerState.currentPage == 0 -> MarkStation.SOUS_CHEF
        pagerState.currentPage == 1 && briefingVerticalPager.currentPage == 1 -> MarkStation.OPS
        pagerState.currentPage == 1 -> MarkStation.MAIN
        pagerState.currentPage == 2 -> MarkStation.COACH
        pagerState.currentPage == 3 -> MarkStation.ODYSSEUS
        else -> activeStation
    }

    BackHandler(enabled = isSkyVaultOpen && activeArtifact == null && slideOverStation == null) {
        closeSkyVault(clearTargetFile = true)
    }

    MarkTheme(themeMode = themeMode) {
        val colors = LocalMarkColors.current

        CompositionLocalProvider(
            LocalHazeState provides hazeState,
            LocalQualityMode provides isQualityMode
        ) {
            SharedTransitionLayout {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onSizeChanged { size ->
                            if (size.height > 0) rootHeightPx = size.height.toFloat()
                        }
                ) {
                    // 1. SIBLING ANIMATED SHARED SKY BACKDROP (Captured by hazeSource; draw-phase drift + sky parallax)
                    MarkAnimatedSkyBackdrop(
                        skyProgress = skyProgress.value,
                        colors = colors,
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(state = hazeState)
                    )

                    // 2. FOREGROUND CONTENT LAYER (Glides smoothly below the horizon as skyProgress -> 1f)
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                val p = skyProgress.value
                                translationY = rootHeightPx * p
                                val s = 1f - 0.04f * p
                                scaleX = s
                                scaleY = s
                                alpha = (1f - p * 1.15f).coerceIn(0f, 1f)
                            }
                            .statusBarsPadding()
                            .navigationBarsPadding()
                    ) {
                        // Top Utility Chrome — pull down 1:1 to tilt head up into the Sky Vault,
                        // or tap 📚 Library pill. Row 1 reserves right edge for pinned UniversalMarkChatButton;
                        // Row 2 gives all 4 workspace pills full width so narrow screens never clip mid-letter.
                        AnimatedVisibility(visible = expansionProgress < 0.65f) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .pointerInput(rootHeightPx) {
                                        var lastDragDelta = 0f
                                        detectVerticalDragGestures(
                                            onDragStart = { lastDragDelta = 0f },
                                            onVerticalDrag = { _, dragAmount ->
                                                lastDragDelta = dragAmount
                                                val next = (skyProgress.value + dragAmount / rootHeightPx).coerceIn(0f, 1f)
                                                scope.launch { skyProgress.snapTo(next) }
                                            },
                                            onDragEnd = {
                                                val shouldOpen = skyProgress.value > 0.24f || lastDragDelta > 14f
                                                scope.launch {
                                                    skyProgress.animateTo(
                                                        targetValue = if (shouldOpen) 1f else 0f,
                                                        animationSpec = MarkMotionTokens.DrawerSnapSpring
                                                    )
                                                }
                                            },
                                            onDragCancel = {
                                                val shouldOpen = skyProgress.value > 0.24f
                                                scope.launch {
                                                    skyProgress.animateTo(
                                                        targetValue = if (shouldOpen) 1f else 0f,
                                                        animationSpec = MarkMotionTokens.DrawerSnapSpring
                                                    )
                                                }
                                            }
                                        )
                                    }
                                    .padding(top = 6.dp, bottom = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                // Row 1: Version/Settings, Telemetry Pill, and Library trigger
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(start = 14.dp, end = 62.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Surface(
                                        color = Color.Transparent,
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(1.dp, colors.borderStrong),
                                        modifier = Modifier
                                            .tactilePressScale()
                                            .markBlur(blurRadiusDp = 16.dp, cornerRadius = 50.dp)
                                            .clickable { showMarkVModal = true }
                                    ) {
                                        Text(
                                            text = MarkConfig.APP_VERSION_BADGE,
                                            color = colors.inkPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                        )
                                    }

                                    ZeroNetworkProofPill(
                                        repository = repository,
                                        preferences = preferences,
                                        compact = true,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )

                                    Surface(
                                        color = if (colors.isDark) colors.drawerSurface.copy(alpha = 0.90f) else colors.inactivePillBg,
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(
                                            1.dp,
                                            if (colors.isDark) colors.accentCyan.copy(alpha = 0.55f) else colors.borderSubtle
                                        ),
                                        modifier = Modifier
                                            .tactilePressScale()
                                            .clickable { openSkyVault(targetFile = null, initialTab = "Nodes") }
                                    ) {
                                        Text(
                                            text = "📚 ${MarkWorkspacePage.LIBRARY.label}",
                                            color = colors.inkPrimary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                        )
                                    }
                                }

                                // Row 2: Full-width Workspace Tab Strip (all 4 pills fit cleanly with zero edge clip)
                                val tabStripScrollState = rememberScrollState()
                                val tabBounds = remember { mutableStateMapOf<Int, Pair<Int, Int>>() }
                                var tabStripViewportWidth by remember { mutableIntStateOf(0) }

                                LaunchedEffect(pagerState.currentPage, tabStripViewportWidth, tabBounds.size) {
                                    val bounds = tabBounds[pagerState.currentPage] ?: return@LaunchedEffect
                                    val (tabLeft, tabWidth) = bounds
                                    if (tabStripViewportWidth > 0) {
                                        val tabRight = tabLeft + tabWidth
                                        val targetScroll = when {
                                            tabLeft < tabStripScrollState.value ->
                                                (tabLeft - 12).coerceAtLeast(0)
                                            tabRight > tabStripScrollState.value + tabStripViewportWidth ->
                                                (tabRight - tabStripViewportWidth + 16).coerceAtLeast(0)
                                            else -> tabStripScrollState.value
                                        }
                                        if (targetScroll != tabStripScrollState.value) {
                                            tabStripScrollState.animateScrollTo(targetScroll)
                                        }
                                    }
                                }

                                val density = LocalDensity.current
                                val fadePx = with(density) { 14.dp.toPx() }

                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp)
                                        .onSizeChanged { tabStripViewportWidth = it.width }
                                        .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
                                        .drawWithContent {
                                            drawContent()
                                            val maxScroll = tabStripScrollState.maxValue
                                                .takeIf { it < Int.MAX_VALUE } ?: 0
                                            if (maxScroll > 0) {
                                                val leftEdgeAlpha = 1f - (tabStripScrollState.value / fadePx).coerceIn(0f, 1f)
                                                val rightRemaining = (maxScroll - tabStripScrollState.value).coerceAtLeast(0)
                                                val rightEdgeAlpha = 1f - (rightRemaining / fadePx).coerceIn(0f, 1f)
                                                val fadeStop = (fadePx / size.width.coerceAtLeast(1f)).coerceIn(0.01f, 0.16f)
                                                drawRect(
                                                    brush = Brush.horizontalGradient(
                                                        0f to Color.Black.copy(alpha = leftEdgeAlpha),
                                                        fadeStop to Color.Black,
                                                        (1f - fadeStop) to Color.Black,
                                                        1f to Color.Black.copy(alpha = rightEdgeAlpha)
                                                    ),
                                                    blendMode = BlendMode.DstIn
                                                )
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .horizontalScroll(tabStripScrollState),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        MarkWorkspacePage.pagerPages.forEach { page ->
                                            val idx = page.pagerIndex ?: return@forEach
                                            val selected = pagerState.currentPage == idx
                                            Surface(
                                                color = if (selected) colors.activePillBg else Color.Transparent,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (selected) colors.activePillBg else colors.borderSubtle
                                                ),
                                                modifier = Modifier
                                                    .onGloballyPositioned { coords ->
                                                        tabBounds[idx] = coords.positionInParent().x.toInt() to coords.size.width
                                                    }
                                                    .tactilePressScale()
                                                    .then(
                                                        if (!selected) {
                                                            Modifier.markBlur(blurRadiusDp = 14.dp, cornerRadius = 50.dp)
                                                        } else Modifier
                                                    )
                                                    .clickable {
                                                        scope.launch { pagerState.animateScrollToPage(idx) }
                                                    }
                                            ) {
                                                Text(
                                                    text = page.label,
                                                    color = if (selected) colors.activePillInk else colors.inactivePillInk,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.5.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 4 Specialist Workspaces (Sous Chef · Ops · Coach · Odysseus)
                        HorizontalPager(
                            state = pagerState,
                            beyondViewportPageCount = 1,
                            userScrollEnabled = expansionProgress < 0.5f,
                            contentPadding = PaddingValues(horizontal = horizontalPeekPadding),
                            pageSpacing = (16f * (1f - expansionProgress)).dp,
                            modifier = Modifier.weight(1f).fillMaxWidth()
                        ) { page ->
                            val pageExpansion = when (page) {
                                1 -> (briefingVerticalPager.currentPage + briefingVerticalPager.currentPageOffsetFraction).coerceIn(0f, 1f)
                                else -> 0f
                            }
                            val dynamicCorner = (26f * (1f - pageExpansion)).dp

                            Box(
                                modifier = Modifier.fillMaxSize(),
                                contentAlignment = Alignment.Center
                            ) {
                                Card(
                                    shape = RoundedCornerShape(dynamicCorner),
                                    colors = CardDefaults.cardColors(containerColor = Color.Transparent),
                                    elevation = CardDefaults.cardElevation(defaultElevation = 0.dp),
                                    border = BorderStroke(
                                        width = (1.5f * (1f - pageExpansion)).dp,
                                        color = colors.borderGlass
                                    ),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .fillMaxHeight(0.90f + (0.10f * pageExpansion))
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .markGlass(cornerRadius = dynamicCorner)
                                            .padding(horizontal = 16.dp)
                                    ) {
                                        when (page) {
                                            // PAGE 0: Sous Chef Workspace
                                            0 -> {
                                                SousChefPane(
                                                    repository = repository,
                                                    selectedTab = selectedSousChefTab,
                                                    onSelectTab = { selectedSousChefTab = it },
                                                    onOpenVaultFile = { relPath ->
                                                        openSkyVault(
                                                            targetFile = repository.resolveOrCreateLivingDoc(relPath),
                                                            initialTab = "Folders"
                                                        )
                                                    },
                                                    onOpenStationChat = { st -> openStationDrawer(st) }
                                                )
                                            }

                                            // PAGE 1: Ops Workspace (Today Overview -> Swipe Up into Week Ahead)
                                            1 -> {
                                                VerticalPager(
                                                    state = briefingVerticalPager,
                                                    modifier = Modifier.fillMaxSize()
                                                ) { vPage ->
                                                    if (vPage == 0) {
                                                        Column(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .padding(vertical = 12.dp),
                                                            verticalArrangement = Arrangement.SpaceBetween
                                                        ) {
                                                            TodayOverviewPane(
                                                                modifier = Modifier.weight(1f),
                                                                repository = repository,
                                                                captureRouter = captureRouter,
                                                                activeTasks = activeTasks,
                                                                workSchedule = workSchedule,
                                                                onStepInsideWeek = {
                                                                    scope.launch { briefingVerticalPager.animateScrollToPage(1) }
                                                                },
                                                                onLaunchArtifact = { activeArtifact = it },
                                                                onOpenStationChat = { st -> openStationDrawer(st) },
                                                                onOpenVaultFile = { relPath ->
                                                                    openSkyVault(
                                                                        targetFile = repository.resolveOrCreateLivingDoc(relPath),
                                                                        initialTab = "Folders"
                                                                    )
                                                                }
                                                            )
                                                            Text(
                                                                text = "⌃ Swipe up for Week Ahead",
                                                                color = colors.inkSecondary,
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier
                                                                    .align(Alignment.CenterHorizontally)
                                                                    .clickable {
                                                                        scope.launch { briefingVerticalPager.animateScrollToPage(1) }
                                                                    }
                                                                    .padding(vertical = 8.dp)
                                                            )
                                                        }
                                                    } else {
                                                        val logicalDayShort = remember(workSchedule, scheduleOverrides) {
                                                            SchedulePhaseResolver.resolveCurrentPhase(
                                                                workSchedule = workSchedule,
                                                                now = Calendar.getInstance(),
                                                                scheduleOverrides = scheduleOverrides
                                                            ).logicalDayShort
                                                        }
                                                        Column(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .verticalScroll(rememberScrollState())
                                                                .padding(top = 16.dp, bottom = 96.dp),
                                                            verticalArrangement = Arrangement.spacedBy(14.dp)
                                                        ) {
                                                            Row(
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .padding(end = 50.dp),
                                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                Text(
                                                                    text = "Week Ahead",
                                                                    color = colors.inkPrimary,
                                                                    fontSize = 20.sp,
                                                                    fontWeight = FontWeight.ExtraBold,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis,
                                                                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                                )
                                                                Surface(
                                                                    color = colors.inactivePillBg,
                                                                    shape = RoundedCornerShape(50),
                                                                    border = BorderStroke(1.dp, colors.borderStrong),
                                                                    modifier = Modifier
                                                                        .tactilePressScale()
                                                                        .clickable {
                                                                            scope.launch { briefingVerticalPager.animateScrollToPage(0) }
                                                                        }
                                                                ) {
                                                                    Text(
                                                                        text = "⌄ Today",
                                                                        color = colors.accentCyan,
                                                                        fontSize = 11.sp,
                                                                        fontWeight = FontWeight.Bold,
                                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                                    )
                                                                }
                                                            }
                                                            HobonichiSevenColumnWeekCard(
                                                                workSchedule = workSchedule,
                                                                scheduleOverrides = scheduleOverrides,
                                                                activeTasks = activeTasks,
                                                                todayShort = logicalDayShort,
                                                                onTaskDayChange = { task, newDay ->
                                                                    repository.updateTaskDay(task, newDay)
                                                                },
                                                                repository = repository
                                                            )
                                                            HabitTrackerGlassCard(
                                                                habits = habits,
                                                                onToggleDay = { habitName, dayKey ->
                                                                    repository.toggleHabitDay(habitName, dayKey)
                                                                }
                                                            )
                                                            WeekendActionRosterCard(
                                                                tasks = activeTasks,
                                                                chores = chores,
                                                                workSchedule = workSchedule,
                                                                onTaskChangeDay = { task, nextDay ->
                                                                    repository.updateTaskDay(task, nextDay)
                                                                },
                                                                onChoreChangeDay = { chore, nextDay ->
                                                                    repository.updateChoreDay(chore, nextDay)
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            // PAGE 2: Coach Workspace (Athletics, Habits & Recovery)
                                            2 -> {
                                                CoachPane(
                                                    repository = repository,
                                                    workSchedule = workSchedule,
                                                    onOpenVaultFile = { relPath ->
                                                        openSkyVault(
                                                            targetFile = repository.resolveOrCreateLivingDoc(relPath),
                                                            initialTab = "Folders"
                                                        )
                                                    },
                                                    onOpenStationChat = { st -> openStationDrawer(st) }
                                                )
                                            }

                                            // PAGE 3: Odysseus Workspace (The Desk — Pillars, Portfolio, Sector Briefs & Research)
                                            3 -> {
                                                OdysseusPane(
                                                    repository = repository,
                                                    onOpenVaultFile = { file ->
                                                        openSkyVault(
                                                            targetFile = file,
                                                            initialTab = "Folders"
                                                        )
                                                    },
                                                    onOpenStationChat = { st -> openStationDrawer(st) },
                                                    onPlayArtifact = { art ->
                                                        activeArtifactEditMode = false
                                                        activeArtifact = art
                                                    },
                                                    onEditArtifact = { art ->
                                                        activeArtifactEditMode = true
                                                        activeArtifact = art
                                                    },
                                                    isActiveWorkspace = pagerState.currentPage == MarkWorkspacePage.THE_DESK.pagerIndex
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    if ((pagerState.currentPage == 0 || pagerState.currentPage == 1) && skyProgress.value < 0.85f) {
                        GlobalMorphingAddWidget(
                            isOpen = isGlobalAddOpen,
                            onToggle = { isGlobalAddOpen = it },
                            currentPage = pagerState.currentPage,
                            selectedSousChefTab = selectedSousChefTab,
                            onSousChefTabSelected = { selectedSousChefTab = it },
                            repository = repository,
                            captureRouter = captureRouter,
                            onSelectStation = { station ->
                                openStationDrawer(station)
                                isGlobalAddOpen = false
                            },
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .graphicsLayer {
                                    val p = skyProgress.value
                                    translationY = rootHeightPx * p
                                    alpha = (1f - p * 1.4f).coerceIn(0f, 1f)
                                }
                                .navigationBarsPadding()
                                .padding(start = 28.dp, bottom = 28.dp)
                        )
                    }

                    // Continuous "Tilt Your Head Up" Sky Vault mounted directly over the transparent shared sky
                    if (isSkyVaultOpen) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .graphicsLayer {
                                    val p = skyProgress.value
                                    translationY = -rootHeightPx * (1f - p)
                                    alpha = (p * 1.25f).coerceIn(0f, 1f)
                                }
                        ) {
                            BrainVaultUI(
                                context = context,
                                repository = repository,
                                isActive = isSkyVaultSettledOpen,
                                initialFile = brainVaultTargetFile,
                                initialTab = brainVaultInitialTab,
                                onLaunchArtifact = {
                                    activeArtifactEditMode = false
                                    activeArtifact = it
                                    closeSkyVault(clearTargetFile = false)
                                },
                                onEditArtifact = { art ->
                                    activeArtifactEditMode = true
                                    activeArtifact = art
                                    closeSkyVault(clearTargetFile = false)
                                },
                                onDismiss = {
                                    closeSkyVault(clearTargetFile = true)
                                },
                                onOpenStationChat = { st -> openStationDrawer(st) },
                                onHorizonDragDelta = { deltaY ->
                                    val next = (skyProgress.value + deltaY / rootHeightPx).coerceIn(0f, 1f)
                                    scope.launch { skyProgress.snapTo(next) }
                                },
                                onHorizonDragEnd = { lastDeltaY ->
                                    val shouldClose = skyProgress.value < 0.76f || lastDeltaY < -14f
                                    scope.launch {
                                        skyProgress.animateTo(
                                            targetValue = if (shouldClose) 0f else 1f,
                                            animationSpec = MarkMotionTokens.DrawerSnapSpring
                                        )
                                        if (shouldClose) brainVaultTargetFile = null
                                    }
                                }
                            )
                        }
                    }

                    // Universal Top-Right Mark Logo Slide-Over Trigger (always pinned across all workspaces & Brain Vault)
                    if (activeArtifact == null) {
                        UniversalMarkChatButton(
                            isDrawerOpen = slideOverStation != null,
                            accentColor = stationAccentColor(slideOverStation ?: contextualStation, colors),
                            onClick = {
                                if (slideOverStation != null) {
                                    slideOverStation = null
                                    drawerInitialShowHistory = false
                                } else {
                                    openStationDrawer(contextualStation)
                                }
                            },
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .statusBarsPadding()
                                .padding(top = 6.dp, end = 14.dp)
                        )
                    }

                    if (showMarkVModal) {
                        MarkVDiagnosticsModal(
                            repository = repository,
                            backendStatus = backendStatus,
                            preferences = preferences,
                            onOpenVoiceStudio = {
                                showMarkVModal = false
                                showVoiceStudio = true
                            },
                            onOpenAutomations = {
                                showMarkVModal = false
                                showAutomationsModal = true
                            },
                            onPreviewOnboarding = {
                                showMarkVModal = false
                                showOnboardingPreview = true
                            },
                            onDismiss = { showMarkVModal = false }
                        )
                    }
                    if (showVoiceStudio) {
                        VoiceStudioModal(
                            repository = repository,
                            preferences = preferences,
                            onDismiss = { showVoiceStudio = false }
                        )
                    }
                    if (showAutomationsModal) {
                        AutomationsAndPlacesModal(
                            repository = repository,
                            onDismiss = { showAutomationsModal = false }
                        )
                    }
                    if (showOnboardingPreview || shouldAutoShowOnboarding) {
                        OnboardingModal(
                            repository = repository,
                            isPreviewMode = showOnboardingPreview,
                            onDismiss = { showOnboardingPreview = false }
                        )
                    }

                    // Overlay for Active Artifact (Full Screen, symmetric zoom)
                    AnimatedVisibility(
                        visible = activeArtifact != null,
                        enter = fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) +
                            scaleIn(
                                initialScale = 0.92f,
                                animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)
                            ),
                        exit = fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) +
                            scaleOut(
                                targetScale = 0.92f,
                                animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)
                            )
                    ) {
                        activeArtifact?.let { artifact ->
                            ArtifactScreenOverlay(
                                artifact = artifact,
                                initialEditMode = activeArtifactEditMode,
                                onSaveHtml = { targetArt, updatedHtml ->
                                    val saved = repository.saveInteractiveArtifact(
                                        title = targetArt.taskTitle,
                                        summary = targetArt.summary,
                                        htmlContent = updatedHtml,
                                        existingId = targetArt.id
                                    )
                                    activeArtifact = saved
                                },
                                onTweakWithMark = { targetArt ->
                                    val fileName = targetArt.filePath.substringAfterLast('/').ifBlank { targetArt.taskTitle }
                                    activeArtifact = null
                                    activeArtifactEditMode = false
                                    openStationDrawer(
                                        station = MarkStation.ODYSSEUS,
                                        prefillDraft = "Tweak my interactive artifact '${targetArt.taskTitle}' ($fileName) using createInteractiveArtifact: "
                                    )
                                },
                                onDismiss = {
                                    activeArtifact = null
                                    activeArtifactEditMode = false
                                }
                            )
                        }
                    }

                    // Workspace Slide-Over Station Chat Drawer (sits above all workspaces + BrainVault)
                    StationSlideOverDrawer(
                        visible = slideOverStation != null,
                        station = slideOverStation ?: contextualStation,
                        repository = repository,
                        preferences = preferences,
                        backendStatus = backendStatus,
                        chatSessions = chatSessions,
                        activeSessionId = activeSessionId,
                        recentSession = recentSession,
                        resolvedProposalStates = resolvedProposalStates,
                        initialShowHistory = drawerInitialShowHistory,
                        initialDraft = drawerPrefillDraft,
                        onDraftConsumed = { drawerPrefillDraft = "" },
                        onSelectStation = { next -> slideOverStation = next },
                        onOpenVaultFile = { relPath ->
                            openSkyVault(
                                targetFile = repository.resolveOrCreateLivingDoc(relPath),
                                initialTab = "Folders"
                            )
                        },
                        onDismiss = {
                            slideOverStation = null
                            drawerInitialShowHistory = false
                        }
                    )
                } // Closes root Box
            } // Closes SharedTransitionLayout
        } // Closes CompositionLocalProvider
    } // Closes MarkTheme
} // Closes DashboardScreen


@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FrostedTaskRow(
    task: TaskItem,
    captureRouter: CaptureRouter,
    repository: VaultRepository,
    linkedArtifact: PrepArtifact? = null,
    onComplete: () -> Unit,
    onDayChange: (String) -> Unit,
    onOpenArtifact: (String) -> Unit = {}
) {
    val colors = LocalMarkColors.current
    val scope = rememberCoroutineScope()
    var microSteps by remember { mutableStateOf<List<String>>(emptyList()) }
    var isPrepping by remember { mutableStateOf(false) }
    var showDayMenu by remember { mutableStateOf(false) }
    val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val isProposed = task.slotStatus.equals("PROPOSED", ignoreCase = true)

    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, if (isProposed) colors.accentAmber.copy(alpha = 0.55f) else colors.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Row 1: Checkbox + Title + Day Dropdown
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = task.completed,
                    onCheckedChange = { onComplete() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = colors.accentPrimary,
                        uncheckedColor = colors.inkSecondary
                    ),
                    modifier = Modifier.size(28.dp)
                )
                Text(
                    text = task.title,
                    color = colors.inkPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                Box {
                    Surface(
                        color = colors.inactivePillBg,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .heightIn(min = 26.dp)
                            .tactilePressScale()
                            .clickable { showDayMenu = true }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "${task.assignedDay.ifBlank { "Today" }} ▾",
                                color = colors.inkPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    DropdownMenu(
                        expanded = showDayMenu,
                        onDismissRequest = { showDayMenu = false }
                    ) {
                        days.forEach { d ->
                            DropdownMenuItem(
                                text = { Text(d) },
                                onClick = {
                                    onDayChange(d)
                                    showDayMenu = false
                                }
                            )
                        }
                    }
                }
            }

            // Row 2: Indented non-wrapping compact badge/action chip strip
            FlowRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 36.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (linkedArtifact != null) {
                    Surface(
                        color = colors.accentAmber.copy(alpha = 0.16f),
                        border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.7f)),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .heightIn(min = 26.dp)
                            .tactilePressScale()
                            .clickable { onOpenArtifact(linkedArtifact.id) }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "✨ ARTIFACT",
                                color = colors.accentAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }

                Surface(
                    color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.14f else 0.09f),
                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.45f)),
                    shape = RoundedCornerShape(6.dp),
                    modifier = Modifier
                        .heightIn(min = 26.dp)
                        .tactilePressScale()
                        .clickable {
                            if (!isPrepping) {
                                isPrepping = true
                                scope.launch {
                                    microSteps = captureRouter.prepTask(task.title)
                                    if (microSteps.isNotEmpty()) {
                                        val newArtifact = PrepArtifact(
                                            id = java.util.UUID.randomUUID().toString(),
                                            taskTitle = task.title,
                                            summary = "Auto-generated prep steps",
                                            steps = microSteps
                                        )
                                        repository.saveArtifacts(repository.artifacts.value + newArtifact)
                                    }
                                    isPrepping = false
                                }
                            }
                        }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = if (isPrepping) "⚡ Prepping…" else "⚡ Prep",
                            color = colors.accentAmber,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                if (isProposed) {
                    Surface(
                        color = colors.accentEmerald.copy(alpha = 0.18f),
                        border = BorderStroke(1.dp, colors.accentEmerald),
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier
                            .heightIn(min = 26.dp)
                            .tactilePressScale()
                            .clickable { repository.approveTaskSlot(task.title) }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "✓ Approve",
                                color = colors.accentEmerald,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
            }

            if (microSteps.isNotEmpty()) {
                Column(
                    modifier = Modifier.padding(start = 36.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    microSteps.forEachIndexed { idx, step ->
                        Text(text = "${idx + 1}. $step", color = colors.inkSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
fun HobonichiSevenColumnWeekCard(
    repository: VaultRepository,
    workSchedule: Map<String, String>,
    scheduleOverrides: Map<String, String>,
    activeTasks: List<TaskItem>,
    todayShort: String,
    onTaskDayChange: (TaskItem, String) -> Unit
) {
    val colors = LocalMarkColors.current
    var weekOffset by remember { mutableIntStateOf(0) }
    val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val localCalendarEvents by repository.calendarEvents.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val workCalId = preferences.calendarWorkShiftId

    val cal = java.util.Calendar.getInstance()
    cal.firstDayOfWeek = java.util.Calendar.MONDAY
    cal.set(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.MONDAY)
    cal.add(java.util.Calendar.WEEK_OF_YEAR, weekOffset)

    val currentLocale = androidx.compose.ui.text.intl.Locale.current.platformLocale

    val formatShort = java.text.SimpleDateFormat("MM/dd", currentLocale)
    val formatHeader = java.text.SimpleDateFormat("MMM dd", currentLocale)
    val formatIso = java.text.SimpleDateFormat("yyyy-MM-dd", currentLocale)

    val headerStart = formatHeader.format(cal.time)
    val dateNums = mutableListOf<String>()
    val isoDates = mutableListOf<String>()
    for (i in 0 until 7) {
        dateNums.add(formatShort.format(cal.time))
        isoDates.add(formatIso.format(cal.time))
        if (i < 6) cal.add(java.util.Calendar.DAY_OF_YEAR, 1)
    }
    val headerEnd = formatHeader.format(cal.time)
    val headerText = "📅 $headerStart – $headerEnd, ${cal.get(java.util.Calendar.YEAR)}"

    Surface(
        color = colors.glassCard,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = headerText,
                    color = colors.inkPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("◀", "Today", "▶").forEach { btn ->
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier.clickable {
                                when (btn) {
                                    "◀" -> weekOffset--
                                    "Today" -> weekOffset = 0
                                    "▶" -> weekOffset++
                                }
                            }
                        ) {
                            Text(
                                text = btn,
                                color = colors.inkPrimary,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                days.forEachIndexed { idx, day ->
                    val colIsoDate = isoDates[idx]
                    val colLocalDate = remember(colIsoDate) {
                        runCatching { java.time.LocalDate.parse(colIsoDate) }
                            .getOrElse { java.time.LocalDate.now() }
                    }
                    val (shift, isOverride) = remember(
                        colLocalDate, workSchedule, scheduleOverrides, deviceCalendarEvents, workCalId, preferences.calendarWorkShiftKeyword
                    ) {
                        com.example.mark2.domain.SituationCompiler.resolveShiftForDate(repository, colLocalDate)
                    }
                    val isOff = shift.equals("Off", ignoreCase = true)
                    val isToday = day.equals(todayShort, ignoreCase = true) && weekOffset == 0
                    val dayEvents = remember(colIsoDate, localCalendarEvents, deviceCalendarEvents, workCalId, preferences.calendarWorkShiftKeyword) {
                        repository.getMergedEventsForDate(colIsoDate)
                            .filterNot {
                                com.example.mark2.domain.SituationCompiler.isWorkShiftEvent(
                                    calendarId = it.calendarId,
                                    title = it.title,
                                    preferences = preferences
                                )
                            }
                    }
                    val dayTasks = activeTasks.filter {
                        !it.isBenched && !it.completed &&
                                (it.scheduledDate == colIsoDate ||
                                        (it.scheduledDate.isBlank() && it.assignedDay.contains(day, ignoreCase = true)))
                    }

                    Surface(
                        color = if (isOff) colors.accentEmerald.copy(alpha = if (colors.isDark) 0.16f else 0.11f) else colors.glassRow,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(
                            width = if (isToday) 1.5.dp else 1.dp,
                            color = if (isToday) colors.accentCyan else colors.borderSubtle
                        ),
                        modifier = Modifier
                            .width(128.dp)
                            .heightIn(min = 175.dp)
                    ) {
                        Column(
                            modifier = Modifier.padding(8.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Text(
                                text = "$day ${dateNums[idx]}",
                                color = colors.inkPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )

                            Surface(
                                color = colors.glassInput,
                                shape = RoundedCornerShape(4.dp)
                            ) {
                                val prefix = if (isOverride) "★" else if (isOff) "🌱" else "⚡"
                                Text(
                                    text = "$prefix $shift",
                                    color = if (isOff) colors.accentEmerald else colors.accentAmber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 4.dp, vertical = 3.dp)
                                )
                            }

                            dayEvents.forEach { ev ->
                                Surface(
                                    color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    val timePrefix = if (ev.allDay) "" else "${ev.startTime} "
                                    Text(
                                        text = "📅 $timePrefix${ev.title}",
                                        color = colors.inkPrimary,
                                        fontSize = 10.sp,
                                        lineHeight = 13.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(6.dp)
                                    )
                                }
                            }

                            dayTasks.forEach { t ->
                                var showMenu by remember { mutableStateOf(false) }
                                Box {
                                    Surface(
                                        color = colors.glassCardElevated,
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clickable { showMenu = true }
                                    ) {
                                        Text(
                                            text = "• ${t.title}",
                                            color = colors.inkPrimary,
                                            fontSize = 10.sp,
                                            lineHeight = 13.sp,
                                            modifier = Modifier.padding(6.dp)
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = showMenu,
                                        onDismissRequest = { showMenu = false }
                                    ) {
                                        days.forEach { d ->
                                            DropdownMenuItem(
                                                text = { Text(d) },
                                                onClick = {
                                                    onTaskDayChange(t, d)
                                                    showMenu = false
                                                }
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
}

@Composable
fun HabitTrackerGlassCard(
    habits: List<HabitItem>,
    onToggleDay: (String, String) -> Unit
) {
    val colors = LocalMarkColors.current
    val displayHabits = if (habits.isNotEmpty()) habits else listOf(
        HabitItem(name = "Reading Tracker", target = 7),
        HabitItem(name = "Journaling Tracker", target = 7)
    )
    val dayCodes = listOf(
        "Mon" to "M", "Tue" to "T", "Wed" to "W",
        "Thu" to "T", "Fri" to "F", "Sat" to "S", "Sun" to "S"
    )

    Surface(
        color = colors.glassCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            displayHabits.forEach { habit ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = if (habit.name.contains("Tracker", true)) habit.name else "${habit.name} Tracker",
                            color = colors.inkPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "(${habit.daysLogged.size}/${habit.target}x)",
                            color = colors.inkMuted,
                            fontSize = 10.sp
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        dayCodes.forEach { (key, letter) ->
                            val isDone = habit.daysLogged.contains(key)
                            Surface(
                                color = if (isDone) colors.accentPrimary else colors.glassInput,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, if (isDone) colors.accentPrimary else colors.borderSubtle),
                                modifier = Modifier
                                    .size(24.dp)
                                    .clickable { onToggleDay(habit.name, key) }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = letter,
                                        color = if (isDone) colors.heroInk else colors.inkPrimary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold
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

@Composable
fun WeekendActionRosterCard(
    tasks: List<com.example.mark2.data.TaskItem>,
    chores: List<com.example.mark2.data.ChoreItem>,
    workSchedule: Map<String, String>,
    onTaskChangeDay: (com.example.mark2.data.TaskItem, String) -> Unit,
    onChoreChangeDay: (com.example.mark2.data.ChoreItem, String) -> Unit
) {
    val colors = LocalMarkColors.current
    val offDays = workSchedule.filterValues { it.equals("Off", true) }.keys.ifEmpty { setOf("Tue", "Wed") }
    val displayTasks = tasks.filter { t ->
        !t.isBenched && !t.completed &&
        (t.assignedDay.equals("Weekend", ignoreCase = true) || offDays.contains(t.assignedDay))
    }
    val displayChores = chores.filter { c ->
        c.assignedDay.equals("Weekend", ignoreCase = true) || offDays.contains(c.assignedDay)
    }

    Surface(
        color = colors.glassCard,
        shape = RoundedCornerShape(14.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val offDaysTitle = offDays.joinToString(" / ")
            Text(
                text = "✨ Weekend Action Roster ($offDaysTitle)",
                color = colors.inkPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            displayTasks.forEach { task ->
                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "• ${task.title}", color = colors.inkPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))

                        Surface(
                            color = colors.glassInput,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier.clickable {
                                val currentIdx = offDays.indexOf(task.assignedDay).takeIf { it >= 0 } ?: 0
                                val nextDay = offDays.elementAt((currentIdx + 1) % offDays.size)
                                onTaskChangeDay(task, nextDay)
                            }
                        ) {
                            Text(
                                text = "${task.assignedDay.takeIf { it.isNotBlank() } ?: "Weekend"}   ▾",
                                color = colors.inkPrimary,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }

            displayChores.forEach { chore ->
                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "🔁 ${chore.title}", color = colors.inkPrimary, fontSize = 12.sp, modifier = Modifier.weight(1f))

                        Surface(
                            color = colors.glassInput,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier.clickable {
                                val currentIdx = offDays.indexOf(chore.assignedDay).takeIf { it >= 0 } ?: 0
                                val nextDay = offDays.elementAt((currentIdx + 1) % offDays.size)
                                onChoreChangeDay(chore, nextDay)
                            }
                        ) {
                            Text(
                                text = "${chore.assignedDay.takeIf { it.isNotBlank() } ?: "Weekend"}   ▾",
                                color = colors.inkPrimary,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun DarkGlassField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    minHeight: Int = 48
) {
    val colors = LocalMarkColors.current
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        placeholder = { Text(placeholder, color = colors.inkMuted, fontSize = 12.sp) },
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = minHeight.dp),
        shape = RoundedCornerShape(8.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedTextColor = colors.inkPrimary,
            unfocusedTextColor = colors.inkPrimary,
            focusedContainerColor = colors.glassInput,
            unfocusedContainerColor = colors.glassInput,
            focusedBorderColor = colors.accentCyan,
            unfocusedBorderColor = colors.borderSubtle
        )
    )
}

// ============================================================================
// PAGE 2: GLASS CHAT PAGE (Voice Input STT + Neural TTS + Selective RAG)
// ============================================================================
// ============================================================================
// PAGE 2: GLASS CHAT PAGE (Voice Input STT + Neural TTS + Selective RAG)
// ============================================================================
@Composable
fun GlassChatPage(
    repository: VaultRepository,
    activeTasks: List<TaskItem>,
    workSchedule: Map<String, String>,
    groceries: List<MarkdownListItem>,
    preferences: MarkPreferences,
    recentSession: List<SessionTurn>,
    backendStatus: String,
    chatSessions: List<ChatSession>,
    activeSessionId: String?,
    activeStation: MarkStation,
    attachedArtifactId: String?,
    onClearAttachedArtifact: () -> Unit,
    onLaunchArtifact: (PrepArtifact) -> Unit,
    isTier2: Boolean = false,
    onBackToCatalog: () -> Unit = {},
    onOpenVaultFile: (String) -> Unit = {},
    resolvedProposalStates: Map<String, String> = emptyMap(),
    onApproveProposal: (String) -> Unit = {},
    onDismissProposal: (String) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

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
    val liveProposalStates = remember(proposals, resolvedProposalStates) {
        resolvedProposalStates + proposals.associate { it.id to it.status }
    }

    val effectiveStation = if (activeStation == MarkStation.TASKER) MarkStation.OPS else activeStation

    var messageText by remember { mutableStateOf("") }
    var attachedFileRef by remember { mutableStateOf<File?>(null) }

    val toneGenerator = remember {
        try {
            android.media.ToneGenerator(android.media.AudioManager.STREAM_NOTIFICATION, 35)
        } catch (_: Exception) {
            null
        }
    }

    LaunchedEffect(context, preferences.ttsModelName) {
        com.example.mark2.llm.MarkVoiceEngine.initialize(context, preferences.ttsModelName)
    }

    LaunchedEffect(activeSessionId, recentSession) {
        chatViewModel.syncFromSession(activeSessionId, recentSession)
    }

    LaunchedEffect(chatState.undoToastMessage) {
        val toastMsg = chatState.undoToastMessage
        if (!toastMsg.isNullOrBlank()) {
            Toast.makeText(context, toastMsg, Toast.LENGTH_SHORT).show()
            chatViewModel.clearUndoToast()
        }
    }

    LaunchedEffect(chatState.messages.size, chatState.messages.lastOrNull()?.visibleText?.length) {
        if (chatState.messages.isNotEmpty()) {
            runCatching { listState.animateScrollToItem(chatState.messages.size - 1) }
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            OfflineAudioRecorder.cancelRecording()
            try { toneGenerator?.release() } catch (_: Exception) {}
        }
    }

    fun dispatchAudioClip(clip: OfflineAudioRecorder.RecordedClip) {
        scope.launch(kotlinx.coroutines.Dispatchers.Main) {
            val caption = messageText.trim()
            messageText = ""
            val fileToSend = attachedFileRef
            val artifactToSend = attachedArtifactId
            attachedFileRef = null
            if (artifactToSend != null) onClearAttachedArtifact()
            try { toneGenerator?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 35) } catch (_: Exception) {}

            chatViewModel.sendMessage(
                rawUserPrompt = caption,
                activeStation = effectiveStation,
                activeSessionId = activeSessionId,
                recentSession = recentSession,
                preferences = preferences,
                attachedArtifactId = artifactToSend,
                attachedFile = fileToSend,
                audioWavBytes = clip.wavBytes,
                audioDurationSec = clip.durationSec,
                onFinishedAck = {
                    try { toneGenerator?.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 60) } catch (_: Exception) {}
                }
            )
        }
    }

    fun startOfflineCapture() {
        com.example.mark2.llm.MarkVoiceEngine.stopSpeaking()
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
        if (result.resultCode == Activity.RESULT_OK) {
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        val activeSession = chatSessions.find { it.id == activeSessionId }
        val headerTitle = if (activeSession == null || activeSession.kind == "station") {
            effectiveStation.title
        } else {
            activeSession.title
        }
        val totalUnread = chatSessions.count { it.unreadCount > 0 }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (isTier2) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = GlassPanelDark,
                    border = BorderStroke(1.dp, GlassBorderWhite),
                    modifier = Modifier.clickable { onBackToCatalog() }.padding(end = 10.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    ) {
                        Text("< Threads", color = CyanHighlight, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        if (totalUnread > 0) {
                            Spacer(modifier = Modifier.width(4.dp))
                            Box(
                                modifier = Modifier
                                    .size(16.dp)
                                    .clip(CircleShape)
                                    .background(CyanHighlight),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(totalUnread.toString(), color = Color.Black, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
            } else {
                Spacer(modifier = Modifier.width(0.dp))
            }

            Text(
                text = headerTitle,
                color = TextCrispWhite,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 6.dp)
            )

            Surface(
                color = GlassPanelDark,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, GlassBorderWhite),
                modifier = Modifier.clickable {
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
                    text = if (effectiveStation == MarkStation.ODYSSEUS) "+ Research" else "Clear",
                    color = if (effectiveStation == MarkStation.ODYSSEUS) CyanHighlight else TextSoftWhite,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }

        // Compact 5-Station Switcher Strip (Mark · Ops · Sous Chef · Coach · Odysseus)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            MarkStation.activeStations.forEach { station ->
                val isSelected = effectiveStation == station
                Surface(
                    color = if (isSelected) CyanHighlight.copy(alpha = 0.22f) else GlassPanelDark.copy(alpha = 0.7f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, if (isSelected) CyanHighlight else GlassBorderSubtle),
                    modifier = Modifier.clickable { repository.selectStation(station) }
                ) {
                    Text(
                        text = station.title,
                        color = if (isSelected) CyanHighlight else TextSoftWhite,
                        fontSize = 11.sp,
                        fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                    )
                }
            }
        }

        AnimatedVisibility(
            visible = chatState.isGenerating || researchStatus != null,
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            Surface(
                color = GlassPanelDark.copy(alpha = 0.85f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, CyanHighlight.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(14.dp),
                        color = GoldPrep,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = researchStatus ?: chatState.liveStatusText,
                        color = CyanHighlight,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Surface(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            color = GlassPanelDark.copy(alpha = 0.65f),
            border = BorderStroke(1.dp, GlassBorderSubtle)
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize().padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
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

        Spacer(modifier = Modifier.height(10.dp))

        // Live 100% Offline Audio Capture Bar
        AnimatedVisibility(visible = isRecordingAudio) {
            Surface(
                color = ShredCoral.copy(alpha = 0.18f),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, ShredCoral),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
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
                                .size((8f + (audioAmp * 6f)).dp)
                                .clip(CircleShape)
                                .background(ShredCoral)
                        )
                        Column {
                            Text(
                                text = "🎙️ Offline Audio • ${audioElapsedSec}s / 30s",
                                color = TextCrispWhite,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                            LinearProgressIndicator(
                                progress = { audioAmp.coerceIn(0.08f, 1f) },
                                color = ShredCoral,
                                trackColor = Color.White.copy(alpha = 0.15f),
                                modifier = Modifier
                                    .fillMaxWidth(0.85f)
                                    .height(3.dp)
                                    .padding(top = 2.dp)
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Surface(
                            color = GlassPanelDark,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, GlassBorderSubtle),
                            modifier = Modifier.clickable { OfflineAudioRecorder.cancelRecording() }
                        ) {
                            Text(
                                text = "✕",
                                color = TextSoftWhite,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        Surface(
                            color = ShredCoral,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier.clickable {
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
                                color = SynapseDarkPill,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }

        // Non-blocking Chief of Staff Background Ticket Status Pill
        AnimatedVisibility(visible = chatState.pendingBackgroundTickets > 0) {
            val extraCount = chatState.pendingBackgroundTickets - 1
            val pillLabel = buildString {
                append("⚡ ")
                append(chatState.activeTicketLabel.ifBlank { "Running station ticket..." })
                if (extraCount > 0) append("  +$extraCount")
            }
            Surface(
                color = GlassPanelDark.copy(alpha = 0.82f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, CyanHighlight.copy(alpha = 0.55f)),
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
                        color = CyanHighlight
                    )
                    Text(
                        text = pillLabel,
                        color = TextCrispWhite,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.Bottom
        ) {
            Column(modifier = Modifier.weight(1f)) {
                if (attachedArtifactId != null || attachedFileRef != null) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 4.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(CyanHighlight.copy(alpha = 0.2f))
                            .border(1.dp, CyanHighlight.copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = if (attachedArtifactId != null) "📎 Attached Artifact" else "📎 ${attachedFileRef?.name}",
                            color = CyanHighlight,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "✕",
                            color = CyanHighlight,
                            fontSize = 11.sp,
                            modifier = Modifier.clickable {
                                if (attachedArtifactId != null) onClearAttachedArtifact()
                                attachedFileRef = null
                            }
                        )
                    }
                }

                OutlinedTextField(
                    value = messageText,
                    onValueChange = { messageText = it },
                    placeholder = { Text("Ask ${effectiveStation.title}...", color = TextMutedWhite, fontSize = 13.sp) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 46.dp)
                        .heightIn(min = 46.dp, max = 150.dp),
                    shape = RoundedCornerShape(24.dp),
                    singleLine = false,
                    maxLines = 5,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = TextCrispWhite,
                        unfocusedTextColor = TextCrispWhite,
                        focusedContainerColor = GlassPanelDark.copy(alpha = 0.7f),
                        unfocusedContainerColor = GlassPanelDark.copy(alpha = 0.7f),
                        focusedBorderColor = GlassBorderWhite,
                        unfocusedBorderColor = GlassBorderSubtle
                    ),
                    trailingIcon = {
                        Box(
                            modifier = Modifier
                                .padding(end = 4.dp)
                                .size(32.dp)
                                .clip(CircleShape)
                                .background(GlassRowSurface)
                                .clickable { attachLauncher.launch("*/*") },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("+", color = TextCrispWhite, fontSize = 18.sp)
                        }
                    }
                )
            }

            Surface(
                color = GlassPanelDark,
                shape = CircleShape,
                border = BorderStroke(1.dp, GlassBorderWhite),
                modifier = Modifier
                    .height(46.dp)
                    .clip(CircleShape)
                    .clickable(enabled = !chatState.isGenerating) {
                        val rawUserPrompt = messageText.trim()
                        if (rawUserPrompt.isNotEmpty() || attachedFileRef != null || attachedArtifactId != null) {
                            messageText = ""
                            val fileToSend = attachedFileRef
                            val artifactToSend = attachedArtifactId
                            attachedFileRef = null
                            if (artifactToSend != null) onClearAttachedArtifact()
                            try { toneGenerator?.startTone(android.media.ToneGenerator.TONE_PROP_BEEP, 35) } catch (_: Exception) {}

                            chatViewModel.sendMessage(
                                rawUserPrompt = rawUserPrompt,
                                activeStation = effectiveStation,
                                activeSessionId = activeSessionId,
                                recentSession = recentSession,
                                preferences = preferences,
                                attachedArtifactId = artifactToSend,
                                attachedFile = fileToSend,
                                onFinishedAck = {
                                    try { toneGenerator?.startTone(android.media.ToneGenerator.TONE_PROP_ACK, 60) } catch (_: Exception) {}
                                }
                            )
                        }
                    }
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxHeight().padding(horizontal = 16.dp)) {
                    Text(
                        text = if (chatState.isGenerating) "..." else "Send",
                        color = TextCrispWhite,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                color = when {
                    isRecordingAudio -> ShredCoral
                    audioInputReady -> EmeraldOff.copy(alpha = 0.28f)
                    else -> GlassPanelDark
                },
                shape = RoundedCornerShape(50),
                border = BorderStroke(
                    1.dp,
                    when {
                        isRecordingAudio -> ShredCoral
                        audioInputReady -> EmeraldOff
                        else -> GlassBorderWhite
                    }
                ),
                modifier = Modifier
                    .height(36.dp)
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
                    modifier = Modifier.padding(horizontal = 12.dp)
                ) {
                    Text(
                        text = when {
                            isRecordingAudio -> "⏹ Send"
                            audioInputReady -> "🎙️ Offline"
                            else -> "🎤"
                        },
                        color = if (isRecordingAudio) SynapseDarkPill else TextCrispWhite,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }

            Spacer(modifier = Modifier.width(8.dp))

            Surface(
                color = if (preferences.voiceOutputEnabled) CyanHighlight else GlassPanelDark,
                shape = CircleShape,
                border = BorderStroke(1.dp, GlassBorderWhite),
                modifier = Modifier
                    .size(36.dp)
                    .clickable {
                        val nextEnabled = !preferences.voiceOutputEnabled
                        repository.setVoiceOutputEnabled(nextEnabled)
                        if (!nextEnabled) com.example.mark2.llm.MarkVoiceEngine.stopSpeaking()
                    }
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(if (preferences.voiceOutputEnabled) "🔊" else "🔇", fontSize = 12.sp)
                }
            }
        }
    }
}
@Composable
fun ChatCatalogScreen(
    sessions: List<ChatSession>,
    followups: List<FollowupItem> = emptyList(),
    repository: VaultRepository? = null,
    onStepBack: () -> Unit,
    onSelect: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    val colors = LocalMarkColors.current
    val activeStationIds = remember {
        MarkStation.activeStations.map { it.sessionFileName }.toSet()
    }
    val standardThreads = remember(sessions) {
        sessions.filter { it.kind != "station" && it.id !in activeStationIds }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 12.dp, horizontal = 10.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "Conversations",
                    color = colors.inkPrimary,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = "Stations & Research Threads",
                    color = colors.inkSecondary,
                    fontSize = 11.sp
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (repository != null) {
                    Surface(
                        color = colors.activePillBg,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable {
                                repository.startNewOdysseusThread()
                                onStepBack()
                            }
                    ) {
                        Text(
                            text = "+ Research",
                            color = colors.activePillInk,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.borderStrong),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onStepBack() }
                ) {
                    Text(
                        text = "⌄ Active",
                        color = colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item {
                Text(
                    text = "AGENT STATIONS (${MarkStation.activeStations.size})",
                    color = colors.accentAmber,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                )
            }

            items(MarkStation.activeStations, key = { it.sessionFileName }) { stationEnum ->
                val stationSession = sessions.find { it.id == stationEnum.sessionFileName }
                val preview = stationSession?.lastMessagePreview.orEmpty().ifBlank { "No messages yet." }
                val unread = stationSession?.unreadCount ?: 0

                Surface(
                    color = if (unread > 0) colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f) else colors.glassCardElevated,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, if (unread > 0) colors.accentCyan else colors.borderSubtle),
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactilePressScale()
                        .clickable { onSelect(stationEnum.sessionFileName) }
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = stationEnum.badge,
                                        color = colors.accentCyan,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                    )
                                }
                                Text(
                                    text = stationEnum.title.uppercase(),
                                    color = colors.inkPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                            if (unread > 0) {
                                Box(
                                    modifier = Modifier
                                        .size(18.dp)
                                        .clip(CircleShape)
                                        .background(colors.accentCyan),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = unread.toString(),
                                        color = colors.heroInk,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                        Text(
                            text = stationEnum.subtitle,
                            color = colors.accentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 4.dp, bottom = 5.dp)
                        )
                        Text(
                            text = preview,
                            color = colors.inkSecondary,
                            fontSize = 12.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }

            item {
                Text(
                    text = "RESEARCH & FOLLOW-UP THREADS (${standardThreads.size})",
                    color = colors.accentCyan,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                )
            }

            if (standardThreads.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "No research or follow-up threads yet.",
                            color = colors.inkMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                items(standardThreads, key = { it.id }) { session ->
                    val isUnread = session.unreadCount > 0
                    Surface(
                        color = if (isUnread) colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f) else colors.glassCardElevated,
                        shape = RoundedCornerShape(14.dp),
                        border = BorderStroke(1.dp, if (isUnread) colors.accentCyan else colors.borderSubtle),
                        modifier = Modifier
                            .fillMaxWidth()
                            .tactilePressScale()
                            .clickable { onSelect(session.id) }
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = session.title,
                                        color = colors.inkPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = if (isUnread) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f, fill = false)
                                    )
                                    if (isUnread) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .size(8.dp)
                                                .clip(CircleShape)
                                                .background(colors.accentCyan)
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = session.lastMessagePreview,
                                    color = colors.inkSecondary,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Spacer(modifier = Modifier.width(8.dp))

                            Text(
                                text = if (session.isPinned) "★" else "☆",
                                color = if (session.isPinned) colors.accentAmber else colors.inkMuted,
                                fontSize = 18.sp,
                                modifier = Modifier
                                    .clickable { onTogglePin(session.id) }
                                    .padding(6.dp)
                            )

                            Text(
                                text = "✕",
                                color = colors.accentCoral.copy(alpha = 0.85f),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { onDelete(session.id) }
                                    .padding(6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
@Composable
fun GlassChatBubble(
    msg: ChatBubbleItem,
    undoneSnapshotIds: Set<String> = emptySet(),
    onUndoAction: (String) -> Unit = {},
    onOpenVaultFile: (String) -> Unit = {},
    resolvedProposalStates: Map<String, String> = emptyMap(),
    onApproveProposal: (String) -> Unit = {},
    onDismissProposal: (String) -> Unit = {}
) {
    val colors = LocalMarkColors.current
    val isUser = msg.sender == "You"
    var showThought by remember { mutableStateOf(false) }
    LaunchedEffect(msg.isStreaming) {
        if (msg.isStreaming && msg.thoughtText.isNotEmpty()) {
            showThought = true
        }
    }

    val bubbleTextPrimary = if (isUser && !colors.isDark) colors.activePillInk else colors.inkPrimary
    val bubbleTextSecondary = if (isUser && !colors.isDark) colors.activePillInk.copy(alpha = 0.80f) else colors.inkSecondary

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start
    ) {
        Surface(
            color = if (isUser && !colors.isDark) colors.activePillBg else Color.Transparent,
            shape = RoundedCornerShape(14.dp),
            border = BorderStroke(
                1.dp,
                if (isUser && !colors.isDark) colors.activePillBg else colors.borderSubtle
            ),
            modifier = Modifier
                .widthIn(max = 560.dp)
                .then(
                    if (isUser && !colors.isDark) {
                        Modifier
                    } else {
                        Modifier.markBlur(
                            tintColor = if (isUser) Color.White else colors.glassCardElevated,
                            blurRadiusDp = 18.dp,
                            tintAlpha = if (isUser) 0.22f else if (colors.isDark) 0.55f else 0.82f,
                            cornerRadius = 14.dp
                        )
                    }
                )
        ) {
            Column(
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isUser && (msg.thoughtText.isNotEmpty() || msg.laneBadge.isNotBlank())) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (msg.thoughtText.isNotEmpty()) {
                            Text(
                                text = if (showThought) "🧠 Hide Thought ▲" else "🧠 Show Thought ▼",
                                color = colors.accentAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { showThought = !showThought }
                            )
                        } else {
                            Spacer(modifier = Modifier.width(1.dp))
                        }

                        if (msg.laneBadge.isNotBlank()) {
                            Text(
                                text = msg.laneBadge,
                                color = colors.inkMuted,
                                fontSize = 9.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }

                if (msg.toolTraceSummary.isNotBlank()) {
                    Surface(
                        color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.14f else 0.10f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.4f)),
                        modifier = Modifier.padding(vertical = 2.dp)
                    ) {
                        Text(
                            text = "🔎 ${msg.toolTraceSummary}",
                            color = colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }

                AnimatedVisibility(visible = !isUser && showThought && msg.thoughtText.isNotEmpty()) {
                    Surface(
                        color = colors.drawerBg.copy(alpha = 0.72f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.4f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = msg.thoughtText,
                            color = colors.inkSecondary,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace,
                            fontStyle = FontStyle.Italic,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                val parsedBody = remember(msg.visibleText, isUser) {
                    if (isUser) {
                        ParsedChatContent(msg.visibleText, emptyList())
                    } else {
                        parseChatMarkdownAndFiles(msg.visibleText)
                    }
                }
                val combinedFileChips = remember(msg.mutatedFiles, parsedBody.fileTokens) {
                    (msg.mutatedFiles + parsedBody.fileTokens)
                        .map { it.trim() }
                        .filter { it.isNotBlank() }
                        .distinct()
                }

                if (parsedBody.cleanedText.isNotEmpty()) {
                    if (isUser) {
                        Text(
                            text = parsedBody.cleanedText,
                            color = bubbleTextPrimary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    } else {
                        val styledMarkdown = remember(parsedBody.cleanedText, colors, bubbleTextPrimary) {
                            buildChatMarkdownAnnotatedString(
                                text = parsedBody.cleanedText,
                                colors = colors,
                                baseTextColor = bubbleTextPrimary
                            )
                        }
                        Text(
                            text = styledMarkdown,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                } else if (msg.isStreaming) {
                    Text(
                        text = "Thinking...",
                        color = bubbleTextSecondary,
                        fontSize = 12.sp,
                        fontStyle = FontStyle.Italic
                    )
                }

                // Controlled GenUI InjectedCards (Verbatim Recipe Steps + Timers, Daily Briefs, Undo Receipts)
                if (msg.injectedCards.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        msg.injectedCards.forEach { card ->
                            InjectedCardView(
                                card = card,
                                undoneSnapshotIds = undoneSnapshotIds,
                                onUndoAction = onUndoAction,
                                resolvedProposalStates = resolvedProposalStates,
                                onApproveProposal = onApproveProposal,
                                onDismissProposal = onDismissProposal
                            )
                        }
                    }
                }

                if (combinedFileChips.isNotEmpty()) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(top = 2.dp).horizontalScroll(rememberScrollState())
                    ) {
                        combinedFileChips.forEach { filePath ->
                            val shortName = filePath.substringAfterLast('/')
                            Surface(
                                color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { onOpenVaultFile(filePath) }
                            ) {
                                Text(
                                    text = "📄 $shortName ↗",
                                    color = colors.accentEmerald,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
// ============================================================================
// MODALS: Action Center, Sparks, Mark-VII Diagnostics, Live Synapse Search
// ============================================================================

@Composable
fun MarkVDiagnosticsModal(
    repository: VaultRepository,
    backendStatus: String,
    preferences: MarkPreferences,
    onOpenVoiceStudio: () -> Unit,
    onOpenAutomations: () -> Unit,
    onPreviewOnboarding: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    var availableModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var expandedModelMenu by remember { mutableStateOf(false) }
    val voiceStatus by com.example.mark2.llm.MarkVoiceEngine.voiceBackendStatus.collectAsState()
    val metrics by LlmEngine.lastMetrics.collectAsState()
    val evalState by MarkEvalHarness.state.collectAsState()

    val availableCalendars by repository.availableCalendars.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val syncConflicts by repository.syncConflicts.collectAsState()
    val memoryConflicts by repository.memoryConflicts.collectAsState()
    var hasCalendarPerms by remember {
        mutableStateOf(AndroidCalendarBridge.hasFullPermissions(context))
    }
    var expandedWriteCalMenu by remember { mutableStateOf(false) }
    var expandedWorkCalMenu by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        availableModels = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            repository.refreshSyncConflicts()
            LlmEngine.discoverAvailableModels()
        }
    }

    val calendarPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val ok = (grants[Manifest.permission.READ_CALENDAR] == true) &&
                (grants[Manifest.permission.WRITE_CALENDAR] == true)
        hasCalendarPerms = ok
        if (ok) {
            repository.syncAndroidCalendar()
            Toast.makeText(context, "2-Way Calendar Sync active!", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(context, "Calendar read & write permissions are needed for 2-way sync", Toast.LENGTH_SHORT).show()
        }
    }

    val colors = LocalMarkColors.current
    val currentThemeMode = MarkThemeMode.fromStorage(preferences.themeMode)

    AlertDialog(
        onDismissRequest = { onDismiss() },
        containerColor = colors.modalBg,
        titleContentColor = colors.inkPrimary,
        textContentColor = colors.inkSecondary,
        title = { Text("${MarkConfig.APP_VERSION_LABEL} // Hardware & Profiles", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // --- APPEARANCE THEME MODE SELECTOR (System | Light | Dark) ---
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "APPEARANCE",
                        color = colors.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    Surface(
                        color = colors.glassCard,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            listOf(
                                MarkThemeMode.SYSTEM to "System",
                                MarkThemeMode.LIGHT to "Light",
                                MarkThemeMode.DARK to "Dark"
                            ).forEach { (mode, label) ->
                                val selected = currentThemeMode == mode
                                Surface(
                                    color = if (selected) colors.activePillBg else Color.Transparent,
                                    shape = RoundedCornerShape(9.dp),
                                    modifier = Modifier
                                        .weight(1f)
                                        .tactilePressScale()
                                        .clickable { repository.setThemeMode(mode) }
                                ) {
                                    Text(
                                        text = label,
                                        color = if (selected) colors.activePillInk else colors.inkSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = if (selected) FontWeight.ExtraBold else FontWeight.SemiBold,
                                        textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 8.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                // --- EXPERIMENTAL FEATURES (Opt-In Visual Modes) ---
                val experimentalFridgeEnabled by repository.experimentalFridgeEnabled.collectAsState()
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "EXPERIMENTAL WORKSPACES",
                        color = colors.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    Surface(
                        color = colors.glassCard,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(
                            1.dp,
                            if (experimentalFridgeEnabled) colors.accentCyan.copy(alpha = 0.55f) else colors.borderSubtle
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                repository.setExperimentalFridgeEnabled(!experimentalFridgeEnabled)
                            }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Text(
                                    text = "Experimental Fridge View (Beta)",
                                    color = colors.inkPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Show visual French-door refrigerator & Post-Its in Kitchen instead of Bento list.",
                                    color = colors.inkMuted,
                                    fontSize = 10.sp,
                                    lineHeight = 14.sp
                                )
                            }
                            Surface(
                                color = if (experimentalFridgeEnabled) colors.accentCyan.copy(alpha = 0.22f) else colors.glassRow,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(
                                    1.dp,
                                    if (experimentalFridgeEnabled) colors.accentCyan else colors.borderSubtle
                                )
                            ) {
                                Text(
                                    text = if (experimentalFridgeEnabled) "ON" else "OFF",
                                    color = if (experimentalFridgeEnabled) colors.accentCyan else colors.inkMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                // --- ONBOARDING & SETUP (Safe Replay / Preview) ---
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = "ONBOARDING & SETUP",
                        color = colors.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    Surface(
                        color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.65f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .tactilePressScale()
                            .clickable { onPreviewOnboarding() }
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = "Preview Onboarding Walkthrough",
                                color = colors.inkPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Replay the 4-step fresh-vault setup without modifying existing vault data.",
                                color = colors.inkMuted,
                                fontSize = 10.sp,
                                lineHeight = 14.sp
                            )
                        }
                    }
                }

                Text("Hardware Backend: $backendStatus", color = colors.accentCyan, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.4f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(3.dp)
                    ) {
                        Text(
                            text = "${MarkConfig.APP_VERSION_LABEL} BASELINE TELEMETRY",
                            color = colors.accentCyan,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Text(
                            text = if (metrics.totalTokens > 0) {
                                "TTFT: ${metrics.ttftMs} ms  •  Speed: ${String.format(Locale.US, "%.1f", metrics.tokensPerSec)} tok/s (${metrics.totalTokens} tok)"
                            } else {
                                "Send 1 chat message to record TTFT & tok/s"
                            },
                            color = colors.inkPrimary,
                            fontSize = 11.sp
                        )
                        Text(
                            text = "Memory: Native ${metrics.nativeHeapMb} MB  •  JVM ${metrics.jvmHeapMb} MB",
                            color = colors.inkMuted,
                            fontSize = 10.sp
                        )
                        Text(
                            text = "Lane: ${metrics.laneUsed}  •  KV: ${if (metrics.kvCacheHit) "Warm Hit ⚡" else "Cold"}  •  Audio-In: ${if (LlmEngine.isAudioInputSupported) "Native 🎙️" else "STT"}",
                            color = colors.accentEmerald,
                            fontSize = 10.sp
                        )
                        if (metrics.batteryTempC > 0f) {
                            Text(
                                text = "Init: ${metrics.initDurationMs}ms  •  Device Temp: ${String.format(Locale.US, "%.1f", metrics.batteryTempC)}°C",
                                color = colors.accentAmber,
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                // Zero-Network Proof & Vault Clean-Room Hygiene
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "PRIVACY & VAULT HYGIENE",
                        color = colors.inkSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp
                    )
                    ZeroNetworkProofPill(
                        repository = repository,
                        preferences = preferences,
                        compact = false
                    )
                }
                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(
                        1.dp,
                        if (syncConflicts.isNotEmpty()) colors.accentAmber.copy(alpha = 0.65f) else colors.borderSubtle
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = if (syncConflicts.isNotEmpty()) {
                                        "⚠ ${syncConflicts.size} Sync Conflict(s) Detected"
                                    } else {
                                        "Vault Clean-Room Sweep"
                                    },
                                    color = if (syncConflicts.isNotEmpty()) colors.accentAmber else colors.inkPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Safely archives legacy files & .sync-conflict-* copies into 99_Archive/Legacy_Cleanup/",
                                    color = colors.inkMuted,
                                    fontSize = 10.sp
                                )
                            }
                        }
                        Surface(
                            color = if (syncConflicts.isNotEmpty()) colors.accentAmber else colors.activePillBg,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .tactilePressScale()
                                .clickable {
                                    val result = repository.runVaultHygieneSweep()
                                    Toast.makeText(context, result, Toast.LENGTH_LONG).show()
                                }
                        ) {
                            Text(
                                text = "Archive Legacy & Sync Conflicts",
                                color = if (syncConflicts.isNotEmpty()) colors.heroInk else colors.activePillInk,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                modifier = Modifier.padding(vertical = 8.dp)
                            )
                        }

                        if (memoryConflicts.isNotEmpty()) {
                            HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
                            Text(
                                text = "GUARDMEM CONFLICTS (${memoryConflicts.size})",
                                color = colors.accentAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            memoryConflicts.take(3).forEach { c ->
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(colors.glassRow)
                                        .padding(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                ) {
                                    Text(
                                        text = "${c.targetFile} (sim ${String.format(Locale.US, "%.2f", c.similarity)})",
                                        color = colors.inkMuted,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text("Old: ${c.existingText}", color = colors.inkSecondary, fontSize = 10.sp)
                                    Text("New: ${c.proposedText}", color = colors.inkPrimary, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Surface(
                                            color = colors.accentEmerald,
                                            shape = RoundedCornerShape(6.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    repository.resolveMemoryConflict(c.id, keepNew = true)
                                                    Toast.makeText(context, "Kept new memory", Toast.LENGTH_SHORT).show()
                                                }
                                        ) {
                                            Text(
                                                "Keep New",
                                                color = colors.heroInk,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                modifier = Modifier.padding(vertical = 5.dp)
                                            )
                                        }
                                        Surface(
                                            color = colors.glassCard,
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.dp, colors.borderStrong),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    repository.resolveMemoryConflict(c.id, keepNew = false)
                                                    Toast.makeText(context, "Kept existing memory", Toast.LENGTH_SHORT).show()
                                                }
                                        ) {
                                            Text(
                                                "Keep Existing",
                                                color = colors.inkPrimary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                modifier = Modifier.padding(vertical = 5.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // On-Device Eval Harness
                Text("ON-DEVICE EVAL HARNESS", color = colors.inkSecondary, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.50f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = if (evalState.isRunning) colors.glassRow else colors.activePillBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(enabled = !evalState.isRunning) {
                                        MarkEvalHarness.runEvalSuite(
                                            context = context,
                                            repository = repository,
                                            full100Mode = false
                                        )
                                    }
                            ) {
                                Text(
                                    text = "▶ Quick (95)",
                                    color = if (evalState.isRunning) colors.inkMuted else colors.activePillInk,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }

                            Surface(
                                color = if (evalState.isRunning) colors.glassRow else colors.accentAmber,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable(enabled = !evalState.isRunning) {
                                        MarkEvalHarness.runEvalSuite(
                                            context = context,
                                            repository = repository,
                                            full100Mode = true
                                        )
                                    }
                            ) {
                                Text(
                                    text = "🔥 Full 114-Case",
                                    color = if (evalState.isRunning) colors.inkMuted else colors.heroInk,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                        }

                        if (evalState.isRunning || evalState.completed > 0) {
                            val progress = if (evalState.total > 0) {
                                (evalState.completed.toFloat() / evalState.total.toFloat()).coerceIn(0f, 1f)
                            } else 0f

                            LinearProgressIndicator(
                                progress = { progress },
                                color = if (evalState.failed == 0) colors.accentEmerald else colors.accentAmber,
                                trackColor = colors.borderSubtle,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(5.dp)
                                    .clip(RoundedCornerShape(4.dp))
                            )

                            Text(
                                text = if (evalState.isRunning) {
                                    "${evalState.currentStepLabel}  (✓ ${evalState.passed} / ✕ ${evalState.failed})"
                                } else {
                                    evalState.summaryLine.ifBlank { "✓ ${evalState.passed}/${evalState.total} passed" }
                                },
                                color = if (evalState.isRunning) colors.accentCyan else colors.accentEmerald,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )

                            evalState.lastReportRelativePath?.let { relPath ->
                                Text(
                                    text = "📄 Saved scorecard: $relPath",
                                    color = colors.inkMuted,
                                    fontSize = 9.sp
                                )
                            }
                        } else {
                            Text(
                                text = "91 sandboxed Smart-Code checks + 4 or 23 live Gemma 4 E4B probes. Never mutates your Vault.",
                                color = colors.inkSecondary,
                                fontSize = 10.sp
                            )
                        }
                    }
                }

                // 2-Way Android Calendar Sync (Google + Samsung Calendar)
                Text("ANDROID CALENDAR (2-WAY SYNC)", color = colors.inkSecondary, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (!hasCalendarPerms) {
                            Text(
                                text = "Sync Google & Samsung Calendar locally (zero cloud OAuth).",
                                color = colors.inkSecondary,
                                fontSize = 10.sp
                            )
                            Surface(
                                color = colors.activePillBg,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        calendarPermLauncher.launch(
                                            arrayOf(
                                                Manifest.permission.READ_CALENDAR,
                                                Manifest.permission.WRITE_CALENDAR
                                            )
                                        )
                                    }
                            ) {
                                Text(
                                    text = "📅 Grant 2-Way Calendar Access",
                                    color = colors.activePillInk,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                )
                            }
                        } else {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "✓ ${availableCalendars.size} calendars • ${deviceCalendarEvents.size} events (14d)",
                                    color = colors.accentEmerald,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(6.dp),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier.clickable {
                                        repository.syncAndroidCalendar()
                                        Toast.makeText(context, "Calendar synced", Toast.LENGTH_SHORT).show()
                                    }
                                ) {
                                    Text(
                                        text = "⟳ Sync",
                                        color = colors.accentCyan,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }

                            val writableCals = availableCalendars.filter { it.isWritable }
                            val selectedWriteLabel = writableCals.firstOrNull { it.id == preferences.calendarWriteId }
                                ?.let { "${it.displayName} (${it.accountName.substringBefore("@")})" }
                                ?: "Auto (Primary Google/Samsung)"

                            Box {
                                Surface(
                                    color = colors.glassInput,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { expandedWriteCalMenu = true }
                                ) {
                                    Text(
                                        text = "Write to: $selectedWriteLabel  ▾",
                                        color = colors.inkPrimary,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = expandedWriteCalMenu,
                                    onDismissRequest = { expandedWriteCalMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("Auto (Primary Google/Samsung)") },
                                        onClick = {
                                            repository.setCalendarWriteId(-1L)
                                            expandedWriteCalMenu = false
                                        }
                                    )
                                    writableCals.forEach { cal ->
                                        DropdownMenuItem(
                                            text = { Text("${cal.displayName} (${cal.accountName})") },
                                            onClick = {
                                                repository.setCalendarWriteId(cal.id)
                                                expandedWriteCalMenu = false
                                            }
                                        )
                                    }
                                }
                            }

                            val selectedWorkLabel = availableCalendars.firstOrNull { it.id == preferences.calendarWorkShiftId }
                                ?.displayName ?: "None (Use Work_Schedule.md)"

                            Box {
                                Surface(
                                    color = colors.glassInput,
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable { expandedWorkCalMenu = true }
                                ) {
                                    Text(
                                        text = "Work/Sling Shifts: $selectedWorkLabel  ▾",
                                        color = colors.accentAmber,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                                DropdownMenu(
                                    expanded = expandedWorkCalMenu,
                                    onDismissRequest = { expandedWorkCalMenu = false }
                                ) {
                                    DropdownMenuItem(
                                        text = { Text("None (Use Work_Schedule.md)") },
                                        onClick = {
                                            repository.setCalendarWorkShiftId(-1L)
                                            expandedWorkCalMenu = false
                                        }
                                    )
                                    availableCalendars.forEach { cal ->
                                        DropdownMenuItem(
                                            text = { Text("${cal.displayName} (${cal.accountName})") },
                                            onClick = {
                                                repository.setCalendarWorkShiftId(cal.id)
                                                expandedWorkCalMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                            if (preferences.calendarWorkShiftId > 0L) {
                                var shiftKeywordDraft by remember(preferences.calendarWorkShiftKeyword) {
                                    mutableStateOf(preferences.calendarWorkShiftKeyword)
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = "Shift Title Filter (optional — for mixed calendars)",
                                        color = colors.inkSecondary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = shiftKeywordDraft,
                                            onValueChange = { shiftKeywordDraft = it },
                                            placeholder = {
                                                Text(
                                                    "e.g. Work Shift (blank = all events)",
                                                    color = colors.inkMuted,
                                                    fontSize = 11.sp
                                                )
                                            },
                                            singleLine = true,
                                            modifier = Modifier.weight(1f),
                                            shape = RoundedCornerShape(8.dp),
                                            textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedTextColor = colors.inkPrimary,
                                                unfocusedTextColor = colors.inkPrimary,
                                                focusedContainerColor = colors.glassInput,
                                                unfocusedContainerColor = colors.glassInput,
                                                focusedBorderColor = colors.accentAmber,
                                                unfocusedBorderColor = colors.borderSubtle
                                            )
                                        )
                                        Surface(
                                            color = colors.activePillBg,
                                            shape = RoundedCornerShape(8.dp),
                                            modifier = Modifier.clickable {
                                                repository.setCalendarWorkShiftKeyword(shiftKeywordDraft)
                                                Toast.makeText(
                                                    context,
                                                    if (shiftKeywordDraft.isBlank()) "Shift filter cleared"
                                                    else "Shift filter saved: ${shiftKeywordDraft.trim()}",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        ) {
                                            Text(
                                                text = "Save",
                                                color = colors.activePillInk,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                                            )
                                        }
                                    }
                                    val matchCount = remember(deviceCalendarEvents, preferences.calendarWorkShiftId, shiftKeywordDraft) {
                                        val previewPrefs = preferences.copy(calendarWorkShiftKeyword = shiftKeywordDraft)
                                        deviceCalendarEvents.count {
                                            com.example.mark2.domain.SituationCompiler.isWorkShiftEvent(
                                                calendarId = it.calendarId,
                                                title = it.title,
                                                preferences = previewPrefs
                                            )
                                        }
                                    }
                                    Text(
                                        text = "Matches $matchCount shift(s) in 14d window • other events stay personal",
                                        color = if (matchCount > 0) colors.accentEmerald else colors.inkMuted,
                                        fontSize = 9.sp
                                    )
                                }
                            }
                        }
                    }
                }

                Text("POWER PROFILE", color = colors.inkSecondary, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("QUALITY", "PERFORMANCE").forEach { mode ->
                        val active = preferences.powerMode == mode
                        Surface(
                            color = if (active) colors.activePillBg else colors.glassCard,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, if (active) colors.activePillBg else colors.borderSubtle),
                            modifier = Modifier.clickable { repository.setPowerMode(mode) }
                        ) {
                            Text(
                                text = if (mode == "QUALITY") "Quality ⚡ (Tablet)" else "Performance 🔋 (Phone)",
                                color = if (active) colors.activePillInk else colors.inkPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                    }
                }

                val isNativeEmbedActive by LlmEngine.isNativeEmbeddingActive.collectAsState()
                val embedEngineStatus by LlmEngine.embeddingStatus.collectAsState()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "DEVICE EMBEDDING MODEL",
                        color = colors.inkSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp
                    )
                    Text(
                        text = if (isNativeEmbedActive) "✦ $embedEngineStatus" else "◈ $embedEngineStatus",
                        color = if (isNativeEmbedActive) colors.accentEmerald else colors.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Box {
                    Surface(
                        color = colors.glassCard,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isNativeEmbedActive) colors.accentEmerald.copy(alpha = 0.55f) else colors.borderSubtle
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { expandedModelMenu = true }
                    ) {
                        Text(
                            text = "${preferences.embedModel}  ▾",
                            color = colors.inkPrimary,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = expandedModelMenu,
                        onDismissRequest = { expandedModelMenu = false }
                    ) {
                        availableModels.forEach { m ->
                            DropdownMenuItem(
                                text = { Text(m) },
                                onClick = {
                                    repository.setEmbedModel(m)
                                    LlmEngine.switchEmbeddingModel(m)
                                    expandedModelMenu = false
                                }
                            )
                        }
                    }
                }

                Text("VOICE STUDIO (KOKORO-82M)", color = colors.inkSecondary, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                Surface(
                    color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.18f else 0.10f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenVoiceStudio() }
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "🎙️ Open Full Voice Studio (54 Voices & Agent Mixer)",
                            color = colors.inkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Active: ${preferences.ttsVoiceId} • ${String.format(Locale.US, "%.2f", preferences.ttsSpeed)}x • $voiceStatus",
                            color = colors.accentEmerald,
                            fontSize = 10.sp
                        )
                    }
                }
                Text("AUTOMATIONS, PLACES & TELEMETRY", color = colors.inkSecondary, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                Surface(
                    color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.65f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenAutomations() }
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "⏱️ Automations, Places & Tool Telemetry",
                            color = colors.inkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Cron jobs • ▶ Run Now • GPS zones • Native tool logs",
                            color = colors.accentCyan,
                            fontSize = 10.sp
                        )
                    }
                }
                Text("WEB SEARCH & SCRAPE API KEYS", color = colors.inkSecondary, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                val searchApiKeys by repository.searchApiKeys.collectAsState()
                Surface(
                    color = colors.glassCard,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    var firecrawlDraft by remember(searchApiKeys.firecrawl) {
                        mutableStateOf(searchApiKeys.firecrawl)
                    }
                    var tavilyDraft by remember(searchApiKeys.tavily) {
                        mutableStateOf(searchApiKeys.tavily)
                    }
                    var exaDraft by remember(searchApiKeys.exa) {
                        mutableStateOf(searchApiKeys.exa)
                    }
                    var showKeys by remember { mutableStateOf(false) }

                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Order: Firecrawl → Tavily → Exa → Free Fallback",
                                color = colors.inkMuted,
                                fontSize = 9.sp
                            )
                            Text(
                                text = if (showKeys) "Hide" else "Show",
                                color = colors.accentCyan,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { showKeys = !showKeys }
                            )
                        }

                        val keyVisual = if (showKeys) VisualTransformation.None else PasswordVisualTransformation()
                        val keyFieldColors = OutlinedTextFieldDefaults.colors(
                            focusedTextColor = colors.inkPrimary,
                            unfocusedTextColor = colors.inkPrimary,
                            focusedContainerColor = colors.glassInput,
                            unfocusedContainerColor = colors.glassInput,
                            focusedBorderColor = colors.accentCyan,
                            unfocusedBorderColor = colors.borderSubtle
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "Firecrawl API Key (Primary Search & Scrape) ${if (searchApiKeys.firecrawl.isNotBlank()) "• ✓ Set" else "• Not set"}",
                                color = if (searchApiKeys.firecrawl.isNotBlank()) colors.accentEmerald else colors.inkSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            OutlinedTextField(
                                value = firecrawlDraft,
                                onValueChange = { firecrawlDraft = it },
                                placeholder = { Text("fc-...", color = colors.inkMuted, fontSize = 11.sp) },
                                singleLine = true,
                                visualTransformation = keyVisual,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                colors = keyFieldColors
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "Tavily API Key (Backup Search & Extract) ${if (searchApiKeys.tavily.isNotBlank()) "• ✓ Set" else "• Not set"}",
                                color = if (searchApiKeys.tavily.isNotBlank()) colors.accentEmerald else colors.inkSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            OutlinedTextField(
                                value = tavilyDraft,
                                onValueChange = { tavilyDraft = it },
                                placeholder = { Text("tvly-...", color = colors.inkMuted, fontSize = 11.sp) },
                                singleLine = true,
                                visualTransformation = keyVisual,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                colors = keyFieldColors
                            )
                        }

                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                            Text(
                                text = "Exa API Key (Optional 2nd Backup) ${if (searchApiKeys.exa.isNotBlank()) "• ✓ Set" else "• Not set"}",
                                color = if (searchApiKeys.exa.isNotBlank()) colors.accentEmerald else colors.inkSecondary,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            OutlinedTextField(
                                value = exaDraft,
                                onValueChange = { exaDraft = it },
                                placeholder = { Text("exa key (optional)", color = colors.inkMuted, fontSize = 11.sp) },
                                singleLine = true,
                                visualTransformation = keyVisual,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(8.dp),
                                textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                colors = keyFieldColors
                            )
                        }

                        Surface(
                            color = colors.activePillBg,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    repository.setSearchApiKeys(
                                        firecrawlApiKey = firecrawlDraft,
                                        tavilyApiKey = tavilyDraft,
                                        exaApiKey = exaDraft
                                    )
                                    Toast.makeText(context, "Search & scrape API keys saved", Toast.LENGTH_SHORT).show()
                                }
                        ) {
                            Text(
                                text = "Save API Keys",
                                color = colors.activePillInk,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(vertical = 8.dp),
                                textAlign = androidx.compose.ui.text.style.TextAlign.Center
                            )
                        }
                    }
                }

                Text("SECOND BRAIN PROACTIVE PULSE", color = colors.inkSecondary, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.8.sp)
                Surface(
                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.20f else 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.accentCyan),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            OdysseusEngine.runAutonomousSecondBrainPulse(
                                context = context,
                                repository = repository,
                                forceTrigger = true
                            )
                            Toast.makeText(
                                context,
                                "Odysseus Pulse triggered! Mark is researching a topic & will text you shortly.",
                                Toast.LENGTH_LONG
                            ).show()
                            onDismiss()
                        }
                ) {
                    Text(
                        text = "⚡ Trigger Odysseus Check-In Text Now",
                        color = colors.accentCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss() }) {
                Text("Close", color = colors.accentCyan, fontWeight = FontWeight.Bold)
            }
        }
    )
}

@Composable
fun TypingIndicatorRow(statusText: String) {
    val colors = LocalMarkColors.current
    val infiniteTransition = rememberInfiniteTransition(label = "typing")
    val dot1Alpha by infiniteTransition.animateFloat(
        initialValue = 0.25f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
        label = "d1"
    )
    val dot2Alpha by infiniteTransition.animateFloat(
        initialValue = 0.25f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(550, delayMillis = 180), RepeatMode.Reverse),
        label = "d2"
    )
    val dot3Alpha by infiniteTransition.animateFloat(
        initialValue = 0.25f, targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(550, delayMillis = 360), RepeatMode.Reverse),
        label = "d3"
    )

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(vertical = 4.dp)
    ) {
        Surface(
            color = colors.glassCardElevated,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, colors.borderStrong)
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .alpha(dot1Alpha)
                        .clip(CircleShape)
                        .background(colors.accentCyan)
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .alpha(dot2Alpha)
                        .clip(CircleShape)
                        .background(colors.accentCyan)
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .alpha(dot3Alpha)
                        .clip(CircleShape)
                        .background(colors.accentCyan)
                )
            }
        }
        Text(
            text = statusText,
            color = colors.inkSecondary,
            fontSize = 12.sp,
            fontStyle = FontStyle.Italic
        )
    }
}
@Composable
fun GlobalMorphingAddWidget(
    isOpen: Boolean,
    onToggle: (Boolean) -> Unit,
    currentPage: Int,
    selectedSousChefTab: Int,
    onSousChefTabSelected: (Int) -> Unit,
    repository: VaultRepository,
    captureRouter: CaptureRouter,
    onSelectStation: (MarkStation) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var localSousChefAddTab by remember { mutableIntStateOf(0) }
    LaunchedEffect(isOpen, currentPage) {
        if (isOpen && currentPage == 0) {
            localSousChefAddTab = selectedSousChefTab
        }
    }

    // Sous Chef add states
    var inventoryItem by remember { mutableStateOf("") }
    var inventoryQty by remember { mutableStateOf("") }
    var invZone by remember { mutableStateOf("Refrigerator") }

    var groceryItem by remember { mutableStateOf("") }
    var selectedStore by remember { mutableStateOf("") }
    var customStoreInput by remember { mutableStateOf("") }
    var showCustomStoreField by remember { mutableStateOf(false) }

    var mealSubMode by remember { mutableIntStateOf(0) }
    var recipeUrl by remember { mutableStateOf("") }
    var mealName by remember { mutableStateOf("") }
    var isDinner by remember { mutableStateOf(true) }

    // Ops add states
    var activeTodayMode by remember { mutableStateOf("☑ Task") }
    var todayTitle by remember { mutableStateOf("") }
    var noteBody by remember { mutableStateOf("") }
    var noteFolder by remember { mutableStateOf(MarkConfig.NOTE_CAPTURE_FOLDERS.first()) }
    var noteFolderSelectedByUser by remember { mutableStateOf(false) }
    var pendingNoteClarification by remember { mutableStateOf<com.example.mark2.domain.RouteDecision.Clarify?>(null) }

    var taskPriority by remember { mutableStateOf("Medium") }
    var taskDay by remember { mutableStateOf("Today") }

    val defaultDayShort = remember { SimpleDateFormat("EEE", Locale.US).format(Date()) }
    var choreInterval by remember { mutableIntStateOf(1) }
    var choreUnit by remember { mutableStateOf("Weeks") }
    var choreAssignedDay by remember { mutableStateOf(defaultDayShort) }

    var eventDate by remember { mutableStateOf("") }
    var eventTime by remember { mutableStateOf("") }
    var eventLocation by remember { mutableStateOf("") }

    var reminderHorizon by remember { mutableStateOf("Tonight") }

    val bottomLeftOrigin = TransformOrigin(0f, 1f)

    AnimatedContent(
        targetState = isOpen,
        modifier = modifier,
        contentAlignment = Alignment.BottomStart,
        transitionSpec = {
            if (targetState) {
                (fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) +
                    scaleIn(
                        initialScale = 0.88f,
                        transformOrigin = bottomLeftOrigin,
                        animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)
                    )) togetherWith
                    fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing))
            } else {
                fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) togetherWith
                    (fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) +
                        scaleOut(
                            targetScale = 0.88f,
                            transformOrigin = bottomLeftOrigin,
                            animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)
                        ))
            } using SizeTransform(
                clip = false,
                sizeAnimationSpec = { _, _ ->
                    tween(
                        durationMillis = if (targetState) MarkMotionTokens.ENTER_MS else MarkMotionTokens.EXIT_MS,
                        easing = FastOutSlowInEasing
                    )
                }
            )
        },
        label = "global_add_morph"
    ) { expanded ->
        val corner = if (expanded) 22.dp else 50.dp
        Surface(
            color = if (expanded) colors.modalBg.copy(alpha = if (colors.isDark) 0.96f else 0.97f) else colors.activePillBg,
            shape = RoundedCornerShape(corner),
            border = BorderStroke(
                width = if (expanded) 1.5.dp else 1.dp,
                color = if (expanded) colors.accentCyan.copy(alpha = 0.65f) else colors.activePillBg
            ),
            shadowElevation = if (colors.isDark) 4.dp else 8.dp
        ) {
            if (!expanded) {
                Row(
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onToggle(true) }
                        .padding(horizontal = 18.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("＋", color = colors.accentPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Add", color = colors.activePillInk, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            } else {
                when (currentPage) {
                    0 -> {
                        Column(
                            modifier = Modifier.width(320.dp).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("Inventory", "Grocery", "Meal / Recipe").forEachIndexed { idx, label ->
                                    val selected = localSousChefAddTab == idx
                                    Surface(
                                        color = if (selected) colors.activePillBg else colors.glassRow,
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(1.dp, if (selected) colors.activePillBg else colors.borderSubtle),
                                        modifier = Modifier.clickable { localSousChefAddTab = idx }
                                    ) {
                                        Text(
                                            text = label,
                                            color = if (selected) colors.activePillInk else colors.inkSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            when (localSousChefAddTab) {
                                0 -> {
                                    DarkGlassField(value = inventoryItem, onValueChange = { inventoryItem = it }, placeholder = "Item name...")
                                    DarkGlassField(value = inventoryQty, onValueChange = { inventoryQty = it }, placeholder = "Qty (optional, e.g. 2 or 1 lb)...")
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                        listOf("Refrigerator", "Freezer", "Pantry").forEach { zone ->
                                            val selected = invZone == zone
                                            Surface(
                                                color = if (selected) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                                shape = RoundedCornerShape(16.dp),
                                                border = BorderStroke(1.dp, if (selected) colors.accentCyan else colors.borderSubtle),
                                                modifier = Modifier.weight(1f).clickable { invZone = zone }
                                            ) {
                                                Text(
                                                    text = zone,
                                                    color = if (selected) colors.accentCyan else colors.inkSecondary,
                                                    fontSize = 11.sp,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(vertical = 6.dp),
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                                                )
                                            }
                                        }
                                    }
                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Button(
                                            onClick = {
                                                if (inventoryItem.isNotBlank()) {
                                                    val entry = if (inventoryQty.isNotBlank()) {
                                                        if (inventoryQty.any { it.isLetter() }) {
                                                            "${inventoryQty.trim()} ${inventoryItem.trim()}"
                                                        } else {
                                                            "${inventoryQty.trim()}x ${inventoryItem.trim()}"
                                                        }
                                                    } else inventoryItem.trim()
                                                    repository.addOrUpdateInventoryItem(entry, invZone)
                                                    inventoryItem = ""
                                                    inventoryQty = ""
                                                    onToggle(false)
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Add to Inventory") }
                                        Text("✕", modifier = Modifier.clickable { onToggle(false) }.padding(8.dp), color = colors.inkSecondary)
                                    }
                                }

                                1 -> {
                                    val groceries by repository.groceries.collectAsState()
                                    val prefs by repository.preferences.collectAsState()
                                    val storeTagsInMarkdown = groceries.mapNotNull { Regex("\\[(.*?)]").find(it.text)?.groupValues?.get(1) }
                                    val prefStores = prefs.groceryPreferences.map { it.preferredStore }
                                    val allDynamicStores = (storeTagsInMarkdown + prefStores)
                                        .map { it.trim() }
                                        .filter { it.isNotBlank() && !it.equals("General", true) && !it.equals("Unassigned", true) }
                                        .distinct()

                                    val liveSuggestion = remember(groceryItem, prefs) {
                                        repository.findGrocerySuggestion(groceryItem)
                                    }

                                    AnimatedVisibility(
                                        visible = liveSuggestion != null &&
                                                !groceryItem.trim().equals(liveSuggestion.preferredItem, ignoreCase = true)
                                    ) {
                                        liveSuggestion?.let { sug ->
                                            val cleanStore = sug.preferredStore.trim()
                                            Surface(
                                                color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, colors.accentCyan),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clickable {
                                                        groceryItem = sug.preferredItem
                                                        selectedStore = cleanStore
                                                        showCustomStoreField = false
                                                    }
                                            ) {
                                                Text(
                                                    text = "💡 ${sug.preferredItem} ($cleanStore) ↵",
                                                    color = colors.accentCyan,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }

                                    DarkGlassField(value = groceryItem, onValueChange = { groceryItem = it }, placeholder = "Item...")

                                    Row(
                                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        val isAuto = selectedStore.isEmpty() && !showCustomStoreField
                                        Surface(
                                            color = if (isAuto) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                            shape = RoundedCornerShape(16.dp),
                                            border = BorderStroke(1.dp, if (isAuto) colors.accentCyan else colors.borderSubtle),
                                            modifier = Modifier.clickable { selectedStore = ""; showCustomStoreField = false }
                                        ) {
                                            Text(
                                                text = "Auto / None",
                                                color = if (isAuto) colors.accentCyan else colors.inkSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                            )
                                        }

                                        allDynamicStores.forEach { store ->
                                            val isSel = selectedStore == store && !showCustomStoreField
                                            Surface(
                                                color = if (isSel) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                                shape = RoundedCornerShape(16.dp),
                                                border = BorderStroke(1.dp, if (isSel) colors.accentCyan else colors.borderSubtle),
                                                modifier = Modifier.clickable { selectedStore = store; showCustomStoreField = false }
                                            ) {
                                                Text(
                                                    text = store,
                                                    color = if (isSel) colors.accentCyan else colors.inkSecondary,
                                                    fontSize = 11.sp,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                )
                                            }
                                        }

                                        Surface(
                                            color = if (showCustomStoreField) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                            shape = RoundedCornerShape(16.dp),
                                            border = BorderStroke(1.dp, if (showCustomStoreField) colors.accentCyan else colors.borderSubtle),
                                            modifier = Modifier.clickable { showCustomStoreField = true; selectedStore = "" }
                                        ) {
                                            Text(
                                                text = "+ Store",
                                                color = if (showCustomStoreField) colors.accentCyan else colors.inkSecondary,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                softWrap = false,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                            )
                                        }
                                    }

                                    if (showCustomStoreField) {
                                        DarkGlassField(
                                            value = customStoreInput,
                                            onValueChange = { customStoreInput = it },
                                            placeholder = "Custom store name..."
                                        )
                                    }

                                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                        Button(
                                            onClick = {
                                                if (groceryItem.isNotBlank()) {
                                                    val storeToUse = if (showCustomStoreField && customStoreInput.isNotBlank()) {
                                                        customStoreInput.trim()
                                                    } else selectedStore
                                                    repository.addGroceryItemDirectly(groceryItem.trim(), storeToUse)
                                                    groceryItem = ""
                                                    customStoreInput = ""
                                                    showCustomStoreField = false
                                                    onToggle(false)
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        ) { Text("Add to Grocery List") }
                                        Text("✕", modifier = Modifier.clickable { onToggle(false) }.padding(8.dp), color = colors.inkSecondary)
                                    }
                                }

                                2 -> {
                                    var isImporting by remember { mutableStateOf(false) }

                                    val launcher = rememberLauncherForActivityResult(
                                        ActivityResultContracts.OpenDocument()
                                    ) { uri ->
                                        if (uri != null) {
                                            isImporting = true
                                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                                try {
                                                    val res = com.example.mark2.domain.LocalPdfRecipeParser.importFromUri(
                                                        context = context,
                                                        uri = uri,
                                                        recipesDir = MarkConfig.RECIPES_DIR
                                                    )
                                                    if (res.success && res.savedFile != null) {
                                                        repository.recordFileMutation("04_Library/Recipes/${res.savedFile.name}")
                                                    }
                                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                        if (res.success) {
                                                            Toast.makeText(
                                                                context,
                                                                "Imported '${res.title}' (${res.ingredientCount} ingredients, ${res.stepCount} steps)",
                                                                Toast.LENGTH_LONG
                                                            ).show()
                                                            onSousChefTabSelected(2)
                                                            onToggle(false)
                                                        } else {
                                                            Toast.makeText(
                                                                context,
                                                                "Import failed: ${res.errorMessage ?: "Unknown error"}",
                                                                Toast.LENGTH_LONG
                                                            ).show()
                                                        }
                                                    }
                                                } catch (e: Exception) {
                                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                        Toast.makeText(
                                                            context,
                                                            "Import error: ${e.message ?: "Unexpected failure"}",
                                                            Toast.LENGTH_LONG
                                                        ).show()
                                                    }
                                                } finally {
                                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                        isImporting = false
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.fillMaxWidth()) {
                                        listOf("🔗 URL", "📄 PDF/Photo", "📅 Lock Meal").forEachIndexed { idx, label ->
                                            val selected = mealSubMode == idx
                                            Surface(
                                                color = if (selected) colors.activePillBg else colors.glassRow,
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, if (selected) colors.activePillBg else colors.borderSubtle),
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .clickable { mealSubMode = idx }
                                            ) {
                                                Text(
                                                    text = label,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    fontSize = 10.sp,
                                                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                                    color = if (selected) colors.activePillInk else colors.inkPrimary,
                                                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
                                                )
                                            }
                                        }
                                    }

                                    when (mealSubMode) {
                                        0 -> {
                                            DarkGlassField(
                                                value = recipeUrl,
                                                onValueChange = { recipeUrl = it },
                                                placeholder = "Paste recipe URL..."
                                            )
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Button(
                                                    enabled = !isImporting && recipeUrl.isNotBlank(),
                                                    onClick = {
                                                        val cleanUrl = recipeUrl.trim()
                                                        if (cleanUrl.isNotBlank()) {
                                                            isImporting = true
                                                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                                                try {
                                                                    val searchKeys = repository.searchApiKeys.value
                                                                    val result = com.example.mark2.domain.RecipeUrlExtractor.importRecipeFromUrl(
                                                                        urlStr = cleanUrl,
                                                                        apiKey = searchKeys.firecrawl,
                                                                        vaultRoot = MarkConfig.VAULT_ROOT,
                                                                        tavilyKey = searchKeys.tavily,
                                                                        llmFallback = { prompt -> LlmEngine.generateChat(prompt) }
                                                                    )
                                                                    if (result.success && result.savedFile != null) {
                                                                        repository.recordFileMutation("04_Library/Recipes/${result.savedFile.name}")
                                                                    }
                                                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                                        if (result.success) {
                                                                            Toast.makeText(
                                                                                context,
                                                                                "Imported '${result.title}' (${result.ingredientCount} ingredients via ${result.methodUsed})",
                                                                                Toast.LENGTH_LONG
                                                                            ).show()
                                                                            recipeUrl = ""
                                                                            onSousChefTabSelected(2)
                                                                            onToggle(false)
                                                                        } else {
                                                                            Toast.makeText(
                                                                                context,
                                                                                "Import failed: ${result.errorMessage ?: "Unknown error"}",
                                                                                Toast.LENGTH_LONG
                                                                            ).show()
                                                                        }
                                                                    }
                                                                } catch (e: Exception) {
                                                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                                        Toast.makeText(
                                                                            context,
                                                                            "Import failed: ${e.message ?: "Network error"}",
                                                                            Toast.LENGTH_LONG
                                                                        ).show()
                                                                    }
                                                                } finally {
                                                                    kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                                        isImporting = false
                                                                    }
                                                                }
                                                            }
                                                        }
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(if (isImporting) "⏳ Importing..." else "Import URL")
                                                }
                                                Text(
                                                    "✕",
                                                    modifier = Modifier.clickable { onToggle(false) }.padding(8.dp),
                                                    color = colors.inkSecondary
                                                )
                                            }
                                        }

                                        1 -> {
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Button(
                                                    enabled = !isImporting,
                                                    onClick = {
                                                        launcher.launch(arrayOf("application/pdf", "image/*"))
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                ) {
                                                    Text(if (isImporting) "⏳ Parsing..." else "Pick PDF or Photo")
                                                }
                                                Text(
                                                    "✕",
                                                    modifier = Modifier.clickable { onToggle(false) }.padding(8.dp),
                                                    color = colors.inkSecondary
                                                )
                                            }
                                        }

                                        2 -> {
                                            DarkGlassField(
                                                value = mealName,
                                                onValueChange = { mealName = it },
                                                placeholder = "Meal name..."
                                            )
                                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                listOf("Dinner", "Breakfast").forEach { t ->
                                                    val selected = (t == "Dinner" && isDinner) || (t == "Breakfast" && !isDinner)
                                                    Surface(
                                                        color = if (selected) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                                        shape = RoundedCornerShape(50),
                                                        border = BorderStroke(1.dp, if (selected) colors.accentCyan else colors.borderSubtle),
                                                        modifier = Modifier.clickable { isDinner = (t == "Dinner") }
                                                    ) {
                                                        Text(
                                                            text = t,
                                                            color = if (selected) colors.accentCyan else colors.inkSecondary,
                                                            fontSize = 11.sp,
                                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Row(
                                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Button(
                                                    onClick = {
                                                        if (mealName.isNotBlank()) {
                                                            repository.addMealPlanEntry(
                                                                mealTitle = mealName.trim(),
                                                                slot = if (isDinner) "Dinner" else "Breakfast"
                                                            )
                                                            mealName = ""
                                                            onSousChefTabSelected(2)
                                                            onToggle(false)
                                                        }
                                                    },
                                                    modifier = Modifier.weight(1f)
                                                ) { Text("Save to Meal Plan") }
                                                Text(
                                                    "✕",
                                                    modifier = Modifier.clickable { onToggle(false) }.padding(8.dp),
                                                    color = colors.inkSecondary
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    else -> {
                        Column(
                            modifier = Modifier.width(320.dp).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.horizontalScroll(rememberScrollState())
                            ) {
                                listOf("☑ Task", "📝 Note", "🔁 Chore", "📅 Event", "⏳ Reminder").forEach { mode ->
                                    val selected = activeTodayMode == mode
                                    Surface(
                                        color = if (selected) colors.activePillBg else colors.glassRow,
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(1.dp, if (selected) colors.activePillBg else colors.borderSubtle),
                                        modifier = Modifier.clickable { activeTodayMode = mode }
                                    ) {
                                        Text(
                                            text = mode,
                                            color = if (selected) colors.activePillInk else colors.inkSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                            maxLines = 1,
                                            softWrap = false,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                        )
                                    }
                                }
                            }

                            DarkGlassField(
                                value = todayTitle,
                                onValueChange = { todayTitle = it },
                                placeholder = if (activeTodayMode == "📝 Note") "Note title..." else "Title..."
                            )

                            when (activeTodayMode) {
                                "📝 Note" -> {
                                    OutlinedTextField(
                                        value = noteBody,
                                        onValueChange = { noteBody = it },
                                        placeholder = {
                                            Text(
                                                "Quick note body (saved directly with zero LLM)...",
                                                color = colors.inkMuted,
                                                fontSize = 12.sp
                                            )
                                        },
                                        minLines = 2,
                                        maxLines = 4,
                                        shape = RoundedCornerShape(10.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                        colors = OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = colors.inkPrimary,
                                            unfocusedTextColor = colors.inkPrimary,
                                            focusedContainerColor = colors.glassInput,
                                            unfocusedContainerColor = colors.glassInput,
                                            focusedBorderColor = colors.accentCyan,
                                            unfocusedBorderColor = colors.borderSubtle
                                        )
                                    )
                                    Text(
                                        text = "1-TAP SAVE TO FOLDER",
                                        color = colors.inkMuted,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.9.sp
                                    )
                                    val saveQuickNoteTo: (String?) -> Unit = { explicitFolder ->
                                        val cleanTitle = todayTitle.trim()
                                        val cleanBody = noteBody.trim()
                                        if (explicitFolder != null) {
                                            noteFolder = explicitFolder
                                            noteFolderSelectedByUser = true
                                        }
                                        if (cleanTitle.isNotEmpty() || cleanBody.isNotEmpty()) {
                                            val contentToWrite = cleanBody.ifBlank { cleanTitle }
                                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                                val outcome = captureRouter.routeAndSaveQuickNote(
                                                    title = cleanTitle,
                                                    body = contentToWrite,
                                                    explicitFolder = explicitFolder
                                                )
                                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                    when (outcome) {
                                                        is com.example.mark2.domain.QuickNoteRouteOutcome.Saved -> {
                                                            pendingNoteClarification = null
                                                            noteFolderSelectedByUser = false
                                                            todayTitle = ""
                                                            noteBody = ""
                                                            onToggle(false)
                                                            val suffix = if (outcome.autoRouted) " (Auto-Routed)" else ""
                                                            Toast.makeText(
                                                                context,
                                                                "Saved to ${quickNoteFolderLabel(outcome.folder)}$suffix",
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                        is com.example.mark2.domain.QuickNoteRouteOutcome.NeedsClarification -> {
                                                            pendingNoteClarification = outcome.decision
                                                        }
                                                        is com.example.mark2.domain.QuickNoteRouteOutcome.Failed -> {
                                                            Toast.makeText(
                                                                context,
                                                                outcome.message,
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    pendingNoteClarification?.let { clarify ->
                                        Surface(
                                            color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.55f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Column(
                                                modifier = Modifier.padding(10.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                Text(
                                                    text = clarify.prompt,
                                                    color = colors.inkPrimary,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    listOf(clarify.topFolder, clarify.runnerUpFolder).forEach { choice ->
                                                        Surface(
                                                            color = colors.accentAmber.copy(alpha = 0.22f),
                                                            shape = RoundedCornerShape(8.dp),
                                                            border = BorderStroke(1.dp, colors.accentAmber),
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .clickable { saveQuickNoteTo(choice) }
                                                        ) {
                                                            Text(
                                                                text = quickNoteFolderLabel(choice),
                                                                color = colors.inkPrimary,
                                                                fontSize = 10.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                    Surface(
                                        color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.18f else 0.10f),
                                        shape = RoundedCornerShape(10.dp),
                                        border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.55f)),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .tactilePressScale()
                                            .clickable { saveQuickNoteTo(null) }
                                    ) {
                                        Text(
                                            text = "✨ Auto-Route with Librarian",
                                            color = colors.accentViolet,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                        )
                                    }
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        MarkConfig.NOTE_CAPTURE_FOLDERS.chunked(2).forEach { pair ->
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                pair.forEach { folder ->
                                                    val selected = noteFolder == folder
                                                    Surface(
                                                        color = if (selected) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                                        shape = RoundedCornerShape(10.dp),
                                                        border = BorderStroke(
                                                            1.dp,
                                                            if (selected) colors.accentCyan else colors.borderSubtle
                                                        ),
                                                        modifier = Modifier
                                                            .weight(1f)
                                                            .tactilePressScale()
                                                            .clickable { saveQuickNoteTo(folder) }
                                                    ) {
                                                        Text(
                                                            text = quickNoteFolderLabel(folder),
                                                            color = if (selected) colors.accentCyan else colors.inkPrimary,
                                                            fontSize = 10.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis,
                                                            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                "☑ Task" -> {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        listOf("Low", "Medium", "High").forEach { prio ->
                                            val selected = taskPriority == prio
                                            Surface(
                                                color = if (selected) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, if (selected) colors.accentCyan else colors.borderSubtle),
                                                modifier = Modifier.clickable { taskPriority = prio }
                                            ) {
                                                Text(prio, color = if (selected) colors.accentCyan else colors.inkSecondary, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                            }
                                        }
                                    }
                                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("Today", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { d ->
                                            val selected = taskDay == d
                                            Surface(
                                                color = if (selected) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, if (selected) colors.accentCyan else colors.borderSubtle),
                                                modifier = Modifier.clickable { taskDay = d }
                                            ) {
                                                Text(d, color = if (selected) colors.accentCyan else colors.inkSecondary, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                            }
                                        }
                                    }
                                }

                                "🔁 Chore" -> {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text("Every", color = colors.inkPrimary, fontSize = 11.sp)
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            modifier = Modifier
                                                .background(colors.glassRow, RoundedCornerShape(50))
                                                .border(1.dp, colors.borderSubtle, RoundedCornerShape(50))
                                                .padding(horizontal = 4.dp)
                                        ) {
                                            Text("-", color = colors.accentCyan, fontSize = 14.sp, modifier = Modifier.clickable { if (choreInterval > 1) choreInterval-- }.padding(horizontal = 8.dp, vertical = 4.dp))
                                            Text("$choreInterval", color = colors.inkPrimary, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 4.dp))
                                            Text("+", color = colors.accentCyan, fontSize = 14.sp, modifier = Modifier.clickable { if (choreInterval < 31) choreInterval++ }.padding(horizontal = 8.dp, vertical = 4.dp))
                                        }
                                        listOf("Days", "Weeks", "Months").forEach { u ->
                                            val selected = choreUnit == u
                                            Surface(
                                                color = if (selected) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, if (selected) colors.accentCyan else colors.borderSubtle),
                                                modifier = Modifier.clickable { choreUnit = u }
                                            ) {
                                                Text(u, color = if (selected) colors.accentCyan else colors.inkSecondary, fontSize = 10.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                            }
                                        }
                                    }
                                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun").forEach { d ->
                                            val selected = choreAssignedDay == d
                                            Surface(
                                                color = if (selected) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, if (selected) colors.accentCyan else colors.borderSubtle),
                                                modifier = Modifier.clickable { choreAssignedDay = d }
                                            ) {
                                                Text(d, color = if (selected) colors.accentCyan else colors.inkSecondary, fontSize = 10.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                            }
                                        }
                                    }
                                }

                                "📅 Event" -> {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                        Button(
                                            onClick = {
                                                val c = Calendar.getInstance()
                                                DatePickerDialog(
                                                    context,
                                                    { _, year, month, day ->
                                                        eventDate = String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day)
                                                    },
                                                    c.get(Calendar.YEAR),
                                                    c.get(Calendar.MONTH),
                                                    c.get(Calendar.DAY_OF_MONTH)
                                                ).show()
                                            },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(4.dp)
                                        ) {
                                            Text(if (eventDate.isEmpty()) "📅 Pick Date" else eventDate, maxLines = 1, softWrap = false, fontSize = 10.sp)
                                        }
                                        Button(
                                            onClick = {
                                                val c = Calendar.getInstance()
                                                TimePickerDialog(
                                                    context,
                                                    { _, hour, minute ->
                                                        val amPm = if (hour >= 12) "PM" else "AM"
                                                        val hr = if (hour % 12 == 0) 12 else hour % 12
                                                        val min = minute.toString().padStart(2, '0')
                                                        eventTime = "$hr:$min $amPm"
                                                    },
                                                    c.get(Calendar.HOUR_OF_DAY),
                                                    c.get(Calendar.MINUTE),
                                                    false
                                                ).show()
                                            },
                                            modifier = Modifier.weight(1f),
                                            contentPadding = PaddingValues(4.dp)
                                        ) {
                                            Text(if (eventTime.isEmpty()) "🕒 Pick Time" else eventTime, maxLines = 1, softWrap = false, fontSize = 10.sp)
                                        }
                                    }
                                    DarkGlassField(value = eventLocation, onValueChange = { eventLocation = it }, placeholder = "Location...")
                                }

                                "⏳ Reminder" -> {
                                    Row(modifier = Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        listOf("Tonight", "Tomorrow", "Next Week", "In 1 Month").forEach { r ->
                                            val selected = reminderHorizon == r
                                            Surface(
                                                color = if (selected) colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, if (selected) colors.accentCyan else colors.borderSubtle),
                                                modifier = Modifier.clickable { reminderHorizon = r }
                                            ) {
                                                Text(r, color = if (selected) colors.accentCyan else colors.inkSecondary, fontSize = 10.sp, maxLines = 1, softWrap = false, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                                            }
                                        }
                                    }
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Button(
                                    onClick = {
                                        val cleanTitle = todayTitle.trim()
                                        val cleanNoteBody = noteBody.trim()
                                        if (activeTodayMode == "📝 Note") {
                                            if (cleanTitle.isEmpty() && cleanNoteBody.isEmpty()) return@Button
                                            val contentToWrite = cleanNoteBody.ifBlank { cleanTitle }
                                            val targetFolder = if (noteFolderSelectedByUser) noteFolder else null
                                            scope.launch(kotlinx.coroutines.Dispatchers.IO) {
                                                val outcome = captureRouter.routeAndSaveQuickNote(
                                                    title = cleanTitle,
                                                    body = contentToWrite,
                                                    explicitFolder = targetFolder
                                                )
                                                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                                    when (outcome) {
                                                        is com.example.mark2.domain.QuickNoteRouteOutcome.Saved -> {
                                                            pendingNoteClarification = null
                                                            noteFolderSelectedByUser = false
                                                            todayTitle = ""
                                                            noteBody = ""
                                                            onToggle(false)
                                                            val suffix = if (outcome.autoRouted) " (Auto-Routed)" else ""
                                                            Toast.makeText(
                                                                context,
                                                                "Saved to ${quickNoteFolderLabel(outcome.folder)}$suffix",
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                        is com.example.mark2.domain.QuickNoteRouteOutcome.NeedsClarification -> {
                                                            pendingNoteClarification = outcome.decision
                                                        }
                                                        is com.example.mark2.domain.QuickNoteRouteOutcome.Failed -> {
                                                            Toast.makeText(
                                                                context,
                                                                outcome.message,
                                                                Toast.LENGTH_SHORT
                                                            ).show()
                                                        }
                                                    }
                                                }
                                            }
                                            return@Button
                                        }
                                        if (cleanTitle.isEmpty()) return@Button
                                        val phaseNow = SchedulePhaseResolver.resolveCurrentPhase(
                                            workSchedule = repository.workSchedule.value,
                                            now = Calendar.getInstance(),
                                            scheduleOverrides = repository.scheduleOverrides.value
                                        )
                                        val todayIso = phaseNow.logicalDate.toString()
                                        val todayShort = phaseNow.logicalDayShort

                                        scope.launch {
                                            when (activeTodayMode) {
                                                "☑ Task" -> {
                                                    val resolvedDay = if (taskDay == "Today") todayShort else taskDay
                                                    val resolvedDate = if (taskDay == "Today") todayIso else ""
                                                    val task = TaskItem(
                                                        title = cleanTitle,
                                                        priority = taskPriority.lowercase(Locale.US),
                                                        assignedDay = resolvedDay,
                                                        day = resolvedDay,
                                                        scheduledDate = resolvedDate,
                                                        created = todayIso
                                                    )
                                                    repository.saveTasks(repository.activeTasks.value + task)
                                                }
                                                "🔁 Chore" -> {
                                                    val chore = ChoreItem(
                                                        title = cleanTitle,
                                                        frequency = "every_${choreInterval}_${choreUnit.lowercase(Locale.US)}",
                                                        intervalCount = choreInterval,
                                                        intervalUnit = choreUnit,
                                                        anchorDay = choreAssignedDay,
                                                        assignedDay = choreAssignedDay
                                                    )
                                                    repository.saveChores(repository.chores.value + chore)
                                                }
                                                "📅 Event" -> {
                                                    val event = CalendarEventItem(
                                                        title = cleanTitle,
                                                        date = eventDate.ifBlank { todayIso },
                                                        startTime = eventTime.ifBlank { "All-day" },
                                                        allDay = eventTime.isBlank(),
                                                        location = eventLocation.trim(),
                                                        created = todayIso
                                                    )
                                                    repository.addCalendarEvent(event)
                                                }
                                                "⏳ Reminder" -> {
                                                    captureRouter.processInboxDrop("$cleanTitle (Due: $reminderHorizon)")
                                                }
                                            }
                                        }
                                        todayTitle = ""
                                        noteBody = ""
                                        eventDate = ""
                                        eventTime = ""
                                        eventLocation = ""
                                        onToggle(false)
                                    },
                                    modifier = Modifier.weight(1f)
                                ) { Text(if (activeTodayMode == "📝 Note") "Save to ${quickNoteFolderLabel(noteFolder)}" else "Save") }
                                Text("✕", modifier = Modifier.clickable { onToggle(false) }.padding(8.dp), color = colors.inkSecondary)
                            }

                            // Lightweight Grocery Run Today toggle (gates the Today Groceries tile)
                            val groceryRunDate by repository.groceryRunTodayDate.collectAsState()
                            val widgetWorkSchedule by repository.workSchedule.collectAsState()
                            val widgetScheduleOverrides by repository.scheduleOverrides.collectAsState()
                            val logicalTodayIso = remember(widgetWorkSchedule, widgetScheduleOverrides) {
                                SchedulePhaseResolver.resolveCurrentPhase(
                                    workSchedule = widgetWorkSchedule,
                                    now = Calendar.getInstance(),
                                    scheduleOverrides = widgetScheduleOverrides
                                ).logicalDate.toString()
                            }
                            val isGroceryRunOn = groceryRunDate == logicalTodayIso
                            HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable {
                                        repository.setGroceryRunToday(logicalTodayIso, !isGroceryRunOn)
                                    }
                                    .padding(horizontal = 4.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "🛒 Grocery Run Today",
                                    color = colors.inkPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Surface(
                                    color = if (isGroceryRunOn) colors.accentEmerald.copy(alpha = 0.22f) else colors.glassRow,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(
                                        1.dp,
                                        if (isGroceryRunOn) colors.accentEmerald else colors.borderSubtle
                                    )
                                ) {
                                    Text(
                                        text = if (isGroceryRunOn) "ON" else "OFF",
                                        color = if (isGroceryRunOn) colors.accentEmerald else colors.inkMuted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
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

internal fun quickNoteFolderLabel(folder: String): String = when (folder) {
    "02_Ideas_Goals_Projects" -> "💡 Ideas & Projects"
    "03_Life_Admin" -> "🗂 Life Admin"
    "04_Library" -> "📚 Library"
    "05_Work" -> "💼 Work"
    else -> folder.substringAfter("_").replace("_", " ")
}
