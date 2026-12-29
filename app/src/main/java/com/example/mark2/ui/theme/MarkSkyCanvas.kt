package com.example.mark2.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Ultra-slow, non-looping atmospheric shared sky backdrop for Mark X.
 *
 * Uses three prime-duration continuous drift phases (29s, 37s, 43s) read strictly
 * inside `drawBehind` via `State<Float>` so child composables never recompose and Haze 2.1 remains smooth.
 */
@Composable
fun MarkAnimatedSkyBackdrop(
    skyProgress: Float,
    colors: MarkColors,
    modifier: Modifier = Modifier
) {
    val latestSkyProgress = rememberUpdatedState(skyProgress)
    val latestColors = rememberUpdatedState(colors)
    val reducedMotion = rememberReducedMotionEnabled()

    val phase29State: State<Float>
    val phase37State: State<Float>
    val phase43State: State<Float>
    if (reducedMotion) {
        phase29State = remember { mutableFloatStateOf(0.65f) }
        phase37State = remember { mutableFloatStateOf(1.9f) }
        phase43State = remember { mutableFloatStateOf(3.2f) }
    } else {
        val infiniteTransition = rememberInfiniteTransition(label = "mark_animated_sky")
        phase29State = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 29_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "sky_drift_29s"
        )
        phase37State = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 37_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "sky_drift_37s"
        )
        phase43State = infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 43_000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "sky_drift_43s"
        )
    }

    Box(
        modifier = modifier.drawBehind {
            val c = latestColors.value
            val skyP = latestSkyProgress.value.coerceIn(0f, 1f)
            val t1 = phase29State.value
            val t2 = phase37State.value
            val t3 = phase43State.value

            val w = size.width
            val h = size.height
            val maxDim = size.maxDimension

            val zenithTop = if (c.isDark) Color(0xFF090A0D) else Color(0xFFEFEAE2)
            val zenithMid = if (c.isDark) Color(0xFF0D0E12) else Color(0xFFF3EFE8)
            val zenithBottom = if (c.isDark) Color(0xFF111318) else Color(0xFFF7F4EF)

            // 1. Base vertical sky gradient transitioning smoothly toward zenith
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(
                        lerp(c.skyTop, zenithTop, skyP),
                        lerp(c.skyMid, zenithMid, skyP),
                        lerp(c.skyBottom, zenithBottom, skyP)
                    )
                )
            )

            // 2. Three ultra-slow drifting atmospheric washes (prime periods 29s, 37s, 43s)
            val wash1Center = Offset(
                x = w * (0.18f + 0.14f * cos(t1) + 0.05f * sin(t3)),
                y = h * (0.16f + 0.08f * sin(t1)) + h * 0.24f * skyP
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        c.orbPrimary.copy(alpha = c.orbPrimary.alpha * (0.92f + 0.08f * sin(t2))),
                        Color.Transparent
                    ),
                    center = wash1Center,
                    radius = maxDim * 0.56f
                ),
                radius = maxDim * 0.56f,
                center = wash1Center
            )

            val wash2Center = Offset(
                x = w * (0.84f - 0.14f * sin(t2) + 0.04f * cos(t1)),
                y = h * (0.78f + 0.09f * cos(t2)) + h * 0.28f * skyP
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        c.orbSecondary.copy(alpha = c.orbSecondary.alpha * (0.90f + 0.10f * cos(t3))),
                        Color.Transparent
                    ),
                    center = wash2Center,
                    radius = maxDim * 0.62f
                ),
                radius = maxDim * 0.62f,
                center = wash2Center
            )

            val wash3Color = if (c.isDark) {
                c.opticalNavy.copy(alpha = 0.16f + 0.06f * skyP)
            } else {
                c.accentPrimary.copy(alpha = 0.045f + 0.02f * skyP)
            }
            val wash3Center = Offset(
                x = w * (0.52f + 0.18f * cos(t3) * sin(t1 * 0.5f)),
                y = h * (0.44f - 0.12f * sin(t3)) + h * 0.18f * skyP
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(wash3Color, Color.Transparent),
                    center = wash3Center,
                    radius = maxDim * 0.50f
                ),
                radius = maxDim * 0.50f,
                center = wash3Center
            )

            // 3. Subtle parallax zenith dust / daytime celestial drafting dome
            val parallaxY = h * 0.34f * skyP
            val fieldAlpha = (0.20f + 0.80f * skyP).coerceIn(0f, 1f)

            if (c.isDark) {
                for (i in 0 until 64) {
                    val seedX = ((i * 73 + 19) % 100) / 100f
                    val seedY = ((i * 41 + 7) % 100) / 100f
                    val depth = 0.45f + (i % 3) * 0.25f
                    val driftX = sin(t3 + i * 0.7f) * 3.5f * depth
                    val x = ((seedX * w + driftX) % w + w) % w
                    val rawY = seedY * h + parallaxY * depth
                    val y = rawY % h
                    val r = (0.65f + (i % 3) * 0.42f).dp.toPx()
                    val shimmer = 0.78f + 0.22f * sin(t1 + i * 1.13f)
                    val starAlpha = (0.14f + (i % 4) * 0.075f) * fieldAlpha * shimmer
                    drawCircle(
                        color = c.inkPrimary.copy(alpha = starAlpha),
                        radius = r,
                        center = Offset(x, y)
                    )
                }
            } else {
                val gridColor = c.inkPrimary.copy(alpha = 0.055f * fieldAlpha)
                val domeCenter = Offset(
                    x = w * 0.5f + sin(t3) * 10f,
                    y = h * 0.88f + parallaxY * 0.45f
                )
                val strokeWidth = 1.dp.toPx()
                val radii = floatArrayOf(0.38f, 0.58f, 0.78f, 0.98f)
                for (frac in radii) {
                    drawCircle(
                        color = gridColor,
                        radius = maxDim * frac,
                        center = domeCenter,
                        style = Stroke(width = strokeWidth)
                    )
                }
                for (i in 0 until 32) {
                    val seedX = ((i * 67 + 23) % 100) / 100f
                    val seedY = ((i * 37 + 11) % 100) / 100f
                    val depth = 0.45f + (i % 3) * 0.20f
                    val driftX = cos(t2 + i * 0.9f) * 3.0f
                    val x = ((seedX * w + driftX) % w + w) % w
                    val y = (seedY * h + parallaxY * depth) % h
                    val moteAlpha = (0.07f + (i % 3) * 0.03f) * fieldAlpha
                    drawCircle(
                        color = c.accentPrimary.copy(alpha = moteAlpha),
                        radius = (0.95f + (i % 2) * 0.4f).dp.toPx(),
                        center = Offset(x, y)
                    )
                }
            }
        }
    )
}
