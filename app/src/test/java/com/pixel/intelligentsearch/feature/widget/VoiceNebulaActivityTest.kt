package com.pixel.intelligentsearch.feature.widget

import android.Manifest
import android.app.Application
import android.app.SearchManager
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Looper
import android.provider.Settings
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.system.GoogleApps
import com.pixel.intelligentsearch.feature.search.SearchActivity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowSpeechRecognizer

/**
 * Verifies [VoiceNebulaActivity] audio focus lifecycle, unfeeding [MicFeed] visualizer/fallback recovery
 * (`feedAudio = false`), and search-engine routing without leaking privacy-engine queries to Google or self-looping.
 */
@RunWith(RobolectricTestRunner::class)
class VoiceNebulaActivityTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val prefs get() = SettingsManager.storedPrefs(app)

    private class FakeAudioFeed(
        override var isDeliveringSignal: Boolean = true,
        val onSignalLost: () -> Unit = {}
    ) : VoiceNebulaActivity.AudioFeed {
        var stopped = false

        override fun into(intent: Intent, wholeSession: Boolean): Intent {
            intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, "fake-pipe")
            return intent
        }

        override fun stop() {
            stopped = true
            isDeliveringSignal = false
        }
    }

    @Before
    fun setUp() {
        ShadowSpeechRecognizer.reset()
        prefs.edit().clear().commit()
        Settings.Global.putFloat(app.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    }

    @After
    fun tearDown() {
        ShadowChoreographer.setPaused(false)
    }

    private fun installBrowser(pkg: String = "org.example.browser", cls: String = "org.example.browser.Main") {
        val component = ComponentName(pkg, cls)
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(component)
            addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_VIEW).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
                addCategory(Intent.CATEGORY_BROWSABLE)
                addDataScheme("https")
            })
        }
    }

    private fun installGoogleApp() {
        val component = ComponentName(GoogleApps.GOOGLE_APP, "com.google.android.googlequicksearchbox.SearchActivity")
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(component)
            addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_WEB_SEARCH).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            })
        }
    }

    private fun installSelfWebSearch() {
        val component = ComponentName(app.packageName, SearchActivity::class.java.name)
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(component)
            addIntentFilterForActivity(component, IntentFilter(Intent.ACTION_WEB_SEARCH).apply {
                addCategory(Intent.CATEGORY_DEFAULT)
            })
        }
    }

    private fun installTorBrowser() {
        val tor = ComponentName("org.torproject.torbrowser", "org.torproject.torbrowser.App")
        shadowOf(app.packageManager).apply {
            addActivityIfNotPresent(tor)
            addIntentFilterForActivity(tor, IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
        }
    }

    private fun installRecognitionService() {
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val recognizer = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        shadowOf(app.packageManager).apply {
            addServiceIfNotPresent(recognizer)
            addIntentFilterForService(recognizer, IntentFilter(RecognitionService.SERVICE_INTERFACE))
        }
    }

    private fun awaitRecognizer(previous: SpeechRecognizer? = null): ShadowSpeechRecognizer {
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            val latest = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
            if (latest != null && latest !== previous) {
                return Shadow.extract(latest)
            }
            Thread.sleep(10)
        }
        throw AssertionError("Timed out waiting for VoiceNebulaActivity to start SpeechRecognizer")
    }

    @Test
    fun duckDuckGoRoutesToDuckDuckGoAndNeverLeaksToGoogle() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_ENGINE, "DuckDuckGo").commit()
        installBrowser()
        installGoogleApp()

        val intent = resolveVoiceSearchTarget(app, "private search")
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("duckduckgo.com", intent.data?.host)
        assertTrue(intent.dataString.orEmpty().contains("private"))
        assertNotEquals(GoogleApps.GOOGLE_APP, intent.`package`)
    }

    @Test
    fun duckDuckGoWithoutBrowserFallsBackLocallyInsteadOfLeakingToGoogle() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_ENGINE, "DuckDuckGo").commit()
        installGoogleApp()

        val intent = resolveVoiceSearchTarget(app, "private query")
        assertEquals(SearchActivity::class.java.name, intent.component?.className)
        assertEquals("private query", intent.getStringExtra(SearchManager.QUERY))
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION) != 0)
        assertNotEquals(GoogleApps.GOOGLE_APP, intent.`package`)
    }

    @Test
    fun customEngineRoutesToCustomUrlAndBlankCustomUrlNeverLeaksToGoogle() {
        prefs.edit()
            .put(SettingsManager.SEARCH_WEB, true)
            .put(SettingsManager.SEARCH_ENGINE, "Custom")
            .put(SettingsManager.CUSTOM_SEARCH_ENGINE_URL, "https://search.example.org/?q=%s")
            .commit()
        installBrowser()
        installGoogleApp()

        val intent = resolveVoiceSearchTarget(app, "kotlin")
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals("search.example.org", intent.data?.host)
        assertTrue(intent.hasCategory(Intent.CATEGORY_BROWSABLE))

        // Clearing the custom URL must fall back to local SearchActivity rather than leaking to Google.
        prefs.edit().put(SettingsManager.CUSTOM_SEARCH_ENGINE_URL, "").commit()
        val fallback = resolveVoiceSearchTarget(app, "kotlin")
        assertEquals(SearchActivity::class.java.name, fallback.component?.className)
        assertTrue((fallback.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION) != 0)
        assertNotEquals(GoogleApps.GOOGLE_APP, fallback.`package`)
    }

    @Test
    fun torEngineRoutesStrictlyToTorBrowserOrInstallPage() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_ENGINE, "Tor Project").commit()
        installBrowser()
        installGoogleApp()

        // Without Tor Browser: Play Store page, never normal browser or Google App.
        val installIntent = resolveVoiceSearchTarget(app, "onion topic")
        assertEquals("market://details?id=org.torproject.torbrowser", installIntent.dataString)

        // With Tor Browser installed: strictly DuckDuckGo onion in Tor Browser.
        installTorBrowser()
        val torIntent = resolveVoiceSearchTarget(app, "onion topic")
        assertEquals("org.torproject.torbrowser", torIntent.`package`)
        assertTrue(torIntent.dataString.orEmpty().contains(".onion/?q="))
    }

    @Test
    fun webSearchDisabledHandsOffToSearchActivityWithNoAnimation() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, false).put(SettingsManager.SEARCH_ENGINE, "Google").commit()
        installBrowser()
        installGoogleApp()

        val intent = resolveVoiceSearchTarget(app, "local note")
        assertEquals(SearchActivity::class.java.name, intent.component?.className)
        assertEquals(Intent.ACTION_SEARCH, intent.action)
        assertEquals("local note", intent.getStringExtra(SearchManager.QUERY))
        assertTrue((intent.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION) != 0)
    }

    @Test
    fun googleEngineWithoutGoogleAppDoesNotSelfLoop() {
        prefs.edit().put(SettingsManager.SEARCH_WEB, true).put(SettingsManager.SEARCH_ENGINE, "Google").commit()
        installSelfWebSearch()

        // Only this app handles ACTION_WEB_SEARCH and no browser exists: hand off to SearchActivity, never self-loop.
        val local = resolveVoiceSearchTarget(app, "weather")
        assertEquals(SearchActivity::class.java.name, local.component?.className)
        assertTrue((local.flags and Intent.FLAG_ACTIVITY_NO_ANIMATION) != 0)

        // With a browser installed (still no Google App): opens google.com in the browser, never self-looping.
        installBrowser()
        val browser = resolveVoiceSearchTarget(app, "weather")
        assertEquals(Intent.ACTION_VIEW, browser.action)
        assertEquals("www.google.com", browser.data?.host)
    }

    @Test
    fun voiceNebulaRequestsAudioFocusAndAbandonsOnStopAndDestroy() {
        installRecognitionService()
        ShadowChoreographer.setPaused(true)
        val shadowAudio = shadowOf(app.getSystemService(AudioManager::class.java))

        val controller = Robolectric.buildActivity(VoiceNebulaActivity::class.java)
        controller.get().feedFactory = { onLost, _ -> FakeAudioFeed(isDeliveringSignal = true, onSignalLost = onLost) }
        controller.create().start().resume()

        awaitRecognizer()
        val focusReq = shadowAudio.lastAudioFocusRequest?.audioFocusRequest
        assertNotNull("VoiceNebulaActivity must request audio focus before listening", focusReq)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE, focusReq!!.focusGain)
        assertEquals(AudioAttributes.USAGE_ASSISTANT, focusReq.audioAttributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, focusReq.audioAttributes.contentType)

        controller.pause().stop().destroy()
        assertEquals(focusReq, shadowAudio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun unfeedingMicFeedDoesNotKillVisualizerAndRetriesWithFeedAudioFalse() {
        installRecognitionService()
        ShadowChoreographer.setPaused(true)
        val shadowAudio = shadowOf(app.getSystemService(AudioManager::class.java))
        var createdFeed: FakeAudioFeed? = null

        val controller = Robolectric.buildActivity(VoiceNebulaActivity::class.java)
        controller.get().feedFactory = { onLost, _ ->
            FakeAudioFeed(isDeliveringSignal = true, onSignalLost = onLost).also { createdFeed = it }
        }
        controller.create().start().resume()

        val firstShadow = awaitRecognizer()
        val firstRecognizer = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertTrue("first attempt feeds MicFeed audio", firstShadow.lastRecognizerIntent.hasExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE))
        val focusReq = shadowAudio.lastAudioFocusRequest?.audioFocusRequest
        assertNotNull(focusReq)

        // While MicFeed is actively delivering signal, recognizer RMS does not overwrite MicFeed's level.
        firstShadow.triggerOnRmsChanged(10f)
        assertEquals(0f, controller.get().level.floatValue, 0.001f)

        // Once MicFeed stops delivering signal (constructed-but-unfeeding), recognizer RMS immediately drives level.
        createdFeed!!.isDeliveringSignal = false
        firstShadow.triggerOnRmsChanged(10f)
        assertEquals(1f, controller.get().level.floatValue, 0.001f)

        // When MicFeed reports signal loss, VoiceNebulaActivity retries with feedAudio = false while keeping focus.
        createdFeed.onSignalLost()
        val secondShadow = awaitRecognizer(previous = firstRecognizer)
        assertTrue(firstShadow.isDestroyed)
        assertTrue(createdFeed.stopped)
        assertFalse(
            "retry attempt must use feedAudio = false (no EXTRA_AUDIO_SOURCE)",
            secondShadow.lastRecognizerIntent.hasExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE)
        )
        assertNull("audio focus stays held across retry", shadowAudio.lastAbandonedAudioFocusRequest)

        // On the fallback recognizer (feed == null), onRmsChanged drives the visualizer cleanly.
        secondShadow.triggerOnRmsChanged(4f)
        assertEquals(0.5f, controller.get().level.floatValue, 0.001f)

        controller.pause().stop().destroy()
        assertEquals(focusReq, shadowAudio.lastAbandonedAudioFocusRequest)
    }
}
