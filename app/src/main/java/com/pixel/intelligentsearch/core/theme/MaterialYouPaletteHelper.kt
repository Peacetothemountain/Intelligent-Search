package com.pixel.intelligentsearch.core.theme

import androidx.annotation.ColorInt
import androidx.compose.ui.graphics.Color
import com.google.android.material.color.utilities.Contrast
import com.google.android.material.color.utilities.DynamicColor
import com.google.android.material.color.utilities.DynamicScheme
import com.google.android.material.color.utilities.Hct
import com.google.android.material.color.utilities.SchemeContent
import com.google.android.material.color.utilities.SchemeExpressive
import com.google.android.material.color.utilities.SchemeFidelity
import com.google.android.material.color.utilities.SchemeFruitSalad
import com.google.android.material.color.utilities.SchemeMonochrome
import com.google.android.material.color.utilities.SchemeNeutral
import com.google.android.material.color.utilities.SchemeRainbow
import com.google.android.material.color.utilities.SchemeTonalSpot
import com.google.android.material.color.utilities.SchemeVibrant
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Authentic Google Material Design 3 / Material You Color Engine (Android 17 / Canary ZP11).
 *
 * Utilizes the official Google Material Color Utilities (M3 HCT color space)
 * to generate harmonized tonal schemes, contrast-aware color roles, and custom
 * dynamic palettes across all Android 14+ / 17 tonal styles:
 * - TONAL_SPOT: Default AOSP / Pixel Monet dynamic style
 * - SPRITZ: Desaturated neutral / slate tonal style
 * - VIBRANT: High saturation, dynamic harmony
 * - EXPRESSIVE: Bold tertiary-shifted expressive style
 * - MONOCHROME: Pure grayscale tonal scheme for minimalists
 * - RAINBOW & FRUIT_SALAD: Playful multi-hue harmonic accents
 *
 * The `com.google.android.material.color.utilities` package is annotated `@RestrictTo(LIBRARY_GROUP)`
 * by Material Components, i.e. it is not a public, source/binary-stable API. This helper intentionally
 * depends on it because it is the only on-device source of the exact AOSP/Monet HCT tonal schemes.
 * The dependency is pinned via `google-material` in `gradle/libs.versions.toml`; re-verify
 * [MaterialYouPaletteHelperTest] whenever that version is bumped.
 */
@Suppress("RestrictedApi")
object MaterialYouPaletteHelper {

    enum class PaletteStyle {
        TONAL_SPOT,
        SPRITZ,
        VIBRANT,
        EXPRESSIVE,
        RAINBOW,
        FRUIT_SALAD,
        MONOCHROME,
        CONTENT,
        FIDELITY
    }

    data class MaterialTonalRoleColors(
        @get:ColorInt val primary: Int,
        @get:ColorInt val secondary: Int,
        @get:ColorInt val tertiary: Int,
        @get:ColorInt val primaryContainer: Int = 0,
        @get:ColorInt val secondaryContainer: Int = 0,
        @get:ColorInt val tertiaryContainer: Int = 0,
        @get:ColorInt val surfaceContainer: Int = 0,
        @get:ColorInt val onPrimary: Int = 0,
        @get:ColorInt val onSurface: Int = 0,
        @get:ColorInt val primaryFixed: Int = 0,
        @get:ColorInt val primaryFixedDim: Int = 0,
        @get:ColorInt val onPrimaryFixed: Int = 0,
        @get:ColorInt val onPrimaryFixedVariant: Int = 0,
        @get:ColorInt val secondaryFixed: Int = 0,
        @get:ColorInt val secondaryFixedDim: Int = 0,
        @get:ColorInt val onSecondaryFixed: Int = 0,
        @get:ColorInt val onSecondaryFixedVariant: Int = 0,
        @get:ColorInt val tertiaryFixed: Int = 0,
        @get:ColorInt val tertiaryFixedDim: Int = 0,
        @get:ColorInt val onTertiaryFixed: Int = 0,
        @get:ColorInt val onTertiaryFixedVariant: Int = 0,
        @get:ColorInt val outline: Int = 0,
        @get:ColorInt val outlineVariant: Int = 0
    )

    private val cacheLock = Any()

    private data class TonalCacheKey(
        val hue10: Int,
        val sat10: Int,
        val isDark: Boolean,
        val style: PaletteStyle,
        val contrast100: Int
    )

    private data class WholeSeedCacheKey(val color: Int, val greyHueBits: Int)
    private data class DarkenCacheKey(val color: Int, val targetToneBits: Long)
    private data class ThreeTierCacheKey(val primary: Int, val secondary: Int, val isPillLight: Boolean)
    private data class FourColorCacheKey(val primary: Int, val secondary: Int, val tertiary: Int, val isPillLight: Boolean)

    private val tonalColorsCache = object : LinkedHashMap<TonalCacheKey, MaterialTonalRoleColors>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TonalCacheKey, MaterialTonalRoleColors>?): Boolean {
            return size > 128
        }
    }

    private val wholeSeedSlidersCache = object : LinkedHashMap<WholeSeedCacheKey, SeedSliders>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<WholeSeedCacheKey, SeedSliders>?): Boolean {
            return size > 64
        }
    }

    private val darkenForContrastCache = object : LinkedHashMap<DarkenCacheKey, Int>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<DarkenCacheKey, Int>?): Boolean {
            return size > 128
        }
    }

    private val threeTierPaletteCache = object : LinkedHashMap<ThreeTierCacheKey, ThreeTierAccentedPalette>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<ThreeTierCacheKey, ThreeTierAccentedPalette>?): Boolean {
            return size > 64
        }
    }

    private val fourColorPaletteCache = object : LinkedHashMap<FourColorCacheKey, FourColorMaterialGPalette>(32, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<FourColorCacheKey, FourColorMaterialGPalette>?): Boolean {
            return size > 64
        }
    }

    private val DH_OFFSETS = intArrayOf(0, 1, -1, 2, -2)
    private val DS_OFFSETS = intArrayOf(0, 1, -1, 2, -2)
    private val DL_OFFSETS = intArrayOf(0, 1, -1)

    /**
     * Clears all memoized tonal palettes.
     */
    fun clearCache() {
        synchronized(cacheLock) {
            tonalColorsCache.clear()
            wholeSeedSlidersCache.clear()
            darkenForContrastCache.clear()
            threeTierPaletteCache.clear()
            fourColorPaletteCache.clear()
        }
    }

    /**
     * Instantiates the exact Google Material Color Utilities DynamicScheme subclass
     * for the requested [PaletteStyle].
     */
    fun createDynamicScheme(
        hct: Hct,
        isDark: Boolean,
        style: PaletteStyle = PaletteStyle.TONAL_SPOT,
        contrastLevel: Double = 0.0
    ): DynamicScheme {
        val clampedContrast = contrastLevel.coerceIn(-1.0, 1.0)
        return when (style) {
            PaletteStyle.TONAL_SPOT -> SchemeTonalSpot(hct, isDark, clampedContrast)
            PaletteStyle.SPRITZ -> SchemeNeutral(hct, isDark, clampedContrast)
            PaletteStyle.VIBRANT -> SchemeVibrant(hct, isDark, clampedContrast)
            PaletteStyle.EXPRESSIVE -> SchemeExpressive(hct, isDark, clampedContrast)
            PaletteStyle.RAINBOW -> SchemeRainbow(hct, isDark, clampedContrast)
            PaletteStyle.FRUIT_SALAD -> SchemeFruitSalad(hct, isDark, clampedContrast)
            PaletteStyle.MONOCHROME -> SchemeMonochrome(hct, isDark, clampedContrast)
            PaletteStyle.CONTENT -> SchemeContent(hct, isDark, clampedContrast)
            PaletteStyle.FIDELITY -> SchemeFidelity(hct, isDark, clampedContrast)
        }
    }

    /**
     * Generates authentic Material 3 / Material You tonal colors from a custom Hue and Saturation,
     * memoized via a thread-safe LRU cache to eliminate CAM16 computation overhead at 120 FPS.
     *
     * @param hue Seed hue in degrees [0f, 360f].
     * @param saturation Seed saturation in percent [0f, 100f].
     * @param isDarkSurface True if rendering against a dark background/pill (uses Tone 80 tokens),
     *                      False if rendering against a light background/pill (uses Tone 40 tokens).
     */
    fun getMaterialYouTonalColors(
        hue: Float,
        saturation: Float,
        isDarkSurface: Boolean
    ): MaterialTonalRoleColors {
        val key = TonalCacheKey(
            hue10 = (hue * 10f).toInt(),
            sat10 = (saturation * 10f).toInt(),
            isDark = isDarkSurface,
            style = PaletteStyle.TONAL_SPOT,
            contrast100 = 0
        )

        synchronized(cacheLock) {
            tonalColorsCache[key]?.let { return it }
        }

        val normalizedHue = ((hue % 360f + 360f) % 360f).toDouble()
        val chroma = ((saturation / 100f) * 48.0).coerceIn(4.0, 64.0)

        // Canonical M3 HCT coordinate at tone 50
        val hct = Hct.from(normalizedHue, chroma, 50.0)
        val scheme = createDynamicScheme(hct, isDarkSurface, PaletteStyle.TONAL_SPOT, 0.0)

        // Ensure 100% opaque alpha (0xFF000000) for crisp icon rendering
        val p = scheme.primary or 0xFF000000.toInt()
        val s = scheme.secondary or 0xFF000000.toInt()
        val t = scheme.tertiary or 0xFF000000.toInt()
        val pc = scheme.primaryContainer or 0xFF000000.toInt()
        val sc = scheme.secondaryContainer or 0xFF000000.toInt()
        val tc = scheme.tertiaryContainer or 0xFF000000.toInt()
        val surfC = scheme.surfaceContainer or 0xFF000000.toInt()
        val onP = scheme.onPrimary or 0xFF000000.toInt()
        val onSurf = scheme.onSurface or 0xFF000000.toInt()

        val pf = scheme.primaryFixed or 0xFF000000.toInt()
        val pfd = scheme.primaryFixedDim or 0xFF000000.toInt()
        val onPf = scheme.onPrimaryFixed or 0xFF000000.toInt()
        val onPfv = scheme.onPrimaryFixedVariant or 0xFF000000.toInt()
        val sf = scheme.secondaryFixed or 0xFF000000.toInt()
        val sfd = scheme.secondaryFixedDim or 0xFF000000.toInt()
        val onSf = scheme.onSecondaryFixed or 0xFF000000.toInt()
        val onSfv = scheme.onSecondaryFixedVariant or 0xFF000000.toInt()
        val tf = scheme.tertiaryFixed or 0xFF000000.toInt()
        val tfd = scheme.tertiaryFixedDim or 0xFF000000.toInt()
        val onTf = scheme.onTertiaryFixed or 0xFF000000.toInt()
        val onTfv = scheme.onTertiaryFixedVariant or 0xFF000000.toInt()
        val outl = scheme.outline or 0xFF000000.toInt()
        val outlVar = scheme.outlineVariant or 0xFF000000.toInt()

        val result = MaterialTonalRoleColors(
            primary = p,
            secondary = s,
            tertiary = t,
            primaryContainer = pc,
            secondaryContainer = sc,
            tertiaryContainer = tc,
            surfaceContainer = surfC,
            onPrimary = onP,
            onSurface = onSurf,
            primaryFixed = pf,
            primaryFixedDim = pfd,
            onPrimaryFixed = onPf,
            onPrimaryFixedVariant = onPfv,
            secondaryFixed = sf,
            secondaryFixedDim = sfd,
            onSecondaryFixed = onSf,
            onSecondaryFixedVariant = onSfv,
            tertiaryFixed = tf,
            tertiaryFixedDim = tfd,
            onTertiaryFixed = onTf,
            onTertiaryFixedVariant = onTfv,
            outline = outl,
            outlineVariant = outlVar
        )

        synchronized(cacheLock) {
            tonalColorsCache[key] = result
        }

        return result
    }

    /** The most chroma [hue] reaches at [tone] in sRGB (none at black and white). */
    fun maxChroma(hue: Double, tone: Double): Double = Hct.from(hue, 200.0, tone).chroma

    /**
     * The colour of [hue] at [tone] with [share] (0..1) of the most chroma that hue reaches at that tone: the custom
     * colour's tonal palette, where Saturation is the share at every tone, so it never runs out of range.
     */
    @ColorInt
    fun colorAtShare(hue: Double, share: Double, tone: Double): Int {
        val chroma = share.coerceIn(0.0, 1.0) * maxChroma(hue, tone)
        return Hct.from(((hue % 360.0) + 360.0) % 360.0, chroma, tone.coerceIn(0.0, 100.0)).toInt() or 0xFF000000.toInt()
    }

    /**
     * The seed colour the widget editor's Hue, Saturation and Lightness sliders pick, as Google's search bar editor
     * themes its bar from one HCT colour: [hue] is the HCT hue (0..360), [saturation] the share (0..100) of the most
     * chroma that hue reaches at the tone, and [lightness] the tone (0..100, black to white).
     */
    @ColorInt
    fun seedColor(hue: Float, saturation: Float, lightness: Float): Int =
        colorAtShare(hue.toDouble(), saturation / 100.0, lightness.toDouble())

    /** The Hue, Saturation and Lightness slider values ([seedColor]'s inputs) that pick [color]. */
    data class SeedSliders(val hue: Float, val saturation: Float, val lightness: Float)

    /**
     * The slider values that pick [color] (the inverse of [seedColor]). A grey has no hue of its own, so it keeps
     * [greyHue].
     */
    fun seedSliders(@ColorInt color: Int, greyHue: Float = 0f): SeedSliders {
        val hct = Hct.fromInt(color or 0xFF000000.toInt())
        val most = maxChroma(hct.hue, hct.tone)
        val isGrey = (color shr 16 and 0xFF) == (color and 0xFF) && (color shr 8 and 0xFF) == (color and 0xFF)
        val share = if (isGrey || most < 1.0) 0.0 else (hct.chroma / most).coerceIn(0.0, 1.0)
        return SeedSliders(
            hue = if (share == 0.0) greyHue else hct.hue.toFloat(),
            saturation = (share * 100.0).toFloat(),
            lightness = hct.tone.toFloat()
        )
    }

    /**
     * The whole-number slider values (as they're saved) whose seed is nearest [color]: [seedSliders] rounded, then
     * nudged a step or two where that lands closer, as a whole degree of hue moves the most colourful colours furthest.
     */
    fun wholeSeedSliders(@ColorInt color: Int, greyHue: Float = 0f): SeedSliders {
        val key = WholeSeedCacheKey(color, (if (greyHue == 0f) 0f else greyHue).toBits())
        synchronized(cacheLock) {
            wholeSeedSlidersCache[key]?.let { return it }
        }

        val exact = seedSliders(color, greyHue)
        val startHue = ((Math.round(exact.hue) % 360 + 360) % 360).toFloat()
        val startSat = Math.round(exact.saturation).toFloat().coerceIn(0f, 100f)
        val startLight = Math.round(exact.lightness).toFloat().coerceIn(0f, 100f)

        val targetR = (color shr 16) and 0xFF
        val targetG = (color shr 8) and 0xFF
        val targetB = color and 0xFF

        val hues = FloatArray(DH_OFFSETS.size) { i -> (startHue + DH_OFFSETS[i] + 360f) % 360f }
        val normHues = DoubleArray(DH_OFFSETS.size) { i -> ((hues[i].toDouble() % 360.0) + 360.0) % 360.0 }
        val lights = FloatArray(DL_OFFSETS.size) { i -> (startLight + DL_OFFSETS[i]).coerceIn(0f, 100f) }
        val maxChromas = DoubleArray(DH_OFFSETS.size * DL_OFFSETS.size) { -1.0 }

        fun seedDistance(hi: Int, sat: Float, li: Int): Int {
            val idx = hi * DL_OFFSETS.size + li
            var most = maxChromas[idx]
            if (most < 0.0) {
                most = maxChroma(hues[hi].toDouble(), lights[li].toDouble())
                maxChromas[idx] = most
            }
            val share = (sat / 100.0).coerceIn(0.0, 1.0)
            val seed = Hct.from(normHues[hi], share * most, lights[li].toDouble()).toInt() or 0xFF000000.toInt()
            val dr = ((seed shr 16) and 0xFF) - targetR
            val dg = ((seed shr 8) and 0xFF) - targetG
            val db = (seed and 0xFF) - targetB
            return dr * dr + dg * dg + db * db
        }

        var bestHue = startHue
        var bestSat = startSat
        var bestLight = startLight
        var bestDistance = seedDistance(0, startSat, 0)

        // Visit smaller |dh| first so ties (including greys) keep the original hue instead of drifting by -2 degrees.
        if (bestDistance > 0) {
            outer@ for (hi in DH_OFFSETS.indices) {
                for (ds in DS_OFFSETS) {
                    val candSat = (startSat + ds).coerceIn(0f, 100f)
                    for (li in DL_OFFSETS.indices) {
                        if (hi == 0 && ds == 0 && li == 0) continue
                        val d = seedDistance(hi, candSat, li)
                        if (d < bestDistance) {
                            bestHue = hues[hi]
                            bestSat = candSat
                            bestLight = lights[li]
                            bestDistance = d
                            if (d == 0) break@outer
                        }
                    }
                }
            }
        }

        val result = SeedSliders(bestHue, bestSat, bestLight)
        synchronized(cacheLock) {
            wholeSeedSlidersCache[key] = result
        }
        return result
    }

    /**
     * The tone for something drawn on a background of [backgroundTone] that keeps [ratio] contrast with it, by
     * Material's own rule: darker on light backgrounds and lighter on dark ones, flipping where white and black
     * contrast equally (about tone 50). Where neither side reaches [ratio] it's the better of white and black.
     */
    fun foregroundTone(backgroundTone: Double, ratio: Double): Double =
        DynamicColor.foregroundTone(backgroundTone.coerceIn(0.0, 100.0), ratio)

    /**
     * [tone] moved, if it must be, to keep at least [ratio] contrast with [backgroundTone] on the [darker] side of it.
     */
    fun keepContrast(tone: Double, backgroundTone: Double, darker: Boolean, ratio: Double): Double =
        if (darker) min(tone, Contrast.darkerUnsafe(backgroundTone, ratio)) else max(tone, Contrast.lighterUnsafe(backgroundTone, ratio))

    /**
     * Calculates the standard relative luminance of an sRGB color.
     */
    fun calculateLuminance(@ColorInt color: Int): Double {
        fun channelLuminance(channel: Int): Double {
            val sRgb = channel / 255.0
            return if (sRgb <= 0.04045) sRgb / 12.92 else ((sRgb + 0.055) / 1.055).pow(2.4)
        }
        val r = channelLuminance((color shr 16) and 0xFF)
        val g = channelLuminance((color shr 8) and 0xFF)
        val b = channelLuminance(color and 0xFF)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    /**
     * Computes the WCAG contrast ratio between two colors (ranging from 1.0 to 21.0).
     */
    fun calculateContrastRatio(@ColorInt foreground: Int, @ColorInt background: Int): Double {
        val l1 = calculateLuminance(foreground)
        val l2 = calculateLuminance(background)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    /**
     * Darkens a color for high-contrast icon rendering while preserving its authentic
     * Material You hue and chroma.
     *
     * Used when the inner pill state is turned off on Material design widgets so
     * themed icons remain distinct and legible against colored or tinted pill backgrounds.
     *
     * @param color The source ARGB color.
     * @param targetTone The target M3 tone (default 24.0 for rich, deep contrast).
     */
    @ColorInt
    fun darkenForContrast(@ColorInt color: Int, targetTone: Double = 24.0): Int {
        val key = DarkenCacheKey(color, (if (targetTone == 0.0) 0.0 else targetTone).toBits())
        synchronized(cacheLock) {
            darkenForContrastCache[key]?.let { return it }
        }
        val hct = Hct.fromInt(color)
        val darkTone = min(hct.tone, targetTone)
        val chroma = if (hct.chroma < 4.0) hct.chroma else max(hct.chroma, 32.0)
        val darkened = Hct.from(
            hct.hue,
            chroma,
            darkTone.coerceIn(14.0, 30.0)
        )
        val result = darkened.toInt() or 0xFF000000.toInt()
        synchronized(cacheLock) {
            darkenForContrastCache[key] = result
        }
        return result
    }

    data class ThreeTierAccentedPalette(
        @get:ColorInt val primaryDarker: Int,    // 1st: Darker accented
        @get:ColorInt val secondLighter: Int,    // 2nd: A little lighter than primary
        @get:ColorInt val thirdLighter: Int      // 3rd: A little lighter than second (grounded in darker accented, never bright)
    )

    /**
     * Resolves an authentic three-tier Material Design darker-accented color palette:
     * 1. Primary: Darker accented (Tone ~54 on dark surfaces, Tone ~36 on light surfaces)
     * 2. Second: A little lighter than primary (Tone ~68 on dark, Tone ~48 on light)
     * 3. Third: A little lighter than second (Tone ~80 on dark, Tone ~60 on light)
     *
     * Focuses on darker accented tones without washed-out bright accented highlights.
     */
    fun getThreeTierAccentedPalette(
        @ColorInt primaryColor: Int,
        @ColorInt secondaryColor: Int = primaryColor,
        isPillLight: Boolean = false
    ): ThreeTierAccentedPalette {
        val key = ThreeTierCacheKey(primaryColor, secondaryColor, isPillLight)
        synchronized(cacheLock) {
            threeTierPaletteCache[key]?.let { return it }
        }
        val result = try {
            val hctP = Hct.fromInt(primaryColor)
            val hctS = if (secondaryColor != primaryColor && secondaryColor != 0) Hct.fromInt(secondaryColor) else hctP

            val pTone = if (isPillLight) 34.0 else 50.0
            val sTone = if (isPillLight) 46.0 else 64.0
            val tTone = if (isPillLight) 58.0 else 76.0

            val pChroma = if (hctP.chroma < 4.0) hctP.chroma else max(hctP.chroma, 32.0).coerceIn(24.0, 52.0)
            val sChroma = if (hctS.chroma < 4.0) hctS.chroma else max(hctS.chroma, 26.0).coerceIn(20.0, 44.0)
            val tChroma = if (hctP.chroma < 4.0) hctP.chroma else max(hctP.chroma * 0.8, 18.0).coerceIn(16.0, 36.0)

            val p = Hct.from(hctP.hue, pChroma, pTone).toInt() or 0xFF000000.toInt()
            val s = Hct.from(hctS.hue, sChroma, sTone).toInt() or 0xFF000000.toInt()
            val t = Hct.from(hctP.hue, tChroma, tTone).toInt() or 0xFF000000.toInt()

            ThreeTierAccentedPalette(p, s, t)
        } catch (_: Throwable) {
            if (isPillLight) {
                ThreeTierAccentedPalette(0xFF004D40.toInt(), 0xFF00695C.toInt(), 0xFF00897B.toInt())
            } else {
                ThreeTierAccentedPalette(0xFF00796B.toInt(), 0xFF009688.toInt(), 0xFF26A69A.toInt())
            }
        }
        synchronized(cacheLock) {
            threeTierPaletteCache[key] = result
        }
        return result
    }

    data class FourColorMaterialGPalette(
        @get:ColorInt val rightArcAndBar: Int,  // Quadrant 1: Horizontal crossbar & right arc (Google Blue position)
        @get:ColorInt val bottomArc: Int,        // Quadrant 2: Bottom arc (Google Green position)
        @get:ColorInt val leftArc: Int,          // Quadrant 3: Left arc (Google Yellow position)
        @get:ColorInt val topArc: Int            // Quadrant 4: Top arc (Google Red position)
    )

    /**
     * Resolves an authentic 4-color Material You G Icon palette that maps harmoniously
     * to the quadrants and continuous sweep gradient of the Material G Logo:
     * - Quadrant 1 / Right Arc & Crossbar (0° to 30° / 330° to 360°): Primary anchor color
     * - Quadrant 2 / Bottom Arc (30° to 135°): Secondary harmonized tone from user's theme palette
     * - Quadrant 3 / Left Arc (135° to 225°): Tertiary accented tone from user's theme palette
     * - Quadrant 4 / Top Arc (225° to 330°): Lighter tonal accent from user's theme palette
     *
     * In HCT color space, all 4 quadrants strictly stay within the user's Material You
     * theme palette without artificial rainbow hue rotations (+135°, +220°), ensuring the
     * 4 colors sync together as elegant Material accented colors rather than striped blocks.
     */
    fun getFourColorMaterialGPalette(
        @ColorInt primaryColor: Int,
        @ColorInt secondaryColor: Int = primaryColor,
        @ColorInt tertiaryColor: Int = 0,
        isPillLight: Boolean = false
    ): FourColorMaterialGPalette {
        val key = FourColorCacheKey(primaryColor, secondaryColor, tertiaryColor, isPillLight)
        synchronized(cacheLock) {
            fourColorPaletteCache[key]?.let { return it }
        }
        val result = try {
            val hctP = Hct.fromInt(primaryColor)
            val hctS = if (secondaryColor != primaryColor && secondaryColor != 0) Hct.fromInt(secondaryColor) else hctP
            val hctT = if (tertiaryColor != 0 && tertiaryColor != primaryColor) Hct.fromInt(tertiaryColor) else hctP

            val pTone = if (isPillLight) 36.0 else 58.0
            val sTone = if (isPillLight) 44.0 else 66.0
            val tTone = if (isPillLight) 52.0 else 74.0
            val qTone = if (isPillLight) 60.0 else 82.0

            val pChroma = if (hctP.chroma < 4.0) hctP.chroma else max(hctP.chroma, 30.0).coerceIn(24.0, 52.0)
            val sChroma = if (hctS.chroma < 4.0) hctS.chroma else max(hctS.chroma, 22.0).coerceIn(18.0, 44.0)
            val tChroma = if (hctT.chroma < 4.0) hctT.chroma else max(hctT.chroma, 20.0).coerceIn(16.0, 40.0)
            val qChroma = if (hctP.chroma < 4.0) hctP.chroma else max(hctP.chroma * 0.75, 18.0).coerceIn(16.0, 36.0)

            // Quadrant 1: Primary anchor hue (Right Arc & Crossbar)
            val c1 = Hct.from(hctP.hue, pChroma, pTone).toInt() or 0xFF000000.toInt()

            // Quadrant 2: Secondary harmonized tone from user's secondary palette (Bottom Arc)
            val c2 = Hct.from(hctS.hue, sChroma, sTone).toInt() or 0xFF000000.toInt()

            // Quadrant 3: Tertiary dynamic tone from user's tertiary palette (Left Arc)
            val c3 = Hct.from(hctT.hue, tChroma, tTone).toInt() or 0xFF000000.toInt()

            // Quadrant 4: Lighter tonal accent from user's primary/tertiary palette (Top Arc)
            val c4 = Hct.from(hctP.hue, qChroma, qTone).toInt() or 0xFF000000.toInt()

            FourColorMaterialGPalette(c1, c2, c3, c4)
        } catch (_: Throwable) {
            val tier = getThreeTierAccentedPalette(primaryColor, secondaryColor, isPillLight)
            FourColorMaterialGPalette(tier.primaryDarker, tier.secondLighter, tier.thirdLighter, tier.primaryDarker)
        }
        synchronized(cacheLock) {
            fourColorPaletteCache[key] = result
        }
        return result
    }
}

