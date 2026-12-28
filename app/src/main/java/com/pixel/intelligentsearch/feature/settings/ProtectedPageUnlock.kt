package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.ClickDebouncer
import androidx.compose.runtime.setValue
import androidx.compose.runtime.getValue
import android.os.Build
import android.os.CancellationSignal
import android.os.SystemClock
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.window.DialogWindowProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.core.util.findActivity
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** How long a settings page takes to slide in; leaving before it settles also popped the page underneath. */
private const val ENTER_TRANSITION_MS = 450L

/** Away from the app for longer than this, a protected page asks again when the user comes back. */
private const val RELOCK_AFTER_MS = 30_000L

/**
 * Guards a settings page behind the user's fingerprint, face or screen lock. When the page opens, the
 * system prompt is shown; on success this returns true, on cancel or failure the page is left exactly
 * once via [onBack]. Devices without a screen
 * lock can't prompt, so the page opens directly.
 *
 * While the page is on screen its window blocks screenshots, screen recording and the Recents thumbnail, and (Android
 * 14 and up) accessibility services other than assistive tools can't read it. If
 * the app is left for more than [RELOCK_AFTER_MS], the content is hidden and the prompt shown again on return.
 * Activity results (a file picked for export) arrive before that check, so a picker round-trip completes first.
 *
 * @return whether the page may show its content.
 */
private class ProtectedWindowState(
    var count: Int,
    val hadSecure: Boolean,
    val markedSensitiveHere: Boolean
)

/** Main-thread reference count per Window so overlapping transitions between protected pages never strip hardening early. */
private val protectedWindows = java.util.WeakHashMap<android.view.Window, ProtectedWindowState>()

/**
 * Hardens the current activity window while a sensitive page (biometric-gated pages, API keys) is on screen:
 * blocks screenshots, screen recording, Recents thumbnails, third-party overlay windows, and non-assistive
 * accessibility scraping (Android 14+). Reference-counted per window so nested or overlapping transitions
 * only restore flags once the last protected page leaves composition.
 */
@Composable
internal fun ProtectedWindowEffect() {
    val context = LocalContext.current
    val activity = context.findActivity()
    DisposableEffect(activity) {
        val window = activity?.window
        if (window != null) {
            val existing = protectedWindows[window]
            if (existing != null) {
                existing.count++
            } else {
                val hadSecure = (window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE) != 0
                if (!hadSecure) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                // Other apps' floating windows can't sit over (or spoof) the page. HIDE_OVERLAY_WINDOWS is a normal,
                // auto-granted permission; if it were ever missing the page must still open.
                runCatching { window.setHideOverlayWindows(true) }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(false)
                // Only accessibility services that are tools for people with disabilities (screen readers, Switch Access)
                // may read or act on the page; others, which can read any screen, see nothing of it. Android 14 and up; a
                // window already marked so (by a page underneath) is left as it is.
                val root = window.decorView
                val markedHere = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && !root.isAccessibilityDataSensitive
                if (markedHere) root.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
                protectedWindows[window] = ProtectedWindowState(count = 1, hadSecure = hadSecure, markedSensitiveHere = markedHere)
            }
        }
        onDispose {
            if (window != null) {
                val state = protectedWindows[window]
                if (state != null) {
                    state.count--
                    if (state.count <= 0) {
                        protectedWindows.remove(window)
                        if (!state.hadSecure) window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                        runCatching { window.setHideOverlayWindows(false) }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) activity.setRecentsScreenshotEnabled(true)
                        if (state.markedSensitiveHere && Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                            window.decorView.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_AUTO)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Hardens a Compose dialog's separate [android.view.Window] and [View] tree with `FLAG_SECURE`,
 * `setHideOverlayWindows(true)`, and Android 14+ `ACCESSIBILITY_DATA_SENSITIVE_YES`. Compose's
 * `SecureFlagPolicy.Inherit` copies only `FLAG_SECURE`, leaving dialog surfaces exposed to
 * overlay tapjacking and non-assistive accessibility services unless hardened here.
 *
 * Must be called inside the dialog's content composable so walking [LocalView.current]'s parents
 * reaches its [DialogWindowProvider]. When [alwaysProtect] is false, applies whenever the host
 * Activity's window is currently hardened by [ProtectedWindowEffect].
 */
@Composable
internal fun ProtectedDialogWindowEffect(alwaysProtect: Boolean = false) {
    val view = LocalView.current
    val context = LocalContext.current
    val activityWindow = context.findActivity()?.window
    val shouldProtect = alwaysProtect || (activityWindow != null && protectedWindows.containsKey(activityWindow))
    DisposableEffect(view, shouldProtect) {
        if (shouldProtect) {
            var parent: android.view.ViewParent? = view.parent
            while (parent != null && parent !is DialogWindowProvider) {
                parent = parent.parent
            }
            val dialogWindow = (parent as? DialogWindowProvider)?.window
            dialogWindow?.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            runCatching { dialogWindow?.setHideOverlayWindows(true) }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                dialogWindow?.decorView?.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
                view.setAccessibilityDataSensitive(View.ACCESSIBILITY_DATA_SENSITIVE_YES)
            }
        }
        onDispose {}
    }
}

@Composable
fun rememberProtectedPageUnlock(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    // Encrypted Backup's: a recognized face opens the page at once, the fingerprint the fallback.
    faceFirst: Boolean = false
): Boolean {
    val context = LocalContext.current
    val activity = context.findActivity()
    var unlocked by remember { mutableStateOf(false) }
    var promptRound by remember { mutableIntStateOf(0) }
    var stoppedAtMs by remember { mutableLongStateOf(0L) }
    var needsRelockPrompt by remember { mutableStateOf(false) }
    var hasLeft by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val enteredAtMs = remember { SystemClock.uptimeMillis() }
    val currentOnBack by rememberUpdatedState(onBack)

    ProtectedWindowEffect()

    fun checkRelock() {
        if (unlocked && stoppedAtMs != 0L && SystemClock.elapsedRealtime() - stoppedAtMs > RELOCK_AFTER_MS) {
            unlocked = false
            needsRelockPrompt = true
        }
        stoppedAtMs = 0L
    }

    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        if (unlocked) stoppedAtMs = SystemClock.elapsedRealtime()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        checkRelock()
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        checkRelock()
        if (!unlocked && needsRelockPrompt) {
            needsRelockPrompt = false
            promptRound++
        }
    }

    LaunchedEffect(promptRound) {
        var active = true
        var left = false
        var completed = false
        var signal: CancellationSignal? = null
        var leaveJob: Job? = null

        val leaveOnce = {
            if (active && !left && !hasLeft) {
                left = true
                hasLeft = true
                val leave = {
                    if (active && !unlocked) {
                        // A back tap during the prompt was debounced; clear it so this exit isn't swallowed.
                        ClickDebouncer.recordClick(0L)
                        ClickDebouncer.recordClick(0L, key = "settings_top_bar_back")
                        currentOnBack()
                    }
                }
                val elapsed = SystemClock.uptimeMillis() - enteredAtMs
                if (elapsed < ENTER_TRANSITION_MS) {
                    leaveJob = scope.launch {
                        delay(ENTER_TRANSITION_MS - elapsed)
                        leave()
                    }
                } else {
                    leave()
                }
            }
        }

        val gate = context.appEntryPoint.biometricSearchGate()
        try {
            when {
                !gate.canPrompt() -> unlocked = true
                activity == null -> {
                    leaveOnce()
                    awaitCancellation()
                }
                else -> {
                    signal = gate.authenticate(
                        activity = activity,
                        title = title,
                        subtitle = subtitle,
                        // The prompt itself can stop the activity; a slow unlock mustn't count as time away.
                        onSuccess = {
                            completed = true
                            if (active) {
                                stoppedAtMs = 0L
                                needsRelockPrompt = false
                                unlocked = true
                            }
                        },
                        onFailure = {
                            completed = true
                            leaveOnce()
                        },
                        faceFirst = faceFirst
                    )
                    awaitCancellation()
                }
            }
        } finally {
            active = false
            leaveJob?.cancel()
            if (!completed) signal?.cancel()
        }
    }
    return unlocked
}
