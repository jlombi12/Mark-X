package com.example.mark2.ui.theme

import android.app.Activity
import androidx.compose.foundation.background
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass
import kotlinx.serialization.Serializable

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
    // Focus Hero Card (terracotta coral editorial gradient in Light; smoked violet-indigo in Dark)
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
    // Borders
    val borderSubtle: Color,
    val borderStrong: Color,
    val borderGlass: Color,
    // Semantic accents
    val accentPrimary: Color,
    val accentCyan: Color,
    val accentViolet: Color,
    val accentEmerald: Color,
    val accentAmber: Color,
    val accentCoral: Color,
    val accentTelemetry: Color
)

val DarkMarkColors = MarkColors(
    isDark = true,
    skyTop = Color(0xFF231344),
    skyMid = Color(0xFF130B29),
    skyBottom = Color(0xFF080512),
    orbPrimary = Color(0xFF38BDF8).copy(alpha = 0.36f),
    orbSecondary = Color(0xFF86C2F0).copy(alpha = 0.32f),
    glassBase = Color(0xFF6AA6D8),
    glassCard = Color(0xFF1A1130),
    glassCardElevated = Color(0xFF241842),
    glassRow = Color(0xFF21173B).copy(alpha = 0.76f),
    glassInput = Color(0xFF241842),
    drawerBg = Color(0xFF140D28),
    drawerSurface = Color(0xFF1E1438),
    modalBg = Color(0xFF18112B),
    scrim = Color.Black.copy(alpha = 0.56f),
    heroGradientStart = Color(0xFF2A1B52),
    heroGradientEnd = Color(0xFF1B1238),
    heroInk = Color(0xFFF4F4F8),
    heroInkMuted = Color(0xFFC7BFE0),
    heroBadgeBg = Color(0xFF38BDF8).copy(alpha = 0.18f),
    heroBadgeInk = Color(0xFF38BDF8),
    heroBorder = Color(0xFF38BDF8).copy(alpha = 0.52f),
    inkPrimary = Color(0xFFF4F4F8),
    inkSecondary = Color(0xFFC8C2DC),
    inkMuted = Color(0xFF948CAE),
    activePillBg = Color(0xFFF4F4F8),
    activePillInk = Color(0xFF18112B),
    inactivePillBg = Color(0xFF1A1130),
    inactivePillInk = Color(0xFFE4E0F2),
    borderSubtle = Color.White.copy(alpha = 0.18f),
    borderStrong = Color.White.copy(alpha = 0.36f),
    borderGlass = Color.White.copy(alpha = 0.38f),
    accentPrimary = Color(0xFFC084FC),
    accentCyan = Color(0xFF38BDF8),
    accentViolet = Color(0xFFC084FC),
    accentEmerald = Color(0xFF34D399),
    accentAmber = Color(0xFFFBBF24),
    accentCoral = Color(0xFFF87171),
    accentTelemetry = Color(0xFF38BDF8)
)

val LightMarkColors = MarkColors(
    isDark = false,
    skyTop = Color(0xFFF4ECE6),
    skyMid = Color(0xFFEADBD1),
    skyBottom = Color(0xFFE1CEC2),
    orbPrimary = Color(0xFFEA735B).copy(alpha = 0.22f),
    orbSecondary = Color(0xFFFFFFFF).copy(alpha = 0.62f),
    glassBase = Color(0xFFFFFFFF),
    glassCard = Color(0xFFFFFFFF).copy(alpha = 0.68f),
    glassCardElevated = Color(0xFFFFFFFF).copy(alpha = 0.84f),
    glassRow = Color(0xFFFFFFFF).copy(alpha = 0.68f),
    glassInput = Color(0xFFFFFFFF).copy(alpha = 0.88f),
    drawerBg = Color(0xFFF5EEE9),
    drawerSurface = Color(0xFFFFFFFF).copy(alpha = 0.78f),
    modalBg = Color(0xFFF7F2EE),
    scrim = Color(0xFF18181B).copy(alpha = 0.34f),
    heroGradientStart = Color(0xFFE05A47),
    heroGradientEnd = Color(0xFFEA735B),
    heroInk = Color(0xFFFFFFFF),
    heroInkMuted = Color(0xFFFFF1ED),
    heroBadgeBg = Color(0xFFFFFFFF).copy(alpha = 0.22f),
    heroBadgeInk = Color(0xFFFFFFFF),
    heroBorder = Color(0xFFFFFFFF).copy(alpha = 0.34f),
    inkPrimary = Color(0xFF18181B),
    inkSecondary = Color(0xFF4A4A52),
    inkMuted = Color(0xFF71717A),
    activePillBg = Color(0xFF18181B),
    activePillInk = Color(0xFFFAF8F6),
    inactivePillBg = Color(0xFFFFFFFF).copy(alpha = 0.66f),
    inactivePillInk = Color(0xFF18181B),
    borderSubtle = Color(0xFF18181B).copy(alpha = 0.10f),
    borderStrong = Color(0xFF18181B).copy(alpha = 0.22f),
    borderGlass = Color(0xFFFFFFFF).copy(alpha = 0.72f),
    accentPrimary = Color(0xFFE05A47),
    accentCyan = Color(0xFF0369A1),
    accentViolet = Color(0xFF6D28D9),
    accentEmerald = Color(0xFF047857),
    accentAmber = Color(0xFFB45309),
    accentCoral = Color(0xFFE05A47),
    accentTelemetry = Color(0xFFE6392E)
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
                primary = markColors.accentCyan,
                secondary = markColors.accentViolet,
                background = markColors.skyBottom,
                surface = markColors.drawerBg,
                surfaceVariant = markColors.glassCardElevated,
                onPrimary = markColors.activePillInk,
                onBackground = markColors.inkPrimary,
                onSurface = markColors.inkPrimary,
                onSurfaceVariant = markColors.inkSecondary,
                outline = markColors.borderSubtle
            )
        } else {
            lightColorScheme(
                primary = markColors.accentPrimary,
                secondary = markColors.accentTelemetry,
                background = markColors.skyTop,
                surface = markColors.drawerBg,
                surfaceVariant = markColors.glassCardElevated,
                onPrimary = markColors.heroInk,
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
 * Theme-aware Haze 2.1.0 Refraction Glass modifier (`haze-glass`).
 * Light Mode renders crisp milky frosted glass over warm sandstone;
 * Dark Mode retains deep cosmic smoked glass.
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
    val resolvedAlpha = glassAlpha ?: if (colors.isDark) 0.26f else 0.56f

    if (hazeState != null) {
        val glassStyle = remember(resolvedTint, cornerRadius, resolvedAlpha, colors.isDark) {
            GlassStyle.regular.then {
                backgroundColor(
                    resolvedTint.copy(
                        alpha = if (colors.isDark) resolvedAlpha * 0.45f else (resolvedAlpha * 0.85f).coerceAtMost(0.72f)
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
        val fallbackAlpha = if (colors.isDark) 0.76f else 0.72f
        this.background(resolvedTint.copy(alpha = fallbackAlpha), shape)
    }
}

/**
 * Theme-aware Haze 2.1.0 Gaussian Blur modifier (`haze-blur`) for cards, pills, and chat wells.
 */
fun Modifier.markBlur(
    tintColor: Color? = null,
    blurRadiusDp: Dp = 20.dp,
    tintAlpha: Float? = null,
    cornerRadius: Dp = 14.dp
): Modifier = composed {
    val colors = LocalMarkColors.current
    val hazeState = LocalHazeState.current
    val isQuality = LocalQualityMode.current
    val shape = RoundedCornerShape(cornerRadius)

    val resolvedTint = tintColor ?: colors.glassCard
    val resolvedAlpha = tintAlpha ?: if (colors.isDark) 0.44f else 0.68f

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
                                alpha = if (colors.isDark) resolvedAlpha * 0.5f else (resolvedAlpha * 0.72f).coerceAtMost(0.78f)
                            )
                        )
                    )
                )
                fallbackColorEffect(
                    HazeColorEffect.tint(
                        resolvedTint.copy(alpha = if (colors.isDark) 0.78f else 0.84f)
                    )
                )
            }
        }
        this
            .clip(shape)
            .hazeBlur(
                input = HazeInput.Sources(hazeState),
                style = blurStyle,
                performanceMode = if (isQuality) {
                    HazePerformanceMode.Quality
                } else {
                    HazePerformanceMode.Performance
                }
            )
    } else {
        val fallbackAlpha = if (colors.isDark) 0.72f else 0.80f
        this.background(resolvedTint.copy(alpha = fallbackAlpha), shape)
    }
}
