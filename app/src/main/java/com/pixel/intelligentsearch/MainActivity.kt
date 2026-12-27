package com.pixel.intelligentsearch
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import com.pixel.intelligentsearch.feature.widget.launchGeminiCornerOverlay
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.content.Context
import com.pixel.intelligentsearch.feature.settings.SettingsActivity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import androidx.lifecycle.lifecycleScope
import androidx.compose.ui.Modifier
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.feature.search.SearchOverlayScreen
import androidx.compose.foundation.layout.Box
import android.app.SearchManager

import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.search.SearchViewModel
import dagger.hilt.android.AndroidEntryPoint
import androidx.core.graphics.drawable.toDrawable

@AndroidEntryPoint
open class MainActivity :
    ComponentActivity(),
    com.pixel.intelligentsearch.core.system.WaitsForPermissionGrant,
    com.pixel.intelligentsearch.feature.search.today.cards.widget.HostWidgetConfigureBridge {

    @javax.inject.Inject
    lateinit var multiProfileManager: dagger.Lazy<com.pixel.intelligentsearch.core.profile.MultiProfileManager>

    @javax.inject.Inject
    lateinit var settingsManager: com.pixel.intelligentsearch.core.data.SettingsManager

    @javax.inject.Inject
    lateinit var historyDao: dagger.Lazy<com.pixel.intelligentsearch.core.data.HistoryDao>

    private val searchViewModel: SearchViewModel by viewModels()
    private var openPacingHandle: com.pixel.intelligentsearch.core.ui.WindowFramePacing.PacingHandle? = null
    private val adpfThermalManager by lazy { com.pixel.intelligentsearch.core.performance.ADPFThermalManager.getInstance(this) }
    private val frameMetricsMonitor by lazy { com.pixel.intelligentsearch.core.performance.FrameMetricsMonitor(adpfThermalManager) }
    private var perfMonitoringAttached = false
    private val attachPerfMonitoring = Runnable {
        if (!isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
            val thermal = adpfThermalManager
            thermal.whenMonitorReady(waitWatch) {
                if (!perfMonitoringAttached && !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) {
                    perfMonitoringAttached = true
                    frameMetricsMonitor.attach(this)
                    thermal.startHeadroomMonitoring()
                }
            }
        }
    }

    /**
     * Whether this entry opens see-through, without the wallpaper, until the overlay's blur is full: opened over the
     * home screen (the search bar opens [WidgetActivity]), the blur then fades in over it instead of the home screen
     * vanishing in one frame (Android hides whatever is behind a window that shows the wallpaper at once).
     */
    protected open val translucentLaunch: Boolean get() = false

    /** Exported entry points (SearchActivity, DiscoverActivity) ignore privileged internal action extras. */
    protected open val isExportedEntry: Boolean get() = false

    /** Whether this entry opens directly into the Discover page (with the keyboard kept hidden). */
    protected open val startInDiscover: Boolean get() = false

    /** True while a [translucentLaunch] holds the wallpaper back. */
    private var wallpaperHeld by androidx.compose.runtime.mutableStateOf(false)

    /**
     * True when launched over an arbitrary foreground app (QS Tile, Notification Shortcut, Floating Button)
     * with [com.pixel.intelligentsearch.feature.widget.WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD], keeping the
     * blurred foreground app behind the translucent window without ever swapping to [FLAG_SHOW_WALLPAPER] or
     * calling [setTranslucent](false).
     */
    private var disableWallpaperHold by androidx.compose.runtime.mutableStateOf(false)

    private fun shouldDisableWallpaperHold(intent: Intent?): Boolean =
        Companion.shouldDisableWallpaperHold(isExportedEntry = isExportedEntry, intent = intent)

    /**
     * True while the overlay has opened its own settings above it, which may come back to it (Back Swipe to Overlay). */
    private var awayInOwnSettings = false

    /**
     * True while the user turns on a permission on Android's page, opened from the overlay over it (Usage Access for
     * screen time): the overlay waits behind it with what was typed, so Back comes back to the search.
     */
    private var awayGrantingAccess = false

    override fun waitWhileGranting(waiting: Boolean) {
        awayGrantingAccess = waiting
    }

    /**
     * True from the search being opened over a locked phone (the assistant gesture on the lock screen) until the
     * phone is unlocked: the search waits behind the lock screen, never over it, and shows once the unlock is given.
     */
    private var awaitingUnlock = false

    /**
     * True when voice search was requested while the keyguard was locked: deferred until the keyguard actually
     * dismisses so live microphone recording never starts behind the lock screen.
     */
    private var pendingVoiceAfterUnlock = false

    private fun phoneLocked(): Boolean =
        getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true

    /**
     * Opened by the assistant gesture while the phone is locked: asks the lock screen for the unlock and waits for it.
     * Out of sight behind the lock screen the overlay would otherwise close itself ([onStop]), and the gesture ended
     * in nothing. An unlock that is refused or given up closes the search, so it can't turn up at some later unlock.
     * Every other way in opens as it always did: the tile and the widget unlock first themselves.
     */
    private fun waitForUnlockIfLocked() {
        val keyguard = getSystemService(android.app.KeyguardManager::class.java) ?: return
        val fromAssistant = !isExportedEntry &&
            runCatching { intent?.getStringExtra("voice_source") == "assistant_overlay" }.getOrDefault(false)
        if (!keyguard.isKeyguardLocked) {
            awaitingUnlock = false
            if (pendingVoiceAfterUnlock && !isFinishing && !isDestroyed) {
                pendingVoiceAfterUnlock = false
                searchViewModel.requestVoice()
            }
            return
        }
        if (!fromAssistant && !pendingVoiceAfterUnlock) {
            awaitingUnlock = false
            return
        }
        if (awaitingUnlock) return
        awaitingUnlock = true
        keyguard.requestDismissKeyguard(this, object : android.app.KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                awaitingUnlock = false
                if (pendingVoiceAfterUnlock && !isFinishing && !isDestroyed) {
                    pendingVoiceAfterUnlock = false
                    searchViewModel.requestVoice()
                }
            }

            override fun onDismissCancelled() = leaveUnopened()

            override fun onDismissError() = leaveUnopened()
        })
    }

    private fun leaveUnopened() {
        awaitingUnlock = false
        pendingVoiceAfterUnlock = false
        // Still locked: the unlock wasn't given. Unlocked after all, the search is wanted and stays.
        if (phoneLocked() && !isFinishing && !isDestroyed) finishAndRemoveTask()
    }

    /**
     * While the overlay waits out of sight behind a speech recognizer or one of Android's permission pages opened over
     * it in its task, checks now and then that the user is still there. Gone Home or to another app instead of Back,
     * the waiting overlay would stay behind (a search opened from the launcher's bar came up over it, and Back showed
     * the old search), so it closes then, and that screen with it.
     *
     * Where that can't be told (Android 12, a permission page that opened in a task of its own), the overlay gives up
     * once the screen it waited for has been out of sight for [WAIT_GIVE_UP_MS], counted from when the user left it,
     * instead of waiting and checking for good. Time with the screen off or locked doesn't count: the user comes back
     * to where they were. Only the overlay closes then, unless it is the top of its task: the user may still come back
     * to the screen it waited for.
     */
    private val leftWhileWaiting = object : Runnable {
        override fun run() {
            if (isFinishing || (!awaitingSpeech && !awayGrantingAccess)) return
            val now = android.os.SystemClock.uptimeMillis()
            val inSight: Boolean? = if (hasWindowFocus()) {
                true
            } else if (!screenInUse()) {
                null
            } else if (!canTellTaskInSight) {
                false
            } else {
                val task = fetchOwnTask()
                if (task != null && !task.isVisible && (task.topActivity != componentName || awaitingSpeech)) {
                    finishAndRemoveTask()
                    return
                }
                task?.isVisible == true
            }
            when (inSight) {
                true -> outOfSightFor = 0L
                false -> outOfSightFor += now - lastWaitCheck
                null -> Unit
            }
            lastWaitCheck = now
            if (outOfSightFor >= WAIT_GIVE_UP_MS) {
                if (isTopOfTask()) finishAndRemoveTask() else finish()
            } else {
                waitWatch.postDelayed(this, if (canTellTaskInSight) WAIT_CHECK_MS else WAIT_GIVE_UP_MS - outOfSightFor)
            }
        }
    }

    private val waitWatch = android.os.Handler(android.os.Looper.getMainLooper())

    /** When the waiting overlay last checked ([leftWhileWaiting]), on the clock its checks run by. */
    private var lastWaitCheck = 0L

    /** How long the screen the overlay waits for has been out of sight, with the screen on, since the user left it. */
    private var outOfSightFor = 0L

    /**
     * Whether Android says if a task is in sight (12L and newer), which [leftForAnotherTask] needs to decide anything.
     * Android 12 doesn't, so there the overlay only gives up in the end.
     */
    private val canTellTaskInSight get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S_V2

    /** Queries ActivityManager once for this overlay's [android.app.TaskInfo]. */
    private fun fetchOwnTask(): android.app.TaskInfo? = runCatching {
        getSystemService(android.app.ActivityManager::class.java).appTasks
            .firstOrNull { it.taskInfo?.taskId == taskId }?.taskInfo
    }.getOrNull()

    /** This overlay's task as Android sees it now, with the screen on and unlocked; null otherwise. */
    private fun ownTaskWhileInUse(): android.app.TaskInfo? = if (screenInUse()) fetchOwnTask() else null

    private fun screenInUse(): Boolean = runCatching {
        getSystemService(android.os.PowerManager::class.java)?.isInteractive == true &&
            getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked != true
    }.getOrDefault(true)

    /**
     * When this overlay's screen last changed: the phone folded or unfolded onto its other display (or turned). A fold
     * stops the overlay as the other display comes up, often behind the lock screen; that isn't leaving it.
     */
    private var displayChangedAt = Long.MIN_VALUE / 2

    private val displayChanges = object : android.hardware.display.DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            val own = runCatching { display?.displayId }.getOrNull() ?: android.view.Display.DEFAULT_DISPLAY
            if (displayId == own) displayChangedAt = android.os.SystemClock.uptimeMillis()
        }
    }

    /**
     * Whether this stop came from the screen rather than the user: it went off or locked, or the phone folded onto its
     * other display. The overlay then stays as it is, with what was typed, its results and the tutorial's step, and
     * shows again once the user is back ([heldOutOfSight]).
     */
    private fun stoppedByScreen(): Boolean = runCatching {
        getSystemService(android.os.PowerManager::class.java)?.isInteractive == false ||
            phoneLocked() ||
            android.os.SystemClock.uptimeMillis() - displayChangedAt <= SCREEN_CHANGE_MS
    }.getOrDefault(false)

    /** True while the overlay, stopped by the screen ([stoppedByScreen]), waits to be shown again. */
    private var heldForScreen = false

    /** When the screen was first back in use, unlocked and on, while the overlay was held; 0 until then. */
    private var heldInUseSince = 0L

    /** Registered only while [heldForScreen] waits for the screen to wake/unlock, replacing 2 Hz screen-off polling. */
    private var screenWakeReceiverRegistered = false
    private val screenWakeReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (!heldForScreen || isFinishing) {
                unregisterScreenWakeReceiver()
                return
            }
            if (screenInUse()) {
                unregisterScreenWakeReceiver()
                heldInUseSince = android.os.SystemClock.uptimeMillis()
                waitWatch.removeCallbacks(heldOutOfSight)
                waitWatch.postDelayed(heldOutOfSight, HOLD_CHECK_MS)
            }
        }
    }

    private fun registerScreenWakeReceiver(): Boolean {
        if (screenWakeReceiverRegistered) return true
        val filter = android.content.IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        val registered = runCatching {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                screenWakeReceiver,
                filter,
                androidx.core.content.ContextCompat.RECEIVER_EXPORTED
            )
            screenWakeReceiverRegistered = true
        }.isSuccess
        if (registered && screenInUse()) {
            unregisterScreenWakeReceiver()
            heldInUseSince = android.os.SystemClock.uptimeMillis()
            waitWatch.removeCallbacks(heldOutOfSight)
            waitWatch.postDelayed(heldOutOfSight, HOLD_CHECK_MS)
        }
        return registered
    }

    private fun unregisterScreenWakeReceiver() {
        if (!screenWakeReceiverRegistered) return
        screenWakeReceiverRegistered = false
        runCatching { unregisterReceiver(screenWakeReceiver) }
    }

    /**
     * While the overlay is held through a fold or the screen locking: once the screen is in use again it either shows
     * (onStart lets the hold go) or the user has gone somewhere else from the lock screen or the other display, and it
     * closes then as a stop always closes it. Time with the screen off or locked doesn't count, and waits passively on
     * [screenWakeReceiver] so the process can freeze with zero wakeups while the screen stays off.
     */
    private val heldOutOfSight = object : Runnable {
        override fun run() {
            if (isFinishing || !heldForScreen) return
            if (!screenInUse()) {
                heldInUseSince = 0L
                if (!registerScreenWakeReceiver()) {
                    waitWatch.postDelayed(this, HOLD_CHECK_MS)
                }
                return
            }
            val now = android.os.SystemClock.uptimeMillis()
            if (heldInUseSince == 0L) heldInUseSince = now
            val inUseFor = now - heldInUseSince
            val left = if (canTellTaskInSight) {
                inUseFor >= HOLD_GRACE_MS && fetchOwnTask()?.isVisible == false
            } else {
                inUseFor >= HOLD_GIVE_UP_MS
            }
            if (left) {
                heldForScreen = false
                unregisterScreenWakeReceiver()
                if (!startInDiscover) searchViewModel.onQueryChanged("")
                if (isTopOfTask()) finishAndRemoveTask() else finish()
            } else {
                waitWatch.postDelayed(this, HOLD_CHECK_MS)
            }
        }
    }

    override fun onRestart() {
        super.onRestart()
        // Brought back by Android just after it closed itself out of sight: a new search (Home, then search again)
        // that would go down with it opens afresh. Back from an app it opened goes on Home as always.
        if (isFinishing && closedOutOfSight && !backFromOpened()) reopenFresh(intent)
    }

    /** Whether this app opened something a moment ago, so a return to the overlay is Back from that. */
    private fun backFromOpened(): Boolean =
        android.os.SystemClock.uptimeMillis() - com.pixel.intelligentsearch.core.system.OutgoingLaunch.at < BACK_FROM_OPENED_MS

    override fun onStart() {
        super.onStart()
        waitWatch.removeCallbacks(leftWhileWaiting)
        waitWatch.removeCallbacks(heldOutOfSight)
        unregisterScreenWakeReceiver()
        heldForScreen = false
        awayInOwnSettings = false
        awayGrantingAccess = false
        waitForUnlockIfLocked()
        window.decorView.removeCallbacks(attachPerfMonitoring)
        window.decorView.post(attachPerfMonitoring)
    }

    override fun onDestroy() {
        pendingVoiceAfterUnlock = false
        if (isFinishing && pendingDiscoverWidgetId != 0) {
            val orphanId = pendingDiscoverWidgetId
            pendingDiscoverWidgetId = 0
            pendingDiscoverWidgetProvider = null
            pendingDiscoverReplaceCardId = null
            pendingDiscoverForceConfigure = false
            val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(this)
            val store = com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(applicationContext)
            if (store.isLoaded.value && !isDiscoverWidgetInLayout(orphanId)) {
                cards.remove(orphanId)
            } else {
                cards.releaseAddHold(orphanId)
            }
        }
        // Closed out of sight in the very moment a new search brought its task back (Home, then search again): Android
        // shows the task, but the search went down with this overlay. It opens afresh instead.
        if (closedOutOfSight && !backFromOpened() && canTellTaskInSight && ownTaskWhileInUse()?.isVisible == true) reopenFresh(intent)
        waitWatch.removeCallbacks(closeAfterStop)
        waitWatch.removeCallbacks(leftWhileWaiting)
        waitWatch.removeCallbacks(heldOutOfSight)
        unregisterScreenWakeReceiver()
        runCatching { getSystemService(android.hardware.display.DisplayManager::class.java)?.unregisterDisplayListener(displayChanges) }
        super.onDestroy()
    }

    override fun onStop() {
        // Cleared only once the overlay is out of sight, not as it starts to leave: an app opening from a result
        // grows out of the icon that was tapped, which must still be there, and a dialog over the overlay (a
        // permission) must not wipe what was typed, nor must a permission page or one of the app's own settings pages
        // the user comes Back from (a fix-it chip's Open AI Answers keeps the question to ask again). Nor does the
        // overlay being rebuilt for a change on the phone (a keyboard plugged in): it is the same search. Nor the
        // screen going off or locking, or the phone folding onto its other display: the user comes back to it.
        val byScreen = !isChangingConfigurations && !isFinishing && stoppedByScreen()
        if (!startInDiscover && !isChangingConfigurations && !awayGrantingAccess && !awayInOwnSettings && !byScreen) {
            keptOpenForLocalQuery = false
            searchViewModel.onQueryChanged("")
        }
        window.decorView.removeCallbacks(attachPerfMonitoring)
        releaseOpenPacing()
        if (perfMonitoringAttached) {
            perfMonitoringAttached = false
            frameMetricsMonitor.detach()
            adpfThermalManager.stopHeadroomMonitoring()
        }
        super.onStop()
        // Out of sight, the overlay closes for good, so the next search opens a fresh one. Brought back instead,
        // Android first shows a placeholder of the old one: as the overlay keeps itself out of Recents screenshots
        // (what was typed), that placeholder is drawn from the theme, a black screen under a lavender status bar.
        // A speech recognizer or one of Android's permission pages over it is waiting to hand back here.
        // Nor does one opened over the lock screen, which waits there for the unlock it asked for. Once the phone
        // is unlocked the wait is over, whether or not the lock screen said so.
        if (awaitingUnlock && phoneLocked()) return
        awaitingUnlock = false
        if (!startInDiscover && byScreen && !awayInOwnSettings && !awaitingSpeech && !awayGrantingAccess) {
            heldForScreen = true
            heldInUseSince = 0L
            waitWatch.removeCallbacks(heldOutOfSight)
            if (screenInUse() || !registerScreenWakeReceiver()) {
                waitWatch.postDelayed(heldOutOfSight, HOLD_CHECK_MS)
            }
        } else if (!startInDiscover && !isChangingConfigurations && !isFinishing && !awayInOwnSettings && !awaitingSpeech && !awayGrantingAccess) {
            // Straight after this stop, so nothing can bring back a stopped overlay and its black placeholder. Not
            // inside it: a search started just as this stop arrives (Home, then search again within a second or two)
            // has brought the same task back to the front, and its new intent is already queued behind this stop.
            // Closing after it, the overlay sees the new search and stays for it rather than take it down with it.
            // Brought back with no new search (Back from an app opened from the results, as this stop arrives) it
            // closes all the same, so Back goes on Home as always.
            searchSinceStop = false
            closeChecks = 0
            waitWatch.removeCallbacks(closeAfterStop)
            waitWatch.post(closeAfterStop)
        } else if (!startInDiscover && !isChangingConfigurations && !isFinishing && (awaitingSpeech || awayGrantingAccess)) {
            waitWatch.removeCallbacks(leftWhileWaiting)
            lastWaitCheck = android.os.SystemClock.uptimeMillis()
            outOfSightFor = 0L
            // Where checking can't tell when the user has left, it doesn't run every second for nothing.
            waitWatch.postDelayed(leftWhileWaiting, if (canTellTaskInSight) WAIT_CHECK_MS else WAIT_GIVE_UP_MS)
        }
    }

    /**
     * The overlay closing once it has gone out of sight ([onStop]), unless it came back meanwhile. The whole task only
     * when this overlay is its top: another overlay entry opened over it in the same task (the singleTask entries share
     * one affinity) must not go with it.
     */
    private val closeAfterStop: Runnable = object : Runnable {
        override fun run() {
            if (isFinishing || searchSinceStop) return
            val started = lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
            val backFromOpened = backFromOpened()
            when {
                // Back again already: from an app it opened a moment ago (Back goes on Home, as always), or for a
                // new search (Home, then search again), which Android brings straight back without a new intent.
                started -> if (backFromOpened) closeNow()
                // Android shows this task again but the overlay hasn't heard yet: wait for it.
                closeChecks < CLOSE_SETTLE_CHECKS && comingBackIntoSight() -> {
                    closeChecks++
                    waitWatch.postDelayed(this, CLOSE_SETTLE_MS)
                }
                else -> closeNow()
            }
        }
    }

    /** Whether this overlay closed itself as it went out of sight ([closeNow]). */
    private var closedOutOfSight = false

    /** How many times [closeAfterStop] has waited on a task Android shows again. */
    private var closeChecks = 0

    /**
     * Whether Android shows this overlay's task again with the overlay on top: a new search brought it to the front
     * and its intent is on its way. An app opened from the results in this task is on top instead, and doesn't count.
     */
    private fun comingBackIntoSight(): Boolean {
        if (!canTellTaskInSight) return false
        val task = ownTaskWhileInUse() ?: return false
        return task.isVisible && task.topActivity == componentName
    }

    /** Whether a new search reached this overlay since it last went out of sight ([closeAfterStop]). */
    private var searchSinceStop = false

    /** Opens this overlay entry afresh with [intent] in place of this closing one. */
    private fun reopenFresh(intent: Intent?) {
        if (reopening) return
        reopening = true
        val fresh = Intent(intent ?: Intent()).setClass(this, this::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        runCatching { startActivity(fresh) }
    }

    /** Whether a closing overlay has already asked for a fresh one ([reopenFresh]). */
    private var reopening = false

    /**
     * Closes the overlay gone out of sight. Only the overlay, not its task at once: a search started in the very
     * moment it closes (Home, then search again as it goes) is already on its way to this task, and taking the task
     * with it lost that search. The search then opens afresh in the task; otherwise the empty task is taken out of
     * Recents a moment later.
     */
    private fun closeNow() {
        closedOutOfSight = true
        val removeTask = isTopOfTask()
        finish()
        if (!removeTask) return
        val app = applicationContext
        val task = taskId
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ removeIfEmpty(app, task) }, EMPTY_TASK_CHECK_MS)
    }

    private fun isTopOfTask(): Boolean = runCatching {
        getSystemService(android.app.ActivityManager::class.java).appTasks
            .firstOrNull { it.taskInfo?.taskId == taskId }?.taskInfo?.topActivity == componentName
    }.getOrDefault(true)

    // Settings revision taken on resume, so onPause only re-renders widgets when something actually changed.
    private var settingsRevisionAtResume = 0L

    private fun settingsRevision(): Long = runCatching {
        settingsManager.revision
    }.getOrDefault(0L)

    override fun onResume() {
        super.onResume()
        if (pendingDiscoverWidgetId == 0) {
            awayGrantingAccess = false
        }
        settingsRevisionAtResume = settingsRevision()
        // Back from App info, say: a permission allowed there is no longer declined.
        if (isRobolectricTest) {
            com.pixel.intelligentsearch.feature.settings.forgetDeclinesNowAllowed(this)
        } else {
            val appContext = applicationContext
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                com.pixel.intelligentsearch.feature.settings.forgetDeclinesNowAllowed(appContext)
            }
        }
        checkAndForwardIfSearchOverlayDisabled()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        // A search that reached an overlay already closing (it went out of sight a moment before) opens a fresh one
        // rather than go down with it.
        if (isFinishing) {
            reopenFresh(intent)
            return
        }
        searchSinceStop = true
        if (!startInDiscover) {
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
        setIntent(intent)
        disableWallpaperHold = shouldDisableWallpaperHold(intent)
        if (disableWallpaperHold) {
            wallpaperHeld = false
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            if (translucentLaunch) runCatching { setTranslucent(true) }
        }
        if (handleIntent(intent)) {
            pendingVoiceAfterUnlock = false
            return
        }
        keptOpenForLocalQuery = false
        if (checkAndForwardIfSearchOverlayDisabled()) {
            pendingVoiceAfterUnlock = false
            return
        }
        if (startInDiscover) {
            pendingVoiceAfterUnlock = false
            clearConsumedQuery()
            applySoftInputMode(keyboardVisible = false)
            consumeDiscoverPendingAction(intent)
            clearConsumedOneShotExtras()
            return
        }
        searchViewModel.openFresh()
        val queryExtra = readSanitizedQueryExtra(intent)
        val confirmedInternalQuery = com.pixel.intelligentsearch.core.security.InternalLaunchToken.isInternal(intent) &&
            runCatching { intent.getBooleanExtra(EXTRA_CONFIRMED_QUERY, false) }.getOrDefault(false)
        clearConsumedQuery()
        if (queryExtra.isNotEmpty()) {
            if (confirmedInternalQuery) {
                searchViewModel.onQueryChanged(queryExtra)
            } else {
                searchViewModel.seedQuery(queryExtra)
            }
        } else {
            searchViewModel.onQueryChanged("")
        }
        applyCalculatorRequest(intent)
        requestVoiceIfAsked(intent, restoreKeyboard = !searchViewModel.calculatorKeyboard.value)
        if (pendingVoiceAfterUnlock) waitForUnlockIfLocked()
        clearConsumedOneShotExtras()
    }

    /**
     * The widget's Calculator shortcut opens search with the in-app Material 3 calculator keypad and keeps the system
     * soft keyboard tucked away so it doesn't cover the keypad; any other open restores normal text input. Asked only
     * through the private WidgetActivity: SearchActivity is exported, so there the extra is ignored.
     */
    private fun applyCalculatorRequest(intent: Intent?) {
        val calculatorEnabled = SettingsManager.storedPrefs(this)[SettingsManager.SEARCH_CALCULATOR]
        val asked = !isExportedEntry &&
            calculatorEnabled &&
            hasBooleanOrStringTrueExtra(intent, com.pixel.intelligentsearch.feature.widget.EXTRA_CALCULATOR)
        searchViewModel.setCalculatorKeyboard(asked)
        if (asked) {
            applySoftInputMode(keyboardVisible = false)
        }
    }

    /**
     * The assistant gesture with Start Assistant with Voice on asks the search screen to start listening, with the
     * keyboard kept down. With [restoreKeyboard], a plain open puts the keyboard mode back after an earlier voice one.
     * The assistant asks through the private WidgetActivity. Exported entries ignore the extra so another app cannot
     * open search with the microphone on.
     */
    private fun requestVoiceIfAsked(intent: Intent?, restoreKeyboard: Boolean = false) {
        val startVoice = !isExportedEntry &&
            intent?.getBooleanExtra(com.pixel.intelligentsearch.feature.voice.IntelligentVoiceInteractionSession.EXTRA_START_VOICE, false) == true
        if (startVoice) {
            applySoftInputMode(keyboardVisible = false)
            if (phoneLocked()) {
                pendingVoiceAfterUnlock = true
            } else {
                pendingVoiceAfterUnlock = false
                searchViewModel.requestVoice()
            }
        } else {
            pendingVoiceAfterUnlock = false
            if (restoreKeyboard) {
                val prefs = getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
                applySoftInputMode(keyboardVisible = keyboardVisibleOnOpen(prefs))
            }
        }
    }

    /** The background blur the settings and thermal state ask for. */
    private var targetBlurRadius = 0
    /** How much of it to show: the overlay sets this from its open/close progress. Starts at 0 for the entrance. */
    private var blurFraction = 0f
    private var lastWindowBlur = -1
    private var lastWindowBlurAtMs = 0L

    /**
     * Scales the window's background blur by [fraction] (0 to 1). The overlay calls this every frame of its
     * entrance and exit, so the blur fades with the panel instead of snapping on or off; only the radius changes.
     */
    fun setBlurFraction(fraction: Float) {
        blurFraction = fraction.coerceIn(0f, 1f)
        applyWindowBlur()
        // The blur is full: the home screen behind is hidden under it, so the wallpaper takes its place unseen.
        if (wallpaperHeld && !disableWallpaperHold && blurFraction >= 1f) {
            wallpaperHeld = false
            // The wallpaper first, so it is already behind the window when the home screen goes: switched at once,
            // there is a frame with neither, and the blur shows black.
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            val decor = window.decorView
            decor.postOnAnimation {
                decor.postOnAnimation {
                    if (!disableWallpaperHold && !isFinishing && !isDestroyed && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                        runCatching { setTranslucent(false) }
                    }
                }
            }
        }
    }

    private fun applyWindowBlur(force: Boolean = false) {
        val rawRadius = (targetBlurRadius * blurFraction).toInt().coerceIn(0, targetBlurRadius)
        val isEndpoint = force || rawRadius <= 0 || rawRadius >= targetBlurRadius
        val radius = if (isEndpoint) {
            rawRadius
        } else {
            ((rawRadius + BLUR_STEP_PX / 2) / BLUR_STEP_PX * BLUR_STEP_PX).coerceIn(0, targetBlurRadius)
        }
        if (radius == lastWindowBlur) return
        val nowMs = android.os.SystemClock.uptimeMillis()
        if (!isEndpoint && lastWindowBlurAtMs != 0L && nowMs - lastWindowBlurAtMs < BLUR_IPC_MIN_INTERVAL_MS) {
            return
        }
        lastWindowBlur = radius
        lastWindowBlurAtMs = nowMs
        runCatching { window.setBackgroundBlurRadius(radius) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // Immediately dismiss system splash screen to avoid any black splash or flicker
        splashScreen.setOnExitAnimationListener { splashScreenView ->
            splashScreenView.remove()
        }

        if (!startInDiscover) {
            window.setBackgroundDrawable(android.graphics.Color.TRANSPARENT.toDrawable())
        }
        runCatching {
            getSystemService(android.hardware.display.DisplayManager::class.java)
                ?.registerDisplayListener(displayChanges, android.os.Handler(android.os.Looper.getMainLooper()))
        }
        if (!startInDiscover) {
            window.setDimAmount(0f)
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            window.setWindowAnimations(0)
            window.decorView.elevation = 0f
        }

        val prefs = getSharedPreferences(SettingsManager.PREFS_NAME, Context.MODE_PRIVATE)
        disableWallpaperHold = shouldDisableWallpaperHold(intent)
        val wantsWallpaper = !startInDiscover && prefs[SettingsManager.SHOW_WALLPAPER]
        val initialShowWallpaper = wantsWallpaper && !disableWallpaperHold
        val initialBlur = if (startInDiscover) 0 else prefs[SettingsManager.BACKGROUND_BLUR]
        wallpaperHeld = initialShowWallpaper && translucentLaunch
        if (initialShowWallpaper) {
            if (!wallpaperHeld) window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            if (initialBlur > 0) {
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            }
        } else if (wantsWallpaper && disableWallpaperHold) {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            if (initialBlur > 0) {
                window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            } else {
                window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
            }
        } else {
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        }

        enableEdgeToEdge(
            statusBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = androidx.activity.SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        )
        window.isNavigationBarContrastEnforced = false
        disableLegacyStatusBarContrastScrim()
        // Intentionally NOT setShowWhenLocked(true): the overlay surfaces contacts, files and
        // history, so Android must require device unlock before it is shown from the keyguard.
        if (!startInDiscover) {
            openPacingHandle?.release()
            openPacingHandle = com.pixel.intelligentsearch.core.ui.WindowFramePacing.acquireHighRefreshRate(this)
        }
        applySoftInputMode(keyboardVisible = keyboardVisibleOnOpen(prefs))
        super.onCreate(savedInstanceState)
        if (!startInDiscover && !isRobolectricTest) {
            // Compile the search bar plate AGSL shader on a background core while Main composes Frame 0.
            lifecycleScope.launch(kotlinx.coroutines.Dispatchers.Default) {
                com.pixel.intelligentsearch.core.ui.prewarmGeminiPlateShader()
            }
        }
        // Listened for the overlay's whole life, so Settings opened over it can still close it while it's stopped:
        // a call within the app ([OverlayDismissal]), not a broadcast to itself.
        lifecycleScope.launch {
            com.pixel.intelligentsearch.core.system.OverlayDismissal.asked.collect { finish() }
        }
        // What was typed stays on screen until the overlay stops, so Recents must not keep a picture of it.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            setRecentsScreenshotEnabled(false)
            // Without a picture, Android draws the Recents card in the task's colors when its live preview ends (Home
            // pressed in Recents): unset, a black card. It gets the overlay's look instead (the theme keeps the
            // lavender status bar color off it).
            setTaskDescription(
                android.app.ActivityManager.TaskDescription.Builder().setBackgroundColor(recentsCardColor(initialShowWallpaper)).build()
            )
        }

        if (!startInDiscover) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            } else {
                @Suppress("DEPRECATION")
                overridePendingTransition(0, 0)
            }
        }

        // The overlay scales this with its entrance (see setBlurFraction), so the blur fades in rather than snapping.
        if (!startInDiscover) {
            targetBlurRadius = if (wantsWallpaper && initialBlur > 0) initialBlur else 0
            applyWindowBlur(force = true)
        }

        // Recreated while a speech recognizer it started listens (the app was closed meanwhile to free memory), the
        // search still waits for the words: with Search Overlay off it handed an empty search on and closed instead,
        // so what was said came back to nothing.
        awaitingSpeech = savedInstanceState?.getBoolean(STATE_AWAITING_SPEECH) == true
        keptOpenForLocalQuery = savedInstanceState?.getBoolean(STATE_KEPT_OPEN_FOR_LOCAL_QUERY) == true
        pendingDiscoverWidgetId = savedInstanceState?.getInt(STATE_PENDING_DISCOVER_WIDGET_ID, 0) ?: 0
        pendingDiscoverWidgetProvider = savedInstanceState?.getString(STATE_PENDING_DISCOVER_WIDGET_PROVIDER)
        pendingDiscoverReplaceCardId = savedInstanceState?.getString(STATE_PENDING_DISCOVER_REPLACE_CARD_ID)
        pendingDiscoverForceConfigure = savedInstanceState?.getBoolean(STATE_PENDING_DISCOVER_FORCE_CONFIGURE) == true
        if (startInDiscover && pendingDiscoverWidgetId != 0) {
            com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(this)
                .holdForAdd(pendingDiscoverWidgetId)
        }
        if (handleIntent(intent, fresh = savedInstanceState == null)) return
        // A recreated activity gets its launch query back, though the first instance already used it.
        if (savedInstanceState != null) clearConsumedQuery()
        if (checkAndForwardIfSearchOverlayDisabled()) return
        if (!startInDiscover) {
            val launchIntent = intent
            val queryExtra = readSanitizedQueryExtra(launchIntent)
            val confirmedInternalQuery = com.pixel.intelligentsearch.core.security.InternalLaunchToken.isInternal(launchIntent) &&
                runCatching { launchIntent?.getBooleanExtra(EXTRA_CONFIRMED_QUERY, false) == true }.getOrDefault(false)
            clearConsumedQuery()
            // Only a fresh open: a restored activity still carries its launch query, which was already used and cleared.
            // Any app can hand one in, so it is searched on the phone only until the user confirms it (seedQuery),
            // except internal Discover-initiated searches stamped with InternalLaunchToken.
            if (savedInstanceState == null && queryExtra.isNotEmpty()) {
                if (confirmedInternalQuery) {
                    searchViewModel.onQueryChanged(queryExtra)
                } else {
                    searchViewModel.seedQuery(queryExtra)
                }
            }
            // Only a fresh open starts voice: a recreated activity (rotation) still carries the extra but must not restart it.
            if (savedInstanceState == null) requestVoiceIfAsked(launchIntent)
            // Skip creating SearchViewModel eagerly before setContent when no calculator shortcut extra is present (default is false).
            if (savedInstanceState == null && !isExportedEntry && hasBooleanOrStringTrueExtra(launchIntent, com.pixel.intelligentsearch.feature.widget.EXTRA_CALCULATOR)) {
                applyCalculatorRequest(launchIntent)
            }
            if (savedInstanceState != null) {
                val restoredQuery = savedInstanceState.getString(STATE_ACTIVE_QUERY).orEmpty()
                if (restoredQuery.isNotEmpty() && searchViewModel.uiState.value.query.isEmpty()) {
                    val restoredConfirmed = savedInstanceState.getBoolean(STATE_QUERY_CONFIRMED, true)
                    if (restoredConfirmed) searchViewModel.onQueryChanged(restoredQuery)
                    else searchViewModel.seedQuery(restoredQuery)
                }
                if (savedInstanceState.getBoolean(STATE_CALCULATOR_KEYBOARD, false) &&
                    SettingsManager.storedPrefs(this)[SettingsManager.SEARCH_CALCULATOR]
                ) {
                    if (!searchViewModel.calculatorKeyboard.value) searchViewModel.setCalculatorKeyboard(true)
                    applySoftInputMode(keyboardVisible = false)
                }
            }
            clearConsumedOneShotExtras()
        } else {
            val launchIntent = intent
            clearConsumedQuery()
            if (savedInstanceState == null) consumeDiscoverPendingAction(launchIntent)
            clearConsumedOneShotExtras()
        }

        setContent {
            val settingsFlow = remember(settingsManager) { settingsManager.settingsFlow }
            val settingsState by settingsFlow.collectAsStateWithLifecycle(
                initialValue = remember(settingsManager) { settingsManager.getInitialSettings() }
            )

            val holidayOverrideFlow = remember(settingsManager) { settingsManager.observe(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES) }
            val includeHolidayThemes by holidayOverrideFlow.collectAsStateWithLifecycle(
                initialValue = remember(settingsManager) { settingsManager[SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES] }
            )
            val activeThemeMode = ThemeMode.resolve(settingsState.theme, includeHolidayThemes)
            val darkTheme = activeThemeMode.isDark(isSystemInDarkTheme())

            IntelligentSearchTheme(darkTheme = darkTheme, themeMode = activeThemeMode) {
                com.pixel.intelligentsearch.core.ui.ProvideFoldablePosture {
                if (startInDiscover) {
                    val lifecycleOwner = androidx.lifecycle.compose.LocalLifecycleOwner.current
                    var pageActive by remember { mutableStateOf(true) }
                    DisposableEffect(lifecycleOwner) {
                        val observer = androidx.lifecycle.LifecycleEventObserver { _, event ->
                            when (event) {
                                androidx.lifecycle.Lifecycle.Event.ON_START -> pageActive = true
                                androidx.lifecycle.Lifecycle.Event.ON_STOP -> pageActive = false
                                else -> Unit
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }
                    val comesBack = remember {
                        com.pixel.intelligentsearch.core.system.ComesBackContext(this@MainActivity, this@MainActivity)
                    }
                    val showDiscoverRecents = settingsState.searchPreviousSearches &&
                        !com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(settingsState.searchEngine)
                    val discoverRecentSearches by produceState(emptyList<String>(), showDiscoverRecents) {
                        if (!showDiscoverRecents) {
                            value = emptyList()
                            return@produceState
                        }
                        val unlocked = runCatching {
                            getSystemService(android.os.UserManager::class.java)?.isUserUnlocked != false
                        }.getOrDefault(true)
                        if (!unlocked) {
                            value = emptyList()
                            return@produceState
                        }
                        runCatching {
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                historyDao.get()
                            }.getSearchHistoryFlow().collect { entities ->
                                value = entities.map { it.query }.distinct()
                            }
                        }
                    }
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = androidx.compose.material3.MaterialTheme.colorScheme.surface
                    ) {
                        CompositionLocalProvider(androidx.compose.ui.platform.LocalContext provides comesBack) {
                            com.pixel.intelligentsearch.feature.search.today.SharedLoops(active = pageActive) {
                                com.pixel.intelligentsearch.feature.search.today.TodayPage(
                                    active = pageActive,
                                    hiddenApps = settingsState.hiddenApps,
                                    recentSearches = discoverRecentSearches,
                                    exitEditWhenInactive = false,
                                    onBack = { finish() },
                                    onSearch = { query ->
                                        val searchIntent = com.pixel.intelligentsearch.core.security.InternalLaunchToken.stamp(
                                            Intent(
                                                this@MainActivity,
                                                com.pixel.intelligentsearch.feature.widget.WidgetActivity::class.java
                                            ).apply {
                                                action = Intent.ACTION_SEARCH
                                                if (query.isNotBlank()) {
                                                    putExtra(SearchManager.QUERY, query)
                                                    putExtra(EXTRA_CONFIRMED_QUERY, true)
                                                }
                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                            }
                                        )
                                        runCatching { startActivity(searchIntent) }
                                        closeWithoutAnimation()
                                    },
                                    onOpenSettings = { openSettings("search_behavior") }
                                )
                            }
                        }
                    }
                } else {
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = androidx.compose.ui.graphics.Color.Transparent
                    ) {
                        val throttleLevel by com.pixel.intelligentsearch.core.performance.ADPFThermalManager.sharedThermalThrottleLevel.collectAsStateWithLifecycle()
                        var lastAppliedWall by remember { mutableStateOf<Boolean?>(null) }
                        var lastAppliedBlur by remember { mutableIntStateOf(-1) }
                        DisposableEffect(settingsState.backgroundBlur, settingsState.showWallpaper, throttleLevel, wallpaperHeld, disableWallpaperHold) {
                            val isWall = settingsState.showWallpaper && !wallpaperHeld && !disableWallpaperHold
                            if (lastAppliedWall != isWall) {
                                if (isWall) {
                                    window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                                } else {
                                    window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
                                }
                                lastAppliedWall = isWall
                            }
                            val blurRadius = settingsState.backgroundBlur
                            // While the wallpaper is held back the home screen behind is blurred the same way.
                            val targetBlur = if (settingsState.showWallpaper) {
                                com.pixel.intelligentsearch.core.performance.ADPFThermalManager.recommendedBlurRadius(
                                    blurRadius.toFloat(),
                                    throttleLevel
                                ).toInt()
                            } else 0
                            if (targetBlur != lastAppliedBlur) {
                                runCatching {
                                    if (targetBlur > 0) {
                                        window.addFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                                    } else {
                                        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
                                    }
                                    targetBlurRadius = targetBlur
                                    applyWindowBlur(force = true)
                                    lastAppliedBlur = targetBlur
                                }
                            }
                            onDispose {}
                        }

                        Box(modifier = Modifier.fillMaxSize()) {
                            Box(
                                modifier = Modifier.fillMaxSize()
                            ) {
                                SearchOverlayScreen(
                                    onOpenSettings = ::openSettings,
                                    onLaunchApp = { packageName, user, activityName, launch ->
                                        // The results stay as they are while the app opens out of the tapped icon (App
                                        // Animations); the query is cleared once the overlay is out of sight (onStop).
                                        val profiles = multiProfileManager.get()
                                        val opened = try {
                                            profiles.launchApp(
                                                packageName = packageName,
                                                userHandle = user,
                                                activityName = activityName,
                                                sourceBounds = launch?.sourceBounds,
                                                opts = launch?.options,
                                                intentFlags = launch?.intentFlags ?: 0,
                                                activity = this@MainActivity
                                            )
                                        } catch (e: Throwable) {
                                            android.util.Log.e("MainActivity", "App launch failed: ${e.javaClass.simpleName}") // no package name: it may be a hidden or Private Space app
                                            false
                                        }
                                        // Private Space, Work, and Clone launches stay out of Personal quick-app predictions.
                                        val isPersonalUser = user == null || user == android.os.Process.myUserHandle()
                                        val inPrivateSpace = profiles.profilesState.value.any {
                                            it.userHandle == user && it.profileType == com.pixel.intelligentsearch.core.data.ProfileType.PRIVATE
                                        }
                                        if (opened && isPersonalUser && !inPrivateSpace) searchViewModel.notifyAppLaunch(packageName)
                                        opened
                                    },
                                    viewModel = searchViewModel,
                                    isKeyboardDisabled = false
                                )
                            }
                        }
                    }
                }
                }
            }
        }
    }

    private fun openSettings(route: String) {
        if (com.pixel.intelligentsearch.core.ui.ClickDebouncer.canClick(cooldownMs = 300L, key = "open_settings")) {
            awayInOwnSettings = true
            val intent = com.pixel.intelligentsearch.core.security.InternalLaunchToken.stamp(
                Intent(this@MainActivity, SettingsActivity::class.java).apply {
                    putExtra("extra_screen", route)
                    putExtra("FROM_SEARCH_OVERLAY", true)
                }
            )
            val options = android.app.ActivityOptions.makeCustomAnimation(
                this@MainActivity,
                com.pixel.intelligentsearch.R.anim.slide_in_right,
                com.pixel.intelligentsearch.R.anim.slide_out_left
            )
            try {
                startActivity(intent, options.toBundle())
            } catch (e: Throwable) {
                awayInOwnSettings = false
                android.util.Log.e("MainActivity", "Failed to open settings", e)
            }
        }
    }

    /**
     * The overlay's look as one color for its Recents card, and for what Android shows in its place while it comes back
     * (a search started again as it goes out of sight): over the wallpaper, its scrim (the theme's surface container in
     * light, near black in dark); without the wallpaper, its own background. A near-black card in the light theme
     * flashed dark before the light overlay.
     */
    private fun recentsCardColor(showWallpaper: Boolean): Int {
        val night = resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        return getColor(
            when {
                night -> android.R.color.system_neutral1_900
                showWallpaper -> android.R.color.system_neutral1_50
                else -> android.R.color.system_neutral1_10
            }
        )
    }

    /**
     * The status-bar contrast scrim was removed in Android 15 (API 35), where this setter is deprecated
     * and has no effect, so it is only applied on the releases that still draw the scrim (API 31-34).
     */
    private fun disableLegacyStatusBarContrastScrim() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            @Suppress("DEPRECATION")
            window.isStatusBarContrastEnforced = false
        }
    }

    /**
     * Applies the soft-input policy. ADJUST_RESIZE is deprecated since API 30 in favor of consuming IME
     * insets, which the Compose UI already does; the flag is kept for the legacy resize dispatch that
     * the overlay's keyboard-docked layout was tuned against, and is isolated here so the suppression
     * stays narrowly scoped.
     */
    /**
     * Whether the window opens with the keyboard up: not under the first-run tutorial, and only with Show Keyboard When
     * Search Opens on. Every way in (widget, tile, assistant gesture, launcher) comes through here.
     */
    private fun keyboardVisibleOnOpen(prefs: android.content.SharedPreferences): Boolean =
        !startInDiscover &&
            !com.pixel.intelligentsearch.feature.settings.TutorialManager.isTutorialActive(prefs) &&
            com.pixel.intelligentsearch.feature.search.keyboardUpOnOpen(prefs)

    internal fun releaseOpenPacing() {
        openPacingHandle?.release()
        openPacingHandle = null
    }

    private fun applySoftInputMode(keyboardVisible: Boolean) {
        @Suppress("DEPRECATION")
        val adjustResize = android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        val stateFlag = if (keyboardVisible) {
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE
        } else {
            android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
        }
        window.setSoftInputMode(stateFlag or adjustResize)
    }

    /**
     * Handles intents that hand off to another surface (Gemini overlay, Lens, voice, an app picked in Android's own
     * search) and close this activity. A plain speech recognizer is started from the open search instead, which
     * stays to search the words it gives back; only on a [fresh] open, so turning the phone doesn't ask again.
     */
    private fun handleIntent(intent: Intent?, fresh: Boolean = true): Boolean {
        if (intent == null) return false
        when {
            intent.action == com.pixel.intelligentsearch.core.data.GlobalSearchProvider.ACTION_OPEN_APP -> openAppFromSearch(intent)
            isExportedEntry -> return false
            intent.action == "com.pixel.intelligentsearch.LAUNCH_GEMINI_OVERLAY" ||
                hasBooleanOrStringTrueExtra(intent, "launch_gemini_overlay") -> {
                if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(SettingsManager.storedPrefs(this))) {
                    android.widget.Toast.makeText(
                        applicationContext,
                        com.pixel.intelligentsearch.core.security.NetworkPolicy.blockSubtitle(
                            com.pixel.intelligentsearch.core.security.NetworkPolicy.Block.TOR
                        ),
                        android.widget.Toast.LENGTH_SHORT
                    ).show()
                    closeWithoutAnimation()
                    return true
                }
                if (intent.getBooleanExtra(com.pixel.intelligentsearch.feature.widget.EXTRA_LAUNCH_GEMINI_LIVE, false)) {
                    window.decorView.alpha = 0f
                    if (!phoneLocked()) {
                        val opened = com.pixel.intelligentsearch.feature.gemini.GeminiOverlayHandoff.openGeminiLive(this)
                        if (!opened) {
                            android.widget.Toast.makeText(
                                applicationContext,
                                "Couldn't open Gemini Live.",
                                android.widget.Toast.LENGTH_SHORT
                            ).show()
                        }
                    }
                    closeWithoutAnimation()
                    return true
                } else {
                    // Its last fallback is this app's own voice search: run here, as the launcher's shortcut below does.
                    val ownVoice = com.pixel.intelligentsearch.feature.widget.ownVoiceSearchForAssistant(this)
                    if (ownVoice != null) {
                        if (fresh) recognizeSpeechIfAsked(ownVoice)
                        return false
                    }
                    launchGeminiCornerOverlay(this)
                }
            }
            intent.action == "com.pixel.intelligentsearch.LAUNCH_LENS" -> {
                if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(SettingsManager.storedPrefs(this))) {
                    com.pixel.intelligentsearch.feature.widget.torUrlIntent(this, "https://lens.google.com")?.let {
                        runCatching { startActivity(it) }
                    }
                    closeWithoutAnimation()
                    return true
                }
                launchLens(translate = false)
            }
            intent.action == "com.pixel.intelligentsearch.LAUNCH_LENS_TRANSLATE" -> {
                if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(SettingsManager.storedPrefs(this))) {
                    com.pixel.intelligentsearch.feature.widget.torUrlIntent(
                        this,
                        com.pixel.intelligentsearch.core.answers.GoogleTranslate.WEB_HOME
                    )?.let { runCatching { startActivity(it) } }
                    closeWithoutAnimation()
                    return true
                }
                launchLens(translate = true)
            }
            intent.action == com.pixel.intelligentsearch.feature.widget.ACTION_SEARCH_WEB -> {
                if (!searchWebFromWidget(intent)) return false
            }
            // The launcher's "Voice search" shortcut. With no recognizer installed, the overlay opens instead.
            hasBooleanOrStringTrueExtra(intent, "auto_voice") -> {
                val voice = com.pixel.intelligentsearch.feature.widget.getVoiceSearchIntent(this)
                if (voice.component?.className == com.pixel.intelligentsearch.feature.widget.WidgetActivity::class.java.name) {
                    if (fresh) recognizeSpeechIfAsked(voice)
                    return false
                }
                try { startActivity(voice) } catch (e: Exception) { return false }
            }
            else -> {
                if (fresh) recognizeSpeechIfAsked(intent)
                return false
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            finish()
        } else {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
        return true
    }

    /**
     * Opens Google Lens: the standalone app if installed, otherwise the Google app's Lens. With neither, says what
     * to install, rather than the tap doing nothing.
     */
    private fun launchLens(translate: Boolean) {
        val lens = com.pixel.intelligentsearch.core.system.GoogleApps.lensIntent(this, translate)
        if (lens != null && com.pixel.intelligentsearch.core.system.launchSafeIntent(this, lens)) return
        val message = if (translate) "To translate with your camera, install Google Lens or the Google app."
        else "To search with your camera, install Google Lens or the Google app."
        android.widget.Toast.makeText(applicationContext, message, android.widget.Toast.LENGTH_LONG).show()
    }

    private fun readSanitizedQueryExtra(intent: Intent?): String {
        val raw = runCatching {
            intent?.getStringExtra("query")
                ?: intent?.getStringExtra(SearchManager.QUERY)
                ?: intent?.getStringExtra(Intent.EXTRA_TEXT)
        }.getOrNull()
        return com.pixel.intelligentsearch.feature.search.SelectedTextSearchActivity.sanitize(raw)
    }

    /**
     * Searches the web for a doodle's day, tapped while no other app could when the widget was drawn
     * ([com.pixel.intelligentsearch.feature.widget.webSearchFromWidgetIntent]): one may have been installed since.
     * Never in this app, which would only reopen the search with the day; with Web search off, returns false so the
     * local search overlay opens with the sanitized query instead of launching an external web search.
     */
    private fun searchWebFromWidget(intent: Intent): Boolean {
        val query = readSanitizedQueryExtra(intent).takeIf { it.isNotEmpty() } ?: return true
        val prefs = SettingsManager.storedPrefs(this)
        if (!prefs[SettingsManager.SEARCH_WEB]) return false
        val launch = com.pixel.intelligentsearch.feature.search.webSearchLaunch(
            this, prefs[SettingsManager.SEARCH_ENGINE], prefs[SettingsManager.CUSTOM_SEARCH_ENGINE_URL], query
        )
        val opened = (launch as? com.pixel.intelligentsearch.core.security.SafeWebLaunch.Launch.Open)?.intent
            ?.let { com.pixel.intelligentsearch.feature.search.launchWebSearch(this, it, query) } == true
        if (!opened) {
            android.widget.Toast.makeText(
                applicationContext, com.pixel.intelligentsearch.feature.search.NO_WEB_SEARCH_APP_MESSAGE, android.widget.Toast.LENGTH_SHORT
            ).show()
        }
        return true
    }

    /**
     * Opens the app an app row in Android's own search stands for ([GlobalSearchProvider.ACTION_OPEN_APP], its
     * package in the data and the icon's activity after a `#`). Only one of the app's launcher screens, which any app
     * may open, so the open intent filter gives nothing away.
     */
    private fun openAppFromSearch(intent: Intent) {
        val data = intent.data?.takeIf { it.scheme == "package" } ?: return
        val app = data.schemeSpecificPart ?: return
        com.pixel.intelligentsearch.core.system.launchApp(this, app, data.fragment)
    }

    /** True from starting a speech recognizer until its words come back, so the search stays open meanwhile. */
    private var awaitingSpeech = false

    /**
     * A plain speech recognizer gives the words back only to whoever started it, so it's started here, for a
     * result, and what was said is searched. Started with startActivity, as before, the words were lost. With Search
     * Overlay off, the words go where a typed search would ([forwardSearch]); with nothing said, the search just closes.
     */
    private val speechRecognizer = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        awaitingSpeech = false
        val words = result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.trim()
        val heard = words?.takeIf { result.resultCode == RESULT_OK && it.isNotEmpty() }?.take(512)
        if (!searchOverlayEnabled()) {
            val webSearchEnabled = SettingsManager.storedPrefs(this)[SettingsManager.SEARCH_WEB]
            if (!webSearchEnabled) {
                if (heard != null && !startInDiscover) {
                    keptOpenForLocalQuery = true
                    searchViewModel.onQueryChanged(heard)
                } else {
                    closeWithoutAnimation()
                }
            } else if (heard == null || !forwardSearch(heard)) {
                closeWithoutAnimation()
            }
        } else if (!startInDiscover && heard != null) {
            searchViewModel.onQueryChanged(heard)
        }
    }

    /** Starts the speech recognizer when [intent] asks for it ([com.pixel.intelligentsearch.feature.widget.EXTRA_RECOGNIZE_SPEECH]). */
    private fun recognizeSpeechIfAsked(intent: Intent) {
        if (!intent.getBooleanExtra(com.pixel.intelligentsearch.feature.widget.EXTRA_RECOGNIZE_SPEECH, false)) return
        val speech = com.pixel.intelligentsearch.feature.widget.speechRecognizerIntent(this) ?: return
        awaitingSpeech = runCatching { speechRecognizer.launch(speech) }.isSuccess
    }

    private var pendingDiscoverWidgetId = 0
    private var pendingDiscoverWidgetProvider: String? = null
    private var pendingDiscoverReplaceCardId: String? = null
    private var pendingDiscoverForceConfigure = false
    private var keptOpenForLocalQuery = false

    private fun commitDiscoverWidget(
        cards: com.pixel.intelligentsearch.feature.search.today.cards.widget.AndroidWidgetCards,
        store: com.pixel.intelligentsearch.feature.search.today.cards.grid.CardLayoutStore,
        widgetId: Int,
        resolvedProvider: String,
        info: android.appwidget.AppWidgetProviderInfo?,
        density: Float,
        replaceCardId: String?
    ) {
        var removedOldWidgetId = 0
        cards.added(widgetId, needsSetup = false)
        store.edit { now ->
            if (now.cards.any {
                    it.kind == com.pixel.intelligentsearch.feature.search.today.cards.CardKind.APP && it.widgetId == widgetId
                }
            ) {
                return@edit now
            }
            val newCard = com.pixel.intelligentsearch.feature.search.today.newAppCard(
                widgetId = widgetId,
                provider = resolvedProvider,
                info = info,
                density = density
            )
            val replaceIndex = replaceCardId?.let { target ->
                now.cards.indexOfFirst { it.id == target }
            } ?: -1
            if (replaceIndex >= 0) {
                val old = now.cards[replaceIndex]
                val targetForm = old.form
                val targetMode = if (targetForm == com.pixel.intelligentsearch.feature.search.today.cards.CardForm.SHAPE) {
                    com.pixel.intelligentsearch.feature.search.today.cards.CardMode.SHAPED
                } else {
                    com.pixel.intelligentsearch.feature.search.today.cards.CardMode.BOX
                }
                val minWidthDp = (info?.minResizeWidth?.takeIf { it > 0 } ?: info?.minWidth ?: 0) / density.coerceAtLeast(1f)
                val minHeightDp = (info?.minResizeHeight?.takeIf { it > 0 } ?: info?.minHeight ?: 0) / density.coerceAtLeast(1f)
                val pageDp = (resources.displayMetrics.widthPixels / density.coerceAtLeast(1f) - 28f).coerceAtLeast(1f)
                val minWidthFrac = if (minWidthDp > 0f) ((minWidthDp + 10f) / (pageDp + 10f)).coerceIn(0f, 1f) else 0f
                val targetWidth = if (targetMode == com.pixel.intelligentsearch.feature.search.today.cards.CardMode.BOX) {
                    kotlin.math.max(old.frame.width, minWidthFrac).coerceIn(0f, 1f)
                } else {
                    old.frame.width
                }
                val targetX = old.frame.x.coerceIn(0f, (1f - targetWidth).coerceAtLeast(0f))
                val targetHeight = if (targetMode == com.pixel.intelligentsearch.feature.search.today.cards.CardMode.BOX) {
                    kotlin.math.max(old.frame.height.takeIf { it > 0f } ?: newCard.frame.height, minHeightDp)
                } else {
                    0f
                }
                val replaced = old.copy(
                    id = newCard.id,
                    kind = com.pixel.intelligentsearch.feature.search.today.cards.CardKind.APP,
                    widgetId = newCard.widgetId,
                    provider = newCard.provider,
                    url = null,
                    form = targetForm,
                    frame = old.frame.copy(x = targetX, width = targetWidth, height = targetHeight)
                )
                val updated = now.cards.toMutableList().apply { this[replaceIndex] = replaced }
                if (old.kind == com.pixel.intelligentsearch.feature.search.today.cards.CardKind.APP &&
                    old.widgetId != 0 &&
                    updated.none { it.widgetId == old.widgetId }
                ) {
                    removedOldWidgetId = old.widgetId
                }
                val nextHidden = if (old.kind.builtIn) now.hidden + old.kind else now.hidden
                now.copy(cards = updated, hidden = nextHidden)
            } else {
                now.copy(cards = now.cards + newCard)
            }
        }
        if (removedOldWidgetId != 0 && !isDiscoverWidgetInLayout(removedOldWidgetId)) {
            cards.remove(removedOldWidgetId)
        }
    }

    private fun isDiscoverWidgetInLayout(widgetId: Int): Boolean =
        widgetId in com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(applicationContext)
            .allReferencedWidgetIds()

    private var pendingDiscoverPermissionRationale: Map<String, Boolean> = emptyMap()

    private val discoverPermissionLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        awayGrantingAccess = false
        val rationaleBefore = pendingDiscoverPermissionRationale
        pendingDiscoverPermissionRationale = emptyMap()
        if (results[android.Manifest.permission.READ_CALENDAR] == true) {
            settingsManager.set(SettingsManager.TODAY_UP_NEXT, true)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            results[android.Manifest.permission.POST_NOTIFICATIONS] == true
        ) {
            applicationContext.appEntryPoint.compoundModeManager()
                .updateOptions(com.pixel.intelligentsearch.core.system.CompoundModeKind.FOCUS) {
                    it.copy(showLiveUpdate = true)
                }
        }
        val permanentlyDenied = results.entries.firstOrNull { (perm, granted) ->
            !granted && com.pixel.intelligentsearch.feature.settings.declinedForGood(
                this,
                perm,
                rationaleBefore[perm] == true
            )
        }?.key
        if (permanentlyDenied != null) {
            val settingsIntent = if (permanentlyDenied == android.Manifest.permission.POST_NOTIFICATIONS) {
                Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, packageName)
            } else {
                Intent(
                    android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    android.net.Uri.fromParts("package", packageName, null)
                )
            }
            com.pixel.intelligentsearch.core.system.openSettingsPageToGrant(this, settingsIntent)
        }
    }

    private val discoverWidgetBindLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        awayGrantingAccess = false
        val widgetId = pendingDiscoverWidgetId
        val provider = pendingDiscoverWidgetProvider
        val replaceCardId = pendingDiscoverReplaceCardId
        val forceConfigure = pendingDiscoverForceConfigure
        if (widgetId == 0) return@registerForActivityResult
        if (result.resultCode == RESULT_OK) {
            completeBoundDiscoverWidget(widgetId, provider, replaceCardId, forceConfigure)
        } else {
            pendingDiscoverWidgetId = 0
            pendingDiscoverWidgetProvider = null
            pendingDiscoverReplaceCardId = null
            pendingDiscoverForceConfigure = false
            removeDiscoverWidgetIfUnused(widgetId)
        }
    }

    private val discoverWidgetConfigureLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult()
    ) { result ->
        handleDiscoverWidgetConfigureResult(result.resultCode)
    }

    private val hostWidgetConfigureCallbacks = mutableMapOf<Int, (Boolean) -> Unit>()
    private val bufferedHostWidgetConfigureResults = mutableMapOf<Int, Boolean>()

    override fun registerHostWidgetConfigureCallback(requestCode: Int, callback: (Boolean) -> Unit): () -> Unit {
        hostWidgetConfigureCallbacks[requestCode] = callback
        bufferedHostWidgetConfigureResults.remove(requestCode)?.let { ok ->
            callback(ok)
        }
        return {
            if (hostWidgetConfigureCallbacks[requestCode] === callback) {
                hostWidgetConfigureCallbacks.remove(requestCode)
            }
        }
    }

    @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        when (requestCode) {
            REQUEST_DISCOVER_HOST_WIDGET_SETUP -> handleDiscoverWidgetConfigureResult(resultCode)
            com.pixel.intelligentsearch.feature.search.today.cards.widget.REQUEST_HOST_ADD_SETUP,
            com.pixel.intelligentsearch.feature.search.today.cards.widget.REQUEST_HOST_RECONFIG_SETUP -> {
                awayGrantingAccess = false
                val ok = resultCode == RESULT_OK
                val cb = hostWidgetConfigureCallbacks[requestCode]
                if (cb != null) cb(ok) else bufferedHostWidgetConfigureResults[requestCode] = ok
            }
        }
    }

    private fun removeDiscoverWidgetIfUnused(widgetId: Int) {
        if (widgetId == 0) return
        val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(this)
        val store = com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(applicationContext)
        if (store.isLoaded.value) {
            if (isDiscoverWidgetInLayout(widgetId)) cards.releaseAddHold(widgetId) else cards.remove(widgetId)
            return
        }
        lifecycleScope.launch {
            store.isLoaded.first { it }
            if (isDiscoverWidgetInLayout(widgetId)) cards.releaseAddHold(widgetId) else cards.remove(widgetId)
        }
    }

    private fun handleDiscoverWidgetConfigureResult(resultCode: Int) {
        awayGrantingAccess = false
        val widgetId = pendingDiscoverWidgetId
        val provider = pendingDiscoverWidgetProvider
        val replaceCardId = pendingDiscoverReplaceCardId
        pendingDiscoverWidgetId = 0
        pendingDiscoverWidgetProvider = null
        pendingDiscoverReplaceCardId = null
        pendingDiscoverForceConfigure = false
        if (widgetId == 0) return
        val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(this)
        val store = com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(applicationContext)
        val density = resources.displayMetrics.density
        val finish: () -> Unit = {
            val alreadyInLayout = isDiscoverWidgetInLayout(widgetId)
            if (resultCode == RESULT_OK) {
                if (alreadyInLayout) {
                    cards.releaseAddHold(widgetId)
                    cards.setupDone(widgetId)
                } else {
                    val info = runCatching {
                        android.appwidget.AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)
                    }.getOrNull()
                    val resolvedProvider = provider?.takeIf { it.isNotBlank() }
                        ?: info?.provider?.flattenToString().orEmpty()
                    commitDiscoverWidget(cards, store, widgetId, resolvedProvider, info, density, replaceCardId)
                }
            } else {
                if (alreadyInLayout) {
                    cards.releaseAddHold(widgetId)
                    cards.refresh(listOf(widgetId))
                } else {
                    cards.remove(widgetId)
                }
            }
        }
        if (store.isLoaded.value) {
            finish()
        } else {
            lifecycleScope.launch {
                store.isLoaded.first { it }
                finish()
            }
        }
    }

    private fun completeBoundDiscoverWidget(widgetId: Int, provider: String?, replaceCardId: String?, forceConfigure: Boolean) {
        val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(this)
        val info = runCatching {
            android.appwidget.AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)
        }.getOrNull()
        if (info == null) {
            pendingDiscoverWidgetId = 0
            pendingDiscoverWidgetProvider = null
            pendingDiscoverReplaceCardId = null
            pendingDiscoverForceConfigure = false
            removeDiscoverWidgetIfUnused(widgetId)
            return
        }
        val configure = info.configure
        val optional = (info.widgetFeatures and android.appwidget.AppWidgetProviderInfo.WIDGET_FEATURE_CONFIGURATION_OPTIONAL) != 0
        if (configure != null && (!optional || forceConfigure)) {
            val configIntent = Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                .setComponent(configure)
                .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            awayGrantingAccess = true
            if (runCatching { discoverWidgetConfigureLauncher.launch(configIntent) }.isSuccess) return
            val hostStarted = runCatching {
                cards.host.startAppWidgetConfigureActivityForResult(
                    this,
                    widgetId,
                    0,
                    REQUEST_DISCOVER_HOST_WIDGET_SETUP,
                    com.pixel.intelligentsearch.feature.search.today.cards.widget.hostConfigureOptions()
                )
            }.isSuccess
            if (hostStarted) {
                pendingDiscoverWidgetId = widgetId
                pendingDiscoverWidgetProvider = provider?.takeIf { it.isNotBlank() } ?: info.provider.flattenToString()
                pendingDiscoverReplaceCardId = replaceCardId
                pendingDiscoverForceConfigure = forceConfigure
                return
            }
            awayGrantingAccess = false
            pendingDiscoverWidgetId = 0
            pendingDiscoverWidgetProvider = null
            pendingDiscoverReplaceCardId = null
            pendingDiscoverForceConfigure = false
            removeDiscoverWidgetIfUnused(widgetId)
            return
        }
        pendingDiscoverWidgetId = 0
        pendingDiscoverWidgetProvider = null
        pendingDiscoverReplaceCardId = null
        pendingDiscoverForceConfigure = false
        val resolvedProvider = provider?.takeIf { it.isNotBlank() } ?: info.provider.flattenToString()
        val store = com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(applicationContext)
        commitDiscoverWidget(cards, store, widgetId, resolvedProvider, info, resources.displayMetrics.density, replaceCardId)
    }

    /**
     * Resumes Activity-only requests handed off from [com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService]
     * (runtime permission dialogs, AppWidget bind prompts, and AppWidget configuration activities) inside [DiscoverActivity].
     */
    private fun consumeDiscoverPendingAction(intent: Intent?) {
        if (!startInDiscover || intent == null) return
        val action = runCatching {
            intent.getStringExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_ACTION
            )
        }.onFailure { clearDiscoverPendingActionExtras() }.getOrNull() ?: return
        if (!com.pixel.intelligentsearch.core.security.InternalLaunchToken.isInternal(intent)) {
            clearDiscoverPendingActionExtras()
            return
        }
        val perms = runCatching {
            intent.getStringArrayExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_PERMISSIONS
            )
        }.getOrNull()
        val widgetId = runCatching {
            intent.getIntExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_ID,
                0
            )
        }.getOrDefault(0)
        val providerStr = runCatching {
            intent.getStringExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_PROVIDER
            )
        }.getOrNull()
        val configureStr = runCatching {
            intent.getStringExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_CONFIGURE
            )
        }.getOrNull()
        val replaceCardId = runCatching {
            intent.getStringExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_REPLACE_CARD_ID
            )
        }.getOrNull()?.takeIf { it.isNotBlank() }
        val forceConfigure = runCatching {
            intent.getBooleanExtra(
                com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_FORCE_CONFIGURE,
                false
            )
        }.getOrDefault(false)
        clearDiscoverPendingActionExtras()
        when (action) {
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.ACTION_PENDING_PERMISSION -> {
                val allowedPerms = perms.orEmpty()
                    .filter { it in ALLOWED_DISCOVER_PERMISSIONS }
                    .distinct()
                    .toTypedArray()
                if (allowedPerms.isNotEmpty()) {
                    pendingDiscoverPermissionRationale = allowedPerms.associateWith {
                        shouldShowRequestPermissionRationale(it)
                    }
                    awayGrantingAccess = true
                    if (runCatching { discoverPermissionLauncher.launch(allowedPerms) }.isFailure) {
                        awayGrantingAccess = false
                        pendingDiscoverPermissionRationale = emptyMap()
                    }
                }
            }
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.ACTION_PENDING_ADD_WIDGET -> {
                val provider = providerStr?.let(android.content.ComponentName::unflattenFromString)
                if (widgetId != 0 && provider != null) {
                    if (pendingDiscoverWidgetId != 0 && pendingDiscoverWidgetId != widgetId) {
                        removeDiscoverWidgetIfUnused(pendingDiscoverWidgetId)
                    }
                    com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(this).holdForAdd(widgetId)
                    pendingDiscoverWidgetId = widgetId
                    pendingDiscoverWidgetProvider = provider.flattenToString()
                    pendingDiscoverReplaceCardId = replaceCardId
                    pendingDiscoverForceConfigure = forceConfigure
                    val bindIntent = Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_BIND)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, provider)
                        .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_PROVIDER_PROFILE, android.os.Process.myUserHandle())
                    awayGrantingAccess = true
                    if (runCatching { discoverWidgetBindLauncher.launch(bindIntent) }.isFailure) {
                        awayGrantingAccess = false
                        pendingDiscoverWidgetId = 0
                        pendingDiscoverWidgetProvider = null
                        pendingDiscoverReplaceCardId = null
                        pendingDiscoverForceConfigure = false
                        removeDiscoverWidgetIfUnused(widgetId)
                    }
                }
            }
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.ACTION_PENDING_CONFIGURE_WIDGET -> {
                if (widgetId != 0) {
                    val cards = com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards(this)
                    val info = runCatching {
                        android.appwidget.AppWidgetManager.getInstance(this).getAppWidgetInfo(widgetId)
                    }.getOrNull()
                    // Only launch the configure activity registered on a widget actually bound to this host.
                    val registeredConfigure = info?.configure
                    val requestedConfigure = configureStr?.let(android.content.ComponentName::unflattenFromString)
                    val targetConfigure = registeredConfigure?.takeIf {
                        requestedConfigure == null || requestedConfigure == it
                    }
                    if (targetConfigure != null) {
                        if (pendingDiscoverWidgetId != 0 && pendingDiscoverWidgetId != widgetId) {
                            removeDiscoverWidgetIfUnused(pendingDiscoverWidgetId)
                        }
                        cards.holdForAdd(widgetId)
                        pendingDiscoverWidgetId = widgetId
                        pendingDiscoverWidgetProvider = info.provider?.flattenToString()
                        pendingDiscoverReplaceCardId = replaceCardId
                        pendingDiscoverForceConfigure = false
                        val configIntent = Intent(android.appwidget.AppWidgetManager.ACTION_APPWIDGET_CONFIGURE)
                            .setComponent(targetConfigure)
                            .putExtra(android.appwidget.AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
                        awayGrantingAccess = true
                        if (runCatching { discoverWidgetConfigureLauncher.launch(configIntent) }.isFailure) {
                            val hostStarted = runCatching {
                                cards.host.startAppWidgetConfigureActivityForResult(
                                    this,
                                    widgetId,
                                    0,
                                    REQUEST_DISCOVER_HOST_WIDGET_SETUP,
                                    com.pixel.intelligentsearch.feature.search.today.cards.widget.hostConfigureOptions()
                                )
                            }.isSuccess
                            if (!hostStarted) {
                                awayGrantingAccess = false
                                pendingDiscoverWidgetId = 0
                                pendingDiscoverWidgetProvider = null
                                pendingDiscoverReplaceCardId = null
                                pendingDiscoverForceConfigure = false
                                removeDiscoverWidgetIfUnused(widgetId)
                            }
                        }
                    } else {
                        if (pendingDiscoverWidgetId == widgetId) {
                            pendingDiscoverWidgetId = 0
                            pendingDiscoverWidgetProvider = null
                            pendingDiscoverReplaceCardId = null
                            pendingDiscoverForceConfigure = false
                        }
                        removeDiscoverWidgetIfUnused(widgetId)
                    }
                }
            }
        }
    }

    private fun stripExtrasSafely(keys: List<String>) {
        val current = intent ?: return
        runCatching {
            if (keys.none { current.hasExtra(it) }) return
            setIntent(Intent(current).apply { keys.forEach { removeExtra(it) } })
        }.onFailure {
            // Foreign/corrupted Parcelable extras on exported entry points: drop extras cleanly without crashing.
            setIntent(Intent(current.action, current.data).apply {
                component = current.component
                flags = current.flags
            })
        }
    }

    private fun clearDiscoverPendingActionExtras() = stripExtrasSafely(DISCOVER_PENDING_ACTION_EXTRAS)

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_AWAITING_SPEECH, awaitingSpeech)
        outState.putBoolean(STATE_KEPT_OPEN_FOR_LOCAL_QUERY, keptOpenForLocalQuery)
        if (!startInDiscover) {
            val activeQuery = searchViewModel.uiState.value.query
            if (activeQuery.isNotEmpty()) {
                outState.putString(STATE_ACTIVE_QUERY, activeQuery)
                outState.putBoolean(STATE_QUERY_CONFIRMED, searchViewModel.queryConfirmed.value)
            }
            if (searchViewModel.calculatorKeyboard.value) {
                outState.putBoolean(STATE_CALCULATOR_KEYBOARD, true)
            }
        }
        if (pendingDiscoverWidgetId != 0) {
            outState.putInt(STATE_PENDING_DISCOVER_WIDGET_ID, pendingDiscoverWidgetId)
            pendingDiscoverWidgetProvider?.let { outState.putString(STATE_PENDING_DISCOVER_WIDGET_PROVIDER, it) }
            pendingDiscoverReplaceCardId?.let { outState.putString(STATE_PENDING_DISCOVER_REPLACE_CARD_ID, it) }
            if (pendingDiscoverForceConfigure) outState.putBoolean(STATE_PENDING_DISCOVER_FORCE_CONFIGURE, true)
        }
    }

    override fun onPause() {
        super.onPause()

        // Re-render widgets only if a setting changed while the overlay was open. Doing it on every dismissal
        // rebuilt every widget and spent the rate-limited widget-preview quota for nothing.
        try {
            if (settingsRevision() != settingsRevisionAtResume) {
                com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider.updateAllWidgets(this)
            }
        } catch (e: Throwable) {
            android.util.Log.e("MainActivity", "Failed to update widget on pause", e)
        }
    }

    /**
     * Drops the query from [getIntent] once it has been used, so nothing reads it again later. Otherwise turning the
     * overlay off in Settings and coming back would hand the old query, such as selected text, to a web search on
     * resume, searching it without the user asking.
     */
    private fun clearConsumedQuery() = stripExtrasSafely(QUERY_EXTRAS)

    /**
     * Drops one-shot launch action extras after handling them so a later [reopenFresh] (triggered when the overlay
     * closes out of sight while a fresh search returns to its task) does not replay voice or calculator mode.
     */
    private fun clearConsumedOneShotExtras() = stripExtrasSafely(ONE_SHOT_EXTRAS)

    companion object {
        /** Marks a query handed off internally from DiscoverActivity so online suggestions run immediately. */
        internal const val EXTRA_CONFIRMED_QUERY = "com.pixel.intelligentsearch.extra.CONFIRMED_QUERY"

        /**
         * Reads a boolean extra defensively, accepting both native Boolean extras and `"true"` String extras
         * serialized from static `shortcuts.xml` entries across Android versions and launchers.
         */
        internal fun hasBooleanOrStringTrueExtra(intent: Intent?, key: String): Boolean {
            if (intent == null) return false
            return runCatching {
                intent.getBooleanExtra(key, false) ||
                    "true".equals(intent.getStringExtra(key), ignoreCase = true)
            }.getOrDefault(false)
        }

        /**
         * Whether a non-exported launch portal intent requests disabling the wallpaper-hold swap so
         * the blurred foreground app stays visible behind the translucent window without snapping to wallpaper.
         */
        internal fun shouldDisableWallpaperHold(isExportedEntry: Boolean, intent: Intent?): Boolean =
            !isExportedEntry &&
                hasBooleanOrStringTrueExtra(intent, com.pixel.intelligentsearch.feature.widget.WidgetActivity.EXTRA_DISABLE_WALLPAPER_HOLD)

        private const val REQUEST_DISCOVER_HOST_WIDGET_SETUP = 0x15D2

        private val ALLOWED_DISCOVER_PERMISSIONS = buildSet {
            add(android.Manifest.permission.READ_CALENDAR)
            add(android.Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(android.Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        private val DISCOVER_PENDING_ACTION_EXTRAS = listOf(
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_ACTION,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_PERMISSIONS,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_ID,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_PROVIDER,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_WIDGET_CONFIGURE,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_REPLACE_CARD_ID,
            com.pixel.intelligentsearch.feature.search.today.DiscoverOverlayService.EXTRA_PENDING_FORCE_CONFIGURE
        )

        /** Every extra a query can arrive in ([SearchManager.QUERY] is also the plain "query" extra). */
        private val QUERY_EXTRAS = listOf(SearchManager.QUERY, Intent.EXTRA_TEXT)

        /** One-shot action flags that apply only to the original launch intent. */
        private val ONE_SHOT_EXTRAS = listOf(
            com.pixel.intelligentsearch.feature.voice.IntelligentVoiceInteractionSession.EXTRA_START_VOICE,
            com.pixel.intelligentsearch.feature.widget.EXTRA_CALCULATOR,
            com.pixel.intelligentsearch.feature.widget.EXTRA_RECOGNIZE_SPEECH,
            EXTRA_CONFIRMED_QUERY,
            "auto_voice"
        )

        /** Whether a recreated search is still waiting for its speech recognizer's words ([awaitingSpeech]). */
        private const val STATE_AWAITING_SPEECH = "awaiting_speech"
        private const val STATE_KEPT_OPEN_FOR_LOCAL_QUERY = "kept_open_for_local_query"
        private const val STATE_ACTIVE_QUERY = "active_query"
        private const val STATE_QUERY_CONFIRMED = "query_confirmed"
        private const val STATE_CALCULATOR_KEYBOARD = "calculator_keyboard"
        private const val STATE_PENDING_DISCOVER_WIDGET_ID = "pending_discover_widget_id"
        private const val STATE_PENDING_DISCOVER_WIDGET_PROVIDER = "pending_discover_widget_provider"
        private const val STATE_PENDING_DISCOVER_REPLACE_CARD_ID = "pending_discover_replace_card_id"
        private const val STATE_PENDING_DISCOVER_FORCE_CONFIGURE = "pending_discover_force_configure"

        /** How often a waiting overlay checks the user is still on the screen it waits for ([leftWhileWaiting]). */
        private const val WAIT_CHECK_MS = 1000L

        /**
         * How long a waiting overlay stays out of sight before it gives up where it can't tell that the user has left
         * ([leftWhileWaiting]): longer than turning on a permission or saying a search takes.
         */
        private const val WAIT_GIVE_UP_MS = 2 * 60 * 1000L

        /** A stop this soon after the overlay's display changed (a fold) is the screen's doing ([stoppedByScreen]). */
        private const val SCREEN_CHANGE_MS = 1500L

        /** How long the overlay, out of sight, waits on a task Android shows again before checking once more. */
        private const val CLOSE_SETTLE_MS = 150L

        /** How soon after the overlay opened something a return to it counts as Back from that ([closeAfterStop]). */
        private const val BACK_FROM_OPENED_MS = 5000L

        /** How many more [CLOSE_SETTLE_MS] the overlay waits on a task Android shows again before closing anyway. */
        private const val CLOSE_SETTLE_CHECKS = 4

        /** How long after the overlay closed its emptied task is looked for, to take it out of Recents ([closeNow]). */
        private const val EMPTY_TASK_CHECK_MS = 500L

        /** Takes the overlay's task [taskId] out of Recents if nothing is left in it. */
        private fun removeIfEmpty(context: android.content.Context, taskId: Int) {
            runCatching {
                val task = context.getSystemService(android.app.ActivityManager::class.java).appTasks
                    .firstOrNull { it.taskInfo?.taskId == taskId } ?: return
                if (task.taskInfo?.numActivities == 0) task.finishAndRemoveTask()
            }
        }

        /** How often an overlay held through a fold or lock checks whether the user is back ([heldOutOfSight]). */
        private const val HOLD_CHECK_MS = 500L

        /** How long the screen is in use again before a held overlay still out of sight counts as left. */
        private const val HOLD_GRACE_MS = 1000L

        /** The same where Android can't say whether the overlay is in sight (Android 12): it shows by then if wanted. */
        private const val HOLD_GIVE_UP_MS = 3000L

        /** Coarse blur radius step (px) for intermediate open/close animation frames to cut WindowManager IPC churn. */
        private const val BLUR_STEP_PX = 4

        /** Minimum interval (ms) between intermediate window blur IPCs; endpoints (0 and target) always snap immediately. */
        private const val BLUR_IPC_MIN_INTERVAL_MS = 24L
    }

    private fun searchOverlayEnabled(): Boolean =
        getSharedPreferences(SettingsManager.PREFS_NAME, android.content.Context.MODE_PRIVATE)[SettingsManager.SEARCH_OVERLAY_ENABLED]

    private fun checkAndForwardIfSearchOverlayDisabled(): Boolean {
        if (startInDiscover || searchOverlayEnabled()) {
            keptOpenForLocalQuery = false
            return false
        }
        // A speech recognizer this search started is still in flight; already handed on, nothing left to do.
        if (awaitingSpeech || isFinishing) return true
        val webSearchEnabled = SettingsManager.storedPrefs(this)[SettingsManager.SEARCH_WEB]
        val queryExtra = readSanitizedQueryExtra(intent)
        // With Web search off, keep selected/shared text or local Voice Nebula results on-device instead of
        // forwarding an empty query to Google App on resume after clearConsumedQuery() strips the launch extra.
        if (!webSearchEnabled && (queryExtra.isNotEmpty() || keptOpenForLocalQuery)) {
            keptOpenForLocalQuery = true
            return false
        }
        keptOpenForLocalQuery = false
        return forwardSearch(queryExtra)
    }

    /**
     * With Search Overlay off, hands [queryExtra] to Android's search (the Google app), else to an app that searches the
     * web, and closes. False, staying open, when this activity was itself picked for a web search with nowhere else to go.
     */
    private fun forwardSearch(queryExtra: String): Boolean {
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(SettingsManager.storedPrefs(this))) {
            val torIntent = if (queryExtra.isNotEmpty()) {
                com.pixel.intelligentsearch.feature.widget.torTopicSearch(this, queryExtra)
            } else {
                com.pixel.intelligentsearch.core.security.SafeWebLaunch.installedTorBrowser(this)
                    ?.let { packageManager.getLaunchIntentForPackage(it)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                    ?: com.pixel.intelligentsearch.feature.widget.torTopicSearch(this, "")
            }
            if (torIntent != null) runCatching { startActivity(torIntent) }
            closeWithoutAnimation()
            return true
        }
        val fallbackIntent = Intent("android.search.action.GLOBAL_SEARCH").apply {
            setPackage(com.pixel.intelligentsearch.core.system.GoogleApps.GOOGLE_APP)
            if (queryExtra.isNotEmpty()) {
                putExtra(SearchManager.QUERY, queryExtra)
            }
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        if (packageManager.resolveActivity(fallbackIntent, 0) != null) {
            runCatching { startActivity(fallbackIntent) }
        } else if (intent?.action == Intent.ACTION_WEB_SEARCH) {
            // This activity was itself picked to handle the web search, so handing it on as another web search
            // would only bring it back here, over and over. With nowhere else to send it, the overlay shows it.
            return false
        } else {
            val webIntent = Intent(Intent.ACTION_WEB_SEARCH).apply {
                if (queryExtra.isNotEmpty()) {
                    putExtra(SearchManager.QUERY, queryExtra)
                }
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (packageManager.resolveActivity(webIntent, 0) != null) {
                runCatching { startActivity(webIntent) }
            }
        }
        closeWithoutAnimation()
        return true
    }

    private fun closeWithoutAnimation() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
            finish()
        } else {
            finish()
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

}






