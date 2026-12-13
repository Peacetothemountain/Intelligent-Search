package com.pixel.intelligentsearch.core.theme

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.core.graphics.ColorUtils as AndroidColorUtils
import com.pixel.intelligentsearch.core.theme.mcu.Cam16
import com.pixel.intelligentsearch.core.theme.mcu.Contrast
import com.pixel.intelligentsearch.core.theme.mcu.DislikeAnalyzer
import com.pixel.intelligentsearch.core.theme.mcu.DynamicScheme
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import com.pixel.intelligentsearch.core.theme.mcu.HctSolver
import com.pixel.intelligentsearch.core.theme.mcu.MaterialDynamicColors
import com.pixel.intelligentsearch.core.theme.mcu.MathUtils
import com.pixel.intelligentsearch.core.theme.mcu.QuantizerCelebi
import com.pixel.intelligentsearch.core.theme.mcu.SchemeTonalSpot
import com.pixel.intelligentsearch.core.theme.mcu.Score
import com.pixel.intelligentsearch.core.theme.mcu.TonalPalette
import com.pixel.intelligentsearch.core.theme.mcu.Variant
import com.pixel.intelligentsearch.feature.widget.FestiveWidgetGarlandBitmap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FestiveAndMcuCoverageTest {

    @Before
    fun setUp() {
        FestiveWidgetGarlandBitmap.clearCache()
    }

    @After
    fun tearDown() {
        FestiveWidgetGarlandBitmap.clearCache()
    }

    // --- FestiveTheme ---

    @Test
    fun christmasColorSchemesHaveDistinctErrorAllFixedRolesAndWcagAaContrast() {
        val light = christmasColorScheme(darkTheme = false)
        val dark = christmasColorScheme(darkTheme = true)

        // Distinct error family vs crimson primary in both light and dark schemes.
        assertNotEquals(light.primary, light.error)
        assertNotEquals(light.primaryContainer, light.errorContainer)
        assertNotEquals(dark.primary, dark.error)
        assertNotEquals(dark.primaryContainer, dark.errorContainer)

        // All 12 *Fixed* roles are populated (non-Unspecified, opaque) and invariant between light and dark.
        val lightFixed = listOf(
            light.primaryFixed,
            light.primaryFixedDim,
            light.onPrimaryFixed,
            light.onPrimaryFixedVariant,
            light.secondaryFixed,
            light.secondaryFixedDim,
            light.onSecondaryFixed,
            light.onSecondaryFixedVariant,
            light.tertiaryFixed,
            light.tertiaryFixedDim,
            light.onTertiaryFixed,
            light.onTertiaryFixedVariant
        )
        val darkFixed = listOf(
            dark.primaryFixed,
            dark.primaryFixedDim,
            dark.onPrimaryFixed,
            dark.onPrimaryFixedVariant,
            dark.secondaryFixed,
            dark.secondaryFixedDim,
            dark.onSecondaryFixed,
            dark.onSecondaryFixedVariant,
            dark.tertiaryFixed,
            dark.tertiaryFixedDim,
            dark.onTertiaryFixed,
            dark.onTertiaryFixedVariant
        )
        assertEquals(12, lightFixed.size)
        assertEquals(lightFixed, darkFixed)
        for (c in lightFixed) {
            assertNotEquals(Color.Unspecified, c)
            assertEquals(255, AndroidColor.alpha(c.toArgb()))
        }

        // WCAG AA contrast (>= 4.5:1) for key foreground/background role pairs in both modes.
        for ((mode, scheme) in listOf("light" to light, "dark" to dark)) {
            assertWcagAa("$mode onPrimary/primary", scheme.onPrimary, scheme.primary)
            assertWcagAa("$mode onSurface/surface", scheme.onSurface, scheme.surface)
            assertWcagAa("$mode onError/error", scheme.onError, scheme.error)
            assertWcagAa("$mode onSurfaceVariant/surface", scheme.onSurfaceVariant, scheme.surface)
            assertWcagAa("$mode onPrimaryContainer/primaryContainer", scheme.onPrimaryContainer, scheme.primaryContainer)
            assertWcagAa("$mode onSecondary/secondary", scheme.onSecondary, scheme.secondary)
            assertWcagAa("$mode onTertiary/tertiary", scheme.onTertiary, scheme.tertiary)
            assertWcagAa("$mode onErrorContainer/errorContainer", scheme.onErrorContainer, scheme.errorContainer)
            assertWcagAa("$mode onPrimaryFixed/primaryFixed", scheme.onPrimaryFixed, scheme.primaryFixed)
        }
    }

    @Test
    fun christmasWidgetColorsReflectLightAndDarkSchemes() {
        val lightScheme = christmasColorScheme(darkTheme = false)
        val darkScheme = christmasColorScheme(darkTheme = true)
        val lightWidget = christmasWidgetColors(isDark = false)
        val darkWidget = christmasWidgetColors(isDark = true)

        assertTrue(lightWidget.isDynamicActive)
        assertTrue(darkWidget.isDynamicActive)
        assertEquals(lightScheme.primary.toArgb(), lightWidget.primary)
        assertEquals(darkScheme.primary.toArgb(), darkWidget.primary)
        assertEquals(lightScheme.secondary.toArgb(), lightWidget.secondary)
        assertEquals(darkScheme.tertiary.toArgb(), darkWidget.tertiary)
        assertNotEquals(lightWidget.surfaceContainer, darkWidget.surfaceContainer)
        assertNotEquals(lightWidget.lockedPill, darkWidget.lockedPill)
        assertTrue(FestiveWidgetGarlandBitmap.isDarkBackground(darkWidget.lockedPill))
        assertFalse(FestiveWidgetGarlandBitmap.isDarkBackground(lightWidget.lockedPill))
    }

    // --- FestiveWidgetGarlandBitmap ---

    @Test
    fun festiveGarlandRendersSwagsAcrossWidthsRespectsCornerInsetCachesAndAdaptsContrast() {
        // 1-swag (narrow < 165dp), 2-swag (medium 165..249dp), 3-swag (wide 250..419dp), and ultra-wide capped.
        val narrow = FestiveWidgetGarlandBitmap.render(widthDp = 140f, cornerRadiusDp = 28f, isDark = true)
        val medium = FestiveWidgetGarlandBitmap.render(widthDp = 210f, cornerRadiusDp = 32f, isDark = true)
        val wide = FestiveWidgetGarlandBitmap.render(widthDp = 340f, cornerRadiusDp = 32f, isDark = true)
        val ultraWide = FestiveWidgetGarlandBitmap.render(widthDp = 640f, cornerRadiusDp = 32f, isDark = true)

        assertTrue(narrow.width < medium.width)
        assertTrue(medium.width < wide.width)
        assertEquals(FestiveWidgetGarlandBitmap.MAX_BITMAP_WIDTH_PX, ultraWide.width)

        for ((label, bmp) in listOf("narrow" to narrow, "medium" to medium, "wide" to wide, "ultraWide" to ultraWide)) {
            assertTrue("$label must have positive dimensions", bmp.width > 0 && bmp.height > 0)
            val nonEmpty = countNonTransparentPixels(bmp)
            assertTrue("$label must render non-empty garland pixels (got $nonEmpty)", nonEmpty > 200)
            // Far top corners remain transparent thanks to rounded capsule corner inset.
            assertEquals("$label top-left corner must remain clear", 0, AndroidColor.alpha(bmp.getPixel(0, 0)))
            assertEquals("$label top-right corner must remain clear", 0, AndroidColor.alpha(bmp.getPixel(bmp.width - 1, 0)))
        }

        // LruCache returns exact same instance on hit, distinct on key miss, fresh after clearCache().
        val cachedHit = FestiveWidgetGarlandBitmap.render(widthDp = 210f, cornerRadiusDp = 32f, isDark = true)
        assertSame(medium, cachedHit)
        val lightVariant = FestiveWidgetGarlandBitmap.render(widthDp = 210f, cornerRadiusDp = 32f, isDark = false)
        assertNotSame(medium, lightVariant)
        assertFalse("Dark and light rim palettes must produce distinct pixels", medium.sameAs(lightVariant))

        FestiveWidgetGarlandBitmap.clearCache()
        val postClear = FestiveWidgetGarlandBitmap.render(widthDp = 210f, cornerRadiusDp = 32f, isDark = true)
        assertNotSame(medium, postClear)

        // renderForBackground selects dark vs light contrast palette automatically.
        val forDark = FestiveWidgetGarlandBitmap.renderForBackground(widthDp = 260f, cornerRadiusDp = 28f, backgroundColorArgb = 0xFF101D16.toInt())
        val forLight = FestiveWidgetGarlandBitmap.renderForBackground(widthDp = 260f, cornerRadiusDp = 28f, backgroundColorArgb = 0xFFF6FBF8.toInt())
        assertFalse(forDark.sameAs(forLight))
        assertTrue(
            "Dark-mode garland must be brighter on average than light-mode garland",
            averageOpaqueLuminance(forDark) > averageOpaqueLuminance(forLight)
        )
    }

    // --- Vendored MCU: QuantizerCelebi, Score, Hct, HctSolver, Cam16, DislikeAnalyzer ---

    @Test
    fun quantizerCelebiAndScoreExtractDominantChromaticColorsAndFallbackOnMonochrome() {
        val crimson = 0xFFD32F2F.toInt()
        val emerald = 0xFF2E7D32.toInt()
        val gold = 0xFFF9A825.toInt()
        val pixels = IntArray(300) { i ->
            when {
                i < 150 -> crimson
                i < 240 -> emerald
                else -> gold
            }
        }

        val quantized = QuantizerCelebi.quantize(pixels, 16)
        assertTrue(quantized.isNotEmpty())
        assertEquals(300, quantized.values.sum())
        assertTrue(quantized.keys.any { colorClose(it, crimson) })
        assertTrue(quantized.keys.any { colorClose(it, emerald) })
        assertTrue(quantized.keys.any { colorClose(it, gold) })

        // Score prefers chromatic blue over dominant neutral gray.
        val gray = 0xFF808080.toInt()
        val vividBlue = 0xFF1A73E8.toInt()
        val ranked = Score.score(mapOf(gray to 800, vividBlue to 200))
        assertEquals(1, ranked.size)
        assertEquals(vividBlue, ranked.first())

        // Score falls back to provided fallback color when all inputs are monochrome grays.
        val fallback = 0xFF6750A4.toInt()
        val monoRanked = Score.score(mapOf(0xFF111111.toInt() to 100, 0xFF777777.toInt() to 200, 0xFFEEEEEE.toInt() to 100), 4, fallback)
        assertEquals(listOf(fallback), monoRanked)
    }

    @Test
    fun hctSolverCam16RoundTripAndDislikeAnalyzerMaintainAccuracy() {
        val samples = listOf(
            Triple(25.0, 48.0, 45.0),
            Triple(145.0, 36.0, 50.0),
            Triple(255.0, 52.0, 40.0),
            Triple(320.0, 40.0, 65.0),
            Triple(60.0, 30.0, 75.0)
        )
        for ((hue, chroma, tone) in samples) {
            val argb = HctSolver.solveToInt(hue, chroma, tone)
            val hct = Hct.fromInt(argb)
            val cam = Cam16.fromInt(argb)

            assertEquals("Tone accuracy for ($hue,$chroma,$tone)", tone, hct.tone, 1.0)
            assertTrue(
                "Hue accuracy for ($hue,$chroma,$tone): got ${cam.hue}",
                MathUtils.differenceDegrees(hue, cam.hue) < 3.0
            )
            assertTrue("Chroma stays within requested bound", cam.chroma <= chroma + 1.5)
            assertEquals(argb, Hct.from(hue, chroma, tone).toInt())
        }

        // Extremes map cleanly to black and white.
        assertEquals(0xFF000000.toInt(), HctSolver.solveToInt(200.0, 40.0, 0.0))
        assertEquals(0xFFFFFFFF.toInt(), HctSolver.solveToInt(200.0, 40.0, 100.0))

        // DislikeAnalyzer flags dark yellow-green and lightens it to tone 70.
        val disliked = Hct.from(100.0, 40.0, 40.0)
        assertTrue(DislikeAnalyzer.isDisliked(disliked))
        val fixed = DislikeAnalyzer.fixIfDisliked(disliked)
        assertFalse(DislikeAnalyzer.isDisliked(fixed))
        assertEquals(70.0, fixed.tone, 1.0)
    }

    // --- Vendored MCU: MaterialDynamicColors, Schemes & TonalPalette ---

    @Test
    fun materialDynamicColorsSchemesAndTonalPaletteMeetContrastAndDeterminismInvariants() {
        val mdc = MaterialDynamicColors()
        val seeds = listOf(0xFF1A73E8.toInt(), 0xFFB51E28.toInt(), 0xFF2E7D32.toInt(), 0xFF7B1FA2.toInt())

        for (seed in seeds) {
            val source = Hct.fromInt(seed)
            for (isDark in listOf(false, true)) {
                val tonalSpot = SchemeTonalSpot(source, isDark, 0.0)
                val expressive = buildExpressiveScheme(source, isDark, 0.0)
                val vibrant = buildVibrantScheme(source, isDark, 0.0)

                for (scheme in listOf(tonalSpot, expressive, vibrant)) {
                    assertMcuContrast("${scheme.variant} dark=$isDark onPrimary/primary", mdc.onPrimary().getArgb(scheme), mdc.primary().getArgb(scheme), 4.5)
                    assertMcuContrast("${scheme.variant} dark=$isDark onSurface/surface", mdc.onSurface().getArgb(scheme), mdc.surface().getArgb(scheme), 4.5)
                    assertMcuContrast("${scheme.variant} dark=$isDark onSecondary/secondary", mdc.onSecondary().getArgb(scheme), mdc.secondary().getArgb(scheme), 4.5)
                    assertMcuContrast("${scheme.variant} dark=$isDark onTertiary/tertiary", mdc.onTertiary().getArgb(scheme), mdc.tertiary().getArgb(scheme), 4.5)
                    assertMcuContrast("${scheme.variant} dark=$isDark onError/error", mdc.onError().getArgb(scheme), mdc.error().getArgb(scheme), 4.5)
                    assertMcuContrast("${scheme.variant} dark=$isDark onPrimaryFixed/primaryFixed", mdc.onPrimaryFixed().getArgb(scheme), mdc.primaryFixed().getArgb(scheme), 4.5)
                }

                // High contrast level (1.0) boosts primary/surface contrast to >= 7.0 (AAA).
                val highContrast = SchemeTonalSpot(source, isDark, 1.0)
                assertMcuContrast("highContrast dark=$isDark onPrimary/primary", highContrast.onPrimary, highContrast.primary, 7.0)
                assertMcuContrast("highContrast dark=$isDark onSurface/surface", highContrast.onSurface, highContrast.surface, 7.0)
            }
        }

        // TonalPalette.getKeyColor() lazy initialization is cached and deterministic across instances.
        val p1 = TonalPalette.fromHueAndChroma(210.0, 48.0)
        val p2 = TonalPalette.fromHueAndChroma(210.0, 48.0)
        val k1a = p1.keyColor
        val k1b = p1.keyColor
        val k2 = p2.keyColor
        assertSame("Repeated getKeyColor() calls must return the cached Hct instance", k1a, k1b)
        assertEquals("Independent palettes with identical hue/chroma must compute identical keyColor", k1a.toInt(), k2.toInt())
        assertTrue(MathUtils.differenceDegrees(210.0, k1a.hue) < 3.0)
        assertEquals(p1.tone(40), p2.tone(40))
        assertEquals(40.0, Hct.fromInt(p1.tone(40)).tone, 1.5)
        assertTrue(Contrast.ratioOfTones(90.0, 30.0) > 4.5)
    }

    // --- Helpers ---

    private fun buildExpressiveScheme(source: Hct, isDark: Boolean, contrastLevel: Double): DynamicScheme {
        val hues = doubleArrayOf(0.0, 21.0, 51.0, 121.0, 151.0, 191.0, 271.0, 321.0, 360.0)
        val secRot = doubleArrayOf(45.0, 95.0, 45.0, 20.0, 45.0, 90.0, 45.0, 45.0, 45.0)
        val terRot = doubleArrayOf(120.0, 120.0, 20.0, 45.0, 20.0, 15.0, 20.0, 120.0, 120.0)
        return DynamicScheme(
            source,
            Variant.EXPRESSIVE,
            isDark,
            contrastLevel,
            TonalPalette.fromHueAndChroma(MathUtils.sanitizeDegreesDouble(source.hue + 240.0), 40.0),
            TonalPalette.fromHueAndChroma(DynamicScheme.getRotatedHue(source, hues, secRot), 24.0),
            TonalPalette.fromHueAndChroma(DynamicScheme.getRotatedHue(source, hues, terRot), 32.0),
            TonalPalette.fromHueAndChroma(MathUtils.sanitizeDegreesDouble(source.hue + 15.0), 8.0),
            TonalPalette.fromHueAndChroma(MathUtils.sanitizeDegreesDouble(source.hue + 15.0), 12.0)
        )
    }

    private fun buildVibrantScheme(source: Hct, isDark: Boolean, contrastLevel: Double): DynamicScheme {
        val hues = doubleArrayOf(0.0, 41.0, 61.0, 101.0, 131.0, 181.0, 251.0, 301.0, 360.0)
        val secRot = doubleArrayOf(18.0, 15.0, 10.0, 12.0, 15.0, 18.0, 15.0, 12.0, 12.0)
        val terRot = doubleArrayOf(35.0, 30.0, 20.0, 25.0, 30.0, 35.0, 30.0, 25.0, 25.0)
        return DynamicScheme(
            source,
            Variant.VIBRANT,
            isDark,
            contrastLevel,
            TonalPalette.fromHueAndChroma(source.hue, 200.0),
            TonalPalette.fromHueAndChroma(DynamicScheme.getRotatedHue(source, hues, secRot), 24.0),
            TonalPalette.fromHueAndChroma(DynamicScheme.getRotatedHue(source, hues, terRot), 32.0),
            TonalPalette.fromHueAndChroma(source.hue, 10.0),
            TonalPalette.fromHueAndChroma(source.hue, 12.0)
        )
    }

    private fun assertWcagAa(label: String, fg: Color, bg: Color) {
        val ratio = AndroidColorUtils.calculateContrast(fg.toArgb(), bg.toArgb())
        assertTrue("$label contrast $ratio must be >= 4.5", ratio >= 4.5)
    }

    private fun assertMcuContrast(label: String, fgArgb: Int, bgArgb: Int, minRatio: Double) {
        val ratio = AndroidColorUtils.calculateContrast(fgArgb, bgArgb)
        assertTrue("$label contrast $ratio must be >= $minRatio", ratio >= minRatio)
    }

    private fun countNonTransparentPixels(bmp: Bitmap): Int {
        var count = 0
        for (y in 0 until bmp.height) {
            for (x in 0 until bmp.width) {
                if (AndroidColor.alpha(bmp.getPixel(x, y)) > 0) count++
            }
        }
        return count
    }

    private fun averageOpaqueLuminance(bmp: Bitmap): Double {
        var sum = 0.0
        var count = 0
        for (y in 0 until bmp.height) {
            for (x in 0 until bmp.width) {
                val px = bmp.getPixel(x, y)
                if (AndroidColor.alpha(px) >= 200) {
                    sum += MaterialYouPaletteHelper.calculateLuminance(px)
                    count++
                }
            }
        }
        return if (count == 0) 0.0 else sum / count
    }

    private fun colorClose(a: Int, b: Int, tolerance: Int = 12): Boolean =
        abs(AndroidColor.red(a) - AndroidColor.red(b)) <= tolerance &&
            abs(AndroidColor.green(a) - AndroidColor.green(b)) <= tolerance &&
            abs(AndroidColor.blue(a) - AndroidColor.blue(b)) <= tolerance
}
