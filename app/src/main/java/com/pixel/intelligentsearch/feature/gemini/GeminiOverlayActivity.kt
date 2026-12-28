package com.pixel.intelligentsearch.feature.gemini

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.Manifest
import android.animation.ValueAnimator
import android.app.ActivityManager
import android.app.KeyguardManager
import android.app.TaskInfo
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.net.toUri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import androidx.core.graphics.drawable.toDrawable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.pixel.intelligentsearch.core.ai.AiAnswerState
import com.pixel.intelligentsearch.core.ai.AiAnswers
import com.pixel.intelligentsearch.core.ai.AiProvider
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.ui.WindowFramePacing
import com.pixel.intelligentsearch.feature.voice.Dictation
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import javax.inject.Inject

/**
 * Translucent bottom-of-screen Material You Gemini overlay opened by the "Search" widget action icon.
 *
 * - Opens in the compact 5-control pill with a synchronized `1.20s` conformal bezel aurora wave and
 *   orb starlight crown (which fade cleanly to zero once opening finishes), staying in
 *   [GeminiOverlayMode.Pill] until the user interacts (tap orb / swipe up -> `AskBar`, tap `+` ->
 *   `AttachSheet`, tap mic -> hands off to Google's floating Gemini voice overlay via
 *   `SearchManager.launchAssist` with `invocation_type = 1` when no inline AI Answers key is set,
 *   or opens in-overlay `VoiceBar` when inline AI Answers is active, prompt/attachment is staged,
 *   Tor is active, or floating assistant hand-off is unavailable).
 * - Mouth icon (`AskBar` & `VoiceBar`), Pill `[↑]`, `"Share screen with Live"` chip, and `+ → Screen`
 *   tile ALL launch Google's floating Gemini Live hand-off (`SearchManager.launchAssist` via
 *   `GeminiOverlayHandoff.openGeminiLive`) and NEVER open the full-screen Gemini app.
 */
@AndroidEntryPoint
class GeminiOverlayActivity : ComponentActivity() {

    @Inject
    lateinit var aiAnswersLazy: dagger.Lazy<AiAnswers>

    private val mainHandler = Handler(Looper.getMainLooper())
    private val finishDismissRunnable = Runnable { finishQuietly() }
    private var highRefreshActive = false
    private var highRefreshUntilMs = 0L
    private val restoreRefreshRateRunnable = Runnable {
        if (highRefreshActive) {
            highRefreshActive = false
            highRefreshUntilMs = 0L
            WindowFramePacing.restoreDefaultRefreshRate(this)
        }
    }
    private var heldForScreen = false
    private var heldInUseSince = 0L
    private var screenWakeReceiverRegistered = false
    private val screenWakeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            if (!heldForScreen || isFinishing || isDestroyed) {
                unregisterScreenWakeReceiver()
                return
            }
            if (!isScreenLockedOrOff()) {
                unregisterScreenWakeReceiver()
                heldInUseSince = SystemClock.uptimeMillis()
                mainHandler.removeCallbacks(heldOutOfSight)
                mainHandler.postDelayed(heldOutOfSight, HOLD_CHECK_MS)
            }
        }
    }

    private fun registerScreenWakeReceiver(): Boolean {
        if (screenWakeReceiverRegistered) return true
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val registered = runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                screenWakeReceiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED
            )
            screenWakeReceiverRegistered = true
        }.isSuccess
        if (registered && !isScreenLockedOrOff()) {
            unregisterScreenWakeReceiver()
            heldInUseSince = SystemClock.uptimeMillis()
            mainHandler.removeCallbacks(heldOutOfSight)
            mainHandler.postDelayed(heldOutOfSight, HOLD_CHECK_MS)
        }
        return registered
    }

    private fun unregisterScreenWakeReceiver() {
        if (!screenWakeReceiverRegistered) return
        screenWakeReceiverRegistered = false
        runCatching { unregisterReceiver(screenWakeReceiver) }
    }

    private val heldOutOfSight = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !heldForScreen) return
            if (isScreenLockedOrOff()) {
                heldInUseSince = 0L
                if (!registerScreenWakeReceiver()) {
                    mainHandler.postDelayed(this, HOLD_CHECK_MS)
                }
                return
            }
            val now = SystemClock.uptimeMillis()
            if (heldInUseSince == 0L) heldInUseSince = now
            val inUseFor = now - heldInUseSince
            val leftOverlay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
                val visible = runCatching {
                    getSystemService(ActivityManager::class.java)?.appTasks
                        ?.firstOrNull { it.taskInfo?.taskId == taskId }?.taskInfo?.isVisible
                }.getOrNull()
                inUseFor >= HOLD_GRACE_MS && visible == false
            } else {
                inUseFor >= HOLD_GIVE_UP_MS
            }
            if (leftOverlay) {
                heldForScreen = false
                unregisterScreenWakeReceiver()
                finishQuietly()
            } else {
                mainHandler.postDelayed(this, HOLD_CHECK_MS)
            }
        }
    }
    private var lastWaitCheckMs = 0L
    private var waitOutOfSightMs = 0L
    private val pickerWaitWatchdog = object : Runnable {
        override fun run() {
            if (isFinishing || isDestroyed || !awaitingPickerOrPermission) return
            if (leftTaskWhileWaiting()) {
                awaitingPickerOrPermission = false
                leftWhileWaiting = false
                finishQuietly()
                return
            }
            val now = SystemClock.uptimeMillis()
            when (waitedScreenInSight()) {
                true -> waitOutOfSightMs = 0L
                false -> waitOutOfSightMs += (now - lastWaitCheckMs).coerceAtLeast(0L)
                null -> Unit
            }
            lastWaitCheckMs = now
            if (waitOutOfSightMs >= WAIT_GIVE_UP_MS) {
                awaitingPickerOrPermission = false
                leftWhileWaiting = false
                if (isTopOfTask()) finishQuietly() else finish()
            } else {
                val delayMs = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
                    WAIT_CHECK_MS
                } else {
                    (WAIT_GIVE_UP_MS - waitOutOfSightMs).coerceAtLeast(1L)
                }
                mainHandler.postDelayed(this, delayMs)
            }
        }
    }

    private fun boostRefreshRateFor(durationMs: Long) {
        if (isFinishing || isDestroyed || !ValueAnimator.areAnimatorsEnabled()) return
        val targetUntil = SystemClock.uptimeMillis() + durationMs
        if (!highRefreshActive) {
            highRefreshActive = true
            WindowFramePacing.setHighRefreshRateCategory(this)
        }
        if (targetUntil > highRefreshUntilMs) {
            highRefreshUntilMs = targetUntil
            mainHandler.removeCallbacks(restoreRefreshRateRunnable)
            mainHandler.postDelayed(restoreRefreshRateRunnable, durationMs)
        }
    }

    private fun restoreRefreshRateNow() {
        mainHandler.removeCallbacks(restoreRefreshRateRunnable)
        highRefreshActive = false
        highRefreshUntilMs = 0L
        WindowFramePacing.restoreDefaultRefreshRate(this)
    }

    private fun transitionToMode(newMode: GeminiOverlayMode) {
        if (mode != newMode) {
            mode = newMode
            boostRefreshRateFor(MODE_MORPH_BOOST_MS)
        }
    }

    private val haptics by lazy { PixelHapticEngine.get(this) }
    private var dictationInitialized by mutableStateOf(false)
    private val dictation by lazy(LazyThreadSafetyMode.NONE) {
        dictationInitialized = true
        Dictation(this)
    }

    private fun cancelDictationIfInitialized() {
        if (dictationInitialized) dictation.cancel()
    }

    private var themeMode by mutableStateOf(ThemeMode.SYSTEM)
    private var mode by mutableStateOf(GeminiOverlayMode.Pill)
    private var previousMode by mutableStateOf(GeminiOverlayMode.Pill)
    private var promptText by mutableStateOf("")
    private var attachment by mutableStateOf<GeminiAttachment?>(null)
    private var answerState by mutableStateOf<AiAnswerState?>(null)
    private var statusMessage by mutableStateOf<String?>(null)
    private var closing by mutableStateOf(false)
    private var handedOff by mutableStateOf(false)
    private var isAskBarExpanded by mutableStateOf(false)
    private var autoFocusAskBar by mutableStateOf(false)
    private var floatingLiveAvailable by mutableStateOf(true)
    private var rippleTrigger by mutableIntStateOf(1)
    private var awaitingPickerOrPermission = false
    private var leftWhileWaiting = false
    private var submittingAttachment = false
    private var attachmentSubmitJob: Job? = null
    private var reopening = false
    private var answerJob: Job? = null
    private var attachmentJob: Job? = null
    private var floatingLiveCheckJob: Job? = null

    private fun refreshFloatingLiveAvailable() {
        if (isRobolectricTest) {
            floatingLiveAvailable = GeminiOverlayHandoff.canLaunchFloatingLive(this)
            return
        }
        floatingLiveCheckJob?.cancel()
        floatingLiveCheckJob = lifecycleScope.launch {
            val available = withContext(Dispatchers.IO) {
                GeminiOverlayHandoff.canLaunchFloatingLive(applicationContext)
            }
            if (!isDestroyed && !isFinishing) {
                floatingLiveAvailable = available
            }
        }
    }

    private var micRationaleBefore: Boolean = false

    private val requestMicPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        mainHandler.removeCallbacks(pickerWaitWatchdog)
        awaitingPickerOrPermission = false
        leftWhileWaiting = false
        if (granted) {
            com.pixel.intelligentsearch.feature.settings.forgetDecline(this, Manifest.permission.RECORD_AUDIO)
            startListening()
        } else {
            autoFocusAskBar = false
            hideKeyboard()
            val permanentlyDenied = com.pixel.intelligentsearch.feature.settings.declinedForGood(
                this,
                Manifest.permission.RECORD_AUDIO,
                micRationaleBefore
            )
            statusMessage = if (permanentlyDenied) {
                "Allow microphone access in Settings to speak to Gemini."
            } else {
                "Allow microphone access to speak to Gemini."
            }
            transitionToMode(GeminiOverlayMode.VoiceBar)
            if (permanentlyDenied) {
                val appSettings = Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", packageName, null)
                )
                com.pixel.intelligentsearch.core.system.openSettingsPageToGrant(this, appSettings)
            }
        }
    }

    private val pickVisualMedia = registerForActivityResult(
        ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        mainHandler.removeCallbacks(pickerWaitWatchdog)
        awaitingPickerOrPermission = false
        leftWhileWaiting = false
        if (uri != null) stageAttachment(uri) else closeAttachSheet()
    }

    private val pickDocument = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        mainHandler.removeCallbacks(pickerWaitWatchdog)
        awaitingPickerOrPermission = false
        leftWhileWaiting = false
        if (uri != null) stageAttachment(uri) else closeAttachSheet()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        splashScreen.setOnExitAnimationListener { it.remove() }
        window.setBackgroundDrawable(android.graphics.Color.TRANSPARENT.toDrawable())
        window.setDimAmount(0f)
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.setWindowAnimations(0)
        window.decorView.elevation = 0f

        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
        window.isNavigationBarContrastEnforced = false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            window.isStatusBarContrastEnforced = false
        }
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !isRobolectricTest) {
            lifecycleScope.launch(Dispatchers.Default) {
                GeminiShaderCache.prewarm()
            }
        }
        boostRefreshRateFor(OPENING_ANIMATION_BOOST_MS)
        applyZeroTransitions()
        themeMode = ThemeMode.resolve(SettingsManager.storedPrefs(this))
        refreshFloatingLiveAvailable()

        if (savedInstanceState != null) {
            promptText = savedInstanceState.getString(STATE_PROMPT_TEXT).orEmpty()
            isAskBarExpanded = savedInstanceState.getBoolean(STATE_ASK_BAR_EXPANDED, false)
            savedInstanceState.getString(STATE_PREVIOUS_MODE)?.let { name ->
                runCatching { GeminiOverlayMode.valueOf(name) }.getOrNull()?.let { previousMode = it }
            }
            savedInstanceState.getString(STATE_MODE)?.let { name ->
                runCatching { GeminiOverlayMode.valueOf(name) }.getOrNull()?.let { mode = it }
            }
            val savedUri = savedInstanceState.getString(STATE_ATTACHMENT_URI)
            val savedLabel = savedInstanceState.getString(STATE_ATTACHMENT_LABEL)
            if (!savedUri.isNullOrBlank() && !savedLabel.isNullOrBlank()) {
                attachment = GeminiAttachment(
                    uri = savedUri.toUri(),
                    label = savedLabel,
                    mimeType = savedInstanceState.getString(STATE_ATTACHMENT_MIME)
                )
            }
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (closing || handedOff || isFinishing) return
                when (mode) {
                    GeminiOverlayMode.AttachSheet -> {
                        haptics.performPredictiveBackHaptic(window.decorView)
                        closeAttachSheet()
                    }
                    GeminiOverlayMode.VoiceBar -> {
                        if (dictationInitialized && dictation.phase.value != Dictation.Phase.Idle) {
                            haptics.performPredictiveBackHaptic(window.decorView)
                            dictation.cancel()
                            statusMessage = null
                            isAskBarExpanded = false
                            autoFocusAskBar = false
                            transitionToMode(GeminiOverlayMode.AskBar)
                        } else {
                            dismissSmoothly(playHaptic = true)
                        }
                    }
                    GeminiOverlayMode.AskBar -> {
                        if (isAskBarExpanded && promptText.isEmpty() && answerState == null && attachment == null && statusMessage.isNullOrBlank()) {
                            haptics.performPredictiveBackHaptic(window.decorView)
                            isAskBarExpanded = false
                            autoFocusAskBar = false
                            boostRefreshRateFor(MODE_MORPH_BOOST_MS)
                        } else {
                            dismissSmoothly(playHaptic = true)
                        }
                    }
                    GeminiOverlayMode.Pill -> dismissSmoothly(playHaptic = true)
                }
            }
        })

        setContent {
            val activeThemeMode = themeMode
            val darkTheme = activeThemeMode.isDark(isSystemInDarkTheme())

            LaunchedEffect(darkTheme) {
                WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = !darkTheme
            }

            // Watchdog for stalled Starting phase + speech-active-aware auto-submit & polite no-speech timeout.
            // Observed via snapshotFlow so dictation phase/transcript/speech-activity updates never recompose root.
            LaunchedEffect(Unit) {
                snapshotFlow {
                    val currentMode = mode
                    if (currentMode != GeminiOverlayMode.VoiceBar) {
                        VoiceWatchdogSnapshot(currentMode, Dictation.Phase.Idle, "", false)
                    } else {
                        val initialized = dictationInitialized
                        VoiceWatchdogSnapshot(
                            mode = currentMode,
                            phase = if (initialized) dictation.phase.value else Dictation.Phase.Idle,
                            liveTranscript = if (initialized) dictation.liveTranscript.value else "",
                            speechActive = if (initialized) dictation.isSpeechActive.value else false
                        )
                    }
                }.collectLatest { state ->
                    if (state.mode != GeminiOverlayMode.VoiceBar) return@collectLatest
                    when (state.phase) {
                        Dictation.Phase.Starting -> {
                            delay(VOICE_START_TIMEOUT_MS)
                            if (mode == GeminiOverlayMode.VoiceBar && dictation.phase.value == Dictation.Phase.Starting) {
                                dictation.cancel()
                                statusMessage = "Voice couldn't connect. Tap to try again."
                            }
                        }
                        Dictation.Phase.Listening -> {
                            if (state.liveTranscript.isNotBlank()) {
                                delay(if (state.speechActive) VOICE_AUTO_SUBMIT_MS else VOICE_END_OF_SPEECH_SUBMIT_MS)
                                haptics.performPredictiveBackHaptic(window.decorView)
                                dictation.finish()
                            } else if (state.speechActive) {
                                delay(VOICE_SPEECH_GRACE_MS)
                                if (dictation.liveTranscript.value.isBlank()) {
                                    dictation.cancel()
                                    statusMessage = "Didn't catch that. Tap to try again."
                                }
                            } else {
                                delay(VOICE_NO_SPEECH_MS)
                                if (dictation.liveTranscript.value.isBlank() && !dictation.isSpeechActive.value) {
                                    dictation.cancel()
                                    statusMessage = "Didn't catch that. Tap to try again."
                                }
                            }
                        }
                        else -> Unit
                    }
                }
            }

            IntelligentSearchTheme(darkTheme = darkTheme, themeMode = activeThemeMode) {
                com.pixel.intelligentsearch.core.ui.ProvideFoldablePosture {
                GeminiOverlayScreen(
                    modeProvider = { mode },
                    baseModeProvider = { if (mode == GeminiOverlayMode.AttachSheet) previousMode else mode },
                    isListeningProvider = { dictationInitialized && dictation.phase.value != Dictation.Phase.Idle },
                    isSpeechActiveProvider = { dictationInitialized && dictation.isSpeechActive.value },
                    voiceLevel = { if (dictationInitialized) dictation.speechLevel.floatValue else 0f },
                    liveTranscriptProvider = { if (dictationInitialized) dictation.liveTranscript.value else "" },
                    promptTextProvider = { promptText },
                    attachmentProvider = { attachment },
                    answerStateProvider = { answerState },
                    statusMessageProvider = { statusMessage },
                    closingProvider = { closing },
                    rippleTriggerProvider = { rippleTrigger },
                    isAskBarExpandedProvider = { isAskBarExpanded },
                    autoFocusAskBarProvider = { autoFocusAskBar },
                    onExpandAskBar = {
                        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return@GeminiOverlayScreen
                        isAskBarExpanded = true
                        autoFocusAskBar = true
                        boostRefreshRateFor(MODE_MORPH_BOOST_MS)
                        mode = GeminiOverlayMode.AskBar
                    },
                    onImeDismissedEmpty = {
                        if (mode == GeminiOverlayMode.AskBar && isAskBarExpanded) {
                            isAskBarExpanded = false
                            autoFocusAskBar = false
                            boostRefreshRateFor(MODE_MORPH_BOOST_MS)
                        }
                    },
                    onPromptChange = {
                        promptText = it.take(AiAnswers.MAX_QUESTION_LENGTH)
                        statusMessage = null
                    },
                    onSubmitPrompt = ::submitPrompt,
                    onOpenAskBar = {
                        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return@GeminiOverlayScreen
                        cancelDictationIfInitialized()
                        statusMessage = null
                        isAskBarExpanded = true
                        autoFocusAskBar = true
                        boostRefreshRateFor(MODE_MORPH_BOOST_MS)
                        mode = GeminiOverlayMode.AskBar
                    },
                    onOpenAttachSheet = ::openAttachSheet,
                    onCloseAttachSheet = ::closeAttachSheet,
                    onToggleMic = ::toggleMic,
                    onPickPhoto = ::launchPhotoPicker,
                    onOpenCamera = {
                        handOffAndClose("Couldn't open camera.") {
                            GeminiOverlayHandoff.openCameraOrLens(this)
                        }
                    },
                    onPickFile = ::launchFilePicker,
                    onOpenDrive = {
                        handOffAndClose("Couldn't open Google Drive.") {
                            GeminiOverlayHandoff.openDrive(this)
                        }
                    },
                    onOpenMap = {
                        handOffAndClose("Couldn't open Google Maps.") {
                            GeminiOverlayHandoff.openMaps(this)
                        }
                    },
                    onSelectTool = { prefix ->
                        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return@GeminiOverlayScreen
                        answerJob?.cancel()
                        answerState = null
                        promptText = GeminiOverlayHandoff.applyToolPrefix(promptText, prefix)
                            .take(AiAnswers.MAX_QUESTION_LENGTH)
                        statusMessage = null
                        isAskBarExpanded = true
                        autoFocusAskBar = true
                        boostRefreshRateFor(MODE_MORPH_BOOST_MS)
                        mode = GeminiOverlayMode.AskBar
                    },
                    onClearAttachment = {
                        attachmentJob?.cancel()
                        attachmentSubmitJob?.cancel()
                        attachmentSubmitJob = null
                        submittingAttachment = false
                        attachment = null
                    },
                    onShareScreen = ::handOffGeminiLive,
                    onOpenGeminiLive = ::handOffGeminiLive,
                    onCopyAnswer = ::copyToClipboard,
                    onContinueInGemini = { question ->
                        val activeProvider = answerState?.provider ?: AiProvider.GEMINI
                        handOffAndClose("Couldn't open ${activeProvider.displayName}.") {
                            GeminiOverlayHandoff.openProviderText(this, activeProvider, question)
                        }
                    },
                    onDismiss = { dismissSmoothly(playHaptic = false) },
                    onOpeningSqueeze = { haptics.performGeminiSqueeze() },
                    floatingLiveAvailableProvider = { floatingLiveAvailable }
                )
                }
            }
        }
        if (savedInstanceState == null) {
            maybeStartVoiceFromIntent(intent)
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (promptText.isNotEmpty()) outState.putString(STATE_PROMPT_TEXT, promptText)
        outState.putString(STATE_MODE, mode.name)
        outState.putString(STATE_PREVIOUS_MODE, previousMode.name)
        if (isAskBarExpanded) outState.putBoolean(STATE_ASK_BAR_EXPANDED, true)
        attachment?.let { staged ->
            outState.putString(STATE_ATTACHMENT_URI, staged.uri.toString())
            outState.putString(STATE_ATTACHMENT_LABEL, staged.label)
            staged.mimeType?.let { outState.putString(STATE_ATTACHMENT_MIME, it) }
        }
    }

    override fun onStart() {
        super.onStart()
        heldForScreen = false
        unregisterScreenWakeReceiver()
        mainHandler.removeCallbacks(heldOutOfSight)
        mainHandler.removeCallbacks(pickerWaitWatchdog)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (isFinishing) {
            reopenFresh(intent)
            return
        }
        setIntent(intent)
        applyZeroTransitions()
        heldForScreen = false
        unregisterScreenWakeReceiver()
        mainHandler.removeCallbacks(heldOutOfSight)
        mainHandler.removeCallbacks(pickerWaitWatchdog)
        mainHandler.removeCallbacks(finishDismissRunnable)
        boostRefreshRateFor(OPENING_ANIMATION_BOOST_MS)
        answerJob?.cancel()
        attachmentJob?.cancel()
        attachmentSubmitJob?.cancel()
        attachmentSubmitJob = null
        submittingAttachment = false
        cancelDictationIfInitialized()
        themeMode = ThemeMode.resolve(SettingsManager.storedPrefs(this))
        refreshFloatingLiveAvailable()
        closing = false
        handedOff = false
        isAskBarExpanded = false
        autoFocusAskBar = false
        awaitingPickerOrPermission = false
        leftWhileWaiting = false
        promptText = ""
        attachment = null
        answerState = null
        statusMessage = null
        previousMode = GeminiOverlayMode.Pill
        mode = GeminiOverlayMode.Pill
        window.decorView.alpha = 1f
        rippleTrigger++
        maybeStartVoiceFromIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        refreshFloatingLiveAvailable()
        if (handedOff) {
            finishQuietly()
            return
        }
        if (!closing) {
            window.decorView.alpha = 1f
        }
        if (leftWhileWaiting) {
            leftWhileWaiting = false
            awaitingPickerOrPermission = false
            if (mode == GeminiOverlayMode.AttachSheet && attachment == null && promptText.isEmpty() && answerState == null) {
                closeAttachSheet()
            }
        } else {
            awaitingPickerOrPermission = false
        }
    }

    override fun onPause() {
        super.onPause()
        // Intentionally do NOT cancel dictation or restore refresh rate here: Pixel Launcher widget taps
        // immediately launch transient Theme.NoDisplay LaunchAnimationSink, triggering a brief onPause()
        // without onStop(). Both dictation cancellation and refresh-rate restore are handled in onStop()/onDestroy().
    }

    override fun onStop() {
        super.onStop()
        restoreRefreshRateNow()
        if (!handedOff && !closing) {
            window.decorView.alpha = 1f
        }
        if (awaitingPickerOrPermission) {
            leftWhileWaiting = true
            if (!isChangingConfigurations && !isFinishing) {
                mainHandler.removeCallbacks(pickerWaitWatchdog)
                lastWaitCheckMs = SystemClock.uptimeMillis()
                waitOutOfSightMs = 0L
                val initialDelay = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2) {
                    WAIT_CHECK_MS
                } else {
                    WAIT_GIVE_UP_MS
                }
                mainHandler.postDelayed(pickerWaitWatchdog, initialDelay)
            }
            return
        }
        if (isChangingConfigurations || isFinishing) return
        val screenLocked = isScreenLockedOrOff()
        if (handedOff || closing || !screenLocked) {
            cancelDictationIfInitialized()
            answerJob?.cancel()
            attachmentJob?.cancel()
            attachmentSubmitJob?.cancel()
            attachmentSubmitJob = null
            submittingAttachment = false
            finishQuietly()
        } else {
            // Cancel in-flight background work immediately when the screen turns off or locks.
            cancelDictationIfInitialized()
            answerJob?.cancel()
            // Nothing more arrives for a stopped answer: keep what came as cut short, or leave the prompt ready to send.
            when (val stopped = answerState) {
                is AiAnswerState.Asking -> answerState = null
                is AiAnswerState.Answer -> if (!stopped.done) answerState = stopped.copy(done = true, truncated = true)
                else -> Unit
            }
            attachmentJob?.cancel()
            attachmentSubmitJob?.cancel()
            attachmentSubmitJob = null
            submittingAttachment = false
            if (promptText.isEmpty() && answerState == null && attachment == null) {
                finishQuietly()
            } else {
                heldForScreen = true
                heldInUseSince = 0L
                mainHandler.removeCallbacks(heldOutOfSight)
                if (!isScreenLockedOrOff() || !registerScreenWakeReceiver()) {
                    mainHandler.postDelayed(heldOutOfSight, HOLD_CHECK_MS)
                }
            }
        }
    }

    override fun onDestroy() {
        heldForScreen = false
        unregisterScreenWakeReceiver()
        submittingAttachment = false
        attachmentSubmitJob?.cancel()
        attachmentSubmitJob = null
        restoreRefreshRateNow()
        answerJob?.cancel()
        attachmentJob?.cancel()
        cancelDictationIfInitialized()
        mainHandler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun openAttachSheet() {
        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return
        autoFocusAskBar = false
        if (mode != GeminiOverlayMode.AttachSheet) {
            if (mode == GeminiOverlayMode.VoiceBar) {
                cancelDictationIfInitialized()
                isAskBarExpanded = false
                previousMode = GeminiOverlayMode.AskBar
            } else {
                previousMode = mode
            }
            transitionToMode(GeminiOverlayMode.AttachSheet)
        }
    }

    private fun closeAttachSheet() {
        if (closing || handedOff || isFinishing) return
        if (mode == GeminiOverlayMode.AttachSheet) {
            autoFocusAskBar = false
            val targetMode = if (previousMode == GeminiOverlayMode.VoiceBar) GeminiOverlayMode.AskBar else previousMode
            if (targetMode == GeminiOverlayMode.AskBar &&
                promptText.isEmpty() &&
                attachment == null &&
                answerState == null &&
                statusMessage.isNullOrBlank()
            ) {
                isAskBarExpanded = false
            }
            transitionToMode(targetMode)
        }
    }

    private fun toggleMic() {
        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return
        statusMessage = null
        val currentPhase = if (dictationInitialized) dictation.phase.value else Dictation.Phase.Idle
        if (currentPhase != Dictation.Phase.Idle) {
            when {
                currentPhase == Dictation.Phase.Finishing && dictation.liveTranscript.value.isNotBlank() -> {
                    dictation.deliverImmediately()
                }
                dictation.liveTranscript.value.isBlank() ||
                    currentPhase == Dictation.Phase.Starting ||
                    currentPhase == Dictation.Phase.Finishing -> {
                    dictation.cancel()
                    isAskBarExpanded = false
                    autoFocusAskBar = false
                    transitionToMode(GeminiOverlayMode.AskBar)
                }
                else -> dictation.finish()
            }
            return
        }
        if (shouldHandOffToFloatingGeminiVoice() && handOffGeminiVoice()) {
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            hideKeyboard()
            startListening()
        } else {
            hideKeyboard()
            micRationaleBefore = shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            awaitingPickerOrPermission = true
            runCatching { requestMicPermission.launch(Manifest.permission.RECORD_AUDIO) }
                .onFailure {
                    awaitingPickerOrPermission = false
                    autoFocusAskBar = false
                    hideKeyboard()
                    statusMessage = "Allow microphone access in Settings to speak to Gemini."
                    transitionToMode(GeminiOverlayMode.VoiceBar)
                }
        }
    }

    /**
     * When no inline AI Answers API key is active, no prompt or attachment is staged in our overlay,
     * Tor isn't selected, and Google holds `ROLE_ASSISTANT`, handing straight off to Google's floating
     * Gemini voice overlay (`invocation_type = 1`) lets Gemini listen and execute the spoken query
     * directly over the screen rather than dropping an unsubmitted draft into the full-screen Gemini app.
     */
    private fun shouldHandOffToFloatingGeminiVoice(): Boolean {
        if (promptText.isNotBlank() || attachment != null || answerState != null) return false
        val prefs = SettingsManager.storedPrefs(this)
        if (NetworkPolicy.torSelected(prefs)) return false
        if (NetworkPolicy.aiBlock(prefs) == null && aiAnswersLazy.get().let { it.unavailableReason(it.provider) } == null) {
            return false
        }
        return GeminiOverlayHandoff.canLaunchFloatingVoice(this)
    }

    private fun handOffGeminiVoice(): Boolean {
        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return false
        handedOff = true
        mainHandler.removeCallbacks(finishDismissRunnable)
        hideKeyboard()
        cancelDictationIfInitialized()
        answerJob?.cancel()
        attachmentJob?.cancel()
        window.decorView.alpha = 0f
        if (!GeminiOverlayHandoff.openGeminiVoice(this)) {
            handedOff = false
            window.decorView.alpha = 1f
            return false
        }
        finishQuietly()
        return true
    }

    private fun startListening() {
        if (closing || handedOff || isFinishing) return
        autoFocusAskBar = false
        hideKeyboard()
        statusMessage = null
        if (answerState != null && !GeminiOverlayHandoff.requiresGeminiApp(promptText)) {
            answerJob?.cancel()
            answerState = null
            promptText = ""
        }
        transitionToMode(GeminiOverlayMode.VoiceBar)
        dictation.start(
            onFinished = { words ->
                if (words.isNotBlank()) {
                    promptText = GeminiOverlayHandoff.mergeVoiceTranscript(promptText, words)
                        .take(AiAnswers.MAX_QUESTION_LENGTH)
                    submitPrompt()
                } else {
                    isAskBarExpanded = false
                    autoFocusAskBar = false
                    transitionToMode(GeminiOverlayMode.AskBar)
                }
            },
            onProblem = { problem ->
                statusMessage = problem
            }
        )
    }

    private fun launchPhotoPicker() {
        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return
        if (showTorBlockedStatus()) return
        awaitingPickerOrPermission = true
        val launched = runCatching {
            pickVisualMedia.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo))
        }.isSuccess || runCatching {
            pickDocument.launch(arrayOf("image/*", "video/*"))
        }.isSuccess
        if (!launched) {
            awaitingPickerOrPermission = false
            statusMessage = "No photo picker available on this device."
            isAskBarExpanded = true
            mode = GeminiOverlayMode.AskBar
        }
    }

    private fun launchFilePicker() {
        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return
        if (showTorBlockedStatus()) return
        awaitingPickerOrPermission = true
        runCatching { pickDocument.launch(arrayOf("*/*")) }
            .onFailure {
                awaitingPickerOrPermission = false
                statusMessage = "No file picker available on this device."
                isAskBarExpanded = true
                mode = GeminiOverlayMode.AskBar
            }
    }

    internal fun stageAttachment(uri: Uri) {
        answerJob?.cancel()
        answerState = null
        attachmentJob?.cancel()
        attachmentSubmitJob?.cancel()
        attachmentSubmitJob = null
        submittingAttachment = false
        val initialMime = if (isRobolectricTest) {
            runCatching { contentResolver.getType(uri) }.getOrNull()?.takeIf { it.isNotBlank() }
        } else {
            // Avoid synchronous ContentProvider Binder IPC on Main; infer from URI path if possible and resolve on IO.
            uri.lastPathSegment?.substringAfterLast('.', "")
                ?.takeIf { it.isNotBlank() }
                ?.lowercase(Locale.ROOT)
                ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
        }
        val initialLabel = when {
            initialMime?.startsWith("image/") == true -> "Photo"
            initialMime?.startsWith("video/") == true -> "Video"
            else -> "File"
        }
        attachment = GeminiAttachment(uri = uri, label = initialLabel, mimeType = initialMime)
        isAskBarExpanded = true
        autoFocusAskBar = true
        mode = GeminiOverlayMode.AskBar
        statusMessage = null
        attachmentJob = lifecycleScope.launch {
            val (label, mime) = withContext(Dispatchers.IO) {
                val displayName = resolveDisplayName(uri)
                val resolvedMime = runCatching { contentResolver.getType(uri) }.getOrNull()?.takeIf { it.isNotBlank() }
                    ?: initialMime
                    ?: displayName?.substringAfterLast('.', "")
                        ?.takeIf { it.isNotBlank() }
                        ?.lowercase(Locale.ROOT)
                        ?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) }
                val fallbackLabel = when {
                    resolvedMime?.startsWith("image/") == true -> "Photo"
                    resolvedMime?.startsWith("video/") == true -> "Video"
                    else -> "File"
                }
                (displayName ?: fallbackLabel) to resolvedMime
            }
            if (attachment?.uri == uri && !closing && !handedOff && !isFinishing) {
                attachment = GeminiAttachment(uri = uri, label = label, mimeType = mime)
            }
        }
    }

    private fun resolveDisplayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
        }
    }.getOrNull()

    internal fun submitPrompt() {
        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return
        val prefs = SettingsManager.storedPrefs(this)
        val torSelected = NetworkPolicy.torSelected(prefs)
        val text = promptText.trim()
        val staged = attachment
        if (staged != null) {
            if (torSelected) {
                showTorBlockedStatus()
                return
            }
            val pendingJob = attachmentJob
            if (staged.mimeType.isNullOrBlank() && pendingJob != null && pendingJob.isActive) {
                if (submittingAttachment) return
                submittingAttachment = true
                val submitJob = lifecycleScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                    val self = coroutineContext[Job]
                    try {
                        withTimeoutOrNull(ATTACHMENT_MIME_AWAIT_MS) {
                            pendingJob.join()
                        }
                        if (closing || handedOff || isFinishing || attachment?.uri != staged.uri) return@launch
                        val resolved = attachment ?: return@launch
                        val resolvedMime = resolved.mimeType
                            ?: withContext(Dispatchers.IO) {
                                runCatching { contentResolver.getType(resolved.uri) }.getOrNull()?.takeIf { it.isNotBlank() }
                            }
                        if (closing || handedOff || isFinishing || attachment?.uri != staged.uri) return@launch
                        handOffAndClose("Couldn't share attachment with Gemini.") {
                            GeminiOverlayHandoff.openAttachment(this@GeminiOverlayActivity, resolved.uri, resolvedMime, text)
                        }
                    } finally {
                        if (attachmentSubmitJob === self) {
                            attachmentSubmitJob = null
                            submittingAttachment = false
                        }
                    }
                }
                attachmentSubmitJob = submitJob
                submitJob.start()
                return
            }
            val directMime = staged.mimeType
            if (directMime == null && !isRobolectricTest) {
                if (submittingAttachment) return
                submittingAttachment = true
                val submitJob = lifecycleScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                    val self = coroutineContext[Job]
                    try {
                        val resolvedMime = withContext(Dispatchers.IO) {
                            runCatching { contentResolver.getType(staged.uri) }.getOrNull()?.takeIf { it.isNotBlank() }
                        }
                        if (closing || handedOff || isFinishing || attachment?.uri != staged.uri) return@launch
                        handOffAndClose("Couldn't share attachment with Gemini.") {
                            GeminiOverlayHandoff.openAttachment(this@GeminiOverlayActivity, staged.uri, resolvedMime, text)
                        }
                    } finally {
                        if (attachmentSubmitJob === self) {
                            attachmentSubmitJob = null
                            submittingAttachment = false
                        }
                    }
                }
                attachmentSubmitJob = submitJob
                submitJob.start()
                return
            }
            val resolvedMime = directMime
                ?: runCatching { contentResolver.getType(staged.uri) }.getOrNull()?.takeIf { it.isNotBlank() }
            handOffAndClose("Couldn't share attachment with Gemini.") {
                GeminiOverlayHandoff.openAttachment(this, staged.uri, resolvedMime, text)
            }
            return
        }
        if (text.isEmpty()) {
            handOffGeminiLive()
            return
        }
        if (torSelected) {
            handOffAndClose("Couldn't open Gemini in Tor Browser.") {
                GeminiOverlayHandoff.openText(this, text)
            }
            return
        }

        val candidate = if (AiAnswers.questionIn(text) != null) text else "ask $text"
        val aiAnswers = if (!GeminiOverlayHandoff.requiresGeminiApp(text) && NetworkPolicy.aiBlock(prefs) == null) {
            aiAnswersLazy.get()
        } else {
            null
        }
        if (aiAnswers != null && shouldStreamInlineAnswer(text, prefs, aiAnswers)) {
            isAskBarExpanded = true
            autoFocusAskBar = false
            mode = GeminiOverlayMode.AskBar
            hideKeyboard()
            answerJob?.cancel()
            answerJob = lifecycleScope.launch {
                aiAnswers.ask(candidate, providerOverride = aiAnswers.provider).collect { state -> answerState = state }
            }
        } else {
            handOffAndClose("Couldn't open Gemini.") {
                GeminiOverlayHandoff.openText(this, text)
            }
        }
    }

    private fun showTorBlockedStatus(): Boolean {
        if (!NetworkPolicy.torSelected(SettingsManager.storedPrefs(this))) {
            return false
        }
        isAskBarExpanded = true
        autoFocusAskBar = false
        mode = GeminiOverlayMode.AskBar
        hideKeyboard()
        statusMessage = NetworkPolicy.blockSubtitle(NetworkPolicy.Block.TOR)
        return true
    }

    /**
     * Launches Google's floating Gemini Live hand-off via `SearchManager.launchAssist`
     * (`invocation_type = 6`) when available, or gracefully falls back via
     * [GeminiOverlayHandoff.openGeminiLiveOrFallback] / in-overlay VoiceBar when Intelligent Search
     * holds `ROLE_ASSISTANT`, no assistant is configured, or `launchAssist` is unavailable.
     */
    private fun handOffGeminiLive() {
        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return
        if (showTorBlockedStatus()) return
        if (!GeminiOverlayHandoff.canLaunchFloatingLive(this)) {
            handOffGeminiLiveFallback()
            return
        }
        handedOff = true
        mainHandler.removeCallbacks(finishDismissRunnable)
        hideKeyboard()
        cancelDictationIfInitialized()
        answerJob?.cancel()
        attachmentJob?.cancel()
        window.decorView.alpha = 0f
        if (!GeminiOverlayHandoff.openGeminiLive(this)) {
            if (!GeminiOverlayHandoff.openGeminiLiveOrFallback(this)) {
                handedOff = false
                window.decorView.alpha = 1f
                toggleMic()
                return
            }
        }
        finishQuietly()
    }

    private fun handOffGeminiLiveFallback() {
        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return
        if (showTorBlockedStatus()) return
        handedOff = true
        mainHandler.removeCallbacks(finishDismissRunnable)
        hideKeyboard()
        cancelDictationIfInitialized()
        answerJob?.cancel()
        attachmentJob?.cancel()
        window.decorView.alpha = 0f
        if (GeminiOverlayHandoff.openGeminiLiveOrFallback(this)) {
            finishQuietly()
            return
        }
        handedOff = false
        window.decorView.alpha = 1f
        toggleMic()
    }

    private fun handOffAndClose(failureToast: String, action: () -> Boolean) {
        if (closing || handedOff || isFinishing || awaitingPickerOrPermission) return
        handedOff = true
        mainHandler.removeCallbacks(finishDismissRunnable)
        hideKeyboard()
        cancelDictationIfInitialized()
        answerJob?.cancel()
        attachmentJob?.cancel()
        window.decorView.alpha = 0f
        if (!action()) {
            Toast.makeText(applicationContext, failureToast, Toast.LENGTH_SHORT).show()
        }
        finishQuietly()
    }

    internal fun copyToClipboard(text: String) {
        val clipboard = getSystemService(ClipboardManager::class.java)
        val label = "${answerState?.provider?.displayName ?: "Gemini"} answer"
        clipboard?.setPrimaryClip(ClipData.newPlainText(label, text))
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            Toast.makeText(applicationContext, "Copied to clipboard.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun maybeStartVoiceFromIntent(launchIntent: Intent?) {
        if (launchIntent?.getBooleanExtra(EXTRA_START_VOICE, false) != true) return
        launchIntent.removeExtra(EXTRA_START_VOICE)
        if (!isScreenLockedOrOff()) {
            toggleMic()
        }
    }

    private fun dismissSmoothly(playHaptic: Boolean = false) {
        if (closing || handedOff) return
        closing = true
        hideKeyboard()
        if (playHaptic) haptics.performPredictiveBackCancelHaptic(window.decorView)
        cancelDictationIfInitialized()
        answerJob?.cancel()
        attachmentJob?.cancel()
        attachmentSubmitJob?.cancel()
        attachmentSubmitJob = null
        submittingAttachment = false
        mainHandler.removeCallbacks(finishDismissRunnable)
        if (!ValueAnimator.areAnimatorsEnabled()) {
            finishQuietly()
        } else {
            boostRefreshRateFor(DISMISS_MS + 60L)
            mainHandler.postDelayed(finishDismissRunnable, DISMISS_MS)
        }
    }

    private fun hideKeyboard() {
        runCatching {
            WindowCompat.getInsetsController(window, window.decorView).hide(WindowInsetsCompat.Type.ime())
        }
    }

    private fun reopenFresh(intent: Intent) {
        if (reopening) return
        reopening = true
        val fresh = Intent(intent)
            .setClass(this, this::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        runCatching { startActivity(fresh) }
    }

    private fun ownTaskWhileInUse(): TaskInfo? = runCatching {
        if (isScreenLockedOrOff()) return null
        getSystemService(ActivityManager::class.java)?.appTasks
            ?.firstOrNull { it.taskInfo?.taskId == taskId }?.taskInfo
    }.getOrNull()

    private fun leftTaskWhileWaiting(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) return false
        val task = ownTaskWhileInUse() ?: return false
        return !task.isVisible && task.topActivity != componentName
    }

    private fun waitedScreenInSight(): Boolean? {
        if (isScreenLockedOrOff()) return null
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) return false
        return ownTaskWhileInUse()?.isVisible == true
    }

    private fun isTopOfTask(): Boolean = runCatching {
        val top = getSystemService(ActivityManager::class.java)?.appTasks
            ?.firstOrNull { it.taskInfo?.taskId == taskId }?.taskInfo?.topActivity
        top == null || top == componentName
    }.getOrDefault(true)

    private fun isScreenLockedOrOff(): Boolean = runCatching {
        val power = getSystemService(PowerManager::class.java)
        val keyguard = getSystemService(KeyguardManager::class.java)
        power?.isInteractive == false || keyguard?.isKeyguardLocked == true
    }.getOrDefault(false)

    private fun finishQuietly() {
        unregisterScreenWakeReceiver()
        if (isFinishing) return
        finishAndRemoveTask()
        applyZeroTransitions()
    }

    private fun applyZeroTransitions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private data class VoiceWatchdogSnapshot(
        val mode: GeminiOverlayMode,
        val phase: Dictation.Phase,
        val liveTranscript: String,
        val speechActive: Boolean
    )

    internal companion object {
        const val EXTRA_START_VOICE = "com.pixel.intelligentsearch.extra.GEMINI_START_VOICE"
        private const val STATE_PROMPT_TEXT = "gemini_prompt_text"
        private const val STATE_MODE = "gemini_mode"
        private const val STATE_PREVIOUS_MODE = "gemini_previous_mode"
        private const val STATE_ASK_BAR_EXPANDED = "gemini_ask_bar_expanded"
        private const val STATE_ATTACHMENT_URI = "gemini_attachment_uri"
        private const val STATE_ATTACHMENT_LABEL = "gemini_attachment_label"
        private const val STATE_ATTACHMENT_MIME = "gemini_attachment_mime"
        const val DISMISS_MS = 210L
        const val OPENING_ANIMATION_BOOST_MS = 1_320L
        const val MODE_MORPH_BOOST_MS = 380L
        const val HOLD_CHECK_MS = 500L
        const val HOLD_GRACE_MS = 1_000L
        const val HOLD_GIVE_UP_MS = 3_000L
        const val WAIT_CHECK_MS = 1_000L
        const val WAIT_GIVE_UP_MS = 2 * 60 * 1_000L
        const val ATTACHMENT_MIME_AWAIT_MS = 500L
        const val VOICE_START_TIMEOUT_MS = 5_000L
        const val VOICE_AUTO_SUBMIT_MS = 4_500L
        const val VOICE_END_OF_SPEECH_SUBMIT_MS = 1_500L
        const val VOICE_SPEECH_GRACE_MS = 4_000L
        const val VOICE_NO_SPEECH_MS = 7_000L

        internal fun shouldStreamInlineAnswer(
            prompt: String,
            prefs: SharedPreferences,
            aiAnswers: AiAnswers
        ): Boolean {
            if (GeminiOverlayHandoff.requiresGeminiApp(prompt)) return false
            if (NetworkPolicy.aiBlock(prefs) != null) return false
            val candidate = if (AiAnswers.questionIn(prompt) != null) prompt else "ask $prompt"
            if (AiAnswers.questionIn(candidate) == null) return false
            // Only a provider with a key: the phone's small AI would answer less well than the Gemini app this opens.
            return aiAnswers.unavailableReason(aiAnswers.provider) == null
        }
    }
}
