package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import android.os.Looper
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.screenshots.settle
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * The App & Shortcut Search page's quick panel rows: the switch is the same setting as Search Behavior's Quick App
 * Panel, not a second one, and the slider stays within what the panel can hold.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h2600dp-xhdpi")
class AppSearchQuickPanelRowsTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val prefs
        get() = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before fun setUp() {
        hilt.inject()
        prefs.edit().clear().commit()
    }

    private fun tap(title: String) {
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
        compose.onNodeWithText(title).performScrollTo().performClick()
        compose.waitForIdle()
    }

    @Test
    fun theRowsSayWhatTheyDo() {
        prefs.edit().put(SettingsManager.QUICK_SEARCH_HORIZONTAL, true).commit()
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }
        compose.onNodeWithText("Quick app panel").assertExists()
        compose.onNodeWithText("Show your chosen apps above the bar before you type").assertExists()
        compose.onNodeWithText("Max quick panel apps").assertExists()
        compose.onAllNodesWithText("Manage Shortcuts for 20 Apps.").assertCountEquals(0)
        compose.onAllNodesWithText("Max Shortcut Suggestions").assertCountEquals(0)
    }

    @Test
    fun theSwitchIsSearchBehaviorsQuickAppPanel() {
        prefs.edit().put(SettingsManager.QUICK_SEARCH_HORIZONTAL, true).commit()
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }
        compose.onNodeWithText("Quick app panel").assertIsOn()

        tap("Quick app panel")

        assertEquals(false, prefs[SettingsManager.QUICK_SEARCH_HORIZONTAL])
        compose.onNodeWithText("Quick app panel").assertIsOff()
    }

    @Test
    fun theSwitchStartsOffLikeThePanel() {
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }
        compose.onNodeWithText("Quick app panel").assertIsOff()
        // How many it shows is asked only once it is on.
        compose.onNodeWithText("Max quick panel apps").assertDoesNotExist()
    }

    @Test
    fun theSliderStaysWithinOneToTwentyAndResetsToSix() {
        // One chosen app, so no max on the slider removes any and the remove-apps card stays out of the way.
        prefs.edit().put(SettingsManager.QUICK_SEARCH_HORIZONTAL, true).put(SettingsManager.SEARCH_PILLS, "com.example.one").commit()
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }
        val slider = compose.onNodeWithContentDescription("Max quick panel apps")

        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(40f) }
        compose.waitForIdle()
        assertEquals(20, prefs[SettingsManager.SHORTCUT_RESULTS_COUNT])

        slider.performSemanticsAction(SemanticsActions.SetProgress) { it(0f) }
        compose.waitForIdle()
        assertEquals(1, prefs[SettingsManager.SHORTCUT_RESULTS_COUNT])

        compose.onNodeWithContentDescription("Reset max quick panel apps").performClick()
        compose.waitForIdle()
        assertEquals(6, prefs[SettingsManager.SHORTCUT_RESULTS_COUNT])
    }

    private fun setMaxWithSlider(max: Int) {
        compose.onNodeWithContentDescription("Max quick panel apps").performSemanticsAction(SemanticsActions.SetProgress) { it(max.toFloat()) }
        settleDialogs()
    }

    /** Lets a card that just opened attach its window, and one that just closed go. */
    private fun settleDialogs() = compose.settle(steps = 5)

    private fun chooseApps(vararg packages: String) {
        prefs.edit().put(SettingsManager.QUICK_SEARCH_HORIZONTAL, true).put(SettingsManager.SEARCH_PILLS, packages.joinToString(",")).put(SettingsManager.SHORTCUT_RESULTS_COUNT, packages.size).commit()
    }

    @Test
    fun aMaxBelowTheChosenAppsAsksBeforeRemovingThemAndDiscardKeepsThem() {
        chooseApps("a", "b", "c", "d")
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }

        setMaxWithSlider(2)

        compose.onNodeWithText("Remove apps from the quick app panel?").assertExists()
        assertEquals("nothing changes before Accept", 4, prefs[SettingsManager.SHORTCUT_RESULTS_COUNT])
        assertEquals("a,b,c,d", prefs[SettingsManager.SEARCH_PILLS])

        compose.onNodeWithText("Discard").performClick()
        settleDialogs()
        compose.onAllNodesWithText("Remove apps from the quick app panel?").assertCountEquals(0)
        assertEquals(4, prefs[SettingsManager.SHORTCUT_RESULTS_COUNT])
        assertEquals("a,b,c,d", prefs[SettingsManager.SEARCH_PILLS])
        compose.onNodeWithText("4").assertExists()
    }

    @Test
    fun acceptRemovesTheLastAppsFromTheBottomUp() {
        chooseApps("a", "b", "c", "d")
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }

        setMaxWithSlider(2)
        compose.onNodeWithText("Remove").performClick()
        settleDialogs()

        assertEquals(2, prefs[SettingsManager.SHORTCUT_RESULTS_COUNT])
        assertEquals("a,b", prefs[SettingsManager.SEARCH_PILLS])
    }

    @Test
    fun dontShowAgainRemovesThemAndStopsAsking() {
        chooseApps("a", "b", "c", "d")
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }

        setMaxWithSlider(3)
        compose.onNodeWithText("Don't show this again").performClick()
        settleDialogs()
        assertEquals("a,b,c", prefs[SettingsManager.SEARCH_PILLS])

        setMaxWithSlider(1)
        compose.onAllNodesWithText("Remove apps from the quick app panel?").assertCountEquals(0)
        assertEquals("a", prefs[SettingsManager.SEARCH_PILLS])
        assertEquals(1, prefs[SettingsManager.SHORTCUT_RESULTS_COUNT])
    }

    @Test
    fun aMaxThatKeepsEveryChosenAppDoesNotAsk() {
        chooseApps("a", "b")
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }

        setMaxWithSlider(2)
        setMaxWithSlider(9)
        compose.onAllNodesWithText("Remove apps from the quick app panel?").assertCountEquals(0)
        assertEquals(9, prefs[SettingsManager.SHORTCUT_RESULTS_COUNT])
        assertEquals("a,b", prefs[SettingsManager.SEARCH_PILLS])
    }

    @Test
    fun theCardNamesTheAppsItRemoves() {
        assertEquals(
            "The quick app panel can then hold only 2 apps, so its last 2 apps will be removed, starting from the bottom: Maps and YouTube.",
            quickPanelTrimMessage(2, listOf("Maps", "YouTube"))
        )
        assertEquals(
            "The quick app panel can then hold only 1 app, so the last app in its list, Maps, will be removed.",
            quickPanelTrimMessage(1, listOf("Maps"))
        )
    }
}
