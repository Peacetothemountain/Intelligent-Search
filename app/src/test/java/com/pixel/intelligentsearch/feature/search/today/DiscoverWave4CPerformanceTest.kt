package com.pixel.intelligentsearch.feature.search.today

import android.animation.ValueAnimator
import android.app.Application
import android.graphics.RuntimeShader
import android.os.Build
import android.os.PowerManager
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardData
import com.pixel.intelligentsearch.feature.search.today.cards.AppCardState
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.ShapedContent
import com.pixel.intelligentsearch.feature.search.today.cards.SiteData
import com.pixel.intelligentsearch.feature.search.today.cards.SnapLayout
import com.pixel.intelligentsearch.feature.search.today.cards.SnapModel
import com.pixel.intelligentsearch.feature.search.today.cards.grid.PartStatus
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardOutlineShape
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ProvideAmbientBudget
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapedCard
import com.pixel.intelligentsearch.feature.search.today.cards.shape.TIMELINE_MS
import com.pixel.intelligentsearch.feature.search.today.cards.shape.timelineDurationMs
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@HiltAndroidTest
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class DiscoverWave4CPerformanceTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        hilt.inject()
        setAnimatorDurationScale(1f)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(false)
    }

    @After
    fun tearDown() {
        setAnimatorDurationScale(1f)
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(false)
    }

    @Test
    fun idleCardsAndShapedCardComposeCleanlyInLightAndDarkThemes() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            assertNotNull(RuntimeShader(IDLE_LIGHT_AGSL))
            // Robolectric's bundled native Skia rejects AGSL child-shader `.eval(...)` calls; verify the
            // shaped-rim AGSL source declares the expected Android 13+ AGSL contract while testing full composition below.
            assertTrue(IDLE_SHAPED_LIGHT_AGSL.contains("uniform shader shapeLut;"))
            assertTrue(IDLE_SHAPED_LIGHT_AGSL.contains("shapeLut.eval("))
            assertTrue(IDLE_SHAPED_LIGHT_AGSL.contains("applyRim("))
        }
        var dark by mutableStateOf(false)
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = dark) {
                SharedLoops(active = true) {
                    ProvideAmbientBudget {
                        val idleTime = rememberIdleTime(moving = true)
                        Column {
                            IdleCard(CardKind.UP_NEXT, PartStatus("Shows when you have an event"), idleTime)
                            IdleShapedCard(
                                shape = "cookie9",
                                kind = CardKind.WEATHER,
                                time = idleTime,
                                action = null,
                                modifier = Modifier.size(160.dp)
                            )
                            ShapedCard(
                                content = ShapedContent.Battery(level = 82, charging = true, detail = "Charging"),
                                shape = "circle",
                                modifier = Modifier.size(160.dp)
                            )
                            ShapedCard(
                                content = ShapedContent.Weather(
                                    temperature = "72°",
                                    icon = Symbols.Filled.WbSunny,
                                    headline = "Clear tonight",
                                    hours = listOf(72, 74, 70, 66),
                                    rain = listOf(false, false, false, false)
                                ),
                                shape = "clover4",
                                modifier = Modifier.size(160.dp)
                            )
                        }
                    }
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        dark = true
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    @Test
    fun sharedLoopsAndIdleTimeStopTickingWhenInactive() {
        var active by mutableStateOf(true)
        var capturedClock: LoopClock? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                SharedLoops(active = active) {
                    capturedClock = LocalLoopClock.current
                    val idleTime = rememberIdleTime(moving = active)
                    IdleCard(CardKind.WEATHER, PartStatus("Waiting"), idleTime)
                }
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.mainClock.advanceTimeBy(120L)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        val clock = requireNotNull(capturedClock)
        assertTrue("clock should be running while active", clock.isRunning)
        assertTrue("idle consumer should attach to clock while active", clock.activeLoopCount > 0)
        assertTrue("clock should advance ticks while active", clock.tickCount > 0L)

        active = false
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        val ticksAfterPause = clock.tickCount
        assertFalse("clock must stop running when inactive", clock.isRunning)
        assertEquals("inactive idle consumer must detach from clock", 0, clock.activeLoopCount)

        compose.mainClock.advanceTimeBy(1_000L)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        assertEquals("inactive clock must publish zero ticks", ticksAfterPause, clock.tickCount)
    }

    @Test
    fun sharedLoopsAndIdleTimeHoldStillWhenAnimationsDisabled() {
        setAnimatorDurationScale(0f)
        var capturedClock: LoopClock? = null
        var capturedIdleTime: LoopReader? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                SharedLoops(active = true) {
                    capturedClock = LocalLoopClock.current
                    val idleTime = rememberIdleTime(moving = true)
                    capturedIdleTime = idleTime
                    IdleCard(CardKind.WEATHER, PartStatus("Waiting"), idleTime)
                }
            }
        }
        compose.mainClock.advanceTimeBy(500L)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        val clock = requireNotNull(capturedClock)
        assertFalse("clock must not run with animations disabled", clock.isRunning)
        assertEquals("no loops should register when animations are disabled", 0, clock.activeLoopCount)
        assertEquals(0L, clock.tickCount)
        assertEquals(IDLE_STILL_S, requireNotNull(capturedIdleTime)(), 0.001f)
    }

    @Test
    fun sharedLoopsAndIdleTimeHoldStillInBatterySaver() {
        shadowOf(app.getSystemService(PowerManager::class.java)).setIsPowerSaveMode(true)
        var capturedClock: LoopClock? = null
        var capturedIdleTime: LoopReader? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                SharedLoops(active = true) {
                    capturedClock = LocalLoopClock.current
                    val idleTime = rememberIdleTime(moving = true)
                    capturedIdleTime = idleTime
                    IdleCard(CardKind.WEATHER, PartStatus("Waiting"), idleTime)
                }
            }
        }
        compose.mainClock.advanceTimeBy(500L)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        val clock = requireNotNull(capturedClock)
        assertFalse("clock must pause during Battery Saver", clock.isRunning)
        assertEquals("no loops should register during Battery Saver", 0, clock.activeLoopCount)
        assertEquals(0L, clock.tickCount)
        assertEquals(IDLE_STILL_S, requireNotNull(capturedIdleTime)(), 0.001f)
    }

    @Test
    fun sharedLoopsWithZeroConsumersPublishesZeroFrameTicks() {
        var capturedClock: LoopClock? = null
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                SharedLoops(active = true) {
                    capturedClock = LocalLoopClock.current
                }
            }
        }
        compose.mainClock.advanceTimeBy(500L)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        val clock = requireNotNull(capturedClock)
        assertEquals(0, clock.activeLoopCount)
        assertEquals("clock with zero consumers must publish zero frame ticks", 0L, clock.tickCount)
    }

    @Test
    fun shapedCardAvoids360FrameStormCachesOutlinesAndDoesNotRecomposePerFrame() {
        assertEquals(0f, timelineDurationMs(ShapedContent.Battery(75, false, ""), "circle"), 0.01f)
        assertEquals(0f, timelineDurationMs(ShapedContent.Word("serene", "adj", "calm"), "circle"), 0.01f)
        assertEquals(0f, timelineDurationMs(ShapedContent.Search("coffee"), "circle"), 0.01f)
        assertEquals(0f, timelineDurationMs(ShapedContent.Delivery("Today", "UPS"), "circle"), 0.01f)
        assertEquals(0f, timelineDurationMs(ShapedContent.Tomorrow("Sat", null, "", "Sunny"), "circle"), 0.01f)
        assertEquals(0f, timelineDurationMs(ShapedContent.Media("Song", "Artist", null, null, false), "circle"), 0.01f)

        assertTrue(timelineDurationMs(ShapedContent.Timer("3:00", "Tea", 0.5f), "circle") < TIMELINE_MS)
        assertTrue(timelineDurationMs(ShapedContent.Site(SiteData("https://a.test", "a.test", "Title", "", null, 0, 0L)), "circle") < TIMELINE_MS)
        val appReady = ShapedContent.App(
            AppCardData(1, "pkg", "App", "Widget", 0, AppCardState.READY, SnapModel(SnapLayout.HERO, hero = "42"), 0L),
            null
        )
        assertEquals(580f, timelineDurationMs(appReady, "circle"), 0.01f)

        val shape = CardOutlineShape("cookie9")
        val first = shape.createOutline(Size(180f, 180f), LayoutDirection.Ltr, Density(1f))
        val second = shape.createOutline(Size(180f, 180f), LayoutDirection.Ltr, Density(1f))
        assertSame("identical shape and size must reuse cached Outline", first, second)

        var parentRecompositions = 0
        compose.mainClock.autoAdvance = false
        compose.setContent {
            SideEffect { parentRecompositions++ }
            IntelligentSearchTheme(darkTheme = false) {
                ShapedCard(
                    content = ShapedContent.Timer("4:20", "Pasta", 0.6f),
                    shape = "cookie9",
                    modifier = Modifier.size(160.dp)
                )
            }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        val baseline = parentRecompositions

        repeat(20) {
            compose.mainClock.advanceTimeBy(16L)
            compose.mainClock.advanceTimeByFrame()
        }
        compose.waitForIdle()
        assertEquals("animation draw frames must not recompose ShapedCard parent", baseline, parentRecompositions)
    }

    @Test
    fun partsInTurnCompletesInSingleDeferredBatchWithoutFourteenSequentialRelayouts() {
        val instant = PartsInTurn(all = true)
        assertEquals(Int.MAX_VALUE, instant.built)

        val batched = PartsInTurn(all = false)
        assertEquals(PartsInTurn.FIRST_WAVE, batched.built)
        assertTrue("first wave should batch above-the-fold parts together", batched.built >= 4)

        compose.mainClock.autoAdvance = false
        compose.setContent {
            LaunchedEffect(batched) { batched.composeInTurn() }
        }
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()

        assertEquals(Int.MAX_VALUE, batched.built)
        assertEquals("below-the-fold parts should complete in 1 deferred wave, not 14 sequential frames", 1, batched.wavesRun)
    }

    private fun setAnimatorDurationScale(scale: Float) {
        ValueAnimator::class.java
            .getMethod("setDurationScale", Float::class.javaPrimitiveType)
            .invoke(null, scale)
    }
}
