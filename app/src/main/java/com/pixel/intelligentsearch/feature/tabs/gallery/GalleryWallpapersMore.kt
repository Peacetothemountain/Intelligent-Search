package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.core.graphics.withSave
import androidx.core.graphics.withSkew
import androidx.core.graphics.withRotation
import androidx.core.graphics.withTranslation
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.PathParser
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tan

/*
 * The wallpapers of the twenty-four looks that came with the swatch fan, drawn on the phone like the others. Each is
 * the approved vector scene (work/wall/wall.mjs) drawn in the 448 x 997 frame it was composed in, scaled to the screen,
 * with the same seeded randomness, gradients, drop shadows and blurs, so the phone draws what the mockup renders.
 */

/** A drawing surface in the scenes' own 448 x 997 frame, with what the scenes are built from. */
private class Svg(val canvas: Canvas) {
    class Stop(val o: Float, val color: Int, val a: Float = 1f)
    sealed class Fill
    class Solid(val color: Int, val a: Float = 1f) : Fill()
    class Lin(val stops: Array<out Stop>, val x1: Float, val y1: Float, val x2: Float, val y2: Float) : Fill()
    class Rad(val stops: Array<out Stop>, val cx: Float, val cy: Float, val r: Float) : Fill()
    class Shadow(val dy: Float, val sigma: Float, val op: Float, val color: Int)

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val scratchBox = RectF()
    private val scratchMatrix = Matrix()

    private fun withAlpha(rgb: Int, a: Float) = (rgb and 0xFFFFFF) or ((a.coerceIn(0f, 1f) * 255f + 0.5f).toInt() shl 24)

    /** An SVG gradient laid over the shape's own box (objectBoundingBox units), as the scenes use them. */
    private fun shader(f: Fill, box: RectF): Shader? {
        val colors: IntArray
        val pos: FloatArray
        val sh: Shader = when (f) {
            is Solid -> return null
            is Lin -> {
                colors = IntArray(f.stops.size) { withAlpha(f.stops[it].color, f.stops[it].a) }
                pos = FloatArray(f.stops.size) { f.stops[it].o }
                LinearGradient(f.x1, f.y1, f.x2, f.y2, colors, pos, Shader.TileMode.CLAMP)
            }
            is Rad -> {
                colors = IntArray(f.stops.size) { withAlpha(f.stops[it].color, f.stops[it].a) }
                pos = FloatArray(f.stops.size) { f.stops[it].o }
                RadialGradient(f.cx, f.cy, f.r, colors, pos, Shader.TileMode.CLAMP)
            }
        }
        scratchMatrix.setScale(max(box.width(), 0.001f), max(box.height(), 0.001f))
        scratchMatrix.postTranslate(box.left, box.top)
        sh.setLocalMatrix(scratchMatrix)
        return sh
    }

    /** Android's blur radius for an SVG standard deviation [sigma]. */
    private fun radius(sigma: Float) = max(0.01f, (sigma - 0.5f) / 0.57735f)

    private fun setUp(f: Fill, path: Path, opacity: Float, blur: Float) {
        paint.reset()
        paint.isAntiAlias = true
        if (f is Solid) {
            paint.color = withAlpha(f.color, f.a * opacity)
        } else {
            path.computeBounds(scratchBox, true)
            paint.color = withAlpha(0x000000, opacity)
            paint.shader = shader(f, scratchBox)
        }
        if (blur > 0f) paint.maskFilter = BlurMaskFilter(radius(blur), BlurMaskFilter.Blur.NORMAL)
    }

    private fun drawShadow(path: Path, s: Shadow, style: Paint.Style, width: Float, cap: Paint.Cap) {
        paint.reset()
        paint.isAntiAlias = true
        paint.style = style
        paint.strokeWidth = width
        paint.strokeCap = cap
        paint.color = withAlpha(s.color, s.op)
        if (s.sigma > 0f) paint.maskFilter = BlurMaskFilter(radius(s.sigma), BlurMaskFilter.Blur.NORMAL)
        canvas.withTranslation(0f, s.dy) { drawPath(path, paint) }
    }

    fun fill(path: Path, f: Fill, opacity: Float = 1f, shadow: Shadow? = null, blur: Float = 0f) {
        if (shadow != null && shadow.op > 0f) drawShadow(path, shadow, Paint.Style.FILL, 0f, Paint.Cap.BUTT)
        setUp(f, path, opacity, blur)
        canvas.drawPath(path, paint)
    }

    fun stroke(path: Path, f: Fill, width: Float, opacity: Float = 1f, blur: Float = 0f, round: Boolean = false, shadow: Shadow? = null) {
        val cap = if (round) Paint.Cap.ROUND else Paint.Cap.BUTT
        if (shadow != null && shadow.op > 0f) drawShadow(path, shadow, Paint.Style.STROKE, width, cap)
        setUp(f, path, opacity, blur)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.strokeCap = cap
        paint.strokeJoin = if (round) Paint.Join.ROUND else Paint.Join.MITER
        canvas.drawPath(path, paint)
    }

    inline fun turned(deg: Float, px: Float, py: Float, block: () -> Unit) {
        canvas.withRotation(deg, px, py) { block() }
    }

    inline fun skewedX(deg: Float, block: () -> Unit) {
        canvas.withSkew(tan(Math.toRadians(deg.toDouble())).toFloat(), 0f) { block() }
    }

    companion object {
        const val W = 448f
        const val H = 997f

        fun c(rgb: Int) = Solid(rgb)
        fun st(o: Float, rgb: Int, a: Float = 1f) = Stop(o, rgb, a)
        fun lin(vararg s: Stop, x1: Float = 0f, y1: Float = 0f, x2: Float = 0f, y2: Float = 1f) = Lin(s, x1, y1, x2, y2)
        fun radial(vararg s: Stop, cx: Float = 0.5f, cy: Float = 0.5f, r: Float = 0.5f) = Rad(s, cx, cy, r)
        fun shadow(dy: Float = 8f, blur: Float = 14f, op: Float = 0.28f, color: Int = 0x000000) = Shadow(dy, blur, op, color)

        fun rect(x: Float = 0f, y: Float = 0f, w: Float = W, h: Float = H, rx: Float = 0f) = Path().apply {
            if (rx > 0f) addRoundRect(x, y, x + w, y + h, rx, rx, Path.Direction.CW) else addRect(x, y, x + w, y + h, Path.Direction.CW)
        }

        fun circle(cx: Float, cy: Float, r: Float) = Path().apply { addCircle(cx, cy, r, Path.Direction.CW) }
        fun d(data: String): Path = PathParser.createPathFromPathData(data)

        /** The scenes' seeded randomness (mulberry32), so every ridge, star and tree lands where the mockup drew it. */
        fun rng(seed: Int): () -> Float {
            var s = seed
            return {
                s += 0x6D2B79F5
                var t = (s xor (s ushr 15)) * (1 or s)
                t = (t + ((t xor (t ushr 7)) * (61 or t))) xor t
                ((t xor (t ushr 14)).toLong() and 0xFFFFFFFFL).toFloat() / 4294967296f
            }
        }

        /** A smooth line through [pts] (Catmull-Rom as cubics). */
        fun smooth(pts: List<FloatArray>): Path = Path().apply {
            moveTo(pts[0][0], pts[0][1])
            for (i in 0 until pts.size - 1) {
                val p0 = pts[max(0, i - 1)]
                val p1 = pts[i]
                val p2 = pts[i + 1]
                val p3 = pts[min(pts.size - 1, i + 2)]
                cubicTo(
                    p1[0] + (p2[0] - p0[0]) / 6f, p1[1] + (p2[1] - p0[1]) / 6f,
                    p2[0] - (p3[0] - p1[0]) / 6f, p2[1] - (p3[1] - p1[1]) / 6f,
                    p2[0], p2[1]
                )
            }
        }

        /** A smooth band across the width from the line [pts] down to the bottom. */
        fun band(pts: List<FloatArray>): Path = smooth(pts).apply {
            lineTo(W + 20f, H + 20f)
            lineTo(-20f, H + 20f)
            close()
        }

        fun ridge(y: Float, amp: Float, n: Int, r: () -> Float, peak: Float = 0f, px: Float = 0.5f): List<FloatArray> = List(n + 1) { i ->
            val x = -20f + (W + 40f) * i / n
            val u = i.toFloat() / n
            floatArrayOf(x, y + (r() - 0.5f) * amp - peak * max(0f, 1f - abs(u - px) * 3.2f).pow(1.6f))
        }

        fun wave(y: Float, amp: Float, len: Float, ph: Float, n: Int = 24, amp2: Float = 0f): List<FloatArray> = List(n + 1) { i ->
            val x = -20f + (W + 40f) * i / n
            floatArrayOf(x, y + amp * sin(x / len + ph) + amp2 * sin(x / len * 2.3f + ph * 1.7f))
        }

        fun pine(x: Float, y: Float, s: Float): Path = Path().apply {
            moveTo(x, y - s)
            lineTo(x + s * 0.32f, y - s * 0.45f); lineTo(x + s * 0.16f, y - s * 0.45f); lineTo(x + s * 0.42f, y)
            lineTo(x - s * 0.42f, y); lineTo(x - s * 0.16f, y - s * 0.45f); lineTo(x - s * 0.32f, y - s * 0.45f)
            close()
        }

        fun cloud(x: Float, y: Float, s: Float): Path = Path().apply {
            addCircle(x, y, s * 0.5f, Path.Direction.CW)
            addCircle(x + s * 0.55f, y - s * 0.22f, s * 0.62f, Path.Direction.CW)
            addCircle(x + s * 1.2f, y, s * 0.46f, Path.Direction.CW)
            addRoundRect(x - s * 0.5f, y, x - s * 0.5f + s * 2.16f, y + s * 0.5f, s * 0.25f, s * 0.25f, Path.Direction.CW)
        }
    }

    fun stars(r: () -> Float, n: Int, y1: Float, color: Int = 0xFFFFFF) {
        repeat(n) {
            val s = r()
            val cx = r() * W
            val cy = r() * y1
            fill(circle(cx, cy, 0.5f + s * 1.3f), c(color), opacity = 0.35f + r() * 0.65f)
        }
    }

    fun tree(x: Float, y: Float, s: Float, leaf: Int, dark: Int, trunk: Int = 0x5A3B22) {
        fill(rect(x - s * 0.07f, y - s * 0.5f, s * 0.14f, s * 0.55f, s * 0.05f), c(trunk))
        fill(circle(x, y - s * 0.78f, s * 0.46f), c(dark))
        fill(circle(x - s * 0.1f, y - s * 0.86f, s * 0.36f), c(leaf))
    }
}

/** Draws [scene] for a [Scene]'s screen: the 448 x 997 frame scaled to it, mirrored into any width past it. */
private fun Scene.svg(scene: Svg.() -> Unit) {
    val sx = w / Svg.W
    val sy = h / Svg.H
    val copies = ceil(full / w).toInt().coerceAtLeast(1)
    for (k in 0 until copies) {
        canvas.withSave {
            if (k % 2 == 0) translate(k * w, 0f) else {
                translate((k + 1) * w, 0f)
                scale(-1f, 1f)
            }
            scale(sx, sy)
            clipRect(-1f, -1f, Svg.W + 1f, Svg.H + 1f)
            Svg(this).scene()
        }
    }
}

/* ── Light ── */

private val linen: Svg.() -> Unit = {
    val r = Svg.rng(7)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFBF7EF), Svg.st(1f, 0xEFE6D6)))
    fill(Svg.circle(322f, 210f, 120f), Svg.radial(Svg.st(0f, 0xFFFFFF, 0.9f), Svg.st(1f, 0xFFFFFF, 0f)))
    fill(Svg.circle(322f, 210f, 46f), Svg.c(0xFFFDF8), shadow = Svg.shadow(4f, 10f, 0.12f, 0x7A6442))
    for (k in 0 until 15) {
        val y = 330f + k * 46f
        stroke(Svg.smooth(Svg.wave(y, 16f + k * 1.2f, 120f + k * 9f, k * 0.8f + r() * 2f, 24, 7f)), Svg.c(0xB9A889), 1.6f, opacity = 0.24f + k * 0.028f)
    }
}

private val sky: Svg.() -> Unit = {
    val sh = Svg.shadow(6f, 12f, 0.1f, 0x27507A)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x8FC4F4), Svg.st(0.55f, 0xCFE7FB), Svg.st(1f, 0xF4FAFF)))
    fill(Svg.circle(110f, 150f, 170f), Svg.radial(Svg.st(0f, 0xFFFFFF, 0.8f), Svg.st(1f, 0xFFFFFF, 0f)))
    fill(Svg.circle(110f, 150f, 40f), Svg.c(0xFFFFFF))
    fill(Svg.cloud(250f, 250f, 66f), Svg.c(0xFFFFFF), shadow = sh)
    fill(Svg.cloud(40f, 430f, 86f), Svg.c(0xFFFFFF), shadow = sh)
    fill(Svg.cloud(270f, 590f, 54f), Svg.c(0xFFFFFF), opacity = 0.95f, shadow = sh)
    fill(Svg.band(Svg.ridge(790f, 40f, 9, Svg.rng(4), 60f, 0.7f)), Svg.c(0xB9D6EE))
    fill(Svg.band(Svg.ridge(860f, 34f, 8, Svg.rng(9))), Svg.c(0x9CC3E4))
    fill(Svg.band(Svg.ridge(930f, 26f, 7, Svg.rng(2))), Svg.c(0x7FB0DA))
}

private val peach: Svg.() -> Unit = {
    fun bubble(cx: Float, cy: Float, r: Float, col: Int) {
        fill(Svg.circle(cx, cy, r), Svg.radial(Svg.st(0f, 0xFFFFFF, 0.55f), Svg.st(0.7f, col, 0.35f), Svg.st(1f, 0xFFFFFF, 0.75f), cx = 0.35f, cy = 0.3f, r = 0.75f))
        fill(Svg.circle(cx - r * 0.32f, cy - r * 0.36f, r * 0.16f), Svg.c(0xFFFFFF), opacity = 0.8f)
    }
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFFE9D6), Svg.st(0.5f, 0xFFC9B3), Svg.st(1f, 0xFFAB9C)))
    fill(Svg.circle(360f, 140f, 260f), Svg.radial(Svg.st(0f, 0xFFF6C9, 0.8f), Svg.st(1f, 0xFFF6C9, 0f)))
    bubble(320f, 230f, 96f, 0xFFD0A8); bubble(110f, 380f, 132f, 0xFFB9A6); bubble(350f, 600f, 74f, 0xFFD7C2)
    bubble(150f, 720f, 54f, 0xFFC2B0); bubble(300f, 860f, 110f, 0xFF9F92); bubble(60f, 150f, 40f, 0xFFE0C8)
}

private val mint: Svg.() -> Unit = {
    val sh = Svg.shadow(10f, 14f, 0.2f, 0x0F4A36)
    fill(Svg.rect(), Svg.c(0x3F9C7D))
    val tiles = arrayOf(1500f to 0x3F9C7D, 1180f to 0x52AD8D, 900f to 0x69BD9E, 660f to 0x84CDB0, 450f to 0xA3DCC4, 280f to 0xC4EAD8, 140f to 0xE6F8EE)
    val turns = floatArrayOf(12f, 16f, 20f, 24f, 28f, 32f, 36f)
    for (k in tiles.indices) {
        val s = tiles[k].first
        turned(turns[k], 224f, 330f) { fill(Svg.rect(224f - s / 2f, 330f - s / 2f, s, s, s * 0.3f), Svg.c(tiles[k].second), shadow = sh) }
    }
}

/* ── Dark ── */

private val midnight: Svg.() -> Unit = {
    val r = Svg.rng(21)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x050A1C), Svg.st(0.6f, 0x101E44), Svg.st(1f, 0x1D2F66)))
    stars(r, 110, 640f)
    fill(Svg.circle(318f, 200f, 120f), Svg.radial(Svg.st(0f, 0xC9D6FF, 0.35f), Svg.st(1f, 0xC9D6FF, 0f)))
    fill(Svg.d("M318 152a48 48 0 1 0 34 82a40 40 0 1 1 -34 -82z"), Svg.c(0xEEF2FF))
    stroke(Svg.d("M40 260L150 205"), Svg.c(0xFFFFFF), 1.6f, opacity = 0.7f, round = true)
    fill(Svg.band(Svg.ridge(720f, 60f, 9, r, 120f, 0.3f)), Svg.c(0x0C1638))
    fill(Svg.band(Svg.ridge(820f, 40f, 8, r)), Svg.c(0x081029))
    fill(Svg.band(Svg.ridge(910f, 30f, 7, r)), Svg.c(0x040A1C))
}

private val ember: Svg.() -> Unit = {
    val r = Svg.rng(5)
    val sh = Svg.shadow(-8f, 14f, 0.45f)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x0D0605), Svg.st(0.5f, 0x2A0D07), Svg.st(1f, 0x090403)))
    fill(Svg.circle(224f, 430f, 330f), Svg.radial(Svg.st(0f, 0xFF7A3C, 0.55f), Svg.st(0.5f, 0xE0552A, 0.18f), Svg.st(1f, 0xE0552A, 0f)))
    fill(Svg.circle(224f, 430f, 120f), Svg.radial(Svg.st(0f, 0xFFE2B0), Svg.st(0.6f, 0xFF9D4D), Svg.st(1f, 0xE0552A)))
    val rows = arrayOf(floatArrayOf(470f, 50f) to 0x5A1A0D, floatArrayOf(560f, 44f) to 0x431209, floatArrayOf(660f, 40f) to 0x300C06, floatArrayOf(770f, 34f) to 0x200805, floatArrayOf(880f, 28f) to 0x130504)
    rows.forEachIndexed { k, (v, col) -> fill(Svg.band(Svg.wave(v[0], v[1], 150f + k * 30f, k * 1.9f + 1f, 24, v[1] * 0.3f)), Svg.c(col), shadow = sh) }
    stars(r, 26, 300f, 0xFFC9A0)
}

private val forest: Svg.() -> Unit = {
    val r = Svg.rng(12)
    fun row(y: Float, n: Int, s: Float, col: Int) {
        for (i in 0 until n) {
            val x = -10f + (Svg.W + 20f) * (i + r() * 0.7f) / n
            val yy = y + r() * 16f
            val ss = s * (0.75f + r() * 0.5f)
            fill(Svg.pine(x, yy, ss), Svg.c(col))
        }
    }
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x0B1A14), Svg.st(0.5f, 0x15382B), Svg.st(1f, 0x0A1712)))
    fill(Svg.circle(130f, 210f, 190f), Svg.radial(Svg.st(0f, 0xCFEEDD, 0.28f), Svg.st(1f, 0xCFEEDD, 0f)))
    fill(Svg.circle(130f, 210f, 38f), Svg.c(0xE9F7EE))
    fill(Svg.band(Svg.ridge(470f, 50f, 8, r, 130f, 0.68f)), Svg.c(0x1D4A3A))
    fill(Svg.rect(0f, 430f, Svg.W, 150f), Svg.lin(Svg.st(0f, 0xB9E3C5, 0f), Svg.st(1f, 0xB9E3C5, 0.16f)))
    row(600f, 9, 86f, 0x173D2F)
    fill(Svg.rect(0f, 560f, Svg.W, 150f), Svg.lin(Svg.st(0f, 0xB9E3C5, 0f), Svg.st(1f, 0xB9E3C5, 0.13f)))
    fill(Svg.band(Svg.ridge(690f, 20f, 6, r)), Svg.c(0x12301F))
    row(760f, 7, 124f, 0x0F2A1D)
    fill(Svg.band(Svg.ridge(850f, 18f, 6, r)), Svg.c(0x0B2016))
    row(940f, 5, 170f, 0x07160F)
    fill(Svg.band(Svg.ridge(960f, 10f, 5, r)), Svg.c(0x050F0A))
}

private val carbon: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.c(0x141416))
    turned(32f, 224f, 498f) {
        for (k in -8 until 16) fill(Svg.rect(k * 64f, -300f, 36f, 1700f), Svg.lin(Svg.st(0f, 0x2A2A2E), Svg.st(1f, 0x1B1B1E), x2 = 1f, y2 = 0f))
    }
    fill(Svg.circle(224f, 300f, 300f), Svg.radial(Svg.st(0f, 0x9AA0B0, 0.22f), Svg.st(1f, 0x9AA0B0, 0f)))
    stroke(Svg.circle(224f, 300f, 94f), Svg.lin(Svg.st(0f, 0xF2F2F6), Svg.st(1f, 0x5C5C66)), 10f)
    fill(Svg.circle(224f, 300f, 60f), Svg.lin(Svg.st(0f, 0x3A3A40), Svg.st(1f, 0x18181B)))
    fill(Svg.rect(0f, 560f, Svg.W, 437f), Svg.lin(Svg.st(0f, 0x000000, 0f), Svg.st(1f, 0x000000, 0.55f)))
}

/* ── Glass ── */

private fun Svg.ribbons(y: Float, col: Int, w: Float, op: Float, ph: Float, amp: Float, len: Float, amp2: Float, soft: Float) =
    stroke(Svg.smooth(Svg.wave(y, amp, len, ph, 24, amp2)), Svg.c(col), w, opacity = op, blur = w / soft)

private val lagoon: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x0B6F86), Svg.st(0.5f, 0x19B3A6), Svg.st(1f, 0x0D5F7A)))
    fill(Svg.circle(90f, 180f, 170f), Svg.c(0xB6F36A), opacity = 0.75f, blur = 46f)
    fill(Svg.circle(400f, 380f, 190f), Svg.c(0x31D7E8), opacity = 0.8f, blur = 46f)
    fill(Svg.circle(120f, 660f, 210f), Svg.c(0x19E0B0), opacity = 0.7f, blur = 46f)
    fill(Svg.circle(380f, 900f, 200f), Svg.c(0x1273C4), opacity = 0.8f, blur = 46f)
    ribbons(300f, 0xEAFFD8, 30f, 0.28f, 0.4f, 46f, 170f, 16f, 5f)
    ribbons(560f, 0xD8FFFA, 44f, 0.22f, 2.2f, 46f, 170f, 16f, 5f)
    ribbons(790f, 0xC8F4FF, 26f, 0.25f, 4.1f, 46f, 170f, 16f, 5f)
    stroke(Svg.smooth(Svg.wave(300f, 46f, 170f, 0.4f, 24, 16f)), Svg.c(0xFFFFFF), 2f, opacity = 0.45f)
    stroke(Svg.smooth(Svg.wave(790f, 46f, 170f, 4.1f, 24, 16f)), Svg.c(0xFFFFFF), 1.6f, opacity = 0.35f)
}

private val rose: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFFD3DE), Svg.st(0.5f, 0xFF9FB9), Svg.st(1f, 0xF6C1A0)))
    fill(Svg.circle(360f, 160f, 180f), Svg.c(0xFFF1C4), opacity = 0.9f, blur = 50f)
    fill(Svg.circle(60f, 380f, 190f), Svg.c(0xFF7FA8), opacity = 0.75f, blur = 50f)
    fill(Svg.circle(400f, 640f, 200f), Svg.c(0xFFB38A), opacity = 0.8f, blur = 50f)
    fill(Svg.circle(110f, 900f, 210f), Svg.c(0xE86AA6), opacity = 0.7f, blur = 50f)
    ribbons(260f, 0xFFFFFF, 34f, 0.3f, 1.2f, 52f, 190f, 18f, 5f)
    ribbons(520f, 0xFFE8F0, 46f, 0.26f, 3.0f, 52f, 190f, 18f, 5f)
    ribbons(770f, 0xFFF4E0, 28f, 0.28f, 5.2f, 52f, 190f, 18f, 5f)
    stroke(Svg.smooth(Svg.wave(520f, 52f, 190f, 3.0f, 24, 18f)), Svg.c(0xFFFFFF), 2f, opacity = 0.5f)
}

private val smoke: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x15171D), Svg.st(0.5f, 0x272B38), Svg.st(1f, 0x101116)))
    fill(Svg.circle(330f, 200f, 170f), Svg.c(0x6F7FA8), opacity = 0.6f, blur = 52f)
    fill(Svg.circle(70f, 470f, 190f), Svg.c(0x8A8FA0), opacity = 0.4f, blur = 52f)
    fill(Svg.circle(380f, 720f, 200f), Svg.c(0x4D5A80), opacity = 0.6f, blur = 52f)
    ribbons(240f, 0xE8ECFF, 40f, 0.16f, 0.9f, 58f, 200f, 20f, 4f)
    ribbons(480f, 0xCFD6F0, 60f, 0.13f, 2.6f, 58f, 200f, 20f, 4f)
    ribbons(720f, 0xE8ECFF, 34f, 0.15f, 4.4f, 58f, 200f, 20f, 4f)
    stroke(Svg.smooth(Svg.wave(480f, 58f, 200f, 2.6f, 24, 20f)), Svg.c(0xFFFFFF), 1.8f, opacity = 0.28f)
}

/* ── Bold ── */

private val signal: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.c(0xFFD92E))
    skewedX(-28f) { for (k in -4 until 12) fill(Svg.rect(k * 96f, 640f, 48f, 600f), Svg.c(0x141414)) }
    fill(Svg.rect(0f, 0f, Svg.W, 660f), Svg.c(0xFFD92E))
    fill(Svg.rect(0f, 648f, Svg.W, 16f), Svg.c(0x141414))
    fill(Svg.circle(224f, 300f, 176f), Svg.c(0x141414))
    fill(Svg.circle(224f, 300f, 126f), Svg.c(0xFFD92E))
    fill(Svg.circle(224f, 300f, 76f), Svg.c(0x141414))
    fill(Svg.circle(224f, 300f, 30f), Svg.c(0xFFD92E))
}

private val cobalt: Svg.() -> Unit = {
    val sh = Svg.shadow(12f, 18f, 0.28f, 0x07124A)
    fill(Svg.rect(), Svg.c(0x1F46D6))
    fill(Svg.circle(20f, 120f, 210f), Svg.c(0xFF7A2F), shadow = sh)
    turned(24f, 325f, 270f) { fill(Svg.rect(250f, 60f, 150f, 420f, 75f), Svg.c(0xE6ECFF), shadow = sh) }
    fill(Svg.circle(370f, 610f, 150f), Svg.c(0x0D1F73), shadow = sh)
    fill(Svg.d("M-20 1020A300 300 0 0 1 280 720L280 1020Z"), Svg.c(0xFFD23A), shadow = sh)
    fill(Svg.circle(150f, 520f, 34f), Svg.c(0xFFFFFF), shadow = sh)
}

private val pop: Svg.() -> Unit = {
    val sh = Svg.shadow(10f, 14f, 0.22f, 0x5A0A2C)
    fill(Svg.rect(), Svg.c(0xFF4F8B))
    for (y in 0 until 8) for (x in 0 until 6) fill(Svg.circle(250f + x * 30f, 60f + y * 30f, 5.5f), Svg.c(0xFFFFFF), opacity = 0.9f)
    fill(Svg.circle(110f, 330f, 150f), Svg.c(0x19C8B9), shadow = sh)
    fill(Svg.d("M448 480A230 230 0 0 0 218 710L448 710Z"), Svg.c(0xFFD84A), shadow = sh)
    turned(-18f, 145f, 668f) { fill(Svg.rect(40f, 620f, 210f, 96f, 48f), Svg.c(0x3A2BD6), shadow = sh) }
    stroke(Svg.d("M60 940q28 -46 56 0t56 0t56 0t56 0t56 0t56 0"), Svg.c(0xFFFFFF), 12f, round = true, shadow = sh)
    fill(Svg.circle(330f, 880f, 44f), Svg.c(0x141414), shadow = sh)
}

private val stencil: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.c(0xF4F0E6))
    turned(-24f, 224f, 498f) {
        fill(Svg.rect(-300f, 110f, 1100f, 150f), Svg.c(0x111111))
        fill(Svg.rect(-300f, 300f, 1100f, 46f), Svg.c(0x111111))
        fill(Svg.rect(-300f, 386f, 1100f, 230f), Svg.c(0xD93A2B))
        fill(Svg.rect(-300f, 656f, 1100f, 46f), Svg.c(0x111111))
        fill(Svg.rect(-300f, 742f, 1100f, 150f), Svg.c(0x111111))
    }
    fill(Svg.circle(312f, 250f, 92f), Svg.c(0xF4F0E6))
    fill(Svg.circle(312f, 250f, 58f), Svg.c(0x111111))
}

/* ── Quiet ── */

private val fog: Svg.() -> Unit = {
    val r = Svg.rng(31)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xAEB4BD), Svg.st(0.5f, 0xC9CCD2), Svg.st(1f, 0x8F96A2)))
    fill(Svg.circle(300f, 240f, 150f), Svg.radial(Svg.st(0f, 0xFFFFFF, 0.55f), Svg.st(1f, 0xFFFFFF, 0f)))
    fill(Svg.circle(300f, 240f, 34f), Svg.c(0xF4F5F7), opacity = 0.9f)
    fill(Svg.band(Svg.ridge(520f, 50f, 8, r, 110f, 0.35f)), Svg.c(0xA2A8B3))
    fill(Svg.rect(0f, 470f, Svg.W, 170f), Svg.lin(Svg.st(0f, 0xD6D9DE, 0f), Svg.st(1f, 0xD6D9DE, 0.75f)))
    fill(Svg.band(Svg.ridge(650f, 40f, 7, r, 60f, 0.7f)), Svg.c(0x8D94A1))
    fill(Svg.rect(0f, 610f, Svg.W, 170f), Svg.lin(Svg.st(0f, 0xC6CAD1, 0f), Svg.st(1f, 0xC6CAD1, 0.7f)))
    fill(Svg.band(Svg.ridge(790f, 30f, 6, r)), Svg.c(0x77808E))
    fill(Svg.rect(0f, 760f, Svg.W, 160f), Svg.lin(Svg.st(0f, 0xB0B6C0, 0f), Svg.st(1f, 0xB0B6C0, 0.6f)))
    fill(Svg.band(Svg.ridge(910f, 20f, 6, r)), Svg.c(0x626B7A))
}

private val sand: Svg.() -> Unit = {
    val sh = Svg.shadow(-7f, 14f, 0.16f, 0x5A4022)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xF3E6CF), Svg.st(1f, 0xE7D3B1)))
    fill(Svg.circle(110f, 190f, 130f), Svg.radial(Svg.st(0f, 0xFFF8E6, 0.9f), Svg.st(1f, 0xFFF8E6, 0f)))
    fill(Svg.circle(110f, 190f, 40f), Svg.c(0xFFFAF0))
    val rows = arrayOf(
        floatArrayOf(420f, 60f, 230f, 0.2f) to 0xE3CAA0, floatArrayOf(540f, 54f, 260f, 2.4f) to 0xD9BB8B, floatArrayOf(660f, 48f, 210f, 4.0f) to 0xCDAA76,
        floatArrayOf(780f, 40f, 280f, 1.1f) to 0xBF9862, floatArrayOf(890f, 30f, 240f, 3.2f) to 0xAE8650
    )
    for ((v, col) in rows) fill(Svg.band(Svg.wave(v[0], v[1], v[2], v[3], 24, v[1] * 0.2f)), Svg.c(col), shadow = sh)
}

private val dusk: Svg.() -> Unit = {
    val r = Svg.rng(44)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x1D1A33), Svg.st(0.42f, 0x4A3A6B), Svg.st(0.62f, 0xA66F8F), Svg.st(0.74f, 0xE3A58F), Svg.st(1f, 0x2A2240)))
    stars(r, 40, 330f, 0xEFE6FF)
    fill(Svg.circle(300f, 210f, 20f), Svg.c(0xF4ECFF))
    fill(Svg.rect(60f, 560f, 260f, 5f, 2.5f), Svg.c(0xF6C9B0), opacity = 0.55f)
    fill(Svg.rect(210f, 610f, 200f, 4f, 2f), Svg.c(0xF6C9B0), opacity = 0.4f)
    fill(Svg.band(Svg.ridge(760f, 44f, 8, r, 70f, 0.25f)), Svg.c(0x3B2F58))
    fill(Svg.band(Svg.ridge(840f, 30f, 7, r)), Svg.c(0x2C2346))
    fill(Svg.band(Svg.ridge(920f, 22f, 6, r)), Svg.c(0x1E1832))
}

/* ── Seasonal ── */

private val maple: Svg.() -> Unit = {
    val r = Svg.rng(17)
    fun grove(y: Float, n: Int, s: Float) {
        repeat(n) {
            val k = r()
            val x = 20f + r() * 410f
            val yy = y + r() * 30f
            val ss = s * (0.8f + r() * 0.5f)
            val leaf = if (k < 0.34f) 0xE6472E else if (k < 0.67f) 0xF08A2C else 0xC9312A
            val dark = if (k < 0.34f) 0xB5301F else if (k < 0.67f) 0xC9661A else 0x93201D
            tree(x, yy, ss, leaf, dark)
        }
    }
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFFE9D2), Svg.st(0.55f, 0xFFC98F), Svg.st(1f, 0xF6A25E)))
    fill(Svg.circle(330f, 250f, 150f), Svg.radial(Svg.st(0f, 0xFFF3C9, 0.9f), Svg.st(1f, 0xFFF3C9, 0f)))
    fill(Svg.circle(330f, 250f, 46f), Svg.c(0xFFF7E0))
    fill(Svg.band(Svg.ridge(600f, 40f, 9, r, 90f, 0.3f)), Svg.c(0xE9A86D))
    fill(Svg.band(Svg.ridge(660f, 26f, 8, r)), Svg.c(0xD98445))
    grove(700f, 7, 40f)
    fill(Svg.band(Svg.ridge(760f, 24f, 7, r)), Svg.c(0xC0632C))
    grove(800f, 6, 62f)
    fill(Svg.band(Svg.ridge(870f, 20f, 6, r)), Svg.c(0x8F3F1C))
    grove(915f, 4, 90f)
    fill(Svg.band(Svg.ridge(950f, 14f, 6, r)), Svg.c(0x5E2612))
}

private val aurora: Svg.() -> Unit = {
    val r = Svg.rng(9)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x040B1C), Svg.st(0.6f, 0x0C2540), Svg.st(1f, 0x12324A)))
    stars(r, 90, 560f)
    ribbons(210f, 0x39F0B0, 110f, 0.75f, 0.6f, 70f, 150f, 26f, 3.2f)
    ribbons(310f, 0x5AD0FF, 80f, 0.55f, 1.9f, 70f, 150f, 26f, 3.2f)
    ribbons(410f, 0x9A7BFF, 70f, 0.45f, 3.3f, 70f, 150f, 26f, 3.2f)
    ribbons(186f, 0xE6FFF5, 16f, 0.8f, 0.6f, 70f, 150f, 26f, 3.2f)
    ribbons(296f, 0xDFF6FF, 10f, 0.5f, 1.9f, 70f, 150f, 26f, 3.2f)
    fill(Svg.band(Svg.ridge(700f, 50f, 9, r, 120f, 0.62f)), Svg.c(0xC9DCEE))
    fill(Svg.band(Svg.ridge(770f, 30f, 8, r)), Svg.c(0xE6F0FA))
    repeat(6) {
        val x = 20f + r() * 410f
        val y = 830f + r() * 20f
        val s = 46f + r() * 30f
        fill(Svg.pine(x, y, s), Svg.c(0x1D3C50))
    }
    fill(Svg.band(Svg.ridge(860f, 24f, 7, r)), Svg.c(0xF6FBFF))
    fill(Svg.band(Svg.ridge(940f, 16f, 6, r)), Svg.c(0xD5E4F2))
}

private val shore: Svg.() -> Unit = {
    val sh = Svg.shadow(-5f, 8f, 0.12f, 0x0B4A5C)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x6EC3F0), Svg.st(0.38f, 0xC8ECFB), Svg.st(0.4f, 0x2AA9C9), Svg.st(1f, 0x2AA9C9)))
    fill(Svg.circle(110f, 170f, 150f), Svg.radial(Svg.st(0f, 0xFFFBE0, 0.9f), Svg.st(1f, 0xFFFBE0, 0f)))
    fill(Svg.circle(110f, 170f, 44f), Svg.c(0xFFFDF0))
    fill(Svg.cloud(280f, 150f, 44f), Svg.c(0xFFFFFF), opacity = 0.95f)
    fill(Svg.cloud(330f, 290f, 30f), Svg.c(0xFFFFFF), opacity = 0.9f)
    fill(Svg.band(Svg.wave(400f, 5f, 60f, 0f)), Svg.c(0x27A2C4))
    fill(Svg.band(Svg.wave(470f, 8f, 80f, 1.3f)), Svg.c(0x35B4CF))
    fill(Svg.band(Svg.wave(550f, 10f, 100f, 2.6f)), Svg.c(0x52C6D8))
    fill(Svg.band(Svg.wave(640f, 14f, 120f, 0.7f, 24, 5f)), Svg.c(0x86DBE2), shadow = sh)
    fill(Svg.band(Svg.wave(712f, 16f, 130f, 2.0f, 24, 6f)), Svg.c(0xFFFFFF), shadow = sh)
    fill(Svg.band(Svg.wave(728f, 16f, 130f, 2.0f, 24, 6f)), Svg.c(0xF6E2B6))
    fill(Svg.band(Svg.wave(820f, 12f, 170f, 4.2f)), Svg.c(0xEED29C))
    fill(Svg.band(Svg.wave(910f, 10f, 190f, 1.0f)), Svg.c(0xE3C184))
    fill(Svg.circle(330f, 850f, 16f), Svg.c(0xFF7A59))
    stroke(Svg.d("M330 850L330 800"), Svg.c(0xFFFFFF), 3f)
    fill(Svg.d("M296 806A36 22 0 0 1 364 806Z"), Svg.c(0xFF7A59))
}

/* ── Expanded Seasonal (14) ── */

private val glacier: Svg.() -> Unit = {
    val r = Svg.rng(101)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xC8E8FA), Svg.st(0.5f, 0xE6F6FF), Svg.st(1f, 0x8FC7EA)))
    fill(Svg.circle(330f, 170f, 150f), Svg.radial(Svg.st(0f, 0xFFFFFF, 0.85f), Svg.st(1f, 0xFFFFFF, 0f)))
    fill(Svg.circle(330f, 170f, 38f), Svg.c(0xFFFFFF))
    fill(Svg.d("M-20 560L128 330L270 540L390 360L470 560L470 1010L-20 1010Z"), Svg.c(0xA9D6F2))
    fill(Svg.d("M-20 620L128 330L170 620Z"), Svg.c(0xE8F8FF), opacity = 0.78f)
    fill(Svg.d("M270 620L390 360L420 620Z"), Svg.c(0xF2FBFF), opacity = 0.72f)
    fill(Svg.band(Svg.ridge(640f, 36f, 8, r, 70f, 0.38f)), Svg.c(0x7CBCE4))
    fill(Svg.band(Svg.ridge(770f, 28f, 7, r)), Svg.c(0x5DA4D4))
    fill(Svg.band(Svg.ridge(890f, 22f, 6, r)), Svg.c(0x4188BE))
}

private val hearth: Svg.() -> Unit = {
    val r = Svg.rng(102)
    val sh = Svg.shadow(-8f, 14f, 0.42f, 0x0A0302)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x160906), Svg.st(0.55f, 0x3A160B), Svg.st(1f, 0x1A0B07)))
    fill(Svg.circle(224f, 360f, 280f), Svg.radial(Svg.st(0f, 0xFF9F4A, 0.65f), Svg.st(0.5f, 0xD95922, 0.25f), Svg.st(1f, 0xD95922, 0f)))
    fill(Svg.circle(224f, 360f, 88f), Svg.radial(Svg.st(0f, 0xFFF0C2), Svg.st(0.65f, 0xFF9D47), Svg.st(1f, 0xD4521E)))
    fill(Svg.band(Svg.wave(520f, 36f, 160f, 0.8f, 24, 10f)), Svg.c(0x522010), shadow = sh)
    fill(Svg.band(Svg.wave(660f, 30f, 190f, 2.3f, 24, 8f)), Svg.c(0x38150A), shadow = sh)
    fill(Svg.band(Svg.wave(810f, 24f, 210f, 4.1f, 24, 6f)), Svg.c(0x240D07), shadow = sh)
    stars(r, 34, 440f, 0xFFD99E)
}

private val solstice: Svg.() -> Unit = {
    val r = Svg.rng(103)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x070B22), Svg.st(0.55f, 0x15204D), Svg.st(1f, 0x0E1536)))
    stars(r, 120, 620f, 0xDCE6FF)
    fill(Svg.circle(224f, 230f, 170f), Svg.radial(Svg.st(0f, 0xA8BEFF, 0.36f), Svg.st(1f, 0xA8BEFF, 0f)))
    fill(Svg.circle(224f, 230f, 52f), Svg.lin(Svg.st(0f, 0xFFFFFF), Svg.st(1f, 0xCBD8FF)))
    fill(Svg.band(Svg.ridge(660f, 54f, 9, r, 110f, 0.72f)), Svg.c(0x233168))
    fill(Svg.band(Svg.ridge(770f, 34f, 8, r, 60f, 0.28f)), Svg.c(0x182352))
    fill(Svg.band(Svg.ridge(880f, 24f, 7, r)), Svg.c(0x0E163B))
}

private val evergreen: Svg.() -> Unit = {
    val r = Svg.rng(104)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x173A32), Svg.st(0.5f, 0x245649), Svg.st(1f, 0x0D241E)))
    fill(Svg.circle(320f, 190f, 160f), Svg.radial(Svg.st(0f, 0xD8F5EA, 0.35f), Svg.st(1f, 0xD8F5EA, 0f)))
    stars(r, 55, 760f, 0xE6FBF3)
    fun pineRow(y: Float, n: Int, s: Float, col: Int) {
        for (i in 0 until n) {
            val x = -12f + (Svg.W + 24f) * (i + r() * 0.65f) / n
            fill(Svg.pine(x, y + r() * 14f, s * (0.8f + r() * 0.4f)), Svg.c(col))
        }
    }
    fill(Svg.band(Svg.ridge(540f, 34f, 8, r, 70f, 0.35f)), Svg.c(0x275B4D))
    pineRow(640f, 9, 84f, 0x1B463A)
    fill(Svg.band(Svg.ridge(710f, 22f, 7, r)), Svg.c(0x163A30))
    pineRow(800f, 7, 118f, 0x102E26)
    fill(Svg.band(Svg.ridge(870f, 18f, 6, r)), Svg.c(0x0C231D))
    pineRow(950f, 5, 155f, 0x081914)
}

private val blossom: Svg.() -> Unit = {
    val r = Svg.rng(105)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFFE8F0), Svg.st(0.5f, 0xFBD0E0), Svg.st(1f, 0xF4B4CC)))
    fill(Svg.circle(120f, 190f, 170f), Svg.radial(Svg.st(0f, 0xFFFDF8, 0.85f), Svg.st(1f, 0xFFFDF8, 0f)))
    fill(Svg.circle(120f, 190f, 44f), Svg.c(0xFFFDF9))
    fill(Svg.band(Svg.wave(560f, 38f, 170f, 0.4f, 24, 10f)), Svg.c(0xF5B5CB))
    fill(Svg.band(Svg.wave(700f, 32f, 195f, 2.0f, 24, 8f)), Svg.c(0xEC99B8))
    fill(Svg.band(Svg.wave(840f, 26f, 220f, 3.8f, 24, 6f)), Svg.c(0xDF7CA3))
    repeat(28) {
        val px = r() * Svg.W
        val py = 120f + r() * 640f
        val pr = 3.5f + r() * 5.5f
        turned(r() * 180f, px, py) {
            fill(Svg.rect(px - pr, py - pr * 0.55f, pr * 2f, pr * 1.1f, pr * 0.55f), Svg.c(if (it % 2 == 0) 0xFFFFFF else 0xFFE0EC), opacity = 0.82f)
        }
    }
}

private val dewdrop: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xD2F4EA), Svg.st(0.5f, 0x9ADBC9), Svg.st(1f, 0x67BEA8)))
    fill(Svg.circle(100f, 210f, 180f), Svg.c(0xF4FFF9), opacity = 0.65f, blur = 44f)
    fill(Svg.circle(370f, 430f, 190f), Svg.c(0x5BD4B8), opacity = 0.55f, blur = 48f)
    fill(Svg.circle(140f, 760f, 200f), Svg.c(0x88E8D8), opacity = 0.55f, blur = 48f)
    fun drop(cx: Float, cy: Float, rad: Float) {
        fill(Svg.circle(cx, cy, rad), Svg.radial(Svg.st(0f, 0xFFFFFF, 0.7f), Svg.st(0.75f, 0xB8F5E4, 0.28f), Svg.st(1f, 0xFFFFFF, 0.65f), cx = 0.35f, cy = 0.3f, r = 0.75f))
        fill(Svg.circle(cx - rad * 0.3f, cy - rad * 0.32f, rad * 0.14f), Svg.c(0xFFFFFF), opacity = 0.85f)
    }
    drop(310f, 230f, 68f); drop(125f, 360f, 48f); drop(340f, 590f, 54f); drop(130f, 720f, 38f)
    ribbons(470f, 0xFFFFFF, 26f, 0.26f, 1.1f, 36f, 180f, 12f, 5f)
}

private val clover: Svg.() -> Unit = {
    val r = Svg.rng(107)
    val sh = Svg.shadow(6f, 12f, 0.12f, 0x164A2B)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xDDF7DF), Svg.st(0.45f, 0xB8EBC0), Svg.st(1f, 0x76C988)))
    fill(Svg.cloud(240f, 180f, 58f), Svg.c(0xFFFFFF), opacity = 0.92f, shadow = sh)
    fill(Svg.cloud(50f, 310f, 48f), Svg.c(0xFFFFFF), opacity = 0.88f, shadow = sh)
    fill(Svg.band(Svg.wave(500f, 44f, 180f, 0.3f, 24, 12f)), Svg.c(0x88D494))
    fill(Svg.band(Svg.wave(630f, 36f, 200f, 2.1f, 24, 10f)), Svg.c(0x5BBE71))
    fill(Svg.band(Svg.wave(770f, 30f, 210f, 3.7f, 24, 8f)), Svg.c(0x3AA156))
    fill(Svg.band(Svg.wave(895f, 22f, 230f, 5.2f, 24, 6f)), Svg.c(0x277E41))
    repeat(6) {
        val x = 40f + r() * 370f
        val y = 660f + r() * 140f
        tree(x, y, 42f + r() * 24f, 0x4CC06A, 0x2F8C4A, 0x4D3624)
    }
}

private val lilac: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xEFE6FF), Svg.st(0.5f, 0xD4C0F7), Svg.st(1f, 0xB195EB)))
    fill(Svg.circle(340f, 190f, 200f), Svg.c(0xFFF2FA), opacity = 0.78f, blur = 48f)
    fill(Svg.circle(90f, 480f, 210f), Svg.c(0xA685ED), opacity = 0.55f, blur = 50f)
    fill(Svg.circle(360f, 800f, 210f), Svg.c(0x8B6CD9), opacity = 0.55f, blur = 50f)
    ribbons(290f, 0xFFFFFF, 34f, 0.32f, 0.6f, 46f, 190f, 14f, 5f)
    ribbons(540f, 0xF5ECFF, 44f, 0.28f, 2.4f, 46f, 190f, 14f, 5f)
    ribbons(780f, 0xFFFFFF, 26f, 0.24f, 4.3f, 46f, 190f, 14f, 5f)
}

private val citrus: Svg.() -> Unit = {
    val sh = Svg.shadow(10f, 14f, 0.18f, 0x8F4008)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFFF4B8), Svg.st(0.55f, 0xFFDC73), Svg.st(1f, 0xFFAE42)))
    fill(Svg.circle(365f, 175f, 155f), Svg.c(0xFF8C24), shadow = sh)
    fill(Svg.circle(365f, 175f, 118f), Svg.c(0xFFE066))
    fill(Svg.circle(365f, 175f, 76f), Svg.c(0xFFF6CC))
    fill(Svg.circle(75f, 420f, 128f), Svg.c(0xFFAA2C), shadow = sh)
    fill(Svg.circle(75f, 420f, 86f), Svg.c(0xFFF099))
    fill(Svg.band(Svg.wave(690f, 34f, 180f, 1.1f, 24, 10f)), Svg.c(0xFF9C2E), shadow = sh)
    fill(Svg.band(Svg.wave(830f, 26f, 200f, 3.0f, 24, 8f)), Svg.c(0xF07B1E))
}

private val reef: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x16A5B8), Svg.st(0.45f, 0x0E7488), Svg.st(1f, 0x074152)))
    fill(Svg.circle(120f, 150f, 200f), Svg.c(0x66F5E8), opacity = 0.65f, blur = 48f)
    fill(Svg.circle(370f, 340f, 180f), Svg.c(0x28D4DC), opacity = 0.6f, blur = 48f)
    ribbons(260f, 0xC8FFF8, 32f, 0.30f, 0.5f, 42f, 165f, 14f, 5f)
    ribbons(440f, 0x8EF2EC, 38f, 0.24f, 2.2f, 42f, 165f, 14f, 5f)
    fill(Svg.band(Svg.wave(710f, 32f, 175f, 0.9f, 24, 12f)), Svg.c(0x0B5668))
    fill(Svg.band(Svg.wave(830f, 26f, 195f, 2.8f, 24, 8f)), Svg.c(0xFF7B63), opacity = 0.32f)
    fill(Svg.band(Svg.wave(870f, 22f, 210f, 4.0f, 24, 6f)), Svg.c(0x063240))
}

private val sunbeam: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFFE9C2), Svg.st(0.5f, 0xFFC57A), Svg.st(1f, 0xF59B4C)))
    fill(Svg.circle(224f, 250f, 260f), Svg.radial(Svg.st(0f, 0xFFFDF0, 0.92f), Svg.st(0.55f, 0xFFE19C, 0.45f), Svg.st(1f, 0xFFE19C, 0f)))
    fill(Svg.circle(224f, 250f, 64f), Svg.c(0xFFFDF2))
    val sh = Svg.shadow(-6f, 12f, 0.14f, 0x8A3E0A)
    fill(Svg.band(Svg.wave(550f, 40f, 210f, 0.5f, 24, 10f)), Svg.c(0xFAB366), shadow = sh)
    fill(Svg.band(Svg.wave(690f, 34f, 230f, 2.2f, 24, 8f)), Svg.c(0xEE9648), shadow = sh)
    fill(Svg.band(Svg.wave(835f, 26f, 240f, 3.9f, 24, 6f)), Svg.c(0xDB7B32), shadow = sh)
}

private val amber: Svg.() -> Unit = {
    val sh = Svg.shadow(-8f, 14f, 0.35f, 0x1A0B02)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x2E1807), Svg.st(0.45f, 0x6B3810), Svg.st(1f, 0x241205)))
    fill(Svg.circle(310f, 260f, 240f), Svg.radial(Svg.st(0f, 0xFFD06A, 0.72f), Svg.st(0.55f, 0xE58E22, 0.25f), Svg.st(1f, 0xE58E22, 0f)))
    fill(Svg.circle(310f, 260f, 54f), Svg.c(0xFFE7A8))
    fill(Svg.band(Svg.wave(490f, 44f, 180f, 0.4f, 24, 12f)), Svg.c(0x8C4C16), shadow = sh)
    fill(Svg.band(Svg.wave(625f, 38f, 195f, 2.0f, 24, 10f)), Svg.c(0x63330D), shadow = sh)
    fill(Svg.band(Svg.wave(760f, 32f, 210f, 3.6f, 24, 8f)), Svg.c(0x422008), shadow = sh)
    fill(Svg.band(Svg.wave(885f, 24f, 225f, 5.1f, 24, 6f)), Svg.c(0x281304), shadow = sh)
}

private val cider: Svg.() -> Unit = {
    val r = Svg.rng(113)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x230D09), Svg.st(0.5f, 0x4E1E14), Svg.st(1f, 0x260F0A)))
    fill(Svg.circle(130f, 240f, 210f), Svg.radial(Svg.st(0f, 0xF08754, 0.52f), Svg.st(1f, 0xF08754, 0f)))
    stars(r, 36, 480f, 0xFFD2A6)
    fill(Svg.band(Svg.ridge(540f, 46f, 8, r, 95f, 0.65f)), Svg.c(0x692A1B))
    fill(Svg.band(Svg.ridge(670f, 34f, 7, r, 60f, 0.3f)), Svg.c(0x4C1D13))
    fill(Svg.band(Svg.ridge(790f, 26f, 7, r)), Svg.c(0x36140D))
    fill(Svg.band(Svg.ridge(900f, 18f, 6, r)), Svg.c(0x240C08))
}

private val birch: Svg.() -> Unit = {
    val r = Svg.rng(114)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xF8F3E8), Svg.st(0.55f, 0xEDE3CF), Svg.st(1f, 0xDFCFAF)))
    fill(Svg.circle(320f, 200f, 180f), Svg.radial(Svg.st(0f, 0xFFFDF6, 0.9f), Svg.st(1f, 0xFFFDF6, 0f)))
    val trunks = floatArrayOf(58f, 26f, 162f, 20f, 286f, 24f, 388f, 28f)
    for (k in trunks.indices step 2) {
        val tx = trunks[k]
        val tw = trunks[k + 1]
        fill(Svg.rect(tx, 0f, tw, Svg.H), Svg.lin(Svg.st(0f, 0xFFFDF9), Svg.st(1f, 0xE2D8C7), x2 = 1f, y2 = 0f))
        repeat(9) { j ->
            val by = 70f + j * 96f + r() * 35f
            fill(Svg.rect(tx + tw * 0.2f, by, tw * 0.55f, 3f, 1.5f), Svg.c(0x8C7D68), opacity = 0.45f)
        }
    }
    fill(Svg.band(Svg.wave(760f, 28f, 190f, 1.4f, 24, 8f)), Svg.c(0xDEC382), opacity = 0.72f)
    fill(Svg.band(Svg.wave(865f, 22f, 210f, 3.2f, 24, 6f)), Svg.c(0xC9A85E), opacity = 0.75f)
}

/* ── New Editorial (14) ── */

private val prism: Svg.() -> Unit = {
    val sh = Svg.shadow(10f, 16f, 0.24f, 0x0C1A52)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x2039B8), Svg.st(0.55f, 0x355DF0), Svg.st(1f, 0x1A2E8C)))
    turned(-22f, 224f, 498f) {
        fill(Svg.rect(-120f, 140f, 680f, 150f, 36f), Svg.lin(Svg.st(0f, 0x45D9F8), Svg.st(1f, 0x2A78F5), x2 = 1f, y2 = 0f), shadow = sh)
        fill(Svg.rect(-80f, 340f, 680f, 130f, 36f), Svg.lin(Svg.st(0f, 0xA86BFF), Svg.st(1f, 0x5248E8), x2 = 1f, y2 = 0f), shadow = sh)
        fill(Svg.rect(-100f, 540f, 680f, 120f, 36f), Svg.lin(Svg.st(0f, 0xFF9F6E), Svg.st(1f, 0xE65C7A), x2 = 1f, y2 = 0f), shadow = sh)
    }
    fill(Svg.rect(0f, 660f, Svg.W, 337f), Svg.lin(Svg.st(0f, 0x18287A, 0f), Svg.st(1f, 0x121F61, 0.65f)))
}

private val opal: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xEFF4FA), Svg.st(0.5f, 0xE4ECF7), Svg.st(1f, 0xD8E2F0)))
    fill(Svg.circle(90f, 210f, 200f), Svg.c(0xB8F0EC), opacity = 0.72f, blur = 52f)
    fill(Svg.circle(360f, 290f, 200f), Svg.c(0xFFD6E6), opacity = 0.74f, blur = 52f)
    fill(Svg.circle(130f, 640f, 210f), Svg.c(0xD4D2FF), opacity = 0.68f, blur = 52f)
    fill(Svg.circle(350f, 840f, 200f), Svg.c(0xFFF0D4), opacity = 0.72f, blur = 52f)
    ribbons(360f, 0xFFFFFF, 40f, 0.42f, 0.8f, 44f, 185f, 14f, 5f)
    ribbons(650f, 0xFFFFFF, 34f, 0.34f, 2.9f, 44f, 185f, 14f, 5f)
}

private val alabaster: Svg.() -> Unit = {
    val sh = Svg.shadow(8f, 14f, 0.14f, 0x6B6254)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFBF8F3), Svg.st(1f, 0xEAE3D7)))
    fill(Svg.rect(58f, 170f, 332f, 460f, 166f), Svg.c(0xF4EFE6), shadow = sh)
    fill(Svg.rect(112f, 240f, 224f, 350f, 112f), Svg.c(0xEFE8DC), shadow = sh)
    fill(Svg.circle(224f, 352f, 52f), Svg.c(0xFFFDF9), shadow = sh)
    fill(Svg.rect(0f, 620f, Svg.W, 377f), Svg.lin(Svg.st(0f, 0xE6DED0), Svg.st(1f, 0xDDD3C3)), shadow = sh)
}

private val matcha: Svg.() -> Unit = {
    val sh = Svg.shadow(-6f, 12f, 0.14f, 0x264A20)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xEBF5E4), Svg.st(0.5f, 0xD4E8C6), Svg.st(1f, 0xB3D4A0)))
    fill(Svg.circle(316f, 210f, 150f), Svg.radial(Svg.st(0f, 0xFFFDF5, 0.9f), Svg.st(1f, 0xFFFDF5, 0f)))
    fill(Svg.circle(316f, 210f, 46f), Svg.c(0xFFFDF6))
    fill(Svg.band(Svg.wave(470f, 40f, 195f, 0.6f, 24, 10f)), Svg.c(0xC2DCAC), shadow = sh)
    fill(Svg.band(Svg.wave(610f, 36f, 210f, 2.4f, 24, 8f)), Svg.c(0x9EC486), shadow = sh)
    fill(Svg.band(Svg.wave(755f, 30f, 225f, 4.1f, 24, 6f)), Svg.c(0x7DA866), shadow = sh)
    fill(Svg.band(Svg.wave(885f, 22f, 240f, 5.4f, 24, 5f)), Svg.c(0x5E8A4B), shadow = sh)
}

private val quartz: Svg.() -> Unit = {
    val sh = Svg.shadow(8f, 14f, 0.14f, 0x7A3D4D)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFCEBF0), Svg.st(0.55f, 0xF3D0DA), Svg.st(1f, 0xE5B2C2)))
    fill(Svg.d("M-20 340L190 120L468 380L250 620Z"), Svg.lin(Svg.st(0f, 0xFFF7FA), Svg.st(1f, 0xF4CBD7)), shadow = sh)
    fill(Svg.d("M180 280L468 180L468 680L220 740Z"), Svg.lin(Svg.st(0f, 0xFBE4EC), Svg.st(1f, 0xE8B5C4)), opacity = 0.85f, shadow = sh)
    fill(Svg.d("M-20 560L260 480L468 760L468 1010L-20 1010Z"), Svg.lin(Svg.st(0f, 0xEBBAC8), Svg.st(1f, 0xD898AC)), shadow = sh)
}

private val obsidian: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x07080C), Svg.st(0.5f, 0x12151E), Svg.st(1f, 0x06070A)))
    fill(Svg.d("M-20 220L270 90L468 420L190 640Z"), Svg.lin(Svg.st(0f, 0x1E2333), Svg.st(1f, 0x0C0E14)))
    stroke(Svg.d("M270 90L468 420"), Svg.c(0x9FB2DC), 2.4f, opacity = 0.55f)
    fill(Svg.d("M-20 580L240 420L468 640L468 1010L-20 1010Z"), Svg.lin(Svg.st(0f, 0x161A26), Svg.st(1f, 0x080A0F)))
    stroke(Svg.d("M-20 580L240 420L468 640"), Svg.c(0x7C8EB8), 1.8f, opacity = 0.45f)
}

private val velvet: Svg.() -> Unit = {
    val sh = Svg.shadow(-8f, 16f, 0.36f, 0x0E0412)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x1B0A22), Svg.st(0.5f, 0x3A1647), Svg.st(1f, 0x18081F)))
    fill(Svg.circle(320f, 220f, 220f), Svg.radial(Svg.st(0f, 0xD45EC2, 0.42f), Svg.st(1f, 0xD45EC2, 0f)))
    fill(Svg.band(Svg.wave(420f, 54f, 175f, 0.6f, 24, 14f)), Svg.c(0x4C1D5C), shadow = sh)
    fill(Svg.band(Svg.wave(575f, 46f, 195f, 2.3f, 24, 12f)), Svg.c(0x381446), shadow = sh)
    fill(Svg.band(Svg.wave(735f, 38f, 215f, 4.0f, 24, 10f)), Svg.c(0x280D33), shadow = sh)
    fill(Svg.band(Svg.wave(880f, 28f, 230f, 5.5f, 24, 8f)), Svg.c(0x1A0822), shadow = sh)
}

private val indigo: Svg.() -> Unit = {
    val r = Svg.rng(122)
    val sh = Svg.shadow(-6f, 12f, 0.32f, 0x060A24)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x0B1130), Svg.st(0.5f, 0x1B296E), Svg.st(1f, 0x0E153D)))
    stars(r, 75, 480f, 0xD4DEFF)
    fill(Svg.circle(130f, 230f, 180f), Svg.radial(Svg.st(0f, 0x5C7CF5, 0.42f), Svg.st(1f, 0x5C7CF5, 0f)))
    fill(Svg.band(Svg.wave(510f, 36f, 150f, 0.2f, 24, 10f)), Svg.c(0x24388C), shadow = sh)
    fill(Svg.band(Svg.wave(635f, 32f, 165f, 1.8f, 24, 8f)), Svg.c(0x1B2B70), shadow = sh)
    fill(Svg.band(Svg.wave(765f, 28f, 180f, 3.4f, 24, 7f)), Svg.c(0x132057), shadow = sh)
    fill(Svg.band(Svg.wave(890f, 22f, 195f, 4.9f, 24, 6f)), Svg.c(0x0C153D), shadow = sh)
}

private val jade: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x0A2B24), Svg.st(0.5f, 0x145748), Svg.st(1f, 0x0B332A)))
    fill(Svg.circle(100f, 220f, 190f), Svg.c(0x3EE0B2), opacity = 0.58f, blur = 50f)
    fill(Svg.circle(360f, 460f, 200f), Svg.c(0x22B592), opacity = 0.55f, blur = 52f)
    fill(Svg.circle(130f, 820f, 200f), Svg.c(0x188C74), opacity = 0.55f, blur = 50f)
    ribbons(300f, 0xC4FFF0, 36f, 0.24f, 0.7f, 48f, 180f, 14f, 5f)
    ribbons(570f, 0x8EF2D8, 44f, 0.20f, 2.5f, 48f, 180f, 14f, 5f)
    ribbons(810f, 0xC4FFF0, 26f, 0.20f, 4.3f, 48f, 180f, 14f, 5f)
}

private val cinder: Svg.() -> Unit = {
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0x171414), Svg.st(0.55f, 0x2E2624), Svg.st(1f, 0x1A1616)))
    fill(Svg.circle(320f, 250f, 190f), Svg.c(0xE0845C), opacity = 0.45f, blur = 54f)
    fill(Svg.circle(90f, 540f, 210f), Svg.c(0x8C7B76), opacity = 0.35f, blur = 54f)
    fill(Svg.circle(340f, 800f, 190f), Svg.c(0xB85E3D), opacity = 0.38f, blur = 54f)
    ribbons(330f, 0xFFD9C7, 36f, 0.18f, 1.0f, 52f, 195f, 16f, 4.5f)
    ribbons(610f, 0xE6D8D3, 48f, 0.15f, 2.9f, 52f, 195f, 16f, 4.5f)
}

private val saffron: Svg.() -> Unit = {
    val sh = Svg.shadow(10f, 16f, 0.22f, 0x4A2204)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFFD95E), Svg.st(0.6f, 0xF5B532), Svg.st(1f, 0xE0921B)))
    fill(Svg.rect(48f, 150f, 230f, 380f, 115f), Svg.c(0x3D1D08), shadow = sh)
    fill(Svg.circle(330f, 350f, 110f), Svg.c(0xFFF3C4), shadow = sh)
    fill(Svg.circle(164f, 280f, 54f), Svg.c(0xFFBD2E))
    fill(Svg.band(Svg.wave(710f, 32f, 190f, 0.7f, 24, 10f)), Svg.c(0xC97614), shadow = sh)
    fill(Svg.band(Svg.wave(845f, 24f, 210f, 2.6f, 24, 8f)), Svg.c(0x3D1D08), shadow = sh)
}

private val coral: Svg.() -> Unit = {
    val sh = Svg.shadow(10f, 16f, 0.22f, 0x6B121C)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xFF6B5E), Svg.st(0.55f, 0xE8464C), Svg.st(1f, 0xC42B3A)))
    fill(Svg.circle(340f, 210f, 145f), Svg.c(0xFFE6DC), shadow = sh)
    fill(Svg.circle(96f, 380f, 120f), Svg.c(0xFF9E8A), shadow = sh)
    turned(20f, 300f, 540f) { fill(Svg.rect(200f, 470f, 210f, 96f, 48f), Svg.c(0x8F1826), shadow = sh) }
    fill(Svg.band(Svg.wave(740f, 34f, 185f, 1.3f, 24, 10f)), Svg.c(0xA61E2E), shadow = sh)
    fill(Svg.band(Svg.wave(875f, 24f, 205f, 3.2f, 24, 6f)), Svg.c(0x781220))
}

private val terracotta: Svg.() -> Unit = {
    val sh = Svg.shadow(-6f, 12f, 0.16f, 0x5E2819)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xF7E4DA), Svg.st(0.55f, 0xE8C0AE), Svg.st(1f, 0xD4937A)))
    fill(Svg.circle(125f, 210f, 140f), Svg.radial(Svg.st(0f, 0xFFF7F0, 0.85f), Svg.st(1f, 0xFFF7F0, 0f)))
    fill(Svg.circle(125f, 210f, 44f), Svg.c(0xFFF6EE))
    fill(Svg.band(Svg.wave(470f, 42f, 195f, 0.4f, 24, 10f)), Svg.c(0xDF9E84), shadow = sh)
    fill(Svg.band(Svg.wave(615f, 36f, 215f, 2.2f, 24, 8f)), Svg.c(0xC97A5E), shadow = sh)
    fill(Svg.band(Svg.wave(760f, 30f, 225f, 3.9f, 24, 6f)), Svg.c(0xAD5E45), shadow = sh)
    fill(Svg.band(Svg.wave(890f, 22f, 240f, 5.1f, 24, 5f)), Svg.c(0x8C4532), shadow = sh)
}

private val slate: Svg.() -> Unit = {
    val r = Svg.rng(128)
    val sh = Svg.shadow(-6f, 12f, 0.16f, 0x1D2838)
    fill(Svg.rect(), Svg.lin(Svg.st(0f, 0xDAE2EC), Svg.st(0.5f, 0xB8C6D6), Svg.st(1f, 0x8E9FB3)))
    fill(Svg.circle(310f, 200f, 145f), Svg.radial(Svg.st(0f, 0xF7FAFF, 0.8f), Svg.st(1f, 0xF7FAFF, 0f)))
    fill(Svg.circle(310f, 200f, 36f), Svg.c(0xF5F8FC))
    fill(Svg.band(Svg.ridge(510f, 38f, 8, r, 75f, 0.35f)), Svg.c(0x9EAEBF), shadow = sh)
    fill(Svg.band(Svg.ridge(640f, 30f, 7, r, 50f, 0.7f)), Svg.c(0x7E90A6), shadow = sh)
    fill(Svg.band(Svg.ridge(775f, 24f, 7, r)), Svg.c(0x63768C), shadow = sh)
    fill(Svg.band(Svg.ridge(895f, 18f, 6, r)), Svg.c(0x4B5C70), shadow = sh)
}

private fun w(id: String, focus: Float, base: Int, seed: Int, scene: Svg.() -> Unit) =
    Wallpaper(id, focus, base or 0xFF000000.toInt(), seed or 0xFF000000.toInt()) { svg(scene) }

/** The wallpapers of the swatch-fan looks with custom scenes, by look id. */
internal val MORE_WALLPAPERS: List<Wallpaper> = listOf(
    w("linen", 0.50f, 0xF3ECDF, 0xB9A889, linen),
    w("sky", 0.60f, 0xB5D8F6, 0x8FC4F4, sky),
    w("peach", 0.52f, 0xFFC4AE, 0xFF9F92, peach),
    w("mint", 0.60f, 0x84CDB0, 0x3F9C7D, mint),
    w("midnight", 0.56f, 0x101E44, 0x1D2F66, midnight),
    w("ember", 0.62f, 0x2A0D07, 0xE0552A, ember),
    w("forest", 0.50f, 0x15382B, 0x1D4A3A, forest),
    w("carbon", 0.58f, 0x1E1E22, 0x5C5C66, carbon),
    w("lagoon", 0.50f, 0x19A3A0, 0x19B3A6, lagoon),
    w("rose", 0.58f, 0xFFA9BF, 0xFF7FA8, rose),
    w("smoke", 0.56f, 0x272B38, 0x4D5A80, smoke),
    w("signal", 0.56f, 0xFFD92E, 0xFFD92E, signal),
    w("cobalt", 0.50f, 0x1F46D6, 0x1F46D6, cobalt),
    w("pop", 0.56f, 0xFF4F8B, 0xFF4F8B, pop),
    w("stencil", 0.52f, 0xD9C9B0, 0xD93A2B, stencil),
    w("fog", 0.45f, 0xB8BCC4, 0x8F96A2, fog),
    w("sand", 0.58f, 0xE3CAA0, 0xBF9862, sand),
    w("dusk", 0.50f, 0x6A4A78, 0x4A3A6B, dusk),
    w("maple", 0.50f, 0xF0A868, 0xE6472E, maple),
    w("aurora", 0.56f, 0x0C2540, 0x39F0B0, aurora),
    w("shore", 0.56f, 0x7FD0E6, 0x2AA9C9, shore),
    // Expanded Seasonal (14)
    w("glacier", 0.56f, 0xB8E0F4, 0x4EA3D8, glacier),
    w("hearth", 0.58f, 0x2A120B, 0xE87A3E, hearth),
    w("solstice", 0.54f, 0x141B3D, 0x6E88E8, solstice),
    w("evergreen", 0.52f, 0x12362C, 0x2E7D60, evergreen),
    w("blossom", 0.54f, 0xFAD4E2, 0xE67CA0, blossom),
    w("dewdrop", 0.52f, 0x9ED8C8, 0x39A88E, dewdrop),
    w("clover", 0.56f, 0x7EC88B, 0x389E58, clover),
    w("lilac", 0.54f, 0xCFC2F2, 0x8F70DE, lilac),
    w("citrus", 0.54f, 0xFFE38A, 0xFF9124, citrus),
    w("reef", 0.52f, 0x106B7D, 0x1FBFC0, reef),
    w("sunbeam", 0.56f, 0xFFD094, 0xF09B2A, sunbeam),
    w("amber", 0.56f, 0x4A260D, 0xDE8E22, amber),
    w("cider", 0.56f, 0x38160E, 0xC85A32, cider),
    w("birch", 0.52f, 0xEDE5D6, 0xC9A44E, birch),
    // New Editorial (14)
    w("prism", 0.52f, 0x2B4CD6, 0x4068F0, prism),
    w("opal", 0.52f, 0xE6EAF2, 0x7BA6D6, opal),
    w("alabaster", 0.54f, 0xEFEAE0, 0xBDB4A4, alabaster),
    w("matcha", 0.54f, 0xB8D6A4, 0x629652, matcha),
    w("quartz", 0.52f, 0xF2CED6, 0xD8889A, quartz),
    w("obsidian", 0.54f, 0x10131A, 0x607094, obsidian),
    w("velvet", 0.54f, 0x2B1133, 0xB64AA0, velvet),
    w("indigo", 0.54f, 0x131D4A, 0x4B6AE8, indigo),
    w("jade", 0.52f, 0x114539, 0x2FB590, jade),
    w("cinder", 0.56f, 0x2B2423, 0xD4744E, cinder),
    w("saffron", 0.52f, 0xF5C242, 0xE89B1E, saffron),
    w("coral", 0.54f, 0xD93E48, 0xE8484E, coral),
    w("terracotta", 0.54f, 0xD99A82, 0xC46B52, terracotta),
    w("slate", 0.54f, 0x9EADBE, 0x5D6F85, slate),
)
