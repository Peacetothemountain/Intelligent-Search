package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.AppJob
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Looper
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.currency.CurrencyRates
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.di.appEntryPoint
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Live Currency Rates sits under the Calculator, which gives currency answers: it is shown only while the Calculator
 * is on, and switching either off, or picking Tor as the search engine, cancels the daily rates download straight
 * away (the switches hand that to a background thread, so the tap itself never waits on JobScheduler).
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class LiveCurrencyRatesSettingTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val prefs get() = context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
    private val currencyRates get() = context.appEntryPoint.currencyRateRepository()

    private fun dailyWorkEnqueued() = AppJob.CURRENCY_DAILY.isPending(context)
    private fun dailyWorkCancelled() = eventually { !AppJob.CURRENCY_DAILY.isPending(context) }

    /** Whether [check] holds within a bounded wait, idling the main looper for background switch work. */
    private fun eventually(check: () -> Boolean): Boolean {
        val deadline = System.currentTimeMillis() + 5_000
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            if (check()) return true
            Thread.sleep(10)
        }
        shadowOf(Looper.getMainLooper()).idle()
        return check()
    }

    /** Scrolls to and taps the row titled [title], after the rows' tap debounce has passed. */
    private fun tap(title: String) {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        compose.onNodeWithText(title).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Before
    fun setUp() {
        hilt.inject()
        prefs.edit().clear().commit()
    }

    @Test
    fun theRowIsShownOnlyWhileTheCalculatorIsOn() {
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }
        compose.onNodeWithText("Live currency rates").assertExists()
        compose.onNodeWithText("Update currency rates daily from the European Central Bank").assertExists()

        tap("Calculator")
        assertEquals(false, prefs[SettingsManager.SEARCH_CALCULATOR])
        compose.onNodeWithText("Live currency rates").assertDoesNotExist()

        tap("Calculator")
        compose.onNodeWithText("Live currency rates").assertExists()
    }

    @Test
    fun switchingTheCalculatorOrLiveRatesOffCancelsTheDailyDownload() {
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }

        currencyRates.onCurrencyConverted(CurrencyRates.BUILT_IN)
        assertTrue(dailyWorkEnqueued())
        tap("Calculator")
        assertTrue(dailyWorkCancelled())

        tap("Calculator")
        // Back on, the next currency answer arranges it again.
        currencyRates.onCurrencyConverted(CurrencyRates.BUILT_IN)
        assertTrue(dailyWorkEnqueued())
        tap("Live currency rates")
        assertEquals(false, prefs[SettingsManager.LIVE_CURRENCY_RATES])
        assertTrue(dailyWorkCancelled())
    }

    @Test
    fun pickingTorCancelsTheDailyDownload() {
        // Tor Browser installed, so picking it is allowed.
        val tor = ComponentName("org.torproject.torbrowser", "org.torproject.torbrowser.App")
        shadowOf(context.packageManager).apply {
            addActivityIfNotPresent(tor)
            addIntentFilterForActivity(tor, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { WebSearchScreen(prefs, onBack = {}) } }

        currencyRates.onCurrencyConverted(CurrencyRates.BUILT_IN)
        assertTrue(dailyWorkEnqueued())
        tap("Search engine")
        tap("Tor Project")
        assertEquals("Tor Project", prefs[SettingsManager.SEARCH_ENGINE])
        assertTrue(dailyWorkCancelled())
    }
}
