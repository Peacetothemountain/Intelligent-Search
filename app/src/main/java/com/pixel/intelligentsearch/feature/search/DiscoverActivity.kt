package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.MainActivity
import dagger.hilt.android.AndroidEntryPoint

/**
 * Exported entry point opening Intelligent Search directly to the Discover page, for static app shortcuts
 * and third-party launchers (e.g. Nova Launcher gestures, app shortcuts, and activities).
 */
@AndroidEntryPoint
class DiscoverActivity : MainActivity() {
    override val isExportedEntry: Boolean get() = true
    override val startInDiscover: Boolean get() = true

    companion object {
        const val ACTION_OPEN_DISCOVER = "com.pixel.intelligentsearch.action.OPEN_DISCOVER"
    }
}
