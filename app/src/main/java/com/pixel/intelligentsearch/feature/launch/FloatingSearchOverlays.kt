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
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import androidx.annotation.MainThread
import androidx.core.animation.doOnEnd
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import com.pixel.intelligentsearch.MainActivity
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.theme.DynamicThemeDetector
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import kotlin.math.max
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
 * and its notification would add nothing. While the button is hidden (held down, a full-screen app, the search
 * itself open) its window stays attached but fully transparent and untouchable, so Android still delivers the
 * unlock that brings it back and taps pass through to the app below.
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
    private val SNAP_INTERPOLATOR = UnderdampedSpringInterpolator(
        dampingRatio = ExpressiveMotionTokens.SPATIAL_DEFAULT_DAMPING,
        stiffness = ExpressiveMotionTokens.SPATIAL_DEFAULT_STIFFNESS,
        durationMs = SNAP_DURATION_MS,
    )

    private fun safeAreaInsetTypes(): Int =
        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout()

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

    /** Opens the search overlay with the keyboard up, as the Quick Settings tile does. */
    private fun openSearch(context: Context) {
        try {
            // Allowed from the background: the app holds "Display over other apps" and its window was just touched.
            context.startActivity(NotificationShortcut.searchIntent(context.applicationContext))
        } catch (e: RuntimeException) {
            Log.w(TAG, "Could not open search", e)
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
        searchScreens = 0
        hooks = Hooks(app).also { it.install() }
    }

    private class Hooks(val app: Context) : Application.ActivityLifecycleCallbacks, ComponentCallbacks {
        private var unlockReceiver: BroadcastReceiver? = null
        private var activityCallbacksRegistered = false
        private var componentCallbacksRegistered = false
        private var lastOrientation = app.resources.configuration.orientation
        private var lastScreenWidthDp = app.resources.configuration.screenWidthDp
        private var lastScreenHeightDp = app.resources.configuration.screenHeightDp
        private var lastDensityDpi = app.resources.configuration.densityDpi
        private var lastNightMode = app.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        private var lastPaletteFingerprint = DynamicThemeDetector.paletteFingerprint(app)

        fun install() {
            if (!activityCallbacksRegistered) {
                (app as? Application)?.registerActivityLifecycleCallbacks(this)
                activityCallbacksRegistered = app is Application
            }
            if (!componentCallbacksRegistered) {
                app.registerComponentCallbacks(this)
                componentCallbacksRegistered = true
            }
        }

        fun uninstall() {
            stopListeningForUnlock()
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
            val orientationChanged = newConfig.orientation != lastOrientation
            val screenSizeChanged = newConfig.screenWidthDp != lastScreenWidthDp ||
                newConfig.screenHeightDp != lastScreenHeightDp
            val densityChanged = newConfig.densityDpi != lastDensityDpi
            val nightMode = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK
            val nightChanged = nightMode != lastNightMode
            val paletteFingerprint = DynamicThemeDetector.paletteFingerprint(app)
            val paletteChanged = paletteFingerprint != lastPaletteFingerprint

            lastOrientation = newConfig.orientation
            lastScreenWidthDp = newConfig.screenWidthDp
            lastScreenHeightDp = newConfig.screenHeightDp
            lastDensityDpi = newConfig.densityDpi
            lastNightMode = nightMode
            lastPaletteFingerprint = paletteFingerprint

            if (orientationChanged || screenSizeChanged || densityChanged) {
                // Rotation, new screen size, or density: put the button back where its settings say.
                button?.place()
            }
            if (paletteChanged) {
                DynamicThemeDetector.invalidateCache()
            }
            if (nightChanged || paletteChanged || densityChanged) {
                button?.applyTheme(LaunchSurfaces.prefs(app), newConfig)
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
        @Deprecated("Deprecated in Java")
        override fun onLowMemory() = Unit
    }

    // ---- The window ----

    private fun overlayParams(): WindowManager.LayoutParams = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // Never takes focus or the keyboard; touches outside go to the app below.
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
        PixelFormat.TRANSLUCENT
    ).apply {
        gravity = Gravity.TOP or Gravity.LEFT
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // Positions are in screen pixels; the safe area already keeps clear of the bars.
        fitInsetsTypes = 0
    }

    /** The screen minus the status bar, navigation bar and cutouts. */
    private fun computeSafeArea(wm: WindowManager): Pair<SafeArea, Insets> {
        val metrics = wm.currentWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets.getInsetsIgnoringVisibility(safeAreaInsetTypes())
        return SafeArea(bounds.left + insets.left, bounds.top + insets.top, bounds.right - insets.right, bounds.bottom - insets.bottom) to insets
    }

    /** An overlay window: attached, gone and untouchable while hidden, laid out from the settings. */
    private abstract class OverlayWindow(val context: Context) {
        val wm: WindowManager = context.getSystemService(WindowManager::class.java)
        val params = overlayParams()
        val density: Float get() = context.resources.displayMetrics.density
        abstract val view: View
        var attached = false
        /** A full-screen app (status bar hidden) is showing. */
        var fullScreen = false

        private var cachedSafeArea: SafeArea? = null
        private var lastSafeAreaInsets: Insets? = null

        // Last LayoutParams state sent to WindowManager so drag/spring tail/visibility no-ops skip Binder IPC.
        private var lastX = Int.MIN_VALUE
        private var lastY = Int.MIN_VALUE
        private var lastWidth = Int.MIN_VALUE
        private var lastHeight = Int.MIN_VALUE
        private var lastAlpha = Float.NaN
        private var lastFlags = 0

        open val hidden: Boolean get() = fullScreen || searchScreens > 0

        fun dp(value: Int): Int = (value * density).roundToInt()

        protected fun refreshSafeArea(): SafeArea {
            val (area, insets) = computeSafeArea(wm)
            cachedSafeArea = area
            lastSafeAreaInsets = insets
            return area
        }

        protected fun currentSafeArea(): SafeArea = cachedSafeArea ?: refreshSafeArea()

        protected open fun onVisibilityChanged(visible: Boolean) = Unit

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
                val barInsets = insets.getInsetsIgnoringVisibility(safeAreaInsetTypes())
                if (barInsets != lastSafeAreaInsets) {
                    refreshSafeArea()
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
            lastSafeAreaInsets = null
        }

        abstract fun place()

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
            // Fully transparent, GONE and untouchable while hidden, so HWUI releases rendering work and Android lets
            // taps pass through to the app below.
            params.alpha = if (show) 1f else 0f
            params.flags = if (show) {
                params.flags and WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE.inv()
            } else {
                params.flags or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
            }
            val targetVisibility = if (show) View.VISIBLE else View.GONE
            if (view.visibility != targetVisibility) {
                view.visibility = targetVisibility
            }
            if (attached) {
                onVisibilityChanged(show)
            }
            if (update) update()
        }
    }

    private class ButtonWindow(context: Context) : OverlayWindow(context), FloatingSearchButtonView.Host {
        override val view = FloatingSearchButtonView(context, this)
        private var snap: ValueAnimator? = null
        private val size: Int get() = dp(BUTTON_SIZE_DP)
        private val margin: Int get() = dp(BUTTON_MARGIN_DP)
        private var edge = ScreenEdge.RIGHT
        private var position = 0

        override val hidden: Boolean get() = super.hidden || hiddenUntilUnlock

        init {
            params.title = "Floating search button"
            params.width = size
            params.height = size
        }

        override fun add() {
            view.applyTheme(LaunchSurfaces.prefs(context))
            super.add()
        }

        override fun onVisibilityChanged(visible: Boolean) {
            if (!visible) view.resetPressState()
        }

        override fun remove() {
            snap?.cancel()
            snap = null
            super.remove()
        }

        fun applyTheme(prefs: SharedPreferences, config: Configuration = context.resources.configuration) {
            view.applyTheme(prefs, config)
        }

        /** Follows the stored edge and height (a restore, another device's settings), unless it put them there itself. */
        fun follow(prefs: SharedPreferences) {
            view.applyTheme(prefs)
            val storedEdge = ScreenEdge.from(prefs[SettingsManager.FLOATING_BUTTON_EDGE])
            val storedPosition = prefs[SettingsManager.FLOATING_BUTTON_POSITION]
            if (storedEdge == edge && storedPosition == position && attached) return
            edge = storedEdge
            position = storedPosition
            if (attached) place()
        }

        override fun place() {
            val area = refreshSafeArea()
            snap?.cancel()
            snap = null
            val buttonSize = size
            params.width = buttonSize
            params.height = buttonSize
            params.x = FloatingButtonGeometry.restingX(edge, buttonSize, area, margin)
            params.y = FloatingButtonGeometry.yFor(position, buttonSize, area)
            update()
        }

        override fun posX(): Int = params.x

        override fun posY(): Int = params.y

        override fun dragTo(x: Int, y: Int) {
            snap?.cancel()
            snap = null
            val area = currentSafeArea()
            val buttonSize = size
            params.x = FloatingButtonGeometry.clampX(x, buttonSize, area)
            params.y = FloatingButtonGeometry.clampY(y, buttonSize, area)
            update()
        }

        override fun release() {
            val area = currentSafeArea()
            val buttonSize = size
            val (newEdge, target) = FloatingButtonGeometry.snapped(params.x, params.y, buttonSize, area, margin)
            edge = newEdge
            position = FloatingButtonGeometry.positionOf(target.y, buttonSize, area)
            // Remembered for next time; [follow] sees its own values and leaves the animation alone.
            LaunchSurfaces.prefs(context).edit {
                put(SettingsManager.FLOATING_BUTTON_EDGE, newEdge.stored)
                put(SettingsManager.FLOATING_BUTTON_POSITION, position)
            }
            val fromX = params.x
            val fromY = params.y
            snap?.cancel()
            snap = null
            if (!ValueAnimator.areAnimatorsEnabled() || (fromX == target.x && fromY == target.y)) {
                params.x = target.x
                params.y = target.y
                update()
                return
            }
            // Settles against the edge on the spatial spring, as the app's other moving surfaces do.
            val animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = SNAP_DURATION_MS
                interpolator = SNAP_INTERPOLATOR
                addUpdateListener { anim ->
                    val value = anim.animatedValue as Float
                    params.x = fromX + ((target.x - fromX) * value).roundToInt()
                    params.y = fromY + ((target.y - fromY) * value).roundToInt()
                    update()
                }
                doOnEnd { if (snap === it) snap = null }
            }
            snap = animator
            animator.start()
        }

        override fun open() = openSearch(context)

        override fun hideUntilUnlock() = hideButtonUntilUnlock()
    }
}
