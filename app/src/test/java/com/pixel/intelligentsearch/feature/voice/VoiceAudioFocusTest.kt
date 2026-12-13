package com.pixel.intelligentsearch.feature.voice

import android.Manifest
import android.app.Application
import android.content.ComponentName
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowSpeechRecognizer
import java.time.Duration

/**
 * Verifies [VoiceAudioFocus] and [Dictation] request transient exclusive assistant speech focus before capturing
 * audio and always abandon that [android.media.AudioFocusRequest] on stop, cancel, finish, or error.
 */
@RunWith(RobolectricTestRunner::class)
class VoiceAudioFocusTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val audioManager get() = app.getSystemService(AudioManager::class.java)

    @Before
    fun setUp() {
        ShadowSpeechRecognizer.reset()
        shadowOf(app).grantPermissions(Manifest.permission.RECORD_AUDIO)
        val recognizer = ComponentName("com.example.speech", "com.example.speech.Recognizer")
        shadowOf(app.packageManager).addServiceIfNotPresent(recognizer)
        shadowOf(app.packageManager).addIntentFilterForService(recognizer, IntentFilter(RecognitionService.SERVICE_INTERFACE))
    }

    @Test
    fun voiceAudioFocusRequestsExclusiveAssistantSpeechFocusAndAbandonsCleanly() {
        val shadowAudio = shadowOf(audioManager)
        val focus = VoiceAudioFocus(app)

        assertFalse(focus.isHeld)
        assertTrue(focus.request())
        assertTrue(focus.isHeld)

        val request = shadowAudio.lastAudioFocusRequest?.audioFocusRequest
        assertNotNull(request)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE, request!!.focusGain)
        assertEquals(AudioAttributes.USAGE_ASSISTANT, request.audioAttributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, request.audioAttributes.contentType)

        // Repeated request while held is a no-op; abandon releases the exact request once.
        assertTrue(focus.request())
        focus.abandon()
        assertFalse(focus.isHeld)
        assertEquals(request, shadowAudio.lastAbandonedAudioFocusRequest)

        // Second abandon is idempotent.
        focus.abandon()
        assertFalse(focus.isHeld)
    }

    @Test
    fun voiceAudioFocusHandlesDeniedFocusGracefully() {
        val shadowAudio = shadowOf(audioManager)
        shadowAudio.setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        val focus = VoiceAudioFocus(app)

        assertFalse(focus.request())
        assertFalse(focus.isHeld)
        focus.abandon()
        assertNull(shadowAudio.lastAbandonedAudioFocusRequest)
    }

    @Test
    fun dictationRequestsAudioFocusOnStartAndAbandonsOnCancelFinishAndError() {
        val shadowAudio = shadowOf(audioManager)
        val dictation = Dictation(app)

        // 1. Start -> request focus; cancel -> abandon focus.
        dictation.start(onFinished = {}, onProblem = {})
        val firstRequest = shadowAudio.lastAudioFocusRequest?.audioFocusRequest
        assertNotNull("Dictation must request audio focus on start", firstRequest)
        assertEquals(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE, firstRequest!!.focusGain)
        assertEquals(AudioAttributes.USAGE_ASSISTANT, firstRequest.audioAttributes.usage)
        assertEquals(AudioAttributes.CONTENT_TYPE_SPEECH, firstRequest.audioAttributes.contentType)

        dictation.cancel()
        assertEquals(firstRequest, shadowAudio.lastAbandonedAudioFocusRequest)

        // 2. Start -> finish -> abandon focus.
        var delivered: String? = null
        dictation.start(onFinished = { delivered = it }, onProblem = {})
        val secondRequest = shadowAudio.lastAudioFocusRequest?.audioFocusRequest
        assertNotNull(secondRequest)
        dictation.finish()
        assertEquals(secondRequest, shadowAudio.lastAbandonedAudioFocusRequest)
        assertEquals("", delivered)

        // 3. Start -> fatal ERROR_AUDIO -> abandon focus.
        var problem: String? = null
        dictation.start(onFinished = {}, onProblem = { problem = it })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(Dictation.LANGUAGE_CHECK_MS + 100L))
        val thirdRequest = shadowAudio.lastAudioFocusRequest?.audioFocusRequest
        assertNotNull(thirdRequest)
        val latest = ShadowSpeechRecognizer.getLatestSpeechRecognizer()
        assertNotNull(latest)
        Shadow.extract<ShadowSpeechRecognizer>(latest).triggerOnError(SpeechRecognizer.ERROR_AUDIO)
        shadowOf(Looper.getMainLooper()).idle()

        assertNotNull(problem)
        assertEquals(thirdRequest, shadowAudio.lastAbandonedAudioFocusRequest)
    }
}
