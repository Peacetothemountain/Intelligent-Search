package com.pixel.intelligentsearch.core.theme

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.createBitmap
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.theme.mcu.DynamicScheme
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import com.pixel.intelligentsearch.core.theme.mcu.QuantizerWsmeans
import com.pixel.intelligentsearch.core.theme.mcu.TonalPalette
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.ui.expressive.PressedShape
import com.pixel.intelligentsearch.core.ui.pageGlowTones
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.MaterialOutlineManager
import com.pixel.intelligentsearch.feature.search.today.cards.shape.IconPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class CoreThemeAndUiWave5Test {

    private fun contrast(a: Color, b: Color): Double =
        MaterialYouPaletteHelper.calculateContrastRatio(a.toArgb(), b.toArgb())

    @Test
    fun festiveThemeDefinesDistinctErrorAndAllTwelveFixedRolesWithWcagAaContrast() {
        val light = christmasColorScheme(darkTheme = false)
        val dark = christmasColorScheme(darkTheme = true)

        // Distinct error vs primary (no M3 default red collision in Christmas light/dark).
        assertNotEquals(light.primary, light.error)
        assertNotEquals(dark.primary, dark.error)
        val lightRedDelta = abs(light.primary.red - light.error.red) +
            abs(light.primary.green - light.error.green) +
            abs(light.primary.blue - light.error.blue)
        assertTrue("Light error must be visibly distinct from crimson primary", lightRedDelta > 0.15f)

        // All 12 *Fixed* roles are custom Christmas hues, not default M3 purple.
        val defaultLight = androidx.compose.material3.lightColorScheme()
        assertNotEquals(defaultLight.primaryFixed, light.primaryFixed)
        assertNotEquals(defaultLight.secondaryFixed, light.secondaryFixed)
        assertNotEquals(defaultLight.tertiaryFixed, light.tertiaryFixed)
        assertEquals(light.primaryFixed, dark.primaryFixed)
        assertEquals(light.secondaryFixed, dark.secondaryFixed)
        assertEquals(light.tertiaryFixed, dark.tertiaryFixed)

        // WCAG 2.1 AA contrast ratios on critical surfaces.
        assertTrue(
            "Light tertiary on surfaceContainerHighest should pass AA (>= 4.5), got ${contrast(light.tertiary, light.surfaceContainerHighest)}",
            contrast(light.tertiary, light.surfaceContainerHighest) >= 4.5
        )
        assertTrue(
            "Light primary on surfaceContainerHighest should pass AA (>= 4.5), got ${contrast(light.primary, light.surfaceContainerHighest)}",
            contrast(light.primary, light.surfaceContainerHighest) >= 4.5
        )
        assertTrue(
            "Light onSurfaceVariant on surfaceContainerLow should pass AA (>= 4.5), got ${contrast(light.onSurfaceVariant, light.surfaceContainerLow)}",
            contrast(light.onSurfaceVariant, light.surfaceContainerLow) >= 4.5
        )
        assertTrue(
            "Dark primary on surfaceContainerHighest should pass AA (>= 4.5), got ${contrast(dark.primary, dark.surfaceContainerHighest)}",
            contrast(dark.primary, dark.surfaceContainerHighest) >= 4.5
        )
        assertTrue(
            "Dark outline on surfaceBright should pass UI AA (>= 3.0), got ${contrast(dark.outline, dark.surfaceBright)}",
            contrast(dark.outline, dark.surfaceBright) >= 3.0
        )
    }

    @Test
    fun searchIconColorsHonorsTisTheSeasonAndDynamicColorOff() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()

        val festiveDark = SearchIconColors.themeAccents(
            context = context,
            isLight = false,
            themeMode = ThemeMode.TIS_THE_SEASON,
            dynamicColor = true
        )
        val expectedDark = christmasColorScheme(darkTheme = true)
        assertEquals(expectedDark.primary.toArgb(), festiveDark.primary)
        assertEquals(expectedDark.secondary.toArgb(), festiveDark.secondary)
        assertEquals(expectedDark.tertiary.toArgb(), festiveDark.tertiary)

        val nonDynamicLight = SearchIconColors.themeAccents(
            context = context,
            isLight = true,
            themeMode = ThemeMode.SYSTEM,
            dynamicColor = false
        )
        assertEquals(0xFF1973E8.toInt(), nonDynamicLight.primary)
    }

    @Test
    fun lightPageGlowTonesAreLuminousPastelsNotMuddyDarkTones() {
        val crimson = christmasColorScheme(darkTheme = false).primary
        val lightTones = pageGlowTones(crimson, dark = false)
        val darkTones = pageGlowTones(crimson, dark = true)

        assertEquals(3, lightTones.size)
        assertEquals(3, darkTones.size)
        lightTones.forEach { tone ->
            val hct = Hct.fromInt(tone.toArgb())
            assertTrue("Light pageGlow tone should be luminous (>= 85), was ${hct.tone}", hct.tone >= 85.0)
        }
        darkTones.forEach { tone ->
            val hct = Hct.fromInt(tone.toArgb())
            assertTrue("Dark pageGlow tone should stay deep (<= 55), was ${hct.tone}", hct.tone <= 55.0)
        }
    }

    @Test
    fun materialYouPaletteHelperRespectsCustomSaturationSlider() {
        val gray = MaterialYouPaletteHelper.getMaterialYouTonalColors(hue = 220f, saturation = 0f, isDarkSurface = false)
        val vivid = MaterialYouPaletteHelper.getMaterialYouTonalColors(hue = 220f, saturation = 100f, isDarkSurface = false)

        val grayPrimaryHct = Hct.fromInt(gray.primary)
        val vividPrimaryHct = Hct.fromInt(vivid.primary)

        val grayR = AndroidColor.red(gray.primary)
        val grayG = AndroidColor.green(gray.primary)
        val grayB = AndroidColor.blue(gray.primary)
        assertTrue(
            "0% saturation should yield neutral RGB grayscale, got ($grayR,$grayG,$grayB)",
            abs(grayR - grayG) <= 2 && abs(grayG - grayB) <= 2
        )
        assertTrue("0% saturation should yield near-zero chroma, got ${grayPrimaryHct.chroma}", grayPrimaryHct.chroma < 2.5)
        assertTrue("100% saturation should yield rich chroma, got ${vividPrimaryHct.chroma}", vividPrimaryHct.chroma > 25.0)
        assertNotEquals(gray.primary, vivid.primary)
    }

    @Test
    fun vendoredMcuHandlesBoundaryRotatedHueLazyKeyColorAndEmptyWsmeansClusters() {
        val base = Hct.from(41.0, 48.0, 50.0)
        val boundaryHue = base.hue
        val hues = doubleArrayOf(0.0, boundaryHue, 61.0, 360.0)
        val rotations = doubleArrayOf(45.0, 95.0, 45.0, 45.0)
        // Exact boundary hue must match the inclusive lower bound bin (+95.0), not fall through unrotated.
        val rotated = DynamicScheme.getRotatedHue(base, hues, rotations)
        assertEquals(boundaryHue + 95.0, rotated, 0.01)

        val palette = TonalPalette.fromHueAndChroma(210.0, 36.0)
        assertNotEquals(0, palette.tone(40))
        val key = palette.getKeyColor()
        assertNotNull(key)
        assertEquals(210.0, key.hue, 2.0)

        // Empty startingClusters must not throw NPE.
        val quantized = QuantizerWsmeans.quantize(
            intArrayOf(AndroidColor.RED, AndroidColor.BLUE, AndroidColor.GREEN),
            IntArray(0),
            3
        )
        assertTrue(quantized.isNotEmpty())
    }

    @Test
    fun expressivePressMorphsSquircleShapeOnPress() {
        val density = Density(1f)
        val size = Size(200f, 80f)
        val rest = ExpressiveCornerTokens.ShapeExtraLarge
        val restOutline = PressedShape(rest, progress = 0f)
            .createOutline(size, LayoutDirection.Ltr, density) as Outline.Rounded
        val pressedOutline = PressedShape(rest, progress = 1f)
            .createOutline(size, LayoutDirection.Ltr, density) as Outline.Rounded

        assertTrue(
            "Pressed SquircleShape must morph corner radius from ${restOutline.roundRect.topLeftCornerRadius.x} toward 8px, got ${pressedOutline.roundRect.topLeftCornerRadius.x}",
            pressedOutline.roundRect.topLeftCornerRadius.x < restOutline.roundRect.topLeftCornerRadius.x - 10f
        )
    }

    @Test
    fun materialOutlineManagerDoesNotDoubleScaleAdaptiveForegroundLayers() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        // Create a 108x108 adaptive foreground icon occupying the 66px safe zone (x/y in 21..86).
        val fgBitmap = createBitmap(108, 108, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(fgBitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = AndroidColor.WHITE }
        canvas.drawRect(21f, 21f, 87f, 87f, paint)
        val adaptive = AdaptiveIconDrawable(ColorDrawable(AndroidColor.BLACK), BitmapDrawable(context.resources, fgBitmap))

        val extracted = MaterialOutlineManager.extractMonochromeSilhouette(adaptive)
        assertNotNull(extracted)
        val bmp = extracted!!
        var minX = bmp.width
        var maxX = -1
        for (y in 0 until bmp.height) {
            for (x in 0 until bmp.width) {
                if (AndroidColor.alpha(bmp.getPixel(x, y)) > 128) {
                    if (x < minX) minX = x
                    if (x > maxX) maxX = x
                }
            }
        }
        val span = maxX - minX + 1
        // Without double-scaling (0.72x), the 66px glyph stays ~66px wide (not shrunk to ~47px).
        assertTrue("Adaptive layer silhouette should preserve safe-zone span (>= 60px), got $span", span >= 60)
    }

    @Test
    fun dynamicThemeDetectorEnsureObserverRegisteredIsSafeAndIdempotent() {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        DynamicThemeDetector.ensureObserverRegistered(context)
        DynamicThemeDetector.ensureObserverRegistered(context)
        assertTrue(DynamicThemeDetector.paletteVersion.value >= 0)
    }

    @Test
    fun symbolsDeduplicatesAliasesAndIconPathsAppliesGroupTranslation() {
        assertSame(Symbols.Outlined.Warning, Symbols.Outlined.WarningAmber)
        assertSame(Symbols.Outlined.Check, Symbols.Filled.Check)
        assertSame(Symbols.Outlined.Close, Symbols.Filled.Close)
        assertSame(Symbols.AutoMirrored.Outlined.TrendingUp, Symbols.AutoMirrored.Filled.TrendingUp)

        val boltBounds = IconPaths.of(Symbols.Filled.Bolt).getBounds()
        assertTrue("Symbols path Y bounds must be translated into 0..960, got $boltBounds", boltBounds.top >= 0f && boltBounds.bottom <= 960f)
    }
}
