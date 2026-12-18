package com.example.mark2.ui.dashboard

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.HabitItem
import com.example.mark2.data.HorizonRadarItem
import com.example.mark2.data.MarkdownListItem
import com.example.mark2.data.PersistentTrackerItem
import com.example.mark2.data.PrepArtifact
import com.example.mark2.data.StoreGroupedGroceryItem
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.BoardLiveSignals
import com.example.mark2.domain.CaptureRouter
import com.example.mark2.domain.DayPhase
import com.example.mark2.domain.MarkStation
import com.example.mark2.domain.Planner
import com.example.mark2.domain.RelevanceScorer
import com.example.mark2.domain.RelevanceStateData
import com.example.mark2.domain.SchedulePhaseResolver
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.domain.TemporalCompass
import com.example.mark2.domain.TodayCardId
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.util.*

private enum class TodayBentoPopup {
    SCHEDULE,
    ACTIONS,
    RADAR,
    MEALS,
    GROCERIES,
    COUNTDOWNS
}

private val GROCERY_DAY_KEYWORDS = Regex(
    """\b(grocer\w*|shopping|market|trader\s*joe'?s?|whole\s*foods|costco|99\s*ranch|safeway|target)\b""",
    RegexOption.IGNORE_CASE
)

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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TodayOverviewPane(
    modifier: Modifier = Modifier,
    repository: VaultRepository,
    captureRouter: CaptureRouter,
    activeTasks: List<TaskItem>,
    workSchedule: Map<String, String>,
    onStepInsideWeek: () -> Unit,
    onLaunchArtifact: (PrepArtifact) -> Unit,
    onOpenStationChat: (MarkStation) -> Unit = {},
    onOpenVaultFile: (String) -> Unit = {}
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val planner = remember { Planner(repository) }
    val artifacts by repository.artifacts.collectAsState()
    val chores by repository.chores.collectAsState()
    val calendarEvents by repository.calendarEvents.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val mealPlan by repository.mealPlan.collectAsState()
    val scheduleOverrides by repository.scheduleOverrides.collectAsState()
    val todayBoardManifest by repository.todayBoardManifest.collectAsState()
    val storeGroupedGroceries by repository.storeGroupedGroceries.collectAsState()
    val habits by repository.habits.collectAsState()
    val horizonRadar by repository.horizonRadar.collectAsState()
    val greetingPlaybook by repository.greetingPlaybook.collectAsState()
    val groceryRunTodayDate by repository.groceryRunTodayDate.collectAsState()
    val stationSitreps by repository.stationSitreps.collectAsState()
    val persistentTrackers by repository.persistentTrackers.collectAsState()

    var isRefreshingBoard by remember { mutableStateOf(false) }
    var activePopup by remember { mutableStateOf<TodayBentoPopup?>(null) }
    var showOverflowMenu by remember { mutableStateOf(false) }

    BackHandler(enabled = activePopup != null) {
        activePopup = null
    }

    // Live clock state: ticks every 60s while STARTED (foreground sync handled cleanly by DashboardScreen)
    val lifecycleOwner = LocalLifecycleOwner.current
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
    val phaseState = remember(workSchedule, scheduleOverrides, clockMinuteBucket) {
        SchedulePhaseResolver.resolveCurrentPhase(
            workSchedule = workSchedule,
            now = cal,
            scheduleOverrides = scheduleOverrides
        )
    }

    // Drive Today & Tomorrow strictly from phaseState.logicalDate (4:00 AM logical day rollover)
    val todayLocalDate = phaseState.logicalDate
    val todayDateStr = remember(todayLocalDate) { todayLocalDate.toString() }
    val todayShortStr = phaseState.logicalDayShort

    val tomorrowLocalDate = remember(todayLocalDate) { todayLocalDate.plusDays(1) }
    val tomorrowDateStr = remember(tomorrowLocalDate) { tomorrowLocalDate.toString() }
    val tomorrowFullName = remember(tomorrowLocalDate) {
        tomorrowLocalDate.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.US)
    }
    val tomorrowShortName = remember(tomorrowLocalDate) {
        tomorrowLocalDate.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
    }

    val offDays = remember(workSchedule) {
        workSchedule.filterValues { TemporalCompass.parseShiftMinutes(it) == null }
            .keys
            .ifEmpty { setOf("Sat", "Sun") }
    }
    val firstOffDayShort = remember(offDays) { offDays.firstOrNull() ?: "Sat" }

    val (todayShift, isTodayOverride) = remember(
        workSchedule, scheduleOverrides, deviceCalendarEvents, preferences.calendarWorkShiftId, preferences.calendarWorkShiftKeyword, todayLocalDate
    ) {
        SituationCompiler.resolveShiftForDate(repository, todayLocalDate)
    }

    val (tomorrowShift, isTomorrowOverride) = remember(
        workSchedule, scheduleOverrides, deviceCalendarEvents, preferences.calendarWorkShiftId, preferences.calendarWorkShiftKeyword, tomorrowLocalDate
    ) {
        SituationCompiler.resolveShiftForDate(repository, tomorrowLocalDate)
    }

    val isTodayOffDay = TemporalCompass.parseShiftMinutes(todayShift) == null
    val isTomorrowOffDay = TemporalCompass.parseShiftMinutes(tomorrowShift) == null

    // Greeting Playbook ("Initiation Into a Space")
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

    // 1. STRICT TODAY & TOMORROW TASKS
    val todayTasks = remember(activeTasks, todayDateStr, todayShortStr, isTodayOffDay, firstOffDayShort) {
        activeTasks.filter { t ->
            if (t.isBenched || t.completed) return@filter false
            when {
                t.scheduledDate.isNotBlank() -> t.scheduledDate == todayDateStr
                t.assignedDay.equals("Today", ignoreCase = true) -> true
                t.assignedDay.equals("Weekend", ignoreCase = true) ->
                    isTodayOffDay && todayShortStr.equals(firstOffDayShort, ignoreCase = true)
                else -> t.assignedDay.equals(todayShortStr, ignoreCase = true)
            }
        }
    }

    val proposedSlotTasks = remember(activeTasks) {
        activeTasks.filter { !it.completed && !it.isBenched && it.slotStatus.equals("PROPOSED", ignoreCase = true) }
    }

    val completedTodayTasks = remember(activeTasks, todayDateStr, todayLocalDate) {
        activeTasks.filter { t ->
            if (!t.completed) return@filter false
            when {
                t.completedAt > 0L -> {
                    val doneDate = Instant.ofEpochMilli(t.completedAt)
                        .atZone(ZoneId.systemDefault()).toLocalDate()
                    doneDate == todayLocalDate
                }
                t.scheduledDate.isNotBlank() -> t.scheduledDate == todayDateStr
                else -> false
            }
        }
    }

    val benchedTasks = remember(activeTasks) {
        activeTasks.filter { !it.completed && it.isBenched }
    }

    val tomorrowTasks = remember(activeTasks, tomorrowDateStr, tomorrowShortName, isTomorrowOffDay, firstOffDayShort) {
        activeTasks.filter { t ->
            if (t.isBenched || t.completed) return@filter false
            when {
                t.scheduledDate.isNotBlank() -> t.scheduledDate == tomorrowDateStr
                t.assignedDay.equals("Weekend", ignoreCase = true) ->
                    isTomorrowOffDay && tomorrowShortName.equals(firstOffDayShort, ignoreCase = true)
                else -> t.assignedDay.equals(tomorrowShortName, ignoreCase = true)
            }
        }
    }

    // 2. STRICT TODAY & TOMORROW RECURRING CHORES (using unified Planner.isChoreDueForDay)
    val todayChores = remember(chores, todayShortStr, todayDateStr, isTodayOffDay, firstOffDayShort) {
        chores.filter { ch ->
            isChoreActiveForDay(
                chore = ch,
                dayShort = todayShortStr,
                dateIso = todayDateStr,
                isTargetToday = true,
                isTargetOffDay = isTodayOffDay,
                firstOffDayShort = firstOffDayShort
            )
        }
    }

    val completedTodayChores = remember(chores, todayDateStr) {
        chores.filter { it.lastCompleted.trim() == todayDateStr }
    }

    val tomorrowChores = remember(chores, tomorrowShortName, tomorrowDateStr, isTomorrowOffDay, firstOffDayShort) {
        chores.filter { ch ->
            isChoreActiveForDay(
                chore = ch,
                dayShort = tomorrowShortName,
                dateIso = tomorrowDateStr,
                isTargetToday = false,
                isTargetOffDay = isTomorrowOffDay,
                firstOffDayShort = firstOffDayShort
            )
        }
    }

    // 3. MERGED TODAY & TOMORROW CALENDAR EVENTS (non-work)
    val todayEvents = remember(
        calendarEvents,
        deviceCalendarEvents,
        todayDateStr,
        preferences.calendarWorkShiftId,
        preferences.calendarWorkShiftKeyword
    ) {
        repository.getMergedEventsForDate(todayDateStr)
            .filterNot {
                SituationCompiler.isWorkShiftEvent(
                    calendarId = it.calendarId,
                    title = it.title,
                    preferences = preferences
                )
            }
    }

    val tomorrowEvents = remember(
        calendarEvents,
        deviceCalendarEvents,
        tomorrowDateStr,
        preferences.calendarWorkShiftId,
        preferences.calendarWorkShiftKeyword
    ) {
        repository.getMergedEventsForDate(tomorrowDateStr)
            .filterNot {
                SituationCompiler.isWorkShiftEvent(
                    calendarId = it.calendarId,
                    title = it.title,
                    preferences = preferences
                )
            }
    }

    val openMealLines = remember(mealPlan) {
        mealPlan.lines()
            .map { it.trim() }
            .filter { it.startsWith("- [ ]") }
            .map { it.removePrefix("- [ ]").trim() }
            .filter { it.isNotBlank() }
    }

    val uncheckedGroceries = remember(storeGroupedGroceries) {
        storeGroupedGroceries.filter { !it.checked }
    }

    // Strict Grocery-Day Gating: show ONLY when today's non-work events/tasks mention shopping OR user toggled Grocery Run Today
    val isGroceryRunToggled = groceryRunTodayDate == todayDateStr
    val isGroceryDayAutoDetected = remember(todayEvents, todayTasks) {
        todayEvents.any { ev ->
            GROCERY_DAY_KEYWORDS.containsMatchIn("${ev.title} ${ev.location} ${ev.notes}")
        } || todayTasks.any { t ->
            GROCERY_DAY_KEYWORDS.containsMatchIn(t.title)
        }
    }
    val showGroceriesTile = isGroceryRunToggled || isGroceryDayAutoDetected

    val upcomingRadar = remember(horizonRadar) {
        horizonRadar.filter { it.daysOut in 0..30 }
    }

    var todayBriefing by rememberSaveable { mutableStateOf("Synthesizing daily briefing...") }
    var tomorrowBriefing by rememberSaveable { mutableStateOf("Synthesizing tomorrow's lookahead...") }
    var lastStateHash by rememberSaveable { mutableIntStateOf(-1) }

    LaunchedEffect(
        phaseState.phase,
        todayDateStr,
        todayShift,
        tomorrowShift,
        todayTasks.size,
        todayChores.size,
        todayEvents.size,
        tomorrowTasks.size,
        tomorrowChores.size,
        tomorrowEvents.size
    ) {
        val currentHash = Objects.hash(
            phaseState.phase,
            todayDateStr,
            todayShift,
            tomorrowShift,
            todayTasks.size,
            todayChores.size,
            todayEvents.size,
            tomorrowTasks.size,
            tomorrowChores.size,
            tomorrowEvents.size
        )
        if (lastStateHash == -1 || lastStateHash != currentHash) {
            lastStateHash = currentHash
            scope.launch {
                todayBriefing = runCatching { planner.generateTodayBriefing() }
                    .getOrDefault("Ready for $todayShortStr.")
            }
            scope.launch {
                tomorrowBriefing = runCatching { planner.generateTomorrowBriefing() }
                    .getOrDefault("Looking ahead to $tomorrowFullName.")
            }
        }
    }

    LaunchedEffect(todayBoardManifest?.dateIso, todayDateStr) {
        if (todayBoardManifest == null || todayBoardManifest?.dateIso != todayDateStr) {
            withContext(Dispatchers.IO) {
                val seeded = SituationCompiler.buildDeterministicManifest(repository, todayLocalDate)
                repository.saveTodayBoardManifest(seeded)
            }
        }
    }

    val eyebrowText = if (phaseState.isSpilloverFromYesterday) {
        "${phaseState.phaseBadgeLabel} • ${phaseState.logicalDayShort.uppercase(Locale.US)} SPILLOVER"
    } else {
        "${phaseState.phaseBadgeLabel} • ${todayShortStr.uppercase(Locale.US)} ($todayDateStr)"
    }
    val eyebrowColor = when {
        phaseState.isSpilloverFromYesterday -> colors.accentViolet
        phaseState.phase == DayPhase.PRE_SHIFT_RAMP -> colors.accentAmber
        isTodayOffDay -> colors.accentEmerald
        else -> if (colors.isDark) colors.accentCyan else colors.accentTelemetry
    }
    val pillText = when {
        phaseState.isSpilloverFromYesterday -> "⚡ ${phaseState.activeShiftText} (${phaseState.logicalDayShort})"
        isTodayOffDay && isTodayOverride -> "🌱 Off (Override)"
        isTodayOffDay -> "🌱 Off Day"
        isTodayOverride -> "★ Shift: $todayShift"
        else -> "⚡ Shift: $todayShift"
    }
    val pillAccent = when {
        phaseState.isSpilloverFromYesterday -> colors.accentViolet
        isTodayOverride -> colors.accentAmber
        isTodayOffDay -> colors.accentEmerald
        else -> if (colors.isDark) colors.accentViolet else colors.accentPrimary
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // --- HEADER (Eyebrow + Shift Pill + Overflow Switch) ---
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
                        modifier = Modifier.weight(1f).padding(end = 8.dp)
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = pillAccent.copy(alpha = if (colors.isDark) 0.20f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, pillAccent.copy(alpha = if (colors.isDark) 0.62f else 0.38f))
                        ) {
                            Text(
                                text = pillText,
                                color = if (colors.isDark) colors.inkPrimary else pillAccent,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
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
                                    text = {
                                        Text(
                                            text = if (isGroceryRunToggled) "✓ Grocery Run Today (ON)" else "🛒 Grocery Run Today (OFF)",
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    },
                                    onClick = {
                                        repository.setGroceryRunToday(todayDateStr, !isGroceryRunToggled)
                                        showOverflowMenu = false
                                    }
                                )
                                DropdownMenuItem(
                                    text = {
                                        Text(if (isRefreshingBoard) "↻ Refreshing Board…" else "↻ Refresh Today Focus")
                                    },
                                    enabled = !isRefreshingBoard,
                                    onClick = {
                                        showOverflowMenu = false
                                        isRefreshingBoard = true
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    SituationCompiler.compileAndSaveTodayBoardManifest(repository, todayLocalDate)
                                                }
                                            } finally {
                                                isRefreshingBoard = false
                                            }
                                        }
                                    }
                                )
                            }
                        }
                    }
                }

                // --- GREETING & CONCISE DAILY SUMMARY ---
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Text(
                        text = greeting,
                        color = colors.inkPrimary,
                        fontSize = 28.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 2,
                        lineHeight = 32.sp,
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
                    Text(
                        text = todayBriefing,
                        color = colors.inkSecondary,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp
                    )
                }

                // --- COMPACT FOCUS BANNER (2x1 Hero Pill) ---
                val activeManifest = todayBoardManifest?.takeIf { it.dateIso == todayDateStr }
                val isLlgSource = activeManifest?.source == "llguidance"
                val manifestHeadline = activeManifest?.headline?.trim().orEmpty()
                    .ifBlank { "Focus board synced for $todayShortStr." }
                val heroShape = RoundedCornerShape(16.dp)
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(heroShape)
                        .background(
                            Brush.linearGradient(
                                colors = listOf(colors.heroGradientStart, colors.heroGradientEnd)
                            )
                        )
                        .padding(1.dp)
                ) {
                    Surface(
                        color = Color.Transparent,
                        shape = heroShape,
                        border = BorderStroke(1.dp, colors.heroBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 11.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier.weight(1f).padding(end = 10.dp),
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = if (isLlgSource) "✦ TODAY'S FOCUS" else "◈ TODAY'S FOCUS",
                                    color = colors.heroInkMuted,
                                    fontSize = 9.5.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    text = manifestHeadline,
                                    color = colors.heroInk,
                                    fontSize = 14.sp,
                                    lineHeight = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                color = colors.heroBadgeBg,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, colors.heroBorder),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable(enabled = !isRefreshingBoard) {
                                        isRefreshingBoard = true
                                        scope.launch {
                                            try {
                                                withContext(Dispatchers.IO) {
                                                    SituationCompiler.compileAndSaveTodayBoardManifest(repository, todayLocalDate)
                                                }
                                            } finally {
                                                isRefreshingBoard = false
                                            }
                                        }
                                    }
                            ) {
                                Text(
                                    text = if (isRefreshingBoard) "…" else "↻",
                                    color = colors.heroInk,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                    }
                }

                // =========================================================================
                // BRIEFINGS & COUNTDOWNS STRIP (Station Sitrep Bus + Persistent Trackers)
                // =========================================================================
                val activeDeltaSitreps = remember(stationSitreps, todayDateStr) {
                    stationSitreps.filter { it.kind == "NEW_DELTA" && it.forDate == todayDateStr }
                        .sortedByDescending { it.priority }
                }
                val activeCountdowns = remember(persistentTrackers, todayDateStr) {
                    persistentTrackers.filter { !it.dismissed && it.targetDate.isNotBlank() && it.targetDate >= todayDateStr }
                        .sortedBy { it.targetDate }
                }

                // Collapse empty Briefings & Countdowns into a compact single-row glass strip until earned
                if (activeCountdowns.isEmpty() && activeDeltaSitreps.isEmpty()) {
                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { activePopup = TodayBentoPopup.COUNTDOWNS }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                            ) {
                                Text(
                                    text = "BRIEFINGS & COUNTDOWNS",
                                    color = colors.accentViolet,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 1.sp,
                                    maxLines = 1,
                                    softWrap = false
                                )
                                Text(
                                    text = "· Quiet",
                                    color = colors.inkMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Surface(
                                color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.45f)),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { activePopup = TodayBentoPopup.COUNTDOWNS }
                            ) {
                                Text(
                                    text = "+ Countdown",
                                    color = colors.accentViolet,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp)
                                )
                            }
                        }
                    }
                } else {
                    Surface(
                        color = colors.glassRow,
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "BRIEFINGS & COUNTDOWNS",
                                    color = colors.accentViolet,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 1.sp
                                )
                                Surface(
                                    color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable { activePopup = TodayBentoPopup.COUNTDOWNS }
                                ) {
                                    Text(
                                        text = if (activeCountdowns.isEmpty()) "+ Countdown" else "${activeCountdowns.size} Tracked ↗",
                                        color = colors.accentViolet,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                    )
                                }
                            }

                            if (activeCountdowns.isNotEmpty()) {
                                FlowRow(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    activeCountdowns.take(5).forEach { tracker ->
                                        val daysLeft = runCatching {
                                            ChronoUnit.DAYS.between(todayLocalDate, LocalDate.parse(tracker.targetDate)).toInt()
                                        }.getOrDefault(0)
                                        val badgeText = when {
                                            daysLeft <= 0 -> "Today"
                                            daysLeft == 1 -> "Tomorrow"
                                            else -> "In ${daysLeft}d"
                                        }
                                        val chipColor = when {
                                            daysLeft <= 1 -> colors.accentCoral
                                            daysLeft <= 4 -> colors.accentAmber
                                            else -> colors.accentViolet
                                        }
                                        Surface(
                                            color = chipColor.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(1.dp, chipColor.copy(alpha = 0.50f)),
                                            modifier = Modifier
                                                .heightIn(min = 26.dp)
                                                .tactilePressScale()
                                                .clickable { activePopup = TodayBentoPopup.COUNTDOWNS }
                                        ) {
                                            Text(
                                                text = "$badgeText · ${tracker.title}",
                                                color = colors.inkPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                            )
                                        }
                                    }
                                }
                            }

                            if (activeDeltaSitreps.isNotEmpty()) {
                                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                                    activeDeltaSitreps.take(4).forEach { sitrep ->
                                        val isOdysseusBrief = sitrep.station.equals("ODYSSEUS", ignoreCase = true) &&
                                            sitrep.sourceRef.isNotBlank()
                                        val stationColor = when (sitrep.station.uppercase(Locale.US)) {
                                            "ODYSSEUS" -> colors.accentCyan
                                            "COACH" -> colors.accentEmerald
                                            "SOUS_CHEF" -> colors.accentAmber
                                            else -> colors.accentPrimary
                                        }
                                        Surface(
                                            color = colors.glassCard,
                                            shape = RoundedCornerShape(10.dp),
                                            border = BorderStroke(1.dp, stationColor.copy(alpha = 0.35f)),
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    if (isOdysseusBrief) {
                                                        onOpenVaultFile(sitrep.sourceRef)
                                                    } else {
                                                        onOpenStationChat(MarkStation.fromId(sitrep.station))
                                                    }
                                                }
                                        ) {
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                    Text(
                                                        text = "${sitrep.station} • ${sitrep.headline}",
                                                        color = colors.inkPrimary,
                                                        fontSize = 11.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis
                                                    )
                                                    if (sitrep.summary.isNotBlank()) {
                                                        Text(
                                                            text = sitrep.summary,
                                                            color = colors.inkSecondary,
                                                            fontSize = 10.5.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = if (isOdysseusBrief) "Read ↗" else "↗",
                                                    color = stationColor,
                                                    fontSize = 10.5.sp,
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

                // =========================================================================
                // MODULAR CONTROL-CENTER BENTO GRID (2-Column 1x1 Tiles + 2x1 Wide Pills)
                // =========================================================================

                // 1. TODAY-ONLY HABIT QUICK TILES (1-Tap Toggle + Confirmation Pulse)
                if (habits.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        val loggedTodayCount = habits.count { h ->
                            h.daysLogged.any { it.equals(todayShortStr, ignoreCase = true) }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "TODAY'S HABITS",
                                color = colors.inkMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 1.sp
                            )
                            Text(
                                text = "$loggedTodayCount/${habits.size} today",
                                color = if (loggedTodayCount == habits.size) colors.accentEmerald else colors.inkMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        habits.chunked(2).forEach { pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                pair.forEach { habit ->
                                    val isDoneToday = habit.daysLogged.any {
                                        it.equals(todayShortStr, ignoreCase = true)
                                    }
                                    TodayHabitQuickTile(
                                        habit = habit,
                                        isDoneToday = isDoneToday,
                                        onToggle = {
                                            repository.toggleHabitDay(habit.name, todayShortStr)
                                        },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                                if (pair.size == 1) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }

                // 2. DENSITY-ADAPTIVE ACTION LIST WIDE PILL (Inline checkboxes for 1–3 items; compact summary for 4+)
                val totalOpenActions = todayTasks.size + todayChores.size
                val actionHeadlines = remember(todayTasks, todayChores) {
                    (todayTasks.map { it.title } + todayChores.map { "🔁 ${it.title}" }).take(3)
                }
                val proposedToday = remember(todayTasks, proposedSlotTasks) {
                    (todayTasks.filter { it.slotStatus.equals("PROPOSED", true) } + proposedSlotTasks)
                        .distinctBy { it.title to it.scheduledDate }
                }
                val actionAccent = if (colors.isDark) colors.accentCyan else colors.accentTelemetry
                val showRadarTile = upcomingRadar.isNotEmpty()
                val visibleTodayCards = remember(showRadarTile, showGroceriesTile) {
                    buildList {
                        add(TodayCardId.ACTIONS)
                        add(TodayCardId.SCHEDULE)
                        add(TodayCardId.MEALS)
                        if (showRadarTile) add(TodayCardId.RADAR)
                        if (showGroceriesTile) add(TodayCardId.GROCERIES)
                    }
                }
                val boardSignals = remember(
                    totalOpenActions,
                    todayEvents.size,
                    openMealLines.size,
                    uncheckedGroceries.size,
                    upcomingRadar.size,
                    isTodayOffDay
                ) {
                    BoardLiveSignals(
                        openActionCount = totalOpenActions,
                        todayEventCount = todayEvents.size,
                        plannedMealCount = openMealLines.size,
                        uncheckedGroceryCount = uncheckedGroceries.size,
                        upcomingRadarCount = upcomingRadar.size,
                        isWorkday = !isTodayOffDay
                    )
                }
                var relevanceState by remember { mutableStateOf(RelevanceStateData()) }
                var embeddingSimilarities by remember { mutableStateOf<Map<TodayCardId, Float>>(emptyMap()) }
                LaunchedEffect(phaseState.phase, visibleTodayCards, boardSignals) {
                    val loaded = withContext(Dispatchers.IO) { RelevanceScorer.loadState() }
                    relevanceState = loaded
                    val sims = withContext(Dispatchers.IO) {
                        RelevanceScorer.computeEmbeddingSimilarities(phaseState.phase, boardSignals)
                    }
                    embeddingSimilarities = sims
                }
                val boardSnapshot = remember(
                    phaseState.phase,
                    visibleTodayCards,
                    boardSignals,
                    relevanceState,
                    embeddingSimilarities
                ) {
                    RelevanceScorer.computeTodayBoardSnapshot(
                        phase = phaseState.phase,
                        visibleCards = visibleTodayCards,
                        signals = boardSignals,
                        state = relevanceState,
                        embeddingSimilarities = embeddingSimilarities
                    )
                }
                LaunchedEffect(boardSnapshot.spotlightCardId, boardSnapshot.reorderedFromPrevious) {
                    if (boardSnapshot.reorderedFromPrevious || relevanceState.lastSpotlightCard != boardSnapshot.spotlightCardId.name) {
                        withContext(Dispatchers.IO) {
                            RelevanceScorer.saveBoardOrder(
                                orderedCards = boardSnapshot.orderedCards.map { it.cardId },
                                spotlightCardId = boardSnapshot.spotlightCardId
                            )
                        }
                    }
                }
                val onOpenBentoCard: (TodayCardId, TodayBentoPopup) -> Unit = { cardId, popup ->
                    activePopup = popup
                    scope.launch(Dispatchers.IO) {
                        val updated = RelevanceScorer.recordInteraction(cardId.name)
                        withContext(Dispatchers.Main) {
                            relevanceState = updated
                        }
                    }
                }
                val spotlightCard = boardSnapshot.spotlightCardId
                val isActionsSpotlight = spotlightCard == TodayCardId.ACTIONS

                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        if (isActionsSpotlight) 1.6.dp else 1.dp,
                        if (isActionsSpotlight) actionAccent.copy(alpha = 0.78f) else colors.borderSubtle
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenBentoCard(TodayCardId.ACTIONS, TodayBentoPopup.ACTIONS) }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "ACTION LIST",
                                    color = actionAccent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 1.sp
                                )
                                if (isActionsSpotlight) {
                                    CoSSpotlightChip(accentColor = actionAccent)
                                }
                            }
                            Surface(
                                color = actionAccent.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, actionAccent.copy(alpha = 0.42f)),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { onOpenBentoCard(TodayCardId.ACTIONS, TodayBentoPopup.ACTIONS) }
                            ) {
                                Text(
                                    text = if (totalOpenActions == 0) "+ Add ↗" else "${todayTasks.size}T • ${todayChores.size}C ↗",
                                    color = actionAccent,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                                )
                            }
                        }

                        when {
                            totalOpenActions == 0 -> {
                                Text(
                                    text = if (completedTodayTasks.isNotEmpty() || completedTodayChores.isNotEmpty()) {
                                        "${completedTodayTasks.size + completedTodayChores.size} completed today — tap to review"
                                    } else if (isTodayOffDay) {
                                        "No open actions for $todayShortStr."
                                    } else {
                                        "Workday board clear — focus on your shift."
                                    },
                                    color = colors.inkSecondary,
                                    fontSize = 12.5.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            totalOpenActions in 1..3 -> {
                                // Density-adaptive inline 1-tap checkboxes right on Today Overview
                                todayTasks.forEach { task ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Checkbox(
                                            checked = task.completed,
                                            onCheckedChange = { repository.completeTask(task) },
                                            colors = CheckboxDefaults.colors(
                                                checkedColor = colors.accentPrimary,
                                                uncheckedColor = colors.inkSecondary
                                            ),
                                            modifier = Modifier.size(26.dp)
                                        )
                                        Text(
                                            text = task.title,
                                            color = colors.inkPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        if (task.slotStatus.equals("PROPOSED", ignoreCase = true)) {
                                            Surface(
                                                color = colors.accentAmber.copy(alpha = 0.18f),
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, colors.accentAmber)
                                            ) {
                                                Text(
                                                    text = "PROPOSED",
                                                    color = colors.accentAmber,
                                                    fontSize = 9.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                todayChores.forEach { chore ->
                                    val doneToday = chore.lastCompleted.trim() == todayDateStr
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Checkbox(
                                            checked = doneToday,
                                            onCheckedChange = { repository.toggleChoreCompletion(chore, completed = !doneToday) },
                                            colors = CheckboxDefaults.colors(
                                                checkedColor = colors.accentEmerald,
                                                uncheckedColor = colors.inkSecondary
                                            ),
                                            modifier = Modifier.size(26.dp)
                                        )
                                        Text(
                                            text = "🔁 ${chore.title}",
                                            color = colors.inkPrimary,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                            else -> {
                                // Compact summary preview for 4+ open items
                                actionHeadlines.forEach { line ->
                                    Text(
                                        text = "• $line",
                                        color = colors.inkPrimary,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    text = "Tap to expand all ($totalOpenActions) ↗",
                                    color = actionAccent,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (proposedToday.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(2.dp))
                            val firstProposed = proposedToday.first()
                            ProposedSlotCompactStrip(
                                task = firstProposed,
                                extraCount = (proposedToday.size - 1).coerceAtLeast(0),
                                onApprove = { repository.approveTaskSlot(firstProposed.title) },
                                onMove = { newDay -> repository.moveTaskSlot(firstProposed.title, newDay) }
                            )
                        }
                    }
                }

                // 3. SCHEDULE (1x1) + MEALS (1x1) BENTO PAIR
                val scheduleHeadlines = remember(todayEvents, todayShift, isTodayOffDay) {
                    if (todayEvents.isNotEmpty()) {
                        todayEvents.take(2).map { ev ->
                            val t = if (ev.allDay) "All-day" else ev.startTime
                            "$t · ${ev.title}"
                        }
                    } else {
                        listOf(if (isTodayOffDay) "Open off-day" else "Shift: $todayShift")
                    }
                }
                val mealHeadlines = remember(openMealLines) {
                    if (openMealLines.isNotEmpty()) {
                        openMealLines.take(2)
                    } else {
                        listOf("No meals staged yet")
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    BentoSquareTile(
                        eyebrow = "SCHEDULE",
                        metric = if (todayEvents.isEmpty()) (if (isTodayOffDay) "Off" else "Shift") else "${todayEvents.size}",
                        metricSub = if (todayEvents.isEmpty()) {
                            if (isTodayOffDay) "No events" else todayShift
                        } else {
                            if (todayEvents.size == 1) "event" else "events"
                        },
                        accentColor = colors.accentAmber,
                        headlines = scheduleHeadlines,
                        isSpotlight = spotlightCard == TodayCardId.SCHEDULE,
                        onClick = { onOpenBentoCard(TodayCardId.SCHEDULE, TodayBentoPopup.SCHEDULE) },
                        modifier = Modifier.weight(1f)
                    )

                    BentoSquareTile(
                        eyebrow = "MEALS",
                        metric = "${openMealLines.size}",
                        metricSub = if (openMealLines.size == 1) "planned" else "on deck",
                        accentColor = colors.accentPrimary,
                        headlines = mealHeadlines,
                        isSpotlight = spotlightCard == TodayCardId.MEALS,
                        onClick = { onOpenBentoCard(TodayCardId.MEALS, TodayBentoPopup.MEALS) },
                        modifier = Modifier.weight(1f)
                    )
                }

                // 4. CONDITIONAL SECOND BENTO ROW: HORIZON RADAR + GROCERIES
                if (showRadarTile || showGroceriesTile) {
                    val radarHeadlines = remember(upcomingRadar) {
                        upcomingRadar.take(2).map { item ->
                            val dTag = if (item.daysOut == 0) "Today" else "${item.daysOut}d"
                            "$dTag · ${item.title}"
                        }
                    }
                    val groceryStoreCount = remember(uncheckedGroceries) {
                        uncheckedGroceries.map { it.store.trim().ifBlank { "Store" } }.distinct().size
                    }
                    val groceryHeadlines = remember(uncheckedGroceries) {
                        uncheckedGroceries
                            .groupBy { it.store.trim().ifBlank { "Unassigned" } }
                            .entries
                            .take(2)
                            .map { (store, list) -> "$store (${list.size})" }
                            .ifEmpty { listOf("Grocery list is clear") }
                    }

                    if (showRadarTile && showGroceriesTile) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            BentoSquareTile(
                                eyebrow = "HORIZON RADAR",
                                metric = "${upcomingRadar.size}",
                                metricSub = "30d milestones",
                                accentColor = colors.accentViolet,
                                headlines = radarHeadlines,
                                isSpotlight = spotlightCard == TodayCardId.RADAR,
                                onClick = { onOpenBentoCard(TodayCardId.RADAR, TodayBentoPopup.RADAR) },
                                modifier = Modifier.weight(1f)
                            )
                            BentoSquareTile(
                                eyebrow = "GROCERIES",
                                metric = "${uncheckedGroceries.size}",
                                metricSub = if (groceryStoreCount > 0) "$groceryStoreCount stores" else "run today",
                                accentColor = colors.accentEmerald,
                                headlines = groceryHeadlines,
                                isSpotlight = spotlightCard == TodayCardId.GROCERIES,
                                onClick = { onOpenBentoCard(TodayCardId.GROCERIES, TodayBentoPopup.GROCERIES) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    } else if (showRadarTile) {
                        BentoWidePillTile(
                            eyebrow = "HORIZON RADAR • 30D",
                            badgeText = "${upcomingRadar.size} upcoming",
                            accentColor = colors.accentViolet,
                            headlines = radarHeadlines,
                            isSpotlight = spotlightCard == TodayCardId.RADAR,
                            onClick = { onOpenBentoCard(TodayCardId.RADAR, TodayBentoPopup.RADAR) }
                        )
                    } else {
                        BentoWidePillTile(
                            eyebrow = "GROCERY RUN TODAY",
                            badgeText = "${uncheckedGroceries.size} items",
                            accentColor = colors.accentEmerald,
                            headlines = groceryHeadlines,
                            isSpotlight = spotlightCard == TodayCardId.GROCERIES,
                            onClick = { onOpenBentoCard(TodayCardId.GROCERIES, TodayBentoPopup.GROCERIES) }
                        )
                    }
                }

                // --- TOMORROW LOOKAHEAD CARD (inside scrollable column so it never overlaps Horizon Radar) ---
                Surface(
                    color = colors.glassCard.copy(alpha = if (colors.isDark) 0.82f else 0.78f),
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(1.dp, colors.borderSubtle),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            modifier = Modifier.weight(1f).padding(end = 12.dp)
                        ) {
                            val eventPrefix = if (tomorrowEvents.isNotEmpty()) {
                                val evLabel = if (tomorrowEvents.size == 1) "Event" else "Events"
                                "${tomorrowEvents.size} $evLabel • "
                            } else ""
                            val taskLabel = if (tomorrowTasks.size == 1) "Task" else "Tasks"
                            val choreLabel = if (tomorrowChores.size == 1) "Chore" else "Chores"
                            Text(
                                text = "TOMORROW • ${tomorrowFullName.uppercase(Locale.US)} ($eventPrefix${tomorrowTasks.size} $taskLabel • ${tomorrowChores.size} $choreLabel)",
                                color = if (colors.isDark) colors.accentViolet else colors.accentTelemetry,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                            Text(
                                text = tomorrowBriefing,
                                color = colors.inkSecondary,
                                fontSize = 12.sp,
                                lineHeight = 16.sp,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            Surface(
                                color = if (isTomorrowOverride) colors.accentAmber.copy(alpha = 0.18f) else colors.inactivePillBg,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, if (isTomorrowOverride) colors.accentAmber else colors.borderSubtle)
                            ) {
                                Text(
                                    text = if (isTomorrowOverride) "★ Shift: $tomorrowShift" else "Shift: $tomorrowShift",
                                    color = colors.inkPrimary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp)
                                )
                            }
                        }
                        Text(
                            text = "Week ↗",
                            color = if (colors.isDark) colors.accentCyan else colors.accentPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { onStepInsideWeek() }
                                .padding(vertical = 6.dp, horizontal = 4.dp)
                        )
                    }
                }

                Spacer(modifier = Modifier.height(24.dp))
            }
        }

        // =========================================================================
        // SYMMETRIC FROSTED BENTO POPUP OVERLAY (scaleIn 0.94f / scaleOut 0.94f)
        // =========================================================================
        AnimatedVisibility(
            visible = activePopup != null,
            enter = fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)),
            exit = fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)),
            modifier = Modifier.fillMaxSize()
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(colors.scrim)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { activePopup = null },
                contentAlignment = Alignment.Center
            ) {
                AnimatedVisibility(
                    visible = activePopup != null,
                    enter = fadeIn(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) +
                        scaleIn(
                            initialScale = 0.94f,
                            animationSpec = tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)
                        ),
                    exit = fadeOut(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) +
                        scaleOut(
                            targetScale = 0.94f,
                            animationSpec = tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)
                        )
                ) {
                    val popupType = activePopup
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
                                    tintAlpha = if (colors.isDark) 0.86f else 0.92f,
                                    cornerRadius = 22.dp
                                )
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
                                        text = when (popupType) {
                                            TodayBentoPopup.SCHEDULE -> "SCHEDULE • $todayShortStr"
                                            TodayBentoPopup.ACTIONS -> "ACTION LIST (${todayTasks.size + todayChores.size})"
                                            TodayBentoPopup.RADAR -> "HORIZON RADAR • 30D"
                                            TodayBentoPopup.MEALS -> "MEALS ON DECK"
                                            TodayBentoPopup.GROCERIES -> "GROCERIES BY STORE (${uncheckedGroceries.size})"
                                            TodayBentoPopup.COUNTDOWNS -> "PERSISTENT COUNTDOWNS"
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
                                            .clickable { activePopup = null }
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
                                        TodayBentoPopup.SCHEDULE -> {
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
                                            if (todayEvents.isEmpty()) {
                                                Text(
                                                    text = "No non-work calendar events scheduled today.",
                                                    color = colors.inkSecondary,
                                                    fontSize = 13.sp
                                                )
                                            } else {
                                                todayEvents.forEach { ev -> FrostedCalendarEventRow(ev) }
                                            }
                                        }

                                        TodayBentoPopup.ACTIONS -> {
                                            val allProposed = (todayTasks.filter { it.slotStatus.equals("PROPOSED", true) } + proposedSlotTasks)
                                                .distinctBy { it.title to it.scheduledDate }
                                            if (allProposed.isNotEmpty()) {
                                                Text(
                                                    text = "PROPOSED SLOTS (${allProposed.size})",
                                                    color = colors.accentAmber,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    letterSpacing = 0.8.sp
                                                )
                                                allProposed.forEach { pTask ->
                                                    ProposedSlotCompactStrip(
                                                        task = pTask,
                                                        extraCount = 0,
                                                        onApprove = { repository.approveTaskSlot(pTask.title) },
                                                        onMove = { newDay -> repository.moveTaskSlot(pTask.title, newDay) }
                                                    )
                                                }
                                            }

                                            if (todayTasks.isEmpty() && todayChores.isEmpty()) {
                                                Text(
                                                    text = "All clear for today.",
                                                    color = colors.inkSecondary,
                                                    fontSize = 13.sp
                                                )
                                            } else {
                                                todayTasks.forEach { task ->
                                                    val matchedArtifact = artifacts.find {
                                                        it.taskTitle.equals(task.title, ignoreCase = true)
                                                    }
                                                    FrostedTaskRow(
                                                        task = task,
                                                        captureRouter = captureRouter,
                                                        repository = repository,
                                                        linkedArtifact = matchedArtifact,
                                                        onComplete = { repository.completeTask(task) },
                                                        onDayChange = { newDay -> repository.updateTaskDay(task, newDay) },
                                                        onOpenArtifact = {
                                                            matchedArtifact?.let {
                                                                activePopup = null
                                                                onLaunchArtifact(it)
                                                            }
                                                        }
                                                    )
                                                }
                                                todayChores.forEach { chore ->
                                                    FrostedChoreRow(
                                                        chore = chore,
                                                        todayIso = todayDateStr,
                                                        onCheckOff = { repository.toggleChoreCompletion(chore, completed = true) },
                                                        onConvertToTask = {
                                                            repository.saveChores(chores.filterNot { it.title == chore.title })
                                                            val migrated = TaskItem(
                                                                title = chore.title,
                                                                priority = "medium",
                                                                assignedDay = todayShortStr,
                                                                day = todayShortStr,
                                                                scheduledDate = todayDateStr,
                                                                created = todayDateStr
                                                            )
                                                            repository.saveTasks(activeTasks + migrated)
                                                        },
                                                        onDayChange = { newDay -> repository.updateChoreDay(chore, newDay) }
                                                    )
                                                }
                                            }

                                            if (completedTodayTasks.isNotEmpty() || completedTodayChores.isNotEmpty()) {
                                                HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
                                                Row(
                                                    modifier = Modifier.fillMaxWidth(),
                                                    horizontalArrangement = Arrangement.SpaceBetween,
                                                    verticalAlignment = Alignment.CenterVertically
                                                ) {
                                                    Text(
                                                        text = "✓ COMPLETED TODAY (TAP TO UNDO)",
                                                        color = colors.accentEmerald,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.ExtraBold
                                                    )
                                                    if (completedTodayTasks.isNotEmpty()) {
                                                        Text(
                                                            text = "Archive",
                                                            color = colors.accentCyan,
                                                            fontSize = 10.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.clickable {
                                                                scope.launch {
                                                                    repository.runListRotationSweep(forceClearChecked = true)
                                                                }
                                                            }
                                                        )
                                                    }
                                                }
                                                completedTodayTasks.forEach { doneTask ->
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clickable {
                                                                val updated = activeTasks.map {
                                                                    if (it.title == doneTask.title && it.created == doneTask.created) {
                                                                        it.copy(completed = false, completedAt = 0L, isBenched = false)
                                                                    } else it
                                                                }
                                                                repository.saveTasks(updated)
                                                            }
                                                            .padding(vertical = 2.dp)
                                                    ) {
                                                        Checkbox(
                                                            checked = true,
                                                            onCheckedChange = {
                                                                val updated = activeTasks.map {
                                                                    if (it.title == doneTask.title && it.created == doneTask.created) {
                                                                        it.copy(completed = false, completedAt = 0L, isBenched = false)
                                                                    } else it
                                                                }
                                                                repository.saveTasks(updated)
                                                            },
                                                            colors = CheckboxDefaults.colors(checkedColor = colors.accentEmerald),
                                                            modifier = Modifier.size(28.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(
                                                            text = doneTask.title,
                                                            color = colors.inkMuted,
                                                            fontSize = 13.sp,
                                                            textDecoration = TextDecoration.LineThrough
                                                        )
                                                    }
                                                }
                                                completedTodayChores.forEach { doneChore ->
                                                    Row(
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .clickable { repository.toggleChoreCompletion(doneChore, completed = false) }
                                                            .padding(vertical = 2.dp)
                                                    ) {
                                                        Checkbox(
                                                            checked = true,
                                                            onCheckedChange = { repository.toggleChoreCompletion(doneChore, completed = false) },
                                                            colors = CheckboxDefaults.colors(checkedColor = colors.accentEmerald),
                                                            modifier = Modifier.size(28.dp)
                                                        )
                                                        Spacer(modifier = Modifier.width(6.dp))
                                                        Text(
                                                            text = "🔁 ${doneChore.title}",
                                                            color = colors.inkMuted,
                                                            fontSize = 13.sp,
                                                            textDecoration = TextDecoration.LineThrough
                                                        )
                                                    }
                                                }
                                            }

                                            if (benchedTasks.isNotEmpty()) {
                                                HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)
                                                Text(
                                                    text = "⏸ BENCHED / ROLLED OVER (${benchedTasks.size})",
                                                    color = colors.accentAmber,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.ExtraBold
                                                )
                                                benchedTasks.forEach { bTask ->
                                                    Row(
                                                        modifier = Modifier
                                                            .fillMaxWidth()
                                                            .padding(vertical = 4.dp),
                                                        horizontalArrangement = Arrangement.SpaceBetween,
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = bTask.title,
                                                            color = colors.inkPrimary,
                                                            fontSize = 12.5.sp,
                                                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                        )
                                                        Surface(
                                                            color = colors.accentCyan.copy(alpha = 0.16f),
                                                            shape = RoundedCornerShape(6.dp),
                                                            border = BorderStroke(1.dp, colors.accentCyan),
                                                            modifier = Modifier
                                                                .tactilePressScale()
                                                                .clickable { repository.updateTaskDay(bTask, "Today") }
                                                        ) {
                                                            Text(
                                                                text = "→ Today",
                                                                color = colors.accentCyan,
                                                                fontSize = 10.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        TodayBentoPopup.RADAR -> {
                                            upcomingRadar.forEach { item ->
                                                HorizonRadarPopupRow(item = item)
                                            }
                                        }

                                        TodayBentoPopup.MEALS -> {
                                            if (openMealLines.isEmpty()) {
                                                Text(
                                                    text = "Meal_Plan.md is currently empty.",
                                                    color = colors.inkSecondary,
                                                    fontSize = 13.sp
                                                )
                                            } else {
                                                openMealLines.forEach { mealTitle ->
                                                    val isBreakfast = mealTitle.contains("(Breakfast)", ignoreCase = true)
                                                    Surface(
                                                        color = colors.glassRow,
                                                        shape = RoundedCornerShape(10.dp),
                                                        border = BorderStroke(1.dp, colors.borderSubtle),
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Row(
                                                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Text(
                                                                text = mealTitle,
                                                                color = colors.inkPrimary,
                                                                fontSize = 13.sp,
                                                                fontWeight = FontWeight.Medium,
                                                                modifier = Modifier.weight(1f).padding(end = 8.dp)
                                                            )
                                                            Text(
                                                                text = if (isBreakfast) "AM" else "PM",
                                                                color = if (isBreakfast) colors.accentCyan else colors.accentAmber,
                                                                fontSize = 10.sp,
                                                                fontWeight = FontWeight.ExtraBold
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                            Surface(
                                                color = colors.activePillBg,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable {
                                                        activePopup = null
                                                        onOpenStationChat(MarkStation.SOUS_CHEF)
                                                    }
                                            ) {
                                                Text(
                                                    text = "👨‍🍳 Open Sous Chef",
                                                    color = colors.activePillInk,
                                                    fontSize = 11.5.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                                                )
                                            }
                                        }

                                        TodayBentoPopup.GROCERIES -> {
                                            if (uncheckedGroceries.isEmpty()) {
                                                Text(
                                                    text = "Every grocery item is checked off.",
                                                    color = colors.inkSecondary,
                                                    fontSize = 13.sp
                                                )
                                            } else {
                                                val grouped = uncheckedGroceries
                                                    .groupBy { it.store.trim().ifBlank { "Unassigned" } }
                                                    .toList()
                                                    .sortedWith(
                                                        compareBy<Pair<String, List<StoreGroupedGroceryItem>>> {
                                                            it.first.equals("Unassigned", true)
                                                        }.thenBy { it.first }
                                                    )
                                                grouped.forEach { (storeName, items) ->
                                                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                                        Text(
                                                            text = "$storeName (${items.size})",
                                                            color = colors.accentCyan,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.ExtraBold
                                                        )
                                                        items.forEach { item ->
                                                            Row(
                                                                verticalAlignment = Alignment.CenterVertically,
                                                                modifier = Modifier
                                                                    .fillMaxWidth()
                                                                    .clickable {
                                                                        repository.toggleGroceryItemWithInventorySync(
                                                                            MarkdownListItem(item.name, item.checked)
                                                                        )
                                                                    }
                                                                    .padding(vertical = 2.dp)
                                                            ) {
                                                                Checkbox(
                                                                    checked = item.checked,
                                                                    onCheckedChange = {
                                                                        repository.toggleGroceryItemWithInventorySync(
                                                                            MarkdownListItem(item.name, item.checked)
                                                                        )
                                                                    },
                                                                    colors = CheckboxDefaults.colors(
                                                                        checkedColor = colors.accentEmerald,
                                                                        uncheckedColor = colors.inkSecondary
                                                                    ),
                                                                    modifier = Modifier.size(28.dp)
                                                                )
                                                                Spacer(modifier = Modifier.width(8.dp))
                                                                Text(
                                                                    text = item.name,
                                                                    color = colors.inkPrimary,
                                                                    fontSize = 13.sp
                                                                )
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }

                                        TodayBentoPopup.COUNTDOWNS -> {
                                            var newTitle by remember { mutableStateOf("") }
                                            var newDateIso by remember { mutableStateOf(todayLocalDate.plusDays(3).toString()) }
                                            var newCategory by remember { mutableStateOf("milestone") }
                                            val activeTrackers = persistentTrackers
                                                .filter { !it.dismissed && it.targetDate >= todayDateStr }
                                                .sortedBy { it.targetDate }

                                            Text(
                                                text = "ADD COUNTDOWN TRACKER",
                                                color = colors.accentViolet,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                            OutlinedTextField(
                                                value = newTitle,
                                                onValueChange = { newTitle = it },
                                                placeholder = { Text("Package delivery, trip, deadline...", color = colors.inkMuted, fontSize = 12.sp) },
                                                singleLine = true,
                                                shape = RoundedCornerShape(10.dp),
                                                modifier = Modifier.fillMaxWidth(),
                                                colors = OutlinedTextFieldDefaults.colors(
                                                    focusedTextColor = colors.inkPrimary,
                                                    unfocusedTextColor = colors.inkPrimary,
                                                    focusedContainerColor = colors.glassInput,
                                                    unfocusedContainerColor = colors.glassInput,
                                                    focusedBorderColor = colors.accentViolet,
                                                    unfocusedBorderColor = colors.borderSubtle
                                                )
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                OutlinedTextField(
                                                    value = newDateIso,
                                                    onValueChange = { newDateIso = it },
                                                    label = { Text("Target Date (YYYY-MM-DD)", fontSize = 10.sp) },
                                                    singleLine = true,
                                                    shape = RoundedCornerShape(10.dp),
                                                    modifier = Modifier.weight(1f),
                                                    colors = OutlinedTextFieldDefaults.colors(
                                                        focusedTextColor = colors.inkPrimary,
                                                        unfocusedTextColor = colors.inkPrimary,
                                                        focusedContainerColor = colors.glassInput,
                                                        unfocusedContainerColor = colors.glassInput,
                                                        focusedBorderColor = colors.accentViolet,
                                                        unfocusedBorderColor = colors.borderSubtle
                                                    )
                                                )
                                                val parsedValidDate = runCatching { LocalDate.parse(newDateIso.trim()) }.getOrNull()
                                                val canAdd = newTitle.isNotBlank() && parsedValidDate != null
                                                Surface(
                                                    color = if (canAdd) colors.activePillBg else colors.glassRow,
                                                    shape = RoundedCornerShape(10.dp),
                                                    border = BorderStroke(1.dp, if (canAdd) colors.activePillBg else colors.borderSubtle),
                                                    modifier = Modifier
                                                        .tactilePressScale()
                                                        .clickable(enabled = canAdd) {
                                                            val item = PersistentTrackerItem(
                                                                id = "trk_${UUID.randomUUID().toString().take(8)}",
                                                                title = newTitle.trim(),
                                                                category = newCategory,
                                                                targetDate = parsedValidDate.toString(),
                                                                importance = 2,
                                                                source = "manual"
                                                            )
                                                            repository.upsertPersistentTracker(item)
                                                            scope.launch(Dispatchers.IO) {
                                                                planner.compileStationSitreps(todayLocalDate)
                                                            }
                                                            newTitle = ""
                                                        }
                                                ) {
                                                    Text(
                                                        text = "+ Add",
                                                        color = if (canAdd) colors.activePillInk else colors.inkMuted,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        maxLines = 1,
                                                        softWrap = false,
                                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 14.dp)
                                                    )
                                                }
                                            }
                                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                                listOf("milestone", "package", "travel").forEach { cat ->
                                                    val active = newCategory == cat
                                                    Surface(
                                                        color = if (active) colors.activePillBg else colors.glassRow,
                                                        shape = RoundedCornerShape(50),
                                                        border = BorderStroke(1.dp, if (active) colors.activePillBg else colors.borderSubtle),
                                                        modifier = Modifier.clickable { newCategory = cat }
                                                    ) {
                                                        Text(
                                                            text = cat.replaceFirstChar { it.titlecase(Locale.US) },
                                                            color = if (active) colors.activePillInk else colors.inkSecondary,
                                                            fontSize = 10.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                                        )
                                                    }
                                                }
                                            }

                                            HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

                                            if (activeTrackers.isEmpty()) {
                                                Text(
                                                    text = "No active countdowns right now. High-importance 30-day calendar milestones and entity key dates mirror here automatically.",
                                                    color = colors.inkMuted,
                                                    fontSize = 12.sp
                                                )
                                            } else {
                                                activeTrackers.forEach { tracker ->
                                                    val dLeft = runCatching {
                                                        ChronoUnit.DAYS.between(todayLocalDate, LocalDate.parse(tracker.targetDate)).toInt()
                                                    }.getOrDefault(0)
                                                    val dLabel = when {
                                                        dLeft <= 0 -> "Today"
                                                        dLeft == 1 -> "Tomorrow"
                                                        else -> "In ${dLeft}d"
                                                    }
                                                    Surface(
                                                        color = colors.glassRow,
                                                        shape = RoundedCornerShape(11.dp),
                                                        border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.35f)),
                                                        modifier = Modifier.fillMaxWidth()
                                                    ) {
                                                        Row(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(horizontal = 11.dp, vertical = 9.dp),
                                                            horizontalArrangement = Arrangement.SpaceBetween,
                                                            verticalAlignment = Alignment.CenterVertically
                                                        ) {
                                                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                                                Text(
                                                                    text = tracker.title,
                                                                    color = colors.inkPrimary,
                                                                    fontSize = 13.sp,
                                                                    fontWeight = FontWeight.Bold,
                                                                    maxLines = 1,
                                                                    overflow = TextOverflow.Ellipsis
                                                                )
                                                                Text(
                                                                    text = "$dLabel • ${tracker.targetDate} • ${tracker.category}",
                                                                    color = colors.inkSecondary,
                                                                    fontSize = 11.sp
                                                                )
                                                            }
                                                            Surface(
                                                                color = colors.glassInput,
                                                                shape = RoundedCornerShape(7.dp),
                                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                                modifier = Modifier
                                                                    .heightIn(min = 26.dp)
                                                                    .clickable { repository.dismissPersistentTracker(tracker.id) }
                                                            ) {
                                                                Box(
                                                                    contentAlignment = Alignment.Center,
                                                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                                                ) {
                                                                    Text(
                                                                        text = "Dismiss",
                                                                        color = colors.inkMuted,
                                                                        fontSize = 10.sp,
                                                                        fontWeight = FontWeight.Bold,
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
private fun TodayHabitQuickTile(
    habit: HabitItem,
    isDoneToday: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val scope = rememberCoroutineScope()
    val pulseScale = remember { Animatable(1f) }

    val fillColor = if (isDoneToday) {
        if (colors.isDark) colors.accentEmerald.copy(alpha = 0.24f) else colors.accentEmerald.copy(alpha = 0.16f)
    } else {
        colors.glassRow
    }
    val borderColor = if (isDoneToday) colors.accentEmerald else colors.borderSubtle

    Surface(
        color = fillColor,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .graphicsLayer {
                scaleX = pulseScale.value
                scaleY = pulseScale.value
            }
            .tactilePressScale(pressedScale = 0.96f)
            .clickable {
                onToggle()
                scope.launch {
                    pulseScale.snapTo(0.95f)
                    pulseScale.animateTo(
                        targetValue = 1f,
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMedium
                        )
                    )
                }
            }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 11.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = habit.name,
                color = if (isDoneToday) colors.inkPrimary else colors.inkSecondary,
                fontSize = 12.5.sp,
                fontWeight = if (isDoneToday) FontWeight.Bold else FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(end = 8.dp)
            )
            Surface(
                color = if (isDoneToday) colors.accentEmerald else Color.Transparent,
                shape = CircleShape,
                border = BorderStroke(1.2.dp, if (isDoneToday) colors.accentEmerald else colors.inkMuted),
                modifier = Modifier.size(22.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (isDoneToday) {
                        Text(
                            text = "✓",
                            color = if (colors.isDark) Color(0xFF0A0618) else Color.White,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CoSSpotlightChip(accentColor: Color) {
    val colors = LocalMarkColors.current
    Surface(
        color = accentColor.copy(alpha = if (colors.isDark) 0.22f else 0.14f),
        shape = RoundedCornerShape(50),
        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.65f))
    ) {
        Text(
            text = "✦ Spotlight",
            color = accentColor,
            fontSize = 8.5.sp,
            fontWeight = FontWeight.ExtraBold,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
        )
    }
}

@Composable
private fun BentoSquareTile(
    eyebrow: String,
    metric: String,
    metricSub: String,
    accentColor: Color,
    headlines: List<String>,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    isSpotlight: Boolean = false
) {
    val colors = LocalMarkColors.current
    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            if (isSpotlight) 1.6.dp else 1.dp,
            if (isSpotlight) accentColor.copy(alpha = 0.78f) else colors.borderSubtle
        ),
        modifier = modifier
            .heightIn(min = 126.dp)
            .tactilePressScale(pressedScale = 0.97f)
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f, fill = false)
                ) {
                    Text(
                        text = eyebrow,
                        color = accentColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isSpotlight) {
                        CoSSpotlightChip(accentColor = accentColor)
                    }
                }
                Text("↗", color = colors.inkMuted, fontSize = 11.sp)
            }

            Spacer(modifier = Modifier.height(6.dp))

            Row(
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(5.dp)
            ) {
                Text(
                    text = metric,
                    color = colors.inkPrimary,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1
                )
                Text(
                    text = metricSub,
                    color = colors.inkMuted,
                    fontSize = 10.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }

            Spacer(modifier = Modifier.height(6.dp))

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                headlines.take(2).forEach { line ->
                    Text(
                        text = line,
                        color = colors.inkSecondary,
                        fontSize = 11.5.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun BentoWidePillTile(
    eyebrow: String,
    badgeText: String,
    accentColor: Color,
    headlines: List<String>,
    onClick: () -> Unit,
    isSpotlight: Boolean = false,
    extraContent: @Composable ColumnScope.() -> Unit = {}
) {
    val colors = LocalMarkColors.current
    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            if (isSpotlight) 1.6.dp else 1.dp,
            if (isSpotlight) accentColor.copy(alpha = 0.78f) else colors.borderSubtle
        ),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale(pressedScale = 0.98f)
            .clickable { onClick() }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = eyebrow,
                        color = accentColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.sp
                    )
                    if (isSpotlight) {
                        CoSSpotlightChip(accentColor = accentColor)
                    }
                }
                Surface(
                    color = accentColor.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, accentColor.copy(alpha = 0.42f))
                ) {
                    Text(
                        text = "$badgeText ↗",
                        color = accentColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                    )
                }
            }
            headlines.take(2).forEach { line ->
                Text(
                    text = "• $line",
                    color = colors.inkPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            extraContent()
        }
    }
}

@Composable
private fun ProposedSlotCompactStrip(
    task: TaskItem,
    extraCount: Int,
    onApprove: () -> Unit,
    onMove: (String) -> Unit
) {
    val colors = LocalMarkColors.current
    var showMoveMenu by remember { mutableStateOf(false) }
    val dayOptions = listOf("Today", "Tomorrow", "Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    Surface(
        color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.48f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = "PROPOSED SLOT • ${task.assignedDay.ifBlank { task.scheduledDate }}" +
                        if (extraCount > 0) " (+$extraCount)" else "",
                    color = colors.accentAmber,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                Text(
                    text = task.title,
                    color = colors.inkPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                Surface(
                    color = colors.accentEmerald.copy(alpha = 0.20f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.accentEmerald),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onApprove() }
                ) {
                    Text(
                        text = "Approve",
                        color = colors.accentEmerald,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }
                Box {
                    Surface(
                        color = colors.inactivePillBg,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { showMoveMenu = true }
                    ) {
                        Text(
                            text = "Move ▾",
                            color = colors.inkPrimary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    DropdownMenu(expanded = showMoveMenu, onDismissRequest = { showMoveMenu = false }) {
                        dayOptions.forEach { d ->
                            DropdownMenuItem(
                                text = { Text(d) },
                                onClick = {
                                    showMoveMenu = false
                                    onMove(d)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HorizonRadarPopupRow(item: HorizonRadarItem) {
    val colors = LocalMarkColors.current
    val tierColor = when (item.tier.uppercase(Locale.US)) {
        "HIGH_LEAD" -> colors.accentCoral
        "PREP_HEAVY" -> colors.accentAmber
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
            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                Text(
                    text = item.title,
                    color = colors.inkPrimary,
                    fontSize = 13.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = listOfNotNull(
                        item.dateIso.takeIf { it.isNotBlank() },
                        item.tier.replace('_', ' '),
                        item.note.takeIf { it.isNotBlank() }
                    ).joinToString(" • "),
                    color = colors.inkSecondary,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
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
private fun FrostedCalendarEventRow(event: CalendarEventItem) {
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
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = event.title,
                    color = colors.inkPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val subtitle = listOfNotNull(
                    event.location.takeIf { it.isNotBlank() }?.let { "📍 $it" },
                    event.calendarName.takeIf { it.isNotBlank() }?.let { "📅 $it" }
                ).joinToString("  •  ")
                if (subtitle.isNotBlank()) {
                    Text(
                        text = subtitle,
                        color = colors.inkSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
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

@Composable
private fun FrostedChoreRow(
    chore: ChoreItem,
    todayIso: String,
    onCheckOff: () -> Unit,
    onConvertToTask: () -> Unit,
    onDayChange: (String) -> Unit
) {
    val colors = LocalMarkColors.current
    var showDayMenu by remember { mutableStateOf(false) }
    val doneToday = chore.lastCompleted.trim() == todayIso
    val dayOptions = listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")

    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = if (colors.isDark) 0.40f else 0.32f)),
        modifier = Modifier.fillMaxWidth()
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
                modifier = Modifier.weight(1f)
            ) {
                Checkbox(
                    checked = doneToday,
                    onCheckedChange = { onCheckOff() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = colors.accentEmerald,
                        uncheckedColor = colors.inkSecondary
                    )
                )
                Column(modifier = Modifier.padding(start = 6.dp)) {
                    Text(
                        text = chore.title,
                        color = if (doneToday) colors.inkMuted else colors.inkPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    val unitStr = if (chore.intervalCount == 1 && chore.intervalUnit.endsWith("s", ignoreCase = true)) {
                        chore.intervalUnit.dropLast(1)
                    } else {
                        chore.intervalUnit
                    }
                    Text(
                        text = "🔁 Every ${chore.intervalCount} $unitStr",
                        color = colors.accentEmerald,
                        fontSize = 11.sp
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.20f else 0.10f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .heightIn(min = 26.dp)
                        .tactilePressScale()
                        .clickable { onConvertToTask() }
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    ) {
                        Text(
                            text = "→ 1-Off",
                            color = colors.accentViolet,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }

                Box {
                    Surface(
                        color = colors.inactivePillBg,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .heightIn(min = 26.dp)
                            .tactilePressScale()
                            .clickable { showDayMenu = true }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = "${chore.assignedDay.ifBlank { "Sat" }} ▾",
                                color = colors.accentCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                    DropdownMenu(expanded = showDayMenu, onDismissRequest = { showDayMenu = false }) {
                        dayOptions.forEach { d ->
                            DropdownMenuItem(
                                text = { Text(d) },
                                onClick = {
                                    showDayMenu = false
                                    onDayChange(d)
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}
