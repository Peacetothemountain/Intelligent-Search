package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Search Behavior's Keyboard card: Start Assistant with Voice leads it, above Show Keyboard When Search Opens. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h2600dp-xhdpi")
class KeyboardSettingsCardTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val prefs get() = ApplicationProvider.getApplicationContext<Context>()
        .getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before fun setUp() {
        hilt.inject()
        prefs.edit().clear().commit()
    }

    @After fun tearDown() { prefs.edit().clear().commit() }

    /** Unclipped, so a row scrolled out of sight still reports where it is. */
    private fun top(text: String) = compose.onNodeWithText(text).fetchSemanticsNode().positionInRoot.y

    @Test
    fun startAssistantWithVoiceIsTheCardsFirstRowAndKeepsItsSetting() {
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { Column { KeyboardSettingsCard() } } }
        compose.waitForIdle()

        val voice = top("Start assistant with voice")
        assertTrue("voice at $voice", voice < top("Show keyboard when search opens"))

        compose.onNode(isToggleable() and hasText("Start assistant with voice")).performClick()
        compose.waitForIdle()
        assertTrue(prefs[SettingsManager.ASSISTANT_STARTS_WITH_VOICE])
    }

    @Test
    fun searchBehaviorListsItOnceAtTheTopOfTheKeyboardCard() {
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { SearchPageScreen(prefs) {} } }
        compose.waitForIdle()

        assertEquals(1, compose.onAllNodes(hasText("Start assistant with voice")).fetchSemanticsNodes().size)
        assertTrue(top("Start assistant with voice") < top("Smart clipboard suggestions"))
        assertTrue(top("Start assistant with voice") < top("Show keyboard when search opens"))
        assertTrue(top("Start assistant with voice") < top("Enter opens the first app"))
    }

    /** Quick Launch, which Enter reads when nothing is the Best Match, has a switch of its own; still off by default. */
    @Test
    fun enterOpensTheFirstAppHasASwitchOnSearchBehavior() {
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { SearchPageScreen(prefs) {} } }
        compose.waitForIdle()

        assertFalse(prefs[SettingsManager.APP_QUICK_LAUNCH])
        assertTrue(top("Show keyboard when search opens") < top("Enter opens the first app"))
        compose.onNode(isToggleable() and hasText("Enter opens the first app")).performClick()
        compose.waitForIdle()
        assertTrue(prefs[SettingsManager.APP_QUICK_LAUNCH])
    }
}
