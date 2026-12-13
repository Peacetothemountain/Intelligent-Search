package com.pixel.intelligentsearch.feature.widget

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.Context
import android.os.Build

/**
 * Activity options for launches that start from a widget, Quick Settings tile or other surface
 * where Intelligent Search isn't in the foreground. Every launch is transition-free.
 *
 * Background Activity Launch opt-in: API 34 and 35 take MODE_BACKGROUND_ACTIVITY_START_ALLOWED.
 * API 36 deprecates it:
 * - PendingIntent creators (and visible senders) request MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE.
 * - Non-visible background service senders (such as a [SearchTileService] fallback) request
 *   MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS because ALLOW_IF_VISIBLE is denied when the sender has no
 *   visible window.
 */
internal object BackgroundLaunchOptions {

    @Suppress("DEPRECATION")
    @SuppressLint("InlinedApi")
    internal fun allowModeForSdk(sdkInt: Int = Build.VERSION.SDK_INT): Int =
        if (sdkInt >= Build.VERSION_CODES.BAKLAVA) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
        } else {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }

    @Suppress("DEPRECATION")
    @SuppressLint("InlinedApi")
    internal fun backgroundServiceAllowModeForSdk(sdkInt: Int = Build.VERSION.SDK_INT): Int =
        if (sdkInt >= Build.VERSION_CODES.BAKLAVA) {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
        } else {
            ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
        }

    /** Options passed when creating a PendingIntent. */
    fun forCreator(context: Context): ActivityOptions =
        ActivityOptions.makeCustomAnimation(context, 0, 0).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setPendingIntentCreatorBackgroundActivityStartMode(allowModeForSdk())
            }
        }

    /** Options passed when this app sends a PendingIntent from a visible surface. */
    fun forSender(context: Context): ActivityOptions =
        ActivityOptions.makeCustomAnimation(context, 0, 0).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setPendingIntentBackgroundActivityStartMode(allowModeForSdk())
            }
        }

    /**
     * Options passed when a non-visible background service (such as [SearchTileService]) sends a PendingIntent
     * fallback: uses [ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS] on API 36+.
     */
    fun forBackgroundServiceSender(context: Context): ActivityOptions =
        ActivityOptions.makeCustomAnimation(context, 0, 0).apply {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                setPendingIntentBackgroundActivityStartMode(backgroundServiceAllowModeForSdk())
            }
        }
}
