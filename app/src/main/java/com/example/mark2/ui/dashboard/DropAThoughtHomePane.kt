package com.example.mark2.ui.dashboard

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.data.VaultRepository
import com.example.mark2.domain.Planner
import kotlinx.coroutines.launch

private val CyanHighlight = Color(0xFF38BDF8)
private val TextCrispWhite = Color(0xFFF8FAFC)
private val TextSoftWhite = Color.White.copy(alpha = 0.82f)
private val TextMutedWhite = Color.White.copy(alpha = 0.62f)
private val GlassInputDark = Color(0xFF355C80)
private val GlassBorderSubtle = Color.White.copy(alpha = 0.22f)
private val SynapseDarkPill = Color(0xFF1E293B)
private val EmeraldOff = Color(0xFF34D399)
private val GlassPanelDark = Color(0xFF3E6B94)
private val GoldPrep = Color(0xFFFBBF24)
private val GlassBorderWhite = Color.White.copy(alpha = 0.42f)

@Composable
fun DropAThoughtHomePane(
    modifier: Modifier = Modifier,
    repository: VaultRepository,
    onStepInsideStudio: () -> Unit,
    onOpenBrainGraph: () -> Unit = {}
) {
    val scope = rememberCoroutineScope()
    val planner = remember { Planner(repository) }

    var quickInput by remember { mutableStateOf("") }
    var noteTitle by remember { mutableStateOf("") }
    var isQuickNoteMode by remember { mutableStateOf(false) }
    var isProcessing by remember { mutableStateOf(false) }
    var feedbackBanner by remember { mutableStateOf("") }
    var routineOutput by remember { mutableStateOf("") }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f).padding(end = 8.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text(
                    text = if (isQuickNoteMode) "DIRECT QUICK NOTE · ZERO LLM" else "NATURAL LANGUAGE QUICK CAPTURE",
                    color = CyanHighlight,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
                Text(
                    text = if (isQuickNoteMode) "File a quick note." else "Drop a thought, Chef.",
                    color = TextCrispWhite,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(false to "⚡ Auto", true to "📝 Note").forEach { (noteMode, label) ->
                    val selected = isQuickNoteMode == noteMode
                    Surface(
                        color = if (selected) Color.White else GlassPanelDark.copy(alpha = 0.7f),
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, if (selected) Color.White else GlassBorderSubtle),
                        modifier = Modifier.clickable { isQuickNoteMode = noteMode }
                    ) {
                        Text(
                            text = label,
                            color = if (selected) SynapseDarkPill else TextSoftWhite,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        if (isQuickNoteMode) {
            OutlinedTextField(
                value = noteTitle,
                onValueChange = { noteTitle = it },
                placeholder = { Text("Note title...", color = TextMutedWhite, fontSize = 13.sp) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedTextColor = TextCrispWhite,
                    unfocusedTextColor = TextCrispWhite,
                    focusedContainerColor = GlassInputDark,
                    unfocusedContainerColor = GlassInputDark,
                    focusedBorderColor = CyanHighlight,
                    unfocusedBorderColor = GlassBorderSubtle
                )
            )
        }

        OutlinedTextField(
            value = quickInput,
            onValueChange = { quickInput = it },
            placeholder = {
                Text(
                    if (isQuickNoteMode) {
                        "Write your note body, then tap a folder below to save immediately..."
                    } else {
                        "What's on your mind? (Tasks, notes, reminders)..."
                    },
                    color = TextMutedWhite,
                    fontSize = 13.sp
                )
            },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .heightIn(min = 108.dp),
            shape = RoundedCornerShape(12.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedTextColor = TextCrispWhite,
                unfocusedTextColor = TextCrispWhite,
                focusedContainerColor = GlassInputDark,
                unfocusedContainerColor = GlassInputDark,
                focusedBorderColor = CyanHighlight,
                unfocusedBorderColor = GlassBorderSubtle
            )
        )

        if (isQuickNoteMode) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    text = "1-TAP SAVE TO STAR FOLDER",
                    color = CyanHighlight,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.ExtraBold,
                    letterSpacing = 1.sp
                )
                com.example.mark2.core.MarkConfig.NOTE_CAPTURE_FOLDERS.chunked(2).forEach { pair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        pair.forEach { folder ->
                            Surface(
                                color = GlassPanelDark.copy(alpha = 0.85f),
                                shape = RoundedCornerShape(12.dp),
                                border = BorderStroke(1.dp, CyanHighlight.copy(alpha = 0.55f)),
                                modifier = Modifier
                                    .weight(1f)
                                    .clickable {
                                        val cleanTitle = noteTitle.trim()
                                        val cleanBody = quickInput.trim()
                                        if (cleanTitle.isNotEmpty() || cleanBody.isNotEmpty()) {
                                            val ok = repository.saveCapture(
                                                content = cleanBody.ifBlank { cleanTitle },
                                                subfolder = folder,
                                                title = cleanTitle
                                            )
                                            if (ok) {
                                                repository.recordFileMutation("$folder/${cleanTitle.ifBlank { "note" }}.md")
                                                feedbackBanner = "Saved directly to ${quickNoteFolderLabel(folder)}"
                                                noteTitle = ""
                                                quickInput = ""
                                            }
                                        }
                                    }
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = quickNoteFolderLabel(folder),
                                        color = TextCrispWhite,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.ExtraBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        } else {
            Button(
                onClick = {
                    if (quickInput.isNotBlank() && !isProcessing) {
                        val captured = quickInput
                        quickInput = ""
                        isProcessing = true
                        scope.launch {
                            feedbackBanner = planner.processQuickAutoCapture(captured)
                            repository.logCrossAppInteraction("QuickCapture", feedbackBanner)
                            repository.recordFileMutation("active_tasks.json")
                            isProcessing = false
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.White,
                    contentColor = SynapseDarkPill
                ),
                contentPadding = PaddingValues(vertical = 13.dp)
            ) {
                Text(
                    text = if (isProcessing) "Routing..." else "⚡ Auto-Capture",
                    fontWeight = FontWeight.ExtraBold,
                    fontSize = 13.sp
                )
            }
        }

        if (feedbackBanner.isNotEmpty()) {
            Surface(
                color = GlassInputDark,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, EmeraldOff.copy(alpha = 0.6f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = feedbackBanner,
                        color = EmeraldOff,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Surface(
                        color = SynapseDarkPill,
                        shape = RoundedCornerShape(50),
                        modifier = Modifier.clickable { onOpenBrainGraph() }
                    ) {
                        Text(
                            text = "🕸️ View Twinkling Node in Brain ↗",
                            color = CyanHighlight,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Surface(
                color = GlassPanelDark.copy(alpha = 0.7f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, GoldPrep.copy(alpha = 0.6f)),
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = !isProcessing) {
                        isProcessing = true
                        scope.launch {
                            routineOutput = planner.generateMorningRoutine()
                            isProcessing = false
                        }
                    }
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
                    Text("☀️ Morning Routine", color = GoldPrep, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }

            Surface(
                color = GlassPanelDark.copy(alpha = 0.7f),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, CyanHighlight.copy(alpha = 0.6f)),
                modifier = Modifier
                    .weight(1f)
                    .clickable(enabled = !isProcessing) {
                        isProcessing = true
                        scope.launch {
                            routineOutput = planner.generateEveningBreakdown()
                            isProcessing = false
                        }
                    }
            ) {
                Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(vertical = 10.dp)) {
                    Text("🌙 Evening Breakdown", color = CyanHighlight, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        AnimatedVisibility(visible = routineOutput.isNotEmpty()) {
            Surface(
                color = GlassInputDark,
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, GlassBorderWhite),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 140.dp)
                    .verticalScroll(rememberScrollState())
            ) {
                Text(
                    text = routineOutput,
                    color = TextCrispWhite,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(12.dp)
                )
            }
        }

        Surface(
            color = GlassPanelDark.copy(alpha = 0.62f),
            shape = RoundedCornerShape(12.dp),
            border = BorderStroke(1.dp, GlassBorderSubtle),
            modifier = Modifier
                .fillMaxWidth()
                .wrapContentHeight()
                .clickable { onStepInsideStudio() }
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Swipe up or tap for Rich Notes, Grocery & Chores",
                    color = TextSoftWhite,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Studio ↗",
                    color = CyanHighlight,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.ExtraBold
                )
            }
        }
    }
}