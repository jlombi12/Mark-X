package com.example.mark2.ui.components

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.mark2.data.EffortWeightCodec
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.MarkGlassDefaults
import com.example.mark2.ui.theme.MarkMotionTokens
import com.example.mark2.ui.theme.markBlur
import com.example.mark2.ui.theme.markGlass
import com.example.mark2.ui.theme.markMeniscusBorder
import com.example.mark2.ui.theme.tactilePressScale

/**
 * Haze 2.1 Liquid Glass card primitive with a specular meniscus rim border
 * and theme-aware Obsidian (dark) / Warm Alabaster (light) tint.
 */
@Composable
fun MarkGlassCard(
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 20.dp,
    tintColor: Color? = null,
    tintAlpha: Float? = null,
    blurRadiusDp: Dp = MarkGlassDefaults.DEFAULT_BLUR_RADIUS_DP.dp,
    useRefraction: Boolean = false,
    accentBorderColor: Color? = null,
    borderWidth: Dp = MarkGlassDefaults.DEFAULT_BORDER_WIDTH_DP.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val shape = RoundedCornerShape(cornerRadius)
    val interactionSource = remember { MutableInteractionSource() }
    val glassModifier = if (useRefraction) {
        Modifier.markGlass(
            tintColor = tintColor,
            cornerRadius = cornerRadius,
            glassAlpha = tintAlpha
        )
    } else {
        Modifier.markBlur(
            tintColor = tintColor,
            blurRadiusDp = blurRadiusDp,
            tintAlpha = tintAlpha,
            cornerRadius = cornerRadius
        )
    }

    Surface(
        color = Color.Transparent,
        shape = shape,
        modifier = modifier
            .then(
                if (onClick != null) {
                    Modifier.tactilePressScale(
                        pressedScale = MarkMotionTokens.TACTILE_PRESSED_SCALE,
                        interactionSource = interactionSource
                    )
                } else {
                    Modifier
                }
            )
            .then(glassModifier)
            .markMeniscusBorder(
                shape = shape,
                borderWidth = borderWidth,
                accentBorderColor = accentBorderColor
            )
            .then(
                if (onClick != null) {
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = null,
                        onClick = onClick
                    )
                } else {
                    Modifier
                }
            )
    ) {
        Column(
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

enum class MarkTactileButtonVariant {
    PRIMARY,
    GLASS,
    SECONDARY,
    OPTICAL
}

/**
 * Reusable tactile button using GPU-only press squish (`0.968f`, `85ms` in / `240ms` out,
 * `90ms` minimum press floor). Automatically disables scale animation when `reducedMotion` is enabled.
 */
@Composable
fun MarkTactileButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    variant: MarkTactileButtonVariant = MarkTactileButtonVariant.PRIMARY,
    shape: Shape = RoundedCornerShape(50),
    cornerRadius: Dp = 50.dp,
    pressedScale: Float = MarkMotionTokens.TACTILE_PRESSED_SCALE,
    contentPadding: PaddingValues = PaddingValues(horizontal = 16.dp, vertical = 11.dp),
    contentDescription: String? = null,
    horizontalArrangement: Arrangement.Horizontal = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
    content: @Composable RowScope.() -> Unit
) {
    val colors = LocalMarkColors.current
    val interactionSource = remember { MutableInteractionSource() }
    val alphaScale = if (enabled) 1f else 0.48f

    val backgroundModifier = when (variant) {
        MarkTactileButtonVariant.PRIMARY -> Modifier
            .clip(shape)
            .background(colors.accentPrimary.copy(alpha = alphaScale), shape)
            .markMeniscusBorder(
                shape = shape,
                borderWidth = 1.dp,
                accentBorderColor = colors.accentPrimaryBright.copy(alpha = alphaScale)
            )
        MarkTactileButtonVariant.GLASS -> Modifier
            .markBlur(
                tintColor = colors.glassCardElevated,
                blurRadiusDp = 18.dp,
                tintAlpha = if (colors.isDark) 0.44f * alphaScale else 0.68f * alphaScale,
                cornerRadius = cornerRadius
            )
            .markMeniscusBorder(shape = shape, borderWidth = 1.dp)
        MarkTactileButtonVariant.SECONDARY -> Modifier
            .clip(shape)
            .background(colors.glassRow.copy(alpha = colors.glassRow.alpha * alphaScale), shape)
            .markMeniscusBorder(
                shape = shape,
                borderWidth = 1.dp,
                accentBorderColor = colors.borderStrong.copy(alpha = alphaScale)
            )
        MarkTactileButtonVariant.OPTICAL -> Modifier
            .clip(shape)
            .background(colors.opticalNavy.copy(alpha = alphaScale), shape)
            .markMeniscusBorder(
                shape = shape,
                borderWidth = 1.dp,
                accentBorderColor = colors.opticalCyan.copy(alpha = 0.65f * alphaScale)
            )
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .tactilePressScale(
                pressedScale = pressedScale,
                interactionSource = interactionSource,
                enabled = enabled
            )
            .semantics {
                role = Role.Button
                if (contentDescription != null) {
                    this.contentDescription = contentDescription
                }
            }
            .then(backgroundModifier)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick
            )
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = horizontalArrangement,
            modifier = Modifier.padding(contentPadding),
            content = content
        )
    }
}

/**
 * Standard Liquid Glass modal dialog wrapper backed by Haze blur and a meniscus rim border.
 */
@Composable
fun MarkGlassDialog(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 24.dp,
    usePlatformDefaultWidth: Boolean = false,
    contentPadding: PaddingValues = PaddingValues(18.dp),
    title: (@Composable () -> Unit)? = null,
    subtitle: String? = null,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalMarkColors.current
    val shape = RoundedCornerShape(cornerRadius)

    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = usePlatformDefaultWidth)
    ) {
        Surface(
            color = Color.Transparent,
            shape = shape,
            border = BorderStroke(0.dp, Color.Transparent),
            modifier = modifier
                .then(
                    if (!usePlatformDefaultWidth) {
                        Modifier.fillMaxWidth(0.94f)
                    } else {
                        Modifier.fillMaxWidth()
                    }
                )
                .markBlur(
                    tintColor = colors.modalBg,
                    blurRadiusDp = 26.dp,
                    tintAlpha = if (colors.isDark) 0.78f else 0.86f,
                    cornerRadius = cornerRadius
                )
                .markMeniscusBorder(shape = shape, borderWidth = 1.dp)
        ) {
            Column(
                modifier = Modifier.padding(contentPadding),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (title != null || !subtitle.isNullOrBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        title?.invoke()
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                color = colors.inkMuted,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }
                content()
                if (actions != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically,
                        content = actions
                    )
                }
            }
        }
    }
}

/**
 * Standard Liquid Glass bottom sheet wrapper backed by Haze blur and a top meniscus rim.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarkGlassSheet(
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    title: String? = null,
    subtitle: String? = null,
    skipPartiallyExpanded: Boolean = true,
    content: @Composable ColumnScope.() -> Unit
) {
    val colors = LocalMarkColors.current
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartiallyExpanded)
    val sheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

    ModalBottomSheet(
        onDismissRequest = onDismissRequest,
        sheetState = sheetState,
        containerColor = Color.Transparent,
        scrimColor = colors.scrim,
        dragHandle = null,
        shape = sheetShape
    ) {
        Surface(
            color = Color.Transparent,
            shape = sheetShape,
            modifier = modifier
                .fillMaxWidth()
                .markBlur(
                    tintColor = colors.modalBg,
                    blurRadiusDp = 28.dp,
                    tintAlpha = if (colors.isDark) 0.80f else 0.88f,
                    cornerRadius = 28.dp
                )
                .markMeniscusBorder(shape = sheetShape, borderWidth = 1.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .imePadding()
                    .heightIn(max = 620.dp)
                    .padding(horizontal = 18.dp)
                    .padding(top = 10.dp, bottom = 18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .width(40.dp)
                            .height(4.dp)
                            .clip(RoundedCornerShape(50))
                            .background(colors.inkMuted.copy(alpha = 0.48f))
                    )
                }
                if (!title.isNullOrBlank() || !subtitle.isNullOrBlank()) {
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        if (!title.isNullOrBlank()) {
                            Text(
                                text = title,
                                color = colors.inkPrimary,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.ExtraBold
                            )
                        }
                        if (!subtitle.isNullOrBlank()) {
                            Text(
                                text = subtitle,
                                color = colors.inkMuted,
                                fontSize = 11.5.sp
                            )
                        }
                    }
                }
                content()
            }
        }
    }
}

/**
 * Continuous, free-flowing effort weight slider (`0.0..10.0`, non-snapping `steps = 0`)
 * with clear time anchors (`< 10 min` · `~45 min` · `2+ hrs`), plain-English time readout
 * (e.g., `2.0 · ~15m`, `5.0 · ~45m`, `7.4 · ~1.5h`, `9.5 · 2h+`), and distinct confirmed
 * vs. unconfirmed (`Est.`) visual states.
 */
@Composable
fun MarkContinuousWeightSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    modifier: Modifier = Modifier,
    accentColor: Color? = null,
    compact: Boolean = false,
    isConfirmed: Boolean = true,
    onValueChangeFinished: (() -> Unit)? = null
) {
    val colors = LocalMarkColors.current
    val safeValue = EffortWeightCodec.clamp(value)
    val resolvedAccent = accentColor ?: colors.accentPrimary
    val activeVisualColor = if (isConfirmed) resolvedAccent else colors.inkMuted
    val formattedWithTime = EffortWeightCodec.formatWeightWithTime(safeValue)
    val badgeText = if (isConfirmed) formattedWithTime else "Est. $formattedWithTime"

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(if (compact) 1.dp else 3.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (isConfirmed) "Effort" else "Estimated effort",
                color = colors.inkMuted,
                fontSize = if (compact) 9.sp else 10.sp,
                fontWeight = FontWeight.SemiBold
            )
            Surface(
                color = if (isConfirmed) {
                    resolvedAccent.copy(alpha = if (colors.isDark) 0.20f else 0.13f)
                } else {
                    colors.glassInput
                },
                shape = RoundedCornerShape(50),
                border = BorderStroke(
                    1.dp,
                    if (isConfirmed) resolvedAccent.copy(alpha = 0.48f) else colors.borderSubtle
                )
            ) {
                Text(
                    text = badgeText,
                    color = if (isConfirmed) resolvedAccent else colors.inkMuted,
                    fontSize = if (compact) 9.5.sp else 10.5.sp,
                    fontWeight = if (isConfirmed) FontWeight.ExtraBold else FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                )
            }
        }
        if (!isConfirmed) {
            Text(
                text = "Slide right for longer effort: <10 min to 2+ hrs",
                color = colors.inkMuted,
                fontSize = if (compact) 9.sp else 10.sp
            )
        }
        Slider(
            value = safeValue,
            onValueChange = { raw ->
                onValueChange(EffortWeightCodec.roundToTenth(raw))
            },
            onValueChangeFinished = onValueChangeFinished,
            valueRange = EffortWeightCodec.MIN_WEIGHT..EffortWeightCodec.MAX_WEIGHT,
            steps = 0,
            colors = SliderDefaults.colors(
                thumbColor = activeVisualColor,
                activeTrackColor = activeVisualColor,
                inactiveTrackColor = colors.borderSubtle
            ),
            modifier = Modifier
                .fillMaxWidth()
                .height(if (compact) 28.dp else 36.dp)
                .semantics {
                    contentDescription = "Effort weight $badgeText out of 10"
                }
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "< 10 min",
                color = colors.inkMuted,
                fontSize = if (compact) 8.5.sp else 9.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "~45 min",
                color = colors.inkMuted,
                fontSize = if (compact) 8.5.sp else 9.5.sp,
                fontWeight = FontWeight.SemiBold
            )
            Text(
                text = "2+ hrs",
                color = colors.inkMuted,
                fontSize = if (compact) 8.5.sp else 9.5.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
