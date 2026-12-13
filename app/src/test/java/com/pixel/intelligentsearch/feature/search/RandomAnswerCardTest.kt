package com.pixel.intelligentsearch.feature.search

import android.view.HapticFeedbackConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.assertWidthIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.answers.RandomAnswers
import com.pixel.intelligentsearch.core.haptics.RecordingViewHaptics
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
import java.util.Locale
import kotlin.random.Random

/** Verifies [OverlayRandomInstantAnswer] renders contextual 48dp re-roll actions, updates inline, and triggers haptics. */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class, shadows = [RecordingViewHaptics::class])
class RandomAnswerCardTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private class Scripted(vararg values: Long) : Random() {
        private val queue = ArrayDeque(values.toList())
        override fun nextBits(bitCount: Int): Int = queue.removeFirst().toInt()
        override fun nextBoolean(): Boolean = queue.removeFirst() == 1L
        override fun nextInt(from: Int, until: Int): Int = queue.removeFirst().toInt()
        override fun nextLong(from: Long, until: Long): Long = queue.removeFirst()
    }

    @Before
    fun setUp() {
        hilt.inject()
        RecordingViewHaptics.played.clear()
    }

    @Test
    fun coinDiceAndNumberCardsShowContextualRerollButtonWith48dpTouchTarget() {
        var query by mutableStateOf("flip a coin")
        var initial by mutableStateOf(InstantAnswer("Heads", "Coin flip", "random"))
        val scripted = RandomAnswers(Scripted(0, 4, 4, 88), Locale.US)

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                OverlayRandomInstantAnswer(
                    query = query,
                    initialAnswer = initial,
                    randomAnswers = scripted
                )
            }
        }

        compose.onNodeWithText("Heads").assertExists()
        compose.onNodeWithText("Coin flip").assertExists()
        compose.onNodeWithText("Flip again")
            .assertExists()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        query = "roll 2d6"
        initial = InstantAnswer("7", "Dice roll · 2d6: 2 + 5", "random")
        compose.waitForIdle()

        compose.onNodeWithText("7").assertExists()
        compose.onNodeWithText("Dice roll · 2d6: 2 + 5").assertExists()
        compose.onNodeWithText("Roll again")
            .assertExists()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)

        query = "random number 1-100"
        initial = InstantAnswer("42", "Random number from 1 to 100", "random")
        compose.waitForIdle()

        compose.onNodeWithText("42").assertExists()
        compose.onNodeWithText("Re-roll")
            .assertExists()
            .assertHeightIsAtLeast(48.dp)
            .assertWidthIsAtLeast(48.dp)
    }

    @Test
    fun tappingInlineRerollUpdatesOutcomeInPlaceAndPlaysHaptics() {
        val scripted = RandomAnswers(Scripted(0, 1), Locale.US)
        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                OverlayRandomInstantAnswer(
                    query = "flip a coin",
                    initialAnswer = InstantAnswer("Heads", "Coin flip", "random"),
                    randomAnswers = scripted
                )
            }
        }

        compose.onNodeWithText("Heads").assertExists()
        compose.onNodeWithText("Flip again").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Tails").assertExists()
        assertEquals(listOf(HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE), RecordingViewHaptics.played)

        compose.onNodeWithText("Flip again").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Heads").assertExists()
        assertEquals(
            listOf(
                HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE,
                HapticFeedbackConstants.GESTURE_THRESHOLD_ACTIVATE
            ),
            RecordingViewHaptics.played
        )
    }

    @Test
    fun changingQueryResetsInlineRerollStateAndRerollsNewSpec() {
        var query by mutableStateOf("flip a coin")
        var initial by mutableStateOf(InstantAnswer("Heads", "Coin flip", "random"))
        val scripted = RandomAnswers(Scripted(0, 5, 6), Locale.US)

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                OverlayRandomInstantAnswer(
                    query = query,
                    initialAnswer = initial,
                    randomAnswers = scripted
                )
            }
        }

        compose.onNodeWithText("Flip again").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Tails").assertExists()

        query = "roll 2d6"
        initial = InstantAnswer("5", "Dice roll · 2d6: 2 + 3", "random")
        compose.waitForIdle()

        compose.onNodeWithText("5").assertExists()
        compose.onNodeWithText("Dice roll · 2d6: 2 + 3").assertExists()

        compose.onNodeWithText("Roll again").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("11").assertExists()
        compose.onNodeWithText("Dice roll · 2d6: 5 + 6").assertExists()
    }
}
