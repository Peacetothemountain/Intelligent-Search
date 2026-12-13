package com.pixel.intelligentsearch.feature.widget

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertHasNoClickAction
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.core.content.edit
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.core.theme.ThemeMode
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
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.LocalDate

@HiltAndroidTest
@RunWith(RobolectricTestRunner::class)
@Config(application = HiltTestApplication::class)
class VoiceNebulaWave6Test {

    @get:Rule(order = 0)
    val hilt = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val compose = createComposeRule()

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = SettingsManager.storedPrefs(app)

    private class FakeAudioFeed : VoiceNebulaActivity.AudioFeed {
        override var isDeliveringSignal: Boolean = true
        override fun into(intent: Intent, wholeSession: Boolean): Intent {
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, "fake-pipe")
            return intent
        }

        override fun stop() {
            isDeliveringSignal = false
        }
    }

    @Before
    fun setUp() {
        hilt.inject()
        ShadowSpeechRecognizer.reset()
        prefs.edit(commit = true) { clear() }
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @After
    fun tearDown() {
        ShadowChoreographer.setPaused(false)
    }

    @Test
    fun resolveVoiceNebulaThemeHonorsLightDarkSystemAndHolidayModes() {
        val midDecember = LocalDate.of(2026, 12, 15).atTime(12, 0).atZone(ThemeMode.HOLIDAY_THEME_ZONE).toInstant()
        val midJune = LocalDate.of(2026, 6, 15).atTime(12, 0).atZone(ThemeMode.HOLIDAY_THEME_ZONE).toInstant()

        assertEquals(
            VoiceNebulaThemeSpec(ThemeMode.LIGHT, isDark = false),
            resolveVoiceNebulaTheme(ThemeMode.LIGHT.storedValue, includeHolidayThemes = false, systemIsDark = true, now = midJune)
        )
        assertEquals(
            VoiceNebulaThemeSpec(ThemeMode.DARK, isDark = true),
            resolveVoiceNebulaTheme(ThemeMode.DARK.storedValue, includeHolidayThemes = false, systemIsDark = false, now = midJune)
        )
        assertEquals(
            VoiceNebulaThemeSpec(ThemeMode.SYSTEM, isDark = false),
            resolveVoiceNebulaTheme(ThemeMode.SYSTEM.storedValue, includeHolidayThemes = false, systemIsDark = false, now = midJune)
        )
        assertEquals(
            VoiceNebulaThemeSpec(ThemeMode.SYSTEM, isDark = true),
            resolveVoiceNebulaTheme(ThemeMode.SYSTEM.storedValue, includeHolidayThemes = false, systemIsDark = true, now = midJune)
        )
        assertEquals(
            VoiceNebulaThemeSpec(ThemeMode.FESTIVE, isDark = false),
            resolveVoiceNebulaTheme(ThemeMode.FESTIVE.storedValue, includeHolidayThemes = false, systemIsDark = false, now = midDecember)
        )
        assertEquals(
            VoiceNebulaThemeSpec(ThemeMode.SYSTEM, isDark = true),
            resolveVoiceNebulaTheme(ThemeMode.TIS_THE_SEASON.storedValue, includeHolidayThemes = false, systemIsDark = true, now = midJune)
        )
        assertEquals(
            VoiceNebulaThemeSpec(ThemeMode.TIS_THE_SEASON, isDark = false),
            resolveVoiceNebulaTheme(ThemeMode.TIS_THE_SEASON.storedValue, includeHolidayThemes = true, systemIsDark = false, now = midJune)
        )

        val testPrefs = app.getSharedPreferences("voice_nebula_theme_test", Context.MODE_PRIVATE)
        testPrefs.edit(commit = true) {
            clear()
            put(SettingsManager.THEME, ThemeMode.LIGHT.storedValue)
            put(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES, false)
        }
        assertEquals(
            VoiceNebulaThemeSpec(ThemeMode.LIGHT, isDark = false),
            resolveVoiceNebulaTheme(testPrefs, systemIsDark = true, now = midJune)
        )
    }

    @Test
    fun transcriptStateTransitionsCleanlyBetweenPlaceholderAndPartialWords() {
        val listeningBlank = voiceNebulaTranscriptState(heard = "   ", isListening = true)
        assertEquals(VOICE_NEBULA_LISTENING_LABEL, listeningBlank.displayText)
        assertFalse(listeningBlank.isPartialTranscript)
        assertFalse(listeningBlank.canTapToSubmit)

        val listeningPartial = voiceNebulaTranscriptState(heard = "  weather tomorrow  ", isListening = true)
        assertEquals("weather tomorrow", listeningPartial.displayText)
        assertTrue(listeningPartial.isPartialTranscript)
        assertTrue(listeningPartial.canTapToSubmit)

        val settling = voiceNebulaTranscriptState(heard = "weather tomorrow", isListening = false)
        assertEquals("weather tomorrow", settling.displayText)
        assertTrue(settling.isPartialTranscript)
        assertFalse(settling.canTapToSubmit)
    }

    @Test
    fun transcriptPillOmitsLiveRegionWhileListeningAndSubmitsOnTapWhenWordsArrive() {
        var pillState by mutableStateOf(voiceNebulaTranscriptState(heard = "", isListening = true))
        var submitCount = 0

        compose.setContent {
            IntelligentSearchTheme(darkTheme = false, themeMode = ThemeMode.LIGHT) {
                VoiceNebulaTranscriptPill(
                    state = pillState,
                    isDarkTheme = false,
                    onSubmit = { submitCount++ }
                )
            }
        }
        compose.waitForIdle()

        val initialNode = compose.onNodeWithTag(VOICE_NEBULA_TRANSCRIPT_PILL_TAG)
        initialNode.assertTextContains(VOICE_NEBULA_LISTENING_LABEL)
        initialNode.assertHasNoClickAction()
        assertFalse(
            "Transcript pill must not set liveRegion while listening so TalkBack never talks into the mic",
            initialNode.fetchSemanticsNode().config.contains(SemanticsProperties.LiveRegion)
        )

        pillState = voiceNebulaTranscriptState(heard = "nearest coffee shop", isListening = true)
        compose.waitForIdle()

        val partialNode = compose.onNodeWithTag(VOICE_NEBULA_TRANSCRIPT_PILL_TAG)
        partialNode.assertTextContains("nearest coffee shop")
        partialNode.assertHasClickAction()
        assertFalse(
            "Transcript pill must still omit liveRegion on partial results while listening",
            partialNode.fetchSemanticsNode().config.contains(SemanticsProperties.LiveRegion)
        )

        partialNode.performClick()
        compose.waitForIdle()
        assertEquals(1, submitCount)
    }

    @Test
    fun voiceNebulaActivityTapToSubmitIgnoresBlankAndSubmitsPartialTranscriptImmediately() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val recognizer = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        shadowOf(app.packageManager).apply {
            addServiceIfNotPresent(recognizer)
            addIntentFilterForService(recognizer, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        }
        ShadowChoreographer.setPaused(true)
        val controller = Robolectric.buildActivity(VoiceNebulaActivity::class.java)
        try {
            controller.get().feedFactory = { _, _ -> FakeAudioFeed() }
            controller.create().start().resume()

            val shadowRecognizer = awaitRecognizer()
            val activity = controller.get()

            assertFalse("Submitting before any words are heard must return false", activity.submitPartialTranscript())
            assertFalse("Recognizer remains active when blank submit is ignored", shadowRecognizer.isDestroyed)

            val partial = Bundle().apply {
                putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf("best ramen nearby"))
            }
            activity.recognitionListener.onPartialResults(partial)
            assertEquals("best ramen nearby", activity.heard)

            assertTrue("Tap-to-submit should accept ready partial transcript", activity.submitPartialTranscript())
            assertTrue("Recognizer must stop immediately upon tap-to-submit", shadowRecognizer.isDestroyed)
            assertFalse("Repeat tap-to-submit while settling must be ignored", activity.submitPartialTranscript())
        } finally {
            controller.pause().stop().destroy()
            ShadowChoreographer.setPaused(false)
        }
    }

    private fun awaitRecognizer(): ShadowSpeechRecognizer {
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            val latest = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            if (latest != null) return Shadow.extract(latest)
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for VoiceNebulaActivity to start SpeechRecognizer")
    }
}
