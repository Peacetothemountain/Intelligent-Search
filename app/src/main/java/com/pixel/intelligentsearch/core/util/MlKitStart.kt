package com.pixel.intelligentsearch.core.util

import android.content.Context
import com.google.mlkit.common.MlKit

/**
 * Starts Google ML Kit the first time a feature that uses it is on. Its own start-up provider is removed in the
 * manifest, so nothing of it runs otherwise; it refuses a second start in the same process.
 */
object MlKitStart {
    private var started = false

    @Synchronized
    fun ensure(context: Context) {
        if (started) return
        MlKit.initialize(context.applicationContext)
        started = true
    }
}
