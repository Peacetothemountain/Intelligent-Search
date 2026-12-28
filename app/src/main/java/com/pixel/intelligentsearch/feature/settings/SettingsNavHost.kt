package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.ClickDebouncer
import androidx.compose.ui.semantics.clearAndSetSemantics
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.util.findActivity
import androidx.compose.ui.graphics.graphicsLayer
import com.pixel.intelligentsearch.R
import android.app.Activity
import android.content.Context
import android.os.Build
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.animation.*
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.animation.core.*
import com.pixel.intelligentsearch.core.navigation.Route
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavEntry
import androidx.navigation3.runtime.rememberDecoratedNavEntries
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.scene.Scene
import androidx.navigation3.scene.SceneInfo
import androidx.navigation3.scene.SceneState
import androidx.navigation3.scene.SinglePaneSceneStrategy
import androidx.navigation3.scene.rememberNavigationEventState
import androidx.navigation3.scene.rememberSceneState
import androidx.navigation3.ui.NavDisplay
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.NavigationEventState
import androidx.compose.ui.draw.*
import androidx.compose.ui.semantics.*
import com.pixel.intelligentsearch.core.ui.pageGlow
import com.pixel.intelligentsearch.core.ui.backFrame
import com.pixel.intelligentsearch.core.ui.backScrim
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import kotlin.math.roundToInt
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import com.pixel.intelligentsearch.core.data.SettingsManager

val LocalSettingsViewModel = staticCompositionLocalOf<SettingsViewModel?> {
    null
}

/**
 * The tutorial's last two steps, shown over Settings' own tabs: the tour opens on Gallery with the swatch fan in a
 * spotlight, then slides to Wellbeing with today's screen time (or the card that turns usage access on) in one. The last
 * one says where Got It leaves the user: back on Settings.
 */
internal val SETTINGS_TUTORIAL_STEPS = mapOf(
    TutorialManager.GALLERY_STEP to TutorialStepInfo(
        "Gallery",
        "${com.pixel.intelligentsearch.feature.tabs.gallery.FAN_ORDER.size} looks for your search bar and search page. " +
            "Swipe the swatch cards to see more, and tap one to try it on your home screen. Nothing changes until you " +
            "tap Apply.",
        showArrow = false
    ),
    TutorialManager.WELLBEING_STEP to TutorialStepInfo(
        "Wellbeing",
        "Your screen time, unlocks, notifications and AI use by day, week and month, worked out on your phone. " +
            "That's the tour. Tap $TUTORIAL_FINISH_LABEL to finish in Settings.",
        showArrow = false
    )
)

@Immutable
private data class RouteStack(val routes: List<Route>)

@Composable
private fun SettingsNavDisplay(
    backStack: NavBackStack<Route>,
    animationsOn: State<Boolean>,
    instantPop: State<Boolean>,
    mainOnGallery: State<Boolean>,
    onPopTop: () -> Unit,
    entryProvider: (Route) -> NavEntry<Route>
) {
    // Snapshot the route keys into an @Immutable wrapper so SettingsNavDisplayContent is structurally skipped
    // whenever SettingsScreensHub recomposes without an actual back-stack change (e.g., nativeBack state, tab
    // switches, settings changes, or tutorial state). Nav3's decorateEntry creates a fresh NavEntry lambda on every
    // composition, so skipping when the route list is unchanged keeps in-flight transitions uninterrupted.
    val stack = RouteStack(backStack.toList())
    SettingsNavDisplayContent(
        stack = stack,
        animationsOn = animationsOn,
        instantPop = instantPop,
        mainOnGallery = mainOnGallery,
        onPopTop = onPopTop,
        entryProvider = entryProvider
    )
}

@Composable
private fun SettingsNavDisplayContent(
    stack: RouteStack,
    animationsOn: State<Boolean>,
    instantPop: State<Boolean>,
    mainOnGallery: State<Boolean>,
    onPopTop: () -> Unit,
    entryProvider: (Route) -> NavEntry<Route>
) {
    val saveableDecorator = rememberSaveableStateHolderNavEntryDecorator<Route>()
    val entryDecorators = remember(saveableDecorator) { listOf(saveableDecorator) }
    val sceneStrategies = remember { listOf(SinglePaneSceneStrategy<Route>()) }
    val entries = rememberDecoratedNavEntries(
        backStack = stack.routes,
        entryDecorators = entryDecorators,
        entryProvider = entryProvider
    )
    val sceneState = rememberSceneState(
        entries = entries,
        sceneStrategies = sceneStrategies,
        onBack = onPopTop
    )
    val navigationEventState = rememberNavigationEventState(sceneState)
    SettingsNavFallbackBackHandler(
        sceneState = sceneState,
        navigationEventState = navigationEventState,
        animationsOn = animationsOn,
        onPopTop = onPopTop
    )
    val forwardTransition = remember {
        val spec: AnimatedContentTransitionScope<Scene<Route>>.() -> ContentTransform = {
            (slideInHorizontally(
                initialOffsetX = { (it * 0.25f).toInt() },
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            ) + fadeIn(
                animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing)
            )) togetherWith (slideOutHorizontally(
                targetOffsetX = { -(it * 0.10f).toInt() },
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            ) + fadeOut(
                animationSpec = tween(durationMillis = 200, easing = FastOutLinearInEasing)
            ))
        }
        spec
    }
    val popTransition = remember(instantPop, mainOnGallery) {
        val spec: AnimatedContentTransitionScope<Scene<Route>>.() -> ContentTransform = {
            if (instantPop.value) {
                EnterTransition.None togetherWith ExitTransition.None
            } else {
                val returningToGallery = targetState.entries.lastOrNull()?.contentKey == Route.Main.key && mainOnGallery.value
                val enter = if (returningToGallery) {
                    // Keep alpha = 1f when returning to Gallery so BlendMode.Clear wallpaper holes do not flash
                    // inside an intermediate alpha compositing layer.
                    slideInHorizontally(
                        initialOffsetX = { -(it * 0.10f).toInt() },
                        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                    )
                } else {
                    slideInHorizontally(
                        initialOffsetX = { -(it * 0.10f).toInt() },
                        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                    ) + fadeIn(
                        animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing)
                    )
                }
                enter togetherWith (slideOutHorizontally(
                    targetOffsetX = { (it * 0.25f).toInt() },
                    animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
                ) + fadeOut(
                    animationSpec = tween(durationMillis = 200, easing = FastOutLinearInEasing)
                ))
            }
        }
        spec
    }
    val predictivePopTransition = remember {
        val spec: AnimatedContentTransitionScope<Scene<Route>>.(Int) -> ContentTransform = {
            (slideInHorizontally(
                initialOffsetX = { -(it * 0.10f).toInt() },
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            ) + fadeIn(
                animationSpec = tween(durationMillis = 240, easing = LinearOutSlowInEasing)
            )) togetherWith (slideOutHorizontally(
                targetOffsetX = { (it * 0.25f).toInt() },
                animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing)
            ) + fadeOut(
                animationSpec = tween(durationMillis = 200, easing = FastOutLinearInEasing)
            ))
        }
        spec
    }
    NavDisplay(
        sceneState = sceneState,
        navigationEventState = navigationEventState,
        transitionSpec = forwardTransition,
        popTransitionSpec = popTransition,
        predictivePopTransitionSpec = predictivePopTransition
    )
}

@Composable
private fun SettingsNavFallbackBackHandler(
    sceneState: SceneState<Route>,
    navigationEventState: NavigationEventState<SceneInfo<Route>>,
    animationsOn: State<Boolean>,
    onPopTop: () -> Unit
) {
    // Only handle back inside NavDisplay when system animations are off; with animations enabled, the hub's
    // PredictiveBackHandler owns the Android 17 native back animation with no competing handler on the dispatcher.
    NavigationBackHandler(
        state = navigationEventState,
        isBackEnabled = sceneState.currentScene.previousEntries.isNotEmpty() && !animationsOn.value,
        onBackCompleted = onPopTop
    )
}

private val routeBackStackSaver = listSaver<NavBackStack<Route>, String>(
    save = { stack -> stack.map { it.key } },
    restore = { keys ->
        val routes = keys.map(Route::fromKey).ifEmpty { listOf(Route.Main) }
        NavBackStack(*routes.toTypedArray())
    }
)

/**
 * A page as last seen before another opened over it, with the glow's moment in it. [wallpaper]: the window showed
 * Android's wallpaper then (Gallery's windows look through to it), so the picture has holes where the wallpaper was.
 */
private class PagePicture(val image: androidx.compose.ui.graphics.ImageBitmap, val glowTime: Float, val wallpaper: Boolean)

/**
 * A page ([closing]) leaving at the end of a back swipe, taken off the back stack by [pop] once its animation ([job])
 * has played, or at once by [finishNow] when the next swipe starts first.
 */
private class LeavingPage(val closing: Route?, private val pop: () -> Unit) {
    var job: kotlinx.coroutines.Job? = null
    /** True once [closing] has been popped and the real entering page is already live. */
    var handedOver = false
    private var left = false

    /** Takes the page off the back stack at most once, however often it is asked. */
    fun leave() {
        if (left) return
        left = true
        pop()
    }

    /** The page leaves now, as at the end of its animation, which stops. */
    fun finishNow() {
        job?.cancel()
        leave()
    }
}

internal fun isSettingsMainActive(
    currentRoute: Route?,
    mainTab: com.pixel.intelligentsearch.feature.tabs.SettingsTab,
    debugUnlocked: Boolean
): Boolean = (currentRoute == Route.Main && mainTab == com.pixel.intelligentsearch.feature.tabs.SettingsTab.Settings) ||
    (currentRoute == Route.Debug && !debugUnlocked)

@Composable
fun SettingsScreensHub(
    initialRoute: com.pixel.intelligentsearch.core.navigation.Route = com.pixel.intelligentsearch.core.navigation.Route.Main,
    /** The main page's tab to open on (Wellbeing, from the search's screen time). */
    initialTab: com.pixel.intelligentsearch.feature.tabs.SettingsTab = com.pixel.intelligentsearch.feature.tabs.SettingsTab.Settings,
    /** Optional setting title to pulse-highlight when opening directly onto a sub-page. */
    initialHighlight: String? = null,
    /** Optional dropdown setting title to auto-open once after opening directly onto a sub-page. */
    initialAutoOpen: String? = null,
    fromSearchOverlay: Boolean = false,
    prefs: SharedPreferences,
    onBackToLauncher: () -> Unit,
    context: Context
) {
    val viewModel: SettingsViewModel = LocalSettingsViewModel.current ?: androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel()

    CompositionLocalProvider(LocalSettingsViewModel provides viewModel) {
        val backStack = rememberSaveable(saver = routeBackStackSaver) {
            NavBackStack(initialRoute)
        }
        // Held by the hub so MainSettingsScreen keeps a stable player reference; BugdroidVideo only allocates its
        // MediaCodec and HandlerThread while playing in the viewport and releases them on pause/route exit.
        val bugdroidPlayer = rememberBugdroidPlayer(BugdroidClip.SETTINGS, autoPlay = false)

        // Android's own back animation between pages: each page is remembered as it was last seen when another opens
        // over it, so a back swipe can show it underneath as the system shows the activity underneath.
        val nativeBack = remember { com.pixel.intelligentsearch.core.ui.NativeBackState() }
        val pageSnapshots = remember { mutableStateMapOf<Route, PagePicture>() }
        val pagePicture = remember { com.pixel.intelligentsearch.core.ui.PageSnapshotter { context.findActivity()?.window } }
        DisposableEffect(pagePicture) { onDispose { pagePicture.release() } }
        // Where the pages are in the window, for their pictures.
        val pageBounds = remember { android.graphics.Rect() }
        val navScope = rememberCoroutineScope()
        // Set while a page leaves at the end of the back animation, which has already moved it: no transition then.
        // Held as a State object read inside popTransitionSpec so toggling it never recomposes the NavDisplay host.
        val instantPopState = remember { mutableStateOf(false) }
        // Routes currently composed inside NavDisplay's AnimatedContent, updated by each NavEntry's DisposableEffect
        // so awaitLeft knows the exact frame a leaving page is disposed.
        val visibleRoutes = remember { mutableStateListOf<Route>() }
        // The page a let-go back swipe is sending away while its animation plays, until it has left.
        val leavingPage = remember { mutableStateOf<LeavingPage?>(null) }

        val currentRoute = backStack.lastOrNull()
        // A page back on top is shown live again: its picture is taken anew when another page next opens over it.
        LaunchedEffect(currentRoute) {
            currentRoute?.let { pageSnapshots.remove(it) }
        }
        // Reading the back stack makes the shell recompose on every navigation, so the exit gesture below is
        // switched on and off as the user moves between Main and the sub-pages.
        val hasSubScreensInNavHost = backStack.size > 1
        val onWidgetPage = currentRoute == Route.WidgetCustomization

        // One drift for the glow behind the page and behind the picture of the page underneath. The picture has the
        // glow as it was when taken; as the real page takes the picture's place, the drift is set back to that moment,
        // so the light carries on from the picture and never jumps. It stands still on Widget Customization, which
        // has no glow, except while a back swipe shows the page underneath.
        // The tab Settings' main page shows (its floating pill: Settings, Gallery, Wellbeing), kept with the screen.
        val mainTab = rememberSaveable { mutableStateOf(initialTab) }
        val mainOnGalleryState = remember { derivedStateOf { mainTab.value == com.pixel.intelligentsearch.feature.tabs.SettingsTab.Gallery } }
        var backToSettingsTab by remember { mutableStateOf(false) }
        val onMainPage = currentRoute == Route.Main
        val onSettingsMain = isSettingsMainActive(currentRoute, mainTab.value, prefs[SettingsManager.DEBUG_UNLOCKED])
        val currentOnSettingsMain by rememberUpdatedState(onSettingsMain)
        val onGallery = onMainPage && mainTab.value == com.pixel.intelligentsearch.feature.tabs.SettingsTab.Gallery
        val onGalleryState = rememberUpdatedState(onGallery)
        val glowClock = com.pixel.intelligentsearch.core.ui.rememberSettableMeshClock(
            isPaused = (onWidgetPage || onGallery) && !nativeBack.active,
            frameGapMs = com.pixel.intelligentsearch.core.ui.PAGE_GLOW_FRAME_GAP_MS
        )
        var enteringGlow by remember { mutableFloatStateOf(1f) }
        // The picture of the page underneath a back swipe has holes through to the wallpaper (Gallery): the window shows
        // the wallpaper again while the picture is up, so they show it as the page did, not the page's background.
        var enteringWallpaper by remember { mutableStateOf(false) }
        com.pixel.intelligentsearch.feature.tabs.WallpaperBehindWindow(nativeBack.active && enteringWallpaper)
        // The glow's moment in the picture of the page underneath a back swipe, until the real page has taken over.
        var enteringGlowTime by remember { mutableStateOf<Float?>(null) }
        fun carryGlowOnFromPicture() {
            enteringGlowTime?.let { glowClock.floatValue = it }
            enteringGlowTime = null
        }

        val onPopTop = remember(backStack) {
            {
                if (backStack.size > 1) backStack.removeAt(backStack.lastIndex)
            }
        }

        var lastNavigateAt by remember { mutableLongStateOf(Long.MIN_VALUE / 2) }
        val onNavigate: (Route) -> Unit = navigate@{ route ->
            if (leavingPage.value == null && backStack.lastOrNull() == route) return@navigate
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastNavigateAt in 0L until 250L) return@navigate
            lastNavigateAt = now
            // If the user taps a row while a back-swipe settle is still finishing (the entering page is already live),
            // finalize the settle before pushing so leavingPage / nativeBack never carry over onto the new route.
            if (leavingPage.value != null || nativeBack.active) {
                val old = leavingPage.value
                leavingPage.value = null
                old?.finishNow()
                instantPopState.value = false
                carryGlowOnFromPicture()
                nativeBack.end()
                com.pixel.intelligentsearch.core.ui.WindowFramePacing.restoreDefaultRefreshRate(context.findActivity())
            }
            val leaving = backStack.lastOrNull()
            val glowTime = glowClock.floatValue
            // Only where Android really draws the wallpaper behind the window: in split screen or a desktop window the
            // picture's holes were drawn onto the wallpaper's mesh instead, and clearing behind it would show black.
            val activity = context.findActivity()
            val wallpaper = activity?.window?.attributes?.flags
                ?.let { it and android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER != 0 } == true &&
                com.pixel.intelligentsearch.feature.tabs.wallpaperShowsBehind(activity)
            // The picture is of the page as last drawn, so it is taken now, before the new page draws over it; it
            // arrives a few milliseconds later on its own and nothing waits for it.
            pagePicture.take(pageBounds) { picture ->
                if (leaving != null && picture != null) pageSnapshots[leaving] = PagePicture(picture, glowTime, wallpaper)
            }
            if (backStack.lastOrNull() != route) {
                backStack.add(route)
            }
        }

        val handleExitBack: () -> Unit = {
            ClickDebouncer.recordClick()
            val act = context.findActivity() ?: (context as? Activity)
            val isSystemSettingsLaunch = act?.intent?.action in setOf(
                Intent.ACTION_APPLICATION_PREFERENCES,
                android.app.SearchManager.INTENT_ACTION_SEARCH_SETTINGS,
                "android.intent.action.MANAGE_SEARCH_PREFERENCES"
            )
            // With the search overlay switched off the search screen only forwards to Google, so Back goes home then.
            val isBackToOverlay = prefs[SettingsManager.BACK_TO_SEARCH_OVERLAY] && prefs[SettingsManager.SEARCH_OVERLAY_ENABLED]
            if (act != null && (act.callingActivity != null || SettingsActivity.isWidgetConfigure(act.intent) || isSystemSettingsLaunch || (!act.isTaskRoot && !fromSearchOverlay))) {
                // Opened to set up a widget, from System Settings, or inside another app's task: leaving goes back
                // to the caller rather than redirecting to search or home.
                act.finish()
            } else if (act != null) {
                if (isBackToOverlay) {
                    if (act.isTaskRoot || !fromSearchOverlay) {
                        val intent = Intent(context, com.pixel.intelligentsearch.feature.search.SearchActivity::class.java).apply {
                            putExtra("FROM_BACK_SWIPE", true)
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                        }
                        context.startActivity(intent)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        act.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, R.anim.slide_in_left, R.anim.slide_out_right)
                        act.finish()
                    } else {
                        act.finish()
                        @Suppress("DEPRECATION")
                        act.overridePendingTransition(R.anim.slide_in_left, R.anim.slide_out_right)
                    }
                } else {
                    (act as? com.pixel.intelligentsearch.feature.settings.SettingsActivity)?.isExitingToHome = true
                    com.pixel.intelligentsearch.core.system.OverlayDismissal.request()
                    val homeIntent = Intent(Intent.ACTION_MAIN).apply {
                        addCategory(Intent.CATEGORY_HOME)
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK
                    }
                    context.startActivity(homeIntent)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        act.overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
                        act.finishAffinity()
                    } else {
                        act.finishAffinity()
                        @Suppress("DEPRECATION")
                        act.overridePendingTransition(0, 0)
                    }
                }
            } else {
                onBackToLauncher()
            }
        }

        // The glow fades out as Widget Customization comes in and back as it leaves; after a back swipe the picture of
        // the page underneath already showed it at its own strength, so it is set at once rather than faded in again.
        val pageGlowStrength = remember { Animatable(if (onWidgetPage) 0f else 1f) }
        LaunchedEffect(onWidgetPage) {
            val target = if (onWidgetPage) 0f else 1f
            if (instantPopState.value) pageGlowStrength.snapTo(target)
            else pageGlowStrength.animateTo(target, tween(durationMillis = 280, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        }

        val onBack: () -> Unit = onBack@{
            // While a back-swipe settle animation is still running, hold back the top-bar back arrow (at the same
            // coordinates as the leaving page's arrow) so a tap meant for the leaving page doesn't pop a second page.
            if (nativeBack.active) return@onBack
            // A quick double tap would pop the sub-page, then see the root and exit Settings entirely.
            if (!ClickDebouncer.canClick(cooldownMs = 400L, key = "settings_top_bar_back")) return@onBack
            if (backStack.size > 1) {
                onPopTop()
            } else {
                handleExitBack()
            }
        }

        val view = androidx.compose.ui.platform.LocalView.current
        val density = androidx.compose.ui.platform.LocalDensity.current
        val darkPage = MaterialTheme.colorScheme.background.luminance() < 0.5f
        val animationsOnState = com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()
        val animationsOn = animationsOnState.value
        var screenCorner by remember { mutableFloatStateOf(0f) }

        // Theme, rotation, or split-screen changes invalidate cached snapshots of earlier pages so a back swipe
        // never stretches a stale-theme or wrong-aspect picture underneath.
        LaunchedEffect(darkPage, nativeBack.size) {
            pageSnapshots.clear()
        }
        LaunchedEffect(density) {
            nativeBack.marginPx = with(density) { com.pixel.intelligentsearch.core.ui.NativeBackMotion.MARGIN_DP.dp.toPx() }
            nativeBack.offsetPx = with(density) { com.pixel.intelligentsearch.core.ui.NativeBackMotion.ENTERING_OFFSET_DP.dp.toPx() }
        }

        /**
         * Hands over from the back animation to the real page underneath once [closing] has left: the picture stays
         * until that page is on top and the page that left is gone from AnimatedContent. The page that left is still
         * drawn, whole, until its (empty) exit transition disposes it: handing over before that flashed it over the
         * page underneath for a frame.
         */
        suspend fun awaitLeft(closing: Route?) {
            kotlinx.coroutines.withTimeoutOrNull(1_000L) {
                snapshotFlow { backStack.lastOrNull() }.first { it != closing }
            }
            if (closing != null) {
                kotlinx.coroutines.withTimeoutOrNull(1_000L) {
                    snapshotFlow { closing !in visibleRoutes }.first { it }
                }
            }
            withFrameNanos { }
            instantPopState.value = false
        }

        suspend fun handOver(closing: Route?) {
            awaitLeft(closing)
            carryGlowOnFromPicture()
            nativeBack.end()
        }

        val exitBackProgress = remember { Animatable(0f) }
        val exitSwipes = remember { java.util.concurrent.atomic.AtomicInteger() }
        var predictiveBackSwipeEdge by remember { mutableIntStateOf(androidx.activity.BackEventCompat.EDGE_LEFT) }

        androidx.activity.compose.PredictiveBackHandler(enabled = !hasSubScreensInNavHost) { progressFlow ->
            // A page opened since this handler was last switched off for it (a tap and a swipe in the same frame, or
            // the swipe reaching the app while the new page is still being built): the swipe goes back from that
            // page, as its own handler would, instead of closing Settings, which looked like the app crashing.
            if (backStack.size > 1) {
                progressFlow.collect { }
                onPopTop()
                return@PredictiveBackHandler
            }
            val act = context.findActivity()
            val swipe = exitSwipes.incrementAndGet()
            try {
                com.pixel.intelligentsearch.core.ui.WindowFramePacing.setHighRefreshRateCategory(act)
                progressFlow.collect { backEvent ->
                    predictiveBackSwipeEdge = backEvent.swipeEdge
                    exitBackProgress.snapTo(backEvent.progress)
                }
                handleExitBack()
                // Settings closes from where the swipe left the page. Only if it stays open is the page put back.
                if (act?.isFinishing != true) exitBackProgress.snapTo(0f)
            } catch (e: kotlinx.coroutines.CancellationException) {
                // A cancelled swipe arrives as cancellation, so the page is sprung back outside it; otherwise the
                // animation would end at once and leave the page shrunk. A new swipe's snapTo still cuts it short.
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    exitBackProgress.animateTo(0f, spring(dampingRatio = 0.85f, stiffness = 300f))
                }
                throw e
            } finally {
                // A swipe started while this one sprang back is already running at the high rate; resetting here
                // would drop it to the normal rate (and switch touch boost off) for the rest of that swipe.
                if (exitSwipes.get() == swipe) {
                    com.pixel.intelligentsearch.core.ui.WindowFramePacing.restoreDefaultRefreshRate(act)
                }
            }
        }

        // Back between pages, with Android's own animation. Registered BEFORE SettingsNavDisplay so child screens'
        // own BackHandlers (unsaved changes, search/reorder cancel) retain higher LIFO priority; SettingsNavDisplay's
        // fallback handler is disabled while animations are on.
        androidx.activity.compose.PredictiveBackHandler(enabled = hasSubScreensInNavHost && animationsOn) { events ->
            // A swipe started while the last one's page is still leaving (its animation plays on after the finger
            // lets go): that page leaves now, as at the end of its animation, so this swipe goes back from the page
            // under it and two quick swipes go back two pages.
            leavingPage.value?.let {
                leavingPage.value = null
                if (it.handedOver) {
                    it.job?.cancel()
                    nativeBack.end()
                } else {
                    // Handed over as at the end of its animation, hidden meanwhile, so the page that left doesn't flash
                    // back as this swipe starts; this swipe's first moves wait those few frames. Seen through even if
                    // this swipe is cancelled meanwhile, which would otherwise leave the picture up.
                    nativeBack.hideClosing()
                    kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                        it.finishNow()
                        handOver(it.closing)
                    }
                }
            }
            val previous = backStack.getOrNull(backStack.lastIndex - 1)
            if (previous == null) {
                // The page that just left was the last sub-page: if Main is showing Gallery or Wellbeing, return to
                // the Settings tab as a normal back swipe on Main does; otherwise exit Settings.
                val returnToSettings = backStack.lastOrNull() == Route.Main &&
                    mainTab.value != com.pixel.intelligentsearch.feature.tabs.SettingsTab.Settings
                try {
                    events.collect { }
                } finally {
                    instantPopState.value = false
                    // The page that left handed this swipe the high refresh rate; cancelled, nothing else gives it back.
                    com.pixel.intelligentsearch.core.ui.WindowFramePacing.restoreDefaultRefreshRate(context.findActivity())
                }
                if (returnToSettings) {
                    backToSettingsTab = true
                } else {
                    handleExitBack()
                }
                return@PredictiveBackHandler
            }
            val act = context.findActivity()
            com.pixel.intelligentsearch.core.ui.WindowFramePacing.setHighRefreshRateCategory(act)
            var started = false
            try {
                events.collect { event ->
                    if (!started) {
                        screenCorner = com.pixel.intelligentsearch.core.ui.screenCornerRadius(view)
                        val picture = pageSnapshots[previous]
                        // The picture has its page's glow in it; without one, the glow is drawn live in its place.
                        val widgetPage = previous == Route.WidgetCustomization
                        enteringGlow = if (picture != null || widgetPage) 0f else 1f
                        enteringGlowTime = picture?.glowTime
                        enteringWallpaper = picture?.wallpaper == true &&
                            com.pixel.intelligentsearch.feature.tabs.wallpaperShowsBehind(act)
                        nativeBack.begin(event, picture?.image)
                        started = true
                    } else {
                        nativeBack.track(event)
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
                    if (nativeBack.active) nativeBack.cancel()
                    enteringGlowTime = null
                    instantPopState.value = false
                    com.pixel.intelligentsearch.core.ui.WindowFramePacing.restoreDefaultRefreshRate(act)
                }
                throw e
            }
            if (!started) {
                instantPopState.value = false
                onPopTop()
                com.pixel.intelligentsearch.core.ui.WindowFramePacing.restoreDefaultRefreshRate(act)
                return@PredictiveBackHandler
            }
            // Let go: the page leaves in a job of its own, as Android cancels this gesture's job when the next swipe
            // starts, and cancelled mid-animation the page stayed. The next swipe finishes it instead (above).
            val closing = backStack.lastOrNull()
            val leaving = LeavingPage(closing) {
                // Unless the page has already gone another way meanwhile (the top bar's back arrow).
                if (backStack.lastOrNull() == closing && backStack.size > 1) {
                    instantPopState.value = true
                    backStack.removeAt(backStack.lastIndex)
                }
            }
            leavingPage.value = leaving
            leaving.job = navScope.launch {
                try {
                    kotlinx.coroutines.coroutineScope {
                        val settling = launch { nativeBack.commit() }
                        // The page that leaves is out of sight within the first fifth of the animation. Then it leaves
                        // the back stack, and the real page underneath takes its picture's place and settles the rest
                        // of the way itself, taking taps at once instead of after the whole animation.
                        snapshotFlow { nativeBack.closingAlpha() <= 0f }.first { it }
                        leaving.leave()
                        awaitLeft(closing)
                        leaving.handedOver = true
                        carryGlowOnFromPicture()
                        nativeBack.goLive()
                        settling.join()
                    }
                    nativeBack.end()
                } finally {
                    // Finished early by the next swipe, that swipe has the pages and the refresh rate now.
                    if (leavingPage.value === leaving) {
                        leavingPage.value = null
                        com.pixel.intelligentsearch.core.ui.WindowFramePacing.restoreDefaultRefreshRate(act)
                    }
                }
            }
        }

        val pageBackground = MaterialTheme.colorScheme.background
        Box(
            modifier = Modifier
                .fillMaxSize()
                .drawBehind {
                    if (nativeBack.active || exitBackProgress.value > 0f) {
                        drawRect(pageBackground)
                    }
                }
                .onSizeChanged {
                    nativeBack.size = it
                    nativeBack.marginPx = with(density) { com.pixel.intelligentsearch.core.ui.NativeBackMotion.MARGIN_DP.dp.toPx() }
                    nativeBack.offsetPx = with(density) { com.pixel.intelligentsearch.core.ui.NativeBackMotion.ENTERING_OFFSET_DP.dp.toPx() }
                }
                .onGloballyPositioned {
                    val bounds = it.boundsInWindow()
                    pageBounds.set(bounds.left.roundToInt(), bounds.top.roundToInt(), bounds.right.roundToInt(), bounds.bottom.roundToInt())
                }
        ) {
        if (nativeBack.active && !nativeBack.liveEntering) {
            // The page underneath, as it was last seen, under the scrim.
            Box(
                Modifier
                    .fillMaxSize()
                    .backFrame(frame = { nativeBack.enteringFrame() }, cornerPx = { screenCorner })
                    .then(
                        // Cleared to the wallpaper behind the window, for the picture's holes; otherwise the page's
                        // background.
                        if (enteringWallpaper) Modifier.drawBehind { drawRect(Color.Black, blendMode = androidx.compose.ui.graphics.BlendMode.Clear) }
                        else Modifier.background(MaterialTheme.colorScheme.background)
                    )
                    .pageGlow(strength = { enteringGlow }, clock = glowClock)
                    .drawBehind {
                        nativeBack.entering?.let {
                            drawImage(it, dstSize = androidx.compose.ui.unit.IntSize(size.width.toInt(), size.height.toInt()))
                        }
                    }
            )
            Box(Modifier.fillMaxSize().drawBehind { drawRect(backScrim(darkPage, nativeBack.scrimFraction())) })
        }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .backFrame(
                    frame = {
                        when {
                            !nativeBack.active -> null
                            // The real page underneath, settling the rest of the way in its picture's place.
                            nativeBack.liveEntering -> nativeBack.enteringFrame()
                            else -> nativeBack.closingFrame()
                        }
                    },
                    cornerPx = { screenCorner },
                    alpha = { if (nativeBack.liveEntering) 1f else nativeBack.closingAlpha() }
                )
                .background(pageBackground)
                // Every page but Widget Customization (whose previews carry their own colours) has the glow behind
                // its title; it fades out as that page comes in and back as it leaves. Paused on Gallery, which
                // paints its own opaque background over it.
                .pageGlow(strength = { if (onGalleryState.value) 0f else pageGlowStrength.value }, clock = glowClock)
                .graphicsLayer {
                    val p = exitBackProgress.value
                    if (p > 0f) {
                        val predictiveScale = 1f - (p * 0.08f)
                        scaleX = predictiveScale
                        scaleY = predictiveScale
                        val maxShiftPx = 48.dp.toPx()
                        translationX = if (predictiveBackSwipeEdge == androidx.activity.BackEventCompat.EDGE_LEFT) {
                            p * maxShiftPx
                        } else {
                            -p * maxShiftPx
                        }
                        alpha = (1f - p * 0.25f).coerceIn(0f, 1f)
                        transformOrigin = TransformOrigin(
                            if (predictiveBackSwipeEdge == androidx.activity.BackEventCompat.EDGE_LEFT) 0.05f else 0.95f,
                            0.5f
                        )
                    } else {
                        scaleX = 1f
                        scaleY = 1f
                        translationX = 0f
                        alpha = 1f
                    }
                }
        ) {
            val showTutorialState = remember { mutableStateOf(TutorialManager.isTutorialActive(prefs)) }
            var showTutorial by showTutorialState
            val tutorialCompleted by rememberSetting(SettingsManager.TUTORIAL_COMPLETED) {}
            val forceTutorial by rememberSetting(SettingsManager.FORCE_TUTORIAL)
            val tutorialStep by rememberSetting(SettingsManager.TUTORIAL_STEP)
            val showSettingsTutorial = showTutorial && currentRoute == Route.Main && tutorialStep >= TutorialManager.FIRST_SETTINGS_STEP
            val showSettingsTutorialState = rememberUpdatedState(showSettingsTutorial)
            // The tour shows each step on its own tab, and Got It (or Skip) slides back to Settings.
            var tourOver by remember { mutableStateOf(false) }
            LaunchedEffect(mainTab.value) {
                if (mainTab.value == com.pixel.intelligentsearch.feature.tabs.SettingsTab.Settings) {
                    tourOver = false
                    backToSettingsTab = false
                }
            }
            val tourTab = when {
                showSettingsTutorial && tutorialStep == TutorialManager.GALLERY_STEP -> com.pixel.intelligentsearch.feature.tabs.SettingsTab.Gallery
                showSettingsTutorial && tutorialStep == TutorialManager.WELLBEING_STEP -> com.pixel.intelligentsearch.feature.tabs.SettingsTab.Wellbeing
                tourOver || backToSettingsTab -> com.pixel.intelligentsearch.feature.tabs.SettingsTab.Settings
                else -> null
            }
            val tourTabState = rememberUpdatedState(tourTab)
            val latestOnNavigate = rememberUpdatedState(onNavigate)
            val latestOnBack = rememberUpdatedState(onBack)
            val stableOnNavigate = remember { { route: Route -> latestOnNavigate.value(route) } }
            val stableOnBack = remember { { latestOnBack.value() } }
            var highlightedSetting by remember { mutableStateOf(initialHighlight) }
            LaunchedEffect(highlightedSetting) {
                if (highlightedSetting != null) {
                    kotlinx.coroutines.delay(2_200L)
                    highlightedSetting = null
                }
            }
            val onHighlightSetting = remember { { key: String -> highlightedSetting = key } }
            var autoOpenSetting by remember { mutableStateOf(initialAutoOpen) }
            val onAutoOpenSetting = remember { { key: String -> autoOpenSetting = key } }
            val autoOpenRequest = remember(autoOpenSetting) {
                autoOpenSetting?.let { title -> AutoOpenSettingRequest(title) { autoOpenSetting = null } }
            }
            val entryProvider = remember(backStack, prefs, context, bugdroidPlayer, mainTab, glowClock, visibleRoutes) {
                { route: Route ->
                    NavEntry(key = route, contentKey = route.key) {
                        DisposableEffect(route) {
                            visibleRoutes.add(route)
                            onDispose { visibleRoutes.remove(route) }
                        }
                        when (route) {
                            Route.Main -> {
                                var settingsSearching by remember { mutableStateOf(false) }
                                LaunchedEffect(mainTab.value) {
                                    if (mainTab.value != com.pixel.intelligentsearch.feature.tabs.SettingsTab.Settings) {
                                        settingsSearching = false
                                    }
                                }
                                com.pixel.intelligentsearch.feature.tabs.SettingsTabs(
                                    tab = mainTab,
                                    hidePill = settingsSearching,
                                    glowClock = glowClock,
                                    requestedTab = tourTabState.value,
                                    openWidgetSettings = { stableOnNavigate(Route.WidgetCustomization) }
                                ) {
                                    MainSettingsScreen(
                                        prefs = prefs,
                                        onNavigate = stableOnNavigate,
                                        onBack = stableOnBack,
                                        context = context,
                                        bugdroidPlayer = bugdroidPlayer,
                                        showTutorial = showSettingsTutorialState.value,
                                        pillRoom = com.pixel.intelligentsearch.feature.tabs.PILL_HEIGHT + com.pixel.intelligentsearch.feature.tabs.PILL_BOTTOM_GAP,
                                        isActive = currentOnSettingsMain,
                                        onHighlightSetting = onHighlightSetting,
                                        onAutoOpenSetting = onAutoOpenSetting,
                                        onSearchingChanged = { settingsSearching = it }
                                    )
                                }
                            }
                            Route.Appearance -> AppearanceScreen(prefs, stableOnNavigate, stableOnBack)
                            Route.CustomIcons -> CustomIconsScreen(prefs, stableOnBack)
                            // App and contact settings used to have pages of their own; anything still pointing at one lands on Results.
                            Route.SearchSources, Route.AppSearch, Route.ContactSearch -> ResultsScreen(prefs, stableOnNavigate, stableOnBack)
                            Route.SearchBehavior -> SearchPageScreen(prefs, stableOnBack)
                            Route.Discover -> DiscoverSettingsScreen(stableOnBack)
                            Route.About -> AboutScreen(prefs, stableOnNavigate, stableOnBack)
                            Route.LaunchPortal -> LaunchPortalScreen(prefs, stableOnNavigate, stableOnBack)
                            Route.SearchPills -> SearchPillsScreen(prefs, stableOnBack)
                            Route.WebSearch -> WebSearchScreen(prefs, stableOnBack, stableOnNavigate, viewModel::clearSearchHistory)
                            Route.AiAnswers -> AiAnswersScreen(stableOnBack)
                            Route.FileSearch -> FileSearchScreen(prefs, stableOnBack)
                            Route.WidgetCustomization -> WidgetSettingsScreen(prefs, stableOnBack)
                            Route.ManageHiddenApps -> ManageHiddenAppsScreen(prefs, stableOnBack)
                            Route.BackupRestore -> BackupRestoreScreen(prefs, stableOnBack, stableOnNavigate)
                            Route.Setup -> SetupChecklistScreen(prefs, stableOnNavigate, stableOnBack)
                            is Route.DeviceHealth -> DeviceHealthScreen(onBack = stableOnBack, initialTab = route.initialTab)
                            Route.Debug -> {
                                if (prefs[SettingsManager.DEBUG_UNLOCKED]) {
                                    DebugScreen(
                                        prefs = prefs,
                                        onBack = stableOnBack,
                                        onDisableDebug = {
                                            disableDebugMode(context, prefs)
                                            if (backStack.size > 1) {
                                                backStack.removeAt(backStack.lastIndex)
                                            } else {
                                                backStack.clear()
                                                backStack.add(Route.Main)
                                            }
                                        }
                                    )
                                } else {
                                    MainSettingsScreen(
                                        prefs = prefs,
                                        onNavigate = stableOnNavigate,
                                        onBack = stableOnBack,
                                        context = context,
                                        bugdroidPlayer = bugdroidPlayer,
                                        showTutorial = showSettingsTutorialState.value,
                                        isActive = currentOnSettingsMain,
                                        onHighlightSetting = onHighlightSetting,
                                        onAutoOpenSetting = onAutoOpenSetting
                                    )
                                }
                            }
                        }
                    }
                }
            }
            
            // Reactively sync tutorial visibility with the completed and force-tutorial prefs.
            LaunchedEffect(tutorialCompleted, forceTutorial) {
                showTutorial = TutorialManager.isTutorialActive(prefs)
            }

            val themeMode = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    // Hidden from TalkBack while the tutorial covers it, so it can't be reached or activated.
                    .then(if (showSettingsTutorial) Modifier.clearAndSetSemantics {} else Modifier)
            ) {
                if (themeMode.isFullChristmas) {
                    com.pixel.intelligentsearch.core.ui.FestiveSnowfallOverlay()
                }
                val festiveTopInset = when {
                    themeMode.isFullChristmas -> 26.dp
                    themeMode.isFestive -> 22.dp
                    else -> 0.dp
                }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(top = festiveTopInset)
                ) {
                    CompositionLocalProvider(
                        LocalHighlightedSetting provides highlightedSetting,
                        LocalAutoOpenSetting provides autoOpenRequest
                    ) {
                        SettingsNavDisplay(
                            backStack = backStack,
                            animationsOn = animationsOnState,
                            instantPop = instantPopState,
                            mainOnGallery = mainOnGalleryState,
                            onPopTop = onPopTop,
                            entryProvider = entryProvider
                        )
                    }
                }
                if (themeMode.isFestive) {
                    com.pixel.intelligentsearch.core.ui.FestiveStringLights(
                        dense = themeMode.isFullChristmas,
                        modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                    )
                }
            }
            
            if (showSettingsTutorial) {
                // The real tabs show through, dimmed around the part each step is about.
                TutorialSpotlightOverlay(
                    prefs = prefs,
                    stepsInfo = SETTINGS_TUTORIAL_STEPS,
                    onComplete = {
                        showTutorial = false
                        tourOver = true
                    },
                    spotlight = true
                )
            }
        }
        if (nativeBack.active && nativeBack.liveEntering) {
            // The scrim over the page underneath fades out above it now that it is the real page.
            Box(Modifier.fillMaxSize().drawBehind { drawRect(backScrim(darkPage, nativeBack.scrimFraction())) })
        }
        if (nativeBack.active && !nativeBack.liveEntering) {
            // While the pages move, the page underneath is only a picture, and the real page under it is the one
            // leaving, invisible but still there to be tapped: a tap meant for the page coming back flipped a switch
            // on the page that left. So no touch gets through until the real page takes the picture's place, about a
            // tenth of a second after letting go. The back arrow is held back with the rest: it belongs to the page
            // that is leaving.
            Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                        }
                    }
            )
        }
        }
    }
}
