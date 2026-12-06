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
            Triple(
                lazyListState.isScrollInProgress,
                lazyListState.firstVisibleItemIndex,
                lazyListState.firstVisibleItemScrollOffset
            )
        }.collect { (inProgress, index, offset) ->
            if (inProgress) {
                controller.onScrollUpdate(index, offset)
            } else {
                controller.sync(index, offset)
            }
        }
    }

    return controller
}

