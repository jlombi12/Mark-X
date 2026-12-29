package com.example.mark2.ui.theme

import android.os.SystemClock
import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.delay
import kotlin.math.PI
import kotlin.math.sin

/**
 * Mark X critically damped motion primitives.
 * - Exits are ~20% shorter than entrances (240ms in / 190ms out, 180ms in / 140ms out).
 * - Gesture snaps and mechanical responses use Spring.DampingRatioNoBouncy (zero overshoot).
 * - Tactile press feedback runs purely on Modifier.graphicsLayer (zero relayout) with a
 *   0.968f press-in (85ms), a ~90ms minimum press floor, and a smooth 240ms release.
 */
object MarkMotionTokens {
    const val ENTER_MS = 240
    const val EXIT_MS = 190
    const val MENU_ENTER_MS = 180
    const val MENU_EXIT_MS = 140
    const val STAGGER_STEP_MS = 30
    const val MENU_INITIAL_SCALE = 0.95f

    const val TACTILE_PRESSED_SCALE = 0.968f
    const val TACTILE_PRESS_IN_MS = 85
    const val TACTILE_PRESS_FLOOR_MS = 90L
    const val TACTILE_RELEASE_MS = 240

    const val LIQUID_DROPLET_SLIDE_MS = 520
    val LiquidDropletSlideEasing = CubicBezierEasing(0.22f, 1.0f, 0.36f, 1.0f)
    const val LIQUID_DROPLET_PEAK_SCALE_X = 1.12f
    const val LIQUID_DROPLET_PEAK_SCALE_Y = 0.88f
    const val LIQUID_TAB_PRESS_SCALE_Y = 0.91f

    /**
     * Computes horizontal stretch / vertical pinch for the Liquid Glass sliding droplet.
     * At progress 0f and 1f returns (1f, 1f); mid-flight (0.5f) peaks at (1.12f, 0.88f).
     */
    fun computeLiquidDropletStretch(flightProgress: Float): Pair<Float, Float> {
        val p = flightProgress.coerceIn(0f, 1f)
        val bell = sin(PI * p).toFloat()
        val scaleX = 1f + (LIQUID_DROPLET_PEAK_SCALE_X - 1f) * bell
        val scaleY = 1f - (1f - LIQUID_DROPLET_PEAK_SCALE_Y) * bell
        return scaleX to scaleY
    }

    /**
     * Resolves the GPU press scale target, disabling squish when reduced motion is enabled.
     */
    fun resolveTactileTargetScale(
        isPressed: Boolean,
        reducedMotion: Boolean,
        pressedScale: Float = TACTILE_PRESSED_SCALE
    ): Float = if (reducedMotion || !isPressed) 1f else pressedScale

    /**
     * Returns `0` when reduced motion is enabled so transitions snap cleanly.
     */
    fun resolveTransitionDurationMs(
        normalMs: Int,
        reducedMotion: Boolean
    ): Int = if (reducedMotion) 0 else normalMs

    val DrawerSnapSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
    )

    val MechanicalNodSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMedium
    )

    val AnchoredMenuOriginTopLeft = TransformOrigin(0f, 0f)
    val AnchoredMenuOriginTopRight = TransformOrigin(1f, 0f)

    fun anchoredMenuEnter(origin: TransformOrigin = AnchoredMenuOriginTopLeft): EnterTransition =
        fadeIn(animationSpec = tween(durationMillis = MENU_ENTER_MS, easing = FastOutSlowInEasing)) +
            scaleIn(
                initialScale = MENU_INITIAL_SCALE,
                transformOrigin = origin,
                animationSpec = tween(durationMillis = MENU_ENTER_MS, easing = FastOutSlowInEasing)
            )

    fun anchoredMenuExit(origin: TransformOrigin = AnchoredMenuOriginTopLeft): ExitTransition =
        fadeOut(animationSpec = tween(durationMillis = MENU_EXIT_MS, easing = FastOutSlowInEasing)) +
            scaleOut(
                targetScale = MENU_INITIAL_SCALE,
                transformOrigin = origin,
                animationSpec = tween(durationMillis = MENU_EXIT_MS, easing = FastOutSlowInEasing)
            )
}

/**
 * GPU-only tactile press scale driven by MutableInteractionSource + Animatable + graphicsLayer.
 * Presses down smoothly to [pressedScale] (default 0.968f) in 85ms, honors a 90ms press floor
 * so quick taps never jitter or skip frames, and releases cleanly over 240ms with zero bounce.
 */
fun Modifier.tactilePressScale(
    pressedScale: Float = MarkMotionTokens.TACTILE_PRESSED_SCALE,
    interactionSource: MutableInteractionSource? = null,
    enabled: Boolean = true
): Modifier = composed {
    val resolvedSource = interactionSource ?: remember { MutableInteractionSource() }
    val isPressed by resolvedSource.collectIsPressedAsState()
    val reducedMotion = rememberReducedMotionEnabled()
    val scale = remember { Animatable(1f) }
    var pressDownAtMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(isPressed, reducedMotion, pressedScale, enabled) {
        if (!enabled || reducedMotion) {
            pressDownAtMs = 0L
            scale.snapTo(1f)
            return@LaunchedEffect
        }
        val targetScale = MarkMotionTokens.resolveTactileTargetScale(
            isPressed = isPressed,
            reducedMotion = reducedMotion,
            pressedScale = pressedScale
        )
        if (isPressed) {
            pressDownAtMs = SystemClock.uptimeMillis()
            scale.animateTo(
                targetValue = targetScale,
                animationSpec = tween(
                    durationMillis = MarkMotionTokens.TACTILE_PRESS_IN_MS,
                    easing = FastOutSlowInEasing
                )
            )
        } else {
            val downAt = pressDownAtMs
            if (downAt > 0L) {
                if (scale.value > pressedScale + 0.002f) {
                    val remainingInMs = (MarkMotionTokens.TACTILE_PRESS_IN_MS - (SystemClock.uptimeMillis() - downAt))
                        .toInt()
                        .coerceIn(16, MarkMotionTokens.TACTILE_PRESS_IN_MS)
                    scale.animateTo(
                        targetValue = pressedScale,
                        animationSpec = tween(
                            durationMillis = remainingInMs,
                            easing = FastOutSlowInEasing
                        )
                    )
                }
                val elapsed = SystemClock.uptimeMillis() - downAt
                if (elapsed < MarkMotionTokens.TACTILE_PRESS_FLOOR_MS) {
                    delay(MarkMotionTokens.TACTILE_PRESS_FLOOR_MS - elapsed)
                }
                pressDownAtMs = 0L
                scale.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = MarkMotionTokens.TACTILE_RELEASE_MS,
                        easing = FastOutSlowInEasing
                    )
                )
            } else if (scale.value != 1f) {
                scale.animateTo(
                    targetValue = 1f,
                    animationSpec = tween(
                        durationMillis = MarkMotionTokens.TACTILE_RELEASE_MS,
                        easing = FastOutSlowInEasing
                    )
                )
            }
        }
    }

    val passivePressObserver = if (interactionSource == null) {
        Modifier.pointerInput(resolvedSource) {
            awaitEachGesture {
                val down = awaitFirstDown(
                    requireUnconsumed = false,
                    pass = PointerEventPass.Initial
                )
                val press = PressInteraction.Press(down.position)
                resolvedSource.tryEmit(press)
                val up = waitForUpOrCancellation(pass = PointerEventPass.Initial)
                if (up != null) {
                    resolvedSource.tryEmit(PressInteraction.Release(press))
                } else {
                    resolvedSource.tryEmit(PressInteraction.Cancel(press))
                }
            }
        }
    } else {
        Modifier
    }

    this
        .then(passivePressObserver)
        .graphicsLayer {
            scaleX = scale.value
            scaleY = scale.value
        }
}

/**
 * Checks Android's system reduced-motion setting (`Settings.Global.ANIMATOR_DURATION_SCALE`).
 * Returns `true` when animations are disabled (`0f`) so transitions and breathing rings stay calm and accessible.
 */
@Composable
fun rememberReducedMotionEnabled(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        runCatching {
            Settings.Global.getFloat(
                context.contentResolver,
                Settings.Global.ANIMATOR_DURATION_SCALE,
                1f
            ) == 0f
        }.getOrDefault(false)
    }
}
