package com.example.mark2.ui.vault

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.example.mark2.ui.theme.DarkMarkColors
import com.example.mark2.ui.theme.LightMarkColors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Precision thin-stroke geometric vector glyphs for the Mark X Sky Vault.
 * Zero emoji or clipart — pure Compose Path / DrawScope astronomy & aerospace notation.
 */
object VaultGlyphs {

    /**
     * Draws one of the 3 primary celestial hub stars (`Preferences`, `Mark_Soul`, `User_Information`):
     * - Precision 4-point navigational star with concave facets
     * - Delicate concentric orbital reticle + cardinal ticks
     * - Unique inscribed center mark per hub role
     */
    fun DrawScope.drawHubStarGlyph(
        center: Offset,
        radius: Float,
        color: Color,
        hubRole: String,
        alpha: Float,
        isDark: Boolean,
        isSelected: Boolean
    ) {
        val thinStroke = 1.05.dp.toPx()
        val hairline = 0.75.dp.toPx()
        val highlight = if (isDark) Color.White else LightMarkColors.inkPrimary

        // Soft astronomical glow
        drawCircle(
            color = color.copy(alpha = (if (isSelected) 0.24f else 0.13f) * alpha),
            radius = radius * 2.35f,
            center = center
        )

        // Outer concentric orbital reticle
        val outerReticleR = radius * 1.72f
        drawCircle(
            color = color.copy(alpha = (if (isSelected) 0.68f else 0.42f) * alpha),
            radius = outerReticleR,
            center = center,
            style = Stroke(width = hairline)
        )

        // Delicate cardinal reticle ticks (N / E / S / W)
        val tickInner = outerReticleR - 2.2.dp.toPx()
        val tickOuter = outerReticleR + 2.6.dp.toPx()
        val tickColor = color.copy(alpha = 0.62f * alpha)
        drawLine(tickColor, Offset(center.x, center.y - tickOuter), Offset(center.x, center.y - tickInner), hairline, StrokeCap.Round)
        drawLine(tickColor, Offset(center.x, center.y + tickInner), Offset(center.x, center.y + tickOuter), hairline, StrokeCap.Round)
        drawLine(tickColor, Offset(center.x - tickOuter, center.y), Offset(center.x - tickInner, center.y), hairline, StrokeCap.Round)
        drawLine(tickColor, Offset(center.x + tickInner, center.y), Offset(center.x + tickOuter, center.y), hairline, StrokeCap.Round)

        // Precision 4-point navigational star path
        val tip = radius * 1.24f
        val waist = radius * 0.34f
        val starPath = Path().apply {
            moveTo(center.x, center.y - tip)
            lineTo(center.x + waist, center.y - waist)
            lineTo(center.x + tip, center.y)
            lineTo(center.x + waist, center.y + waist)
            lineTo(center.x, center.y + tip)
            lineTo(center.x - waist, center.y + waist)
            lineTo(center.x - tip, center.y)
            lineTo(center.x - waist, center.y - waist)
            close()
        }
        drawPath(
            path = starPath,
            color = color.copy(alpha = (if (isDark) 0.26f else 0.18f) * alpha)
        )
        drawPath(
            path = starPath,
            color = color.copy(alpha = 0.92f * alpha),
            style = Stroke(width = thinStroke, join = StrokeJoin.Miter)
        )

        // Inner reticle ring
        drawCircle(
            color = color.copy(alpha = 0.35f * alpha),
            radius = radius * 0.72f,
            center = center,
            style = Stroke(width = hairline)
        )

        // Subtle unique center mark per primary hub
        val centerMarkColor = highlight.copy(alpha = (if (isDark) 0.88f else 0.72f) * alpha)
        when (hubRole) {
            "center_hub" -> {
                // Preferences: precision compass aperture ring + center pin
                drawCircle(
                    color = centerMarkColor,
                    radius = radius * 0.28f,
                    center = center,
                    style = Stroke(width = hairline)
                )
                drawCircle(
                    color = centerMarkColor,
                    radius = radius * 0.10f,
                    center = center
                )
            }
            "left_anchor" -> {
                // Mark_Soul: inscribed resonant inner diamond
                val d = radius * 0.30f
                val innerDiamond = Path().apply {
                    moveTo(center.x, center.y - d)
                    lineTo(center.x + d, center.y)
                    lineTo(center.x, center.y + d)
                    lineTo(center.x - d, center.y)
                    close()
                }
                drawPath(
                    path = innerDiamond,
                    color = centerMarkColor,
                    style = Stroke(width = hairline, join = StrokeJoin.Miter)
                )
                drawCircle(color = centerMarkColor, radius = radius * 0.08f, center = center)
            }
            else -> {
                // User_Information: inscribed meridian delta triangle
                val t = radius * 0.30f
                val triPath = Path().apply {
                    moveTo(center.x, center.y - t)
                    lineTo(center.x + t * 0.86f, center.y + t * 0.62f)
                    lineTo(center.x - t * 0.86f, center.y + t * 0.62f)
                    close()
                }
                drawPath(
                    path = triPath,
                    color = centerMarkColor,
                    style = Stroke(width = hairline, join = StrokeJoin.Miter)
                )
            }
        }
    }

    /**
     * Draws a faceted minimal diamond-star waypoint for Vault notes,
     * with hairline aperture ring and gentle scaling by connection degree.
     */
    fun DrawScope.drawNoteWaypointGlyph(
        center: Offset,
        baseRadius: Float,
        degree: Int,
        color: Color,
        alpha: Float,
        isDark: Boolean,
        isSelected: Boolean,
        isTwinkling: Boolean,
        twinklePulse: Float,
        twinkleRadiusMultiplier: Float,
        accentCyan: Color,
        accentAmber: Color
    ) {
        val scale = 1f + (degree.coerceIn(0, 6) * 0.085f)
        val r = baseRadius * scale
        val thinStroke = 0.95.dp.toPx()
        val hairline = 0.65.dp.toPx()

        if (isTwinkling) {
            drawCircle(
                color = accentCyan.copy(alpha = 0.22f * twinklePulse * alpha),
                radius = r * twinkleRadiusMultiplier,
                center = center
            )
            drawCircle(
                color = accentAmber.copy(alpha = 0.42f * twinklePulse * alpha),
                radius = r * 1.65f,
                center = center,
                style = Stroke(width = hairline)
            )
        } else if (isSelected) {
            drawCircle(
                color = color.copy(alpha = 0.22f * alpha),
                radius = r * 2.15f,
                center = center
            )
        }

        // Hairline outer aperture ring
        drawCircle(
            color = color.copy(alpha = (if (isSelected) 0.72f else 0.34f) * alpha),
            radius = r * 1.48f,
            center = center,
            style = Stroke(width = hairline)
        )

        // Faceted diamond-star waypoint body
        val diamondPath = Path().apply {
            moveTo(center.x, center.y - r * 1.08f)
            lineTo(center.x + r * 0.88f, center.y)
            lineTo(center.x, center.y + r * 1.08f)
            lineTo(center.x - r * 0.88f, center.y)
            close()
        }
        drawPath(
            path = diamondPath,
            color = color.copy(alpha = (if (isDark) 0.32f else 0.24f) * alpha)
        )
        drawPath(
            path = diamondPath,
            color = color.copy(alpha = 0.94f * alpha),
            style = Stroke(width = thinStroke, join = StrokeJoin.Miter)
        )

        // Crisp inner core pin
        drawCircle(
            color = (if (isDark) Color.White else color).copy(alpha = 0.85f * alpha),
            radius = (r * 0.26f).coerceAtLeast(1.1.dp.toPx()),
            center = center
        )
    }

    /**
     * Draws a minimalist aerospace telemetry satellite along the low-orbit arc:
     * - Sleek hexagonal bus
     * - Split thin-stroke twin solar arrays with cell ticks
     * - Fine zenith antenna mast + micro-tip node
     */
    fun DrawScope.drawOrbitSatelliteGlyph(
        center: Offset,
        radius: Float,
        color: Color,
        alpha: Float,
        isDark: Boolean,
        isSelected: Boolean,
        isTwinkling: Boolean,
        twinklePulse: Float,
        twinkleRadiusMultiplier: Float,
        accentCyan: Color
    ) {
        val strokeMain = 1.05.dp.toPx()
        val hairline = 0.75.dp.toPx()
        val frameColor = color.copy(alpha = 0.92f * alpha)
        val fillColor = color.copy(alpha = (if (isDark) 0.20f else 0.14f) * alpha)

        if (isTwinkling) {
            drawCircle(
                color = accentCyan.copy(alpha = 0.22f * twinklePulse * alpha),
                radius = radius * twinkleRadiusMultiplier,
                center = center
            )
        } else if (isSelected) {
            drawCircle(
                color = color.copy(alpha = 0.20f * alpha),
                radius = radius * 2.15f,
                center = center
            )
        }

        // Structural solar boom truss
        val boomHalf = radius * 2.55f
        drawLine(
            color = frameColor.copy(alpha = 0.72f * alpha),
            start = Offset(center.x - boomHalf, center.y),
            end = Offset(center.x + boomHalf, center.y),
            strokeWidth = hairline,
            cap = StrokeCap.Round
        )

        // Split twin solar array panels on left & right sides
        val innerGap = radius * 1.02f
        val segW = radius * 0.66f
        val segGap = radius * 0.16f
        val panelH = radius * 0.62f

        fun drawSolarWing(xStart: Float) {
            val topLeft = Offset(xStart, center.y - panelH / 2f)
            val wingSize = Size(segW, panelH)
            drawRect(color = fillColor, topLeft = topLeft, size = wingSize)
            drawRect(color = frameColor, topLeft = topLeft, size = wingSize, style = Stroke(width = hairline))
            // Fine internal photovoltaic cell divider
            val midX = xStart + segW / 2f
            drawLine(
                color = frameColor.copy(alpha = 0.45f * alpha),
                start = Offset(midX, topLeft.y),
                end = Offset(midX, topLeft.y + panelH),
                strokeWidth = 0.55.dp.toPx()
            )
        }

        // Left twin array (inner + outer segment)
        drawSolarWing(center.x - innerGap - segW)
        drawSolarWing(center.x - innerGap - segW * 2f - segGap)
        // Right twin array (inner + outer segment)
        drawSolarWing(center.x + innerGap)
        drawSolarWing(center.x + innerGap + segW + segGap)

        // Fine zenith telemetry antenna tick + micro node
        val antStartY = center.y - radius * 0.88f
        val antTipY = center.y - radius * 1.62f
        drawLine(
            color = frameColor,
            start = Offset(center.x, antStartY),
            end = Offset(center.x, antTipY),
            strokeWidth = hairline,
            cap = StrokeCap.Round
        )
        drawCircle(
            color = frameColor,
            radius = 1.15.dp.toPx(),
            center = Offset(center.x, antTipY)
        )

        // Sleek hexagonal spacecraft bus
        val hexR = radius * 0.86f
        val hexPath = Path().apply {
            for (i in 0 until 6) {
                val angle = (PI / 6.0) + i * (PI / 3.0)
                val px = center.x + (cos(angle) * hexR).toFloat()
                val py = center.y + (sin(angle) * hexR).toFloat()
                if (i == 0) moveTo(px, py) else lineTo(px, py)
            }
            close()
        }
        drawPath(path = hexPath, color = if (isDark) DarkMarkColors.drawerBg.copy(alpha = 0.86f * alpha) else Color.White.copy(alpha = 0.90f * alpha))
        drawPath(path = hexPath, color = fillColor)
        drawPath(path = hexPath, color = frameColor, style = Stroke(width = strokeMain, join = StrokeJoin.Miter))

        // Inner telemetry core dot
        drawCircle(
            color = frameColor,
            radius = (radius * 0.20f).coerceAtLeast(1.1.dp.toPx()),
            center = center
        )
    }
}
