package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.security.AiKeyVault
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
 * Verifies [AiAnswersScreen] keeps its `Provider and Key` container at an invariant size and Y position
 * across all providers (including Claude models without Fast mode), Speed/Reasoning choices, AI Answers
 * toggle state, and saved-vs-unsaved API key states so [MaterialMorphAnimation] below never shifts or resets.
 */
@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(application = HiltTestApplication::class, qualifiers = "w412dp-h915dp-xhdpi")
class AiAnswersScreenTest {

    @get:Rule(order = 0) val hilt = HiltAndroidRule(this)
    @get:Rule(order = 1) val compose = createComposeRule()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    @Before
    fun setUp() {
        hilt.inject()
        context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE).edit().clear().commit()
        context.getSharedPreferences(AiKeyVault.PREFS_FILE, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test
    fun providerAndKeyContainerStaysExactSameHeightAcrossProvidersAndSpeedStates() {
        compose.setContent {
            IntelligentSearchTheme(darkTheme = true) {
                AiAnswersScreen(onBack = {})
            }
        }
        compose.waitForIdle()

        // Default is Claude (claude-sonnet-5-5, fast = false): Speed selector stays mounted, Standard selected, Fast disabled.
        compose.onNodeWithTag(AI_ANSWERS_SPEED_ROW_TAG).assertExists()
        compose.onNodeWithText("Standard").assertIsSelected()
        compose.onNodeWithText("Fast").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.Disabled))
        compose.onNodeWithText("Fast").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Standard").assertIsSelected()

        val claudeBounds = compose.onNodeWithTag(AI_ANSWERS_PROVIDER_CARD_TAG).getUnclippedBoundsInRoot()

        // Switch to ChatGPT (gpt-6.1-terra, fast = true) and toggle Speed to Fast.
        compose.onNodeWithText("ChatGPT").performClick()
        compose.waitForIdle()
        val openAiStandardBounds = compose.onNodeWithTag(AI_ANSWERS_PROVIDER_CARD_TAG).getUnclippedBoundsInRoot()
        assertEquals("ChatGPT must match Claude container top", claudeBounds.top.value, openAiStandardBounds.top.value, 0.5f)
        assertEquals("ChatGPT must match Claude container height", claudeBounds.height.value, openAiStandardBounds.height.value, 0.5f)

        compose.onNodeWithText("Fast").performClick()
        compose.waitForIdle()
        compose.onNodeWithText("Fast").assertIsSelected()
        val openAiFastBounds = compose.onNodeWithTag(AI_ANSWERS_PROVIDER_CARD_TAG).getUnclippedBoundsInRoot()
        assertEquals("ChatGPT Fast must keep identical container height", claudeBounds.height.value, openAiFastBounds.height.value, 0.5f)

        // Switch to Gemini (longest host + longest Fast subtitle) and toggle Fast.
        compose.onNodeWithText("Gemini").performClick()
        compose.waitForIdle()
        val geminiStandardBounds = compose.onNodeWithTag(AI_ANSWERS_PROVIDER_CARD_TAG).getUnclippedBoundsInRoot()
        assertEquals("Gemini must match Claude container top", claudeBounds.top.value, geminiStandardBounds.top.value, 0.5f)
        assertEquals("Gemini must match Claude container height", claudeBounds.height.value, geminiStandardBounds.height.value, 0.5f)

        compose.onNodeWithText("Fast").performClick()
        compose.waitForIdle()
        val geminiFastBounds = compose.onNodeWithTag(AI_ANSWERS_PROVIDER_CARD_TAG).getUnclippedBoundsInRoot()
        assertEquals("Gemini Fast must keep identical container height", claudeBounds.height.value, geminiFastBounds.height.value, 0.5f)

        // Toggle top AI Answers switch on (triggers missing-key subtitle) — card top & height must not shift.
        compose.onNode(hasText("AI Answers") and isToggleable()).performClick()
        compose.waitForIdle()
        val afterToggleBounds = compose.onNodeWithTag(AI_ANSWERS_PROVIDER_CARD_TAG).getUnclippedBoundsInRoot()
        assertEquals("Toggling AI Answers must not shift Provider and Key top", claudeBounds.top.value, afterToggleBounds.top.value, 0.5f)
        assertEquals("Toggling AI Answers must not resize Provider and Key", claudeBounds.height.value, afterToggleBounds.height.value, 0.5f)
    }

    @Test
    fun savedKeyAndUnsavedKeyStatesKeepIdenticalContainerHeight() {
        // Seed a stored key marker for Anthropic so vault.has(ANTHROPIC) is true while OPENAI has no key.
        context.getSharedPreferences(AiKeyVault.PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString("ai_key_${AiProvider.ANTHROPIC.id}_cipher", "encrypted_placeholder")
            .commit()

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                AiAnswersScreen(onBack = {})
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText("Remove").assertExists()
        val savedKeyBounds = compose.onNodeWithTag(AI_ANSWERS_PROVIDER_CARD_TAG).getUnclippedBoundsInRoot()

        compose.onNodeWithText("ChatGPT").performClick()
        compose.waitForIdle()

        compose.onNodeWithText("Save").assertExists()
        val unsavedKeyBounds = compose.onNodeWithTag(AI_ANSWERS_PROVIDER_CARD_TAG).getUnclippedBoundsInRoot()

        assertEquals(
            "Switching between saved-key and unsaved-key providers must keep identical card top",
            savedKeyBounds.top.value,
            unsavedKeyBounds.top.value,
            0.5f
        )
        assertEquals(
            "Switching between saved-key and unsaved-key providers must keep identical card height",
            savedKeyBounds.height.value,
            unsavedKeyBounds.height.value,
            0.5f
        )
    }
}
