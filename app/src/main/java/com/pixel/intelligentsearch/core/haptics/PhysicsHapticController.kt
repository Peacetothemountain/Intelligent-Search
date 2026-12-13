package com.pixel.intelligentsearch.core.haptics

import android.view.View
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import kotlin.math.abs

/**
 * Controller for tactile detents during LazyList scrolling: one detent per item boundary crossed or long stretch
 * scrolled within an item.
 */
class ScrollDetentController(
    private val engine: TactileSonicEngine,
    private val view: View?,
    private val offsetThresholdPx: Int = 85
) {
    private var lastIndex = -1
    private var lastScrollOffset = 0

    fun sync(firstVisibleIndex: Int, firstVisibleOffset: Int) {
        lastIndex = firstVisibleIndex
        lastScrollOffset = firstVisibleOffset
    }

    fun onScrollUpdate(firstVisibleIndex: Int, firstVisibleOffset: Int) {
        if (lastIndex == -1) {
            lastIndex = firstVisibleIndex
            lastScrollOffset = firstVisibleOffset
            return
        }

        val deltaIndex = firstVisibleIndex - lastIndex
        val deltaOffset = firstVisibleOffset - lastScrollOffset

        if (deltaIndex != 0) {
            lastIndex = firstVisibleIndex
            lastScrollOffset = firstVisibleOffset
            engine.scrollDetent(view)
        } else if (abs(deltaOffset) >= offsetThresholdPx) {
            // Keep `lastScrollOffset` anchored until the accumulated scroll distance reaches the detent threshold.
            lastScrollOffset = firstVisibleOffset
            engine.scrollDetent(view)
        }
    }
}

/**
 * Packs `(inProgress, index, offset)` into a primitive [Long] so 120 Hz [snapshotFlow] updates avoid
 * per-frame [Triple] heap allocations.
 *
 * Layout: bit 63 = [inProgress], bits 32..62 = [index] (clamped non-negative 31-bit int),
 * bits 0..31 = [offset] (full signed 32-bit int).
 */
internal fun packScrollDetentState(inProgress: Boolean, index: Int, offset: Int): Long {
    val flagBits = if (inProgress) 1L shl 63 else 0L
    val indexBits = (index.coerceAtLeast(0).toLong() and 0x7FFF_FFFFL) shl 32
    val offsetBits = offset.toLong() and 0xFFFF_FFFFL
    return flagBits or indexBits or offsetBits
}

internal fun unpackScrollInProgress(packed: Long): Boolean = packed < 0L

internal fun unpackScrollIndex(packed: Long): Int = ((packed ushr 32) and 0x7FFF_FFFFL).toInt()

internal fun unpackScrollOffset(packed: Long): Int = packed.toInt()

/**
 * Attaches a haptic scroll detent observer to a LazyListState. The scroll position is watched from
 * an effect, never read during composition, so scrolling doesn't recompose the screen that calls this.
 */
@Composable
fun rememberScrollDetentController(
    lazyListState: LazyListState,
    engine: TactileSonicEngine = rememberTactileSonicEngine()
): ScrollDetentController {
    val view = LocalView.current
    val thresholdPx = with(LocalDensity.current) { 32.dp.roundToPx().coerceAtLeast(1) }
    val controller = remember(engine, view, thresholdPx) { ScrollDetentController(engine, view, thresholdPx) }

    LaunchedEffect(lazyListState, controller) {
        snapshotFlow {
            packScrollDetentState(
                inProgress = lazyListState.isScrollInProgress,
                index = lazyListState.firstVisibleItemIndex,
                offset = lazyListState.firstVisibleItemScrollOffset
            )
        }.collect { packed ->
            val index = unpackScrollIndex(packed)
            val offset = unpackScrollOffset(packed)
            if (unpackScrollInProgress(packed)) {
                controller.onScrollUpdate(index, offset)
            } else {
                controller.sync(index, offset)
            }
        }
    }

    return controller
}

