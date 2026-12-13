package com.pixel.intelligentsearch.feature.widget

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.SweepGradient
import android.util.Log
import android.util.LruCache
import androidx.core.graphics.PathParser
import androidx.core.graphics.createBitmap
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.theme.SearchIconColors
import com.pixel.intelligentsearch.feature.search.SearchIconPaths

private const val TAG = "SearchWidgetProvider"
/** Upper bound on rendered 24dp widget icon bitmaps so responsive Day/Night RemoteViews stay well below Binder limits. */
internal const val MAX_WIDGET_ICON_BITMAP_PX = 64

// Memory-bounded LRU cache for generated vector bitmaps with density awareness.
// Size bounded by total bitmap memory (max 4MB) to prevent OOM across rapid theme/hue cycles.
internal val bitmapCache = object : LruCache<String, Bitmap>(4 * 1024) {
    override fun sizeOf(key: String, value: Bitmap): Int {
        return (value.byteCount / 1024).coerceAtLeast(1)
    }
}

fun clearBitmapCache() {
    bitmapCache.evictAll()
    FestiveWidgetGarlandBitmap.clearCache()
}

internal val PATH_G_MAIN by lazy {
    PathParser.createPathFromPathData("M12,18.63C15.23,18.63 17.45,16.79 17.92,14.26L20,12L22.409,14.26C21.604,19.462 17.649,23 12,23C5.92,23 1,18.08 1,12C1,5.92 5.92,1 12,1C14.97,1 17.45,2.09 19.36,3.87L16.21,7.02C15.06,5.94 13.62,5.38 12,5.38C8.41,5.38 5.49,8.43 5.49,12.01C5.49,15.59 8.41,18.63 12,18.63Z")
}
internal val PATH_G_COVER by lazy {
    PathParser.createPathFromPathData("M12,14.26V10H22.36C22.49,10.72 22.56,11.47 22.56,12.25C22.56,12.943 22.509,13.614 22.409,14.26H17.92H12Z")
}

// The search overlay's mic, which the widget draws without the overlay's sparkle.
internal val PATH_MIC_1 by lazy { PathParser.createPathFromPathData(SearchIconPaths.MIC_CAPSULE) }
internal val PATH_MIC_2 by lazy { PathParser.createPathFromPathData(SearchIconPaths.MIC_STEM) }
internal val PATH_MIC_3 by lazy { PathParser.createPathFromPathData(SearchIconPaths.MIC_LEFT_CRADLE) }
internal val PATH_MIC_4 by lazy { PathParser.createPathFromPathData(SearchIconPaths.MIC_RIGHT_CRADLE) }

internal val PATH_LENS_1 by lazy { PathParser.createPathFromPathData("M75.0365 83.3333C79.6388 83.3333 83.3698 79.6023 83.3698 75C83.3698 70.3976 79.6388 66.6666 75.0365 66.6666C70.4341 66.6666 66.7031 70.3976 66.7031 75C66.7031 79.6023 70.4341 83.3333 75.0365 83.3333Z") }
internal val PATH_LENS_2 by lazy { PathParser.createPathFromPathData("M50.0364 66.6666C56.9399 66.6666 62.5364 61.0702 62.5364 54.1666C62.5364 47.2631 56.9399 41.6666 50.0364 41.6666C43.1328 41.6666 37.5364 47.2631 37.5364 54.1666C37.5364 61.0702 43.1328 66.6666 50.0364 66.6666Z") }
internal val PATH_LENS_3 by lazy { PathParser.createPathFromPathData("M12.5 70.4166C12.5 79.8489 20.151 87.5 29.5833 87.5H50V79.1666L29.1146 79.1145C24.5313 79.1145 20.8333 74.8489 20.8333 69.7916V60.4166H12.5V70.4166Z") }
internal val PATH_LENS_4 by lazy { PathParser.createPathFromPathData("M87.5001 37.9167C87.5001 28.4844 79.849 20.8334 70.4167 20.8334H60.4167L70.8334 29.1667C75.4167 29.1667 79.1667 33.4844 79.1667 38.5417V54.1667H87.5001V37.9167Z") }
internal val PATH_LENS_5 by lazy { PathParser.createPathFromPathData("M58.3333 12.5H41.6667L35.4167 20.8333H29.5833C20.151 20.8333 12.5 28.4844 12.5 37.9167V47.9167H20.8333V38.5417C20.8333 33.4844 24.5833 29.1667 29.1667 29.1667H70.8333L58.3333 12.5Z") }

// The search overlay's lens.
internal val PATH_SEARCH_EXPR_1 by lazy { PathParser.createPathFromPathData(SearchIconPaths.LENS_RIM) }
internal val PATH_SEARCH_EXPR_2 by lazy { PathParser.createPathFromPathData(SearchIconPaths.LENS_TOP) }
internal val PATH_SEARCH_EXPR_3 by lazy { PathParser.createPathFromPathData(SearchIconPaths.LENS_HANDLE) }
internal val PATH_SEARCH_EXPR_4 by lazy { PathParser.createPathFromPathData(SearchIconPaths.LENS_SPARKLE) }

internal val PATH_MUSIC_1 by lazy { PathParser.createPathFromPathData("M 19,11.5 L 19,12.5") }
internal val PATH_MUSIC_2 by lazy { PathParser.createPathFromPathData("M 14.5,9.5 L 14.5,15.5") }
internal val PATH_MUSIC_3 by lazy { PathParser.createPathFromPathData("M 10,7 L 10,16") }
internal val PATH_MUSIC_4 by lazy { PathParser.createPathFromPathData("M 11.6,16.5 C 11.6,19.26 9.36,21.5 6.6,21.5 C 3.84,21.5 1.6,19.26 1.6,16.5 C 1.6,13.74 3.84,11.5 6.6,11.5 C 8.6,11.5 10.3,12.7 11.1,14.4 Z") }

internal val PATH_GEMINI_1 by lazy { PathParser.createPathFromPathData("M11.5,9.5 L9.0,4.0 L6.5,9.5 L1.0,12.0 l5.5,2.5 L9.0,20.0 l2.5,-5.5 L17.0,12.0 l-5.5,-2.5 Z") }
internal val PATH_GEMINI_2 by lazy { PathParser.createPathFromPathData("M19.0,9.0 l1.25,-2.75 L23.0,5.0 l-2.75,-1.25 L19.0,1.0 l-1.25,2.75 L15.0,5.0 l2.75,1.25 L19.0,9.0 Z") }
internal val PATH_GEMINI_3 by lazy { PathParser.createPathFromPathData("M19.0,15.0 l-1.25,2.75 L15.0,19.0 l2.75,1.25 L19.0,23.0 l1.25,-2.75 L23.0,19.0 l-2.75,-1.25 L19.0,15.0 Z") }

internal const val DISCOVER_STROKE_WIDTH = 1.8f
internal const val PATH_DATA_DISCOVER_HORIZON = "M2.4,16.8 L21.6,16.8"
internal const val PATH_DATA_DISCOVER_ARC = "M3.6,16.8 A8.4,8.4 0 0,1 10.69,8.50"
internal const val PATH_DATA_DISCOVER_SUN = "M15.21,9.04 m-2.5,0 a2.5,2.5 0 1,0 5,0 a2.5,2.5 0 1,0 -5,0"
internal const val PATH_DATA_DISCOVER_DOT_1 = "M18.88,11.98 m-0.95,0 a0.95,0.95 0 1,0 1.9,0 a0.95,0.95 0 1,0 -1.9,0"
internal const val PATH_DATA_DISCOVER_DOT_2 = "M20.03,14.34 m-0.95,0 a0.95,0.95 0 1,0 1.9,0 a0.95,0.95 0 1,0 -1.9,0"

internal val PATH_DISCOVER_HORIZON by lazy { PathParser.createPathFromPathData(PATH_DATA_DISCOVER_HORIZON) }
internal val PATH_DISCOVER_ARC by lazy { PathParser.createPathFromPathData(PATH_DATA_DISCOVER_ARC) }
internal val PATH_DISCOVER_SUN by lazy { PathParser.createPathFromPathData(PATH_DATA_DISCOVER_SUN) }
internal val PATH_DISCOVER_DOT_1 by lazy { PathParser.createPathFromPathData(PATH_DATA_DISCOVER_DOT_1) }
internal val PATH_DISCOVER_DOT_2 by lazy { PathParser.createPathFromPathData(PATH_DATA_DISCOVER_DOT_2) }

internal const val PATH_DATA_VOICE_NEBULA_LEFT = "M6.8,7.8 a1.8,1.8 0 0 1 1.8,1.8 v6.4 a1.8,1.8 0 0 1 -3.6,0 v-6.4 a1.8,1.8 0 0 1 1.8,-1.8 Z"
internal const val PATH_DATA_VOICE_NEBULA_CENTER = "M12,4.3 a1.8,1.8 0 0 1 1.8,1.8 v13.4 a1.8,1.8 0 0 1 -3.6,0 v-13.4 a1.8,1.8 0 0 1 1.8,-1.8 Z"
internal const val PATH_DATA_VOICE_NEBULA_RIGHT = "M17.2,9.8 a1.8,1.8 0 0 1 1.8,1.8 v2.4 a1.8,1.8 0 0 1 -3.6,0 v-2.4 a1.8,1.8 0 0 1 1.8,-1.8 Z"
internal const val PATH_DATA_VOICE_NEBULA_SPARKLE = "M19,1.8 C19.34,3.91 20.09,4.66 22.2,5 C20.09,5.34 19.34,6.09 19,8.2 C18.66,6.09 17.91,5.34 15.8,5 C17.91,4.66 18.66,3.91 19,1.8 Z"

internal val PATH_VOICE_NEBULA_LEFT by lazy { PathParser.createPathFromPathData(PATH_DATA_VOICE_NEBULA_LEFT) }
internal val PATH_VOICE_NEBULA_CENTER by lazy { PathParser.createPathFromPathData(PATH_DATA_VOICE_NEBULA_CENTER) }
internal val PATH_VOICE_NEBULA_RIGHT by lazy { PathParser.createPathFromPathData(PATH_DATA_VOICE_NEBULA_RIGHT) }
internal val PATH_VOICE_NEBULA_SPARKLE by lazy { PathParser.createPathFromPathData(PATH_DATA_VOICE_NEBULA_SPARKLE) }

/**
 * The Material G in the four colours the search overlay draws its lens in ([SearchIconColors]), worked out from the
 * accents [pColor], [sColor] and [tColor] for a light ([isPillLight]) or dark pill.
 */
internal fun createCustomMaterialGBitmap(
    pColor: Int,
    sColor: Int,
    tColor: Int,
    isPillLight: Boolean,
    context: Context
): Bitmap? {
    val metrics = context.resources.displayMetrics
    val density = metrics.density
    val densityDpi = metrics.densityDpi
    val sizePx = (24 * density).toInt().coerceIn(48, MAX_WIDGET_ICON_BITMAP_PX)
    val palette = SearchIconColors.of(SearchIconColors.Accents(pColor, sColor, tColor), isPillLight).g
    val cacheKey = "material_g_v2_${palette.rightArcAndBar}_${palette.bottomArc}_${palette.leftArc}_${palette.topArc}_${isPillLight}_${sizePx}_${densityDpi}"
    bitmapCache.get(cacheKey)?.let { return it }

    return try {
        val bitmap = createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            this.density = densityDpi
        }
        val canvas = Canvas(bitmap)
        val scale = sizePx / 24f
        canvas.scale(scale, scale)

        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            style = Paint.Style.FILL
        }

        // Smooth 4-quadrant Material You color sweep around the G (Right/Bar -> Bottom -> Left -> Top -> Right):
        val colors = intArrayOf(
            palette.rightArcAndBar,
            palette.bottomArc,
            palette.leftArc,
            palette.topArc,
            palette.rightArcAndBar
        )
        val positions = floatArrayOf(
            0.0f,
            0.25f,
            0.50f,
            0.75f,
            1.0f
        )
        val sweepGradient = SweepGradient(12f, 12f, colors, positions)
        paint.shader = sweepGradient
        canvas.drawPath(PATH_G_MAIN, paint)

        paint.shader = null
        paint.color = palette.rightArcAndBar
        canvas.drawPath(PATH_G_COVER, paint)

        bitmapCache.put(cacheKey, bitmap)
        bitmap
    } catch (e: Throwable) {
        // The caller falls back to the plain G drawable; a blank bitmap would leave an invisible tap target.
        Log.w(TAG, "Failed to create custom material G bitmap", e)
        null
    }
}

/** Works out a themed icon's colours, the search overlay's ([SearchIconColors]). Tests replace it to count the calls. */
internal var themedIconColors: (SearchIconColors.Accents, Boolean) -> SearchIconColors =
    { accents, isPillLight -> SearchIconColors.of(accents, isPillLight) }

/**
 * A shortcut's icon as the search overlay draws its icons (the Material G style), in the overlay's colours from the
 * accents [pColor], [sColor] and [tColor] for a light ([isPillLight]) or dark pill, or null when it has no such drawing.
 */
internal fun createThemedShortcutBitmap(
    context: Context,
    resId: Int,
    pColor: Int,
    sColor: Int,
    isPillLight: Boolean = false,
    tColor: Int = 0
): Bitmap? = renderThemedIcon(context, "shortcut", resId, SearchIconColors.Accents(pColor, sColor, tColor), isPillLight, musicStroke = 2.5f)

/** The circle button's icon, drawn as a shortcut's is but with the music note's strokes bolder. */
internal fun createThemedActionIconBitmap(
    context: Context,
    resId: Int,
    pColor: Int,
    sColor: Int,
    isPillLight: Boolean = false,
    tColor: Int = 0
): Bitmap? = renderThemedIcon(context, "action", resId, SearchIconColors.Accents(pColor, sColor, tColor), isPillLight, musicStroke = 3.2f)

/**
 * Draws [resId] in the colours [themedIconColors] works out from [accents], or returns null for an icon without a
 * themed drawing (the caller tints the plain icon instead). The mic and the lens are the search overlay's own mic and
 * lens, part for part in its colours, though the mic is centred and has no sparkle: only the overlay's mic has one.
 * The others take the mic's three tiers. Cached by what it's drawn from,
 * so a redraw with nothing changed skips the palette maths; identical shortcut and circle button icons share a single
 * cached bitmap while the music note keys on its stroke width.
 */
private fun renderThemedIcon(
    context: Context,
    kind: String,
    resId: Int,
    accents: SearchIconColors.Accents,
    isPillLight: Boolean,
    musicStroke: Float
): Bitmap? {
    // The size of the square the icon's paths are drawn on: Lens's is 100 units, the others' 24.
    val viewport = when (resId) {
        R.drawable.ic_camera -> 100f
        R.drawable.ic_mic,
        R.drawable.ic_lens_action,
        R.drawable.ic_search_lens_expressive,
        R.drawable.ic_music,
        R.drawable.ic_discover_page,
        R.drawable.ic_voice_nebula -> 24f
        else -> return null
    }
    val metrics = context.resources.displayMetrics
    val densityDpi = metrics.densityDpi
    val sizePx = (24 * metrics.density).toInt().coerceIn(48, MAX_WIDGET_ICON_BITMAP_PX)
    val strokeKey = if (resId == R.drawable.ic_music) musicStroke else 0f
    val cacheKey = "icon_${resId}_${accents}_${isPillLight}_${strokeKey}_${sizePx}_${densityDpi}"
    bitmapCache.get(cacheKey)?.let { return it }

    return try {
        val colors = themedIconColors(accents, isPillLight)
        val palette = colors.tiers
        val bitmap = createBitmap(sizePx, sizePx).apply {
            this.density = densityDpi
        }
        val canvas = Canvas(bitmap)
        val scale = sizePx / viewport
        canvas.scale(scale, scale)
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            style = Paint.Style.FILL
        }
        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
        }
        fun fill(path: Path, color: Int) {
            fillPaint.color = color
            canvas.drawPath(path, fillPaint)
        }
        fun stroke(path: Path, color: Int, width: Float) {
            strokePaint.strokeWidth = width
            strokePaint.color = color
            canvas.drawPath(path, strokePaint)
        }

        // The largest part of each icon is the third tone (grounded in the darker accent, never white).
        when (resId) {
            R.drawable.ic_mic -> {
                fill(PATH_MIC_1, colors.micCapsule)
                fill(PATH_MIC_2, colors.micStem)
                fill(PATH_MIC_3, colors.micLeftCradle)
                fill(PATH_MIC_4, colors.micRightCradle) // right and bottom of the cradle
            }
            R.drawable.ic_camera -> {
                fill(PATH_LENS_1, palette.secondLighter) // dot
                fill(PATH_LENS_2, palette.primaryDarker) // aperture
                fill(PATH_LENS_3, palette.thirdLighter) // camera brackets
                fill(PATH_LENS_4, palette.thirdLighter)
                fill(PATH_LENS_5, palette.thirdLighter)
            }
            R.drawable.ic_lens_action -> {
                fill(PATH_GEMINI_1, palette.thirdLighter) // main star
                fill(PATH_GEMINI_2, palette.primaryDarker) // top sparkle
                fill(PATH_GEMINI_3, palette.secondLighter) // side sparkle
            }
            R.drawable.ic_search_lens_expressive -> {
                stroke(PATH_SEARCH_EXPR_1, colors.lensRim, SearchIconPaths.LENS_RIM_WIDTH)
                stroke(PATH_SEARCH_EXPR_2, colors.lensTop, SearchIconPaths.LENS_RIM_WIDTH)
                stroke(PATH_SEARCH_EXPR_3, colors.lensHandle, SearchIconPaths.LENS_HANDLE_WIDTH)
                fill(PATH_SEARCH_EXPR_4, colors.lensSparkle)
            }
            R.drawable.ic_music -> {
                stroke(PATH_MUSIC_1, palette.thirdLighter, musicStroke)
                stroke(PATH_MUSIC_2, palette.secondLighter, musicStroke)
                stroke(PATH_MUSIC_3, palette.primaryDarker, musicStroke)
                fill(PATH_MUSIC_4, palette.thirdLighter) // note head
            }
            R.drawable.ic_discover_page -> {
                stroke(PATH_DISCOVER_HORIZON, palette.thirdLighter, DISCOVER_STROKE_WIDTH)
                stroke(PATH_DISCOVER_ARC, palette.secondLighter, DISCOVER_STROKE_WIDTH)
                fill(PATH_DISCOVER_SUN, palette.primaryDarker)
                fill(PATH_DISCOVER_DOT_1, palette.thirdLighter)
                fill(PATH_DISCOVER_DOT_2, palette.secondLighter)
            }
            R.drawable.ic_voice_nebula -> {
                fill(PATH_VOICE_NEBULA_LEFT, palette.secondLighter)
                fill(PATH_VOICE_NEBULA_CENTER, palette.thirdLighter)
                fill(PATH_VOICE_NEBULA_RIGHT, palette.secondLighter)
                fill(PATH_VOICE_NEBULA_SPARKLE, palette.primaryDarker)
            }
        }

        bitmapCache.put(cacheKey, bitmap)
        bitmap
    } catch (e: Throwable) {
        Log.w(TAG, "Failed to create themed $kind icon bitmap", e)
        null
    }
}
