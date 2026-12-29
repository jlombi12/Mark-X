package com.example.mark2.ui.dashboard

import android.app.Activity
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import com.example.mark2.core.MarkConfig
import com.example.mark2.core.MarkNotificationHelper
import com.example.mark2.core.ScheduleTimeFormatter
import com.example.mark2.data.*
import com.example.mark2.domain.CaptureRouter
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.Planner
import com.example.mark2.domain.SavedPlace
import com.example.mark2.domain.SavedPlacesManager
import com.example.mark2.domain.SchedulePhaseResolver
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.llm.LlmEngine
import com.example.mark2.ui.components.GlobalAddAction
import com.example.mark2.ui.components.GlobalQuickCaptureSheet
import com.example.mark2.ui.components.MarkGlassCard
import com.example.mark2.ui.components.MarkGlassDialog
import com.example.mark2.ui.components.MorphingGlobalAddMenuOverlay
import com.example.mark2.ui.components.MorphingGlobalAddOrbButton
import com.example.mark2.ui.components.ProactiveNotificationCaptionBanner
import com.example.mark2.ui.components.SavedPlacesPopupOverlay
import com.example.mark2.ui.components.TopBarLocationBubble
import com.example.mark2.ui.theme.LocalHazeState
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.LocalQualityMode
import com.example.mark2.ui.theme.MarkAnimatedSkyBackdrop
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkCompactAvatar
import com.example.mark2.ui.theme.MarkGlyphIcon
import com.example.mark2.ui.theme.MarkGlyphStyle
import com.example.mark2.ui.theme.MarkHazeLayers
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.MarkTheme
import com.example.mark2.ui.theme.MarkThemeMode
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.markGlass
import com.example.mark2.ui.theme.markMeniscusBorder
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters
import java.util.*
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sign

data class TodayPaneParallaxState(
    val progress: Float,
    val horizontalInsetDp: Float,
    val topClearanceFraction: Float,
    val bottomClearanceFraction: Float,
    val cornerRadiusDp: Float,
    val scale: Float,
    val paneSurfaceAlphaFactor: Float,
    val borderAlpha: Float,
    val skyParallaxBoost: Float,
    val topChromeOffsetDp: Float
)

fun computeTodayPaneParallaxState(
    expansionProgress: Float,
    reducedMotion: Boolean
): TodayPaneParallaxState {
    val p = expansionProgress.coerceIn(0f, 1f)
    val inv = 1f - p
    return TodayPaneParallaxState(
        progress = p,
        horizontalInsetDp = 14f * inv,
        topClearanceFraction = inv,
        bottomClearanceFraction = inv,
        cornerRadiusDp = 26f * inv,
        scale = if (reducedMotion) 1f else 0.962f + 0.038f * p,
        paneSurfaceAlphaFactor = inv,
        borderAlpha = (1f - p * 1.25f).coerceIn(0f, 1f),
        skyParallaxBoost = if (reducedMotion) 0f else 0.42f * p,
        topChromeOffsetDp = if (reducedMotion) 0f else -4f * p
    )
}

fun computeBottomNavScrubPosition(
    xPx: Float,
    slotWidthPx: Float,
    tabCount: Int
): Float {
    if (slotWidthPx <= 0f || tabCount <= 1) return 0f
    return ((xPx / slotWidthPx) - 0.5f).coerceIn(0f, (tabCount - 1).toFloat())
}

fun computeBottomNavSnapIndex(
    position: Float,
    lastDragDeltaPx: Float,
    tabCount: Int
): Int {
    if (tabCount <= 1) return 0
    val flickBias = if (abs(lastDragDeltaPx) > 12f) sign(lastDragDeltaPx) * 0.22f else 0f
    return (position + flickBias).roundToInt().coerceIn(0, tabCount - 1)
}

fun decomposePagerPosition(position: Float, pageCount: Int): Pair<Int, Float> {
    if (pageCount <= 1) return 0 to 0f
    val clamped = position.coerceIn(0f, (pageCount - 1).toFloat())
    val nearest = clamped.roundToInt().coerceIn(0, pageCount - 1)
    val fraction = (clamped - nearest.toFloat()).coerceIn(-0.5f, 0.5f)
    return nearest to fraction
}

private class ParallaxWindowClipShape(
    private val leftPx: Float,
    private val topPx: Float,
    private val rightInsetPx: Float,
    private val bottomInsetPx: Float,
    private val cornerRadiusPx: Float
) : Shape {
    override fun createOutline(
        size: Size,
        layoutDirection: LayoutDirection,
        density: Density
    ): Outline {
        val right = (size.width - rightInsetPx).coerceAtLeast(leftPx + 1f)
        val bottom = (size.height - bottomInsetPx).coerceAtLeast(topPx + 1f)
        val r = cornerRadiusPx.coerceAtLeast(0f)
        return Outline.Rounded(
            RoundRect(
                left = leftPx,
                top = topPx,
                right = right,
                bottom = bottom,
                radiusX = r,
                radiusY = r
            )
        )
    }
}
@Composable
fun DashboardScreen(
    repository: VaultRepository,
    captureRouter: CaptureRouter
) {
    val activeTasks by repository.activeTasks.collectAsState()
    val chores by repository.chores.collectAsState()
    val habits by repository.habits.collectAsState()
    val horizonRadar by repository.horizonRadar.collectAsState()
    val upcomingRadar = remember(horizonRadar) {
        horizonRadar.filter { it.daysOut in 0..30 }
    }
    val odysseusProfile by repository.odysseusProfile.collectAsState()
    val storeGroupedGroceries by repository.storeGroupedGroceries.collectAsState()
    val calendarEvents by repository.calendarEvents.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val workSchedule: Map<String, String> by repository.workSchedule.collectAsState()
    val scheduleOverrides by repository.scheduleOverrides.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val workspaceReloadEpoch by repository.workspaceReloadEpoch.collectAsState()
    val activeInAppBanner by MarkNotificationHelper.activeInAppBanner.collectAsState()
    val pendingOpenListPath by MarkNotificationHelper.pendingOpenListPath.collectAsState()
    val recentSession by repository.recentSession.collectAsState()
    val backendStatus by LlmEngine.backendStatus.collectAsState()
    
    val chatSessions by repository.chatSessions.collectAsState()
    val activeSessionId by repository.activeSessionId.collectAsState()
    val activeStation by repository.activeStation.collectAsState()
    val proposals by repository.proposals.collectAsState()
    val resolvedProposalStates = remember(proposals) {
        proposals.associate { it.id to it.status }
    }
    // Optional Add-On Packs (all OFF by default; surfaced strictly inside Library)
    val enabledAddOnPacks = remember(
        preferences.enableKitchenPack,
        preferences.enableHealthPack,
        preferences.enableDeskPack
    ) {
        LibraryAddOnPack.enabledPacks(
            kitchenEnabled = preferences.enableKitchenPack,
            healthEnabled = preferences.enableHealthPack,
            deskEnabled = preferences.enableDeskPack
        )
    }

    var selectedBottomTabIndex by rememberSaveable { mutableIntStateOf(MarkBottomTab.TODAY.index) }
    val mainHorizontalPagerState = rememberPagerState(
        initialPage = selectedBottomTabIndex.coerceIn(0, MarkBottomTab.tabs.lastIndex),
        pageCount = { MarkBottomTab.tabs.size }
    )
    val selectedBottomTab = MarkBottomTab.fromIndex(mainHorizontalPagerState.currentPage)
    val isMainPagerDragging by mainHorizontalPagerState.interactionSource.collectIsDraggedAsState()
    var navBarScrubJob by remember { mutableStateOf<Job?>(null) }

    var activeAddOnPackKey by rememberSaveable { mutableStateOf<String?>(null) }
    val activeAddOnPack = remember(activeAddOnPackKey, enabledAddOnPacks) {
        enabledAddOnPacks.firstOrNull { it.page.stateKey == activeAddOnPackKey }
    }
    LaunchedEffect(enabledAddOnPacks, activeAddOnPackKey) {
        if (activeAddOnPackKey != null && enabledAddOnPacks.none { it.page.stateKey == activeAddOnPackKey }) {
            activeAddOnPackKey = null
        }
    }

    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotionEnabled()

    var selectedSousChefTab by rememberSaveable { mutableIntStateOf(0) }
    var rootCoords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var talkButtonRect by remember { mutableStateOf<Rect?>(null) }
    var mediaButtonRect by remember { mutableStateOf<Rect?>(null) }
    var libraryTargetFile by remember { mutableStateOf<File?>(null) }
    var libraryInitialTab by remember { mutableStateOf("Lists") }
    var libraryExpandedListPath by remember { mutableStateOf<String?>(null) }
    var showWeekAheadHabitDialog by remember { mutableStateOf(false) }
    var showMarkVModal by remember { mutableStateOf(false) }
    var showMarksBrain by rememberSaveable { mutableStateOf(false) }
    var showVoiceStudio by remember { mutableStateOf(false) }
    var showAutomationsModal by remember { mutableStateOf(false) }
    var showToolTelemetryModal by remember { mutableStateOf(false) }
    var showOnboardingPreview by rememberSaveable { mutableStateOf(false) }
    var showMediaIntakeSheet by remember { mutableStateOf(false) }
    var showSavedPlacesPopup by remember { mutableStateOf(false) }
    val savedPlaces by SavedPlacesManager.placesFlow.collectAsState()
    var currentSavedPlace by remember { mutableStateOf<SavedPlace?>(null) }
    var showGlobalAddMenu by remember { mutableStateOf(false) }
    var activeGlobalAddAction by remember { mutableStateOf<GlobalAddAction?>(null) }
    var pendingCameraFile by remember { mutableStateOf<File?>(null) }

    LaunchedEffect(workspaceReloadEpoch) {
        val loaded = withContext(Dispatchers.IO) { SavedPlacesManager.loadPlaces() }
        currentSavedPlace = withContext(Dispatchers.IO) {
            SavedPlacesManager.detectCurrentSavedPlace(context, loaded)
        }
    }
    LaunchedEffect(savedPlaces) {
        currentSavedPlace = withContext(Dispatchers.IO) {
            SavedPlacesManager.detectCurrentSavedPlace(context, savedPlaces)
        }
    }
    val appPrefsLoaded by VaultStorageManager.isLoaded.collectAsState()
    val onboardingCompleted by VaultStorageManager.onboardingCompleted.collectAsState()
    val seenWalkthroughPages by VaultStorageManager.seenWalkthroughPages.collectAsState()

    var activeArtifact by remember { mutableStateOf<PrepArtifact?>(null) }
    var askMarkStation by remember { mutableStateOf(MarkStation.MAIN) }
    var askMarkOpenHistory by remember { mutableStateOf(false) }
    var askMarkPrefillDraft by remember { mutableStateOf("") }
    var askMarkInitialAttachedFile by remember { mutableStateOf<File?>(null) }
    var askMarkScopedContext by remember { mutableStateOf("") }
    var askMarkScopedContextLabel by remember { mutableStateOf("") }

    fun navigateToTab(tab: MarkBottomTab) {
        showGlobalAddMenu = false
        if (tab != MarkBottomTab.LIBRARY) {
            activeAddOnPackKey = null
        }
        selectedBottomTabIndex = tab.index
        navBarScrubJob?.cancel()
        navBarScrubJob = scope.launch {
            if (reducedMotion) {
                mainHorizontalPagerState.scrollToPage(tab.index)
            } else {
                mainHorizontalPagerState.animateScrollToPage(
                    page = tab.index,
                    animationSpec = tween(
                        durationMillis = MarkMotionTokens.LIQUID_DROPLET_SLIDE_MS,
                        easing = MarkMotionTokens.LiquidDropletSlideEasing
                    )
                )
            }
        }
    }

    fun openAskMark(
        station: MarkStation = MarkStation.MAIN,
        openHistory: Boolean = false,
        prefillDraft: String = "",
        attachedFile: File? = null,
        scopedContext: String = "",
        scopedContextLabel: String = ""
    ) {
        askMarkStation = station
        askMarkOpenHistory = openHistory
        if (prefillDraft.isNotBlank()) askMarkPrefillDraft = prefillDraft
        if (attachedFile != null) askMarkInitialAttachedFile = attachedFile
        if (scopedContext.isNotBlank()) {
            askMarkScopedContext = scopedContext
            askMarkScopedContextLabel = scopedContextLabel
        }
        repository.selectStation(station)
        navigateToTab(MarkBottomTab.ASK_MARK)
    }

    fun openLibrary(
        targetFile: File? = null,
        initialTab: String = if (targetFile != null) "Notes" else "Lists",
        expandedListPath: String? = null
    ) {
        activeAddOnPackKey = null
        libraryTargetFile = targetFile
        libraryInitialTab = initialTab
        libraryExpandedListPath = expandedListPath
        navigateToTab(MarkBottomTab.LIBRARY)
    }

    LaunchedEffect(pendingOpenListPath) {
        val path = pendingOpenListPath
        if (!path.isNullOrBlank()) {
            MarkNotificationHelper.consumePendingOpenList()
            openLibrary(
                initialTab = "Lists",
                expandedListPath = path
            )
        }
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

    // Vertical Pager for Today tab: Page 0 = Today Overview, Page 1 = Week Ahead
    val briefingVerticalPager = rememberPagerState(initialPage = 0, pageCount = { 2 })
    var isCalendarAgendaPopupOpen by remember { mutableStateOf(false) }

    LaunchedEffect(mainHorizontalPagerState.settledPage) {
        val settled = mainHorizontalPagerState.settledPage
        selectedBottomTabIndex = settled
        if (settled != MarkBottomTab.LIBRARY.index) {
            activeAddOnPackKey = null
        }
        if (settled != MarkBottomTab.TODAY.index && briefingVerticalPager.currentPage != 0) {
            briefingVerticalPager.scrollToPage(0)
        }
    }

    val continuousPagerPosition = (
        mainHorizontalPagerState.currentPage + mainHorizontalPagerState.currentPageOffsetFraction
        ).coerceIn(0f, (MarkBottomTab.tabs.size - 1).toFloat())
    val todayPresence = (1f - abs(continuousPagerPosition)).coerceIn(0f, 1f)
    val rawVerticalExpansion = (
        briefingVerticalPager.currentPage + briefingVerticalPager.currentPageOffsetFraction
        ).coerceIn(0f, 1f)
    val expansionProgress = (rawVerticalExpansion * todayPresence).coerceIn(0f, 1f)
    val todayParallax = computeTodayPaneParallaxState(
        expansionProgress = expansionProgress,
        reducedMotion = reducedMotion
    )
    val skyProgress = (
        ((continuousPagerPosition / 2f) * 0.24f) + todayParallax.skyParallaxBoost
        ).coerceIn(0f, 1f)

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
            openAskMark(station = matchedStation, openHistory = false)
            activity?.intent?.removeExtra(com.example.mark2.core.MarkNotificationHelper.EXTRA_OPEN_CHAT_DIRECT)
            activity?.intent?.removeExtra(com.example.mark2.core.MarkNotificationHelper.EXTRA_SESSION_ID)
        } else if (activity?.intent?.getBooleanExtra("EXTRA_OPEN_CHAT_CATALOG", false) == true) {
            openAskMark(MarkStation.MAIN, openHistory = true)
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
        selectedBottomTab == MarkBottomTab.LIBRARY && activeAddOnPack == LibraryAddOnPack.KITCHEN -> MarkStation.SOUS_CHEF
        selectedBottomTab == MarkBottomTab.LIBRARY && activeAddOnPack == LibraryAddOnPack.WELLNESS -> MarkStation.COACH
        selectedBottomTab == MarkBottomTab.LIBRARY && activeAddOnPack == LibraryAddOnPack.RESEARCH -> MarkStation.ODYSSEUS
        selectedBottomTab == MarkBottomTab.TODAY && briefingVerticalPager.currentPage == 1 -> MarkStation.OPS
        selectedBottomTab == MarkBottomTab.TODAY -> MarkStation.MAIN
        selectedBottomTab == MarkBottomTab.ASK_MARK -> askMarkStation
        else -> activeStation
    }

    val handlePickedMediaUri: (android.net.Uri) -> Unit = { uri ->
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                repository.copyAttachmentToVault(context, uri, "chat_attachments")
            }
            if (saved != null) {
                openAskMark(contextualStation, attachedFile = saved)
            } else {
                Toast.makeText(context, "Could not attach that file. Please try another.", Toast.LENGTH_SHORT).show()
            }
        }
    }

    val cameraCaptureLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val tempFile = pendingCameraFile
        pendingCameraFile = null
        if (success && tempFile != null && tempFile.exists()) {
            scope.launch {
                val saved = withContext(Dispatchers.IO) {
                    val uri = runCatching {
                        FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", tempFile)
                    }.getOrNull()
                    val copied = uri?.let { repository.copyAttachmentToVault(context, it, "chat_attachments") }
                    runCatching { tempFile.delete() }
                    copied
                }
                if (saved != null) {
                    openAskMark(contextualStation, attachedFile = saved)
                } else {
                    Toast.makeText(context, "Could not save photo. Please try again.", Toast.LENGTH_SHORT).show()
                }
            }
        } else {
            runCatching { tempFile?.delete() }
        }
    }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) handlePickedMediaUri(uri)
    }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) handlePickedMediaUri(uri)
    }

    fun launchNativeCameraCapture() {
        runCatching {
            val exportsDir = File(context.cacheDir, "shared_exports").apply { mkdirs() }
            val photoFile = File(exportsDir, "capture_${System.currentTimeMillis()}.jpg")
            pendingCameraFile = photoFile
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                photoFile
            )
            cameraCaptureLauncher.launch(uri)
        }.onFailure {
            pendingCameraFile = null
            Toast.makeText(
                context,
                "Could not open camera on this device — try choosing a photo instead.",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    fun launchNativePhotoPicker() {
        runCatching {
            photoPickerLauncher.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }.onFailure {
            filePickerLauncher.launch(arrayOf("image/*"))
        }
    }

    BackHandler(enabled = activeArtifact == null && selectedBottomTab == MarkBottomTab.LIBRARY && activeAddOnPack != null) {
        activeAddOnPackKey = null
    }
    BackHandler(enabled = activeArtifact == null && selectedBottomTab != MarkBottomTab.TODAY && activeAddOnPack == null) {
        navigateToTab(MarkBottomTab.TODAY)
    }

    MarkTheme(themeMode = themeMode) {
        val colors = LocalMarkColors.current
        val imeOpen = WindowInsets.ime.getBottom(density) > 0

        if (!appPrefsLoaded) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.skyBottom)
            )
        } else if (!onboardingCompleted) {
            OnboardingModal(
                repository = repository,
                isPreviewMode = false,
                onDismiss = {}
            )
        } else {
        CompositionLocalProvider(
            LocalHazeState provides hazeState,
            LocalQualityMode provides isQualityMode
        ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coords -> rootCoords = coords }
                ) {
                    // 1. SIBLING ANIMATED SHARED SKY BACKDROP (Captured by hazeSource; draw-phase drift + sky parallax)
                    MarkAnimatedSkyBackdrop(
                        skyProgress = skyProgress,
                        colors = colors,
                        modifier = Modifier
                            .fillMaxSize()
                            .hazeSource(
                                state = hazeState,
                                zIndex = MarkHazeLayers.SKY_BACKDROP_Z,
                                key = "sky_backdrop"
                            )
                    )

                    val statusBarTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
                    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                    val baseTopClearance = statusBarTop + 52.dp
                    val baseBottomClearance = navBarBottom + 86.dp

                    // 2. PRIMARY 3-TAB HORIZONTAL PAGER (Today · Ask Mark · Library)
                    HorizontalPager(
                        state = mainHorizontalPagerState,
                        userScrollEnabled = !isCalendarAgendaPopupOpen && activeArtifact == null && !showGlobalAddMenu,
                        modifier = Modifier.fillMaxSize()
                    ) { pageIndex ->
                        when (MarkBottomTab.fromIndex(pageIndex)) {
                            MarkBottomTab.TODAY -> {
                                val horizontalInsetPx = with(density) { todayParallax.horizontalInsetDp.dp.toPx() }
                                val topInsetPx = with(density) { (baseTopClearance * todayParallax.topClearanceFraction).toPx() }
                                val bottomInsetPx = with(density) { (baseBottomClearance * todayParallax.bottomClearanceFraction).toPx() }
                                val cornerPx = with(density) { todayParallax.cornerRadiusDp.dp.toPx() }
                                val windowClipShape = remember(horizontalInsetPx, topInsetPx, bottomInsetPx, cornerPx) {
                                    ParallaxWindowClipShape(
                                        leftPx = horizontalInsetPx,
                                        topPx = topInsetPx,
                                        rightInsetPx = horizontalInsetPx,
                                        bottomInsetPx = bottomInsetPx,
                                        cornerRadiusPx = cornerPx
                                    )
                                }
                                val paneFillColor = colors.glassCard
                                val basePaneAlpha = if (colors.isDark) 0.44f else 0.50f
                                val rimTopColor = Color.White.copy(alpha = if (colors.isDark) 0.42f else 0.85f)
                                val rimMidColor = if (colors.isDark) {
                                    Color.White.copy(alpha = 0.14f)
                                } else {
                                    colors.borderStrong.copy(alpha = 0.34f)
                                }
                                val rimBottomColor = if (colors.isDark) {
                                    MarkBrandPalette.BrandOrangeBright.copy(alpha = 0.40f)
                                } else {
                                    colors.borderStrong.copy(alpha = 0.65f)
                                }

                                Box(
                                    modifier = Modifier
                                        .fillMaxSize()
                                        .graphicsLayer {
                                            scaleX = todayParallax.scale
                                            scaleY = todayParallax.scale
                                            transformOrigin = TransformOrigin(0.5f, 0.44f)
                                        }
                                        .drawBehind {
                                            val fillAlpha = basePaneAlpha * todayParallax.paneSurfaceAlphaFactor
                                            if (fillAlpha > 0.005f) {
                                                val rw = (size.width - horizontalInsetPx * 2f).coerceAtLeast(1f)
                                                val rh = (size.height - topInsetPx - bottomInsetPx).coerceAtLeast(1f)
                                                drawRoundRect(
                                                    color = paneFillColor.copy(alpha = fillAlpha),
                                                    topLeft = Offset(horizontalInsetPx, topInsetPx),
                                                    size = Size(rw, rh),
                                                    cornerRadius = CornerRadius(cornerPx, cornerPx)
                                                )
                                            }
                                        }
                                        .drawWithContent {
                                            drawContent()
                                            val bAlpha = todayParallax.borderAlpha
                                            if (bAlpha > 0.01f) {
                                                val strokePx = 1.15.dp.toPx()
                                                val half = strokePx / 2f
                                                val l = horizontalInsetPx + half
                                                val t = topInsetPx + half
                                                val rw = (size.width - horizontalInsetPx * 2f - strokePx).coerceAtLeast(1f)
                                                val rh = (size.height - topInsetPx - bottomInsetPx - strokePx).coerceAtLeast(1f)
                                                drawRoundRect(
                                                    brush = Brush.verticalGradient(
                                                        colors = listOf(
                                                            rimTopColor.copy(alpha = rimTopColor.alpha * bAlpha),
                                                            rimMidColor.copy(alpha = rimMidColor.alpha * bAlpha),
                                                            rimBottomColor.copy(alpha = rimBottomColor.alpha * bAlpha)
                                                        ),
                                                        startY = t,
                                                        endY = t + rh
                                                    ),
                                                    topLeft = Offset(l, t),
                                                    size = Size(rw, rh),
                                                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                                                    style = Stroke(width = strokePx)
                                                )
                                            }
                                        }
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .clip(windowClipShape)
                                    ) {
                                        VerticalPager(
                                            state = briefingVerticalPager,
                                            userScrollEnabled = !isCalendarAgendaPopupOpen,
                                            modifier = Modifier.fillMaxSize()
                                        ) { vPage ->
                                                if (vPage == 0) {
                                                    TodayOverviewPane(
                                                        modifier = Modifier
                                                            .fillMaxSize()
                                                            .padding(
                                                                start = 14.dp,
                                                                end = 14.dp,
                                                                top = baseTopClearance,
                                                                bottom = baseBottomClearance
                                                            ),
                                                        repository = repository,
                                                        captureRouter = captureRouter,
                                                        activeTasks = activeTasks,
                                                        workSchedule = workSchedule,
                                                        onStepInsideWeek = {
                                                            scope.launch { briefingVerticalPager.animateScrollToPage(1) }
                                                        },
                                                        onLaunchArtifact = { activeArtifact = it },
                                                        onOpenStationChat = { st -> openAskMark(st) },
                                                        onOpenVaultFile = { relPath ->
                                                            openLibrary(
                                                                targetFile = repository.resolveOrCreateLivingDoc(relPath),
                                                                initialTab = "Notes"
                                                            )
                                                        },
                                                        onOpenMediaIntake = { showMediaIntakeSheet = true },
                                                        onOpenLibrary = { openLibrary(initialTab = "Lists") },
                                                        onOpenSettings = { showMarkVModal = true },
                                                        onOpenMarksBrain = { showMarksBrain = true }
                                                    )
                                                } else {
                                                        val logicalPhase = remember(workSchedule, scheduleOverrides) {
                                                            SchedulePhaseResolver.resolveCurrentPhase(
                                                                workSchedule = workSchedule,
                                                                now = Calendar.getInstance(),
                                                                scheduleOverrides = scheduleOverrides
                                                            )
                                                        }
                                                        val logicalToday = logicalPhase.logicalDate
                                                        val logicalDayShort = logicalPhase.logicalDayShort
                                                        val monthDeviceEventsCache by repository.monthDeviceEventsCache.collectAsState()

                                                        var isMonthExpanded by rememberSaveable { mutableStateOf(false) }
                                                        var weekOffset by rememberSaveable { mutableIntStateOf(0) }
                                                        var displayedMonthIso by rememberSaveable {
                                                            mutableStateOf(YearMonth.from(logicalToday).toString())
                                                        }
                                                        val displayedMonth = remember(displayedMonthIso, logicalToday) {
                                                            runCatching { YearMonth.parse(displayedMonthIso) }
                                                                .getOrElse { YearMonth.from(logicalToday) }
                                                        }
                                                        val displayedMonthKey = displayedMonth.toString()
                                                        val extraMonthEvents = monthDeviceEventsCache[displayedMonthKey].orEmpty()
                                                        val isMonthCached = monthDeviceEventsCache.containsKey(displayedMonthKey)

                                                        var selectedAgendaDateIso by remember { mutableStateOf<String?>(null) }
                                                        var selectedCellBounds by remember { mutableStateOf<Rect?>(null) }
                                                        var overlayBoundsInRoot by remember { mutableStateOf(Rect.Zero) }
                                                        var agendaDismissTick by remember { mutableIntStateOf(0) }
                                                        val cellBoundsMap = remember { mutableStateMapOf<LocalDate, Rect>() }

                                                        val selectedAgendaDate = remember(selectedAgendaDateIso) {
                                                            selectedAgendaDateIso?.let { iso ->
                                                                runCatching { LocalDate.parse(iso) }.getOrNull()
                                                            }
                                                        }

                                                        LaunchedEffect(selectedAgendaDateIso) {
                                                            isCalendarAgendaPopupOpen = selectedAgendaDateIso != null
                                                        }
                                                        DisposableEffect(Unit) {
                                                            onDispose { isCalendarAgendaPopupOpen = false }
                                                        }
                                                        LaunchedEffect(briefingVerticalPager.currentPage, selectedBottomTab) {
                                                            if (briefingVerticalPager.currentPage != 1 || selectedBottomTab != MarkBottomTab.TODAY) {
                                                                selectedAgendaDateIso = null
                                                                selectedCellBounds = null
                                                            }
                                                        }
                                                        val activeWeekMonday = remember(logicalToday, weekOffset) {
                                                            logicalToday
                                                                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                                                                .plusWeeks(weekOffset.toLong())
                                                        }
                                                        val activeWeekMonth = remember(activeWeekMonday) {
                                                            YearMonth.from(activeWeekMonday)
                                                        }
                                                        val activeWeekMonthKey = activeWeekMonth.toString()
                                                        val isActiveWeekMonthCached = monthDeviceEventsCache.containsKey(activeWeekMonthKey)
                                                        val activeExtraEvents = if (isMonthExpanded) {
                                                            extraMonthEvents
                                                        } else {
                                                            monthDeviceEventsCache[activeWeekMonthKey].orEmpty()
                                                        }

                                                        LaunchedEffect(isMonthExpanded, displayedMonthKey, isMonthCached, weekOffset, activeWeekMonthKey, isActiveWeekMonthCached) {
                                                            if (isMonthExpanded && !isMonthCached) {
                                                                repository.ensureMonthCalendarLoaded(displayedMonth)
                                                            }
                                                            if (!isMonthExpanded && weekOffset != 0 && !isActiveWeekMonthCached) {
                                                                repository.ensureMonthCalendarLoaded(activeWeekMonth)
                                                            }
                                                        }

                                                        BackHandler(enabled = selectedAgendaDate != null) {
                                                            agendaDismissTick++
                                                        }
                                                        BackHandler(
                                                            enabled = selectedAgendaDate == null &&
                                                                isMonthExpanded &&
                                                                briefingVerticalPager.currentPage == 1
                                                        ) {
                                                            isMonthExpanded = false
                                                        }

                                                        Box(
                                                            modifier = Modifier
                                                                .fillMaxSize()
                                                                .onGloballyPositioned { coords ->
                                                                    overlayBoundsInRoot = coords.boundsInRoot()
                                                                }
                                                        ) {
                                                            Column(
                                                                modifier = Modifier
                                                                    .fillMaxSize()
                                                                    .hazeSource(
                                                                        state = hazeState,
                                                                        zIndex = MarkHazeLayers.SCROLL_CONTENT_Z,
                                                                        key = "week_ahead_scroll"
                                                                    )
                                                                    .verticalScroll(rememberScrollState())
                                                                    .padding(horizontal = 14.dp)
                                                                    .padding(top = statusBarTop + 56.dp, bottom = navBarBottom + 96.dp),
                                                                verticalArrangement = Arrangement.spacedBy(12.dp)
                                                            ) {
                                                                Row(
                                                                    modifier = Modifier.fillMaxWidth(),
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
                                                                                selectedAgendaDateIso = null
                                                                                selectedCellBounds = null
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
                                                                    repository = repository,
                                                                    chores = chores,
                                                                    logicalToday = logicalToday,
                                                                    weekOffset = weekOffset,
                                                                    onWeekOffsetChange = { weekOffset = it },
                                                                    isMonthExpanded = isMonthExpanded,
                                                                    onToggleMonthExpanded = {
                                                                        if (!isMonthExpanded) {
                                                                            val currentWeekMonday = logicalToday
                                                                                .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
                                                                                .plusWeeks(weekOffset.toLong())
                                                                            displayedMonthIso = YearMonth.from(currentWeekMonday).toString()
                                                                        }
                                                                        isMonthExpanded = !isMonthExpanded
                                                                    },
                                                                    displayedMonth = displayedMonth,
                                                                    onDisplayedMonthChange = { nextMonth ->
                                                                        displayedMonthIso = nextMonth.toString()
                                                                    },
                                                                    selectedDate = selectedAgendaDate,
                                                                    extraDeviceEvents = activeExtraEvents,
                                                                    onCellBoundsCaptured = { date, bounds ->
                                                                        cellBoundsMap[date] = bounds
                                                                    },
                                                                    onMonthDayTapped = { date, bounds ->
                                                                        selectedCellBounds = bounds ?: cellBoundsMap[date]
                                                                        selectedAgendaDateIso = date.toString()
                                                                    },
                                                                    onTaskDateChange = { task, targetDate ->
                                                                        repository.updateTaskScheduledDate(task, targetDate)
                                                                    }
                                                                )
                                                                DayOfHabitTickerCard(
                                                                    habits = habits,
                                                                    todayShort = logicalDayShort,
                                                                    onToggleToday = { habitName ->
                                                                        repository.toggleHabitDay(habitName, logicalDayShort)
                                                                    },
                                                                    onAddHabit = { showWeekAheadHabitDialog = true },
                                                                    onOpenWellness = if (preferences.enableHealthPack) {
                                                                        {
                                                                            navigateToTab(MarkBottomTab.LIBRARY)
                                                                            activeAddOnPackKey = LibraryAddOnPack.WELLNESS.page.stateKey
                                                                        }
                                                                    } else null
                                                                )
                                                                val weekendActionPlan = remember(
                                                                    logicalToday,
                                                                    workSchedule,
                                                                    scheduleOverrides,
                                                                    chores,
                                                                    activeTasks,
                                                                    odysseusProfile.projects,
                                                                    storeGroupedGroceries,
                                                                    calendarEvents,
                                                                    deviceCalendarEvents,
                                                                    preferences.calendarWorkShiftId,
                                                                    preferences.calendarWorkShiftKeyword,
                                                                    preferences.useWorkScheduleFile
                                                                ) {
                                                                    val eventsByDate = (0L..6L).associate { offset ->
                                                                        val iso = logicalToday.plusDays(offset).toString()
                                                                        iso to repository.getMergedEventsForDate(iso).filterNot {
                                                                            SituationCompiler.isWorkShiftEvent(
                                                                                calendarId = it.calendarId,
                                                                                title = it.title,
                                                                                preferences = preferences
                                                                            )
                                                                        }
                                                                    }
                                                                    Planner.computeWeekendActionPlan(
                                                                        logicalToday = logicalToday,
                                                                        workSchedule = repository.effectiveWorkSchedule(),
                                                                        scheduleOverrides = repository.effectiveScheduleOverrides(),
                                                                        chores = chores,
                                                                        tasks = activeTasks,
                                                                        projects = odysseusProfile.projects,
                                                                        openGroceryCount = storeGroupedGroceries.count { !it.checked },
                                                                        nonWorkEventsByDate = eventsByDate
                                                                    )
                                                                }
                                                                CompactWeekendActionCard(
                                                                    plan = weekendActionPlan,
                                                                    onToggleChore = { chore ->
                                                                        repository.toggleChoreCompletion(chore)
                                                                    },
                                                                    onChoreChangeDay = { chore, nextDay ->
                                                                        repository.updateChoreDay(chore, nextDay)
                                                                    },
                                                                    onOpenGroceryLists = {
                                                                        openLibrary(
                                                                            initialTab = "Lists",
                                                                            expandedListPath = MarkConfig.GROCERY_FILE.absolutePath
                                                                        )
                                                                    },
                                                                    onOpenChoresInLibrary = {
                                                                        openLibrary(initialTab = "Lists")
                                                                    },
                                                                    onOpenDeskProject = if (preferences.enableDeskPack) {
                                                                        {
                                                                            navigateToTab(MarkBottomTab.LIBRARY)
                                                                            activeAddOnPackKey = LibraryAddOnPack.RESEARCH.page.stateKey
                                                                        }
                                                                    } else null,
                                                                    onSqueezeOptionSelected = { option ->
                                                                        openAskMark(
                                                                            station = MarkStation.MAIN,
                                                                            prefillDraft = "Tight week ahead — let's ${option.lowercase(Locale.US)}"
                                                                        )
                                                                    }
                                                                )
                                                                HorizonRadarWeekCard(
                                                                    items = upcomingRadar,
                                                                    onTierChange = { item, newTier ->
                                                                        repository.setHorizonItemTier(item.id, newTier)
                                                                    }
                                                                )
                                                                if (showWeekAheadHabitDialog) {
                                                                    HabitScheduleDialog(
                                                                        existingHabit = null,
                                                                        onDismiss = { showWeekAheadHabitDialog = false },
                                                                        onSave = { name, target, reminderTime ->
                                                                            repository.addHabit(
                                                                                name = name,
                                                                                target = target,
                                                                                reminderTime = reminderTime
                                                                            )
                                                                            showWeekAheadHabitDialog = false
                                                                        }
                                                                    )
                                                                }
                                                            }

                                                            CalendarDayAgendaPopupOverlay(
                                                                selectedDate = selectedAgendaDate,
                                                                sourceCellBoundsInRoot = selectedCellBounds,
                                                                overlayBoundsInRoot = overlayBoundsInRoot,
                                                                repository = repository,
                                                                workSchedule = workSchedule,
                                                                scheduleOverrides = scheduleOverrides,
                                                                activeTasks = activeTasks,
                                                                chores = chores,
                                                                logicalToday = logicalToday,
                                                                extraDeviceEvents = extraMonthEvents,
                                                                dismissTriggerTick = agendaDismissTick,
                                                                onDismiss = {
                                                                    selectedAgendaDateIso = null
                                                                    selectedCellBounds = null
                                                                },
                                                                onJumpToWeek = { targetDate ->
                                                                    weekOffset = computeWeekOffsetForDate(targetDate, logicalToday)
                                                                    selectedAgendaDateIso = null
                                                                    selectedCellBounds = null
                                                                    isMonthExpanded = false
                                                                },
                                                                onTaskDateChange = { task, targetDate ->
                                                                    repository.updateTaskScheduledDate(task, targetDate)
                                                                },
                                                                onEventAdded = { ym ->
                                                                    repository.ensureMonthCalendarLoaded(ym, forceRefresh = true)
                                                                },
                                                                onTaskDelete = { task ->
                                                                    repository.deleteTask(task)
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                        }
                                    }
                                }

                                MarkBottomTab.ASK_MARK -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .statusBarsPadding()
                                            .padding(top = 48.dp)
                                    ) {
                                        AskMarkTabScreen(
                                            repository = repository,
                                            preferences = preferences,
                                            backendStatus = backendStatus,
                                            chatSessions = chatSessions,
                                            activeSessionId = activeSessionId,
                                            recentSession = recentSession,
                                            resolvedProposalStates = resolvedProposalStates,
                                            station = askMarkStation,
                                            initialDraft = askMarkPrefillDraft,
                                            onDraftConsumed = { askMarkPrefillDraft = "" },
                                            initialAttachedFile = askMarkInitialAttachedFile,
                                            onAttachedFileConsumed = { askMarkInitialAttachedFile = null },
                                            initialShowHistory = askMarkOpenHistory,
                                            onHistoryConsumed = { askMarkOpenHistory = false },
                                            initialScopedContext = askMarkScopedContext,
                                            initialScopedContextLabel = askMarkScopedContextLabel,
                                            onScopedContextConsumed = {
                                                askMarkScopedContext = ""
                                                askMarkScopedContextLabel = ""
                                            },
                                            onOpenVaultFile = { relPath ->
                                                openLibrary(
                                                    targetFile = repository.resolveOrCreateLivingDoc(relPath),
                                                    initialTab = "Notes"
                                                )
                                            },
                                            onOpenMarksBrain = { showMarksBrain = true }
                                        )
                                    }
                                }

                                MarkBottomTab.LIBRARY -> {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxSize()
                                            .statusBarsPadding()
                                            .padding(top = 48.dp)
                                    ) {
                                        AnimatedContent(
                                            targetState = activeAddOnPack,
                                            transitionSpec = {
                                                if (reducedMotion) {
                                                    fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                                                } else if (targetState != null) {
                                                    (fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) +
                                                        slideInHorizontally(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) { it / 6 }) togetherWith
                                                        (fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) +
                                                            slideOutHorizontally(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) { -it / 10 })
                                                } else {
                                                    (fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) +
                                                        slideInHorizontally(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) { -it / 10 }) togetherWith
                                                        (fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) +
                                                            slideOutHorizontally(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) { it / 6 })
                                                }
                                            },
                                            label = "library_pack_transition",
                                            modifier = Modifier.fillMaxSize()
                                        ) { openPack ->
                                            if (openPack != null) {
                                                Box(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .hazeSource(
                                                            state = hazeState,
                                                            zIndex = MarkHazeLayers.SCROLL_CONTENT_Z,
                                                            key = "library_pack_scroll"
                                                        )
                                                        .padding(horizontal = 14.dp)
                                                ) {
                                                    when (openPack) {
                                                        LibraryAddOnPack.KITCHEN -> SousChefPane(
                                                            repository = repository,
                                                            selectedTab = selectedSousChefTab,
                                                            onOpenVaultFile = { relPath ->
                                                                openLibrary(
                                                                    targetFile = repository.resolveOrCreateLivingDoc(relPath),
                                                                    initialTab = "Notes"
                                                                )
                                                            },
                                                            onOpenStationChat = { st -> openAskMark(st) }
                                                        )
                                                        LibraryAddOnPack.WELLNESS -> CoachPane(
                                                            repository = repository,
                                                            workSchedule = workSchedule,
                                                            onOpenVaultFile = { relPath ->
                                                                openLibrary(
                                                                    targetFile = repository.resolveOrCreateLivingDoc(relPath),
                                                                    initialTab = "Notes"
                                                                )
                                                            },
                                                            onOpenStationChat = { st -> openAskMark(st) }
                                                        )
                                                        LibraryAddOnPack.RESEARCH -> OdysseusPane(
                                                            repository = repository,
                                                            onOpenVaultFile = { file ->
                                                                openLibrary(
                                                                    targetFile = file,
                                                                    initialTab = "Notes"
                                                                )
                                                            },
                                                            onOpenStationChat = { st -> openAskMark(st) },
                                                            onAskMarkWithContext = { st, ctx, label ->
                                                                openAskMark(
                                                                    station = st,
                                                                    scopedContext = ctx,
                                                                    scopedContextLabel = label
                                                                )
                                                            }
                                                        )
                                                    }
                                                }
                                            } else {
                                                BrainVaultUI(
                                                    context = context,
                                                    repository = repository,
                                                    isActive = (mainHorizontalPagerState.currentPage == MarkBottomTab.LIBRARY.index),
                                                    embeddedInTab = true,
                                                    initialFile = libraryTargetFile,
                                                    initialTab = libraryInitialTab,
                                                    initialExpandedListPath = libraryExpandedListPath,
                                                    onExpandedListConsumed = { libraryExpandedListPath = null },
                                                    enabledAddOnPacks = enabledAddOnPacks,
                                                    onOpenAddOnPack = { pack -> activeAddOnPackKey = pack.page.stateKey },
                                                    onOpenSettings = { showMarkVModal = true },
                                                    onDismiss = { libraryTargetFile = null },
                                                    onOpenStationChat = { st -> openAskMark(st) }
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                    // 2B. FLOATING TOP UTILITY BAR (Settings / Back from Pack + Camera; refracts full-screen content)
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 6.dp)
                            .graphicsLayer {
                                translationY = with(density) { todayParallax.topChromeOffsetDp.dp.toPx() }
                            },
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (selectedBottomTab == MarkBottomTab.LIBRARY && activeAddOnPack != null) {
                            Surface(
                                color = Color.Transparent,
                                shape = RoundedCornerShape(50),
                                modifier = Modifier
                                    .markBlur(blurRadiusDp = 16.dp, cornerRadius = 50.dp, skyOnly = false)
                                    .markMeniscusBorder(shape = RoundedCornerShape(50))
                                    .tactilePressScale()
                                    .clickable { activeAddOnPackKey = null }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                                ) {
                                    Icon(
                                        imageVector = MarkIcons.ArrowBack,
                                        contentDescription = "Back to Library",
                                        tint = colors.inkPrimary,
                                        modifier = Modifier.size(15.dp)
                                    )
                                    Text(
                                        text = activeAddOnPack.title,
                                        color = colors.inkPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        } else {
                            Surface(
                                color = Color.Transparent,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(36.dp)
                                    .tactilePressScale()
                                    .markBlur(blurRadiusDp = 16.dp, cornerRadius = 50.dp, skyOnly = false)
                                    .markMeniscusBorder(shape = CircleShape)
                                    .semantics {
                                        contentDescription = "Settings"
                                        role = Role.Button
                                    }
                                    .clickable { showMarkVModal = true }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = Icons.Rounded.Settings,
                                        contentDescription = null,
                                        tint = colors.inkPrimary,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }

                        TopBarLocationBubble(
                            currentPlace = currentSavedPlace,
                            onClick = { showSavedPlacesPopup = true }
                        )
                    }

                    // 3. ISOLATED QUICK-ADD MENU SCRIM + ANCHORED LIQUID GLASS OVERLAY
                    MorphingGlobalAddMenuOverlay(
                        expanded = showGlobalAddMenu && !imeOpen && activeArtifact == null,
                        onDismiss = { showGlobalAddMenu = false },
                        onSelectAction = { action ->
                            showGlobalAddMenu = false
                            when (action) {
                                GlobalAddAction.TAKE_PHOTO -> launchNativeCameraCapture()
                                GlobalAddAction.CHOOSE_PHOTO -> launchNativePhotoPicker()
                                else -> activeGlobalAddAction = action
                            }
                        }
                    )

                    // 4. FLOATING 3-TAB LIQUID GLASS BOTTOM NAV BAR + MORPHING GLOBAL ADD ORB
                    AnimatedVisibility(
                        visible = !imeOpen && activeArtifact == null,
                        enter = if (reducedMotion) {
                            EnterTransition.None
                        } else {
                            fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing))
                        },
                        exit = if (reducedMotion) {
                            ExitTransition.None
                        } else {
                            fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing))
                        },
                        modifier = Modifier
                            .align(Alignment.BottomCenter)
                            .navigationBarsPadding()
                            .padding(horizontal = 14.dp, vertical = 10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            LiquidGlassBottomNavBar(
                                selectedTab = selectedBottomTab,
                                pagerPosition = continuousPagerPosition,
                                isPagerDragging = isMainPagerDragging,
                                onSelectTab = { tab -> navigateToTab(tab) },
                                onScrubStart = { showGlobalAddMenu = false },
                                onScrubPosition = { pos ->
                                    val (page, frac) = decomposePagerPosition(pos, MarkBottomTab.tabs.size)
                                    navBarScrubJob?.cancel()
                                    navBarScrubJob = scope.launch {
                                        mainHorizontalPagerState.scrollToPage(page, frac)
                                    }
                                },
                                onScrubFinished = { tab -> navigateToTab(tab) },
                                onAskMarkBoundsChanged = { coords ->
                                    val rc = rootCoords
                                    if (rc != null && rc.isAttached && coords.isAttached) {
                                        talkButtonRect = rc.localBoundingBoxOf(coords, clipBounds = false)
                                    }
                                },
                                modifier = Modifier.weight(1f)
                            )
                            MorphingGlobalAddOrbButton(
                                expanded = showGlobalAddMenu,
                                onToggle = { showGlobalAddMenu = !showGlobalAddMenu },
                                modifier = Modifier.onGloballyPositioned { coords ->
                                    val rc = rootCoords
                                    if (rc != null && rc.isAttached && coords.isAttached) {
                                        mediaButtonRect = rc.localBoundingBoxOf(coords, clipBounds = false)
                                    }
                                }
                            )
                        }
                    }

                    activeGlobalAddAction?.let { action ->
                        GlobalQuickCaptureSheet(
                            action = action,
                            repository = repository,
                            onDismiss = { activeGlobalAddAction = null }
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
                            onOpenToolTelemetry = {
                                showMarkVModal = false
                                showToolTelemetryModal = true
                            },
                            onPreviewOnboarding = {
                                showMarkVModal = false
                                showOnboardingPreview = true
                            },
                            onReplayWalkthrough = {
                                VaultStorageManager.resetAllWalkthroughTooltips(context)
                                showMarkVModal = false
                                navigateToTab(MarkBottomTab.TODAY)
                                Toast.makeText(context, "Walkthrough reset — starting on Today", Toast.LENGTH_SHORT).show()
                            },
                            onDismiss = { showMarkVModal = false }
                        )
                    }
                    if (showMarksBrain) {
                        MarksBrainScreen(
                            repository = repository,
                            preferences = preferences,
                            onOpenVoiceStudio = {
                                showMarksBrain = false
                                showVoiceStudio = true
                            },
                            onDismiss = { showMarksBrain = false }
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
                            initialTab = 0,
                            showTelemetryTab = false,
                            onDismiss = { showAutomationsModal = false }
                        )
                    }
                    if (showToolTelemetryModal) {
                        AutomationsAndPlacesModal(
                            repository = repository,
                            initialTab = 4,
                            showTelemetryTab = true,
                            onDismiss = { showToolTelemetryModal = false }
                        )
                    }
                    if (showOnboardingPreview) {
                        OnboardingModal(
                            repository = repository,
                            isPreviewMode = true,
                            onDismiss = { showOnboardingPreview = false }
                        )
                    }

                    if (showMediaIntakeSheet) {
                        MarkGlassDialog(
                            onDismissRequest = { showMediaIntakeSheet = false },
                            title = {
                                Text(
                                    text = "Add Photo, Receipt, or File",
                                    color = colors.inkPrimary,
                                    fontWeight = FontWeight.ExtraBold,
                                    fontSize = 18.sp
                                )
                            },
                            subtitle = "Snap or choose something—Mark will read and file it for you.",
                            actions = {
                                TextButton(onClick = { showMediaIntakeSheet = false }) {
                                    Text("Cancel", color = colors.accentPrimary, fontWeight = FontWeight.Bold)
                                }
                            }
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                listOf(
                                    Triple(MarkIcons.Camera, "Take a Photo" to "Snap a receipt, recipe, or handwritten note") {
                                        showMediaIntakeSheet = false
                                        launchNativeCameraCapture()
                                    },
                                    Triple(MarkIcons.Photo, "Choose Photo or Receipt" to "Pick an image or screenshot from your device") {
                                        showMediaIntakeSheet = false
                                        launchNativePhotoPicker()
                                    },
                                    Triple(MarkIcons.Note, "Choose Recipe or PDF" to "Import a PDF, recipe, or document") {
                                        showMediaIntakeSheet = false
                                        filePickerLauncher.launch(arrayOf("application/pdf", "image/*", "text/*", "*/*"))
                                    }
                                ).forEach { (icon, copy, onClick) ->
                                    val (title, subtitle) = copy
                                    Surface(
                                        color = colors.glassRow,
                                        shape = RoundedCornerShape(14.dp),
                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .tactilePressScale()
                                            .clickable { onClick() }
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                                        ) {
                                            Icon(
                                                imageVector = icon,
                                                contentDescription = null,
                                                tint = MarkBrandPalette.BrandOrange,
                                                modifier = Modifier.size(20.dp)
                                            )
                                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                Text(title, color = colors.inkPrimary, fontSize = 13.5.sp, fontWeight = FontWeight.Bold)
                                                Text(subtitle, color = colors.inkMuted, fontSize = 11.sp)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    SavedPlacesPopupOverlay(
                        visible = showSavedPlacesPopup && activeArtifact == null,
                        places = savedPlaces,
                        currentPlace = currentSavedPlace,
                        repository = repository,
                        onPlacesChanged = { updated ->
                            scope.launch {
                                currentSavedPlace = withContext(Dispatchers.IO) {
                                    SavedPlacesManager.detectCurrentSavedPlace(context, updated)
                                }
                            }
                        },
                        onOpenListPath = { relPath ->
                            val targetFile = File(MarkConfig.VAULT_ROOT, relPath)
                            openLibrary(
                                initialTab = "Lists",
                                expandedListPath = targetFile.absolutePath
                            )
                        },
                        onDismiss = { showSavedPlacesPopup = false }
                    )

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
                                onDismiss = { activeArtifact = null }
                            )
                        }
                    }

                    // First-time plain-English walkthrough / per-page coach marks
                    val activeWalkthroughKey = if (selectedBottomTab == MarkBottomTab.TODAY) {
                        MarkWorkspacePage.TODAY.stateKey
                    } else if (selectedBottomTab == MarkBottomTab.LIBRARY && activeAddOnPack != null) {
                        activeAddOnPack.page.stateKey
                    } else {
                        ""
                    }
                    val canShowWalkthrough = appPrefsLoaded &&
                        onboardingCompleted &&
                        activeArtifact == null &&
                        !showMarkVModal &&
                        !showVoiceStudio &&
                        !showAutomationsModal &&
                        !showToolTelemetryModal &&
                        !showOnboardingPreview &&
                        !showMediaIntakeSheet &&
                        !showSavedPlacesPopup &&
                        !showGlobalAddMenu &&
                        activeGlobalAddAction == null &&
                        activeWalkthroughKey.isNotBlank() &&
                        activeWalkthroughKey !in seenWalkthroughPages &&
                        WalkthroughScripts.stepsForPage(activeWalkthroughKey).isNotEmpty()
                    var walkthroughReady by remember(activeWalkthroughKey) { mutableStateOf(false) }
                    LaunchedEffect(canShowWalkthrough, activeWalkthroughKey) {
                        if (canShowWalkthrough) {
                            delay(350L)
                            walkthroughReady = true
                        } else {
                            walkthroughReady = false
                        }
                    }
                    if (canShowWalkthrough && walkthroughReady) {
                        WalkthroughCoachOverlay(
                            pageKey = activeWalkthroughKey,
                            talkButtonRect = talkButtonRect,
                            mediaButtonRect = mediaButtonRect,
                            onComplete = {
                                VaultStorageManager.markWalkthroughPageSeen(context, activeWalkthroughKey)
                            }
                        )
                    }

                    // Foreground spoken proactive notification caption banner (Liquid Glass, word-highlighted)
                    AnimatedVisibility(
                        visible = activeInAppBanner != null,
                        enter = if (reducedMotion) fadeIn(tween(1)) else fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) + slideInVertically { -it / 2 },
                        exit = if (reducedMotion) fadeOut(tween(1)) else fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) + slideOutVertically { -it / 2 },
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        activeInAppBanner?.let { banner ->
                            ProactiveNotificationCaptionBanner(
                                banner = banner,
                                preferences = preferences,
                                onOpenChat = {
                                    MarkNotificationHelper.dismissInAppBanner(banner.id)
                                    val listPath = banner.openListPath
                                    if (!listPath.isNullOrBlank()) {
                                        openLibrary(initialTab = "Lists", expandedListPath = listPath)
                                    } else {
                                        openAskMark(MarkStation.MAIN)
                                    }
                                },
                                onOpenList = { listPath ->
                                    MarkNotificationHelper.dismissInAppBanner(banner.id)
                                    openLibrary(initialTab = "Lists", expandedListPath = listPath)
                                },
                                onDismiss = {
                                    MarkNotificationHelper.dismissInAppBanner(banner.id)
                                }
                            )
                        }
                    }
                } // Closes root Box
        } // Closes CompositionLocalProvider
        } // Closes onboarding gate else
    } // Closes MarkTheme
} // Closes DashboardScreen

/**
 * Floating 3-Tab Liquid Glass Bottom Navigation Bar (`Today` · `Ask Mark` · `Library`).
 *
 * Motion spec:
 * - Single translucent water-droplet pill slides smoothly over 520ms (viscous ease-out curve).
 * - Droplet fill, top meniscus highlight, and meniscus outline are drawn inside ONE graphicsLayer
 *   so they move as one indivisible shape (never detaching an outline onto the target tab early).
 * - Mid-flight stretch peaks at scaleX = 1.12f, scaleY = 0.88f before settling cleanly back to 1f.
 * - Pressing a tab gently indents only that tab's vertical scale (scaleY = 0.91f) with zero
 *   independent border/outline on the button itself.
 * - Respects system reducedMotion (instant snap, zero stretch).
 */
@Composable
fun LiquidGlassBottomNavBar(
    selectedTab: MarkBottomTab,
    onSelectTab: (MarkBottomTab) -> Unit,
    onAskMarkBoundsChanged: (LayoutCoordinates) -> Unit = {},
    pagerPosition: Float? = null,
    isPagerDragging: Boolean = false,
    onScrubStart: (() -> Unit)? = null,
    onScrubPosition: ((Float) -> Unit)? = null,
    onScrubFinished: ((MarkBottomTab) -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val density = LocalDensity.current
    val reducedMotion = rememberReducedMotionEnabled()

    val dropletPos = remember { Animatable(selectedTab.index.toFloat()) }
    var flightStart by remember { mutableFloatStateOf(selectedTab.index.toFloat()) }
    var flightEnd by remember { mutableFloatStateOf(selectedTab.index.toFloat()) }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubPos by remember { mutableFloatStateOf(selectedTab.index.toFloat()) }
    var prevSelectedTabIndex by remember { mutableIntStateOf(selectedTab.index) }

    LaunchedEffect(selectedTab, reducedMotion, pagerPosition != null) {
        val target = selectedTab.index.toFloat()
        if (pagerPosition != null) {
            if (!isScrubbing && !isPagerDragging && selectedTab.index != prevSelectedTabIndex) {
                flightStart = pagerPosition
                flightEnd = target
                prevSelectedTabIndex = selectedTab.index
            } else if (selectedTab.index != prevSelectedTabIndex) {
                flightStart = target
                flightEnd = target
                prevSelectedTabIndex = selectedTab.index
            }
            dropletPos.snapTo(target)
        } else if (reducedMotion) {
            flightStart = target
            flightEnd = target
            prevSelectedTabIndex = selectedTab.index
            dropletPos.snapTo(target)
        } else {
            flightStart = dropletPos.value
            flightEnd = target
            prevSelectedTabIndex = selectedTab.index
            dropletPos.animateTo(
                targetValue = target,
                animationSpec = tween(
                    durationMillis = MarkMotionTokens.LIQUID_DROPLET_SLIDE_MS,
                    easing = MarkMotionTokens.LiquidDropletSlideEasing
                )
            )
            flightStart = target
            flightEnd = target
        }
    }

    val effectivePos = when {
        isScrubbing -> scrubPos
        pagerPosition != null -> pagerPosition
        else -> dropletPos.value
    }.coerceIn(0f, (MarkBottomTab.tabs.size - 1).toFloat())

    val (dropletScaleX, dropletScaleY) = when {
        reducedMotion -> 1f to 1f
        isScrubbing || isPagerDragging -> {
            val boundaryFrac = (abs(effectivePos - effectivePos.roundToInt()) * 2f).coerceIn(0f, 1f)
            MarkMotionTokens.computeLiquidDropletStretch(boundaryFrac * 0.5f)
        }
        else -> {
            val span = abs(flightEnd - flightStart)
            if (span < 0.001f) {
                1f to 1f
            } else {
                val progress = ((effectivePos - flightStart) / (flightEnd - flightStart)).coerceIn(0f, 1f)
                MarkMotionTokens.computeLiquidDropletStretch(progress)
            }
        }
    }

    val activeTint = if (colors.isDark) MarkBrandPalette.BrandOrangeBright else MarkBrandPalette.BrandOrange
    val pillShape = RoundedCornerShape(50)

    val latestOnSelectTab by rememberUpdatedState(onSelectTab)
    val latestOnScrubStart by rememberUpdatedState(onScrubStart)
    val latestOnScrubPosition by rememberUpdatedState(onScrubPosition)
    val latestOnScrubFinished by rememberUpdatedState(onScrubFinished)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(64.dp)
            .clip(pillShape)
            .markGlass(
                tintColor = if (colors.isDark) colors.drawerSurface else colors.glassBase,
                cornerRadius = 32.dp,
                glassAlpha = if (colors.isDark) 0.36f else 0.46f
            )
            .markMeniscusBorder(shape = pillShape, borderWidth = 1.dp)
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(5.dp)
        ) {
            val tabCount = MarkBottomTab.tabs.size
            val slotWidthPx = constraints.maxWidth.toFloat() / tabCount
            val slotHeightPx = constraints.maxHeight.toFloat()
            val slotWidthDp = with(density) { slotWidthPx.toDp() }
            val slotHeightDp = with(density) { slotHeightPx.toDp() }
            val latestSlotWidthPx by rememberUpdatedState(slotWidthPx)

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(tabCount) {
                        var lastDelta = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { downOffset ->
                                isScrubbing = true
                                lastDelta = 0f
                                val next = computeBottomNavScrubPosition(downOffset.x, latestSlotWidthPx, tabCount)
                                scrubPos = next
                                latestOnScrubStart?.invoke()
                                latestOnScrubPosition?.invoke(next)
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                change.consume()
                                lastDelta = dragAmount
                                val next = computeBottomNavScrubPosition(change.position.x, latestSlotWidthPx, tabCount)
                                scrubPos = next
                                latestOnScrubPosition?.invoke(next)
                            },
                            onDragEnd = {
                                val targetTab = MarkBottomTab.fromIndex(
                                    computeBottomNavSnapIndex(scrubPos, lastDelta, tabCount)
                                )
                                isScrubbing = false
                                flightStart = scrubPos
                                flightEnd = targetTab.index.toFloat()
                                latestOnScrubFinished?.invoke(targetTab) ?: latestOnSelectTab(targetTab)
                            },
                            onDragCancel = {
                                val targetTab = MarkBottomTab.fromIndex(
                                    computeBottomNavSnapIndex(scrubPos, lastDelta, tabCount)
                                )
                                isScrubbing = false
                                flightStart = scrubPos
                                flightEnd = targetTab.index.toFloat()
                                latestOnScrubFinished?.invoke(targetTab) ?: latestOnSelectTab(targetTab)
                            }
                        )
                    }
            ) {
                // Indivisible Liquid Glass water-droplet pill (fill + specular highlight + meniscus outline together)
                Canvas(
                    modifier = Modifier
                        .size(width = slotWidthDp, height = slotHeightDp)
                        .graphicsLayer {
                            translationX = effectivePos * slotWidthPx
                            scaleX = dropletScaleX
                            scaleY = dropletScaleY
                            transformOrigin = TransformOrigin.Center
                        }
                ) {
                    val corner = size.height / 2f
                    val cornerRadius = CornerRadius(corner, corner)
                    val inset = 0.8.dp.toPx()
                    val rectSize = Size(
                        width = (size.width - inset * 2f).coerceAtLeast(1f),
                        height = (size.height - inset * 2f).coerceAtLeast(1f)
                    )

                    // 1. Translucent liquid droplet body
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                activeTint.copy(alpha = if (colors.isDark) 0.30f else 0.16f),
                                if (colors.isDark) Color.White.copy(alpha = 0.14f) else Color.White.copy(alpha = 0.62f),
                                activeTint.copy(alpha = if (colors.isDark) 0.20f else 0.12f)
                            )
                        ),
                        topLeft = Offset(inset, inset),
                        size = rectSize,
                        cornerRadius = cornerRadius
                    )

                    // 2. Curved inner meniscus specular highlight along upper edge
                    val highlightInsetX = size.width * 0.16f
                    val highlightHeight = (size.height * 0.28f).coerceAtLeast(6f)
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (colors.isDark) 0.32f else 0.68f),
                                Color.Transparent
                            )
                        ),
                        topLeft = Offset(highlightInsetX, inset + 2.dp.toPx()),
                        size = Size(
                            width = (size.width - highlightInsetX * 2f).coerceAtLeast(1f),
                            height = highlightHeight
                        ),
                        cornerRadius = CornerRadius(highlightHeight / 2f, highlightHeight / 2f)
                    )

                    // 3. Continuous meniscus border/outline moving as part of the exact same shape
                    drawRoundRect(
                        brush = Brush.verticalGradient(
                            colors = listOf(
                                Color.White.copy(alpha = if (colors.isDark) 0.56f else 0.86f),
                                activeTint.copy(alpha = if (colors.isDark) 0.62f else 0.48f)
                            )
                        ),
                        topLeft = Offset(inset, inset),
                        size = rectSize,
                        cornerRadius = cornerRadius,
                        style = Stroke(width = 1.25.dp.toPx())
                    )
                }

                // 3 equal tab targets (isolated vertical press indent, zero individual borders/outlines)
                Row(modifier = Modifier.fillMaxSize()) {
                    MarkBottomTab.tabs.forEach { tab ->
                        val isSelected = selectedTab == tab
                        val arrivalWeight = (1f - abs(effectivePos - tab.index.toFloat())).coerceIn(0f, 1f)
                        val contentTint = lerp(colors.inkSecondary, activeTint, arrivalWeight)
                        val interactionSource = remember(tab) { MutableInteractionSource() }
                        val pressScaleY = remember(tab) { Animatable(1f) }
                        var pressDownAtMs by remember(tab) { mutableLongStateOf(0L) }
                        val isPressed by interactionSource.collectIsPressedAsState()

                        LaunchedEffect(isPressed, reducedMotion) {
                            if (reducedMotion) {
                                pressDownAtMs = 0L
                                pressScaleY.snapTo(1f)
                                return@LaunchedEffect
                            }
                            if (isPressed) {
                                pressDownAtMs = android.os.SystemClock.uptimeMillis()
                                pressScaleY.animateTo(
                                    targetValue = MarkMotionTokens.LIQUID_TAB_PRESS_SCALE_Y,
                                    animationSpec = tween(
                                        durationMillis = MarkMotionTokens.TACTILE_PRESS_IN_MS,
                                        easing = FastOutSlowInEasing
                                    )
                                )
                            } else {
                                val downAt = pressDownAtMs
                                if (downAt > 0L) {
                                    val elapsed = android.os.SystemClock.uptimeMillis() - downAt
                                    if (elapsed < MarkMotionTokens.TACTILE_PRESS_FLOOR_MS) {
                                        delay(MarkMotionTokens.TACTILE_PRESS_FLOOR_MS - elapsed)
                                    }
                                    pressDownAtMs = 0L
                                }
                                pressScaleY.animateTo(
                                    targetValue = 1f,
                                    animationSpec = tween(
                                        durationMillis = MarkMotionTokens.TACTILE_RELEASE_MS,
                                        easing = FastOutSlowInEasing
                                    )
                                )
                            }
                        }

                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .then(
                                    if (tab == MarkBottomTab.ASK_MARK) {
                                        Modifier.onGloballyPositioned { coords -> onAskMarkBoundsChanged(coords) }
                                    } else {
                                        Modifier
                                    }
                                )
                                .graphicsLayer {
                                    scaleY = pressScaleY.value
                                    transformOrigin = TransformOrigin.Center
                                }
                                .semantics {
                                    role = Role.Tab
                                    selected = isSelected
                                    contentDescription = tab.label
                                }
                                .clickable(
                                    interactionSource = interactionSource,
                                    indication = null,
                                    onClick = { onSelectTab(tab) }
                                )
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                when (tab) {
                                    MarkBottomTab.TODAY -> Icon(
                                        imageVector = MarkIcons.Sun,
                                        contentDescription = null,
                                        tint = contentTint,
                                        modifier = Modifier.size(20.dp)
                                    )
                                    MarkBottomTab.ASK_MARK -> MarkGlyphIcon(
                                        tint = contentTint,
                                        style = if (arrivalWeight > 0.5f) MarkGlyphStyle.SILHOUETTE else MarkGlyphStyle.OUTLINE,
                                        modifier = Modifier.size(22.dp)
                                    )
                                    MarkBottomTab.LIBRARY -> Icon(
                                        imageVector = MarkIcons.Library,
                                        contentDescription = null,
                                        tint = contentTint,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                                Text(
                                    text = tab.label,
                                    color = contentTint,
                                    fontSize = 10.5.sp,
                                    fontWeight = if (arrivalWeight > 0.5f) FontWeight.ExtraBold else FontWeight.SemiBold,
                                    maxLines = 1,
                                    softWrap = false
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
                                text = "SAVED GUIDE",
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
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Icon(
                            imageVector = MarkIcons.Spark,
                            contentDescription = null,
                            tint = colors.accentAmber,
                            modifier = Modifier.size(11.dp)
                        )
                        Text(
                            text = if (isPrepping) "Prepping…" else "Prep",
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
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(3.dp),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Check,
                                contentDescription = null,
                                tint = colors.accentEmerald,
                                modifier = Modifier.size(11.dp)
                            )
                            Text(
                                text = "Approve",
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
    onTaskDayChange: (TaskItem, String) -> Unit,
    chores: List<ChoreItem> = emptyList(),
    logicalToday: LocalDate? = null,
    weekOffset: Int? = null,
    onWeekOffsetChange: ((Int) -> Unit)? = null,
    isMonthExpanded: Boolean = false,
    onToggleMonthExpanded: (() -> Unit)? = null,
    displayedMonth: YearMonth? = null,
    onDisplayedMonthChange: ((YearMonth) -> Unit)? = null,
    selectedDate: LocalDate? = null,
    extraDeviceEvents: List<DeviceCalendarEvent> = emptyList(),
    onCellBoundsCaptured: ((LocalDate, Rect) -> Unit)? = null,
    onMonthDayTapped: ((LocalDate, Rect?) -> Unit)? = null,
    onTaskDateChange: ((TaskItem, LocalDate) -> Unit)? = null
) {
    val colors = LocalMarkColors.current
    val resolvedLogicalToday = remember(logicalToday, workSchedule, scheduleOverrides) {
        logicalToday ?: SchedulePhaseResolver.resolveCurrentPhase(
            workSchedule = workSchedule,
            now = Calendar.getInstance(),
            scheduleOverrides = scheduleOverrides
        ).logicalDate
    }
    var internalWeekOffset by remember { mutableIntStateOf(0) }
    val activeWeekOffset = weekOffset ?: internalWeekOffset
    val updateWeekOffset: (Int) -> Unit = { next ->
        if (onWeekOffsetChange != null) onWeekOffsetChange(next) else internalWeekOffset = next
    }

    var internalMonthExpanded by remember { mutableStateOf(false) }
    val expanded = if (onToggleMonthExpanded != null) isMonthExpanded else internalMonthExpanded

    var internalDisplayedMonth by remember(resolvedLogicalToday) {
        mutableStateOf(YearMonth.from(resolvedLogicalToday))
    }
    val activeMonth = displayedMonth ?: internalDisplayedMonth
    val updateDisplayedMonth: (YearMonth) -> Unit = { next ->
        if (onDisplayedMonthChange != null) onDisplayedMonthChange(next) else internalDisplayedMonth = next
    }

    val days = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")
    val localCalendarEvents by repository.calendarEvents.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val workCalId = preferences.calendarWorkShiftId
    val offDays = remember(workSchedule) {
        workSchedule.filterValues { it.equals("Off", ignoreCase = true) }.keys.toList()
    }
    val reducedMotion = com.example.mark2.ui.theme.rememberReducedMotionEnabled()

    val weekMonday = remember(resolvedLogicalToday, activeWeekOffset) {
        resolvedLogicalToday
            .with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
            .plusWeeks(activeWeekOffset.toLong())
    }
    val weekDates = remember(weekMonday) { (0L..6L).map { weekMonday.plusDays(it) } }
    val shortDateFmt = remember { DateTimeFormatter.ofPattern("MM/dd", Locale.US) }
    val headerDateFmt = remember { DateTimeFormatter.ofPattern("MMM dd", Locale.US) }
    val monthHeaderFmt = remember { DateTimeFormatter.ofPattern("MMMM yyyy", Locale.US) }

    val weekHeaderText = "${weekDates.first().format(headerDateFmt)} – ${weekDates.last().format(headerDateFmt)}"
    val monthHeaderText = activeMonth.format(monthHeaderFmt)

    Surface(
        color = colors.glassCard,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (reducedMotion) {
                    Modifier
                } else {
                    Modifier.animateContentSize(
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow
                        )
                    )
                }
            )
    ) {
        Column(
            modifier = Modifier.padding(if (expanded) 12.dp else 16.dp),
            verticalArrangement = Arrangement.spacedBy(if (expanded) 8.dp else 12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = if (expanded) {
                        colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.12f)
                    } else {
                        colors.glassRow
                    },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        1.dp,
                        if (expanded) colors.accentCyan.copy(alpha = 0.55f) else colors.borderSubtle
                    ),
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .padding(end = 8.dp)
                        .tactilePressScale()
                        .clickable {
                            if (onToggleMonthExpanded != null) {
                                onToggleMonthExpanded()
                            } else {
                                if (!internalMonthExpanded) {
                                    internalDisplayedMonth = YearMonth.from(weekMonday)
                                }
                                internalMonthExpanded = !internalMonthExpanded
                            }
                        }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = if (expanded) monthHeaderText else weekHeaderText,
                            color = colors.inkPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = if (expanded) "▴" else "▾",
                            color = colors.accentCyan,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("◀", "Today", "▶").forEach { btn ->
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(6.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable {
                                    if (expanded) {
                                        when (btn) {
                                            "◀" -> updateDisplayedMonth(activeMonth.minusMonths(1))
                                            "Today" -> updateDisplayedMonth(YearMonth.from(resolvedLogicalToday))
                                            "▶" -> updateDisplayedMonth(activeMonth.plusMonths(1))
                                        }
                                    } else {
                                        when (btn) {
                                            "◀" -> updateWeekOffset(activeWeekOffset - 1)
                                            "Today" -> updateWeekOffset(0)
                                            "▶" -> updateWeekOffset(activeWeekOffset + 1)
                                        }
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

            AnimatedContent(
                targetState = expanded,
                transitionSpec = {
                    if (reducedMotion) {
                        EnterTransition.None togetherWith ExitTransition.None
                    } else {
                        fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) togetherWith
                            fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing))
                    }
                },
                label = "calendar_week_month_switch"
            ) { showMonth ->
                if (showMonth) {
                    val localBounds = remember { mutableStateMapOf<LocalDate, Rect>() }
                    ExpandableMonthGridBody(
                        repository = repository,
                        displayedMonth = activeMonth,
                        logicalToday = resolvedLogicalToday,
                        selectedDate = selectedDate,
                        workSchedule = workSchedule,
                        scheduleOverrides = scheduleOverrides,
                        activeTasks = activeTasks,
                        chores = chores,
                        extraDeviceEvents = extraDeviceEvents,
                        onDayTapped = { tappedDate ->
                            onMonthDayTapped?.invoke(tappedDate, localBounds[tappedDate])
                        },
                        onAdjacentMonthDayTapped = { adjDate ->
                            updateDisplayedMonth(YearMonth.from(adjDate))
                        },
                        onCellBoundsCaptured = { date, bounds ->
                            localBounds[date] = bounds
                            onCellBoundsCaptured?.invoke(date, bounds)
                        }
                    )
                } else {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        days.forEachIndexed { idx, day ->
                            val colLocalDate = weekDates[idx]
                            val colIsoDate = colLocalDate.toString()
                            val (shift, isOverride) = remember(
                                colLocalDate, workSchedule, scheduleOverrides, deviceCalendarEvents, extraDeviceEvents, workCalId, preferences.calendarWorkShiftKeyword
                            ) {
                                com.example.mark2.domain.SituationCompiler.resolveShiftForDate(repository, colLocalDate, extraDeviceEvents)
                            }
                            val isOff = shift.equals("Off", ignoreCase = true)
                            val isToday = colLocalDate == resolvedLogicalToday
                            val dayEvents = remember(colIsoDate, localCalendarEvents, deviceCalendarEvents, extraDeviceEvents, workCalId, preferences.calendarWorkShiftKeyword) {
                                repository.getMergedEventsForDate(colIsoDate, extraDeviceEvents)
                                    .filterNot {
                                        com.example.mark2.domain.SituationCompiler.isWorkShiftEvent(
                                            calendarId = it.calendarId,
                                            title = it.title,
                                            preferences = preferences
                                        )
                                    }
                            }
                            val dayTasks = remember(activeTasks, colLocalDate, resolvedLogicalToday) {
                                filterTasksForCalendarDate(activeTasks, colLocalDate, resolvedLogicalToday)
                            }
                            val dayChores = remember(chores, colLocalDate, resolvedLogicalToday, isOff, offDays) {
                                filterChoresForCalendarDate(chores, colLocalDate, resolvedLogicalToday, isOff, offDays)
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
                                        text = "$day ${colLocalDate.format(shortDateFmt)}",
                                        color = colors.inkPrimary,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )

                                    Surface(
                                        color = colors.glassInput,
                                        shape = RoundedCornerShape(4.dp)
                                    ) {
                                        val displayText = when {
                                            isOverride -> "$shift (Updated)"
                                            isOff -> "Open Day"
                                            else -> shift
                                        }
                                        Text(
                                            text = displayText,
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
                                                text = "$timePrefix${ev.title}",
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
                                                days.forEachIndexed { targetIdx, d ->
                                                    val targetDate = weekDates[targetIdx]
                                                    DropdownMenuItem(
                                                        text = { Text("$d ${targetDate.format(shortDateFmt)}") },
                                                        onClick = {
                                                            if (onTaskDateChange != null) {
                                                                onTaskDateChange(t, targetDate)
                                                            } else {
                                                                onTaskDayChange(t, d)
                                                            }
                                                            showMenu = false
                                                        }
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    dayChores.forEach { c ->
                                        Surface(
                                            color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                                            shape = RoundedCornerShape(6.dp),
                                            border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.4f)),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = c.title,
                                                color = colors.inkPrimary,
                                                fontSize = 10.sp,
                                                lineHeight = 13.sp,
                                                maxLines = 2,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(6.dp)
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
private fun HorizonRadarWeekCard(
    items: List<HorizonRadarItem>,
    onTierChange: (HorizonRadarItem, String) -> Unit = { _, _ -> }
) {
    val colors = LocalMarkColors.current
    var expanded by remember { mutableStateOf(false) }
    val collapsedLimit = 5
    val visibleItems = remember(items, expanded) {
        if (expanded || items.size <= collapsedLimit) items else items.take(collapsedLimit)
    }

    MarkGlassCard(
        cornerRadius = 16.dp,
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "HORIZON RADAR • 30D",
                    color = colors.accentViolet,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
                Surface(
                    color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.42f))
                ) {
                    Text(
                        text = "${items.size} upcoming",
                        color = colors.accentViolet,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            if (items.isEmpty()) {
                Text(
                    text = "Clear horizon — no milestones in the next 30 days.",
                    color = colors.inkMuted,
                    fontSize = 12.sp
                )
            } else {
                visibleItems.forEach { item ->
                    HorizonRadarPopupRow(
                        item = item,
                        onTierChange = { newTier -> onTierChange(item, newTier) }
                    )
                }
                if (items.size > collapsedLimit) {
                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.40f)),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { expanded = !expanded }
                    ) {
                        Text(
                            text = if (expanded) "Show top $collapsedLimit ⌃" else "Show all ${items.size} ⌄",
                            color = colors.accentViolet,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 5.dp)
                        )
                    }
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
    activeSessionId: String? = null,
    onStepBack: () -> Unit,
    onSelect: (String) -> Unit,
    onTogglePin: (String) -> Unit,
    onDelete: (String) -> Unit
) {
    val colors = LocalMarkColors.current
    val legacyStationIds = remember {
        setOf(
            MarkStation.OPS.sessionFileName,
            MarkStation.SOUS_CHEF.sessionFileName,
            MarkStation.COACH.sessionFileName,
            MarkStation.ODYSSEUS.sessionFileName,
            "station_tasker.json"
        )
    }
    val markHistoryThreads = remember(sessions, activeSessionId) {
        sessions.filter { s ->
            s.id !in legacyStationIds &&
                s.kind != "odysseus" &&
                !s.id.startsWith("odysseus_") &&
                (s.turns.isNotEmpty() || s.lastMessagePreview.isNotBlank() || s.id == activeSessionId)
        }
    }
    val researchAndFollowupThreads = remember(sessions) {
        sessions.filter { s ->
            s.id !in legacyStationIds &&
                (s.kind == "odysseus" || s.id.startsWith("odysseus_")) &&
                (s.turns.isNotEmpty() || s.lastMessagePreview.isNotBlank() || s.isPinned)
        }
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
                    text = "Your conversations with Mark",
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
                                repository.startFreshMarkChat()
                                onStepBack()
                            }
                    ) {
                        Text(
                            text = "New Chat",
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
                        color = colors.accentPrimary,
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
                    text = "MARK CONVERSATIONS (${markHistoryThreads.size})",
                    color = colors.accentPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 2.dp)
                )
            }

            if (markHistoryThreads.isEmpty()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "Your conversations with Mark will appear here.",
                            color = colors.inkMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            } else {
                items(markHistoryThreads, key = { it.id }) { session ->
                    val isCurrent = session.id == activeSessionId
                    val isUnread = session.unreadCount > 0
                    val displayTitle = if (session.id == MarkStation.MAIN.sessionFileName) {
                        "Current Chat"
                    } else {
                        session.title.ifBlank { "Mark Conversation" }
                    }
                    MarkGlassCard(
                        cornerRadius = 14.dp,
                        accentBorderColor = when {
                            isCurrent -> colors.accentPrimary
                            isUnread -> colors.accentCyan
                            else -> null
                        },
                        borderWidth = if (isCurrent || isUnread) 1.4.dp else 1.dp,
                        contentPadding = PaddingValues(12.dp),
                        onClick = { onSelect(session.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = displayTitle,
                                        color = colors.inkPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = if (isCurrent || isUnread) FontWeight.ExtraBold else FontWeight.SemiBold,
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
                                    text = session.lastMessagePreview.ifBlank { "Ready for your message." },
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

            if (researchAndFollowupThreads.isNotEmpty()) {
                item {
                    Text(
                        text = "RESEARCH & FOLLOW-UP THREADS (${researchAndFollowupThreads.size})",
                        color = colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp,
                        modifier = Modifier.padding(top = 6.dp, bottom = 2.dp)
                    )
                }

                items(researchAndFollowupThreads, key = { it.id }) { session ->
                    val isUnread = session.unreadCount > 0
                    MarkGlassCard(
                        cornerRadius = 14.dp,
                        accentBorderColor = if (isUnread) colors.accentCyan else null,
                        borderWidth = if (isUnread) 1.4.dp else 1.dp,
                        contentPadding = PaddingValues(12.dp),
                        onClick = { onSelect(session.id) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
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
    val context = LocalContext.current
    val is24Hour = remember(context) { ScheduleTimeFormatter.isDevice24Hour(context) }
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
        horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top
    ) {
        if (!isUser) {
            MarkCompactAvatar(
                sizeDp = 28.dp,
                isIlluminated = msg.isStreaming,
                isThinking = msg.isStreaming,
                modifier = Modifier.padding(top = 4.dp, end = 8.dp)
            )
        }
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
                                text = if (showThought) "Hide Reasoning" else "Show Reasoning",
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
                            text = msg.toolTraceSummary,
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
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = MarkIcons.Note,
                                        contentDescription = null,
                                        tint = colors.accentEmerald,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = "$shortName ↗",
                                        color = colors.accentEmerald,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false
                                    )
                                }
                            }
                        }
                    }
                }

                if (msg.timestamp > 1000L && !msg.isStreaming) {
                    val timeLabel = remember(msg.timestamp, is24Hour) {
                        formatChatMessageTime(msg.timestamp, is24Hour)
                    }
                    if (timeLabel.isNotBlank()) {
                        Text(
                            text = timeLabel,
                            color = bubbleTextSecondary.copy(alpha = 0.72f),
                            fontSize = 10.sp,
                            modifier = Modifier.align(Alignment.End)
                        )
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
fun TypingIndicatorRow(statusText: String) {
    val colors = LocalMarkColors.current
    val reducedMotion = rememberReducedMotionEnabled()
    val dot1Alpha: Float
    val dot2Alpha: Float
    val dot3Alpha: Float
    if (reducedMotion) {
        dot1Alpha = 0.75f
        dot2Alpha = 0.75f
        dot3Alpha = 0.75f
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "typing")
        dot1Alpha = infiniteTransition.animateFloat(
            initialValue = 0.25f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
            label = "d1"
        ).value
        dot2Alpha = infiniteTransition.animateFloat(
            initialValue = 0.25f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(550, delayMillis = 180), RepeatMode.Reverse),
            label = "d2"
        ).value
        dot3Alpha = infiniteTransition.animateFloat(
            initialValue = 0.25f, targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(550, delayMillis = 360), RepeatMode.Reverse),
            label = "d3"
        ).value
    }

    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.padding(vertical = 4.dp)
    ) {
        MarkCompactAvatar(
            sizeDp = 28.dp,
            isIlluminated = true,
            isThinking = true
        )
        Surface(
            color = colors.opticalNavy.copy(alpha = if (colors.isDark) 0.72f else 0.14f),
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(1.dp, colors.opticalCyan.copy(alpha = if (colors.isDark) 0.45f else 0.32f))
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
                        .background(colors.opticalCyan)
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .alpha(dot2Alpha)
                        .clip(CircleShape)
                        .background(colors.opticalCyan)
                )
                Box(
                    modifier = Modifier
                        .size(7.dp)
                        .alpha(dot3Alpha)
                        .clip(CircleShape)
                        .background(colors.opticalCyan)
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


