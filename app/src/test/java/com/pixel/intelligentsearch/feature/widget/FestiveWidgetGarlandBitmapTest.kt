package com.pixel.intelligentsearch.feature.widget

import android.graphics.Color
import com.pixel.intelligentsearch.core.theme.MaterialYouPaletteHelper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class FestiveWidgetGarlandBitmapTest {

    @Test
    fun preservesAspectRatioWithinBinderWidthCapAcrossWidgetSizes() {
        FestiveWidgetGarlandBitmap.clearCache()
        val narrow = FestiveWidgetGarlandBitmap.render(widthDp = 160f, cornerRadiusDp = 28f, isDark = false)
        val wide = FestiveWidgetGarlandBitmap.render(widthDp = 420f, cornerRadiusDp = 28f, isDark = true)
        val tablet = FestiveWidgetGarlandBitmap.render(widthDp = 760f, cornerRadiusDp = 28f, isDark = true)

        assertTrue(narrow.width <= FestiveWidgetGarlandBitmap.MAX_BITMAP_WIDTH_PX)
        assertTrue(wide.width <= FestiveWidgetGarlandBitmap.MAX_BITMAP_WIDTH_PX)
        assertTrue(tablet.width <= FestiveWidgetGarlandBitmap.MAX_BITMAP_WIDTH_PX)

        // Ratio (width / height) must track (widthDp / HEIGHT_DP) so fitXY never distorts bulbs/berries.
        val expectedNarrowRatio = 160f / FestiveWidgetGarlandBitmap.HEIGHT_DP
        val actualNarrowRatio = narrow.width.toFloat() / narrow.height.toFloat()
        assertEquals(expectedNarrowRatio, actualNarrowRatio, 0.4f)

        val expectedWideRatio = 420f / FestiveWidgetGarlandBitmap.HEIGHT_DP
        val actualWideRatio = wide.width.toFloat() / wide.height.toFloat()
        assertEquals(expectedWideRatio, actualWideRatio, 0.5f)
    }

    @Test
    fun selectsDarkVsLightPaletteByBackgroundLuminanceWithStrongBulbContrast() {
        assertTrue(FestiveWidgetGarlandBitmap.isDarkBackground(0xFF16271E.toInt()))
        assertFalse(FestiveWidgetGarlandBitmap.isDarkBackground(0xFFFBFEFC.toInt()))

        // Every light-mode jewel bulb must have strong contrast against a white bar rim.
        FestiveWidgetGarlandBitmap.BULB_COLORS_LIGHT.forEach { bulb ->
            val ratio = MaterialYouPaletteHelper.calculateContrastRatio(bulb, Color.WHITE)
            assertTrue("Light-mode garland bulb 0x${Integer.toHexString(bulb)} contrast on white must be >= 4.0, got $ratio", ratio >= 4.0)
        }

        // Every dark-mode glowing bulb must have strong contrast against a dark pine bar rim.
        FestiveWidgetGarlandBitmap.BULB_COLORS_DARK.forEach { bulb ->
            val ratio = MaterialYouPaletteHelper.calculateContrastRatio(bulb, 0xFF16271E.toInt())
            assertTrue("Dark-mode garland bulb 0x${Integer.toHexString(bulb)} contrast on dark pine must be >= 4.5, got $ratio", ratio >= 4.5)
        }

        val lightBmp = FestiveWidgetGarlandBitmap.renderForBackground(320f, 28f, Color.WHITE)
        val darkBmp = FestiveWidgetGarlandBitmap.renderForBackground(320f, 28f, 0xFF121212.toInt())
        assertTrue(lightBmp.width > 0 && lightBmp.height > 0)
        assertTrue(darkBmp.width > 0 && darkBmp.height > 0)
    }
}
