package com.pixel.intelligentsearch.core.ui

import android.content.ContentResolver
import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.format.DateFormat
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import java.lang.ref.WeakReference
import java.util.WeakHashMap

/**
 * Shared ref-counted observer for the system 12/24-hour preference so clock, weather, and Discover composables
 * avoid repeated `DateFormat.is24HourFormat` ContentResolver IPCs while staying reactive to settings changes (NG Designs).
 */
private object Shared24HourFormat {
    private class Entry(initial: Boolean, var lastReadMs: Long) {
        val state = mutableStateOf(initial)
        var refCount = 0
        var observer: ContentObserver? = null

        fun attach(appContext: Context, resolver: ContentResolver) {
            if (refCount++ > 0) return
            val weakContext = WeakReference(appContext)
            val contentObserver = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    val ctx = weakContext.get() ?: return
                    val now = android.os.SystemClock.uptimeMillis()
                    lastReadMs = now
                    state.value = DateFormat.is24HourFormat(ctx)
                }
            }
            observer = contentObserver
            runCatching {
                resolver.registerContentObserver(
                    Settings.System.getUriFor(Settings.System.TIME_12_24),
                    false,
                    contentObserver
                )
            }
            val now = android.os.SystemClock.uptimeMillis()
            if (now - lastReadMs > 1_000L) {
                lastReadMs = now
                val after = DateFormat.is24HourFormat(appContext)
                if (state.value != after) state.value = after
            }
        }

        fun detach(resolver: ContentResolver) {
            if (--refCount > 0) return
            refCount = 0
            val contentObserver = observer
            observer = null
            if (contentObserver != null) {
                runCatching { resolver.unregisterContentObserver(contentObserver) }
            }
        }
    }

    private val entries = WeakHashMap<ContentResolver, Entry>()

    fun stateFor(appContext: Context, resolver: ContentResolver): State<Boolean> = synchronized(entries) {
        val existing = entries[resolver]
        if (existing != null) {
            if (existing.refCount == 0) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - existing.lastReadMs > 1_000L) {
                    existing.lastReadMs = now
                    val current = DateFormat.is24HourFormat(appContext)
                    if (existing.state.value != current) existing.state.value = current
                }
            }
            return@synchronized existing.state
        }
        val now = android.os.SystemClock.uptimeMillis()
        Entry(DateFormat.is24HourFormat(appContext), now).also { entries[resolver] = it }.state
    }

    fun acquire(appContext: Context, resolver: ContentResolver) {
        synchronized(entries) {
            val entry = entries.getOrPut(resolver) {
                Entry(DateFormat.is24HourFormat(appContext), android.os.SystemClock.uptimeMillis())
            }
            entry.attach(appContext, resolver)
        }
    }

    fun release(resolver: ContentResolver) {
        synchronized(entries) {
            val entry = entries[resolver] ?: return
            entry.detach(resolver)
        }
    }
}

/** Observes Android's 12/24-hour clock format via a shared ref-counted [ContentObserver]. */
@Composable
internal fun rememberShared24HourFormat(tickBucket: Long = 0L): Boolean {
    val context = LocalContext.current
    if (isRobolectricTest) {
        // Robolectric's ShadowSettings does not auto-notify ContentObservers; re-read once per tick.
        return remember(context, tickBucket) { DateFormat.is24HourFormat(context) }
    }
    val appContext = remember(context) { context.applicationContext ?: context }
    val resolver = remember(appContext) { appContext.contentResolver }
    val state = remember(appContext, resolver) { Shared24HourFormat.stateFor(appContext, resolver) }
    DisposableEffect(appContext, resolver) {
        Shared24HourFormat.acquire(appContext, resolver)
        onDispose { Shared24HourFormat.release(resolver) }
    }
    return state.value
}
