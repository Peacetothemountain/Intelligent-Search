package com.pixel.intelligentsearch.core.util

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.Drawable
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import java.util.Locale
import kotlin.math.sqrt

/**
 * Provides official-grade Material outline & monochrome icons for Android applications.
 * Conforms apps lacking native monochrome layers (e.g. 2048, Test Kitchen, APKMirror,
 * Arby's, Burger King, Coverage, Flow) to the system-wide Material You outline design.
 */
object MaterialOutlineManager {

    /**
     * Generates a Material outline monochrome icon for the given application. Not cached here: the only caller
     * (AppIconLoader) caches the finished icon.
     */
    fun getMaterialOutlineIcon(
        context: Context,
        packageName: String,
        appLabel: String? = null,
        fallbackDrawable: Drawable? = null
    ): Bitmap? {
        // 1. Check precision handcrafted vector registry
        getPrecisionOutline(packageName.lowercase(Locale.ROOT), appLabel?.lowercase(Locale.ROOT) ?: "")?.let { return it }

        // 2. Algorithmic silhouette extraction from app drawable
        val sourceDrawable = fallbackDrawable ?: try {
            context.packageManager.getApplicationIcon(packageName)
        } catch (e: Exception) {
            null
        }

        return sourceDrawable?.let { extractMonochromeSilhouette(it) }
    }

    private enum class PrecisionOutline {
        GAME_2048, TEST_KITCHEN, APK_MIRROR, ARBYS, BURGER_KING, COVERAGE, FLOW
    }

    private fun matchPrecisionOutline(pkg: String, label: String): PrecisionOutline? = when {
        pkg.contains("2048") || pkg.contains("twozerofoureight") || label.contains("2048") -> PrecisionOutline.GAME_2048
        pkg.contains("tailwind") || pkg.contains("testkitchen") || label.contains("test kitchen") -> PrecisionOutline.TEST_KITCHEN
        pkg.contains("apkmirror") || label.contains("apkmirror") -> PrecisionOutline.APK_MIRROR
        pkg.contains("arbys") || label.contains("arby's") || label.contains("arbys") -> PrecisionOutline.ARBYS
        pkg.contains("burgerking") || label.contains("burger king") || label.contains("burgerking") -> PrecisionOutline.BURGER_KING
        pkg.endsWith(".coverage") || label == "coverage" -> PrecisionOutline.COVERAGE
        // Exact names only: "flow" alone also matched Stack Overflow, Microsoft Flow, workflow apps...
        pkg.contains("bigduckgames") || label == "flow" || label == "flow free" -> PrecisionOutline.FLOW
        else -> null
    }

    /**
     * High-fidelity Material You outline vector paths for popular and requested apps.
     */
    private fun getPrecisionOutline(pkg: String, label: String): Bitmap? {
        val kind = matchPrecisionOutline(pkg, label) ?: return null
        val size = 108
        val bitmap = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 4.5f
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        when (kind) {
            PrecisionOutline.GAME_2048 -> {
                // Outer rounded tile
                canvas.drawRoundRect(RectF(22f, 22f, 86f, 86f), 16f, 16f, strokePaint)
                // Internal grid 2x2 cells
                canvas.drawRoundRect(RectF(28f, 28f, 51f, 51f), 8f, 8f, strokePaint)
                canvas.drawRoundRect(RectF(57f, 28f, 80f, 51f), 8f, 8f, strokePaint)
                canvas.drawRoundRect(RectF(28f, 57f, 51f, 80f), 8f, 8f, strokePaint)
                canvas.drawRoundRect(RectF(57f, 57f, 80f, 80f), 8f, 8f, strokePaint)
                // Center accent dots representing dice/tiles
                canvas.drawCircle(39.5f, 39.5f, 3f, fillPaint)
                canvas.drawCircle(68.5f, 68.5f, 3f, fillPaint)
            }

            PrecisionOutline.TEST_KITCHEN -> {
                // Erlenmeyer Chemistry Flask
                val flaskPath = PathParser.createPathFromPathData(
                    "M 48 24 L 60 24 M 51 24 L 51 40 L 30 76 C 27 82 32 86 38 86 L 70 86 C 76 86 81 82 78 76 L 57 40 L 57 24"
                )
                canvas.drawPath(flaskPath, strokePaint)
                // Fluid line
                val fluidPath = PathParser.createPathFromPathData("M 38 68 C 46 64 62 72 70 68")
                canvas.drawPath(fluidPath, strokePaint)
                // Sparkle at top right
                val sparklePath = PathParser.createPathFromPathData(
                    "M 74 24 L 76.5 31.5 L 84 34 L 76.5 36.5 L 74 44 L 71.5 36.5 L 64 34 L 71.5 31.5 Z"
                )
                canvas.drawPath(sparklePath, fillPaint)
            }

            PrecisionOutline.APK_MIRROR -> {
                // APK Package / Download Box with M & Down Arrow
                val boxPath = PathParser.createPathFromPathData(
                    "M 30 40 L 54 26 L 78 40 L 78 72 L 54 86 L 30 72 Z"
                )
                canvas.drawPath(boxPath, strokePaint)
                // Internal 'M' ribbon & downward download arrow
                val arrowPath = PathParser.createPathFromPathData(
                    "M 54 36 L 54 64 M 44 54 L 54 64 L 64 54"
                )
                canvas.drawPath(arrowPath, strokePaint)
            }

            PrecisionOutline.ARBYS -> {
                // Signature 10-Gallon Cowboy Hat Outline
                val hatPath = PathParser.createPathFromPathData(
                    "M 24 76 C 36 78 46 80 54 80 C 62 80 72 78 84 76 C 88 74 86 68 80 70 C 72 72 64 74 54 74 C 44 74 36 72 28 70 C 22 68 20 74 24 76 Z"
                )
                canvas.drawPath(hatPath, strokePaint)
                val crownPath = PathParser.createPathFromPathData(
                    "M 38 72 C 34 56 36 40 42 28 C 46 22 50 26 54 32 C 58 26 62 22 66 28 C 72 40 74 56 70 72"
                )
                canvas.drawPath(crownPath, strokePaint)
            }

            PrecisionOutline.BURGER_KING -> {
                // Top Bun dome
                val topBun = PathParser.createPathFromPathData(
                    "M 26 48 C 26 30 38 24 54 24 C 70 24 82 30 82 48 Z"
                )
                canvas.drawPath(topBun, strokePaint)
                // Bottom Bun curve
                val bottomBun = PathParser.createPathFromPathData(
                    "M 28 66 C 28 78 40 84 54 84 C 68 84 80 78 80 66 Z"
                )
                canvas.drawPath(bottomBun, strokePaint)
                // "BK" stylized patty line
                val pattyLine = PathParser.createPathFromPathData(
                    "M 34 57 L 74 57"
                )
                canvas.drawPath(pattyLine, strokePaint)
            }

            PrecisionOutline.COVERAGE -> {
                // Central antenna mast
                canvas.drawLine(54f, 36f, 54f, 84f, strokePaint)
                canvas.drawCircle(54f, 32f, 4f, fillPaint)
                // Radiating concentric signal arcs left & right
                val arcsPath = PathParser.createPathFromPathData(
                    "M 44 40 C 38 48 38 60 44 68 M 34 32 C 24 44 24 64 34 76 M 64 40 C 70 48 70 60 64 68 M 74 32 C 84 44 84 64 74 76"
                )
                canvas.drawPath(arcsPath, strokePaint)
            }

            PrecisionOutline.FLOW -> {
                // Connected terminal nodes and curved fluid pipe
                val pipePath = PathParser.createPathFromPathData(
                    "M 32 36 L 64 36 C 74 36 76 46 76 56 L 76 72"
                )
                canvas.drawPath(pipePath, strokePaint)
                // Terminals
                canvas.drawCircle(32f, 36f, 7f, fillPaint)
                canvas.drawCircle(76f, 72f, 7f, fillPaint)
                // Complementary secondary path
                val secPath = PathParser.createPathFromPathData(
                    "M 36 72 L 50 72 C 58 72 58 60 50 60"
                )
                canvas.drawPath(secPath, strokePaint)
                canvas.drawCircle(36f, 72f, 5f, fillPaint)
            }
        }

        return bitmap
    }

    /**
     * Algorithmic silhouette & outline extractor for arbitrary applications.
     * Takes the foreground layer or raw icon, isolates the logo from the icon's own plate (a rounded square or circle
     * of one color, as old-style icons draw) or from transparency, and constructs an antialiased monochrome
     * silhouette mask compatible with Material You. Null when no logo can be told apart from its plate: the caller
     * then shows the full-color icon, never a blank plate.
     */
    fun extractMonochromeSilhouette(drawable: Drawable): Bitmap? =
        extractMonochromeSilhouetteInternal(
            drawable = drawable,
            isAdaptiveLayer = drawable is AdaptiveIconDrawable
        )

    private fun extractMonochromeSilhouetteInternal(drawable: Drawable, isAdaptiveLayer: Boolean): Bitmap? {
        return try {
            val sourceDrawable = if (drawable is AdaptiveIconDrawable) {
                drawable.foreground ?: drawable
            } else {
                drawable
            }

            val srcSize = 108
            val pixels = IntArray(srcSize * srcSize)
            val srcBitmap = renderSquareDrawable(sourceDrawable, srcSize)
            try {
                srcBitmap.getPixels(pixels, 0, srcSize, 0, 0, srcSize, srcSize)
            } finally {
                srcBitmap.recycle()
            }

            silhouetteBitmapFromPixels(pixels, srcSize, isAdaptiveLayer = isAdaptiveLayer)
        } catch (e: Exception) {
            null
        }
    }

    /**
     * Evaluates an adaptive icon's monochrome layer in a single rasterization pass: if it is actually a full-color
     * picture, extracts its silhouette directly from the rendered pixels; otherwise returns the rendered bitmap.
     */
    internal fun resolveMonochromeLayer(monochrome: Drawable, maxPx: Int = 192): Bitmap? = try {
        val rawW = if (monochrome.intrinsicWidth > 0) monochrome.intrinsicWidth else 108
        val rawH = if (monochrome.intrinsicHeight > 0) monochrome.intrinsicHeight else 108
        val largest = maxOf(rawW, rawH)
        val (width, height) = if (largest <= maxPx) {
            rawW to rawH
        } else {
            val ratio = maxPx.toFloat() / largest
            (rawW * ratio).toInt().coerceAtLeast(1) to (rawH * ratio).toInt().coerceAtLeast(1)
        }
        val rendered = createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val savedBounds = Rect(monochrome.bounds)
        try {
            monochrome.setBounds(0, 0, width, height)
            monochrome.draw(Canvas(rendered))
        } finally {
            monochrome.setBounds(savedBounds)
        }
        val pixels = IntArray(width * height)
        rendered.getPixels(pixels, 0, width, 0, 0, width, height)
        if (isColorPicturePixels(pixels)) {
            rendered.recycle()
            if (width == height) {
                silhouetteBitmapFromPixels(pixels, width, isAdaptiveLayer = true)
            } else {
                extractMonochromeSilhouetteInternal(monochrome, isAdaptiveLayer = true)
            }
        } else {
            rendered
        }
    } catch (_: Exception) {
        null
    }

    private fun renderSquareDrawable(drawable: Drawable, size: Int): Bitmap {
        val bitmap = createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val savedBounds = Rect(drawable.bounds)
        try {
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
        } finally {
            drawable.setBounds(savedBounds)
        }
        return bitmap
    }

    /**
     * Whether [silhouette] extends substantially beyond Android's 72/108 adaptive safe zone (with a small
     * visual overshoot allowance to ~78% of the canvas), indicating an unpadded full-bleed layer that still
     * needs the 0.72x inset scale.
     */
    private fun exceedsAdaptiveSafeZone(silhouette: IntArray, size: Int): Boolean {
        val bounds = opaqueBounds(silhouette, size) ?: return false
        val margin = size * 0.11f
        val maxSpan = size * 0.78f
        val width = bounds[2] - bounds[0] + 1
        val height = bounds[3] - bounds[1] + 1
        return width > maxSpan ||
            height > maxSpan ||
            bounds[0] < margin ||
            bounds[1] < margin ||
            bounds[2] > size - 1 - margin ||
            bounds[3] > size - 1 - margin
    }

    private fun silhouetteBitmapFromPixels(
        pixels: IntArray,
        srcSize: Int,
        isAdaptiveLayer: Boolean
    ): Bitmap? {
        val silhouette = silhouetteFromPixels(pixels, srcSize) ?: return null

        val outBitmap = createBitmap(srcSize, srcSize, Bitmap.Config.ARGB_8888)
        val shouldInsetScale = !isAdaptiveLayer || exceedsAdaptiveSafeZone(silhouette, srcSize)
        if (!shouldInsetScale) {
            return try {
                outBitmap.setPixels(silhouette, 0, srcSize, 0, 0, srcSize, srcSize)
                outBitmap
            } catch (t: Throwable) {
                outBitmap.recycle()
                throw t
            }
        }

        return try {
            outBitmap.setPixels(silhouette, 0, srcSize, 0, 0, srcSize, srcSize)

            // Scale full-bleed legacy icons or oversized silhouettes into the inner 72dp safe zone of the 108dp canvas.
            val scaled = createBitmap(srcSize, srcSize, Bitmap.Config.ARGB_8888)
            try {
                val finalCanvas = Canvas(scaled)
                val matrix = Matrix().apply {
                    postScale(0.72f, 0.72f, srcSize / 2f, srcSize / 2f)
                }
                finalCanvas.drawBitmap(outBitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                scaled
            } catch (t: Throwable) {
                scaled.recycle()
                throw t
            }
        } finally {
            outBitmap.recycle()
        }
    }

    /**
     * Whether an app's monochrome layer is really a full-color picture: some apps (Pizza Hut) declare their colored
     * foreground as their monochrome icon, which tinted in one color draws as a blank plate. A true monochrome layer
     * is drawn in one color, its shape in its transparency.
     */
    fun isColorPicture(drawable: Drawable): Boolean = try {
        val size = 108
        val pixels = IntArray(size * size)
        val bitmap = renderSquareDrawable(drawable, size)
        try {
            bitmap.getPixels(pixels, 0, size, 0, 0, size, size)
        } finally {
            bitmap.recycle()
        }
        isColorPicturePixels(pixels)
    } catch (e: Exception) {
        false
    }

    /** Primitive histogram check (zero boxing, integer squared distance > 60^2 = 3600). */
    internal fun isColorPicturePixels(pixels: IntArray): Boolean {
        val counts = IntArray(4096)
        val firstPixel = IntArray(4096)
        var opaqueCount = 0
        var bestCount = 0
        var bestBucket = -1
        for (p in pixels) {
            if ((p ushr 24) >= 128) {
                opaqueCount++
                val bucket = (((p ushr 20) and 0xF) shl 8) or (((p ushr 12) and 0xF) shl 4) or ((p ushr 4) and 0xF)
                val nextCount = counts[bucket] + 1
                if (nextCount == 1) firstPixel[bucket] = p
                counts[bucket] = nextCount
                if (nextCount > bestCount) {
                    bestCount = nextCount
                    bestBucket = bucket
                }
            }
        }
        if (opaqueCount == 0 || bestBucket < 0) return false
        val main = firstPixel[bestBucket]
        val mainR = (main ushr 16) and 0xFF
        val mainG = (main ushr 8) and 0xFF
        val mainB = main and 0xFF
        var far = 0
        for (p in pixels) {
            if ((p ushr 24) >= 128) {
                val dr = ((p ushr 16) and 0xFF) - mainR
                val dg = ((p ushr 8) and 0xFF) - mainG
                val db = (p and 0xFF) - mainB
                if (dr * dr + dg * dg + db * db > 3600) {
                    far++
                }
            }
        }
        return far >= opaqueCount * 0.08f
    }

    /**
     * The white silhouette (ARGB, [size] square) of the logo in an icon's [pixels]. An icon drawn on a plate of one
     * color keeps what differs from that plate; one already isolated by transparency keeps its shape, with high
     * contrast details cut out. Null when the result would be a blank plate or nothing at all.
     */
    internal fun silhouetteFromPixels(pixels: IntArray, size: Int): IntArray? {
        val bounds = opaqueBounds(pixels, size) ?: return null
        val plate = plateOf(pixels, size, bounds)
        val fromPlate = plate?.let { logoOnPlate(pixels, size, it) }?.takeIf { isUsable(it, size) }
        if (fromPlate != null) return fromPlate
        return logoByAlpha(pixels).takeIf { isUsable(it, size) }
    }

    /** The box around the icon's opaque pixels, as (left, top, right, bottom) inclusive; null when it has none. */
    private fun opaqueBounds(pixels: IntArray, size: Int): IntArray? {
        var left = size
        var top = size
        var right = -1
        var bottom = -1
        for (y in 0 until size) for (x in 0 until size) {
            if (Color.alpha(pixels[y * size + x]) >= 128) {
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        return if (right < 0) null else intArrayOf(left, top, right, bottom)
    }

    /**
     * The plate the logo sits on, if the icon has one: sampled along a ring a tenth of the way into the icon's opaque
     * box, where a plate shows and a logo rarely reaches. Most of the ring must be opaque, and fit one flat color or a
     * gentle gradient (as Geeni's light-to-dark blue).
     */
    private fun plateOf(pixels: IntArray, size: Int, bounds: IntArray): Plate? {
        val width = bounds[2] - bounds[0] + 1
        val height = bounds[3] - bounds[1] + 1
        if (width < size * 0.4f || height < size * 0.4f) return null
        val l = bounds[0] + (width * 0.1f).toInt().coerceAtLeast(1)
        val r = bounds[2] - (width * 0.1f).toInt().coerceAtLeast(1)
        val t = bounds[1] + (height * 0.1f).toInt().coerceAtLeast(1)
        val b = bounds[3] - (height * 0.1f).toInt().coerceAtLeast(1)
        if (r <= l || b <= t) return null
        // Pack (x, y) into a single primitive Int: (y shl 16) or x.
        val ring = IntArray((r - l + 1) * 2 + (b - t + 1) * 2)
        var ringCount = 0
        for (x in l..r) {
            ring[ringCount++] = (t shl 16) or x
            ring[ringCount++] = (b shl 16) or x
        }
        for (y in t..b) {
            ring[ringCount++] = (y shl 16) or l
            ring[ringCount++] = (y shl 16) or r
        }
        val opaque = IntArray(ringCount)
        var opaqueCount = 0
        for (i in 0 until ringCount) {
            val packed = ring[i]
            val x = packed and 0xFFFF
            val y = packed ushr 16
            if ((pixels[y * size + x] ushr 24) >= 200) {
                opaque[opaqueCount++] = packed
            }
        }
        if (opaqueCount < ringCount / 2) return null
        // Fit, then fit again without what the logo put on the ring; most of the ring must match the plate.
        val first = Plate.fit(opaque, opaqueCount, pixels, size) ?: return null
        val onPlate = IntArray(opaqueCount)
        var onPlateCount = 0
        val thresh48Sq = 48f * 48f
        for (i in 0 until opaqueCount) {
            val packed = opaque[i]
            val x = packed and 0xFFFF
            val y = packed ushr 16
            if (first.distanceSq(pixels[y * size + x], x, y) <= thresh48Sq) {
                onPlate[onPlateCount++] = packed
            }
        }
        val plate = Plate.fit(onPlate, onPlateCount, pixels, size) ?: return null
        var matching = 0
        val thresh36Sq = 36f * 36f
        for (i in 0 until opaqueCount) {
            val packed = opaque[i]
            val x = packed and 0xFFFF
            val y = packed ushr 16
            if (plate.distanceSq(pixels[y * size + x], x, y) <= thresh36Sq) {
                matching++
            }
        }
        return plate.takeIf { matching >= opaqueCount * 0.7f }
    }

    /** A plate's color across the icon, per channel c(x, y) = a + b·x + d·y: a flat color, or a linear gradient. */
    private class Plate(
        private val r0: Float, private val rx: Float, private val ry: Float,
        private val g0: Float, private val gx: Float, private val gy: Float,
        private val b0: Float, private val bx: Float, private val by: Float
    ) {
        fun distanceSq(p: Int, x: Int, y: Int): Float {
            val dr = ((p ushr 16) and 0xFF) - (r0 + rx * x + ry * y)
            val dg = ((p ushr 8) and 0xFF) - (g0 + gx * x + gy * y)
            val db = (p and 0xFF) - (b0 + bx * x + by * y)
            return dr * dr + dg * dg + db * db
        }

        companion object {
            /** The least-squares plate through the colors at [points] (packed as `(y shl 16) or x`); null when too few to fit. */
            fun fit(points: IntArray, count: Int, pixels: IntArray, size: Int): Plate? {
                if (count < 8) return null
                val n = count.toDouble()
                var sx = 0.0; var sy = 0.0; var sxx = 0.0; var syy = 0.0; var sxy = 0.0
                var sr = 0.0; var sxr = 0.0; var syr = 0.0
                var sg = 0.0; var sxg = 0.0; var syg = 0.0
                var sb = 0.0; var sxb = 0.0; var syb = 0.0
                for (i in 0 until count) {
                    val packed = points[i]
                    val x = packed and 0xFFFF
                    val y = packed ushr 16
                    val p = pixels[y * size + x]
                    val r = ((p ushr 16) and 0xFF).toDouble()
                    val g = ((p ushr 8) and 0xFF).toDouble()
                    val b = (p and 0xFF).toDouble()
                    sx += x; sy += y; sxx += x * x; syy += y * y; sxy += x * y
                    sr += r; sxr += x * r; syr += y * r
                    sg += g; sxg += x * g; syg += y * g
                    sb += b; sxb += x * b; syb += y * b
                }
                val sxxSyyMinusSxy2 = sxx * syy - sxy * sxy
                val det = n * sxxSyyMinusSxy2 - sx * (sx * syy - sxy * sy) + sy * (sx * sxy - sxx * sy)
                if (kotlin.math.abs(det) < 1e-6) {
                    return Plate(
                        (sr / n).toFloat(), 0f, 0f,
                        (sg / n).toFloat(), 0f, 0f,
                        (sb / n).toFloat(), 0f, 0f
                    )
                }
                val invDet = 1.0 / det
                val ra = (sr * sxxSyyMinusSxy2 - sx * (sxr * syy - sxy * syr) + sy * (sxr * sxy - sxx * syr)) * invDet
                val rb = (n * (sxr * syy - sxy * syr) - sr * (sx * syy - sxy * sy) + sy * (sx * syr - sxr * sy)) * invDet
                val rd = (n * (sxx * syr - sxr * sxy) - sx * (sx * syr - sxr * sy) + sr * (sx * sxy - sxx * sy)) * invDet
                val ga = (sg * sxxSyyMinusSxy2 - sx * (sxg * syy - sxy * syg) + sy * (sxg * sxy - sxx * syg)) * invDet
                val gb = (n * (sxg * syy - sxy * syg) - sg * (sx * syy - sxy * sy) + sy * (sx * syg - sxg * sy)) * invDet
                val gd = (n * (sxx * syg - sxg * sxy) - sx * (sx * syg - sxg * sy) + sg * (sx * sxy - sxx * sy)) * invDet
                val ba = (sb * sxxSyyMinusSxy2 - sx * (sxb * syy - sxy * syb) + sy * (sxb * sxy - sxx * syb)) * invDet
                val bb = (n * (sxb * syy - sxy * syb) - sb * (sx * syy - sxy * sy) + sy * (sx * syb - sxb * sy)) * invDet
                val bd = (n * (sxx * syb - sxb * sxy) - sx * (sx * syb - sxb * sy) + sb * (sx * sxy - sxx * sy)) * invDet
                return Plate(
                    ra.toFloat(), rb.toFloat(), rd.toFloat(),
                    ga.toFloat(), gb.toFloat(), gd.toFloat(),
                    ba.toFloat(), bb.toFloat(), bd.toFloat()
                )
            }
        }
    }

    /** What differs from the [plate], in white, as opaque as it differs (and as the pixel itself is). */
    private fun logoOnPlate(pixels: IntArray, size: Int, plate: Plate): IntArray {
        val threshSq = 42f * 42f
        return IntArray(pixels.size) { i ->
            val p = pixels[i]
            val a = p ushr 24
            if (a < 30) {
                Color.TRANSPARENT
            } else {
                val distSq = plate.distanceSq(p, i % size, i / size)
                if (distSq <= threshSq) {
                    Color.TRANSPARENT
                } else {
                    val diff = sqrt(distSq)
                    val alphaFactor = ((diff - 42f) / 30f).coerceIn(0f, 1f)
                    Color.argb((a * alphaFactor).toInt(), 255, 255, 255)
                }
            }
        }
    }

    /** A logo already isolated by transparency: its shape, with dark details on a light body (or the reverse) cut out. */
    private fun logoByAlpha(pixels: IntArray): IntArray {
        var minLum = 255f
        var maxLum = 0f
        var avgLum = 0f
        var count = 0
        for (p in pixels) {
            if (Color.alpha(p) > 40) {
                val lum = luminance(p)
                if (lum < minLum) minLum = lum
                if (lum > maxLum) maxLum = lum
                avgLum += lum
                count++
            }
        }
        if (count > 0) avgLum /= count
        val hasHighContrastCutout = (maxLum - minLum) > 70f
        return IntArray(pixels.size) { i ->
            val p = pixels[i]
            val a = Color.alpha(p)
            val isCutout = hasHighContrastCutout && if (avgLum > 128) luminance(p) < avgLum - 40 else luminance(p) > avgLum + 40
            if (a < 30 || isCutout) Color.TRANSPARENT else Color.argb(a, 255, 255, 255)
        }
    }

    private fun luminance(p: Int) = 0.299f * Color.red(p) + 0.587f * Color.green(p) + 0.114f * Color.blue(p)

    /**
     * Whether a [silhouette] shows a logo: something is there, and it is not a large shape filled nearly solid (a
     * plate whose logo was lost, which tinted would draw as a blank square or circle).
     */
    private fun isUsable(silhouette: IntArray, size: Int): Boolean {
        var ink = 0f
        var left = size
        var top = size
        var right = -1
        var bottom = -1
        for (y in 0 until size) for (x in 0 until size) {
            val a = Color.alpha(silhouette[y * size + x])
            if (a > 0) {
                ink += a / 255f
                if (x < left) left = x
                if (x > right) right = x
                if (y < top) top = y
                if (y > bottom) bottom = y
            }
        }
        if (right < 0 || ink < size * size * 0.01f) return false
        val boxWidth = right - left + 1
        val boxHeight = bottom - top + 1
        val large = boxWidth > size * 0.5f && boxHeight > size * 0.5f
        // A filled square fills its box fully, a filled circle about 79% of it.
        return !(large && ink / (boxWidth * boxHeight) > 0.72f)
    }
}
