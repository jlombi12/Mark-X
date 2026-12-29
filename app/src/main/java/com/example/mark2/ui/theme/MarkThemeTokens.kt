package com.example.mark2.ui.theme

import android.app.Activity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeSourceSelection
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass
import kotlinx.serialization.Serializable

/**
 * Z-index ordering constants for Haze 2.1 source capture layers.
 */
object MarkHazeLayers {
    const val SKY_BACKDROP_Z = 0f
    const val SCROLL_CONTENT_Z = 1f
    val SkyOnlySelection: HazeSourceSelection =
        HazeSourceSelection.Behind.where { it.zIndex <= SKY_BACKDROP_Z }
}

@Serializable
enum class MarkThemeMode {
    SYSTEM,
    LIGHT,
    DARK;

    companion object {
        fun fromStorage(raw: String?): MarkThemeMode {
            val clean = raw?.trim()?.uppercase().orEmpty()
            return entries.firstOrNull { it.name == clean } ?: SYSTEM
        }
    }
}

@Immutable
data class MarkColors(
    val isDark: Boolean,
    // Sky & ambient background stops
    val skyTop: Color,
    val skyMid: Color,
    val skyBottom: Color,
    val orbPrimary: Color,
    val orbSecondary: Color,
    // Frosted glass & surface tiers
    val glassBase: Color,
    val glassCard: Color,
    val glassCardElevated: Color,
    val glassRow: Color,
    val glassInput: Color,
    val drawerBg: Color,
    val drawerSurface: Color,
    val modalBg: Color,
    val scrim: Color,
    // Focus Hero Card
    val heroGradientStart: Color,
    val heroGradientEnd: Color,
    val heroInk: Color,
    val heroInkMuted: Color,
    val heroBadgeBg: Color,
    val heroBadgeInk: Color,
    val heroBorder: Color,
    // Typography inks
    val inkPrimary: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    // Active / Inactive pills & chrome
    val activePillBg: Color,
    val activePillInk: Color,
    val inactivePillBg: Color,
    val inactivePillInk: Color,
    // Borders & specular meniscus highlights
    val borderSubtle: Color,
    val borderStrong: Color,
    val borderGlass: Color,
    val meniscusTop: Color,
    val meniscusBottom: Color,
    // Semantic & brand accents
    val accentPrimary: Color,
    val accentPrimaryBright: Color,
    val opticalNavy: Color,
    val opticalCyan: Color,
    val accentCyan: Color,
    val accentViolet: Color,
    val accentEmerald: Color,
    val accentAmber: Color,
    val accentCoral: Color,
    val accentTelemetry: Color
)

/**
 * Tuned frosted-glass optical defaults for Mark Bentos and surfaces.
 */
object MarkGlassDefaults {
    const val DARK_BLUR_TINT_ALPHA = 0.72f
    const val LIGHT_BLUR_TINT_ALPHA = 0.78f
    const val DARK_REFRACTION_ALPHA = 0.56f
    const val LIGHT_REFRACTION_ALPHA = 0.70f
    const val DEFAULT_BLUR_RADIUS_DP = 28f
    const val DEFAULT_BORDER_WIDTH_DP = 1.2f
}

val DarkMarkColors = MarkColors(
    isDark = true,
    skyTop = Color(0xFF111318),
    skyMid = Color(0xFF0D0E12),
    skyBottom = Color(0xFF090A0D),
    orbPrimary = Color(0xFFDF4716).copy(alpha = 0.20f),
    orbSecondary = Color(0xFF10094D).copy(alpha = 0.28f),
    glassBase = Color(0xFF12141A),
    glassCard = Color(0xFF0B0D12),
    glassCardElevated = Color(0xFF232323),
    glassRow = Color(0xFF12141B).copy(alpha = 0.86f),
    glassInput = Color(0xFF101218),
    drawerBg = Color(0xFF0C0D0F),
    drawerSurface = Color(0xFF121419),
    modalBg = Color(0xFF0D0F14),
    scrim = Color(0xFF050608).copy(alpha = 0.72f),
    heroGradientStart = Color(0xFF232323),
    heroGradientEnd = Color(0xFF0C0D0F),
    heroInk = Color(0xFFE9E2CF),
    heroInkMuted = Color(0xFFB8B2A3),
    heroBadgeBg = Color(0xFFDF4716).copy(alpha = 0.22f),
    heroBadgeInk = Color(0xFFF65E1D),
    heroBorder = Color(0xFFDF4716).copy(alpha = 0.64f),
    inkPrimary = Color(0xFFE9E2CF),
    inkSecondary = Color(0xFFC4BEB0),
    inkMuted = Color(0xFF969186),
    activePillBg = Color(0xFFE9E2CF),
    activePillInk = Color(0xFF0C0D0F),
    inactivePillBg = Color(0xFF14161D),
    inactivePillInk = Color(0xFFE9E2CF),
    borderSubtle = Color(0xFFE9E2CF).copy(alpha = 0.22f),
    borderStrong = Color(0xFFE9E2CF).copy(alpha = 0.40f),
    borderGlass = Color(0xFFE9E2CF).copy(alpha = 0.38f),
    meniscusTop = Color.White.copy(alpha = 0.56f),
    meniscusBottom = Color(0xFFE9E2CF).copy(alpha = 0.20f),
    accentPrimary = Color(0xFFDF4716),
    accentPrimaryBright = Color(0xFFF65E1D),
    opticalNavy = Color(0xFF10094D),
    opticalCyan = Color(0xFF00FFFF),
    accentCyan = Color(0xFF00FFFF),
    accentViolet = Color(0xFFF65E1D),
    accentEmerald = Color(0xFF34D399),
    accentAmber = Color(0xFFFBBF24),
    accentCoral = Color(0xFFFB7185),
    accentTelemetry = Color(0xFFF65E1D)
)

val LightMarkColors = MarkColors(
    isDark = false,
    skyTop = Color(0xFFF7F4EF),
    skyMid = Color(0xFFF3EFE8),
    skyBottom = Color(0xFFEFEAE2),
    orbPrimary = Color(0xFFDF4716).copy(alpha = 0.12f),
    orbSecondary = Color(0xFFFFFFFF).copy(alpha = 0.70f),
    glassBase = Color(0xFFFAF8F4),
    glassCard = Color(0xFFFAF8F4).copy(alpha = 0.80f),
    glassCardElevated = Color(0xFFFFFDF9).copy(alpha = 0.90f),
    glassRow = Color(0xFFFAF8F4).copy(alpha = 0.80f),
    glassInput = Color(0xFFFFFDF9).copy(alpha = 0.90f),
    drawerBg = Color(0xFFF7F4EF),
    drawerSurface = Color(0xFFFAF8F4).copy(alpha = 0.86f),
    modalBg = Color(0xFFF7F4EF),
    scrim = Color(0xFF141518).copy(alpha = 0.42f),
    heroGradientStart = Color(0xFFDF4716),
    heroGradientEnd = Color(0xFFF65E1D),
    heroInk = Color(0xFFFFFFFF),
    heroInkMuted = Color(0xFFF7F4EF),
    heroBadgeBg = Color(0xFFFFFFFF).copy(alpha = 0.24f),
    heroBadgeInk = Color(0xFFFFFFFF),
    heroBorder = Color(0xFFFFFFFF).copy(alpha = 0.50f),
    inkPrimary = Color(0xFF141518),
    inkSecondary = Color(0xFF3A3B41),
    inkMuted = Color(0xFF5D5E66),
    activePillBg = Color(0xFF141518),
    activePillInk = Color(0xFFF7F4EF),
    inactivePillBg = Color(0xFFFAF8F4).copy(alpha = 0.78f),
    inactivePillInk = Color(0xFF141518),
    borderSubtle = Color(0xFF141518).copy(alpha = 0.18f),
    borderStrong = Color(0xFF141518).copy(alpha = 0.34f),
    borderGlass = Color(0xFFFFFFFF).copy(alpha = 0.92f),
    meniscusTop = Color.White.copy(alpha = 0.98f),
    meniscusBottom = Color(0xFF141518).copy(alpha = 0.24f),
    accentPrimary = Color(0xFFDF4716),
    accentPrimaryBright = Color(0xFFF65E1D),
    opticalNavy = Color(0xFF10094D),
    opticalCyan = Color(0xFF00FFFF),
    accentCyan = Color(0xFF0E7490),
    accentViolet = Color(0xFFC2410C),
    accentEmerald = Color(0xFF047857),
    accentAmber = Color(0xFFB45309),
    accentCoral = Color(0xFFDC2626),
    accentTelemetry = Color(0xFFDF4716)
)

val LocalMarkColors = staticCompositionLocalOf { DarkMarkColors }
val LocalHazeState = compositionLocalOf<HazeState?> { null }
val LocalQualityMode = compositionLocalOf { true }

@Composable
fun MarkTheme(
    themeMode: MarkThemeMode = MarkThemeMode.SYSTEM,
    content: @Composable () -> Unit
) {
    val systemDark = isSystemInDarkTheme()
    val useDark = when (themeMode) {
        MarkThemeMode.SYSTEM -> systemDark
        MarkThemeMode.LIGHT -> false
        MarkThemeMode.DARK -> true
    }
    val markColors = if (useDark) DarkMarkColors else LightMarkColors
    val view = LocalView.current

    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                val controller = WindowCompat.getInsetsController(window, view)
                controller.isAppearanceLightStatusBars = !useDark
                controller.isAppearanceLightNavigationBars = !useDark
            }
        }
    }

    val materialScheme = remember(useDark, markColors) {
        if (useDark) {
            darkColorScheme(
                primary = markColors.accentPrimary,
                secondary = markColors.accentPrimaryBright,
                tertiary = markColors.opticalCyan,
                background = markColors.skyBottom,
                surface = markColors.drawerBg,
                surfaceVariant = markColors.glassCardElevated,
                onPrimary = Color.White,
                onBackground = markColors.inkPrimary,
                onSurface = markColors.inkPrimary,
                onSurfaceVariant = markColors.inkSecondary,
                outline = markColors.borderSubtle
            )
        } else {
            lightColorScheme(
                primary = markColors.accentPrimary,
                secondary = markColors.accentPrimaryBright,
                tertiary = markColors.opticalNavy,
                background = markColors.skyTop,
                surface = markColors.drawerBg,
                surfaceVariant = markColors.glassCardElevated,
                onPrimary = Color.White,
                onBackground = markColors.inkPrimary,
                onSurface = markColors.inkPrimary,
                onSurfaceVariant = markColors.inkSecondary,
                outline = markColors.borderSubtle
            )
        }
    }

    CompositionLocalProvider(LocalMarkColors provides markColors) {
        MaterialTheme(
            colorScheme = materialScheme,
            content = content
        )
    }
}

/**
 * Subtle specular meniscus rim border with a brighter top-edge highlight and softer bottom rim.
 */
fun Modifier.markMeniscusBorder(
    shape: Shape = RoundedCornerShape(20.dp),
    borderWidth: Dp = MarkGlassDefaults.DEFAULT_BORDER_WIDTH_DP.dp,
    accentBorderColor: Color? = null
): Modifier = composed {
    val colors = LocalMarkColors.current
    val topColor = if (accentBorderColor != null) {
        accentBorderColor.copy(alpha = if (colors.isDark) 0.94f else 0.86f)
    } else {
        colors.meniscusTop
    }
    val midColor = if (accentBorderColor != null) {
        accentBorderColor.copy(alpha = if (colors.isDark) 0.56f else 0.48f)
    } else {
        colors.borderGlass.copy(alpha = if (colors.isDark) 0.26f else 0.56f)
    }
    val bottomColor = if (accentBorderColor != null) {
        accentBorderColor.copy(alpha = if (colors.isDark) 0.36f else 0.32f)
    } else {
        colors.meniscusBottom
    }
    this.border(
        width = borderWidth,
        brush = Brush.verticalGradient(
            0f to topColor,
            0.35f to midColor,
            1f to bottomColor
        ),
        shape = shape
    )
}

/**
 * Theme-aware Haze 2.1.0 Refraction Glass modifier (`haze-glass`).
 * Light Mode renders luminous alabaster glass; Dark Mode renders smoked obsidian glass.
 */
fun Modifier.markGlass(
    tintColor: Color? = null,
    cornerRadius: Dp = 20.dp,
    glassAlpha: Float? = null
): Modifier = composed {
    val colors = LocalMarkColors.current
    val hazeState = LocalHazeState.current
    val isQuality = LocalQualityMode.current
    val shape = RoundedCornerShape(cornerRadius)

    val resolvedTint = tintColor ?: colors.glassBase
    val resolvedAlpha = glassAlpha ?: if (colors.isDark) {
        MarkGlassDefaults.DARK_REFRACTION_ALPHA
    } else {
        MarkGlassDefaults.LIGHT_REFRACTION_ALPHA
    }

    if (hazeState != null) {
        val glassStyle = remember(resolvedTint, cornerRadius, resolvedAlpha, colors.isDark) {
            GlassStyle.regular.then {
                specularIntensity(if (colors.isDark) 0.66f else 0.74f)
                backgroundColor(
                    resolvedTint.copy(
                        alpha = if (colors.isDark) {
                            (resolvedAlpha * 0.86f).coerceAtMost(0.80f)
                        } else {
                            (resolvedAlpha * 0.86f).coerceAtMost(0.82f)
                        }
                    )
                )
                tint(resolvedTint.copy(alpha = resolvedAlpha))
                shape(shape)
            }
        }
        this
            .clip(shape)
            .hazeGlass(
                input = HazeInput.Sources(hazeState),
                style = glassStyle,
                performanceMode = if (isQuality) {
                    HazePerformanceMode.Quality
                } else {
                    HazePerformanceMode.Performance
                }
            )
    } else {
        val fallbackAlpha = if (colors.isDark) 0.88f else 0.90f
        this.background(resolvedTint.copy(alpha = fallbackAlpha), shape)
    }
}

/**
 * Theme-aware Haze 2.1.0 Gaussian Blur modifier (`haze-blur`) for cards, pills, and chat wells.
 */
fun Modifier.markBlur(
    tintColor: Color? = null,
    blurRadiusDp: Dp = MarkGlassDefaults.DEFAULT_BLUR_RADIUS_DP.dp,
    tintAlpha: Float? = null,
    cornerRadius: Dp = 14.dp,
    skyOnly: Boolean = false
): Modifier = composed {
    val colors = LocalMarkColors.current
    val hazeState = LocalHazeState.current
    val isQuality = LocalQualityMode.current
    val shape = RoundedCornerShape(cornerRadius)

    val resolvedTint = tintColor ?: colors.glassCard
    val resolvedAlpha = tintAlpha ?: if (colors.isDark) {
        MarkGlassDefaults.DARK_BLUR_TINT_ALPHA
    } else {
        MarkGlassDefaults.LIGHT_BLUR_TINT_ALPHA
    }

    if (hazeState != null) {
        val blurStyle = remember(resolvedTint, blurRadiusDp, resolvedAlpha, isQuality, colors.isDark) {
            HazeBlurStyle {
                blurEnabled(isQuality)
                blurRadius(blurRadiusDp)
                backgroundColor(resolvedTint.copy(alpha = resolvedAlpha))
                colorEffects(
                    listOf(
                        HazeColorEffect.tint(
                            resolvedTint.copy(
                                alpha = if (colors.isDark) {
                                    (resolvedAlpha * 0.78f).coerceAtMost(0.76f)
                                } else {
                                    (resolvedAlpha * 0.80f).coerceAtMost(0.84f)
                                }
                            )
                        )
                    )
                )
                fallbackColorEffect(
                    HazeColorEffect.tint(
                        resolvedTint.copy(alpha = if (colors.isDark) 0.88f else 0.90f)
                    )
                )
            }
        }
        this
            .clip(shape)
            .hazeBlur(
                input = HazeInput.Sources(
                    state = hazeState,
                    selection = if (skyOnly) MarkHazeLayers.SkyOnlySelection else HazeSourceSelection.Behind
                ),
                style = blurStyle,
                performanceMode = if (isQuality) {
                    HazePerformanceMode.Quality
                } else {
                    HazePerformanceMode.Performance
                }
            )
    } else {
        val fallbackAlpha = if (colors.isDark) 0.88f else 0.90f
        this.background(resolvedTint.copy(alpha = fallbackAlpha), shape)
    }
}
