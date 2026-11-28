package com.pixel.intelligentsearch.feature.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Verifies [SpeechGate] stays dead calm (`active=false, level=0f`) across quiet rooms, steady
 * HVAC/office noise, and mic-open finger-tap pops, yet reacts within 40 ms to real human speech
 * and returns cleanly to `0f` during pauses.
 */
class SpeechGateTest {

    @Test
    fun quietRoomNeverTriggersSpeech() {
        val gate = SpeechGate()
        repeat(100) {
            val r = gate.update(voiceBandDbfs = -55f, zcr = 24, engineSpeechHint = false)
            assertFalse("Quiet room must never trigger speech", r.active)
            assertEquals(0f, r.level, 0.0001f)
        }
    }

    @Test
    fun steadyNoisyRoomCalibratesAndStaysCalm() {
        val gate = SpeechGate()
        repeat(100) { i ->
            val ambient = -34f + if (i % 2 == 0) 1.5f else -1.5f
            val r = gate.update(voiceBandDbfs = ambient, zcr = 42, engineSpeechHint = false)
            assertFalse("Steady ambient HVAC/office noise must stay calm", r.active)
            assertEquals(0f, r.level, 0.0001f)
        }
    }

    @Test
    fun openingChassisTapPopIsDiscarded() {
        val gate = SpeechGate()
        // Chunks 0..1: loud button tap thump
        repeat(2) {
            val r = gate.update(voiceBandDbfs = -18f, zcr = 12, engineSpeechHint = false)
            assertFalse(r.active)
            assertEquals(0f, r.level, 0.0001f)
        }
        // Rest of session: calm room
        repeat(40) {
            val r = gate.update(voiceBandDbfs = -48f, zcr = 28, engineSpeechHint = false)
            assertFalse("Opening tap must not trigger speech", r.active)
            assertEquals(0f, r.level, 0.0001f)
        }
    }

    @Test
    fun realSpeechTriggersWithinTwoChunksAndCollapsesOnPause() {
        val gate = SpeechGate()
        // Calibrate in -48 dBFS room
        repeat(10) {
            assertFalse(gate.update(voiceBandDbfs = -48f, zcr = 25, engineSpeechHint = false).active)
        }
        // Single transient click does not trigger
        assertFalse(gate.update(voiceBandDbfs = -24f, zcr = 40, engineSpeechHint = false).active)
        assertFalse(gate.update(voiceBandDbfs = -48f, zcr = 25, engineSpeechHint = false).active)

        // Two consecutive speech chunks (-20 dBFS, +28 dB SNR) trigger immediately
        assertFalse(gate.update(voiceBandDbfs = -20f, zcr = 38, engineSpeechHint = false).active)
        val spoken = gate.update(voiceBandDbfs = -20f, zcr = 38, engineSpeechHint = false)
        assertTrue("Real speech must trigger within 40 ms (2 chunks)", spoken.active)
        assertTrue("Spoken syllable should produce strong bar drive", spoken.level > 0.7f)

        // Return to silence: level immediately drops to 0f and active turns off after hangover
        val firstSilent = gate.update(voiceBandDbfs = -48f, zcr = 25, engineSpeechHint = false)
        assertEquals("Silent pause must drop level to 0f immediately", 0f, firstSilent.level, 0.0001f)
        var last = firstSilent
        repeat(SpeechGate.HANGOVER_CHUNKS) {
            last = gate.update(voiceBandDbfs = -48f, zcr = 25, engineSpeechHint = false)
        }
        assertFalse("Speech gate must return inactive after hangover", last.active)
        assertEquals(0f, last.level, 0.0001f)
    }

    @Test
    fun softSpeechAssistedByEngineHintTriggersImmediately() {
        val gate = SpeechGate()
        repeat(10) {
            gate.update(voiceBandDbfs = -47f, zcr = 22, engineSpeechHint = false)
        }
        val soft = gate.update(voiceBandDbfs = -40f, zcr = 30, engineSpeechHint = true)
        assertTrue("Soft speech with recognizer hint must trigger on first chunk", soft.active)
        assertTrue(soft.level > 0f)
    }

    @Test
    fun immediateSpeakerDuringCalibrationStillTriggers() {
        val gate = SpeechGate()
        repeat(SpeechGate.CALIBRATION_END_CHUNK) {
            gate.update(voiceBandDbfs = -20f, zcr = 36, engineSpeechHint = false)
        }
        // After calibration caps floor at -44 dBFS, continuing speech triggers within 2 chunks
        gate.update(voiceBandDbfs = -20f, zcr = 36, engineSpeechHint = false)
        val r = gate.update(voiceBandDbfs = -20f, zcr = 36, engineSpeechHint = false)
        assertTrue("Immediate speaker must not lock ambient floor high", r.active)
        assertTrue(r.level > 0.6f)
    }

    @Test
    fun loudSteadyRoomEventuallyUnlatchesWithoutSpeechHint() {
        val gate = SpeechGate()
        var last = SpeechGate.Reading(active = false, level = 0f)
        // Sustained -26 dBFS room hum (above -28 dBFS calibration cap) without recognizer speech confirmation.
        repeat(200) {
            last = gate.update(voiceBandDbfs = -26f, zcr = 40, engineSpeechHint = false)
        }
        assertFalse("Sustained loud ambient noise without speech hint must eventually unlatch", last.active)
        assertEquals(0f, last.level, 0.0001f)
    }
}
