package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.MainActivity
import dagger.hilt.android.AndroidEntryPoint

/**
 * Exported opaque entry point opening Intelligent Search directly to the Discover page in its own task, for
 * home-screen widget shortcuts, static app shortcuts, third-party launchers (e.g. Nova Launcher gestures), and
 * Activity-only handoffs (permissions, widget bind/configure) from the `-1` Discover overlay service.
 */
@AndroidEntryPoint
class DiscoverActivity : MainActivity() {
    override val isExportedEntry: Boolean get() = true
    override val startInDiscover: Boolean get() = true

    companion object {
        const val ACTION_OPEN_DISCOVER = "com.pixel.intelligentsearch.action.OPEN_DISCOVER"
    }
}
