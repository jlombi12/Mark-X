package com.example.mark2.ui.components

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.core.MarkConfig
import com.example.mark2.data.TaskItem
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.Planner
import com.example.mark2.domain.Tier0FastPath
import com.example.mark2.ui.dashboard.folderFriendlyLabel
import com.example.mark2.ui.dashboard.stripBracketFileTokensForDisplay
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkGlyphIcon
import com.example.mark2.ui.theme.MarkGlyphStyle
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.LocalDate
import java.util.Date
import java.util.Locale

enum class GlobalAddAction(val label: String, val subtitle: String) {
    BRAIN_DUMP("Brain Dump", "Sort a thought, reminder, or idea"),
    TASK("Task", "Add straight to your actions"),
    NOTE("Note", "Save directly to your Library"),
    TAKE_PHOTO("Take Photo", "Snap a receipt, note, or recipe"),
    CHOOSE_PHOTO("Choose Photo", "Pick a photo from your library");

    companion object {
        val activeActions: List<GlobalAddAction> = listOf(
            BRAIN_DUMP,
            TASK,
            NOTE,
            TAKE_PHOTO,
            CHOOSE_PHOTO
        )
    }
}

/**
 * Compact Obsidian / Burnt-Orange Liquid Glass global add orb using `MarkTactileButton` squish physics.
 * Rotates its plus icon cleanly to a close X when expanded; zero idle animation.
 */
@Composable
fun MorphingGlobalAddOrbButton(
    expanded: Boolean,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val rotation by animateFloatAsState(
        targetValue = if (expanded) 45f else 0f,
        animationSpec = if (reducedMotion) {
            snap()
        } else {
            tween(
                durationMillis = MarkMotionTokens.resolveTransitionDurationMs(
                    normalMs = MarkMotionTokens.MENU_ENTER_MS,
                    reducedMotion = false
                ),
                easing = FastOutSlowInEasing
            )
        },
        label = "global_add_orb_rotation"
    )

    MarkTactileButton(
        onClick = onToggle,
        variant = if (expanded) MarkTactileButtonVariant.GLASS else MarkTactileButtonVariant.PRIMARY,
        shape = CircleShape,
        cornerRadius = 32.dp,
        contentPadding = PaddingValues(0.dp),
        contentDescription = if (expanded) "Close Quick Add" else "Quick Add",
        modifier = modifier.size(56.dp)
    ) {
        val colors = LocalMarkColors.current
        Icon(
            imageVector = MarkIcons.Plus,
            contentDescription = null,
            tint = if (expanded) colors.inkPrimary else Color.White,
            modifier = Modifier
                .size(22.dp)
                .graphicsLayer { rotationZ = rotation }
        )
    }
}

/**
 * Singular isolated quick-capture menu anchored cleanly above the bottom-end Global Add Orb.
 */
@Composable
fun MorphingGlobalAddMenuOverlay(
    expanded: Boolean,
    onDismiss: () -> Unit,
    onSelectAction: (GlobalAddAction) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val reducedMotion = rememberReducedMotionEnabled()
    val originBottomEnd = remember { TransformOrigin(1f, 1f) }

    BackHandler(enabled = expanded) { onDismiss() }

    AnimatedVisibility(
        visible = expanded,
        enter = if (reducedMotion) {
            EnterTransition.None
        } else {
            fadeIn(tween(MarkMotionTokens.MENU_ENTER_MS, easing = FastOutSlowInEasing))
        },
        exit = if (reducedMotion) {
            ExitTransition.None
        } else {
            fadeOut(tween(MarkMotionTokens.MENU_EXIT_MS, easing = FastOutSlowInEasing))
        },
        modifier = modifier.fillMaxSize()
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(colors.scrim)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss
                )
        ) {
            AnimatedVisibility(
                visible = expanded,
                enter = if (reducedMotion) {
                    EnterTransition.None
                } else {
                    MarkMotionTokens.anchoredMenuEnter(originBottomEnd)
                },
                exit = if (reducedMotion) {
                    ExitTransition.None
                } else {
                    MarkMotionTokens.anchoredMenuExit(originBottomEnd)
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(end = 14.dp, bottom = 86.dp)
            ) {
                MarkGlassCard(
                    cornerRadius = 22.dp,
                    useRefraction = true,
                    tintColor = if (colors.isDark) colors.drawerSurface else colors.glassCardElevated,
                    tintAlpha = if (colors.isDark) 0.42f else 0.72f,
                    contentPadding = PaddingValues(10.dp),
                    modifier = Modifier
                        .widthIn(min = 228.dp, max = 272.dp)
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { /* absorb taps inside menu */ }
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        GlobalAddAction.activeActions.forEach { action ->
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(11.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .tactilePressScale()
                                    .clickable { onSelectAction(action) }
                                    .padding(horizontal = 10.dp, vertical = 9.dp)
                            ) {
                                Surface(
                                    color = colors.accentPrimary.copy(alpha = if (colors.isDark) 0.22f else 0.14f),
                                    shape = RoundedCornerShape(10.dp),
                                    border = BorderStroke(1.dp, colors.accentPrimary.copy(alpha = 0.36f)),
                                    modifier = Modifier.size(34.dp)
                                ) {
                                    Box(contentAlignment = Alignment.Center) {
                                        when (action) {
                                            GlobalAddAction.BRAIN_DUMP -> MarkGlyphIcon(
                                                tint = colors.accentPrimary,
                                                style = MarkGlyphStyle.OUTLINE,
                                                modifier = Modifier.size(18.dp)
                                            )
                                            GlobalAddAction.TASK -> Icon(
                                                imageVector = MarkIcons.ListCheck,
                                                contentDescription = null,
                                                tint = colors.accentPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            GlobalAddAction.NOTE -> Icon(
                                                imageVector = MarkIcons.Note,
                                                contentDescription = null,
                                                tint = colors.accentPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            GlobalAddAction.TAKE_PHOTO -> Icon(
                                                imageVector = MarkIcons.Camera,
                                                contentDescription = null,
                                                tint = colors.accentPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                            GlobalAddAction.CHOOSE_PHOTO -> Icon(
                                                imageVector = MarkIcons.Photo,
                                                contentDescription = null,
                                                tint = colors.accentPrimary,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = action.label,
                                        color = colors.inkPrimary,
                                        fontSize = 13.5.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = action.subtitle,
                                        color = colors.inkSecondary,
                                        fontSize = 11.sp,
                                        lineHeight = 14.sp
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

/**
 * Compact Liquid Glass bottom sheet handling live Brain Dump, Task, and Note captures
 * routed cleanly through the existing `Tier0FastPath`, `Planner`, and `VaultRepository` APIs.
 */
@Composable
fun GlobalQuickCaptureSheet(
    action: GlobalAddAction,
    repository: VaultRepository,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val planner = remember(repository) { Planner(repository) }

    when (action) {
        GlobalAddAction.BRAIN_DUMP -> {
            var thought by remember { mutableStateOf("") }
            var isSaving by remember { mutableStateOf(false) }

            fun submitBrainDump() {
                val clean = thought.trim()
                if (clean.isEmpty() || isSaving) return
                isSaving = true
                scope.launch {
                    val toastText = withContext(Dispatchers.IO) {
                        val structured = Tier0FastPath.executeFirstBrainDump(
                            rawInput = clean,
                            repository = repository,
                            isPreviewMode = false
                        )
                        if (structured != null) {
                            repository.logCrossAppInteraction("QuickCapture", structured.summary)
                            structured.summary
                        } else {
                            val rawResult = planner.processQuickAutoCapture(clean)
                            val cleanResult = stripBracketFileTokensForDisplay(rawResult)
                            repository.logCrossAppInteraction("QuickCapture", cleanResult)
                            cleanResult.ifBlank { "Saved to your day" }
                        }
                    }
                    isSaving = false
                    Toast.makeText(context, toastText, Toast.LENGTH_SHORT).show()
                    onSaved()
                    onDismiss()
                }
            }

            MarkGlassSheet(
                onDismissRequest = onDismiss,
                title = action.label,
                subtitle = action.subtitle
            ) {
                OutlinedTextField(
                    value = thought,
                    onValueChange = { thought = it },
                    placeholder = {
                        Text(
                            text = "Remind me, plan something, or jot down an idea...",
                            color = colors.inkMuted,
                            fontSize = 13.sp
                        )
                    },
                    textStyle = LocalTextStyle.current.copy(color = colors.inkPrimary, fontSize = 14.sp),
                    minLines = 3,
                    maxLines = 5,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitBrainDump() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentPrimary,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedContainerColor = colors.glassInput,
                        unfocusedContainerColor = colors.glassInput,
                        cursorColor = colors.accentPrimary
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 96.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    MarkTactileButton(
                        onClick = onDismiss,
                        variant = MarkTactileButtonVariant.SECONDARY
                    ) {
                        Text("Cancel", color = colors.inkPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    MarkTactileButton(
                        onClick = { submitBrainDump() },
                        enabled = thought.isNotBlank() && !isSaving,
                        variant = MarkTactileButtonVariant.PRIMARY
                    ) {
                        if (isSaving) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                        Text("Save Thought", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        GlobalAddAction.TASK -> {
            var taskTitle by remember { mutableStateOf("") }
            var selectedDay by remember { mutableStateOf("Today") }
            var isSaving by remember { mutableStateOf(false) }
            val dayOptions = remember { listOf("Today", "Tomorrow", "Weekend") }

            fun submitTask() {
                val clean = taskTitle.trim()
                if (clean.isEmpty() || isSaving) return
                isSaving = true
                scope.launch {
                    withContext(Dispatchers.IO) {
                        val today = LocalDate.now()
                        val scheduledDate = when (selectedDay) {
                            "Today" -> today.toString()
                            "Tomorrow" -> today.plusDays(1).toString()
                            else -> ""
                        }
                        val newTask = TaskItem(
                            title = clean,
                            kind = "task",
                            source = "quick_add_orb",
                            priority = "medium",
                            weight = "auto",
                            assignedDay = selectedDay,
                            scheduledDate = scheduledDate,
                            created = today.toString(),
                            completed = false,
                            slotStatus = "CONFIRMED"
                        )
                        repository.saveTasks(repository.activeTasks.value + newTask)
                        repository.logCrossAppInteraction("QuickTask", "Added task: $clean ($selectedDay)")
                    }
                    isSaving = false
                    Toast.makeText(context, "Added to $selectedDay", Toast.LENGTH_SHORT).show()
                    onSaved()
                    onDismiss()
                }
            }

            MarkGlassSheet(
                onDismissRequest = onDismiss,
                title = action.label,
                subtitle = action.subtitle
            ) {
                OutlinedTextField(
                    value = taskTitle,
                    onValueChange = { taskTitle = it },
                    label = { Text("Task title") },
                    placeholder = { Text("e.g., Pick up groceries", color = colors.inkMuted) },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(color = colors.inkPrimary, fontSize = 14.sp),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { submitTask() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentPrimary,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedContainerColor = colors.glassInput,
                        unfocusedContainerColor = colors.glassInput,
                        cursorColor = colors.accentPrimary
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    dayOptions.forEach { day ->
                        val chosen = selectedDay == day
                        MarkTactileButton(
                            onClick = { selectedDay = day },
                            variant = if (chosen) MarkTactileButtonVariant.PRIMARY else MarkTactileButtonVariant.SECONDARY,
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = day,
                                color = if (chosen) Color.White else colors.inkPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    MarkTactileButton(
                        onClick = onDismiss,
                        variant = MarkTactileButtonVariant.SECONDARY
                    ) {
                        Text("Cancel", color = colors.inkPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    MarkTactileButton(
                        onClick = { submitTask() },
                        enabled = taskTitle.isNotBlank() && !isSaving,
                        variant = MarkTactileButtonVariant.PRIMARY
                    ) {
                        Text("Add Task", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        GlobalAddAction.NOTE -> {
            var noteTitle by remember { mutableStateOf("") }
            var noteBody by remember { mutableStateOf("") }
            var selectedFolder by remember { mutableStateOf("00_Inbox") }
            var isSaving by remember { mutableStateOf(false) }
            val folderChoices = remember { listOf("00_Inbox") + MarkConfig.NOTE_CAPTURE_FOLDERS }

            fun submitNote() {
                val cleanTitle = noteTitle.trim()
                val cleanBody = noteBody.trim()
                if ((cleanTitle.isEmpty() && cleanBody.isEmpty()) || isSaving) return
                isSaving = true
                scope.launch {
                    val saved = withContext(Dispatchers.IO) {
                        val resolvedTitle = cleanTitle.ifBlank {
                            "Note ${SimpleDateFormat("MMM d", Locale.US).format(Date())}"
                        }
                        val ok = repository.saveCapture(
                            content = cleanBody.ifBlank { resolvedTitle },
                            subfolder = selectedFolder,
                            title = resolvedTitle
                        )
                        if (ok) {
                            repository.recordFileMutation("$selectedFolder/$resolvedTitle.md")
                        }
                        ok
                    }
                    isSaving = false
                    if (saved) {
                        Toast.makeText(
                            context,
                            "Saved to ${folderFriendlyLabel(selectedFolder)}",
                            Toast.LENGTH_SHORT
                        ).show()
                        onSaved()
                        onDismiss()
                    } else {
                        Toast.makeText(context, "Could not save note", Toast.LENGTH_SHORT).show()
                    }
                }
            }

            MarkGlassSheet(
                onDismissRequest = onDismiss,
                title = action.label,
                subtitle = action.subtitle
            ) {
                OutlinedTextField(
                    value = noteTitle,
                    onValueChange = { noteTitle = it },
                    label = { Text("Title") },
                    singleLine = true,
                    textStyle = LocalTextStyle.current.copy(color = colors.inkPrimary, fontSize = 14.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentPrimary,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedContainerColor = colors.glassInput,
                        unfocusedContainerColor = colors.glassInput,
                        cursorColor = colors.accentPrimary
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = noteBody,
                    onValueChange = { noteBody = it },
                    label = { Text("Write your note...") },
                    minLines = 3,
                    maxLines = 6,
                    textStyle = LocalTextStyle.current.copy(color = colors.inkPrimary, fontSize = 14.sp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = colors.accentPrimary,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedContainerColor = colors.glassInput,
                        unfocusedContainerColor = colors.glassInput,
                        cursorColor = colors.accentPrimary
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    folderChoices.forEach { folderKey ->
                        val chosen = selectedFolder == folderKey
                        MarkTactileButton(
                            onClick = { selectedFolder = folderKey },
                            variant = if (chosen) MarkTactileButtonVariant.PRIMARY else MarkTactileButtonVariant.SECONDARY,
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = folderFriendlyLabel(folderKey),
                                color = if (chosen) Color.White else colors.inkPrimary,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                softWrap = false
                            )
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                ) {
                    MarkTactileButton(
                        onClick = onDismiss,
                        variant = MarkTactileButtonVariant.SECONDARY
                    ) {
                        Text("Cancel", color = colors.inkPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    MarkTactileButton(
                        onClick = { submitNote() },
                        enabled = (noteTitle.isNotBlank() || noteBody.isNotBlank()) && !isSaving,
                        variant = MarkTactileButtonVariant.PRIMARY
                    ) {
                        Text("Save Note", color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        GlobalAddAction.TAKE_PHOTO, GlobalAddAction.CHOOSE_PHOTO -> {
            // Handled directly by native camera intent / PickVisualMedia launcher in DashboardScreen.
            onDismiss()
        }
    }
}
