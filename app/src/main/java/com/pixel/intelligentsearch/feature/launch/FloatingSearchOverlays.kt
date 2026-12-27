package com.pixel.intelligentsearch.feature.launch

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Application
import android.content.BroadcastReceiver
import android.content.ComponentCallbacks
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Insets
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import androidx.annotation.MainThread
import androidx.core.animation.doOnEnd
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.pixel.intelligentsearch.MainActivity
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.system.GoogleApps
import com.pixel.intelligentsearch.core.theme.DynamicThemeDetector
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import com.pixel.intelligentsearch.feature.widget.WidgetActivity
import com.pixel.intelligentsearch.feature.widget.getGeminiSearchIntent
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The floating search button: a small window drawn over other apps.
 *
 * Permission: it needs "Display over other apps" (SYSTEM_ALERT_WINDOW), which the user grants on Android's own page
 * after the in-app explanation. Google Play allows it for a user-visible utility like this one, a launcher for the
 * app's own search that the user turns on; it is a sensitive permission, so the option is off by default, nothing
 * is drawn without the grant, and a backup can never switch it on. No AccessibilityService is used.
 *
 * No foreground service: Android keeps a process that shows an overlay window at perceptible priority, and the
 * window is added again at every app start (including the one after a reboot, through StartupSync), so a service
 * and its notification would add nothing. While the button is hidden (held down, dragged to the dismiss target, a
 * full-screen app, the search itself open) its window stays attached but fully transparent and untouchable, so
 * Android still delivers the unlock that brings it back and taps pass through to the app below.
 *
 * Every method runs on the main thread.
 */
@SuppressLint("RtlHardcoded") // Positions are physical: the button sits on the screen's left or right edge.
object FloatingSearchOverlays {

    private const val TAG = "FloatingSearch"

    /** The button's diameter, and how far it rests in from the edge. */
    internal const val BUTTON_SIZE_DP = 56
    private const val BUTTON_MARGIN_DP = 8
    private const val SNAP_DURATION_MS = 420L

    /** Idle auto-dim and half-tucked edge state parameters. */
    internal const val IDLE_TUCK_DELAY_MS = 3_500L
    internal const val IDLE_ALPHA = 0.55f
    internal const val IDLE_TUCK_FRACTION = 0.38f
    private const val IDLE_TRANSITION_MS = 320L
    private const val WAKE_TRANSITION_MS = 180L

    /** Bottom-center drag-to-hide pill target geometry. */
    internal const val DISMISS_TARGET_HEIGHT_DP = 52
    internal const val DISMISS_TARGET_BOTTOM_MARGIN_DP = 24
    internal const val DISMISS_TARGET_HIT_RADIUS_DP = 72

    /** Temporary vertical dodge clearance above the soft keyboard (IME). */
    internal const val IME_CLEARANCE_DP = 12
    private const val IME_DODGE_DURATION_MS = 220L

    /** Quick-action menu inward flick thresholds and auto-dismiss timeout. */
    internal const val QUICK_MENU_FLICK_DISTANCE_DP = 36
    internal const val QUICK_MENU_FLICK_MAX_MS = 320L
    private const val QUICK_MENU_FLICK_MIN_VELOCITY_DP = 350
    private const val QUICK_MENU_AUTO_DISMISS_MS = 5_000L
    private const val QUICK_MENU_GAP_DP = 10

    private val SNAP_INTERPOLATOR = UnderdampedSpringInterpolator(
        dampingRatio = ExpressiveMotionTokens.SPATIAL_DEFAULT_DAMPING,
        stiffness = ExpressiveMotionTokens.SPATIAL_DEFAULT_STIFFNESS,
        durationMs = SNAP_DURATION_MS,
    )

    internal enum class QuickAction(val label: String) {
        VOICE("Voice"),
        LENS("Lens"),
        GEMINI("Gemini"),
    }

    private fun safeAreaInsetTypes(): Int =
        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()

    /** Checks both API 33+ ValueAnimator duration scale and Settings.Global animator scale for reduced motion. */
    private fun animationsEnabled(context: Context): Boolean {
        if (!ValueAnimator.areAnimatorsEnabled()) return false
        return runCatching {
            Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }.getOrDefault(true)
    }

    /** Horizontal x coordinate when the button is half-tucked (~38%) into its docked [edge]. */
    internal fun tuckedX(edge: ScreenEdge, sizePx: Int, area: SafeArea): Int {
        val tuckOffset = (sizePx * IDLE_TUCK_FRACTION).roundToInt()
        return when (edge) {
            ScreenEdge.LEFT -> area.left - tuckOffset
            ScreenEdge.RIGHT -> area.right - sizePx + tuckOffset
        }
    }

    /** Screen-pixel center (x, y) of the bottom-center drag-to-hide pill target inside [area]. */
    internal fun dismissTargetCenter(area: SafeArea, density: Float): Pair<Int, Int> {
        val centerX = area.left + area.width / 2
        val targetHeightPx = (DISMISS_TARGET_HEIGHT_DP * density).roundToInt()
        val bottomMarginPx = (DISMISS_TARGET_BOTTOM_MARGIN_DP * density).roundToInt()
        val centerY = max(area.top + targetHeightPx / 2, area.bottom - bottomMarginPx - targetHeightPx / 2)
        return centerX to centerY
    }

    /** Whether a dragged button at ([buttonX], [buttonY]) overlaps the bottom-center drag-to-hide hit zone. */
    internal fun isInDismissTargetZone(
        buttonX: Int,
        buttonY: Int,
        buttonSizePx: Int,
        area: SafeArea,
        density: Float,
    ): Boolean {
        val (targetX, targetY) = dismissTargetCenter(area, density)
        val btnCenterX = buttonX + buttonSizePx / 2f
        val btnCenterY = buttonY + buttonSizePx / 2f
        val dx = btnCenterX - targetX
        val dy = btnCenterY - targetY
        val hitRadiusPx = DISMISS_TARGET_HIT_RADIUS_DP * density
        return dx * dx + dy * dy <= hitRadiusPx * hitRadiusPx
    }

    /**
     * Effective top y for a button docked at [dockedY]: shifts temporarily above the soft keyboard when [imeBottom]
     * overlaps the button, returning cleanly to [dockedY] when [imeBottom] returns to 0.
     */
    internal fun effectiveYFor(
        dockedY: Int,
        buttonSize: Int,
        area: SafeArea,
        displayBottom: Int,
        imeBottom: Int,
        clearancePx: Int,
    ): Int {
        if (imeBottom <= 0) return dockedY
        val imeTop = displayBottom - imeBottom
        val maxAllowedBottom = min(area.bottom, imeTop - clearancePx)
        val maxAllowedY = max(area.top, maxAllowedBottom - buttonSize)
        return min(dockedY, maxAllowedY)
    }

    /** Available quick-action entries, respecting Tor mode and Google Lens installation. */
    internal fun resolveQuickActions(context: Context): List<QuickAction> {
        val app = context.applicationContext ?: context
        val torSelected = NetworkPolicy.torSelected(LaunchSurfaces.prefs(app))
        val actions = mutableListOf(QuickAction.VOICE)
        if (!torSelected && GoogleApps.isLensAvailable(app)) {
            actions += QuickAction.LENS
        }
        if (!torSelected) {
            actions += QuickAction.GEMINI
        }
        return actions
    }

    /** Search overlay launch intent from the floating button (disables wallpaper-hold pop over foreground apps). */
    internal fun searchLaunchIntent(context: Context): Intent {
        val app = context.applicationContext ?: context
        return NotificationShortcut.searchIntent(app).apply {
            putExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, true)
        }
    }

    /** Launch intent for a quick-action menu entry. */
    internal fun quickActionIntent(context: Context, action: QuickAction): Intent {
        val app = context.applicationContext ?: context
        return when (action) {
            QuickAction.VOICE -> NotificationShortcut.voiceIntent(app).apply {
                putExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, true)
            }
            QuickAction.LENS -> NotificationShortcut.lensIntent(app).apply {
                putExtra(WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD, true)
            }
            QuickAction.GEMINI -> getGeminiSearchIntent(app)
        }
    }

    // The window lives as long as the process and holds only the application context (and the window context made
    // from it), so nothing shorter-lived can leak through these.
    @Volatile
    @SuppressLint("StaticFieldLeak")
    private var button: ButtonWindow? = null
    @SuppressLint("StaticFieldLeak")
    private var hooks: Hooks? = null

    /** Search screens started (the overlay itself): the button stays out of its way. */
    private var searchScreens = 0
    private var hiddenUntilUnlock = false

    /** Whether the user has let this app display over other apps. */
    fun canDraw(context: Context): Boolean = Settings.canDrawOverlays(context)

    /** Whether the button's window is up (for tests and the settings page). */
    internal val isButtonShowing: Boolean get() = button != null

    /** The button's view while it shows, for tests that act on it as TalkBack would. */
    internal val buttonView: View? get() = button?.view

    /** The button's window layout parameters while attached, for tests verifying visibility/size/position. */
    internal val buttonLayoutParams: WindowManager.LayoutParams? get() = button?.params

    /** Whether the button is currently idle-dimmed and half-tucked against its docked edge. */
    internal val isButtonIdleTucked: Boolean get() = button?.isIdleTucked == true

    /** Whether the button is currently hidden until the next screen unlock. */
    internal val isButtonHiddenUntilUnlock: Boolean get() = hiddenUntilUnlock

    /** Whether the bottom drag-to-hide target pill is currently visible. */
    internal val isDismissTargetShowing: Boolean get() = button?.isDismissTargetShowing == true

    /** Whether the dragged button is currently inside the bottom drag-to-hide hit zone. */
    internal val isDismissTargetEngaged: Boolean get() = button?.isDismissTargetEngaged == true

    /** Whether the button is currently temporarily shifted above an open soft keyboard. */
    internal val isButtonImeDodged: Boolean get() = button?.isImeDodged == true

    /** Whether the quick-action fan menu is currently visible beside the floating button. */
    internal val isQuickMenuShowing: Boolean get() = button?.isQuickMenuShowing == true

    /** The quick-action menu view while showing, for tests. */
    internal val quickMenuView: View? get() = button?.quickMenuView

    /** The actions currently shown in the quick-action menu, for tests. */
    internal val quickMenuActionsForTest: List<QuickAction> get() = button?.quickMenuActions.orEmpty()

    /** Delivers a window-context configuration update directly to the active button window, for tests. */
    internal fun onWindowConfigurationChangedForTest(newConfig: Configuration) {
        button?.onHostConfigurationChanged(newConfig)
    }

    /** Refreshes the showing button's colors after an app theme setting change. */
    @MainThread
    internal fun refreshTheme(context: Context) {
        val current = button ?: return
        val app = context.applicationContext
        current.applyTheme(LaunchSurfaces.prefs(app), app.resources.configuration)
    }

    /**
     * Brings the button in line with the settings: it shows while its switch is on and the permission granted, and
     * follows a changed edge or position.
     */
    @MainThread
    fun sync(context: Context) {
        val app = context.applicationContext
        val prefs = LaunchSurfaces.prefs(app)
        // Check the stored toggle before Settings.canDrawOverlays so cold startup skips AppOps IPC when off.
        val wantButton = prefs[SettingsManager.FLOATING_SEARCH_BUTTON] && canDraw(app)
        try {
            if (wantButton) installHooks(app)
            when {
                !wantButton -> removeButton()
                button == null -> {
                    val window = ButtonWindow(windowContext(app))
                    try {
                        window.follow(prefs)
                        window.add()
                        button = window
                    } catch (e: RuntimeException) {
                        window.remove()
                        throw e
                    }
                }
                else -> button?.follow(prefs)
            }
        } catch (e: RuntimeException) {
            // WindowManager refuses the window (the grant was just revoked): show nothing rather than crash.
            Log.w(TAG, "Floating search button unavailable", e)
            removeButton()
        }
    }

    private fun removeButton() {
        button?.remove()
        button = null
        hiddenUntilUnlock = false
        hooks?.uninstall()
        hooks = null
        searchScreens = 0
    }

    private fun windowContext(app: Context): Context {
        val display = app.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: return app
        return app.createWindowContext(display, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
    }

    private fun refreshVisibility() {
        button?.applyVisibility()
    }

    internal fun onDiscoverOverlayVisibilityChanged() {
        if (button == null) return
        if (Looper.myLooper() == Looper.getMainLooper()) {
            refreshVisibility()
        } else {
            Handler(Looper.getMainLooper()).post { refreshVisibility() }
        }
    }

    /** Opens the search overlay with the keyboard up, as the Quick Settings tile does. */
    private fun openSearch(context: Context) {
        try {
            // Allowed from the background: the app holds "Display over other apps" and its window was just touched.
            context.startActivity(searchLaunchIntent(context))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not open floating search", e)
        }
    }

    private fun openQuickAction(context: Context, action: QuickAction) {
        try {
            // Allowed from the background: the app holds "Display over other apps" and its window was just touched.
            context.startActivity(quickActionIntent(context, action))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not open floating action $action", e)
        }
    }

    private fun hideButtonUntilUnlock() {
        hiddenUntilUnlock = true
        hooks?.listenForUnlock()
        refreshVisibility()
    }

    // ---- What the button follows: search screens, rotation and the unlock ----

    /**
     * Installed while the floating button is enabled, and torn down in [removeButton] so disabling the feature leaves
     * zero registered [ComponentCallbacks], [Application.ActivityLifecycleCallbacks], or unlock receivers behind.
     */
    private fun installHooks(app: Context) {
        if (hooks?.app === app) return
        hooks?.uninstall()
        searchScreens = com.pixel.intelligentsearch.App.startedOverlayActivityCount
        hooks = Hooks(app).also { it.install() }
    }

    private class Hooks(val app: Context) : Application.ActivityLifecycleCallbacks, ComponentCallbacks {
        private var unlockReceiver: BroadcastReceiver? = null
        private var activityCallbacksRegistered = false
        private var componentCallbacksRegistered = false
        private var displayListenerRegistered = false
        private val mainHandler = Handler(Looper.getMainLooper())
        private var lastDisplayBounds: Rect? = null
        // Re-clamps the floating overlay promptly on foldable inner <-> cover display switches even when
        // Android delivers the display resize before Application.onConfigurationChanged fires.
        // Guards on actual window-bounds changes so LTPO refresh-rate / brightness ticks do zero work.
        private val displayListener = object : DisplayManager.DisplayListener {
            override fun onDisplayAdded(displayId: Int) = Unit
            override fun onDisplayRemoved(displayId: Int) = Unit
            override fun onDisplayChanged(displayId: Int) {
                if (displayId != Display.DEFAULT_DISPLAY) return
                val bounds = runCatching {
                    app.getSystemService(WindowManager::class.java)?.currentWindowMetrics?.bounds
                }.getOrNull() ?: return
                if (bounds == lastDisplayBounds) return
                lastDisplayBounds = Rect(bounds)
                button?.onHostConfigurationChanged(app.resources.configuration)
            }
        }

        fun install() {
            if (!activityCallbacksRegistered) {
                (app as? Application)?.registerActivityLifecycleCallbacks(this)
                activityCallbacksRegistered = app is Application
            }
            if (!componentCallbacksRegistered) {
                app.registerComponentCallbacks(this)
                componentCallbacksRegistered = true
            }
            if (!displayListenerRegistered) {
                runCatching {
                    lastDisplayBounds = app.getSystemService(WindowManager::class.java)
                        ?.currentWindowMetrics?.bounds?.let { Rect(it) }
                    app.getSystemService(DisplayManager::class.java)?.registerDisplayListener(displayListener, mainHandler)
                    displayListenerRegistered = true
                }
            }
        }

        fun uninstall() {
            stopListeningForUnlock()
            if (displayListenerRegistered) {
                runCatching { app.getSystemService(DisplayManager::class.java)?.unregisterDisplayListener(displayListener) }
                displayListenerRegistered = false
            }
            if (componentCallbacksRegistered) {
                runCatching { app.unregisterComponentCallbacks(this) }
                componentCallbacksRegistered = false
            }
            if (activityCallbacksRegistered) {
                runCatching { (app as? Application)?.unregisterActivityLifecycleCallbacks(this) }
                activityCallbacksRegistered = false
            }
        }

        fun listenForUnlock() {
            if (unlockReceiver != null) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    hiddenUntilUnlock = false
                    stopListeningForUnlock()
                    refreshVisibility()
                }
            }
            // Exported: Android 17 sends USER_PRESENT from System UI, which can't reach a receiver that isn't. Safe, as
            // it's a protected broadcast: only Android itself may send it.
            ContextCompat.registerReceiver(app, receiver, IntentFilter(Intent.ACTION_USER_PRESENT), ContextCompat.RECEIVER_EXPORTED)
            unlockReceiver = receiver
        }

        fun stopListeningForUnlock() {
            unlockReceiver?.let { runCatching { app.unregisterReceiver(it) } }
            unlockReceiver = null
        }

        private fun isSearchOverlay(activity: Activity): Boolean =
            activity is MainActivity ||
                activity is com.pixel.intelligentsearch.feature.gemini.GeminiOverlayActivity ||
                activity is com.pixel.intelligentsearch.feature.widget.VoiceNebulaActivity

        override fun onActivityStarted(activity: Activity) {
            if (isSearchOverlay(activity)) {
                searchScreens++
                refreshVisibility()
            }
        }

        override fun onActivityStopped(activity: Activity) {
            if (isSearchOverlay(activity)) {
                searchScreens = max(0, searchScreens - 1)
                refreshVisibility()
            }
        }

        override fun onConfigurationChanged(newConfig: Configuration) {
            button?.onHostConfigurationChanged(newConfig)
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    // ---- The windows ----

    private fun overlayParams(extraFlags: Int = 0): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // Never takes focus or the keyboard; touches outside go to the app below.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or extraFlags,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // Positions are in screen pixels; the safe area already keeps clear of the bars.
        fitInsetsTypes = 0
    }

    /** The screen minus the status bar, navigation bar and cutouts. */
    private fun computeSafeArea(wm: WindowManager, insetsOverride: Insets? = null): Triple<SafeArea, Insets, Rect> {
        val metrics = wm.currentWindowMetrics
        val bounds = Rect(metrics.bounds)
        val insets = insetsOverride ?: metrics.windowInsets.getInsetsIgnoringVisibility(safeAreaInsetTypes())
        val area = SafeArea(
            bounds.left + insets.left,
            bounds.top + insets.top,
            bounds.right - insets.right,
            bounds.bottom - insets.bottom
        )
        return Triple(area, insets, bounds)
    }

    /** Bottom-center translucent dismiss target attached only while a drag is in progress. */
    private class DismissTargetWindow(
        context: Context,
        private val wm: WindowManager,
        colors: FloatingOverlayColors,
    ) {
        val view = FloatingDismissTargetView(context).apply { applyColors(colors) }
        val params = overlayParams(extraFlags = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply {
            title = "Floating search hide target"
        }
        var attached = false
            private set

        fun show(area: SafeArea, density: Float, animate: Boolean) {
            if (attached) return
            val widthSpec = View.MeasureSpec.makeMeasureSpec(max(1, area.width), View.MeasureSpec.AT_MOST)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            view.measure(widthSpec, heightSpec)
            val measuredW = max(view.measuredWidth, (160 * density).roundToInt())
            val measuredH = max(view.measuredHeight, (DISMISS_TARGET_HEIGHT_DP * density).roundToInt())
            val (centerX, centerY) = dismissTargetCenter(area, density)
            params.x = centerX - measuredW / 2
            params.y = centerY - measuredH / 2
            if (runCatching { wm.addView(view, params) }.isSuccess) {
                attached = true
                view.playEnterAnimation(animate)
            }
        }

        fun setEngaged(engaged: Boolean, animate: Boolean) {
            view.setEngaged(engaged, animate)
        }

        fun applyColors(colors: FloatingOverlayColors) {
            view.applyColors(colors)
        }

        fun remove() {
            view.cancelAnimations()
            if (attached) runCatching { wm.removeViewImmediate(view) }
            attached = false
        }
    }

    /** Compact Material 3 quick-action pill attached beside the button after an inward flick. */
    private class QuickMenuWindow(
        context: Context,
        private val wm: WindowManager,
        val actions: List<QuickAction>,
        colors: FloatingOverlayColors,
        onSelect: (QuickAction) -> Unit,
        onOutsideTouch: () -> Unit,
    ) {
        val view = FloatingQuickActionMenuView(context, actions, onSelect, onOutsideTouch).apply {
            applyColors(colors)
        }
        val params = overlayParams(extraFlags = WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH).apply {
            title = "Floating search quick actions"
        }
        var attached = false
            private set

        fun show(
            buttonX: Int,
            buttonY: Int,
            buttonSize: Int,
            edge: ScreenEdge,
            area: SafeArea,
            gapPx: Int,
            animate: Boolean,
        ) {
            if (attached) return
            val widthSpec = View.MeasureSpec.makeMeasureSpec(max(1, area.width), View.MeasureSpec.AT_MOST)
            val heightSpec = View.MeasureSpec.makeMeasureSpec(max(1, area.height), View.MeasureSpec.AT_MOST)
            view.measure(widthSpec, heightSpec)
            val measuredW = view.measuredWidth
            val measuredH = view.measuredHeight
            val rawX = when (edge) {
                ScreenEdge.RIGHT -> buttonX - gapPx - measuredW
                ScreenEdge.LEFT -> buttonX + buttonSize + gapPx
            }
            val rawY = buttonY + (buttonSize - measuredH) / 2
            params.x = rawX.coerceIn(area.left, max(area.left, area.right - measuredW))
            params.y = rawY.coerceIn(area.top, max(area.top, area.bottom - measuredH))
            if (runCatching { wm.addView(view, params) }.isSuccess) {
                attached = true
                view.playEnterAnimation(fromRightEdge = edge == ScreenEdge.RIGHT, animate = animate)
            }
        }

        fun applyColors(colors: FloatingOverlayColors) {
            view.applyColors(colors)
        }

        fun remove() {
            view.cancelAnimations()
            if (attached) runCatching { wm.removeViewImmediate(view) }
            attached = false
        }
    }

    /**
     * An overlay window: attached, kept [View.VISIBLE] collapsed to 1x1, transparent and untouchable while hidden so
     * WindowManager preserves hasOverlayUi and Android's Cached App Freezer does not freeze the process.
     */
    private abstract class OverlayWindow(val context: Context) {
        val wm: WindowManager = context.getSystemService(WindowManager::class.java)
        val params = overlayParams()
        val density: Float get() = context.resources.displayMetrics.density
        abstract val view: View
        protected abstract val visibleWidth: Int
        protected abstract val visibleHeight: Int
        protected open val visibleAlpha: Float get() = 1f
        protected open val isDragging: Boolean get() = false
        var attached = false
        /** A full-screen app (status bar hidden) is showing. */
        var fullScreen = false

        private var cachedSafeArea: SafeArea? = null
        private var lastListenerInsets: Insets? = null
        protected var lastMetricsBounds: Rect? = null
        protected var imeBottomPx: Int = 0

        // Last LayoutParams state sent to WindowManager so drag/spring tail/visibility no-ops skip Binder IPC.
        private var lastX = Int.MIN_VALUE
        private var lastY = Int.MIN_VALUE
        private var lastWidth = Int.MIN_VALUE
        private var lastHeight = Int.MIN_VALUE
        private var lastAlpha = Float.NaN
        private var lastFlags = 0

        open val hidden: Boolean get() = fullScreen || searchScreens > 0 || com.pixel.intelligentsearch.App.hasVisibleDiscoverOverlay

        fun dp(value: Int): Int = (value * density).roundToInt()

        protected fun refreshSafeArea(insetsOverride: Insets? = null): SafeArea {
            val (area, _, bounds) = computeSafeArea(wm, insetsOverride)
            cachedSafeArea = area
            lastMetricsBounds = bounds
            return area
        }

        protected fun clearListenerInsets() {
            lastListenerInsets = null
        }

        protected fun currentSafeArea(): SafeArea = cachedSafeArea ?: refreshSafeArea()

        protected open fun onVisibilityChanged(visible: Boolean) = Unit

        protected open fun onSafeAreaChanged(area: SafeArea) = place(area)

        protected open fun onImeInsetsChanged(area: SafeArea) = Unit

        private fun snapshotAppliedParams() {
            lastX = params.x
            lastY = params.y
            lastWidth = params.width
            lastHeight = params.height
            lastAlpha = params.alpha
            lastFlags = params.flags
        }

        open fun add() {
            view.setOnApplyWindowInsetsListener { v, insets ->
                val nowFullScreen = !insets.isVisible(WindowInsets.Type.statusBars())
                if (nowFullScreen != fullScreen) {
                    fullScreen = nowFullScreen
                    applyVisibility()
                }
                val metricsInsets = wm.currentWindowMetrics.windowInsets
                val metricsBarInsets = metricsInsets.getInsetsIgnoringVisibility(safeAreaInsetTypes())
                val listenerBarInsets = insets.getInsetsIgnoringVisibility(safeAreaInsetTypes())
                // A 56dp overlay view receives view-frame-relative insets (all zeros when clear of system bars);
                // prefer display-level WindowMetrics insets on real devices, falling back to listener insets
                // only when WindowMetrics reports Insets.NONE (e.g. Robolectric unit tests).
                val barInsets = if (metricsBarInsets != Insets.NONE) metricsBarInsets else listenerBarInsets
                // Never call getInsetsIgnoringVisibility(Type.ime()): AOSP unconditionally throws IllegalArgumentException.
                val metricsImeBottom = metricsInsets.getInsets(WindowInsets.Type.ime()).bottom
                val listenerImeBottom = insets.getInsets(WindowInsets.Type.ime()).bottom
                val imeVisible = insets.isVisible(WindowInsets.Type.ime()) ||
                    metricsInsets.isVisible(WindowInsets.Type.ime()) ||
                    metricsImeBottom > 0 ||
                    listenerImeBottom > 0
                val newImeBottom = if (imeVisible) {
                    if (metricsImeBottom > 0) metricsImeBottom else listenerImeBottom
                } else {
                    0
                }
                val barChanged = barInsets != lastListenerInsets
                val imeChanged = newImeBottom != imeBottomPx
                if (barChanged || imeChanged) {
                    val previousArea = cachedSafeArea
                    if (barChanged) {
                        lastListenerInsets = barInsets
                        refreshSafeArea(insetsOverride = barInsets)
                    }
                    if (imeChanged) {
                        imeBottomPx = newImeBottom
                    }
                    val updatedArea = currentSafeArea()
                    if (!isDragging) {
                        if (barChanged && updatedArea != previousArea) {
                            onSafeAreaChanged(updatedArea)
                        } else if (imeChanged) {
                            onImeInsetsChanged(updatedArea)
                        }
                    }
                }
                v.onApplyWindowInsets(insets)
            }
            place()
            applyVisibility(update = false)
            wm.addView(view, params)
            attached = true
            snapshotAppliedParams()
        }

        open fun remove() {
            if (attached) runCatching { wm.removeViewImmediate(view) }
            attached = false
            lastAlpha = Float.NaN
            cachedSafeArea = null
            lastListenerInsets = null
            lastMetricsBounds = null
            imeBottomPx = 0
        }

        abstract fun place(areaOverride: SafeArea? = null)

        fun update() {
            if (!attached) return
            if (params.x == lastX &&
                params.y == lastY &&
                params.width == lastWidth &&
                params.height == lastHeight &&
                params.alpha == lastAlpha &&
                params.flags == lastFlags
            ) return
            if (runCatching { wm.updateViewLayout(view, params) }.isSuccess) {
                snapshotAppliedParams()
            }
        }

        fun applyVisibility(update: Boolean = true) {
            val show = !hidden
            // Keep the root View.VISIBLE (never View.GONE/INVISIBLE) collapsed to 1x1, fully transparent and
            // untouchable while hidden so WindowManager keeps hasOverlayUi active (preventing Android 15-18's
            // Cached App Freezer from freezing/killing the process) while touches pass straight through.
            params.alpha = if (show) visibleAlpha else 0f
            params.flags = if (show) {
                (params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()) or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            } else {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            }
            params.width = if (show) visibleWidth else 1
            params.height = if (show) visibleHeight else 1
            if (view.visibility != View.VISIBLE) {
                view.visibility = View.VISIBLE
            }
            view.importantForAccessibility = if (show) {
                View.IMPORTANT_FOR_ACCESSIBILITY_AUTO
            } else {
                View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            }
            onVisibilityChanged(show)
            if (update) update()
        }
    }

    private class ButtonWindow(context: Context) : OverlayWindow(context), FloatingSearchButtonView.Host {
        override val view = FloatingSearchButtonView(context, this)
        private val mainHandler = Handler(Looper.getMainLooper())
        private var snap: ValueAnimator? = null
        private var pendingSnapTargetX: Int? = null
        private var pendingSnapTargetY: Int? = null
        private var idleAnimator: ValueAnimator? = null
        private var imeDodgeAnimator: ValueAnimator? = null
        private val size: Int get() = dp(BUTTON_SIZE_DP)
        private val margin: Int get() = dp(BUTTON_MARGIN_DP)
        private var edge = ScreenEdge.RIGHT
        private var position = 0
        private var draggingNow = false
        private var idleProgress = 0f
        private var wakingFromIdle = false
        private var accessibilityFocused = false

        private var dismissTarget: DismissTargetWindow? = null
        private var dismissTargetEngaged = false
        private var quickMenu: QuickMenuWindow? = null
        private var overlayColors: FloatingOverlayColors =
            resolveFloatingOverlayColors(context, LaunchSurfaces.prefs(context))

        private val idleTuckRunnable = Runnable { enterIdleTuck() }
        private val quickMenuDismissRunnable = Runnable { hideQuickMenu() }

        private var windowCallbacksRegistered = false
        private var lastOrientation = context.resources.configuration.orientation
        private var lastScreenWidthDp = context.resources.configuration.screenWidthDp
        private var lastScreenHeightDp = context.resources.configuration.screenHeightDp
        private var lastDensityDpi = context.resources.configuration.densityDpi
        private var lastFontScale = context.resources.configuration.fontScale
        private var lastNightMode = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        private var lastPaletteFingerprint = DynamicThemeDetector.paletteFingerprint(context.applicationContext ?: context)

        private val windowConfigCallbacks = object : ComponentCallbacks {
            override fun onConfigurationChanged(newConfig: Configuration) {
                onHostConfigurationChanged(newConfig)
            }

            @Deprecated("Deprecated in Java")
            override fun onLowMemory() = Unit
        }

        override val visibleWidth: Int get() = size
        override val visibleHeight: Int get() = size
        override val visibleAlpha: Float get() = 1f - (1f - IDLE_ALPHA) * idleProgress
        override val isDragging: Boolean get() = draggingNow
        override val hidden: Boolean get() = super.hidden || hiddenUntilUnlock

        val isIdleTucked: Boolean get() = idleProgress > 0.5f
        val isDismissTargetShowing: Boolean get() = dismissTarget?.attached == true
        val isDismissTargetEngaged: Boolean get() = dismissTargetEngaged
        val isImeDodged: Boolean
            get() {
                if (imeBottomPx <= 0) return false
                val area = currentSafeArea()
                val dockedY = FloatingButtonGeometry.yFor(position, size, area)
                return effectiveDockedY(area) < dockedY
            }
        val isQuickMenuShowing: Boolean get() = quickMenu?.attached == true
        val quickMenuView: View? get() = quickMenu?.view
        val quickMenuActions: List<QuickAction> get() = quickMenu?.actions.orEmpty()

        init {
            params.title = "Floating search button"
            params.width = size
            params.height = size
        }

        override fun add() {
            overlayColors = view.applyTheme(LaunchSurfaces.prefs(context))
            super.add()
            if (!windowCallbacksRegistered) {
                runCatching {
                    context.registerComponentCallbacks(windowConfigCallbacks)
                    windowCallbacksRegistered = true
                }
            }
            scheduleIdleTuck()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (!visible) {
                draggingNow = false
                dismissTargetEngaged = false
                hideDismissTarget()
                hideQuickMenu()
                cancelIdleTimerAndAnimator()
                snap?.cancel()
                snap = null
                pendingSnapTargetX = null
                pendingSnapTargetY = null
                imeDodgeAnimator?.cancel()
                imeDodgeAnimator = null
                idleProgress = 0f
                view.setContentHidden(true)
            } else {
                cancelIdleTimerAndAnimator()
                idleProgress = 0f
                params.alpha = visibleAlpha
                val area = currentSafeArea()
                params.x = restingXFor(area)
                params.y = effectiveDockedY(area)
                view.setContentHidden(false)
                scheduleIdleTuck()
            }
        }

        override fun onSafeAreaChanged(area: SafeArea) {
            hideQuickMenu()
            wakeFromIdle(updateWindow = false)
            place(area)
        }

        override fun onImeInsetsChanged(area: SafeArea) {
            hideQuickMenu()
            val targetY = effectiveDockedY(area)
            imeDodgeAnimator?.cancel()
            imeDodgeAnimator = null
            if (params.y == targetY) return
            if (hidden || !animationsEnabled(context)) {
                params.y = targetY
                update()
                return
            }
            val fromY = params.y
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = IME_DODGE_DURATION_MS
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    if (draggingNow || hidden) {
                        anim.cancel()
                        return@addUpdateListener
                    }
                    val fraction = anim.animatedValue as Float
                    params.y = fromY + ((targetY - fromY) * fraction).roundToInt()
                    update()
                }
                doOnEnd { if (imeDodgeAnimator === it) imeDodgeAnimator = null }
            }
            imeDodgeAnimator = animator
            animator.start()
        }

        override fun remove() {
            if (windowCallbacksRegistered) {
                runCatching { context.unregisterComponentCallbacks(windowConfigCallbacks) }
                windowCallbacksRegistered = false
            }
            cancelIdleTimerAndAnimator()
            hideDismissTarget()
            hideQuickMenu()
            snap?.cancel()
            snap = null
            pendingSnapTargetX = null
            pendingSnapTargetY = null
            imeDodgeAnimator?.cancel()
            imeDodgeAnimator = null
            draggingNow = false
            dismissTargetEngaged = false
            accessibilityFocused = false
            idleProgress = 0f
            wakingFromIdle = false
            super.remove()
        }

        fun applyTheme(prefs: SharedPreferences, config: Configuration = context.resources.configuration) {
            overlayColors = view.applyTheme(prefs, config)
            dismissTarget?.applyColors(overlayColors)
            quickMenu?.applyColors(overlayColors)
        }

        fun onHostConfigurationChanged(newConfig: Configuration) {
            val app = context.applicationContext ?: context
            val orientationChanged = newConfig.orientation != lastOrientation
            val screenSizeChanged = newConfig.screenWidthDp != lastScreenWidthDp ||
                newConfig.screenHeightDp != lastScreenHeightDp
            val densityChanged = newConfig.densityDpi != lastDensityDpi
            val fontScaleChanged = newConfig.fontScale != lastFontScale
            val nightMode = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val nightChanged = nightMode != lastNightMode
            val paletteFingerprint = DynamicThemeDetector.paletteFingerprint(app)
            val paletteChanged = paletteFingerprint != lastPaletteFingerprint
            val currentBounds = runCatching { Rect(wm.currentWindowMetrics.bounds) }.getOrNull()
            val boundsChanged = currentBounds != null && currentBounds != lastMetricsBounds

            lastOrientation = newConfig.orientation
            lastScreenWidthDp = newConfig.screenWidthDp
            lastScreenHeightDp = newConfig.screenHeightDp
            lastDensityDpi = newConfig.densityDpi
            lastFontScale = newConfig.fontScale
            lastNightMode = nightMode
            lastPaletteFingerprint = paletteFingerprint

            if (orientationChanged || screenSizeChanged || densityChanged || fontScaleChanged || boundsChanged) {
                // Rotation, new screen size, density, font scale, or display bounds: recompute safe area & place.
                hideDismissTarget()
                hideQuickMenu()
                clearListenerInsets()
                wakeFromIdle(updateWindow = false)
                view.refreshMetrics()
                place()
            }
            if (paletteChanged) {
                DynamicThemeDetector.invalidateCache()
            }
            if (nightChanged || paletteChanged || densityChanged || fontScaleChanged) {
                applyTheme(LaunchSurfaces.prefs(app), newConfig)
            }
        }

        /** Follows the stored edge and height (a restore, another device's settings), unless it put them there itself. */
        fun follow(prefs: SharedPreferences) {
            overlayColors = view.applyTheme(prefs)
            dismissTarget?.applyColors(overlayColors)
            quickMenu?.applyColors(overlayColors)
            val storedEdge = ScreenEdge.from(prefs[SettingsManager.FLOATING_BUTTON_EDGE])
            val storedPosition = prefs[SettingsManager.FLOATING_BUTTON_POSITION]
            if (storedEdge == edge && storedPosition == position && attached) return
            edge = storedEdge
            position = storedPosition
            if (attached) {
                wakeFromIdle(updateWindow = false)
                place()
            }
        }

        override fun place(areaOverride: SafeArea?) {
            val area = areaOverride ?: refreshSafeArea()
            snap?.cancel()
            snap = null
            pendingSnapTargetX = null
            pendingSnapTargetY = null
            imeDodgeAnimator?.cancel()
            imeDodgeAnimator = null
            val buttonSize = size
            params.width = if (hidden) 1 else buttonSize
            params.height = if (hidden) 1 else buttonSize
            params.alpha = if (hidden) 0f else visibleAlpha
            params.x = currentDockedX(area)
            params.y = effectiveDockedY(area)
            update()
            if (!hidden && idleProgress == 0f) {
                scheduleIdleTuck()
            }
        }

        override fun posX(): Int = if (wakingFromIdle) restingXFor() else params.x

        override fun posY(): Int = params.y

        override fun onTouchDown() {
            hideQuickMenu()
            wakeFromIdle(updateWindow = true, animate = true)
        }

        override fun onTouchFinished() {
            scheduleIdleTuck()
        }

        override fun dragTo(x: Int, y: Int) {
            if (!draggingNow) {
                draggingNow = true
                hideQuickMenu()
                wakeFromIdle(updateWindow = false)
                snap?.cancel()
                snap = null
                pendingSnapTargetX = null
                pendingSnapTargetY = null
                imeDodgeAnimator?.cancel()
                imeDodgeAnimator = null
                showDismissTarget()
            }
            val area = currentSafeArea()
            val buttonSize = size
            params.alpha = visibleAlpha
            params.x = FloatingButtonGeometry.clampX(x, buttonSize, area)
            params.y = FloatingButtonGeometry.clampY(y, buttonSize, area)
            update()

            val targetArea = effectiveSafeArea(area)
            val inTarget = isInDismissTargetZone(params.x, params.y, buttonSize, targetArea, density)
            if (inTarget != dismissTargetEngaged) {
                dismissTargetEngaged = inTarget
                dismissTarget?.setEngaged(inTarget, animate = animationsEnabled(context))
                runCatching {
                    val haptics = PixelHapticEngine.get(context)
                    if (inTarget) haptics.performPredictiveBackHaptic(view)
                    else haptics.performPredictiveBackCancelHaptic(view)
                }
            }
        }

        override fun isInwardQuickMenuFlick(dx: Float, dy: Float, velocityX: Float, durationMs: Long): Boolean {
            if (dismissTargetEngaged || durationMs > QUICK_MENU_FLICK_MAX_MS) return false
            val inwardDx = if (edge == ScreenEdge.RIGHT) -dx else dx
            val inwardVelocity = if (edge == ScreenEdge.RIGHT) -velocityX else velocityX
            val minDistancePx = dp(QUICK_MENU_FLICK_DISTANCE_DP).toFloat()
            val area = currentSafeArea()
            val maxDistancePx = area.width * 0.42f
            if (inwardDx < minDistancePx || inwardDx > maxDistancePx) return false
            if (abs(dy) > inwardDx * 0.75f) return false
            if (FloatingButtonGeometry.nearestEdge(params.x, size, area) != edge) return false
            val minVelocityPx = dp(QUICK_MENU_FLICK_MIN_VELOCITY_DP).toFloat()
            return inwardVelocity >= minVelocityPx
        }

        override fun onInwardFlick() {
            draggingNow = false
            dismissTargetEngaged = false
            hideDismissTarget()
            val area = currentSafeArea()
            val targetX = restingXFor(area)
            val targetY = effectiveDockedY(area)
            animateOrSetPosition(targetX, targetY, scheduleIdleAfter = false)
            PixelHapticEngine.playButtonTap(context, view)
            showQuickMenu(targetX, targetY)
        }

        override fun release() {
            draggingNow = false
            val area = currentSafeArea()
            val buttonSize = size
            val targetArea = effectiveSafeArea(area)
            val shouldHide = dismissTargetEngaged ||
                isInDismissTargetZone(params.x, params.y, buttonSize, targetArea, density)
            dismissTargetEngaged = false
            hideDismissTarget()
            if (shouldHide) {
                PixelHapticEngine.playButtonTap(context, view)
                // Restore docked coordinates without overwriting persisted edge/position so unlock returns it there.
                params.x = restingXFor(area)
                params.y = effectiveDockedY(area)
                hideButtonUntilUnlock()
                return
            }

            val (newEdge, target) = FloatingButtonGeometry.snapped(params.x, params.y, buttonSize, area, margin)
            edge = newEdge
            position = FloatingButtonGeometry.positionOf(target.y, buttonSize, area)
            // Remembered for next time; [follow] sees its own values and leaves the animation alone.
            LaunchSurfaces.prefs(context).edit {
                put(SettingsManager.FLOATING_BUTTON_EDGE, newEdge.stored)
                put(SettingsManager.FLOATING_BUTTON_POSITION, position)
            }
            animateOrSetPosition(target.x, effectiveDockedY(area), scheduleIdleAfter = true)
        }

        override fun cancelDrag() {
            draggingNow = false
            dismissTargetEngaged = false
            hideDismissTarget()
            val area = currentSafeArea()
            animateOrSetPosition(restingXFor(area), effectiveDockedY(area), scheduleIdleAfter = true)
        }

        override fun accessibilityMoveTo(x: Int, y: Int) {
            hideQuickMenu()
            wakeFromIdle(updateWindow = false)
            val area = currentSafeArea()
            val buttonSize = size
            val effectiveX = when {
                x == Int.MIN_VALUE -> area.left
                x == Int.MAX_VALUE -> area.right - buttonSize
                x == params.x && pendingSnapTargetX != null -> pendingSnapTargetX!!
                else -> x
            }
            val effectiveY = if (pendingSnapTargetY != null) pendingSnapTargetY!! + (y - params.y) else y
            val clampedX = FloatingButtonGeometry.clampX(effectiveX, buttonSize, area)
            val clampedY = FloatingButtonGeometry.clampY(effectiveY, buttonSize, area)
            val (newEdge, target) = FloatingButtonGeometry.snapped(clampedX, clampedY, buttonSize, area, margin)
            edge = newEdge
            position = FloatingButtonGeometry.positionOf(target.y, buttonSize, area)
            LaunchSurfaces.prefs(context).edit {
                put(SettingsManager.FLOATING_BUTTON_EDGE, newEdge.stored)
                put(SettingsManager.FLOATING_BUTTON_POSITION, position)
            }
            animateOrSetPosition(target.x, effectiveDockedY(area), scheduleIdleAfter = true)
        }

        override fun onAccessibilityFocus() {
            accessibilityFocused = true
            wakeFromIdle(updateWindow = true, animate = true)
        }

        override fun onAccessibilityFocusCleared() {
            accessibilityFocused = false
            scheduleIdleTuck()
        }

        override fun open() {
            hideQuickMenu()
            openSearch(context)
        }

        override fun hideUntilUnlock() {
            hideQuickMenu()
            hideButtonUntilUnlock()
        }

        private fun restingXFor(area: SafeArea = currentSafeArea()): Int =
            FloatingButtonGeometry.restingX(edge, size, area, margin)

        private fun tuckedXFor(area: SafeArea = currentSafeArea()): Int =
            tuckedX(edge, size, area)

        private fun currentDockedX(area: SafeArea = currentSafeArea()): Int {
            val rest = restingXFor(area)
            if (idleProgress <= 0f) return rest
            val tuck = tuckedXFor(area)
            return rest + ((tuck - rest) * idleProgress).roundToInt()
        }

        private fun effectiveDockedY(area: SafeArea = currentSafeArea()): Int {
            val buttonSize = size
            val dockedY = FloatingButtonGeometry.yFor(position, buttonSize, area)
            val displayBottom = lastMetricsBounds?.bottom ?: area.bottom
            return effectiveYFor(dockedY, buttonSize, area, displayBottom, imeBottomPx, dp(IME_CLEARANCE_DP))
        }

        private fun effectiveSafeArea(area: SafeArea = currentSafeArea()): SafeArea {
            if (imeBottomPx <= 0) return area
            val displayBottom = lastMetricsBounds?.bottom ?: area.bottom
            val imeTop = displayBottom - imeBottomPx
            val adjustedBottom = max(area.top + size, min(area.bottom, imeTop - dp(IME_CLEARANCE_DP)))
            return SafeArea(area.left, area.top, area.right, adjustedBottom)
        }

        private fun animateOrSetPosition(targetX: Int, targetY: Int, scheduleIdleAfter: Boolean) {
            val fromX = params.x
            val fromY = params.y
            snap?.cancel()
            snap = null
            pendingSnapTargetX = null
            pendingSnapTargetY = null
            if (!animationsEnabled(context) || (fromX == targetX && fromY == targetY)) {
                params.x = targetX
                params.y = targetY
                update()
                if (scheduleIdleAfter) scheduleIdleTuck()
                return
            }
            pendingSnapTargetX = targetX
            pendingSnapTargetY = targetY
            // Settles against the edge on the spatial spring, as the app's other moving surfaces do.
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SNAP_DURATION_MS
                interpolator = SNAP_INTERPOLATOR
                addUpdateListener { anim ->
                    val value = anim.animatedValue as Float
                    params.x = fromX + ((targetX - fromX) * value).roundToInt()
                    params.y = fromY + ((targetY - fromY) * value).roundToInt()
                    update()
                }
                doOnEnd {
                    if (snap === it) {
                        snap = null
                        pendingSnapTargetX = null
                        pendingSnapTargetY = null
                        if (scheduleIdleAfter) scheduleIdleTuck()
                    }
                }
            }
            snap = animator
            animator.start()
        }

        private fun scheduleIdleTuck() {
            mainHandler.removeCallbacks(idleTuckRunnable)
            if (!attached || hidden || draggingNow || accessibilityFocused || isQuickMenuShowing) return
            mainHandler.postDelayed(idleTuckRunnable, IDLE_TUCK_DELAY_MS)
        }

        private fun cancelIdleTimerAndAnimator() {
            mainHandler.removeCallbacks(idleTuckRunnable)
            idleAnimator?.cancel()
            idleAnimator = null
            wakingFromIdle = false
        }

        private fun wakeFromIdle(updateWindow: Boolean, animate: Boolean = false) {
            cancelIdleTimerAndAnimator()
            val from = idleProgress
            if (from <= 0f) {
                if (!hidden) params.alpha = visibleAlpha
                if (updateWindow) update()
                return
            }
            if (animate && updateWindow && !hidden && !draggingNow && animationsEnabled(context)) {
                val area = currentSafeArea()
                val restX = restingXFor(area)
                val tuckX = tuckedXFor(area)
                wakingFromIdle = true
                val animator = ValueAnimator.ofFloat(from, 0f).apply {
                    duration = WAKE_TRANSITION_MS
                    interpolator = DecelerateInterpolator()
                    addUpdateListener { anim ->
                        if (hidden || draggingNow) {
                            wakingFromIdle = false
                            anim.cancel()
                            return@addUpdateListener
                        }
                        idleProgress = anim.animatedValue as Float
                        params.alpha = visibleAlpha
                        params.x = restX + ((tuckX - restX) * idleProgress).roundToInt()
                        update()
                    }
                    doOnEnd {
                        if (idleAnimator === it) {
                            idleAnimator = null
                            wakingFromIdle = false
                        }
                    }
                }
                idleAnimator = animator
                animator.start()
                return
            }
            idleProgress = 0f
            if (!hidden) {
                params.alpha = visibleAlpha
                if (!draggingNow) {
                    params.x = restingXFor()
                }
            }
            if (updateWindow) update()
        }

        private fun enterIdleTuck() {
            if (!attached || hidden || draggingNow || accessibilityFocused || isQuickMenuShowing) return
            idleAnimator?.cancel()
            idleAnimator = null
            val area = currentSafeArea()
            val restX = restingXFor(area)
            val tuckX = tuckedXFor(area)
            if (!animationsEnabled(context)) {
                idleProgress = 1f
                params.alpha = visibleAlpha
                params.x = tuckX
                update()
                return
            }
            val from = idleProgress
            val animator = ValueAnimator.ofFloat(from, 1f).apply {
                duration = IDLE_TRANSITION_MS
                interpolator = DecelerateInterpolator()
                addUpdateListener { anim ->
                    if (hidden || draggingNow || accessibilityFocused || isQuickMenuShowing) {
                        anim.cancel()
                        return@addUpdateListener
                    }
                    idleProgress = anim.animatedValue as Float
                    params.alpha = visibleAlpha
                    params.x = restX + ((tuckX - restX) * idleProgress).roundToInt()
                    update()
                }
                doOnEnd { if (idleAnimator === it) idleAnimator = null }
            }
            idleAnimator = animator
            animator.start()
        }

        private fun showDismissTarget() {
            if (hidden || dismissTarget?.attached == true) return
            val target = DismissTargetWindow(context, wm, overlayColors)
            target.show(effectiveSafeArea(), density, animate = animationsEnabled(context))
            dismissTarget = target
            dismissTargetEngaged = false
        }

        private fun hideDismissTarget() {
            dismissTarget?.remove()
            dismissTarget = null
            dismissTargetEngaged = false
        }

        private fun showQuickMenu(anchorX: Int, anchorY: Int) {
            hideQuickMenu()
            if (hidden) return
            val actions = resolveQuickActions(context)
            if (actions.isEmpty()) return
            cancelIdleTimerAndAnimator()
            val menu = QuickMenuWindow(
                context = context,
                wm = wm,
                actions = actions,
                colors = overlayColors,
                onSelect = { selected ->
                    hideQuickMenu()
                    openQuickAction(context, selected)
                },
                onOutsideTouch = { hideQuickMenu() },
            )
            menu.show(
                buttonX = anchorX,
                buttonY = anchorY,
                buttonSize = size,
                edge = edge,
                area = effectiveSafeArea(),
                gapPx = dp(QUICK_MENU_GAP_DP),
                animate = animationsEnabled(context),
            )
            if (menu.attached) {
                quickMenu = menu
                mainHandler.removeCallbacks(quickMenuDismissRunnable)
                val dismissDelayMs = runCatching {
                    val am = context.getSystemService(android.view.accessibility.AccessibilityManager::class.java)
                    am?.getRecommendedTimeoutMillis(
                        QUICK_MENU_AUTO_DISMISS_MS.toInt(),
                        android.view.accessibility.AccessibilityManager.FLAG_CONTENT_ICONS or
                            android.view.accessibility.AccessibilityManager.FLAG_CONTENT_CONTROLS
                    )?.toLong()?.coerceAtLeast(QUICK_MENU_AUTO_DISMISS_MS)
                }.getOrNull() ?: QUICK_MENU_AUTO_DISMISS_MS
                mainHandler.postDelayed(quickMenuDismissRunnable, dismissDelayMs)
            }
        }

        private fun hideQuickMenu() {
            mainHandler.removeCallbacks(quickMenuDismissRunnable)
            val wasOpen = quickMenu != null
            quickMenu?.remove()
            quickMenu = null
            if (wasOpen && !hidden && !draggingNow) {
                scheduleIdleTuck()
            }
        }
    }
}
