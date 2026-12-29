package com.example.mark2.ui.dashboard

import android.Manifest
import android.app.DatePickerDialog
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.ContextCompat
import com.example.mark2.data.BriefTagMetadata
import com.example.mark2.data.CoachTelemetrySnapshot
import com.example.mark2.data.DeskMetadataCodec
import com.example.mark2.data.DeskPillar
import com.example.mark2.data.EditorialQueueItem
import com.example.mark2.data.FilteredDeskBriefs
import com.example.mark2.data.MarkPreferences
import com.example.mark2.data.MilestoneSubStep
import com.example.mark2.data.OdysseusProject
import com.example.mark2.data.ProjectCreatorSlide
import com.example.mark2.data.ProjectCreatorSlideshowEngine
import com.example.mark2.data.ProjectCreatorSlideshowState
import com.example.mark2.data.ProjectDeadline
import com.example.mark2.data.ProjectDetailTab
import com.example.mark2.data.ProjectMilestone
import com.example.mark2.data.ProjectPurposePreset
import com.example.mark2.data.ProjectTrackerMetric
import com.example.mark2.data.ResolvedProjectNote
import com.example.mark2.data.VaultFileStore
import com.example.mark2.domain.MarkStation
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.MarkVoiceEngine
import com.example.mark2.llm.OfflineAudioRecorder
import com.example.mark2.ui.components.MarkContinuousWeightSlider
import com.example.mark2.ui.components.MarkGlassCard
import com.example.mark2.ui.components.MarkTactileButton
import com.example.mark2.ui.components.MarkTactileButtonVariant
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkColors
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale
import java.util.UUID

// =========================================================================
// COACH OPT-IN METRIC HELPERS
// =========================================================================

internal data class CoachMetricPreset(
    val key: String,
    val label: String,
    val unit: String,
    val defaultTarget: Double
)

internal val DESK_COACH_METRIC_PRESETS = listOf(
    CoachMetricPreset("run_miles_7d", "7d Run Miles", "mi", 15.0),
    CoachMetricPreset("sleep_avg_7d", "7d Avg Sleep", "hrs", 8.0),
    CoachMetricPreset("habit_pct_7d", "7d Habit Rate", "%", 85.0),
    CoachMetricPreset("steps_7d", "7d Steps", "steps", 50000.0)
)

internal fun resolveTrackerDisplayValue(
    tracker: ProjectTrackerMetric,
    telemetry: CoachTelemetrySnapshot
): Pair<Double, String> = when (tracker.coachMetricKey.trim().lowercase(Locale.US)) {
    "run_miles_7d" -> telemetry.sevenDayRunMiles to (tracker.unit.ifBlank { "mi" })
    "sleep_avg_7d" -> telemetry.avgSleepHours7d to (tracker.unit.ifBlank { "hrs" })
    "habit_pct_7d" -> telemetry.habitCompletionPct7d.toDouble() to (tracker.unit.ifBlank { "%" })
    "steps_7d" -> telemetry.steps7d.toDouble() to (tracker.unit.ifBlank { "steps" })
    else -> tracker.currentValue to tracker.unit
}

internal fun formatMetricNumber(value: Double): String {
    return if (value % 1.0 == 0.0) value.toLong().toString()
    else String.format(Locale.US, "%.1f", value)
}

internal fun resolvePillarAccent(accentKey: String, colors: MarkColors): Color =
    when (accentKey.trim().lowercase(Locale.US)) {
        "violet", "purple" -> colors.accentViolet
        "emerald", "green" -> colors.accentEmerald
        "amber", "gold" -> colors.accentAmber
        "coral", "red" -> colors.accentCoral
        else -> colors.accentCyan
    }

// =========================================================================
// EDITABLE & DELETABLE PILLARS FILTER RAIL
// =========================================================================

@Composable
fun DeskPillarsFilterRail(
    pillars: List<DeskPillar>,
    selectedPillarId: String?,
    onSelectPillar: (String?) -> Unit,
    onCreatePillar: (title: String, subtitle: String, accentKey: String) -> Unit,
    onUpdatePillar: (pillarId: String, title: String, subtitle: String, accentKey: String) -> Unit,
    onDeletePillar: (pillarId: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    var showCreateDialog by remember { mutableStateOf(false) }
    var editingPillar by remember { mutableStateOf<DeskPillar?>(null) }

    val selectedPillar = remember(pillars, selectedPillarId) {
        pillars.firstOrNull { it.id == selectedPillarId }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // "All" pill
            val isAllSelected = selectedPillar == null
            Surface(
                color = if (isAllSelected) colors.activePillBg else colors.glassCard.copy(alpha = if (colors.isDark) 0.72f else 0.88f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(
                    1.dp,
                    if (isAllSelected) colors.activePillBg else colors.borderStrong
                ),
                modifier = Modifier
                    .tactilePressScale()
                    .clickable { onSelectPillar(null) }
            ) {
                Text(
                    text = "All",
                    color = if (isAllSelected) colors.activePillInk else colors.inkPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp)
                )
            }

            // User-defined Pillars
            pillars.forEach { pillar ->
                val isSelected = selectedPillar?.id == pillar.id
                val accent = resolvePillarAccent(pillar.accentKey, colors)
                Surface(
                    color = if (isSelected) accent.copy(alpha = if (colors.isDark) 0.24f else 0.16f)
                    else colors.glassCard.copy(alpha = if (colors.isDark) 0.65f else 0.85f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        width = if (isSelected) 1.4.dp else 1.dp,
                        color = if (isSelected) accent else colors.borderSubtle
                    ),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable {
                            if (isSelected) onSelectPillar(null) else onSelectPillar(pillar.id)
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.padding(
                            start = 11.dp,
                            end = if (isSelected) 8.dp else 12.dp,
                            top = 7.dp,
                            bottom = 7.dp
                        )
                    ) {
                        Box(
                            modifier = Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(accent)
                        )
                        Text(
                            text = pillar.title,
                            color = if (isSelected) colors.inkPrimary else colors.inkSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.ExtraBold else FontWeight.SemiBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (isSelected) {
                            Icon(
                                imageVector = MarkIcons.Edit,
                                contentDescription = "Edit ${pillar.title}",
                                tint = accent,
                                modifier = Modifier
                                    .size(13.dp)
                                    .clickable { editingPillar = pillar }
                            )
                        }
                    }
                }
            }

            // + Pillar / + Add Pillar button
            Surface(
                color = MarkBrandPalette.BrandOrange.copy(alpha = if (colors.isDark) 0.16f else 0.12f),
                shape = RoundedCornerShape(50),
                border = BorderStroke(1.dp, MarkBrandPalette.BrandOrange.copy(alpha = 0.55f)),
                modifier = Modifier
                    .tactilePressScale()
                    .clickable { showCreateDialog = true }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                ) {
                    Icon(
                        imageVector = MarkIcons.Plus,
                        contentDescription = null,
                        tint = MarkBrandPalette.BrandOrange,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        text = if (pillars.isEmpty()) "Add Pillar" else "Pillar",
                        color = MarkBrandPalette.BrandOrange,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false
                    )
                }
            }
        }

        // Optional 1-line North Star note for the selected Pillar
        AnimatedVisibility(visible = selectedPillar != null) {
            selectedPillar?.let { active ->
                val accent = resolvePillarAccent(active.accentKey, colors)
                Surface(
                    color = accent.copy(alpha = if (colors.isDark) 0.12f else 0.08f),
                    shape = RoundedCornerShape(12.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.36f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(
                            modifier = Modifier.weight(1f).padding(end = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(1.dp)
                        ) {
                            Text(
                                text = "${active.title.uppercase(Locale.US)} · NORTH STAR",
                                color = accent,
                                fontSize = 9.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                letterSpacing = 0.9.sp
                            )
                            Text(
                                text = active.subtitle.ifBlank { "Tap Edit to add a 1-line North Star note." },
                                color = if (active.subtitle.isNotBlank()) colors.inkPrimary else colors.inkMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { editingPillar = active }
                        ) {
                            Text(
                                text = "Edit",
                                color = accent,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog) {
        PillarEditorDialog(
            existing = null,
            onDismiss = { showCreateDialog = false },
            onSave = { title, subtitle, accent ->
                onCreatePillar(title, subtitle, accent)
                showCreateDialog = false
            },
            onDelete = null
        )
    }

    editingPillar?.let { target ->
        PillarEditorDialog(
            existing = target,
            onDismiss = { editingPillar = null },
            onSave = { title, subtitle, accent ->
                onUpdatePillar(target.id, title, subtitle, accent)
                editingPillar = null
            },
            onDelete = {
                if (selectedPillarId == target.id) onSelectPillar(null)
                onDeletePillar(target.id)
                editingPillar = null
            }
        )
    }
}

@Composable
private fun PillarEditorDialog(
    existing: DeskPillar?,
    onDismiss: () -> Unit,
    onSave: (title: String, subtitle: String, accentKey: String) -> Unit,
    onDelete: (() -> Unit)?
) {
    val colors = LocalMarkColors.current
    var title by remember(existing?.id) { mutableStateOf(existing?.title.orEmpty()) }
    var northStar by remember(existing?.id) { mutableStateOf(existing?.subtitle.orEmpty()) }
    var accentKey by remember(existing?.id) { mutableStateOf(existing?.accentKey?.ifBlank { "violet" } ?: "violet") }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.modalBg,
        titleContentColor = colors.inkPrimary,
        textContentColor = colors.inkSecondary,
        title = {
            Text(
                text = if (existing == null) "New Pillar" else "Edit Pillar",
                fontWeight = FontWeight.ExtraBold
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text("Pillar Name") },
                    placeholder = { Text("e.g., Craft, Health, Home") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = northStar,
                    onValueChange = { northStar = it },
                    label = { Text("North Star (optional 1-line note)") },
                    placeholder = { Text("Where is this pillar headed?") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    listOf(
                        "violet" to ("Violet" to colors.accentViolet),
                        "emerald" to ("Green" to colors.accentEmerald),
                        "amber" to ("Amber" to colors.accentAmber),
                        "cyan" to ("Cyan" to colors.accentCyan)
                    ).forEach { (key, pair) ->
                        val (label, accent) = pair
                        val selected = accentKey == key
                        Surface(
                            color = if (selected) accent.copy(alpha = 0.22f) else colors.glassRow,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, if (selected) accent else colors.borderSubtle),
                            modifier = Modifier
                                .weight(1f)
                                .clickable { accentKey = key }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = label,
                                    color = if (selected) accent else colors.inkSecondary,
                                    fontSize = 10.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    softWrap = false,
                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 6.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = title.isNotBlank(),
                onClick = { onSave(title.trim(), northStar.trim(), accentKey) }
            ) {
                Text(if (existing == null) "Create" else "Save", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (onDelete != null) {
                    TextButton(onClick = onDelete) {
                        Text("Delete", color = colors.accentCoral, fontWeight = FontWeight.Bold)
                    }
                }
                TextButton(onClick = onDismiss) {
                    Text("Cancel", color = colors.inkMuted)
                }
            }
        }
    )
}

// =========================================================================
// SHARED HIGH-CONTRAST BENTO HEADER
// =========================================================================

@Composable
internal fun DeskBentoHeader(
    eyebrow: String,
    title: String,
    accentColor: Color,
    badgeText: String? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val colors = LocalMarkColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(
            modifier = Modifier.weight(1f).padding(end = 8.dp),
            verticalArrangement = Arrangement.spacedBy(1.dp)
        ) {
            Text(
                text = eyebrow.uppercase(Locale.US),
                color = accentColor,
                fontSize = 9.5.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = 1.0.sp,
                maxLines = 1,
                softWrap = false
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp)
            ) {
                Text(
                    text = title,
                    color = colors.inkPrimary,
                    fontSize = 16.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                if (!badgeText.isNullOrBlank()) {
                    Surface(
                        color = accentColor.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, accentColor.copy(alpha = 0.45f))
                    ) {
                        Text(
                            text = badgeText,
                            color = accentColor,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false,
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }
        trailing?.invoke()
    }
}

// =========================================================================
// EMPTY STATE MODULAR BENTO GRID
// =========================================================================

@Composable
fun DeskEmptyBentoGrid(
    sparkFiles: List<File>,
    optInTrackers: List<Pair<OdysseusProject, ProjectTrackerMetric>>,
    telemetry: CoachTelemetrySnapshot,
    onNewProject: () -> Unit,
    onOpenSparkComposer: () -> Unit,
    onOpenVaultFile: (File) -> Unit,
    onPromoteSpark: (File) -> Unit,
    onOpenQueueComposer: () -> Unit
) {
    val colors = LocalMarkColors.current

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        // 1. Full-width Hero card
        MarkGlassCard(
            cornerRadius = 22.dp,
            accentBorderColor = MarkBrandPalette.BrandOrange.copy(alpha = 0.55f),
            borderWidth = 1.25.dp,
            contentPadding = PaddingValues(18.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DeskBentoHeader(
                    eyebrow = "Projects & Focus",
                    title = "Start Your First Project",
                    accentColor = MarkBrandPalette.BrandOrange
                )
                Text(
                    text = "Anything taking more than a day — track steps, pin notes and research briefs, set deadlines, and ask Mark inside each project.",
                    color = colors.inkSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                MarkTactileButton(
                    onClick = onNewProject,
                    variant = MarkTactileButtonVariant.PRIMARY,
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Icon(
                        imageVector = MarkIcons.Plus,
                        contentDescription = null,
                        tint = colors.heroInk,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "New Project",
                        color = colors.heroInk,
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }
        }

        // 2. 2-column side-by-side row (Trackers + Sparks & Ideas)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MarkGlassCard(
                cornerRadius = 18.dp,
                accentBorderColor = colors.accentEmerald.copy(alpha = 0.35f),
                contentPadding = PaddingValues(13.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeskBentoHeader(
                        eyebrow = "Metrics",
                        title = "Trackers",
                        accentColor = colors.accentEmerald
                    )
                    if (optInTrackers.isEmpty()) {
                        Text(
                            text = "Opt in to custom counters or Wellness metrics inside any project.",
                            color = colors.inkMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp
                        )
                    } else {
                        optInTrackers.take(2).forEach { (_, tr) ->
                            val (liveVal, unit) = resolveTrackerDisplayValue(tr, telemetry)
                            Text(
                                text = "${tr.label}: ${formatMetricNumber(liveVal)} $unit".trim(),
                                color = colors.inkPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }

            MarkGlassCard(
                cornerRadius = 18.dp,
                accentBorderColor = colors.accentViolet.copy(alpha = 0.38f),
                contentPadding = PaddingValues(13.dp),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeskBentoHeader(
                        eyebrow = "Inbox",
                        title = "Sparks & Ideas",
                        accentColor = colors.accentViolet,
                        trailing = {
                            Surface(
                                color = colors.accentViolet.copy(alpha = 0.16f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(26.dp)
                                    .tactilePressScale()
                                    .clickable { onOpenSparkComposer() }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = MarkIcons.Plus,
                                        contentDescription = "New Spark",
                                        tint = colors.accentViolet,
                                        modifier = Modifier.size(14.dp)
                                    )
                                }
                            }
                        }
                    )
                    if (sparkFiles.isEmpty()) {
                        Text(
                            text = "Save quick ideas and promote them into projects anytime.",
                            color = colors.inkMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 16.sp
                        )
                    } else {
                        sparkFiles.take(2).forEach { file ->
                            val label = file.nameWithoutExtension.replace('_', ' ')
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = label,
                                    color = colors.inkPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onOpenVaultFile(file) }
                                        .padding(end = 4.dp)
                                )
                                Text(
                                    text = "↑",
                                    color = colors.accentViolet,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    modifier = Modifier
                                        .clickable { onPromoteSpark(file) }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 3. Compact bottom Research Briefs card (+ Queue Topic)
        MarkGlassCard(
            cornerRadius = 18.dp,
            accentBorderColor = colors.accentAmber.copy(alpha = 0.42f),
            contentPadding = PaddingValues(14.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(
                    modifier = Modifier.weight(1f).padding(end = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = "RESEARCH BRIEFS",
                        color = colors.accentAmber,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 1.0.sp
                    )
                    Text(
                        text = "Queue topics to build tagged briefs for your Pillars and Projects.",
                        color = colors.inkSecondary,
                        fontSize = 12.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Surface(
                    color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.20f else 0.14f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.55f)),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable { onOpenQueueComposer() }
                ) {
                    Text(
                        text = "+ Queue Topic",
                        color = colors.accentAmber,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp)
                    )
                }
            }
        }
    }
}

// =========================================================================
// POPULATED STATE MODULAR ASYMMETRICAL BENTO GRID
// =========================================================================

@Composable
fun DeskPopulatedBentoGrid(
    projects: List<OdysseusProject>,
    pillarsById: Map<String, DeskPillar>,
    pinnedNotesByProjectId: Map<String, List<ResolvedProjectNote>>,
    optInTrackers: List<Pair<OdysseusProject, ProjectTrackerMetric>>,
    telemetry: CoachTelemetrySnapshot,
    sparkFiles: List<File>,
    onExpandProject: (OdysseusProject) -> Unit,
    onAskMarkForProject: (OdysseusProject, DeskPillar?, List<ResolvedProjectNote>) -> Unit,
    onOpenVaultFile: (File) -> Unit,
    onNewProject: () -> Unit,
    onOpenSparkComposer: () -> Unit,
    onPromoteSpark: (File) -> Unit
) {
    val colors = LocalMarkColors.current
    val heroProject = projects.first()
    val secondProject = projects.getOrNull(1)
    val overflowProjects = if (projects.size > 2) projects.drop(2) else emptyList()

    val heroPillar = pillarsById[heroProject.pillarId]
    val heroAccent = if (heroPillar != null) resolvePillarAccent(heroPillar.accentKey, colors) else MarkBrandPalette.BrandOrange
    val heroPinned = pinnedNotesByProjectId[heroProject.id].orEmpty()
    val heroProgress = heroProject.progressFraction()
    val heroDone = heroProject.milestones.count { it.completed }
    val heroTotal = heroProject.milestones.size

    val aggregateDone = projects.sumOf { it.milestones.count { ms -> ms.completed } }
    val aggregateTotal = projects.sumOf { it.milestones.size }
    val ringProgress = if (aggregateTotal > 0) {
        aggregateDone.toFloat() / aggregateTotal.toFloat()
    } else {
        projects.count { it.status.equals("DONE", true) }.toFloat() / projects.size.coerceAtLeast(1).toFloat()
    }

    Column(verticalArrangement = Arrangement.spacedBy(11.dp)) {
        // --- ROW 1: FULL-WIDTH MAIN FOCUS BENTO ---
        MarkGlassCard(
            cornerRadius = 22.dp,
            accentBorderColor = heroAccent.copy(alpha = 0.68f),
            borderWidth = 1.35.dp,
            contentPadding = PaddingValues(16.dp),
            onClick = { onExpandProject(heroProject) },
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                DeskBentoHeader(
                    eyebrow = heroPillar?.title?.let { "$it · Main Focus" } ?: "Main Focus",
                    title = heroProject.title,
                    accentColor = heroAccent,
                    badgeText = if (heroTotal > 0) "$heroDone/$heroTotal" else heroProject.status.uppercase(Locale.US),
                    trailing = {
                        Surface(
                            color = heroAccent.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(10.dp),
                            border = BorderStroke(1.dp, heroAccent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { onExpandProject(heroProject) }
                        ) {
                            Text(
                                text = "⤢",
                                color = heroAccent,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                            )
                        }
                    }
                )

                // Progress bar
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    LinearProgressIndicator(
                        progress = { heroProgress },
                        color = heroAccent,
                        trackColor = colors.glassRow,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(50))
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = heroProject.resolvedNextStep().let {
                                if (it.isNotBlank()) "Next: $it" else "Tap to add your next milestone."
                            },
                            color = colors.inkSecondary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        )
                        Text(
                            text = "${(heroProgress * 100).toInt()}%",
                            color = heroAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }

                // Tappable pinned note chips directly on the Hero card
                if (heroPinned.isNotEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        heroPinned.take(6).forEach { note ->
                            Surface(
                                color = colors.glassRow,
                                shape = RoundedCornerShape(50),
                                border = BorderStroke(1.dp, colors.borderStrong),
                                modifier = Modifier
                                    .tactilePressScale()
                                    .clickable { onOpenVaultFile(note.file) }
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                ) {
                                    Icon(
                                        imageVector = MarkIcons.Note,
                                        contentDescription = null,
                                        tint = colors.inkSecondary,
                                        modifier = Modifier.size(11.dp)
                                    )
                                    Text(
                                        text = note.title,
                                        color = colors.inkPrimary,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.widthIn(max = 130.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        color = colors.activePillBg,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier
                            .tactilePressScale()
                            .clickable { onAskMarkForProject(heroProject, heroPillar, heroPinned) }
                    ) {
                        Text(
                            text = "Ask Mark ↗",
                            color = colors.activePillInk,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                    Text(
                        text = "${heroPinned.size} pinned · Open workspace ⤢",
                        color = colors.inkMuted,
                        fontSize = 10.5.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }

        // --- ROW 2: ASYMMETRICAL 60/40 ROW (SECOND PROJECT + OPT-IN TRACKER TILE) ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (secondProject != null) {
                val p2Pillar = pillarsById[secondProject.pillarId]
                val p2Accent = if (p2Pillar != null) resolvePillarAccent(p2Pillar.accentKey, colors) else colors.accentViolet
                val p2Progress = secondProject.progressFraction()
                val p2Done = secondProject.milestones.count { it.completed }
                val p2Total = secondProject.milestones.size

                MarkGlassCard(
                    cornerRadius = 18.dp,
                    accentBorderColor = p2Accent.copy(alpha = 0.48f),
                    contentPadding = PaddingValues(13.dp),
                    onClick = { onExpandProject(secondProject) },
                    modifier = Modifier
                        .weight(0.60f)
                        .fillMaxHeight()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        DeskBentoHeader(
                            eyebrow = p2Pillar?.title ?: "Project",
                            title = secondProject.title,
                            accentColor = p2Accent,
                            badgeText = if (p2Total > 0) "$p2Done/$p2Total" else null
                        )
                        LinearProgressIndicator(
                            progress = { p2Progress },
                            color = p2Accent,
                            trackColor = colors.glassRow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(6.dp)
                                .clip(RoundedCornerShape(50))
                        )
                        Text(
                            text = secondProject.resolvedNextStep().let {
                                if (it.isNotBlank()) "Next: $it" else "Tap to plan next steps."
                            },
                            color = colors.inkSecondary,
                            fontSize = 11.5.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            } else {
                MarkGlassCard(
                    cornerRadius = 18.dp,
                    accentBorderColor = colors.borderStrong,
                    contentPadding = PaddingValues(13.dp),
                    onClick = onNewProject,
                    modifier = Modifier
                        .weight(0.60f)
                        .fillMaxHeight()
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxHeight()
                    ) {
                        DeskBentoHeader(
                            eyebrow = "Add Slot",
                            title = "Second Project",
                            accentColor = colors.accentCyan
                        )
                        Text(
                            text = "Add another active project to balance your off-day bandwidth.",
                            color = colors.inkMuted,
                            fontSize = 11.5.sp,
                            lineHeight = 15.5.sp
                        )
                        Text(
                            text = "+ New Project",
                            color = colors.accentCyan,
                            fontSize = 11.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }

            // Compact Opt-In Tracker Tile (40%)
            MarkGlassCard(
                cornerRadius = 18.dp,
                accentBorderColor = colors.accentEmerald.copy(alpha = 0.45f),
                contentPadding = PaddingValues(12.dp),
                onClick = { onExpandProject(heroProject) },
                modifier = Modifier
                    .weight(0.40f)
                    .fillMaxHeight()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    DeskBentoHeader(
                        eyebrow = "Opt-In",
                        title = "Trackers",
                        accentColor = colors.accentEmerald
                    )
                    if (optInTrackers.isEmpty()) {
                        Text(
                            text = "Toggle \"Show on Desk\" inside a project to pin a metric.",
                            color = colors.inkMuted,
                            fontSize = 10.5.sp,
                            lineHeight = 14.5.sp
                        )
                    } else {
                        optInTrackers.take(2).forEach { (_, tracker) ->
                            val (liveVal, unit) = resolveTrackerDisplayValue(tracker, telemetry)
                            val pct = if (tracker.targetValue > 0.0) {
                                (liveVal / tracker.targetValue).toFloat().coerceIn(0f, 1f)
                            } else 0f
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = tracker.label,
                                    color = colors.inkSecondary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "${formatMetricNumber(liveVal)}/${formatMetricNumber(tracker.targetValue)} $unit".trim(),
                                    color = colors.inkPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                LinearProgressIndicator(
                                    progress = { pct },
                                    color = colors.accentEmerald,
                                    trackColor = colors.glassRow,
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(50))
                                )
                            }
                        }
                    }
                }
            }
        }

        // --- ROW 3: 50/50 ROW (GOAL PROGRESS RING + SPARKS WITH ↑ PROMOTE) ---
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Goal Progress Ring Tile (50%)
            MarkGlassCard(
                cornerRadius = 18.dp,
                accentBorderColor = colors.accentCyan.copy(alpha = 0.42f),
                contentPadding = PaddingValues(13.dp),
                modifier = Modifier
                    .weight(0.50f)
                    .fillMaxHeight()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DeskBentoHeader(
                        eyebrow = "Pulse",
                        title = "Goal Progress",
                        accentColor = colors.accentCyan
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier.size(52.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            val trackCol = colors.borderSubtle
                            val sweepCol = colors.accentCyan
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val strokePx = 6.dp.toPx()
                                val inset = strokePx / 2f
                                val arcSize = Size(size.width - strokePx, size.height - strokePx)
                                drawArc(
                                    color = trackCol,
                                    startAngle = -90f,
                                    sweepAngle = 360f,
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                )
                                drawArc(
                                    color = sweepCol,
                                    startAngle = -90f,
                                    sweepAngle = 360f * ringProgress.coerceIn(0f, 1f),
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = strokePx, cap = StrokeCap.Round)
                                )
                            }
                            Text(
                                text = "${(ringProgress * 100).toInt()}%",
                                color = colors.inkPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = if (aggregateTotal > 0) "$aggregateDone of $aggregateTotal steps" else "${projects.size} active",
                                color = colors.inkPrimary,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.Bold
                            )
                            if (telemetry.habitCompletionPct7d > 0) {
                                Text(
                                    text = "Habits 7d: ${telemetry.habitCompletionPct7d}%",
                                    color = colors.inkMuted,
                                    fontSize = 10.sp
                                )
                            } else {
                                Text(
                                    text = "${projects.count { it.isOnFinalMilestone() }} near finish",
                                    color = colors.inkMuted,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                }
            }

            // Sparks Tile with ↑ Promote (50%)
            MarkGlassCard(
                cornerRadius = 18.dp,
                accentBorderColor = colors.accentViolet.copy(alpha = 0.42f),
                contentPadding = PaddingValues(13.dp),
                modifier = Modifier
                    .weight(0.50f)
                    .fillMaxHeight()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    DeskBentoHeader(
                        eyebrow = "Ideas",
                        title = "Sparks",
                        accentColor = colors.accentViolet,
                        trailing = {
                            Surface(
                                color = colors.accentViolet.copy(alpha = 0.16f),
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(24.dp)
                                    .tactilePressScale()
                                    .clickable { onOpenSparkComposer() }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = MarkIcons.Plus,
                                        contentDescription = "New Spark",
                                        tint = colors.accentViolet,
                                        modifier = Modifier.size(13.dp)
                                    )
                                }
                            }
                        }
                    )
                    if (sparkFiles.isEmpty()) {
                        Text(
                            text = "Capture rough sparks here, then promote them into projects.",
                            color = colors.inkMuted,
                            fontSize = 11.sp,
                            lineHeight = 15.sp
                        )
                    } else {
                        sparkFiles.take(3).forEach { file ->
                            val title = file.nameWithoutExtension.replace('_', ' ')
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = title,
                                    color = colors.inkPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier
                                        .weight(1f)
                                        .clickable { onOpenVaultFile(file) }
                                        .padding(end = 4.dp)
                                )
                                Surface(
                                    color = colors.accentViolet.copy(alpha = 0.16f),
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.45f)),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable { onPromoteSpark(file) }
                                ) {
                                    Text(
                                        text = "↑ Promote",
                                        color = colors.accentViolet,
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
                }
            }
        }

        // --- OVERFLOW PROJECTS STRIP ---
        if (overflowProjects.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "MORE PROJECTS (${overflowProjects.size})",
                    color = colors.inkMuted,
                    fontSize = 9.5.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 0.9.sp,
                    modifier = Modifier.padding(horizontal = 2.dp)
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    overflowProjects.forEach { proj ->
                        val pilAccent = pillarsById[proj.pillarId]?.let { resolvePillarAccent(it.accentKey, colors) } ?: colors.accentCyan
                        Surface(
                            color = colors.glassCard.copy(alpha = if (colors.isDark) 0.72f else 0.9f),
                            shape = RoundedCornerShape(14.dp),
                            border = BorderStroke(1.dp, pilAccent.copy(alpha = 0.45f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { onExpandProject(proj) }
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp)
                            ) {
                                Text(
                                    text = proj.title,
                                    color = colors.inkPrimary,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                                Text(
                                    text = "${(proj.progressFraction() * 100).toInt()}%",
                                    color = pilAccent,
                                    fontSize = 10.sp,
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
// COLLAPSIBLE, DYNAMICALLY FILTERED RESEARCH BRIEFS BENTO CARD
// =========================================================================

@Composable
fun DeskResearchBriefsBento(
    filteredBriefs: FilteredDeskBriefs,
    queuedTopics: List<EditorialQueueItem>,
    projects: List<OdysseusProject>,
    pillars: List<DeskPillar>,
    focusLabel: String,
    isExpanded: Boolean,
    onToggleExpanded: () -> Unit,
    onOpenQueueComposer: () -> Unit,
    onOpenBriefFile: (File) -> Unit,
    onTagBrief: (briefFile: File, projectId: String?, pillarId: String?) -> Unit,
    onRunTopicNow: (String) -> Unit,
    onDeleteQueueItem: (String) -> Unit
) {
    val colors = LocalMarkColors.current
    val dateFmt = remember { SimpleDateFormat("MMM d", Locale.US) }
    var showOtherBriefs by remember(focusLabel) { mutableStateOf(false) }

    MarkGlassCard(
        cornerRadius = 20.dp,
        accentBorderColor = colors.accentAmber.copy(alpha = 0.48f),
        contentPadding = PaddingValues(15.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            DeskBentoHeader(
                eyebrow = if (focusLabel == "All") "Research Desk" else "Filtered · $focusLabel",
                title = "Research Briefs",
                accentColor = colors.accentAmber,
                badgeText = "${filteredBriefs.matching.size}",
                trailing = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.50f)),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { onOpenQueueComposer() }
                        ) {
                            Text(
                                text = "+ Queue Topic",
                                color = colors.accentAmber,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.ExtraBold,
                                maxLines = 1,
                                softWrap = false,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                        Surface(
                            color = colors.glassRow,
                            shape = CircleShape,
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier
                                .size(28.dp)
                                .tactilePressScale()
                                .clickable { onToggleExpanded() }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Text(
                                    text = if (isExpanded) "⌃" else "⌄",
                                    color = colors.inkPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                            }
                        }
                    }
                }
            )

            if (!isExpanded) {
                Text(
                    text = when {
                        filteredBriefs.matching.isNotEmpty() ->
                            "${filteredBriefs.matching.size} brief(s) matching $focusLabel" +
                                if (queuedTopics.isNotEmpty()) " · ${queuedTopics.size} queued" else ""
                        queuedTopics.isNotEmpty() -> "${queuedTopics.size} topic(s) queued for overnight research"
                        else -> "Tap to expand briefs or queue a new research topic."
                    },
                    color = colors.inkSecondary,
                    fontSize = 11.5.sp,
                    modifier = Modifier.clickable { onToggleExpanded() }
                )
            }

            AnimatedVisibility(
                visible = isExpanded,
                enter = expandVertically(tween(MarkMotionTokens.ENTER_MS, easing = FastOutSlowInEasing)) + fadeIn(),
                exit = shrinkVertically(tween(MarkMotionTokens.EXIT_MS, easing = FastOutSlowInEasing)) + fadeOut()
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (queuedTopics.isNotEmpty()) {
                        Text(
                            text = "QUEUED (${queuedTopics.size})",
                            color = colors.accentAmber,
                            fontSize = 9.5.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.8.sp
                        )
                        queuedTopics.forEach { q ->
                            Surface(
                                color = colors.glassRow,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.35f)),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = q.topic,
                                        color = colors.inkPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f).padding(end = 6.dp)
                                    )
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Text(
                                            text = "Run",
                                            color = colors.accentCyan,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier.clickable { onRunTopicNow(q.topic) }
                                        )
                                        Text(
                                            text = "✕",
                                            color = colors.inkMuted,
                                            fontSize = 11.sp,
                                            modifier = Modifier.clickable { onDeleteQueueItem(q.id) }
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (filteredBriefs.matching.isEmpty()) {
                        Text(
                            text = if (focusLabel == "All") {
                                "No saved research briefs yet."
                            } else {
                                "No briefs tagged to $focusLabel yet. Use Tag ▾ on any brief below."
                            },
                            color = colors.inkMuted,
                            fontSize = 11.5.sp
                        )
                    } else {
                        filteredBriefs.matching.forEach { brief ->
                            BriefTagRow(
                                brief = brief,
                                dateFmt = dateFmt,
                                projects = projects,
                                pillars = pillars,
                                onOpenBriefFile = onOpenBriefFile,
                                onTagBrief = onTagBrief
                            )
                        }
                    }

                    if (filteredBriefs.other.isNotEmpty()) {
                        HorizontalDivider(color = colors.borderSubtle, thickness = 0.75.dp)
                        Surface(
                            color = colors.glassRow,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable { showOtherBriefs = !showOtherBriefs }
                        ) {
                            Text(
                                text = if (showOtherBriefs) {
                                    "Hide other briefs (${filteredBriefs.other.size}) ⌃"
                                } else {
                                    "Other briefs (${filteredBriefs.other.size}) ⌄"
                                },
                                color = colors.inkSecondary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                            )
                        }
                        if (showOtherBriefs) {
                            filteredBriefs.other.forEach { brief ->
                                BriefTagRow(
                                    brief = brief,
                                    dateFmt = dateFmt,
                                    projects = projects,
                                    pillars = pillars,
                                    onOpenBriefFile = onOpenBriefFile,
                                    onTagBrief = onTagBrief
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
private fun BriefTagRow(
    brief: BriefTagMetadata,
    dateFmt: SimpleDateFormat,
    projects: List<OdysseusProject>,
    pillars: List<DeskPillar>,
    onOpenBriefFile: (File) -> Unit,
    onTagBrief: (briefFile: File, projectId: String?, pillarId: String?) -> Unit
) {
    val colors = LocalMarkColors.current
    var showTagMenu by remember(brief.file.absolutePath) { mutableStateOf(false) }

    Surface(
        color = colors.glassRow,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.borderSubtle),
        modifier = Modifier
            .fillMaxWidth()
            .tactilePressScale()
            .clickable { onOpenBriefFile(brief.file) }
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 11.dp, vertical = 9.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = brief.title,
                    color = colors.inkPrimary,
                    fontSize = 12.5.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val metaParts = buildList {
                    add(dateFmt.format(Date(brief.lastModifiedMs)))
                    addAll(brief.pillarTitles.take(1))
                    addAll(brief.projectTitles.take(1))
                }
                Text(
                    text = metaParts.joinToString(" · "),
                    color = colors.inkMuted,
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (projects.isNotEmpty() || pillars.isNotEmpty()) {
                Box {
                    Surface(
                        color = colors.glassInput,
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.borderSubtle),
                        modifier = Modifier.clickable { showTagMenu = true }
                    ) {
                        Text(
                            text = "Tag ▾",
                            color = colors.inkSecondary,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                    DropdownMenu(
                        expanded = showTagMenu,
                        onDismissRequest = { showTagMenu = false }
                    ) {
                        pillars.forEach { pillar ->
                            DropdownMenuItem(
                                text = { Text("Pillar: ${pillar.title}") },
                                onClick = {
                                    showTagMenu = false
                                    onTagBrief(brief.file, null, pillar.id)
                                }
                            )
                        }
                        projects.forEach { project ->
                            DropdownMenuItem(
                                text = { Text("Project: ${project.title}") },
                                onClick = {
                                    showTagMenu = false
                                    onTagBrief(brief.file, project.id, project.pillarId.ifBlank { null })
                                }
                            )
                        }
                    }
                }
            }
        }
    }
}

// =========================================================================
// REDESIGNED 3-BUBBLE-TAB PROJECT DETAIL VIEW (Steps | Billboard | Ask Mark)
// =========================================================================

private data class ScopedProjectChatMessage(
    val id: String = UUID.randomUUID().toString().take(8),
    val isUser: Boolean,
    val text: String
)

internal fun formatDeadlineCountdown(dateIso: String, today: LocalDate = LocalDate.now()): Pair<String, Boolean> {
    val parsed = runCatching { LocalDate.parse(dateIso.trim()) }.getOrNull() ?: return dateIso to false
    val days = ChronoUnit.DAYS.between(today, parsed)
    return when {
        days < 0L -> "${-days}d overdue" to true
        days == 0L -> "Due today" to true
        days == 1L -> "Tomorrow" to false
        days <= 14L -> "In ${days}d" to false
        else -> dateIso to false
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DeskProjectWorkspaceSheet(
    project: OdysseusProject,
    pillars: List<DeskPillar>,
    resolvedNotes: List<ResolvedProjectNote>,
    filteredBriefs: FilteredDeskBriefs,
    allVaultNoteFiles: List<File>,
    onBack: () -> Unit,
    onUpdateProject: (OdysseusProject) -> Unit,
    onDeleteProject: (String) -> Unit,
    onToggleMilestone: (String) -> Unit,
    onAddMilestone: (String) -> Unit,
    onUpdateMilestoneWeight: (milestoneId: String, weightValue: Float) -> Unit,
    onDeleteMilestone: (String) -> Unit,
    onAddSubStep: (milestoneId: String, text: String) -> Unit = { _, _ -> },
    onToggleSubStep: (milestoneId: String, subStepId: String) -> Unit = { _, _ -> },
    onDeleteSubStep: (milestoneId: String, subStepId: String) -> Unit = { _, _ -> },
    onAddDeadline: (label: String, dateIso: String, milestoneId: String, milestoneTitle: String) -> Unit,
    onToggleDeadline: (deadlineId: String) -> Unit,
    onDeleteDeadline: (deadlineId: String) -> Unit,
    onOpenNoteFile: (File) -> Unit,
    onPinExistingNote: (File) -> Unit,
    onUnpinNote: (ResolvedProjectNote) -> Unit,
    onCreateProjectNote: (title: String, body: String) -> Unit,
    onAskMarkAboutProject: (scopedContext: String, label: String) -> Unit
) {
    val colors = LocalMarkColors.current
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotionEnabled()
    val pillar = pillars.firstOrNull { it.id == project.pillarId }
    val accent = if (pillar != null) resolvePillarAccent(pillar.accentKey, colors) else MarkBrandPalette.BrandOrange

    var selectedTab by remember(project.id) { mutableStateOf(ProjectDetailTab.STEPS) }
    var editingSummary by remember(project.id) { mutableStateOf(false) }
    var summaryDraft by remember(project.id, project.summary, project.notes) {
        mutableStateOf(project.summary.ifBlank { project.notes })
    }
    var showPillarPicker by remember(project.id) { mutableStateOf(false) }
    var newMilestoneText by remember(project.id) { mutableStateOf("") }
    var expandedMilestoneIds by remember(project.id) { mutableStateOf<Set<String>>(emptySet()) }
    var subStepDrafts by remember(project.id) { mutableStateOf<Map<String, String>>(emptyMap()) }
    var showPinNotePicker by remember { mutableStateOf(false) }
    var showNewNoteDialog by remember { mutableStateOf(false) }
    var showAddDeadlineDialog by remember { mutableStateOf(false) }
    var confirmDeleteProject by remember { mutableStateOf(false) }

    // Embedded project-scoped Ask Mark chat state
    var chatMessages by remember(project.id) { mutableStateOf<List<ScopedProjectChatMessage>>(emptyList()) }
    var chatInput by remember(project.id) { mutableStateOf("") }
    var isChatGenerating by remember(project.id) { mutableStateOf(false) }

    BackHandler(onBack = onBack)

    val progress = project.progressFraction()
    val doneCount = project.milestones.count { it.completed }
    val totalCount = project.milestones.size
    val relatedBriefs = filteredBriefs.matching
    val billboardCount = resolvedNotes.size + relatedBriefs.size

    val scopedContextPayload = remember(project, pillar, resolvedNotes, relatedBriefs) {
        DeskMetadataCodec.buildProjectAskMarkContext(
            project = project,
            pillar = pillar,
            pinnedNotes = resolvedNotes,
            relatedBriefs = relatedBriefs
        )
    }

    fun sendScopedAskMark(question: String) {
        val clean = question.trim()
        if (clean.isEmpty() || isChatGenerating) return
        chatInput = ""
        val userMsg = ScopedProjectChatMessage(isUser = true, text = clean)
        val replyId = UUID.randomUUID().toString().take(8)
        chatMessages = chatMessages + userMsg + ScopedProjectChatMessage(id = replyId, isUser = false, text = "")
        isChatGenerating = true

        scope.launch {
            val systemPrompt = buildString {
                appendLine("You are Mark, helping the user make concrete progress on one specific project.")
                appendLine("Be concise, practical, and grounded strictly in the project context below.")
                appendLine()
                appendLine(scopedContextPayload)
            }
            val replyText = withContext(Dispatchers.IO) {
                val aiReply = LlmEngine.runStatelessProjectTurn(
                    prompt = clean,
                    systemInstruction = systemPrompt
                )
                aiReply ?: buildString {
                    append("On-device model isn't loaded yet, so here's a quick deterministic readout for ")
                    append(project.title)
                    append(": ")
                    val next = project.resolvedNextStep()
                    if (next.isNotBlank()) {
                        append("Your next open step is \"$next\". ")
                    }
                    val nextDeadline = project.deadlines.firstOrNull { !it.completed }
                    if (nextDeadline != null) {
                        append("Upcoming deadline: ${nextDeadline.label} (${nextDeadline.dateIso}). ")
                    }
                    append("Load your .litertlm model in Settings or tap Full chat ↗ for deeper discussion.")
                }
            }
            chatMessages = chatMessages.map { msg ->
                if (msg.id == replyId) msg.copy(text = replyText) else msg
            }
            isChatGenerating = false
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        // Compact Workspace Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.weight(1f)
            ) {
                Surface(
                    color = colors.glassCard,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, colors.borderStrong),
                    modifier = Modifier
                        .size(34.dp)
                        .tactilePressScale()
                        .clickable { onBack() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = MarkIcons.ArrowBack,
                            contentDescription = "Back to Desk",
                            tint = colors.inkPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = pillar?.title?.uppercase(Locale.US) ?: "PROJECT",
                        color = accent,
                        fontSize = 9.5.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.9.sp
                    )
                    Text(
                        text = project.title,
                        color = colors.inkPrimary,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = accent.copy(alpha = if (colors.isDark) 0.22f else 0.14f),
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.52f)),
                    modifier = Modifier
                        .tactilePressScale()
                        .clickable {
                            val nextStatus = when (project.status.uppercase(Locale.US)) {
                                "ACTIVE" -> "PAUSED"
                                "PAUSED" -> "DONE"
                                else -> "ACTIVE"
                            }
                            onUpdateProject(project.copy(status = nextStatus))
                        }
                ) {
                    Text(
                        text = project.status.uppercase(Locale.US),
                        color = accent,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                    )
                }
                Surface(
                    color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                    shape = CircleShape,
                    border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.36f)),
                    modifier = Modifier
                        .size(30.dp)
                        .tactilePressScale()
                        .clickable { confirmDeleteProject = true }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = MarkIcons.Trash,
                            contentDescription = "Delete project",
                            tint = colors.accentCoral,
                            modifier = Modifier.size(14.dp)
                        )
                    }
                }
            }
        }

        // 3 CLEAN BUBBLE TABS ACROSS THE TOP (Steps | Billboard | Ask Mark)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ProjectDetailTab.entries.forEach { tab ->
                val isSelected = selectedTab == tab
                val badge = when (tab) {
                    ProjectDetailTab.STEPS -> if (totalCount > 0) "$doneCount/$totalCount" else null
                    ProjectDetailTab.BILLBOARD -> if (billboardCount > 0) "$billboardCount" else null
                    ProjectDetailTab.ASK_MARK -> null
                }
                Surface(
                    color = if (isSelected) colors.activePillBg else colors.glassCard,
                    shape = RoundedCornerShape(50),
                    border = BorderStroke(
                        1.1.dp,
                        if (isSelected) colors.activePillBg else colors.borderStrong
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .tactilePressScale()
                        .clickable { selectedTab = tab }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp, vertical = 9.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = tab.label,
                            color = if (isSelected) colors.activePillInk else colors.inkPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 1,
                            softWrap = false
                        )
                        if (badge != null) {
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = badge,
                                color = if (isSelected) colors.activePillInk.copy(alpha = 0.78f) else colors.inkMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
        }

        // TAB CONTENT
        AnimatedContent(
            targetState = selectedTab,
            transitionSpec = {
                val dur = MarkMotionTokens.resolveTransitionDurationMs(180, reducedMotion)
                fadeIn(tween(dur)) togetherWith fadeOut(tween(dur))
            },
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            label = "project_detail_3_tabs"
        ) { activeTab ->
            when (activeTab) {
                // =============================================================
                // TAB 1: STEPS (Baked-in non-form UI, Pillar, Deadlines, Sliders)
                // =============================================================
                ProjectDetailTab.STEPS -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 84.dp),
                        verticalArrangement = Arrangement.spacedBy(11.dp)
                    ) {
                        // Baked-in Summary + Pillar Tag + Progress
                        item(key = "steps_overview") {
                            MarkGlassCard(
                                cornerRadius = 20.dp,
                                accentBorderColor = accent.copy(alpha = 0.48f),
                                contentPadding = PaddingValues(15.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Surface(
                                            color = accent.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(1.dp, accent.copy(alpha = 0.45f)),
                                            modifier = Modifier
                                                .tactilePressScale()
                                                .clickable { showPillarPicker = !showPillarPicker }
                                        ) {
                                            Text(
                                                text = pillar?.title?.let { "$it ▾" } ?: "+ Link Pillar",
                                                color = accent,
                                                fontSize = 10.5.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                            )
                                        }
                                        Text(
                                            text = if (totalCount > 0) "${(progress * 100).toInt()}% · $doneCount/$totalCount" else "${(progress * 100).toInt()}%",
                                            color = colors.inkSecondary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }

                                    LinearProgressIndicator(
                                        progress = { progress },
                                        color = accent,
                                        trackColor = colors.glassRow,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(50))
                                    )

                                    AnimatedVisibility(visible = showPillarPicker && pillars.isNotEmpty()) {
                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                        ) {
                                            val noneSelected = project.pillarId.isBlank()
                                            Surface(
                                                color = if (noneSelected) colors.activePillBg else colors.glassRow,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, if (noneSelected) colors.activePillBg else colors.borderSubtle),
                                                modifier = Modifier.clickable {
                                                    onUpdateProject(project.copy(pillarId = ""))
                                                    showPillarPicker = false
                                                }
                                            ) {
                                                Text(
                                                    text = "No Pillar",
                                                    color = if (noneSelected) colors.activePillInk else colors.inkMuted,
                                                    fontSize = 10.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                                )
                                            }
                                            pillars.forEach { pil ->
                                                val sel = project.pillarId == pil.id
                                                val pCol = resolvePillarAccent(pil.accentKey, colors)
                                                Surface(
                                                    color = if (sel) pCol.copy(alpha = 0.22f) else colors.glassRow,
                                                    shape = RoundedCornerShape(50),
                                                    border = BorderStroke(1.dp, if (sel) pCol else colors.borderSubtle),
                                                    modifier = Modifier.clickable {
                                                        onUpdateProject(project.copy(pillarId = pil.id))
                                                        showPillarPicker = false
                                                    }
                                                ) {
                                                    Text(
                                                        text = pil.title,
                                                        color = if (sel) pCol else colors.inkSecondary,
                                                        fontSize = 10.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    // Baked-in editorial summary (tap pencil only when editing)
                                    if (!editingSummary) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable { editingSummary = true },
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.Top
                                        ) {
                                            val displaySummary = project.summary.ifBlank { project.notes }.trim()
                                            Text(
                                                text = displaySummary.ifBlank { "Tap to add a quick summary of what done looks like." },
                                                color = if (displaySummary.isBlank()) colors.inkMuted else colors.inkPrimary,
                                                fontSize = 13.5.sp,
                                                lineHeight = 19.sp,
                                                modifier = Modifier
                                                    .weight(1f)
                                                    .padding(end = 8.dp)
                                            )
                                            Icon(
                                                imageVector = MarkIcons.Edit,
                                                contentDescription = "Edit summary",
                                                tint = colors.inkMuted,
                                                modifier = Modifier
                                                    .padding(top = 2.dp)
                                                    .size(14.dp)
                                            )
                                        }
                                    } else {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            OutlinedTextField(
                                                value = summaryDraft,
                                                onValueChange = { summaryDraft = it },
                                                placeholder = { Text("What does done look like?") },
                                                minLines = 2,
                                                maxLines = 4,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            Row(
                                                modifier = Modifier.fillMaxWidth(),
                                                horizontalArrangement = Arrangement.End,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                TextButton(onClick = {
                                                    summaryDraft = project.summary.ifBlank { project.notes }
                                                    editingSummary = false
                                                }) {
                                                    Text("Cancel", color = colors.inkMuted)
                                                }
                                                Surface(
                                                    color = accent,
                                                    shape = RoundedCornerShape(50),
                                                    modifier = Modifier
                                                        .tactilePressScale()
                                                        .clickable {
                                                            onUpdateProject(
                                                                project.copy(
                                                                    summary = summaryDraft.trim(),
                                                                    notes = summaryDraft.trim()
                                                                )
                                                            )
                                                            editingSummary = false
                                                        }
                                                ) {
                                                    Text(
                                                        text = "Save",
                                                        color = colors.heroInk,
                                                        fontSize = 11.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Deadlines Card
                        item(key = "steps_deadlines") {
                            MarkGlassCard(
                                cornerRadius = 20.dp,
                                accentBorderColor = colors.accentAmber.copy(alpha = 0.45f),
                                contentPadding = PaddingValues(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    DeskBentoHeader(
                                        eyebrow = "Schedule",
                                        title = "Deadlines",
                                        accentColor = colors.accentAmber,
                                        badgeText = if (project.deadlines.isNotEmpty()) "${project.deadlines.size}" else null,
                                        trailing = {
                                            Surface(
                                                color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.50f)),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable { showAddDeadlineDialog = true }
                                            ) {
                                                Text(
                                                    text = "+ Deadline",
                                                    color = colors.accentAmber,
                                                    fontSize = 10.5.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                                )
                                            }
                                        }
                                    )
                                    if (project.deadlines.isEmpty()) {
                                        Text(
                                            text = "No deadlines yet — add target dates for key checkpoints.",
                                            color = colors.inkMuted,
                                            fontSize = 11.5.sp
                                        )
                                    } else {
                                        project.deadlines.forEach { dl ->
                                            val (countdown, urgent) = formatDeadlineCountdown(dl.dateIso)
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(11.dp))
                                                    .background(colors.glassRow)
                                                    .clickable { onToggleDeadline(dl.id) }
                                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                                verticalAlignment = Alignment.CenterVertically,
                                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                                            ) {
                                                Surface(
                                                    color = if (dl.completed) colors.accentAmber else Color.Transparent,
                                                    shape = CircleShape,
                                                    border = BorderStroke(
                                                        1.5.dp,
                                                        if (dl.completed) colors.accentAmber else colors.borderStrong
                                                    ),
                                                    modifier = Modifier.size(18.dp)
                                                ) {
                                                    if (dl.completed) {
                                                        Box(contentAlignment = Alignment.Center) {
                                                            Icon(
                                                                imageVector = MarkIcons.Check,
                                                                contentDescription = null,
                                                                tint = colors.heroInk,
                                                                modifier = Modifier.size(10.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(
                                                        text = dl.label,
                                                        color = if (dl.completed) colors.inkMuted else colors.inkPrimary,
                                                        fontSize = 12.5.sp,
                                                        fontWeight = FontWeight.Bold,
                                                        textDecoration = if (dl.completed) TextDecoration.LineThrough else TextDecoration.None
                                                    )
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(
                                                            text = dl.dateIso,
                                                            color = colors.inkMuted,
                                                            fontSize = 10.sp
                                                        )
                                                        Surface(
                                                            color = if (dl.isLinkedToMilestone) accent.copy(alpha = 0.16f) else colors.glassInput,
                                                            shape = RoundedCornerShape(50),
                                                            border = BorderStroke(
                                                                0.8.dp,
                                                                if (dl.isLinkedToMilestone) accent.copy(alpha = 0.42f) else colors.borderSubtle
                                                            )
                                                        ) {
                                                            Text(
                                                                text = if (dl.isLinkedToMilestone) {
                                                                    val linkedName = dl.milestoneTitle.ifBlank {
                                                                        project.milestones.firstOrNull { it.id == dl.milestoneId }?.text ?: "Milestone"
                                                                    }
                                                                    "↳ $linkedName"
                                                                } else {
                                                                    "Project"
                                                                },
                                                                color = if (dl.isLinkedToMilestone) accent else colors.inkMuted,
                                                                fontSize = 9.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis,
                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.dp)
                                                            )
                                                        }
                                                    }
                                                }
                                                Surface(
                                                    color = if (urgent && !dl.completed) colors.accentCoral.copy(alpha = 0.18f) else colors.glassInput,
                                                    shape = RoundedCornerShape(50),
                                                    border = BorderStroke(
                                                        1.dp,
                                                        if (urgent && !dl.completed) colors.accentCoral.copy(alpha = 0.50f) else colors.borderSubtle
                                                    )
                                                ) {
                                                    Text(
                                                        text = countdown,
                                                        color = if (urgent && !dl.completed) colors.accentCoral else colors.accentAmber,
                                                        fontSize = 9.5.sp,
                                                        fontWeight = FontWeight.ExtraBold,
                                                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                    )
                                                }
                                                Text(
                                                    text = "✕",
                                                    color = colors.inkMuted,
                                                    fontSize = 11.sp,
                                                    modifier = Modifier
                                                        .clickable { onDeleteDeadline(dl.id) }
                                                        .padding(horizontal = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Milestones with Inline Continuous Weight Sliders (0.0-10.0) + Quick + Add step
                        item(key = "steps_milestones") {
                            MarkGlassCard(
                                cornerRadius = 20.dp,
                                accentBorderColor = accent.copy(alpha = 0.42f),
                                contentPadding = PaddingValues(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    DeskBentoHeader(
                                        eyebrow = "Milestones",
                                        title = "Steps",
                                        accentColor = accent,
                                        badgeText = "$doneCount/$totalCount"
                                    )

                                    if (project.milestones.isEmpty()) {
                                        Text(
                                            text = "Add steps below and slide each step's effort weight by feel.",
                                            color = colors.inkMuted,
                                            fontSize = 11.5.sp
                                        )
                                    } else {
                                        project.milestones.forEach { ms ->
                                            val initialWeight = ms.resolvedWeightValue(project.resolvedEffortWeightValue())
                                            var sliderWeight by remember(ms.id, ms.weightValue) {
                                                mutableFloatStateOf(initialWeight)
                                            }
                                            var isWeightConfirmed by remember(ms.id, ms.weightConfirmed) {
                                                mutableStateOf(ms.weightConfirmed)
                                            }
                                            val isExpanded = ms.id in expandedMilestoneIds
                                            val linkedDeadlines = project.deadlines.filter { it.milestoneId == ms.id }
                                            val subStepDraft = subStepDrafts[ms.id].orEmpty()
                                            val subDone = ms.completedSubStepsCount()
                                            val subTotal = ms.subSteps.size

                                            Surface(
                                                color = colors.glassRow,
                                                shape = RoundedCornerShape(13.dp),
                                                border = BorderStroke(
                                                    1.dp,
                                                    if (isExpanded) accent.copy(alpha = 0.45f) else colors.borderSubtle
                                                ),
                                                modifier = Modifier.fillMaxWidth()
                                            ) {
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 11.dp, vertical = 9.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(9.dp)
                                                    ) {
                                                        Surface(
                                                            color = if (ms.completed) accent else Color.Transparent,
                                                            shape = CircleShape,
                                                            border = BorderStroke(1.5.dp, if (ms.completed) accent else colors.borderStrong),
                                                            modifier = Modifier
                                                                .size(20.dp)
                                                                .clickable { onToggleMilestone(ms.id) }
                                                        ) {
                                                            if (ms.completed) {
                                                                Box(contentAlignment = Alignment.Center) {
                                                                    Icon(
                                                                        imageVector = MarkIcons.Check,
                                                                        contentDescription = "Toggle milestone",
                                                                        tint = colors.heroInk,
                                                                        modifier = Modifier.size(11.dp)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        Column(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .clickable {
                                                                    expandedMilestoneIds = if (isExpanded) {
                                                                        expandedMilestoneIds - ms.id
                                                                    } else {
                                                                        expandedMilestoneIds + ms.id
                                                                    }
                                                                },
                                                            verticalArrangement = Arrangement.spacedBy(3.dp)
                                                        ) {
                                                            Text(
                                                                text = ms.text,
                                                                color = if (ms.completed) colors.inkMuted else colors.inkPrimary,
                                                                fontSize = 13.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                textDecoration = if (ms.completed) TextDecoration.LineThrough else TextDecoration.None
                                                            )
                                                            if (subTotal > 0 || linkedDeadlines.isNotEmpty()) {
                                                                FlowRow(
                                                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                                    verticalArrangement = Arrangement.spacedBy(4.dp)
                                                                ) {
                                                                    if (subTotal > 0) {
                                                                        Surface(
                                                                            color = accent.copy(alpha = 0.14f),
                                                                            shape = RoundedCornerShape(50),
                                                                            border = BorderStroke(0.8.dp, accent.copy(alpha = 0.36f))
                                                                        ) {
                                                                            Text(
                                                                                text = "$subDone/$subTotal sub-steps",
                                                                                color = accent,
                                                                                fontSize = 9.5.sp,
                                                                                fontWeight = FontWeight.Bold,
                                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                                                                            )
                                                                        }
                                                                    }
                                                                    linkedDeadlines.forEach { dl ->
                                                                        val (cd, urgent) = formatDeadlineCountdown(dl.dateIso)
                                                                        Surface(
                                                                            color = if (urgent && !dl.completed) colors.accentCoral.copy(alpha = 0.18f) else colors.accentAmber.copy(alpha = 0.15f),
                                                                            shape = RoundedCornerShape(50),
                                                                            border = BorderStroke(
                                                                                0.8.dp,
                                                                                if (urgent && !dl.completed) colors.accentCoral.copy(alpha = 0.45f) else colors.accentAmber.copy(alpha = 0.42f)
                                                                            )
                                                                        ) {
                                                                            Text(
                                                                                text = "Due ${dl.dateIso} · $cd",
                                                                                color = if (urgent && !dl.completed) colors.accentCoral else colors.accentAmber,
                                                                                fontSize = 9.5.sp,
                                                                                fontWeight = FontWeight.Bold,
                                                                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 1.5.dp)
                                                                            )
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                        }
                                                        Surface(
                                                            color = if (isExpanded) accent.copy(alpha = 0.18f) else colors.glassInput,
                                                            shape = RoundedCornerShape(50),
                                                            border = BorderStroke(0.8.dp, if (isExpanded) accent.copy(alpha = 0.45f) else colors.borderSubtle),
                                                            modifier = Modifier.clickable {
                                                                expandedMilestoneIds = if (isExpanded) {
                                                                    expandedMilestoneIds - ms.id
                                                                } else {
                                                                    expandedMilestoneIds + ms.id
                                                                }
                                                            }
                                                        ) {
                                                            Text(
                                                                text = if (isExpanded) "Hide ▴" else if (subTotal > 0) "Steps ▾" else "+ Sub ▾",
                                                                color = if (isExpanded) accent else colors.inkMuted,
                                                                fontSize = 9.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                            )
                                                        }
                                                        Text(
                                                            text = "✕",
                                                            color = colors.inkMuted,
                                                            fontSize = 11.sp,
                                                            modifier = Modifier
                                                                .clickable { onDeleteMilestone(ms.id) }
                                                                .padding(horizontal = 4.dp)
                                                        )
                                                    }
                                                    if (!ms.completed) {
                                                        MarkContinuousWeightSlider(
                                                            value = sliderWeight,
                                                            onValueChange = {
                                                                sliderWeight = it
                                                                isWeightConfirmed = true
                                                            },
                                                            onValueChangeFinished = {
                                                                isWeightConfirmed = true
                                                                onUpdateMilestoneWeight(ms.id, sliderWeight)
                                                            },
                                                            accentColor = accent,
                                                            compact = true,
                                                            isConfirmed = isWeightConfirmed
                                                        )
                                                    }
                                                    AnimatedVisibility(visible = isExpanded) {
                                                        Column(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(start = 14.dp, top = 4.dp),
                                                            verticalArrangement = Arrangement.spacedBy(6.dp)
                                                        ) {
                                                            HorizontalDivider(color = colors.borderSubtle)
                                                            if (ms.subSteps.isEmpty()) {
                                                                Text(
                                                                    text = "Break this chapter into smaller checkable sub-steps.",
                                                                    color = colors.inkMuted,
                                                                    fontSize = 11.sp
                                                                )
                                                            } else {
                                                                ms.subSteps.forEach { sub ->
                                                                    Row(
                                                                        modifier = Modifier
                                                                            .fillMaxWidth()
                                                                            .clip(RoundedCornerShape(9.dp))
                                                                            .background(colors.glassInput)
                                                                            .clickable { onToggleSubStep(ms.id, sub.id) }
                                                                            .padding(horizontal = 9.dp, vertical = 7.dp),
                                                                        verticalAlignment = Alignment.CenterVertically,
                                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                                    ) {
                                                                        Surface(
                                                                            color = if (sub.completed) accent else Color.Transparent,
                                                                            shape = CircleShape,
                                                                            border = BorderStroke(
                                                                                1.3.dp,
                                                                                if (sub.completed) accent else colors.borderStrong
                                                                            ),
                                                                            modifier = Modifier.size(16.dp)
                                                                        ) {
                                                                            if (sub.completed) {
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
                                                                            text = sub.text,
                                                                            color = if (sub.completed) colors.inkMuted else colors.inkPrimary,
                                                                            fontSize = 12.sp,
                                                                            textDecoration = if (sub.completed) TextDecoration.LineThrough else TextDecoration.None,
                                                                            modifier = Modifier.weight(1f)
                                                                        )
                                                                        Text(
                                                                            text = "✕",
                                                                            color = colors.inkMuted,
                                                                            fontSize = 10.5.sp,
                                                                            modifier = Modifier
                                                                                .clickable { onDeleteSubStep(ms.id, sub.id) }
                                                                                .padding(horizontal = 4.dp)
                                                                        )
                                                                    }
                                                                }
                                                            }
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                OutlinedTextField(
                                                                    value = subStepDraft,
                                                                    onValueChange = { subStepDrafts = subStepDrafts + (ms.id to it) },
                                                                    placeholder = { Text("Add sub-step...", fontSize = 11.5.sp) },
                                                                    singleLine = true,
                                                                    keyboardOptions = KeyboardOptions(
                                                                        capitalization = KeyboardCapitalization.Sentences,
                                                                        imeAction = ImeAction.Done
                                                                    ),
                                                                    keyboardActions = KeyboardActions(
                                                                        onDone = {
                                                                            if (subStepDraft.isNotBlank()) {
                                                                                onAddSubStep(ms.id, subStepDraft.trim())
                                                                                subStepDrafts = subStepDrafts - ms.id
                                                                            }
                                                                        }
                                                                    ),
                                                                    modifier = Modifier.weight(1f),
                                                                    colors = OutlinedTextFieldDefaults.colors(
                                                                        focusedBorderColor = accent,
                                                                        unfocusedBorderColor = colors.borderSubtle
                                                                    )
                                                                )
                                                                Surface(
                                                                    color = if (subStepDraft.isNotBlank()) accent else colors.glassInput,
                                                                    shape = RoundedCornerShape(9.dp),
                                                                    modifier = Modifier
                                                                        .tactilePressScale(enabled = subStepDraft.isNotBlank())
                                                                        .clickable(enabled = subStepDraft.isNotBlank()) {
                                                                            onAddSubStep(ms.id, subStepDraft.trim())
                                                                            subStepDrafts = subStepDrafts - ms.id
                                                                        }
                                                                ) {
                                                                    Text(
                                                                        text = "+ Add sub-step",
                                                                        color = if (subStepDraft.isNotBlank()) colors.heroInk else colors.inkMuted,
                                                                        fontSize = 10.5.sp,
                                                                        fontWeight = FontWeight.ExtraBold,
                                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    // Quick + Add step row
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        OutlinedTextField(
                                            value = newMilestoneText,
                                            onValueChange = { newMilestoneText = it },
                                            placeholder = { Text("Add a step...", fontSize = 12.sp) },
                                            singleLine = true,
                                            keyboardOptions = KeyboardOptions(
                                                capitalization = KeyboardCapitalization.Sentences,
                                                imeAction = ImeAction.Done
                                            ),
                                            keyboardActions = KeyboardActions(
                                                onDone = {
                                                    if (newMilestoneText.isNotBlank()) {
                                                        onAddMilestone(newMilestoneText.trim())
                                                        newMilestoneText = ""
                                                    }
                                                }
                                            ),
                                            modifier = Modifier.weight(1f),
                                            colors = OutlinedTextFieldDefaults.colors(
                                                focusedBorderColor = accent,
                                                unfocusedBorderColor = colors.borderSubtle
                                            )
                                        )
                                        Surface(
                                            color = if (newMilestoneText.isNotBlank()) accent else colors.glassRow,
                                            shape = RoundedCornerShape(10.dp),
                                            modifier = Modifier
                                                .tactilePressScale(enabled = newMilestoneText.isNotBlank())
                                                .clickable(enabled = newMilestoneText.isNotBlank()) {
                                                    onAddMilestone(newMilestoneText.trim())
                                                    newMilestoneText = ""
                                                }
                                        ) {
                                            Text(
                                                text = "+ Add step",
                                                color = if (newMilestoneText.isNotBlank()) colors.heroInk else colors.inkMuted,
                                                fontSize = 11.5.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 14.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // =============================================================
                // TAB 2: BILLBOARD (Unified Pinned Notes + Odysseus Briefs)
                // =============================================================
                ProjectDetailTab.BILLBOARD -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 84.dp),
                        verticalArrangement = Arrangement.spacedBy(11.dp)
                    ) {
                        item(key = "billboard_actions") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Surface(
                                    color = colors.accentCyan.copy(alpha = if (colors.isDark) 0.20f else 0.13f),
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.55f)),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable { showPinNotePicker = true }
                                ) {
                                    Text(
                                        text = "+ Pin Note",
                                        color = colors.accentCyan,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                                    )
                                }
                                Surface(
                                    color = colors.glassCard,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.borderStrong),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable { showNewNoteDialog = true }
                                ) {
                                    Text(
                                        text = "+ New Project Note",
                                        color = colors.inkPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp)
                                    )
                                }
                            }
                        }

                        // Pinned Vault Notes & Files
                        item(key = "billboard_notes") {
                            MarkGlassCard(
                                cornerRadius = 20.dp,
                                accentBorderColor = colors.accentCyan.copy(alpha = 0.45f),
                                contentPadding = PaddingValues(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    DeskBentoHeader(
                                        eyebrow = "Billboard",
                                        title = "Pinned Notes & Files",
                                        accentColor = colors.accentCyan,
                                        badgeText = "${resolvedNotes.size}"
                                    )
                                    if (resolvedNotes.isEmpty()) {
                                        Text(
                                            text = "Pin any existing vault note or create a note saved directly inside this project folder.",
                                            color = colors.inkMuted,
                                            fontSize = 11.5.sp
                                        )
                                    } else {
                                        resolvedNotes.forEach { note ->
                                            Surface(
                                                color = colors.glassRow,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .tactilePressScale()
                                                    .clickable { onOpenNoteFile(note.file) }
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 11.dp, vertical = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = MarkIcons.Note,
                                                        contentDescription = null,
                                                        tint = colors.accentCyan,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = note.title,
                                                            color = colors.inkPrimary,
                                                            fontSize = 12.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        Text(
                                                            text = note.relativePath,
                                                            color = colors.inkMuted,
                                                            fontSize = 10.sp,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                    Text(
                                                        text = "✕",
                                                        color = colors.inkMuted,
                                                        fontSize = 11.sp,
                                                        modifier = Modifier
                                                            .clickable { onUnpinNote(note) }
                                                            .padding(horizontal = 6.dp, vertical = 4.dp)
                                                    )
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Related Odysseus Research Briefs folded onto Billboard
                        item(key = "billboard_briefs") {
                            MarkGlassCard(
                                cornerRadius = 20.dp,
                                accentBorderColor = colors.accentAmber.copy(alpha = 0.45f),
                                contentPadding = PaddingValues(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                    DeskBentoHeader(
                                        eyebrow = "Odysseus",
                                        title = "Research Briefs",
                                        accentColor = colors.accentAmber,
                                        badgeText = "${relatedBriefs.size}"
                                    )
                                    if (relatedBriefs.isEmpty()) {
                                        Text(
                                            text = "Research briefs tagged to ${project.title} or its Pillar appear here automatically.",
                                            color = colors.inkMuted,
                                            fontSize = 11.5.sp
                                        )
                                    } else {
                                        relatedBriefs.forEach { brief ->
                                            Surface(
                                                color = colors.glassRow,
                                                shape = RoundedCornerShape(12.dp),
                                                border = BorderStroke(1.dp, colors.borderSubtle),
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .tactilePressScale()
                                                    .clickable { onOpenNoteFile(brief.file) }
                                            ) {
                                                Row(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .padding(horizontal = 11.dp, vertical = 9.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    Icon(
                                                        imageVector = MarkIcons.Globe,
                                                        contentDescription = null,
                                                        tint = colors.accentAmber,
                                                        modifier = Modifier.size(15.dp)
                                                    )
                                                    Column(modifier = Modifier.weight(1f)) {
                                                        Text(
                                                            text = brief.title,
                                                            color = colors.inkPrimary,
                                                            fontSize = 12.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                        if (brief.topic.isNotBlank()) {
                                                            Text(
                                                                text = brief.topic,
                                                                color = colors.inkMuted,
                                                                fontSize = 10.sp,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                        }
                                                    }
                                                    Text(
                                                        text = "↗",
                                                        color = colors.accentAmber,
                                                        fontSize = 12.sp,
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

                // =============================================================
                // TAB 3: ASK MARK (Project-Scoped Chat Pre-Loaded with Context)
                // =============================================================
                ProjectDetailTab.ASK_MARK -> {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = 74.dp),
                        verticalArrangement = Arrangement.spacedBy(9.dp)
                    ) {
                        // Pre-loaded context status bar
                        MarkGlassCard(
                            cornerRadius = 16.dp,
                            accentBorderColor = accent.copy(alpha = 0.45f),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 9.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                    Text(
                                        text = "PROJECT CONTEXT LOADED",
                                        color = accent,
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.8.sp
                                    )
                                    Text(
                                        text = "${project.milestones.size} steps · ${project.deadlines.size} deadlines · $billboardCount billboard items",
                                        color = colors.inkSecondary,
                                        fontSize = 11.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.borderStrong),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable {
                                            onAskMarkAboutProject(scopedContextPayload, "Project: ${project.title}")
                                        }
                                ) {
                                    Text(
                                        text = "Full chat ↗",
                                        color = colors.inkPrimary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                    )
                                }
                            }
                        }

                        // Chat thread / starter prompts
                        LazyColumn(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            if (chatMessages.isEmpty()) {
                                item(key = "ask_mark_starters") {
                                    MarkGlassCard(
                                        cornerRadius = 18.dp,
                                        contentPadding = PaddingValues(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(9.dp)) {
                                            Text(
                                                text = "Ask Mark anything about ${project.title}",
                                                color = colors.inkPrimary,
                                                fontSize = 14.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                            Text(
                                                text = "Mark already has your summary, steps, deadlines, pinned notes, and research briefs in view.",
                                                color = colors.inkSecondary,
                                                fontSize = 12.sp,
                                                lineHeight = 17.sp
                                            )
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                listOf(
                                                    "What's my best next move?",
                                                    "Break down my hardest step",
                                                    "Summarize my Billboard notes"
                                                ).forEach { promptChip ->
                                                    Surface(
                                                        color = colors.glassRow,
                                                        shape = RoundedCornerShape(50),
                                                        border = BorderStroke(1.dp, colors.borderStrong),
                                                        modifier = Modifier
                                                            .tactilePressScale()
                                                            .clickable { sendScopedAskMark(promptChip) }
                                                    ) {
                                                        Text(
                                                            text = promptChip,
                                                            color = colors.inkPrimary,
                                                            fontSize = 11.sp,
                                                            fontWeight = FontWeight.SemiBold,
                                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            } else {
                                items(chatMessages, key = { it.id }) { msg ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = if (msg.isUser) Arrangement.End else Arrangement.Start
                                    ) {
                                        Surface(
                                            color = if (msg.isUser) accent else colors.glassCard,
                                            shape = RoundedCornerShape(16.dp),
                                            border = BorderStroke(
                                                1.dp,
                                                if (msg.isUser) accent else colors.borderStrong
                                            ),
                                            modifier = Modifier.widthIn(max = 290.dp)
                                        ) {
                                            if (!msg.isUser && msg.text.isEmpty() && isChatGenerating) {
                                                Row(
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                ) {
                                                    CircularProgressIndicator(
                                                        modifier = Modifier.size(14.dp),
                                                        color = accent,
                                                        strokeWidth = 2.dp
                                                    )
                                                    Text("Thinking...", color = colors.inkSecondary, fontSize = 12.sp)
                                                }
                                            } else {
                                                Text(
                                                    text = msg.text,
                                                    color = if (msg.isUser) colors.heroInk else colors.inkPrimary,
                                                    fontSize = 12.5.sp,
                                                    lineHeight = 18.sp,
                                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // Composer bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedTextField(
                                value = chatInput,
                                onValueChange = { chatInput = it },
                                placeholder = { Text("Ask Mark about ${project.title}...", fontSize = 12.sp) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(
                                    capitalization = KeyboardCapitalization.Sentences,
                                    imeAction = ImeAction.Send
                                ),
                                keyboardActions = KeyboardActions(
                                    onSend = { sendScopedAskMark(chatInput) }
                                ),
                                modifier = Modifier.weight(1f),
                                colors = OutlinedTextFieldDefaults.colors(
                                    focusedBorderColor = accent,
                                    unfocusedBorderColor = colors.borderStrong
                                )
                            )
                            Surface(
                                color = if (chatInput.isNotBlank() && !isChatGenerating) accent else colors.glassRow,
                                shape = CircleShape,
                                modifier = Modifier
                                    .size(44.dp)
                                    .tactilePressScale(enabled = chatInput.isNotBlank() && !isChatGenerating)
                                    .clickable(enabled = chatInput.isNotBlank() && !isChatGenerating) {
                                        sendScopedAskMark(chatInput)
                                    }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Icon(
                                        imageVector = MarkIcons.Send,
                                        contentDescription = "Send",
                                        tint = if (chatInput.isNotBlank() && !isChatGenerating) colors.heroInk else colors.inkMuted,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showPinNotePicker) {
        PinVaultNotePickerDialog(
            allVaultNoteFiles = allVaultNoteFiles,
            alreadyPinnedPaths = resolvedNotes.map { it.file.absolutePath }.toSet(),
            onPin = { file ->
                onPinExistingNote(file)
                showPinNotePicker = false
            },
            onDismiss = { showPinNotePicker = false }
        )
    }

    if (showNewNoteDialog) {
        var noteTitle by remember { mutableStateOf("") }
        var noteBody by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showNewNoteDialog = false },
            containerColor = colors.modalBg,
            titleContentColor = colors.inkPrimary,
            title = { Text("New Project Note", fontWeight = FontWeight.ExtraBold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = noteTitle,
                        onValueChange = { noteTitle = it },
                        label = { Text("Title") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = noteBody,
                        onValueChange = { noteBody = it },
                        label = { Text("Notes") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = noteTitle.isNotBlank() || noteBody.isNotBlank(),
                    onClick = {
                        onCreateProjectNote(noteTitle.trim(), noteBody.trim())
                        showNewNoteDialog = false
                    }
                ) {
                    Text("Create & Pin", fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewNoteDialog = false }) {
                    Text("Cancel", color = colors.inkMuted)
                }
            }
        )
    }

    if (showAddDeadlineDialog) {
        AddProjectDeadlineDialog(
            milestones = project.milestones,
            onDismiss = { showAddDeadlineDialog = false },
            onConfirm = { label, dateIso, milestoneId, milestoneTitle ->
                onAddDeadline(label, dateIso, milestoneId, milestoneTitle)
                showAddDeadlineDialog = false
            }
        )
    }

    if (confirmDeleteProject) {
        AlertDialog(
            onDismissRequest = { confirmDeleteProject = false },
            containerColor = colors.modalBg,
            titleContentColor = colors.inkPrimary,
            title = { Text("Delete Project?", fontWeight = FontWeight.ExtraBold) },
            text = {
                Text(
                    text = "This removes \"${project.title}\" from The Desk. Your Markdown notes stay safe inside your vault.",
                    color = colors.inkSecondary,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmDeleteProject = false
                        onDeleteProject(project.id)
                    }
                ) {
                    Text("Delete", color = colors.accentCoral, fontWeight = FontWeight.Bold)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDeleteProject = false }) {
                    Text("Cancel", color = colors.inkMuted)
                }
            }
        )
    }
}

// =========================================================================
// REUSABLE PIN VAULT NOTE PICKER & DEADLINE DIALOGS
// =========================================================================

@Composable
internal fun PinVaultNotePickerDialog(
    allVaultNoteFiles: List<File>,
    alreadyPinnedPaths: Set<String>,
    onPin: (File) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    var search by remember { mutableStateOf("") }
    val candidates = remember(allVaultNoteFiles, search, alreadyPinnedPaths) {
        val q = search.trim().lowercase(Locale.US)
        allVaultNoteFiles
            .filter { it.absolutePath !in alreadyPinnedPaths }
            .filter { q.isEmpty() || it.nameWithoutExtension.replace('_', ' ').lowercase(Locale.US).contains(q) }
            .take(25)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.modalBg,
        titleContentColor = colors.inkPrimary,
        title = { Text("Pin Vault Note", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = search,
                    onValueChange = { search = it },
                    placeholder = { Text("Search notes...") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                if (candidates.isEmpty()) {
                    Text("No matching unpinned notes found.", color = colors.inkMuted, fontSize = 12.sp)
                } else {
                    Column(
                        modifier = Modifier
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        candidates.take(12).forEach { file ->
                            Surface(
                                color = colors.glassRow,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { onPin(file) }
                            ) {
                                Text(
                                    text = file.nameWithoutExtension.replace('_', ' '),
                                    color = colors.inkPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 8.dp)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AddProjectDeadlineDialog(
    milestones: List<ProjectMilestone> = emptyList(),
    onDismiss: () -> Unit,
    onConfirm: (label: String, dateIso: String, milestoneId: String, milestoneTitle: String) -> Unit
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val today = remember { LocalDate.now() }
    var label by remember { mutableStateOf("") }
    var selectedDate by remember { mutableStateOf(today.plusDays(7)) }
    var pinToMilestoneMode by remember { mutableStateOf(false) }
    var selectedMilestoneId by remember { mutableStateOf<String?>(null) }
    val selectedMilestone = milestones.firstOrNull { it.id == selectedMilestoneId }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.modalBg,
        titleContentColor = colors.inkPrimary,
        title = { Text("Add Deadline", fontWeight = FontWeight.ExtraBold) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (milestones.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        val standaloneSel = !pinToMilestoneMode
                        Surface(
                            color = if (standaloneSel) colors.accentAmber.copy(alpha = 0.22f) else colors.glassRow,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, if (standaloneSel) colors.accentAmber else colors.borderSubtle),
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    pinToMilestoneMode = false
                                    selectedMilestoneId = null
                                }
                        ) {
                            Text(
                                text = "Project / Custom",
                                color = if (standaloneSel) colors.accentAmber else colors.inkSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                        Surface(
                            color = if (pinToMilestoneMode) colors.accentAmber.copy(alpha = 0.22f) else colors.glassRow,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, if (pinToMilestoneMode) colors.accentAmber else colors.borderSubtle),
                            modifier = Modifier
                                .weight(1f)
                                .clickable {
                                    pinToMilestoneMode = true
                                    if (selectedMilestoneId == null) {
                                        val firstMs = milestones.firstOrNull { !it.completed } ?: milestones.firstOrNull()
                                        selectedMilestoneId = firstMs?.id
                                        if (label.isBlank() && firstMs != null) {
                                            label = firstMs.text
                                        }
                                    }
                                }
                        ) {
                            Text(
                                text = "Pin to Milestone",
                                color = if (pinToMilestoneMode) colors.accentAmber else colors.inkSecondary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp)
                            )
                        }
                    }

                    if (pinToMilestoneMode) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            milestones.forEach { ms ->
                                val picked = selectedMilestoneId == ms.id
                                Surface(
                                    color = if (picked) MarkBrandPalette.BrandOrange.copy(alpha = 0.22f) else colors.glassRow,
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(
                                        1.dp,
                                        if (picked) MarkBrandPalette.BrandOrange else colors.borderSubtle
                                    ),
                                    modifier = Modifier.clickable {
                                        val prevTitle = selectedMilestone?.text
                                        selectedMilestoneId = ms.id
                                        if (label.isBlank() || label == prevTitle) {
                                            label = ms.text
                                        }
                                    }
                                ) {
                                    Text(
                                        text = ms.text,
                                        color = if (picked) MarkBrandPalette.BrandOrange else colors.inkSecondary,
                                        fontSize = 11.sp,
                                        fontWeight = if (picked) FontWeight.ExtraBold else FontWeight.Medium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = {
                        Text(if (pinToMilestoneMode && selectedMilestone != null) "Deadline Label (Linked)" else "Deadline Label")
                    },
                    placeholder = {
                        Text(
                            if (pinToMilestoneMode) "Defaults to selected milestone"
                            else "e.g., Finish before the holidays"
                        )
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf(
                        "Tomorrow" to today.plusDays(1),
                        "+3 days" to today.plusDays(3),
                        "Next week" to today.plusDays(7),
                        "End of month" to today.withDayOfMonth(today.lengthOfMonth())
                    ).forEach { (presetLabel, presetDate) ->
                        val sel = selectedDate == presetDate
                        Surface(
                            color = if (sel) colors.accentAmber.copy(alpha = 0.22f) else colors.glassRow,
                            shape = RoundedCornerShape(50),
                            border = BorderStroke(1.dp, if (sel) colors.accentAmber else colors.borderSubtle),
                            modifier = Modifier.clickable { selectedDate = presetDate }
                        ) {
                            Text(
                                text = presetLabel,
                                color = if (sel) colors.accentAmber else colors.inkSecondary,
                                fontSize = 10.5.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
                Surface(
                    color = colors.glassRow,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, colors.borderStrong),
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            DatePickerDialog(
                                context,
                                { _, y, m, d ->
                                    selectedDate = LocalDate.of(y, m + 1, d)
                                },
                                selectedDate.year,
                                selectedDate.monthValue - 1,
                                selectedDate.dayOfMonth
                            ).show()
                        }
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Target Date",
                            color = colors.inkSecondary,
                            fontSize = 12.sp
                        )
                        Text(
                            text = selectedDate.toString(),
                            color = colors.inkPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        },
        confirmButton = {
            val resolvedLabel = label.trim().ifBlank { selectedMilestone?.text.orEmpty() }
            TextButton(
                enabled = resolvedLabel.isNotBlank(),
                onClick = {
                    val linked = if (pinToMilestoneMode) selectedMilestone else null
                    onConfirm(
                        resolvedLabel,
                        selectedDate.toString(),
                        linked?.id.orEmpty(),
                        linked?.text.orEmpty()
                    )
                }
            ) {
                Text("Add Deadline", fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.inkMuted)
            }
        }
    )
}

// =========================================================================
// FULL-SCREEN ANIMATED VOICE-FIRST "+ NEW PROJECT" 4-SLIDE SLIDESHOW
// =========================================================================

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewProjectVoiceSlideshow(
    existingPillars: List<DeskPillar>,
    initialPillarId: String?,
    allVaultNoteFiles: List<File>,
    preferences: MarkPreferences,
    onDismiss: () -> Unit,
    onSaveProject: (
        project: OdysseusProject,
        suggestedNewPillar: ProjectPurposePreset?,
        pinnedFiles: List<File>
    ) -> Unit
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val reducedMotion = rememberReducedMotionEnabled()

    val captionProgress by MarkVoiceEngine.captionProgress.collectAsState()
    val slideSpeech by MarkVoiceEngine.slideSpeechState.collectAsState()
    val isRecording by OfflineAudioRecorder.isRecording.collectAsState()
    val recordingElapsedSec by OfflineAudioRecorder.elapsedSeconds.collectAsState()
    val recordingAmp by OfflineAudioRecorder.amplitudeLevel.collectAsState()
    val isListeningActive = slideSpeech.isListening || isRecording
    val activeElapsedSec = if (slideSpeech.isListening) slideSpeech.elapsedSeconds else recordingElapsedSec
    val activeAmp = if (slideSpeech.isListening) slideSpeech.rmsLevel else recordingAmp

    var state by remember {
        val prePillar = existingPillars.firstOrNull { it.id == initialPillarId }
        mutableStateOf(
            ProjectCreatorSlideshowState(
                selectedPillarId = prePillar?.id.orEmpty(),
                selectedPillarTitle = prePillar?.title.orEmpty()
            )
        )
    }
    var activeUtteranceId by remember { mutableStateOf("") }
    var slideDraftText by remember(state.currentSlide) { mutableStateOf("") }
    var expandedSlideMilestoneIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var slideSubStepDrafts by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    var showPinPicker by remember { mutableStateOf(false) }
    var showDeadlineDialog by remember { mutableStateOf(false) }
    var voiceStatusHint by remember { mutableStateOf("") }
    var pendingPinnedFiles by remember { mutableStateOf<List<File>>(emptyList()) }

    DisposableEffect(Unit) {
        onDispose {
            MarkVoiceEngine.stopSpeaking()
            MarkVoiceEngine.cancelSlideSpeechRecognition()
            OfflineAudioRecorder.cancelRecording()
        }
    }

    fun handleSlideSubmission(slide: ProjectCreatorSlide, textInput: String, audioClip: OfflineAudioRecorder.RecordedClip? = null) {
        val cleanText = textInput.trim()
        if (cleanText.isEmpty() && audioClip == null) return

        when (slide) {
            ProjectCreatorSlide.ABOUT -> {
                if (audioClip != null && !LlmEngine.isReadyForStatelessAudio) {
                    voiceStatusHint = "Voice transcription needs the on-device model loaded — type below anytime."
                    return
                }
                state = state.copy(isProcessingAi = true, rawAboutInput = cleanText.ifBlank { state.rawAboutInput })
                voiceStatusHint = if (audioClip != null) "Listening & summarizing..." else ""
                scope.launch {
                    val prompt = if (audioClip != null) {
                        "Listen to the user's project description and return ONLY compact JSON: {\"title\": \"short title under 6 words\", \"summary\": \"1-2 sentence summary\"}."
                    } else {
                        "Condense this project idea into ONLY compact JSON: {\"title\": \"short title under 6 words\", \"summary\": \"1-2 sentence summary\"}.\nUser: $cleanText"
                    }
                    val aiRaw = withContext(Dispatchers.IO) {
                        LlmEngine.runStatelessProjectTurn(
                            prompt = prompt,
                            systemInstruction = "You condense a user's multi-day project idea into a crisp title and short summary JSON. No markdown fences.",
                            audioWavBytes = audioClip?.wavBytes
                        )
                    }
                    val (pair, usedFallback) = ProjectCreatorSlideshowEngine.parseCondensedAboutFromAi(
                        aiResponse = aiRaw,
                        fallbackRawInput = cleanText.ifBlank { state.rawAboutInput }
                    )
                    state = state.copy(
                        title = pair.first,
                        summary = pair.second,
                        rawAboutInput = cleanText.ifBlank { pair.second },
                        isProcessingAi = false,
                        usedOfflineFallback = usedFallback
                    )
                    slideDraftText = ""
                    voiceStatusHint = if (usedFallback && audioClip != null) {
                        "Couldn't transcribe audio — try typing a quick sentence below."
                    } else ""
                }
            }

            ProjectCreatorSlide.STEPS -> {
                if (audioClip != null && !LlmEngine.isReadyForStatelessAudio) {
                    voiceStatusHint = "Voice transcription needs the on-device model loaded — type your steps below."
                    return
                }
                state = state.copy(isProcessingAi = true)
                scope.launch {
                    val aiRaw = if (audioClip != null || LlmEngine.isReadyForStatelessAudio) {
                        withContext(Dispatchers.IO) {
                            LlmEngine.runStatelessProjectTurn(
                                prompt = if (audioClip != null) {
                                    "Extract the user's spoken project steps as a plain newline-separated list (one short step per line, no numbering)."
                                } else {
                                    "Split these project steps into clean, concise milestone lines (one per line, no numbering):\n$cleanText"
                                },
                                systemInstruction = "Output only concise milestone steps, one per line.",
                                audioWavBytes = audioClip?.wavBytes
                            )
                        }
                    } else null
                    val parsedSteps = ProjectCreatorSlideshowEngine.parseMilestonesDeterministic(
                        aiRaw?.takeIf { it.isNotBlank() } ?: cleanText
                    )
                    val merged = (state.milestones + parsedSteps)
                        .distinctBy { it.text.lowercase(Locale.US) }
                    state = state.copy(
                        milestones = merged,
                        isProcessingAi = false,
                        usedOfflineFallback = aiRaw.isNullOrBlank()
                    )
                    slideDraftText = ""
                    voiceStatusHint = ""
                }
            }

            ProjectCreatorSlide.WHY -> {
                if (audioClip != null && !LlmEngine.isReadyForStatelessAudio) {
                    voiceStatusHint = "Tap one of the purpose pills above, or type below."
                    return
                }
                state = state.copy(isProcessingAi = true)
                scope.launch {
                    val spokenText = if (audioClip != null) {
                        withContext(Dispatchers.IO) {
                            LlmEngine.runStatelessProjectTurn(
                                prompt = "Transcribe the user's answer in one short sentence and map it to one of: Make money, Learn a skill, Fun, Side work, Life admin.",
                                systemInstruction = "Be concise.",
                                audioWavBytes = audioClip.wavBytes
                            )
                        }.orEmpty()
                    } else cleanText
                    val (matchedPillar, matchedPurpose) = ProjectCreatorSlideshowEngine.matchOrSuggestPillar(
                        purpose = state.selectedPurpose,
                        rawInput = spokenText,
                        existingPillars = existingPillars
                    )
                    state = state.copy(
                        selectedPurpose = matchedPurpose ?: state.selectedPurpose,
                        selectedPillarId = matchedPillar?.id ?: state.selectedPillarId,
                        selectedPillarTitle = matchedPillar?.title ?: matchedPurpose?.defaultPillarTitle ?: state.selectedPillarTitle,
                        isProcessingAi = false
                    )
                    slideDraftText = ""
                    voiceStatusHint = ""
                }
            }

            ProjectCreatorSlide.PIN_AND_DEADLINES -> {
                if (cleanText.isNotBlank()) {
                    val dl = ProjectDeadline(
                        label = cleanText,
                        dateIso = LocalDate.now().plusDays(7).toString()
                    )
                    state = state.copy(deadlines = state.deadlines + dl)
                    slideDraftText = ""
                }
            }
        }
    }

    fun startRawAudioFallback(forSlide: ProjectCreatorSlide, reason: String) {
        if (!LlmEngine.isReadyForStatelessAudio) {
            voiceStatusHint = if (reason.isNotBlank()) {
                "$reason — type your answer below."
            } else {
                "Speech recognition unavailable — type your answer below."
            }
            return
        }
        voiceStatusHint = "Listening via on-device audio (max ${OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS}s)..."
        val started = OfflineAudioRecorder.startRecording(
            maxDurationSeconds = OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS,
            silenceAutoStopMs = OfflineAudioRecorder.DEFAULT_SILENCE_AUTO_STOP_MS,
            onAutoStopped = { clip ->
                scope.launch(Dispatchers.Main) {
                    if (clip != null) {
                        handleSlideSubmission(forSlide, "", clip)
                    } else {
                        voiceStatusHint = "No speech heard — tap the mic to try again or type below."
                    }
                }
            },
            onMaxDurationReached = { clip ->
                scope.launch(Dispatchers.Main) {
                    handleSlideSubmission(forSlide, "", clip)
                }
            }
        )
        if (!started) {
            voiceStatusHint = "Microphone unavailable — type your answer below."
        }
    }

    fun startSafeVoiceCapture(forSlide: ProjectCreatorSlide) {
        MarkVoiceEngine.stopSpeaking()
        OfflineAudioRecorder.cancelRecording()
        val hasPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPerm) {
            voiceStatusHint = "Microphone permission needed — tap the mic to allow, or type below."
            return
        }

        voiceStatusHint = ""
        MarkVoiceEngine.startSlideSpeechRecognition(
            context = context,
            maxDurationSeconds = OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS,
            onPartialText = { partial ->
                slideDraftText = partial
            },
            onFinalText = { finalText ->
                slideDraftText = finalText
                voiceStatusHint = ""
                handleSlideSubmission(forSlide, finalText)
            },
            onFallbackToRawAudio = {
                startRawAudioFallback(forSlide, "")
            },
            onErrorMessage = { msg ->
                voiceStatusHint = msg
            }
        )
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            voiceStatusHint = ""
            startSafeVoiceCapture(state.currentSlide)
        } else {
            voiceStatusHint = "Microphone permission denied — allow mic access or type below."
            Toast.makeText(context, "Mic permission needed for voice capture", Toast.LENGTH_SHORT).show()
        }
    }

    // Speak each slide's question with live word highlighting when slide opens (unless muted).
    // Voice capture is strictly tap-only: never auto-start the mic when a slide opens.
    LaunchedEffect(state.currentSlide, state.isMuted) {
        MarkVoiceEngine.cancelSlideSpeechRecognition()
        OfflineAudioRecorder.cancelRecording()
        voiceStatusHint = ""
        if (!state.isMuted) {
            activeUtteranceId = MarkVoiceEngine.speakWithWordTracking(
                text = state.currentSlide.question,
                station = MarkStation.ODYSSEUS,
                preferences = preferences
            )
        } else {
            MarkVoiceEngine.stopSpeaking()
            activeUtteranceId = ""
        }
    }

    Dialog(
        onDismissRequest = {
            MarkVoiceEngine.stopSpeaking()
            MarkVoiceEngine.cancelSlideSpeechRecognition()
            OfflineAudioRecorder.cancelRecording()
            onDismiss()
        },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        listOf(colors.skyTop, colors.skyMid, colors.skyBottom)
                    )
                )
                .statusBarsPadding()
                .navigationBarsPadding()
                .imePadding()
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                // Top Progress Bar + Mute + Close
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        ProjectCreatorSlide.entries.forEach { s ->
                            val reached = s.index <= state.currentSlide.index
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .height(4.dp)
                                    .clip(RoundedCornerShape(50))
                                    .background(
                                        if (reached) MarkBrandPalette.BrandOrange
                                        else colors.borderSubtle
                                    )
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Text(
                        text = "${state.currentSlide.index + 1}/${ProjectCreatorSlide.entries.size}",
                        color = colors.inkMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Surface(
                        color = colors.glassCard,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .size(34.dp)
                            .tactilePressScale()
                            .clickable {
                                val nextMuted = !state.isMuted
                                if (nextMuted) MarkVoiceEngine.stopSpeaking()
                                state = state.copy(isMuted = nextMuted)
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (state.isMuted) MarkIcons.SpeakerOff else MarkIcons.SpeakerOn,
                                contentDescription = if (state.isMuted) "Unmute Mark" else "Mute Mark",
                                tint = if (state.isMuted) colors.inkMuted else MarkBrandPalette.BrandOrange,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(6.dp))
                    Surface(
                        color = colors.glassCard,
                        shape = CircleShape,
                        border = BorderStroke(1.dp, colors.borderStrong),
                        modifier = Modifier
                            .size(34.dp)
                            .tactilePressScale()
                            .clickable {
                                MarkVoiceEngine.stopSpeaking()
                                MarkVoiceEngine.cancelSlideSpeechRecognition()
                                OfflineAudioRecorder.cancelRecording()
                                onDismiss()
                            }
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = MarkIcons.Close,
                                contentDescription = "Close project creator",
                                tint = colors.inkPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }

                // Animated Slideshow Body
                AnimatedContent(
                    targetState = state.currentSlide,
                    transitionSpec = {
                        val dur = MarkMotionTokens.resolveTransitionDurationMs(260, reducedMotion)
                        if (dur == 0) {
                            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                        } else {
                            val forward = targetState.index >= initialState.index
                            (slideInHorizontally(tween(dur)) { w -> if (forward) w / 3 else -w / 3 } + fadeIn(tween(dur))) togetherWith
                                (slideOutHorizontally(tween(dur)) { w -> if (forward) -w / 4 else w / 4 } + fadeOut(tween(dur)))
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    label = "new_project_slideshow"
                ) { slide ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Spacer(modifier = Modifier.height(6.dp))

                        // Spoken Caption Question with Live Word-by-Word Highlighting
                        val questionWords = remember(slide.question) {
                            slide.question.split(Regex("\\s+")).filter { it.isNotBlank() }
                        }
                        val matchesActiveSpeech = !state.isMuted &&
                            activeUtteranceId.isNotEmpty() &&
                            captionProgress.utteranceId == activeUtteranceId
                        val highlightedIdx = when {
                            state.isMuted || reducedMotion -> questionWords.lastIndex
                            matchesActiveSpeech && captionProgress.completed -> questionWords.lastIndex
                            matchesActiveSpeech -> captionProgress.activeWordIndex
                            else -> questionWords.lastIndex
                        }

                        val annotatedQuestion = buildAnnotatedString {
                            questionWords.forEachIndexed { idx, word ->
                                val isCurrentWord = matchesActiveSpeech &&
                                    captionProgress.isSpeaking &&
                                    idx == highlightedIdx
                                val isSpoken = idx <= highlightedIdx
                                val wordColor = when {
                                    isCurrentWord -> MarkBrandPalette.BrandOrange
                                    isSpoken -> colors.inkPrimary
                                    else -> colors.inkMuted.copy(alpha = 0.55f)
                                }
                                withStyle(
                                    SpanStyle(
                                        color = wordColor,
                                        fontWeight = if (isCurrentWord || isSpoken) FontWeight.ExtraBold else FontWeight.SemiBold
                                    )
                                ) {
                                    append(word)
                                }
                                if (idx < questionWords.lastIndex) append(" ")
                            }
                        }

                        Text(
                            text = annotatedQuestion,
                            fontSize = 26.sp,
                            lineHeight = 33.sp
                        )
                        Text(
                            text = slide.helperSubtitle,
                            color = colors.inkSecondary,
                            fontSize = 13.5.sp,
                            lineHeight = 19.sp
                        )

                        // Tap-Only Voice Capture Control Pill (live STT + 25s cap)
                        val resolvedVoiceHint = voiceStatusHint.ifBlank { slideSpeech.statusMessage }
                        val isVoiceWarning = resolvedVoiceHint.contains("denied", ignoreCase = true) ||
                            resolvedVoiceHint.contains("No speech", ignoreCase = true) ||
                            resolvedVoiceHint.contains("unavailable", ignoreCase = true) ||
                            resolvedVoiceHint.contains("permission", ignoreCase = true) ||
                            resolvedVoiceHint.contains("Couldn't", ignoreCase = true)
                        Surface(
                            color = if (isListeningActive) MarkBrandPalette.BrandOrange.copy(alpha = 0.20f) else colors.glassCard,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(
                                1.25.dp,
                                when {
                                    isListeningActive -> MarkBrandPalette.BrandOrange
                                    isVoiceWarning -> colors.accentAmber.copy(alpha = 0.65f)
                                    else -> colors.borderStrong
                                }
                            ),
                            modifier = Modifier
                                .fillMaxWidth()
                                .tactilePressScale()
                                .clickable {
                                    if (slideSpeech.isListening) {
                                        MarkVoiceEngine.stopSlideSpeechRecognition(deliverPartialIfAny = true)
                                    } else if (isRecording) {
                                        val clip = OfflineAudioRecorder.stopAndBuildWav()
                                        if (clip != null) {
                                            handleSlideSubmission(slide, "", clip)
                                        } else {
                                            voiceStatusHint = "No speech heard — tap the mic to try again or type below."
                                        }
                                    } else {
                                        val hasPerm = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (hasPerm) {
                                            startSafeVoiceCapture(slide)
                                        } else {
                                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                }
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp)
                            ) {
                                val ringAlpha = if (isListeningActive && !reducedMotion) {
                                    (0.35f + activeAmp * 0.65f).coerceIn(0.35f, 1f)
                                } else 1f
                                Surface(
                                    color = if (isListeningActive) MarkBrandPalette.BrandOrange.copy(alpha = ringAlpha) else colors.activePillBg,
                                    shape = CircleShape,
                                    modifier = Modifier.size(40.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        Icon(
                                            imageVector = if (isListeningActive) MarkIcons.Stop else MarkIcons.Mic,
                                            contentDescription = if (isListeningActive) "Stop listening" else "Speak answer",
                                            tint = if (isListeningActive) Color.White else colors.activePillInk,
                                            modifier = Modifier.size(19.dp)
                                        )
                                    }
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = if (isListeningActive) {
                                            "Listening · ${activeElapsedSec}s / ${OfflineAudioRecorder.PROJECT_CREATOR_MAX_SECONDS}s"
                                        } else {
                                            "Tap to speak your answer"
                                        },
                                        color = colors.inkPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.ExtraBold
                                    )
                                    Text(
                                        text = resolvedVoiceHint.ifBlank {
                                            if (isListeningActive) {
                                                if (slideSpeech.partialText.isNotBlank()) {
                                                    "\"${slideSpeech.partialText}\""
                                                } else {
                                                    "Listening live · tap to stop and apply"
                                                }
                                            } else {
                                                "Tap the mic anytime, or type directly below"
                                            }
                                        },
                                        color = if (isVoiceWarning) colors.accentAmber else colors.inkMuted,
                                        fontSize = 11.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (state.isProcessingAi) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(18.dp),
                                        color = MarkBrandPalette.BrandOrange,
                                        strokeWidth = 2.dp
                                    )
                                }
                            }
                        }

                        // Slide-specific interactive controls
                        when (slide) {
                            ProjectCreatorSlide.ABOUT -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = slideDraftText,
                                        onValueChange = { slideDraftText = it },
                                        placeholder = { Text("e.g., Replace my car's front brake pads this month") },
                                        minLines = 2,
                                        maxLines = 4,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        color = if (slideDraftText.isNotBlank()) MarkBrandPalette.BrandOrange else colors.glassRow,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .tactilePressScale(enabled = slideDraftText.isNotBlank())
                                            .clickable(enabled = slideDraftText.isNotBlank()) {
                                                handleSlideSubmission(ProjectCreatorSlide.ABOUT, slideDraftText)
                                            }
                                    ) {
                                        Text(
                                            text = "Set",
                                            color = if (slideDraftText.isNotBlank()) Color.White else colors.inkMuted,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 14.dp)
                                        )
                                    }
                                }

                                if (state.title.isNotBlank() || state.summary.isNotBlank()) {
                                    MarkGlassCard(
                                        cornerRadius = 18.dp,
                                        accentBorderColor = MarkBrandPalette.BrandOrange.copy(alpha = 0.50f),
                                        contentPadding = PaddingValues(14.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            Text(
                                                text = "PROJECT PREVIEW",
                                                color = MarkBrandPalette.BrandOrange,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.ExtraBold,
                                                letterSpacing = 0.9.sp
                                            )
                                            OutlinedTextField(
                                                value = state.title,
                                                onValueChange = { state = state.copy(title = it) },
                                                label = { Text("Title") },
                                                singleLine = true,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                            OutlinedTextField(
                                                value = state.summary,
                                                onValueChange = { state = state.copy(summary = it) },
                                                label = { Text("Short Summary") },
                                                minLines = 2,
                                                maxLines = 3,
                                                modifier = Modifier.fillMaxWidth()
                                            )
                                        }
                                    }
                                }
                            }

                            ProjectCreatorSlide.STEPS -> {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedTextField(
                                        value = slideDraftText,
                                        onValueChange = { slideDraftText = it },
                                        placeholder = { Text("Add one or several steps (comma or newline)...") },
                                        singleLine = true,
                                        keyboardOptions = KeyboardOptions(
                                            capitalization = KeyboardCapitalization.Sentences,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = {
                                                if (slideDraftText.isNotBlank()) {
                                                    handleSlideSubmission(ProjectCreatorSlide.STEPS, slideDraftText)
                                                }
                                            }
                                        ),
                                        modifier = Modifier.weight(1f)
                                    )
                                    Surface(
                                        color = if (slideDraftText.isNotBlank()) MarkBrandPalette.BrandOrange else colors.glassRow,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier
                                            .tactilePressScale(enabled = slideDraftText.isNotBlank())
                                            .clickable(enabled = slideDraftText.isNotBlank()) {
                                                handleSlideSubmission(ProjectCreatorSlide.STEPS, slideDraftText)
                                            }
                                    ) {
                                        Text(
                                            text = "+ Add",
                                            color = if (slideDraftText.isNotBlank()) Color.White else colors.inkMuted,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.ExtraBold,
                                            modifier = Modifier.padding(horizontal = 13.dp, vertical = 14.dp)
                                        )
                                    }
                                }

                                if (state.milestones.isNotEmpty()) {
                                    MarkGlassCard(
                                        cornerRadius = 18.dp,
                                        contentPadding = PaddingValues(12.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                            state.milestones.forEach { ms ->
                                                val isExpanded = ms.id in expandedSlideMilestoneIds
                                                val subDraft = slideSubStepDrafts[ms.id].orEmpty()
                                                Column(
                                                    modifier = Modifier
                                                        .fillMaxWidth()
                                                        .clip(RoundedCornerShape(11.dp))
                                                        .background(colors.glassRow)
                                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                                    verticalArrangement = Arrangement.spacedBy(6.dp)
                                                ) {
                                                    Row(
                                                        modifier = Modifier.fillMaxWidth(),
                                                        verticalAlignment = Alignment.CenterVertically,
                                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                                    ) {
                                                        Surface(
                                                            color = if (ms.completed) MarkBrandPalette.BrandOrange else Color.Transparent,
                                                            shape = CircleShape,
                                                            border = BorderStroke(
                                                                1.5.dp,
                                                                if (ms.completed) MarkBrandPalette.BrandOrange else colors.borderStrong
                                                            ),
                                                            modifier = Modifier
                                                                .size(18.dp)
                                                                .clickable {
                                                                    state = state.copy(
                                                                        milestones = state.milestones.map {
                                                                            if (it.id == ms.id) it.copy(completed = !it.completed) else it
                                                                        }
                                                                    )
                                                                }
                                                        ) {
                                                            if (ms.completed) {
                                                                Box(contentAlignment = Alignment.Center) {
                                                                    Icon(
                                                                        imageVector = MarkIcons.Check,
                                                                        contentDescription = null,
                                                                        tint = Color.White,
                                                                        modifier = Modifier.size(10.dp)
                                                                    )
                                                                }
                                                            }
                                                        }
                                                        Column(
                                                            modifier = Modifier
                                                                .weight(1f)
                                                                .clickable {
                                                                    expandedSlideMilestoneIds = if (isExpanded) {
                                                                        expandedSlideMilestoneIds - ms.id
                                                                    } else {
                                                                        expandedSlideMilestoneIds + ms.id
                                                                    }
                                                                }
                                                        ) {
                                                            Text(
                                                                text = ms.text,
                                                                color = if (ms.completed) colors.inkMuted else colors.inkPrimary,
                                                                fontSize = 13.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                textDecoration = if (ms.completed) TextDecoration.LineThrough else TextDecoration.None
                                                            )
                                                            if (ms.subSteps.isNotEmpty()) {
                                                                Text(
                                                                    text = "${ms.completedSubStepsCount()}/${ms.subSteps.size} sub-steps",
                                                                    color = MarkBrandPalette.BrandOrange,
                                                                    fontSize = 10.sp,
                                                                    fontWeight = FontWeight.Bold
                                                                )
                                                            }
                                                        }
                                                        Surface(
                                                            color = if (isExpanded) MarkBrandPalette.BrandOrange.copy(alpha = 0.16f) else colors.glassInput,
                                                            shape = RoundedCornerShape(50),
                                                            border = BorderStroke(0.8.dp, colors.borderSubtle),
                                                            modifier = Modifier.clickable {
                                                                expandedSlideMilestoneIds = if (isExpanded) {
                                                                    expandedSlideMilestoneIds - ms.id
                                                                } else {
                                                                    expandedSlideMilestoneIds + ms.id
                                                                }
                                                            }
                                                        ) {
                                                            Text(
                                                                text = if (isExpanded) "Hide ▴" else "+ Sub ▾",
                                                                color = if (isExpanded) MarkBrandPalette.BrandOrange else colors.inkMuted,
                                                                fontSize = 9.5.sp,
                                                                fontWeight = FontWeight.Bold,
                                                                modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                                                            )
                                                        }
                                                        Text(
                                                            text = "✕",
                                                            color = colors.inkMuted,
                                                            fontSize = 11.sp,
                                                            modifier = Modifier
                                                                .clickable {
                                                                    state = state.copy(
                                                                        milestones = state.milestones.filterNot { it.id == ms.id }
                                                                    )
                                                                }
                                                                .padding(horizontal = 4.dp)
                                                        )
                                                    }
                                                    AnimatedVisibility(visible = isExpanded) {
                                                        Column(
                                                            modifier = Modifier
                                                                .fillMaxWidth()
                                                                .padding(start = 14.dp, top = 2.dp),
                                                            verticalArrangement = Arrangement.spacedBy(5.dp)
                                                        ) {
                                                            ms.subSteps.forEach { sub ->
                                                                Row(
                                                                    modifier = Modifier
                                                                        .fillMaxWidth()
                                                                        .clip(RoundedCornerShape(8.dp))
                                                                        .background(colors.glassInput)
                                                                        .clickable {
                                                                            state = state.copy(
                                                                                milestones = state.milestones.map { item ->
                                                                                    if (item.id == ms.id) {
                                                                                        item.copy(
                                                                                            subSteps = item.subSteps.map { s ->
                                                                                                if (s.id == sub.id) s.copy(completed = !s.completed) else s
                                                                                            }
                                                                                        )
                                                                                    } else item
                                                                                }
                                                                            )
                                                                        }
                                                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                                                    verticalAlignment = Alignment.CenterVertically,
                                                                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                                                                ) {
                                                                    Surface(
                                                                        color = if (sub.completed) MarkBrandPalette.BrandOrange else Color.Transparent,
                                                                        shape = CircleShape,
                                                                        border = BorderStroke(
                                                                            1.2.dp,
                                                                            if (sub.completed) MarkBrandPalette.BrandOrange else colors.borderStrong
                                                                        ),
                                                                        modifier = Modifier.size(15.dp)
                                                                    ) {
                                                                        if (sub.completed) {
                                                                            Box(contentAlignment = Alignment.Center) {
                                                                                Icon(
                                                                                    imageVector = MarkIcons.Check,
                                                                                    contentDescription = null,
                                                                                    tint = Color.White,
                                                                                    modifier = Modifier.size(9.dp)
                                                                                )
                                                                            }
                                                                        }
                                                                    }
                                                                    Text(
                                                                        text = sub.text,
                                                                        color = if (sub.completed) colors.inkMuted else colors.inkPrimary,
                                                                        fontSize = 11.5.sp,
                                                                        textDecoration = if (sub.completed) TextDecoration.LineThrough else TextDecoration.None,
                                                                        modifier = Modifier.weight(1f)
                                                                    )
                                                                    Text(
                                                                        text = "✕",
                                                                        color = colors.inkMuted,
                                                                        fontSize = 10.sp,
                                                                        modifier = Modifier
                                                                            .clickable {
                                                                                state = state.copy(
                                                                                    milestones = state.milestones.map { item ->
                                                                                        if (item.id == ms.id) {
                                                                                            item.copy(subSteps = item.subSteps.filterNot { it.id == sub.id })
                                                                                        } else item
                                                                                    }
                                                                                )
                                                                            }
                                                                            .padding(horizontal = 3.dp)
                                                                    )
                                                                }
                                                            }
                                                            Row(
                                                                modifier = Modifier.fillMaxWidth(),
                                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                                verticalAlignment = Alignment.CenterVertically
                                                            ) {
                                                                OutlinedTextField(
                                                                    value = subDraft,
                                                                    onValueChange = { slideSubStepDrafts = slideSubStepDrafts + (ms.id to it) },
                                                                    placeholder = { Text("Add sub-step...", fontSize = 11.sp) },
                                                                    singleLine = true,
                                                                    keyboardOptions = KeyboardOptions(
                                                                        capitalization = KeyboardCapitalization.Sentences,
                                                                        imeAction = ImeAction.Done
                                                                    ),
                                                                    keyboardActions = KeyboardActions(
                                                                        onDone = {
                                                                            val cleanSub = subDraft.trim()
                                                                            if (cleanSub.isNotEmpty()) {
                                                                                state = state.copy(
                                                                                    milestones = state.milestones.map { item ->
                                                                                        if (item.id == ms.id) {
                                                                                            item.copy(subSteps = item.subSteps + MilestoneSubStep(text = cleanSub))
                                                                                        } else item
                                                                                    }
                                                                                )
                                                                                slideSubStepDrafts = slideSubStepDrafts - ms.id
                                                                            }
                                                                        }
                                                                    ),
                                                                    modifier = Modifier.weight(1f)
                                                                )
                                                                Surface(
                                                                    color = if (subDraft.isNotBlank()) MarkBrandPalette.BrandOrange else colors.glassInput,
                                                                    shape = RoundedCornerShape(9.dp),
                                                                    modifier = Modifier
                                                                        .tactilePressScale(enabled = subDraft.isNotBlank())
                                                                        .clickable(enabled = subDraft.isNotBlank()) {
                                                                            val cleanSub = subDraft.trim()
                                                                            if (cleanSub.isNotEmpty()) {
                                                                                state = state.copy(
                                                                                    milestones = state.milestones.map { item ->
                                                                                        if (item.id == ms.id) {
                                                                                            item.copy(subSteps = item.subSteps + MilestoneSubStep(text = cleanSub))
                                                                                        } else item
                                                                                    }
                                                                                )
                                                                                slideSubStepDrafts = slideSubStepDrafts - ms.id
                                                                            }
                                                                        }
                                                                ) {
                                                                    Text(
                                                                        text = "+ Sub",
                                                                        color = if (subDraft.isNotBlank()) Color.White else colors.inkMuted,
                                                                        fontSize = 10.5.sp,
                                                                        fontWeight = FontWeight.ExtraBold,
                                                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)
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

                            ProjectCreatorSlide.WHY -> {
                                Text(
                                    text = "QUICK PICK PURPOSE",
                                    color = colors.inkMuted,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 0.9.sp
                                )
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    ProjectPurposePreset.entries.forEach { preset ->
                                        val isSel = state.selectedPurpose == preset
                                        val pAccent = resolvePillarAccent(preset.accentKey, colors)
                                        Surface(
                                            color = if (isSel) pAccent.copy(alpha = 0.24f) else colors.glassCard,
                                            shape = RoundedCornerShape(50),
                                            border = BorderStroke(1.2.dp, if (isSel) pAccent else colors.borderStrong),
                                            modifier = Modifier
                                                .tactilePressScale()
                                                .clickable {
                                                    val (matchedPillar, _) = ProjectCreatorSlideshowEngine.matchOrSuggestPillar(
                                                        purpose = preset,
                                                        rawInput = preset.label,
                                                        existingPillars = existingPillars
                                                    )
                                                    state = state.copy(
                                                        selectedPurpose = preset,
                                                        selectedPillarId = matchedPillar?.id.orEmpty(),
                                                        selectedPillarTitle = matchedPillar?.title ?: preset.defaultPillarTitle
                                                    )
                                                }
                                        ) {
                                            Text(
                                                text = preset.label,
                                                color = if (isSel) pAccent else colors.inkPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.Bold,
                                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
                                            )
                                        }
                                    }
                                }

                                if (existingPillars.isNotEmpty()) {
                                    Text(
                                        text = "OR LINK TO AN EXISTING PILLAR",
                                        color = colors.inkMuted,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        letterSpacing = 0.9.sp
                                    )
                                    FlowRow(
                                        horizontalArrangement = Arrangement.spacedBy(7.dp),
                                        verticalArrangement = Arrangement.spacedBy(7.dp)
                                    ) {
                                        existingPillars.forEach { pil ->
                                            val sel = state.selectedPillarId == pil.id
                                            val pCol = resolvePillarAccent(pil.accentKey, colors)
                                            Surface(
                                                color = if (sel) pCol.copy(alpha = 0.24f) else colors.glassRow,
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, if (sel) pCol else colors.borderSubtle),
                                                modifier = Modifier.clickable {
                                                    state = state.copy(
                                                        selectedPillarId = pil.id,
                                                        selectedPillarTitle = pil.title
                                                    )
                                                }
                                            ) {
                                                Text(
                                                    text = pil.title,
                                                    color = if (sel) pCol else colors.inkSecondary,
                                                    fontSize = 12.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp)
                                                )
                                            }
                                        }
                                    }
                                }

                                OutlinedTextField(
                                    value = slideDraftText,
                                    onValueChange = { slideDraftText = it },
                                    placeholder = { Text("Or type your why...") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                                    keyboardActions = KeyboardActions(
                                        onDone = {
                                            if (slideDraftText.isNotBlank()) {
                                                handleSlideSubmission(ProjectCreatorSlide.WHY, slideDraftText)
                                            }
                                        }
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                )

                                if (state.selectedPillarTitle.isNotBlank()) {
                                    Text(
                                        text = "Mapped Pillar: ${state.selectedPillarTitle}",
                                        color = colors.accentEmerald,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                            }

                            ProjectCreatorSlide.PIN_AND_DEADLINES -> {
                                // Pin Vault Note Picker CTA + chips
                                MarkGlassCard(
                                    cornerRadius = 18.dp,
                                    accentBorderColor = colors.accentCyan.copy(alpha = 0.45f),
                                    contentPadding = PaddingValues(13.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Pinned Vault Notes (${pendingPinnedFiles.size})",
                                                color = colors.inkPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                            Surface(
                                                color = colors.accentCyan.copy(alpha = 0.18f),
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.52f)),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable { showPinPicker = true }
                                            ) {
                                                Text(
                                                    text = "+ Pin Vault Note",
                                                    color = colors.accentCyan,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                        if (pendingPinnedFiles.isNotEmpty()) {
                                            FlowRow(
                                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                verticalArrangement = Arrangement.spacedBy(6.dp)
                                            ) {
                                                pendingPinnedFiles.forEach { f ->
                                                    Surface(
                                                        color = colors.glassRow,
                                                        shape = RoundedCornerShape(50),
                                                        border = BorderStroke(1.dp, colors.borderStrong)
                                                    ) {
                                                        Row(
                                                            verticalAlignment = Alignment.CenterVertically,
                                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                                                        ) {
                                                            Text(
                                                                text = f.nameWithoutExtension.replace('_', ' '),
                                                                color = colors.inkPrimary,
                                                                fontSize = 11.sp,
                                                                fontWeight = FontWeight.SemiBold,
                                                                maxLines = 1,
                                                                overflow = TextOverflow.Ellipsis
                                                            )
                                                            Text(
                                                                text = "✕",
                                                                color = colors.inkMuted,
                                                                fontSize = 10.sp,
                                                                modifier = Modifier.clickable {
                                                                    pendingPinnedFiles = pendingPinnedFiles.filterNot { it.absolutePath == f.absolutePath }
                                                                    state = state.copy(pinnedNotePaths = pendingPinnedFiles.map { it.absolutePath })
                                                                }
                                                            )
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                // Optional Deadlines
                                MarkGlassCard(
                                    cornerRadius = 18.dp,
                                    accentBorderColor = colors.accentAmber.copy(alpha = 0.45f),
                                    contentPadding = PaddingValues(13.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.SpaceBetween,
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "Deadlines (${state.deadlines.size})",
                                                color = colors.inkPrimary,
                                                fontSize = 13.sp,
                                                fontWeight = FontWeight.ExtraBold
                                            )
                                            Surface(
                                                color = colors.accentAmber.copy(alpha = 0.18f),
                                                shape = RoundedCornerShape(50),
                                                border = BorderStroke(1.dp, colors.accentAmber.copy(alpha = 0.52f)),
                                                modifier = Modifier
                                                    .tactilePressScale()
                                                    .clickable { showDeadlineDialog = true }
                                            ) {
                                                Text(
                                                    text = "+ Add Deadline",
                                                    color = colors.accentAmber,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.ExtraBold,
                                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                                )
                                            }
                                        }
                                        state.deadlines.forEach { dl ->
                                            Row(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .clip(RoundedCornerShape(10.dp))
                                                    .background(colors.glassRow)
                                                    .padding(horizontal = 10.dp, vertical = 7.dp),
                                                horizontalArrangement = Arrangement.SpaceBetween,
                                                verticalAlignment = Alignment.CenterVertically
                                            ) {
                                                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                                    Text(dl.label, color = colors.inkPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                                    Row(
                                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                                        verticalAlignment = Alignment.CenterVertically
                                                    ) {
                                                        Text(dl.dateIso, color = colors.inkMuted, fontSize = 10.sp)
                                                        Text(
                                                            text = if (dl.isLinkedToMilestone) "↳ ${dl.milestoneTitle.ifBlank { "Milestone" }}" else "Project",
                                                            color = if (dl.isLinkedToMilestone) MarkBrandPalette.BrandOrange else colors.inkMuted,
                                                            fontSize = 9.5.sp,
                                                            fontWeight = FontWeight.Bold,
                                                            maxLines = 1,
                                                            overflow = TextOverflow.Ellipsis
                                                        )
                                                    }
                                                }
                                                Text(
                                                    text = "✕",
                                                    color = colors.inkMuted,
                                                    fontSize = 11.sp,
                                                    modifier = Modifier
                                                        .clickable {
                                                            state = state.copy(deadlines = state.deadlines.filterNot { it.id == dl.id })
                                                        }
                                                        .padding(horizontal = 4.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                // Bottom Navigation Row (Back / Next or Save Project)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (state.currentSlide.index > 0) {
                        MarkTactileButton(
                            onClick = {
                                MarkVoiceEngine.stopSpeaking()
                                MarkVoiceEngine.cancelSlideSpeechRecognition()
                                OfflineAudioRecorder.cancelRecording()
                                state = state.previousSlide()
                            },
                            variant = MarkTactileButtonVariant.GLASS,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 11.dp)
                        ) {
                            Text(
                                text = "Back",
                                color = colors.inkPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.width(1.dp))
                    }

                    val isLastSlide = state.currentSlide == ProjectCreatorSlide.PIN_AND_DEADLINES
                    val canProceed = state.canAdvance || (state.currentSlide == ProjectCreatorSlide.ABOUT && slideDraftText.isNotBlank())
                    MarkTactileButton(
                        onClick = {
                            MarkVoiceEngine.stopSpeaking()
                            MarkVoiceEngine.cancelSlideSpeechRecognition()
                            OfflineAudioRecorder.cancelRecording()
                            if (state.currentSlide == ProjectCreatorSlide.ABOUT && state.title.isBlank() && slideDraftText.isNotBlank()) {
                                val (t, s) = ProjectCreatorSlideshowEngine.condenseAboutDeterministic(slideDraftText)
                                state = state.copy(title = t, summary = s, rawAboutInput = slideDraftText.trim()).nextSlide()
                                slideDraftText = ""
                            } else if (state.currentSlide == ProjectCreatorSlide.STEPS && slideDraftText.isNotBlank()) {
                                val steps = ProjectCreatorSlideshowEngine.parseMilestonesDeterministic(slideDraftText)
                                state = state.copy(milestones = (state.milestones + steps).distinctBy { it.text.lowercase(Locale.US) }).nextSlide()
                                slideDraftText = ""
                            } else if (state.currentSlide == ProjectCreatorSlide.WHY && slideDraftText.isNotBlank()) {
                                val (matchedPillar, matchedPurpose) = ProjectCreatorSlideshowEngine.matchOrSuggestPillar(
                                    purpose = state.selectedPurpose,
                                    rawInput = slideDraftText,
                                    existingPillars = existingPillars
                                )
                                state = state.copy(
                                    selectedPurpose = matchedPurpose ?: state.selectedPurpose,
                                    selectedPillarId = matchedPillar?.id ?: state.selectedPillarId,
                                    selectedPillarTitle = matchedPillar?.title ?: matchedPurpose?.defaultPillarTitle ?: state.selectedPillarTitle
                                ).nextSlide()
                                slideDraftText = ""
                            } else if (!isLastSlide) {
                                state = state.nextSlide()
                            } else {
                                val suggestedNew = if (state.selectedPillarId.isBlank()) state.selectedPurpose else null
                                val built = ProjectCreatorSlideshowEngine.buildProjectFromDraft(
                                    state = state,
                                    resolvedPillarId = state.selectedPillarId
                                )
                                onSaveProject(built, suggestedNew, pendingPinnedFiles)
                            }
                        },
                        enabled = canProceed && !state.isProcessingAi,
                        variant = MarkTactileButtonVariant.PRIMARY,
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp)
                    ) {
                        Text(
                            text = if (isLastSlide) "Save Project" else "Next →",
                            color = colors.heroInk,
                            fontSize = 13.5.sp,
                            fontWeight = FontWeight.ExtraBold
                        )
                    }
                }
            }
        }
    }

    if (showPinPicker) {
        PinVaultNotePickerDialog(
            allVaultNoteFiles = allVaultNoteFiles,
            alreadyPinnedPaths = pendingPinnedFiles.map { it.absolutePath }.toSet(),
            onPin = { file ->
                pendingPinnedFiles = (pendingPinnedFiles + file).distinctBy { it.absolutePath }
                state = state.copy(pinnedNotePaths = pendingPinnedFiles.map { it.absolutePath })
                showPinPicker = false
            },
            onDismiss = { showPinPicker = false }
        )
    }

    if (showDeadlineDialog) {
        AddProjectDeadlineDialog(
            milestones = state.milestones,
            onDismiss = { showDeadlineDialog = false },
            onConfirm = { label, dateIso, milestoneId, milestoneTitle ->
                state = state.copy(
                    deadlines = (
                        state.deadlines + ProjectDeadline(
                            label = label,
                            dateIso = dateIso,
                            milestoneId = milestoneId,
                            milestoneTitle = milestoneTitle
                        )
                        ).sortedBy { it.dateIso }
                )
                showDeadlineDialog = false
            }
        )
    }
}

internal fun readSparkPreview(file: File): String = runCatching {
    DeskMetadataCodec.stripFrontmatter(VaultFileStore.readTextSafe(file))
        .lines()
        .map { it.trim() }
        .firstOrNull { it.isNotBlank() && !it.startsWith("#") && !it.startsWith("*Created:") }
        .orEmpty()
        .take(120)
}.getOrDefault("")
