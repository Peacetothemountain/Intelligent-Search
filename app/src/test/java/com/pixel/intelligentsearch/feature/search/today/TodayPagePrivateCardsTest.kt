package com.pixel.intelligentsearch.feature.search.today

import android.app.Application
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.answers.ScreenTimeReport
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.glance.GlanceSnapshot
import com.pixel.intelligentsearch.core.glance.GlanceSource
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.feature.search.GlanceClock
import com.pixel.intelligentsearch.feature.search.LocalGlanceClock
import com.pixel.intelligentsearch.feature.search.LocalGlanceSource
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.LocalDate
import java.util.TimeZone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies revealed private cards on [TodayPage] re-lock immediately when Discover becomes inactive (`!active`) or
 * when the host lifecycle receives [Lifecycle.Event.ON_PAUSE], rather than staying revealed across close/background.
 */
@HiltAndroidTest
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h2000dp-xhdpi")
class TodayPagePrivateCardsTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val savedZone = TimeZone.getDefault()

    private class TestLifecycleOwner : LifecycleOwner {
        val registry = LifecycleRegistry.createUnsafe(this).apply {
            currentState = Lifecycle.State.RESUMED
        }
        override val lifecycle: Lifecycle get() = registry
    }

    private object MinimalSources : TodaySources {
        override suspend fun weather(): Pair<WeatherReport, WeatherReport?>? = null
        override fun battery(): Flow<TodayBattery?> = flowOf(TodayBattery(level = 80, charging = false))
        override fun screenTime(): ScreenTimeReport? = null
        override fun notifications(): Flow<List<IndexedNotification>> = flowOf(emptyList())
        override fun countdown(today: LocalDate): TodayCountdown? = null
        override val controls = object : TodayControls {
            override fun doNotDisturb(): Flow<Boolean> = flowOf(false)
            override fun setDoNotDisturb(on: Boolean): Intent? = null
            override fun flashlight(): Flow<Boolean>? = null
            override fun setFlashlight(on: Boolean) {}
            override fun batterySaver(): Flow<Boolean> = flowOf(false)
        }
    }

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        SettingsManager.storedPrefs(app).edit()
            .put(SettingsManager.TODAY_EXTRAS, true)
            .commit()
        runBlocking {
            val store = cardLayoutStore(app)
            withTimeout(5_000L) { store.isLoaded.first { it } }
            val privateWord = CardSpec(id = CardKind.WORD.key, kind = CardKind.WORD, private = true)
            val othersHidden = CardKind.PAGE_ORDER.filterNot { it == CardKind.WORD }.toSet()
            store.update(DiscoverLayout(cards = listOf(privateWord), hidden = othersHidden))
        }
    }

    @After
    fun tearDown() {
        runBlocking {
            val store = cardLayoutStore(app)
            withTimeout(5_000L) { store.isLoaded.first { it } }
            store.update(DiscoverLayout.DEFAULT)
        }
        TimeZone.setDefault(savedZone)
    }

    @Test
    fun privateCardRelocksWhenPageBecomesInactive() {
        var active by mutableStateOf(true)
        val owner = TestLifecycleOwner()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalGlanceClock provides GlanceClock({ FIXED_NOW }, ticks = false, elapsed = { 0L }),
                    LocalGlanceSource provides GlanceSource { _, _ -> flowOf(GlanceSnapshot.EMPTY) },
                    LocalTodaySources provides MinimalSources
                ) {
                    TodayPage(
                        active = active,
                        hiddenApps = emptySet(),
                        onBack = {},
                        onOpenSettings = {}
                    )
                }
            }
        }
        advanceFrames()

        // Covered initially.
        compose.onNodeWithContentDescription("Private card").assertExists()
        compose.onNodeWithText("WORD OF THE DAY").assertDoesNotExist()

        // Tap reveals the private card.
        compose.onNodeWithContentDescription("Private card").performClick()
        advanceFrames(300L)
        compose.onNodeWithContentDescription("Private card").assertDoesNotExist()
        compose.onNodeWithText("WORD OF THE DAY").assertExists()

        // Closing Discover (!active) must immediately re-lock the card before the 8-second timeout.
        compose.runOnUiThread { active = false }
        compose.waitForIdle()
        advanceFrames()
        compose.onNodeWithContentDescription("Private card").assertExists()
        compose.onNodeWithText("WORD OF THE DAY").assertDoesNotExist()

        // Reopening Discover must keep the card locked.
        compose.runOnUiThread { active = true }
        advanceFrames()
        compose.onNodeWithContentDescription("Private card").assertExists()
        compose.onNodeWithText("WORD OF THE DAY").assertDoesNotExist()
    }

    @Test
    fun privateCardRelocksOnLifecyclePause() {
        val owner = TestLifecycleOwner()
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalLifecycleOwner provides owner,
                    LocalGlanceClock provides GlanceClock({ FIXED_NOW }, ticks = false, elapsed = { 0L }),
                    LocalGlanceSource provides GlanceSource { _, _ -> flowOf(GlanceSnapshot.EMPTY) },
                    LocalTodaySources provides MinimalSources
                ) {
                    TodayPage(
                        active = true,
                        hiddenApps = emptySet(),
                        onBack = {},
                        onOpenSettings = {}
                    )
                }
            }
        }
        advanceFrames()

        compose.onNodeWithContentDescription("Private card").assertExists()
        compose.onNodeWithContentDescription("Private card").performClick()
        advanceFrames(300L)
        compose.onNodeWithContentDescription("Private card").assertDoesNotExist()
        compose.onNodeWithText("WORD OF THE DAY").assertExists()

        // Backgrounding/pausing the host lifecycle must immediately clear revealed private cards.
        compose.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
        }
        advanceFrames()
        compose.onNodeWithContentDescription("Private card").assertExists()
        compose.onNodeWithText("WORD OF THE DAY").assertDoesNotExist()

        // Returning to foreground must keep the card covered.
        compose.runOnUiThread {
            owner.registry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        }
        advanceFrames()
        compose.onNodeWithContentDescription("Private card").assertExists()
        compose.onNodeWithText("WORD OF THE DAY").assertDoesNotExist()
    }

    private fun advanceFrames(ms: Long = 32L) {
        compose.mainClock.advanceTimeBy(ms)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
    }

    private companion object {
        const val FIXED_NOW = 1_800_000_000_000L
    }
}
