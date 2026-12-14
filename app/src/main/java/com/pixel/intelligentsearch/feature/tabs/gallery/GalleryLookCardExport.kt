package com.pixel.intelligentsearch.feature.tabs.gallery

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.createBitmap

/**
 * Renders a crisp, shareable Look Card PNG containing the look's title, metadata, styled search bar preview, and a
 * scannable QR code encoding its `IS2.` look code. Zero external libraries.
 */
internal object GalleryLookCardExport {

    private const val CARD_WIDTH = 1080
    private const val CARD_HEIGHT = 1350
    private const val FLEX_BOLD = "'wght' 700, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"
    private const val FLEX_REGULAR = "'wght' 400, 'wdth' 100, 'slnt' 0, 'GRAD' 0, 'ROND' 0"

    fun renderLookCard(
        look: Look,
        code: String,
        surfaceColor: Color,
        containerColor: Color,
        onSurfaceColor: Color,
        onSurfaceVariantColor: Color,
        primaryColor: Color,
        barColors: BarColors,
        barShape: BarShape,
        isMaterial: Boolean,
        typeface: Typeface? = null
    ): Bitmap {
        val bitmap = createBitmap(CARD_WIDTH, CARD_HEIGHT)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Card canvas gradient background
        val bgTop = surfaceColor.toArgb()
        val bgBot = containerColor.toArgb()
        paint.shader = LinearGradient(0f, 0f, 0f, CARD_HEIGHT.toFloat(), bgTop, bgBot, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, CARD_WIDTH.toFloat(), CARD_HEIGHT.toFloat(), paint)
        paint.shader = null

        // Subtle accent wash at top-right
        val accentWash = primaryColor.copy(alpha = 0.14f).toArgb()
        paint.shader = LinearGradient(
            CARD_WIDTH.toFloat(), 0f, 0f, CARD_HEIGHT * 0.55f,
            accentWash, android.graphics.Color.TRANSPARENT, Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, 0f, CARD_WIDTH.toFloat(), CARD_HEIGHT * 0.55f, paint)
        paint.shader = null

        // Outer matte frame
        val cardRect = RectF(56f, 56f, CARD_WIDTH - 56f, CARD_HEIGHT - 56f)
        paint.color = containerColor.toArgb()
        canvas.drawRoundRect(cardRect, 64f, 64f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 3f
        paint.color = onSurfaceColor.copy(alpha = 0.12f).toArgb()
        canvas.drawRoundRect(cardRect, 64f, 64f, paint)
        paint.style = Paint.Style.FILL

        // Header eyebrow
        val eyebrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primaryColor.toArgb()
            textSize = 34f
            if (typeface != null) this.typeface = typeface
            fontVariationSettings = FLEX_BOLD
            letterSpacing = 0.06f
        }
        canvas.drawText("INTELLIGENT SEARCH · LOOK CARD", 112f, 152f, eyebrowPaint)

        // Look title: step size down if needed and ellipsize cleanly inside the card bounds.
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceColor.toArgb()
            textSize = 72f
            if (typeface != null) this.typeface = typeface
            fontVariationSettings = FLEX_BOLD
        }
        val maxTitleWidth = CARD_WIDTH - 224f
        var fittedTitle = look.name.trim()
        while (titlePaint.textSize > 48f && titlePaint.measureText(fittedTitle) > maxTitleWidth) {
            titlePaint.textSize -= 4f
        }
        if (titlePaint.measureText(fittedTitle) > maxTitleWidth) {
            var count = titlePaint.breakText(fittedTitle, true, maxTitleWidth - titlePaint.measureText("…"), null)
            if (count < 1) count = 1
            fittedTitle = fittedTitle.take(count).trimEnd() + "…"
        }
        canvas.drawText(fittedTitle, 112f, 240f, titlePaint)

        // Description / facet line
        val metaParts = buildList {
            add(if (look.dyn) "Dynamic Colors" else "Fixed Colors")
            add(if (isMaterial) "Material Bar" else "System Bar")
            when (look.search.theme) {
                ThemeChoice.Dark -> add("Dark Theme")
                ThemeChoice.Light -> add("Light Theme")
                ThemeChoice.Keep -> Unit
            }
        }
        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceVariantColor.toArgb()
            textSize = 34f
            if (typeface != null) this.typeface = typeface
            fontVariationSettings = FLEX_REGULAR
        }
        canvas.drawText(metaParts.joinToString("  ·  "), 112f, 298f, subPaint)

        // Styled bar preview showcase window
        val windowRect = RectF(112f, 344f, CARD_WIDTH - 112f, 560f)
        paint.color = surfaceColor.toArgb()
        canvas.drawRoundRect(windowRect, 44f, 44f, paint)
        drawBarPreview(canvas, windowRect, barColors, barShape, isMaterial, typeface)

        // QR Code card centered in lower half
        val qrMatrix = GalleryQrCode.encode(code)
        val qrBoxSize = 510f
        val qrLeft = (CARD_WIDTH - qrBoxSize) / 2f
        val qrTop = 610f
        val qrFrame = RectF(qrLeft, qrTop, qrLeft + qrBoxSize, qrTop + qrBoxSize)
        paint.color = android.graphics.Color.WHITE
        canvas.drawRoundRect(qrFrame, 40f, 40f, paint)
        if (qrMatrix != null) {
            drawQrMatrix(canvas, qrMatrix, qrLeft + 36f, qrTop + 36f, qrBoxSize - 72f)
        }

        // Footer caption + code snippet
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceColor.toArgb()
            textSize = 34f
            textAlign = Paint.Align.CENTER
            if (typeface != null) this.typeface = typeface
            fontVariationSettings = FLEX_BOLD
        }
        canvas.drawText("Paste code in Gallery to import", CARD_WIDTH / 2f, 1184f, footerPaint)

        val codePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurfaceVariantColor.toArgb()
            textSize = 26f
            textAlign = Paint.Align.CENTER
            if (typeface != null) this.typeface = typeface
            fontVariationSettings = FLEX_REGULAR
            fontFeatureSettings = "tnum"
        }
        val snippet = if (code.length > 42) code.take(24) + "…" + code.takeLast(12) else code
        canvas.drawText(snippet, CARD_WIDTH / 2f, 1236f, codePaint)

        return bitmap
    }

    private fun drawBarPreview(
        canvas: Canvas,
        window: RectF,
        colors: BarColors,
        shape: BarShape,
        isMaterial: Boolean,
        typeface: Typeface?
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val scale = (window.width() - 96f) / 312f
        val barW = 312f * scale
        val barH = shape.height * scale
        val left = window.centerX() - barW / 2f
        val top = window.centerY() - barH / 2f
        val outlinePx = shape.outline * scale
        val barRect = RectF(left, top, left + barW, top + barH)

        if (shape.outline > 0) {
            paint.color = colors.rim.copy(alpha = colors.rim.alpha * colors.backdropAlpha).toArgb()
            val outerR = shape.outerRadius * scale
            canvas.drawRoundRect(barRect, outerR, outerR, paint)
        }

        val innerLeft = left + outlinePx
        val innerTop = top + outlinePx
        val innerRight = left + barW - outlinePx
        val innerBottom = top + barH - outlinePx
        val circlePx = if (isMaterial) BarShape.CIRCLE_SIZE * scale else 0f
        val gapPx = if (isMaterial) 8f * scale else 0f
        val pillRight = innerRight - if (isMaterial) circlePx + gapPx else 0f
        val pillRect = RectF(innerLeft, innerTop, pillRight, innerBottom)
        val pillR = shape.pillRadius * scale
        paint.color = colors.pill.fill.copy(alpha = colors.pill.fill.alpha * colors.backdropAlpha).toArgb()
        canvas.drawRoundRect(pillRect, pillR, pillR, paint)

        // Simple crisp icon glyphs (G badge + mic + lens dots)
        val iconColor = (if (isMaterial) colors.accentPrimary else colors.systemIconTint).toArgb()
        paint.color = iconColor
        val iconCy = pillRect.centerY()
        val gPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = iconColor
            textSize = 24f * scale
            if (typeface != null) this.typeface = typeface
            fontVariationSettings = FLEX_BOLD
            textAlign = Paint.Align.CENTER
        }
        val baseline = iconCy - (gPaint.descent() + gPaint.ascent()) / 2f
        canvas.drawText("G", innerLeft + 26f * scale, baseline, gPaint)

        // Trailing shortcut dots
        val dotR = 7f * scale
        canvas.drawCircle(pillRect.right - 26f * scale, iconCy, dotR, paint)
        canvas.drawCircle(pillRect.right - 56f * scale, iconCy, dotR * 0.85f, paint)

        if (isMaterial) {
            val circleRect = RectF(pillRight + gapPx, innerTop, innerRight, innerBottom)
            val cR = if (shape.circleIsRound) circlePx / 2f else shape.circleRadius * scale
            paint.color = colors.pill.fill.copy(alpha = colors.pill.fill.alpha * colors.backdropAlpha).toArgb()
            canvas.drawRoundRect(circleRect, cR, cR, paint)
            paint.color = iconColor
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 3f * scale
            canvas.drawCircle(circleRect.centerX(), circleRect.centerY(), 8f * scale, paint)
            paint.style = Paint.Style.FILL
        }
    }

    internal fun drawQrMatrix(canvas: Canvas, matrix: GalleryQrCode.Matrix, left: Float, top: Float, drawSize: Float) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.BLACK
            style = Paint.Style.FILL
        }
        val cell = drawSize / matrix.size
        val corner = cell * 0.16f
        for (r in 0 until matrix.size) {
            val y = top + r * cell
            for (c in 0 until matrix.size) {
                if (!matrix.get(r, c)) continue
                val x = left + c * cell
                canvas.drawRoundRect(x, y, x + cell + 0.4f, y + cell + 0.4f, corner, corner, paint)
            }
        }
    }
}
