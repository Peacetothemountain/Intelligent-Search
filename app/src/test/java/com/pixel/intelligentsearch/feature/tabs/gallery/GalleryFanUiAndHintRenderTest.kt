package com.pixel.intelligentsearch.feature.tabs.gallery

import android.content.Context
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies [SwatchFan] (zero-FBO ComposeShader edge shadows & radial deck shadow) and [drawFanHint]
 * (cached shader + local-matrix comet & radial clear masks) render cleanly in Robolectric/Compose.
 */
@HiltAndroidTest
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class GalleryFanUiAndHintRenderTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()
    private val sampleWallColors = listOf(Color(0xFF4285F4), Color(0xFF34A853), Color(0xFF1A1C1E))

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        GalleryLive.prefs(context).edit(commit = true) {
            clear()
            put(SettingsManager.GALLERY_HINTS, true)
        }
    }

    @After
    fun tearDown() {
        GalleryLive.prefs(context).edit(commit = true) { clear() }
    }

    @Test
    fun swatchFanRendersLightAndDarkAndTurnsCleanly() {
        val clock = MotionClock()
        val engine = FanEngine(clock, stripOfLook(0))
        engine.layout()
        val actions = FanActions(
            onOpen = { _, _, _ -> },
            isRaisedHidden = { false },
            rects = arrayOfNulls(1)
        )
        var darkTheme by mutableStateOf(false)

        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = darkTheme) {
                CompositionLocalProvider(LocalGalleryWallpaperColors provides sampleWallColors) {
                    SwatchFan(
                        engine = engine,
                        phoneDark = darkTheme,
                        bleed = 16.dp,
                        wallColors = sampleWallColors,
                        actions = actions,
                        rootCoords = { null }
                    )
                }
            }
        }
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("All looks, a fan of swatch cards").assertExists()

        // Turn the fan to another strip and toggle dark theme so edge shadows & strips re-evaluate cleanly.
        compose.runOnIdle {
            engine.turnTo(stripOfLook(3))
            engine.layout()
            darkTheme = true
        }
        compose.mainClock.advanceTimeBy(100)
        compose.waitForIdle()
        compose.onNodeWithContentDescription("All looks, a fan of swatch cards").assertExists()
    }

    @Test
    fun drawFanHintRendersActiveCometAndReusesCachedShadersAcrossFrames() {
        val clock = MotionClock()
        val engine = FanEngine(clock, stripOfLook(0))
        engine.layout()
        val hint = FanHint(GalleryLive.prefs(context))
        // Prime light > 0.01f and move comet head ahead of tail so the comet glow, core, and clear masks all draw.
        hint.step(0.05f, lit = true, to = FanHint.F0)
        hint.step(0.05f, lit = true, to = 75f)
        assertTrue("Hint light must be active for comet draw path", hint.light >= 0.01f)

        val paints = HintPaints()
        val hintColors = HintColors(
            arrow = Color(0xFF4285F4),
            glow = Color(0xFFFF9A3D),
            core = Color.White
        )
        var frameTick by mutableIntStateOf(0)

        compose.setContent {
            Box(
                modifier = Modifier
                    .size(360.dp, 468.dp)
                    .drawBehind {
                        if (frameTick >= 0) {
                            drawFanHint(engine, hint, unit = 3f, colors = hintColors, paints = paints)
                        }
                    }
            )
        }
        compose.waitForIdle()
        compose.onRoot().captureToImage()

        val glowShader1 = paints.glow.shader
        val coreShader1 = paints.core.shader
        val clearShader1 = paints.clear.shader
        assertNotNull("Glow comet shader must be initialized", glowShader1)
        assertNotNull("Core comet shader must be initialized", coreShader1)
        assertNotNull("Radial clear shader must be initialized", clearShader1)

        // Advance comet position and trigger another draw pass; all shaders must be reused without reallocation.
        compose.runOnIdle {
            hint.step(0.05f, lit = true, to = 25f)
            frameTick++
        }
        compose.waitForIdle()
        compose.onRoot().captureToImage()

        assertSame("Glow LinearGradient must be reused across frames", glowShader1, paints.glow.shader)
        assertSame("Core LinearGradient must be reused across frames", coreShader1, paints.core.shader)
        assertSame("Clear RadialGradient must be reused across frames", clearShader1, paints.clear.shader)
    }
}
