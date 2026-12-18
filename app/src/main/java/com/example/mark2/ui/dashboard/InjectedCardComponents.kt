package com.example.mark2.ui.dashboard

import android.media.AudioManager
import android.media.ToneGenerator
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.data.InjectedCard
import com.example.mark2.ui.theme.LocalMarkColors
import kotlinx.coroutines.delay
import java.util.Locale

@Composable
fun InjectedCardView(
    card: InjectedCard,
    undoneSnapshotIds: Set<String>,
    onUndoAction: (String) -> Unit,
    resolvedProposalStates: Map<String, String> = emptyMap(),
    onApproveProposal: (String) -> Unit = {},
    onDismissProposal: (String) -> Unit = {}
) {
    when (card) {
        is InjectedCard.RecipeStep -> RecipeStepInjectedCard(card)
        is InjectedCard.DailyBrief -> DailyBriefInjectedCard(card)
        is InjectedCard.ActionReceipt -> ActionReceiptInjectedCard(
            card = card,
            isUndone = card.undoSnapshotId.isNotBlank() && card.undoSnapshotId in undoneSnapshotIds,
            onUndoAction = onUndoAction
        )
        is InjectedCard.Proposal -> ProposalInjectedCard(
            card = card,
            resolvedStatus = resolvedProposalStates[card.proposalId],
            onApprove = { onApproveProposal(card.proposalId) },
            onDismiss = { onDismissProposal(card.proposalId) }
        )
    }
}

@Composable
private fun ProposalInjectedCard(
    card: InjectedCard.Proposal,
    resolvedStatus: String?,
    onApprove: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val isApproved = resolvedStatus.equals("APPROVED", ignoreCase = true)
    val isDismissed = resolvedStatus.equals("DISMISSED", ignoreCase = true)
    val isResolved = isApproved || isDismissed

    val typeBadge = when (card.type.uppercase(Locale.US)) {
        "CRON_JOB" -> "⏱️ CRON PROPOSAL"
        "REBALANCE_DAY", "REBALANCE_BENCH" -> "⚖️ REBALANCE"
        "CALENDAR_EVENT" -> "📅 CALENDAR"
        "PREFERENCE_RULE" -> "🧠 MEMORY RULE"
        "ODYSSEUS_RESEARCH" -> "🔎 RESEARCH"
        "MEAL_PLAN_NUDGE" -> "👨‍🍳 SOUS CHEF"
        else -> "💡 PROPOSAL"
    }

    val accent = when {
        isApproved -> colors.accentEmerald
        isDismissed -> colors.inkMuted
        else -> colors.accentAmber
    }

    Surface(
        color = colors.glassCardElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, accent.copy(alpha = if (isResolved) 0.40f else 0.65f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    color = accent.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.50f))
                ) {
                    Text(
                        text = typeBadge,
                        color = accent,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }

                if (isResolved) {
                    Text(
                        text = if (isApproved) "✓ Approved" else "✕ Snoozed 14d",
                        color = if (isApproved) colors.accentEmerald else colors.inkMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                }
            }

            Text(
                text = card.title,
                color = if (isDismissed) colors.inkMuted else colors.inkPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold
            )

            if (card.rationale.isNotBlank()) {
                Text(
                    text = card.rationale,
                    color = if (isDismissed) colors.inkMuted else colors.inkSecondary,
                    fontSize = 11.5.sp,
                    lineHeight = 16.sp
                )
            }

            if (card.previewLines.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(colors.drawerBg.copy(alpha = if (colors.isDark) 0.65f else 0.90f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    card.previewLines.forEach { line ->
                        Text(
                            text = line,
                            color = if (isDismissed) colors.inkMuted else colors.accentCyan,
                            fontSize = 10.5.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }

            if (!isResolved) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.22f else 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.accentEmerald),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onApprove() }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(vertical = 7.dp)
                        ) {
                            Text(
                                text = "✓ ${card.actionLabel.ifBlank { "Approve" }}",
                                color = colors.accentEmerald,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                    }

                    Surface(
                        color = colors.accentCoral.copy(alpha = if (colors.isDark) 0.16f else 0.10f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, colors.accentCoral.copy(alpha = 0.65f)),
                        modifier = Modifier.clickable { onDismiss() }
                    ) {
                        Box(
                            contentAlignment = Alignment.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text(
                                text = "✕ Dismiss",
                                color = colors.accentCoral,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RecipeStepInjectedCard(card: InjectedCard.RecipeStep) {
    val colors = LocalMarkColors.current
    val context = LocalContext.current
    val initialSeconds = (card.detectedTimerMinutes ?: 0) * 60
    var remainingSeconds by remember(card.recipeTitle, card.stepNumber, initialSeconds) {
        mutableIntStateOf(initialSeconds)
    }
    var isRunning by remember(card.recipeTitle, card.stepNumber) { mutableStateOf(false) }
    var isFinished by remember(card.recipeTitle, card.stepNumber) { mutableStateOf(false) }

    LaunchedEffect(isRunning) {
        while (isRunning && remainingSeconds > 0) {
            delay(1000L)
            remainingSeconds -= 1
            if (remainingSeconds == 0) {
                isRunning = false
                isFinished = true
                runCatching {
                    val tg = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 75)
                    tg.startTone(ToneGenerator.TONE_PROP_BEEP2, 400)
                    delay(450L)
                    tg.release()
                }
                Toast.makeText(
                    context,
                    "⏱️ Timer done: ${card.recipeTitle} (Step ${card.stepNumber})",
                    Toast.LENGTH_LONG
                ).show()
            }
        }
    }

    Surface(
        color = colors.glassCardElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, colors.accentCyan.copy(alpha = 0.48f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📖 ${card.recipeTitle}",
                    color = colors.accentCyan,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )
                Surface(
                    color = colors.accentViolet.copy(alpha = if (colors.isDark) 0.20f else 0.12f),
                    shape = RoundedCornerShape(6.dp),
                    border = BorderStroke(1.dp, colors.accentViolet.copy(alpha = 0.45f))
                ) {
                    Text(
                        text = "STEP ${card.stepNumber}/${card.totalSteps}",
                        color = colors.accentViolet,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                    )
                }
            }

            HorizontalDivider(color = colors.borderSubtle)

            Text(
                text = card.verbatimText,
                color = colors.inkPrimary,
                fontSize = 12.5.sp,
                lineHeight = 18.sp
            )

            if (card.detectedTimerMinutes != null && card.detectedTimerMinutes > 0) {
                val mins = remainingSeconds / 60
                val secs = remainingSeconds % 60
                val formatted = String.format(Locale.US, "%02d:%02d", mins, secs)

                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    val timerAccent = when {
                        isFinished -> colors.accentEmerald
                        isRunning -> colors.accentAmber
                        else -> colors.accentCyan
                    }
                    Surface(
                        color = timerAccent.copy(alpha = if (colors.isDark) 0.22f else 0.14f),
                        shape = RoundedCornerShape(8.dp),
                        border = BorderStroke(1.dp, timerAccent),
                        modifier = Modifier.clickable {
                            if (isFinished || remainingSeconds <= 0) {
                                remainingSeconds = initialSeconds
                                isFinished = false
                                isRunning = true
                            } else {
                                isRunning = !isRunning
                            }
                        }
                    ) {
                        val timerLabel = when {
                            isFinished -> "✓ Timer Done • ↺ Restart"
                            isRunning -> "⏱️ $formatted • Pause"
                            remainingSeconds < initialSeconds -> "▶ $formatted • Resume"
                            else -> "⏱️ Start ${card.detectedTimerMinutes}m Timer"
                        }
                        Text(
                            text = timerLabel,
                            color = timerAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }

                    if (isRunning || remainingSeconds < initialSeconds) {
                        Surface(
                            color = colors.drawerBg,
                            shape = RoundedCornerShape(8.dp),
                            border = BorderStroke(1.dp, colors.borderSubtle),
                            modifier = Modifier.clickable {
                                isRunning = false
                                isFinished = false
                                remainingSeconds = initialSeconds
                            }
                        ) {
                            Text(
                                text = "↺ Reset",
                                color = colors.inkMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DailyBriefInjectedCard(card: InjectedCard.DailyBrief) {
    val colors = LocalMarkColors.current
    val isOff = card.shiftText.equals("Off", ignoreCase = true)

    Surface(
        color = colors.glassCardElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, (if (isOff) colors.accentEmerald else colors.accentAmber).copy(alpha = 0.50f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "📅 VERIFIED BRIEF • ${card.dateLabel}",
                    color = colors.inkPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold
                )
                if (card.isOverride) {
                    Surface(
                        color = colors.accentAmber.copy(alpha = if (colors.isDark) 0.22f else 0.14f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, colors.accentAmber)
                    ) {
                        Text(
                            text = "★ OVERRIDE",
                            color = colors.accentAmber,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                        )
                    }
                }
            }

            val shiftAccent = if (isOff) colors.accentEmerald else colors.accentCyan
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        shiftAccent.copy(alpha = if (colors.isDark) 0.14f else 0.10f),
                        RoundedCornerShape(8.dp)
                    )
                    .padding(horizontal = 10.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isOff) "🌱 Shift: Off" else "⚡ Shift: ${card.shiftText}",
                    color = shiftAccent,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold
                )
            }

            if (card.tasks.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "ITEMS (${card.tasks.size})",
                        color = colors.inkMuted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    card.tasks.forEach { t ->
                        Text(text = "• $t", color = colors.inkPrimary, fontSize = 12.sp)
                    }
                }
            }

            if (card.chores.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(
                        text = "CHORES (${card.chores.size})",
                        color = colors.inkMuted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold
                    )
                    card.chores.forEach { c ->
                        Text(text = "🔁 $c", color = colors.inkSecondary, fontSize = 12.sp)
                    }
                }
            }

            if (card.tasks.isEmpty() && card.chores.isEmpty()) {
                Text(
                    text = "Clear board — no open tasks or chores scheduled.",
                    color = colors.inkMuted,
                    fontSize = 11.5.sp
                )
            }
        }
    }
}

@Composable
private fun ActionReceiptInjectedCard(
    card: InjectedCard.ActionReceipt,
    isUndone: Boolean,
    onUndoAction: (String) -> Unit
) {
    val colors = LocalMarkColors.current
    Surface(
        color = colors.glassCardElevated,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(
            1.dp,
            if (isUndone) colors.borderSubtle else colors.accentEmerald.copy(alpha = 0.50f)
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(11.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (isUndone) "↺ Undone: ${card.summary}" else "⚡ ${card.summary}",
                    color = if (isUndone) colors.inkMuted else colors.accentEmerald,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.ExtraBold,
                    modifier = Modifier.weight(1f).padding(end = 8.dp)
                )

                if (card.undoSnapshotId.isNotBlank()) {
                    Surface(
                        color = if (isUndone) colors.drawerBg else colors.accentCoral.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(
                            1.dp,
                            if (isUndone) colors.borderSubtle else colors.accentCoral.copy(alpha = 0.65f)
                        ),
                        modifier = Modifier.clickable(enabled = !isUndone) {
                            onUndoAction(card.undoSnapshotId)
                        }
                    ) {
                        Text(
                            text = if (isUndone) "✓ Undone" else "↺ Undo",
                            color = if (isUndone) colors.inkMuted else colors.accentCoral,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.ExtraBold,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                }
            }

            if (card.diffLines.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    card.diffLines.forEach { line ->
                        val lineColor = when {
                            isUndone -> colors.inkMuted
                            line.startsWith("⚠️") -> colors.accentAmber
                            line.startsWith("−") || line.startsWith("-") -> colors.accentCoral
                            line.startsWith("+") || line.startsWith("✓") -> colors.accentEmerald
                            else -> colors.inkSecondary
                        }
                        Text(
                            text = line,
                            color = lineColor,
                            fontSize = 11.sp,
                            fontFamily = FontFamily.Monospace
                        )
                    }
                }
            }
        }
    }
}
