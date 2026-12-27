package com.pixel.intelligentsearch.feature.search

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.util.lerp

/*
 * Search growing out of the home screen's search bar and back into it, by NG Designs.
 *
 * The tap says where the bar is. The panel's outline starts as the bar's, the search field travels from the bar to its
 * place, and the results come in once there is room for them. Everything follows the one progress the overlay opens and
 * closes with, so Back, a swipe down and a tap outside all run it backward. Opened from anywhere else, or with the
 * window resized since, the overlay fades in as it always has.
 */

/** The tapped search bar: where it is on the screen and how round it is, in pixels. */
data class BarOrigin(val bounds: Rect, val radius: Float) {
    companion object {
        /** On the bar's tap: its outline in dp, its corner radius in dp, and 1 when the circle button stands beside the pill. */
        const val EXTRA_BAR_SHAPE = "com.pixel.intelligentsearch.extra.BAR_SHAPE"

        /** The launcher gives the tapped pill's place; the outline and the circle button around it make up the bar. */
        fun from(intent: Intent?, density: Float, rtl: Boolean): BarOrigin? {
            val pill = intent?.sourceBounds?.takeIf { it.width() > 0 && it.height() > 0 } ?: return null
            val shape = runCatching { intent.getIntArrayExtra(EXTRA_BAR_SHAPE) }.getOrNull()?.takeIf { it.size == 3 } ?: return null
            val outline = shape[0].coerceIn(0, 32) * density
            val circle = if (shape[2] == 1) CIRCLE_ROOM_DP * density else 0f
            return BarOrigin(
                Rect(
                    left = pill.left - outline - if (rtl) circle else 0f,
                    top = pill.top - outline,
                    right = pill.right + outline + if (rtl) 0f else circle,
                    bottom = pill.bottom + outline
                ),
                radius = shape[1].coerceIn(0, 64) * density
            )
        }

        /** The circle button and the space before it. */
        private const val CIRCLE_ROOM_DP = 56f
    }
}

/** Where the overlay is between the bar ([origin]) and open, at [progress]. */
@Stable
internal class BarGrowth(
    private val origin: BarOrigin?,
    private val openedIn: IntSize,
    private val progress: Animatable<Float, AnimationVector1D>
) {
    /** The window's size now; the bar isn't where it was once it changes. */
    var window by mutableStateOf(openedIn)

    /** Where the panel and the search field are laid out, in the window. */
    private var panel by mutableStateOf(Rect.Zero)
    private var field by mutableStateOf(Rect.Zero)

    /** Whether the overlay opens and closes from the bar. */
    val active: Boolean get() = origin != null && window == openedIn

    private fun growing(): Boolean = active && progress.value != 1f && !panel.isEmpty

    /** The panel's outline now, in its own space; null when it is simply open, or not growing at all. */
    fun shell(density: Density): RoundRect? {
        if (!growing()) return null
        val from = origin!!.bounds.translate(-panel.topLeft)
        val p = progress.value
        val radius = lerp(origin.radius, with(density) { 24.dp.toPx() }, p.coerceIn(0f, 1f))
        return RoundRect(
            left = lerp(from.left, 0f, p),
            top = lerp(from.top, 0f, p),
            right = lerp(from.right, panel.width, p),
            bottom = lerp(from.bottom, panel.height, p),
            cornerRadius = CornerRadius(radius, radius)
        )
    }

    /** The panel is there almost at once: what grows is its outline. */
    fun panelAlpha(): Float = (progress.value * 5f).coerceIn(0f, 1f)

    fun Modifier.panelPlace(): Modifier = if (origin == null) this else onGloballyPositioned { panel = it.placeInRoot() }

    /**
     * One of the panel's parts coming in with the overlay and leaving with it: it starts at [after] of the way and slides
     * [slide] pixels into place. [exiting] while the panel leaves in one piece, when its parts stay as they are.
     */
    fun Modifier.part(after: Float, slide: Float, exiting: Boolean, resizes: Boolean = false): Modifier = graphicsLayer {
        val p = if (exiting) 1f else progress.value.coerceIn(0f, 1f)
        val grown = growing()
        // Out of the bar, a part waits until the panel has room for it, then rises into place.
        val from = if (grown) GROWN_PARTS_AFTER else after
        val a = ((p - from) / (1f - from)).coerceIn(0f, 1f)
        alpha = a
        translationY = (1f - a) * if (grown) GROWN_PARTS_SLIDE.toPx() else slide
        // A part whose height follows the keyboard would take a new offscreen buffer on every frame of it.
        if (resizes) compositingStrategy = CompositingStrategy.ModulateAlpha
    }

    /** The search field: it travels from the bar to its place, or fades and slides [slide] pixels as the parts do. */
    fun Modifier.field(slide: Float, exiting: Boolean): Modifier {
        val placed = if (origin == null) this else onGloballyPositioned { field = it.placeInRoot() }
        return placed.graphicsLayer {
            val p = if (exiting) 1f else progress.value
            if (growing() && !field.isEmpty) {
                val from = origin!!.bounds
                val scale = lerp((from.width / field.width).coerceIn(0.8f, 1.15f), 1f, p)
                scaleX = scale
                scaleY = scale
                translationX = lerp(from.center.x - field.center.x, 0f, p)
                translationY = lerp(from.center.y - field.center.y, 0f, p)
                alpha = panelAlpha()
            } else {
                val a = p.coerceIn(0f, 1f)
                alpha = a
                translationY = (1f - a) * slide
            }
        }
    }

    private fun LayoutCoordinates.placeInRoot() = Rect(positionInRoot(), size.toSize())

    private companion object {
        const val GROWN_PARTS_AFTER = 0.45f
        val GROWN_PARTS_SLIDE = 18.dp
    }
}

/** An outline anywhere in its layer, for the panel while it grows. */
internal data class PlacedOutline(private val outline: RoundRect) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline = Outline.Rounded(outline)
}
