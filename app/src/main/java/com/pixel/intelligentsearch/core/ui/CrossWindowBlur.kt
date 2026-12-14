package com.pixel.intelligentsearch.core.ui

import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.PopupProperties
import java.util.WeakHashMap
import java.util.concurrent.Executor
import java.util.function.Consumer

/** Blur radius behind floating dialogs when cross-window blur is available. */
val DIALOG_BLUR_BEHIND_RADIUS: Dp = 20.dp

/** Blur radius behind floating dropdown and action menus when cross-window blur is available. */
val POPUP_BLUR_BEHIND_RADIUS: Dp = 10.dp

/**
 * Set only in unit tests (build.gradle.kts): Robolectric can't blur behind windows, so screens are drawn as on a phone
 * that has blur on. Never set on a phone.
 */
private val BLUR_IN_TESTS: Boolean? = if (com.pixel.intelligentsearch.BuildConfig.DEBUG) {
    System.getProperty("intelligentsearch.test.crossWindowBlur")?.toBooleanStrictOrNull()
} else {
    null
}

private class ConstantBooleanState(override val value: Boolean) : State<Boolean>

private val TRUE_BLUR_STATE: State<Boolean> = ConstantBooleanState(true)
private val FALSE_BLUR_STATE: State<Boolean> = ConstantBooleanState(false)

/**
 * Shared ref-counted listener per [WindowManager], so every overlay, dialog, and popup shares a single system
 * cross-window-blur listener with zero Binder IPC on recomposition and zero coroutine overhead.
 */
private object SharedCrossWindowBlurObserver {
    private class Entry(initialEnabled: Boolean) {
        val state = mutableStateOf(initialEnabled)
        var refCount = 0
        var listener: Consumer<Boolean>? = null

        fun attach(windowManager: WindowManager, executor: Executor) {
            if (refCount++ > 0) return
            val consumer = Consumer<Boolean> { enabled -> state.value = enabled }
            listener = consumer
            // Called once immediately with the current state, then on every change.
            runCatching { windowManager.addCrossWindowBlurEnabledListener(executor, consumer) }
                .onFailure {
                    listener = null
                    state.value = readEnabledNow(windowManager)
                }
        }

        fun detach(windowManager: WindowManager) {
            if (--refCount > 0) return
            refCount = 0
            val consumer = listener
            listener = null
            if (consumer != null) runCatching { windowManager.removeCrossWindowBlurEnabledListener(consumer) }
        }
    }

    private val entries = WeakHashMap<WindowManager, Entry>()

    private fun readEnabledNow(windowManager: WindowManager): Boolean =
        runCatching { windowManager.isCrossWindowBlurEnabled }.getOrDefault(false)

    fun stateFor(windowManager: WindowManager): State<Boolean> = synchronized(entries) {
        val existing = entries[windowManager]
        if (existing != null) {
            if (existing.refCount == 0) {
                val current = readEnabledNow(windowManager)
                if (existing.state.value != current) existing.state.value = current
            }
            return@synchronized existing.state
        }
        val created = Entry(readEnabledNow(windowManager))
        entries[windowManager] = created
        created.state
    }

    fun acquire(windowManager: WindowManager, executor: Executor) {
        synchronized(entries) {
            val entry = entries.getOrPut(windowManager) { Entry(readEnabledNow(windowManager)) }
            entry.attach(windowManager, executor)
        }
    }

    fun release(windowManager: WindowManager) {
        synchronized(entries) {
            val entry = entries[windowManager] ?: return
            entry.detach(windowManager)
        }
    }
}

/**
 * Whether the system blurs what is behind a window right now. It turns off with Battery Saver, on phones that can't
 * afford it, and with some accessibility settings, and back on later, so this follows it as it changes. While it is
 * off a window's blur radius draws nothing, and the overlay stands in for it ([overlayScrimAlpha]).
 */
@Composable
fun rememberCrossWindowBlurEnabled(): State<Boolean> {
    if (com.pixel.intelligentsearch.BuildConfig.DEBUG) {
        val testBlur = BLUR_IN_TESTS
        if (testBlur != null) return if (testBlur) TRUE_BLUR_STATE else FALSE_BLUR_STATE
    }
    return rememberRawCrossWindowBlurEnabled()
}

/**
 * Shared ref-counted [WindowManager.isCrossWindowBlurEnabled] state without the `crossWindowBlur` test override,
 * allowing callers with their own test property (such as `Glass.kt`) to share the exact same system listener.
 */
@Composable
internal fun rememberRawCrossWindowBlurEnabled(): State<Boolean> {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val windowManager = remember(context, appContext) {
        appContext.getSystemService(WindowManager::class.java)
            ?: context.getSystemService(WindowManager::class.java)
    } ?: return FALSE_BLUR_STATE
    val state = remember(windowManager) { SharedCrossWindowBlurObserver.stateFor(windowManager) }
    DisposableEffect(windowManager) {
        SharedCrossWindowBlurObserver.acquire(windowManager, appContext.mainExecutor)
        onDispose { SharedCrossWindowBlurObserver.release(windowManager) }
    }
    return state
}

/**
 * [DialogProperties] with behind-window blur while the system allows cross-window blur, clearing it automatically
 * when blur is turned off (Battery Saver or accessibility settings). Leaves the platform dim amount unchanged.
 */
@Composable
fun rememberBlurredDialogProperties(
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    usePlatformDefaultWidth: Boolean = true,
    decorFitsSystemWindows: Boolean = true,
    blurRadius: Dp = DIALOG_BLUR_BEHIND_RADIUS
): DialogProperties {
    val blurEnabled by rememberCrossWindowBlurEnabled()
    val effectiveBlur = if (blurEnabled) blurRadius else 0.dp
    return remember(dismissOnBackPress, dismissOnClickOutside, usePlatformDefaultWidth, decorFitsSystemWindows, effectiveBlur) {
        DialogProperties(
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
            usePlatformDefaultWidth = usePlatformDefaultWidth,
            decorFitsSystemWindows = decorFitsSystemWindows,
            blurBehindRadius = effectiveBlur
        )
    }
}

/**
 * [PopupProperties] with subtle behind-window blur for floating menus while cross-window blur is enabled,
 * clearing it automatically when blur is turned off.
 */
@Composable
fun rememberBlurredPopupProperties(
    focusable: Boolean = true,
    dismissOnBackPress: Boolean = true,
    dismissOnClickOutside: Boolean = true,
    blurRadius: Dp = POPUP_BLUR_BEHIND_RADIUS
): PopupProperties {
    val blurEnabled by rememberCrossWindowBlurEnabled()
    val effectiveBlur = if (blurEnabled) blurRadius else 0.dp
    return remember(focusable, dismissOnBackPress, dismissOnClickOutside, effectiveBlur) {
        PopupProperties(
            focusable = focusable,
            dismissOnBackPress = dismissOnBackPress,
            dismissOnClickOutside = dismissOnClickOutside,
            blurBehindRadius = effectiveBlur
        )
    }
}
