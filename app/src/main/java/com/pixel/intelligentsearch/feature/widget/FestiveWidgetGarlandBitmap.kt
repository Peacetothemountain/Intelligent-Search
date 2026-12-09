package com.pixel.intelligentsearch.feature.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withTranslation
import kotlin.math.PI
import kotlin.math.atan2

/**
 * Pixel-exact, width-aware bitmap renderer for the home-screen widget pine garland & C9 teardrop fairy
 * lights in [com.pixel.intelligentsearch.core.theme.ThemeMode.FESTIVE] and
 * [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 *
 * Drawing per responsive width bucket avoids `scaleType="fitXY"` oval distortion across narrow (2-cell)
 * and wide (5-cell / Pixel dock / foldable) widgets, and insets the garland endpoints safely inside the
 * rounded capsule corners so `clipToOutline="true"` never clips the holly sprig, ribbon bow, or bulbs.
 */
internal object FestiveWidgetGarlandBitmap {

    private const val HEIGHT_DP = 22f
    private const val RENDER_SCALE = 2f

    private val BULB_COLORS = intArrayOf(
        0xFFFFC947.toInt(), // Champagne amber
        0xFFFF3B4E.toInt(), // Classic ruby crimson
        0xFF28DB82.toInt(), // Jewel holly emerald
        0xFF5BC2FF.toInt(), // Winter ice sapphire
        0xFFFFF1BA.toInt()  // Candlelight warm white
    )

    private const val PINE_SHADOW = 0xFF0B3821.toInt()
    private const val PINE_MID = 0xFF1D7447.toInt()
    private const val PINE_LIGHT = 0xFF3CB574.toInt()
    private const val PINE_FROST = 0xFF6DD49C.toInt()
    private const val BRASS_SOCKET = 0xFF544329.toInt()
    private const val BRASS_RIM = 0xFFB89962.toInt()
    private const val RIBBON_DARK = 0xFF8C111E.toInt()
    private const val RIBBON_RED = 0xFFD92638.toInt()
    private const val RIBBON_HI = 0xFFFF6E7B.toInt()
    private const val HOLLY_RED = 0xFFE02B3A.toInt()
    private const val HOLLY_HI = 0xFFFF6E77.toInt()

    private data class GarlandCacheKey(
        val widthDp: Int,
        val insetPx: Int,
        val isDark: Boolean
    )

    private val cache = LruCache<GarlandCacheKey, Bitmap>(16)

    internal fun clearCache() {
        cache.evictAll()
    }

    fun render(widthDp: Float, cornerRadiusDp: Float, isDark: Boolean): Bitmap {
        val safeW = widthDp.coerceIn(110f, 440f)
        val s = RENDER_SCALE
        // Keep garland, holly, and bow comfortably inside the capsule's top corner curve so clipToOutline
        // never clips their upper edges (a 32dp capsule corner curves downward across ~18dp horizontally).
        val inset = (cornerRadiusDp * 0.52f).coerceIn(10f, 22f) * s
        val cacheKey = GarlandCacheKey(safeW.toInt(), inset.toInt(), isDark)
        cache.get(cacheKey)?.takeUnless { it.isRecycled }?.let { return it }

        val w = (safeW * s).toInt().coerceAtLeast(1)
        val h = (HEIGHT_DP * s).toInt().coerceAtLeast(1)
        val bmp = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val leftX = inset
        val rightX = w - inset
        val span = (rightX - leftX).coerceAtLeast(24f * s)

        val swags = when {
            safeW < 165f -> 1
            safeW < 250f -> 2
            else -> 3
        }
        val topY = 3.2f * s
        val sag = 4.6f * s
        val swagW = span / swags

        fun swagY(frac: Float): Float {
            val local = (frac * swags) % 1f
            return topY + 2f * local * (1f - local) * sag * 2f
        }

        fun swagTiltDeg(frac: Float): Float {
            val local = (frac * swags) % 1f
            val dy = (1f - 2f * local) * 4f * sag
            return (atan2(dy.toDouble(), swagW.toDouble()) * (180.0 / PI)).toFloat() * 0.35f
        }

        val cordPath = Path().apply {
            moveTo(leftX, topY)
            for (i in 0 until swags) {
                val x0 = leftX + i * swagW
                val cx = x0 + swagW * 0.5f
                val x1 = x0 + swagW
                quadTo(cx, topY + sag * 2f, x1, topY)
            }
        }

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 1. Dark spruce pine spine
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = PINE_SHADOW
        paint.strokeWidth = 3.4f * s
        canvas.drawPath(cordPath, paint)

        // 2. Layered organic pine needle fronds fanning along the swags
        val frondCount = (safeW / 8.5f).toInt().coerceIn(12, 42)
        paint.strokeWidth = 1.45f * s
        for (i in 0 until frondCount) {
            val frac = (i + 0.5f) / frondCount
            val fx = leftX + span * frac
            val fy = swagY(frac)
            val dir = if (i % 2 == 0) 1f else -1f
            val len = (4.2f + (i % 3) * 0.7f) * s
            paint.color = when (i % 3) {
                0 -> PINE_SHADOW
                1 -> PINE_MID
                else -> PINE_LIGHT
            }
            canvas.drawLine(fx, fy, fx + dir * len * 0.65f, fy + len * 0.85f, paint)
        }

        // 3. Bright sunlit pine highlight ridge
        paint.color = PINE_MID
        paint.strokeWidth = 1.8f * s
        canvas.drawPath(cordPath, paint)
        paint.color = PINE_FROST
        paint.strokeWidth = 0.85f * s
        canvas.drawPath(cordPath, paint)

        // 4. Perfectly proportional teardrop C9 glass bulbs with smooth radial bokeh halos
        val bulbCount = when {
            safeW < 165f -> 3
            safeW < 230f -> 5
            safeW < 320f -> 7
            else -> 9
        }
        val bulbR = 3.2f * s
        val haloR = bulbR * 3.1f
        val bulbPath = Path().apply {
            moveTo(-bulbR * 0.36f, bulbR * 0.30f)
            cubicTo(-bulbR * 1.05f, bulbR * 0.80f, -bulbR * 0.92f, bulbR * 1.72f, 0f, bulbR * 2.18f)
            cubicTo(bulbR * 0.92f, bulbR * 1.72f, bulbR * 1.05f, bulbR * 0.80f, bulbR * 0.36f, bulbR * 0.30f)
            close()
        }
        val filamentPath = Path().apply {
            val fr = bulbR * 0.45f
            moveTo(-fr * 0.36f, bulbR * 0.72f)
            cubicTo(-fr * 1.05f, bulbR * 0.72f + fr * 0.80f, -fr * 0.92f, bulbR * 0.72f + fr * 1.65f, 0f, bulbR * 0.72f + fr * 2.05f)
            cubicTo(fr * 0.92f, bulbR * 0.72f + fr * 1.65f, fr * 1.05f, bulbR * 0.72f + fr * 0.80f, fr * 0.36f, bulbR * 0.72f)
            close()
        }
        val socketRect = RectF(-bulbR * 0.44f, -bulbR * 0.16f, bulbR * 0.44f, bulbR * 0.46f)
        val haloAlphaMul = if (isDark) 1f else 0.72f

        for (i in 0 until bulbCount) {
            // Keep bulbs safely inset from left holly sprig & right velvet bow
            val frac = 0.08f + (if (bulbCount > 1) i.toFloat() / (bulbCount - 1) else 0.5f) * 0.84f
            val bx = leftX + span * frac
            val by = swagY(frac)
            val c = BULB_COLORS[i % BULB_COLORS.size]

            canvas.withTranslation(bx, by) {
                rotate(swagTiltDeg(frac))

                // Smooth RadialGradient bokeh glow
                val cCenter = Color.argb((148 * haloAlphaMul).toInt(), Color.red(c), Color.green(c), Color.blue(c))
                val cMid = Color.argb((60 * haloAlphaMul).toInt(), Color.red(c), Color.green(c), Color.blue(c))
                paint.style = Paint.Style.FILL
                paint.shader = RadialGradient(
                    0f, bulbR * 1.18f, haloR,
                    intArrayOf(cCenter, cMid, Color.TRANSPARENT),
                    floatArrayOf(0f, 0.38f, 1f),
                    Shader.TileMode.CLAMP
                )
                drawCircle(0f, bulbR * 1.18f, haloR, paint)
                paint.shader = null

                // Brass socket + highlight rim
                paint.color = BRASS_SOCKET
                drawRoundRect(socketRect, bulbR * 0.15f, bulbR * 0.15f, paint)
                paint.style = Paint.Style.STROKE
                paint.color = BRASS_RIM
                paint.strokeWidth = 0.75f * s
                drawLine(-bulbR * 0.34f, bulbR * 0.30f, bulbR * 0.34f, bulbR * 0.30f, paint)

                // C9 teardrop glass body + incandescent filament + white glass glint
                paint.style = Paint.Style.FILL
                paint.color = c
                drawPath(bulbPath, paint)
                paint.color = 0xAAFFFCE6.toInt()
                drawPath(filamentPath, paint)
                paint.color = 0xE6FFFFFF.toInt()
                drawCircle(-bulbR * 0.28f, bulbR * 0.94f, bulbR * 0.24f, paint)
            }
        }

        // 5. Left shoulder: holly leaves + 3 glossy berries safely inside the rounded rim
        drawHollySprig(canvas, paint, leftX + 6f * s, topY + 2.6f * s, 0.72f * s)

        // 6. Right shoulder: crimson velvet bow safely inside the rounded rim
        drawVelvetBow(canvas, paint, rightX - 6f * s, topY + 2.6f * s, 0.70f * s)

        synchronized(cache) {
            cache.get(cacheKey)?.takeUnless { it.isRecycled }?.let { return it }
            cache.put(cacheKey, bmp)
        }
        return bmp
    }

    private fun drawHollySprig(canvas: Canvas, paint: Paint, cx: Float, cy: Float, sc: Float) {
        canvas.withTranslation(cx, cy) {
            scale(sc, sc)
            paint.style = Paint.Style.FILL

            val leftLeaf = Path().apply {
                moveTo(0f, 0f)
                cubicTo(-4.5f, -6.5f, -11f, -4.5f, -11f, 1.5f)
                cubicTo(-7f, 4.5f, -3f, 3f, 0f, 0f)
                close()
            }
            val rightLeaf = Path().apply {
                moveTo(0f, 0f)
                cubicTo(4.5f, -6.5f, 11f, -4.5f, 11f, 1.5f)
                cubicTo(7f, 4.5f, 3f, 3f, 0f, 0f)
                close()
            }
            paint.color = PINE_SHADOW
            drawPath(leftLeaf, paint)
            paint.color = PINE_MID
            drawPath(rightLeaf, paint)

            paint.color = HOLLY_RED
            drawCircle(-1.8f, 2.2f, 2.5f, paint)
            paint.color = HOLLY_HI
            drawCircle(2.1f, 2.3f, 2.3f, paint)
            paint.color = HOLLY_RED
            drawCircle(0.1f, -0.6f, 2.2f, paint)
            paint.color = 0xCCFFFFFF.toInt()
            drawCircle(-2.3f, 1.5f, 0.75f, paint)
            drawCircle(1.5f, 1.7f, 0.7f, paint)
        }
    }

    private fun drawVelvetBow(canvas: Canvas, paint: Paint, cx: Float, cy: Float, sc: Float) {
        canvas.withTranslation(cx, cy) {
            scale(sc, sc)
            paint.style = Paint.Style.FILL

            val leftTail = Path().apply {
                moveTo(-1f, 1.5f); lineTo(-6.2f, 10f); lineTo(-3.4f, 8.5f); lineTo(-1.4f, 10.6f); lineTo(0.5f, 2f); close()
            }
            val rightTail = Path().apply {
                moveTo(1f, 1.5f); lineTo(6.2f, 10f); lineTo(3.4f, 8.5f); lineTo(1.4f, 10.6f); lineTo(-0.5f, 2f); close()
            }
            val leftLoop = Path().apply {
                moveTo(0f, 0f)
                cubicTo(-4.8f, -6f, -11f, -2.2f, -9.2f, 2.2f)
                cubicTo(-7.2f, 5f, -2.5f, 2.4f, 0f, 0f)
                close()
            }
            val rightLoop = Path().apply {
                moveTo(0f, 0f)
                cubicTo(4.8f, -6f, 11f, -2.2f, 9.2f, 2.2f)
                cubicTo(7.2f, 5f, 2.5f, 2.4f, 0f, 0f)
                close()
            }
            paint.color = RIBBON_DARK
            drawPath(leftTail, paint)
            paint.color = RIBBON_RED
            drawPath(rightTail, paint)
            drawPath(leftLoop, paint)
            drawPath(rightLoop, paint)
            paint.color = RIBBON_DARK
            drawCircle(0f, 0f, 2.4f, paint)
            paint.color = RIBBON_HI
            drawCircle(-0.3f, -0.4f, 1.5f, paint)
        }
    }
}
