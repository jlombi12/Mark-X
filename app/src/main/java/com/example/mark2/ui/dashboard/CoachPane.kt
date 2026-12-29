package com.example.mark2.ui.dashboard

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.core.ScheduleTimeFormatter
import com.example.mark2.data.ActiveMemoryItem
import com.example.mark2.data.CoachResearchSuggestion
import com.example.mark2.data.CoachTelemetrySnapshot
import com.example.mark2.data.DailyWellnessCheckIn
import com.example.mark2.data.HabitItem
import com.example.mark2.data.HealthConnectBridge
import com.example.mark2.data.HealthSnapshot
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.normalizeHabitName
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.OdysseusEngine
import com.example.mark2.domain.SchedulePhaseResolver
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.TemporalCompass
import com.example.mark2.domain.agent.skills.CoachResearchLauncher
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkGlyphIcon
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class HealthDetailOverlay {
    ACTIVITY,
    SLEEP,
    BODY,
    FUELING,
    INSIGHTS,
    ENERGY_NOTE
}

private enum class DailySignalTone {
    EMERALD,
    TERRACOTTA,
    AMBER
}

private data class DailySignalSynthesis(
    val badge: String,
    val headline: String,
    val guidance: String,
    val tone: DailySignalTone
)

@Composable
fun CoachPane(
    repository: VaultRepository,
    workSchedule: Map<String, String>,
    onOpenVaultFile: (String) -> Unit,
    onOpenStationChat: (MarkStation) -> Unit = {}
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val haptic = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotionEnabled()

    val habits by repository.habits.collectAsState()
    val athleticsEntries by repository.athleticsLogEntries.collectAsState()
    val activeMemories by repository.activeMemories.collectAsState()
    val scheduleOverrides by repository.scheduleOverrides.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val healthSnapshot by repository.healthSnapshot.collectAsState()
    val coachTelemetry by repository.coachTelemetry.collectAsState()
    val coachSuggestions by repository.coachSuggestions.collectAsState()
    val wellnessCheckIns by repository.wellnessCheckIns.collectAsState()
    val workspaceListModes by repository.workspaceListViewModes.collectAsState()
    val researchStatus by OdysseusEngine.activeResearchStatus.collectAsState()

    val isListView = workspaceListModes[MarkWorkspacePage.HEALTH.stateKey] == true

    var healthAvailable by remember { mutableStateOf(false) }
    var healthGranted by remember { mutableStateOf(healthSnapshot.permissionsGranted) }
    var isSyncingHealth by remember { mutableStateOf(false) }
    var activeOverlay by remember { mutableStateOf<HealthDetailOverlay?>(null) }
    var showBreathingOverlay by remember { mutableStateOf(false) }

    BackHandler(enabled = activeOverlay != null && !showBreathingOverlay) {
        activeOverlay = null
    }

    val healthPermissionLauncher = rememberLauncherForActivityResult(
        contract = HealthConnectBridge.createPermissionRequestContract()
    ) { grantedSet ->
        scope.launch {
            val anyGranted = HealthConnectBridge.REQUIRED_PERMISSIONS.any { it in grantedSet }
            healthGranted = grantedSet.containsAll(HealthConnectBridge.REQUIRED_PERMISSIONS)
            if (anyGranted) {
                isSyncingHealth = true
                val snap = repository.syncHealthConnect()
                healthGranted = snap.permissionsGranted
                isSyncingHealth = false
                Toast.makeText(context, "Health synced (past 7 days)", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(context, "Health Connect stays optional — you can still log manually", Toast.LENGTH_SHORT).show()
            }
        }
    }

    fun triggerHealthConnectOrSync() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        if (!healthAvailable) {
            Toast.makeText(context, "Health Connect isn't available on this device", Toast.LENGTH_SHORT).show()
        } else if (!healthGranted) {
            runCatching {
                healthPermissionLauncher.launch(HealthConnectBridge.REQUIRED_PERMISSIONS)
            }.onFailure {
                Toast.makeText(context, "Couldn't open Health Connect permissions right now", Toast.LENGTH_SHORT).show()
            }
        } else {
            scope.launch {
                isSyncingHealth = true
                val snap = repository.syncHealthConnect()
                healthGranted = snap.permissionsGranted
                isSyncingHealth = false
                Toast.makeText(context, "Health data updated", Toast.LENGTH_SHORT).show()
            }
        }
    }

    LaunchedEffect(Unit) {
        repository.refreshWorkspaceFiles()
        val avail = withContext(Dispatchers.IO) { HealthConnectBridge.isAvailable(context) }
        healthAvailable = avail
        if (avail) {
            val hasPerms = withContext(Dispatchers.IO) { HealthConnectBridge.hasAnyPermission(context) }
            healthGranted = hasPerms
            if (hasPerms) {
                isSyncingHealth = true
                val snap = repository.syncHealthConnect()
                healthGranted = snap.permissionsGranted
                isSyncingHealth = false
            }
        }
    }

    val phaseState = remember(workSchedule, scheduleOverrides) {
        SchedulePhaseResolver.resolveCurrentPhase(
            workSchedule = workSchedule,
            now = Calendar.getInstance(),
            scheduleOverrides = scheduleOverrides
        )
    }
    val logicalDate = phaseState.logicalDate
    val logicalDateIso = remember(logicalDate) { logicalDate.toString() }
    val todayCheckIn = wellnessCheckIns[logicalDateIso] ?: DailyWellnessCheckIn()

    val (todayShift, isOverride) = remember(
        workSchedule,
        scheduleOverrides,
        deviceCalendarEvents,
        preferences.calendarWorkShiftId,
        preferences.calendarWorkShiftKeyword,
        logicalDate
    ) {
        SituationCompiler.resolveShiftForDate(repository, logicalDate)
    }
    val isOffDay = TemporalCompass.parseShiftMinutes(todayShift) == null

    val dailySignal = remember(
        isOffDay,
        isOverride,
        todayShift,
        phaseState.logicalDayShort,
        healthSnapshot,
        coachTelemetry,
        todayCheckIn
    ) {
        synthesizeDailySignal(
            isOffDay = isOffDay,
            isOverride = isOverride,
            todayShift = todayShift,
            dayShort = phaseState.logicalDayShort,
            health = healthSnapshot,
            telemetry = coachTelemetry,
            checkIn = todayCheckIn
        )
    }

    val coachMemories = remember(activeMemories) {
        VaultRepository.filterActiveMemoriesForStation(activeMemories, "COACH")
    }
    val visibleSuggestions = remember(coachSuggestions) {
        coachSuggestions.filter { !it.status.equals("DISMISSED", ignoreCase = true) }
    }

    val (handoffTopic, handoffReason) = remember(healthSnapshot, coachTelemetry, athleticsEntries) {
        inferRoutineInsightTopic(healthSnapshot, coachTelemetry, athleticsEntries)
    }

    var logInput by remember { mutableStateOf("") }

    val submitWorkoutLog = {
        val trimmed = logInput.trim()
        if (trimmed.isNotBlank()) {
            repository.appendAthleticsLogEntry(trimmed)
            logInput = ""
            focusManager.clearFocus()
            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            Toast.makeText(context, "Workout logged", Toast.LENGTH_SHORT).show()
        }
    }

    fun queueTopicForDeskTonight() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        repository.enqueueEditorialTopic(
            topic = handoffTopic,
            angle = handoffReason
        )
        Toast.makeText(context, "Queued for The Desk tonight", Toast.LENGTH_SHORT).show()
    }

    fun triggerCoachOdysseusInsights() {
        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
        CoachResearchLauncher.launchSuggestionResearch(
            context = context,
            repository = repository,
            topic = handoffTopic,
            reason = handoffReason
        )
        Toast.makeText(context, "Researching: $handoffTopic", Toast.LENGTH_SHORT).show()
    }

    val effHeight = if (healthSnapshot.heightInches > 0.0) healthSnapshot.heightInches else coachTelemetry.manualHeightInches
    val effWeight = if (healthSnapshot.weightLbs > 0.0) healthSnapshot.weightLbs else coachTelemetry.manualWeightLbs
    val syncTimeFmt = remember { SimpleDateFormat("MMM d, h:mm a", Locale.US) }

    val shiftChipLabel = when {
        isOffDay && isOverride -> "Open day · Updated"
        isOffDay -> "Open day · ${phaseState.logicalDayShort}"
        else -> "Schedule · $todayShift"
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(top = 12.dp, bottom = 6.dp)
        ) {
            // --- HEALTH HEADER + PERSISTED VISUAL / LIST TOGGLE ---
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                    Text(
                        text = "${MarkWorkspacePage.HEALTH.label.uppercase(Locale.US)} • DAILY WELLNESS",
                        color = colors.accentEmerald,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    Text(
                        text = MarkWorkspacePage.HEALTH.label,
                        color = colors.inkPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Persisted Visual / List View Toggle
                    HealthViewModeToggle(
                        isListView = isListView,
                        reducedMotion = reducedMotion,
                        onToggle = { nextList ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.setWorkspaceListView(MarkWorkspacePage.HEALTH.stateKey, nextList)
                        }
                    )

                    // Health Connect sync trigger
                    Surface(
                        color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable(enabled = !isSyncingHealth) { triggerHealthConnectOrSync() }
                    ) {
                        Text(
                            text = when {
                                isSyncingHealth -> "Syncing…"
                                healthGranted -> "↻ Sync"
                                else -> "+ Sync"
                            },
                            color = colors.accentEmerald,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }

                    // Workout journal shortcut
                    Surface(
                        color = colors.inactivePillBg,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onOpenVaultFile("03_Life_Admin/Athletics_Log.md") }
                    ) {
                        Text(
                            text = "Log",
                            color = colors.inkPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            // --- MAIN CONTENT: VISUAL VARIABLE BENTO GRID vs COMPACT LIST VIEW ---
            Crossfade(
                targetState = isListView,
                animationSpec = tween(
                    durationMillis = if (reducedMotion) 0 else MarkMotionTokens.MENU_ENTER_MS,
                    easing = FastOutSlowInEasing
                ),
                label = "health_view_mode_crossfade",
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
            ) { listMode ->
                if (listMode) {
                    HealthListViewContent(
                        dailySignal = dailySignal,
                        shiftChipLabel = shiftChipLabel,
                        todayCheckIn = todayCheckIn,
                        coachTelemetry = coachTelemetry,
                        healthSnapshot = healthSnapshot,
                        healthGranted = healthGranted,
                        effHeight = effHeight,
                        effWeight = effWeight,
                        habits = habits,
                        todayShort = phaseState.logicalDayShort,
                        handoffTopic = handoffTopic,
                        visibleSuggestions = visibleSuggestions,
                        coachMemories = coachMemories,
                        researchStatus = researchStatus,
                        reducedMotion = reducedMotion,
                        onOpenEnergyNote = { activeOverlay = HealthDetailOverlay.ENERGY_NOTE },
                        onToggleMeal = { meal ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.toggleWellnessMeal(logicalDateIso, meal)
                        },
                        onIncrementHydration = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.incrementWellnessHydration(logicalDateIso)
                        },
                        onDecrementHydration = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            repository.decrementWellnessHydration(logicalDateIso)
                        },
                        onToggleCreatine = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.toggleWellnessCreatine(logicalDateIso)
                        },
                        onToggleStretch = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.toggleWellnessStretch(logicalDateIso)
                        },
                        onOpenMindfulness = { showBreathingOverlay = true },
                        onOpenOverlay = { activeOverlay = it },
                        onToggleHabitDay = { habitName, dayCode ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.toggleHabitDay(habitName, dayCode)
                        },
                        onAddHabit = { name, target, reminderTime ->
                            repository.addHabit(
                                name = name,
                                target = target,
                                reminderTime = reminderTime
                            )
                        },
                        onUpdateHabitSchedule = { originalName, newName, target, reminderTime ->
                            repository.updateHabitSchedule(
                                originalName = originalName,
                                newName = newName,
                                target = target,
                                reminderTime = reminderTime
                            )
                        },
                        onQueueForDesk = { queueTopicForDeskTonight() },
                        onOpenCoachChat = { onOpenStationChat(MarkStation.COACH) },
                        onReadBrief = onOpenVaultFile,
                        onSaveSuggestion = { suggestion ->
                            repository.updateCoachSuggestionStatus(suggestion.id, "SAVED")
                            val note = "${suggestion.topic}: ${suggestion.summary}".take(180)
                            repository.addActiveMemory(
                                fact = note,
                                station = "COACH",
                                ttlDays = 21,
                                source = "coach_odysseus",
                                importance = 2
                            )
                            Toast.makeText(context, "Saved insight to Health", Toast.LENGTH_SHORT).show()
                        },
                        onDismissSuggestion = { suggestion ->
                            repository.updateCoachSuggestionStatus(suggestion.id, "DISMISSED")
                        }
                    )
                } else {
                    HealthBentoGridContent(
                        dailySignal = dailySignal,
                        shiftChipLabel = shiftChipLabel,
                        todayCheckIn = todayCheckIn,
                        coachTelemetry = coachTelemetry,
                        healthSnapshot = healthSnapshot,
                        healthGranted = healthGranted,
                        effHeight = effHeight,
                        effWeight = effWeight,
                        athleticsCount = athleticsEntries.size,
                        habits = habits,
                        todayShort = phaseState.logicalDayShort,
                        handoffTopic = handoffTopic,
                        visibleSuggestions = visibleSuggestions,
                        coachMemories = coachMemories,
                        researchStatus = researchStatus,
                        reducedMotion = reducedMotion,
                        onOpenEnergyNote = { activeOverlay = HealthDetailOverlay.ENERGY_NOTE },
                        onToggleMeal = { meal ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.toggleWellnessMeal(logicalDateIso, meal)
                        },
                        onIncrementHydration = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.incrementWellnessHydration(logicalDateIso)
                        },
                        onDecrementHydration = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            repository.decrementWellnessHydration(logicalDateIso)
                        },
                        onToggleCreatine = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.toggleWellnessCreatine(logicalDateIso)
                        },
                        onToggleStretch = {
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.toggleWellnessStretch(logicalDateIso)
                        },
                        onOpenMindfulness = { showBreathingOverlay = true },
                        onOpenOverlay = { activeOverlay = it },
                        onToggleHabitDay = { habitName, dayCode ->
                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            repository.toggleHabitDay(habitName, dayCode)
                        },
                        onAddHabit = { name, target, reminderTime ->
                            repository.addHabit(
                                name = name,
                                target = target,
                                reminderTime = reminderTime
                            )
                        },
                        onUpdateHabitSchedule = { originalName, newName, target, reminderTime ->
                            repository.updateHabitSchedule(
                                originalName = originalName,
                                newName = newName,
                                target = target,
                                reminderTime = reminderTime
                            )
                        },
                        onQueueForDesk = { queueTopicForDeskTonight() },
                        onOpenCoachChat = { onOpenStationChat(MarkStation.COACH) },
                        onReadBrief = onOpenVaultFile,
                        onSaveSuggestion = { suggestion ->
                            repository.updateCoachSuggestionStatus(suggestion.id, "SAVED")
                            val note = "${suggestion.topic}: ${suggestion.summary}".take(180)
                            repository.addActiveMemory(
                                fact = note,
                                station = "COACH",
                                ttlDays = 21,
                                source = "coach_odysseus",
                                importance = 2
                            )
                            Toast.makeText(context, "Saved insight to Health", Toast.LENGTH_SHORT).show()
                        },
                        onDismissSuggestion = { suggestion ->
                            repository.updateCoachSuggestionStatus(suggestion.id, "DISMISSED")
                        }
                    )
                }
            }
        }

        // --- DETAIL OVERLAYS (ACTIVITY, SLEEP, BODY, FUELING, INSIGHTS, ENERGY NOTE) ---
        val enterDur = if (reducedMotion) 0 else MarkMotionTokens.ENTER_MS
        val exitDur = if (reducedMotion) 0 else MarkMotionTokens.EXIT_MS

        AnimatedVisibility(
            visible = activeOverlay != null,
            enter = fadeIn(tween(enterDur, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(exitDur, easing = FastOutSlowInEasing)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { activeOverlay = null },
                contentAlignment = Alignment.Center
            ) {
                AnimatedVisibility(
                    visible = activeOverlay != null,
                    enter = fadeIn(tween(enterDur, easing = FastOutSlowInEasing)) +
                        scaleIn(
                            initialScale = if (reducedMotion) 1f else 0.95f,
                            animationSpec = tween(enterDur, easing = FastOutSlowInEasing)
                        ),
                    exit = fadeOut(tween(exitDur, easing = FastOutSlowInEasing)) +
                        scaleOut(
                            targetScale = if (reducedMotion) 1f else 0.95f,
                            animationSpec = tween(exitDur, easing = FastOutSlowInEasing)
                        )
                ) {
                    val popupType = activeOverlay
                    if (popupType != null) {
                        Surface(
                            color = Color.Transparent,
                            shape = RoundedCornerShape(22.dp),
                            border = BorderStroke(1.dp, colors.borderStrong),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 10.dp, vertical = 22.dp)
                                .heightIn(max = 560.dp)
                                .markBlur(
                                    tintColor = colors.modalBg,
                                    blurRadiusDp = 24.dp,
                                    tintAlpha = if (colors.isDark) 0.88f else 0.94f,
                                    cornerRadius = 22.dp
                                )
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) { }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = when (popupType) {
                                            HealthDetailOverlay.ACTIVITY -> "MOVEMENT & WORKOUT LOG"
                                            HealthDetailOverlay.SLEEP -> "SLEEP & RECOVERY"
                                            HealthDetailOverlay.BODY -> "BODY & BASELINE"
                                            HealthDetailOverlay.FUELING -> "MEALS ON DECK"
                                            HealthDetailOverlay.INSIGHTS -> "WELLNESS INSIGHTS"
                                            HealthDetailOverlay.ENERGY_NOTE -> "DAILY CHECK-IN NOTE"
                                        },
                                        color = colors.inkPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.9.sp
                                    )
                                    Surface(
                                        color = colors.inactivePillBg,
                                        shape = CircleShape,
                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                        modifier = Modifier
                                            .size(28.dp)
                                            .tactilePressScale()
                                            .clickable { activeOverlay = null }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text("✕", color = colors.inkPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                }

                                HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .verticalScroll(rememberScrollState()),
                                    verticalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    when (popupType) {
                                        HealthDetailOverlay.ENERGY_NOTE -> {
                                            var noteDraft by remember(todayCheckIn.energyNote) {
                                                mutableStateOf(todayCheckIn.energyNote.orEmpty())
                                            }
                                            Text(
                                                text = "Jot a quick pulse on how your body or energy feels today.",
                                                color = colors.inkSecondary,
                                                fontSize = 12.sp,
                                                lineHeight = 17.sp
                                            )
                                            OutlinedTextField(
                                                value = noteDraft,
                                                onValueChange = { noteDraft = it.take(160) },
                                                placeholder = {
                                                    Text(
                                                        "e.g. Steady legs after yesterday's run, aiming for early sleep",
                                                        color = colors.inkMuted,
                                                        fontSize = 12.sp
                                                    )
                                                },
                                                singleLine = false,
                                                maxLines = 3,
                                                shape = RoundedCornerShape(12.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedTextColor = colors.inkPrimary,
                                                    unfocusedTextColor = colors.inkPrimary,
                                                    focusedContainerColor = colors.glassInput,
                                                    unfocusedContainerColor = colors.glassInput,
                                                    focusedBorderColor = colors.accentEmerald,
                                                    unfocusedBorderColor = colors.borderSubtle
                                                )
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Surface(
                                                    color = colors.activePillBg,
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .tactilePressScale()
                                                        .clickable {
                                                            repository.setWellnessEnergyNote(logicalDateIso, noteDraft)
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            activeOverlay = null
                                                        }
                                                ) {
                                                    Text(
                                                        text = "Save Note",
                                                        color = colors.activePillInk,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                                                    )
                                                }
                                                if (!todayCheckIn.energyNote.isNullOrBlank()) {
                                                    Surface(
                                                        color = colors.glassRow,
                                                        shape = RoundedCornerShape(10.dp),
                                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                                        modifier = Modifier
                                                            .tactilePressScale()
                                                            .clickable {
                                                                repository.setWellnessEnergyNote(logicalDateIso, null)
                                                                activeOverlay = null
                                                            }
                                                    ) {
                                                        Text(
                                                            text = "Clear",
                                                            color = colors.inkMuted,
                                                            fontSize = 11.5.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        HealthDetailOverlay.ACTIVITY -> {
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                OutlinedTextField(
                                                    value = logInput,
                                                    onValueChange = { logInput = it },
                                                    placeholder = {
                                                        Text(
                                                            "e.g. 4 mi easy run, felt smooth",
                                                            color = colors.inkMuted,
                                                            fontSize = 11.5.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier.weight(1f),
                                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                                    keyboardActions = KeyboardActions(onDone = { submitWorkoutLog() }),
                                                    colors = OutlinedTextFieldDefaults.colors(
                                                        focusedTextColor = colors.inkPrimary,
                                                        unfocusedTextColor = colors.inkPrimary,
                                                        focusedContainerColor = colors.glassInput,
                                                        unfocusedContainerColor = colors.glassInput,
                                                        focusedBorderColor = colors.accentEmerald,
                                                        unfocusedBorderColor = colors.borderSubtle
                                                    )
                                                )
                                                Surface(
                                                    color = colors.activePillBg,
                                                    shape = RoundedCornerShape(12.dp),
                                                    modifier = Modifier
                                                        .tactilePressScale()
                                                        .clickable { submitWorkoutLog() }
                                                ) {
                                                    Text(
                                                        text = "+ Log",
                                                        color = colors.activePillInk,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 14.dp)
                                                    )
                                                }
                                            }

                                            if (healthSnapshot.recentSessions.isNotEmpty()) {
                                                Text(
                                                    text = "RECENT SESSIONS (7 DAYS)",
                                                    color = colors.accentEmerald,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.ExtraBold
                                                )
                                                healthSnapshot.recentSessions.take(8).forEach { session ->
                                                    val distLabel = if (session.distanceMiles > 0.05) {
                                                        " · ${String.format(Locale.US, "%.1f", session.distanceMiles)} mi"
                                                    } else ""
                                                    Surface(
                                                        color = colors.glassRow,
                                                        shape = RoundedCornerShape(10.dp),
                                                        border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.28f)),
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 10.dp, vertical = 8.dp),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                text = "${session.title} (${session.durationMinutes}m$distLabel)",
                                                                color = colors.inkPrimary,
                                                                fontSize = 12.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                            )
                                                            Text(
                                                                text = session.dateIso,
                                                                color = colors.inkMuted,
                                                                fontSize = 10.sp
                                                            )
                                                        }
                                                    }
                                                }
                                            } else if (!healthGranted) {
                                                Surface(
                                                    color = colors.glassRow,
                                                    shape = RoundedCornerShape(10.dp),
                                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                                    modifier = Modifier.fillMaxWidth()
                                                ) {
                                                    Row(
                                                        modifier = Modifier.padding(10.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = "Connect Health Connect to bring in runs & workouts automatically.",
                                                            color = colors.inkSecondary,
                                                            fontSize = 11.5.sp,
                                                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                        )
                                                        Surface(
                                                            color = colors.accentEmerald.copy(alpha = 0.16f),
                                                            shape = RoundedCornerShape(8.dp),
                                                            modifier = Modifier.clickable { triggerHealthConnectOrSync() }
                                                        ) {
                                                            Text(
                                                                text = "Connect",
                                                                color = colors.accentEmerald,
                                                                fontSize = 10.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }

                                            Text(
                                                text = "WORKOUT JOURNAL (${athleticsEntries.size})",
                                                color = colors.accentPrimary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                            if (athleticsEntries.isEmpty()) {
                                                Text(
                                                    text = "No workouts logged yet. Add a quick line above anytime.",
                                                    color = colors.inkMuted,
                                                    fontSize = 12.sp
                                                )
                                            } else {
                                                athleticsEntries.take(10).forEach { entry ->
                                                    Surface(
                                                        color = colors.glassRow,
                                                        shape = RoundedCornerShape(10.dp),
                                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Text(
                                                            text = entry.removePrefix("- ").trim(),
                                                            color = colors.inkPrimary,
                                                            fontSize = 12.sp,
                                                            lineHeight = 17.sp,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }

                                        HealthDetailOverlay.SLEEP -> {
                                            val lastSyncText = if (healthSnapshot.lastSyncedAt > 0L) {
                                                "Updated ${syncTimeFmt.format(Date(healthSnapshot.lastSyncedAt))}"
                                            } else {
                                                "No sleep data synced yet — connect Health Connect anytime"
                                            }
                                            Text(text = lastSyncText, color = colors.inkMuted, fontSize = 11.sp)
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                HealthMetricPill(
                                                    label = "LAST NIGHT",
                                                    value = if (coachTelemetry.lastNightSleepHours > 0.0) {
                                                        "${String.format(Locale.US, "%.1f", coachTelemetry.lastNightSleepHours)}h"
                                                    } else "—",
                                                    sub = if (coachTelemetry.lastNightSleepHours > 0.0) "Rested" else "Not synced",
                                                    modifier = Modifier.weight(1f)
                                                )
                                                HealthMetricPill(
                                                    label = "7-DAY AVG",
                                                    value = if (coachTelemetry.avgSleepHours7d > 0.0) {
                                                        "${String.format(Locale.US, "%.1f", coachTelemetry.avgSleepHours7d)}h"
                                                    } else "—",
                                                    sub = "${coachTelemetry.workShiftsInWindow} busy days this week",
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }
                                            Surface(
                                                color = colors.glassRow,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Text(
                                                    text = "Today: ${if (isOffDay) "Open day" else todayShift} · Weekly habits at ${coachTelemetry.habitCompletionPct7d}%.",
                                                    color = colors.inkSecondary,
                                                    fontSize = 12.sp,
                                                    modifier = Modifier.padding(12.dp)
                                                )
                                            }
                                            Surface(
                                                color = colors.accentEmerald.copy(alpha = 0.16f),
                                                shape = RoundedCornerShape(10.dp),
                                                border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.55f)),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable(enabled = !isSyncingHealth) { triggerHealthConnectOrSync() }
                                            ) {
                                                Text(
                                                    text = if (healthGranted) "↻ Refresh Health Connect" else "Connect Health Connect",
                                                    color = colors.accentEmerald,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                )
                                            }
                                        }

                                        HealthDetailOverlay.BODY -> {
                                            var heightInput by remember(effHeight) {
                                                mutableStateOf(if (effHeight > 0.0) String.format(Locale.US, "%.1f", effHeight) else "")
                                            }
                                            var weightInput by remember(effWeight) {
                                                mutableStateOf(if (effWeight > 0.0) String.format(Locale.US, "%.1f", effWeight) else "")
                                            }
                                            var selectedTier by remember(coachTelemetry.activityTier) {
                                                mutableStateOf(coachTelemetry.activityTier.ifBlank { "Moderate" })
                                            }

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                HealthMetricPill(
                                                    label = "7-DAY STEPS",
                                                    value = if (coachTelemetry.steps7d > 0L) "${coachTelemetry.steps7d}" else "—",
                                                    sub = if (healthGranted) "Health Connect" else "Not connected",
                                                    modifier = Modifier.weight(1f)
                                                )
                                                HealthMetricPill(
                                                    label = "ACTIVE ENERGY",
                                                    value = if (coachTelemetry.activeCalories7d > 0) "${coachTelemetry.activeCalories7d} kcal" else "—",
                                                    sub = "Past 7 days",
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }

                                            Text(
                                                text = "MANUAL BASELINE OVERRIDES",
                                                color = colors.inkMuted,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                OutlinedTextField(
                                                    value = heightInput,
                                                    onValueChange = { heightInput = it },
                                                    label = { Text("Height (in)", fontSize = 11.sp) },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                    modifier = Modifier.weight(1f)
                                                )
                                                OutlinedTextField(
                                                    value = weightInput,
                                                    onValueChange = { weightInput = it },
                                                    label = { Text("Weight (lb)", fontSize = 11.sp) },
                                                    singleLine = true,
                                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                                    modifier = Modifier.weight(1f)
                                                )
                                            }

                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                listOf("Light", "Moderate", "High").forEach { tier ->
                                                    val active = selectedTier.equals(tier, ignoreCase = true)
                                                    Surface(
                                                        color = if (active) colors.activePillBg else colors.glassRow,
                                                        shape = RoundedCornerShape(50),
                                                        border = BorderStroke(1.dp, if (active) colors.activePillBg else colors.borderSubtle),
                                                        modifier = Modifier.clickable {
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            selectedTier = tier
                                                        }
                                                    ) {
                                                        Text(
                                                            text = tier,
                                                            color = if (active) colors.activePillInk else colors.inkPrimary,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                        )
                                                    }
                                                }
                                            }

                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Surface(
                                                    color = colors.activePillBg,
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier
                                                        .tactilePressScale()
                                                        .clickable {
                                                            val h = heightInput.trim().toDoubleOrNull() ?: coachTelemetry.manualHeightInches
                                                            val w = weightInput.trim().toDoubleOrNull() ?: coachTelemetry.manualWeightLbs
                                                            repository.updateCoachBaseline(h, w, selectedTier)
                                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                            Toast.makeText(context, "Saved body baseline", Toast.LENGTH_SHORT).show()
                                                            activeOverlay = null
                                                        }
                                                ) {
                                                    Text(
                                                        text = "Save Baseline",
                                                        color = colors.activePillInk,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                    )
                                                }
                                                Surface(
                                                    color = colors.accentEmerald.copy(alpha = 0.16f),
                                                    shape = RoundedCornerShape(10.dp),
                                                    border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.55f)),
                                                    modifier = Modifier
                                                        .tactilePressScale()
                                                        .clickable(enabled = !isSyncingHealth) { triggerHealthConnectOrSync() }
                                                ) {
                                                    Text(
                                                        text = if (healthGranted) "↻ Sync Health" else "Connect Health",
                                                        color = colors.accentEmerald,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                    )
                                                }
                                            }
                                        }

                                        HealthDetailOverlay.FUELING -> {
                                            Text(
                                                text = "Synced qualitatively from your Kitchen plan for everyday context.",
                                                color = colors.inkMuted,
                                                fontSize = 11.5.sp,
                                                lineHeight = 16.sp
                                            )
                                            if (coachTelemetry.plannedMealsToday.isEmpty()) {
                                                Text(
                                                    text = "No meals staged in Kitchen right now.",
                                                    color = colors.inkSecondary,
                                                    fontSize = 13.sp
                                                )
                                            } else {
                                                coachTelemetry.plannedMealsToday.forEach { meal ->
                                                    Surface(
                                                        color = colors.glassRow,
                                                        shape = RoundedCornerShape(10.dp),
                                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Text(
                                                            text = "• $meal",
                                                            color = colors.inkPrimary,
                                                            fontSize = 13.sp,
                                                            fontWeight = FontWeight.Medium,
                                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                                        )
                                                    }
                                                }
                                            }
                                            Surface(
                                                color = colors.activePillBg,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable {
                                                        activeOverlay = null
                                                        onOpenStationChat(MarkStation.SOUS_CHEF)
                                                    }
                                            ) {
                                                Text(
                                                    text = "Ask Mark about meals",
                                                    color = colors.activePillInk,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)
                                                )
                                            }
                                        }

                                        HealthDetailOverlay.INSIGHTS -> {
                                            Surface(
                                                color = colors.glassRow,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(
                                                    modifier = Modifier.padding(12.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Text(
                                                        text = "SUGGESTED TOPIC FOR THE DESK",
                                                        color = colors.accentCyan,
                                                        fontSize = 9.5.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        letterSpacing = 0.8.sp
                                                    )
                                                    Text(
                                                        text = handoffTopic.replaceFirstChar { it.titlecase(Locale.US) },
                                                        color = colors.inkPrimary,
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Bold
                                                    )
                                                    Text(
                                                        text = handoffReason,
                                                        color = colors.inkSecondary,
                                                        fontSize = 11.5.sp,
                                                        lineHeight = 16.sp
                                                    )
                                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                        Surface(
                                                            color = colors.activePillBg,
                                                            shape = RoundedCornerShape(9.dp),
                                                            modifier = Modifier
                                                                .tactilePressScale()
                                                                .clickable {
                                                                    queueTopicForDeskTonight()
                                                                    activeOverlay = null
                                                                }
                                                        ) {
                                                            Text(
                                                                text = "Queue for tonight",
                                                                color = colors.activePillInk,
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.ExtraBold,
                                                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                                                            )
                                                        }
                                                        Surface(
                                                            color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.11f),
                                                            shape = RoundedCornerShape(9.dp),
                                                            border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                                                            modifier = Modifier
                                                                .tactilePressScale()
                                                                .clickable(enabled = researchStatus == null) {
                                                                    triggerCoachOdysseusInsights()
                                                                    activeOverlay = null
                                                                }
                                                        ) {
                                                            Text(
                                                                text = if (researchStatus != null) "Researching…" else "Research now",
                                                                color = colors.accentCyan,
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            if (visibleSuggestions.isNotEmpty()) {
                                                Text(
                                                    text = "RECENT RESEARCH BRIEFS",
                                                    color = colors.inkMuted,
                                                    fontSize = 9.5.sp,
                                                    fontWeight = FontWeight.ExtraBold
                                                )
                                                visibleSuggestions.take(4).forEach { suggestion ->
                                                    InsightSuggestionCard(
                                                        suggestion = suggestion,
                                                        onReadBrief = {
                                                            activeOverlay = null
                                                            onOpenVaultFile(it)
                                                        },
                                                        onSave = { s ->
                                                            repository.updateCoachSuggestionStatus(s.id, "SAVED")
                                                            val note = "${s.topic}: ${s.summary}".take(180)
                                                            repository.addActiveMemory(
                                                                fact = note,
                                                                station = "COACH",
                                                                ttlDays = 21,
                                                                source = "coach_odysseus",
                                                                importance = 2
                                                            )
                                                            Toast.makeText(context, "Saved insight to Health", Toast.LENGTH_SHORT).show()
                                                        },
                                                        onDismiss = { s ->
                                                            repository.updateCoachSuggestionStatus(s.id, "DISMISSED")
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

        // --- MINDFULNESS & RESET GUIDED BREATHING OVERLAY ---
        HealthBreathingOverlay(
            visible = showBreathingOverlay,
            reducedMotion = reducedMotion,
            todayMinutesLogged = todayCheckIn.mindfulnessMinutes,
            onComplete = { mins ->
                repository.logWellnessMindfulness(logicalDateIso, mins)
                Toast.makeText(context, "Logged ${mins}m mindfulness reset", Toast.LENGTH_SHORT).show()
            },
            onDismiss = { showBreathingOverlay = false }
        )
    }
}

// =========================================================================
// VISUAL VIEW: 4-COLUMN VARIABLE BENTO GRID
// =========================================================================

@Composable
private fun HealthBentoGridContent(
    dailySignal: DailySignalSynthesis,
    shiftChipLabel: String,
    todayCheckIn: DailyWellnessCheckIn,
    coachTelemetry: CoachTelemetrySnapshot,
    healthSnapshot: HealthSnapshot,
    healthGranted: Boolean,
    effHeight: Double,
    effWeight: Double,
    athleticsCount: Int,
    habits: List<HabitItem>,
    todayShort: String,
    handoffTopic: String,
    visibleSuggestions: List<CoachResearchSuggestion>,
    coachMemories: List<ActiveMemoryItem>,
    researchStatus: String?,
    reducedMotion: Boolean,
    onOpenEnergyNote: () -> Unit,
    onToggleMeal: (String) -> Unit,
    onIncrementHydration: () -> Unit,
    onDecrementHydration: () -> Unit,
    onToggleCreatine: () -> Unit,
    onToggleStretch: () -> Unit,
    onOpenMindfulness: () -> Unit,
    onOpenOverlay: (HealthDetailOverlay) -> Unit,
    onToggleHabitDay: (String, String) -> Unit,
    onAddHabit: (String, Int, String) -> Unit,
    onUpdateHabitSchedule: (String, String, Int, String) -> Unit,
    onQueueForDesk: () -> Unit,
    onOpenCoachChat: () -> Unit,
    onReadBrief: (String) -> Unit,
    onSaveSuggestion: (CoachResearchSuggestion) -> Unit,
    onDismissSuggestion: (CoachResearchSuggestion) -> Unit
) {
    val colors = LocalMarkColors.current

    LazyVerticalGrid(
        columns = GridCells.Fixed(4),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 36.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // 1. DAILY SIGNAL HERO (4-column wide editorial hero)
        item(span = { GridItemSpan(4) }) {
            DailySignalHeroCard(
                signal = dailySignal,
                shiftChipLabel = shiftChipLabel,
                todayCheckIn = todayCheckIn,
                onTapNote = onOpenEnergyNote
            )
        }

        // 2. WELLNESS MEAL CHECK-IN STRIP (4-column wide gentle self-care strip)
        item(span = { GridItemSpan(4) }) {
            WellnessMealCheckInStrip(
                checkIn = todayCheckIn,
                reducedMotion = reducedMotion,
                onToggleMeal = onToggleMeal
            )
        }

        // 3. VARIABLE BENTO ROW: 2x2 MINDFULNESS + 1x2 HYDRATION + 2x(1x1) MICRO-ANCHORS
        item(span = { GridItemSpan(2) }) {
            MindfulnessResetBentoTile(
                checkIn = todayCheckIn,
                onClick = onOpenMindfulness,
                modifier = Modifier.height(166.dp)
            )
        }

        item(span = { GridItemSpan(1) }) {
            HydrationVesselBentoTile(
                hydrationCount = todayCheckIn.hydrationCount,
                reducedMotion = reducedMotion,
                onIncrement = onIncrementHydration,
                onDecrement = onDecrementHydration,
                modifier = Modifier.height(166.dp)
            )
        }

        item(span = { GridItemSpan(1) }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(166.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MicroAnchorTile(
                    icon = "✦",
                    label = "Creatine",
                    isDone = todayCheckIn.creatineDone,
                    accentColor = colors.accentEmerald,
                    reducedMotion = reducedMotion,
                    onClick = onToggleCreatine,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
                MicroAnchorTile(
                    icon = "∿",
                    label = "Stretch",
                    isDone = todayCheckIn.stretchDone,
                    accentColor = colors.accentPrimary,
                    reducedMotion = reducedMotion,
                    onClick = onToggleStretch,
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                )
            }
        }

        // 4. ACTIVITY & SLEEP RECOVERY ROW (2x2 + 2x2)
        item(span = { GridItemSpan(2) }) {
            val hasRunData = coachTelemetry.sevenDayRunMiles > 0.05 || coachTelemetry.sevenDayRunCount > 0
            HealthMetricBentoTile(
                eyebrow = "MOVEMENT · 7D",
                metric = if (hasRunData) "${String.format(Locale.US, "%.1f", coachTelemetry.sevenDayRunMiles)} mi" else if (healthSnapshot.sevenDayWorkoutCount > 0) "${healthSnapshot.sevenDayWorkoutCount}" else "—",
                metricSub = when {
                    hasRunData -> "${coachTelemetry.sevenDayRunCount} runs"
                    healthSnapshot.sevenDayWorkoutCount > 0 -> "workouts"
                    healthGranted -> "0 logged"
                    else -> "manual"
                },
                accentColor = colors.accentEmerald,
                detail1 = when {
                    coachTelemetry.avgRunPaceMinPerMile.isNotBlank() -> "Avg pace ${coachTelemetry.avgRunPaceMinPerMile}"
                    healthSnapshot.sevenDayWorkoutCount > 0 -> "${healthSnapshot.sevenDayWorkoutCount} sessions synced"
                    !healthGranted -> "Connect Health or log"
                    else -> "No runs this week"
                },
                detail2 = if (athleticsCount > 0) "$athleticsCount journal notes" else "Tap to log a workout",
                onClick = { onOpenOverlay(HealthDetailOverlay.ACTIVITY) },
                modifier = Modifier.height(136.dp)
            )
        }

        item(span = { GridItemSpan(2) }) {
            val hasSleep = coachTelemetry.lastNightSleepHours > 0.0 || coachTelemetry.avgSleepHours7d > 0.0
            HealthMetricBentoTile(
                eyebrow = "SLEEP & REST",
                metric = if (coachTelemetry.lastNightSleepHours > 0.0) {
                    "${String.format(Locale.US, "%.1f", coachTelemetry.lastNightSleepHours)}h"
                } else "—",
                metricSub = if (coachTelemetry.avgSleepHours7d > 0.0) {
                    "7d ${String.format(Locale.US, "%.1f", coachTelemetry.avgSleepHours7d)}h"
                } else if (healthGranted) "no data" else "offline",
                accentColor = colors.accentViolet,
                detail1 = if (hasSleep) "Rest tracked via Health" else "Connect Health to sync",
                detail2 = "${coachTelemetry.workShiftsInWindow} busy days in 7d window",
                onClick = { onOpenOverlay(HealthDetailOverlay.SLEEP) },
                modifier = Modifier.height(136.dp)
            )
        }

        // 5. BODY BASELINE + COACH → THE DESK HANDOFF ROW (2x2 + 2x2)
        item(span = { GridItemSpan(2) }) {
            val weightMetric = if (effWeight > 0.0) "${String.format(Locale.US, "%.0f", effWeight)} lb" else "Set"
            val heightSub = if (effHeight > 0.0) HealthConnectBridge.formatHeightFeetInches(effHeight) else "baseline"
            val stepsLine = when {
                coachTelemetry.steps7d >= 1000L -> "${String.format(Locale.US, "%.1f", coachTelemetry.steps7d / 1000.0)}k steps (7d)"
                coachTelemetry.steps7d > 0L -> "${coachTelemetry.steps7d} steps (7d)"
                else -> "Tap to edit baseline"
            }
            val energyLine = if (coachTelemetry.activeCalories7d > 0) {
                "${coachTelemetry.activeCalories7d} active kcal"
            } else {
                "Activity: ${coachTelemetry.activityTier}"
            }
            HealthMetricBentoTile(
                eyebrow = "BODY & STEPS",
                metric = weightMetric,
                metricSub = heightSub,
                accentColor = colors.accentCyan,
                detail1 = stepsLine,
                detail2 = energyLine,
                onClick = { onOpenOverlay(HealthDetailOverlay.BODY) },
                modifier = Modifier.height(136.dp)
            )
        }

        item(span = { GridItemSpan(2) }) {
            CoachToDeskHandoffTile(
                topicPreview = handoffTopic,
                hasPatternAlert = !coachTelemetry.patternAlert.isNullOrBlank(),
                isResearching = researchStatus != null,
                onQueueForTonight = onQueueForDesk,
                onOpenDetails = { onOpenOverlay(HealthDetailOverlay.INSIGHTS) },
                modifier = Modifier.height(136.dp)
            )
        }

        // 6. 7-DAY HABITS BENTO (4-column wide)
        item(span = { GridItemSpan(4) }) {
            CoachWeeklyHabitsBento(
                habits = habits,
                todayShort = todayShort,
                reducedMotion = reducedMotion,
                onToggleDay = onToggleHabitDay,
                onAddHabit = onAddHabit,
                onUpdateHabitSchedule = onUpdateHabitSchedule
            )
        }

        // 7. RECOVERY NOTES, QUALITATIVE FUELING & SAVED INSIGHTS (4-column wide)
        item(span = { GridItemSpan(4) }) {
            HealthRecoveryAndNotesCard(
                coachMemories = coachMemories,
                plannedMealsCount = coachTelemetry.plannedMealsToday.size,
                suggestions = visibleSuggestions,
                researchStatus = researchStatus,
                onOpenCoachChat = onOpenCoachChat,
                onOpenFueling = { onOpenOverlay(HealthDetailOverlay.FUELING) },
                onReadBrief = onReadBrief,
                onSaveSuggestion = onSaveSuggestion,
                onDismissSuggestion = onDismissSuggestion
            )
        }
    }
}

// =========================================================================
// LIST VIEW: COMPACT, ZERO-CLUTTER LINEAR SCANNER
// =========================================================================

@Composable
private fun HealthListViewContent(
    dailySignal: DailySignalSynthesis,
    shiftChipLabel: String,
    todayCheckIn: DailyWellnessCheckIn,
    coachTelemetry: CoachTelemetrySnapshot,
    healthSnapshot: HealthSnapshot,
    healthGranted: Boolean,
    effHeight: Double,
    effWeight: Double,
    habits: List<HabitItem>,
    todayShort: String,
    handoffTopic: String,
    visibleSuggestions: List<CoachResearchSuggestion>,
    coachMemories: List<ActiveMemoryItem>,
    researchStatus: String?,
    reducedMotion: Boolean,
    onOpenEnergyNote: () -> Unit,
    onToggleMeal: (String) -> Unit,
    onIncrementHydration: () -> Unit,
    onDecrementHydration: () -> Unit,
    onToggleCreatine: () -> Unit,
    onToggleStretch: () -> Unit,
    onOpenMindfulness: () -> Unit,
    onOpenOverlay: (HealthDetailOverlay) -> Unit,
    onToggleHabitDay: (String, String) -> Unit,
    onAddHabit: (String, Int, String) -> Unit,
    onUpdateHabitSchedule: (String, String, Int, String) -> Unit,
    onQueueForDesk: () -> Unit,
    onOpenCoachChat: () -> Unit,
    onReadBrief: (String) -> Unit,
    onSaveSuggestion: (CoachResearchSuggestion) -> Unit,
    onDismissSuggestion: (CoachResearchSuggestion) -> Unit
) {
    val colors = LocalMarkColors.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 36.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // 1. Compact Daily Signal Row
        item {
            DailySignalHeroCard(
                signal = dailySignal,
                shiftChipLabel = shiftChipLabel,
                todayCheckIn = todayCheckIn,
                compact = true,
                onTapNote = onOpenEnergyNote
            )
        }

        // 2. Daily Check-Ins Linear Card (Meals + Hydration + Creatine + Stretch + Mindfulness)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                WellnessMealCheckInRowInline(
                    checkIn = todayCheckIn,
                    reducedMotion = reducedMotion,
                    onToggleMeal = onToggleMeal
                )

                HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    CompactListTogglePill(
                        label = "💧 ${todayCheckIn.hydrationCount}/8",
                        active = todayCheckIn.hydrationCount > 0,
                        accent = colors.accentCyan,
                        onClick = onIncrementHydration,
                        onLongClick = onDecrementHydration,
                        modifier = Modifier.weight(1f)
                    )
                    CompactListTogglePill(
                        label = if (todayCheckIn.creatineDone) "✓ Creatine" else "Creatine",
                        active = todayCheckIn.creatineDone,
                        accent = colors.accentEmerald,
                        onClick = onToggleCreatine,
                        modifier = Modifier.weight(1f)
                    )
                    CompactListTogglePill(
                        label = if (todayCheckIn.stretchDone) "✓ Stretch" else "Stretch",
                        active = todayCheckIn.stretchDone,
                        accent = colors.accentPrimary,
                        onClick = onToggleStretch,
                        modifier = Modifier.weight(1f)
                    )
                }

                Surface(
                    color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.14f else 0.09f),
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .tactilePressScale()
                        .clickable { onOpenMindfulness() }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (todayCheckIn.mindfulnessDone) {
                                "Mindfulness · ${todayCheckIn.mindfulnessMinutes}m logged"
                            } else {
                                "Mindfulness · 1m or 3m breath reset"
                            },
                            color = colors.inkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "Start ↗",
                            color = colors.accentEmerald,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // 3. Compact Metrics Summary List
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                    .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                    .padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = "METRICS & BASELINE",
                    color = colors.inkMuted,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.9.sp
                )
                CompactMetricListRow(
                    title = "Movement (7d)",
                    value = if (coachTelemetry.sevenDayRunMiles > 0.05) {
                        "${String.format(Locale.US, "%.1f", coachTelemetry.sevenDayRunMiles)} mi · ${coachTelemetry.sevenDayRunCount} runs"
                    } else if (healthSnapshot.sevenDayWorkoutCount > 0) {
                        "${healthSnapshot.sevenDayWorkoutCount} workouts"
                    } else {
                        "Tap to log"
                    },
                    accent = colors.accentEmerald,
                    onClick = { onOpenOverlay(HealthDetailOverlay.ACTIVITY) }
                )
                CompactMetricListRow(
                    title = "Sleep",
                    value = if (coachTelemetry.lastNightSleepHours > 0.0) {
                        "${String.format(Locale.US, "%.1f", coachTelemetry.lastNightSleepHours)}h last night · ${String.format(Locale.US, "%.1f", coachTelemetry.avgSleepHours7d)}h avg"
                    } else if (healthGranted) {
                        "No recent entries"
                    } else {
                        "Connect Health"
                    },
                    accent = colors.accentViolet,
                    onClick = { onOpenOverlay(HealthDetailOverlay.SLEEP) }
                )
                CompactMetricListRow(
                    title = "Body & Steps",
                    value = buildString {
                        if (effWeight > 0.0) append("${String.format(Locale.US, "%.0f", effWeight)} lb")
                        if (effHeight > 0.0) {
                            if (isNotEmpty()) append(" · ")
                            append(HealthConnectBridge.formatHeightFeetInches(effHeight))
                        }
                        if (coachTelemetry.steps7d > 0L) {
                            if (isNotEmpty()) append(" · ")
                            append("${String.format(Locale.US, "%.1f", coachTelemetry.steps7d / 1000.0)}k steps")
                        }
                        if (isEmpty()) append("Set baseline · ${coachTelemetry.activityTier}")
                    },
                    accent = colors.accentCyan,
                    onClick = { onOpenOverlay(HealthDetailOverlay.BODY) }
                )
                CompactMetricListRow(
                    title = "Meals on Deck",
                    value = if (coachTelemetry.plannedMealsToday.isNotEmpty()) {
                        "${coachTelemetry.plannedMealsToday.size} planned in Kitchen"
                    } else {
                        "None staged"
                    },
                    accent = colors.accentPrimary,
                    onClick = { onOpenOverlay(HealthDetailOverlay.FUELING) }
                )
            }
        }

        // 4. 7-Day Habits
        item {
            CoachWeeklyHabitsBento(
                habits = habits,
                todayShort = todayShort,
                reducedMotion = reducedMotion,
                onToggleDay = onToggleHabitDay,
                onAddHabit = onAddHabit,
                onUpdateHabitSchedule = onUpdateHabitSchedule
            )
        }

        // 5. Coach → The Desk Handoff Row
        item {
            Surface(
                color = colors.glassRow,
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.32f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenOverlay(HealthDetailOverlay.INSIGHTS) }
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 10.dp)) {
                        Text(
                            text = "HEALTH → THE DESK",
                            color = colors.accentCyan,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        Text(
                            text = handoffTopic.replaceFirstChar { it.titlecase(Locale.US) },
                            color = colors.inkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Surface(
                        color = colors.activePillBg,
                        shape = RoundedCornerShape(9.dp),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onQueueForDesk() }
                    ) {
                        Text(
                            text = "Queue tonight",
                            color = colors.activePillInk,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                        )
                    }
                }
            }
        }

        // 6. Recovery Notes & Saved Insights
        item {
            HealthRecoveryAndNotesCard(
                coachMemories = coachMemories,
                plannedMealsCount = coachTelemetry.plannedMealsToday.size,
                suggestions = visibleSuggestions,
                researchStatus = researchStatus,
                onOpenCoachChat = onOpenCoachChat,
                onOpenFueling = { onOpenOverlay(HealthDetailOverlay.FUELING) },
                onReadBrief = onReadBrief,
                onSaveSuggestion = onSaveSuggestion,
                onDismissSuggestion = onDismissSuggestion
            )
        }
    }
}

// =========================================================================
// HEALTH BENTO COMPONENTS
// =========================================================================

@Composable
private fun HealthViewModeToggle(
    isListView: Boolean,
    reducedMotion: Boolean,
    onToggle: (Boolean) -> Unit
) {
    val colors = LocalMarkColors.current
    val dur = if (reducedMotion) 0 else MarkMotionTokens.MENU_EXIT_MS

    val bentoBg by animateColorAsState(
        targetValue = if (!isListView) colors.activePillBg else Color.Transparent,
        animationSpec = tween(dur),
        label = "view_toggle_bento_bg"
    )
    val listBg by animateColorAsState(
        targetValue = if (isListView) colors.activePillBg else Color.Transparent,
        animationSpec = tween(dur),
        label = "view_toggle_list_bg"
    )

    Surface(
        color = colors.inactivePillBg,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, colors.borderSubtle)
    ) {
        Row(
            modifier = Modifier.padding(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(bentoBg)
                    .clickable { if (isListView) onToggle(false) }
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "⊞",
                    color = if (!isListView) colors.activePillInk else colors.inkSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(listBg)
                    .clickable { if (!isListView) onToggle(true) }
                    .padding(horizontal = 7.dp, vertical = 4.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = "☰",
                    color = if (isListView) colors.activePillInk else colors.inkSecondary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun DailySignalHeroCard(
    signal: DailySignalSynthesis,
    shiftChipLabel: String,
    todayCheckIn: DailyWellnessCheckIn,
    compact: Boolean = false,
    onTapNote: () -> Unit
) {
    val colors = LocalMarkColors.current
    val accentColor = when (signal.tone) {
        DailySignalTone.EMERALD -> colors.accentEmerald
        DailySignalTone.TERRACOTTA -> colors.accentPrimary
        DailySignalTone.AMBER -> colors.accentAmber
    }

    val heroBgBrush = if (colors.isDark) {
        Brush.linearGradient(
            colors = listOf(
                accentColor.copy(alpha = 0.22f),
                colors.glassCard.copy(alpha = 0.88f)
            )
        )
    } else {
        Brush.linearGradient(
            colors = listOf(
                accentColor.copy(alpha = 0.14f),
                colors.glassCardElevated.copy(alpha = 0.92f)
            )
        )
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(heroBgBrush)
            .border(
                width = 1.dp,
                color = accentColor.copy(alpha = if (colors.isDark) 0.48f else 0.34f),
                shape = RoundedCornerShape(18.dp)
            )
            .clickable { onTapNote() }
            .padding(horizontal = 14.dp, vertical = if (compact) 11.dp else 13.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(if (compact) 5.dp else 7.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(7.dp)
                            .clip(CircleShape)
                            .background(accentColor)
                    )
                    Text(
                        text = signal.badge,
                        color = accentColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.9.sp
                    )
                }

                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.borderSubtle)
                ) {
                    Text(
                        text = shiftChipLabel,
                        color = colors.inkSecondary,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Text(
                text = signal.headline,
                color = colors.inkPrimary,
                fontSize = if (compact) 15.sp else 17.sp,
                fontWeight = FontWeight.ExtraBold,
                lineHeight = if (compact) 20.sp else 22.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Text(
                text = signal.guidance,
                color = colors.inkSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                maxLines = if (compact) 2 else 3,
                overflow = TextOverflow.Ellipsis
            )

            // Energy note inline line
            val noteText = todayCheckIn.energyNote?.takeIf { it.isNotBlank() }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = noteText?.let { "\"$it\"" } ?: "Tap to add a short energy note…",
                    color = if (noteText != null) colors.inkPrimary else colors.inkMuted,
                    fontSize = 11.sp,
                    fontWeight = if (noteText != null) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Text(
                    text = if (noteText != null) "Edit" else "+ Note",
                    color = accentColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
private fun WellnessMealCheckInStrip(
    checkIn: DailyWellnessCheckIn,
    reducedMotion: Boolean,
    onToggleMeal: (String) -> Unit
) {
    val colors = LocalMarkColors.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
            .padding(horizontal = 13.dp, vertical = 11.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)
    ) {
        WellnessMealCheckInRowInline(
            checkIn = checkIn,
            reducedMotion = reducedMotion,
            onToggleMeal = onToggleMeal
        )
    }
}

@Composable
private fun WellnessMealCheckInRowInline(
    checkIn: DailyWellnessCheckIn,
    reducedMotion: Boolean,
    onToggleMeal: (String) -> Unit
) {
    val colors = LocalMarkColors.current
    val eatenCount = listOf(checkIn.breakfast, checkIn.lunch, checkIn.dinner).count { it }
    val animDur = if (reducedMotion) 0 else 180

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Did you eat today?",
                color = colors.inkPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "$eatenCount / 3",
                color = if (eatenCount == 3) colors.accentEmerald else colors.inkMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val meals = listOf(
                Triple("breakfast", "Breakfast", checkIn.breakfast),
                Triple("lunch", "Lunch", checkIn.lunch),
                Triple("dinner", "Dinner", checkIn.dinner)
            )
            meals.forEach { (key, label, checked) ->
                val bg by animateColorAsState(
                    targetValue = if (checked) {
                        colors.accentEmerald.copy(alpha = if (colors.isDark) 0.24f else 0.16f)
                    } else {
                        colors.glassRow
                    },
                    animationSpec = tween(animDur),
                    label = "meal_bg_$key"
                )
                val borderCol by animateColorAsState(
                    targetValue = if (checked) {
                        colors.accentEmerald.copy(alpha = 0.65f)
                    } else {
                        colors.borderSubtle
                    },
                    animationSpec = tween(animDur),
                    label = "meal_border_$key"
                )
                Surface(
                    color = bg,
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, borderCol),
                    modifier = Modifier
                        .weight(1f)
                        .tactilePressScale(pressedScale = 0.95f)
                        .clickable { onToggleMeal(key) }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 8.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (checked) "✓ $label" else label,
                            color = if (checked) colors.accentEmerald else colors.inkPrimary,
                            fontSize = 11.5.sp,
                            fontWeight = if (checked) FontWeight.ExtraBold else FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MindfulnessResetBentoTile(
    checkIn: DailyWellnessCheckIn,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val accent = colors.accentEmerald

    Surface(
        color = if (checkIn.mindfulnessDone) {
            accent.copy(alpha = if (colors.isDark) 0.18f else 0.12f)
        } else {
            colors.glassRow
        },
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(
            1.dp,
            if (checkIn.mindfulnessDone) accent.copy(alpha = 0.55f) else colors.borderSubtle
        ),
        modifier = modifier
            .fillMaxWidth()
            .tactilePressScale(pressedScale = 0.97f)
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "MINDFULNESS",
                    color = accent,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp
                )
                Text(
                    text = if (checkIn.mindfulnessDone) "✓" else "↗",
                    color = if (checkIn.mindfulnessDone) accent else colors.inkMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            // Concentric calm breath emblem
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                contentAlignment = Alignment.Center
            ) {
                Canvas(modifier = Modifier.size(66.dp)) {
                    val c = Offset(size.width / 2f, size.height / 2f)
                    val r = size.minDimension / 2f - 2.dp.toPx()
                    drawCircle(
                        color = accent.copy(alpha = if (colors.isDark) 0.18f else 0.14f),
                        radius = r,
                        center = c
                    )
                    drawCircle(
                        color = accent.copy(alpha = if (colors.isDark) 0.34f else 0.28f),
                        radius = r * 0.68f,
                        center = c,
                        style = Stroke(width = 2.dp.toPx())
                    )
                    drawCircle(
                        color = accent,
                        radius = r * 0.30f,
                        center = c
                    )
                }
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = if (checkIn.mindfulnessDone) {
                        "${checkIn.mindfulnessMinutes} min today"
                    } else {
                        "Take a breath"
                    },
                    color = colors.inkPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (checkIn.mindfulnessDone) "Tap for another reset" else "1m or 3m guided reset",
                    color = colors.inkSecondary,
                    fontSize = 10.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HydrationVesselBentoTile(
    hydrationCount: Int,
    reducedMotion: Boolean,
    onIncrement: () -> Unit,
    onDecrement: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val fillFraction by animateFloatAsState(
        targetValue = (hydrationCount.coerceIn(0, 8) / 8f),
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else 210,
            easing = FastOutSlowInEasing
        ),
        label = "hydration_fill"
    )
    val accent = colors.accentCyan

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.glassRow)
            .border(
                1.dp,
                if (hydrationCount >= 8) accent.copy(alpha = 0.65f) else colors.borderSubtle,
                RoundedCornerShape(18.dp)
            )
            .tactilePressScale(pressedScale = 0.96f)
            .combinedClickable(
                onClick = onIncrement,
                onLongClick = onDecrement
            )
    ) {
        // Rising water level tint from bottom
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .fillMaxHeight(fillFraction)
                .align(Alignment.BottomCenter)
                .background(
                    accent.copy(alpha = if (colors.isDark) 0.26f else 0.18f)
                )
        )

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = "💧", fontSize = 16.sp)

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(
                    text = "$hydrationCount/8",
                    color = colors.inkPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
                Text(
                    text = "+1",
                    color = accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            Text(
                text = "Water",
                color = colors.inkSecondary,
                fontSize = 10.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1
            )
        }
    }
}

@Composable
private fun MicroAnchorTile(
    icon: String,
    label: String,
    isDone: Boolean,
    accentColor: Color,
    reducedMotion: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val dur = if (reducedMotion) 0 else 180
    val bg by animateColorAsState(
        targetValue = if (isDone) accentColor.copy(alpha = if (colors.isDark) 0.24f else 0.16f) else colors.glassRow,
        animationSpec = tween(dur),
        label = "micro_bg_$label"
    )
    val borderColor by animateColorAsState(
        targetValue = if (isDone) accentColor.copy(alpha = 0.65f) else colors.borderSubtle,
        animationSpec = tween(dur),
        label = "micro_border_$label"
    )

    Surface(
        color = bg,
        shape = RoundedCornerShape(15.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .tactilePressScale(pressedScale = 0.94f)
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (isDone) "✓" else icon,
                color = if (isDone) accentColor else colors.inkMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = label,
                color = if (isDone) colors.inkPrimary else colors.inkSecondary,
                fontSize = 10.sp,
                fontWeight = if (isDone) FontWeight.ExtraBold else FontWeight.SemiBold,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center
            )
        }
    }
}

@Composable
private fun HealthMetricBentoTile(
    eyebrow: String,
    metric: String,
    metricSub: String,
    accentColor: Color,
    detail1: String,
    detail2: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = modifier
            .fillMaxWidth()
            .tactilePressScale(pressedScale = 0.97f)
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = eyebrow,
                    color = accentColor,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text("↗", color = colors.inkMuted, fontSize = 11.sp)
            }

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = metric,
                    color = colors.inkPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
                Text(
                    text = metricSub,
                    color = colors.inkMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 2.dp)
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = detail1,
                    color = colors.inkSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = detail2,
                    color = colors.inkMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun CoachToDeskHandoffTile(
    topicPreview: String,
    hasPatternAlert: Boolean,
    isResearching: Boolean,
    onQueueForTonight: () -> Unit,
    onOpenDetails: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val accent = if (hasPatternAlert) colors.accentAmber else colors.accentCyan

    Surface(
        color = accent.copy(alpha = if (colors.isDark) 0.13f else 0.08f),
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = 0.40f)),
        modifier = modifier
            .fillMaxWidth()
            .tactilePressScale(pressedScale = 0.97f)
            .clickable { onOpenDetails() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (hasPatternAlert) "PATTERN → DESK" else "THE DESK",
                    color = accent,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.8.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Text("↗", color = colors.inkMuted, fontSize = 11.sp)
            }

            Text(
                text = topicPreview.replaceFirstChar { it.titlecase(Locale.US) },
                color = colors.inkPrimary,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            Surface(
                color = colors.activePillBg,
                shape = RoundedCornerShape(9.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .tactilePressScale()
                    .clickable { onQueueForTonight() }
            ) {
                Text(
                    text = if (isResearching) "Researching…" else "Queue for tonight",
                    color = colors.activePillInk,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactListTogglePill(
    label: String,
    active: Boolean,
    accent: Color,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    Surface(
        color = if (active) accent.copy(alpha = if (colors.isDark) 0.22f else 0.14f) else colors.glassRow,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, if (active) accent.copy(alpha = 0.60f) else colors.borderSubtle),
        modifier = modifier
            .tactilePressScale(pressedScale = 0.95f)
            .combinedClickable(
                onClick = onClick,
                onLongClick = onLongClick
            )
    ) {
        Text(
            text = label,
            color = if (active) accent else colors.inkPrimary,
            fontSize = 11.sp,
            fontWeight = if (active) FontWeight.ExtraBold else FontWeight.SemiBold,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 6.dp, vertical = 8.dp)
        )
    }
}

@Composable
private fun CompactMetricListRow(
    title: String,
    value: String,
    accent: Color,
    onClick: () -> Unit
) {
    val colors = LocalMarkColors.current
    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale(pressedScale = 0.98f)
            .clickable { onClick() }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(accent)
                )
                Text(
                    text = title,
                    color = colors.inkPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            Text(
                text = "$value ↗",
                color = colors.inkSecondary,
                fontSize = 11.5.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun HealthRecoveryAndNotesCard(
    coachMemories: List<ActiveMemoryItem>,
    plannedMealsCount: Int,
    suggestions: List<CoachResearchSuggestion>,
    researchStatus: String?,
    onOpenCoachChat: () -> Unit,
    onOpenFueling: () -> Unit,
    onReadBrief: (String) -> Unit,
    onSaveSuggestion: (CoachResearchSuggestion) -> Unit,
    onDismissSuggestion: (CoachResearchSuggestion) -> Unit
) {
    val colors = LocalMarkColors.current
    if (coachMemories.isEmpty() && suggestions.isEmpty() && researchStatus.isNullOrBlank()) {
        // Empty-Until-Earned: compact single-row glass card when no recovery notes or briefs exist
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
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
                    text = "RECOVERY NOTES",
                    color = colors.accentEmerald,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "No soreness or taper notes pinned.",
                    color = colors.inkMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (plannedMealsCount > 0) {
                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onOpenFueling() }
                    ) {
                        Text(
                            text = "Meals ($plannedMealsCount)",
                            color = colors.inkSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                        )
                    }
                }
                Surface(
                    color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onOpenCoachChat() }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                    ) {
                        MarkGlyphIcon(tint = colors.accentAmber, modifier = Modifier.size(11.dp))
                        Text(
                            text = "Ask Mark",
                            color = colors.accentAmber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "RECOVERY NOTES",
                color = colors.accentEmerald,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp
            )
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onOpenFueling() }
                ) {
                    Text(
                        text = "Meals ($plannedMealsCount)",
                        color = colors.inkSecondary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Surface(
                    color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onOpenCoachChat() }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                    ) {
                        MarkGlyphIcon(tint = colors.accentAmber, modifier = Modifier.size(11.dp))
                        Text(
                            text = "Ask Mark",
                            color = colors.accentAmber,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        if (!researchStatus.isNullOrBlank()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    color = colors.accentCyan,
                    strokeWidth = 2.dp
                )
                Text(
                    text = researchStatus,
                    color = colors.accentCyan,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (coachMemories.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                coachMemories.forEach { mem ->
                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.28f)),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Text(
                                text = mem.fact,
                                color = colors.inkPrimary,
                                fontSize = 12.sp,
                                lineHeight = 17.sp
                            )
                            val ttlLabel = if (mem.expiresAt > 0L) {
                                val hrsLeft = ((mem.expiresAt - System.currentTimeMillis()) / 3_600_000L).coerceAtLeast(1L)
                                val daysLeft = hrsLeft / 24L
                                if (daysLeft >= 1L) "Active · ${daysLeft}d left" else "Active · ${hrsLeft}h left"
                            } else {
                                "Active recovery note"
                            }
                            Text(
                                text = ttlLabel,
                                color = colors.inkMuted,
                                fontSize = 10.sp
                            )
                        }
                    }
                }
            }
        }

        if (suggestions.isNotEmpty()) {
            HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
            Text(
                text = "READY RESEARCH BRIEFS",
                color = colors.accentCyan,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.8.sp
            )
            suggestions.take(2).forEach { suggestion ->
                InsightSuggestionCard(
                    suggestion = suggestion,
                    onReadBrief = onReadBrief,
                    onSave = onSaveSuggestion,
                    onDismiss = onDismissSuggestion
                )
            }
        }
    }
}

@Composable
private fun InsightSuggestionCard(
    suggestion: CoachResearchSuggestion,
    onReadBrief: (String) -> Unit,
    onSave: (CoachResearchSuggestion) -> Unit,
    onDismiss: (CoachResearchSuggestion) -> Unit
) {
    val colors = LocalMarkColors.current
    val isSaved = suggestion.status.equals("SAVED", ignoreCase = true)
    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (isSaved) colors.accentEmerald.copy(alpha = 0.45f)
            else colors.accentCyan.copy(alpha = 0.30f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text(
                text = suggestion.triggerReason,
                color = colors.accentCyan,
                fontSize = 10.sp,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = suggestion.topic.replaceFirstChar { it.titlecase(Locale.US) },
                color = colors.inkPrimary,
                fontSize = 12.5.sp,
                fontWeight = FontWeight.Bold
            )
            if (suggestion.summary.isNotBlank()) {
                Text(
                    text = suggestion.summary,
                    color = colors.inkSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (suggestion.briefFilePath.isNotBlank()) {
                    Surface(
                        color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onReadBrief(suggestion.briefFilePath) }
                    ) {
                        Text(
                            text = "Read Brief",
                            color = colors.accentCyan,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                        )
                    }
                }
                Surface(
                    color = if (isSaved) colors.accentEmerald.copy(alpha = 0.16f) else colors.glassInput,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(
                        1.dp,
                        if (isSaved) colors.accentEmerald.copy(alpha = 0.5f) else colors.borderSubtle
                    ),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable(enabled = !isSaved) { onSave(suggestion) }
                ) {
                    Text(
                        text = if (isSaved) "✓ Saved" else "Save",
                        color = if (isSaved) colors.accentEmerald else colors.inkPrimary,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
                Surface(
                    color = colors.glassInput,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onDismiss(suggestion) }
                ) {
                    Text(
                        text = "Dismiss",
                        color = colors.inkMuted,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun HealthMetricPill(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = label,
                color = colors.inkMuted,
                fontSize = 9.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 0.6.sp
            )
            Text(
                text = value,
                color = colors.inkPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.ExtraBold
            )
            Text(
                text = sub,
                color = colors.inkSecondary,
                fontSize = 10.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun CoachWeeklyHabitsBento(
    habits: List<HabitItem>,
    todayShort: String,
    reducedMotion: Boolean,
    onToggleDay: (String, String) -> Unit,
    onAddHabit: (String, Int, String) -> Unit = { _, _, _ -> },
    onUpdateHabitSchedule: (String, String, Int, String) -> Unit = { _, _, _, _ -> }
) {
    val context = LocalContext.current
    val colors = LocalMarkColors.current
    val is24Hour = remember(context) { ScheduleTimeFormatter.isDevice24Hour(context) }
    var showHabitDialog by remember { mutableStateOf(false) }
    var editingHabit by remember { mutableStateOf<HabitItem?>(null) }
    val dayCodes = listOf(
        "Mon" to "M", "Tue" to "T", "Wed" to "W",
        "Thu" to "T", "Fri" to "F", "Sat" to "S", "Sun" to "S"
    )
    val dur = if (reducedMotion) 0 else 160

    if (showHabitDialog) {
        HabitScheduleDialog(
            existingHabit = editingHabit,
            onDismiss = {
                showHabitDialog = false
                editingHabit = null
            },
            onSave = { name, target, reminderTime ->
                val currentEditing = editingHabit
                if (currentEditing == null) {
                    onAddHabit(name, target, reminderTime)
                } else {
                    onUpdateHabitSchedule(currentEditing.name, name, target, reminderTime)
                }
                showHabitDialog = false
                editingHabit = null
            }
        )
    }

    if (habits.isEmpty()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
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
                    text = "7-DAY HABITS",
                    color = colors.accentPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = "No habits tracked yet.",
                    color = colors.inkMuted,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Surface(
                color = colors.accentPrimary.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, colors.accentPrimary.copy(alpha = 0.50f)),
                modifier = Modifier
                    .tactilePressScale()
                    .clickable {
                        editingHabit = null
                        showHabitDialog = true
                    }
            ) {
                Text(
                    text = "+ Add Habit",
                    color = colors.accentPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                )
            }
        }
        return
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .markBlur(blurRadiusDp = 18.dp, cornerRadius = 16.dp)
            .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "7-DAY HABITS",
                color = colors.accentPrimary,
                fontSize = 10.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.sp
            )
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val totalChecked = habits.sumOf { it.daysLogged.size }
                val totalTarget = habits.sumOf { it.target }.coerceAtLeast(1)
                Text(
                    text = "$totalChecked / $totalTarget this week",
                    color = colors.inkMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Surface(
                    color = colors.accentPrimary.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.accentPrimary.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable {
                            editingHabit = null
                            showHabitDialog = true
                        }
                ) {
                    Text(
                        text = "+ Add",
                        color = colors.accentPrimary,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
        }

        habits.forEach { habit ->
            val displayName = normalizeHabitName(habit.name)
            val scheduleLabel = if (habit.reminderTime.isNotBlank()) {
                "⏰ ${ScheduleTimeFormatter.formatTimeStringForDisplay(habit.reminderTime, is24Hour)}"
            } else {
                "⏰ Schedule"
            }
            Surface(
                color = colors.glassRow,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = displayName,
                            color = colors.inkPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Surface(
                                color = colors.glassInput,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(
                                    1.dp,
                                    if (habit.reminderTime.isNotBlank()) colors.accentCyan.copy(alpha = 0.45f) else colors.borderSubtle
                                ),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable {
                                        editingHabit = habit
                                        showHabitDialog = true
                                    }
                            ) {
                                Text(
                                    text = scheduleLabel,
                                    color = if (habit.reminderTime.isNotBlank()) colors.accentCyan else colors.inkMuted,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                )
                            }
                            val metTarget = habit.daysLogged.size >= habit.target
                            Text(
                                text = "${habit.daysLogged.size}/${habit.target}x",
                                color = if (metTarget) colors.accentEmerald else colors.inkSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        dayCodes.forEach { (dayKey, letter) ->
                            val isDone = habit.daysLogged.any { it.equals(dayKey, ignoreCase = true) }
                            val isToday = dayKey.equals(todayShort, ignoreCase = true)
                            val circleBg by animateColorAsState(
                                targetValue = when {
                                    isDone -> colors.accentPrimary
                                    isToday -> colors.accentPrimary.copy(alpha = if (colors.isDark) 0.18f else 0.12f)
                                    else -> colors.glassInput
                                },
                                animationSpec = tween(dur),
                                label = "habit_${habit.name}_$dayKey"
                            )
                            Surface(
                                color = circleBg,
                                shape = CircleShape,
                                border = BorderStroke(
                                    width = if (isToday) 1.5.dp else 1.dp,
                                    color = when {
                                        isDone -> colors.accentPrimary
                                        isToday -> colors.accentPrimary.copy(alpha = 0.7f)
                                        else -> colors.borderSubtle
                                    }
                                ),
                                modifier = Modifier
                                    .size(29.dp)
                                    .tactilePressScale(pressedScale = 0.92f)
                                    .clickable { onToggleDay(habit.name, dayKey) }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text(
                                        text = letter,
                                        color = if (isDone) colors.heroInk else colors.inkPrimary,
                                        fontSize = 10.5.sp,
                                        fontWeight = if (isDone || isToday) FontWeight.ExtraBold else FontWeight.SemiBold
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

// =========================================================================
// DETERMINISTIC DAILY SIGNAL & ROUTINE TOPIC SYNTHESIS (0 LLM CALLS)
// =========================================================================

private fun synthesizeDailySignal(
    isOffDay: Boolean,
    isOverride: Boolean,
    todayShift: String,
    dayShort: String,
    health: HealthSnapshot,
    telemetry: CoachTelemetrySnapshot,
    checkIn: DailyWellnessCheckIn
): DailySignalSynthesis {
    // 1. Real pattern flag takes highest priority
    val pattern = telemetry.patternAlert?.takeIf { it.isNotBlank() }
    if (pattern != null) {
        return DailySignalSynthesis(
            badge = "RECOVERY SIGNAL",
            headline = "Ease off the gas today",
            guidance = pattern,
            tone = DailySignalTone.AMBER
        )
    }

    // 2. Short sleep signal
    if (telemetry.lastNightSleepHours in 0.1..6.2 || health.lastNightSleepHours in 0.1..6.2) {
        val lastH = if (telemetry.lastNightSleepHours > 0.0) telemetry.lastNightSleepHours else health.lastNightSleepHours
        val hStr = String.format(Locale.US, "%.1f", lastH)
        return DailySignalSynthesis(
            badge = "PROTECT RECOVERY",
            headline = "Gentle pace after ${hStr}h sleep",
            guidance = "Keep movement light, stay hydrated, and protect an earlier wind-down tonight.",
            tone = DailySignalTone.AMBER
        )
    }

    // 3. Off day with steady or unflagged recovery
    if (isOffDay) {
        val hasMiles = telemetry.sevenDayRunMiles >= 8.0
        val headline = if (hasMiles) {
            "Strong rhythm — open window on $dayShort"
        } else {
            "Open window for movement & reset"
        }
        val guidance = when {
            isOverride -> "Open day (updated) — good space for movement, strength, or unhurried recovery."
            checkIn.mindfulnessDone && checkIn.hydrationCount >= 4 -> "Check-ins are flowing nicely — enjoy a steady session or easy recovery work."
            else -> "Open schedule on $dayShort — a great day for movement, stretching, and steady meals."
        }
        return DailySignalSynthesis(
            badge = "OPEN WINDOW",
            headline = headline,
            guidance = guidance,
            tone = DailySignalTone.EMERALD
        )
    }

    // 4. Scheduled day
    val mealsCount = listOf(checkIn.breakfast, checkIn.lunch, checkIn.dinner).count { it }
    val guidance = when {
        mealsCount == 0 && checkIn.hydrationCount == 0 ->
            "Scheduled day ($todayShift) — keep movement light and stay hydrated."
        telemetry.lastNightSleepHours >= 7.0 ->
            "Solid sleep behind you for $todayShift — a short mobility or easy session fits well."
        else ->
            "Busy schedule ($todayShift) — favor light movement, hydration, and a brief breathing break."
    }
    return DailySignalSynthesis(
        badge = "STEADY DAILY RHYTHM",
        headline = "Keep a steady pace today",
        guidance = guidance,
        tone = DailySignalTone.TERRACOTTA
    )
}

private fun inferRoutineInsightTopic(
    snapshot: HealthSnapshot,
    telemetry: CoachTelemetrySnapshot,
    athleticsEntries: List<String>
): Pair<String, String> {
    if (!telemetry.patternAlert.isNullOrBlank() && telemetry.patternTopicSuggestion.isNotBlank()) {
        return telemetry.patternTopicSuggestion to telemetry.patternAlert
    }
    val recentLogBlob = athleticsEntries.take(8).joinToString(" ").lowercase(Locale.US)
    return when {
        snapshot.avgSleepHours in 0.1..6.4 || snapshot.lastNightSleepHours in 0.1..5.9 -> {
            "evidence-based sleep recovery and easy running pacing after short sleep" to
                "Recent sleep averaged ${String.format(Locale.US, "%.1f", snapshot.avgSleepHours)}h (last night ${String.format(Locale.US, "%.1f", snapshot.lastNightSleepHours)}h)"
        }
        snapshot.sevenDayRunCount >= 4 || snapshot.totalDistanceMiles >= 18.0 -> {
            "aerobic endurance recovery, lower-leg mobility, and deload structure during high weekly mileage" to
                "Strong 7-day volume: ${snapshot.sevenDayRunCount} runs (${String.format(Locale.US, "%.1f", snapshot.totalDistanceMiles)} mi)"
        }
        recentLogBlob.contains("tight") || recentLogBlob.contains("sore") || recentLogBlob.contains("calf") || recentLogBlob.contains("knee") -> {
            "runner calf and lower-leg mobility warmups and recovery protocol" to
                "Recent workout notes mention soreness or tightness"
        }
        else -> {
            "sustainable endurance, strength, and recovery balance for busy weeks" to
                "Goal-aligned routine insights from your Health workspace"
        }
    }
}
