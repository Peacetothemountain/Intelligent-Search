package com.pixel.intelligentsearch.feature.search.today

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.SearchManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.RemoteException
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.ui.WindowFramePacing
import com.pixel.intelligentsearch.feature.launch.OverlayLifecycleOwner
import com.pixel.intelligentsearch.feature.search.DiscoverActivity
import com.pixel.intelligentsearch.feature.search.SearchActivity
import com.pixel.intelligentsearch.feature.settings.SettingsActivity
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * Standard `com.android.launcher3.WINDOW_OVERLAY` (`ILauncherOverlay`) minus-one (`-1`) Discover feed service.
 *
 * Third-party launchers supporting custom Discover feed providers (Lawnchair, Neo Launcher, Hyperion, Kvaesitso,
 * Shade, Rootless Pixel Launcher, Ruthless Launcher) bind to this service and pass their own attached activity
 * window token via `windowAttached` / `windowAttached2`. We render Intelligent Search's [TodayPage] directly inside
 * that launcher-owned sub-window (`TYPE_APPLICATION_PANEL`, no `SYSTEM_ALERT_WINDOW` permission needed), tracking
 * the user's horizontal swipe 1:1 and handing `startSearch` requests straight to [SearchActivity].
 */
class DiscoverOverlayService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var session: OverlaySession? = null
    @Volatile
    private var pendingScrollProgress = 0f
    private val scrollDispatchScheduled = AtomicBoolean(false)
    private val dispatchScrollRunnable = Runnable {
        scrollDispatchScheduled.set(false)
        session?.onScroll(pendingScrollProgress)
    }

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(INTERFACE_OVERLAY)
                return true
            }
            when (code) {
                TX_START_SCROLL -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    mainHandler.post { session?.startScroll() }
                    return true
                }
                TX_ON_SCROLL -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    pendingScrollProgress = data.readFloat()
                    if (scrollDispatchScheduled.compareAndSet(false, true)) {
                        mainHandler.post(dispatchScrollRunnable)
                    }
                    return true
                }
                TX_END_SCROLL -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    mainHandler.post { session?.endScroll() }
                    return true
                }
                TX_WINDOW_ATTACHED -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    val lp = if (data.readInt() != 0) WindowManager.LayoutParams.CREATOR.createFromParcel(data) else null
                    val cb = data.readStrongBinder()
                    val options = data.readInt()
                    mainHandler.post { attachWindow(lp, null, options, cb) }
                    return true
                }
                TX_WINDOW_DETACHED -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    val isChangingConfigs = data.readInt() != 0
                    mainHandler.post { detachWindow(isChangingConfigs) }
                    return true
                }
                TX_CLOSE_OVERLAY -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    val closeFlags = data.readInt()
                    mainHandler.post { session?.closeOverlay(animated = (closeFlags and 1) != 0) }
                    return true
                }
                TX_ON_PAUSE -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    mainHandler.post { session?.setActivityResumed(false) }
                    return true
                }
                TX_ON_RESUME -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    mainHandler.post { session?.setActivityResumed(true) }
                    return true
                }
                TX_OPEN_OVERLAY -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    val openFlags = data.readInt()
                    mainHandler.post { session?.openOverlay(animated = (openFlags and 1) != 0) }
                    return true
                }
                TX_REQUEST_VOICE_DETECTION -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    data.readInt()
                    return true
                }
                TX_GET_VOICE_SEARCH_LANGUAGE -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    reply?.writeNoException()
                    reply?.writeString(null)
                    return true
                }
                TX_IS_VOICE_DETECTION_RUNNING -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    reply?.writeNoException()
                    reply?.writeInt(0)
                    return true
                }
                TX_HAS_OVERLAY_CONTENT -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    reply?.writeNoException()
                    reply?.writeInt(1)
                    return true
                }
                TX_WINDOW_ATTACHED_2 -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    val bundle = if (data.readInt() != 0) Bundle.CREATOR.createFromParcel(data) else null
                    val cb = data.readStrongBinder()
                    mainHandler.post {
                        val lp = bundle?.getParcelableCompat(BUNDLE_LAYOUT_PARAMS, WindowManager.LayoutParams::class.java)
                        val config = bundle?.getParcelableCompat(BUNDLE_CONFIGURATION, Configuration::class.java)
                        val options = bundle?.getInt(BUNDLE_CLIENT_OPTIONS, 0) ?: 0
                        attachWindow(lp, config, options, cb)
                    }
                    return true
                }
                TX_UNUSED_METHOD -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    return true
                }
                TX_SET_ACTIVITY_STATE -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    val stateFlags = data.readInt()
                    val resumed = (stateFlags and ACTIVITY_STATE_RESUMED) != 0
                    mainHandler.post { session?.setActivityResumed(resumed) }
                    return true
                }
                TX_START_SEARCH -> {
                    data.enforceInterface(INTERFACE_OVERLAY)
                    data.createByteArray()
                    val extras = if (data.readInt() != 0) Bundle.CREATOR.createFromParcel(data) else null
                    mainHandler.post { launchSearchFromLauncher(extras) }
                    reply?.writeNoException()
                    reply?.writeInt(1)
                    return true
                }
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onUnbind(intent: Intent?): Boolean {
        mainHandler.post { detachWindow(isChangingConfigs = false) }
        return false
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        scrollDispatchScheduled.set(false)
        detachWindow(isChangingConfigs = false)
        super.onDestroy()
    }

    private fun attachWindow(
        callerLp: WindowManager.LayoutParams?,
        config: Configuration?,
        @Suppress("UNUSED_PARAMETER") options: Int,
        callbackBinder: IBinder?
    ) {
        detachWindow(isChangingConfigs = false)
        val token = callerLp?.token ?: return
        val callback = callbackBinder?.let { CallbackProxy(it) }
        val newSession = OverlaySession(
            service = this,
            mainHandler = mainHandler,
            token = token,
            config = config,
            callback = callback,
            onHostDied = { mainHandler.post { detachWindow(isChangingConfigs = false) } }
        )
        if (newSession.attach()) {
            session = newSession
            callback?.overlayStatusChanged(STATUS_OVERLAY_ATTACHED)
        } else {
            newSession.detach()
        }
    }

    private fun detachWindow(@Suppress("UNUSED_PARAMETER") isChangingConfigs: Boolean) {
        session?.detach()
        session = null
    }

    private fun launchSearchFromLauncher(extras: Bundle?) {
        val query = extras?.getString(SearchManager.QUERY)?.take(512)
        val intent = Intent(this, SearchActivity::class.java).apply {
            action = Intent.ACTION_SEARCH
            if (!query.isNullOrBlank()) putExtra(SearchManager.QUERY, query)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { startActivity(intent) }
            .onFailure { Log.w(TAG, "Failed to launch SearchActivity from launcher overlay", it) }
    }

    private class CallbackProxy(private val remote: IBinder) {
        fun overlayScrollChanged(progress: Float) {
            val data = Parcel.obtain()
            try {
                data.writeInterfaceToken(INTERFACE_CALLBACK)
                data.writeFloat(progress)
                remote.transact(CB_OVERLAY_SCROLL_CHANGED, data, null, IBinder.FLAG_ONEWAY)
            } catch (_: RemoteException) {
            } finally {
                data.recycle()
            }
        }

        fun overlayStatusChanged(status: Int) {
            val data = Parcel.obtain()
            try {
                data.writeInterfaceToken(INTERFACE_CALLBACK)
                data.writeInt(status)
                remote.transact(CB_OVERLAY_STATUS_CHANGED, data, null, IBinder.FLAG_ONEWAY)
            } catch (_: RemoteException) {
            } finally {
                data.recycle()
            }
        }

        fun linkToDeath(recipient: IBinder.DeathRecipient) {
            runCatching { remote.linkToDeath(recipient, 0) }
        }

        fun unlinkToDeath(recipient: IBinder.DeathRecipient) {
            runCatching { remote.unlinkToDeath(recipient, 0) }
        }
    }

    private class OverlaySession(
        private val service: DiscoverOverlayService,
        private val mainHandler: Handler,
        private val token: IBinder,
        config: Configuration?,
        private val callback: CallbackProxy?,
        onHostDied: () -> Unit
    ) : ViewModelStoreOwner {

        private val themedContext: Context = run {
            val base = if (config != null) service.createConfigurationContext(config) else service
            ContextThemeWrapper(base, R.style.Theme_IntelligentSearch)
        }
        private val windowManager = themedContext.getSystemService(WindowManager::class.java)
        private val lifecycleOwner = OverlayLifecycleOwner()
        override val viewModelStore = ViewModelStore()
        private val backDispatcher = OnBackPressedDispatcher { closeOverlay(animated = true) }
        private val backOwner = object : OnBackPressedDispatcherOwner {
            override val lifecycle: Lifecycle get() = lifecycleOwner.lifecycle
            override val onBackPressedDispatcher: OnBackPressedDispatcher get() = backDispatcher
        }
        private val resultRegistryOwner = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(
                    requestCode: Int,
                    contract: ActivityResultContract<I, O>,
                    input: I,
                    options: ActivityOptionsCompat?
                ) {
                    // Permission prompts and widget pickers require an Activity host: hand off cleanly to DiscoverActivity.
                    closeOverlay(animated = false)
                    val handoff = Intent(service, DiscoverActivity::class.java).apply {
                        action = DiscoverActivity.ACTION_OPEN_DISCOVER
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                    }
                    runCatching { service.startActivity(handoff) }
                    dispatchResult(requestCode, android.app.Activity.RESULT_CANCELED, null)
                }
            }
        }

        private val deathRecipient = IBinder.DeathRecipient { onHostDied() }
        private var root: OverlayContainer? = null
        private var composeView: ComposeView? = null
        private var layoutParams: WindowManager.LayoutParams? = null
        private var attached = false
        private var animator: ValueAnimator? = null
        private var progress = 0f
        private var launcherResumed = true
        private var pageActive by mutableStateOf(false)
        private var countedVisible = false
        private var mounted by mutableStateOf(false)
        private var interactive = false
        private var motionPacing = false
        private var idleUnmountScheduled = false
        private val idleUnmountRunnable = Runnable {
            idleUnmountScheduled = false
            if (attached && !pageActive && progress <= 0.001f && mounted) {
                mounted = false
                composeView?.disposeComposition()
                if (com.pixel.intelligentsearch.App.activeOverlayCount == 0) {
                    com.pixel.intelligentsearch.feature.search.today.cards.site.clearSiteCardBitmaps()
                }
            }
        }

        fun attach(): Boolean {
            if (windowManager == null) return false
            callback?.linkToDeath(deathRecipient)

            val container = OverlayContainer(
                context = themedContext,
                isOpen = { progress >= OPEN_THRESHOLD },
                onBackPressed = { backDispatcher.onBackPressed() },
                onDragProgress = { p ->
                    setMotionPacing(true)
                    applyProgress(p, notifyLauncher = true)
                },
                onDragEnd = { currentP, velocityX -> settleFromSwipe(currentP, velocityX) }
            ).apply {
                visibility = View.INVISIBLE
                layoutDirection = View.LAYOUT_DIRECTION_LOCALE
            }

            lifecycleOwner.attachTo(container)
            container.setViewTreeViewModelStoreOwner(this)

            val view = ComposeView(themedContext).apply {
                setContent {
                    if (mounted) {
                        val theme by rememberSetting(SettingsManager.THEME)
                        val includeHolidayThemes by rememberSetting(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES)
                        val hiddenApps by rememberSetting(SettingsManager.HIDDEN_APPS)
                        val activeThemeMode = ThemeMode.resolve(theme, includeHolidayThemes)
                        val darkTheme = activeThemeMode.isDark(isSystemInDarkTheme())
                        val active = pageActive

                        CompositionLocalProvider(
                            LocalOnBackPressedDispatcherOwner provides backOwner,
                            LocalActivityResultRegistryOwner provides resultRegistryOwner
                        ) {
                            IntelligentSearchTheme(darkTheme = darkTheme, themeMode = activeThemeMode) {
                                Surface(
                                    modifier = Modifier.fillMaxSize(),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    SharedLoops(active = active) {
                                        TodayPage(
                                            active = active,
                                            hiddenApps = hiddenApps,
                                            onBack = { closeOverlay(animated = true) },
                                            onSearch = { query ->
                                                closeOverlay(animated = false)
                                                val searchIntent = Intent(service, SearchActivity::class.java).apply {
                                                    action = Intent.ACTION_SEARCH
                                                    putExtra(SearchManager.QUERY, query)
                                                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                                }
                                                runCatching { service.startActivity(searchIntent) }
                                            },
                                            onOpenSettings = {
                                                closeOverlay(animated = false)
                                                val settingsIntent = com.pixel.intelligentsearch.core.security.InternalLaunchToken.stamp(
                                                    Intent(service, SettingsActivity::class.java).apply {
                                                        putExtra("extra_screen", "appearance")
                                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                                    }
                                                )
                                                runCatching { service.startActivity(settingsIntent) }
                                            }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
            composeView = view
            container.addView(
                view,
                FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT
                )
            )

            val lp = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_PANEL,
                FLAGS_CLOSED,
                PixelFormat.TRANSLUCENT
            ).apply {
                this.token = this@OverlaySession.token
                gravity = Gravity.TOP or Gravity.START
                fitInsetsTypes = 0
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
                title = "IntelligentSearchDiscoverOverlay"
            }

            return try {
                windowManager.addView(container, lp)
                root = container
                layoutParams = lp
                attached = true
                syncLifecycle()
                true
            } catch (e: Throwable) {
                Log.w(TAG, "Unable to attach Discover -1 overlay window", e)
                cancelIdleUnmount()
                pageActive = false
                mounted = false
                composeView?.disposeComposition()
                composeView = null
                lifecycleOwner.destroy()
                viewModelStore.clear()
                false
            }
        }

        fun detach() {
            cancelIdleUnmount()
            cancelAnimator()
            setMotionPacing(false)
            callback?.unlinkToDeath(deathRecipient)
            val wasMounted = mounted
            if (countedVisible) {
                countedVisible = false
                com.pixel.intelligentsearch.App.onDiscoverOverlayVisibilityChanged(false)
            }
            pageActive = false
            mounted = false
            composeView?.disposeComposition()
            composeView = null
            if (attached) {
                root?.let { view ->
                    runCatching { windowManager?.removeViewImmediate(view) }
                }
                attached = false
            }
            root = null
            layoutParams = null
            lifecycleOwner.destroy()
            viewModelStore.clear()
            if (wasMounted && com.pixel.intelligentsearch.App.activeOverlayCount == 0) {
                com.pixel.intelligentsearch.feature.search.today.cards.site.clearSiteCardBitmaps()
            }
        }

        private fun isDeviceLocked(): Boolean = runCatching {
            service.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
        }.getOrDefault(false)

        fun setActivityResumed(resumed: Boolean) {
            launcherResumed = resumed
            if (!resumed) {
                cancelAnimator()
                if (progress > 0f && progress < 1f) {
                    applyProgress(0f, notifyLauncher = true)
                }
                setMotionPacing(false)
            }
            syncLifecycle()
        }

        fun startScroll() {
            if (isDeviceLocked()) return
            cancelIdleUnmount()
            cancelAnimator()
            setMotionPacing(true)
            updateInteractive(false)
            root?.visibility = View.VISIBLE
            syncLifecycle()
        }

        fun onScroll(rawProgress: Float) {
            if (isDeviceLocked()) return
            setMotionPacing(true)
            applyProgress(rawProgress.coerceIn(0f, 1f), notifyLauncher = false)
        }

        fun endScroll() {
            val target = if (!isDeviceLocked() && progress >= SETTLE_THRESHOLD) 1f else 0f
            animateTo(target, animated = animationsEnabled())
        }

        fun openOverlay(animated: Boolean) {
            if (isDeviceLocked()) return
            animateTo(1f, animated = animated && animationsEnabled())
        }

        fun closeOverlay(animated: Boolean) {
            animateTo(0f, animated = animated && animationsEnabled())
        }

        private fun settleFromSwipe(currentP: Float, velocityX: Float) {
            val flingClose = velocityX < -600f
            val flingOpen = velocityX > 600f
            val target = when {
                flingClose -> 0f
                flingOpen -> 1f
                currentP >= SETTLE_THRESHOLD -> 1f
                else -> 0f
            }
            animateTo(target, animated = animationsEnabled())
        }

        private fun animateTo(target: Float, animated: Boolean) {
            cancelAnimator()
            if (!attached) {
                setMotionPacing(false)
                return
            }
            if (!animated || abs(progress - target) < 0.005f) {
                applyProgress(target, notifyLauncher = true)
                setMotionPacing(false)
                return
            }
            setMotionPacing(true)
            val start = progress
            val durationMs = (280f * abs(target - start).coerceIn(0.35f, 1f)).toLong()
            animator = ValueAnimator.ofFloat(start, target).apply {
                duration = durationMs
                interpolator = EMPHASIZED_DECELERATE
                addUpdateListener { anim ->
                    applyProgress(anim.animatedValue as Float, notifyLauncher = true)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        if (animator === animation) {
                            animator = null
                            setMotionPacing(false)
                        }
                    }
                })
                start()
            }
        }

        private fun cancelAnimator() {
            val old = animator
            animator = null
            old?.cancel()
        }

        private fun setMotionPacing(moving: Boolean) {
            val container = root
            if (container == null) {
                motionPacing = false
                return
            }
            if (motionPacing == moving) return
            motionPacing = moving
            WindowFramePacing.setDynamicLtpoPacing(container, isMoving = moving)
        }

        private fun scheduleIdleUnmount() {
            if (idleUnmountScheduled) return
            idleUnmountScheduled = true
            mainHandler.postDelayed(idleUnmountRunnable, IDLE_UNMOUNT_DELAY_MS)
        }

        private fun cancelIdleUnmount() {
            if (!idleUnmountScheduled) return
            idleUnmountScheduled = false
            mainHandler.removeCallbacks(idleUnmountRunnable)
        }

        private fun applyProgress(raw: Float, notifyLauncher: Boolean) {
            if (!attached) return
            val clamped = raw.coerceIn(0f, 1f)
            progress = clamped
            val container = root ?: return
            val widthPx = container.width.takeIf { it > 0 }
                ?: themedContext.resources.displayMetrics.widthPixels.coerceAtLeast(1)
            val isRtl = themedContext.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            val offset = (1f - clamped) * widthPx
            container.translationX = if (isRtl) offset else -offset
            container.visibility = if (clamped <= 0.001f) View.INVISIBLE else View.VISIBLE
            updateInteractive(clamped >= OPEN_THRESHOLD)
            syncLifecycle()
            if (notifyLauncher) {
                callback?.overlayScrollChanged(clamped)
            }
        }

        private fun updateInteractive(wantInteractive: Boolean) {
            if (interactive == wantInteractive) return
            interactive = wantInteractive
            val container = root ?: return
            val lp = layoutParams ?: return
            lp.flags = if (wantInteractive) FLAGS_OPEN else FLAGS_CLOSED
            runCatching { windowManager?.updateViewLayout(container, lp) }
        }

        private fun syncLifecycle() {
            val active = attached && launcherResumed && progress > 0.01f
            if (pageActive != active) {
                pageActive = active
            }
            if (countedVisible != active) {
                countedVisible = active
                com.pixel.intelligentsearch.App.onDiscoverOverlayVisibilityChanged(active)
            }
            if (active) {
                cancelIdleUnmount()
                if (!mounted) {
                    mounted = true
                }
                lifecycleOwner.setActive(true)
                val cv = composeView
                if (cv != null && cv.isAttachedToWindow && !cv.hasComposition) {
                    cv.createComposition()
                }
            } else {
                lifecycleOwner.setActive(false)
                if (attached && mounted && progress <= 0.001f) {
                    scheduleIdleUnmount()
                }
            }
        }

        private fun animationsEnabled(): Boolean = runCatching {
            Settings.Global.getFloat(service.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
        }.getOrDefault(true)
    }

    /**
     * Root sub-window container: forwards vertical scrolling and taps to [TodayPage], intercepts horizontal
     * swipe-back toward the home screen so the user can slide smoothly out of the `-1` Discover page, and routes
     * system Back presses through [OnBackPressedDispatcher].
     */
    @SuppressLint("ViewConstructor")
    private class OverlayContainer(
        context: Context,
        private val isOpen: () -> Boolean,
        private val onBackPressed: () -> Unit,
        private val onDragProgress: (Float) -> Unit,
        private val onDragEnd: (Float, Float) -> Unit
    ) : FrameLayout(context) {

        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private var downX = 0f
        private var downY = 0f
        private var draggingBack = false
        private var lastProgress = 1f
        private var velocityTracker: VelocityTracker? = null

        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            if (event.keyCode == KeyEvent.KEYCODE_BACK && isOpen()) {
                if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) {
                    onBackPressed()
                }
                return true
            }
            return super.dispatchKeyEvent(event)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
            if (!isOpen()) return false
            val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = ev.rawX
                    downY = ev.rawY
                    draggingBack = false
                    lastProgress = 1f
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                }
                MotionEvent.ACTION_MOVE -> {
                    velocityTracker?.addMovement(ev)
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    val movingTowardHome = if (isRtl) dx > touchSlop else dx < -touchSlop
                    if (movingTowardHome && abs(dx) > abs(dy) * 1.35f) {
                        draggingBack = true
                        return true
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.recycle()
                    velocityTracker = null
                    draggingBack = false
                }
            }
            return false
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(ev: MotionEvent): Boolean {
            if (!draggingBack) return super.onTouchEvent(ev)
            val isRtl = layoutDirection == LAYOUT_DIRECTION_RTL
            val widthPx = width.coerceAtLeast(1).toFloat()
            velocityTracker?.addMovement(ev)
            when (ev.actionMasked) {
                MotionEvent.ACTION_MOVE -> {
                    val dx = ev.rawX - downX
                    val closeDelta = if (isRtl) dx else -dx
                    lastProgress = (1f - (closeDelta / widthPx)).coerceIn(0f, 1f)
                    onDragProgress(lastProgress)
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    velocityTracker?.computeCurrentVelocity(1000)
                    val vx = velocityTracker?.xVelocity ?: 0f
                    val signedVelocity = if (isRtl) -vx else vx
                    velocityTracker?.recycle()
                    velocityTracker = null
                    draggingBack = false
                    onDragEnd(lastProgress, signedVelocity)
                }
            }
            return true
        }
    }

    companion object {
        private const val TAG = "DiscoverOverlayService"

        const val ACTION_WINDOW_OVERLAY = "com.android.launcher3.WINDOW_OVERLAY"

        private const val INTERFACE_OVERLAY = "com.google.android.libraries.launcherclient.ILauncherOverlay"
        private const val INTERFACE_CALLBACK = "com.google.android.libraries.launcherclient.ILauncherOverlayCallback"

        private const val TX_START_SCROLL = IBinder.FIRST_CALL_TRANSACTION + 0
        private const val TX_ON_SCROLL = IBinder.FIRST_CALL_TRANSACTION + 1
        private const val TX_END_SCROLL = IBinder.FIRST_CALL_TRANSACTION + 2
        private const val TX_WINDOW_ATTACHED = IBinder.FIRST_CALL_TRANSACTION + 3
        private const val TX_WINDOW_DETACHED = IBinder.FIRST_CALL_TRANSACTION + 4
        private const val TX_CLOSE_OVERLAY = IBinder.FIRST_CALL_TRANSACTION + 5
        private const val TX_ON_PAUSE = IBinder.FIRST_CALL_TRANSACTION + 6
        private const val TX_ON_RESUME = IBinder.FIRST_CALL_TRANSACTION + 7
        private const val TX_OPEN_OVERLAY = IBinder.FIRST_CALL_TRANSACTION + 8
        private const val TX_REQUEST_VOICE_DETECTION = IBinder.FIRST_CALL_TRANSACTION + 9
        private const val TX_GET_VOICE_SEARCH_LANGUAGE = IBinder.FIRST_CALL_TRANSACTION + 10
        private const val TX_IS_VOICE_DETECTION_RUNNING = IBinder.FIRST_CALL_TRANSACTION + 11
        private const val TX_HAS_OVERLAY_CONTENT = IBinder.FIRST_CALL_TRANSACTION + 12
        private const val TX_WINDOW_ATTACHED_2 = IBinder.FIRST_CALL_TRANSACTION + 13
        private const val TX_UNUSED_METHOD = IBinder.FIRST_CALL_TRANSACTION + 14
        private const val TX_SET_ACTIVITY_STATE = IBinder.FIRST_CALL_TRANSACTION + 15
        private const val TX_START_SEARCH = IBinder.FIRST_CALL_TRANSACTION + 16

        private const val CB_OVERLAY_SCROLL_CHANGED = IBinder.FIRST_CALL_TRANSACTION + 0
        private const val CB_OVERLAY_STATUS_CHANGED = IBinder.FIRST_CALL_TRANSACTION + 1

        private const val BUNDLE_LAYOUT_PARAMS = "layout_params"
        private const val BUNDLE_CONFIGURATION = "configuration"
        private const val BUNDLE_CLIENT_OPTIONS = "client_options"

        private const val STATUS_OVERLAY_ATTACHED = 1
        private const val ACTIVITY_STATE_RESUMED = 2

        private const val OPEN_THRESHOLD = 0.995f
        private const val SETTLE_THRESHOLD = 0.35f
        private const val IDLE_UNMOUNT_DELAY_MS = 12_000L

        private const val FLAGS_CLOSED =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS

        private const val FLAGS_OPEN =
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS

        private val EMPHASIZED_DECELERATE = PathInterpolator(0.05f, 0.7f, 0.1f, 1f)

        private fun <T> Bundle.getParcelableCompat(key: String, clazz: Class<T>): T? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                getParcelable(key, clazz)
            } else {
                @Suppress("DEPRECATION")
                getParcelable(key)
            }
    }
}
