package com.pixel.intelligentsearch.feature.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import androidx.core.graphics.createBitmap
import androidx.core.graphics.withRotation
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import com.pixel.intelligentsearch.core.theme.MaterialYouPaletteHelper
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.roundToInt

/**
 * Pixel-exact, width-aware bitmap renderer for the home-screen widget optical blown-glass fairy
 * lights in [com.pixel.intelligentsearch.core.theme.ThemeMode.FESTIVE] and
 * [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON] by **NG Designs**.
 *
 * Renders at the bar's true aspect geometry (capped at [MAX_BITMAP_WIDTH_PX] for Binder budget) so
 * `scaleType="fitXY"` never stretches teardrop blown-glass bulbs across narrow (2-cell), wide
 * (5-cell), or tablet/foldable widgets. Insets arc endpoints safely inside rounded capsule corners,
 * keeps the icon zone completely unobstructed, and adapts optical glow & Murano glass contrast to
 * dark vs light widget fills.
 */
internal object FestiveWidgetGarlandBitmap {

    internal const val HEIGHT_DP = 22f
    private const val RENDER_SCALE = 1.5f
    internal const val MAX_BITMAP_WIDTH_PX = 420
    private const val MIN_WIDTH_DP = 110f
    private const val MAX_WIDTH_DP = 1024f

    // Luminous glowing jewel blown-glass bulbs for dark bars/rims (>= 4.5:1 on dark pine 0xFF16271E).
    internal val BULB_COLORS_DARK = intArrayOf(
        0xFFFFD772.toInt(), // Champagne amber
        0xFFFF4D5E.toInt(), // Classic ruby crimson
        0xFF2CE084.toInt(), // Jewel holly emerald
        0xFFFFF0C2.toInt(), // Candlelight pearl
        0xFF5BC2FF.toInt()  // Winter ice sapphire
    )

    // Monochromatic warm champagne-gold fairy bulbs for Festive (Subtle) on dark bars.
    private val BULB_COLORS_DARK_SUBTLE = intArrayOf(
        0xFFFFD982.toInt(),
        0xFFFFF1C8.toInt(),
        0xFFFFE6A4.toInt()
    )

    // Deep saturated Murano glass jewel bulbs for light bars/rims (>= 4.0:1 on white).
    internal val BULB_COLORS_LIGHT = intArrayOf(
        0xFFB86B00.toInt(), // Burnished amber gold
        0xFFC91C32.toInt(), // Deep ruby crimson
        0xFF0E7C47.toInt(), // Jewel holly emerald
        0xFF1467B3.toInt(), // Deep winter sapphire
        0xFF8A3FA0.toInt()  // Heirloom plum amethyst
    )

    // Warm antique brass/gold fairy bulbs for Festive (Subtle) on light bars.
    private val BULB_COLORS_LIGHT_SUBTLE = intArrayOf(
        0xFFB86B00.toInt(),
        0xFF9A5A04.toInt(),
        0xFFA8660A.toInt()
    )

    private const val WIRE_DARK = 0x78DAC8A2.toInt()
    private const val WIRE_LIGHT = 0x6E3E3226.toInt()
    private const val SOCKET_DARK = 0xFF3B3022.toInt()
    private const val SOCKET_LIGHT = 0xFF4C3D2B.toInt()
    private const val SOCKET_RIM_DARK = 0xB8DAC086.toInt()
    private const val SOCKET_RIM_LIGHT = 0xC7B69862.toInt()
    private const val RIM_DARK_GLINT = 0x47FFFAEC.toInt()
    private const val RIM_LIGHT_EDGE = 0x3A1C140E.toInt()

    private data class GarlandCacheKey(
        val widthDp: Int,
        val insetDp10: Int,
        val isDark: Boolean,
        val ornate: Boolean
    )

    private val cache = LruCache<GarlandCacheKey, Bitmap>(16)

    internal fun clearCache() {
        synchronized(cache) {
            cache.evictAll()
        }
    }

    /** Returns true when a bar/rim fill color is dark enough to need the luminous dark-mode bulb palette. */
    fun isDarkBackground(backgroundColorArgb: Int): Boolean =
        MaterialYouPaletteHelper.calculateLuminance(backgroundColorArgb) < 0.35

    /** Renders the fairy lights using contrast adapted to the given opaque bar or rim background color. */
    fun renderForBackground(
        widthDp: Float,
        cornerRadiusDp: Float,
        backgroundColorArgb: Int,
        ornate: Boolean = true
    ): Bitmap = render(
        widthDp = widthDp,
        cornerRadiusDp = cornerRadiusDp,
        isDark = isDarkBackground(backgroundColorArgb),
        ornate = ornate
    )

    fun render(
        widthDp: Float,
        cornerRadiusDp: Float,
        isDark: Boolean,
        ornate: Boolean = true
    ): Bitmap {
        val targetW = widthDp.coerceIn(MIN_WIDTH_DP, MAX_WIDTH_DP)
        // Inset safely inside rounded capsule corners so clipToOutline never clips upper corners.
        val insetDp = (cornerRadiusDp * 0.62f).coerceIn(14f, 22f)
        val cacheKey = GarlandCacheKey(targetW.roundToInt(), (insetDp * 10f).roundToInt(), isDark, ornate)
        synchronized(cache) {
            cache.get(cacheKey)?.takeUnless { it.isRecycled }?.let { return it }
        }

        val scale = minOf(RENDER_SCALE, MAX_BITMAP_WIDTH_PX / targetW)
        val w = (targetW * scale).roundToInt().coerceIn(1, MAX_BITMAP_WIDTH_PX)
        val h = (HEIGHT_DP * scale).roundToInt().coerceAtLeast(1)
        val bmp = createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)

        val sx = w / targetW
        val sy = h / HEIGHT_DP
        canvas.withScale(sx, sy) {
            drawFairyArcInDp(this, targetW, insetDp, isDark, ornate)
        }

        synchronized(cache) {
            cache.get(cacheKey)?.takeUnless { it.isRecycled }?.let { return it }
            cache.put(cacheKey, bmp)
        }
        return bmp
    }

    private fun drawFairyArcInDp(
        canvas: Canvas,
        targetW: Float,
        insetDp: Float,
        isDark: Boolean,
        ornate: Boolean
    ) {
        val leftX = insetDp
        val rightX = targetW - insetDp
        val span = (rightX - leftX).coerceAtLeast(24f)

        val swags = when {
            targetW < 175f -> 1
            targetW < 440f -> 2
            else -> 3
        }
        val anchorY = 2.0f
        val sag = 6.8f
        val swagW = span / swags

        fun arcY(f: Float): Float {
            val local = (f * swags) % 1f
            return anchorY + 4f * local * (1f - local) * sag
        }

        fun arcSlopeDeg(f: Float): Float {
            val local = (f * swags) % 1f
            val dy = (1f - 2f * local) * 4f * sag
            return (atan2(dy.toDouble(), swagW.toDouble()) * (180.0 / PI)).toFloat() * 0.26f
        }

        // 1. Brushed champagne-gold top bezel reflection inside [leftX..rightX] (corners stay transparent).
        if (ornate) {
            val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.FILL
                shader = LinearGradient(
                    leftX,
                    0f,
                    rightX,
                    0f,
                    intArrayOf(
                        Color.TRANSPARENT,
                        if (isDark) 0x70F4C553 else 0x57B07814,
                        if (isDark) 0x9EFFF6D6.toInt() else 0x47BA1C2C,
                        if (isDark) 0x70F4C553 else 0x57B07814,
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 0.25f, 0.50f, 0.75f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(leftX, 0f, rightX, 1.35f, rimPaint)
        }

        // 2. Graceful braided champagne-bronze catenary wire (zero pine clutter or tangles).
        val cordPath = Path().apply {
            moveTo(leftX, anchorY)
            for (i in 0 until swags) {
                val x0 = leftX + i * swagW
                quadTo(x0 + swagW * 0.5f, anchorY + sag * 2f, x0 + swagW, anchorY)
            }
        }
        val cordPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 1.15f
            color = if (isDark) WIRE_DARK else WIRE_LIGHT
        }
        canvas.drawPath(cordPath, cordPaint)

        // 3. Symmetrically placed 4-layer optical blown-glass teardrop bulbs inside each arch.
        val palette = when {
            ornate && isDark -> BULB_COLORS_DARK
            ornate -> BULB_COLORS_LIGHT
            isDark -> BULB_COLORS_DARK_SUBTLE
            else -> BULB_COLORS_LIGHT_SUBTLE
        }
        val perSwag = when {
            swags == 1 -> if (ornate) 4 else 3
            ornate -> 4
            else -> 3
        }
        val bulbCount = perSwag * swags

        val u = 0.78f
        val bulbPath = Path().apply {
            moveTo(-1.35f * u, 2.3f * u)
            cubicTo(-3.45f * u, 4.2f * u, -3.15f * u, 8.2f * u, 0f, 9.7f * u)
            cubicTo(3.15f * u, 8.2f * u, 3.45f * u, 4.2f * u, 1.35f * u, 2.3f * u)
            close()
        }
        val widePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val tightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val glassPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
        val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 0.55f * u
            color = if (isDark) RIM_DARK_GLINT else RIM_LIGHT_EDGE
        }
        val socketPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (isDark) SOCKET_DARK else SOCKET_LIGHT
        }
        val socketRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (isDark) SOCKET_RIM_DARK else SOCKET_RIM_LIGHT
        }
        val filamentPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = 0.95f * u
            color = 0xF0FFFEF5.toInt()
        }
        val glintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            color = if (isDark) 0xEBFFFFFF.toInt() else 0xD9FFFFFF.toInt()
        }
        val socketRect = RectF(-1.75f * u, -0.7f * u, 1.75f * u, 2.4f * u)

        val wideR = (if (isDark) 21f else 12.5f) * u
        val tightR = (if (isDark) 9.5f else 6.0f) * u
        val centerY = 6.0f * u

        for (i in 0 until bulbCount) {
            val swagIdx = i / perSwag
            val localIdx = i % perSwag
            val localF = 0.16f + (localIdx.toFloat() / (perSwag - 1)) * 0.68f
            val f = (swagIdx + localF) / swags
            val bx = leftX + span * f
            val by = arcY(f)
            val tilt = arcSlopeDeg(f)
            // Cycle cleanly through gold/ruby/emerald/pearl (first 4 colors in ornate mode match preview).
            val col = palette[i % minOf(palette.size, if (ornate) 4 else palette.size)]

            canvas.withTranslation(bx, by) {
                withRotation(tilt) {
                    // Wide inverse-square ambient glow pool
                    val wideAlpha = if (isDark) 0x52 else 0x26
                    val midAlpha = if (isDark) 0x22 else 0x10
                    widePaint.shader = RadialGradient(
                        0f,
                        centerY,
                        wideR,
                        intArrayOf(
                            withAlpha(col, wideAlpha),
                            withAlpha(col, midAlpha),
                            Color.TRANSPARENT
                        ),
                        floatArrayOf(0f, 0.42f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    drawCircle(0f, centerY, wideR, widePaint)

                    // Tight inner HDR corona
                    val tightCore = if (isDark) 0x85FFFAE8.toInt() else withAlpha(col, 0x3D)
                    tightPaint.shader = RadialGradient(
                        0f,
                        centerY,
                        tightR,
                        intArrayOf(tightCore, withAlpha(col, if (isDark) 0x45 else 0x1F), Color.TRANSPARENT),
                        floatArrayOf(0f, 0.46f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    drawCircle(0f, centerY, tightR, tightPaint)

                    // Machined champagne-brass collar socket
                    drawRoundRect(socketRect, 0.85f * u, 0.85f * u, socketPaint)
                    drawRect(-1.35f * u, 1.55f * u, 1.35f * u, 2.25f * u, socketRimPaint)

                    // Blown-glass teardrop shell
                    glassPaint.shader = RadialGradient(
                        -0.75f * u,
                        5.2f * u,
                        4.4f * u,
                        intArrayOf(
                            Color.WHITE,
                            if (isDark) 0xFFFFF5D6.toInt() else 0xFFFFEDC2.toInt(),
                            col,
                            withAlpha(col, if (isDark) 0x99 else 0xF5)
                        ),
                        floatArrayOf(0f, 0.28f, 0.65f, 1f),
                        Shader.TileMode.CLAMP
                    )
                    drawPath(bulbPath, glassPaint)
                    drawPath(bulbPath, rimPaint)

                    // Tungsten inner filament + glass specular catchlight
                    drawLine(0f, 4.3f * u, 0f, 6.4f * u, filamentPaint)
                    drawCircle(-1.10f * u, 4.9f * u, 0.72f * u, glintPaint)
                }
            }
        }
    }

    private fun withAlpha(color: Int, alpha: Int): Int =
        (color and 0x00FFFFFF) or ((alpha.coerceIn(0, 255)) shl 24)
}
