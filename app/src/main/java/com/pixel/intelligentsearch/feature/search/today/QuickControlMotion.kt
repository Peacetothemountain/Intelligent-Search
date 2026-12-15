/*
 * Copyright 2026 NG Designs
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 */
package com.pixel.intelligentsearch.feature.search.today

import android.content.res.ColorStateList
import android.graphics.drawable.AnimatedVectorDrawable
import android.widget.ImageView
import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.spring
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import com.pixel.intelligentsearch.core.ui.isAnimationsEnabledNow
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import kotlin.math.roundToInt
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * AnimatedVectorDrawable resource pair for a Quick Control tile, sourced from AOSP SystemUI
 * (Android 17/18 Quick Settings). [onRes] animates OFF -> ON (ending on the ON glyph); [offRes]
 * animates ON -> OFF (ending on the OFF glyph).
 */
@Stable
internal data class AnimatedQsIcon(
    @param:DrawableRes val onRes: Int,
    @param:DrawableRes val offRes: Int,
    /** True when the tile has no readable OS on/off state (e.g. Hotspot) so resting uses [onRes]. */
    val defaultToOnGlyph: Boolean = false
)

/**
 * Per-tile horizontal neighbor-push and icon bounce state, modeled directly after AOSP SystemUI's
 * `BounceableImpl` and `BounceableTileViewModel`:
 * - Pressing a tile expands it horizontally by [BOUNCE_SIZE] while squishing its left and right
 *   neighbors in the same row by the exact same amount (row edges stay flush; inter-tile gaps stay constant).
 * - Fast taps wait until at least [MINIMUM_BOUNCE_RATIO] (75%) of expansion before springing back so
 *   short taps always deliver a tactile, visible bounce.
 * - Tapping also plays the AOSP 334 ms `1.0f -> 1.10f -> 1.0f` icon scale bounce.
 */
@Stable
internal class QuickControlBounceState {
    private val bounceAnim = Animatable(0.dp, Dp.VectorConverter)
    private val iconScaleAnim = Animatable(1f)

    val bounce: Dp get() = bounceAnim.value
    val iconScale: Float get() = iconScaleAnim.value

    suspend fun animateExpansion() {
        bounceAnim.animateTo(BOUNCE_SIZE, BOUNCE_SPRING)
    }

    suspend fun animateToRest() {
        waitUntil { bounceAnim.value >= BOUNCE_SIZE * MINIMUM_BOUNCE_RATIO }
        bounceAnim.animateTo(0.dp, BOUNCE_SPRING)
    }

    suspend fun animateIconBounce() {
        iconScaleAnim.animateTo(
            targetValue = 1f,
            animationSpec = keyframes {
                durationMillis = ICON_BOUNCE_DURATION_MS
                ICON_BOUNCE_SCALE at ICON_BOUNCE_DURATION_MS / 2 using ICON_BOUNCE_START_EASING
                1f at ICON_BOUNCE_DURATION_MS using ICON_BOUNCE_END_EASING
            }
        )
    }

    private suspend fun waitUntil(condition: () -> Boolean) {
        val initialTimeMillis = withFrameMillis { it }
        while (!condition()) {
            val timeMillis = withFrameMillis { it }
            if (timeMillis - initialTimeMillis > MAX_WAIT_TIME_MS) return
        }
    }

    companion object {
        val BOUNCE_SIZE = 7.dp
        val BOUNCE_SPRING = spring<Dp>(dampingRatio = 0.68f, stiffness = 680f)
        private const val MINIMUM_BOUNCE_RATIO = 0.75f
        private const val MAX_WAIT_TIME_MS = 1_000L
        private const val ICON_BOUNCE_SCALE = 1.10f
        private const val ICON_BOUNCE_DURATION_MS = 167 * 2
        private val ICON_BOUNCE_START_EASING = CubicBezierEasing(0.05f, 0f, 0f, 1f)
        private val ICON_BOUNCE_END_EASING = CubicBezierEasing(1f, 0f, 0.95f, 1f)
    }
}

/**
 * Applies AOSP SystemUI horizontal neighbor-push bounce to a fixed-size tile pill.
 * Place **after** fixed sizing (`fillMaxWidth().aspectRatio(CONTROL_ASPECT)`) so expansion occurs
 * purely horizontally without changing row height or shifting labels below.
 */
internal fun Modifier.quickControlBounceable(
    current: QuickControlBounceState,
    previous: QuickControlBounceState?,
    next: QuickControlBounceState?,
    interactionSource: InteractionSource
): Modifier = this then QuickControlBounceElement(current, previous, next, interactionSource)

private data class QuickControlBounceElement(
    val current: QuickControlBounceState,
    val previous: QuickControlBounceState?,
    val next: QuickControlBounceState?,
    val interactionSource: InteractionSource
) : ModifierNodeElement<QuickControlBounceNode>() {
    override fun create(): QuickControlBounceNode =
        QuickControlBounceNode(current, previous, next, interactionSource)

    override fun update(node: QuickControlBounceNode) {
        node.update(current, previous, next, interactionSource)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "quickControlBounceable"
    }
}

private class QuickControlBounceNode(
    private var current: QuickControlBounceState,
    private var previous: QuickControlBounceState?,
    private var next: QuickControlBounceState?,
    private var interactionSource: InteractionSource
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {

    private var pressJob: Job? = null

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        pressJob?.cancel()
        pressJob = null
    }

    fun update(
        newCurrent: QuickControlBounceState,
        newPrevious: QuickControlBounceState?,
        newNext: QuickControlBounceState?,
        newSource: InteractionSource
    ) {
        val sourceOrStateChanged = interactionSource !== newSource || current !== newCurrent
        current = newCurrent
        previous = newPrevious
        next = newNext
        interactionSource = newSource
        if (sourceOrStateChanged && isAttached) {
            startCollecting()
        }
    }

    private fun startCollecting() {
        pressJob?.cancel()
        val source = interactionSource
        val state = current
        pressJob = coroutineScope.launch {
            val activePresses = mutableListOf<PressInteraction.Press>()
            source.interactions
                .map { interaction ->
                    when (interaction) {
                        is PressInteraction.Press -> activePresses.add(interaction)
                        is PressInteraction.Release -> activePresses.remove(interaction.press)
                        is PressInteraction.Cancel -> activePresses.remove(interaction.press)
                        else -> Unit
                    }
                    activePresses.isNotEmpty()
                }
                .distinctUntilChanged()
                .collectLatest { pressed ->
                    val animationsOn = !isRobolectricTest &&
                        isAnimationsEnabledNow(currentValueOf(LocalContext).contentResolver)
                    if (!animationsOn) return@collectLatest
                    if (pressed) {
                        launch { state.animateExpansion() }
                    } else {
                        state.animateToRest()
                    }
                }
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val idleWidth = constraints.maxWidth
        if (!constraints.hasFixedWidth || idleWidth <= 0) {
            val placeable = measurable.measure(constraints)
            return layout(placeable.width, placeable.height) { placeable.placeRelative(0, 0) }
        }
        val selfPx = current.bounce.toPx()
        val sizePrevious = if (previous != null) selfPx - previous!!.bounce.toPx() else 0f
        val sizeNext = if (next != null) selfPx - next!!.bounce.toPx() else 0f
        val animatedWidth = (idleWidth + sizePrevious + sizeNext).roundToInt().coerceAtLeast(1)
        val animatedConstraints = constraints.copy(minWidth = animatedWidth, maxWidth = animatedWidth)
        val placeable = measurable.measure(animatedConstraints)
        return layout(idleWidth, placeable.height) {
            placeable.placeRelative(-sizePrevious.roundToInt(), 0)
        }
    }
}

/**
 * Renders a native Android [AnimatedVectorDrawable] for a Quick Control icon directly on Android's
 * RenderThread (zero UI-thread per-frame recomposition, full support for AOSP `<clip-path>` morphs
 * and overshoot interpolators).
 *
 * - On initial mount, snaps straight to the resting ON/OFF end frame (never plays startup noise).
 * - Whenever [isOn] flips (or [replayTick] increments for stateless controls like Hotspot), plays
 *   the full AOSP transition animation at 120 Hz.
 * - Live [tint] updates re-tint in place without restarting or interrupting the running AVD.
 */
@Composable
internal fun AnimatedQsControlIcon(
    icon: AnimatedQsIcon,
    isOn: Boolean,
    stateLoaded: Boolean,
    tint: Color,
    animate: Boolean,
    replayTick: Int,
    scale: () -> Float,
    modifier: Modifier = Modifier
) {
    val tintArgb = tint.toArgb()
    val effectiveOn = if (icon.defaultToOnGlyph) true else isOn
    val targetRes = if (effectiveOn) icon.onRes else icon.offRes

    AndroidView(
        factory = { ctx ->
            ImageView(ctx).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        },
        update = { view ->
            val prev = view.tag as? AvdViewState
            val resChanged = prev == null || prev.resId != targetRes
            val replayed = prev != null && prev.replayTick != replayTick && icon.defaultToOnGlyph
            if (resChanged || replayed) {
                val drawable = ContextCompat.getDrawable(view.context, targetRes)?.mutate()
                view.setImageDrawable(drawable)
                view.imageTintList = ColorStateList.valueOf(tintArgb)
                if (drawable is AnimatedVectorDrawable) {
                    val shouldPlay = (prev != null && prev.settled) && animate && !isRobolectricTest
                    drawable.start()
                    if (!shouldPlay) {
                        drawable.stop()
                    }
                }
                view.tag = AvdViewState(targetRes, replayTick, settled = stateLoaded)
            } else {
                view.imageTintList = ColorStateList.valueOf(tintArgb)
                if (!prev.settled && stateLoaded) {
                    view.tag = prev.copy(settled = true)
                }
            }
        },
        modifier = modifier
            .size(28.dp)
            .graphicsLayer {
                val s = scale()
                scaleX = s
                scaleY = s
            }
    )
}

private data class AvdViewState(
    val resId: Int,
    val replayTick: Int,
    val settled: Boolean
)
