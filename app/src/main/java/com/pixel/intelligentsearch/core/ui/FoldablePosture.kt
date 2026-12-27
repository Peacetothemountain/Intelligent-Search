package com.pixel.intelligentsearch.core.ui

import android.app.Activity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.pixel.intelligentsearch.core.util.findActivity
import kotlinx.coroutines.CancellationException

/*
 * Real-time foldable hinge and posture detection for Intelligent Search by NG Designs.
 *
 * Bridges Jetpack WindowManager (`WindowInfoTracker.windowLayoutInfo`) with live Compose
 * `LocalWindowInfo` dimensions so every screen responds smoothly across flat unfolded inner
 * displays, half-open Book mode (vertical hinge), half-open Tabletop mode (horizontal hinge),
 * and live fold/unfold transitions without Activity recreation or stale geometry.
 */

/** Physical hinge orientation inside the current window, if any. */
enum class HingeOrientation {
    NONE,
    VERTICAL,
    HORIZONTAL
}

/** Window-local hinge rectangle in density-independent pixels. */
@Immutable
data class HingeBoundsDp(
    val left: Dp,
    val top: Dp,
    val right: Dp,
    val bottom: Dp
) {
    val width: Dp get() = (right - left).coerceAtLeast(0.dp)
    val height: Dp get() = (bottom - top).coerceAtLeast(0.dp)
    val centerX: Dp get() = (left + right) / 2f
    val centerY: Dp get() = (top + bottom) / 2f
}

/** Exact left/right pane dimensions aligned cleanly around a vertical hinge or wide screen split. */
@Immutable
data class VerticalPaneSplit(
    val leftWidth: Dp,
    val gapWidth: Dp,
    val rightWidth: Dp,
    val alignedToHinge: Boolean
)

/** Exact top/bottom pane heights aligned cleanly around a horizontal tabletop hinge. */
@Immutable
data class HorizontalPaneSplit(
    val topHeight: Dp,
    val gapHeight: Dp,
    val bottomHeight: Dp
)

/**
 * Snapshot of the active window's foldable geometry and posture.
 *
 * Pure value type so callers can compute hinge-safe splits deterministically in both live UI
 * and unit tests without depending on WindowManager mocks.
 */
@Immutable
data class FoldablePosture(
    val windowWidthDp: Dp = 0.dp,
    val windowHeightDp: Dp = 0.dp,
    val hingeOrientation: HingeOrientation = HingeOrientation.NONE,
    val isHalfOpened: Boolean = false,
    val isSeparating: Boolean = false,
    val hingeBoundsDp: HingeBoundsDp? = null
) {
    /** True whenever a physical vertical fold/crease runs through the current window (flat or half-open). */
    val hasVerticalHinge: Boolean
        get() = hingeOrientation == HingeOrientation.VERTICAL && hingeBoundsDp != null

    /** True whenever a physical horizontal fold/crease runs through the current window (flat or half-open). */
    val hasHorizontalHinge: Boolean
        get() = hingeOrientation == HingeOrientation.HORIZONTAL && hingeBoundsDp != null

    /** Half-open vertical hinge (book posture, e.g. Pixel Fold at ~90° upright). */
    val isBookPosture: Boolean
        get() = hasVerticalHinge && isHalfOpened

    /** Half-open horizontal hinge (tabletop/flex posture, e.g. Pixel Fold rotated 90° on a desk). */
    val isTabletopPosture: Boolean
        get() = hasHorizontalHinge && isHalfOpened

    /** True on unfolded inner foldable displays and medium+ screens where single-column cards stretch too wide. */
    val isWideScreen: Boolean
        get() = windowWidthDp >= FOLDABLE_TWO_PANE_MIN_WIDTH_DP

    /**
     * Computes clean left/right pane widths inside a container of [containerWidthDp] that starts at
     * [containerStartOffsetDp] from the window's left edge.
     *
     * When a physical vertical hinge sits inside the container and leaves at least [minLeftDp] and
     * [minRightDp] on its two sides, the gap (`>= minGapDp`, `>= hingeWidth`) is centered dead-on
     * the physical crease so ZERO text, cards, dials, or controls straddle the fold.
     *
     * When no vertical hinge is present, returns a balanced [fallbackLeftFraction] split if
     * [allowWithoutHinge] is true and both sides satisfy their minimum widths; otherwise null.
     */
    fun verticalSplit(
        containerWidthDp: Dp = windowWidthDp,
        containerStartOffsetDp: Dp = 0.dp,
        minGapDp: Dp = 16.dp,
        minLeftDp: Dp = 260.dp,
        minRightDp: Dp = 260.dp,
        fallbackLeftFraction: Float = 0.5f,
        allowWithoutHinge: Boolean = true
    ): VerticalPaneSplit? {
        if (containerWidthDp <= 0.dp) return null
        val hinge = hingeBoundsDp
        if (hasVerticalHinge && hinge != null) {
            val localCenter = hinge.centerX - containerStartOffsetDp
            if (localCenter in 0.dp..containerWidthDp) {
                val gap = maxOf(hinge.width + 12.dp, minGapDp)
                val halfGap = gap / 2f
                val leftW = (localCenter - halfGap).coerceAtLeast(0.dp)
                val rightW = (containerWidthDp - localCenter - halfGap).coerceAtLeast(0.dp)
                return if (leftW >= minLeftDp && rightW >= minRightDp) {
                    VerticalPaneSplit(
                        leftWidth = leftW,
                        gapWidth = gap,
                        rightWidth = rightW,
                        alignedToHinge = true
                    )
                } else {
                    // Never fall through to an unaligned split that would straddle a physical vertical hinge.
                    null
                }
            }
        }
        if (!allowWithoutHinge) return null
        val available = containerWidthDp - minGapDp
        if (available < minLeftDp + minRightDp) return null
        val leftW = (available * fallbackLeftFraction).coerceIn(minLeftDp, available - minRightDp)
        val rightW = (available - leftW).coerceAtLeast(minRightDp)
        return VerticalPaneSplit(
            leftWidth = leftW,
            gapWidth = minGapDp,
            rightWidth = rightW,
            alignedToHinge = false
        )
    }

    /**
     * Computes top/bottom pane heights inside a container of [containerHeightDp] (starting at
     * [containerTopOffsetDp] from the window's top edge) when in half-open Tabletop posture.
     * Returns null when not in Tabletop posture or when either pane would be crushed below its min.
     */
    fun tabletopSplit(
        containerHeightDp: Dp = windowHeightDp,
        containerTopOffsetDp: Dp = 0.dp,
        minGapDp: Dp = 16.dp,
        minTopDp: Dp = 180.dp,
        minBottomDp: Dp = 180.dp
    ): HorizontalPaneSplit? {
        val hinge = hingeBoundsDp ?: return null
        if (!isTabletopPosture || containerHeightDp <= 0.dp) return null
        val localCenter = hinge.centerY - containerTopOffsetDp
        val gap = maxOf(hinge.height + 12.dp, minGapDp)
        val halfGap = gap / 2f
        val topH = (localCenter - halfGap).coerceAtLeast(0.dp)
        val bottomH = (containerHeightDp - localCenter - halfGap).coerceAtLeast(0.dp)
        if (topH < minTopDp || bottomH < minBottomDp) return null
        return HorizontalPaneSplit(
            topHeight = topH,
            gapHeight = gap,
            bottomHeight = bottomH
        )
    }

    companion object {
        /** Threshold above which unfolded foldables switch to two-pane or bounded reading measures. */
        val FOLDABLE_TWO_PANE_MIN_WIDTH_DP: Dp = 700.dp

        /** Clean single-column reading measure on wide/unfolded displays (never affects phone widths <= 600dp). */
        val READING_MAX_WIDTH_DP: Dp = 680.dp

        val None = FoldablePosture()
    }
}

/** Current window's foldable posture; defaults to [FoldablePosture.None] in headless/unit tests. */
val LocalFoldablePosture = compositionLocalOf { FoldablePosture.None }

/**
 * Observes Jetpack WindowManager's [WindowLayoutInfo] for the hosting [Activity] and provides a
 * live [FoldablePosture] via [LocalFoldablePosture] that updates immediately on fold, unfold,
 * rotation, half-open hinge transitions, and multi-window resizing.
 */
@Composable
fun ProvideFoldablePosture(content: @Composable () -> Unit) {
    val context = LocalContext.current
    val activity = remember(context) { context.findActivity() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize

    var layoutInfo by remember(activity) { mutableStateOf<WindowLayoutInfo?>(null) }

    LaunchedEffect(activity, lifecycleOwner) {
        val act = activity ?: return@LaunchedEffect
        val tracker = runCatching { WindowInfoTracker.getOrCreate(act) }.getOrNull() ?: return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            try {
                tracker.windowLayoutInfo(act).collect { info ->
                    layoutInfo = info
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Non-fatal fallback on ROMs whose WindowExtensions implementation misbehaves.
            }
        }
    }

    val widthDp = with(density) { containerSize.width.toDp() }
    val heightDp = with(density) { containerSize.height.toDp() }
    val feature = remember(layoutInfo) {
        layoutInfo?.displayFeatures?.filterIsInstance<FoldingFeature>()?.firstOrNull()
    }
    val posture = remember(widthDp, heightDp, feature, density) {
        if (feature == null) {
            FoldablePosture(
                windowWidthDp = widthDp,
                windowHeightDp = heightDp
            )
        } else {
            val bounds = feature.bounds
            val hingeDp = with(density) {
                HingeBoundsDp(
                    left = bounds.left.toDp().coerceIn(0.dp, widthDp.coerceAtLeast(0.dp)),
                    top = bounds.top.toDp().coerceIn(0.dp, heightDp.coerceAtLeast(0.dp)),
                    right = bounds.right.toDp().coerceIn(0.dp, widthDp.coerceAtLeast(0.dp)),
                    bottom = bounds.bottom.toDp().coerceIn(0.dp, heightDp.coerceAtLeast(0.dp))
                )
            }
            val orientation = when (feature.orientation) {
                FoldingFeature.Orientation.VERTICAL -> HingeOrientation.VERTICAL
                FoldingFeature.Orientation.HORIZONTAL -> HingeOrientation.HORIZONTAL
                else -> HingeOrientation.NONE
            }
            FoldablePosture(
                windowWidthDp = widthDp,
                windowHeightDp = heightDp,
                hingeOrientation = orientation,
                isHalfOpened = feature.state == FoldingFeature.State.HALF_OPENED,
                isSeparating = feature.isSeparating,
                hingeBoundsDp = hingeDp
            )
        }
    }

    CompositionLocalProvider(LocalFoldablePosture provides posture) {
        content()
    }
}

/**
 * Resolves the effective [FoldablePosture] even inside isolated Compose tests that do not wrap
 * content in [ProvideFoldablePosture], filling in live [LocalWindowInfo] dimensions when missing.
 */
@Composable
fun rememberEffectiveFoldablePosture(): FoldablePosture {
    val provided = LocalFoldablePosture.current
    val density = LocalDensity.current
    val containerSize = LocalWindowInfo.current.containerSize
    if (provided.windowWidthDp > 0.dp && provided.windowHeightDp > 0.dp) {
        return provided
    }
    val widthDp = with(density) { containerSize.width.toDp() }
    val heightDp = with(density) { containerSize.height.toDp() }
    return remember(provided, widthDp, heightDp) {
        provided.copy(windowWidthDp = widthDp, windowHeightDp = heightDp)
    }
}

/**
 * Centers single-column reading/settings content inside [maxWidth] on unfolded foldables and
 * tablets while remaining a zero-overhead full-width pass-through on phones (`width <= maxWidth`).
 */
@Composable
fun FoldableCenteredPane(
    modifier: Modifier = Modifier,
    maxWidth: Dp = FoldablePosture.READING_MAX_WIDTH_DP,
    content: @Composable BoxScope.() -> Unit
) {
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.TopCenter
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = maxWidth)
                .fillMaxWidth(),
            content = content
        )
    }
}

/**
 * Renders two side-by-side panes aligned cleanly to [split] (keeping the physical vertical fold
 * crease completely clear of content).
 */
@Composable
fun FoldableTwoPaneRow(
    split: VerticalPaneSplit,
    modifier: Modifier = Modifier,
    left: @Composable BoxScope.() -> Unit,
    right: @Composable BoxScope.() -> Unit
) {
    Row(modifier = modifier.fillMaxWidth()) {
        Box(modifier = Modifier.width(split.leftWidth), content = left)
        Spacer(modifier = Modifier.width(split.gapWidth))
        Box(modifier = Modifier.width(split.rightWidth), content = right)
    }
}
