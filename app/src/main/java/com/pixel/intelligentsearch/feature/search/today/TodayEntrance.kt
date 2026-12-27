package com.pixel.intelligentsearch.feature.search.today

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import kotlinx.coroutines.delay

/**
 * Which of the page's parts have been built so far: above-the-fold parts compose together in a single initial batch
 * ([FIRST_WAVE]) so Discover never triggers a 14-frame full-page relayout cascade, and any remaining below-the-fold
 * parts compose together in one second wave on the next frame. With animations off or immediate `-1` overlay mode,
 * [all] parts are built immediately.
 */
@Stable
internal class PartsInTurn(all: Boolean) {
    var built by mutableIntStateOf(if (all) Int.MAX_VALUE else FIRST_WAVE)
        private set

    /** Number of deferred composition waves executed by [composeInTurn] (0 when [all] is true, 1 when batched). */
    internal var wavesRun: Int = 0
        private set

    fun revealAll() {
        built = Int.MAX_VALUE
    }

    suspend fun composeInTurn() {
        if (built == Int.MAX_VALUE) return
        withFrameNanos { }
        wavesRun++
        built = Int.MAX_VALUE
    }

    internal companion object {
        /** Above-the-fold batch composed together on frame 0 (greeting + access card + initial visible cards). */
        const val FIRST_WAVE = 6
    }
}

/**
 * Each part springs up into place as it comes into view (at once with animations off or in [immediate] `-1` overlay
 * entrance mode so the user never slides in a blank page).
 */
@Composable
internal fun Enter(index: Int, parts: PartsInTurn, immediate: Boolean = false, content: @Composable () -> Unit) {
    val animate by rememberAnimationsEnabled()
    val instant = !animate || immediate
    val shown = remember { Animatable(if (instant) 1f else 0f) }
    var seenAt by remember { mutableLongStateOf(0L) }
    val opened = remember { System.currentTimeMillis() }
    val built by remember(index, parts) { derivedStateOf { index < parts.built } }
    val late = remember(built) { if (built) System.currentTimeMillis() - opened else 0L }
    LaunchedEffect(seenAt, instant) {
        if (instant) {
            shown.snapTo(1f)
            return@LaunchedEffect
        }
        if (shown.value >= 1f || seenAt == 0L) return@LaunchedEffect
        if (seenAt - opened - late < 400) delay((80L + index * 70L - late).coerceAtLeast(0L))
        shown.animateTo(1f, arriveSpring())
    }
    if (!built) return
    val liftPx = with(LocalDensity.current) { 26.dp.toPx() }
    Box(
        propagateMinConstraints = true,
        modifier = Modifier
            .onFirstSeen { seenAt = System.currentTimeMillis() }
            .graphicsLayer {
                val p = shown.value
                alpha = (p * 3.3f).coerceIn(0f, 1f)
                translationY = (1f - p) * liftPx
                val s = 0.96f + 0.04f * p
                scaleX = s
                scaleY = s
            }
    ) { content() }
}

/** Which cards keep endless motion: the [lead] card at the top of the page, and the last one the user [touched]. */
@Stable
internal class CardMotion {
    var lead by mutableStateOf<String?>(null)
    var touched by mutableStateOf<String?>(null)
}

/** A card on the page: the lead card springs in, and the others are simply there and hold still until touched. */
@Composable
internal fun EnterCard(
    id: String,
    index: Int,
    motion: CardMotion,
    parts: PartsInTurn,
    immediate: Boolean,
    content: @Composable () -> Unit
) {
    val animate by rememberAnimationsEnabled()
    val built by remember(index, parts) { derivedStateOf { index < parts.built } }
    if (!built) return
    val leads = motion.lead == id
    val size = remember { Animatable(if (leads && animate && !immediate) LEAD_FROM else 1f) }
    LaunchedEffect(Unit) { size.animateTo(1f, spring(dampingRatio = 0.8f, stiffness = 380f)) }
    Box(
        propagateMinConstraints = true,
        modifier = Modifier
            .graphicsLayer {
                scaleX = size.value
                scaleY = size.value
            }
            .pointerInput(id, motion) {
                awaitPointerEventScope {
                    while (true) if (awaitPointerEvent(PointerEventPass.Initial).changes.any { it.pressed }) motion.touched = id
                }
            }
    ) {
        CompositionLocalProvider(LocalHoldsStill provides !(leads || motion.touched == id), content = content)
    }
}

private const val LEAD_FROM = 0.94f
