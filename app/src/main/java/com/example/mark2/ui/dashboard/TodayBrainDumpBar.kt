package com.example.mark2.ui.dashboard

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.Planner
import com.example.mark2.domain.Tier0FastPath
import com.example.mark2.domain.VaultUndoManager
import com.example.mark2.llm.LlmEngine
import com.example.mark2.llm.OfflineAudioRecorder
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkBrandPalette
import com.example.mark2.ui.theme.MarkIcons
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.markMeniscusBorder
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val BRAIN_DUMP_FILE_TOKEN_REGEX = Regex("""\s*\[FILE:[^]]+]""")

internal fun stripBracketFileTokensForDisplay(raw: String): String =
    raw.replace(BRAIN_DUMP_FILE_TOKEN_REGEX, "")
        .replace(Regex("""\s{2,}"""), " ")
        .trim()

private data class BrainDumpBarFeedback(
    val summary: String,
    val detailLines: List<String> = emptyList(),
    val undoSnapshotId: String? = null,
    val undone: Boolean = false
)

/**
 * Unified, calm frosted-glass Brain Dump bar for the Today tab.
 * Single text input + microphone button + submit button — no mode split and no folder grid.
 */
@Composable
fun TodayBrainDumpBar(
    repository: VaultRepository,
    modifier: Modifier = Modifier,
    onOpenLibrary: () -> Unit = {},
    onSavedConfirmation: () -> Unit = {},
    onOpenVoiceCaptureInChat: (String) -> Unit = {}
) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val planner = remember(repository) { Planner(repository) }
    val backendStatus by LlmEngine.backendStatus.collectAsState()
    val isRecordingAudio by OfflineAudioRecorder.isRecording.collectAsState()
    val audioInputReady = remember(backendStatus) { LlmEngine.isAudioInputSupported }

    var draft by remember { mutableStateOf("") }
    var isProcessing by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf<BrainDumpBarFeedback?>(null) }

    fun submitThought(raw: String = draft) {
        val clean = raw.trim()
        if (clean.isEmpty() || isProcessing) return
        draft = ""
        isProcessing = true
        scope.launch {
            val structured = withContext(Dispatchers.IO) {
                Tier0FastPath.executeFirstBrainDump(
                    rawInput = clean,
                    repository = repository,
                    isPreviewMode = false
                )
            }
            if (structured != null) {
                feedback = BrainDumpBarFeedback(
                    summary = structured.summary,
                    detailLines = structured.items.map { "${it.categoryLabel}: ${it.detailText}" },
                    undoSnapshotId = structured.undoSnapshotId.takeIf { it.isNotBlank() && it != "preview_undo" }
                )
                repository.logCrossAppInteraction("QuickCapture", structured.summary)
                onSavedConfirmation()
            } else {
                val rawResult = planner.processQuickAutoCapture(clean)
                val cleanResult = stripBracketFileTokensForDisplay(rawResult)
                feedback = BrainDumpBarFeedback(
                    summary = cleanResult.ifBlank { "Saved to your day" }
                )
                repository.logCrossAppInteraction("QuickCapture", cleanResult)
                onSavedConfirmation()
            }
            isProcessing = false
        }
    }

    fun startOfflineVoice() {
        val started = OfflineAudioRecorder.startRecording(
            onMaxDurationReached = { clip ->
                if (clip.wavBytes.isNotEmpty()) {
                    onOpenVoiceCaptureInChat("Sort this voice note for me.")
                }
            }
        )
        if (!started) {
            Toast.makeText(context, "Unable to open microphone", Toast.LENGTH_SHORT).show()
        }
    }

    val micPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            startOfflineVoice()
        } else {
            Toast.makeText(context, "Microphone permission is needed for voice notes", Toast.LENGTH_SHORT).show()
        }
    }

    val speechLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
                .orEmpty()
            if (spoken.isNotEmpty()) {
                draft = if (draft.isBlank()) spoken else "${draft.trim()} $spoken"
            }
        }
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Surface(
            color = Color.Transparent,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .markBlur(
                    tintColor = colors.glassInput,
                    blurRadiusDp = 20.dp,
                    tintAlpha = if (colors.isDark) 0.42f else 0.64f,
                    cornerRadius = 20.dp
                )
                .markMeniscusBorder(
                    shape = RoundedCornerShape(20.dp),
                    accentBorderColor = if (isRecordingAudio) colors.accentCoral else null
                )
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 8.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                OutlinedTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    placeholder = {
                        Text(
                            text = "What's on your mind? Toss tasks, reminders, or notes here...",
                            color = colors.inkMuted,
                            fontSize = 13.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    },
                    textStyle = LocalTextStyle.current.copy(
                        color = colors.inkPrimary,
                        fontSize = 13.5.sp,
                        lineHeight = 18.sp
                    ),
                    maxLines = 3,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submitThought() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = Color.Transparent,
                        unfocusedBorderColor = Color.Transparent,
                        disabledBorderColor = Color.Transparent,
                        focusedContainerColor = Color.Transparent,
                        unfocusedContainerColor = Color.Transparent,
                        cursorColor = MarkBrandPalette.BrandOrange
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                )

                // Microphone button
                Surface(
                    color = if (isRecordingAudio) colors.accentCoral else colors.glassRow,
                    shape = CircleShape,
                    border = BorderStroke(
                        1.dp,
                        if (isRecordingAudio) colors.accentCoral else colors.borderSubtle
                    ),
                    modifier = Modifier
                        .size(36.dp)
                        .tactilePressScale()
                        .semantics {
                            contentDescription = if (isRecordingAudio) "Stop recording" else "Voice input"
                            role = Role.Button
                        }
                        .clip(CircleShape)
                        .clickable {
                            if (isRecordingAudio) {
                                val clip = OfflineAudioRecorder.stopAndBuildWav()
                                if (clip != null) {
                                    Toast.makeText(
                                        context,
                                        "Voice captured — open Ask Mark to transcribe with audio.",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                    onOpenVoiceCaptureInChat("Transcribe and sort what I just shared.")
                                }
                            } else if (audioInputReady) {
                                val granted = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                if (granted) {
                                    startOfflineVoice()
                                } else {
                                    micPermissionLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                }
                            } else {
                                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                                    putExtra(
                                        RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                                        RecognizerIntent.LANGUAGE_MODEL_FREE_FORM
                                    )
                                    putExtra(RecognizerIntent.EXTRA_PROMPT, "What's on your mind?")
                                }
                                runCatching { speechLauncher.launch(intent) }
                                    .onFailure {
                                        Toast.makeText(
                                            context,
                                            "Speech input is unavailable on this device",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    }
                            }
                        }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = if (isRecordingAudio) MarkIcons.Stop else MarkIcons.Mic,
                            contentDescription = null,
                            tint = if (isRecordingAudio) Color.White else colors.inkPrimary,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                // Send / Save button
                val canSubmit = draft.isNotBlank() && !isProcessing
                Surface(
                    color = if (canSubmit) MarkBrandPalette.BrandOrange else colors.glassRow,
                    shape = CircleShape,
                    border = BorderStroke(
                        1.dp,
                        if (canSubmit) MarkBrandPalette.BrandOrange else colors.borderSubtle
                    ),
                    modifier = Modifier
                        .size(36.dp)
                        .tactilePressScale()
                        .semantics {
                            contentDescription = "Save thought"
                            role = Role.Button
                        }
                        .clip(CircleShape)
                        .clickable(enabled = canSubmit) { submitThought() }
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        if (isProcessing) {
                            CircularProgressIndicator(
                                color = colors.inkPrimary,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp)
                            )
                        } else {
                            Icon(
                                imageVector = MarkIcons.Send,
                                contentDescription = null,
                                tint = if (canSubmit) Color.White else colors.inkMuted,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }

        AnimatedVisibility(
            visible = feedback != null,
            enter = fadeIn(),
            exit = fadeOut()
        ) {
            val current = feedback
            if (current != null) {
                Surface(
                    color = Color.Transparent,
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .markBlur(
                            tintColor = colors.glassCardElevated,
                            blurRadiusDp = 16.dp,
                            tintAlpha = if (colors.isDark) 0.56f else 0.74f,
                            cornerRadius = 16.dp
                        )
                        .markMeniscusBorder(
                            shape = RoundedCornerShape(16.dp),
                            accentBorderColor = if (current.undone) null else colors.accentEmerald
                        )
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(
                                    imageVector = if (current.undone) MarkIcons.Undo else MarkIcons.Check,
                                    contentDescription = null,
                                    tint = if (current.undone) colors.inkMuted else colors.accentEmerald,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = if (current.undone) "Undone" else current.summary,
                                    color = if (current.undone) colors.inkSecondary else colors.inkPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }

                            Icon(
                                imageVector = MarkIcons.Close,
                                contentDescription = "Dismiss",
                                tint = colors.inkMuted,
                                modifier = Modifier
                                    .size(18.dp)
                                    .clip(CircleShape)
                                    .clickable { feedback = null }
                            )
                        }

                        if (!current.undone && current.detailLines.isNotEmpty()) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                current.detailLines.forEach { line ->
                                    Text(
                                        text = line,
                                        color = colors.inkSecondary,
                                        fontSize = 11.5.sp,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }

                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            val snapId = current.undoSnapshotId
                            if (!current.undone && !snapId.isNullOrBlank()) {
                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable {
                                            scope.launch {
                                                val (ok, message) = withContext(Dispatchers.IO) {
                                                    VaultUndoManager.restore(snapId, repository)
                                                }
                                                if (ok) {
                                                    feedback = current.copy(undone = true)
                                                } else {
                                                    Toast.makeText(
                                                        context,
                                                        message.ifBlank { "Nothing left to undo" },
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                }
                                            }
                                        }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = MarkIcons.Undo,
                                            contentDescription = null,
                                            tint = colors.inkPrimary,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Text(
                                            text = "Undo",
                                            color = colors.inkPrimary,
                                            fontSize = 10.5.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }

                            if (!current.undone) {
                                Surface(
                                    color = colors.glassRow,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(1.dp, colors.borderSubtle),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable { onOpenLibrary() }
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        Icon(
                                            imageVector = MarkIcons.Library,
                                            contentDescription = null,
                                            tint = MarkBrandPalette.BrandOrange,
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(modifier = Modifier.width(1.dp))
                                        Text(
                                            text = "View in Library",
                                            color = colors.inkPrimary,
                                            fontSize = 10.5.sp,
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
}
