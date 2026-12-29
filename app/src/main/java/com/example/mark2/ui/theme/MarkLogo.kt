package com.example.mark2.ui.theme

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.mark2.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Mark's signature astromech brand palette (ultra-matte near-true black chassis,
 * burnt orange optical housing, warm cream trim, deep navy lens with crisp cyan catchlights).
 */
object MarkBrandPalette {
    val ChassisBlack = Color(0xFF0C0D0F)
    val ChassisMatte = Color(0xFF232323)
    val BrandOrange = Color(0xFFDF4716)
    val BrandOrangeBright = Color(0xFFF65E1D)
    val CreamTrim = Color(0xFFE9E2CF)
    val LensNavy = Color(0xFF10094D)
    val LensCyan = Color(0xFF00FFFF)
}

/**
 * Pure deterministic motion helpers for Mark's deadpan optical turret animations.
 */
object MarkLogoMotion {
    private val turretStops = floatArrayOf(-1f, 1f, 0f)

    /**
     * Returns the normalized horizontal optical scan offset in `[-1f, 1f]`.
     * Strictly returns `0f` when [reducedMotion] is enabled.
     */
    fun computeTurretScanOffset(stepIndex: Int, reducedMotion: Boolean): Float {
        if (reducedMotion) return 0f
        val safeIdx = ((stepIndex % turretStops.size) + turretStops.size) % turretStops.size
        return turretStops[safeIdx]
    }
}

/**
 * Transparent vector glyph styles derived directly from `mark_glyph_icon.jpeg`:
 * - [OUTLINE]: crisp stroked astromech outline for buttons, inactive tabs, and idle avatars.
 * - [SILHOUETTE]: bold filled monochrome knockout for active/selected chrome.
 * - [ILLUMINATED]: active messaging state where the optical aperture glows Deep Navy + Cyan.
 */
enum class MarkGlyphStyle {
    OUTLINE,
    SILHOUETTE,
    ILLUMINATED
}

/**
 * Full-color Mark astromech turret dome hero emblem backed by `mark_main_icon.jpg`,
 * cleanly masked in a circle so zero square edges show, with a subtle burnt-orange meniscus rim.
 *
 * Planted solid with a stationary neck bearing and ZERO idle rocking, bobbing, or floating.
 * - When [confirmNodTrigger] increments: performs a single dignified mechanical confirmation nod.
 * - When [isThinking] is true: runs a crisp deadpan horizontal optical turret scan across the lens
 *   track while keeping the outer housing completely stationary (snaps cleanly to 0 when reducedMotion is enabled).
 */
@Composable
fun MarkHeroEmblem(
    modifier: Modifier = Modifier,
    confirmNodTrigger: Int = 0,
    isThinking: Boolean = false,
    @Suppress("UNUSED_PARAMETER")
    enableOpticalFocus: Boolean = true,
    contentDescription: String = "Mark"
) {
    val reducedMotion = rememberReducedMotionEnabled()
    val nodDipFraction = remember { Animatable(0f) }
    val nodSquashY = remember { Animatable(1f) }
    val turretScanFraction = remember { Animatable(0f) }

    LaunchedEffect(confirmNodTrigger, reducedMotion) {
        if (confirmNodTrigger <= 0) return@LaunchedEffect
        if (reducedMotion) {
            nodDipFraction.snapTo(0f)
            nodSquashY.snapTo(1f)
            return@LaunchedEffect
        }
        val dipJob = launch {
            nodDipFraction.animateTo(
                targetValue = 1f,
                animationSpec = tween(durationMillis = 80, easing = FastOutSlowInEasing)
            )
            nodDipFraction.animateTo(
                targetValue = 0f,
                animationSpec = MarkMotionTokens.MechanicalNodSpring
            )
        }
        val squashJob = launch {
            nodSquashY.animateTo(
                targetValue = 0.968f,
                animationSpec = tween(durationMillis = 80, easing = FastOutSlowInEasing)
            )
            nodSquashY.animateTo(
                targetValue = 1f,
                animationSpec = MarkMotionTokens.MechanicalNodSpring
            )
        }
        dipJob.join()
        squashJob.join()
    }

    LaunchedEffect(isThinking, reducedMotion) {
        if (!isThinking || reducedMotion) {
            if (reducedMotion) {
                turretScanFraction.snapTo(0f)
            } else {
                turretScanFraction.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 160, easing = FastOutSlowInEasing)
                )
            }
            return@LaunchedEffect
        }
        // Crisp horizontal mechanical turret scan (left lock -> right lock -> center dwell)
        var step = 0
        while (true) {
            val target = MarkLogoMotion.computeTurretScanOffset(step, reducedMotion = false)
            val durationMs = when (step % 3) {
                0 -> 220
                1 -> 320
                else -> 220
            }
            val dwellMs = when (step % 3) {
                0 -> 180L
                1 -> 180L
                else -> 240L
            }
            turretScanFraction.animateTo(
                targetValue = target,
                animationSpec = tween(durationMillis = durationMs, easing = FastOutSlowInEasing)
            )
            delay(dwellMs)
            step++
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .semantics {
                this.contentDescription = contentDescription
                role = Role.Image
            }
            .graphicsLayer {
                // Stationary neck bearing — only the single confirmation nod moves vertically
                transformOrigin = TransformOrigin(0.5f, 1f)
                translationY = nodDipFraction.value * 3.5.dp.toPx()
                scaleY = nodSquashY.value
            }
            .clip(CircleShape)
            .background(MarkBrandPalette.ChassisBlack)
            .markMeniscusBorder(
                shape = CircleShape,
                borderWidth = if (isThinking) 1.5.dp else 1.25.dp,
                accentBorderColor = if (isThinking) MarkBrandPalette.LensCyan else MarkBrandPalette.BrandOrange
            )
    ) {
        Image(
            painter = painterResource(id = R.drawable.mark_main_icon),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxSize()
                .clip(CircleShape)
                .graphicsLayer {
                    // Slight overscan keeps edges clean inside the circle during horizontal turret scan
                    val zoom = if (isThinking && !reducedMotion) 1.14f else 1.08f
                    scaleX = zoom
                    scaleY = zoom
                    translationX = if (isThinking && !reducedMotion) {
                        turretScanFraction.value * (size.width * 0.045f)
                    } else 0f
                }
        )

        if (isThinking) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val scanOffset = if (reducedMotion) 0f else turretScanFraction.value
                val reticleCenter = Offset(
                    x = w * (0.50f + scanOffset * 0.14f),
                    y = h * 0.38f
                )
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            MarkBrandPalette.LensCyan.copy(alpha = 0.50f),
                            MarkBrandPalette.LensNavy.copy(alpha = 0.22f),
                            Color.Transparent
                        ),
                        center = reticleCenter,
                        radius = minOf(w, h) * 0.24f
                    ),
                    radius = minOf(w, h) * 0.24f,
                    center = reticleCenter
                )
                drawCircle(
                    color = MarkBrandPalette.LensCyan.copy(alpha = 0.90f),
                    radius = minOf(w, h) * 0.055f,
                    center = reticleCenter,
                    style = Stroke(width = (minOf(w, h) * 0.022f).coerceAtLeast(1.2f))
                )
            }
        }
    }
}

/**
 * Multi-state astromech turret glyph derived from `mark_glyph_icon.jpeg` with transparent knockouts.
 * Defaults to [MarkGlyphStyle.OUTLINE] for crisp buttons and chrome across Dark and Light themes.
 * Switch to [MarkGlyphStyle.SILHOUETTE] for selected chrome or [MarkGlyphStyle.ILLUMINATED] /
 * `isActive = true` to light up Mark's optical aperture in Deep Navy + Cyan while messaging.
 */
@Composable
fun MarkGlyphIcon(
    tint: Color = MarkBrandPalette.BrandOrange,
    modifier: Modifier = Modifier,
    style: MarkGlyphStyle = MarkGlyphStyle.OUTLINE,
    isActive: Boolean = false,
    isThinking: Boolean = false
) {
    val illuminated = style == MarkGlyphStyle.ILLUMINATED || isActive || isThinking
    if (illuminated) {
        val reducedMotion = rememberReducedMotionEnabled()
        val glowAlpha = if ((isActive || isThinking) && !reducedMotion) {
            val transition = rememberInfiniteTransition(label = "mark_glyph_lens_glow")
            transition.animateFloat(
                initialValue = 0.68f,
                targetValue = 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(durationMillis = 650, easing = FastOutSlowInEasing),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "mark_glyph_glow_alpha"
            ).value
        } else {
            0.92f
        }
        val lensScan = remember { Animatable(0f) }
        LaunchedEffect(isThinking, reducedMotion) {
            if (!isThinking || reducedMotion) {
                lensScan.snapTo(0f)
                return@LaunchedEffect
            }
            var step = 0
            while (true) {
                val target = MarkLogoMotion.computeTurretScanOffset(step, reducedMotion = false)
                lensScan.animateTo(
                    targetValue = target,
                    animationSpec = tween(durationMillis = 240, easing = FastOutSlowInEasing)
                )
                delay(180L)
                step++
            }
        }

        Box(modifier = modifier, contentAlignment = Alignment.Center) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val s = minOf(w, h)
                val scanX = if (isThinking && !reducedMotion) lensScan.value * (w * 0.085f) else 0f
                val lensCenter = Offset(w * 0.502f + scanX, h * 0.368f)

                // Soft optical glow halo (Cyan core + subtle Burnt Orange warmth)
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            MarkBrandPalette.LensCyan.copy(alpha = 0.44f * glowAlpha),
                            MarkBrandPalette.BrandOrangeBright.copy(alpha = 0.16f * glowAlpha),
                            Color.Transparent
                        ),
                        center = lensCenter,
                        radius = s * 0.34f
                    ),
                    radius = s * 0.34f,
                    center = lensCenter
                )

                // Deep Optical Navy filled aperture disc
                drawCircle(
                    color = MarkBrandPalette.LensNavy,
                    radius = s * 0.082f,
                    center = lensCenter
                )

                // Crisp Cyan glowing lens rim
                drawCircle(
                    color = MarkBrandPalette.LensCyan.copy(alpha = 0.92f * glowAlpha),
                    radius = s * 0.072f,
                    center = lensCenter,
                    style = Stroke(width = (s * 0.024f).coerceAtLeast(1f))
                )

                // Upper-left & lower-right specular cyan catchlights
                drawCircle(
                    color = MarkBrandPalette.LensCyan.copy(alpha = glowAlpha),
                    radius = (s * 0.021f).coerceAtLeast(0.8f),
                    center = Offset(w * 0.478f + scanX, h * 0.347f)
                )
                drawCircle(
                    color = Color.White.copy(alpha = 0.92f * glowAlpha),
                    radius = (s * 0.014f).coerceAtLeast(0.6f),
                    center = Offset(w * 0.534f + scanX, h * 0.400f)
                )
            }
            Icon(
                imageVector = MarkIcons.MarkOutline,
                contentDescription = null,
                tint = tint,
                modifier = Modifier.fillMaxSize()
            )
        }
    } else if (style == MarkGlyphStyle.SILHOUETTE) {
        Icon(
            imageVector = MarkIcons.MarkSilhouette,
            contentDescription = null,
            tint = tint,
            modifier = modifier
        )
    } else {
        Icon(
            imageVector = MarkIcons.MarkOutline,
            contentDescription = null,
            tint = tint,
            modifier = modifier
        )
    }
}

/**
 * Compact circular chat avatar showcasing Mark's outline glyph when idle,
 * and lighting up its optical sensor in Deep Navy + Cyan when [isIlluminated] or [isThinking] is true.
 */
@Composable
fun MarkCompactAvatar(
    modifier: Modifier = Modifier,
    sizeDp: Dp = 28.dp,
    isIlluminated: Boolean = false,
    isThinking: Boolean = false
) {
    val colors = LocalMarkColors.current
    val active = isIlluminated || isThinking
    val bgColor = when {
        active && colors.isDark -> MarkBrandPalette.ChassisBlack
        active -> MarkBrandPalette.LensNavy.copy(alpha = 0.12f)
        colors.isDark -> MarkBrandPalette.ChassisBlack
        else -> colors.glassCardElevated
    }
    val borderAccent = if (active) MarkBrandPalette.LensCyan else MarkBrandPalette.BrandOrange
    val glyphTint = if (active || colors.isDark) {
        MarkBrandPalette.BrandOrangeBright
    } else {
        MarkBrandPalette.BrandOrange
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(sizeDp)
            .clip(CircleShape)
            .background(bgColor)
            .markMeniscusBorder(
                shape = CircleShape,
                borderWidth = if (active) 1.25.dp else 1.dp,
                accentBorderColor = borderAccent
            )
    ) {
        MarkGlyphIcon(
            tint = glyphTint,
            style = if (active) MarkGlyphStyle.ILLUMINATED else MarkGlyphStyle.OUTLINE,
            isActive = active,
            isThinking = isThinking,
            modifier = Modifier.size(sizeDp * if (active) 0.68f else 0.66f)
        )
    }
}
