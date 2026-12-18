package com.example.mark2.ui.dashboard

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.tactilePressScale
import kotlinx.coroutines.delay
import java.util.Locale

private enum class BreathPhase(val label: String, val cue: String, val durationSec: Int, val targetScale: Float) {
    INHALE("Breathe in", "Slowly through your nose", 4, 1.0f),
    HOLD("Hold softly", "Drop your shoulders", 4, 1.0f),
    EXHALE("Breathe out", "Long, unhurried release", 6, 0.56f)
}

/**
 * Calm, lightweight guided breathing & reset overlay for the Health workspace.
 * Supports 1-minute and 3-minute sessions, respects system reduced-motion settings,
 * and logs completion directly to `wellness_checkins.json`.
 */
@Composable
fun HealthBreathingOverlay(
    visible: Boolean,
    reducedMotion: Boolean,
    todayMinutesLogged: Int,
    onComplete: (minutesCompleted: Int) -> Unit,
    onDismiss: () -> Unit
) {
    val colors = LocalMarkColors.current
    val haptic = LocalHapticFeedback.current

    var selectedMinutes by remember { mutableIntStateOf(1) }
    var isRunning by remember { mutableStateOf(false) }
    var elapsedSeconds by remember { mutableIntStateOf(0) }
    var completedSession by remember { mutableStateOf(false) }

    val totalSeconds = selectedMinutes * 60
    val remainingSeconds = (totalSeconds - elapsedSeconds).coerceAtLeast(0)

    // Reset session state whenever the overlay opens
    LaunchedEffect(visible) {
        if (visible) {
            isRunning = false
            elapsedSeconds = 0
            completedSession = false
        }
    }

    // 1-second cadence timer when running
    LaunchedEffect(visible, isRunning, selectedMinutes) {
        if (!visible || !isRunning) return@LaunchedEffect
        while (isRunning && elapsedSeconds < totalSeconds) {
            delay(1000L)
            elapsedSeconds += 1
        }
        if (elapsedSeconds >= totalSeconds && isRunning) {
            isRunning = false
            completedSession = true
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            onComplete(selectedMinutes)
        }
    }

    BackHandler(enabled = visible) {
        onDismiss()
    }

    val cycleLength = BreathPhase.INHALE.durationSec + BreathPhase.HOLD.durationSec + BreathPhase.EXHALE.durationSec
    val posInCycle = elapsedSeconds % cycleLength
    val currentPhase = when {
        !isRunning && elapsedSeconds == 0 -> BreathPhase.INHALE
        posInCycle < BreathPhase.INHALE.durationSec -> BreathPhase.INHALE
        posInCycle < BreathPhase.INHALE.durationSec + BreathPhase.HOLD.durationSec -> BreathPhase.HOLD
        else -> BreathPhase.EXHALE
    }
    val phaseRemaining = when (currentPhase) {
        BreathPhase.INHALE -> BreathPhase.INHALE.durationSec - posInCycle
        BreathPhase.HOLD -> (BreathPhase.INHALE.durationSec + BreathPhase.HOLD.durationSec) - posInCycle
        BreathPhase.EXHALE -> cycleLength - posInCycle
    }

    val ringTargetScale = when {
        reducedMotion -> 0.82f
        !isRunning -> 0.72f
        else -> currentPhase.targetScale
    }
    val ringScale by animateFloatAsState(
        targetValue = ringTargetScale,
        animationSpec = tween(
            durationMillis = if (reducedMotion) 0 else if (!isRunning) MarkMotionTokens.ENTER_MS else 950,
            easing = FastOutSlowInEasing
        ),
        label = "breath_ring_scale"
    )

    val enterDur = if (reducedMotion) 0 else MarkMotionTokens.ENTER_MS
    val exitDur = if (reducedMotion) 0 else MarkMotionTokens.EXIT_MS

    AnimatedVisibility(
        visible = visible,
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
                ) { onDismiss() },
            contentAlignment = Alignment.Center
        ) {
            AnimatedVisibility(
                visible = visible,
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
                Surface(
                    color = Color.Transparent,
                    shape = RoundedCornerShape(24.dp),
                    border = BorderStroke(1.dp, colors.borderStrong),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 20.dp)
                        .markBlur(
                            tintColor = colors.modalBg,
                            blurRadiusDp = 24.dp,
                            tintAlpha = if (colors.isDark) 0.90f else 0.95f,
                            cornerRadius = 24.dp
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null
                        ) { }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        // Top bar
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text(
                                    text = "MINDFULNESS & RESET",
                                    color = colors.accentEmerald,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    text = if (todayMinutesLogged > 0) {
                                        "$todayMinutesLogged min logged today"
                                    } else {
                                        "4 · 4 · 6 calm cadence"
                                    },
                                    color = colors.inkMuted,
                                    fontSize = 11.sp
                                )
                            }
                            Surface(
                                color = colors.inactivePillBg,
                                shape = CircleShape,
                                border = BorderStroke(1.dp, colors.borderSubtle),
                                modifier = Modifier
                                    .size(30.dp)
                                    .tactilePressScale()
                                    .clickable { onDismiss() }
                            ) {
                                Box(contentAlignment = Alignment.Center) {
                                    Text("✕", color = colors.inkPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        // Duration selector (1 min / 3 min)
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            listOf(1, 3).forEach { mins ->
                                val selected = selectedMinutes == mins
                                Surface(
                                    color = if (selected) colors.activePillBg else colors.glassRow,
                                    shape = RoundedCornerShape(50),
                                    border = BorderStroke(
                                        1.dp,
                                        if (selected) colors.activePillBg else colors.borderSubtle
                                    ),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable(enabled = !isRunning) {
                                            haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                            selectedMinutes = mins
                                            elapsedSeconds = 0
                                            completedSession = false
                                        }
                                ) {
                                    Text(
                                        text = "$mins min",
                                        color = if (selected) colors.activePillInk else colors.inkPrimary,
                                        fontSize = 11.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp)
                                    )
                                }
                            }
                        }

                        // Breathing halo ring
                        val ringAccent = colors.accentEmerald
                        val secondaryAccent = colors.accentPrimary
                        Box(
                            modifier = Modifier.size(184.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val center = Offset(size.width / 2f, size.height / 2f)
                                val maxR = size.minDimension / 2f - 8.dp.toPx()

                                // Subtle outer guide ring
                                drawCircle(
                                    color = ringAccent.copy(alpha = if (colors.isDark) 0.16f else 0.14f),
                                    radius = maxR,
                                    center = center,
                                    style = Stroke(width = 2.dp.toPx())
                                )
                                // Soft expanding breath halo
                                drawCircle(
                                    color = ringAccent.copy(alpha = if (colors.isDark) 0.22f else 0.16f),
                                    radius = maxR * ringScale,
                                    center = center
                                )
                                // Crisp inner ring
                                drawCircle(
                                    color = if (completedSession) secondaryAccent else ringAccent,
                                    radius = maxR * ringScale,
                                    center = center,
                                    style = Stroke(width = 3.dp.toPx())
                                )
                            }

                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.spacedBy(3.dp)
                            ) {
                                Text(
                                    text = when {
                                        completedSession -> "Reset complete"
                                        isRunning -> currentPhase.label
                                        elapsedSeconds > 0 -> "Paused"
                                        else -> "Ready"
                                    },
                                    color = colors.inkPrimary,
                                    fontSize = 17.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    textAlign = TextAlign.Center
                                )
                                val minsLeft = remainingSeconds / 60
                                val secsLeft = remainingSeconds % 60
                                Text(
                                    text = String.format(Locale.US, "%d:%02d", minsLeft, secsLeft),
                                    color = colors.accentEmerald,
                                    fontSize = 22.sp,
                                    fontWeight = FontWeight.ExtraBold
                                )
                                Text(
                                    text = when {
                                        completedSession -> "Logged to today"
                                        isRunning -> "${currentPhase.cue} · ${phaseRemaining}s"
                                        else -> "Inhale 4 · Hold 4 · Exhale 6"
                                    },
                                    color = colors.inkSecondary,
                                    fontSize = 11.sp,
                                    textAlign = TextAlign.Center
                                )
                            }
                        }

                        // Action buttons
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Surface(
                                color = colors.activePillBg,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier
                                    .weight(1f)
                                    .tactilePressScale()
                                    .clickable {
                                        haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        if (completedSession) {
                                            onDismiss()
                                        } else {
                                            isRunning = !isRunning
                                        }
                                    }
                            ) {
                                Text(
                                    text = when {
                                        completedSession -> "Done"
                                        isRunning -> "Pause"
                                        elapsedSeconds > 0 -> "Resume"
                                        else -> "Begin"
                                    },
                                    color = colors.activePillInk,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    textAlign = TextAlign.Center,
                                    modifier = Modifier.padding(vertical = 12.dp)
                                )
                            }

                            if (!completedSession) {
                                Surface(
                                    color = colors.accentEmerald.copy(alpha = if (colors.isDark) 0.18f else 0.12f),
                                    shape = RoundedCornerShape(14.dp),
                                    border = BorderStroke(1.dp, colors.accentEmerald.copy(alpha = 0.50f)),
                                    modifier = Modifier
                                        .tactilePressScale()
                                        .clickable {
                                            isRunning = false
                                            completedSession = true
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            val loggedMins = ((elapsedSeconds + 59) / 60).coerceAtLeast(selectedMinutes)
                                            onComplete(loggedMins)
                                        }
                                ) {
                                    Text(
                                        text = "Log ${selectedMinutes}m",
                                        color = colors.accentEmerald,
                                        fontSize = 12.5.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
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
