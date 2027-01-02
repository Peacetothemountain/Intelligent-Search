package com.pixel.intelligentsearch.feature.widget

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.core.content.IntentCompat
import com.pixel.intelligentsearch.App
import com.pixel.intelligentsearch.MainActivity
import com.pixel.intelligentsearch.core.util.resolveActivityCompat
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.search.SearchActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Opens what a tap on the home screen's search bar opens (the search overlay, Lens, voice, a shortcut) without Pixel
 * Launcher's widget launch animation.
 *
 * Tapped as an activity, the target is grown out of the bar by the launcher (decompiled QuickstepTransitionManager):
 * a copy of the bar's background (the lavender bar at the top), a black fill and a dark scrim for an opaque app, a
 * sharp-cornered window growing out of the rounded bar for a translucent one, and back into the bar on the way home.
 * Tapped as a broadcast, the launcher only hands its animation to this app's next activity start (decompiled
 * QuickstepInteractionHandler's registerRemoteAnimationForNextActivityStart), with a launch cookie that ties the
 * opened task to the bar; [LaunchAnimationSink], started right after and never shown, takes them, so the target opens
 * and closes as it does from anywhere else.
 */
class WidgetLaunchReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val parceledTarget = IntentCompat.getParcelableExtra(intent, EXTRA_TARGET, Intent::class.java) ?: return
        // Reconstruct a clean Intent from the unparceled extra so Android's StrictMode never flags an
        // UnsafeIntentLaunchViolation when starting our own pre-built widget target.
        val target = Intent().apply {
            action = parceledTarget.action
            setDataAndType(parceledTarget.data, parceledTarget.type)
            component = parceledTarget.component
            `package` = parceledTarget.`package`
            parceledTarget.categories?.forEach { addCategory(it) }
            flags = parceledTarget.flags
            sourceBounds = parceledTarget.sourceBounds ?: intent.sourceBounds
            identifier = parceledTarget.identifier
            parceledTarget.extras?.let { putExtras(Bundle(it)) }
        }
        val overlay = target.component?.className.let { it != null && it in OVERLAY_ENTRIES }
        if (overlay) closeLeftoverOverlays(context)
        val launchOptions = backgroundLaunchOptions()
        try {
            // The overlay brings its own entrance; Lens, voice and shortcuts open with Android's usual motion.
            target.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (overlay) {
                target.addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                target.putExtra(EXTRA_LAUNCH_UPTIME_MS, android.os.SystemClock.uptimeMillis())
            }
            if (launchOptions != null) {
                context.startActivity(target, launchOptions)
            } else {
                context.startActivity(target)
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Background activity launch denied for widget tap; refreshing widgets", e)
            // Default home likely switched away from Pixel Launcher before widgets redrew; clear the
            // cached home state and switch widgets back to direct Activity PendingIntents.
            clearHomeCache()
            refreshWidgets(context)
            return
        } catch (e: Exception) {
            Log.w(TAG, "The search bar's tap couldn't open its target", e)
            // Its app was removed or disabled after the bar was drawn and before this process could hear of it: drawn
            // again, the slot points at what it falls back to, and no launch animation is owed for this tap.
            clearHomeCache()
            refreshWidgets(context)
            return
        }
        val knownIsPixel = if (IS_ROBOLECTRIC) {
            homeIsPixelLauncher(context)
        } else {
            cachedHomeIsPixelLauncher(context)
        }
        // Only Pixel Launcher attaches a remote widget launch animation to a broadcast tap; skip the sink
        // once we already know the default home app is another launcher.
        val shouldLaunchSink = knownIsPixel != false &&
            target.component?.className != LaunchAnimationSink::class.java.name
        if (shouldLaunchSink) {
            try {
                val sinkIntent = Intent(context, LaunchAnimationSink::class.java)
                    .addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION or
                            Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
                    )
                if (launchOptions != null) {
                    context.startActivity(sinkIntent, launchOptions)
                } else {
                    context.startActivity(sinkIntent)
                }
            } catch (e: Exception) {
                Log.w(TAG, "The launch animation sink couldn't start", e)
            }
        }
        // Check after launching so the tap never stalls on a PackageManager IPC before startActivity
        // or during the overlay's first frame on Main. Re-verify off the cache on IO so a recent
        // launcher switch heals widgets back to direct Activity PendingIntents right away.
        if (knownIsPixel == false) {
            clearHomeCache()
            refreshWidgets(context)
        } else {
            val appContext = context.applicationContext ?: context
            val dispatched = runCatching {
                appContext.appEntryPoint.applicationScope().launch(Dispatchers.IO) {
                    if (!refreshHomeIsPixelLauncher(appContext)) refreshWidgets(appContext)
                }
            }.isSuccess
            if (!dispatched && IS_ROBOLECTRIC) {
                if (!homeIsPixelLauncher(context)) refreshWidgets(context)
            }
        }
    }

    /**
     * An overlay left in the background would be brought back with a theme placeholder first. Closed here so the bar
     * opens a fresh one, but only when the top activity is still an overlay — if the user opened Settings (or another
     * screen) on top of the overlay, leave that task intact.
     */
    private fun closeLeftoverOverlays(context: Context) {
        if (App.activeOverlayCount == 0) return
        closeLeftoverOverlayTasks(context)
    }

    private fun refreshWidgets(context: Context) {
        onRefreshWidgetsForTest?.let { hook ->
            hook(context)
            return
        }
        runCatching {
            SearchWidgetProvider.updateAllWidgets(context)
        }.onFailure { Log.w(TAG, "Couldn't redraw the widgets for the new home app", it) }
    }

    companion object {
        private const val TAG = "WidgetLaunchReceiver"
        private const val EXTRA_TARGET = "com.pixel.intelligentsearch.extra.WIDGET_LAUNCH_TARGET"
        internal const val EXTRA_LAUNCH_UPTIME_MS = "com.pixel.intelligentsearch.extra.LAUNCH_UPTIME_MS"
        private const val PIXEL_LAUNCHER = "com.google.android.apps.nexuslauncher"
        private const val HOME_CACHE_TTL_MS = 30_000L
        private val IS_ROBOLECTRIC = isRobolectricTest

        @Volatile
        internal var onRefreshWidgetsForTest: ((Context) -> Unit)? = null

        private class HomeCacheEntry(
            val appContextRef: java.lang.ref.WeakReference<Context>,
            val isPixelLauncher: Boolean,
            val timestampMs: Long
        )

        @Volatile
        private var cachedHome: HomeCacheEntry? = null

        internal fun clearHomeCache() {
            cachedHome = null
        }

        /** The activities the overlay opens as, and the voice/Gemini translucent layers, which bring their own entrance too. */
        private val OVERLAY_ENTRIES = setOf(
            MainActivity::class.java.name,
            SearchActivity::class.java.name,
            com.pixel.intelligentsearch.feature.search.DiscoverActivity::class.java.name,
            WidgetActivity::class.java.name,
            VoiceNebulaActivity::class.java.name,
            com.pixel.intelligentsearch.feature.gemini.GeminiOverlayActivity::class.java.name
        )

        internal fun isPureOverlayTask(taskInfo: ActivityManager.RecentTaskInfo?): Boolean {
            val base = taskInfo?.baseActivity?.className ?: return false
            if (base !in OVERLAY_ENTRIES) return false
            val top = taskInfo.topActivity?.className
            return top == null || top in OVERLAY_ENTRIES
        }

        internal fun closeLeftoverOverlayTasks(context: Context) {
            runCatching {
                val am = context.getSystemService(ActivityManager::class.java) ?: return
                for (task in am.appTasks) {
                    runCatching {
                        if (isPureOverlayTask(task.taskInfo)) {
                            task.finishAndRemoveTask()
                        }
                    }
                }
            }
        }

        internal fun backgroundLaunchOptions(): Bundle? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                try {
                    @Suppress("DEPRECATION")
                    val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_IF_VISIBLE
                    } else {
                        ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    }
                    ActivityOptions.makeBasic()
                        .setPendingIntentBackgroundActivityStartMode(mode)
                        .toBundle()
                } catch (_: Throwable) {
                    null
                }
            } else {
                null
            }

        private fun cachedHomeIsPixelLauncher(context: Context): Boolean? {
            if (IS_ROBOLECTRIC) return null
            val appCtx = context.applicationContext ?: context
            val now = android.os.SystemClock.elapsedRealtime()
            val entry = cachedHome ?: return null
            return if (entry.appContextRef.get() === appCtx && (now - entry.timestampMs) in 0..HOME_CACHE_TTL_MS) {
                entry.isPixelLauncher
            } else {
                null
            }
        }

        private fun refreshHomeIsPixelLauncher(context: Context): Boolean {
            val appCtx = context.applicationContext ?: context
            val isPixel = runCatching {
                context.packageManager.resolveActivityCompat(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME))
                    ?.activityInfo?.packageName == PIXEL_LAUNCHER
            }.getOrDefault(false)
            if (!IS_ROBOLECTRIC) {
                cachedHome = HomeCacheEntry(
                    appContextRef = java.lang.ref.WeakReference(appCtx),
                    isPixelLauncher = isPixel,
                    timestampMs = android.os.SystemClock.elapsedRealtime()
                )
            }
            return isPixel
        }

        /**
         * Whether the home screen is Pixel Launcher, which lets a broadcast tap start an activity (it sends widget taps
         * with background activity starts allowed). Other launchers keep activity taps, which always open.
         */
        fun homeIsPixelLauncher(context: Context): Boolean {
            cachedHomeIsPixelLauncher(context)?.let { return it }
            return refreshHomeIsPixelLauncher(context)
        }

        /** A widget tap that opens [target] through this receiver; [requestCode] keeps each tap's own. */
        fun pendingIntent(context: Context, requestCode: Int, target: Intent): PendingIntent = PendingIntent.getBroadcast(
            context,
            requestCode,
            Intent(context, WidgetLaunchReceiver::class.java)
                .putExtra(EXTRA_TARGET, target)
                .setIdentifier(target.identifier)
                .addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            PendingIntent.FLAG_UPDATE_CURRENT or tapFlags(target)
        )

        /**
         * Immutable, except the taps that genuinely need launcher-supplied `sourceBounds`: the search bar pill (which
         * grows out of the bar via [SearchWidgetProvider.ACTION_WIDGET_BAR_TAP]) and [VoiceNebulaActivity] (which
         * anchors above the bar and reads only `sourceBounds`). Every other [WidgetActivity] shortcut — including
         * doodles, voice, Gemini Live, Lens, and Calculator — stays [PendingIntent.FLAG_IMMUTABLE] so a widget host
         * cannot fill in privileged extras.
         */
        fun tapFlags(target: Intent): Int =
            if (growsFromBar(target) || target.component?.className == VoiceNebulaActivity::class.java.name) {
                PendingIntent.FLAG_MUTABLE
            } else {
                PendingIntent.FLAG_IMMUTABLE
            }

        /** Whether [target] is the search bar pill tap that grows the search overlay out of the bar. */
        fun growsFromBar(target: Intent): Boolean =
            target.component?.className == WidgetActivity::class.java.name &&
                target.action == SearchWidgetProvider.ACTION_WIDGET_BAR_TAP
    }
}

/** Never shows (Theme.NoDisplay): it takes the launcher's launch animation and finishes at once. */
class LaunchAnimationSink : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            finish()
        } else {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }
}
