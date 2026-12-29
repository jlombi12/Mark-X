package com.example.mark2.ui.dashboard

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.mark2.ui.theme.LocalMarkColors
import com.example.mark2.ui.theme.rememberReducedMotionEnabled
import com.example.mark2.ui.theme.tactilePressScale
import kotlin.math.roundToInt

enum class WalkthroughAnchorId {
    TALK_TO_MARK_BUTTON,
    ADD_MEDIA_BUTTON,
    NONE
}

data class WalkthroughStep(
    val title: String,
    val body: String,
    val ctaLabel: String,
    val anchorId: WalkthroughAnchorId = WalkthroughAnchorId.NONE
)

object WalkthroughScripts {
    fun stepsForPage(pageKey: String): List<WalkthroughStep> = when (pageKey.trim().uppercase()) {
        "TODAY" -> listOf(
            WalkthroughStep(
                title = "Tap to Talk to Mark",
                body = "This is how you talk to Mark. Share anything on your mind — tasks, reminders, or notes — and Mark will organize it for you.",
                ctaLabel = "Next",
                anchorId = WalkthroughAnchorId.TALK_TO_MARK_BUTTON
            ),
            WalkthroughStep(
                title = "Quick Add: Tasks, Notes & Photos",
                body = "Tap + to jot a task, snap a photo or receipt, or pick a photo—Mark will organize it for you.",
                ctaLabel = "Got it",
                anchorId = WalkthroughAnchorId.ADD_MEDIA_BUTTON
            )
        )

        "KITCHEN" -> listOf(
            WalkthroughStep(
                title = "Welcome to Kitchen",
                body = "Keep your pantry, grocery list, and saved recipes together in one place. Use the tabs at the top to switch between what you have and what you're cooking.",
                ctaLabel = "Next"
            ),
            WalkthroughStep(
                title = "Add Groceries & Recipes Fast",
                body = "Tap the buttons below to add items, snap or import a recipe, or ask Mark to turn a meal into a grocery list.",
                ctaLabel = "Got it"
            )
        )

        "HEALTH" -> listOf(
            WalkthroughStep(
                title = "Welcome to Health",
                body = "Check in on your daily habits, sleep, movement, and energy from one calm screen. Tap any card to log your day.",
                ctaLabel = "Next"
            ),
            WalkthroughStep(
                title = "Sync Automatically or Log Manually",
                body = "Use Sync at the top if you want to bring in steps and sleep from your phone, or tap any tile to track at your own pace.",
                ctaLabel = "Got it"
            )
        )

        "THE_DESK" -> listOf(
            WalkthroughStep(
                title = "Welcome to The Desk",
                body = "Your quiet reading room for topics you care about, ongoing projects, and saved notes. Add a focus area to start shaping your desk.",
                ctaLabel = "Next"
            ),
            WalkthroughStep(
                title = "Save Ideas & Queue Topics",
                body = "Jot down a note or add a topic you'd like read up on—Mark keeps your reading briefs and projects neatly organized here.",
                ctaLabel = "Got it"
            )
        )

        else -> emptyList()
    }
}

internal enum class TooltipPlacement { BELOW_TARGET, ABOVE_TARGET }

internal data class CoachTooltipLayout(
    val placement: TooltipPlacement,
    val topPx: Float,
    val pointerCenterXPx: Float
)

/**
 * Computes strictly clamped safe-bounds placement for the walkthrough tooltip card.
 * Always places the tooltip BELOW the target when the spotlight target sits in the upper third
 * of the screen or does not have room above it, preventing Step 2 off-screen soft-locks.
 */
internal fun computeCoachTooltipLayout(
    containerWidthPx: Float,
    containerHeightPx: Float,
    targetRect: Rect?,
    tooltipHeightPx: Float,
    topSafeInsetPx: Float,
    bottomSafeInsetPx: Float,
    gapPx: Float,
    horizontalPadPx: Float
): CoachTooltipLayout {
    val safeTop = topSafeInsetPx + 16f
    val safeBottom = (containerHeightPx - bottomSafeInsetPx - 16f).coerceAtLeast(safeTop + 1f)
    val availableHeight = (safeBottom - safeTop).coerceAtLeast(120f)
    val clampedCardH = tooltipHeightPx.coerceIn(120f, availableHeight)
    val maxTop = (safeBottom - clampedCardH).coerceAtLeast(safeTop)
    val minPointerX = horizontalPadPx + 24f
    val maxPointerX = (containerWidthPx - horizontalPadPx - 24f).coerceAtLeast(minPointerX)

    if (targetRect == null || targetRect.width <= 4f || targetRect.height <= 4f) {
        return CoachTooltipLayout(
            placement = TooltipPlacement.BELOW_TARGET,
            topPx = (safeTop + gapPx * 4f).coerceIn(safeTop, maxTop),
            pointerCenterXPx = containerWidthPx / 2f
        )
    }

    val inUpperThird = targetRect.center.y <= (containerHeightPx / 3f)
    val fitsAbove = (targetRect.top - gapPx - clampedCardH) >= safeTop

    val placement = if (inUpperThird || !fitsAbove) {
        TooltipPlacement.BELOW_TARGET
    } else {
        TooltipPlacement.ABOVE_TARGET
    }

    val rawTop = when (placement) {
        TooltipPlacement.BELOW_TARGET -> targetRect.bottom + gapPx
        TooltipPlacement.ABOVE_TARGET -> targetRect.top - gapPx - clampedCardH
    }
    return CoachTooltipLayout(
        placement = placement,
        topPx = rawTop.coerceIn(safeTop, maxTop),
        pointerCenterXPx = targetRect.center.x.coerceIn(minPointerX, maxPointerX)
    )
}

@Composable
fun WalkthroughCoachOverlay(
    pageKey: String,
    talkButtonRect: Rect?,
    mediaButtonRect: Rect?,
    onComplete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val steps = remember(pageKey) { WalkthroughScripts.stepsForPage(pageKey) }
    if (steps.isEmpty()) return

    val colors = LocalMarkColors.current
    val density = LocalDensity.current
    val safeInsets = WindowInsets.safeDrawing.asPaddingValues()
    val topSafeInsetPx = with(density) { safeInsets.calculateTopPadding().toPx() }
    val bottomSafeInsetPx = with(density) { safeInsets.calculateBottomPadding().toPx() }

    var stepIndex by remember(pageKey) { mutableIntStateOf(0) }
    val activeStep = steps.getOrElse(stepIndex) { steps.last() }
    var measuredTooltipHeightPx by remember(pageKey, stepIndex) {
        mutableFloatStateOf(with(density) { 196.dp.toPx() })
    }

    BackHandler(enabled = true) {
        onComplete()
    }

    val targetRect: Rect? = when (activeStep.anchorId) {
        WalkthroughAnchorId.TALK_TO_MARK_BUTTON -> talkButtonRect
        WalkthroughAnchorId.ADD_MEDIA_BUTTON -> mediaButtonRect
        WalkthroughAnchorId.NONE -> null
    }

    val reducedMotion = rememberReducedMotionEnabled()
    val pulseProgress = if (reducedMotion) {
        0f
    } else {
        val infinite = rememberInfiniteTransition(label = "walkthrough_pulse")
        infinite.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 1200, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "walkthrough_pulse_progress"
        ).value
    }

    val spotlightAccent = if (colors.isDark) colors.accentCyan else colors.accentPrimary

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) { onComplete() }
    ) {
        val containerWidthPx = with(density) { maxWidth.toPx() }
        val containerHeightPx = with(density) { maxHeight.toPx() }
        val padPx = with(density) { 6.dp.toPx() }
        val cornerPx = with(density) { 26.dp.toPx() }
        val maxRingExpandPx = with(density) { 10.dp.toPx() }
        val ringStrokePx = with(density) { 2.5.dp.toPx() }
        val steadyStrokePx = with(density) { 2.dp.toPx() }
        val gapPx = with(density) { 14.dp.toPx() }
        val horizontalPadPx = with(density) { 18.dp.toPx() }
        val pointerWidthPx = with(density) { 18.dp.toPx() }

        // Scrim + punched spotlight cutout + pulsing glow ring
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            drawRect(color = Color.Black.copy(alpha = 0.56f))

            if (targetRect != null && targetRect.width > 4f && targetRect.height > 4f) {
                val cutLeft = targetRect.left - padPx
                val cutTop = targetRect.top - padPx
                val cutW = targetRect.width + padPx * 2f
                val cutH = targetRect.height + padPx * 2f

                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = Offset(cutLeft, cutTop),
                    size = Size(cutW, cutH),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    blendMode = BlendMode.Clear
                )

                // Steady crisp ring around highlighted button
                drawRoundRect(
                    color = spotlightAccent.copy(alpha = 0.90f),
                    topLeft = Offset(cutLeft, cutTop),
                    size = Size(cutW, cutH),
                    cornerRadius = CornerRadius(cornerPx, cornerPx),
                    style = Stroke(width = steadyStrokePx)
                )

                // Expanding pulse ring
                val expand = maxRingExpandPx * pulseProgress
                val pulseAlpha = (1f - pulseProgress) * 0.72f
                drawRoundRect(
                    color = spotlightAccent.copy(alpha = pulseAlpha),
                    topLeft = Offset(cutLeft - expand, cutTop - expand),
                    size = Size(cutW + expand * 2f, cutH + expand * 2f),
                    cornerRadius = CornerRadius(cornerPx + expand, cornerPx + expand),
                    style = Stroke(width = ringStrokePx)
                )
            }
        }

        val hasValidTarget = targetRect != null && targetRect.width > 4f && targetRect.height > 4f
        val layout = computeCoachTooltipLayout(
            containerWidthPx = containerWidthPx,
            containerHeightPx = containerHeightPx,
            targetRect = if (hasValidTarget) targetRect else null,
            tooltipHeightPx = measuredTooltipHeightPx,
            topSafeInsetPx = topSafeInsetPx,
            bottomSafeInsetPx = bottomSafeInsetPx,
            gapPx = gapPx,
            horizontalPadPx = horizontalPadPx
        )

        val tooltipCardContent: @Composable () -> Unit = {
            Surface(
                color = colors.modalBg,
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.2.dp, spotlightAccent.copy(alpha = 0.70f)),
                shadowElevation = 10.dp,
                modifier = Modifier
                    .widthIn(max = 380.dp)
                    .fillMaxWidth()
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) { /* absorb taps on card body so only buttons or scrim dismiss */ }
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${stepIndex + 1} of ${steps.size}",
                            color = spotlightAccent,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.ExtraBold,
                            letterSpacing = 0.6.sp
                        )
                        TextButton(
                            onClick = onComplete,
                            modifier = Modifier.padding(0.dp)
                        ) {
                            Text(
                                text = "Skip",
                                color = colors.inkMuted,
                                fontSize = 11.5.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }

                    Text(
                        text = activeStep.title,
                        color = colors.inkPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.ExtraBold
                    )

                    Text(
                        text = activeStep.body,
                        color = colors.inkSecondary,
                        fontSize = 13.5.sp,
                        lineHeight = 19.sp
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Surface(
                            color = colors.activePillBg,
                            shape = RoundedCornerShape(50),
                            modifier = Modifier
                                .tactilePressScale()
                                .clickable {
                                    if (stepIndex < steps.lastIndex) {
                                        stepIndex += 1
                                    } else {
                                        onComplete()
                                    }
                                }
                        ) {
                            Text(
                                text = activeStep.ctaLabel,
                                color = colors.activePillInk,
                                fontSize = 12.5.sp,
                                fontWeight = FontWeight.ExtraBold,
                                modifier = Modifier.padding(horizontal = 20.dp, vertical = 9.dp)
                            )
                        }
                    }
                }
            }
        }

        val pointerOffsetXPx = run {
            val cardWidthPx = (containerWidthPx - horizontalPadPx * 2f).coerceAtMost(with(density) { 380.dp.toPx() })
            val cardLeftPx = (containerWidthPx - cardWidthPx) / 2f
            val maxLocalX = (cardWidthPx - pointerWidthPx - 12f).roundToInt().coerceAtLeast(12)
            (layout.pointerCenterXPx - cardLeftPx - (pointerWidthPx / 2f))
                .roundToInt()
                .coerceIn(12, maxLocalX)
        }

        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .offset { IntOffset(x = 0, y = layout.topPx.roundToInt()) }
                .onSizeChanged { size ->
                    if (size.height > 0) {
                        measuredTooltipHeightPx = size.height.toFloat()
                    }
                }
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (hasValidTarget && layout.placement == TooltipPlacement.BELOW_TARGET) {
                    Canvas(
                        modifier = Modifier
                            .size(width = 18.dp, height = 9.dp)
                            .align(Alignment.Start)
                            .offset { IntOffset(x = pointerOffsetXPx, y = 0) }
                    ) {
                        val triangle = Path().apply {
                            moveTo(0f, size.height)
                            lineTo(size.width, size.height)
                            lineTo(size.width / 2f, 0f)
                            close()
                        }
                        drawPath(path = triangle, color = colors.modalBg)
                        drawLine(
                            color = spotlightAccent.copy(alpha = 0.70f),
                            start = Offset(0f, size.height),
                            end = Offset(size.width / 2f, 0f),
                            strokeWidth = 2.5f
                        )
                        drawLine(
                            color = spotlightAccent.copy(alpha = 0.70f),
                            start = Offset(size.width, size.height),
                            end = Offset(size.width / 2f, 0f),
                            strokeWidth = 2.5f
                        )
                    }
                }

                tooltipCardContent()

                if (hasValidTarget && layout.placement == TooltipPlacement.ABOVE_TARGET) {
                    Canvas(
                        modifier = Modifier
                            .size(width = 18.dp, height = 9.dp)
                            .align(Alignment.Start)
                            .offset { IntOffset(x = pointerOffsetXPx, y = 0) }
                    ) {
                        val triangle = Path().apply {
                            moveTo(0f, 0f)
                            lineTo(size.width, 0f)
                            lineTo(size.width / 2f, size.height)
                            close()
                        }
                        drawPath(path = triangle, color = colors.modalBg)
                        drawLine(
                            color = spotlightAccent.copy(alpha = 0.70f),
                            start = Offset(0f, 0f),
                            end = Offset(size.width / 2f, size.height),
                            strokeWidth = 2.5f
                        )
                        drawLine(
                            color = spotlightAccent.copy(alpha = 0.70f),
                            start = Offset(size.width, 0f),
                            end = Offset(size.width / 2f, size.height),
                            strokeWidth = 2.5f
                        )
                    }
                }
            }
        }
    }
}
