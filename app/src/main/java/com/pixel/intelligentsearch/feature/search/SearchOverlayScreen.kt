package com.pixel.intelligentsearch.feature.search
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.core.ui.TorBrowserInstallDialog
import com.pixel.intelligentsearch.feature.settings.TutorialSpotlightOverlay
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.feature.settings.SettingsViewModel
import com.pixel.intelligentsearch.core.haptics.rememberTactileSonicEngine
import com.pixel.intelligentsearch.core.haptics.rememberScrollDetentController
import androidx.compose.foundation.lazy.rememberLazyListState
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.AppItem
import android.content.Intent
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.PredictiveBackHandler
import androidx.activity.BackEventCompat
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import com.pixel.intelligentsearch.feature.search.today.TodayLayer
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.pixel.intelligentsearch.core.data.*
import androidx.compose.runtime.saveable.rememberSaveable
import com.pixel.intelligentsearch.core.ui.WindowFramePacing
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.ui.progressiveEdgeBlur
import com.pixel.intelligentsearch.di.appEntryPoint
import androidx.compose.ui.draw.drawWithCache

import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Material 3 emphasized-accelerate: a quick, committed exit. */
private val EmphasizedAccelerate = androidx.compose.animation.core.CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

/** How long the panel takes to leave after a swipe to home is released. */
private const val BACK_EXIT_MS = 200

/** How long a spoken question waits for a definition or forecast to arrive before it goes on to a web search. */
private const val VOICE_ANSWER_WAIT_MS = 3500L

@Composable
fun SearchOverlayScreen(
    onOpenSettings: (String) -> Unit,
    /**
     * Launches an app in its own profile: package, profile (null = personal), launcher activity if known, and the
     * launch's animation and source bounds (null for the system's default animation). Returns whether the app opened:
     * false for one turned off or removed, or a profile that wouldn't open it.
     */
    onLaunchApp: (packageName: String, user: android.os.UserHandle?, activityName: String?, launch: AppLaunchOptions?) -> Boolean,
    viewModel: SearchViewModel = hiltViewModel(),
    settingsViewModel: SettingsViewModel? = null,
    isKeyboardDisabled: Boolean = false
) {
    val context = LocalContext.current
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val queryConfirmed by viewModel.queryConfirmed.collectAsStateWithLifecycle()
    val calculatorKeyboard by viewModel.calculatorKeyboard.collectAsStateWithLifecycle()
    val settingsState by if (settingsViewModel != null) {
        settingsViewModel.settingsState.collectAsStateWithLifecycle()
    } else {
        val settingsManager = remember(context) { context.appEntryPoint.settingsManager() }
        val settingsFlow = remember(settingsManager) { settingsManager.settingsFlow }
        settingsFlow.collectAsStateWithLifecycle(
            initialValue = remember(settingsManager) { settingsManager.getInitialSettings() }
        )
    }
    
    val prefs = remember(context) { context.getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE) }
    val appWeight by rememberSetting(SettingsManager.SEARCH_WEIGHT_APPS)
    val webWeight by rememberSetting(SettingsManager.SEARCH_WEIGHT_WEB)
    val contactWeight by rememberSetting(SettingsManager.SEARCH_WEIGHT_CONTACTS)
    val fileWeight by rememberSetting(SettingsManager.SEARCH_WEIGHT_FILES)
    val rawSuggestionsEnabled by rememberSetting(SettingsManager.SEARCH_WEB_SUGGESTIONS)
    val suggestionsEnabled = settingsState.searchWeb && rawSuggestionsEnabled &&
        com.pixel.intelligentsearch.core.security.NetworkPolicy.engineSuggests(settingsState.searchEngine)
    val customEngineName by rememberSetting(SettingsManager.CUSTOM_SEARCH_ENGINE_NAME)
    val searchProviderName = remember(settingsState.searchEngine, settingsState.customSearchEngineUrl, customEngineName) {
        searchProviderName(settingsState.searchEngine, settingsState.customSearchEngineUrl, customEngineName)
    }
    // State the overlay's sections share; the screen binds it under the same names so its code reads the same.
    val savedHasStartedTyping = rememberSaveable { mutableStateOf(false) }
    // With Show Keyboard When Search Opens off, the field waits for a tap.
    val savedKeyboardDismissed = rememberSaveable { mutableStateOf(!keyboardUpOnOpen(prefs)) }
    val ui = remember {
        OverlayUiState(savedHasStartedTyping, savedKeyboardDismissed, initialQuery = uiState.query)
    }
    var hasStartedTyping by ui::hasStartedTyping
    var textFieldValue by ui::textFieldValue
    var enterTakenFor by ui::enterTakenFor

    LaunchedEffect(uiState.query) {
        if (uiState.query.isNotEmpty()) {
            hasStartedTyping = true
        }
        // Composition can lag the typing, so only words other than the ones Enter took free it again.
        if (uiState.query != enterTakenFor) enterTakenFor = null
        // New words, new results: the keyboard's highlight and touch preview start again from the search field.
        ui.highlightedKey = null
        ui.previewedKey = null
        // uiState reaches composition asynchronously, so while typing it can still hold the query from a
        // few keystrokes ago. Adopting that stale echo overwrote the field and dropped characters; only
        // a value that is still the ViewModel's current query (an external change such as a clear,
        // bang chip or voice result) may replace what the user typed.
        if (uiState.query != ui.fieldText && uiState.query == viewModel.uiState.value.query) {
            textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                text = uiState.query,
                selection = androidx.compose.ui.text.TextRange(uiState.query.length)
            )
        }
    }
    val transitionState = remember { MutableTransitionState(false).apply { targetState = true } }
    val isOpening = transitionState.targetState

    val density = LocalDensity.current

    val coroutineScope = rememberCoroutineScope()
    // Overlay expansion progress. A fresh open starts at 0 and plays the entrance (scrim, panel, then search bar,
    // quick apps and results rising in turn); returning from an app snaps to 1, so it is instant and never transparent.
    // Rebuilt after it has opened (a change on the phone), the overlay is already open and doesn't play it again.
    var hasEntered by rememberSaveable { mutableStateOf(false) }
    val overlayProgressAnim = remember { Animatable(if (hasEntered) 1f else 0f) }
    // The window blur fades in and out with the overlay rather than snapping (the home screen sharpens as the
    // panel leaves after a swipe home).
    val blurHost = remember(context) { context.findActivity() as? com.pixel.intelligentsearch.MainActivity }
    LaunchedEffect(blurHost) {
        val host = blurHost ?: return@LaunchedEffect
        snapshotFlow { overlayProgressAnim.value }.collect { host.setBlurFraction(it) }
    }
    LaunchedEffect(Unit) {
        val act = context.findActivity()
        val entrancePacing = WindowFramePacing.acquireHighRefreshRate(act)
        try {
            overlayProgressAnim.animateTo(1f, ExpressiveMotionTokens.Spatial.ExpressiveDefault())
        } finally {
            // Also when a pull takes over mid-way: the entrance has had its turn either way.
            hasEntered = true
            entrancePacing.release()
            WindowFramePacing.restoreDefaultRefreshRate(act)
        }
    }
    val predictiveBackProgress = remember { Animatable(0f) }
    // Swipe-to-home after release: 0 to 1 as the panel shrinks and slides away. While it runs the panel moves as
    // one piece (its contents skip their own entrance and exit motion).
    val backExitProgress = remember { Animatable(0f) }
    var exitingByBack by remember { mutableStateOf(false) }
    val backExit = remember { BackExitController() }
    var predictiveBackEdge by remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }

    val sensoryEngine = rememberTactileSonicEngine()
    val view = androidx.compose.ui.platform.LocalView.current
    val focusRequester = remember { FocusRequester() }
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val searchResultsListState = rememberLazyListState()
    rememberScrollDetentController(searchResultsListState, sensoryEngine)

    val isListScrollInProgress by remember { derivedStateOf { searchResultsListState.isScrollInProgress } }
    LaunchedEffect(isListScrollInProgress) {
        if (isListScrollInProgress) {
            val act = context.findActivity()
            val windowPacing = WindowFramePacing.acquireHighRefreshRate(act)
            val viewPacing = WindowFramePacing.acquireDynamicLtpoPacing(view)
            try {
                kotlinx.coroutines.awaitCancellation()
            } finally {
                viewPacing.release()
                windowPacing.release()
            }
        }
    }

    // Apps opened here grow out of the icon they were opened from into their splash screen, as from the launcher
    // (see AppOpeningLayer); with animations turned off in Android they simply open.
    val launchOrigin = remember { LaunchOrigin() }
    val launchIcons = remember { LaunchIcons() }
    val appOpenings = remember { AppOpenings() }
    val animationsEnabled by com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()
    val iconTint = MaterialTheme.colorScheme.onSurfaceVariant
    val iconPack = settingsState.activeIconPack
    val openApp: (String, android.os.UserHandle?, String?, LaunchSource, (AppLaunchOptions) -> Boolean) -> Unit =
        remember(sensoryEngine, view, keyboardController, focusManager, animationsEnabled, iconTint, iconPack, viewModel, context) {
            { packageName, user, activityName, from, startApp ->
                val icon = launchIcons.bounds(from.iconKeys)
                val grows = animationsEnabled && view.width > 0 && view.height > 0
                val launch = AppLaunchAnimation.launch(view, icon, drawnSplash = grows)
                // An app that didn't open (turned off or removed since search listed it) says so at once.
                val start: (AppLaunchOptions) -> Boolean = { options ->
                    startApp(options).also { opened ->
                        if (!opened) {
                            val name = launchedAppName(viewModel.uiState.value, packageName, activityName)
                            Toast.makeText(context, couldNotOpenAppMessage(name), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
                val opening = if (grows) {
                    // Out of the icon, else out of the touch, else out of the middle of the overlay.
                    val size = 48f * view.resources.displayMetrics.density
                    val point = launchOrigin.point.takeIf { from.byTouch } ?: androidx.compose.ui.geometry.Offset(view.width / 2f, view.height / 2f)
                    val startIcon = com.pixel.intelligentsearch.core.ui.peekThemedAppIcon(packageName, iconPack)
                    AppOpening(
                        packageName, user, activityName,
                        from = icon ?: androidx.compose.ui.geometry.Rect(point, size / 2f),
                        startIcon = startIcon?.bitmap,
                        startIconMonochrome = startIcon?.isMonochrome == true,
                        startTint = iconTint,
                        start = { start(launch) }
                    )
                } else null
                if (opening == null || appOpenings.begin(opening)) {
                    hasStartedTyping = false
                    // The keyboard slides away as the app grows over the overlay.
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    sensoryEngine.appLaunch(view)
                    if (opening == null) start(launch)
                }
            }
        }
    val performLaunch: (String, android.os.UserHandle?, String?, LaunchSource) -> Unit = remember(openApp, onLaunchApp) {
        { packageName, user, activityName, from ->
            openApp(packageName, user, activityName, from) { launch -> onLaunchApp(packageName, user, activityName, launch) }
        }
    }
    // Work and Private Space copies of an app share its package name, so launches carry the profile too.
    val performAppLaunch: (AppItem, LaunchSource) -> Unit = remember(performLaunch, viewModel) {
        { app, from ->
            viewModel.recordOpened(app)
            performLaunch(app.packageName, app.userHandle, app.activityName, from)
        }
    }

    LaunchedEffect(uiState.mathResult) {
        if (!uiState.mathResult.isNullOrBlank()) {
            sensoryEngine.mathCalculation(view)
        }
    }

    val distinctRecents by remember { derivedStateOf { uiState.recentSearches.distinct() } }
    var showHistoryClearedSnackbar by ui::showHistoryClearedSnackbar
    // Five seconds, or longer when an accessibility service asks for more time to read and reach the Undo button.
    val accessibilityManager = androidx.compose.ui.platform.LocalAccessibilityManager.current
    LaunchedEffect(showHistoryClearedSnackbar) {
        if (showHistoryClearedSnackbar) {
            delay(
                accessibilityManager?.calculateRecommendedTimeoutMillis(
                    5000L, containsIcons = false, containsText = true, containsControls = true
                ) ?: 5000L
            )
            showHistoryClearedSnackbar = false
        }
    }

    LaunchedEffect(isOpening) {
        if (isOpening) {
            if (hasEntered) overlayProgressAnim.snapTo(1f)
        } else {
            val act = context.findActivity()
            val dismissPacing = WindowFramePacing.acquireHighRefreshRate(act)
            try {
                sensoryEngine.overlayDismiss(view)
                val currentVel = overlayProgressAnim.velocity
                overlayProgressAnim.animateTo(
                    targetValue = 0f,
                    initialVelocity = currentVel,
                    animationSpec = ExpressiveMotionTokens.Spatial.ExpressiveDefault()
                )
                viewModel.onQueryChanged("")
                finishWithoutTransition(act)
            } finally {
                dismissPacing.release()
            }
        }
    }
    
    val isForceTutorial = prefs[SettingsManager.DEBUG_UNLOCKED] && prefs[SettingsManager.FORCE_TUTORIAL]
    var showTutorial by remember {
        if (isForceTutorial) {
            TutorialManager.resetForForceTutorial(prefs)
        }
        val active = TutorialManager.isTutorialActive(prefs)
        val step = prefs[SettingsManager.TUTORIAL_STEP]
        if (active && step >= TutorialManager.FIRST_SETTINGS_STEP) {
            TutorialManager.completeTutorial(prefs)
            mutableStateOf(false)
        } else {
            mutableStateOf(active)
        }
    }
    

    var isKeyboardDismissedByUser by ui::isKeyboardDismissedByUser
    var showTorInstallPopup by ui::showTorInstallPopup

    LaunchedEffect(showTutorial) {
        if (showTutorial) {
            keyboardController?.hide()
        }
    }

    val goToHomeScreen: () -> Unit = {
        hasStartedTyping = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val act = context.findActivity()
        if (act != null) {
            androidx.core.view.WindowCompat.getInsetsController(act.window, act.window.decorView)
                .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
        }
        viewModel.onQueryChanged("")
        try {
            val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                addCategory(Intent.CATEGORY_HOME)
                flags = Intent.FLAG_ACTIVITY_NEW_TASK
            }
            // Our own exit has just played; the launcher's default return animation would be a second motion.
            context.startActivity(homeIntent, android.app.ActivityOptions.makeCustomAnimation(context, 0, 0).toBundle())
        } catch (e: Exception) {
            android.util.Log.w("IntelligentSearch", "Unexpected error", e)
        }
        finishWithoutTransition(act)
    }

    val launchWebSearch: (String) -> Unit = launchWebSearch@{ searchQuery ->
        hasStartedTyping = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val torBangAddress = if (com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(settingsState.searchEngine)) {
            viewModel.resolveBangWebAddress(searchQuery)
        } else null
        if (torBangAddress != null) {
            // A Tor user's search never reaches a normal browser or another app: the bang's address opens in Tor Browser.
            when (val launch = com.pixel.intelligentsearch.core.security.SafeWebLaunch.forAddress(context, torBangAddress, settingsState.searchEngine)) {
                is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open -> {
                    viewModel.addSearchHistory(searchQuery)
                    viewModel.onQueryChanged("")
                    if (!launchSafeIntent(context, launch.intent)) showTorInstallPopup = true
                }
                else -> showTorInstallPopup = true
            }
            return@launchWebSearch
        }
        val bangIntent = viewModel.resolveBangIntent(searchQuery)
        if (bangIntent != null) {
            // CLEAR_TOP like the other browser launches; CLEAR_TASK would wipe the target app's task.
            bangIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            viewModel.addSearchHistory(searchQuery)
            viewModel.onQueryChanged("")
            launchSafeIntent(context, bangIntent)
            return@launchWebSearch
        }

        val engine = settingsState.searchEngine
        val intent = when (val launch = webSearchLaunch(context, engine, settingsState.customSearchEngineUrl, searchQuery)) {
            is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open -> launch.intent
            else -> {
                showTorInstallPopup = true
                null
            }
        }
        if (intent == null) return@launchWebSearch
        viewModel.addSearchHistory(searchQuery)
        viewModel.onQueryChanged("")
        // A failed Tor launch must not fall back to a normal browser search.
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(engine)) {
            if (!launchSafeIntent(context, intent)) showTorInstallPopup = true
            return@launchWebSearch
        }
        // With no Google app and no browser, the system web search came back to this app, reopening the search.
        if (!launchWebSearch(context, intent, searchQuery)) {
            Toast.makeText(context, NO_WEB_SEARCH_APP_MESSAGE, Toast.LENGTH_SHORT).show()
        }
    }

    // Typed or tapped web addresses: http(s) only, browsable apps only, and only Tor Browser when Tor is the engine.
    val openWebAddress: (String) -> Unit = { address ->
        when (val launch = com.pixel.intelligentsearch.core.security.SafeWebLaunch.forAddress(context, address, settingsState.searchEngine)) {
            is com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open -> launchSafeIntent(context, launch.intent)
            com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.NeedsTorBrowser -> showTorInstallPopup = true
            com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.NotAWebAddress -> launchWebSearch(address)
        }
    }

    // Voice search, Rambler style: listens until the check button, then fills in the tidied words and goes, the way
    // Enter would; the keyboard stays down. The spoken words wait here until the results for them are in.
    var spokenQuery by remember { mutableStateOf<String?>(null) }
    val voice = rememberOverlayVoice(
        onHeard = onHeard@{ text ->
            // Nothing was said: listening just ends, without a message, and the keyboard follows Show Keyboard When Search Opens.
            if (text.isBlank()) {
                ui.isKeyboardDismissedByUser = !keyboardUpOnOpen(prefs)
                return@onHeard
            }
            ui.textFieldValue = androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))
            ui.hasStartedTyping = true
            viewModel.onQueryChanged(text)
            spokenQuery = text
        },
        onProblem = { message ->
            android.widget.Toast.makeText(context, message, android.widget.Toast.LENGTH_SHORT).show()
            // Voice is over without words, so the keyboard follows Show Keyboard When Search Opens.
            ui.isKeyboardDismissedByUser = !keyboardUpOnOpen(prefs)
        },
    )

    val closeOverlay = {
        if (voice.active) voice.stop()
        hasStartedTyping = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val act = context.findActivity()
        if (act != null) {
            androidx.core.view.WindowCompat.getInsetsController(act.window, act.window.decorView)
                .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
        }
        if (transitionState.targetState) {
            transitionState.targetState = false
        } else {
            viewModel.onQueryChanged("")
            finishWithoutTransition(act)
        }
    }
    // A new search opened onto this screen while it waited behind a page opened from the Discover Overlay starts on
    // the search, as a fresh one would.
    val freshOpens by viewModel.freshOpens.collectAsStateWithLifecycle()
    var freshOpensSeen by remember { mutableIntStateOf(freshOpens) }
    LaunchedEffect(freshOpens) {
        if (freshOpens == freshOpensSeen) return@LaunchedEffect
        freshOpensSeen = freshOpens
        if (ui.todayOpen) {
            ui.todayClosesAtOnce = true
            ui.todayOpen = false
        }
    }
    val voiceRequests by viewModel.voiceRequests.collectAsStateWithLifecycle()
    LaunchedEffect(voiceRequests) {
        // Each request is claimed once, so recreating the screen doesn't start listening again.
        if (!viewModel.takeVoiceRequest()) return@LaunchedEffect
        // A second gesture while already listening must not throw away the words heard so far.
        if (voice.active) return@LaunchedEffect
        ui.isKeyboardDismissedByUser = true
        voice.start()
    }

    val windowInfo = androidx.compose.ui.platform.LocalWindowInfo.current
    // Android hands the clipboard only to the app in focus, so its suggestions are read as the window gains focus:
    // on every open and every return from another app.
    LaunchedEffect(windowInfo.isWindowFocused) {
        if (windowInfo.isWindowFocused) viewModel.refreshClipboardActions()
    }
    // The keyboard never rises over the listening bar or in-app calculator keypad.
    LaunchedEffect(windowInfo.isWindowFocused, transitionState.targetState, showTutorial, isKeyboardDisabled, isKeyboardDismissedByUser, voice.active, calculatorKeyboard) {
        if (voice.active || calculatorKeyboard) {
            keyboardController?.hide()
        } else if (windowInfo.isWindowFocused && transitionState.targetState && !isKeyboardDisabled && !showTutorial && !isKeyboardDismissedByUser && !viewModel.calculatorKeyboard.value) {
            try {
                focusRequester.requestFocus()
            } catch (_: Exception) {}
        }
    }
    
    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                hasStartedTyping = false
            } else if (event == Lifecycle.Event.ON_RESUME) {
                // What was typed is still there after a permission prompt or page the user comes back from (it is
                // cleared once search is left for good), and the engine's name stays under it as while typing.
                hasStartedTyping = viewModel.uiState.value.query.isNotEmpty()
                enterTakenFor = null
                // Resuming into a voice request (the assistant gesture) keeps the keyboard down, and so does Show
                // Keyboard When Search Opens being off (the field may still hold focus from before: it lets go), and
                // so does coming back to the Discover Overlay, which the keyboard would cover.
                val keyboardStaysDown = !keyboardUpOnOpen(prefs) || ui.todayOpen
                if (!voice.active) isKeyboardDismissedByUser = keyboardStaysDown
                if (keyboardStaysDown) {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                }
                // Each return brings quick apps, upcoming events and contacts up to date, and app usage for ranking.
                viewModel.reloadOnResume()
                viewModel.refreshAppUsage()
                if (settingsState.searchFiles) {
                    viewModel.refreshStaleIndexes()
                }
                val forceTut = prefs[SettingsManager.DEBUG_UNLOCKED] && prefs[SettingsManager.FORCE_TUTORIAL]
                if (forceTut) {
                    TutorialManager.resetForForceTutorial(prefs)
                    showTutorial = true
                } else {
                    val active = TutorialManager.isTutorialActive(prefs)
                    val step = prefs[SettingsManager.TUTORIAL_STEP]
                    if (active && step >= TutorialManager.FIRST_SETTINGS_STEP) {
                        TutorialManager.completeTutorial(prefs)
                        showTutorial = false
                    } else {
                        showTutorial = active
                    }
                }
                
                backExit.generation.incrementAndGet()
                backExit.job?.cancel()
                backExit.job = null
                exitingByBack = false
                transitionState.targetState = true
                coroutineScope.launch {
                    predictiveBackProgress.snapTo(0f)
                    backExitProgress.snapTo(0f)
                    // The first resume belongs to the entrance animation; later ones (back from an app) are instant.
                    if (hasEntered) overlayProgressAnim.snapTo(1f)
                }

                if (showTutorial) {
                    keyboardController?.hide()
                } else if (!isKeyboardDisabled && !isKeyboardDismissedByUser && !viewModel.calculatorKeyboard.value) {
                    try {
                        focusRequester.requestFocus()
                    } catch (_: Exception) {}
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            // Rebuilt for a change on the phone (a keyboard plugged in), the overlay is the same search: it keeps it.
            if (context.findActivity()?.isChangingConfigurations != true) {
                hasStartedTyping = false
                viewModel.onQueryChanged("")
            }
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }
    
    val backSwipes = remember { java.util.concurrent.atomic.AtomicInteger() }
    PredictiveBackHandler(enabled = !showTutorial) { progressFlow ->
        val swipe = backSwipes.incrementAndGet()
        var committed = false
        try {
            val act = context.findActivity()
            com.pixel.intelligentsearch.core.ui.WindowFramePacing.setHighRefreshRateCategory(act)
            progressFlow.collect { backEvent ->
                predictiveBackEdge = backEvent.swipeEdge
                val fluidProgress = androidx.compose.animation.core.FastOutSlowInEasing.transform(backEvent.progress)
                predictiveBackProgress.snapTo(fluidProgress)
            }
            if (showTorInstallPopup) {
                showTorInstallPopup = false
                predictiveBackProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = ExpressiveMotionTokens.morphSpring()
                )
            } else {
                if (voice.active) voice.stop()
                keyboardController?.hide()
                hasStartedTyping = false
                sensoryEngine.hapticEngine.performPredictiveBackHaptic(view)
                viewModel.onQueryChanged("")
                textFieldValue = androidx.compose.ui.text.input.TextFieldValue("")
                val exitGen = backExit.generation.incrementAndGet()
                committed = true
                exitingByBack = true
                val exitSpec = androidx.compose.animation.core.tween<Float>(BACK_EXIT_MS, easing = EmphasizedAccelerate)
                // The scrim and backdrop fade with the panel, which shrinks and slides out from where it was let go.
                backExit.job?.cancel()
                val job = coroutineScope.launch {
                    val fadeJob = launch { overlayProgressAnim.animateTo(0f, exitSpec) }
                    try {
                        backExitProgress.animateTo(1f, exitSpec)
                    } finally {
                        fadeJob.cancel()
                    }
                    if (backExit.generation.get() == exitGen) {
                        goToHomeScreen()
                    }
                }
                backExit.job = job
                job.join()
            }
        } catch (_: java.util.concurrent.CancellationException) {
            if (!committed) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    sensoryEngine.hapticEngine.performPredictiveBackCancelHaptic(view)
                    predictiveBackProgress.animateTo(
                        targetValue = 0f,
                        animationSpec = ExpressiveMotionTokens.morphSpring()
                    )
                }
            }
        } finally {
            // A swipe started while this one sprang back is already running at the high rate; resetting here
            // would drop it to the normal rate (and switch touch boost off) for the rest of that swipe.
            if (backSwipes.get() == swipe) {
                com.pixel.intelligentsearch.core.ui.WindowFramePacing.restoreDefaultRefreshRate(context.findActivity())
            }
        }
    }

    // The apps and Best Match for a set of results: what the screen draws, and what Enter opens from the newest results.
    fun visibleAppsIn(state: SearchUiState): List<AppItem> = visibleAppsIn(state, settingsState.hiddenApps)

    fun bestMatchIn(state: SearchUiState, apps: List<AppItem>): Any? =
        bestMatchIn(state, apps, settingsState, appWeight, contactWeight, fileWeight)

    fun topSettingIn(state: SearchUiState, apps: List<AppItem>, fromVoice: Boolean) =
        topSettingIn(state, apps, fromVoice, settingsState, suggestionsEnabled, appWeight, webWeight, contactWeight, fileWeight)

    val visibleApps by remember { derivedStateOf { visibleAppsIn(uiState) } }

    val bestMatch by remember { derivedStateOf { bestMatchIn(uiState, visibleApps) } }

    val bestMatchText by remember {
        derivedStateOf {
            when (val match = bestMatch) {
                is ContactItem -> match.name
                is AppItem -> match.name
                is FileItem -> match.name
                else -> null
            }
        }
    }

    val filteredContacts by remember {
        derivedStateOf {
            val match = bestMatch
            if (match is ContactItem) uiState.contacts.filter { it != match }
            else uiState.contacts
        }
    }
    val contactActionTargets = rememberContactActionTargets(settingsState.searchContacts)
    // Resolved once off the main thread on the first math result so neither frame 1 nor keystrokes block on PackageManager IPC.
    var calculatorAppResolved by remember(context) { mutableStateOf<Boolean?>(null) }
    val hasMathResult = uiState.mathResult != null
    LaunchedEffect(context, hasMathResult) {
        if (hasMathResult && calculatorAppResolved == null) {
            calculatorAppResolved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                calculatorAppIntent(context) != null
            }
        }
    }
    val hasCalculatorApp = calculatorAppResolved ?: true
    
    val filteredApps by remember {
        derivedStateOf {
            val match = bestMatch
            if (match is AppItem) visibleApps.filter { it != match }
            else visibleApps
        }
    }
    
    val filteredFiles by remember {
        derivedStateOf {
            val match = bestMatch
            if (match is FileItem) uiState.files.filter { it != match }
            else uiState.files
        }
    }

    // The one way to "go" once the results are in, for Enter and for the voice check button (OverlayEnterKey): a
    // bang goes to its site; otherwise the timer, alarm or reminder the query asks for runs when nothing about it was
    // guessed (enterAction; a guessed one waits for a tap), else the best match opens, then a typed web address, Quick
    // Launch, and finally a web search.
    val submitQuery: (String, Boolean) -> Unit = submit@{ submittedQuery, fromVoice ->
        // The view model's results, not the ones composed here, which can still be the previous query's.
        val results = viewModel.uiState.value
        val apps = visibleAppsIn(results)
        val outcome = OverlayEnterKey.decide(
            query = submittedQuery,
            highlighted = null,
            phrasingAction = results.enterAction?.takeIf { it.intent != null },
            // A bang is an explicit request for that site: it must not be taken over by an app match or Quick Launch
            // ("!g maps" would otherwise open Maps).
            isBang = submittedQuery.isNotEmpty() && viewModel.resolveBangIntent(submittedQuery) != null,
            scoped = results.scoped != null
        )
        when (outcome) {
            EnterOutcome.SearchWeb -> {
                launchWebSearch(submittedQuery)
                return@submit
            }
            // "15 min", "7:30am", "set a timer for 10 minutes", "remind me to call mom tomorrow at 5pm": the top action,
            // which opens the clock or calendar to confirm. It is an action, not a search, so it isn't kept in the
            // history. With no such app, a toast says so.
            is EnterOutcome.RunAction -> {
                ui.hasStartedTyping = false
                openDirectAction(context, outcome.action)
                return@submit
            }
            EnterOutcome.OpenTopResult, EnterOutcome.OpenScopedResult -> Unit
            // Nothing typed; the highlight was handled by onEnter before the results settled.
            else -> return@submit
        }
        val bestMatch = bestMatchIn(results, apps)
        // "@jo", "#tax", ">wifi": that kind's Best Match or first result opens. With none, what was typed ("@nasa",
        // "#1 song") is searched on the web as it stands; with only the marker typed, Enter does nothing.
        val scopedTarget = if (outcome == EnterOutcome.OpenScopedResult) {
            OverlayEnterKey.scopedTarget(results, bestMatch) ?: run {
                if (!results.scoped?.rest.isNullOrEmpty()) launchWebSearch(submittedQuery)
                return@submit
            }
        } else null
        // As with a tap, only a web search or a typed web address is kept in Recent Searches (launchWebSearch keeps
        // the search): "spo" that opened Spotify would come back from there as a web search for "spo".
        when (val match = scopedTarget ?: bestMatch) {
            is ContactItem -> {
                viewModel.recordOpened(match)
                // A spoken name can be misheard, so voice opens the contact rather than calling straight away.
                ContactActions.open(context, match, directCall = settingsState.contactDirectCall && !fromVoice)
            }
            is AppItem -> performAppLaunch(match, LaunchSource.keyboard(LaunchIconKeys.BEST_MATCH, LaunchIconKeys.app(match)))
            is FileItem -> {
                viewModel.recordOpened(match)
                openFileResult(context, prefs, match)
            }
            // Only a search limited to settings pages opens one from here.
            is com.pixel.intelligentsearch.core.search.AndroidSettingResult -> {
                ui.hasStartedTyping = false
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                match.appRoute?.let(onOpenSettings) ?: openAndroidSetting(context, match)
            }
            else -> {
                val setting = topSettingIn(results, apps, fromVoice)
                when {
                    // A typed web address is a search the user typed, so it is kept.
                    results.instantAnswer?.iconType == "url" -> {
                        viewModel.addSearchHistory(submittedQuery)
                        openWebAddress(results.instantAnswer.title)
                    }
                    // "wifi", "bluetooth": the Android Settings page leading the results opens, as tapping it does.
                    setting != null -> {
                        ui.hasStartedTyping = false
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        setting.appRoute?.let(onOpenSettings) ?: openAndroidSetting(context, setting)
                    }
                    settingsState.appQuickLaunch && apps.isNotEmpty() -> apps.first().let { app ->
                        performAppLaunch(app, LaunchSource.keyboard(LaunchIconKeys.app(app)))
                    }
                    else -> launchWebSearch(submittedQuery)
                }
            }
        }
    }
    // "Go" for Enter and the voice check button. Either can come before the results for the last letters or words
    // are in, and acting then opened the previous query's Best Match or Quick Launch app; so it waits for this query's
    // results first.
    val submitWhenSettled: suspend (String, Boolean) -> Unit = settle@{ query, fromVoice ->
        if (enterTakenFor == query) return@settle
        enterTakenFor = query
        viewModel.awaitSearch()
        // The user may have typed on meanwhile; then this query is theirs no longer.
        if (viewModel.uiState.value.query == query) submitQuery(query, fromVoice)
    }
    // Stays in search with the answer to the [spoken] words on screen. False when there is no answer to them, or when
    // Enter would open something for these words (an app, a contact, a file, a timer to set): that still opens.
    val answeredOnScreen: suspend (String) -> Boolean = speak@{ spoken ->
        viewModel.awaitSearch()
        var results = viewModel.uiState.value
        // The user typed on meanwhile; then these words are theirs no longer.
        if (results.query != spoken) return@speak true
        val opens = results.enterAction?.intent != null || bestMatchIn(results, visibleAppsIn(results)) != null ||
            viewModel.resolveBangIntent(spoken) != null
        if (opens || !VoiceAnswers.mayAnswer(results)) return@speak false
        if (VoiceAnswers.awaitsLiveAnswer(results)) {
            // A definition or forecast is on its way: give it a moment to arrive.
            results = kotlinx.coroutines.withTimeoutOrNull(VOICE_ANSWER_WAIT_MS) {
                viewModel.uiState.first { it.query != spoken || it.liveAnswer?.query == spoken || it.liveAnswerSettled == spoken }
            } ?: viewModel.uiState.value
            if (results.query != spoken) return@speak true
        }
        VoiceAnswers.shows(results)
    }
    // The check button's "go": once the results for the spoken words are in, an answer to them stays on screen; with
    // none, they are acted on exactly as Enter would.
    LaunchedEffect(spokenQuery) {
        val spoken = spokenQuery ?: return@LaunchedEffect
        if (!answeredOnScreen(spoken)) submitWhenSettled(spoken, true)
        spokenQuery = null
    }

    var todayFullyOpaque by remember { mutableStateOf(false) }
    // derivedStateOf so this only recomposes when the overlay crosses fully-hidden, not on
    // every frame of the open/close animation.
    val overlayFullyHidden by remember { derivedStateOf { overlayProgressAnim.value <= 0.001f } }
    val overlayPaused = overlayFullyHidden || todayFullyOpaque

    // Read here so the keyboard's stops and the results list see the same cards and notifications.
    val glanceItems = rememberGlanceItems(settingsState.hiddenApps, active = uiState.query.isEmpty() && !overlayPaused)
    // A search limited to one kind of result ("@jo") lists no notifications.
    val notificationHits = rememberNotificationHits(if (uiState.scoped == null) uiState.query else "", settingsState.hiddenApps)
    val submitQueryAction: (String, Boolean) -> Unit = { query, fromVoice -> coroutineScope.launch { submitWhenSettled(query, fromVoice) } }
    // Expanded screens (an unfolded Pixel Fold or a tablet in landscape) get list and detail, accounting for
    // available height above the IME so a landscape soft keyboard never squashes the detail pane.
    val windowSize = androidx.compose.ui.platform.LocalWindowInfo.current.containerSize
    val windowWidthDp = with(density) { windowSize.width.toDp() }
    val windowHeightDp = with(density) { windowSize.height.toDp() }
    val imeBottomPx = if (isKeyboardDisabled) 0 else WindowInsets.ime.getBottom(density)
    val imeHeightDp = with(density) { imeBottomPx.toDp() }
    val listDetail = useListDetailLayout(windowWidthDp.value, windowHeightDp.value, imeHeightDp.value)

    val sections = remember(viewModel, prefs, ui, focusRequester, voice, searchResultsListState, launchIcons) {
        OverlayScope(
            onOpenSettings = onOpenSettings,
            viewModel = viewModel,
            uiState = uiState,
            settingsState = settingsState,
            prefs = prefs,
            ui = ui,
            showTutorial = showTutorial,
            searchProviderName = searchProviderName,
            appWeight = appWeight,
            webWeight = webWeight,
            contactWeight = contactWeight,
            fileWeight = fileWeight,
            suggestionsEnabled = suggestionsEnabled,
            focusRequester = focusRequester,
            voice = voice,
            listState = searchResultsListState,
            performLaunch = performLaunch,
            performAppLaunch = performAppLaunch,
            launchIcons = launchIcons,
            openApp = openApp,
            closeOverlay = closeOverlay,
            launchWebSearch = launchWebSearch,
            openWebAddress = openWebAddress,
            submitQuery = submitQueryAction,
            visibleApps = visibleApps,
            bestMatch = bestMatch,
            bestMatchText = bestMatchText,
            filteredContacts = filteredContacts,
            contactActionTargets = contactActionTargets,
            hasCalculatorApp = hasCalculatorApp,
            filteredApps = filteredApps,
            filteredFiles = filteredFiles,
            distinctRecents = distinctRecents,
            glanceItems = glanceItems,
            notificationHits = notificationHits,
            queryConfirmed = queryConfirmed,
            isListDetail = listDetail
        )
    }
    sections.update(
        onOpenSettings = onOpenSettings,
        uiState = uiState,
        settingsState = settingsState,
        showTutorial = showTutorial,
        searchProviderName = searchProviderName,
        appWeight = appWeight,
        webWeight = webWeight,
        contactWeight = contactWeight,
        fileWeight = fileWeight,
        suggestionsEnabled = suggestionsEnabled,
        performLaunch = performLaunch,
        performAppLaunch = performAppLaunch,
        openApp = openApp,
        closeOverlay = closeOverlay,
        launchWebSearch = launchWebSearch,
        openWebAddress = openWebAddress,
        submitQuery = submitQueryAction,
        visibleApps = visibleApps,
        bestMatch = bestMatch,
        bestMatchText = bestMatchText,
        filteredContacts = filteredContacts,
        contactActionTargets = contactActionTargets,
        hasCalculatorApp = hasCalculatorApp,
        filteredApps = filteredApps,
        filteredFiles = filteredFiles,
        distinctRecents = distinctRecents,
        glanceItems = glanceItems,
        notificationHits = notificationHits,
        queryConfirmed = queryConfirmed,
        isListDetail = listDetail
    )
    val searchBarContent = remember(sections) { @Composable { OverlaySearchBar(sections) } }
    val quickAppPanelContent = remember(sections) { @Composable { OverlayQuickAppPanel(sections) } }
    val searchResultsContent = remember(sections) { @Composable { OverlaySearchResults(sections) } }

    val maxDragDistance = with(density) { 400.dp.toPx() } // Approx swipe distance
    val canDragDismiss by rememberUpdatedState(!showTutorial && !ui.todayOpen)

    // The overlay blurs and dims behind an app growing out of its icon, as the home screen does behind a launch.
    val openingBlurPx = with(density) { 28.dp.toPx() }
    val openingBlurCache = remember { OpeningBlurEffectCache() }
    Box(modifier = Modifier.fillMaxSize()) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer {
                renderEffect = openingBlurCache.effectFor(openingBlurPx, appOpenings.progress)
            }
            .recordLaunchOrigin(launchOrigin)
            .pointerInput(density) {
                val act = context.findActivity()
                // Single conflated channel avoids allocating a new coroutine + Job on every 120-240 Hz touch move.
                val dragSnaps = kotlinx.coroutines.channels.Channel<Float>(kotlinx.coroutines.channels.Channel.CONFLATED)
                var snapRunner: kotlinx.coroutines.Job? = null
                var settleJob: kotlinx.coroutines.Job? = null
                var dragSeq = 0
                var dragActive = false
                // Where the pull has the panel now, followed both ways: changing their mind, the user pushes it back.
                var dragProgress = 1f
                // Whether this gesture has pulled the panel down at all; until it has, it leaves the panel alone.
                var pulled = false
                // Whether this pull put the keyboard away, so it comes back if the panel does.
                var keyboardHiddenByDrag = false
                val velocityTracker = androidx.compose.ui.input.pointer.util.VelocityTracker()
                // A release moving faster than this decides by its direction, not by where the panel is.
                val flingVelocity = 1000.dp.toPx()
                // A fling closes only once the panel has been pulled this far; a flick that only puts the keyboard
                // away springs back, as it always did.
                val flingCloseBelow = 0.9f
                // When the last move came: a finger held still before it lifts has no speed left, though the
                // tracker, fed only moves, still holds the last one's.
                var lastMoveAt = 0L
                fun restoreKeyboard() {
                    if (!keyboardHiddenByDrag) return
                    keyboardHiddenByDrag = false
                    if (isKeyboardDisabled || showTutorial) return
                    isKeyboardDismissedByUser = false
                    try {
                        focusRequester.requestFocus()
                    } catch (_: Exception) {}
                    keyboardController?.show()
                }
                fun ensureSnapRunner() {
                    if (snapRunner?.isActive == true) return
                    snapRunner = coroutineScope.launch {
                        for (progress in dragSnaps) {
                            overlayProgressAnim.snapTo(progress)
                        }
                    }
                }
                detectVerticalDragGestures(
                    onDragStart = {
                        if (!canDragDismiss) {
                            dragActive = false
                            return@detectVerticalDragGestures
                        }
                        dragActive = true
                        dragSeq++
                        settleJob?.cancel()
                        settleJob = null
                        com.pixel.intelligentsearch.core.ui.WindowFramePacing.setHighRefreshRateCategory(act)
                        dragProgress = overlayProgressAnim.value
                        pulled = false
                        keyboardHiddenByDrag = false
                        velocityTracker.resetTracking()
                    },
                    onDragEnd = {
                        if (!dragActive) return@detectVerticalDragGestures
                        dragActive = false
                        val mySeq = dragSeq
                        val commitThreshold = 0.75f
                        val still = android.os.SystemClock.uptimeMillis() - lastMoveAt > STILL_BEFORE_RELEASE_MS
                        val releaseVelocity = if (still) 0f else velocityTracker.calculateVelocity().y
                        if (!pulled) {
                            if (dragProgress < 0.99f) {
                                settleJob = coroutineScope.launch {
                                    try {
                                        snapRunner?.cancel()
                                        snapRunner = null
                                        overlayProgressAnim.animateTo(
                                            1f,
                                            animationSpec = ExpressiveMotionTokens.criticallyDampedSpring()
                                        )
                                        if (dragSeq == mySeq) {
                                            transitionState.targetState = true
                                            restoreKeyboard()
                                        }
                                    } finally {
                                        if (dragSeq == mySeq) WindowFramePacing.restoreDefaultRefreshRate(act)
                                    }
                                }
                            } else if (dragSeq == mySeq) {
                                WindowFramePacing.restoreDefaultRefreshRate(act)
                            }
                        } else {
                            settleJob = coroutineScope.launch {
                                try {
                                    val opens = when {
                                        releaseVelocity > flingVelocity && dragProgress < flingCloseBelow -> false
                                        releaseVelocity < -flingVelocity -> true
                                        else -> dragProgress > commitThreshold
                                    }
                                    val target = if (opens) 1f else 0f
                                    snapRunner?.cancel()
                                    snapRunner = null
                                    // A pull that closes is felt like a tap or Back that closes.
                                    if (!opens && transitionState.targetState) sensoryEngine.overlayDismiss(view)
                                    overlayProgressAnim.animateTo(
                                        targetValue = target,
                                        initialVelocity = -releaseVelocity / maxDragDistance,
                                        animationSpec = ExpressiveMotionTokens.criticallyDampedSpring()
                                    )
                                    if (dragSeq == mySeq) {
                                        if (target == 0f) {
                                            viewModel.onQueryChanged("")
                                            finishWithoutTransition(act)
                                        } else {
                                            // A pull that caught a closing panel and put it back leaves it open.
                                            transitionState.targetState = true
                                            restoreKeyboard()
                                        }
                                    }
                                } finally {
                                    if (dragSeq == mySeq) WindowFramePacing.restoreDefaultRefreshRate(act)
                                }
                            }
                        }
                    },
                    onDragCancel = {
                        if (!dragActive) return@detectVerticalDragGestures
                        dragActive = false
                        val mySeq = dragSeq
                        settleJob = coroutineScope.launch {
                            try {
                                snapRunner?.cancel()
                                snapRunner = null
                                overlayProgressAnim.animateTo(
                                    1f,
                                    animationSpec = ExpressiveMotionTokens.criticallyDampedSpring()
                                )
                                if (dragSeq == mySeq) {
                                    transitionState.targetState = true
                                    restoreKeyboard()
                                }
                            } finally {
                                if (dragSeq == mySeq) WindowFramePacing.restoreDefaultRefreshRate(act)
                            }
                        }
                    },
                    onVerticalDrag = { change, dragAmount ->
                        if (!dragActive || !canDragDismiss) return@detectVerticalDragGestures
                        velocityTracker.addPosition(change.uptimeMillis, change.position)
                        lastMoveAt = change.uptimeMillis
                        // Down pulls the panel away; up moves it back once pulled, or catches a closing panel.
                        if (dragAmount > 0 || pulled || (dragAmount < 0 && dragProgress < 0.99f)) {
                            pulled = true
                            change.consume()
                            com.pixel.intelligentsearch.core.ui.WindowFramePacing.setContentVelocity(view, dragAmount * 60f)
                            val deltaProgress = dragAmount / maxDragDistance
                            val newProgress = (dragProgress - deltaProgress).coerceIn(0f, 1f)
                            dragProgress = newProgress
                            ensureSnapRunner()
                            dragSnaps.trySend(newProgress)
                            if (newProgress < 0.95f && !isKeyboardDismissedByUser) {
                                isKeyboardDismissedByUser = true
                                keyboardHiddenByDrag = true
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                            } else if (newProgress >= 0.98f) {
                                restoreKeyboard()
                            }
                        }
                    }
                )
            }
            // Tap on the empty background closes the overlay. A plain gesture rather than clickable(): clickable
            // made the whole overlay one merged accessibility node (TalkBack read it as a single button, and the
            // tutorial's pane title inside it crashed). Children's own clicks consume the tap first, as before.
            .pointerInput(showTutorial) {
                detectTapGestures(onTap = { if (!showTutorial) closeOverlay() })
            },
        contentAlignment = Alignment.BottomCenter
    ) {
        val isShowWallpaper = settingsState.showWallpaper
        val blurAvailable by com.pixel.intelligentsearch.core.ui.rememberCrossWindowBlurEnabled()
        val scrimColor = if (isShowWallpaper) overlayScrimColor(MaterialTheme.colorScheme) else MaterialTheme.colorScheme.background
        val scrimAlphaFactor = if (isShowWallpaper) {
            overlayScrimAlpha(settingsState.backgroundTransparency, settingsState.backgroundBlur, blurAvailable)
        } else 1.0f
        val scrimCache = remember { ScrimBrushCache() }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    val p = overlayProgressAnim.value.coerceIn(0f, 1f)
                    val backProg = predictiveBackProgress.value.coerceIn(0f, 1f)
                    val scrimProgress = p * (1f - backProg * 0.5f)
                    val baseAlpha = if (isShowWallpaper) scrimAlphaFactor * scrimProgress else scrimProgress
                    drawRect(brush = scrimCache.brushFor(scrimColor, baseAlpha))
                }
        )

        CompositionLocalProvider(LocalOverlayPaused provides overlayPaused) {
        // Keep the full-screen Matrix backdrop outside IME insets so keyboard open/close frames never resize it.
        if (settingsState.matrixAnimationEnabled) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.navigationBars.union(WindowInsets.displayCutout))
                    .graphicsLayer {
                        alpha = overlayProgressAnim.value.coerceIn(0f, 1f)
                        compositingStrategy = CompositingStrategy.ModulateAlpha
                    }
            ) {
                AnimatedMatrixBackground(isPaused = overlayPaused)
            }
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                // While the tutorial covers the screen, TalkBack can't reach or activate what lies beneath.
                .then(if (showTutorial) Modifier.clearAndSetSemantics {} else Modifier)
                .windowInsetsPadding(
                    if (!isKeyboardDisabled && settingsState.bottomSearch) {
                        WindowInsets.ime.union(WindowInsets.navigationBars).union(WindowInsets.displayCutout)
                    } else {
                        WindowInsets.navigationBars.union(WindowInsets.displayCutout)
                    }
                ),
            contentAlignment = Alignment.BottomCenter
        ) {
            val themeMode = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current
            
            val surfaceAlpha = if (isShowWallpaper) ((100 - settingsState.backgroundTransparency) / 100f).coerceIn(0f, 1f) else 1f
            // Wide enough that the search bar keeps room for the words beside its buttons (a folded-open phone in
            // landscape gave it 360 dp, which showed only the end of a query).
            val listPaneWidth = (windowWidthDp * 0.42f).coerceIn(440.dp, 520.dp)
            val defaultShellShape = remember { RoundedCornerShape(24.dp) }
            val backShellShapeCache = remember { PredictiveBackShellShapeCache() }

            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .widthIn(max = if (listDetail) 1200.dp else 720.dp)
                    .fillMaxWidth()
                    // Nearly edge to edge: just enough margin to keep the panel's rounded outline on screen.
                    .padding(horizontal = 4.dp)
                    .padding(bottom = 16.dp)
                    // Starts below the status bar on every screen. Without a camera cutout up there (a phone on its
                    // side, a 4:3 inner screen), only the cutout was padded and the panel ran up under the status
                    // bar, the results cut off beneath its icons.
                    .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
                    .graphicsLayer {
                        val progress = overlayProgressAnim.value.coerceIn(0.001f, 1f)
                        val backProg = predictiveBackProgress.value.coerceIn(0f, 1f)
                        val exit = backExitProgress.value.coerceIn(0f, 1f)
                        val shellCornerRadius = androidx.compose.ui.unit.lerp(24.dp, 32.dp, backProg)
                        // Material 3 predictive back for full-screen surfaces: toward 90% while dragging, then on
                        // release on down to about 80% as it leaves.
                        val predictiveScale = (1f - backProg * 0.10f) * (1f - exit * 0.12f)
                        scaleX = predictiveScale
                        scaleY = predictiveScale

                        // Follows the swipe toward the side it came from (Material: a twentieth of the width less
                        // 8 dp), then carries on that way out of view.
                        val direction = if (predictiveBackEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
                        val gestureShiftPx = (size.width / 20f - 8.dp.toPx()).coerceAtLeast(0f)
                        translationX = direction * (backProg * gestureShiftPx + exit * size.width * 0.12f)

                        transformOrigin = TransformOrigin(0.5f, 0.5f)
                        alpha = if (exitingByBack) (1f - exit) else (progress * (1f - backProg * 0.15f)).coerceIn(0f, 1f)
                        // As it opens the keyboard rises and the panel's height changes on every frame: faded as one
                        // offscreen picture it took a new full-panel buffer each frame (over 100 MB of them, kept for
                        // seconds). Each drawing takes the fade itself then; predictive back keeps the one picture.
                        compositingStrategy = if (backProg == 0f && exit == 0f) CompositingStrategy.ModulateAlpha else CompositingStrategy.Auto
                        shape = if (backProg == 0f) defaultShellShape else backShellShapeCache.shapeFor(shellCornerRadius)
                        clip = true
                    }
                    .then(
                        if (settingsState.bottomSearch) {
                            val outlineColor = MaterialTheme.colorScheme.outlineVariant
                            Modifier
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = surfaceAlpha))
                                .drawWithCache {
                                    val strokePx = 1.dp.toPx()
                                    val halfStroke = strokePx / 2f
                                    val borderStroke = androidx.compose.ui.graphics.drawscope.Stroke(width = strokePx)
                                    val borderTopLeft = androidx.compose.ui.geometry.Offset(halfStroke, halfStroke)
                                    val borderSize = androidx.compose.ui.geometry.Size(
                                        (size.width - strokePx).coerceAtLeast(0f),
                                        (size.height - strokePx).coerceAtLeast(0f)
                                    )
                                    val baseRadiusPx = 24.dp.toPx() - halfStroke
                                    val maxRadiusPx = 32.dp.toPx() - halfStroke
                                    onDrawWithContent {
                                        drawContent()
                                        // Follows the layer clip's predictive-back radius (read in draw, so
                                        // the gesture never recomposes); a fixed 24dp outline lost its corners.
                                        val backProg = predictiveBackProgress.value.coerceIn(0f, 1f)
                                        val radius = baseRadiusPx + (maxRadiusPx - baseRadiusPx) * backProg
                                        drawRoundRect(
                                            color = outlineColor,
                                            topLeft = borderTopLeft,
                                            size = borderSize,
                                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(radius, radius),
                                            style = borderStroke
                                        )
                                    }
                                }
                        } else {
                            Modifier.background(Color.Transparent)
                        }
                    )
                    // Taps on empty panel space dismiss the soft keyboard while staying inside the overlay. A plain
                    // gesture, not clickable(): clickable merged every result without its own action into one TalkBack button.
                    .pointerInput(focusManager, keyboardController, ui) {
                        detectTapGestures {
                            if (!ui.isKeyboardDismissedByUser) {
                                ui.isKeyboardDismissedByUser = true
                                focusManager.clearFocus(force = true)
                                keyboardController?.hide()
                            }
                        }
                    }
            ) {
                
                // The search bar, quick apps and results: the whole panel on a phone, the start pane on a large screen.
                val searchColumnContent = @Composable { columnModifier: Modifier ->
                    Column(
                        modifier = columnModifier.semantics { isTraversalGroup = true },
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        val contentOffsetPx = with(density) { 20.dp.toPx() }
                        if (!settingsState.bottomSearch) {
                            Spacer(modifier = Modifier.height(if (themeMode.isFullChristmas) 44.dp else if (themeMode.isFestive) 32.dp else 8.dp))
                            Box(modifier = Modifier.graphicsLayer {
                                val p = if (exitingByBack) 1f else overlayProgressAnim.value.coerceIn(0f, 1f)
                                alpha = p
                                translationY = (1f - p) * contentOffsetPx
                            }) { searchBarContent() }
                            Box(modifier = Modifier.graphicsLayer {
                                val p = if (exitingByBack) 1f else overlayProgressAnim.value.coerceIn(0f, 1f)
                                val a = (p - 0.1f).coerceIn(0f, 0.9f) / 0.9f
                                alpha = a
                                translationY = (1f - a) * contentOffsetPx
                            }) { quickAppPanelContent() }
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .then(if (!isKeyboardDisabled) Modifier.windowInsetsPadding(WindowInsets.ime) else Modifier)
                                    .graphicsLayer {
                                        val p = if (exitingByBack) 1f else overlayProgressAnim.value.coerceIn(0f, 1f)
                                        val a = (p - 0.2f).coerceIn(0f, 0.8f) / 0.8f
                                        alpha = a
                                        // Its height follows the keyboard as it rises, as the panel's does.
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                        translationY = (1f - a) * contentOffsetPx
                                    }
                            ) {
                                searchResultsContent()
                            }
                        } else {
                            // Keep TalkBack traversal logical (Search Bar -> Quick Apps -> Results) even when the bar sits at the bottom.
                            Box(modifier = Modifier
                                .weight(1f)
                                .semantics {
                                    isTraversalGroup = true
                                    traversalIndex = 2f
                                }
                                .graphicsLayer {
                                val p = if (exitingByBack) 1f else overlayProgressAnim.value.coerceIn(0f, 1f)
                                val a = (p - 0.2f).coerceIn(0f, 0.8f) / 0.8f
                                alpha = a
                                // Its height follows the keyboard as it rises, as the panel's does.
                                compositingStrategy = CompositingStrategy.ModulateAlpha
                                translationY = -(1f - a) * contentOffsetPx
                            }
                                // Android 18 progressive blur: dissolves words as they scroll under the bottom search pill
                                // and as they leave at the top, evaluated in draw without nesting two LazyColumn passes.
                                .progressiveEdgeBlur(
                                    topEnabled = { searchResultsListState.canScrollBackward },
                                    bottomEnabled = { searchResultsListState.canScrollForward },
                                    edgeHeight = 18.dp,
                                    maxBlur = 10.dp
                                )
                            ) {
                                searchResultsContent()
                            }
                            Box(modifier = Modifier
                                .semantics {
                                    isTraversalGroup = true
                                    traversalIndex = 1f
                                }
                                .graphicsLayer {
                                val p = if (exitingByBack) 1f else overlayProgressAnim.value.coerceIn(0f, 1f)
                                val a = (p - 0.1f).coerceIn(0f, 0.9f) / 0.9f
                                alpha = a
                                translationY = -(1f - a) * contentOffsetPx
                            }) { quickAppPanelContent() }
                            Box(modifier = Modifier
                                .semantics {
                                    isTraversalGroup = true
                                    traversalIndex = 0f
                                }
                                .graphicsLayer {
                                val p = if (exitingByBack) 1f else overlayProgressAnim.value.coerceIn(0f, 1f)
                                alpha = p
                                translationY = -(1f - p) * contentOffsetPx
                            }) { searchBarContent() }
                        }
                    }
                }
                // One column that moves between the two layouts as the window crosses the list-and-detail width (a
                // foldable opening, a window resized), so the search field, what it holds and the results' own state
                // (a reported answer stays hidden) carry over instead of being built again. It always draws with the
                // latest values.
                val currentSearchColumn by rememberUpdatedState(searchColumnContent)
                val searchColumn = remember { movableContentOf { columnModifier: Modifier -> currentSearchColumn(columnModifier) } }
                // The field had the keyboard before the move, so it keeps it after, as the overlay's own rules say.
                LaunchedEffect(listDetail) {
                    if (windowInfo.isWindowFocused && transitionState.targetState && !isKeyboardDisabled && !showTutorial &&
                        !isKeyboardDismissedByUser && !voice.active && !viewModel.calculatorKeyboard.value
                    ) {
                        try {
                            focusRequester.requestFocus()
                        } catch (_: Exception) {}
                    }
                }
                if (themeMode.isFullChristmas) {
                    com.pixel.intelligentsearch.core.ui.FestiveSnowfallOverlay(isPaused = overlayPaused)
                }
                if (themeMode.isFestive) {
                    val treeSize = if (themeMode.isFullChristmas) 52.dp else 44.dp
                    if (settingsState.bottomSearch) {
                        // Two clean top-corner flanking trees stay visible above the keyboard & Quick Apps
                        // without bleeding through translucent Quick Apps pills near the bottom bar.
                        val topTreePad = if (themeMode.isFullChristmas) 44.dp else 32.dp
                        com.pixel.intelligentsearch.core.ui.FestiveChristmasTree(
                            size = treeSize,
                            ornate = themeMode.isFullChristmas,
                            isPaused = overlayPaused,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .padding(start = 12.dp, top = topTreePad)
                        )
                        com.pixel.intelligentsearch.core.ui.FestiveChristmasTree(
                            size = treeSize,
                            ornate = themeMode.isFullChristmas,
                            isPaused = overlayPaused,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(end = 12.dp, top = topTreePad)
                        )
                    } else {
                        com.pixel.intelligentsearch.core.ui.FestiveChristmasTree(
                            size = treeSize,
                            ornate = themeMode.isFullChristmas,
                            isPaused = overlayPaused,
                            modifier = Modifier
                                .align(Alignment.BottomStart)
                                .padding(start = 12.dp, bottom = 12.dp)
                        )
                        com.pixel.intelligentsearch.core.ui.FestiveChristmasTree(
                            size = treeSize,
                            ornate = themeMode.isFullChristmas,
                            isPaused = overlayPaused,
                            modifier = Modifier
                                .align(Alignment.BottomEnd)
                                .padding(end = 12.dp, bottom = 12.dp)
                        )
                    }
                }
                if (listDetail) {
                    Row(modifier = Modifier.fillMaxSize()) {
                        searchColumn(Modifier.width(listPaneWidth).fillMaxHeight())
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .then(
                                    if (!isKeyboardDisabled && !settingsState.bottomSearch) {
                                        Modifier.windowInsetsPadding(WindowInsets.ime)
                                    } else {
                                        Modifier
                                    }
                                )
                                .graphicsLayer {
                                    val p = if (exitingByBack) 1f else overlayProgressAnim.value.coerceIn(0f, 1f)
                                    val a = (p - 0.2f).coerceIn(0f, 0.8f) / 0.8f
                                    alpha = a
                                    translationY = (1f - a) * with(density) { 20.dp.toPx() }
                                }
                        ) {
                            OverlayDetailPane(sections)
                        }
                    }
                } else {
                    searchColumn(Modifier.fillMaxSize())
                }
                if (themeMode.isFestive) {
                    com.pixel.intelligentsearch.core.ui.FestiveStringLights(
                        dense = themeMode.isFullChristmas,
                        isPaused = overlayPaused,
                        modifier = Modifier.align(Alignment.TopCenter)
                    )
                }
            }
        }
        }

        // Today, opened from its button in the search bar, over the search. Edge to edge, outside the search's
        // keyboard padding: it pads for the system bars itself and has no field, so the keyboard leaving as it
        // opens doesn't resize it. It reads whether it is open and where its button is itself, so the screen doesn't
        // recompose on each frame the button slides down with the keyboard.
        TodayLayer(
            isOpen = { ui.todayOpen },
            closesAtOnce = { ui.todayClosesAtOnce },
            origin = { ui.todayOrigin },
            hiddenApps = settingsState.hiddenApps,
            recentSearches = distinctRecents,
            // Discover took the field's focus and the keyboard as it opened; closing gives them back as search opens
            // (Show Keyboard When Search Opens).
            onClose = {
                ui.todayOpen = false
                isKeyboardDismissedByUser = !keyboardUpOnOpen(prefs)
            },
            onSearch = { query ->
                ui.todayOpen = false
                isKeyboardDismissedByUser = !keyboardUpOnOpen(prefs)
                textFieldValue = androidx.compose.ui.text.input.TextFieldValue(query, androidx.compose.ui.text.TextRange(query.length))
                hasStartedTyping = true
                viewModel.onQueryChanged(query)
            },
            onOpenSettings = { onOpenSettings("appearance") },
            onOccludedChanged = { todayFullyOpaque = it }
        )

        HistoryClearedSnackbar(
            visible = showHistoryClearedSnackbar,
            bottomSearch = settingsState.bottomSearch,
            onUndo = {
                sensoryEngine.click(view)
                viewModel.undoClearSearchHistory()
                showHistoryClearedSnackbar = false
            },
            modifier = Modifier.align(Alignment.BottomCenter)
        )

        if (showTutorial) {
            TutorialSpotlightOverlay(
                prefs = prefs,
                stepsInfo = OverlayTutorialSteps,
                onComplete = {
                    if (prefs[SettingsManager.TUTORIAL_STEP] >= TutorialManager.TOTAL_STEPS - 1) {
                        TutorialManager.completeTutorial(prefs)
                    }
                    showTutorial = false
                },
                onStepAdvance = { step ->
                    if (step == TutorialManager.FIRST_SETTINGS_STEP) onOpenSettings("main")
                }
            )
        }

        if (showTorInstallPopup) {
            TorBrowserInstallDialog(
                onDismiss = { showTorInstallPopup = false }
            )
        }

    }
    // Over everything: the app being opened, growing out of its icon.
    AppOpeningLayer(appOpenings)
    }
}

/** A finger still this long (ms) before it lifts lets the panel go with no speed: a release, not a fling. */
private const val STILL_BEFORE_RELEASE_MS = 40L

/** Tracks an in-flight predictive-back exit so resuming the overlay cancels it before `goToHomeScreen` runs. */
private class BackExitController {
    var job: kotlinx.coroutines.Job? = null
    val generation = java.util.concurrent.atomic.AtomicInteger()
}

/** Caches the overlay backdrop's vertical gradient brush across redraws while [color] and [baseAlpha] are unchanged. */
private class ScrimBrushCache {
    private var lastColor: Color = Color.Unspecified
    private var lastAlpha: Float = Float.NaN
    private var brush: androidx.compose.ui.graphics.Brush? = null

    fun brushFor(color: Color, baseAlpha: Float): androidx.compose.ui.graphics.Brush {
        val cached = brush
        if (cached != null && color == lastColor && baseAlpha == lastAlpha) return cached
        return androidx.compose.ui.graphics.Brush.verticalGradient(
            colors = listOf(
                color.copy(alpha = (baseAlpha * 1.05f).coerceIn(0f, 1f)),
                color.copy(alpha = baseAlpha),
                color.copy(alpha = (baseAlpha * 0.95f).coerceIn(0f, 1f))
            )
        ).also {
            lastColor = color
            lastAlpha = baseAlpha
            brush = it
        }
    }
}

/** Caches the predictive-back panel [RoundedCornerShape] while its animated corner radius is unchanged (e.g. exit). */
private class PredictiveBackShellShapeCache {
    private var lastRadius = androidx.compose.ui.unit.Dp.Unspecified
    private var shape: RoundedCornerShape? = null

    fun shapeFor(radius: androidx.compose.ui.unit.Dp): RoundedCornerShape {
        val cached = shape
        if (cached != null && radius == lastRadius) return cached
        return RoundedCornerShape(radius).also {
            lastRadius = radius
            shape = it
        }
    }
}

/**
 * Bucket-caches [androidx.compose.ui.graphics.BlurEffect] across discrete radius steps during app-launch
 * animations so each animation frame reuses an existing native RenderEffect instead of allocating per frame.
 */
private class OpeningBlurEffectCache(private val steps: Int = 14) {
    private var cachedMaxRadiusPx = -1f
    private var effects: Array<androidx.compose.ui.graphics.RenderEffect?> = arrayOfNulls(steps + 1)

    fun effectFor(maxRadiusPx: Float, progress: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (progress <= 0.01f || maxRadiusPx <= 0f) return null
        if (maxRadiusPx != cachedMaxRadiusPx) {
            cachedMaxRadiusPx = maxRadiusPx
            effects = arrayOfNulls(steps + 1)
        }
        val bucket = (progress.coerceIn(0f, 1f) * steps + 0.5f).toInt().coerceIn(1, steps)
        return effects[bucket] ?: run {
            val radius = maxRadiusPx * (bucket.toFloat() / steps)
            androidx.compose.ui.graphics.BlurEffect(
                radius,
                radius,
                androidx.compose.ui.graphics.TileMode.Decal
            ).also {
                effects[bucket] = it
            }
        }
    }
}
