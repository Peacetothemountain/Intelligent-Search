package com.pixel.intelligentsearch.feature.search.today

import android.Manifest
import android.app.Application
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.answers.ScreenTimeReport
import com.pixel.intelligentsearch.core.answers.WeatherReport
import com.pixel.intelligentsearch.core.data.CalendarEvent
import com.pixel.intelligentsearch.core.glance.GlanceAlarm
import com.pixel.intelligentsearch.core.glance.GlanceItem
import com.pixel.intelligentsearch.core.glance.GlanceSnapshot
import com.pixel.intelligentsearch.core.glance.GlanceSource
import com.pixel.intelligentsearch.core.glance.IndexedNotification
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.feature.search.GlanceClock
import com.pixel.intelligentsearch.feature.search.LocalGlanceClock
import com.pixel.intelligentsearch.feature.search.LocalGlanceSource
import com.pixel.intelligentsearch.screenshots.disableHandRolledAnimations
import com.pixel.intelligentsearch.screenshots.settle
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import java.time.LocalDate
import java.util.TimeZone
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Verifies 30-second clock ticks do not force parent recomposition when time reads are deferred via lambdas, while
 * time-sensitive cards on [TodayPage] still update their displayed countdowns on clock ticks.
 */
@HiltAndroidTest
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h2000dp-xhdpi")
class TodayPageRecompositionTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val savedZone = TimeZone.getDefault()

    @Before
    fun setUp() {
        hilt.inject()
        disableHandRolledAnimations()
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
        shadowOf(ApplicationProvider.getApplicationContext<Application>()).grantPermissions(Manifest.permission.READ_CALENDAR)
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(savedZone)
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

    @Test
    fun deferredClockLambdaPreventsParentRecompositionWhileUpdatingLeafCountdowns() {
        var now by mutableLongStateOf(START_NOW)
        var parentRecompositions = 0
        val event = CalendarEvent("Dentist", "3:30 PM", 1L, START_NOW + 52 * MINUTE)
        val alarm = GlanceItem.Alarm(GlanceAlarm(START_NOW + 2 * HOUR + 10 * MINUTE))

        compose.setContent {
            SideEffect { parentRecompositions++ }
            val readNow = remember { { now } }
            IntelligentSearchTheme(darkTheme = false) {
                Column {
                    UpNextCard(event = event, now = readNow, trip = null, askLocation = null)
                    TimerAlarmTiles(timer = null, alarm = alarm, delivery = null, now = readNow)
                }
            }
        }
        compose.waitForIdle()
        val baseline = parentRecompositions
        compose.onNodeWithText("in 52 min").assertExists()
        compose.onNodeWithText("In 2 hr 10 min").assertExists()

        // 30-second tick: parent must not recompose.
        now = START_NOW + 30_000L
        compose.waitForIdle()
        assertEquals("parent should not recompose on 30s tick", baseline, parentRecompositions)
        compose.onNodeWithText("in 52 min").assertExists()

        // 60-second tick: leaf countdowns update without recomposing the parent.
        now = START_NOW + 60_000L
        compose.waitForIdle()
        assertEquals("parent should not recompose on 60s tick", baseline, parentRecompositions)
        compose.onNodeWithText("in 51 min").assertExists()
        compose.onNodeWithText("In 2 hr 9 min").assertExists()
    }

    @Test
    fun todayPageUpdatesCountdownWhenTickingClockAdvances() {
        var currentNow = START_NOW
        val snapshot = GlanceSnapshot(
            alarm = GlanceAlarm(START_NOW + 2 * HOUR + 10 * MINUTE),
            events = listOf(CalendarEvent("Dentist", "3:30 PM", 1L, START_NOW + 52 * MINUTE))
        )
        compose.mainClock.autoAdvance = false
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                CompositionLocalProvider(
                    LocalGlanceClock provides GlanceClock({ currentNow }, ticks = true, elapsed = { 0L }),
                    LocalGlanceSource provides GlanceSource { _, _ -> flowOf(snapshot) },
                    LocalTodaySources provides MinimalSources
                ) {
                    TodayPage(
                        active = true,
                        hiddenApps = emptySet(),
                        onBack = {},
                        onOpenSettings = {},
                        recentSearches = listOf("weather tomorrow")
                    )
                }
            }
        }
        compose.settle()
        compose.onNodeWithText("Dentist").assertExists()
        compose.onNodeWithText("in 52 min").assertExists()

        currentNow = START_NOW + 60_000L
        compose.mainClock.advanceTimeBy(35_000L)
        compose.mainClock.advanceTimeByFrame()
        compose.waitForIdle()
        compose.onNodeWithText("in 51 min").assertExists()
    }

    private companion object {
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE

        /** 2027-01-15, 2:38 PM UTC. */
        const val START_NOW = 1_800_000_000_000L - 1_800_000_000_000L % 86_400_000L + 14 * HOUR + 38 * MINUTE
    }
}
