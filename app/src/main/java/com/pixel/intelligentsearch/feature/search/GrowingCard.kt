package com.pixel.intelligentsearch.feature.search

import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import com.pixel.intelligentsearch.core.ui.LocalFoldablePosture
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.dismiss
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where a result row is, read when it is tapped so its card can grow out of it. */
internal class ResultPlace {
    private var coordinates: LayoutCoordinates? = null

    private var last: Rect? = null

    /** The row's part on screen now: it moves as the keyboard leaves. Once it has gone, where it last was. */
    fun bounds(): Rect? {
        coordinates?.takeIf { it.isAttached }?.boundsInRoot()?.takeUnless { it.isEmpty }?.let { last = it }
        return last
    }

    val modifier: Modifier = Modifier.onGloballyPositioned { coordinates = it }
}

/** What a [GrowingCard]'s content fades in with, and how it closes the card. */
internal class GrowingCardScope(private val progress: () -> Float, val close: () -> Unit) {
    /** What the row it grew from doesn't show: it comes in once the card has room for it. */
    fun Modifier.arrives(): Modifier = graphicsLayer {
        alpha = ((progress() - 0.3f) / 0.6f).coerceIn(0f, 1f)
        // Its height changes as the preview loads: no new offscreen buffer for each.
        compositingStrategy = CompositingStrategy.ModulateAlpha
    }
}

/**
 * A card over the search that grows out of the result it belongs to ([from]) and back into it, by NG Designs. Back, a
 * pull down, a tap beside it and its own close button all run the same motion backward. With no result to come from it
 * rises from the bottom.
 *
 * It is drawn in the search's own window, so it can start exactly on the row; the caller hides what is beneath from
 * accessibility services while it is up.
 */
@Composable
internal fun GrowingCard(
    from: ResultPlace?,
    title: String,
    color: Color,
    onClosed: () -> Unit,
    maxWidth: Dp = 640.dp,
    content: @Composable ColumnScope.(GrowingCardScope) -> Unit
) {
    val scope = rememberCoroutineScope()
    val progress = remember { Animatable(0f) }
    val currentOnClosed by rememberUpdatedState(onClosed)
    var place by remember { mutableStateOf(Rect.Zero) }
    val closing = remember { arrayOfNulls<Job>(1) }
    val snapTargets = remember { Channel<Float>(Channel.CONFLATED) }
    val dragProgress = remember { floatArrayOf(-1f) }

    LaunchedEffect(snapTargets) {
        for (target in snapTargets) {
            if (closing[0]?.isActive != true && dragProgress[0] >= 0f) {
                try {
                    progress.snapTo(target)
                } catch (_: CancellationException) {
                    // MutatorMutex can interrupt snapTo when settle() or predictive back takes over; keep listening.
                    currentCoroutineContext().ensureActive()
                }
            }
        }
    }

    fun settle(open: Boolean, velocity: Float = 0f) {
        if (closing[0]?.isActive == true) return
        dragProgress[0] = -1f
        snapTargets.tryReceive()
        val spec = if (open) {
            ExpressiveMotionTokens.Spatial.ExpressiveDefault<Float>()
        } else {
            ExpressiveMotionTokens.criticallyDampedSpring()
        }
        val job = scope.launch {
            progress.animateTo(if (open) 1f else 0f, spec, velocity)
            if (!open) currentOnClosed()
        }
        if (!open) closing[0] = job
    }
    val card = remember { GrowingCardScope({ progress.value }, close = { settle(open = false) }) }
    LaunchedEffect(Unit) { settle(open = true) }

    PredictiveBackHandler { events ->
        try {
            dragProgress[0] = -1f
            snapTargets.tryReceive()
            events.collect { progress.snapTo(1f - it.progress * BACK_REACH) }
            settle(open = false)
        } catch (e: CancellationException) {
            withContext(NonCancellable) { settle(open = true) }
            throw e
        }
    }

    // Pulled down: the finger takes the card back toward its row, and letting go decides.
    fun pull(by: Float): Float {
        if (place.height <= 0f || closing[0]?.isActive == true) return 0f
        val before = if (dragProgress[0] >= 0f) dragProgress[0] else progress.value
        val after = (before - by / place.height).coerceIn(0f, 1f)
        if (after == before) return 0f
        dragProgress[0] = after
        snapTargets.trySend(after)
        return (before - after) * place.height
    }
    fun release(velocity: Float) {
        val current = if (dragProgress[0] >= 0f) dragProgress[0] else progress.value
        val open = when {
            velocity > FLING_PX_PER_S -> false
            velocity < -FLING_PX_PER_S -> true
            else -> current > KEEPS_OPEN_ABOVE
        }
        settle(open, if (place.height > 0f) -velocity / place.height else 0f)
    }
    val scrolls = remember {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                val p = if (dragProgress[0] >= 0f) dragProgress[0] else progress.value
                return if (available.y < 0f && p < 1f && source == NestedScrollSource.UserInput) Offset(0f, pull(available.y)) else Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset =
                if (available.y > 0f && source == NestedScrollSource.UserInput) Offset(0f, pull(available.y)) else Offset.Zero

            override suspend fun onPreFling(available: Velocity): Velocity {
                val dragging = dragProgress[0] >= 0f
                val p = if (dragging) dragProgress[0] else progress.value
                if (p >= 1f) {
                    dragProgress[0] = -1f
                    snapTargets.tryReceive()
                    if (closing[0]?.isActive != true && progress.value < 1f) {
                        try {
                            progress.snapTo(1f)
                        } catch (_: CancellationException) {
                            currentCoroutineContext().ensureActive()
                        }
                    }
                    return Velocity.Zero
                }
                if (!dragging && progress.isRunning) return Velocity.Zero
                release(available.y)
                return available
            }
        }
    }

    val scrim = MaterialTheme.colorScheme.scrim
    val posture = LocalFoldablePosture.current
    val tabletopBottomHeight = posture.tabletopSplit()?.bottomHeight
    val navBottomPadding = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val availableTabletopBottom = tabletopBottomHeight?.let { (it - navBottomPadding).coerceAtLeast(0.dp) }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .drawBehind { drawRect(scrim, alpha = 0.32f * progress.value.coerceIn(0f, 1f)) }
                .pointerInput(Unit) { detectTapGestures { card.close() } }
        )
        Column(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.statusBars).union(WindowInsets.displayCutout))
                .then(
                    if (availableTabletopBottom != null && availableTabletopBottom >= 180.dp) {
                        Modifier.heightIn(max = (availableTabletopBottom - 16.dp).coerceAtLeast(160.dp))
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 6.dp, vertical = 8.dp)
                .widthIn(max = maxWidth)
                .fillMaxWidth()
                .onGloballyPositioned { place = Rect(it.positionInRoot(), it.size.toSize()) }
                .graphicsLayer {
                    val p = progress.value
                    val origin = from?.bounds()
                    val row = origin ?: place.translate(0f, place.height + 48.dp.toPx())
                    val radius = lerp((if (origin != null) 24.dp else 30.dp).toPx(), 30.dp.toPx(), p.coerceIn(0f, 1f))
                    translationX = lerp(row.left - place.left, 0f, p)
                    translationY = lerp(row.top - place.top, 0f, p)
                    shape = PlacedOutline(
                        RoundRect(0f, 0f, lerp(row.width, size.width, p), lerp(row.height, size.height, p), CornerRadius(radius, radius))
                    )
                    clip = true
                    // It takes the row's place as it leaves it, and gives it back as it returns.
                    alpha = if (origin != null) (p * 6f).coerceIn(0f, 1f) else 1f
                }
                .background(color)
                .draggable(rememberDraggableState { pull(it) }, Orientation.Vertical, onDragStopped = { release(it) })
                .nestedScroll(scrolls)
                // A tap on the card itself stays on it.
                .pointerInput(Unit) { detectTapGestures {} }
                .semantics {
                    paneTitle = title
                    isTraversalGroup = true
                    dismiss { card.close(); true }
                }
        ) {
            content(card)
        }
    }
}

private const val BACK_REACH = 0.45f
private const val KEEPS_OPEN_ABOVE = 0.72f
private const val FLING_PX_PER_S = 2200f
