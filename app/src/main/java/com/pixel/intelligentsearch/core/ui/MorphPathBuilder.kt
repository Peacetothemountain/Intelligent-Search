package com.pixel.intelligentsearch.core.ui

import android.graphics.Path
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.MutableCubic

/**
 * Populates a reused [Path] from a [Morph] via [Morph.forEachCubic] with a single reused [MutableCubic],
 * avoiding the per-frame `ArrayList<Cubic>` + `Cubic` heap allocations of `Morph.toPath()` (NG Designs).
 */
internal class MorphPathBuilder : (MutableCubic) -> Unit {
    private val cubic = MutableCubic()
    private var path: Path? = null
    private var first = true

    fun build(morph: Morph, progress: Float, into: Path) {
        into.rewind()
        path = into
        first = true
        morph.forEachCubic(progress, cubic, this)
        into.close()
        path = null
    }

    override fun invoke(c: MutableCubic) {
        val p = path ?: return
        if (first) {
            p.moveTo(c.anchor0X, c.anchor0Y)
            first = false
        }
        p.cubicTo(c.control0X, c.control0Y, c.control1X, c.control1Y, c.anchor1X, c.anchor1Y)
    }
}
