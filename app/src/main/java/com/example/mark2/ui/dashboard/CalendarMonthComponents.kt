package com.example.mark2.ui.dashboard

import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import com.example.mark2.core.ScheduleTimeFormatter
import com.example.mark2.data.CalendarEventItem
import com.example.mark2.data.ChoreItem
import com.example.mark2.data.DeviceCalendarEvent
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.Planner
import com.example.mark2.domain.SituationCompiler
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

internal enum class CalendarChipKind {
    EVENT,
    TASK,
    CHORE
}

internal data class CalendarCellChip(
    val label: String,
    val kind: CalendarChipKind
)

/**
 * Returns the contiguous Monday-start visible month grid dates for [yearMonth]
 * (always 28, 35, or 42 dates, beginning on Monday and ending on Sunday).
 */
internal fun buildMondayStartMonthGrid(yearMonth: YearMonth): List<LocalDate> {
    val start = yearMonth.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val end = yearMonth.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
    val days = mutableListOf<LocalDate>()
    var cur = start
    while (!cur.isAfter(end)) {
        days.add(cur)
        cur = cur.plusDays(1)
    }
    return days
}

/**
 * Computes the Monday-anchored week offset of [targetDate] relative to [referenceToday].
 */
internal fun computeWeekOffsetForDate(targetDate: LocalDate, referenceToday: LocalDate): Int {
    val refMonday = referenceToday.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val targetMonday = targetDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    return ChronoUnit.WEEKS.between(refMonday, targetMonday).toInt()
}

/**
 * Formats a compact shift tag for dense Hobonichi month cells (e.g. "Off", "★Off", "8a", "★10a").
 */
internal fun formatCompactShiftTag(shift: String, isOff: Boolean, isOverride: Boolean): String {
    val prefix = if (isOverride) "★" else ""
    return if (isOff) {
        "${prefix}Off"
    } else {
        val startToken = shift.substringBefore("-").trim().ifBlank { shift.trim() }
        "$prefix$startToken"
    }
}

/**
 * Strictly matches active tasks to [date] by ISO `scheduledDate`.
 * Legacy tasks with a blank `scheduledDate` fall back to weekday matching ONLY within
 * [logicalToday]'s current Monday–Sunday week so they never repeat across 4–5 rows of a month.
 */
internal fun filterTasksForCalendarDate(
    activeTasks: List<TaskItem>,
    date: LocalDate,
    logicalToday: LocalDate
): List<TaskItem> {
    val dateIso = date.toString()
    val dayShort = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
    val weekStart = logicalToday.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    val weekEnd = weekStart.plusDays(6)
    val isInCurrentWeek = !date.isBefore(weekStart) && !date.isAfter(weekEnd)

    return activeTasks.filter { task ->
        if (task.isBenched || task.completed) return@filter false
        when {
            task.scheduledDate.isNotBlank() -> task.scheduledDate == dateIso
            isInCurrentWeek -> task.assignedDay.contains(dayShort, ignoreCase = true)
            else -> false
        }
    }
}

/**
 * Returns chores to surface on [date]: strictly hides past dates, surfaces chores on off days
 * (and any chore explicitly pinned via `nextDue == dateIso`), delegating recurrence rules
 * directly to [Planner.isChoreDueForDay].
 */
internal fun filterChoresForCalendarDate(
    chores: List<ChoreItem>,
    date: LocalDate,
    logicalToday: LocalDate,
    isOffDay: Boolean,
    offDays: List<String>
): List<ChoreItem> {
    if (date.isBefore(logicalToday)) return emptyList()
    val dateIso = date.toString()
    val dayShort = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.US)
    val effectiveOffDays = offDays.ifEmpty { listOf("Sat", "Sun") }

    return chores.filter { chore ->
        if (!isOffDay && chore.nextDue.trim() != dateIso) return@filter false
        Planner.isChoreDueForDay(
            chore = chore,
            dayShort = dayShort,
            dateIso = dateIso,
            isTargetToday = date == logicalToday,
            isTargetOffDay = isOffDay,
            offDays = effectiveOffDays
        )
    }
}

/**
 * Builds ordered day-cell chips: Events (amber) -> Tasks (violet) -> Chores (emerald).
 */
internal fun buildDayCellChips(
    events: List<CalendarEventItem>,
    tasks: List<TaskItem>,
    chores: List<ChoreItem>
): List<CalendarCellChip> = buildList {
    events.forEach { add(CalendarCellChip(it.title, CalendarChipKind.EVENT)) }
    tasks.forEach { add(CalendarCellChip(it.title, CalendarChipKind.TASK)) }
    chores.forEach { add(CalendarCellChip(it.title, CalendarChipKind.CHORE)) }
}

internal fun computeEndTimeLabel(
    startHour24: Int,
    startMinute: Int,
    durationMinutes: Int,
    is24Hour: Boolean
): String {
    val end = LocalTime.of(startHour24.coerceIn(0, 23), startMinute.coerceIn(0, 59))
        .plusMinutes(durationMinutes.toLong().coerceAtLeast(15L))
    return ScheduleTimeFormatter.formatTimeForDisplay(end.hour, end.minute, is24Hour)
}

@Composable
internal fun ExpandableMonthGridBody(
    repository: VaultRepository,
    displayedMonth: YearMonth,
    logicalToday: LocalDate,
    selectedDate: LocalDate?,
    workSchedule: Map<String, String>,
    scheduleOverrides: Map<String, String>,
    activeTasks: List<TaskItem>,
    chores: List<ChoreItem>,
    extraDeviceEvents: List<DeviceCalendarEvent>,
    onDayTapped: (LocalDate) -> Unit,
    onAdjacentMonthDayTapped: (LocalDate) -> Unit,
    onCellBoundsCaptured: (LocalDate, Rect) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val localCalendarEvents by repository.calendarEvents.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val workCalId = preferences.calendarWorkShiftId
    val offDays = remember(workSchedule) {
        workSchedule.filterValues { it.equals("Off", ignoreCase = true) }.keys.toList()
    }

    val weeks = remember(displayedMonth) {
        buildMondayStartMonthGrid(displayedMonth).chunked(7)
    }
    val cellHeight = if (weeks.size >= 6) 68.dp else 74.dp

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        // Monday-start weekday headers
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("M", "T", "W", "T", "F", "S", "S").forEach { label ->
                Text(
                    text = label,
                    color = colors.inkMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.weight(1f)
                )
            }
        }

        // Compact Option B Hobonichi week rows
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            weeks.forEach { week ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(3.dp)
                ) {
                    week.forEach { date ->
                        val inMonth = YearMonth.from(date) == displayedMonth
                        val dateIso = date.toString()
                        val isToday = date == logicalToday
                        val isSelected = date == selectedDate

                        val (shift, isOverride) = remember(
                            date, workSchedule, scheduleOverrides, deviceCalendarEvents, extraDeviceEvents, workCalId, preferences.calendarWorkShiftKeyword
                        ) {
                            SituationCompiler.resolveShiftForDate(repository, date, extraDeviceEvents)
                        }
                        val isOff = shift.equals("Off", ignoreCase = true)
                        val dayEvents = remember(
                            dateIso, localCalendarEvents, deviceCalendarEvents, extraDeviceEvents, workCalId, preferences.calendarWorkShiftKeyword
                        ) {
                            repository.getMergedEventsForDate(dateIso, extraDeviceEvents)
                                .filterNot {
                                    SituationCompiler.isWorkShiftEvent(
                                        calendarId = it.calendarId,
                                        title = it.title,
                                        preferences = preferences
                                    )
                                }
                        }
                        val dayTasks = remember(activeTasks, date, logicalToday) {
                            filterTasksForCalendarDate(activeTasks, date, logicalToday)
                        }
                        val dayChores = remember(chores, date, logicalToday, isOff, offDays) {
                            if (inMonth) {
                                filterChoresForCalendarDate(chores, date, logicalToday, isOff, offDays)
                            } else {
                                emptyList()
                            }
                        }
                        val chips = remember(dayEvents, dayTasks, dayChores) {
                            if (inMonth) buildDayCellChips(dayEvents, dayTasks, dayChores) else emptyList()
                        }

                        val cellBg = when {
                            inMonth && isOff -> colors.accentEmerald.copy(alpha = if (colors.isDark) 0.13f else 0.10f)
                            inMonth -> colors.glassRow.copy(alpha = if (colors.isDark) 0.52f else 0.48f)
                            else -> Color.Transparent
                        }
                        val cellBorder = when {
                            isSelected || isToday -> BorderStroke(1.5.dp, colors.accentCyan)
                            inMonth -> BorderStroke(0.5.dp, colors.borderSubtle)
                            else -> null
                        }

                        Surface(
                            color = cellBg,
                            shape = RoundedCornerShape(6.dp),
                            border = cellBorder,
                            modifier = Modifier
                                .weight(1f)
                                .height(cellHeight)
                                .onGloballyPositioned { coords ->
                                    onCellBoundsCaptured(date, coords.boundsInRoot())
                                }
                                .tactilePressScale(pressedScale = 0.96f)
                                .clickable {
                                    if (inMonth) {
                                        onDayTapped(date)
                                    } else {
                                        onAdjacentMonthDayTapped(date)
                                    }
                                }
                        ) {
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(3.dp),
                                verticalArrangement = Arrangement.spacedBy(2.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(if (isToday) colors.accentCyan else Color.Transparent)
                                            .padding(horizontal = if (isToday) 4.dp else 1.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = date.dayOfMonth.toString(),
                                            color = when {
                                                !inMonth -> colors.inkMuted.copy(alpha = 0.35f)
                                                isToday -> colors.activePillInk
                                                else -> colors.inkPrimary
                                            },
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                    if (inMonth) {
                                        Text(
                                            text = formatCompactShiftTag(shift, isOff, isOverride),
                                            color = if (isOff) colors.accentEmerald else colors.inkMuted,
                                            fontSize = 7.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Clip
                                        )
                                    }
                                }

                                if (inMonth) {
                                    chips.take(2).forEach { chip ->
                                        val chipBg = when (chip.kind) {
                                            CalendarChipKind.EVENT -> colors.accentAmber.copy(alpha = if (colors.isDark) 0.25f else 0.18f)
                                            CalendarChipKind.TASK -> colors.accentViolet.copy(alpha = if (colors.isDark) 0.24f else 0.16f)
                                            CalendarChipKind.CHORE -> colors.accentEmerald.copy(alpha = if (colors.isDark) 0.24f else 0.16f)
                                        }
                                        Surface(
                                            color = chipBg,
                                            shape = RoundedCornerShape(3.dp),
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Text(
                                                text = chip.label,
                                                color = colors.inkPrimary,
                                                fontSize = 7.5.sp,
                                                lineHeight = 9.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                modifier = Modifier.padding(horizontal = 2.dp, vertical = 1.dp)
                                            )
                                        }
                                    }
                                    if (chips.size > 2) {
                                        Text(
                                            text = "+${chips.size - 2} more",
                                            color = colors.accentCyan,
                                            fontSize = 7.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Compact legend footer
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            CalendarLegendItem(color = colors.accentAmber, label = "Event")
            CalendarLegendItem(color = colors.accentViolet, label = "Task")
            CalendarLegendItem(color = colors.accentEmerald, label = "Off / Chore")
        }
    }
}

@Composable
private fun CalendarLegendItem(color: Color, label: String) {
    val colors = LocalMarkColors.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(color)
        )
        Text(text = label, color = colors.inkMuted, fontSize = 10.sp)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun CalendarDayAgendaPopupOverlay(
    selectedDate: LocalDate?,
    sourceCellBoundsInRoot: Rect?,
    overlayBoundsInRoot: Rect,
    repository: VaultRepository,
    workSchedule: Map<String, String>,
    scheduleOverrides: Map<String, String>,
    activeTasks: List<TaskItem>,
    chores: List<ChoreItem>,
    logicalToday: LocalDate,
    extraDeviceEvents: List<DeviceCalendarEvent>,
    dismissTriggerTick: Int = 0,
    onDismiss: () -> Unit,
    onJumpToWeek: (LocalDate) -> Unit,
    onTaskDateChange: (TaskItem, LocalDate) -> Unit,
    onEventAdded: (YearMonth) -> Unit,
    onTaskDelete: (TaskItem) -> Unit = { task -> repository.deleteTask(task) }
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotionEnabled()
    val is24Hour = remember(context) { ScheduleTimeFormatter.isDevice24Hour(context) }

    val popupProgress = remember { Animatable(0f) }
    var displayedDate by remember { mutableStateOf<LocalDate?>(null) }
    var isDismissing by remember { mutableStateOf(false) }
    var modalSize by remember { mutableStateOf(IntSize.Zero) }

    fun dismissWithAnimation(afterDismiss: () -> Unit = onDismiss) {
        if (isDismissing) return
        isDismissing = true
        if (reducedMotion) {
            isDismissing = false
            displayedDate = null
            afterDismiss()
        } else {
            scope.launch {
                popupProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)
                )
                isDismissing = false
                displayedDate = null
                afterDismiss()
            }
        }
    }

    LaunchedEffect(selectedDate) {
        if (selectedDate != null) {
            displayedDate = selectedDate
            isDismissing = false
            if (reducedMotion) {
                popupProgress.snapTo(1f)
            } else {
                popupProgress.snapTo(0f)
                popupProgress.animateTo(
                    targetValue = 1f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow
                    )
                )
            }
        } else if (displayedDate != null && !isDismissing) {
            popupProgress.snapTo(0f)
            displayedDate = null
        }
    }

    LaunchedEffect(dismissTriggerTick) {
        if (dismissTriggerTick > 0 && displayedDate != null) {
            dismissWithAnimation()
        }
    }

    val activeDate = displayedDate ?: return

    val localCalendarEvents by repository.calendarEvents.collectAsState()
    val deviceCalendarEvents by repository.deviceCalendarEvents.collectAsState()
    val preferences by repository.preferences.collectAsState()
    val workCalId = preferences.calendarWorkShiftId
    val offDays = remember(workSchedule) {
        workSchedule.filterValues { it.equals("Off", ignoreCase = true) }.keys.toList()
    }

    val dateIso = activeDate.toString()
    val (shift, isOverride) = remember(
        activeDate, workSchedule, scheduleOverrides, deviceCalendarEvents, extraDeviceEvents, workCalId, preferences.calendarWorkShiftKeyword
    ) {
        SituationCompiler.resolveShiftForDate(repository, activeDate, extraDeviceEvents)
    }
    val isOff = shift.equals("Off", ignoreCase = true)
    val dayEvents = remember(
        dateIso, localCalendarEvents, deviceCalendarEvents, extraDeviceEvents, workCalId, preferences.calendarWorkShiftKeyword
    ) {
        repository.getMergedEventsForDate(dateIso, extraDeviceEvents)
            .filterNot {
                SituationCompiler.isWorkShiftEvent(
                    calendarId = it.calendarId,
                    title = it.title,
                    preferences = preferences
                )
            }
    }
    val dayTasks = remember(activeTasks, activeDate, logicalToday) {
        filterTasksForCalendarDate(activeTasks, activeDate, logicalToday)
    }
    val dayChores = remember(chores, activeDate, logicalToday, isOff, offDays) {
        filterChoresForCalendarDate(chores, activeDate, logicalToday, isOff, offDays)
    }

    val weekMonday = remember(activeDate) {
        activeDate.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
    }
    val weekDates = remember(weekMonday) { (0L..6L).map { weekMonday.plusDays(it) } }
    val fullDateFmt = remember { DateTimeFormatter.ofPattern("EEE, MMM d, yyyy", Locale.US) }
    val shortDateFmt = remember { DateTimeFormatter.ofPattern("EEE, MMM d", Locale.US) }
    val chipDateFmt = remember { DateTimeFormatter.ofPattern("MMM d", Locale.US) }
    val menuDateFmt = remember { DateTimeFormatter.ofPattern("EEE M/d", Locale.US) }

    // Inline pinned-day event composer state
    var composerExpanded by remember(activeDate) { mutableStateOf(dayEvents.isEmpty() && dayTasks.isEmpty() && dayChores.isEmpty()) }
    var eventTitle by remember(activeDate) { mutableStateOf("") }
    var eventLocation by remember(activeDate) { mutableStateOf("") }
    var isAllDay by remember(activeDate) { mutableStateOf(false) }
    val defaultHour = remember(activeDate) { (LocalTime.now().hour + 1) % 24 }
    var startHour24 by remember(activeDate) { mutableIntStateOf(defaultHour) }
    var startMinute by remember(activeDate) { mutableIntStateOf(0) }
    var durationMinutes by remember(activeDate) { mutableIntStateOf(60) }
    var isSavingEvent by remember(activeDate) { mutableStateOf(false) }

    val progress = popupProgress.value

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.scrim.copy(alpha = colors.scrim.alpha * progress))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { dismissWithAnimation() },
        contentAlignment = Alignment.Center
    ) {
        Surface(
            color = Color.Transparent,
            shape = RoundedCornerShape(22.dp),
            border = BorderStroke(1.dp, colors.borderStrong),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 18.dp)
                .heightIn(max = 640.dp)
                .imePadding()
                .onSizeChanged { modalSize = it }
                .graphicsLayer {
                    val hasBounds = sourceCellBoundsInRoot != null &&
                        overlayBoundsInRoot.width > 1f &&
                        overlayBoundsInRoot.height > 1f &&
                        modalSize.width > 1 &&
                        modalSize.height > 1
                    if (hasBounds) {
                        val cell = sourceCellBoundsInRoot!!
                        val localLeft = cell.left - overlayBoundsInRoot.left
                        val localTop = cell.top - overlayBoundsInRoot.top
                        val localCenterX = localLeft + cell.width / 2f
                        val localCenterY = localTop + cell.height / 2f
                        val targetCenterX = overlayBoundsInRoot.width / 2f
                        val targetCenterY = overlayBoundsInRoot.height / 2f

                        val startScaleX = (cell.width / modalSize.width.toFloat()).coerceIn(0.16f, 0.5f)
                        val startScaleY = (cell.height / modalSize.height.toFloat()).coerceIn(0.12f, 0.5f)
                        scaleX = lerp(startScaleX, 1f, progress)
                        scaleY = lerp(startScaleY, 1f, progress)
                        translationX = lerp(localCenterX - targetCenterX, 0f, progress)
                        translationY = lerp(localCenterY - targetCenterY, 0f, progress)
                    } else {
                        val fallbackScale = lerp(0.92f, 1f, progress)
                        scaleX = fallbackScale
                        scaleY = fallbackScale
                    }
                    alpha = (progress * 2.2f).coerceIn(0f, 1f)
                }
                .markBlur(
                    tintColor = colors.modalBg,
                    blurRadiusDp = 24.dp,
                    tintAlpha = if (colors.isDark) 0.90f else 0.94f,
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
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(end = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        Text(
                            text = activeDate.format(fullDateFmt),
                            color = colors.inkPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Surface(
                                color = if (isOff) {
                                    colors.accentEmerald.copy(alpha = if (colors.isDark) 0.18f else 0.13f)
                                } else {
                                    colors.accentAmber.copy(alpha = if (colors.isDark) 0.18f else 0.13f)
                                },
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                val label = when {
                                    isOff && isOverride -> "Open Day (Updated)"
                                    isOff -> "Open Day"
                                    isOverride -> "$shift (Updated)"
                                    else -> shift
                                }
                                Text(
                                    text = label,
                                    color = if (isOff) colors.accentEmerald else colors.accentAmber,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                                )
                            }
                            Text(
                                text = "Open week ↗",
                                color = colors.accentCyan,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable {
                                        dismissWithAnimation { onJumpToWeek(activeDate) }
                                    }
                            )
                        }
                    }

                    Surface(
                        color = colors.inactivePillBg,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier
                            .size(30.dp)
                            .tactilePressScale()
                            .clickable { dismissWithAnimation() }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Text("✕", color = colors.inkPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

                // Scrollable Agenda Body + Inline Pinned-Day Composer
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // EVENTS
                    Text(
                        text = "EVENTS",
                        color = colors.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp
                    )
                    if (dayEvents.isEmpty()) {
                        Text(
                            text = "No events scheduled",
                            color = colors.inkMuted,
                            fontSize = 11.sp
                        )
                    } else {
                        dayEvents.forEach { ev ->
                            val timeLabel = when {
                                ev.allDay || ev.startTime.equals("All-day", ignoreCase = true) -> "All-day"
                                ev.endTime.isNotBlank() -> "${ev.startTime} – ${ev.endTime}"
                                else -> ev.startTime.ifBlank { "All-day" }
                            }
                            Surface(
                                color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.42f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 8.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp)
                                    ) {
                                        Text(
                                            text = ev.title,
                                            color = colors.inkPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        val subtitle = listOfNotNull(
                                            ev.location.takeIf { it.isNotBlank() },
                                            ev.calendarName.takeIf { it.isNotBlank() }
                                        ).joinToString(" • ")
                                        if (subtitle.isNotBlank()) {
                                            Text(
                                                text = subtitle,
                                                color = colors.inkSecondary,
                                                fontSize = 10.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    Text(
                                        text = timeLabel,
                                        color = colors.accentAmber,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                }
                            }
                        }
                    }

                    // TASKS
                    Text(
                        text = "TASKS",
                        color = colors.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp
                    )
                    if (dayTasks.isEmpty()) {
                        Text(
                            text = "No tasks pinned to this day",
                            color = colors.inkMuted,
                            fontSize = 11.sp
                        )
                    } else {
                        dayTasks.forEach { task ->
                            var showMoveMenu by remember(task.title, task.created, dateIso) { mutableStateOf(false) }
                            Box {
                                Surface(
                                    color = colors.glassCardElevated,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "• ${task.title}",
                                            color = colors.inkPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            modifier = Modifier
                                                .weight(1f)
                                                .padding(end = 8.dp)
                                        )
                                        Row(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Surface(
                                                color = colors.glassRow,
                                                shape = RoundedCornerShape(6.dp),
                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier.clickable { showMoveMenu = true }
                                            ) {
                                                Text(
                                                    text = "Move ▾",
                                                    color = colors.accentViolet,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                                )
                                            }
                                            Surface(
                                                color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.16f else 0.11f),
                                                shape = RoundedCornerShape(6.dp),
                                                border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.45f)),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable {
                                                        onTaskDelete(task)
                                                        Toast.makeText(
                                                            context,
                                                            "Deleted '${task.title}'",
                                                            Toast.LENGTH_SHORT
                                                        ).show()
                                                    }
                                            ) {
                                                Text(
                                                    text = "Delete",
                                                    color = colors.accentCoral,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                                DropdownMenu(
                                    expanded = showMoveMenu,
                                    onDismissRequest = { showMoveMenu = false }
                                ) {
                                    weekDates.forEach { targetDate ->
                                        DropdownMenuItem(
                                            text = { Text(targetDate.format(menuDateFmt)) },
                                            onClick = {
                                                onTaskDateChange(task, targetDate)
                                                showMoveMenu = false
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    // OFF-DAY CHORES
                    if (dayChores.isNotEmpty()) {
                        Text(
                            text = if (isOff) "OFF-DAY CHORES" else "CHORES DUE",
                            color = colors.inkMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            dayChores.forEach { chore ->
                                val cadence = ChoreItem.formatIntervalPhrase(chore.intervalCount, chore.intervalUnit)
                                Surface(
                                    color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                                    shape = RoundedCornerShape(8.dp),
                                    border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.42f)),
                                    modifier = Modifier.clickable(enabled = activeDate == logicalToday) {
                                        repository.toggleChoreCompletion(chore)
                                    }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                                    ) {
                                        Text(
                                            text = chore.title,
                                            color = colors.inkPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        if (activeDate != logicalToday) {
                                            Text(
                                                text = "· $cadence",
                                                color = colors.accentEmerald,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    HorizontalDivider(color = colors.borderSubtle, thickness = 1.dp)

                    // Inline Pinned-Day Event Composer
                    Surface(
                        color = colors.glassCard,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .animateContentSize(
                                animationSpec = spring(
                                    dampingRatio = Spring.DampingRatioNoBouncy,
                                    stiffness = Spring.StiffnessMediumLow
                                )
                            )
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { composerExpanded = !composerExpanded },
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = if (composerExpanded) {
                                        "+ Add Event • Pinned to ${activeDate.format(chipDateFmt)}"
                                    } else {
                                        "+ Add Event for ${activeDate.format(chipDateFmt)}"
                                    },
                                    color = colors.accentAmber,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                if (composerExpanded) {
                                    Surface(
                                        color = if (isAllDay) {
                                            colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                                        } else {
                                            colors.glassRow
                                        },
                                        shape = RoundedCornerShape(6.dp),
                                        border = BorderStroke(
                                            1.dp,
                                            if (isAllDay) colors.accentCyan else colors.borderSubtle
                                        ),
                                        modifier = Modifier.clickable { isAllDay = !isAllDay }
                                    ) {
                                        Text(
                                            text = "All-day",
                                            color = if (isAllDay) colors.accentCyan else colors.inkSecondary,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Bold,
                                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                        )
                                    }
                                } else {
                                    Text(
                                        text = "▾",
                                        color = colors.accentAmber,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            if (composerExpanded) {
                                val textFieldColors = OutlinedTextFieldDefaults.colors(
                                    focusedContainerColor = colors.glassInput,
                                    unfocusedContainerColor = colors.glassInput,
                                    focusedTextColor = colors.inkPrimary,
                                    unfocusedTextColor = colors.inkPrimary,
                                    focusedBorderColor = colors.accentCyan,
                                    unfocusedBorderColor = colors.borderSubtle,
                                    cursorColor = colors.accentCyan,
                                    focusedPlaceholderColor = colors.inkMuted,
                                    unfocusedPlaceholderColor = colors.inkMuted
                                )

                                OutlinedTextField(
                                    value = eventTitle,
                                    onValueChange = { eventTitle = it },
                                    placeholder = { Text("Event title...", fontSize = 12.sp) },
                                    singleLine = true,
                                    colors = textFieldColors,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                if (!isAllDay) {
                                    val startLabel = ScheduleTimeFormatter.formatTimeForDisplay(startHour24, startMinute, is24Hour)
                                    val durationLabel = when (durationMinutes) {
                                        30 -> "30m"
                                        120 -> "2h"
                                        else -> "1h"
                                    }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            color = colors.glassInput,
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, colors.borderSubtle),
                                            modifier = Modifier
                                                .weight(1f)
                                                .clickable {
                                                    showNativeTimePicker(
                                                        context = context,
                                                        isDark = colors.isDark,
                                                        initialHour = startHour24,
                                                        initialMinute = startMinute
                                                    ) { h, m ->
                                                        startHour24 = h
                                                        startMinute = m
                                                    }
                                                }
                                        ) {
                                            Text(
                                                text = "$startLabel ($durationLabel)",
                                                color = colors.inkPrimary,
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 9.dp)
                                            )
                                        }

                                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                            listOf(30 to "30m", 60 to "1h", 120 to "2h").forEach { (mins, label) ->
                                                val selected = durationMinutes == mins
                                                Surface(
                                                    color = if (selected) {
                                                        colors.accentCyan.copy(alpha = if (colors.isDark) 0.22f else 0.14f)
                                                    } else {
                                                        colors.glassRow
                                                    },
                                                    shape = RoundedCornerShape(7.dp),
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (selected) colors.accentCyan else colors.borderSubtle
                                                    ),
                                                    modifier = Modifier.clickable { durationMinutes = mins }
                                                ) {
                                                    Text(
                                                        text = label,
                                                        color = if (selected) colors.accentCyan else colors.inkSecondary,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = eventLocation,
                                    onValueChange = { eventLocation = it },
                                    placeholder = { Text("Location (optional)", fontSize = 11.sp) },
                                    singleLine = true,
                                    colors = textFieldColors,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                val canSave = eventTitle.isNotBlank() && !isSavingEvent
                                Surface(
                                    color = if (canSave) colors.accentCyan else colors.inactivePillBg,
                                    shape = RoundedCornerShape(9.dp),
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .tactilePressScale()
                                        .clickable(enabled = canSave) {
                                            val cleanTitle = eventTitle.trim()
                                            val startLabel = if (isAllDay) {
                                                "All-day"
                                            } else {
                                                ScheduleTimeFormatter.formatTimeForDisplay(startHour24, startMinute, is24Hour)
                                            }
                                            val endLabel = if (isAllDay) {
                                                ""
                                            } else {
                                                computeEndTimeLabel(startHour24, startMinute, durationMinutes, is24Hour)
                                            }
                                            val event = CalendarEventItem(
                                                title = cleanTitle,
                                                date = activeDate.toString(),
                                                startTime = startLabel,
                                                endTime = endLabel,
                                                allDay = isAllDay,
                                                location = eventLocation.trim(),
                                                created = logicalToday.toString()
                                            )
                                            isSavingEvent = true
                                            scope.launch {
                                                withContext(Dispatchers.IO) {
                                                    repository.addCalendarEvent(event, durationMinutes = durationMinutes)
                                                }
                                                onEventAdded(YearMonth.from(activeDate))
                                                eventTitle = ""
                                                eventLocation = ""
                                                isSavingEvent = false
                                                composerExpanded = false
                                                Toast.makeText(
                                                    context,
                                                    "Pinned to ${activeDate.format(chipDateFmt)}",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                ) {
                                    Text(
                                        text = if (isSavingEvent) {
                                            "Pinning..."
                                        } else {
                                            "Pin Event to ${activeDate.format(shortDateFmt)}"
                                        },
                                        color = if (canSave) colors.activePillInk else colors.inkMuted,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        textAlign = TextAlign.Center,
                                        modifier = Modifier.padding(vertical = 9.dp)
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
