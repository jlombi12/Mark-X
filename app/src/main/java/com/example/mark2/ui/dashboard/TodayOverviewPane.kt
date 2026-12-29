package com.example.mark2.ui.dashboard

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.ShoppingCart
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.mark2.core.ScheduleTimeFormatter
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.HabitItem
import com.example.mark2.data.HorizonRadarItem
import com.example.mark2.data.PrepArtifact
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.data.VaultStorageManager
import com.example.mark2.data.normalizeHabitName
import com.example.mark2.domain.CachedAiDailyBrief
import com.example.mark2.domain.CaptureRouter
import com.example.mark2.domain.DailyBriefEngine
import com.example.mark2.domain.DailyBriefFormatter
import com.example.mark2.domain.DailyBriefPillKind
import com.example.mark2.domain.DayPhase
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.Planner
import com.example.mark2.domain.SchedulePhaseResolver
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.TemporalCompass
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.ModelEngineState
import com.example.mark2.ui.components.MarkGlassCard
import com.example.mark2.ui.components.MarkTactileButton
import com.example.mark2.ui.components.MarkTactileButtonVariant
import com.example.mark2.ui.theme.LocalHazeState
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkGlyphIcon
import com.example.mark2.ui.theme.MarkHazeLayers
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.markMeniscusBorder
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import dev.chrisbanes.haze.hazeSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.format.TextStyle
import java.util.Calendar
import java.util.Locale

internal const val CLEAN_OFFLINE_TODAY_NOTE = "No local model yet · Set up in Settings"

internal fun isRawOfflineModelMessage(raw: String): Boolean {
    val text = raw.trim()
    if (text.isEmpty()) return false
    return text.startsWith("Model offline", ignoreCase = true) ||
        text.contains("/Android/data/", ignoreCase = true) ||
        text.contains("/storage/emulated/", ignoreCase = true) ||
        text.contains(".litertlm", ignoreCase = true)
}

internal fun sanitizeTodayBriefingSubtitle(raw: String, isCalmEmptyState: Boolean): String {
    if (isRawOfflineModelMessage(raw)) return CLEAN_OFFLINE_TODAY_NOTE
    if (isCalmEmptyState) return "Everything is clear for now."
    return raw.trim().ifBlank { "Everything is clear for now." }
}

internal fun sanitizeTomorrowBriefingSubtitle(raw: String): String? {
    if (isRawOfflineModelMessage(raw)) return null
    return raw.trim().takeIf { it.isNotBlank() }
}

internal fun sanitizeWeekAheadSummary(
    raw: String,
    upcomingEventCount: Int,
    upcomingMilestoneCount: Int,
    upcomingTaskCount: Int,
    nextHighlightLabel: String?
): String {
    val trimmed = raw.trim()
    if (trimmed.isNotEmpty() && !isRawOfflineModelMessage(trimmed)) {
        return trimmed
    }

    val totalBig = upcomingEventCount + upcomingMilestoneCount + upcomingTaskCount
    if (totalBig == 0) {
        return "Next 7 days look wide open — tap to browse your week."
    }

    val highlight = nextHighlightLabel?.trim().orEmpty()
    if (highlight.isNotEmpty()) {
        return if (totalBig == 1) {
            "Coming up: $highlight."
        } else {
            val remaining = totalBig - 1
            "Next up: $highlight, plus $remaining more item${if (remaining == 1) "" else "s"} over the next 7 days."
        }
    }

    val parts = buildList {
        if (upcomingEventCount > 0) {
            add("$upcomingEventCount event${if (upcomingEventCount == 1) "" else "s"}")
        }
        if (upcomingMilestoneCount > 0) {
            add("$upcomingMilestoneCount milestone${if (upcomingMilestoneCount == 1) "" else "s"}")
        }
        if (upcomingTaskCount > 0) {
            add("$upcomingTaskCount task${if (upcomingTaskCount == 1) "" else "s"}")
        }
    }
    val joined = when (parts.size) {
        0 -> ""
        1 -> parts[0]
        2 -> "${parts[0]} and ${parts[1]}"
        else -> "${parts.dropLast(1).joinToString(", ")}, and ${parts.last()}"
    }
    return "$joined coming up over the next 7 days."
}

internal data class NextEventPreviewItem(
    val event: CalendarEventItem,
    val dayLabel: String,
    val timeLabel: String,
    val isToday: Boolean
)

internal fun selectTopNextEvents(
    todayDate: LocalDate,
    nowMinutesOfDay: Int,
    eventsByDate: Map<String, List<CalendarEventItem>>,
    is24Hour: Boolean,
    maxItems: Int = 3,
    horizonDays: Int = 7
): List<NextEventPreviewItem> {
    if (maxItems <= 0 || horizonDays <= 0) return emptyList()
    val results = mutableListOf<NextEventPreviewItem>()
    for (offset in 0L until horizonDays.toLong()) {
        val date = todayDate.plusDays(offset)
        val dateIso = date.toString()
        val dayEvents = eventsByDate[dateIso].orEmpty()
        if (dayEvents.isEmpty()) continue

        val isToday = offset == 0L
        val dayLabel = when (offset) {
            0L -> "Today"
            1L -> "Tomorrow"
            else -> {
                val dow = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
                val month = date.month.getDisplayName(TextStyle.SHORT, Locale.US)
                "$dow, $month ${date.dayOfMonth}"
            }
        }

        for (ev in dayEvents) {
            val isAllDay = ev.allDay || ev.startTime.equals("All-day", ignoreCase = true)
            if (isToday && !isAllDay) {
                val endParsed = ScheduleTimeFormatter.parseTimeString(ev.endTime)
                val startParsed = ScheduleTimeFormatter.parseTimeString(ev.startTime)
                val keepEvent = when {
                    endParsed != null -> (endParsed.first * 60 + endParsed.second) >= nowMinutesOfDay
                    startParsed != null -> (startParsed.first * 60 + startParsed.second + 60) >= nowMinutesOfDay
                    else -> true
                }
                if (!keepEvent) continue
            }

            val timeLabel = when {
                isAllDay -> "All-day"
                ev.startTime.isBlank() -> "All-day"
                else -> ScheduleTimeFormatter.formatTimeStringForDisplay(ev.startTime, is24Hour)
            }
            results.add(
                NextEventPreviewItem(
                    event = ev,
                    dayLabel = dayLabel,
                    timeLabel = timeLabel,
                    isToday = isToday
                )
            )
            if (results.size >= maxItems) return results
        }
    }
    return results
}

/**
 * Strictly determines if a Chore is due on `dayShort` / `dateIso`.
 * Delegates directly to [Planner.isChoreDueForDay] so Today, Week, and Morning Brief share one rule.
 */
fun isChoreActiveForDay(
    chore: ChoreItem,
    dayShort: String,
    dateIso: String,
    isTargetToday: Boolean,
    isTargetOffDay: Boolean,
    firstOffDayShort: String
): Boolean = Planner.isChoreDueForDay(
    chore = chore,
    dayShort = dayShort,
    dateIso = dateIso,
    isTargetToday = isTargetToday,
    isTargetOffDay = isTargetOffDay,
    offDays = listOf(firstOffDayShort)
)

internal data class TodayOverviewVisibility(
    val showBriefingsSection: Boolean,
    val showHabitsSection: Boolean,
    val showActionsSection: Boolean,
    val showScheduleTile: Boolean,
    val showMealsTile: Boolean,
    val showRadarTile: Boolean,
    val showGroceriesTile: Boolean,
    val showTomorrowCard: Boolean,
    val showCalmEmptyState: Boolean
)

internal fun computeTodayOverviewVisibility(
    briefingsEnabledInSettings: Boolean,
    twoWayCalendarLinked: Boolean,
    activeBriefingOrCountdownCount: Int,
    habitCount: Int,
    actionItemCount: Int,
    todayEventCount: Int,
    isTodayOffDay: Boolean,
    openMealCount: Int,
    upcomingRadarCount: Int,
    showGroceriesTile: Boolean,
    tomorrowEventCount: Int,
    tomorrowTaskCount: Int,
    tomorrowChoreCount: Int,
    isTomorrowOffDay: Boolean
): TodayOverviewVisibility {
    val showBriefings = briefingsEnabledInSettings && twoWayCalendarLinked && activeBriefingOrCountdownCount > 0
    val showHabits = habitCount > 0
    val showActions = actionItemCount > 0
    val showSchedule = todayEventCount > 0 || !isTodayOffDay
    val showMeals = openMealCount > 0
    val showRadar = false
    val showTomorrow = tomorrowEventCount > 0 || tomorrowTaskCount > 0 || tomorrowChoreCount > 0 || !isTomorrowOffDay
    val calmEmpty = !showBriefings && !showHabits && !showActions && !showSchedule &&
        !showMeals && !showGroceriesTile && !showTomorrow
    return TodayOverviewVisibility(
        showBriefingsSection = showBriefings,
        showHabitsSection = showHabits,
        showActionsSection = showActions,
        showScheduleTile = showSchedule,
        showMealsTile = showMeals,
        showRadarTile = showRadar,
        showGroceriesTile = showGroceriesTile,
        showTomorrowCard = showTomorrow,
        showCalmEmptyState = calmEmpty
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodayOverviewPane(
    modifier: Modifier = Modifier,
    repository: VaultRepository,
    @Suppress("UNUSED_PARAMETER") captureRouter: CaptureRouter,
    activeTasks: List<TaskItem>,
    workSchedule: Map<String, String>,
    onStepInsideWeek: () -> Unit,
    @Suppress("UNUSED_PARAMETER") onLaunchArtifact: (PrepArtifact) -> Unit,
    @Suppress("UNUSED_PARAMETER") onOpenStationChat: (MarkStation) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenVaultFile: (String) -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenMediaIntake: () -> Unit = {},
    @Suppress("UNUSED_PARAMETER") onOpenLibrary: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    onOpenMarksBrain: () -> Unit = onOpenSettings
) {
    val colors = LocalMarkColors.current
    val hazeState = LocalHazeState.current
    val reducedMotion = rememberReducedMotionEnabled()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val planner = remember { Planner(repository) }

    val chores by repository.chores.collectAsState()
    val calendarEvents by repository.calendarEvents.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val horizonRadar by repository.horizonRadar.collectAsState()
    val persistentTrackers by repository.persistentTrackers.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val scheduleOverrides by repository.scheduleOverrides.collectAsState()
    val greetingPlaybook by repository.greetingPlaybook.collectAsState()
    val groceryRunTodayDate by repository.groceryRunTodayDate.collectAsState()
    val projectNotes by repository.projectNotes.collectAsState()
    val workspaceReloadEpoch by repository.workspaceReloadEpoch.collectAsState()
    val engineState by LlmEngine.engineState.collectAsState()
    val engineErrorMessage by LlmEngine.engineErrorMessage.collectAsState()

    var showSchedulePopup by remember { mutableStateOf(false) }
    var showOverflowMenu by remember { mutableStateOf(false) }
    var showHabitScheduleDialog by remember { mutableStateOf(false) }
    var editingHabit by remember { mutableStateOf<HabitItem?>(null) }
    val is24Hour = remember(context) { ScheduleTimeFormatter.isDevice24Hour(context) }

    BackHandler(enabled = showSchedulePopup) {
        showSchedulePopup = false
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) {
        repository.refreshCalendarPermissionState()
    }
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                repository.refreshCalendarPermissionState()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    var clockMinuteBucket by remember { mutableLongStateOf(System.currentTimeMillis() / 60_000L) }
    LaunchedEffect(lifecycleOwner) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            clockMinuteBucket = System.currentTimeMillis() / 60_000L
            while (true) {
                delay(60_000L)
                clockMinuteBucket = System.currentTimeMillis() / 60_000L
            }
        }
    }

    val cal = remember(clockMinuteBucket) { Calendar.getInstance() }
    val nowMinutesOfDay = remember(clockMinuteBucket) {
        cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }
    val phaseState = remember(workSchedule, scheduleOverrides, clockMinuteBucket) {
        SchedulePhaseResolver.resolveCurrentPhase(
            workSchedule = workSchedule,
            now = cal,
            scheduleOverrides = scheduleOverrides
        )
    }

    val todayLocalDate = phaseState.logicalDate
    val todayDateStr = remember(todayLocalDate) { todayLocalDate.toString() }
    val todayShortStr = phaseState.logicalDayShort
    val todayMonthShort = remember(todayLocalDate) {
        todayLocalDate.month.getDisplayName(TextStyle.SHORT, Locale.US).uppercase(Locale.US)
    }

    val (todaySchedule, isTodayOverride) = remember(
        workSchedule,
        scheduleOverrides,
        deviceCalendarEvents,
        preferences.calendarWorkShiftId,
        preferences.calendarWorkShiftKeyword,
        todayLocalDate
    ) {
        SituationCompiler.resolveShiftForDate(repository, todayLocalDate)
    }
    val isTodayOffDay = TemporalCompass.parseShiftMinutes(todaySchedule) == null

    var greetingCycleOffset by remember(todayDateStr, phaseState.phase) { mutableIntStateOf(0) }
    val greetingPool = remember(greetingPlaybook, phaseState.phase, isTodayOffDay) {
        val key = VaultRepository.greetingPlaybookKey(phaseState.phase, isTodayOffDay)
        greetingPlaybook.phrasesByPhase[key]?.filter { it.isNotBlank() }
            ?: VaultRepository.defaultGreetingPlaybook().phrasesByPhase[key]
            ?: listOf(phaseState.uiGreeting)
    }
    val greeting = remember(greetingPool, todayLocalDate, phaseState.phase, greetingCycleOffset) {
        val seed = (todayLocalDate.toEpochDay().toInt() * 31 + phaseState.phase.ordinal * 17) and 0x7FFFFFFF
        greetingPool[(seed + greetingCycleOffset) % greetingPool.size]
    }

    val isGroceryRunToggled = groceryRunTodayDate == todayDateStr

    val next7EventsByDate = remember(
        calendarEvents,
        deviceCalendarEvents,
        todayLocalDate,
        preferences.calendarWorkShiftId,
        preferences.calendarWorkShiftKeyword
    ) {
        buildMap {
            for (offset in 0L..6L) {
                val iso = todayLocalDate.plusDays(offset).toString()
                val filtered = repository.getMergedEventsForDate(iso)
                    .filterNot {
                        SituationCompiler.isWorkShiftEvent(
                            calendarId = it.calendarId,
                            title = it.title,
                            preferences = preferences
                        )
                    }
                put(iso, filtered)
            }
        }
    }

    val todayEvents = remember(next7EventsByDate, todayDateStr) {
        next7EventsByDate[todayDateStr].orEmpty()
    }

    val upcomingNextEvents = remember(next7EventsByDate, todayLocalDate, nowMinutesOfDay, is24Hour) {
        selectTopNextEvents(
            todayDate = todayLocalDate,
            nowMinutesOfDay = nowMinutesOfDay,
            eventsByDate = next7EventsByDate,
            is24Hour = is24Hour,
            maxItems = 3,
            horizonDays = 7
        )
    }

    val next7StartIso = remember(todayLocalDate) { todayLocalDate.plusDays(1).toString() }
    val next7EndIso = remember(todayLocalDate) { todayLocalDate.plusDays(7).toString() }

    val future7Events = remember(next7EventsByDate, todayLocalDate) {
        (1L..6L).flatMap { offset ->
            val date = todayLocalDate.plusDays(offset)
            val label = if (offset == 1L) "Tomorrow" else date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
            next7EventsByDate[date.toString()].orEmpty().map { label to it }
        }
    }

    val upcomingRadarNext7 = remember(horizonRadar) {
        horizonRadar.filter { it.daysOut in 1..7 }
    }

    val upcomingTrackersNext7 = remember(persistentTrackers, next7StartIso, next7EndIso) {
        persistentTrackers.filter { !it.dismissed && it.targetDate in next7StartIso..next7EndIso }
    }

    val upcomingTasksNext7 = remember(activeTasks, todayLocalDate) {
        val seen = mutableSetOf<String>()
        val collected = mutableListOf<Pair<String, TaskItem>>()
        for (offset in 1L..7L) {
            val d = todayLocalDate.plusDays(offset)
            val iso = d.toString()
            val short = d.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
            activeTasks
                .filter { !it.completed && !it.isBenched && planner.isTaskScheduledForDay(it, short, iso) }
                .forEach { t ->
                    val key = t.title.trim().lowercase(Locale.US)
                    if (key.isNotBlank() && seen.add(key)) {
                        collected.add(short to t)
                    }
                }
        }
        collected
    }

    val todayTasks = remember(activeTasks, todayDateStr, todayShortStr) {
        activeTasks.filter { !it.completed && !it.isBenched && planner.isTaskScheduledForDay(it, todayShortStr, todayDateStr) }
    }
    val todayChores = remember(chores, todayShortStr, todayDateStr, isTodayOffDay) {
        chores.filter { planner.isChoreDueForDay(it, todayShortStr, todayDateStr, isTargetToday = true, isTargetOffDay = isTodayOffDay) }
    }

    val nextHighlightLabel = remember(future7Events, upcomingRadarNext7, upcomingTrackersNext7, upcomingTasksNext7) {
        when {
            future7Events.isNotEmpty() -> {
                val (day, ev) = future7Events.first()
                "${ev.title} ($day)"
            }
            upcomingRadarNext7.isNotEmpty() -> {
                val item = upcomingRadarNext7.first()
                "${item.title} (in ${item.daysOut}d)"
            }
            upcomingTrackersNext7.isNotEmpty() -> upcomingTrackersNext7.first().title
            upcomingTasksNext7.isNotEmpty() -> {
                val (day, t) = upcomingTasksNext7.first()
                "${t.title} ($day)"
            }
            else -> null
        }
    }

    // 0ms deterministic live Kotlin Daily Brief snapshot (updates synchronously on any task/event edit)
    val dailyBriefSnapshot = remember(
        todayDateStr,
        todayTasks,
        todayEvents,
        todayChores,
        todaySchedule,
        projectNotes.size,
        activeTasks.size,
        calendarEvents.size,
        deviceCalendarEvents.size,
        is24Hour,
        workspaceReloadEpoch
    ) {
        DailyBriefEngine.buildDeterministicBrief(
            dateIso = todayDateStr,
            todayTasks = todayTasks,
            todayEvents = todayEvents,
            todayChores = todayChores,
            todayShift = todaySchedule,
            totalNotesCount = projectNotes.size,
            totalAllTasksCount = activeTasks.size,
            totalAllEventsCount = calendarEvents.size + deviceCalendarEvents.size,
            is24Hour = is24Hour
        )
    }

    // 0ms disk-cached AI brief keyed by stateHash (survives cold restarts while model warms up)
    var cachedAiBrief by remember(todayDateStr, workspaceReloadEpoch) {
        mutableStateOf(DailyBriefEngine.loadCachedAiBrief())
    }
    var manualRefreshNonce by remember { mutableIntStateOf(0) }
    var isSynthesizingBrief by remember { mutableStateOf(false) }
    var weekAheadSummary by rememberSaveable(workspaceReloadEpoch) { mutableStateOf("") }
    var lastWeekStateKey by rememberSaveable(workspaceReloadEpoch) { mutableStateOf("") }

    val (rawDisplayedBriefSummary, _) = remember(dailyBriefSnapshot, cachedAiBrief) {
        DailyBriefEngine.resolveInstantBriefSummary(dailyBriefSnapshot, cachedAiBrief)
    }
    val displayedBriefSummary = remember(
        rawDisplayedBriefSummary,
        phaseState.phase,
        clockMinuteBucket,
        persistentTrackers,
        todayEvents,
        todayLocalDate
    ) {
        val partitioned = DailyBriefFormatter.partitionMilestones(persistentTrackers, todayLocalDate)
        val todayBdays = maxOf(
            partitioned.todayItems.count { DailyBriefFormatter.isBirthdayTitle(it.title) },
            todayEvents.count { DailyBriefFormatter.isBirthdayTitle(it.title) }
        )
        val futureBdays = partitioned.upcomingFutureItems.count {
            DailyBriefFormatter.isBirthdayTitle(it.title)
        }
        DailyBriefFormatter.sanitizeTodayBriefText(
            rawText = rawDisplayedBriefSummary,
            phase = phaseState.phase,
            hourOfDay = cal.get(Calendar.HOUR_OF_DAY),
            upcomingFutureBirthdayCount = futureBdays,
            todayBirthdayCount = todayBdays
        )
    }

    // Refresh engine state from disk once on mount and kick off warm-up if installed & idle
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            val installed = LlmEngine.refreshEngineStateFromDisk(context)
            if (installed &&
                LlmEngine.engineState.value == ModelEngineState.WARMING_UP &&
                !LlmEngine.isWarmUpActive()
            ) {
                LlmEngine.warmUpIfIdle(
                    context = context,
                    chatModelName = VaultStorageManager.selectedChatModelName.value
                        ?: com.example.mark2.core.MarkConfig.DEFAULT_CHAT_MODEL
                )
            }
        }
    }

    // Debounced AI upgrade: when engineState becomes READY and stateHash changed, upgrade smoothly.
    // Checking off 5 tasks rapidly cancels prior coroutines during the 2.5s debounce window.
    LaunchedEffect(
        dailyBriefSnapshot.stateHash,
        engineState,
        manualRefreshNonce,
        workspaceReloadEpoch
    ) {
        if (engineState != ModelEngineState.READY) {
            isSynthesizingBrief = false
            return@LaunchedEffect
        }
        val isManual = manualRefreshNonce > 0
        val alreadyFresh = cachedAiBrief?.let {
            it.dateIso == todayDateStr && it.stateHash == dailyBriefSnapshot.stateHash && it.summary.isNotBlank()
        } == true
        if (!isManual && alreadyFresh) return@LaunchedEffect
        if (!isManual && dailyBriefSnapshot.isBrandNewEmptyUser) return@LaunchedEffect

        if (!isManual) {
            delay(DailyBriefEngine.AI_UPGRADE_DEBOUNCE_MS)
        }
        isSynthesizingBrief = true
        try {
            val synthesized = runCatching { planner.generateTodayBriefing() }.getOrDefault("")
            val cleaned = synthesized.trim()
            if (cleaned.isNotBlank() && !isRawOfflineModelMessage(cleaned)) {
                val updatedCache = CachedAiDailyBrief(
                    dateIso = todayDateStr,
                    stateHash = dailyBriefSnapshot.stateHash,
                    summary = cleaned,
                    generatedAtMs = System.currentTimeMillis()
                )
                withContext(Dispatchers.IO) {
                    DailyBriefEngine.saveCachedAiBrief(updatedCache)
                }
                cachedAiBrief = updatedCache
            }
        } finally {
            isSynthesizingBrief = false
        }
    }

    LaunchedEffect(
        todayDateStr,
        future7Events.size,
        upcomingRadarNext7.size,
        upcomingTrackersNext7.size,
        upcomingTasksNext7.size,
        engineState,
        workspaceReloadEpoch
    ) {
        val weekKey = "$todayDateStr|${future7Events.size}|${upcomingRadarNext7.size}|${upcomingTrackersNext7.size}|${upcomingTasksNext7.size}|$engineState"
        if (lastWeekStateKey != weekKey) {
            lastWeekStateKey = weekKey
            if (engineState == ModelEngineState.READY) {
                weekAheadSummary = runCatching { planner.generateWeekAheadSummary() }
                    .getOrDefault("")
            } else {
                weekAheadSummary = ""
            }
        }
    }

    val eyebrowText = if (phaseState.isSpilloverFromYesterday) {
        "${phaseState.phaseBadgeLabel} · ${phaseState.logicalDayShort.uppercase(Locale.US)} SPILLOVER"
    } else {
        "${phaseState.phaseBadgeLabel} · ${todayShortStr.uppercase(Locale.US)}, $todayMonthShort ${todayLocalDate.dayOfMonth}"
    }
    val eyebrowColor = when {
        phaseState.isSpilloverFromYesterday -> colors.accentViolet
        phaseState.phase == DayPhase.PRE_SHIFT_RAMP -> colors.accentAmber
        isTodayOffDay -> colors.accentEmerald
        else -> if (colors.isDark) colors.accentCyan else colors.accentTelemetry
    }
    val pillText = when {
        phaseState.isSpilloverFromYesterday -> "${phaseState.activeShiftText} (${phaseState.logicalDayShort})"
        isTodayOffDay && isTodayOverride -> "Open Day (Updated)"
        isTodayOffDay -> "Open Day"
        isTodayOverride -> "Updated: $todaySchedule"
        else -> todaySchedule
    }
    val pillAccent = when {
        phaseState.isSpilloverFromYesterday -> colors.accentViolet
        isTodayOverride -> colors.accentAmber
        isTodayOffDay -> colors.accentEmerald
        else -> if (colors.isDark) colors.accentViolet else colors.accentPrimary
    }

    val resolvedWeekSummary = remember(
        weekAheadSummary,
        future7Events.size,
        upcomingRadarNext7.size,
        upcomingTrackersNext7.size,
        upcomingTasksNext7.size,
        nextHighlightLabel
    ) {
        sanitizeWeekAheadSummary(
            raw = weekAheadSummary,
            upcomingEventCount = future7Events.size,
            upcomingMilestoneCount = upcomingRadarNext7.size + upcomingTrackersNext7.size,
            upcomingTaskCount = upcomingTasksNext7.size,
            nextHighlightLabel = nextHighlightLabel
        )
    }

    val allUpcomingEventsForPopup = remember(next7EventsByDate, todayLocalDate, is24Hour) {
        selectTopNextEvents(
            todayDate = todayLocalDate,
            nowMinutesOfDay = 0,
            eventsByDate = next7EventsByDate,
            is24Hour = is24Hour,
            maxItems = 20,
            horizonDays = 7
        )
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Minimalist front page: Greeting + AI Brief + Top Next Events, with open breathing room below
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .then(
                        if (hazeState != null) {
                            Modifier.hazeSource(
                                state = hazeState,
                                zIndex = MarkHazeLayers.SCROLL_CONTENT_Z,
                                key = "today_scroll"
                            )
                        } else {
                            Modifier
                        }
                    )
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // --- CARD 1: GREETING CARD + AI-GENERATED DAILY BRIEF ---
                MarkGlassCard(
                    cornerRadius = 22.dp,
                    contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = eyebrowText,
                                color = eyebrowColor,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.0.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(end = 8.dp)
                            )

                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                if (!isTodayOffDay || isTodayOverride) {
                                    Surface(
                                        color = pillAccent.copy(alpha = if (colors.isDark) 0.20f else 0.12f),
                                        shape = RoundedCornerShape(50),
                                        border = BorderStroke(
                                            1.dp,
                                            pillAccent.copy(alpha = if (colors.isDark) 0.62f else 0.38f)
                                        )
                                    ) {
                                        Text(
                                            text = pillText,
                                            color = if (colors.isDark) colors.inkPrimary else pillAccent,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }

                                Box {
                                    Surface(
                                        color = colors.glassRow,
                                        shape = CircleShape,
                                        border = BorderStroke(
                                            1.dp,
                                            if (isGroceryRunToggled) colors.accentEmerald else colors.borderSubtle
                                        ),
                                        modifier = Modifier
                                            .size(28.dp)
                                            .tactilePressScale()
                                            .clickable { showOverflowMenu = true }
                                    ) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Text(
                                                text = "⋯",
                                                color = if (isGroceryRunToggled) colors.accentEmerald else colors.inkPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    DropdownMenu(
                                        expanded = showOverflowMenu,
                                        onDismissRequest = { showOverflowMenu = false }
                                    ) {
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = MarkIcons.Plus,
                                                    contentDescription = null,
                                                    tint = MarkBrandPalette.BrandOrange,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            text = {
                                                Text(
                                                    text = "Add a Habit",
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            },
                                            onClick = {
                                                showOverflowMenu = false
                                                editingHabit = null
                                                showHabitScheduleDialog = true
                                            }
                                        )
                                        DropdownMenuItem(
                                            leadingIcon = {
                                                Icon(
                                                    imageVector = Icons.Rounded.ShoppingCart,
                                                    contentDescription = null,
                                                    tint = if (isGroceryRunToggled) colors.accentEmerald else colors.inkPrimary,
                                                    modifier = Modifier.size(16.dp)
                                                )
                                            },
                                            text = {
                                                Text(
                                                    text = if (isGroceryRunToggled) "Grocery Run Today (On)" else "Grocery Run Today (Off)",
                                                    fontWeight = FontWeight.SemiBold
                                                )
                                            },
                                            onClick = {
                                                repository.setGroceryRunToday(todayDateStr, !isGroceryRunToggled)
                                                showOverflowMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            text = greeting,
                            color = colors.inkPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 2,
                            lineHeight = 30.sp,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(
                                    interactionSource = remember { MutableInteractionSource() },
                                    indication = null
                                ) {
                                    if (greetingPool.size > 1) {
                                        greetingCycleOffset = (greetingCycleOffset + 1) % greetingPool.size
                                    }
                                }
                        )

                        HorizontalDivider(
                            color = colors.borderSubtle.copy(alpha = 0.55f),
                            thickness = 0.75.dp
                        )

                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    MarkGlyphIcon(
                                        tint = MarkBrandPalette.BrandOrange,
                                        modifier = Modifier.size(13.dp)
                                    )
                                    Text(
                                        text = "DAILY BRIEF",
                                        color = colors.accentPrimary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 1.0.sp
                                    )
                                }

                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier
                                        .tactilePressScale(enabled = !isSynthesizingBrief)
                                        .clickable(enabled = !isSynthesizingBrief) {
                                            when (engineState) {
                                                ModelEngineState.READY -> manualRefreshNonce += 1
                                                ModelEngineState.NO_MODEL_INSTALLED -> onOpenMarksBrain()
                                                ModelEngineState.WARMING_UP -> {
                                                    cachedAiBrief = DailyBriefEngine.loadCachedAiBrief()
                                                }
                                                ModelEngineState.ERROR -> {
                                                    scope.launch(Dispatchers.IO) {
                                                        LlmEngine.retryLoadModels(context)
                                                    }
                                                }
                                            }
                                        }
                                ) {
                                    Text(
                                        text = if (isSynthesizingBrief) "Refreshing…" else "↻ Refresh",
                                        color = colors.inkSecondary,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    )
                                }
                            }

                            if (dailyBriefSnapshot.priorityPills.isNotEmpty()) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    dailyBriefSnapshot.priorityPills.forEach { pill ->
                                        val pillColor = when (pill.kind) {
                                            DailyBriefPillKind.URGENT_TASK -> MarkBrandPalette.BrandOrange
                                            DailyBriefPillKind.EVENT -> colors.accentAmber
                                            DailyBriefPillKind.TASK -> colors.accentPrimary
                                            DailyBriefPillKind.CHORE -> colors.accentEmerald
                                        }
                                        Surface(
                                            color = pillColor.copy(alpha = if (colors.isDark) 0.18f else 0.11f),
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(1.dp, pillColor.copy(alpha = 0.42f))
                                        ) {
                                            Text(
                                                text = pill.label,
                                                color = if (colors.isDark) colors.inkPrimary else pillColor,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            AnimatedContent(
                                targetState = displayedBriefSummary,
                                transitionSpec = {
                                    if (reducedMotion) {
                                        fadeIn(tween(1)) togetherWith fadeOut(tween(1))
                                    } else {
                                        fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) togetherWith
                                            fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing))
                                    }
                                },
                                label = "daily_brief_summary"
                            ) { summaryText ->
                                Text(
                                    text = summaryText,
                                    color = colors.inkSecondary,
                                    fontSize = 13.5.sp,
                                    lineHeight = 19.5.sp
                                )
                            }

                            val statusBanner = LlmEngine.statusBannerLabel(engineState)
                            if (statusBanner != null) {
                                when (engineState) {
                                    ModelEngineState.NO_MODEL_INSTALLED -> {
                                        Surface(
                                            color = colors.glassRow,
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.45f)),
                                            modifier = Modifier
                                                .tactilePressScale()
                                                .clickable { onOpenMarksBrain() }
                                        ) {
                                            Text(
                                                text = statusBanner,
                                                color = colors.accentAmber,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                    ModelEngineState.WARMING_UP -> {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                            modifier = Modifier
                                                .clickable { onOpenMarksBrain() }
                                                .padding(top = 2.dp)
                                        ) {
                                            CircularProgressIndicator(
                                                strokeWidth = 1.6.dp,
                                                color = colors.accentCyan,
                                                modifier = Modifier.size(12.dp)
                                            )
                                            Text(
                                                text = statusBanner,
                                                color = colors.inkMuted,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                    ModelEngineState.ERROR -> {
                                        Surface(
                                            color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.55f)),
                                            modifier = Modifier
                                                .tactilePressScale()
                                                .clickable {
                                                    scope.launch(Dispatchers.IO) {
                                                        LlmEngine.retryLoadModels(context)
                                                    }
                                                }
                                        ) {
                                            Text(
                                                text = engineErrorMessage?.takeIf { it.isNotBlank() }?.let { "Couldn't wake up · Retry" }
                                                    ?: statusBanner,
                                                color = colors.accentCoral,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                    ModelEngineState.READY -> Unit
                                }
                            }
                        }
                    }
                }

                // --- CARD 2: TOP NEXT EVENTS ---
                MarkGlassCard(
                    cornerRadius = 18.dp,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 13.dp),
                    onClick = { showSchedulePopup = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "UP NEXT",
                                color = colors.accentAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.0.sp
                            )
                            Surface(
                                color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.38f))
                            ) {
                                Text(
                                    text = "Schedule ↗",
                                    color = colors.accentAmber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (upcomingNextEvents.isEmpty()) {
                            Text(
                                text = "No upcoming events on your calendar.",
                                color = colors.inkSecondary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                upcomingNextEvents.forEachIndexed { idx, item ->
                                    val matchedRadar = horizonRadar.firstOrNull { r ->
                                        r.dateIso == item.event.date &&
                                            r.title.equals(item.event.title, ignoreCase = true)
                                    }
                                    NextEventCompactRow(
                                        item = item,
                                        radarItem = matchedRadar,
                                        onTierChange = { rId, newTier ->
                                            repository.setHorizonItemTier(rId, newTier)
                                        }
                                    )
                                    if (idx < upcomingNextEvents.lastIndex) {
                                        HorizontalDivider(
                                            color = colors.borderSubtle.copy(alpha = 0.42f),
                                            thickness = 0.6.dp
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            // --- BOTTOM PINNED BAR: LOOKING AHEAD AT THE WEEK ---
            MarkGlassCard(
                cornerRadius = 18.dp,
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                onClick = onStepInsideWeek,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.DateRange,
                                contentDescription = null,
                                tint = MarkBrandPalette.BrandOrange,
                                modifier = Modifier.size(13.dp)
                            )
                            Text(
                                text = "Looking ahead at the week",
                                color = colors.inkPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = "Week ↗",
                            color = if (colors.isDark) colors.accentCyan else colors.accentPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }

                    Text(
                        text = resolvedWeekSummary,
                        color = colors.inkSecondary,
                        fontSize = 12.sp,
                        lineHeight = 16.5.sp,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (showHabitScheduleDialog) {
            HabitScheduleDialog(
                existingHabit = editingHabit,
                onDismiss = {
                    showHabitScheduleDialog = false
                    editingHabit = null
                },
                onSave = { name, target, reminderTime ->
                    val currentEditing = editingHabit
                    if (currentEditing == null) {
                        repository.addHabit(
                            name = name,
                            target = target,
                            reminderTime = reminderTime
                        )
                    } else {
                        repository.updateHabitSchedule(
                            originalName = currentEditing.name,
                            newName = name,
                            target = target,
                            reminderTime = reminderTime
                        )
                    }
                    showHabitScheduleDialog = false
                    editingHabit = null
                }
            )
        }

        // --- FROSTED SCHEDULE POPUP OVERLAY ---
        AnimatedVisibility(
            visible = showSchedulePopup,
            enter = fadeIn(
                tween(
                    MarkMotionTokens.resolveTransitionDurationMs(MarkMotionTokens.ENTER_MS, reducedMotion),
                    easing = FastOutSlowInEasing
                )
            ),
            exit = fadeOut(
                tween(
                    MarkMotionTokens.resolveTransitionDurationMs(MarkMotionTokens.EXIT_MS, reducedMotion),
                    easing = FastOutSlowInEasing
                )
            ),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { showSchedulePopup = false },
                contentAlignment = Alignment.Center
            ) {
                AnimatedVisibility(
                    visible = showSchedulePopup,
                    enter = fadeIn(
                        tween(
                            MarkMotionTokens.resolveTransitionDurationMs(MarkMotionTokens.ENTER_MS, reducedMotion),
                            easing = FastOutSlowInEasing
                        )
                    ) + scaleIn(
                        initialScale = if (reducedMotion) 1f else 0.94f,
                        animationSpec = tween(
                            MarkMotionTokens.resolveTransitionDurationMs(MarkMotionTokens.ENTER_MS, reducedMotion),
                            easing = FastOutSlowInEasing
                        )
                    ),
                    exit = fadeOut(
                        tween(
                            MarkMotionTokens.resolveTransitionDurationMs(MarkMotionTokens.EXIT_MS, reducedMotion),
                            easing = FastOutSlowInEasing
                        )
                    ) + scaleOut(
                        targetScale = if (reducedMotion) 1f else 0.94f,
                        animationSpec = tween(
                            MarkMotionTokens.resolveTransitionDurationMs(MarkMotionTokens.EXIT_MS, reducedMotion),
                            easing = FastOutSlowInEasing
                        )
                    )
                ) {
                    Surface(
                        color = Color.Transparent,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 22.dp)
                            .heightIn(max = 540.dp)
                            .markBlur(
                                tintColor = colors.modalBg,
                                blurRadiusDp = 26.dp,
                                tintAlpha = if (colors.isDark) 0.78f else 0.88f,
                                cornerRadius = 22.dp
                            )
                            .markMeniscusBorder(shape = RoundedCornerShape(22.dp))
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) { /* absorb clicks inside modal */ }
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
                                    text = "SCHEDULE · NEXT 7 DAYS",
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
                                        .clickable { showSchedulePopup = false }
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

                            HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .weight(1f, fill = false)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Surface(
                                    color = pillAccent.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                                    shape = RoundedCornerShape(12.dp),
                                    border = BorderStroke(1.dp, pillAccent.copy(alpha = 0.45f)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Text(
                                        text = pillText,
                                        color = colors.inkPrimary,
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                }

                                if (allUpcomingEventsForPopup.isEmpty()) {
                                    Text(
                                        text = "No calendar events scheduled over the next 7 days.",
                                        color = colors.inkSecondary,
                                        fontSize = 13.sp
                                    )
                                } else {
                                    allUpcomingEventsForPopup.forEach { item ->
                                        val matchedRadar = horizonRadar.firstOrNull { r ->
                                            r.dateIso == item.event.date &&
                                                r.title.equals(item.event.title, ignoreCase = true)
                                        }
                                        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                            Text(
                                                text = item.dayLabel.uppercase(Locale.US),
                                                color = if (item.isToday) colors.accentAmber else colors.inkMuted,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                letterSpacing = 0.8.sp
                                            )
                                            FrostedCalendarEventRow(
                                                event = item.event,
                                                radarItem = matchedRadar,
                                                onTierChange = { rId, newTier ->
                                                    repository.setHorizonItemTier(rId, newTier)
                                                }
                                            )
                                        }
                                    }
                                }
                            }

                            MarkTactileButton(
                                onClick = {
                                    showSchedulePopup = false
                                    onStepInsideWeek()
                                },
                                variant = MarkTactileButtonVariant.SECONDARY,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = "Open Week Ahead ↗",
                                    color = if (colors.isDark) colors.accentCyan else colors.accentPrimary,
                                    fontSize = 12.sp,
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

@Composable
private fun NextEventCompactRow(
    item: NextEventPreviewItem,
    radarItem: HorizonRadarItem? = null,
    onTierChange: ((String, String) -> Unit)? = null
) {
    val colors = LocalMarkColors.current
    val accent = if (item.isToday) colors.accentAmber else if (colors.isDark) colors.accentCyan else colors.accentTelemetry
    val subtitle = listOfNotNull(
        item.event.location.takeIf { it.isNotBlank() },
        item.event.calendarName.takeIf { it.isNotBlank() }
    ).joinToString(" · ")

    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .width(3.dp)
                .height(28.dp)
                .background(accent, RoundedCornerShape(50))
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            Text(
                text = item.event.title,
                color = colors.inkPrimary,
                fontSize = 13.5.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = colors.inkMuted,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
                if (radarItem != null) {
                    HorizonTierChip(
                        tier = radarItem.tier,
                        onSelectTier = if (onTierChange != null) {
                            { newTier -> onTierChange(radarItem.id, newTier) }
                        } else null
                    )
                }
            }
        }
        Column(
            horizontalAlignment = Alignment.End,
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = item.timeLabel,
                color = accent,
                fontSize = 11.5.sp,
                fontWeight = FontWeight.ExtraBold,
                maxLines = 1
            )
            Text(
                text = item.dayLabel,
                color = colors.inkMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }
    }
}

@Composable
internal fun HorizonTierChip(
    tier: String,
    onSelectTier: ((String) -> Unit)? = null
) {
    val colors = LocalMarkColors.current
    val normalized = HorizonRadarItem.normalizeTier(tier)
    val label = HorizonRadarItem.plainEnglishTierLabel(normalized)
    val tierColor = when (normalized) {
        HorizonRadarItem.TIER_EARLY_HEADS_UP -> colors.accentCoral
        HorizonRadarItem.TIER_NEEDS_PREP -> colors.accentAmber
        else -> colors.accentViolet
    }
    var menuExpanded by remember(normalized) { mutableStateOf(false) }

    Box {
        Surface(
            color = tierColor.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
            shape = RoundedCornerShape(50),
            border = BorderStroke(0.9.dp, tierColor.copy(alpha = 0.55f)),
            modifier = if (onSelectTier != null) {
                Modifier
                    .tactilePressScale()
                    .clickable { menuExpanded = true }
            } else {
                Modifier
            }
        ) {
            Text(
                text = if (onSelectTier != null) "$label ▾" else label,
                color = tierColor,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
            )
        }
        if (onSelectTier != null) {
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                HorizonRadarItem.ALL_TIERS.forEach { option ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(
                                    text = HorizonRadarItem.plainEnglishTierLabel(option),
                                    fontWeight = if (option == normalized) FontWeight.Bold else FontWeight.Normal,
                                    fontSize = 13.sp
                                )
                                Text(
                                    text = HorizonRadarItem.tierDescription(option),
                                    color = colors.inkMuted,
                                    fontSize = 10.5.sp
                                )
                            }
                        },
                        onClick = {
                            menuExpanded = false
                            onSelectTier(option)
                        }
                    )
                }
            }
        }
    }
}

@Composable
internal fun HorizonRadarPopupRow(
    item: HorizonRadarItem,
    onTierChange: ((String) -> Unit)? = null
) {
    val colors = LocalMarkColors.current
    val normalizedTier = HorizonRadarItem.normalizeTier(item.tier)
    val tierColor = when (normalizedTier) {
        HorizonRadarItem.TIER_EARLY_HEADS_UP -> colors.accentCoral
        HorizonRadarItem.TIER_NEEDS_PREP -> colors.accentAmber
        else -> colors.accentViolet
    }
    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, tierColor.copy(alpha = 0.42f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(
                    text = item.title,
                    color = colors.inkPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HorizonTierChip(
                        tier = normalizedTier,
                        onSelectTier = onTierChange
                    )
                    Text(
                        text = listOfNotNull(
                            item.dateIso.takeIf { it.isNotBlank() },
                            item.note.takeIf { it.isNotBlank() }
                        ).joinToString(" • "),
                        color = colors.inkSecondary,
                        fontSize = 10.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }
            Surface(
                color = tierColor.copy(alpha = 0.16f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, tierColor)
            ) {
                Text(
                    text = if (item.daysOut == 0) "Today" else "${item.daysOut}d",
                    color = tierColor,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                )
            }
        }
    }
}

@Composable
private fun FrostedCalendarEventRow(
    event: CalendarEventItem,
    radarItem: HorizonRadarItem? = null,
    onTierChange: ((String, String) -> Unit)? = null
) {
    val colors = LocalMarkColors.current
    val timeLabel = when {
        event.allDay || event.startTime.equals("All-day", ignoreCase = true) -> "All-day"
        event.endTime.isNotBlank() -> "${event.startTime} – ${event.endTime}"
        else -> event.startTime.ifBlank { "All-day" }
    }
    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = if (colors.isDark) 0.45f else 0.35f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = event.title,
                    color = colors.inkPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    val subtitle = listOfNotNull(
                        event.location.takeIf { it.isNotBlank() },
                        event.calendarName.takeIf { it.isNotBlank() }
                    ).joinToString("  •  ")
                    if (subtitle.isNotBlank()) {
                        Text(
                            text = subtitle,
                            color = colors.inkSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false)
                        )
                    }
                    if (radarItem != null) {
                        HorizonTierChip(
                            tier = radarItem.tier,
                            onSelectTier = if (onTierChange != null) {
                                { newTier -> onTierChange(radarItem.id, newTier) }
                            } else null
                        )
                    }
                }
            }
            Text(
                text = timeLabel,
                color = colors.accentAmber,
                fontSize = 11.sp,
                fontWeight = FontWeight.ExtraBold
            )
        }
    }
}

// =========================================================================
// WEEK AHEAD REWORK: COMPACT "DAY OF" HABIT TICKER & WEEKEND ACTION CARD
// =========================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DayOfHabitTickerCard(
    habits: List<HabitItem>,
    todayShort: String,
    onToggleToday: (String) -> Unit,
    onAddHabit: () -> Unit,
    onOpenWellness: (() -> Unit)? = null
) {
    val colors = LocalMarkColors.current
    val doneTodayCount = habits.count { h -> h.daysLogged.any { it.equals(todayShort, ignoreCase = true) } }

    MarkGlassCard(
        cornerRadius = 16.dp,
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                ) {
                    Text(
                        text = "HABITS · ${todayShort.uppercase(Locale.US)}",
                        color = colors.accentPrimary,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.9.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (habits.isNotEmpty()) {
                        Surface(
                            color = colors.accentPrimary.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentPrimary.copy(alpha = 0.42f))
                        ) {
                            Text(
                                text = "$doneTodayCount/${habits.size}",
                                color = colors.accentPrimary,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                            )
                        }
                    }
                }

                if (onOpenWellness != null) {
                    Text(
                        text = "7-day ↗",
                        color = colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier
                            .clickable { onOpenWellness() }
                            .padding(horizontal = 4.dp, vertical = 2.dp)
                    )
                }
            }

            if (habits.isEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "No habits tracked yet.",
                        color = colors.inkMuted,
                        fontSize = 12.sp
                    )
                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onAddHabit() }
                    ) {
                        Text(
                            text = "+ Add Habit",
                            color = colors.inkPrimary,
                            fontSize = 10.5.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                    verticalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    habits.forEach { habit ->
                        val isDoneToday = habit.daysLogged.any { it.equals(todayShort, ignoreCase = true) }
                        val displayName = normalizeHabitName(habit.name)
                        Surface(
                            color = if (isDoneToday) colors.accentPrimary.copy(alpha = if (colors.isDark) 0.24f else 0.14f)
                            else colors.glassRow,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(
                                1.dp,
                                if (isDoneToday) colors.accentPrimary else colors.borderSubtle
                            ),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { onToggleToday(habit.name) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Surface(
                                    color = if (isDoneToday) colors.accentPrimary else Color.Transparent,
                                    shape = CircleShape,
                                    border = BorderStroke(
                                        1.2.dp,
                                        if (isDoneToday) colors.accentPrimary else colors.borderStrong
                                    ),
                                    modifier = Modifier.size(14.dp)
                                ) {
                                    if (isDoneToday) {
                                        Box(contentAlignment = Alignment.Center) {
                                            Icon(
                                                imageVector = MarkIcons.Check,
                                                contentDescription = null,
                                                tint = colors.heroInk,
                                                modifier = Modifier.size(9.dp)
                                            )
                                        }
                                    }
                                }
                                Text(
                                    text = displayName,
                                    color = if (isDoneToday) colors.inkPrimary else colors.inkSecondary,
                                    fontSize = 11.5.sp,
                                    fontWeight = if (isDoneToday) FontWeight.Bold else FontWeight.SemiBold,
                                    maxLines = 1
                                )
                                Text(
                                    text = "${habit.daysLogged.size}/${habit.target}",
                                    color = colors.inkMuted,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.SemiBold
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
fun CompactWeekendActionCard(
    plan: Planner.WeekendActionPlan,
    onToggleChore: (ChoreItem) -> Unit,
    onChoreChangeDay: (ChoreItem, String) -> Unit,
    onOpenGroceryLists: () -> Unit,
    onOpenChoresInLibrary: () -> Unit,
    onOpenDeskProject: ((String) -> Unit)? = null,
    onSqueezeOptionSelected: ((String) -> Unit)? = null
) {
    val colors = LocalMarkColors.current
    var choresExpanded by remember { mutableStateOf(false) }
    var useAlternativeProject by remember(plan.topProjectPush?.projectId, plan.tradeOffChoice?.alternative?.projectId) {
        mutableStateOf(false)
    }

    val offDaysTitle = if (plan.offDaySlots.isEmpty()) "Tight Week" else plan.offDaySlots.joinToString(" / ") { it.dayShort }
    val offDayShorts = plan.offDaySlots.map { it.dayShort }
    val chosenProject = if (useAlternativeProject && plan.tradeOffChoice != null) {
        plan.tradeOffChoice.alternative
    } else {
        plan.topProjectPush
    }

    MarkGlassCard(
        cornerRadius = 18.dp,
        accentBorderColor = if (plan.squeezePrompt != null) colors.accentAmber.copy(alpha = 0.55f) else colors.accentCyan.copy(alpha = 0.42f),
        contentPadding = PaddingValues(14.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = MarkIcons.Spark,
                        contentDescription = null,
                        tint = if (plan.squeezePrompt != null) colors.accentAmber else colors.accentCyan,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        text = "OFF-DAY PLAN · $offDaysTitle",
                        color = if (plan.squeezePrompt != null) colors.accentAmber else colors.accentCyan,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.9.sp
                    )
                }
                Surface(
                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.42f))
                ) {
                    Text(
                        text = "${com.example.mark2.data.EffortWeightCodec.formatCompactNumber(plan.remainingBandwidthDecimal)} pts open",
                        color = colors.accentCyan,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }

            // 0 / 1 off-day squeeze prompt from Mark
            plan.squeezePrompt?.let { squeeze ->
                Surface(
                    color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.15f else 0.10f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.48f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = squeeze.headline,
                            color = colors.inkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = squeeze.message,
                            color = colors.inkSecondary,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            squeeze.options.forEach { option ->
                                Surface(
                                    color = colors.glassCardElevated,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.50f)),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable(enabled = onSqueezeOptionSelected != null) {
                                            onSqueezeOptionSelected?.invoke(option)
                                        }
                                ) {
                                    Text(
                                        text = option,
                                        color = colors.inkPrimary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Slim bandwidth split bar (supports 1, 2, or 3+ off days)
            if (plan.offDaySlots.isNotEmpty()) {
                val useRow = plan.offDaySlots.size <= 3
                val renderSlot: @Composable (Planner.OffDayBandwidthSlot, Modifier) -> Unit = { slot, slotMod ->
                    val shortFocus = when {
                        slot.focusLabel.contains("Errands", ignoreCase = true) -> "Errands"
                        slot.focusLabel.contains("Project", ignoreCase = true) -> "Projects"
                        slot.focusLabel.contains("Single", ignoreCase = true) -> "All-in-One"
                        else -> "At Home"
                    }
                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = slotMod
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = "${slot.dayShort} · $shortFocus",
                                color = colors.inkPrimary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Text(
                                text = "${com.example.mark2.data.EffortWeightCodec.formatCompactNumber(slot.committedLoadDecimal)}/${slot.capacity} load",
                                color = colors.inkMuted,
                                fontSize = 9.5.sp
                            )
                        }
                    }
                }
                if (useRow) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        plan.offDaySlots.forEach { slot ->
                            renderSlot(slot, Modifier.weight(1f))
                        }
                    }
                } else {
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        plan.offDaySlots.forEach { slot ->
                            renderSlot(slot, Modifier)
                        }
                    }
                }
            }

            // Row 1: Chores summary (expandable inline)
            Surface(
                color = colors.glassRow,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.borderSubtle),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { choresExpanded = !choresExpanded }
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
                            text = if (plan.dueChores.isEmpty()) "No chores due" else "${plan.dueChores.size} chores",
                            color = colors.inkPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = if (choresExpanded) "⌃" else "⌄",
                            color = colors.inkSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }

                    AnimatedVisibility(
                        visible = choresExpanded,
                        enter = expandVertically(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) + fadeIn(),
                        exit = shrinkVertically(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) + fadeOut()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            if (plan.dueChores.isEmpty()) {
                                Text(
                                    text = "All recurring chores are caught up for now.",
                                    color = colors.inkMuted,
                                    fontSize = 11.sp
                                )
                            } else {
                                plan.dueChores.forEach { chore ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable { onToggleChore(chore) }
                                        ) {
                                            Surface(
                                                color = Color.Transparent,
                                                shape = CircleShape,
                                                border = BorderStroke(1.3.dp, colors.borderStrong),
                                                modifier = Modifier.size(16.dp)
                                            ) {}
                                            Column {
                                                Text(
                                                    text = chore.title,
                                                    color = colors.inkPrimary,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                val weightSummary = com.example.mark2.data.EffortWeightCodec.formatWeightWithTime(chore.resolvedWeightValue())
                                                Text(
                                                    text = "${if (chore.isOutOfHouse()) "Errand" else "At Home"} · ${if (chore.weightConfirmed) weightSummary else "Est. $weightSummary"}",
                                                    color = colors.inkMuted,
                                                    fontSize = 9.5.sp
                                                )
                                            }
                                        }
                                        if (offDayShorts.isNotEmpty()) {
                                            Surface(
                                                color = colors.glassInput,
                                                shape = RoundedCornerShape(6.dp),
                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier.clickable {
                                                    val idx = offDayShorts.indexOfFirst {
                                                        it.equals(chore.assignedDay, ignoreCase = true)
                                                    }.takeIf { it >= 0 } ?: 0
                                                    val nextDay = offDayShorts[(idx + 1) % offDayShorts.size]
                                                    onChoreChangeDay(chore, nextDay)
                                                }
                                            ) {
                                                Text(
                                                    text = "${chore.assignedDay.ifBlank { offDayShorts.first() }} ▾",
                                                    color = colors.inkSecondary,
                                                    fontSize = 10.sp,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Text(
                                text = "Edit chores in Library →",
                                color = colors.accentCyan,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .clickable { onOpenChoresInLibrary() }
                                    .padding(top = 2.dp)
                            )
                        }
                    }
                }
            }

            // Row 2: Top Bandwidth-Matched Project Push (+ concise Trade-Off toggle)
            Surface(
                color = colors.glassRow,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(
                    1.dp,
                    if (chosenProject?.isFinishLine == true) MarkBrandPalette.BrandOrange.copy(alpha = 0.50f)
                    else colors.borderSubtle
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (chosenProject != null && onOpenDeskProject != null) {
                            Modifier.clickable { onOpenDeskProject(chosenProject.projectId) }
                        } else Modifier
                    )
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 9.dp),
                    verticalArrangement = Arrangement.spacedBy(5.dp)
                ) {
                    if (chosenProject != null) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = chosenProject.title,
                                color = colors.inkPrimary,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f).padding(end = 6.dp)
                            )
                            Surface(
                                color = if (chosenProject.isFinishLine) MarkBrandPalette.BrandOrange.copy(alpha = 0.18f)
                                else colors.accentViolet.copy(alpha = 0.18f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(
                                    1.dp,
                                    if (chosenProject.isFinishLine) MarkBrandPalette.BrandOrange.copy(alpha = 0.50f)
                                    else colors.accentViolet.copy(alpha = 0.45f)
                                )
                            ) {
                                Text(
                                    text = if (chosenProject.isFinishLine) "Final Step ★" else "${com.example.mark2.data.EffortWeightCodec.formatCompactNumber(chosenProject.effortCostDecimal)} pts",
                                    color = if (chosenProject.isFinishLine) MarkBrandPalette.BrandOrange else colors.accentViolet,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                        }
                        if (chosenProject.nextStep.isNotBlank()) {
                            Text(
                                text = "Next: ${chosenProject.nextStep}",
                                color = colors.inkSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text(
                            text = chosenProject.fitReason,
                            color = colors.inkMuted,
                            fontSize = 9.5.sp
                        )

                        plan.tradeOffChoice?.let { tradeOff ->
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(top = 2.dp)
                            ) {
                                val primarySelected = !useAlternativeProject
                                Surface(
                                    color = if (primarySelected) colors.activePillBg else colors.glassInput,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.clickable { useAlternativeProject = false }
                                ) {
                                    Text(
                                        text = if (tradeOff.primary.isFinishLine) "Finish ${tradeOff.primary.title}" else tradeOff.primary.title,
                                        color = if (primarySelected) colors.activePillInk else colors.inkSecondary,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                                Surface(
                                    color = if (!primarySelected) colors.activePillBg else colors.glassInput,
                                    shape = RoundedCornerShape(50),
                                    modifier = Modifier.clickable { useAlternativeProject = true }
                                ) {
                                    Text(
                                        text = "Swap: ${tradeOff.alternative.title}",
                                        color = if (!primarySelected) colors.activePillInk else colors.inkSecondary,
                                        fontSize = 9.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                        }
                    } else {
                        Text(
                            text = if (plan.rankedProjects.isEmpty()) {
                                "No active Desk project yet — add one to match open off-day bandwidth."
                            } else {
                                "Your free time is full — keep things light."
                            },
                            color = colors.inkMuted,
                            fontSize = 11.5.sp
                        )
                    }
                }
            }

            // Row 3: Grocery Run (taps into Library -> Lists with Groceries expanded)
            Surface(
                color = colors.glassRow,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.35f)),
                modifier = Modifier
                    .fillMaxWidth()
                    .tactilePressScale()
                    .clickable { onOpenGroceryLists() }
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
                        Icon(
                            imageVector = Icons.Rounded.ShoppingCart,
                            contentDescription = null,
                            tint = colors.accentEmerald,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = "Grocery run",
                            color = colors.inkPrimary,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Text(
                        text = if (plan.openGroceryCount > 0) "${plan.openGroceryCount} open ↗" else "Open list ↗",
                        color = colors.accentEmerald,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }
    }
}

