package com.pixel.intelligentsearch.feature.search

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.widget.Toast
import androidx.activity.BackEventCompat
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableIntState
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.SoftwareKeyboardController
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.IntelligentSearchSettings
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.haptics.rememberScrollDetentController
import com.pixel.intelligentsearch.core.haptics.rememberTactileSonicEngine
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.ui.WindowFramePacing
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.core.ui.progressiveEdgeBlur
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.TorBrowserInstallDialog
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.search.today.TodayLayer
import com.pixel.intelligentsearch.feature.settings.SettingsViewModel
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.feature.settings.TutorialSpotlightOverlay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Material 3 emphasized-accelerate: a quick, committed exit. */
private val EmphasizedAccelerate = CubicBezierEasing(0.3f, 0f, 0.8f, 0.15f)

/** How long the panel takes to leave after a swipe to home is released. */
private const val BACK_EXIT_MS = 200

/** How far a whole Back swipe carries search toward the bar it came from; letting go takes it the rest of the way. */
private const val BACK_TOWARD_BAR = 0.45f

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
    isKeyboardDisabled: Boolean = false,
    /** The home screen's search bar this was opened from, which search grows out of; null from anywhere else. */
    barOrigin: BarOrigin? = null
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
    val savedTodayOpen = rememberSaveable { mutableStateOf(false) }
    val ui = remember {
        OverlayUiState(savedHasStartedTyping, savedKeyboardDismissed, initialQuery = uiState.query, todayOpenState = savedTodayOpen)
    }
    val launchChooseFolder = rememberChooseFolderLauncher(prefs)
    DisposableEffect(ui, launchChooseFolder) {
        ui.launchChooseFolder = launchChooseFolder
        onDispose {
            if (ui.launchChooseFolder === launchChooseFolder) ui.launchChooseFolder = null
        }
    }

    val density = LocalDensity.current
    val coroutineScope = rememberCoroutineScope()
    val sensoryEngine = rememberTactileSonicEngine()
    val view = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val session = rememberOverlaySessionState(prefs = prefs, sensoryEngine = sensoryEngine, barOrigin = barOrigin)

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
            session.spokenQuery = text
        },
        onProblem = { message ->
            Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
            // Voice is over without words, so the keyboard follows Show Keyboard When Search Opens.
            ui.isKeyboardDismissedByUser = !keyboardUpOnOpen(prefs)
        },
    )

    val actions = rememberOverlayActions(
        context = context,
        prefs = prefs,
        view = view,
        coroutineScope = coroutineScope,
        sensoryEngine = sensoryEngine,
        focusManager = focusManager,
        keyboardController = keyboardController,
        viewModel = viewModel,
        ui = ui,
        session = session,
        voice = voice,
        settingsState = settingsState,
        appWeight = appWeight,
        webWeight = webWeight,
        contactWeight = contactWeight,
        fileWeight = fileWeight,
        suggestionsEnabled = suggestionsEnabled,
        onOpenSettings = onOpenSettings,
        onLaunchApp = onLaunchApp
    )

    SearchOverlayLifecycleEffects(
        context = context,
        prefs = prefs,
        view = view,
        coroutineScope = coroutineScope,
        sensoryEngine = sensoryEngine,
        focusManager = focusManager,
        keyboardController = keyboardController,
        viewModel = viewModel,
        uiState = uiState,
        settingsState = settingsState,
        calculatorKeyboard = calculatorKeyboard,
        isKeyboardDisabled = isKeyboardDisabled,
        ui = ui,
        session = session,
        voice = voice,
        actions = actions
    )

    // derivedStateOf so this only recomposes when the overlay crosses fully-hidden, not on
    // every frame of the open/close animation.
    val overlayFullyHidden by remember { derivedStateOf { session.overlayProgressAnim.value <= 0.001f } }
    val overlayPaused = overlayFullyHidden || session.todayFullyOpaque

    val windowSize = LocalWindowInfo.current.containerSize
    val windowWidthDp = with(density) { windowSize.width.toDp() }
    val windowHeightDp = with(density) { windowSize.height.toDp() }
    val posture = com.pixel.intelligentsearch.core.ui.rememberEffectiveFoldablePosture()
    val listDetail = useListDetailLayout(posture, windowWidthDp.value, windowHeightDp.value)

    val sections = rememberOverlayScope(
        context = context,
        prefs = prefs,
        viewModel = viewModel,
        uiState = uiState,
        settingsState = settingsState,
        queryConfirmed = queryConfirmed,
        ui = ui,
        session = session,
        voice = voice,
        actions = actions,
        onOpenSettings = onOpenSettings,
        searchProviderName = searchProviderName,
        appWeight = appWeight,
        webWeight = webWeight,
        contactWeight = contactWeight,
        fileWeight = fileWeight,
        suggestionsEnabled = suggestionsEnabled,
        overlayPaused = overlayPaused,
        listDetail = listDetail
    )

    val maxDragDistance = with(density) { 400.dp.toPx() }
    val canDragDismiss by rememberUpdatedState(!session.showTutorial && !ui.todayOpen && ui.quickLookFile == null)
    val openingBlurPx = with(density) { 28.dp.toPx() }
    val openingBlurCache = remember { OpeningBlurEffectCache() }

    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    renderEffect = openingBlurCache.effectFor(openingBlurPx, session.appOpenings.progress)
                }
                .recordLaunchOrigin(session.launchOrigin)
                .overlayDismissDrag(
                    context = context,
                    view = view,
                    density = density,
                    maxDragDistance = maxDragDistance,
                    canDragDismiss = { canDragDismiss },
                    isKeyboardDisabled = isKeyboardDisabled,
                    coroutineScope = coroutineScope,
                    sensoryEngine = sensoryEngine,
                    focusManager = focusManager,
                    keyboardController = keyboardController,
                    viewModel = viewModel,
                    ui = ui,
                    session = session,
                    voice = voice
                )
                // Tap on the empty background closes the overlay. A plain gesture rather than clickable(): clickable
                // made the whole overlay one merged accessibility node (TalkBack read it as a single button, and the
                // tutorial's pane title inside it crashed). Children's own clicks consume the tap first, as before.
                .pointerInput(session.showTutorial) {
                    detectTapGestures(onTap = { if (!session.showTutorial) actions.closeOverlay() })
                },
            contentAlignment = Alignment.BottomCenter
        ) {
            SearchOverlayBackdrop(
                settingsState = settingsState,
                overlayProgressAnim = session.overlayProgressAnim,
                predictiveBackProgress = session.predictiveBackProgress,
                overlayPaused = overlayPaused
            )

            CompositionLocalProvider(LocalOverlayPaused provides overlayPaused) {
                SearchOverlayPanelContainer(
                    settingsState = settingsState,
                    isKeyboardDisabled = isKeyboardDisabled,
                    windowWidthDp = windowWidthDp,
                    posture = posture,
                    listDetail = listDetail,
                    density = density,
                    focusManager = focusManager,
                    keyboardController = keyboardController,
                    viewModel = viewModel,
                    ui = ui,
                    session = session,
                    voice = voice,
                    sections = sections,
                    overlayPaused = overlayPaused
                )
            }

            SearchOverlayAuxiliaryLayers(
                prefs = prefs,
                view = view,
                sensoryEngine = sensoryEngine,
                viewModel = viewModel,
                settingsState = settingsState,
                sections = sections,
                ui = ui,
                session = session,
                onOpenSettings = onOpenSettings
            )
        }
        // Over everything: the app being opened, growing out of its icon.
        AppOpeningLayer(session.appOpenings)
    }
}

@Stable
private class OverlaySessionState(
    val transitionState: MutableTransitionState<Boolean>,
    val hasEnteredState: MutableState<Boolean>,
    val overlayProgressAnim: Animatable<Float, AnimationVector1D>,
    val predictiveBackProgress: Animatable<Float, AnimationVector1D>,
    val backExitProgress: Animatable<Float, AnimationVector1D>,
    val growth: BarGrowth,
    val exitingByBackState: MutableState<Boolean>,
    val backExit: BackExitController,
    val predictiveBackEdgeState: MutableIntState,
    val focusRequester: FocusRequester,
    val searchResultsListState: LazyListState,
    val launchOrigin: LaunchOrigin,
    val launchIcons: LaunchIcons,
    val appOpenings: AppOpenings,
    val showTutorialState: MutableState<Boolean>,
    val spokenQueryState: MutableState<String?>,
    val todayFullyOpaqueState: MutableState<Boolean>
) {
    val isOpening: Boolean get() = transitionState.targetState
    var hasEntered: Boolean by hasEnteredState
    var exitingByBack: Boolean by exitingByBackState
    var predictiveBackEdge: Int by predictiveBackEdgeState
    var showTutorial: Boolean by showTutorialState
    var spokenQuery: String? by spokenQueryState
    var todayFullyOpaque: Boolean by todayFullyOpaqueState
}

@Composable
private fun rememberOverlaySessionState(
    prefs: SharedPreferences,
    sensoryEngine: TactileSonicEngine,
    barOrigin: BarOrigin?
): OverlaySessionState {
    val transitionState = remember { MutableTransitionState(false).apply { targetState = true } }
    // Overlay expansion progress. A fresh open starts at 0 and plays the entrance (scrim, panel, then search bar,
    // quick apps and results rising in turn); returning from an app snaps to 1, so it is instant and never transparent.
    // Rebuilt after it has opened (a change on the phone), the overlay is already open and doesn't play it again.
    val hasEnteredState = rememberSaveable { mutableStateOf(false) }
    val overlayProgressAnim = remember { Animatable(if (hasEnteredState.value) 1f else 0f) }
    val windowSize = LocalWindowInfo.current.containerSize
    val growth = remember(barOrigin, overlayProgressAnim) { BarGrowth(barOrigin, windowSize, overlayProgressAnim) }
    SideEffect { growth.window = windowSize }
    val predictiveBackProgress = remember { Animatable(0f) }
    // Swipe-to-home after release: 0 to 1 as the panel shrinks and slides away. While it runs the panel moves as
    // one piece (its contents skip their own entrance and exit motion).
    val backExitProgress = remember { Animatable(0f) }
    val exitingByBackState = remember { mutableStateOf(false) }
    val backExit = remember { BackExitController() }
    val predictiveBackEdgeState = remember { mutableIntStateOf(BackEventCompat.EDGE_LEFT) }
    val focusRequester = remember { FocusRequester() }
    val searchResultsListState = rememberLazyListState()
    rememberScrollDetentController(searchResultsListState, sensoryEngine)

    // Apps opened here grow out of the icon they were opened from into their splash screen, as from the launcher
    // (see AppOpeningLayer); with animations turned off in Android they simply open.
    val launchOrigin = remember { LaunchOrigin() }
    val launchIcons = remember { LaunchIcons() }
    val appOpenings = remember { AppOpenings() }

    val isForceTutorial = prefs[SettingsManager.DEBUG_UNLOCKED] && prefs[SettingsManager.FORCE_TUTORIAL]
    val showTutorialState = remember {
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
    val spokenQueryState = remember { mutableStateOf<String?>(null) }
    val todayFullyOpaqueState = remember { mutableStateOf(false) }

    return remember(
        transitionState, hasEnteredState, overlayProgressAnim, growth, predictiveBackProgress, backExitProgress,
        exitingByBackState, backExit, predictiveBackEdgeState, focusRequester, searchResultsListState,
        launchOrigin, launchIcons, appOpenings, showTutorialState, spokenQueryState, todayFullyOpaqueState
    ) {
        OverlaySessionState(
            transitionState = transitionState,
            hasEnteredState = hasEnteredState,
            overlayProgressAnim = overlayProgressAnim,
            predictiveBackProgress = predictiveBackProgress,
            backExitProgress = backExitProgress,
            growth = growth,
            exitingByBackState = exitingByBackState,
            backExit = backExit,
            predictiveBackEdgeState = predictiveBackEdgeState,
            focusRequester = focusRequester,
            searchResultsListState = searchResultsListState,
            launchOrigin = launchOrigin,
            launchIcons = launchIcons,
            appOpenings = appOpenings,
            showTutorialState = showTutorialState,
            spokenQueryState = spokenQueryState,
            todayFullyOpaqueState = todayFullyOpaqueState
        )
    }
}

@Stable
private class OverlayActions(
    val openApp: (String, android.os.UserHandle?, String?, LaunchSource, (AppLaunchOptions) -> Boolean) -> Unit,
    val performLaunch: (String, android.os.UserHandle?, String?, LaunchSource) -> Unit,
    val performAppLaunch: (AppItem, LaunchSource) -> Unit,
    val goToHomeScreen: () -> Unit,
    val launchWebSearch: (String) -> Unit,
    val openWebAddress: (String) -> Unit,
    val closeOverlay: () -> Unit,
    val submitQueryAction: (String, Boolean) -> Unit,
    val submitWhenSettled: suspend (String, Boolean) -> Unit,
    val answeredOnScreen: suspend (String) -> Boolean
)

@Composable
private fun rememberOverlayActions(
    context: Context,
    prefs: SharedPreferences,
    view: android.view.View,
    coroutineScope: CoroutineScope,
    sensoryEngine: TactileSonicEngine,
    focusManager: FocusManager,
    keyboardController: SoftwareKeyboardController?,
    viewModel: SearchViewModel,
    ui: OverlayUiState,
    session: OverlaySessionState,
    voice: OverlayVoice,
    settingsState: IntelligentSearchSettings,
    appWeight: Int,
    webWeight: Int,
    contactWeight: Int,
    fileWeight: Int,
    suggestionsEnabled: Boolean,
    onOpenSettings: (String) -> Unit,
    onLaunchApp: (packageName: String, user: android.os.UserHandle?, activityName: String?, launch: AppLaunchOptions?) -> Boolean
): OverlayActions {
    val animationsEnabled by com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()
    val iconTint = MaterialTheme.colorScheme.onSurfaceVariant
    val iconPack = settingsState.activeIconPack
    val openApp: (String, android.os.UserHandle?, String?, LaunchSource, (AppLaunchOptions) -> Boolean) -> Unit =
        remember(sensoryEngine, view, keyboardController, focusManager, animationsEnabled, iconTint, iconPack, viewModel, context, session, ui) {
            { packageName, user, activityName, from, startApp ->
                val icon = session.launchIcons.bounds(from.iconKeys)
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
                    val point = session.launchOrigin.point.takeIf { from.byTouch } ?: androidx.compose.ui.geometry.Offset(view.width / 2f, view.height / 2f)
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
                if (opening == null || session.appOpenings.begin(opening)) {
                    ui.hasStartedTyping = false
                    // The keyboard slides away as the app grows over the overlay.
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    // Touch tiles/rows already fired their bouncyClickable/expressiveRowClickable haptic.
                    if (!from.byTouch) sensoryEngine.appLaunch(view)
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

    val goToHomeScreen: () -> Unit = {
        ui.hasStartedTyping = false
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
        if (!settingsState.searchWeb) return@launchWebSearch
        ui.hasStartedTyping = false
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
                    if (!launchSafeIntent(context, launch.intent)) ui.showTorInstallPopup = true
                }
                else -> ui.showTorInstallPopup = true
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
                ui.showTorInstallPopup = true
                null
            }
        }
        if (intent == null) return@launchWebSearch
        viewModel.addSearchHistory(searchQuery)
        viewModel.onQueryChanged("")
        // A failed Tor launch must not fall back to a normal browser search.
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(engine)) {
            if (!launchSafeIntent(context, intent)) ui.showTorInstallPopup = true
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
            com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.NeedsTorBrowser -> ui.showTorInstallPopup = true
            com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.NotAWebAddress -> launchWebSearch(address)
        }
    }

    val closeOverlay: () -> Unit = {
        if (voice.active) voice.stop()
        ui.hasStartedTyping = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        val act = context.findActivity()
        if (act != null) {
            androidx.core.view.WindowCompat.getInsetsController(act.window, act.window.decorView)
                .hide(androidx.core.view.WindowInsetsCompat.Type.ime())
        }
        if (session.transitionState.targetState) {
            session.transitionState.targetState = false
        } else {
            viewModel.onQueryChanged("")
            finishWithoutTransition(act)
        }
    }

    // The one way to "go" once the results are in, for Enter and for the voice check button (OverlayEnterKey): a
    // bang goes to its site; otherwise the timer, alarm or reminder the query asks for runs when nothing about it was
    // guessed (enterAction; a guessed one waits for a tap), else the best match opens, then a typed web address, Quick
    // Launch, and finally a web search.
    val submitQuery: (String, Boolean) -> Unit = submit@{ submittedQuery, fromVoice ->
        val results = viewModel.uiState.value
        val apps = visibleAppsIn(results, settingsState.hiddenApps)
        val outcome = OverlayEnterKey.decide(
            query = submittedQuery,
            highlighted = null,
            phrasingAction = results.enterAction?.takeIf { it.intent != null },
            // A bang is an explicit request for that site: it must not be taken over by an app match or Quick Launch
            // ("!g maps" would otherwise open Maps). Gated on searchWeb so Web off stays 100% on-device.
            isBang = settingsState.searchWeb && submittedQuery.isNotEmpty() && viewModel.resolveBangIntent(submittedQuery) != null,
            scoped = results.scoped != null
        )
        when (outcome) {
            EnterOutcome.SearchWeb -> {
                if (settingsState.searchWeb) launchWebSearch(submittedQuery)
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
        val bestMatch = bestMatchIn(results, apps, settingsState, appWeight, contactWeight, fileWeight)
        // "@jo", "#tax", ">wifi": that kind's Best Match or first result opens. With none, what was typed ("@nasa",
        // "#1 song") is searched on the web as it stands; with only the marker typed, Enter does nothing.
        val scopedTarget = if (outcome == EnterOutcome.OpenScopedResult) {
            OverlayEnterKey.scopedTarget(results, bestMatch) ?: run {
                if (settingsState.searchWeb && !results.scoped?.rest.isNullOrEmpty()) launchWebSearch(submittedQuery)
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
                val setting = topSettingIn(results, apps, fromVoice, settingsState, suggestionsEnabled, appWeight, webWeight, contactWeight, fileWeight)
                when {
                    // A typed web address is a search the user typed, so it is kept.
                    results.instantAnswer?.iconType == "url" -> {
                        viewModel.addSearchHistory(submittedQuery)
                        openWebAddress(results.instantAnswer.title)
                    }
                    // Zero-syntax in-app search ("youtube sourdough", etc.): auto-launch on Enter only for
                    // unambiguous installed brands or after tapping a Best Match "Search in …" chip.
                    results.naturalAppSearch?.autoLaunchOnEnter == true -> {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        launchNaturalAppSearch(context, viewModel, ui, settingsState, results.naturalAppSearch)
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
                    settingsState.searchWeb -> launchWebSearch(submittedQuery)
                    else -> Unit
                }
            }
        }
    }

    // "Go" for Enter and the voice check button. Either can come before the results for the last letters or words
    // are in, and acting then opened the previous query's Best Match or Quick Launch app; so it waits for this query's
    // results first.
    val submitWhenSettled: suspend (String, Boolean) -> Unit = settle@{ query, fromVoice ->
        if (ui.enterTakenFor == query) return@settle
        ui.enterTakenFor = query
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
        val opens = results.enterAction?.intent != null ||
            (results.naturalAppSearch?.autoLaunchOnEnter == true && !VoiceAnswers.mayAnswer(results)) ||
            bestMatchIn(results, visibleAppsIn(results, settingsState.hiddenApps), settingsState, appWeight, contactWeight, fileWeight) != null ||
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

    val submitQueryAction: (String, Boolean) -> Unit = { query, fromVoice ->
        coroutineScope.launch { submitWhenSettled(query, fromVoice) }
    }

    return OverlayActions(
        openApp = openApp,
        performLaunch = performLaunch,
        performAppLaunch = performAppLaunch,
        goToHomeScreen = goToHomeScreen,
        launchWebSearch = launchWebSearch,
        openWebAddress = openWebAddress,
        closeOverlay = closeOverlay,
        submitQueryAction = submitQueryAction,
        submitWhenSettled = submitWhenSettled,
        answeredOnScreen = answeredOnScreen
    )
}

@Composable
private fun SearchOverlayLifecycleEffects(
    context: Context,
    prefs: SharedPreferences,
    view: android.view.View,
    coroutineScope: CoroutineScope,
    sensoryEngine: TactileSonicEngine,
    focusManager: FocusManager,
    keyboardController: SoftwareKeyboardController?,
    viewModel: SearchViewModel,
    uiState: SearchUiState,
    settingsState: IntelligentSearchSettings,
    calculatorKeyboard: Boolean,
    isKeyboardDisabled: Boolean,
    ui: OverlayUiState,
    session: OverlaySessionState,
    voice: OverlayVoice,
    actions: OverlayActions
) {
    LaunchedEffect(uiState.query) {
        if (uiState.query.isNotEmpty()) {
            ui.hasStartedTyping = true
        }
        // Composition can lag the typing, so only words other than the ones Enter took free it again.
        if (uiState.query != ui.enterTakenFor) ui.enterTakenFor = null
        // New words, new results: the keyboard's highlight and touch preview start again from the search field.
        ui.highlightedKey = null
        ui.previewedKey = null
        // uiState reaches composition asynchronously, so while typing it can still hold the query from a
        // few keystrokes ago. Adopting that stale echo overwrote the field and dropped characters; only
        // a value that is still the ViewModel's current query (an external change such as a clear,
        // bang chip or voice result) may replace what the user typed.
        if (uiState.query != ui.fieldText && uiState.query == viewModel.uiState.value.query) {
            ui.textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                text = uiState.query,
                selection = androidx.compose.ui.text.TextRange(uiState.query.length)
            )
        }
    }

    // The window blur fades in and out with the overlay rather than snapping (the home screen sharpens as the
    // panel leaves after a swipe home).
    val blurHost = remember(context) { context.findActivity() as? com.pixel.intelligentsearch.MainActivity }
    LaunchedEffect(blurHost) {
        val host = blurHost ?: return@LaunchedEffect
        snapshotFlow { session.overlayProgressAnim.value }.collect { host.setBlurFraction(it) }
    }
    LaunchedEffect(Unit) {
        val act = context.findActivity()
        val entrancePacing = WindowFramePacing.acquireHighRefreshRate(act)
        try {
            session.overlayProgressAnim.animateTo(1f, ExpressiveMotionTokens.Spatial.ExpressiveDefault())
        } finally {
            // Release strictly our own ref-counted handles so a fast dismiss drag or predictive back
            // started during the entrance window never drops out of 120 Hz mid-gesture.
            session.hasEntered = true
            entrancePacing.release()
            blurHost?.releaseOpenPacing()
        }
    }

    val isListScrollInProgress by remember { derivedStateOf { session.searchResultsListState.isScrollInProgress } }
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

    LaunchedEffect(uiState.mathResult) {
        if (!uiState.mathResult.isNullOrBlank()) {
            sensoryEngine.mathCalculation(view)
        }
    }

    // Five seconds, or longer when an accessibility service asks for more time to read and reach the Undo button.
    val accessibilityManager = androidx.compose.ui.platform.LocalAccessibilityManager.current
    LaunchedEffect(ui.showHistoryClearedSnackbar) {
        if (ui.showHistoryClearedSnackbar) {
            delay(
                accessibilityManager?.calculateRecommendedTimeoutMillis(
                    5000L, containsIcons = false, containsText = true, containsControls = true
                ) ?: 5000L
            )
            ui.showHistoryClearedSnackbar = false
        }
    }

    LaunchedEffect(session.isOpening) {
        if (session.isOpening) {
            if (session.hasEntered) session.overlayProgressAnim.snapTo(1f)
        } else {
            val act = context.findActivity()
            val dismissPacing = WindowFramePacing.acquireHighRefreshRate(act)
            try {
                sensoryEngine.overlayDismiss(view)
                val currentVel = session.overlayProgressAnim.velocity
                session.overlayProgressAnim.animateTo(
                    targetValue = 0f,
                    initialVelocity = currentVel,
                    animationSpec = ExpressiveMotionTokens.criticallyDampedSpring()
                )
                viewModel.onQueryChanged("")
                finishWithoutTransition(act)
            } finally {
                dismissPacing.release()
            }
        }
    }

    LaunchedEffect(session.showTutorial) {
        if (session.showTutorial) {
            keyboardController?.hide()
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
            val calcActive = viewModel.calculatorKeyboard.value && settingsState.searchCalculator
            ui.isKeyboardDismissedByUser = !keyboardUpOnOpen(prefs) || voice.active || viewModel.hasPendingVoiceRequest || calcActive
        }
        ui.closeQuickLook()
    }

    val voiceRequests by viewModel.voiceRequests.collectAsStateWithLifecycle()
    LaunchedEffect(voiceRequests) {
        // Each request is claimed once, so recreating the screen doesn't start listening again.
        if (!viewModel.takeVoiceRequest()) return@LaunchedEffect
        // A second gesture while already listening must not throw away the words heard so far.
        if (voice.active) return@LaunchedEffect
        session.spokenQuery = null
        ui.isKeyboardDismissedByUser = true
        voice.start()
    }

    // The check button's "go": once the results for the spoken words are in, an answer to them stays on screen; with
    // none, they are acted on exactly as Enter would. External launches wait for the orb's convergence beat so the
    // animation finishes visibly while local results compute in parallel underneath (0 ms wait if animations are off).
    val convergenceAnimsOn by rememberAnimationsEnabled()
    val convergenceThermal by ADPFThermalManager.sharedRawThermalThrottleLevel.collectAsStateWithLifecycle()
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(session.spokenQuery) {
        val spoken = session.spokenQuery ?: return@LaunchedEffect
        if (!actions.answeredOnScreen(spoken)) {
            val commitAt = voice.commitUptimeMs
            if (commitAt > 0L && convergenceAnimsOn && convergenceThermal < ADPFThermalManager.ThermalThrottleLevel.SEVERE) {
                val elapsed = android.os.SystemClock.uptimeMillis() - commitAt
                val remaining = (CONVERGENCE_EXTERNAL_LAUNCH_MS - elapsed).coerceIn(0L, CONVERGENCE_EXTERNAL_LAUNCH_MS)
                if (remaining > 0L) kotlinx.coroutines.delay(remaining)
            }
            // Abort external launch if the user typed, re-opened voice, opened Discover, backed out, or backgrounded.
            if (session.isOpening &&
                !session.exitingByBack &&
                !ui.todayOpen &&
                !voice.active &&
                lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) &&
                viewModel.uiState.value.query == spoken
            ) {
                actions.submitWhenSettled(spoken, true)
            }
        }
        session.spokenQuery = null
    }

    val windowInfo = LocalWindowInfo.current
    // Android hands the clipboard only to the app in focus, so its suggestions are read as the window gains focus:
    // on every open and every return from another app.
    LaunchedEffect(windowInfo.isWindowFocused) {
        if (windowInfo.isWindowFocused) viewModel.refreshClipboardActions()
    }
    // The keyboard never rises over the listening bar, Quick Look sheet, or in-app calculator keypad, and never steals focus from an active inline reply composer.
    // Intentionally omit ui.inlineComposerActive from keys so closing an inline reply never bounces the search keyboard back open.
    LaunchedEffect(windowInfo.isWindowFocused, session.isOpening, session.showTutorial, isKeyboardDisabled, ui.isKeyboardDismissedByUser, voice.active, calculatorKeyboard, settingsState.searchCalculator, ui.quickLookFile) {
        val calcActive = calculatorKeyboard && settingsState.searchCalculator
        if (voice.active || viewModel.hasPendingVoiceRequest || calcActive || ui.quickLookFile != null) {
            keyboardController?.hide()
        } else if (windowInfo.isWindowFocused && session.isOpening && !isKeyboardDisabled && !session.showTutorial && !ui.isKeyboardDismissedByUser && !ui.inlineComposerActive && !(viewModel.calculatorKeyboard.value && settingsState.searchCalculator)) {
            try {
                session.focusRequester.requestFocus()
            } catch (_: Exception) {}
        }
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                session.spokenQuery = null
            } else if (event == Lifecycle.Event.ON_PAUSE) {
                ui.hasStartedTyping = false
            } else if (event == Lifecycle.Event.ON_RESUME) {
                // What was typed is still there after a permission prompt or page the user comes back from (it is
                // cleared once search is left for good), and the engine's name stays under it as while typing.
                ui.hasStartedTyping = viewModel.uiState.value.query.isNotEmpty()
                ui.enterTakenFor = null
                // Resuming into a voice request (the assistant gesture) or calculator keypad keeps the keyboard down,
                // and so does Show Keyboard When Search Opens being off or coming back to the Discover Overlay.
                val voiceStarting = voice.active || viewModel.hasPendingVoiceRequest
                val calcActive = viewModel.calculatorKeyboard.value && settingsState.searchCalculator
                val keyboardStaysDown = !keyboardUpOnOpen(prefs) || ui.todayOpen || voiceStarting || calcActive
                if (!voice.active) ui.isKeyboardDismissedByUser = keyboardStaysDown
                if (keyboardStaysDown) {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                }
                // Each return brings quick apps, upcoming events, contacts, shortcuts and files up to date.
                viewModel.reloadOnResume()
                viewModel.refreshAppUsage()
                viewModel.refreshStaleIndexes()
                val forceTut = prefs[SettingsManager.DEBUG_UNLOCKED] && prefs[SettingsManager.FORCE_TUTORIAL]
                if (forceTut) {
                    TutorialManager.resetForForceTutorial(prefs)
                    session.showTutorial = true
                } else {
                    val active = TutorialManager.isTutorialActive(prefs)
                    val step = prefs[SettingsManager.TUTORIAL_STEP]
                    if (active && step >= TutorialManager.FIRST_SETTINGS_STEP) {
                        TutorialManager.completeTutorial(prefs)
                        session.showTutorial = false
                    } else {
                        session.showTutorial = active
                    }
                }

                session.backExit.generation.incrementAndGet()
                session.backExit.job?.cancel()
                session.backExit.job = null
                session.exitingByBack = false
                session.transitionState.targetState = true
                coroutineScope.launch {
                    session.predictiveBackProgress.snapTo(0f)
                    session.backExitProgress.snapTo(0f)
                    // The first resume belongs to the entrance animation; later ones (back from an app) are instant.
                    if (session.hasEntered) session.overlayProgressAnim.snapTo(1f)
                }

                if (session.showTutorial || ui.quickLookFile != null || voiceStarting || calcActive) {
                    keyboardController?.hide()
                } else if (!isKeyboardDisabled && !ui.isKeyboardDismissedByUser && !ui.inlineComposerActive) {
                    try {
                        session.focusRequester.requestFocus()
                    } catch (_: Exception) {}
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            // Rebuilt for a config change or non-finishing destruction (e.g., process death while stopped behind Settings
            // or screen-off): preserve the active query unless the activity is actually finishing.
            val act = context.findActivity()
            if (act == null || act.isFinishing) {
                ui.hasStartedTyping = false
                viewModel.onQueryChanged("")
            }
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    PredictiveBackHandler(enabled = !session.showTutorial) { progressFlow ->
        // Out of the bar, Back carries search back toward it as far as the swipe goes.
        val towardBar = session.growth.active && !ui.showTorInstallPopup
        var committed = false
        val backPacing = WindowFramePacing.acquireHighRefreshRate(context.findActivity())
        try {
            progressFlow.collect { backEvent ->
                session.predictiveBackEdge = backEvent.swipeEdge
                val fluidProgress = FastOutSlowInEasing.transform(backEvent.progress)
                if (towardBar) session.overlayProgressAnim.snapTo(1f - fluidProgress * BACK_TOWARD_BAR)
                else session.predictiveBackProgress.snapTo(fluidProgress)
            }
            if (ui.showTorInstallPopup) {
                ui.showTorInstallPopup = false
                session.predictiveBackProgress.animateTo(
                    targetValue = 0f,
                    animationSpec = ExpressiveMotionTokens.morphSpring()
                )
            } else if (towardBar) {
                committed = true
                session.spokenQuery = null
                actions.closeOverlay()
            } else {
                if (voice.active) voice.stop()
                session.spokenQuery = null
                keyboardController?.hide()
                ui.hasStartedTyping = false
                sensoryEngine.hapticEngine.performPredictiveBackHaptic(view)
                val exitGen = session.backExit.generation.incrementAndGet()
                committed = true
                session.exitingByBack = true
                val exitSpec = tween<Float>(BACK_EXIT_MS, easing = EmphasizedAccelerate)
                // The scrim and backdrop fade with the panel, which shrinks and slides out from where it was let go.
                session.backExit.job?.cancel()
                val job = coroutineScope.launch {
                    val fadeJob = launch { session.overlayProgressAnim.animateTo(0f, exitSpec) }
                    try {
                        session.backExitProgress.animateTo(1f, exitSpec)
                    } finally {
                        fadeJob.cancel()
                    }
                    if (session.backExit.generation.get() == exitGen) {
                        viewModel.onQueryChanged("")
                        ui.textFieldValue = androidx.compose.ui.text.input.TextFieldValue("")
                        finishWithoutTransition(context.findActivity())
                    }
                }
                session.backExit.job = job
                job.join()
            }
        } catch (_: java.util.concurrent.CancellationException) {
            if (!committed) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    sensoryEngine.hapticEngine.performPredictiveBackCancelHaptic(view)
                    if (towardBar) {
                        session.overlayProgressAnim.animateTo(1f, ExpressiveMotionTokens.morphSpring())
                    } else {
                        session.predictiveBackProgress.animateTo(
                            targetValue = 0f,
                            animationSpec = ExpressiveMotionTokens.morphSpring()
                        )
                    }
                }
            }
        } finally {
            backPacing.release()
        }
    }
}

@Composable
private fun rememberOverlayScope(
    context: Context,
    prefs: SharedPreferences,
    viewModel: SearchViewModel,
    uiState: SearchUiState,
    settingsState: IntelligentSearchSettings,
    queryConfirmed: Boolean,
    ui: OverlayUiState,
    session: OverlaySessionState,
    voice: OverlayVoice,
    actions: OverlayActions,
    onOpenSettings: (String) -> Unit,
    searchProviderName: String,
    appWeight: Int,
    webWeight: Int,
    contactWeight: Int,
    fileWeight: Int,
    suggestionsEnabled: Boolean,
    overlayPaused: Boolean,
    listDetail: Boolean
): OverlayScope {
    val distinctRecents = remember(uiState.recentSearches) { uiState.recentSearches.distinct() }
    val visibleApps = remember(uiState, settingsState.hiddenApps) { visibleAppsIn(uiState, settingsState.hiddenApps) }
    val bestMatch = remember(uiState, visibleApps, settingsState, appWeight, contactWeight, fileWeight) {
        bestMatchIn(uiState, visibleApps, settingsState, appWeight, contactWeight, fileWeight)
    }
    val bestMatchText = remember(bestMatch) {
        when (val match = bestMatch) {
            is ContactItem -> match.name
            is AppItem -> match.name
            is FileItem -> match.name
            else -> null
        }
    }
    val filteredContacts = remember(bestMatch, uiState.contacts) {
        if (bestMatch is ContactItem) uiState.contacts.filter { it != bestMatch } else uiState.contacts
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
    val filteredApps = remember(bestMatch, visibleApps) {
        if (bestMatch is AppItem) visibleApps.filter { it != bestMatch } else visibleApps
    }
    val filteredFiles = remember(bestMatch, uiState.files) {
        if (bestMatch is FileItem) uiState.files.filter { it != bestMatch } else uiState.files
    }

    // Share one notification-access check across At a Glance and Notification Search.
    val notificationAccessGranted = rememberNotificationAccessGranted()
    // Read here so the keyboard's stops and the results list see the same cards and notifications.
    val glanceItems = rememberGlanceItems(
        settingsState.hiddenApps,
        active = uiState.query.isEmpty() && !overlayPaused,
        notificationAccessGranted = notificationAccessGranted
    )
    // A search limited to one kind of result ("@jo") lists no notifications.
    val notificationHits = rememberNotificationHits(
        query = if (uiState.scoped == null) uiState.query else "",
        hiddenApps = settingsState.hiddenApps,
        notificationAccessGranted = notificationAccessGranted,
        recallDismissed = settingsState.recallDismissedNotifications
    )
    // Hoist one off-Main batch Person Hub resolution across all visible contacts, Best Match, and Detail Pane.
    val personHubs = rememberHoistedPersonHubs(
        contacts = if (settingsState.searchContacts) uiState.contacts else emptyList(),
        viewModel = viewModel,
        hiddenApps = settingsState.hiddenApps,
        searchFiles = settingsState.searchFiles,
        notificationAccessGranted = notificationAccessGranted
    )
    val enteredForIdleShaders = session.hasEntered || isRobolectricTest

    val sections = remember(viewModel, prefs, ui, session.focusRequester, voice, session.searchResultsListState, session.launchIcons) {
        OverlayScope(
            onOpenSettings = onOpenSettings,
            viewModel = viewModel,
            uiState = uiState,
            settingsState = settingsState,
            prefs = prefs,
            ui = ui,
            showTutorial = session.showTutorial,
            searchProviderName = searchProviderName,
            appWeight = appWeight,
            webWeight = webWeight,
            contactWeight = contactWeight,
            fileWeight = fileWeight,
            suggestionsEnabled = suggestionsEnabled,
            focusRequester = session.focusRequester,
            voice = voice,
            listState = session.searchResultsListState,
            performLaunch = actions.performLaunch,
            performAppLaunch = actions.performAppLaunch,
            launchIcons = session.launchIcons,
            openApp = actions.openApp,
            closeOverlay = actions.closeOverlay,
            launchWebSearch = actions.launchWebSearch,
            openWebAddress = actions.openWebAddress,
            submitQuery = actions.submitQueryAction,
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
            personHubs = personHubs,
            queryConfirmed = queryConfirmed,
            isListDetail = listDetail,
            hasEntered = enteredForIdleShaders
        )
    }
    sections.update(
        onOpenSettings = onOpenSettings,
        uiState = uiState,
        settingsState = settingsState,
        showTutorial = session.showTutorial,
        searchProviderName = searchProviderName,
        appWeight = appWeight,
        webWeight = webWeight,
        contactWeight = contactWeight,
        fileWeight = fileWeight,
        suggestionsEnabled = suggestionsEnabled,
        performLaunch = actions.performLaunch,
        performAppLaunch = actions.performAppLaunch,
        openApp = actions.openApp,
        closeOverlay = actions.closeOverlay,
        launchWebSearch = actions.launchWebSearch,
        openWebAddress = actions.openWebAddress,
        submitQuery = actions.submitQueryAction,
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
        personHubs = personHubs,
        queryConfirmed = queryConfirmed,
        isListDetail = listDetail,
        hasEntered = enteredForIdleShaders
    )
    return sections
}

@Composable
private fun SearchOverlayBackdrop(
    settingsState: IntelligentSearchSettings,
    overlayProgressAnim: Animatable<Float, AnimationVector1D>,
    predictiveBackProgress: Animatable<Float, AnimationVector1D>,
    overlayPaused: Boolean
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
                scrimCache.draw(this, scrimColor, baseAlpha)
            }
    )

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
}

@Composable
private fun SearchOverlayPanelContainer(
    settingsState: IntelligentSearchSettings,
    isKeyboardDisabled: Boolean,
    windowWidthDp: Dp,
    posture: com.pixel.intelligentsearch.core.ui.FoldablePosture,
    listDetail: Boolean,
    density: Density,
    focusManager: FocusManager,
    keyboardController: SoftwareKeyboardController?,
    viewModel: SearchViewModel,
    ui: OverlayUiState,
    session: OverlaySessionState,
    voice: OverlayVoice,
    sections: OverlayScope,
    overlayPaused: Boolean
) {
    val currentSearchBarContent by rememberUpdatedState<@Composable () -> Unit>({ OverlaySearchBar(sections) })
    val currentQuickAppPanelContent by rememberUpdatedState<@Composable () -> Unit>({ OverlayQuickAppPanel(sections) })
    val currentSearchResultsContent by rememberUpdatedState<@Composable () -> Unit>({ OverlaySearchResults(sections) })
    val currentDetailPaneContent by rememberUpdatedState<@Composable () -> Unit>({ OverlayDetailPane(sections) })
    val searchBarContent = remember { movableContentOf { currentSearchBarContent() } }
    val quickAppPanelContent = remember { movableContentOf { currentQuickAppPanelContent() } }
    val searchResultsContent = remember { movableContentOf { currentSearchResultsContent() } }
    val detailPaneContent = remember { movableContentOf { currentDetailPaneContent() } }
    val windowInfo = LocalWindowInfo.current
    val inlineComposerRegistry = remember(ui) {
        object : InlineComposerRegistry {
            override fun acquire(token: Any) = ui.acquireInlineComposer(token)
            override fun release(token: Any) = ui.releaseInlineComposer(token)
        }
    }

    androidx.compose.runtime.CompositionLocalProvider(LocalInlineComposerRegistry provides inlineComposerRegistry) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            // While the tutorial or Quick Look covers the screen, TalkBack can't reach or activate what lies beneath.
            .then(if (session.showTutorial || ui.quickLookFile != null) Modifier.clearAndSetSemantics {} else Modifier)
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
        val isShowWallpaper = settingsState.showWallpaper
        val surfaceAlpha = if (isShowWallpaper) ((100 - settingsState.backgroundTransparency) / 100f).coerceIn(0f, 1f) else 1f
        val layoutDirection = androidx.compose.ui.platform.LocalLayoutDirection.current
        val horizontalSafeInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
        val startInsetDp = with(density) { horizontalSafeInsets.getLeft(density, layoutDirection).toDp() }
        val endInsetDp = with(density) { horizontalSafeInsets.getRight(density, layoutDirection).toDp() }
        val availableWidthDp = (windowWidthDp - startInsetDp - endInsetDp).coerceAtLeast(0.dp)
        // Wide enough that the search bar keeps room for the words beside its buttons (a folded-open phone in
        // landscape gave it 360 dp, which showed only the end of a query). When a physical vertical fold crease is
        // present (unfolded Pixel Fold / Book posture), align the left & right panes cleanly around the hinge so
        // neither the search bar nor the detail pane ever crosses the crease.
        val maxPanelWidth = if (listDetail) 1200.dp else 720.dp
        val effectivePanelOuterWidth = minOf(availableWidthDp, maxPanelWidth)
        val panelInnerWidth = (effectivePanelOuterWidth - 8.dp).coerceAtLeast(0.dp)
        val panelStartOffsetDp = startInsetDp + ((availableWidthDp - effectivePanelOuterWidth) / 2f).coerceAtLeast(0.dp) + 4.dp
        val verticalHingeSplit = if (listDetail && posture.hasVerticalHinge) {
            posture.verticalSplit(
                containerWidthDp = panelInnerWidth,
                containerStartOffsetDp = panelStartOffsetDp,
                minGapDp = if (posture.isBookPosture) 24.dp else 16.dp,
                minLeftDp = 300.dp,
                minRightDp = 280.dp,
                allowWithoutHinge = false
            )
        } else {
            null
        }
        // On 640-839 dp foldable Book widths enabled solely by a vertical hinge, fall back to single-pane rather than
        // crossing the hinge with a 440 dp list pane if the hinge geometry leaves either half too narrow.
        val effectiveListDetail = if (listDetail && posture.hasVerticalHinge && windowWidthDp < 840.dp) {
            verticalHingeSplit != null
        } else {
            listDetail
        }
        val listPaneWidth = verticalHingeSplit?.leftWidth ?: (windowWidthDp * 0.42f).coerceIn(440.dp, 520.dp)
        val topInsetDp = with(density) { WindowInsets.statusBars.union(WindowInsets.displayCutout).getTop(density).toDp() }
        // Where the keyboard is going, not where it is on each frame of its way, so the layout switches once as it starts
        // to move. Read only in tabletop posture: elsewhere the keyboard must not recompose the panel.
        val imeTargetDp = if (posture.isTabletopPosture && !isKeyboardDisabled) {
            with(density) { WindowInsets.imeAnimationTarget.getBottom(density).toDp() }
        } else {
            0.dp
        }
        val tabletopSplit = if (posture.isTabletopPosture) {
            val navBottomDp = with(density) { WindowInsets.navigationBars.getBottom(density).toDp() }
            val bottomInsetDp = maxOf(imeTargetDp, navBottomDp)
            posture.tabletopSplit(
                containerHeightDp = (posture.windowHeightDp - topInsetDp - bottomInsetDp - 16.dp).coerceAtLeast(0.dp),
                containerTopOffsetDp = topInsetDp,
                minGapDp = 20.dp,
                minTopDp = 160.dp,
                minBottomDp = 156.dp
            )
        } else {
            null
        }
        val defaultShellShape = remember { RoundedCornerShape(24.dp) }
        val backShellShapeCache = remember { PredictiveBackShellShapeCache() }

        Box(
            modifier = Modifier
                .fillMaxHeight()
                .widthIn(max = if (effectiveListDetail) 1200.dp else 720.dp)
                .fillMaxWidth()
                // Nearly edge to edge: just enough margin to keep the panel's rounded outline on screen.
                .padding(horizontal = 4.dp)
                .padding(bottom = 16.dp)
                // Starts below the status bar on every screen. Without a camera cutout up there (a phone on its
                // side, a 4:3 inner screen), only the cutout was padded and the panel ran up under the status
                // bar, the results cut off beneath its icons.
                .windowInsetsPadding(WindowInsets.statusBars.only(WindowInsetsSides.Top))
                .then(with(session.growth) { Modifier.panelPlace() })
                .graphicsLayer {
                    val shell = session.growth.shell(this)
                    val progress = session.overlayProgressAnim.value.coerceIn(0.001f, 1f)
                    val backProg = session.predictiveBackProgress.value.coerceIn(0f, 1f)
                    val exit = session.backExitProgress.value.coerceIn(0f, 1f)
                    val shellCornerRadius = androidx.compose.ui.unit.lerp(24.dp, 32.dp, backProg)
                    // Material 3 predictive back for full-screen surfaces: toward 90% while dragging, then on
                    // release on down to about 80% as it leaves.
                    val predictiveScale = (1f - backProg * 0.10f) * (1f - exit * 0.12f)
                    scaleX = predictiveScale
                    scaleY = predictiveScale

                    // Follows the swipe toward the side it came from (Material: a twentieth of the width less
                    // 8 dp), then carries on that way out of view.
                    val direction = if (session.predictiveBackEdge == BackEventCompat.EDGE_LEFT) 1f else -1f
                    val gestureShiftPx = (size.width / 20f - 8.dp.toPx()).coerceAtLeast(0f)
                    translationX = direction * (backProg * gestureShiftPx + exit * size.width * 0.12f)

                    transformOrigin = TransformOrigin(0.5f, 0.5f)
                    alpha = when {
                        shell != null -> session.growth.panelAlpha()
                        session.exitingByBack -> 1f - exit
                        else -> (progress * (1f - backProg * 0.15f)).coerceIn(0f, 1f)
                    }
                    // As it opens the keyboard rises and the panel's height changes on every frame: faded as one
                    // offscreen picture it took a new full-panel buffer each frame (over 100 MB of them, kept for
                    // seconds). Each drawing takes the fade itself then; predictive back keeps the one picture.
                    compositingStrategy = if (backProg == 0f && exit == 0f) CompositingStrategy.ModulateAlpha else CompositingStrategy.Auto
                    shape = when {
                        shell != null -> PlacedOutline(shell)
                        backProg == 0f -> defaultShellShape
                        else -> backShellShapeCache.shapeFor(shellCornerRadius)
                    }
                    clip = true
                }
                .then(
                    if (settingsState.bottomSearch) {
                        val outlineColor = MaterialTheme.colorScheme.outlineVariant
                        val panelColor = MaterialTheme.colorScheme.surface.copy(alpha = surfaceAlpha)
                        Modifier
                            // Past its own edges too: growing, the panel can still reach below where it will end up.
                            .drawBehind {
                                val shell = session.growth.shell(this)
                                if (shell == null) drawRect(panelColor)
                                else drawRect(panelColor, androidx.compose.ui.geometry.Offset(shell.left, shell.top), androidx.compose.ui.geometry.Size(shell.width, shell.height))
                            }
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
                                    val shell = session.growth.shell(this)
                                    if (shell != null) {
                                        drawRoundRect(
                                            color = outlineColor,
                                            topLeft = androidx.compose.ui.geometry.Offset(shell.left + halfStroke, shell.top + halfStroke),
                                            size = androidx.compose.ui.geometry.Size((shell.width - strokePx).coerceAtLeast(0f), (shell.height - strokePx).coerceAtLeast(0f)),
                                            cornerRadius = shell.topLeftCornerRadius,
                                            style = borderStroke
                                        )
                                        return@onDrawWithContent
                                    }
                                    // Follows the layer clip's predictive-back radius (read in draw, so
                                    // the gesture never recomposes); a fixed 24dp outline lost its corners.
                                    val backProg = session.predictiveBackProgress.value.coerceIn(0f, 1f)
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
                        if (!ui.isKeyboardDismissedByUser || ui.inlineComposerActive) {
                            ui.isKeyboardDismissedByUser = true
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                        }
                    }
                }
        ) {
            val searchColumnContent = remember(
                settingsState.bottomSearch,
                themeMode,
                isKeyboardDisabled,
                session.exitingByBack,
                session.hasEntered,
                density,
                searchBarContent,
                quickAppPanelContent,
                searchResultsContent,
                voice,
                session.growth,
                session.searchResultsListState,
                tabletopSplit
            ) {
                @Composable { columnModifier: Modifier ->
                    SearchOverlayColumnBody(
                        bottomSearch = settingsState.bottomSearch,
                        themeMode = themeMode,
                        isKeyboardDisabled = isKeyboardDisabled,
                        exitingByBack = session.exitingByBack,
                        hasEntered = session.hasEntered,
                        density = density,
                        growth = session.growth,
                        searchResultsListState = session.searchResultsListState,
                        voice = voice,
                        searchBarContent = searchBarContent,
                        quickAppPanelContent = quickAppPanelContent,
                        searchResultsContent = searchResultsContent,
                        tabletopSplit = tabletopSplit,
                        modifier = columnModifier
                    )
                }
            }
            // One column that moves between the two layouts as the window crosses the list-and-detail width (a
            // foldable opening, a window resized), so the search field, what it holds and the results' own state
            // (a reported answer stays hidden) carry over instead of being built again. It always draws with the
            // latest values.
            val currentSearchColumn by rememberUpdatedState(searchColumnContent)
            val searchColumn = remember { movableContentOf { columnModifier: Modifier -> currentSearchColumn(columnModifier) } }
            // The field had the keyboard before the move, so it keeps it after, as the overlay's own rules say. In tabletop
            // posture hiding the keyboard is itself what moves the field, and must not bring the keyboard back.
            LaunchedEffect(effectiveListDetail, tabletopSplit != null) {
                val keyboardJustHidden = posture.isTabletopPosture && imeTargetDp <= 0.dp
                if (!keyboardJustHidden && windowInfo.isWindowFocused && session.isOpening && !isKeyboardDisabled && !session.showTutorial &&
                    !ui.isKeyboardDismissedByUser && !ui.inlineComposerActive && !voice.active &&
                    ui.quickLookFile == null && !viewModel.calculatorKeyboard.value
                ) {
                    try {
                        session.focusRequester.requestFocus()
                    } catch (_: Exception) {}
                }
            }
            if (themeMode.isFullChristmas) {
                com.pixel.intelligentsearch.core.ui.FestiveSnowfallOverlay(isPaused = overlayPaused)
            }
            if (tabletopSplit != null && effectiveListDetail) {
                // Wide Tabletop posture (e.g. Pixel 9 Pro Fold rotated 90° half-open on a desk):
                // Upper angled deck shows Results (left) + Detail Pane / At a Glance (right) facing the user;
                // lower flat deck houses Quick Apps + Search Bar comfortably below the horizontal fold crease.
                val contentOffsetPx = with(density) { 20.dp.toPx() }
                val edgeBlurReady = session.hasEntered || isRobolectricTest
                Column(modifier = Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(tabletopSplit.topHeight)
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .semantics {
                                    isTraversalGroup = true
                                    traversalIndex = 2f
                                }
                                .then(with(session.growth) { Modifier.part(after = 0.2f, slide = -contentOffsetPx, exiting = session.exitingByBack, resizes = true) })
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .progressiveEdgeBlur(
                                        topEnabled = { edgeBlurReady && session.searchResultsListState.canScrollBackward },
                                        bottomEnabled = { edgeBlurReady && session.searchResultsListState.canScrollForward },
                                        edgeHeight = 16.dp,
                                        maxBlur = 10.dp
                                    )
                            ) {
                                searchResultsContent()
                            }
                            OverlayVoiceOrbStage(voice = voice, modifier = Modifier.fillMaxSize())
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .then(with(session.growth) { Modifier.part(after = 0.2f, slide = contentOffsetPx, exiting = session.exitingByBack) })
                        ) {
                            detailPaneContent()
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(tabletopSplit.gapHeight)
                            .padding(horizontal = 24.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(1.dp)
                                .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.40f))
                        )
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .then(if (!isKeyboardDisabled && !settingsState.bottomSearch) Modifier.windowInsetsPadding(WindowInsets.ime) else Modifier),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = androidx.compose.foundation.layout.Arrangement.Bottom
                    ) {
                        Box(
                            modifier = Modifier
                                .widthIn(max = 640.dp)
                                .fillMaxWidth()
                                .semantics {
                                    isTraversalGroup = true
                                    traversalIndex = 1f
                                }
                                .then(with(session.growth) { Modifier.part(after = 0.1f, slide = -contentOffsetPx, exiting = session.exitingByBack) })
                        ) { quickAppPanelContent() }
                        Box(
                            modifier = Modifier
                                .widthIn(max = 640.dp)
                                .fillMaxWidth()
                                .semantics {
                                    isTraversalGroup = true
                                    traversalIndex = 0f
                                }
                                .then(with(session.growth) { Modifier.field(slide = -contentOffsetPx, exiting = session.exitingByBack) })
                        ) { searchBarContent() }
                    }
                }
            } else if (effectiveListDetail) {
                Row(modifier = Modifier.fillMaxSize()) {
                    searchColumn(Modifier.width(listPaneWidth).fillMaxHeight())
                    if (verticalHingeSplit != null) {
                        Box(
                            modifier = Modifier
                                .width(verticalHingeSplit.gapWidth)
                                .fillMaxHeight()
                                .padding(vertical = 20.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(1.dp)
                                    .fillMaxHeight()
                                    .background(
                                        MaterialTheme.colorScheme.outlineVariant.copy(
                                            alpha = if (posture.isBookPosture) 0.42f else 0.18f
                                        )
                                    )
                            )
                        }
                    }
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
                            .then(with(session.growth) { Modifier.part(after = 0.2f, slide = with(density) { 20.dp.toPx() }, exiting = session.exitingByBack) })
                    ) {
                        detailPaneContent()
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
}

@Composable
private fun SearchOverlayColumnBody(
    bottomSearch: Boolean,
    themeMode: com.pixel.intelligentsearch.core.theme.ThemeMode,
    isKeyboardDisabled: Boolean,
    exitingByBack: Boolean,
    hasEntered: Boolean,
    density: Density,
    growth: BarGrowth,
    searchResultsListState: LazyListState,
    voice: OverlayVoice,
    searchBarContent: @Composable () -> Unit,
    quickAppPanelContent: @Composable () -> Unit,
    searchResultsContent: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    tabletopSplit: com.pixel.intelligentsearch.core.ui.HorizontalPaneSplit? = null
) {
    Column(
        modifier = modifier.semantics { isTraversalGroup = true },
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        val contentOffsetPx = with(density) { 20.dp.toPx() }
        if (tabletopSplit != null) {
            // Tabletop posture (half-open horizontal hinge): results & voice orb sit comfortably on the upright
            // upper screen half, while Quick Apps and the Search Bar rest flat on the lower deck below the fold.
            val edgeBlurReady = hasEntered || isRobolectricTest
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(tabletopSplit.topHeight)
                    .semantics {
                        isTraversalGroup = true
                        traversalIndex = 2f
                    }
                    .then(with(growth) { Modifier.part(after = 0.2f, slide = -contentOffsetPx, exiting = exitingByBack, resizes = true) })
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .progressiveEdgeBlur(
                            topEnabled = { edgeBlurReady && searchResultsListState.canScrollBackward },
                            bottomEnabled = { edgeBlurReady && searchResultsListState.canScrollForward },
                            edgeHeight = 16.dp,
                            maxBlur = 10.dp
                        )
                ) {
                    searchResultsContent()
                }
                OverlayVoiceOrbStage(voice = voice, modifier = Modifier.fillMaxSize())
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(tabletopSplit.gapHeight)
                    .padding(horizontal = 24.dp),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(1.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
                )
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .then(if (!isKeyboardDisabled && !bottomSearch) Modifier.windowInsetsPadding(WindowInsets.ime) else Modifier),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Bottom
            ) {
                Box(
                    modifier = Modifier
                        .semantics {
                            isTraversalGroup = true
                            traversalIndex = 1f
                        }
                        .then(with(growth) { Modifier.part(after = 0.1f, slide = -contentOffsetPx, exiting = exitingByBack) })
                ) { quickAppPanelContent() }
                Box(
                    modifier = Modifier
                        .semantics {
                            isTraversalGroup = true
                            traversalIndex = 0f
                        }
                        .then(with(growth) { Modifier.field(slide = -contentOffsetPx, exiting = exitingByBack) })
                ) { searchBarContent() }
            }
        } else if (!bottomSearch) {
            Spacer(modifier = Modifier.height(if (themeMode.isFullChristmas) 30.dp else if (themeMode.isFestive) 24.dp else 8.dp))
            Box(modifier = Modifier.then(with(growth) { Modifier.field(slide = contentOffsetPx, exiting = exitingByBack) })) { searchBarContent() }
            Box(modifier = Modifier.then(with(growth) { Modifier.part(after = 0.1f, slide = contentOffsetPx, exiting = exitingByBack) })) { quickAppPanelContent() }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .then(if (!isKeyboardDisabled) Modifier.windowInsetsPadding(WindowInsets.ime) else Modifier)
                    .then(with(growth) { Modifier.part(after = 0.2f, slide = contentOffsetPx, exiting = exitingByBack, resizes = true) })
            ) {
                searchResultsContent()
                OverlayVoiceOrbStage(
                    voice = voice,
                    modifier = Modifier.fillMaxSize(),
                    featherTopEdge = true
                )
            }
        } else {
            // Keep TalkBack traversal logical (Search Bar -> Quick Apps -> Results) even when the bar sits at the bottom.
            val edgeBlurReady = hasEntered || isRobolectricTest
            Box(
                modifier = Modifier
                    .weight(1f)
                    .semantics {
                        isTraversalGroup = true
                        traversalIndex = 2f
                    }
                    .then(with(growth) { Modifier.part(after = 0.2f, slide = -contentOffsetPx, exiting = exitingByBack, resizes = true) })
            ) {
                // Keep progressiveEdgeBlur strictly on the scrollable results child so 120 Hz OverlayVoiceOrbStage
                // frames never re-trigger Android 18's masked edge-blur pass or blur the orb's outer silhouette.
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .progressiveEdgeBlur(
                            topEnabled = { edgeBlurReady && searchResultsListState.canScrollBackward },
                            bottomEnabled = { edgeBlurReady && searchResultsListState.canScrollForward },
                            edgeHeight = 18.dp,
                            maxBlur = 10.dp
                        )
                ) {
                    searchResultsContent()
                }
                OverlayVoiceOrbStage(voice = voice, modifier = Modifier.fillMaxSize())
            }
            Box(
                modifier = Modifier
                    .semantics {
                        isTraversalGroup = true
                        traversalIndex = 1f
                    }
                    .then(with(growth) { Modifier.part(after = 0.1f, slide = -contentOffsetPx, exiting = exitingByBack) })
            ) { quickAppPanelContent() }
            Box(
                modifier = Modifier
                    .semantics {
                        isTraversalGroup = true
                        traversalIndex = 0f
                    }
                    .then(with(growth) { Modifier.field(slide = -contentOffsetPx, exiting = exitingByBack) })
            ) { searchBarContent() }
        }
    }
}

@Composable
private fun BoxScope.SearchOverlayAuxiliaryLayers(
    prefs: SharedPreferences,
    view: android.view.View,
    sensoryEngine: TactileSonicEngine,
    viewModel: SearchViewModel,
    settingsState: IntelligentSearchSettings,
    sections: OverlayScope,
    ui: OverlayUiState,
    session: OverlaySessionState,
    onOpenSettings: (String) -> Unit
) {
    // Today, opened from its button in the search bar, over the search. Lazily mounted on first open so cold start
    // allocates zero TodayLayer state, BackHandler, or full-screen positioned Box until the user opens Discover.
    val initiallyTodayOpen = remember { ui.todayOpen }
    var todayMounted by remember { mutableStateOf(initiallyTodayOpen) }
    if (ui.todayOpen) todayMounted = true
    if (todayMounted) {
        val onTodayClose = remember(ui, prefs) {
            {
                ui.todayOpen = false
                ui.isKeyboardDismissedByUser = !keyboardUpOnOpen(prefs)
            }
        }
        val onTodaySearch = remember(ui, prefs, viewModel) {
            { query: String ->
                ui.todayOpen = false
                ui.isKeyboardDismissedByUser = !keyboardUpOnOpen(prefs)
                ui.textFieldValue = androidx.compose.ui.text.input.TextFieldValue(query, androidx.compose.ui.text.TextRange(query.length))
                ui.hasStartedTyping = true
                viewModel.onQueryChanged(query)
            }
        }
        val onTodayOpenSettings = remember(onOpenSettings) { { onOpenSettings("search_behavior") } }
        val onTodayOccludedChanged = remember(session) { { occluded: Boolean -> session.todayFullyOpaque = occluded } }
        TodayLayer(
            isOpen = { ui.todayOpen },
            closesAtOnce = { ui.todayClosesAtOnce },
            origin = { ui.todayOrigin },
            hiddenApps = settingsState.hiddenApps,
            recentSearches = sections.distinctRecents,
            // Discover took the field's focus and the keyboard as it opened; closing gives them back as search opens
            // (Show Keyboard When Search Opens).
            onClose = onTodayClose,
            onSearch = onTodaySearch,
            onOpenSettings = onTodayOpenSettings,
            onOccludedChanged = onTodayOccludedChanged,
            animateOpenFromClosed = !initiallyTodayOpen
        )
    }

    HistoryClearedSnackbar(
        visible = ui.showHistoryClearedSnackbar,
        bottomSearch = settingsState.bottomSearch,
        onUndo = {
            viewModel.undoClearSearchHistory()
            ui.showHistoryClearedSnackbar = false
        },
        modifier = Modifier.align(Alignment.BottomCenter)
    )

    if (session.showTutorial) {
        val focusManager = LocalFocusManager.current
        val keyboardController = LocalSoftwareKeyboardController.current
        // What was searched for on the Try It step goes with it.
        val clearTried = {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
            ui.hasStartedTyping = false
            ui.textFieldValue = androidx.compose.ui.text.input.TextFieldValue("")
            viewModel.onQueryChanged("")
        }
        TutorialSpotlightOverlay(
            prefs = prefs,
            stepsInfo = OverlayTutorialSteps,
            onComplete = {
                if (prefs[SettingsManager.TUTORIAL_STEP] >= TutorialManager.TOTAL_STEPS - 1) {
                    TutorialManager.completeTutorial(prefs)
                }
                session.showTutorial = false
                clearTried()
            },
            tryIt = {
                TutorialTryIt(
                    state = sections.uiState,
                    bestMatch = sections.bestMatch,
                    provider = sections.searchProviderName,
                    iconPack = settingsState.activeIconPack,
                    awaitResults = viewModel::awaitSearch,
                    onType = {
                        // Not a letter still on its way as the step was left.
                        if (session.showTutorial && prefs[SettingsManager.TUTORIAL_STEP] == TutorialManager.TRY_IT_STEP) {
                            ui.textFieldValue = it
                            viewModel.onQueryChanged(it.text)
                        }
                    }
                )
            },
            onBarTap = {
                try {
                    session.focusRequester.requestFocus()
                } catch (_: Exception) {}
                keyboardController?.show()
            },
            onStepAdvance = { step ->
                if (step == TutorialManager.SEARCH_BAR_STEP) clearTried()
                if (step == TutorialManager.FIRST_SETTINGS_STEP) onOpenSettings("main")
            }
        )
    }

    if (ui.showTorInstallPopup) {
        TorBrowserInstallDialog(
            onDismiss = { ui.showTorInstallPopup = false }
        )
    }

    val quickLookFile = ui.quickLookFile
    if (quickLookFile != null) {
        val qlContext = LocalContext.current
        val qlFocusManager = LocalFocusManager.current
        val qlKeyboardController = LocalSoftwareKeyboardController.current
        OverlayQuickLookSheet(
            file = quickLookFile,
            highlightQuery = ui.fieldText,
            prefs = prefs,
            from = ui.quickLookFrom,
            onDismiss = { ui.closeQuickLook() },
            onCopiedText = viewModel::suppressCopiedText,
            onRecordOpened = { viewModel.recordOpened(quickLookFile) },
            onOpenInApp = {
                ui.hasStartedTyping = false
                ui.isKeyboardDismissedByUser = true
                qlFocusManager.clearFocus(force = true)
                qlKeyboardController?.hide()
                viewModel.recordOpened(quickLookFile)
                ui.closeQuickLook()
                openFileResult(qlContext, prefs, quickLookFile)
            }
        )
    }
}

private fun Modifier.overlayDismissDrag(
    context: Context,
    view: android.view.View,
    density: Density,
    maxDragDistance: Float,
    canDragDismiss: () -> Boolean,
    isKeyboardDisabled: Boolean,
    coroutineScope: CoroutineScope,
    sensoryEngine: TactileSonicEngine,
    focusManager: FocusManager,
    keyboardController: SoftwareKeyboardController?,
    viewModel: SearchViewModel,
    ui: OverlayUiState,
    session: OverlaySessionState,
    voice: OverlayVoice
): Modifier = pointerInput(density) {
    val act = context.findActivity()
    // Single conflated channel avoids allocating a new coroutine + Job on every 120-240 Hz touch move.
    val dragSnaps = kotlinx.coroutines.channels.Channel<Float>(kotlinx.coroutines.channels.Channel.CONFLATED)
    var snapRunner: kotlinx.coroutines.Job? = null
    var settleJob: kotlinx.coroutines.Job? = null
    var dragPacing: WindowFramePacing.PacingHandle? = null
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
        if (isKeyboardDisabled || session.showTutorial || ui.inlineComposerActive) return
        ui.isKeyboardDismissedByUser = false
        try {
            session.focusRequester.requestFocus()
        } catch (_: Exception) {}
        keyboardController?.show()
    }
    fun ensureSnapRunner() {
        if (snapRunner?.isActive == true) return
        snapRunner = coroutineScope.launch {
            for (progress in dragSnaps) {
                session.overlayProgressAnim.snapTo(progress)
            }
        }
    }
    try {
        detectVerticalDragGestures(
            onDragStart = {
                if (!canDragDismiss()) {
                    dragActive = false
                    return@detectVerticalDragGestures
                }
                dragActive = true
                dragSeq++
                settleJob?.cancel()
                settleJob = null
                dragPacing?.release()
                dragPacing = WindowFramePacing.acquireHighRefreshRate(act)
                dragProgress = session.overlayProgressAnim.value
                pulled = false
                keyboardHiddenByDrag = false
                velocityTracker.resetTracking()
            },
            onDragEnd = {
                if (!dragActive) return@detectVerticalDragGestures
                dragActive = false
                val mySeq = dragSeq
                val pacingHandle = dragPacing
                dragPacing = null
                val commitThreshold = 0.75f
                val still = android.os.SystemClock.uptimeMillis() - lastMoveAt > STILL_BEFORE_RELEASE_MS
                val releaseVelocity = if (still) 0f else velocityTracker.calculateVelocity().y
                if (!pulled) {
                    if (dragProgress < 0.99f) {
                        settleJob = coroutineScope.launch {
                            try {
                                snapRunner?.cancel()
                                snapRunner = null
                                session.overlayProgressAnim.animateTo(
                                    1f,
                                    animationSpec = ExpressiveMotionTokens.criticallyDampedSpring()
                                )
                                if (dragSeq == mySeq) {
                                    session.transitionState.targetState = true
                                    restoreKeyboard()
                                }
                            } finally {
                                pacingHandle?.release()
                            }
                        }
                    } else {
                        pacingHandle?.release()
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
                            if (!opens) {
                                if (voice.active) voice.stop()
                                session.spokenQuery = null
                            }
                            // A pull that closes is felt like a tap or Back that closes.
                            if (!opens && session.transitionState.targetState) sensoryEngine.overlayDismiss(view)
                            session.overlayProgressAnim.animateTo(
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
                                    session.transitionState.targetState = true
                                    restoreKeyboard()
                                }
                            }
                        } finally {
                            pacingHandle?.release()
                        }
                    }
                }
            },
            onDragCancel = {
                if (!dragActive) return@detectVerticalDragGestures
                dragActive = false
                val mySeq = dragSeq
                val pacingHandle = dragPacing
                dragPacing = null
                settleJob = coroutineScope.launch {
                    try {
                        snapRunner?.cancel()
                        snapRunner = null
                        session.overlayProgressAnim.animateTo(
                            1f,
                            animationSpec = ExpressiveMotionTokens.criticallyDampedSpring()
                        )
                        if (dragSeq == mySeq) {
                            session.transitionState.targetState = true
                            restoreKeyboard()
                        }
                    } finally {
                        pacingHandle?.release()
                    }
                }
            },
            onVerticalDrag = { change, dragAmount ->
                if (!dragActive || !canDragDismiss()) return@detectVerticalDragGestures
                velocityTracker.addPosition(change.uptimeMillis, change.position)
                lastMoveAt = change.uptimeMillis
                // Down pulls the panel away; up moves it back once pulled, or catches a closing panel.
                if (dragAmount > 0 || pulled || (dragAmount < 0 && dragProgress < 0.99f)) {
                    pulled = true
                    change.consume()
                    WindowFramePacing.setContentVelocity(view, dragAmount * 60f)
                    val deltaProgress = dragAmount / maxDragDistance
                    val newProgress = (dragProgress - deltaProgress).coerceIn(0f, 1f)
                    dragProgress = newProgress
                    ensureSnapRunner()
                    dragSnaps.trySend(newProgress)
                    if (newProgress < 0.95f && (!ui.isKeyboardDismissedByUser || ui.inlineComposerActive)) {
                        ui.isKeyboardDismissedByUser = true
                        keyboardHiddenByDrag = !ui.inlineComposerActive
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                    } else if (newProgress >= 0.98f) {
                        restoreKeyboard()
                    }
                }
            }
        )
    } finally {
        dragPacing?.release()
        dragPacing = null
        snapRunner?.cancel()
        snapRunner = null
    }
}

/** A finger still this long (ms) before it lifts lets the panel go with no speed: a release, not a fling. */
private const val STILL_BEFORE_RELEASE_MS = 40L

/** Tracks an in-flight predictive-back exit so resuming the overlay cancels it before `goToHomeScreen` runs. */
private class BackExitController {
    var job: kotlinx.coroutines.Job? = null
    val generation = java.util.concurrent.atomic.AtomicInteger()
}

/**
 * Draws the overlay backdrop's vertical gradient with zero per-frame allocations during 120 Hz open/close/back
 * animations: while `baseAlpha <= 1 / 1.05`, caches one unit-ratio vertical gradient keyed solely on [color] and
 * scales via `drawRect(alpha = ...)`.
 */
private class ScrimBrushCache {
    private var unitColor: Color = Color.Unspecified
    private var unitBrush: androidx.compose.ui.graphics.Brush? = null

    private var clampedColor: Color = Color.Unspecified
    private var clampedAlpha: Float = Float.NaN
    private var clampedBrush: androidx.compose.ui.graphics.Brush? = null

    fun draw(scope: androidx.compose.ui.graphics.drawscope.DrawScope, color: Color, baseAlpha: Float) {
        if (baseAlpha <= 0f) return
        if (baseAlpha <= MAX_LINEAR_ALPHA) {
            val brush = unitBrush?.takeIf { color == unitColor } ?: androidx.compose.ui.graphics.Brush.verticalGradient(
                colors = listOf(
                    color.copy(alpha = 1f),
                    color.copy(alpha = MID_STOP_RATIO),
                    color.copy(alpha = BOTTOM_STOP_RATIO)
                )
            ).also {
                unitColor = color
                unitBrush = it
            }
            scope.drawRect(brush = brush, alpha = (baseAlpha * 1.05f).coerceIn(0f, 1f))
        } else {
            val brush = clampedBrush?.takeIf { color == clampedColor && baseAlpha == clampedAlpha }
                ?: androidx.compose.ui.graphics.Brush.verticalGradient(
                    colors = listOf(
                        color.copy(alpha = 1f),
                        color.copy(alpha = baseAlpha.coerceIn(0f, 1f)),
                        color.copy(alpha = (baseAlpha * 0.95f).coerceIn(0f, 1f))
                    )
                ).also {
                    clampedColor = color
                    clampedAlpha = baseAlpha
                    clampedBrush = it
                }
            scope.drawRect(brush = brush)
        }
    }

    private companion object {
        const val MAX_LINEAR_ALPHA = 1f / 1.05f
        const val MID_STOP_RATIO = 1f / 1.05f
        const val BOTTOM_STOP_RATIO = 0.95f / 1.05f
    }
}

/** Caches the predictive-back panel [RoundedCornerShape] while its animated corner radius is unchanged (e.g. exit). */
private class PredictiveBackShellShapeCache {
    private var lastRadius = Dp.Unspecified
    private var shape: RoundedCornerShape? = null

    fun shapeFor(radius: Dp): RoundedCornerShape {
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
