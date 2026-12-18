package com.example.mark2.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/**
 * Iconic geometric Mark emblem: a crisp architectural "M" monogram crowned by
 * a four-point north-star compass spark, engineered to read clearly at 20dp–32dp
 * in both Cosmic Dark and Warm Editorial Light themes.
 */
@Composable
fun MarkLogoIcon(
    tint: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val strokeWidth = (minOf(w, h) * 0.11f).coerceIn(1.75f, 4.5f)

        // Geometric M monogram (lower-to-upper architectural frame)
        val mPath = Path().apply {
            moveTo(w * 0.16f, h * 0.80f)
            lineTo(w * 0.16f, h * 0.30f)
            lineTo(w * 0.50f, h * 0.63f)
            lineTo(w * 0.84f, h * 0.30f)
            lineTo(w * 0.84f, h * 0.80f)
        }
        drawPath(
            path = mPath,
            color = tint,
            style = Stroke(
                width = strokeWidth,
                cap = StrokeCap.Round,
                join = StrokeJoin.Round
            )
        )

        // Four-point compass star nestled at the crown apex
        val cx = w * 0.50f
        val cy = h * 0.23f
        val outerR = minOf(w, h) * 0.16f
        val innerR = outerR * 0.34f
        val starPath = Path().apply {
            moveTo(cx, cy - outerR)
            lineTo(cx + innerR, cy - innerR)
            lineTo(cx + outerR, cy)
            lineTo(cx + innerR, cy + innerR)
            lineTo(cx, cy + outerR)
            lineTo(cx - innerR, cy + innerR)
            lineTo(cx - outerR, cy)
            lineTo(cx - innerR, cy - innerR)
            close()
        }
        drawPath(path = starPath, color = tint)

        // Subtle compass base ticks anchoring the left & right stems
        val tickHalf = w * 0.055f
        drawLine(
            color = tint.copy(alpha = 0.55f),
            start = Offset(w * 0.16f - tickHalf, h * 0.82f),
            end = Offset(w * 0.16f + tickHalf, h * 0.82f),
            strokeWidth = strokeWidth * 0.72f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = tint.copy(alpha = 0.55f),
            start = Offset(w * 0.84f - tickHalf, h * 0.82f),
            end = Offset(w * 0.84f + tickHalf, h * 0.82f),
            strokeWidth = strokeWidth * 0.72f,
            cap = StrokeCap.Round
        )
    }
}

/**
 * Universal top-right floating Mark Logo trigger button (icon-only, no text label).
 * Features GPU-only tactilePressScale and a subtle breathing halo rim when the drawer is open.
 */
@Composable
fun UniversalMarkChatButton(
    isDrawerOpen: Boolean,
    accentColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = LocalMarkColors.current
    val interactionSource = remember { MutableInteractionSource() }

    val breathingAlpha = if (isDrawerOpen) {
        val infinite = rememberInfiniteTransition(label = "mark_btn_rim")
        val pulse by infinite.animateFloat(
            initialValue = 0.25f,
            targetValue = 0.85f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1600, easing = LinearEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "mark_btn_rim_alpha"
        )
        pulse
    } else {
        0f
    }

    val containerBg = when {
        isDrawerOpen && colors.isDark -> accentColor.copy(alpha = 0.24f)
        isDrawerOpen && !colors.isDark -> colors.activePillBg
        colors.isDark -> colors.drawerSurface.copy(alpha = 0.90f)
        else -> colors.activePillBg
    }
    val iconTint = when {
        isDrawerOpen && colors.isDark -> accentColor
        colors.isDark -> colors.inkPrimary
        else -> colors.activePillInk
    }
    val borderColor = when {
        isDrawerOpen -> accentColor.copy(alpha = 0.85f)
        colors.isDark -> accentColor.copy(alpha = 0.58f)
        else -> colors.borderStrong
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(40.dp)
            .tactilePressScale(pressedScale = 0.95f, interactionSource = interactionSource)
            .drawBehind {
                if (breathingAlpha > 0.01f) {
                    drawCircle(
                        color = accentColor.copy(alpha = breathingAlpha * 0.42f),
                        radius = (size.minDimension / 2f) + 3.5.dp.toPx(),
                        style = Stroke(width = 2.dp.toPx())
                    )
                }
            }
            .semantics {
                contentDescription = "Talk to Mark"
                role = Role.Button
            }
            .clip(CircleShape)
            .clickable(
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        Surface(
            color = containerBg,
            shape = CircleShape,
            border = BorderStroke(if (isDrawerOpen) 1.5.dp else 1.dp, borderColor),
            shadowElevation = if (colors.isDark) 0.dp else 3.dp,
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    alpha = if (isDrawerOpen) 1f else 0.96f
                }
        ) {
            Box(contentAlignment = Alignment.Center) {
                MarkLogoIcon(
                    tint = iconTint,
                    modifier = Modifier.size(22.dp)
                )
            }
        }
    }
}
