package com.pixel.intelligentsearch.feature.voice

import kotlin.math.pow

/**
 * Calibrated ambient-noise-floor + Schmitt-trigger hysteresis voice activity gate operating on
 * 20 ms (50 Hz) high-pass-filtered speech-band frames (`dBFS`).
 *
 * Guarantees:
 * - Chunks 0..1 (0..40 ms) discarded to reject mic-open DC bias pops and finger-tap chassis thumps.
 * - Chunks 2..6 (40..140 ms) measure the real ambient room floor (quiet room, HVAC, office, or cafe)
 *   using minimum energy capped at -32 dBFS so an immediate speaker never locks the floor high.
 * - Outputs strictly `(active = false, level = 0f)` while waiting in ambient noise.
 * - Triggers speech within 40 ms (2 chunks, or 20 ms when the speech recognizer confirms speech),
 *   tracks every syllable smoothly in dB SNR above the calibrated floor, and drops immediately to 0f
 *   on silence with a 140 ms hysteresis hangover for plosive consonants.
 */
internal class SpeechGate {
    data class Reading(val active: Boolean, val level: Float)

    private var chunkIndex = 0
    private var calibMinDbfs = Float.POSITIVE_INFINITY
    private var floorDbfs = -48f
    private var calibrated = false
    private var active = false
    private var onsetStreak = 0
    private var hangoverChunks = 0
    private var unhintedActiveChunks = 0

    var lastActive: Boolean = false
        private set
    var lastLevel: Float = 0f
        private set

    fun update(voiceBandDbfs: Float, zcr: Int, engineSpeechHint: Boolean): Reading {
        updateInPlace(voiceBandDbfs, zcr, engineSpeechHint)
        return if (!lastActive) INACTIVE_READING else Reading(active = true, level = lastLevel)
    }

    /** Updates [lastActive] and [lastLevel] without allocating a [Reading] wrapper per 20 ms frame. */
    fun updateInPlace(voiceBandDbfs: Float, zcr: Int, engineSpeechHint: Boolean) {
        val idx = chunkIndex++
        val dbfs = voiceBandDbfs.coerceIn(-80f, 0f)

        // 1. Discard initial 40 ms mic-open bias transient & finger-tap thump.
        if (idx < WARMUP_DISCARD_CHUNKS) {
            lastActive = false
            lastLevel = 0f
            return
        }

        // 2. Calibrate ambient room noise floor during 40..140 ms (5 chunks = 100 ms).
        if (!calibrated) {
            if (dbfs < calibMinDbfs) calibMinDbfs = dbfs
            if (idx >= CALIBRATION_END_CHUNK - 1) {
                floorDbfs = if (calibMinDbfs >= CALIBRATION_SPEECH_DBFS) {
                    CALIBRATION_FALLBACK_FLOOR_DBFS
                } else {
                    calibMinDbfs.coerceIn(MIN_FLOOR_DBFS, CALIBRATION_MAX_FLOOR_DBFS)
                }
                calibrated = true
            }
            lastActive = false
            lastLevel = 0f
            return
        }

        val snrDb = dbfs - floorDbfs

        // 3. Adaptive noise-floor tracking: drops quickly in quieter moments, tracks steady room hum
        //    gently upward while inactive, and also recovers if a loud steady room (>= -28 dBFS) latches
        //    without recognizer speech confirmation for more than 1.5 s.
        if (dbfs < floorDbfs) {
            floorDbfs = (floorDbfs + (dbfs - floorDbfs) * FLOOR_DOWN_ALPHA)
                .coerceIn(MIN_FLOOR_DBFS, MAX_FLOOR_DBFS)
        } else if (!active && snrDb < FLOOR_UP_MAX_SNR_DB) {
            floorDbfs = (floorDbfs + (dbfs - floorDbfs) * FLOOR_UP_IDLE_ALPHA)
                .coerceIn(MIN_FLOOR_DBFS, MAX_FLOOR_DBFS)
        } else if (active && !engineSpeechHint && unhintedActiveChunks >= UNHINTED_LATCH_CHUNKS) {
            floorDbfs = (floorDbfs + (dbfs - floorDbfs) * FLOOR_UP_LATCH_ALPHA)
                .coerceIn(MIN_FLOOR_DBFS, MAX_FLOOR_DBFS)
        }

        val effectiveSnr = dbfs - floorDbfs
        val plausibleVoiceBand = engineSpeechHint || zcr in ZCR_MIN..ZCR_MAX
        val onsetSnr = if (engineSpeechHint) HINT_ONSET_SNR_DB else ONSET_SNR_DB
        val onsetMinDbfs = if (engineSpeechHint) HINT_MIN_SPEECH_DBFS else MIN_SPEECH_DBFS
        val requiredOnsetChunks = if (engineSpeechHint) 1 else ONSET_REQUIRED_CHUNKS

        if (!active) {
            unhintedActiveChunks = 0
            if (plausibleVoiceBand && effectiveSnr >= onsetSnr && dbfs >= onsetMinDbfs) {
                onsetStreak++
                if (onsetStreak >= requiredOnsetChunks) {
                    active = true
                    hangoverChunks = HANGOVER_CHUNKS
                    onsetStreak = 0
                }
            } else {
                onsetStreak = 0
            }
        } else {
            if (engineSpeechHint) {
                unhintedActiveChunks = 0
            } else {
                unhintedActiveChunks++
            }
            if (effectiveSnr >= SUSTAIN_SNR_DB && dbfs >= SUSTAIN_MIN_DBFS) {
                hangoverChunks = HANGOVER_CHUNKS
            } else {
                hangoverChunks--
                if (hangoverChunks <= 0) {
                    active = false
                    hangoverChunks = 0
                    unhintedActiveChunks = 0
                }
            }
        }

        if (!active) {
            lastActive = false
            lastLevel = 0f
            return
        }

        // Continuous syllable amplitude above sustain knee: drops to 0f immediately during silent gaps
        // inside the 140 ms hangover so bars collapse crisply back to resting circular dots.
        val snrNorm = ((effectiveSnr - LEVEL_KNEE_SNR_DB) / LEVEL_SPAN_DB).coerceIn(0f, 1f)
        val level = if (snrNorm <= 0f) 0f else snrNorm.pow(0.82f)
        lastActive = true
        lastLevel = level
    }

    companion object {
        private val INACTIVE_READING = Reading(active = false, level = 0f)
        const val WARMUP_DISCARD_CHUNKS = 2
        const val CALIBRATION_END_CHUNK = 7
        const val CALIBRATION_SPEECH_DBFS = -28f
        const val CALIBRATION_FALLBACK_FLOOR_DBFS = -44f
        const val CALIBRATION_MAX_FLOOR_DBFS = -32f
        const val MIN_FLOOR_DBFS = -68f
        const val MAX_FLOOR_DBFS = -18f
        const val FLOOR_DOWN_ALPHA = 0.25f
        const val FLOOR_UP_IDLE_ALPHA = 0.03f
        const val FLOOR_UP_LATCH_ALPHA = 0.04f
        const val UNHINTED_LATCH_CHUNKS = 75
        const val FLOOR_UP_MAX_SNR_DB = 6.0f
        const val ONSET_SNR_DB = 9.5f
        const val HINT_ONSET_SNR_DB = 5.5f
        const val SUSTAIN_SNR_DB = 5.0f
        const val MIN_SPEECH_DBFS = -45.0f
        const val HINT_MIN_SPEECH_DBFS = -50.0f
        const val SUSTAIN_MIN_DBFS = -49.0f
        const val ONSET_REQUIRED_CHUNKS = 2
        const val HANGOVER_CHUNKS = 7
        const val ZCR_MIN = 3
        const val ZCR_MAX = 155
        const val LEVEL_KNEE_SNR_DB = 4.5f
        const val LEVEL_SPAN_DB = 23.5f
    }
}
