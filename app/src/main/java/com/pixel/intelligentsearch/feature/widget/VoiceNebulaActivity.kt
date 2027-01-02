package com.pixel.intelligentsearch.feature.widget

import android.Manifest
import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.security.CustomSearchUrl
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.security.SafeWebLaunch
import com.pixel.intelligentsearch.core.system.GoogleApps
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.ui.WindowFramePacing
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.rememberPooledRuntimeShader
import com.pixel.intelligentsearch.core.ui.rememberPowerSaveMode
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.resolveActivityCompat
import com.pixel.intelligentsearch.feature.search.SearchActivity
import com.pixel.intelligentsearch.feature.search.today.NebulaPainter
import com.pixel.intelligentsearch.feature.search.today.VoiceNebulaShaders
import com.pixel.intelligentsearch.feature.search.today.hueOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.compose.runtime.withFrameNanos
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import com.pixel.intelligentsearch.feature.search.webSearchLaunch
import com.pixel.intelligentsearch.feature.search.webSearchTarget
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.voice.MicFeed
import com.pixel.intelligentsearch.feature.voice.QuietEarcons
import com.pixel.intelligentsearch.feature.voice.VoiceAudioFocus
import java.time.Instant
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The search bar's Voice Nebula shortcut. Google's own speech recognizer listens while the voice nebula floats, small,
 * centered right above the bar (placed from where the tap came from), accompanied by a subtle live-transcript pill
 * above the nebula that lets the user see partial words and tap to submit early. The moment it has the words, the
 * nebula settles into the bar and search starts with them using the user's configured search engine. Google's voice
 * page is never shown, unless the phone has no recognizer or the microphone isn't allowed and Google is selected.
 *
 * Its haptics are the app's one haptic: the tap as it starts listening and as the words settle into the bar, and the
 * cancel haptic when it closes having heard nothing, as a gesture let go before it committed.
 */
class VoiceNebulaActivity : ComponentActivity() {
    private enum class Phase { AwaitingPermission, Listening, Searching, Closing }

    internal interface AudioFeed {
        val isDeliveringSignal: Boolean
        val hasSpectralBands: Boolean get() = false
        fun into(intent: Intent, wholeSession: Boolean = false): Intent
        fun stop()
    }

    private val main = Handler(Looper.getMainLooper())
    private val haptics: PixelHapticEngine? by lazy { runCatching { PixelHapticEngine.get(this) }.getOrNull() }
    private var recognizer: SpeechRecognizer? = null
    /** The app's own recording, handed to the engine so it plays no tones; null while the engine records itself. */
    private var feed: AudioFeed? = null
    internal var feedFactory: (onSignalLost: () -> Unit, onLevel: (Float) -> Unit) -> AudioFeed? = ::startDefaultFeed

    @android.annotation.SuppressLint("MissingPermission") // Only invoked after RECORD_AUDIO is verified.
    private fun startDefaultFeed(onSignalLost: () -> Unit, onLevel: (Float) -> Unit): AudioFeed? =
        MicFeed.start(
            main = main,
            onSignalLost = onSignalLost,
            onBands = { lo, mid, hi -> setBands(lo, mid, hi) },
            onLevel = onLevel
        )?.let { real ->
            object : AudioFeed {
                override val isDeliveringSignal: Boolean get() = real.isDeliveringSignal
                override val hasSpectralBands: Boolean get() = true
                override fun into(intent: Intent, wholeSession: Boolean): Intent = real.into(intent, wholeSession)
                override fun stop() = real.stop()
            }
        }
    /**
     * Only where the engine can't be handed audio (Android 12): its start and stop tones, kept quiet. Its own handler,
     * so the channel is still given back after [onDestroy] clears [main].
     */
    private val tones by lazy { QuietEarcons(this, Handler(Looper.getMainLooper())) }
    private val audioFocus by lazy { VoiceAudioFocus(this) }
    internal val level = mutableFloatStateOf(0f)
    // Plain Main-thread floats so 50 Hz MicFeed band callbacks never bypass lowPower 30 Hz or staticMode 0 Hz pacing.
    private var bandLow: Float = 0f
    private var bandMid: Float = 0f
    private var bandHigh: Float = 0f
    internal var heard by mutableStateOf("")
    private var phase by mutableStateOf(Phase.AwaitingPermission)
    private var awaitingPermissionPrompt: Boolean = false
    private var micRationaleBefore: Boolean = false
    private var barTop by mutableIntStateOf(-1)
    private var barBottom by mutableIntStateOf(-1)
    private var themeMode by mutableStateOf(ThemeMode.SYSTEM)
    private var torActiveCached: Boolean = false
    private var webOffCached: Boolean = false
    private val onDeviceOnlySpeech: Boolean get() = torActiveCached || webOffCached
    private var retriedWithoutFeed: Boolean = false
    private var listenGeneration: Int = 0
    private val askMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        awaitingPermissionPrompt = false
        if (granted) {
            com.pixel.intelligentsearch.feature.settings.forgetDecline(this, Manifest.permission.RECORD_AUDIO)
            if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                finishQuietly()
                return@registerForActivityResult
            }
            phase = Phase.Listening
            listen()
        } else if (com.pixel.intelligentsearch.feature.settings.declinedForGood(
                this,
                Manifest.permission.RECORD_AUDIO,
                micRationaleBefore
            )
        ) {
            android.widget.Toast.makeText(
                this,
                "Allow microphone access in Settings for voice search.",
                android.widget.Toast.LENGTH_SHORT
            ).show()
            val appSettings = Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.fromParts("package", packageName, null)
            )
            com.pixel.intelligentsearch.core.system.openSettingsPageToGrant(this, appSettings)
            finishQuietly()
        } else if (onDeviceOnlySpeech) {
            android.widget.Toast.makeText(this, "Microphone permission is required for voice search.", android.widget.Toast.LENGTH_SHORT).show()
            finishQuietly()
        } else {
            openFallbackVoice()
        }
    }

    private fun requestMicPermissionOrFinish() {
        micRationaleBefore = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
        awaitingPermissionPrompt = true
        runCatching { askMic.launch(Manifest.permission.RECORD_AUDIO) }.onFailure {
            awaitingPermissionPrompt = false
            if (onDeviceOnlySpeech) finishQuietly() else openFallbackVoice()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        barTop = intent.sourceBounds?.top ?: -1
        barBottom = intent.sourceBounds?.bottom ?: -1
        val prefs = SettingsManager.storedPrefs(this)
        themeMode = ThemeMode.resolve(prefs)
        torActiveCached = NetworkPolicy.torSelected(prefs)
        webOffCached = !prefs[SettingsManager.SEARCH_WEB]
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when (phase) {
                    Phase.Listening -> close()
                    Phase.AwaitingPermission -> finishQuietly()
                    Phase.Searching, Phase.Closing -> Unit
                }
            }
        })
        setContent {
            val isDarkTheme = themeMode.isDark(isSystemInDarkTheme())
            IntelligentSearchTheme(darkTheme = isDarkTheme, themeMode = themeMode) {
                com.pixel.intelligentsearch.core.ui.ProvideFoldablePosture {
                    Listening(isDarkTheme = isDarkTheme)
                }
            }
        }
        if (isFinishing || isDestroyed) return
        if (onDeviceOnlySpeech) {
            if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(this)) {
                val message = if (torActiveCached) {
                    "Voice search needs on-device speech while Tor is your search engine."
                } else {
                    "Voice search needs on-device speech while Web search is off."
                }
                android.widget.Toast.makeText(applicationContext, message, android.widget.Toast.LENGTH_SHORT).show()
                finishQuietly()
                return
            }
        } else if (!SpeechRecognizer.isRecognitionAvailable(this) &&
            com.pixel.intelligentsearch.feature.voice.otherRecognitionService(this) == null
        ) {
            openFallbackVoice()
            return
        }
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        phase = if (hasMic) Phase.Listening else Phase.AwaitingPermission
        if (hasMic) listen() else requestMicPermissionOrFinish()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        barTop = intent.sourceBounds?.top ?: -1
        barBottom = intent.sourceBounds?.bottom ?: -1
        val prefs = SettingsManager.storedPrefs(this)
        themeMode = ThemeMode.resolve(prefs)
        torActiveCached = NetworkPolicy.torSelected(prefs)
        webOffCached = !prefs[SettingsManager.SEARCH_WEB]
        val hasMic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (phase == Phase.Closing && hasMic) {
            main.removeCallbacksAndMessages(null)
            heard = ""
            phase = Phase.Listening
            listen()
        } else if (phase == Phase.AwaitingPermission && !awaitingPermissionPrompt) {
            if (hasMic) {
                main.removeCallbacksAndMessages(null)
                heard = ""
                phase = Phase.Listening
                listen()
            } else {
                requestMicPermissionOrFinish()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        // Leaving (Home, a call) ends it: nothing keeps listening out of sight.
        // Stay alive only while the system RECORD_AUDIO permission dialog is actively showing.
        if (!isChangingConfigurations && !awaitingPermissionPrompt) {
            stopListening()
            main.removeCallbacksAndMessages(null)
            finishQuietly()
        }
    }

    override fun onDestroy() {
        stopListening()
        main.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    @android.annotation.SuppressLint("MissingPermission") // Only called with the microphone allowed.
    private fun listen(feedAudio: Boolean = true) {
        if (feedAudio) retriedWithoutFeed = false
        val sessionGen = ++listenGeneration
        val onDeviceOnly = onDeviceOnlySpeech
        audioFocus.request()
        val r = runCatching {
            if (onDeviceOnly) {
                SpeechRecognizer.createOnDeviceSpeechRecognizer(this)
            } else {
                // Route directly to the device's other recognition service so being default assistant doesn't bounce through ourselves.
                com.pixel.intelligentsearch.feature.voice.otherRecognitionService(this)?.let { other ->
                    SpeechRecognizer.createSpeechRecognizer(this, other)
                } ?: SpeechRecognizer.createSpeechRecognizer(this)
            }
        }.getOrNull() ?: run {
            stopListening()
            if (onDeviceOnly) finishQuietly() else openFallbackVoice()
            return
        }
        recognizer = r
        r.setRecognitionListener(recognitionListener)
        if (feedAudio) haptics?.performPredictiveBackHaptic(window.decorView)
        // The app records and hands the engine the audio, so the engine never opens the microphone and never plays
        // its start and stop tones. Android 12 can't hand it audio: there the tones are only muted.
        val createdFeed = if (feedAudio) {
            feedFactory(
                {
                    if (listenGeneration == sessionGen && phase == Phase.Listening && heard.isBlank() && !retriedWithoutFeed) {
                        retryWithoutFedAudio()
                    }
                },
                { setLevel(it) }
            )
        } else {
            null
        }
        feed = createdFeed
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, packageName)
            .apply { if (onDeviceOnly) putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true) }
        main.postDelayed(enough, LONGEST_MS)
        createdFeed?.let {
            // One session for as long as the audio runs; the first phrase heard is the search (see [recognitionListener]).
            it.into(intent, wholeSession = true)
            main.postDelayed(noWords, NO_WORDS_MS)
        } ?: tones.hold()
        try {
            r.startListening(intent)
        } catch (e: Exception) {
            stopListening()
            if (onDeviceOnly) finishQuietly() else openFallbackVoice()
        }
    }

    private fun retryWithoutFedAudio() {
        retriedWithoutFeed = true
        stopListening(abandonFocus = false)
        listen(feedAudio = false)
    }

    private fun shouldRetryWithoutFeed(): Boolean =
        phase == Phase.Listening && feed != null && feed?.isDeliveringSignal != true && heard.isBlank() && !retriedWithoutFeed

    private fun setLevel(rmsdB: Float) {
        level.floatValue = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
    }

    private fun setBands(low: Float, mid: Float, high: Float) {
        bandLow = low.coerceIn(0f, 1f)
        bandMid = mid.coerceIn(0f, 1f)
        bandHigh = high.coerceIn(0f, 1f)
    }

    private fun stopListening(abandonFocus: Boolean = true) {
        listenGeneration++
        level.floatValue = 0f
        bandLow = 0f
        bandMid = 0f
        bandHigh = 0f
        main.removeCallbacks(noWords)
        main.removeCallbacks(enough)
        main.removeCallbacks(settled)
        recognizer?.let {
            if (feed == null) tones.hold()
            runCatching { it.cancel() }
            runCatching { it.destroy() }
        }
        recognizer = null
        feed?.stop()
        feed = null
        if (abandonFocus) audioFocus.abandon()
    }

    /** Fed audio, the engine never stops by itself: nothing said in time closes, as Google's page does. */
    private val noWords = Runnable { if (phase == Phase.Listening && heard.isBlank()) close() }
    /** The words stopped changing a while ago and the engine hasn't called them a phrase yet: search with them. */
    private val settled = Runnable { done(heard) }
    /** A safety stop for a microphone left open. */
    private val enough = Runnable { done(heard) }

    /** Submits the current partial transcript immediately when tapped; returns false if nothing is ready yet. */
    internal fun submitPartialTranscript(): Boolean {
        val current = heard.trim()
        if (phase != Phase.Listening || current.isEmpty()) return false
        done(current)
        return true
    }

    private fun done(words: String) {
        if (phase != Phase.Listening) return
        if (words.isBlank()) close() else search(words)
    }

    internal val recognitionListener: RecognitionListener = object : RecognitionListener {
        // Without fed audio (Android 12), the start tone plays as the engine becomes ready, the stop tone as it stops
        // hearing.
        override fun onReadyForSpeech(params: Bundle?) { if (feed == null) tones.hold() }
        override fun onBeginningOfSpeech() {}
        override fun onBufferReceived(buffer: ByteArray?) {}
        override fun onEndOfSpeech() { if (feed == null) tones.hold() }
        override fun onEvent(eventType: Int, params: Bundle?) {}

        // About -2 dB in silence to about 10 dB speaking up, as Google's recognizer reports it. Fed audio is measured
        // by the app itself; fall back to recognizer RMS whenever MicFeed is absent or not actively delivering signal.
        override fun onRmsChanged(rmsdB: Float) {
            if (feed?.isDeliveringSignal != true) setLevel(rmsdB)
        }

        override fun onPartialResults(partialResults: Bundle?) {
            val words = first(partialResults) ?: return
            if (words == heard) return
            heard = words
            if (feed != null) {
                main.removeCallbacks(settled)
                main.postDelayed(settled, SETTLED_MS)
            }
        }

        // Fed audio runs as one segmented session: the first phrase is the search.
        override fun onSegmentResults(segmentResults: Bundle) {
            val words = first(segmentResults) ?: heard
            if (words.isNotBlank()) done(words)
        }

        override fun onEndOfSegmentedSession() {
            if (shouldRetryWithoutFeed()) retryWithoutFedAudio() else done(heard)
        }

        override fun onResults(results: Bundle?) {
            val words = first(results) ?: heard
            if (words.isBlank() && shouldRetryWithoutFeed()) retryWithoutFedAudio() else done(words)
        }

        override fun onError(error: Int) {
            if (phase != Phase.Listening) return
            when {
                // Retry once without fed audio when MicFeed failed to deliver signal or the engine rejected fed audio.
                feed != null && heard.isBlank() && !retriedWithoutFeed &&
                    (feed?.isDeliveringSignal != true || error == SpeechRecognizer.ERROR_AUDIO || error == SpeechRecognizer.ERROR_CLIENT) -> {
                    retryWithoutFedAudio()
                }
                // Nothing said, or nothing it could make out: just go, as Google's page does.
                error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> done(heard)
                else -> {
                    stopListening()
                    if (onDeviceOnlySpeech) {
                        android.widget.Toast.makeText(this@VoiceNebulaActivity, "Voice search isn't available right now.", android.widget.Toast.LENGTH_SHORT).show()
                        close()
                    } else {
                        openFallbackVoice()
                    }
                }
            }
        }
    }

    private fun first(bundle: Bundle?): String? =
        bundle?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The words are in: the nebula settles into the bar, then routes to the user's configured search engine
     * (Tor Browser under Tor, DuckDuckGo/Bing/Custom/Google as configured, or the local SearchActivity overlay when
     * Web search is off or no external target exists — never leaking privacy-engine queries to Google or self-looping).
     */
    private fun search(words: String) {
        heard = words
        phase = Phase.Searching
        haptics?.performPredictiveBackHaptic(window.decorView)
        stopListening()
        main.postDelayed({
            val target = resolveVoiceSearchTarget(this, words)
            runCatching { startActivity(target) }
            finishQuietly()
        }, SETTLE_MS)
    }

    private fun close() {
        phase = Phase.Closing
        haptics?.performPredictiveBackCancelHaptic(window.decorView)
        stopListening()
        main.postDelayed({ finishQuietly() }, SETTLE_MS)
    }

    /**
     * Fallback when speech recognition cannot start or microphone permission is denied: only opens Google's voice page
     * when Web search is on and Google is the user's chosen search engine; otherwise hands off cleanly to the local
     * SearchActivity overlay without animation so privacy-engine queries never leak to Google.
     */
    private fun openFallbackVoice() {
        phase = Phase.Closing
        stopListening()
        val prefs = SettingsManager.storedPrefs(this)
        val allowGoogleVoice = prefs[SettingsManager.SEARCH_WEB] &&
            !NetworkPolicy.torSelected(prefs) &&
            prefs[SettingsManager.SEARCH_ENGINE].equals("Google", ignoreCase = true)
        val target = if (allowGoogleVoice) {
            val voice = Intent(Intent.ACTION_MAIN)
                .setClassName(GoogleApps.GOOGLE_APP, GoogleApps.VOICE_SEARCH_ACTIVITY)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val webVoice = Intent(RecognizerIntent.ACTION_WEB_SEARCH).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            when {
                packageManager.resolveActivityCompat(voice) != null -> voice
                packageManager.resolveActivityCompat(webVoice)?.activityInfo?.packageName
                    .let { it != null && it != packageName } -> webVoice
                else -> localSearchOverlayIntent(this)
            }
        } else {
            localSearchOverlayIntent(this)
        }
        runCatching { startActivity(target) }
        finishQuietly()
    }

    private fun finishQuietly() {
        if (isFinishing) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            finish()
        } else {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    @Composable
    private fun Listening(isDarkTheme: Boolean) {
        if (phase == Phase.AwaitingPermission) return
        val animations by rememberAnimationsEnabled()
        val powerSave by rememberPowerSaveMode()
        // Use un-promoted raw thermal so Battery Saver steps down to crisp 30 Hz low-power rather than freezing.
        val rawThrottle by ADPFThermalManager.sharedRawThermalThrottleLevel.collectAsStateWithLifecycle()
        val staticMode = !animations || rawThrottle >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
        val lowPower = powerSave || rawThrottle >= ADPFThermalManager.ThermalThrottleLevel.MODERATE
        ListeningNebula(
            animations = animations,
            moving = !staticMode,
            lowPower = lowPower,
            isDarkTheme = isDarkTheme
        )
    }

    @Composable
    private fun ListeningNebula(animations: Boolean, moving: Boolean, lowPower: Boolean, isDarkTheme: Boolean) {
        val scheme = MaterialTheme.colorScheme
        val lifecycleOwner = LocalLifecycleOwner.current
        val painter = remember { NebulaPainter() }
        val sound = remember { FloatArray(SOUND_VALUES) }
        val last = remember { FloatArray(1) }
        // Smooth phase-staggered envelope followers when MicFeed spectral bands aren't active (Android 12 / fallback).
        val fallbackEnv = remember { FloatArray(3) }
        val hue = remember(scheme.primary) { hueOf(scheme.primary) }
        val fullChristmasAurora = themeMode.isFullChristmas
        val auroraShader = if (fullChristmasAurora && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            rememberPooledRuntimeShader(com.pixel.intelligentsearch.core.ui.FestiveShaderPools.voiceAuroraPool)
        } else {
            null
        }
        val silkShader = if (!fullChristmasAurora && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            rememberPooledRuntimeShader(VoiceNebulaShaders.pool)
        } else {
            null
        }
        val auroraEnergy = remember { FloatArray(2) } // [0]=smoothed energy, [1]=onset
        val clockSec = remember { mutableFloatStateOf(3.4f) }
        LaunchedEffect(moving, lowPower, lifecycleOwner) {
            if (!moving) return@LaunchedEffect
            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                val pacing = if (!lowPower) WindowFramePacing.acquireHighRefreshRate(this@VoiceNebulaActivity) else null
                try {
                    var lastNanos = 0L
                    val minStepNanos = if (lowPower) 29_000_000L else 0L
                    while (isActive) {
                        if (lowPower && lastNanos != 0L) delay(28L)
                        withFrameNanos { frameNanos ->
                            if (lastNanos == 0L) {
                                lastNanos = frameNanos
                            } else if (frameNanos - lastNanos >= minStepNanos) {
                                val dt = ((frameNanos - lastNanos) * 1e-9f).coerceIn(0.001f, 0.05f)
                                lastNanos = frameNanos
                                clockSec.floatValue = (clockSec.floatValue + dt) % (LOOP_MS / 1000f)
                            }
                        }
                    }
                } finally {
                    pacing?.release()
                }
            }
        }
        val shown = remember { Animatable(0f) }
        val commitAnim = remember { Animatable(0f) }
        val cancelAnim = remember { Animatable(0f) }
        LaunchedEffect(phase, animations) {
            when (phase) {
                Phase.Listening -> {
                    commitAnim.snapTo(0f)
                    cancelAnim.snapTo(0f)
                    shown.animateTo(1f, if (animations) spring(dampingRatio = 0.72f, stiffness = 230f) else tween(0))
                }
                Phase.Searching -> {
                    cancelAnim.snapTo(0f)
                    val dur = if (animations) (SETTLE_MS.toInt() - 20).coerceAtLeast(1) else 0
                    launch { commitAnim.animateTo(1f, tween(dur, easing = LinearEasing)) }
                    shown.animateTo(0f, tween(dur))
                }
                Phase.Closing -> {
                    commitAnim.snapTo(0f)
                    val dur = if (animations) (SETTLE_MS.toInt() - 40).coerceAtLeast(1) else 0
                    launch { cancelAnim.animateTo(1f, tween(dur, easing = LinearEasing)) }
                    shown.animateTo(0f, tween(dur))
                }
                Phase.AwaitingPermission -> Unit
            }
        }
        val density = LocalDensity.current
        val transcriptState = remember(heard, phase) {
            voiceNebulaTranscriptState(heard = heard, isListening = phase == Phase.Listening)
        }
        // Clean localized wallpaper separation halo (deep dark cushion in Dark; crisp tonal veil in Light, zero gray wash).
        val shadeCenterColor = remember(isDarkTheme, scheme.primary) {
            if (isDarkTheme) Color.Black.copy(alpha = 0.48f) else scheme.primary.copy(alpha = 0.06f)
        }
        val shadeMidColor = remember(isDarkTheme, scheme.primary) {
            if (isDarkTheme) Color.Black.copy(alpha = 0.20f) else scheme.primary.copy(alpha = 0.02f)
        }
        BoxWithConstraints(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) { detectTapGestures { if (phase == Phase.Listening) close() } }
                .semantics {
                    contentDescription = if (heard.isEmpty()) "Voice search, listening. Double-tap to cancel." else heard
                    // Omit liveRegion while listening so TalkBack never reads partial results back into the mic.
                    if (phase != Phase.Listening) {
                        liveRegion = LiveRegionMode.Polite
                    }
                }
        ) {
            val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
            val heightPx = with(density) { maxHeight.toPx() }
            val statusBarTopPx = WindowInsets.statusBars.getTop(density)
            // The tap's top edge is the bar's; without it, where a home screen's bottom search bar sits.
            val top = if (barTop > 0) barTop.toFloat() else heightPx - with(density) { DEFAULT_BAR_FROM_BOTTOM.toPx() }
            val aboveBarPx = with(density) { ABOVE_BAR.toPx() }
            val nebulaPx = with(density) { NEBULA.toPx() }
            val settleDropPx = with(density) { SETTLE_DROP.toPx() }
            val pillGapPx = with(density) { TRANSCRIPT_PILL_GAP.toPx() }
            val minPillTopPx = statusBarTopPx + with(density) { TRANSCRIPT_PILL_TOP_MARGIN.toPx() }
            val bottomMarginPx = with(density) { 24.dp.toPx() }
            val defaultBarHeightPx = with(density) { 56.dp.toPx() }
            val aboveCenterY = top - aboveBarPx
            val baseCenterY = if (aboveCenterY - nebulaPx * 0.5f < statusBarTopPx) {
                val barBottomPx = if (barBottom > top) barBottom.toFloat() else top + defaultBarHeightPx
                val maxCenterY = (heightPx - bottomMarginPx - nebulaPx * 0.5f).coerceAtLeast(statusBarTopPx + nebulaPx * 0.5f)
                (barBottomPx + aboveBarPx).coerceAtMost(maxCenterY)
            } else {
                aboveCenterY
            }
            // In Tabletop posture (half-open horizontal hinge), elevate the Nebula cleanly into the upright
            // upper screen half so the physical horizontal fold never slices across the orb or transcript pill.
            val centerY = if (posture.isTabletopPosture && posture.hingeBoundsDp != null) {
                val hingeTopPx = with(density) { posture.hingeBoundsDp.top.toPx() }
                val upperLimit = hingeTopPx - nebulaPx * 0.5f - with(density) { 16.dp.toPx() }
                val lowerLimit = statusBarTopPx + nebulaPx * 0.5f + with(density) { 36.dp.toPx() }
                if (upperLimit >= lowerLimit) baseCenterY.coerceIn(lowerLimit, upperLimit) else baseCenterY
            } else {
                baseCenterY
            }
            Box(
                Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        if (size.width <= 0f || size.height <= 0f) return@drawWithCache onDrawBehind {}
                        // Cap the localized halo radius on unfolded foldables so it frames the nebula without darkening the whole display.
                        val shadeRadius = min(size.width * 0.80f, 360.dp.toPx()).coerceAtLeast(1f)
                        val shadeBrush = Brush.radialGradient(
                            0f to shadeCenterColor,
                            0.56f to shadeMidColor,
                            1f to Color.Transparent,
                            center = androidx.compose.ui.geometry.Offset(size.width / 2f, centerY),
                            radius = shadeRadius
                        )
                        val auroraBoxSize = (nebulaPx * 1.48f).coerceAtLeast(1f)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && auroraShader != null) {
                            auroraShader.shader.setFloatUniform("uSize", auroraBoxSize)
                            auroraShader.shader.setFloatUniform("uDark", if (isDarkTheme) 1f else 0f)
                        }
                        onDrawBehind {
                            val a = shown.value
                            val cp = commitAnim.value
                            val xp = cancelAnim.value
                            drawRect(shadeBrush, alpha = a)
                            if (a <= 0.008f && cp <= 0.01f) return@onDrawBehind
                            val seconds = clockSec.floatValue
                            // Read level without Compose snapshot observation so clockSec is the sole frame-rate driver
                            // (120 Hz normal / 30 Hz lowPower / 0 Hz staticMode under Remove Animations & SEVERE thermal).
                            val l = if (moving) {
                                androidx.compose.runtime.snapshots.Snapshot.withoutReadObservation { level.floatValue }
                            } else {
                                0f
                            }
                            val onset = if (moving) min(1f, max(0f, l - last[0]) * 4.5f) else 0f
                            last[0] = l
                            val useRealBands = moving && feed?.isDeliveringSignal == true && feed?.hasSpectralBands == true
                            if (useRealBands) {
                                sound[0] = l
                                sound[1] = bandLow
                                sound[2] = bandMid
                                sound[3] = bandHigh
                                sound[4] = onset
                            } else if (moving) {
                                // Smooth staggered envelope fallback on Android 12 or recognizer-only RMS.
                                fallbackEnv[0] += (l - fallbackEnv[0]) * 0.14f
                                fallbackEnv[1] += (l - fallbackEnv[1]) * 0.34f
                                fallbackEnv[2] += (min(1f, l * 0.55f + onset * 0.65f) - fallbackEnv[2]) * 0.50f
                                sound[0] = l
                                sound[1] = fallbackEnv[0]
                                sound[2] = fallbackEnv[1]
                                sound[3] = fallbackEnv[2]
                                sound[4] = onset
                            } else {
                                sound[0] = 0f
                                sound[1] = 0f
                                sound[2] = 0f
                                sound[3] = 0f
                                sound[4] = 0f
                            }
                            val drop = when (phase) {
                                Phase.Listening -> 0f
                                Phase.Searching -> cp * settleDropPx * 1.25f
                                else -> (1f - a) * settleDropPx
                            }
                            if (fullChristmasAurora && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && auroraShader != null) {
                                val targetE = if (phase == Phase.Listening) l else 0f
                                auroraEnergy[0] += (targetE - auroraEnergy[0]) * (if (targetE > auroraEnergy[0]) 0.35f else 0.12f)
                                auroraEnergy[1] = max(sound[4], auroraEnergy[1] * 0.84f)
                                val cx = size.width / 2f
                                val cy = centerY + drop
                                auroraShader.shader.setFloatUniform("uCenter", cx, cy)
                                auroraShader.shader.setFloatUniform("uTime", if (moving) seconds else 3.4f)
                                auroraShader.shader.setFloatUniform("uEnergy", auroraEnergy[0])
                                auroraShader.shader.setFloatUniform("uOnset", auroraEnergy[1])
                                auroraShader.shader.setFloatUniform("uShown", a)
                                val half = auroraBoxSize * 0.72f
                                drawRect(
                                    brush = auroraShader.brush,
                                    topLeft = androidx.compose.ui.geometry.Offset(cx - half, cy - half),
                                    size = androidx.compose.ui.geometry.Size(half * 2f, half * 2f)
                                )
                            } else {
                                drawIntoCanvas {
                                    painter.draw(
                                        c = it.nativeCanvas,
                                        cx = size.width / 2f,
                                        cy = centerY + drop,
                                        w = nebulaPx,
                                        t = seconds,
                                        sound = sound,
                                        talking = phase == Phase.Listening,
                                        dark = isDarkTheme,
                                        hue = hue,
                                        moving = moving,
                                        shown = a,
                                        commitProgress = cp,
                                        cancelProgress = xp,
                                        primary = scheme.primary,
                                        tertiary = scheme.tertiary,
                                        silkShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) silkShader?.shader else null
                                    )
                                }
                            }
                        }
                    }
            )
            AnimatedVisibility(
                visible = transcriptState.isPartialTranscript,
                enter = if (animations) {
                    fadeIn(tween(180)) + scaleIn(tween(220), initialScale = 0.92f) + slideInVertically(tween(220)) { it / 4 }
                } else {
                    fadeIn(tween(0))
                },
                exit = if (animations) {
                    fadeOut(tween(140)) + scaleOut(tween(140), targetScale = 0.94f) + slideOutVertically(tween(140)) { it / 4 }
                } else {
                    fadeOut(tween(0))
                },
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(horizontal = 24.dp)
                    .layout { measurable, constraints ->
                        val placeable = measurable.measure(constraints)
                        val desiredTop = centerY - nebulaPx * 0.56f - pillGapPx - placeable.height
                        val maxTop = (heightPx - placeable.height - bottomMarginPx).coerceAtLeast(minPillTopPx)
                        val positionedTop = if (desiredTop < minPillTopPx) {
                            centerY + nebulaPx * 0.56f + pillGapPx
                        } else {
                            desiredTop
                        }
                        val topPx = positionedTop.coerceIn(minPillTopPx, maxTop).roundToInt()
                        layout(placeable.width, placeable.height) {
                            placeable.placeRelative(0, topPx)
                        }
                    }
                    .graphicsLayer {
                        val a = shown.value
                        alpha = a
                        translationY = if (phase == Phase.Listening) 0f else (1f - a) * settleDropPx
                    }
            ) {
                VoiceNebulaTranscriptPill(
                    state = transcriptState,
                    isDarkTheme = isDarkTheme,
                    onSubmit = { submitPartialTranscript() }
                )
            }
        }
    }

    private companion object {
        const val SETTLE_MS = 380L
        /** Fed audio: how long to wait for the first words, as Google's own voice search waits. */
        const val NO_WORDS_MS = 6_000L
        /** Fed audio: how long the words may sit unchanged before they're taken as said, if the engine hasn't said. */
        const val SETTLED_MS = 1_800L
        const val LONGEST_MS = 20_000L
        const val LOOP_MS = 600_000
        /** What [NebulaPainter] reads from the voice: loudness, low, middle and high sound, and a syllable's start. */
        const val SOUND_VALUES = 5
        val NEBULA = 150.dp
        /** The nebula's center above the bar's top edge: its glow rests on the bar. */
        val ABOVE_BAR = 58.dp
        val DEFAULT_BAR_FROM_BOTTOM = 96.dp
        val SETTLE_DROP = 24.dp
        val TRANSCRIPT_PILL_GAP = 14.dp
        val TRANSCRIPT_PILL_TOP_MARGIN = 12.dp
    }
}

internal const val VOICE_NEBULA_TRANSCRIPT_PILL_TAG = "voice_nebula_transcript_pill"

/** Resolved theme mode and light/dark flag for [VoiceNebulaActivity]. */
internal data class VoiceNebulaThemeSpec(
    val themeMode: ThemeMode,
    val isDark: Boolean
)

/** Resolves the active [ThemeMode] and light/dark state for [VoiceNebulaActivity]. */
internal fun resolveVoiceNebulaTheme(
    themeValue: String?,
    includeHolidayThemes: Boolean,
    systemIsDark: Boolean,
    now: Instant = ThemeMode.holidayNow()
): VoiceNebulaThemeSpec {
    val mode = ThemeMode.resolve(themeValue, includeHolidayThemes, now)
    return VoiceNebulaThemeSpec(themeMode = mode, isDark = mode.isDark(systemIsDark))
}

/** Convenience overload reading [SettingsManager.THEME] and [SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES]. */
internal fun resolveVoiceNebulaTheme(
    prefs: SharedPreferences,
    systemIsDark: Boolean,
    now: Instant = ThemeMode.holidayNow()
): VoiceNebulaThemeSpec {
    val mode = ThemeMode.resolve(prefs, now)
    return VoiceNebulaThemeSpec(themeMode = mode, isDark = mode.isDark(systemIsDark))
}

/** UI state for the floating live-transcript pill rendered above the voice nebula. */
internal data class VoiceNebulaTranscriptState(
    val displayText: String,
    val isPartialTranscript: Boolean,
    val canTapToSubmit: Boolean
)

/** Derives the live-transcript pill state from the recognized [heard] text and active listening flag. */
internal fun voiceNebulaTranscriptState(
    heard: String,
    isListening: Boolean
): VoiceNebulaTranscriptState {
    val trimmed = heard.trim()
    val hasWords = trimmed.isNotEmpty()
    return VoiceNebulaTranscriptState(
        displayText = trimmed,
        isPartialTranscript = hasWords,
        canTapToSubmit = hasWords && isListening
    )
}

/**
 * Floating live-transcript pill anchored above the nebula once partial words are recognized.
 *
 * Intentionally omits `liveRegion` so TalkBack never reads partial speech recognition
 * updates out loud into the active microphone. Tapping the pill submits the recognized
 * words immediately instead of waiting for the silence timeout.
 */
@Composable
internal fun VoiceNebulaTranscriptPill(
    state: VoiceNebulaTranscriptState,
    isDarkTheme: Boolean,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!state.isPartialTranscript) return
    val scheme = MaterialTheme.colorScheme
    val pillShape = RoundedCornerShape(24.dp)
    val containerColor = scheme.surfaceContainerHigh.copy(alpha = if (isDarkTheme) 0.90f else 0.95f)
    val borderColor = scheme.outlineVariant.copy(alpha = if (isDarkTheme) 0.35f else 0.50f)
    val textColor = scheme.onSurface
    val iconTint = scheme.primary

    Surface(
        modifier = modifier.widthIn(max = 312.dp),
        shape = pillShape,
        color = containerColor,
        contentColor = textColor,
        tonalElevation = if (isDarkTheme) 4.dp else 2.dp,
        shadowElevation = if (isDarkTheme) 8.dp else 6.dp,
        border = BorderStroke(1.dp, borderColor)
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 48.dp)
                .testTag(VOICE_NEBULA_TRANSCRIPT_PILL_TAG)
                .then(
                    if (state.canTapToSubmit) {
                        Modifier.bouncyClickable(shape = pillShape, role = Role.Button, onClickLabel = "Search now", onClick = onSubmit)
                    } else {
                        Modifier.clip(pillShape).semantics(mergeDescendants = true) {}
                    }
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Icon(
                imageVector = Symbols.Outlined.Mic,
                contentDescription = null,
                tint = iconTint,
                modifier = Modifier.size(18.dp)
            )
            Text(
                text = state.displayText,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.Medium,
                color = textColor,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false)
            )
            if (state.canTapToSubmit) {
                Icon(
                    imageVector = Symbols.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    tint = scheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/** Seamless zero-animation handoff into the app's own [SearchActivity] overlay with an optional [query]. */
internal fun localSearchOverlayIntent(context: Context, query: String? = null): Intent =
    com.pixel.intelligentsearch.core.security.InternalLaunchToken.stamp(
        Intent(context, SearchActivity::class.java).apply {
            if (!query.isNullOrBlank()) {
                action = Intent.ACTION_SEARCH
                putExtra(SearchManager.QUERY, query)
                putExtra(com.pixel.intelligentsearch.MainActivity.EXTRA_CONFIRMED_QUERY, true)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        }
    )

/**
 * Resolves where a completed Voice Nebula query [words] should open, respecting [SettingsManager.SEARCH_WEB],
 * [SettingsManager.SEARCH_ENGINE], [SettingsManager.CUSTOM_SEARCH_ENGINE_URL], and [NetworkPolicy]:
 * - With Web search off, hands off locally to [SearchActivity] (no external traffic).
 * - Under Tor, routes strictly to Tor Browser's onion search (or its Play Store install page).
 * - Under DuckDuckGo, Bing, or Custom, opens that engine's browsable search URL and never leaks to Google App.
 * - Under Google, uses an external web search target (Google App or browser) without self-looping into this app.
 * - Whenever no external handler exists, falls back cleanly to [SearchActivity] with [Intent.FLAG_ACTIVITY_NO_ANIMATION].
 */
internal fun resolveVoiceSearchTarget(
    context: Context,
    words: String,
    prefs: SharedPreferences = SettingsManager.storedPrefs(context)
): Intent {
    if (!prefs[SettingsManager.SEARCH_WEB]) {
        return localSearchOverlayIntent(context, words)
    }
    val engine = prefs[SettingsManager.SEARCH_ENGINE]
    val customUrl = prefs[SettingsManager.CUSTOM_SEARCH_ENGINE_URL]

    if (NetworkPolicy.isTorEngine(engine)) {
        return torSearchOrInstallIntent(context, words)
    }

    if (engine.equals(NetworkPolicy.CUSTOM_ENGINE, ignoreCase = true)) {
        val uri = CustomSearchUrl.build(customUrl, words) ?: return localSearchOverlayIntent(context, words)
        val view = CustomSearchUrl.browsableViewIntent(uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        val targetPkg = context.packageManager.resolveActivityCompat(view)?.activityInfo?.packageName
        return if (targetPkg != null && targetPkg != context.packageName) view else localSearchOverlayIntent(context, words)
    }

    val isPrivacyEngine = engine.equals("DuckDuckGo", ignoreCase = true) || engine.equals("Bing", ignoreCase = true)
    val openIntent = (webSearchLaunch(context, engine, customUrl, words) as? SafeWebLaunch.Launch.Open)?.intent
    if (openIntent != null) {
        if (isPrivacyEngine) {
            val targetPkg = context.packageManager.resolveActivityCompat(openIntent)?.activityInfo?.packageName
            return if (openIntent.action == Intent.ACTION_VIEW && targetPkg != null && targetPkg != context.packageName) {
                openIntent
            } else {
                localSearchOverlayIntent(context, words)
            }
        }
        webSearchTarget(context, openIntent, words)?.let { return it }
    }

    return localSearchOverlayIntent(context, words)
}
