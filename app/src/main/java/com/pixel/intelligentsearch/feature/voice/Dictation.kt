package com.pixel.intelligentsearch.feature.voice

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.core.content.ContextCompat
import com.pixel.intelligentsearch.core.data.settings.get
import kotlin.math.pow

/**
 * Dictation that listens until the user says they're done, like Gboard's Rambler: pauses don't end it. Android's
 * speech recognizer is built for single phrases, so on Android 13+ a segmented session keeps one recognizer listening
 * through pauses, and when an engine ends its session anyway (or on older Android) listening restarts quietly. Every
 * phrase heard is kept; [finish] stops, waits briefly for the last words and hands back the whole thing tidied by
 * [SpeechCleanup]. People speak their first language, so that is what voice search listens for: the on-device engine
 * (Google's on a Pixel) when it has it, so speech stays on the phone; else Google's online engine when that has it;
 * only when neither does, or the online engine can't be reached, the on-device engine in the next of the user's
 * languages it has ([SpeechLanguage] picks the language). The app records the microphone only while listening and hands
 * the audio straight to the engine ([MicFeed]); it stores no audio.
 */
class Dictation(private val context: Context) {
    enum class Phase { Idle, Starting, Listening, Finishing }

    val phase = mutableStateOf(Phase.Idle)
    /** Voice level, 0 to 1, smoothed; drives the listening animation. */
    val amplitude = mutableFloatStateOf(0f)
    /** True while calibrated speech activity is detected (stays false while waiting in silence). */
    val isSpeechActive = mutableStateOf(false)
    /** Calibrated speech-gated level (strictly 0f while waiting in silence, 0..1f during real speech). */
    val speechLevel = mutableFloatStateOf(0f)
    /** Live words heard so far (confirmed segments plus the active partial phrase) for real-time display. */
    val liveTranscript = mutableStateOf("")

    @Volatile private var engineSpeechActive = false
    @Volatile private var lastPartialWordAtMs = 0L
    private var rmsWarmupUntilMs = 0L
    private var rmsFloorDb = Float.POSITIVE_INFINITY
    private var rmsCalibrated = false
    private var rmsActive = false
    private var rmsOnsetStreak = 0
    private var rmsHangoverUntilMs = 0L

    private val main = Handler(Looper.getMainLooper())
    /**
     * The app's own recording, handed to the engine (Android 13+): an engine given the audio never opens the
     * microphone, so it never plays its start and stop tones. Null while the engine records itself.
     */
    private var feed: MicFeed? = null
    /** Only where the engine records itself (Android 12): its start and stop tones, kept quiet. */
    private val tones = QuietEarcons(context, main)
    private val audioFocus = VoiceAudioFocus(context)
    private var recognizer: SpeechRecognizer? = null
    private val heard = mutableListOf<String>()
    private var pending = ""
    private var onFinished: ((String) -> Unit)? = null
    private var onProblem: ((String) -> Unit)? = null
    private var failures = 0
    /**
     * Set once the on-device engine has dropped the connection twice, or doesn't know the user's languages; the
     * phone's online engine (Google's) is used from then on.
     */
    private var preferDefaultEngine = false
    /** Whether the engine now used is the on-device one. */
    private var onDevice = false
    /** The language asked of the engine ([SpeechLanguage]); null leaves it to the engine (the phone's first language). */
    private var language: String? = null
    /** Whether the engine now used has been asked which languages it knows. */
    private var languageChecked = false
    /**
     * The on-device engine's language to come back to when it lacks the user's first language and the online engine,
     * asked next, lacks it too; null when there is none to come back to.
     */
    private var onDeviceFallback: String? = null
    /**
     * Set once the online engine couldn't reach its server and listening went back to the on-device engine: it stays
     * there for the rest of this session rather than trying the online engine again.
     */
    private var stayOnDevice = false
    /**
     * Whether to record locally via [MicFeed] (`EXTRA_AUDIO_SOURCE`) on Android 13+. Automatically cleared
     * for the rest of the session if [MicFeed] loses signal or the recognizer rejects fed audio, falling
     * back seamlessly to direct recognizer microphone capture.
     */
    private var useFedAudio = true
    /** Counts recognizers made, so an answer about languages that comes back late for an old one is ignored. */
    private var generation = 0
    /** Whether the recognizer now in use has been told to listen (by the language answer or its timeout). */
    private var listeningStarted = false
    /** True while a recognizer session is open and may still produce results. */
    private var live = false
    private val finishTimeout = Runnable { deliver() }
    private val maxLength = Runnable { finish() }
    private val restart = Runnable { if (phase.value == Phase.Starting || phase.value == Phase.Listening) listen() }

    fun start(onFinished: (String) -> Unit, onProblem: (String) -> Unit) {
        cancel()
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            onProblem("Allow the microphone to search by voice."); return
        }
        // Intelligent Search's own speech service counts as a recognizer but only forwards to another engine, so the
        // phone needs one of those: another app's service, or the on-device engine.
        val hasEngine = otherRecognitionService(context) != null ||
            (Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
        if (!hasEngine) {
            onProblem("Voice search isn't available on this phone."); return
        }
        this.onFinished = onFinished
        this.onProblem = onProblem
        heard.clear()
        pending = ""
        liveTranscript.value = ""
        failures = 0
        preferDefaultEngine = false
        language = null
        languageChecked = false
        onDeviceFallback = null
        stayOnDevice = false
        useFedAudio = true
        phase.value = Phase.Starting
        main.postDelayed(maxLength, MAX_LENGTH_MS)
        audioFocus.request()
        listen()
    }

    /** The user is done (Rambler's check button): stop, collect the last words, deliver. */
    fun finish() {
        if (phase.value == Phase.Idle || phase.value == Phase.Finishing) return
        phase.value = Phase.Finishing
        amplitude.floatValue = 0f
        speechLevel.floatValue = 0f
        isSpeechActive.value = false
        // Between sessions (or before the engine is ready) there are no last words to wait for.
        if (!live) { deliver(); return }
        if (feed == null) tones.hold()
        runCatching { recognizer?.stopListening() }
        // The audio ends too, so an engine reading it hears the microphone close.
        feed?.stop()
        audioFocus.abandon()
        main.postDelayed(finishTimeout, FINISH_WAIT_MS)
    }

    /** Immediately delivers whatever words have already been heard without waiting for [FINISH_WAIT_MS]. */
    fun deliverImmediately() {
        if (phase.value == Phase.Idle) return
        deliver()
    }

    /** Throws away everything heard (Rambler's cancel button). */
    fun cancel() {
        main.removeCallbacks(finishTimeout)
        main.removeCallbacks(maxLength)
        main.removeCallbacks(restart)
        main.removeCallbacks(languageTimeout)
        onFinished = null
        onProblem = null
        release()
        audioFocus.abandon()
        live = false
        useFedAudio = true
        resetSpeechGateState()
        phase.value = Phase.Idle
        amplitude.floatValue = 0f
        liveTranscript.value = ""
    }

    private fun resetSpeechGateState() {
        engineSpeechActive = false
        lastPartialWordAtMs = 0L
        rmsWarmupUntilMs = 0L
        rmsFloorDb = Float.POSITIVE_INFINITY
        rmsCalibrated = false
        rmsActive = false
        rmsOnsetStreak = 0
        rmsHangoverUntilMs = 0L
        isSpeechActive.value = false
        speechLevel.floatValue = 0f
    }

    @android.annotation.SuppressLint("MissingPermission") // start() checked the microphone.
    private fun startMicFeed(): MicFeed? {
        if (!useFedAudio) return null
        var started: MicFeed? = null
        started = MicFeed.start(
            main = main,
            onSignalLost = {
                if (started != null && feed === started && useFedAudio &&
                    (phase.value == Phase.Starting || phase.value == Phase.Listening)
                ) {
                    retryWithoutFedAudio()
                }
            },
            onSpeechFrame = { active, level ->
                isSpeechActive.value = active
                speechLevel.floatValue = level
            },
            speechHint = {
                engineSpeechActive || (SystemClock.uptimeMillis() - lastPartialWordAtMs) < ENGINE_HINT_WINDOW_MS
            },
            onLevel = { amplitude.floatValue = computeAmplitudeStep(amplitude.floatValue, normalizeRmsDb(it)) }
        )
        return started
    }

    private fun retryWithoutFedAudio() {
        if (!useFedAudio) return
        Log.i(TAG, "MicFeed signal lost or rejected; retrying with direct recognizer microphone")
        useFedAudio = false
        if (pending.isNotBlank()) {
            heard += pending
            pending = ""
        }
        listen(keepFeed = false)
    }

    private fun onDeviceSpeechPolicy(): OnDeviceSpeechPolicy {
        val prefs = com.pixel.intelligentsearch.core.data.SettingsManager.storedPrefs(context)
        if (!com.pixel.intelligentsearch.core.security.NetworkPolicy.onDeviceSpeechOnly(prefs)) {
            return OnDeviceSpeechPolicy.ALLOW_ONLINE
        }
        return if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)) {
            OnDeviceSpeechPolicy.TOR
        } else {
            OnDeviceSpeechPolicy.WEB_OFF
        }
    }

    private fun onDeviceUnavailableMessage(policy: OnDeviceSpeechPolicy): String = when (policy) {
        OnDeviceSpeechPolicy.TOR -> "Voice search needs on-device speech while Tor is your search engine."
        OnDeviceSpeechPolicy.WEB_OFF -> "Voice search needs on-device speech while Web search is off."
        OnDeviceSpeechPolicy.ALLOW_ONLINE -> "Voice search isn't available right now."
    }

    private fun listen(keepFeed: Boolean = false) {
        release(keepFeed = keepFeed)
        live = false
        resetSpeechGateState()
        // Guard early onRmsChanged bursts that some recognizers emit before onReadyForSpeech.
        rmsWarmupUntilMs = SystemClock.uptimeMillis() + 150L
        main.removeCallbacks(languageTimeout)
        generation++
        listeningStarted = false
        onDevice = false
        val speechPolicy = onDeviceSpeechPolicy()
        val onDeviceOnly = speechPolicy != OnDeviceSpeechPolicy.ALLOW_ONLINE
        if (onDeviceOnly) stayOnDevice = true
        val localeSig = if (Build.VERSION.SDK_INT >= 33 && !languageChecked) currentLocaleSignature(context) else null
        val cachedSupport = if (localeSig != null && !preferDefaultEngine) {
            lookupLanguageSupportCache(context, localeSig, onDeviceOnly)
        } else {
            null
        }
        val useCachedOnline = cachedSupport != null && !cachedSupport.onDeviceSupported && !onDeviceOnly && !stayOnDevice
        val r = try {
            if (onDeviceOnly) {
                if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                    SpeechRecognizer.createOnDeviceSpeechRecognizer(context).also { onDevice = true }
                } else {
                    fail(onDeviceUnavailableMessage(speechPolicy))
                    return
                }
            } else if (!preferDefaultEngine && !useCachedOnline && Build.VERSION.SDK_INT >= 33 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(context).also { onDevice = true }
            } else {
                if (useCachedOnline) {
                    preferDefaultEngine = true
                    onDeviceFallback = cachedSupport.onDeviceFallbackTag
                }
                onlineRecognizer()
            }
        } catch (e: Throwable) {
            invalidateLanguageSupportCache()
            if (onDeviceOnly) {
                fail(onDeviceUnavailableMessage(speechPolicy))
                return
            }
            Log.w(TAG, "On-device recognizer unavailable, using the default", e)
            onlineRecognizer()
        }
        recognizer = r
        r.setRecognitionListener(listener)
        // Start MicFeed immediately (before async checkLanguages) so the live equalizer reacts within ~20ms
        // and the opening syllable buffers into the kernel pipe while language support resolves. Reuse an
        // already-running un-handed-off feed across on-device/online fallback so AudioRecord is opened once.
        if (useFedAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && feed?.isRunning != true) {
            feed?.stop()
            feed = startMicFeed()
        }
        if (cachedSupport != null && ((onDevice && cachedSupport.onDeviceSupported) || (!onDevice && !cachedSupport.onDeviceSupported))) {
            languageChecked = true
            language = cachedSupport.localeTag
            startListening(r)
        } else if (Build.VERSION.SDK_INT >= 33 && !languageChecked) {
            checkLanguages(r, onDeviceOnly, localeSig ?: currentLocaleSignature(context))
        } else {
            startListening(r)
        }
    }

    /**
     * The phone's online engine: Google's recognizer service (or the phone's own) named directly, since the default
     * recognizer may be Intelligent Search's own service, which forwards to the on-device engine.
     */
    private fun onlineRecognizer(): SpeechRecognizer =
        otherRecognitionService(context)
            ?.let {
                runCatching { SpeechRecognizer.createSpeechRecognizer(context, it) }
                    .onFailure { invalidateOtherRecognitionServiceCache() }
                    .getOrNull()
            }
            ?: SpeechRecognizer.createSpeechRecognizer(context)

    /** Starts listening when the engine hasn't said which languages it knows in time. */
    private val languageTimeout = Runnable { recognizer?.let(::startListening) }

    /**
     * Asks [r] which languages it knows and listens in the first of the user's ([SpeechLanguage]). An on-device engine
     * without the user's first language hands over to the online engine, keeping its own best language to come back
     * to if the online engine lacks the first one too; an engine that can't say is left to its own default (the phone's
     * first language).
     */
    @androidx.annotation.RequiresApi(33)
    private fun checkLanguages(r: SpeechRecognizer, onDeviceOnly: Boolean, localeSignature: String) {
        languageChecked = true
        val asked = generation
        fun answered(tag: String?, goOnline: Boolean, backOnDevice: Boolean = false, offline: Boolean = false) {
            if (asked != generation || listeningStarted || (phase.value != Phase.Starting && phase.value != Phase.Listening)) return
            main.removeCallbacks(languageTimeout)
            if (goOnline) {
                useOnlineEngine()
                onDeviceFallback = tag
                listen(keepFeed = true)
            } else if (backOnDevice) {
                useOnDeviceEngine(tag)
                if (offline) stayOnDevice = true
                listen(keepFeed = true)
            } else {
                language = tag
                startListening(r)
            }
        }
        main.postDelayed(languageTimeout, LANGUAGE_CHECK_MS)
        try {
            r.checkRecognitionSupport(recognizeIntent(), ContextCompat.getMainExecutor(context), object : android.speech.RecognitionSupportCallback {
                override fun onSupportResult(support: android.speech.RecognitionSupport) {
                    val known = if (onDevice) support.installedOnDeviceLanguages
                    else support.onlineLanguages + support.installedOnDeviceLanguages
                    val wanted = SpeechLanguage.wanted(context)
                    val first = SpeechLanguage.pick(wanted.take(1), known)
                    val tag = SpeechLanguage.pick(wanted, known)
                    when {
                        first != null -> {
                            storeLanguageSupportCache(
                                context = context,
                                localeSignature = localeSignature,
                                onDeviceOnly = onDeviceOnly,
                                onDeviceSupported = onDevice,
                                localeTag = first,
                                onDeviceFallbackTag = if (onDevice) first else onDeviceFallback
                            )
                            answered(first, goOnline = false)
                        }
                        // The on-device engine lacks the first language: the online engine is asked next unless Tor
                        // or Web-Off requires staying strictly on-device.
                        onDevice && !stayOnDevice && known.isNotEmpty() -> answered(tag, goOnline = true)
                        // The online engine lacks it too: back to the on-device engine in its best language.
                        !onDevice && onDeviceFallback != null -> {
                            storeLanguageSupportCache(
                                context = context,
                                localeSignature = localeSignature,
                                onDeviceOnly = onDeviceOnly,
                                onDeviceSupported = true,
                                localeTag = onDeviceFallback,
                                onDeviceFallbackTag = onDeviceFallback
                            )
                            answered(onDeviceFallback, goOnline = false, backOnDevice = true)
                        }
                        else -> {
                            if (onDevice && stayOnDevice && tag != null) {
                                storeLanguageSupportCache(
                                    context = context,
                                    localeSignature = localeSignature,
                                    onDeviceOnly = onDeviceOnly,
                                    onDeviceSupported = true,
                                    localeTag = tag,
                                    onDeviceFallbackTag = tag
                                )
                            }
                            answered(tag, goOnline = false)
                        }
                    }
                }
                override fun onError(error: Int) {
                    // The online engine can't reach its server: the on-device engine's language, if there is one.
                    if (!onDevice && onDeviceFallback != null && isNoConnection(error)) {
                        answered(onDeviceFallback, goOnline = false, backOnDevice = true, offline = true)
                    } else {
                        answered(null, goOnline = false)
                    }
                }
            })
        } catch (e: Exception) {
            Log.w(TAG, "Could not ask the recognizer for its languages", e)
            answered(null, goOnline = false)
        }
    }

    /** From now on the online engine, asked again which languages it knows. */
    private fun useOnlineEngine() {
        preferDefaultEngine = true
        languageChecked = false
        language = null
        onDeviceFallback = null
    }

    /** Back to the on-device engine, in [tag], already known to be one it has. */
    private fun useOnDeviceEngine(tag: String?) {
        preferDefaultEngine = false
        languageChecked = true
        language = tag
        onDeviceFallback = null
    }

    private fun startListening(r: SpeechRecognizer) {
        main.removeCallbacks(languageTimeout)
        if (recognizer !== r || listeningStarted) return
        listeningStarted = true
        if (useFedAudio && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && feed?.isRunning != true) {
            feed?.stop()
            feed = startMicFeed()
        }
        if (feed == null) tones.hold()
        try {
            r.startListening(recognizeIntent().also { intent -> feed?.into(intent) })
        } catch (e: Exception) {
            if (onDevice) invalidateLanguageSupportCache()
            Log.w(TAG, "Could not start listening", e)
            fail("Voice search couldn't start. Tap the mic to try again.")
        }
    }

    private fun recognizeIntent() =
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            language?.let { putExtra(RecognizerIntent.EXTRA_LANGUAGE, it) }
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            // Only for the on-device engine: it tells an online one to stay offline, which defeats the fallback.
            if (onDevice) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            // Ask for long silences before the engine gives up; engines that ignore this just restart. Google's
            // on-device engine reads these as Integer and drops the segmented session if they aren't.
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 6_000)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 6_000)
            if (Build.VERSION.SDK_INT >= 33) {
                putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS)
            }
        }

    private val listener = object : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) {
            // Without fed audio, the start tone plays as the engine becomes ready, which can be a moment after it was
            // asked to listen.
            if (feed == null) tones.hold()
            live = true
            engineSpeechActive = false
            rmsWarmupUntilMs = SystemClock.uptimeMillis() + 150L
            rmsFloorDb = Float.POSITIVE_INFINITY
            rmsCalibrated = false
            if (phase.value == Phase.Starting) phase.value = Phase.Listening
        }
        override fun onBeginningOfSpeech() {
            engineSpeechActive = true
            if (phase.value == Phase.Starting) phase.value = Phase.Listening
        }
        override fun onRmsChanged(rmsdB: Float) {
            // Fall back to the engine's calibrated RMS gate ONLY when MicFeed isn't delivering live 50 Hz PCM
            // (never let uncalibrated engine ambient baseline overwrite MicFeed's calibrated speech gate!).
            if (feed?.isDeliveringSignal == true) return
            amplitude.floatValue = computeAmplitudeStep(amplitude.floatValue, normalizeRmsDb(rmsdB))
            updateRmsFallbackSpeechGate(rmsdB)
        }
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() {
            engineSpeechActive = false
        }
        override fun onPartialResults(partialResults: Bundle?) {
            best(partialResults)?.let { words ->
                if (words != pending) {
                    lastPartialWordAtMs = SystemClock.uptimeMillis()
                }
                pending = words
                updateLiveTranscript()
            }
        }
        override fun onSegmentResults(segmentResults: Bundle) {
            engineSpeechActive = false
            best(segmentResults)?.let { heard += it }
            pending = ""
            failures = 0
            updateLiveTranscript()
        }
        override fun onEndOfSegmentedSession() {
            engineSpeechActive = false
            live = false
            sessionEnded()
        }
        override fun onResults(results: Bundle?) {
            engineSpeechActive = false
            live = false
            best(results)?.let { heard += it }
            pending = ""
            failures = 0
            updateLiveTranscript()
            sessionEnded()
        }
        override fun onError(error: Int) {
            val wasLive = live
            engineSpeechActive = false
            live = false
            Log.i(TAG, "Recognizer error $error in phase ${phase.value}, failures=$failures")
            // The user has already tapped the check button: whatever the error, the words so far are theirs.
            if (phase.value == Phase.Finishing) { deliver(); return }
            when (error) {
                SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> fail("Allow the microphone to search by voice.")
                SpeechRecognizer.ERROR_AUDIO -> {
                    if (feed != null && feed?.isDeliveringSignal != true && useFedAudio) {
                        retryWithoutFedAudio()
                    } else {
                        fail("The microphone isn't available right now.")
                    }
                }
                SpeechRecognizer.ERROR_CLIENT -> {
                    if (feed != null && useFedAudio && (!wasLive || feed?.isDeliveringSignal != true)) {
                        retryWithoutFedAudio()
                    } else {
                        failures++
                        if (onDevice) invalidateLanguageSupportCache()
                        if (failures >= 2 && !preferDefaultEngine && !stayOnDevice) useOnlineEngine()
                        if (failures > 6) fail("Voice search stopped. Tap the mic to try again.") else sessionEnded()
                    }
                }
                SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED, SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE -> {
                    invalidateLanguageSupportCache()
                    // The on-device engine lacks the language: Google's online engine knows far more. The online
                    // engine lacking the first language goes back to the on-device engine's best one, if there is one.
                    if (onDevice && !stayOnDevice) {
                        useOnlineEngine()
                        sessionEnded()
                    } else if (!onDevice && onDeviceFallback != null) {
                        useOnDeviceEngine(onDeviceFallback)
                        sessionEnded()
                    } else {
                        fail("Voice search doesn't support your phone's languages yet. Add a language it supports in Android settings, under Languages.")
                    }
                }
                else -> if (!onDevice && onDeviceFallback != null && isNoConnection(error)) {
                    // No connection for the online engine: the on-device engine listens in its language, and stays.
                    useOnDeviceEngine(onDeviceFallback)
                    stayOnDevice = true
                    sessionEnded()
                } else {
                    // Silence, no match, a busy or reconnecting engine: keep the words so far and keep listening.
                    if (error != SpeechRecognizer.ERROR_NO_MATCH && error != SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        failures++
                        if (onDevice) invalidateLanguageSupportCache()
                    }
                    // An on-device engine that keeps dropping the connection (seen right after an app update) is
                    // swapped for the online engine rather than giving up.
                    if (failures >= 2 && !preferDefaultEngine && !stayOnDevice) useOnlineEngine()
                    if (failures > 6) fail("Voice search stopped. Tap the mic to try again.") else sessionEnded()
                }
            }
        }
        override fun onEvent(eventType: Int, params: Bundle?) {}
    }

    /**
     * No network for the online engine. Not a server error or a dropped connection: those pass, and one would move the
     * whole session to the user's second language.
     */
    private fun isNoConnection(error: Int) = error == SpeechRecognizer.ERROR_NETWORK ||
        error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT

    private fun updateLiveTranscript() {
        val parts = if (pending.isNotBlank()) heard + pending else heard
        liveTranscript.value = parts.joinToString(" ").trim()
    }

    private fun best(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.takeIf { it.isNotBlank() }

    private fun sessionEnded() {
        when (phase.value) {
            Phase.Finishing -> deliver()
            Phase.Idle -> Unit
            // Restarts back off a little with each failure, so a struggling engine gets time to recover. Words the
            // engine only got as far as a partial result are kept, or the next session's partials would replace them.
            else -> {
                if (pending.isNotBlank()) { heard += pending; pending = "" }
                main.removeCallbacks(restart)
                main.postDelayed(restart, RESTART_DELAY_MS * (1 + failures))
            }
        }
    }

    private fun updateRmsFallbackSpeechGate(rmsdB: Float) {
        val now = SystemClock.uptimeMillis()
        if (now < rmsWarmupUntilMs) {
            if (rmsdB < rmsFloorDb) rmsFloorDb = rmsdB
            isSpeechActive.value = false
            speechLevel.floatValue = 0f
            return
        }
        if (!rmsCalibrated) {
            rmsFloorDb = (if (rmsFloorDb.isFinite()) rmsFloorDb else rmsdB).coerceIn(-2f, 4.5f)
            rmsCalibrated = true
        }
        if (rmsdB < rmsFloorDb) {
            rmsFloorDb = (rmsFloorDb + (rmsdB - rmsFloorDb) * 0.25f).coerceIn(-2f, 5.5f)
        } else if (!rmsActive && rmsdB < rmsFloorDb + 2.5f) {
            rmsFloorDb = (rmsFloorDb + (rmsdB - rmsFloorDb) * 0.04f).coerceIn(-2f, 5.5f)
        }
        val snr = rmsdB - rmsFloorDb
        val hint = engineSpeechActive || (now - lastPartialWordAtMs) < ENGINE_HINT_WINDOW_MS
        val onsetSnr = if (hint) 2.0f else 3.2f
        val onsetMin = if (hint) 0.5f else 1.5f
        val reqStreak = if (hint) 1 else 2

        if (!rmsActive) {
            if (snr >= onsetSnr && rmsdB >= onsetMin) {
                rmsOnsetStreak++
                if (rmsOnsetStreak >= reqStreak) {
                    rmsActive = true
                    rmsHangoverUntilMs = now + 160L
                    rmsOnsetStreak = 0
                }
            } else {
                rmsOnsetStreak = 0
            }
        } else {
            if (snr >= 1.8f) {
                rmsHangoverUntilMs = now + 160L
            } else if (now >= rmsHangoverUntilMs) {
                rmsActive = false
            }
        }

        isSpeechActive.value = rmsActive
        speechLevel.floatValue = if (!rmsActive) {
            0f
        } else {
            val norm = ((snr - 1.5f) / 6.5f).coerceIn(0f, 1f)
            if (norm <= 0f) 0f else norm.pow(0.85f)
        }
    }

    private fun deliver() {
        main.removeCallbacks(finishTimeout)
        main.removeCallbacks(maxLength)
        main.removeCallbacks(restart)
        main.removeCallbacks(languageTimeout)
        val done = onFinished ?: return
        if (pending.isNotBlank()) heard += pending
        val text = SpeechCleanup.clean(heard)
        onFinished = null
        onProblem = null
        release()
        audioFocus.abandon()
        live = false
        useFedAudio = true
        resetSpeechGateState()
        phase.value = Phase.Idle
        amplitude.floatValue = 0f
        liveTranscript.value = ""
        // Nothing said is not a problem (people open the mic just to watch the animation): it ends quietly with "".
        done(text)
    }

    private fun fail(message: String) {
        val problem = onProblem
        cancel()
        problem?.invoke(message)
    }

    private fun release(keepFeed: Boolean = false) {
        recognizer?.let { r ->
            if (feed == null) tones.hold()
            runCatching { r.cancel() }
            runCatching { r.destroy() }
        }
        recognizer = null
        if (!keepFeed) {
            feed?.stop()
            feed = null
        }
    }

    companion object {
        private const val TAG = "Dictation"

        private enum class OnDeviceSpeechPolicy { ALLOW_ONLINE, TOR, WEB_OFF }

        private class CachedLanguageSupport(
            val appContextRef: java.lang.ref.WeakReference<Context>,
            val localeSignature: String,
            val onDeviceOnly: Boolean,
            val onDeviceSupported: Boolean,
            val localeTag: String?,
            val onDeviceFallbackTag: String?
        )

        @Volatile
        private var cachedLanguageSupport: CachedLanguageSupport? = null

        private fun currentLocaleSignature(context: Context): String =
            SpeechLanguage.wanted(context).joinToString(",") { it.toLanguageTag() }

        private fun lookupLanguageSupportCache(
            context: Context,
            localeSignature: String,
            onDeviceOnly: Boolean
        ): CachedLanguageSupport? {
            val appCtx = context.applicationContext ?: context
            return cachedLanguageSupport?.takeIf {
                it.appContextRef.get() === appCtx &&
                    it.localeSignature == localeSignature &&
                    it.onDeviceOnly == onDeviceOnly
            }
        }

        private fun storeLanguageSupportCache(
            context: Context,
            localeSignature: String,
            onDeviceOnly: Boolean,
            onDeviceSupported: Boolean,
            localeTag: String?,
            onDeviceFallbackTag: String?
        ) {
            val appCtx = context.applicationContext ?: context
            cachedLanguageSupport = CachedLanguageSupport(
                appContextRef = java.lang.ref.WeakReference(appCtx),
                localeSignature = localeSignature,
                onDeviceOnly = onDeviceOnly,
                onDeviceSupported = onDeviceSupported,
                localeTag = localeTag,
                onDeviceFallbackTag = onDeviceFallbackTag
            )
        }

        private fun invalidateLanguageSupportCache() {
            cachedLanguageSupport = null
        }

        /** Maps the recognizer's RMS in dB (about -2 for silence, 10 for loud speech) to 0..1. */
        fun normalizeRmsDb(rmsdB: Float): Float {
            val clamped = rmsdB.coerceIn(-2f, 10f)
            return ((clamped + 2f) / 12f).coerceIn(0f, 1f)
        }

        /** Eases the level towards [target]: quick to rise with the voice, slower to settle. */
        fun computeAmplitudeStep(current: Float, target: Float): Float {
            val speed = if (target > current) 0.40f else 0.14f
            return current + (target - current) * speed
        }
        const val FINISH_WAIT_MS = 1_800L
        const val RESTART_DELAY_MS = 120L
        /** How long the engine gets to say which languages it knows before listening starts anyway. */
        const val LANGUAGE_CHECK_MS = 1_500L
        /** A safety stop for a mic left open: three minutes, then finish with what was heard. */
        const val MAX_LENGTH_MS = 180_000L
        private const val ENGINE_HINT_WINDOW_MS = 280L
    }
}
