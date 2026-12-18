package com.example.mark2.ui.theme

import android.provider.Settings
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext

/**
 * Mark X critically damped motion primitives.
 * - Exits are ~20% shorter than entrances (240ms in / 190ms out, 180ms in / 140ms out).
 * - Gesture snaps use Spring.DampingRatioNoBouncy (zero overshoot).
 * - Tactile press feedback runs purely on Modifier.graphicsLayer (zero relayout).
 */
object MarkMotionTokens {
    const val ENTER_MS = 240
    const val EXIT_MS = 190
    const val MENU_ENTER_MS = 180
    const val MENU_EXIT_MS = 140
    const val STAGGER_STEP_MS = 30
    const val MENU_INITIAL_SCALE = 0.95f

    val DrawerSnapSpring = spring<Float>(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow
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
 * GPU-only tactile press scale driven by MutableInteractionSource + animateFloatAsState + graphicsLayer.
 * When [interactionSource] is omitted, observes touch down/up passively on [PointerEventPass.Initial]
 * so it composes cleanly alongside standard clickable modifiers without stealing events or relayouting.
 */
fun Modifier.tactilePressScale(
    pressedScale: Float = 0.97f,
    interactionSource: MutableInteractionSource? = null
): Modifier = composed {
    val resolvedSource = interactionSource ?: remember { MutableInteractionSource() }
    val isPressed by resolvedSource.collectIsPressedAsState()
    val animatedScale by animateFloatAsState(
        targetValue = if (isPressed) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "tactile_press_scale"
    )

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
            scaleX = animatedScale
            scaleY = animatedScale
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

