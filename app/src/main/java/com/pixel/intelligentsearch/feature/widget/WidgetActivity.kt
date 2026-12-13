package com.pixel.intelligentsearch.feature.widget

import android.os.Build
import com.pixel.intelligentsearch.MainActivity
import dagger.hilt.android.AndroidEntryPoint

/**
 * Dedicated trampoline-free entry point for home screen widgets and Quick Settings tiles.
 * Bypasses system splash latency on direct search overlay launches via overlay-specific theme
 * and ensures instant zero-duration activity transitions for Android 15/16/17 (SDK 35+).
 */
@AndroidEntryPoint
class WidgetActivity : MainActivity() {

    companion object {
        /**
         * Disables MainActivity's translucent wallpaper-hold handoff when launched from non-home-screen
         * launch portals (Quick Settings tile, Notification Shortcut, floating button) over arbitrary
         * foreground apps, preventing a mid-entrance pop from the blurred app to the home wallpaper.
         */
        const val EXTRA_DISABLE_WALLPAPER_HOLD = "com.pixel.intelligentsearch.extra.DISABLE_WALLPAPER_HOLD"
    }

    override val translucentLaunch: Boolean get() = true

    override fun finish() {
        super.finish()
        applyZeroTransitions()
    }

    private fun applyZeroTransitions() {
        window.setWindowAnimations(0)
        window.decorView.elevation = 0f
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
