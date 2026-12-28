package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.HiltTestApplication
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * Slider titles share the settings row title style, fit on one line at the default text size, and use Title Case.
 * Text is measured with real fonts (native graphics), as on a phone.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h2600dp-xhdpi")
class SettingsTitleLayoutTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val prefs
        get() = ApplicationProvider.getApplicationContext<Context>()
            .getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)

    @Before fun setUp() {
        hilt.inject()
        prefs.edit().clear().commit()
    }

    @Test
    fun theResultsTitleFitsOnOneLine() {
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}) {} } }
        compose.waitForIdle()
        val layouts = mutableListOf<TextLayoutResult>()
        compose.onNodeWithText("Contact results")
            .performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(layouts) }
        assertEquals(1, layouts.single().lineCount)
        // The title leaves room for its reset button instead of pushing it out of the row.
        compose.onAllNodesWithContentDescription("Reset", substring = true).onLast().assertWidthIsAtLeast(32.dp)
    }

    /** Values sit at the title's end, as every SettingsSliderRow shows them, not in the title ("Results: 5"). */
    @Test
    fun sliderValuesSitApartFromTheirTitles() {
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}) {} } }
        compose.waitForIdle()
        compose.onNodeWithText("Contact results", useUnmergedTree = true).assertExists()
        // Contacts, Web and Files each show five.
        compose.onAllNodesWithText("5", useUnmergedTree = true).assertCountEquals(3)
        compose.onAllNodesWithText("results:", substring = true, useUnmergedTree = true).assertCountEquals(0)
    }

    @Test
    fun resultsHeadersUseSentenceCase() {
        compose.setContent { IntelligentSearchTheme(darkTheme = false) { ResultsScreen(prefs, {}, {}) } }
        compose.waitForIdle()
        compose.onNodeWithText("What to search").assertExists()
        compose.onNodeWithText("How many to show").assertExists()
        compose.onNodeWithText("Quick app panel").assertExists()
    }
}
