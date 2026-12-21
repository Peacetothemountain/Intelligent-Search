package com.pixel.intelligentsearch.feature.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioRecordingConfiguration
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.ParcelFileDescriptor
import android.os.Process
import android.speech.RecognizerIntent
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Log
import androidx.annotation.RequiresPermission
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.log10
import kotlin.math.sqrt

/**
 * The microphone, recorded by the app itself and handed to the speech engine as its audio
 * ([RecognizerIntent.EXTRA_AUDIO_SOURCE], Android 13+).
 *
 * Google's speech engine plays its start and stop tones when it opens and closes the microphone itself
 * (Speech Services by Google logs "Playing beep com.google.android.tts:raw/open"). Given the audio, it never opens the
 * microphone, so no tone ever plays. Muting a channel around the tones can't do that: they play from Google's process,
 * on whatever channel it picks.
 *
 * An engine that doesn't take audio this way opens the microphone as before. The level ([onLevel], about -2 in silence
 * to 10 speaking up, as Google's engine reports it) comes from the app's own recording, so the animation follows the
 * voice whichever engine listens.
 */
internal class MicFeed private constructor(
    private val source: ParcelFileDescriptor,
    private val sink: ParcelFileDescriptor,
    private val main: Handler,
    private val onLevel: (Float) -> Unit,
    private val onSpeechFrame: ((active: Boolean, level: Float) -> Unit)? = null,
    private val speechHint: (() -> Boolean)? = null,
    private val onSignalLost: (() -> Unit)? = null,
) {
    private val recordLock = Any()
    @Volatile private var running = true
    @Volatile private var record: AudioRecord? = null
    private var recordReleased = false
    @Volatile var isDeliveringSignal: Boolean = true
        private set
    val isRunning: Boolean
        get() = running
    @Volatile private var audioSessionId: Int = AudioManager.AUDIO_SESSION_ID_GENERATE
    @Volatile private var clientSilenced = false
    private val recordingCallbackRegistered = AtomicBoolean(false)
    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: List<AudioRecordingConfiguration>?) {
            val sessionId = audioSessionId
            val active = if (sessionId != AudioManager.AUDIO_SESSION_ID_GENERATE) {
                configs?.firstOrNull { it.clientAudioSessionId == sessionId }
            } else {
                configs?.firstOrNull()
            }
            clientSilenced = active?.isClientSilenced == true
        }
    }
    private val stopped = AtomicBoolean(false)
    private val finished = AtomicBoolean(false)
    private val signalLostNotified = AtomicBoolean(false)
    private val sourceLock = Any()
    private val handedOff = AtomicBoolean(false)
    private val sourceClosed = AtomicBoolean(false)

    private val pendingSpeechActive = AtomicBoolean(false)
    private val pendingSpeechLevelBits = AtomicInteger(0)
    private val hasPendingSpeech = AtomicBoolean(false)
    private val pendingCoarseLevelBits = AtomicInteger(java.lang.Float.floatToRawIntBits(-2f))
    private val hasPendingCoarse = AtomicBoolean(false)
    @Volatile private var onBands: ((low: Float, mid: Float, high: Float) -> Unit)? = null
    private val pendingBandLowBits = AtomicInteger(0)
    private val pendingBandMidBits = AtomicInteger(0)
    private val pendingBandHighBits = AtomicInteger(0)
    private val hasPendingBands = AtomicBoolean(false)
    private val uiDispatchQueued = AtomicBoolean(false)

    private val deliverFrameRunnable = Runnable {
        uiDispatchQueued.set(false)
        if (!running || !isDeliveringSignal) return@Runnable
        if (hasPendingSpeech.getAndSet(false)) {
            onSpeechFrame?.invoke(
                pendingSpeechActive.get(),
                java.lang.Float.intBitsToFloat(pendingSpeechLevelBits.get())
            )
        }
        if (hasPendingBands.getAndSet(false)) {
            onBands?.invoke(
                java.lang.Float.intBitsToFloat(pendingBandLowBits.get()),
                java.lang.Float.intBitsToFloat(pendingBandMidBits.get()),
                java.lang.Float.intBitsToFloat(pendingBandHighBits.get())
            )
        }
        if (hasPendingCoarse.getAndSet(false)) {
            onLevel(java.lang.Float.intBitsToFloat(pendingCoarseLevelBits.get()))
        }
    }

    private val deliverSilenceRunnable = Runnable {
        if (running) {
            onSpeechFrame?.invoke(false, 0f)
            onBands?.invoke(0f, 0f, 0f)
            onLevel(-2f)
        }
    }

    private val deliverSignalLostRunnable = Runnable {
        if (!stopped.get()) {
            onSignalLost?.invoke()
        }
    }

    private fun notifySignalLostOnce() {
        if (onSignalLost != null && !stopped.get() && signalLostNotified.compareAndSet(false, true)) {
            main.post(deliverSignalLostRunnable)
        }
    }

    private val pump = Thread({ pump() }, "MicFeed")

    private fun startThread() {
        pump.start()
    }

    /**
     * Adds the audio to [intent]: the engine reads it instead of opening the microphone. With [wholeSession], one
     * segmented session runs for as long as the audio does, reporting each phrase as it is heard.
     */
    fun into(intent: Intent, wholeSession: Boolean = false): Intent {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return intent
        val canHandOff = synchronized(sourceLock) {
            if (sourceClosed.get()) {
                false
            } else {
                handedOff.set(true)
                true
            }
        }
        if (!canHandOff) return intent
        intent.putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, source)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, ENCODING)
            .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, RATE)
        if (wholeSession) intent.putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE)
        return intent
    }

    private fun closeSourceOnce() {
        val shouldClose = synchronized(sourceLock) {
            sourceClosed.compareAndSet(false, true)
        }
        if (shouldClose) {
            runCatching { source.close() }
        }
    }

    /** Stops recording and ends the audio; the engine sees it end as the microphone closing. Safe to call twice. */
    fun stop() {
        main.removeCallbacks(deliverFrameRunnable)
        main.removeCallbacks(deliverSilenceRunnable)
        main.removeCallbacks(deliverSignalLostRunnable)
        uiDispatchQueued.set(false)
        if (!stopped.compareAndSet(false, true)) return
        running = false
        isDeliveringSignal = false
        // The read end is the app's to close: the engine got its own copy through the binder.
        closeSourceOnce()
        // Wake AudioRecord.read() immediately without blocking Main on pump.join(); the audio thread
        // owns AudioRecord.release() and closing the write end of the pipe.
        val activeRecord = record
        if (activeRecord != null) {
            synchronized(recordLock) {
                if (!recordReleased) {
                    runCatching { activeRecord.stop() }
                }
            }
        }
    }

    /** Closing the write end tells the engine the audio is over. */
    private fun finish(fallbackRecord: AudioRecord?) {
        val unexpectedStop = !stopped.get()
        running = false
        isDeliveringSignal = false
        if (!finished.compareAndSet(false, true)) return
        val toRelease = synchronized(recordLock) {
            recordReleased = true
            val current = record ?: fallbackRecord
            record = null
            current
        }
        if (toRelease != null) {
            if (recordingCallbackRegistered.compareAndSet(true, false)) {
                runCatching { toRelease.unregisterAudioRecordingCallback(recordingCallback) }
            }
            runCatching { toRelease.stop() }
            runCatching { toRelease.release() }
        }
        runCatching { sink.close() }
        val shouldCloseSource = synchronized(sourceLock) {
            !handedOff.get() && sourceClosed.compareAndSet(false, true)
        }
        if (shouldCloseSource) {
            runCatching { source.close() }
        }
        if (unexpectedStop) {
            notifySignalLostOnce()
        }
    }

    @SuppressLint("MissingPermission") // MicFeed.start requires RECORD_AUDIO.
    private fun openAudioRecord(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, ENCODING)
        if (min <= 0) return null
        val created = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            RATE,
            AudioFormat.CHANNEL_IN_MONO,
            ENCODING,
            maxOf(min, CHUNK * 2 * 8)
        )
        if (created.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { created.release() }
            return null
        }
        return created
    }

    private fun pump() {
        runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO) }
        var localRecord: AudioRecord? = null
        try {
            if (!running) return
            val opened = openAudioRecord() ?: run {
                running = false
                return
            }
            localRecord = opened
            val attached = synchronized(recordLock) {
                if (running && !recordReleased) {
                    record = opened
                    true
                } else {
                    false
                }
            }
            if (!attached) return
            opened.startRecording()
            if (!running || opened.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                running = false
                return
            }
            audioSessionId = runCatching { opened.audioSessionId }.getOrDefault(AudioManager.AUDIO_SESSION_ID_GENERATE)
            clientSilenced = runCatching { opened.activeRecordingConfiguration?.isClientSilenced == true }.getOrDefault(false)
            if (runCatching { opened.registerAudioRecordingCallback({ command -> command.run() }, recordingCallback) }.isSuccess) {
                recordingCallbackRegistered.set(true)
            }

            val buffer = ShortArray(CHUNK)
            val bytes = ByteArray(CHUNK * 2)
            val fd = sink.fileDescriptor
            val speechGate = SpeechGate()
            var hpPrevIn = 0f
            var hpPrevOut = 0f
            // Zero-alloc 1-pole crossover states for real 3-band vocal spectral splitting (Low/Mid/High).
            var lpLow = 0f
            var lpMid = 0f
            var silentChunks = 0
            var emittedZeroAfterSilence = false
            var pairParity = 0
            var pairMaxLevel = -2f
            var hasEmittedSpeech = false
            var lastEmittedSpeechActive = false
            var lastEmittedSpeechLevel = 0f

            while (running) {
                val read = opened.read(buffer, 0, buffer.size)
                if (read <= 0) {
                    if (read == 0) continue else break
                }
                var sum = 0.0
                var hpSum = 0.0
                var lowSum = 0.0
                var midSum = 0.0
                var highSum = 0.0
                var zcr = 0
                var prevSign = hpPrevOut >= 0f
                val trackBands = onBands != null
                for (i in 0 until read) {
                    val s = buffer[i].toInt()
                    sum += (s * s).toDouble()
                    bytes[2 * i] = (s and 0xFF).toByte()
                    bytes[2 * i + 1] = ((s shr 8) and 0xFF).toByte()

                    // 1-pole ~160 Hz high-pass filter kills chassis tap thumps, DC bias & HVAC rumble while preserving speech.
                    val sf = s.toFloat()
                    val y = HP_ALPHA * (hpPrevOut + sf - hpPrevIn)
                    hpPrevIn = sf
                    hpPrevOut = y
                    hpSum += (y * y).toDouble()
                    if (trackBands) {
                        // ~480 Hz low-pass (vowels/chest), ~1850 Hz band-pass (formants), >1850 Hz high-pass (sibilants).
                        lpLow += LP_LOW_ALPHA * (y - lpLow)
                        lpMid += LP_MID_ALPHA * (y - lpMid)
                        val mid = lpMid - lpLow
                        val high = y - lpMid
                        lowSum += (lpLow * lpLow).toDouble()
                        midSum += (mid * mid).toDouble()
                        highSum += (high * high).toDouble()
                    }
                    val sign = y >= 0f
                    if (i > 0 && sign != prevSign) zcr++
                    prevSign = sign
                }
                if (sum <= 0.0) {
                    silentChunks++
                } else {
                    silentChunks = 0
                    emittedZeroAfterSilence = false
                }
                val delivering = running && !clientSilenced && silentChunks < 6
                isDeliveringSignal = delivering
                val rms = sqrt(sum / read)
                val level = levelOf(rms)
                val hpRms = sqrt(hpSum / read)
                val hpDbfs = if (hpRms < 1.0) -80f else (20.0 * log10(hpRms / 32_768.0)).toFloat().coerceIn(-80f, 0f)
                pairMaxLevel = maxOf(pairMaxLevel, level)
                pairParity++
                val emitCoarse = pairParity >= 2
                val coarseLevel = pairMaxLevel
                if (emitCoarse) {
                    pairParity = 0
                    pairMaxLevel = -2f
                }
                if (delivering) {
                    var shouldDispatch = false
                    if (onSpeechFrame != null) {
                        speechGate.updateInPlace(hpDbfs, zcr, speechHint?.invoke() == true)
                        val active = speechGate.lastActive
                        val speechLvl = speechGate.lastLevel
                        if (!hasEmittedSpeech || active != lastEmittedSpeechActive || speechLvl != lastEmittedSpeechLevel) {
                            hasEmittedSpeech = true
                            lastEmittedSpeechActive = active
                            lastEmittedSpeechLevel = speechLvl
                            pendingSpeechActive.set(active)
                            pendingSpeechLevelBits.set(java.lang.Float.floatToRawIntBits(speechLvl))
                            hasPendingSpeech.set(true)
                            shouldDispatch = true
                        }
                    }
                    if (trackBands) {
                        val bLow = bandNorm(sqrt(lowSum / read), -48.0, 32.0)
                        val bMid = bandNorm(sqrt(midSum / read), -50.0, 32.0)
                        val bHigh = bandNorm(sqrt(highSum / read), -56.0, 32.0)
                        pendingBandLowBits.set(java.lang.Float.floatToRawIntBits(bLow))
                        pendingBandMidBits.set(java.lang.Float.floatToRawIntBits(bMid))
                        pendingBandHighBits.set(java.lang.Float.floatToRawIntBits(bHigh))
                        hasPendingBands.set(true)
                        shouldDispatch = true
                    }
                    if (emitCoarse) {
                        pendingCoarseLevelBits.set(java.lang.Float.floatToRawIntBits(coarseLevel))
                        hasPendingCoarse.set(true)
                        shouldDispatch = true
                    }
                    if (shouldDispatch && uiDispatchQueued.compareAndSet(false, true)) {
                        main.post(deliverFrameRunnable)
                    }
                } else if (!emittedZeroAfterSilence && running) {
                    // Emit a single zero reset when silenced/all-zero so visualizers drop cleanly to rest instead of freezing.
                    emittedZeroAfterSilence = true
                    hasEmittedSpeech = true
                    lastEmittedSpeechActive = false
                    lastEmittedSpeechLevel = 0f
                    main.post(deliverSilenceRunnable)
                    notifySignalLostOnce()
                }
                var off = 0
                val length = read * 2
                while (running && off < length) {
                    try {
                        off += Os.write(fd, bytes, off, length - off)
                    } catch (e: ErrnoException) {
                        // An engine that stopped reading (it has the words) or never read (it opened the microphone
                        // itself): drop the audio rather than wait for it.
                        if (e.errno == OsConstants.EAGAIN) break
                        running = false
                    } catch (e: Exception) {
                        running = false
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not start recording on MicFeed audio thread", e)
            running = false
        } finally {
            finish(localRecord)
        }
    }

    companion object {
        private const val TAG = "MicFeed"
        private const val RATE = 16_000
        private const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        /** 20 ms of audio (50 Hz) for crisp syllable tracking; coarse onLevel emits every 2nd chunk (40 ms). */
        private const val CHUNK = RATE / 50
        /** 1-pole high-pass alpha (~160 Hz cutoff at 16 kHz). */
        private const val HP_ALPHA = 0.94f
        /** 1-pole low-pass alpha (~480 Hz cutoff at 16 kHz) for chest/vowel warmth. */
        private const val LP_LOW_ALPHA = 0.158f
        /** 1-pole low-pass alpha (~1850 Hz cutoff at 16 kHz) separating mid formants from sibilants. */
        private const val LP_MID_ALPHA = 0.421f

        private fun bandNorm(rms: Double, floorDb: Double, spanDb: Double): Float {
            if (rms < 1.0) return 0f
            val dbfs = 20.0 * log10(rms / 32_768.0)
            return ((dbfs - floorDb) / spanDb).toFloat().coerceIn(0f, 1f)
        }

        /**
         * Starts recording for an engine to listen to, or null when this Android can't hand an engine audio or the
         * pipe can't be created. AudioRecord construction and [AudioRecord.startRecording] run off the Main Thread on
         * the dedicated audio thread. Callbacks run on [main].
         */
        @RequiresPermission(Manifest.permission.RECORD_AUDIO)
        fun start(
            main: Handler,
            onSpeechFrame: ((active: Boolean, level: Float) -> Unit)? = null,
            speechHint: (() -> Boolean)? = null,
            onSignalLost: (() -> Unit)? = null,
            onBands: ((low: Float, mid: Float, high: Float) -> Unit)? = null,
            onLevel: (Float) -> Unit
        ): MicFeed? {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return null
            var pipe: Array<ParcelFileDescriptor>? = null
            return try {
                pipe = ParcelFileDescriptor.createPipe()
                // The engine reads at its own pace and stops reading once it has the words; writing never waits.
                Os.fcntlInt(pipe[1].fileDescriptor, OsConstants.F_SETFL, OsConstants.O_NONBLOCK)
                MicFeed(pipe[0], pipe[1], main, onLevel, onSpeechFrame, speechHint, onSignalLost).also {
                    it.onBands = onBands
                    it.startThread()
                }
            } catch (e: Exception) {
                Log.w(TAG, "Could not record for the speech engine", e)
                pipe?.forEach { runCatching { it.close() } }
                null
            }
        }

        /** The loudness of 16-bit audio with root mean square [rms], on the scale Google's engine reports. */
        fun levelOf(rms: Double): Float {
            if (rms < 1.0) return -2f
            // About -50 dBFS in a quiet room to -15 dBFS speaking up close.
            val dbfs = 20.0 * log10(rms / 32_768.0)
            return ((dbfs + 50.0) * 12.0 / 35.0 - 2.0).toFloat().coerceIn(-2f, 10f)
        }
    }
}
