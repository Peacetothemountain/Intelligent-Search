package com.pixel.intelligentsearch.feature.search

import android.view.View
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.ui.DissolveEffectCache
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The swipe fraction (of the fade distance) at which a swiped row's dissolve reaches full strength. */
internal const val SWIPE_DISSOLVE_FULL_AT = 0.5f

/** The strongest blur a swiped row dissolves into: gentler than the scroll edge's 10 dp, so the text stays legible. */
internal val SWIPE_DISSOLVE_MAX_BLUR = 6.dp

/** How opaque a row dragged [fraction] of its fade distance is: fading with the drag, never below 1 - [maxFade]. */
internal fun swipeAlpha(fraction: Float, maxFade: Float): Float = 1f - fraction.coerceIn(0f, maxFade)

/**
 * How strongly a row dragged [fraction] of its fade distance dissolves, from 0 (at rest: no effect at all) to 1 (at
 * [SWIPE_DISSOLVE_FULL_AT] and beyond). It eases in, so a small nudge barely shows, and holds at the cap after.
 */
internal fun swipeDissolve(fraction: Float): Float {
    val t = (fraction / SWIPE_DISSOLVE_FULL_AT).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/**
 * A result row the user can swipe away (recent searches, suggested actions, calendar events). Dragging fades the
 * row and dissolves it with the same grainy blur rows get as they scroll under the search pill, both growing with
 * the drag; past the threshold it flies off in the drag direction and [onDismissed] runs, otherwise it springs back
 * and comes clear again. TalkBack users get the same through a "Dismiss" action. [threshold] is the drag distance
 * that dismisses; the row fades up to [maxDragFade] over [fadeDistance] while dragged. The haptics are the back
 * gesture's: the commit haptic as the drag crosses the threshold, the cancel haptic if it is pulled back under it, and
 * nothing more on letting go; a TalkBack dismissal plays the commit haptic.
 */
@Stable
internal class SwipeToDismissState(
    private val scope: CoroutineScope,
    private val sensoryEngine: TactileSonicEngine,
    private val view: View,
    private val threshold: Float,
    private val fadeDistance: Float,
    private val maxDragFade: Float,
    internal val allowDissolveBlur: () -> Boolean = { true }
) {
    val offsetX = Animatable(0f)
    val alpha = Animatable(1f)
    var dismissed by mutableStateOf(false)
        private set
    var direction by mutableFloatStateOf(1f)
        private set
    /** Whether the drag is past [threshold], so letting go now dismisses the row. */
    private var pastThreshold = false
    private var targetOffset = 0f
    private val dragSnaps = Channel<Float>(Channel.CONFLATED)
    private var snapJob: Job? = null
    private var settleJob: Job? = null

    /** How far the row is out, as a share of [fadeDistance] (0 at rest, 1 from there on). */
    val dragFraction: Float get() = (kotlin.math.abs(offsetX.value) / fadeDistance).coerceIn(0f, 1f)

    internal val dissolveEffect = DissolveEffectCache()

    private fun ensureSnapRunner() {
        if (snapJob?.isActive == true) return
        snapJob = scope.launch {
            for (offset in dragSnaps) {
                offsetX.snapTo(offset)
                alpha.snapTo(swipeAlpha(kotlin.math.abs(offset) / fadeDistance, maxDragFade))
            }
        }
    }

    fun dismiss() {
        if (dismissed) return
        snapJob?.cancel()
        snapJob = null
        settleJob?.cancel()
        settleJob = null
        sensoryEngine.deleteThud(view)
        dismissed = true
    }

    internal fun drag(amount: Float) {
        if (dismissed) return
        if (settleJob?.isActive == true) {
            settleJob?.cancel()
            settleJob = null
            targetOffset = offsetX.value
        }
        targetOffset += amount
        crossThreshold(kotlin.math.abs(targetOffset) > threshold)
        ensureSnapRunner()
        dragSnaps.trySend(targetOffset)
    }

    /** Plays the back gesture's commit or cancel haptic when the drag crosses [threshold] one way or the other. */
    private fun crossThreshold(past: Boolean) {
        if (past == pastThreshold) return
        pastThreshold = past
        if (past) sensoryEngine.hapticEngine.performPredictiveBackHaptic(view)
        else sensoryEngine.hapticEngine.performPredictiveBackCancelHaptic(view)
    }

    internal fun release() {
        if (dismissed) return
        val finalOffset = targetOffset
        snapJob?.cancel()
        snapJob = null
        if (kotlin.math.abs(finalOffset) > threshold) {
            // The commit haptic played as the drag crossed the threshold.
            crossThreshold(true)
            direction = if (finalOffset >= 0f) 1f else -1f
            dismissed = true
        } else {
            settleBack()
        }
    }

    internal fun settleBack() {
        if (dismissed) return
        targetOffset = 0f
        snapJob?.cancel()
        snapJob = null
        crossThreshold(false)
        settleJob?.cancel()
        settleJob = scope.launch {
            launch { offsetX.animateTo(0f, ExpressiveMotionTokens.bouncySpring()) }
            launch { alpha.animateTo(1f, ExpressiveMotionTokens.gentleSpring()) }
        }
    }
}

@Composable
internal fun rememberSwipeToDismiss(
    sensoryEngine: TactileSonicEngine,
    view: View,
    threshold: Dp = 112.dp,
    fadeDistance: Dp = 480.dp,
    maxDragFade: Float = 0.6f,
    onDismissed: () -> Unit
): SwipeToDismissState {
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val thresholdPx = with(density) { threshold.toPx() }
    val fadeDistancePx = with(density) { fadeDistance.toPx() }.coerceAtLeast(1f)
    val flyOffPx = with(density) { 600.dp.toPx() }
    val blurAllowedState = com.pixel.intelligentsearch.core.ui.rememberBackdropBlurAllowed()
    val state = remember(scope, sensoryEngine, view, thresholdPx, fadeDistancePx, maxDragFade, blurAllowedState) {
        SwipeToDismissState(
            scope = scope,
            sensoryEngine = sensoryEngine,
            view = view,
            threshold = thresholdPx,
            fadeDistance = fadeDistancePx,
            maxDragFade = maxDragFade,
            allowDissolveBlur = { blurAllowedState.value }
        )
    }
    val currentOnDismissed by rememberUpdatedState(onDismissed)
    LaunchedEffect(state, state.dismissed) {
        if (state.dismissed) {
            launch {
                state.offsetX.animateTo(
                    targetValue = state.direction * flyOffPx,
                    animationSpec = ExpressiveMotionTokens.bouncySpring()
                )
            }
            launch {
                state.alpha.animateTo(
                    targetValue = 0f,
                    animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing)
                )
            }
            delay(160)
            currentOnDismissed()
        }
    }
    return state
}

/**
 * Moves, fades and dissolves the row with the swipe. The dissolve follows the offset, so it eases off as a released
 * row springs back; at rest there is no effect on the layer at all.
 */
internal fun Modifier.swipeOffset(state: SwipeToDismissState): Modifier = graphicsLayer {
    translationX = state.offsetX.value
    alpha = state.alpha.value
    renderEffect = state.dissolveEffect.effectFor(
        width = size.width,
        height = size.height,
        blurPx = swipeDissolve(state.dragFraction) * SWIPE_DISSOLVE_MAX_BLUR.toPx(),
        allowBlur = state.allowDissolveBlur()
    )
}

/** The horizontal drag that dismisses the row, and the matching TalkBack action. */
internal fun Modifier.swipeToDismiss(state: SwipeToDismissState, key: Any?): Modifier = this
    .semantics { customActions = listOf(CustomAccessibilityAction("Dismiss") { state.dismiss(); true }) }
    .pointerInput(state, key) {
        detectHorizontalDragGestures(
            onHorizontalDrag = { change, dragAmount ->
                change.consume()
                state.drag(dragAmount)
            },
            onDragEnd = { state.release() },
            onDragCancel = { state.settleBack() }
        )
    }
