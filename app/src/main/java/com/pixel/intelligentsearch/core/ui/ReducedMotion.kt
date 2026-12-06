package com.pixel.intelligentsearch.core.ui

import android.animation.ValueAnimator
import android.content.ContentResolver
import android.database.ContentObserver
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Shared ref-counted observer per [ContentResolver], so dozens of clickable rows, chips, and cards share a single
 * system listener (and zero coroutines) instead of registering one per control. Keyed by [ContentResolver] identity
 * (without pinning the key from inside [Entry]) so separate Robolectric test environments stay isolated and unregister
 * cleanly when disposed.
 */
private object SharedAnimationsObserver {
    private class Entry(initialEnabled: Boolean) {
        val state = mutableStateOf(initialEnabled)
        var refCount = 0
        var api33Listener: Any? = null
        var legacyObserver: ContentObserver? = null

        fun attach(resolver: ContentResolver) {
            if (refCount++ > 0) return
            val current = readEnabledNow()
            if (state.value != current) state.value = current
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val listener = ValueAnimator.DurationScaleChangeListener { scale -> state.value = scale != 0f }
                api33Listener = listener
                ValueAnimator.registerDurationScaleChangeListener(listener)
                val after = ValueAnimator.areAnimatorsEnabled()
                if (state.value != after) state.value = after
            } else {
                val weakResolver = WeakReference(resolver)
                val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
                    override fun onChange(selfChange: Boolean) {
                        val currentResolver = weakResolver.get() ?: return
                        state.value = Settings.Global.getFloat(currentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f
                    }
                }
                legacyObserver = observer
                val initialSetting = runCatching {
                    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE)
                }.getOrNull()
                resolver.registerContentObserver(Settings.Global.getUriFor(Settings.Global.ANIMATOR_DURATION_SCALE), false, observer)
                // Re-read after registration in case the setting changed in the gap before the observer attached.
                val afterSetting = runCatching {
                    Settings.Global.getFloat(resolver, Settings.Global.ANIMATOR_DURATION_SCALE)
                }.getOrNull()
                if (afterSetting != null && afterSetting != initialSetting) {
                    state.value = afterSetting != 0f
                }
            }
        }

        fun detach(resolver: ContentResolver) {
            if (--refCount > 0) return
            refCount = 0
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val listener = api33Listener as? ValueAnimator.DurationScaleChangeListener
                api33Listener = null
                if (listener != null) ValueAnimator.unregisterDurationScaleChangeListener(listener)
            } else {
                val observer = legacyObserver
                legacyObserver = null
                if (observer != null) resolver.unregisterContentObserver(observer)
            }
        }
    }

    private val entries = WeakHashMap<ContentResolver, Entry>()

    private fun readEnabledNow(): Boolean = ValueAnimator.areAnimatorsEnabled()

    fun stateFor(resolver: ContentResolver): State<Boolean> = synchronized(entries) {
        val entry = entries.getOrPut(resolver) { Entry(readEnabledNow()) }
        if (entry.refCount == 0) {
            val current = readEnabledNow()
            if (entry.state.value != current) entry.state.value = current
        }
        entry.state
    }

    fun acquire(resolver: ContentResolver) {
        synchronized(entries) {
            val entry = entries.getOrPut(resolver) { Entry(readEnabledNow()) }
            entry.attach(resolver)
        }
    }

    fun release(resolver: ContentResolver) {
        synchronized(entries) {
            val entry = entries[resolver] ?: return
            entry.detach(resolver)
        }
    }

    fun isEnabledNow(resolver: ContentResolver): Boolean {
        val cached = synchronized(entries) { entries[resolver]?.takeIf { it.refCount > 0 }?.state?.value }
        if (cached != null) return cached
        return readEnabledNow()
    }
}

/** Fast non-composable read for Modifier.Node press animations (uses shared observer state when attached). */
internal fun isAnimationsEnabledNow(resolver: ContentResolver): Boolean =
    SharedAnimationsObserver.isEnabledNow(resolver)

/**
 * False while the user has animations turned off (Accessibility > Remove animations, or an animator duration
 * scale of 0). Compose's own animations already honour this; hand-rolled frame loops must check it themselves.
 *
 * From Android 13 it follows the animator's duration scale itself, which is what animations actually use. Before
 * that it watches the setting, and reads the new value from the setting: the animator's copy may not have caught
 * up yet when the change is announced.
 */
@Composable
fun rememberAnimationsEnabled(): State<Boolean> {
    val context = LocalContext.current
    val appResolver = remember(context) { (context.applicationContext ?: context).contentResolver }
    val entryState = remember(appResolver) { SharedAnimationsObserver.stateFor(appResolver) }
    DisposableEffect(appResolver) {
        SharedAnimationsObserver.acquire(appResolver)
        onDispose { SharedAnimationsObserver.release(appResolver) }
    }
    return entryState
}

/** Test tag on loading indicators, so screenshot tests can wait until a screen has finished loading. */
const val LOADING_INDICATOR_TAG = "loading_indicator"
