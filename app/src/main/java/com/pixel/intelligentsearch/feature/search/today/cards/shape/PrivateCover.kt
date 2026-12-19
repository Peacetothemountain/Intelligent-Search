package com.pixel.intelligentsearch.feature.search.today.cards.shape

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.hypot

/*
 * The Private cover: a card the user made private is covered completely by opaque stripes until it is tapped. Never a
 * blur, which would still leak shapes, colors and digits.
 *
 * NG Designs
 */

/**
 * Covers a card of [shape] with diagonal stripes, a lock, "Private" and "Tap to show", fully opaque. Lines that don't
 * fit the height step aside ("Tap to show" first, then the lock); the primary label always shows. When [editTitle] is
 * provided (Edit Mode only), shows the card's title alongside "Private" so multiple private cards stay distinguishable
 * while organizing; browsing leaves [editTitle] null so zero private info leaks.
 */
@Composable
internal fun PrivateCover(shape: Shape, modifier: Modifier, editTitle: String? = null) {
    val colors = rememberShapedColors()
    val typography = MaterialTheme.typography
    Box(
        modifier
            .clip(shape)
            .drawWithCache {
                val cover = colors.cover
                val line = colors.on.copy(alpha = 0.07f)
                val stripe = 2.dp.toPx()
                val gap = 8.dp.toPx()
                val reach = hypot(size.width, size.height)
                val cx = size.width / 2f
                val cy = size.height / 2f
                val top = cy - reach
                val bottom = cy + reach
                val stripes = Path().apply {
                    var x = cx - reach
                    val end = cx + reach
                    while (x < end) {
                        addRect(Rect(x, top, x + stripe, bottom))
                        x += gap
                    }
                }
                onDrawBehind {
                    drawRect(cover)
                    rotate(45f) {
                        drawPath(stripes, line)
                    }
                }
            }
            .clearAndSetSemantics { },
        contentAlignment = Alignment.Center
    ) {
        val primary = editTitle ?: "Private"
        val secondary = if (editTitle != null) "Private" else "Tap to show"
        Layout(
            modifier = Modifier.padding(horizontal = 14.dp),
            content = {
                Icon(Symbols.Filled.Lock, contentDescription = null, tint = colors.on, modifier = Modifier.size(22.dp))
                Text(primary, style = typography.bodyMedium.copy(fontSize = 13.sp), color = colors.on, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(secondary, style = typography.labelSmall, color = colors.sub, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        ) { measurables, constraints ->
            val loose = Constraints(maxWidth = constraints.maxWidth, maxHeight = constraints.maxHeight)
            val placeables = measurables.map { it.measure(loose) }
            val gap = 4.dp.roundToPx()
            // Primary label first, then the lock, then the subtitle, while they fit.
            val shown = BooleanArray(3)
            var height = placeables[1].height
            shown[1] = true
            for (i in intArrayOf(0, 2)) {
                val more = placeables[i].height + gap
                if (height + more <= constraints.maxHeight) {
                    shown[i] = true
                    height += more
                }
            }
            val width = placeables.filterIndexed { i, _ -> shown[i] }.maxOf { it.width }
            layout(width.coerceAtMost(constraints.maxWidth), height.coerceAtMost(constraints.maxHeight)) {
                var y = 0
                for (i in 0..2) {
                    if (!shown[i]) continue
                    val p = placeables[i]
                    p.place((width - p.width) / 2, y)
                    y += p.height + gap
                }
            }
        }
    }
}
