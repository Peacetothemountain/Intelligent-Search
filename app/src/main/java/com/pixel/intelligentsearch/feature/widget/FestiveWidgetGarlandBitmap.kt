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
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import com.pixel.intelligentsearch.core.theme.MaterialYouPaletteHelper
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Pixel-exact, width-aware bitmap renderer for the home-screen widget pine garland & C9 teardrop fairy
 * lights in [com.pixel.intelligentsearch.core.theme.ThemeMode.FESTIVE] and
 * [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 *
 * Renders at the bar's true aspect geometry (capped at [MAX_BITMAP_WIDTH_PX] for Binder budget) so
 * `scaleType="fitXY"` never stretches round holly berries or teardrop C9 bulbs into ovals across narrow
 * (2-cell), wide (5-cell), or unfolded tablet/foldable widgets. Insets garland endpoints safely inside
 * rounded capsule corners and adapts bulb, pine, and snow-frost contrast to dark vs light bar fills.
 */
internal object FestiveWidgetGarlandBitmap {

    internal const val HEIGHT_DP = 22f
    private const val RENDER_SCALE = 1.5f
    internal const val MAX_BITMAP_WIDTH_PX = 420
    private const val MIN_WIDTH_DP = 110f
    private const val MAX_WIDTH_DP = 1024f

    // Luminous glowing jewel bulbs for dark bars/rims.
    internal val BULB_COLORS_DARK = intArrayOf(
        0xFFFFC947.toInt(), // Champagne amber
        0xFFFF4D5E.toInt(), // Classic ruby crimson (>= 4.5:1 on dark pine)
        0xFF28DB82.toInt(), // Jewel holly emerald
        0xFF5BC2FF.toInt(), // Winter ice sapphire
        0xFFFFF1BA.toInt()  // Candlelight warm white
    )

    // Deep saturated jewel bulbs for light bars/rims (>= 4:1 contrast on light fills).
    internal val BULB_COLORS_LIGHT = intArrayOf(
        0xFFB86B00.toInt(), // Burnished amber gold
        0xFFC91C32.toInt(), // Deep ruby crimson
        0xFF0E7C47.toInt(), // Jewel holly emerald
        0xFF1467B3.toInt(), // Deep winter sapphire
        0xFF8A3FA0.toInt()  // Heirloom plum amethyst
    )

    private const val PINE_SHADOW_DARK = 0xFF0F4A2B.toInt()
    private const val PINE_MID_DARK = 0xFF228853.toInt()
    private const val PINE_LIGHT_DARK = 0xFF47C782.toInt()
    private const val PINE_FROST_DARK = 0xFF9AF0C0.toInt()

    private const val PINE_SHADOW_LIGHT = 0xFF0A321D.toInt()
    private const val PINE_MID_LIGHT = 0xFF18683F.toInt()
    private const val PINE_LIGHT_LIGHT = 0xFF2E9C60.toInt()
    private const val PINE_FROST_LIGHT = 0xFF5FC48C.toInt()

    private const val SNOW_GLINT_DARK = 0xD9F0FAFF.toInt()
    private const val SNOW_GLINT_LIGHT = 0xD93C647A.toInt()
    private const val BULB_RIM_LIGHT = 0x4D000000

    private const val BRASS_SOCKET = 0xFF544329.toInt()
    private const val BRASS_RIM = 0xFFB89962.toInt()
    private const val RIBBON_DARK = 0xFF8C111E.toInt()
    private const val RIBBON_RED = 0xFFD92638.toInt()
    private const val RIBBON_HI = 0xFFFF6E7B.toInt()
    private const val HOLLY_RED = 0xFFE02B3A.toInt()
    private const val HOLLY_HI = 0xFFFF6E77.toInt()

    private data class GarlandCacheKey(
        val widthDp: Int,
        val insetDp10: Int,
        val isDark: Boolean
    )

    private val cache = LruCache<GarlandCacheKey, Bitmap>(16)

    internal fun clearCache() {
        synchronized(cache) {
            cache.evictAll()
        }
    }

    /** Returns true when a bar/rim fill color is dark enough to need the bright dark-mode bulb & frost palette. */
    fun isDarkBackground(backgroundColorArgb: Int): Boolean =
        MaterialYouPaletteHelper.calculateLuminance(backgroundColorArgb) < 0.35

    /** Renders the garland using contrast adapted to the given opaque bar or rim background color. */
    fun renderForBackground(widthDp: Float, cornerRadiusDp: Float, backgroundColorArgb: Int): Bitmap =
        render(widthDp = widthDp, cornerRadiusDp = cornerRadiusDp, isDark = isDarkBackground(backgroundColorArgb))

    fun render(widthDp: Float, cornerRadiusDp: Float, isDark: Boolean): Bitmap {
        val targetW = widthDp.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP)
        // Keep garland, holly, and bow comfortably inside the capsule's top corner curve so clipToOutline
        // never clips their upper edges (a 32dp capsule corner curves downward across ~18dp horizontally).
        val insetDp = (cornerRadiusDp * 0.52f).coerceIn(10f, 22f)
        val cacheKey = GarlandCacheKey(targetW.roundToInt(), (insetDp * 10f).roundToInt(), isDark)
        synchronized(cache) {
            cache.get(cacheKey)?.takeUnless { it.isRecycled }?.let { return it }
        }

        val scale = minOf(RENDER_SCALE, MAX_BITMAP_WIDTH_PX / targetW)
        val w = (targetW * scale).roundToInt().coerceIn(1, MAX_BITMAP_WIDTH_PX)
        val h = (HEIGHT_DP * scale).roundToInt().coerceAtLeast(1)
        val bmp = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        // Draw in true dp coordinates scaled to (w / targetW, h / HEIGHT_DP) so fitXY in the host widget
        // reconstructs exact 1:1 circular berries, bows, and teardrop bulbs across every width bucket.
        val sx = w / targetW
        val sy = h / HEIGHT_DP
        canvas.withScale(sx, sy) {
            drawGarlandInDp(this, targetW, insetDp, isDark)
        }

        synchronized(cache) {
            cache.get(cacheKey)?.takeUnless { it.isRecycled }?.let { return it }
            cache.put(cacheKey, bmp)
        }
        return bmp
    }

    private fun drawGarlandInDp(canvas: Canvas, targetW: Float, insetDp: Float, isDark: Boolean) {
        val leftX = insetDp
        val rightX = targetW - insetDp
        val span = (rightX - leftX).coerceAtLeast(24f)

        val swags = when {
            targetW < 165f -> 1
            targetW < 250f -> 2
            targetW < 420f -> 3
            targetW < 600f -> 4
            else -> 5
        }
        val topY = 3.2f
        val sag = 4.6f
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

        val pineShadow = if (isDark) PINE_SHADOW_DARK else PINE_SHADOW_LIGHT
        val pineMid = if (isDark) PINE_MID_DARK else PINE_MID_LIGHT
        val pineLight = if (isDark) PINE_LIGHT_DARK else PINE_LIGHT_LIGHT
        val pineFrost = if (isDark) PINE_FROST_DARK else PINE_FROST_LIGHT
        val snowGlint = if (isDark) SNOW_GLINT_DARK else SNOW_GLINT_LIGHT
        val bulbColors = if (isDark) BULB_COLORS_DARK else BULB_COLORS_LIGHT

        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // 1. Evergreen pine spine (lifted slightly on dark fills so it separates cleanly from black bars)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.color = pineShadow
        paint.strokeWidth = 3.4f
        canvas.drawPath(cordPath, paint)

        // 2. Layered organic pine needle fronds fanning along the swags
        val frondCount = (targetW / 8.5f).toInt().coerceIn(12, 64)
        paint.strokeWidth = 1.45f
        for (i in 0 until frondCount) {
            val frac = (i + 0.5f) / frondCount
            val fx = leftX + span * frac
            val fy = swagY(frac)
            val dir = if (i % 2 == 0) 1f else -1f
            val len = 4.2f + (i % 3) * 0.7f
            paint.color = when (i % 3) {
                0 -> pineShadow
                1 -> pineMid
                else -> pineLight
            }
            canvas.drawLine(fx, fy, fx + dir * len * 0.65f, fy + len * 0.85f, paint)
        }

        // 3. Sunlit pine highlight ridge + frosted snow glints along swag troughs
        paint.color = pineMid
        paint.strokeWidth = 1.8f
        canvas.drawPath(cordPath, paint)
        paint.color = pineFrost
        paint.strokeWidth = 0.85f
        canvas.drawPath(cordPath, paint)

        paint.style = Paint.Style.FILL
        paint.color = snowGlint
        val snowDotCount = swags * 2 + 1
        for (i in 0 until snowDotCount) {
            val frac = (i + 0.5f) / snowDotCount
            val sxPos = leftX + span * frac
            val syPos = swagY(frac) - 0.6f
            canvas.drawCircle(sxPos, syPos, 0.75f, paint)
        }

        // 4. Proportionally scaled teardrop C9 glass bulbs with radial bokeh halos
        val bulbCount = when {
            targetW < 165f -> 3
            targetW < 230f -> 5
            targetW < 320f -> 7
            targetW < 440f -> 9
            targetW < 600f -> 11
            else -> 13
        }
        val bulbR = 3.2f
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
        val haloAlphaMul = if (isDark) 1f else 0.50f
        val filamentColor = if (isDark) 0xAAFFFCE6.toInt() else 0x59FFFCE6

        for (i in 0 until bulbCount) {
            // Keep bulbs safely inset from left holly sprig & right velvet bow
            val frac = 0.08f + (if (bulbCount > 1) i.toFloat() / (bulbCount - 1) else 0.5f) * 0.84f
            val bx = leftX + span * frac
            val by = swagY(frac)
            val c = bulbColors[i % bulbColors.size]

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
                paint.strokeWidth = 0.75f
                drawLine(-bulbR * 0.34f, bulbR * 0.30f, bulbR * 0.34f, bulbR * 0.30f, paint)

                // C9 teardrop glass body + incandescent filament + white glass glint
                paint.style = Paint.Style.FILL
                paint.color = c
                drawPath(bulbPath, paint)
                if (!isDark) {
                    paint.style = Paint.Style.STROKE
                    paint.color = BULB_RIM_LIGHT
                    paint.strokeWidth = 0.45f
                    drawPath(bulbPath, paint)
                    paint.style = Paint.Style.FILL
                }
                paint.color = filamentColor
                drawPath(filamentPath, paint)
                paint.color = 0xE6FFFFFF.toInt()
                drawCircle(-bulbR * 0.28f, bulbR * 0.94f, bulbR * 0.24f, paint)
            }
        }

        // 5. Left shoulder: holly leaves + 3 glossy berries safely inside the rounded rim
        drawHollySprig(canvas, paint, leftX + 6f, topY + 2.6f, 0.72f, pineShadow, pineMid)

        // 6. Right shoulder: crimson velvet bow safely inside the rounded rim
        drawVelvetBow(canvas, paint, rightX - 6f, topY + 2.6f, 0.70f)
    }

    private fun drawHollySprig(
        canvas: Canvas,
        paint: Paint,
        cx: Float,
        cy: Float,
        sc: Float,
        leafDark: Int,
        leafMid: Int
    ) {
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
            paint.color = leafDark
            drawPath(leftLeaf, paint)
            paint.color = leafMid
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
