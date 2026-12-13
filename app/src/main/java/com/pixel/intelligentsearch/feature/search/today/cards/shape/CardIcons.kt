package com.pixel.intelligentsearch.feature.search.today.cards.shape

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.VectorGroup
import androidx.compose.ui.graphics.vector.VectorPath
import com.pixel.intelligentsearch.core.ui.symbols.Symbols

/*
 * Shaped-card icon shorthands backed by Material Symbols Rounded (`Symbols.*`), plus a viewport-aware
 * path extractor so cards can draw any `ImageVector` cleanly at arbitrary sizes.
 *
 * NG Designs
 */

/** The icons only the shaped cards reference directly. */
internal object CardIcons {
    val Bolt: ImageVector get() = Symbols.Filled.Bolt
    val Favorite: ImageVector get() = Symbols.Filled.Favorite
    val TaskAlt: ImageVector get() = Symbols.Filled.TaskAlt
    val HideSource: ImageVector get() = Symbols.Filled.HideSource
    val Work: ImageVector get() = Symbols.Filled.Work
}

/** Icons as paths on their viewport, built once per icon (honoring group translations such as 960-unit Symbols). */
internal object IconPaths {
    private val cache = HashMap<ImageVector, Path>()

    /** [vector]'s paths joined into one on its viewport, accumulating group translation offsets. */
    fun of(vector: ImageVector): Path = synchronized(cache) {
        cache.getOrPut(vector) {
            val out = Path()
            fun walk(group: VectorGroup, tx: Float, ty: Float) {
                val nx = tx + group.translationX
                val ny = ty + group.translationY
                for (node in group) {
                    when (node) {
                        is VectorGroup -> walk(node, nx, ny)
                        is VectorPath -> {
                            val p = PathParser().addPathNodes(node.pathData).toPath()
                            if (node.pathFillType == PathFillType.EvenOdd) out.fillType = PathFillType.EvenOdd
                            out.addPath(p, Offset(nx, ny))
                        }
                    }
                }
            }
            walk(vector.root, 0f, 0f)
            out
        }
    }
}
