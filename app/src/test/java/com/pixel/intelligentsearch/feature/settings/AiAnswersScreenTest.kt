package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.height
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.ai.SoftwareAiKeys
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
import java.security.UnrecoverableKeyException
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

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
        // Save a real valid key for Anthropic (KeyState.VALID) while OPENAI has no key (KeyState.ABSENT).
        val softwareVault = AiKeyVault(context, SoftwareAiKeys())
        softwareVault.save(AiProvider.ANTHROPIC, "sk-ant-api03-test-0123456789abcdef")

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                AiAnswersScreen(onBack = {}, vaultOverride = softwareVault)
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

    @Test
    fun unreadableKeyShowsWarningAndRecoversViaClearKey() {
        // Seed an unreadable ciphertext (missing IV and no decryptable Keystore key) -> KeyState.UNREADABLE.
        context.getSharedPreferences(AiKeyVault.PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString("ai_key_${AiProvider.ANTHROPIC.id}_cipher", "corrupt_placeholder")
            .commit()
        val softwareVault = AiKeyVault(context, SoftwareAiKeys())

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                AiAnswersScreen(onBack = {}, vaultOverride = softwareVault)
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(UNREADABLE_KEY_WARNING_TEXT).assertExists()
        compose.onNodeWithText("Encrypted on This Phone and Never Backed Up.").assertDoesNotExist()
        compose.onNodeWithText("Clear Key").performClick()
        compose.waitForIdle()

        compose.onNodeWithText(UNREADABLE_KEY_WARNING_TEXT).assertDoesNotExist()
        compose.onNodeWithText("Save").assertExists()
        assertEquals(AiKeyVault.KeyState.ABSENT, softwareVault.keyState(AiProvider.ANTHROPIC))
    }

    @Test
    fun unreadableKeyCanBeReplacedDirectlyEvenWhenSharedKeystoreKeyIsBroken() {
        val recoverableKeys = object : AiKeyVault.Keys {
            var key: SecretKey? = null
            var brokenUntilDeleted = true
            override fun getOrCreate(): SecretKey {
                if (brokenUntilDeleted) throw UnrecoverableKeyException("Invalidated alias")
                return key ?: KeyGenerator.getInstance("AES").apply { init(256) }.generateKey().also { key = it }
            }
            override fun existing(): SecretKey? {
                if (brokenUntilDeleted) throw UnrecoverableKeyException("Invalidated alias")
                return key
            }
            override fun delete() {
                key = null
                brokenUntilDeleted = false
            }
        }
        context.getSharedPreferences(AiKeyVault.PREFS_FILE, Context.MODE_PRIVATE)
            .edit()
            .putString("ai_key_${AiProvider.ANTHROPIC.id}_cipher", "stale_claude")
            .putString("ai_key_${AiProvider.OPENAI.id}_cipher", "stale_openai")
            .commit()
        val vault = AiKeyVault(context, recoverableKeys)

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false) {
                AiAnswersScreen(onBack = {}, vaultOverride = vault)
            }
        }
        compose.waitForIdle()

        compose.onNodeWithText(UNREADABLE_KEY_WARNING_TEXT).assertExists()
        compose.onNode(hasSetTextAction()).performTextInput("sk-ant-api03-recovered-9876543210")
        compose.onNodeWithText("Save").performClick()
        compose.waitForIdle()

        assertEquals(AiKeyVault.KeyState.VALID, vault.keyState(AiProvider.ANTHROPIC))
        compose.onNodeWithText(UNREADABLE_KEY_WARNING_TEXT).assertDoesNotExist()
        compose.onNodeWithText("Remove").assertExists()
    }
}
