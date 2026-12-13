package com.pixel.intelligentsearch.feature.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Manages transient exclusive audio focus for voice capture so playing media pauses cleanly while the microphone
 * is listening and resumes as soon as dictation stops, cancels, errors, or is destroyed.
 */
internal class VoiceAudioFocus(private val context: Context) {
    private val lock = Any()
    private var activeRequest: AudioFocusRequest? = null

    /** True while an [AudioFocusRequest] granted to this instance is currently held. */
    val isHeld: Boolean
        get() = synchronized(lock) { activeRequest != null }

    /**
     * Requests [AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE] with assistant speech attributes before starting
     * microphone capture or speech recognition. Idempotent while already held; swallows platform/OEM failures.
     */
    fun request(): Boolean {
        synchronized(lock) {
            if (activeRequest != null) return true
            val manager = runCatching {
                context.getSystemService(AudioManager::class.java)
            }.getOrNull() ?: return false
            val request = runCatching {
                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
                AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
                    .setAudioAttributes(attributes)
                    .setWillPauseWhenDucked(false)
                    .setAcceptsDelayedFocusGain(false)
                    .setOnAudioFocusChangeListener { _ -> /* Required by some OEM AudioFocusRequest implementations. */ }
                    .build()
            }.getOrNull() ?: return false
            val result = runCatching { manager.requestAudioFocus(request) }
                .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            if (result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
                activeRequest = request
                return true
            }
            return false
        }
    }

    /** Abandons the held [AudioFocusRequest] if any; idempotent and exception-safe. */
    fun abandon() {
        val toAbandon = synchronized(lock) {
            activeRequest.also { activeRequest = null }
        } ?: return
        runCatching {
            context.getSystemService(AudioManager::class.java)?.abandonAudioFocusRequest(toAbandon)
        }
    }
}
