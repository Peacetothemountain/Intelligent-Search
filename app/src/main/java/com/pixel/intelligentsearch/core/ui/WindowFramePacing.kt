package com.pixel.intelligentsearch.core.ui

import android.app.Activity
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.View
import android.view.Window
import android.view.WindowManager
import androidx.annotation.VisibleForTesting
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Refresh-rate hints for the app's windows, used while gestures and animations run:
 * - Frame-rate category (Android 15+, API 35): the window's decor view asks for a high, normal or low rate, and
 *   scrolling reports its velocity, so an LTPO panel rises with motion and falls back when it stops.
 * - Touch boost (Android 15+): the rate rises as soon as a finger lands, for the length of a gesture.
 * - Mode lock (before Android 15, API 35, which have no per-view hint): a gesture locks the window to the fastest
 *   display mode at the current resolution, and the lock is released when it ends.
 */
object WindowFramePacing {

    /** The app's own category ids, translated to the platform's View.REQUESTED_FRAME_RATE_CATEGORY_* values. */
    const val FRAME_RATE_CATEGORY_HIGH = 4
    const val FRAME_RATE_CATEGORY_NORMAL = 2
    const val FRAME_RATE_CATEGORY_LOW = 1
    const val FRAME_RATE_CATEGORY_NO_PREFERENCE = 0

    /**
     * Safely retrieves the Display instance even if called early in Activity lifecycle before window attachment.
     */
    fun getDisplaySafely(activity: Activity?): Display? {
        if (activity == null) return null
        return try {
            activity.display ?: (activity.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager)?.getDisplay(Display.DEFAULT_DISPLAY)
        } catch (_: Throwable) {
            null
        }
    }

    /**
     * Idempotent release token for a shared-view or shared-window frame-pacing lease.
     * Calling [release] more than once is a safe no-op so overlapping cleanup paths (`try`/`finally`,
     * `onDispose`, or service `detach`) can never decrement another active consumer's reference count.
     */
    fun interface PacingHandle {
        fun release()
    }

    private val NO_OP_HANDLE = PacingHandle {}

    private class ViewPacingState {
        var tokenCount: Int = 0
        var legacyCount: Int = 0
        val totalCount: Int get() = tokenCount + legacyCount
    }

    private class WindowPacingState {
        var tokenCount: Int = 0
        var legacyActive: Boolean = false
        val totalCount: Int get() = tokenCount + if (legacyActive) 1 else 0
    }

    private val pacingLock = Any()
    private val viewPacingStates = WeakHashMap<View, ViewPacingState>()
    private val windowPacingStates = WeakHashMap<Window, WindowPacingState>()

    @VisibleForTesting
    @Volatile
    internal var onDynamicLtpoStateChangedForTest: ((View, Boolean) -> Unit)? = null

    @VisibleForTesting
    @Volatile
    internal var onHighRefreshStateChangedForTest: ((Activity, Boolean) -> Unit)? = null

    /**
     * Acquires a ref-counted high-refresh-rate lease on [activity]'s window and returns an idempotent
     * [PacingHandle]. High refresh rate stays active until the last active consumer releases its handle.
     */
    fun acquireHighRefreshRate(activity: Activity?): PacingHandle {
        val window = activity?.window ?: return NO_OP_HANDLE
        val activate = synchronized(pacingLock) {
            val state = windowPacingStates.getOrPut(window) { WindowPacingState() }
            val wasActive = state.totalCount > 0
            state.tokenCount++
            !wasActive
        }
        if (activate) {
            applyHighRefreshRate(activity)
        }
        val activityRef = WeakReference(activity)
        val windowRef = WeakReference(window)
        val released = AtomicBoolean(false)
        return PacingHandle {
            if (!released.compareAndSet(false, true)) return@PacingHandle
            val targetWindow = windowRef.get()
            val targetActivity = activityRef.get()
            windowRef.clear()
            activityRef.clear()
            if (targetWindow == null) return@PacingHandle
            val deactivate = synchronized(pacingLock) {
                val state = windowPacingStates[targetWindow] ?: return@synchronized false
                if (state.tokenCount > 0) state.tokenCount--
                if (state.totalCount == 0) {
                    windowPacingStates.remove(targetWindow)
                    true
                } else {
                    false
                }
            }
            if (deactivate && targetActivity != null) {
                applyRestoreDefaultRefreshRate(targetActivity)
            }
        }
    }

    /**
     * Escalates display refresh rate to maximum (120Hz / 144Hz) for interactive gestures,
     * flings, predictive back animations, and search overlay expansions.
     * Uses seamless Adaptive Refresh Rate (ARR) on Android 14+ / 15+ / 17 without physical
     * display mode renegotiation stutter.
     */
    fun setHighRefreshRateCategory(activity: Activity?) {
        if (activity == null) return
        val window = activity.window
        if (window == null) {
            applyHighRefreshRate(activity)
            return
        }
        val activate = synchronized(pacingLock) {
            val state = windowPacingStates.getOrPut(window) { WindowPacingState() }
            val wasActive = state.totalCount > 0
            state.legacyActive = true
            !wasActive
        }
        if (activate) {
            applyHighRefreshRate(activity)
        }
    }

    /**
     * Hands the window's refresh rate back to Android once a gesture that asked for the high rate is over: no
     * preferred category, touch boost on (Android's own default) and the panel's LTPO scaling unlocked. Pinning the
     * "normal" category here instead held the whole window near 60 Hz, without touch boost, for every animation and
     * scroll after the first back swipe, which is what made later motion feel sluggish.
     *
     * Active ref-counted leases acquired via [acquireHighRefreshRate] keep high refresh rate alive until they release.
     */
    fun restoreDefaultRefreshRate(activity: Activity?) {
        if (activity == null) return
        val window = activity.window
        if (window == null) {
            applyRestoreDefaultRefreshRate(activity)
            return
        }
        val deactivate = synchronized(pacingLock) {
            val state = windowPacingStates[window]
            if (state == null) {
                true
            } else {
                state.legacyActive = false
                if (state.totalCount == 0) {
                    windowPacingStates.remove(window)
                    true
                } else {
                    false
                }
            }
        }
        if (deactivate) {
            applyRestoreDefaultRefreshRate(activity)
        }
    }

    private fun applyHighRefreshRate(activity: Activity) {
        setFrameRateCategory(activity, FRAME_RATE_CATEGORY_HIGH)
        enableHardwareTouchBoost(activity, true)
        // On Android 15+ (API 35+), ARR and requested frame rate categories handle
        // 120Hz/144Hz transitions seamlessly without mode renegotiation stutter.
        // Fall back to preferredDisplayModeId on Android 12–14 (API 31–34).
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            lockMaxDisplayRefreshRate(activity)
        }
        onHighRefreshStateChangedForTest?.invoke(activity, true)
    }

    private fun applyRestoreDefaultRefreshRate(activity: Activity) {
        setFrameRateCategory(activity, FRAME_RATE_CATEGORY_NO_PREFERENCE)
        enableHardwareTouchBoost(activity, true)
        unlockDisplayRefreshRate(activity)
        onHighRefreshStateChangedForTest?.invoke(activity, false)
    }

    /**
     * Enables hardware touch boost on Android 15+ (API 35+ / Android 17 Canary ZP11).
     * Hardware dynamically boosts LTPO panel to 120Hz upon finger contact.
     */
    private fun enableHardwareTouchBoost(activity: Activity, enabled: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            try {
                val window = activity.window ?: return
                val params = window.attributes
                if (params.frameRateBoostOnTouchEnabled != enabled) {
                    params.setFrameRateBoostOnTouchEnabled(enabled)
                    window.attributes = params
                }
            } catch (_: Throwable) {}
        }
    }

    /**
     * Applies the preferred frame rate category to the window and decor view.
     * Uses the Android 15+ (API 35+) platform API without reflection. Releases before API 35 expose no
     * public per-view frame rate hint, so there the display mode is steered by [lockMaxDisplayRefreshRate].
     */
    fun setFrameRateCategory(activity: Activity, category: Int) {
        val window = activity.window ?: return
        val decorView = window.decorView

        // Android 15+ (API 35+) official requested frame rate category
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            try {
                val targetRateCategory = when (category) {
                    FRAME_RATE_CATEGORY_HIGH -> View.REQUESTED_FRAME_RATE_CATEGORY_HIGH
                    FRAME_RATE_CATEGORY_LOW -> View.REQUESTED_FRAME_RATE_CATEGORY_LOW
                    FRAME_RATE_CATEGORY_NORMAL -> View.REQUESTED_FRAME_RATE_CATEGORY_NORMAL
                    else -> View.REQUESTED_FRAME_RATE_CATEGORY_NO_PREFERENCE
                }
                decorView.setRequestedFrameRate(targetRateCategory)
            } catch (_: Throwable) {}
        }
    }

    /**
     * Informs the display subsystem of dynamic scroll velocity (in pixels/second).
     * On LTPO panels, this drives smooth 120/144Hz ramp-up during fast flings and
     * power-efficient drop to 30Hz or 1Hz when the user halts motion.
     * Direct API 35+ call with zero reflection ([View.setFrameContentVelocity] does not exist before
     * API 35, so calling it on Android 14 would throw on every scroll frame).
     */
    fun setContentVelocity(view: View?, velocityPxPerSec: Float) {
        if (view == null) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            try {
                view.setFrameContentVelocity(abs(velocityPxPerSec))
            } catch (_: Throwable) {}
        }
    }

    /**
     * Acquires a ref-counted high-refresh-rate LTPO pacing lease on [view] and returns an idempotent
     * [PacingHandle]. Overlapping animations or gestures sharing the same [View] keep high-refresh pacing
     * active until the last active handle calls [PacingHandle.release].
     */
    fun acquireDynamicLtpoPacing(view: View?): PacingHandle {
        if (view == null) return NO_OP_HANDLE
        val activate = synchronized(pacingLock) {
            val state = viewPacingStates.getOrPut(view) { ViewPacingState() }
            val wasActive = state.totalCount > 0
            state.tokenCount++
            !wasActive
        }
        if (activate) {
            applyDynamicLtpoPacing(view, active = true)
        }
        val viewRef = WeakReference(view)
        val released = AtomicBoolean(false)
        return PacingHandle {
            if (!released.compareAndSet(false, true)) return@PacingHandle
            val target = viewRef.get()
            viewRef.clear()
            if (target == null) return@PacingHandle
            val deactivate = synchronized(pacingLock) {
                val state = viewPacingStates[target] ?: return@synchronized false
                if (state.tokenCount > 0) state.tokenCount--
                if (state.totalCount == 0) {
                    viewPacingStates.remove(target)
                    true
                } else {
                    false
                }
            }
            if (deactivate) {
                applyDynamicLtpoPacing(target, active = false)
            }
        }
    }

    /**
     * Dynamically adapts LTPO OLED display pacing based on motion state.
     * Prefer [acquireDynamicLtpoPacing] for overlapping consumers on a shared [View] so duplicate
     * releases remain idempotent; this boolean entrypoint cooperates with active ref-counted leases.
     */
    fun setDynamicLtpoPacing(view: View?, isMoving: Boolean) {
        if (view == null) return
        if (isMoving) {
            val activate = synchronized(pacingLock) {
                val state = viewPacingStates.getOrPut(view) { ViewPacingState() }
                val wasActive = state.totalCount > 0
                state.legacyCount++
                !wasActive
            }
            if (activate) {
                applyDynamicLtpoPacing(view, active = true)
            }
        } else {
            val deactivate = synchronized(pacingLock) {
                val state = viewPacingStates[view]
                if (state == null) {
                    true
                } else {
                    if (state.legacyCount > 0) state.legacyCount--
                    if (state.totalCount == 0) {
                        viewPacingStates.remove(view)
                        true
                    } else {
                        false
                    }
                }
            }
            if (deactivate) {
                applyDynamicLtpoPacing(view, active = false)
            }
        }
    }

    private fun applyDynamicLtpoPacing(view: View, active: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            try {
                if (active) {
                    view.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_HIGH)
                } else {
                    view.setRequestedFrameRate(View.REQUESTED_FRAME_RATE_CATEGORY_DEFAULT)
                    view.setFrameContentVelocity(0f)
                }
            } catch (_: Throwable) {}
        }
        onDynamicLtpoStateChangedForTest?.invoke(view, active)
    }

    @VisibleForTesting
    internal fun activeDynamicLtpoPacingCountForTest(view: View): Int = synchronized(pacingLock) {
        viewPacingStates[view]?.totalCount ?: 0
    }

    @VisibleForTesting
    internal fun isDynamicLtpoPacingActiveForTest(view: View): Boolean = activeDynamicLtpoPacingCountForTest(view) > 0

    @VisibleForTesting
    internal fun activeHighRefreshRateCountForTest(activity: Activity): Int = synchronized(pacingLock) {
        val window = activity.window ?: return 0
        windowPacingStates[window]?.totalCount ?: 0
    }

    @VisibleForTesting
    internal fun isHighRefreshRateActiveForTest(activity: Activity): Boolean = activeHighRefreshRateCountForTest(activity) > 0

    @VisibleForTesting
    internal fun resetForTest() {
        synchronized(pacingLock) {
            viewPacingStates.clear()
            windowPacingStates.clear()
        }
        onDynamicLtpoStateChangedForTest = null
        onHighRefreshStateChangedForTest = null
    }

    /**
     * Locks the panel to its fastest refresh rate at the current resolution (see [pickHighRefreshMode]) through
     * [WindowManager.LayoutParams.preferredDisplayModeId]. Leaves the window alone when no faster mode exists.
     */
    fun lockMaxDisplayRefreshRate(activity: Activity?) {
        if (activity == null) return
        try {
            val window = activity.window ?: return
            val display = getDisplaySafely(activity) ?: return

            val current = display.mode
            val currentWidth = current.physicalWidth
            val currentHeight = current.physicalHeight
            val currentRate = current.refreshRate
            var bestId = -1
            var bestRate = currentRate
            val supported = display.supportedModes
            for (i in supported.indices) {
                val mode = supported[i]
                if (mode.physicalWidth == currentWidth &&
                    mode.physicalHeight == currentHeight &&
                    mode.refreshRate >= 90f &&
                    mode.refreshRate > bestRate
                ) {
                    bestRate = mode.refreshRate
                    bestId = mode.modeId
                }
            }
            // Keep locking the current mode when it is already >= 90 Hz (e.g. during touch boost) so LTPO doesn't
            // ramp down mid-gesture while preserving pickHighRefreshMode's "faster than current" contract.
            val modeId = when {
                bestId != -1 -> bestId
                currentRate >= 90f -> current.modeId
                else -> return
            }
            val params = window.attributes
            if (params.preferredDisplayModeId != modeId) {
                params.preferredDisplayModeId = modeId
                window.attributes = params
            }
        } catch (_: Throwable) {}
    }

    /** A display mode's id, physical size and refresh rate. */
    internal data class ModeSpec(val id: Int, val width: Int, val height: Int, val refreshRate: Float)

    /**
     * The fastest mode at [current]'s resolution, or null unless it reaches 90 Hz and beats the current rate. Only
     * modes of the same size are considered: picking a mode by rate alone could switch the panel's resolution.
     */
    internal fun pickHighRefreshMode(modes: List<ModeSpec>, current: ModeSpec): Int? {
        var fastest: ModeSpec? = null
        for (i in modes.indices) {
            val mode = modes[i]
            if (mode.width == current.width && mode.height == current.height) {
                if (fastest == null || mode.refreshRate > fastest.refreshRate) {
                    fastest = mode
                }
            }
        }
        val best = fastest ?: return null
        return best.id.takeIf { best.refreshRate >= 90f && best.refreshRate > current.refreshRate }
    }

    /**
     * Resets preferred display mode ID to default (0), allowing system LTPO OLED dynamic scaling (1Hz - 120Hz).
     */
    fun unlockDisplayRefreshRate(activity: Activity?) {
        if (activity == null) return
        try {
            val window = activity.window ?: return
            val params = window.attributes
            if (params.preferredDisplayModeId != 0) {
                params.preferredDisplayModeId = 0
                window.attributes = params
            }
        } catch (_: Throwable) {}
    }
}
