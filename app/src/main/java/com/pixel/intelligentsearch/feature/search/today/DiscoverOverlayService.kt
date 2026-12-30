package com.pixel.intelligentsearch.feature.search.today

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.app.KeyguardManager
import android.app.SearchManager
import android.app.Service
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.Binder
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Parcel
import android.os.Process
import android.os.RemoteException
import android.os.SystemClock
import android.os.UserManager
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.WindowManager
import android.view.animation.LinearInterpolator
import android.widget.FrameLayout
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher
import androidx.activity.OnBackPressedDispatcherOwner
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.compose.LocalOnBackPressedDispatcherOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.annotation.VisibleForTesting
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.animation.core.Spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.data.HistoryDao
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.theme.IntelligentSearchTheme
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.ui.LocalOverlayModalHost
import com.pixel.intelligentsearch.core.ui.OverlayModalHost
import com.pixel.intelligentsearch.core.ui.OverlayModalHostState
import com.pixel.intelligentsearch.core.ui.WindowFramePacing
import com.pixel.intelligentsearch.feature.launch.OverlayLifecycleOwner
import com.pixel.intelligentsearch.feature.search.DiscoverActivity
import com.pixel.intelligentsearch.feature.search.SearchActivity
import com.pixel.intelligentsearch.feature.search.today.cards.grid.clearWidgetPreviewCache
import com.pixel.intelligentsearch.feature.search.today.cards.widget.androidWidgetCards
import com.pixel.intelligentsearch.feature.settings.SettingsActivity
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext

/**
 * Coordinates horizontal gesture exclusion between [DiscoverOverlayService]'s swipe-back container and Compose
 * descendants inside [TodayPage] (Edit Mode dragging, interactive chart/timeline/media scrubbers, and horizontal
 * scrollers such as LeftOff).
 */
@Stable
internal class OverlayGestureLock {
    @Volatile
    var editing: Boolean = false

    @Volatile
    var onExitEdit: (() -> Unit)? = null

    fun exitEdit() {
        onExitEdit?.invoke()
    }

    private val activeScrubbers = AtomicInteger(0)
    private val horizontalRegions = CopyOnWriteArrayList<HorizontalScrollRegion>()

    internal class HorizontalScrollRegion(
        val boundsInWindow: () -> Rect?,
        val canScrollTowardHome: (isRtl: Boolean) -> Boolean
    )

    fun acquireScrubber() {
        activeScrubbers.incrementAndGet()
    }

    fun releaseScrubber() {
        activeScrubbers.updateAndGet { current -> (current - 1).coerceAtLeast(0) }
    }

    fun registerHorizontalRegion(region: HorizontalScrollRegion) {
        horizontalRegions += region
    }

    fun unregisterHorizontalRegion(region: HorizontalScrollRegion) {
        horizontalRegions -= region
    }

    fun isBlockedAt(rawX: Float, rawY: Float, isRtl: Boolean): Boolean {
        if (editing || activeScrubbers.get() > 0) return true
        for (region in horizontalRegions) {
            val bounds = region.boundsInWindow() ?: continue
            if (rawX >= bounds.left && rawX <= bounds.right && rawY >= bounds.top && rawY <= bounds.bottom) {
                if (region.canScrollTowardHome(isRtl)) return true
            }
        }
        return false
    }
}

internal val LocalOverlayGestureLock = staticCompositionLocalOf<OverlayGestureLock?> { null }

/** Critically-damped physics spring for velocity-coupled `-1` overlay settling. */
internal object OverlaySpring {
    val spec = FloatSpringSpec(
        dampingRatio = Spring.DampingRatioNoBouncy,
        stiffness = Spring.StiffnessMediumLow,
        visibilityThreshold = 0.001f
    )

    fun settleTarget(progress: Float, velocityPxPerSec: Float, settleThreshold: Float = 0.35f): Float = when {
        velocityPxPerSec < -600f -> 0f
        velocityPxPerSec > 600f -> 1f
        progress >= settleThreshold -> 1f
        else -> 0f
    }

    fun durationNanos(start: Float, target: Float, velocityPerSec: Float): Long =
        spec.getDurationNanos(start, target, velocityPerSec).coerceIn(120_000_000L, 900_000_000L)

    fun sample(elapsedNanos: Long, start: Float, target: Float, velocityPerSec: Float): Float =
        spec.getValueFromNanos(elapsedNanos, start, target, velocityPerSec).coerceIn(0f, 1f)
}

/** Hilt entry point allowing [DiscoverOverlayService] to read search history safely when hosted in the app process. */
@EntryPoint
@InstallIn(SingletonComponent::class)
internal interface DiscoverOverlayEntryPoint {
    fun historyDao(): HistoryDao
}

/**
 * Standard `com.android.launcher3.WINDOW_OVERLAY` (`ILauncherOverlay`) minus-one (`-1`) Discover feed service.
 *
 * Third-party launchers supporting custom Discover feed providers bind to this service and pass their own attached
 * activity window token via `windowAttached` / `windowAttached2`. We render Intelligent Search's [TodayPage] directly
 * inside that launcher-owned sub-window (`TYPE_APPLICATION_PANEL`, no `SYSTEM_ALERT_WINDOW` permission needed),
 * pre-warming composition on `startScroll()`, preserving Weather/Sources across idle unmounts and configuration
 * changes, settling with velocity-coupled spring physics + backdrop scrim/edge shadow, and handing off Activity-only
 * requests (permissions, widget binding/configuration) to [DiscoverActivity] with structured extras.
 */
class DiscoverOverlayService : Service() {

    private data class BindingKey(val comparison: Intent.FilterComparison?)

    private val mainHandler = Handler(Looper.getMainLooper())
    private val activeBindings = mutableSetOf<BindingKey>()
    private var session: OverlaySession? = null
    @Volatile
    private var activeSessionOwnerUid = INVALID_UID
    @Volatile
    private var pendingScrollProgress = 0f
    @Volatile
    private var pendingScrollOwnerUid = INVALID_UID
    private val scrollDispatchScheduled = AtomicBoolean(false)
    private val dispatchScrollRunnable = Runnable {
        scrollDispatchScheduled.set(false)
        val ownerUid = pendingScrollOwnerUid
        val progress = pendingScrollProgress
        sessionFor(ownerUid)?.onScroll(progress)
    }

    // Hoisted across idle composition unmounts and configuration-change re-attaches so weather & sources never wipe.
    internal val sharedWeatherCache = TodayWeatherCache()
    internal val sharedSources: TodaySources by lazy { AndroidTodaySources(applicationContext) }
    private var configChangeState: ConfigChangeSnapshot? = null

    @VisibleForTesting
    internal var recentSearchesProviderForTest: (() -> Flow<List<String>>)? = null

    private data class ConfigChangeSnapshot(
        val ownerUid: Int,
        val progress: Float,
        val savedAtElapsedMs: Long
    )

    private data class AttachRequest(
        val layoutParams: WindowManager.LayoutParams?,
        val configuration: Configuration?,
        val options: Int,
        val callback: IBinder?
    )

    /**
     * Authorizes binder callers: only our own UID or the active default `CATEGORY_HOME` launcher package
     * may drive the Discover `-1` overlay or trigger launcher search.
     */
    internal fun isAuthorizedCallerUid(callingUid: Int): Boolean {
        if (callingUid == Process.myUid()) return true
        if (callingUid < 0) return false
        val callingPackages = runCatching { packageManager.getPackagesForUid(callingUid) }.getOrNull()
        if (callingPackages.isNullOrEmpty()) return false
        val homeIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val defaultHomePackage = runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                packageManager.resolveActivity(
                    homeIntent,
                    PackageManager.ResolveInfoFlags.of(PackageManager.MATCH_DEFAULT_ONLY.toLong())
                )
            } else {
                @Suppress("DEPRECATION")
                packageManager.resolveActivity(homeIntent, PackageManager.MATCH_DEFAULT_ONLY)
            }
        }.getOrNull()?.activityInfo?.packageName
        if (defaultHomePackage.isNullOrBlank() || defaultHomePackage == "android") return false
        return defaultHomePackage in callingPackages
    }

    private fun isActiveSessionMismatch(callingUid: Int): Boolean {
        val currentOwner = activeSessionOwnerUid
        return currentOwner != INVALID_UID && currentOwner != callingUid
    }

    private fun sessionFor(callingUid: Int): OverlaySession? =
        session?.takeIf { it.ownerUid == callingUid }

    @VisibleForTesting
    internal fun activeSessionOwnerUidForTest(): Int = activeSessionOwnerUid

    @VisibleForTesting
    internal fun hasAttachedSessionForTest(): Boolean = session != null

    @VisibleForTesting
    internal fun currentProgressForTest(): Float = session?.currentProgress() ?: 0f

    @VisibleForTesting
    internal fun isMountedForTest(): Boolean = session?.isMounted() == true

    @VisibleForTesting
    internal fun preservedConfigProgressForTest(): Float? = configChangeState?.progress

    private fun isKeyguardLocked(): Boolean = runCatching {
        getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
    }.getOrDefault(true)

    private fun isUserUnlocked(): Boolean = runCatching {
        getSystemService(UserManager::class.java)?.isUserUnlocked != false
    }.getOrDefault(true)

    private fun resolveHistoryDao(): HistoryDao? = runCatching {
        EntryPointAccessors.fromApplication(applicationContext, DiscoverOverlayEntryPoint::class.java).historyDao()
    }.getOrNull()

    private fun extractAttachBundle(bundle: Bundle?): Triple<WindowManager.LayoutParams?, Configuration?, Int> {
        if (bundle == null) return Triple(null, null, 0)
        // Restrict unparceling to framework classes so untrusted caller Parcelables cannot instantiate.
        bundle.classLoader = WindowManager.LayoutParams::class.java.classLoader
        val lp = bundle.getParcelableCompat(BUNDLE_LAYOUT_PARAMS, WindowManager.LayoutParams::class.java)
        val config = bundle.getParcelableCompat(BUNDLE_CONFIGURATION, Configuration::class.java)
        val options = bundle.getInt(BUNDLE_CLIENT_OPTIONS, 0)
        return Triple(lp, config, options)
    }

    private fun extractSearchQuery(extras: Bundle?): String? {
        if (extras == null) return null
        extras.classLoader = WindowManager.LayoutParams::class.java.classLoader
        return extras.getString(SearchManager.QUERY)?.take(512)
    }

    private val binder = object : Binder() {
        override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean {
            if (code == INTERFACE_TRANSACTION) {
                reply?.writeString(INTERFACE_OVERLAY)
                return true
            }
            if (code in TX_START_SCROLL..TX_START_SEARCH) {
                val callingUid = Binder.getCallingUid()
                // Fast-path 120 Hz scroll frames from the already-authorized session owner without PackageManager IPC.
                val authorized = (code == TX_ON_SCROLL && callingUid == activeSessionOwnerUid && callingUid != INVALID_UID) ||
                    isAuthorizedCallerUid(callingUid)
                if (!authorized) {
                    Log.w(TAG, "Rejecting overlay transaction $code from unauthorized uid $callingUid")
                    return false
                }
                when (code) {
                    TX_START_SCROLL -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        mainHandler.post { sessionFor(callingUid)?.startScroll() }
                        return true
                    }
                    TX_ON_SCROLL -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        val progress = data.readFloat()
                        if (!progress.isFinite()) return true
                        pendingScrollProgress = progress
                        pendingScrollOwnerUid = callingUid
                        if (scrollDispatchScheduled.compareAndSet(false, true)) {
                            mainHandler.post(dispatchScrollRunnable)
                        }
                        return true
                    }
                    TX_END_SCROLL -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        mainHandler.post { sessionFor(callingUid)?.endScroll() }
                        return true
                    }
                    TX_WINDOW_ATTACHED -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        val existingOwner = activeSessionOwnerUid
                        if (existingOwner != INVALID_UID && existingOwner != callingUid && isAuthorizedCallerUid(existingOwner)) {
                            return false
                        }
                        val parsed = runCatching {
                            val lp = if (data.readInt() != 0) WindowManager.LayoutParams.CREATOR.createFromParcel(data) else null
                            val cb = data.readStrongBinder()
                            val options = data.readInt()
                            AttachRequest(lp, null, options, cb)
                        }.getOrElse { e ->
                            Log.w(TAG, "Malformed TX_WINDOW_ATTACHED parcel from uid $callingUid", e)
                            return false
                        }
                        mainHandler.post {
                            attachWindow(callingUid, parsed.layoutParams, null, parsed.options, parsed.callback)
                        }
                        return true
                    }
                    TX_WINDOW_DETACHED -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        val isChangingConfigs = data.readInt() != 0
                        mainHandler.post { detachWindow(isChangingConfigs, expectedOwnerUid = callingUid) }
                        return true
                    }
                    TX_CLOSE_OVERLAY -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        val closeFlags = data.readInt()
                        mainHandler.post { sessionFor(callingUid)?.closeOverlay(animated = (closeFlags and 1) != 0) }
                        return true
                    }
                    TX_ON_PAUSE -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        mainHandler.post { sessionFor(callingUid)?.setActivityResumed(false) }
                        return true
                    }
                    TX_ON_RESUME -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        mainHandler.post { sessionFor(callingUid)?.setActivityResumed(true) }
                        return true
                    }
                    TX_OPEN_OVERLAY -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        val openFlags = data.readInt()
                        mainHandler.post { sessionFor(callingUid)?.openOverlay(animated = (openFlags and 1) != 0) }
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
                        val existingOwner = activeSessionOwnerUid
                        if (existingOwner != INVALID_UID && existingOwner != callingUid && isAuthorizedCallerUid(existingOwner)) {
                            return false
                        }
                        val parsed = runCatching {
                            val bundle = if (data.readInt() != 0) Bundle.CREATOR.createFromParcel(data) else null
                            val cb = data.readStrongBinder()
                            val (lp, config, options) = extractAttachBundle(bundle)
                            AttachRequest(lp, config, options, cb)
                        }.getOrElse { e ->
                            Log.w(TAG, "Malformed TX_WINDOW_ATTACHED_2 parcel from uid $callingUid", e)
                            return false
                        }
                        mainHandler.post {
                            attachWindow(callingUid, parsed.layoutParams, parsed.configuration, parsed.options, parsed.callback)
                        }
                        return true
                    }
                    TX_UNUSED_METHOD -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        return true
                    }
                    TX_SET_ACTIVITY_STATE -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        val stateFlags = data.readInt()
                        val resumed = (stateFlags and ACTIVITY_STATE_RESUMED) != 0
                        mainHandler.post { sessionFor(callingUid)?.setActivityResumed(resumed) }
                        return true
                    }
                    TX_START_SEARCH -> {
                        data.enforceInterface(INTERFACE_OVERLAY)
                        if (isActiveSessionMismatch(callingUid)) return false
                        if (isKeyguardLocked()) {
                            reply?.writeNoException()
                            reply?.writeInt(0)
                            return true
                        }
                        val query = runCatching {
                            data.createByteArray()
                            val extras = if (data.readInt() != 0) Bundle.CREATOR.createFromParcel(data) else null
                            extractSearchQuery(extras)
                        }.getOrElse { e ->
                            Log.w(TAG, "Malformed TX_START_SEARCH parcel from uid $callingUid", e)
                            reply?.writeNoException()
                            reply?.writeInt(0)
                            return true
                        }
                        mainHandler.post { launchSearchFromLauncher(callingUid, query) }
                        reply?.writeNoException()
                        reply?.writeInt(1)
                        return true
                    }
                }
            }
            return super.onTransact(code, data, reply, flags)
        }
    }

    override fun onBind(intent: Intent?): IBinder {
        activeBindings.add(BindingKey(intent?.let(Intent::FilterComparison)))
        return binder
    }

    override fun onRebind(intent: Intent?) {
        activeBindings.add(BindingKey(intent?.let(Intent::FilterComparison)))
    }

    override fun onUnbind(intent: Intent?): Boolean {
        activeBindings.remove(BindingKey(intent?.let(Intent::FilterComparison)))
        if (activeBindings.isEmpty() || session?.isHostAlive() == false) {
            mainHandler.post {
                if (activeBindings.isEmpty() || session?.isHostAlive() == false) {
                    detachWindow(isChangingConfigs = false)
                }
            }
        }
        return true
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        activeBindings.clear()
        scrollDispatchScheduled.set(false)
        pendingScrollOwnerUid = INVALID_UID
        configChangeState = null
        detachWindow(isChangingConfigs = false)
        if (!com.pixel.intelligentsearch.App.hasVisibleUi) {
            com.pixel.intelligentsearch.core.performance.ADPFThermalManager.getInstanceIfCreated()?.onAppBackground()
        }
        super.onDestroy()
    }

    private fun attachWindow(
        callingUid: Int,
        callerLp: WindowManager.LayoutParams?,
        config: Configuration?,
        @Suppress("UNUSED_PARAMETER") options: Int,
        callbackBinder: IBinder?
    ) {
        val existing = session
        if (existing != null && existing.ownerUid != callingUid && isAuthorizedCallerUid(existing.ownerUid)) {
            Log.w(TAG, "Rejecting attach from uid $callingUid; active session owned by uid ${existing.ownerUid}")
            return
        }
        val preserved = configChangeState?.takeIf {
            it.ownerUid == callingUid && SystemClock.elapsedRealtime() - it.savedAtElapsedMs <= CONFIG_CHANGE_RESTORE_MS
        }
        configChangeState = null
        detachWindow(isChangingConfigs = false)
        val token = callerLp?.token ?: return
        val callback = callbackBinder?.let { CallbackProxy(it) }
        val newSession = OverlaySession(
            ownerUid = callingUid,
            service = this,
            mainHandler = mainHandler,
            token = token,
            config = config,
            callback = callback,
            weatherCache = sharedWeatherCache,
            sources = sharedSources,
            onHostDied = { dead ->
                mainHandler.post {
                    if (session === dead) {
                        detachWindow(isChangingConfigs = false)
                    }
                }
            }
        )
        if (newSession.attach()) {
            session = newSession
            activeSessionOwnerUid = callingUid
            callback?.overlayStatusChanged(STATUS_OVERLAY_ATTACHED)
            if (preserved != null && preserved.progress > 0.01f && !isKeyguardLocked()) {
                newSession.restoreProgress(preserved.progress)
            }
        } else {
            newSession.detach(preserveResources = false)
        }
    }

    private fun detachWindow(
        isChangingConfigs: Boolean,
        expectedOwnerUid: Int? = null
    ) {
        val current = session ?: return
        if (expectedOwnerUid != null && current.ownerUid != expectedOwnerUid) return
        if (isChangingConfigs) {
            configChangeState = ConfigChangeSnapshot(
                ownerUid = current.ownerUid,
                progress = current.currentProgress(),
                savedAtElapsedMs = SystemClock.elapsedRealtime()
            )
        } else {
            configChangeState = null
        }
        current.detach(preserveResources = isChangingConfigs)
        session = null
        activeSessionOwnerUid = INVALID_UID
    }

    private fun launchSearchFromLauncher(callingUid: Int, query: String?) {
        if (isKeyguardLocked()) return
        val currentSession = session
        if (currentSession != null && currentSession.ownerUid != callingUid) return
        val cleanQuery = com.pixel.intelligentsearch.feature.search.SelectedTextSearchActivity.sanitize(query)
        val intent = Intent(this, SearchActivity::class.java).apply {
            action = Intent.ACTION_SEARCH
            if (cleanQuery.isNotEmpty()) putExtra(SearchManager.QUERY, cleanQuery)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
        runCatching { startActivity(intent) }
            .onFailure { Log.w(TAG, "Failed to launch SearchActivity from launcher overlay", it) }
    }

    private class CallbackProxy(private val remote: IBinder) {
        fun isAlive(): Boolean = remote.isBinderAlive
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
        val ownerUid: Int,
        private val service: DiscoverOverlayService,
        private val mainHandler: Handler,
        private val token: IBinder,
        config: Configuration?,
        private val callback: CallbackProxy?,
        private val weatherCache: TodayWeatherCache,
        private val sources: TodaySources,
        onHostDied: (OverlaySession) -> Unit
    ) : ViewModelStoreOwner {

        private val themedContext: Context = run {
            val base = if (config != null) service.createConfigurationContext(config) else service
            ContextThemeWrapper(base, R.style.Theme_IntelligentSearch)
        }
        private val windowManager = themedContext.getSystemService(WindowManager::class.java)
        private val lifecycleOwner = OverlayLifecycleOwner()
        override val viewModelStore = ViewModelStore()
        private val gestureLock = OverlayGestureLock()
        private val modalHost = OverlayModalHostState()
        private val backDispatcher = OnBackPressedDispatcher { closeOverlay(animated = true) }
        private val closeOverlayBackCallback = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                closeOverlay(animated = true)
            }
        }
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
                    // Permission prompts and widget bind/configure flows require an Activity host: hand off to
                    // DiscoverActivity with structured pending action extras instead of dispatching RESULT_CANCELED.
                    val handoff = buildOverlayHandoffIntent(service, contract, input)
                    val handedWidgetId = handoff.getIntExtra(EXTRA_PENDING_WIDGET_ID, 0)
                    if (handedWidgetId != 0) {
                        androidWidgetCards(service).holdForAdd(handedWidgetId)
                    }
                    runCatching { service.startActivity(handoff) }
                        .onSuccess { closeOverlay(animated = false) }
                        .onFailure {
                            Log.w(TAG, "Failed to hand off overlay action to DiscoverActivity", it)
                            if (handedWidgetId != 0) {
                                val store = com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore(service)
                                val inLayout = store.isLoaded.value && handedWidgetId in store.allReferencedWidgetIds()
                                if (inLayout) {
                                    androidWidgetCards(service).releaseAddHold(handedWidgetId)
                                } else {
                                    androidWidgetCards(service).remove(handedWidgetId)
                                }
                            }
                        }
                }
            }
        }

        private val deathRecipient = IBinder.DeathRecipient { onHostDied(this) }
        private var root: OverlayContainer? = null
        private var composeView: ComposeView? = null
        private var layoutParams: WindowManager.LayoutParams? = null
        private var attached = false
        private var animator: ValueAnimator? = null
        private var progress = 0f
        private var lastScrollProgress = 0f
        private var lastScrollTimeNanos = 0L
        private var launcherScrollVelocityPxPerSec = 0f
        private var launcherResumed = true
        private var scrolling = false
        private var pageActive by mutableStateOf(false)
        private var countedVisible = false
        private var mounted by mutableStateOf(false)
        private var interactive = false
        private var motionPacingHandle: WindowFramePacing.PacingHandle? = null
        private val scrollPacingReleaseRunnable = Runnable {
            if (!scrolling && animator == null) {
                setMotionPacing(false)
            }
        }
        private var idleUnmountScheduled = false
        private val idleUnmountRunnable = Runnable {
            idleUnmountScheduled = false
            if (attached && !pageActive && progress <= 0.001f && mounted) {
                mounted = false
                composeView?.disposeComposition()
                if (!com.pixel.intelligentsearch.App.hasVisibleUi) {
                    com.pixel.intelligentsearch.core.performance.ADPFThermalManager.getInstanceIfCreated()?.onAppBackground()
                }
                if (com.pixel.intelligentsearch.App.activeOverlayCount == 0) {
                    com.pixel.intelligentsearch.feature.search.today.cards.site.clearSiteCardBitmaps()
                    com.pixel.intelligentsearch.feature.search.today.cards.widget.clearWidgetChoicesCache()
                    clearWidgetPreviewCache()
                }
            }
        }

        fun currentProgress(): Float = progress
        fun isMounted(): Boolean = mounted
        fun isHostAlive(): Boolean = token.isBinderAlive && (callback?.isAlive() != false)

        fun attach(): Boolean {
            if (windowManager == null) return false
            if (callback != null) {
                callback.linkToDeath(deathRecipient)
            } else {
                runCatching { token.linkToDeath(deathRecipient, 0) }
            }

            val container = OverlayContainer(
                context = themedContext,
                isOpen = { progress >= OPEN_THRESHOLD },
                isSwipeBackBlocked = { rawX, rawY, isRtl ->
                    modalHost.entries.isNotEmpty() || gestureLock.isBlockedAt(rawX, rawY, isRtl)
                },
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
            backDispatcher.addCallback(lifecycleOwner, closeOverlayBackCallback)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                container.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                    override fun onViewAttachedToWindow(v: View) {
                        v.findOnBackInvokedDispatcher()?.let(backDispatcher::setOnBackInvokedDispatcher)
                    }

                    override fun onViewDetachedFromWindow(v: View) = Unit
                })
            }

            val view = ComposeView(themedContext).apply {
                setContent {
                    if (mounted) {
                        val theme by rememberSetting(SettingsManager.THEME)
                        val includeHolidayThemes by rememberSetting(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES)
                        val hiddenApps by rememberSetting(SettingsManager.HIDDEN_APPS)
                        val searchPreviousSearches by rememberSetting(SettingsManager.SEARCH_PREVIOUS_SEARCHES)
                        val searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE)
                        val activeThemeMode = ThemeMode.resolve(theme, includeHolidayThemes)
                        val darkTheme = activeThemeMode.isDark(isSystemInDarkTheme())
                        val active = pageActive
                        val historyAllowed = searchPreviousSearches && !NetworkPolicy.isTorEngine(searchEngine)
                        val recentSearches by produceState(emptyList<String>(), active, historyAllowed) {
                            if (!historyAllowed) {
                                value = emptyList()
                                return@produceState
                            }
                            if (!active) return@produceState
                            val testFlow = service.recentSearchesProviderForTest?.invoke()
                            if (testFlow != null) {
                                lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                                    testFlow.collect { value = it.distinct() }
                                }
                                return@produceState
                            }
                            if (!service.isUserUnlocked()) return@produceState
                            val dao = withContext(Dispatchers.IO) { service.resolveHistoryDao() } ?: return@produceState
                            lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
                                dao.getSearchHistoryFlow()
                                    .flowOn(Dispatchers.IO)
                                    .collect { list -> value = list.map { it.query }.distinct() }
                            }
                        }

                        com.pixel.intelligentsearch.core.ui.ProvideFoldablePosture {
                            CompositionLocalProvider(
                                LocalOnBackPressedDispatcherOwner provides backOwner,
                                LocalActivityResultRegistryOwner provides resultRegistryOwner,
                                LocalTodaySources provides sources,
                                LocalOverlayGestureLock provides gestureLock,
                                LocalOverlayModalHost provides modalHost
                            ) {
                            IntelligentSearchTheme(darkTheme = darkTheme, themeMode = activeThemeMode) {
                                Surface(
                                    modifier = Modifier.fillMaxSize(),
                                    color = MaterialTheme.colorScheme.surface
                                ) {
                                    Box(Modifier.fillMaxSize()) {
                                        val modalOpen = modalHost.entries.isNotEmpty()
                                        Box(
                                            Modifier
                                                .fillMaxSize()
                                                .then(
                                                    if (modalOpen) Modifier.clearAndSetSemantics { } else Modifier
                                                )
                                                .focusProperties { onEnter = { if (modalOpen) cancelFocusChange() } }
                                                .focusGroup()
                                        ) {
                                            SharedLoops(active = active) {
                                                TodayPage(
                                                    active = active,
                                                    hiddenApps = hiddenApps,
                                                    recentSearches = recentSearches,
                                                    onBack = { closeOverlay(animated = true) },
                                                    onSearch = { query ->
                                                        val searchIntent = com.pixel.intelligentsearch.core.security.InternalLaunchToken.stamp(
                                                            Intent(service, SearchActivity::class.java).apply {
                                                                action = Intent.ACTION_SEARCH
                                                                if (query.isNotBlank()) {
                                                                    putExtra(SearchManager.QUERY, query)
                                                                    putExtra(com.pixel.intelligentsearch.MainActivity.EXTRA_CONFIRMED_QUERY, true)
                                                                }
                                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                                            }
                                                        )
                                                        runCatching { service.startActivity(searchIntent) }
                                                            .onSuccess { closeOverlay(animated = false) }
                                                    },
                                                    onOpenSettings = {
                                                        val settingsIntent = com.pixel.intelligentsearch.core.security.InternalLaunchToken.stamp(
                                                            Intent(service, SettingsActivity::class.java).apply {
                                                                putExtra("extra_screen", "search_behavior")
                                                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                                                            }
                                                        )
                                                        runCatching { service.startActivity(settingsIntent) }
                                                            .onSuccess { closeOverlay(animated = false) }
                                                    },
                                                    weatherCache = weatherCache,
                                                    immediateEntrance = true,
                                                    onEditingChanged = { editing -> gestureLock.editing = editing }
                                                )
                                            }
                                        }
                                        OverlayModalHost(modalHost)
                                    }
                                }
                            }
                            }
                        }
                    }
                }
            }
            composeView = view
            container.setContentView(view)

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
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    container.findOnBackInvokedDispatcher()?.let(backDispatcher::setOnBackInvokedDispatcher)
                }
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

        fun detach(preserveResources: Boolean) {
            cancelIdleUnmount()
            cancelAnimator()
            setMotionPacing(false)
            if (callback != null) {
                callback.unlinkToDeath(deathRecipient)
            } else {
                runCatching { token.unlinkToDeath(deathRecipient, 0) }
            }
            val wasMounted = mounted
            if (countedVisible) {
                countedVisible = false
                com.pixel.intelligentsearch.App.onDiscoverOverlayVisibilityChanged(false)
            }
            scrolling = false
            pageActive = false
            closeOverlayBackCallback.isEnabled = false
            gestureLock.exitEdit()
            modalHost.clear()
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
            if (!preserveResources) {
                if (!com.pixel.intelligentsearch.App.hasVisibleUi) {
                    com.pixel.intelligentsearch.core.performance.ADPFThermalManager.getInstanceIfCreated()?.onAppBackground()
                }
                if (wasMounted && com.pixel.intelligentsearch.App.activeOverlayCount == 0) {
                    com.pixel.intelligentsearch.feature.search.today.cards.site.clearSiteCardBitmaps()
                    com.pixel.intelligentsearch.feature.search.today.cards.widget.clearWidgetChoicesCache()
                    clearWidgetPreviewCache()
                }
            }
        }

        private fun isDeviceLocked(): Boolean = service.isKeyguardLocked()

        fun setActivityResumed(resumed: Boolean) {
            launcherResumed = resumed
            if (!resumed) {
                scrolling = false
                cancelAnimator()
                if (progress > 0f && progress < 1f) {
                    applyProgress(0f, notifyLauncher = true)
                }
                setMotionPacing(false)
            }
            syncLifecycle()
        }

        /** Pre-warms Compose composition before frame 1 of the swipe so the user never slides in a blank page. */
        private fun prewarmComposition() {
            if (!attached) return
            cancelIdleUnmount()
            if (!mounted) {
                mounted = true
            }
            lifecycleOwner.setActive(true)
            val cv = composeView
            if (cv != null && cv.isAttachedToWindow && !cv.hasComposition) {
                cv.createComposition()
            }
        }

        fun restoreProgress(restored: Float) {
            if (!attached) return
            prewarmComposition()
            applyProgress(restored, notifyLauncher = true)
        }

        private var scrollLocked = false

        fun startScroll() {
            scrollLocked = isDeviceLocked()
            if (scrollLocked) return
            mainHandler.removeCallbacks(scrollPacingReleaseRunnable)
            cancelAnimator()
            scrolling = true
            lastScrollProgress = progress
            lastScrollTimeNanos = System.nanoTime()
            launcherScrollVelocityPxPerSec = 0f
            setMotionPacing(true)
            updateInteractive(false)
            root?.visibility = View.VISIBLE
            prewarmComposition()
            syncLifecycle()
        }

        fun onScroll(rawProgress: Float) {
            if (!rawProgress.isFinite()) return
            if (if (scrolling) scrollLocked else isDeviceLocked()) return
            if (!scrolling && animator != null) cancelAnimator()
            val clamped = rawProgress.coerceIn(0f, 1f)
            val now = System.nanoTime()
            if (lastScrollTimeNanos == 0L) {
                lastScrollProgress = clamped
                lastScrollTimeNanos = now
            } else {
                val dtSec = (now - lastScrollTimeNanos) / 1_000_000_000f
                when {
                    dtSec >= 0.25f -> {
                        // Long pause between scroll events: drop stale fling impulse.
                        launcherScrollVelocityPxPerSec = 0f
                        lastScrollProgress = clamped
                        lastScrollTimeNanos = now
                    }
                    dtSec > 0.001f -> {
                        val widthPx = containerWidthPx()
                        val instantVelocity = ((clamped - lastScrollProgress) * widthPx) / dtSec
                        launcherScrollVelocityPxPerSec = launcherScrollVelocityPxPerSec * 0.4f + instantVelocity * 0.6f
                        lastScrollProgress = clamped
                        lastScrollTimeNanos = now
                    }
                }
            }
            mainHandler.removeCallbacks(scrollPacingReleaseRunnable)
            if (!scrolling && (clamped <= 0.001f || clamped >= OPEN_THRESHOLD)) {
                applyProgress(clamped, notifyLauncher = false)
                setMotionPacing(false)
            } else {
                setMotionPacing(true)
                applyProgress(clamped, notifyLauncher = false)
                if (!scrolling) {
                    mainHandler.postDelayed(scrollPacingReleaseRunnable, 200L)
                }
            }
        }

        fun endScroll() {
            scrolling = false
            scrollLocked = false
            val staleVelocity = lastScrollTimeNanos != 0L && (System.nanoTime() - lastScrollTimeNanos) > 120_000_000L
            val releaseVelocity = if (staleVelocity) 0f else launcherScrollVelocityPxPerSec
            val target = if (isDeviceLocked()) {
                0f
            } else {
                OverlaySpring.settleTarget(progress, releaseVelocity, SETTLE_THRESHOLD)
            }
            animateTo(target, animated = animationsEnabled(), initialVelocityPxPerSec = releaseVelocity)
            launcherScrollVelocityPxPerSec = 0f
        }

        fun openOverlay(animated: Boolean) {
            if (isDeviceLocked()) return
            prewarmComposition()
            animateTo(1f, animated = animated && animationsEnabled())
        }

        fun closeOverlay(animated: Boolean) {
            animateTo(0f, animated = animated && animationsEnabled())
        }

        private fun settleFromSwipe(currentP: Float, velocityX: Float) {
            val target = OverlaySpring.settleTarget(currentP, velocityX, SETTLE_THRESHOLD)
            animateTo(target, animated = animationsEnabled(), initialVelocityPxPerSec = velocityX)
        }

        private fun containerWidthPx(): Float {
            val container = root
            return (container?.width?.takeIf { it > 0 }
                ?: themedContext.resources.displayMetrics.widthPixels.coerceAtLeast(1)).toFloat()
        }

        private fun animateTo(target: Float, animated: Boolean, initialVelocityPxPerSec: Float = 0f) {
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
            val widthPx = containerWidthPx()
            val initialVelocityPerSec = (initialVelocityPxPerSec / widthPx).coerceIn(-12f, 12f)
            val durationNanos = OverlaySpring.durationNanos(start, target, initialVelocityPerSec)
            var cancelled = false
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = (durationNanos / 1_000_000L).coerceAtLeast(1L)
                interpolator = LinearInterpolator()
                addUpdateListener { anim ->
                    val elapsedNanos = (anim.animatedFraction * durationNanos).toLong()
                    val sampled = OverlaySpring.sample(elapsedNanos, start, target, initialVelocityPerSec)
                    applyProgress(sampled, notifyLauncher = true)
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationCancel(animation: Animator) {
                        cancelled = true
                    }

                    override fun onAnimationEnd(animation: Animator) {
                        if (animator === animation) {
                            animator = null
                            if (!cancelled) applyProgress(target, notifyLauncher = true)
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
            if (moving) {
                if (motionPacingHandle != null) return
                val container = root ?: return
                motionPacingHandle = WindowFramePacing.acquireDynamicLtpoPacing(container)
            } else {
                mainHandler.removeCallbacks(scrollPacingReleaseRunnable)
                motionPacingHandle?.release()
                motionPacingHandle = null
            }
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
            if (!attached || !raw.isFinite()) return
            val clamped = raw.coerceIn(0f, 1f)
            progress = clamped
            val container = root ?: return
            val widthPx = containerWidthPx()
            val isRtl = themedContext.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
            container.applySlideVisuals(clamped, widthPx, isRtl)
            container.visibility = if (clamped <= 0.001f) View.INVISIBLE else View.VISIBLE
            updateInteractive(clamped >= OPEN_THRESHOLD)
            syncLifecycle()
            if (notifyLauncher) {
                callback?.overlayScrollChanged(clamped)
            }
        }

        private fun updateInteractive(wantInteractive: Boolean) {
            closeOverlayBackCallback.isEnabled = wantInteractive
            if (!wantInteractive) {
                modalHost.dismissAll()
                gestureLock.exitEdit()
            }
            if (interactive == wantInteractive) return
            interactive = wantInteractive
            val container = root ?: return
            val lp = layoutParams ?: return
            lp.flags = if (wantInteractive) FLAGS_OPEN else FLAGS_CLOSED
            runCatching { windowManager?.updateViewLayout(container, lp) }
        }

        private fun syncLifecycle() {
            val active = attached && launcherResumed && (progress > 0.01f || scrolling)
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
                // Exit Edit Mode and dismiss modals synchronously before pausing WindowRecomposer,
                // because pausing the clock prevents Compose's LaunchedEffect(active) from running.
                modalHost.dismissAll()
                gestureLock.exitEdit()
                lifecycleOwner.setActive(false)
                if (attached && mounted && progress <= 0.001f) {
                    scheduleIdleUnmount()
                }
            }
        }

        private fun animationsEnabled(): Boolean {
            if (isRobolectricTest) {
                return runCatching {
                    Settings.Global.getFloat(service.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) > 0f
                }.getOrDefault(true)
            }
            return ValueAnimator.areAnimatorsEnabled()
        }
    }

    /**
     * Root sub-window container: hosts a translucent backdrop scrim, sliding content surface with trailing edge
     * shadow, respects Edit Mode / scrubber / horizontal-child scroll locks before intercepting swipe-back, subtracts
     * `touchSlop` cleanly on drag start (zero snap jump), and routes Back presses through [OnBackPressedDispatcher].
     */
    @SuppressLint("ViewConstructor")
    internal class OverlayContainer(
        context: Context,
        private val isOpen: () -> Boolean,
        private val isSwipeBackBlocked: (rawX: Float, rawY: Float, isRtl: Boolean) -> Boolean,
        private val onBackPressed: () -> Unit,
        private val onDragProgress: (Float) -> Unit,
        private val onDragEnd: (Float, Float) -> Unit
    ) : FrameLayout(context) {

        private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        private val shadowWidthPx = (EDGE_SHADOW_DP * context.resources.displayMetrics.density).roundToInt().coerceAtLeast(1)
        private var downX = 0f
        private var downY = 0f
        private var downLocalX = 0f
        private var downLocalY = 0f
        private var dragStartX = 0f
        private var draggingBack = false
        private var lastProgress = 1f
        private var velocityTracker: VelocityTracker? = null

        internal val scrimView: View = View(context).apply {
            setBackgroundColor(0xFF000000.toInt())
            alpha = 0f
        }

        internal val contentHost: FrameLayout = FrameLayout(context)

        internal val edgeShadowView: View = View(context).apply {
            alpha = 0f
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(0x38000000, 0x12000000, 0x00000000)
            )
        }

        init {
            addView(scrimView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(contentHost, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(edgeShadowView, LayoutParams(shadowWidthPx, LayoutParams.MATCH_PARENT))
        }

        fun setContentView(child: View) {
            contentHost.removeAllViews()
            contentHost.addView(
                child,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
            )
        }

        fun applySlideVisuals(clamped: Float, widthPx: Float, isRtl: Boolean) {
            val offset = (1f - clamped) * widthPx
            contentHost.translationX = if (isRtl) offset else -offset
            scrimView.alpha = clamped * MAX_SCRIM_ALPHA
            val shadowAlpha = if (clamped <= 0.001f || clamped >= 0.999f) 0f else sin(clamped * PI).toFloat()
            edgeShadowView.alpha = shadowAlpha
            edgeShadowView.scaleX = if (isRtl) -1f else 1f
            edgeShadowView.translationX = if (isRtl) offset - shadowWidthPx else widthPx - offset
        }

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
                    downLocalX = ev.x
                    downLocalY = ev.y
                    dragStartX = downX
                    draggingBack = false
                    lastProgress = 1f
                    velocityTracker?.recycle()
                    velocityTracker = VelocityTracker.obtain().apply { addMovement(ev) }
                }
                MotionEvent.ACTION_MOVE -> {
                    if (ev.pointerCount > 1) return false
                    velocityTracker?.addMovement(ev)
                    val dx = ev.rawX - downX
                    val dy = ev.rawY - downY
                    val movingTowardHome = if (isRtl) dx > touchSlop else dx < -touchSlop
                    if (movingTowardHome && abs(dx) > abs(dy) * 1.35f) {
                        if (isSwipeBackBlocked(downLocalX, downLocalY, isRtl)) return false
                        val scrollDirection = if (isRtl) -1 else 1
                        if (canDescendantScrollHorizontally(contentHost, scrollDirection, ev.x.roundToInt(), ev.y.roundToInt())) {
                            return false
                        }
                        // Anchor drag origin after touchSlop so progress starts seamlessly at 1.0f with zero snap jump.
                        dragStartX = ev.rawX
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
                    val dx = ev.rawX - dragStartX
                    val closeDelta = (if (isRtl) dx else -dx).coerceAtLeast(0f)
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

        override fun onDetachedFromWindow() {
            velocityTracker?.recycle()
            velocityTracker = null
            draggingBack = false
            super.onDetachedFromWindow()
        }

        private fun canDescendantScrollHorizontally(view: View, direction: Int, x: Int, y: Int): Boolean {
            if (view is ViewGroup) {
                val scrollX = view.scrollX
                val scrollY = view.scrollY
                for (i in view.childCount - 1 downTo 0) {
                    val child = view.getChildAt(i)
                    if (child.visibility != View.VISIBLE) continue
                    val childX = x + scrollX - child.left
                    val childY = y + scrollY - child.top
                    if (childX in 0 until child.width && childY in 0 until child.height) {
                        if (canDescendantScrollHorizontally(child, direction, childX, childY)) {
                            return true
                        }
                    }
                }
            }
            return view !== contentHost && view.canScrollHorizontally(direction)
        }
    }

    internal data class PendingOverlayLeaveBy(
        val eventTitle: String,
        val detail: String,
        val progressPermille: Int,
        val eventStartMs: Long,
        val accentArgb: Int
    )

    companion object {
        private const val TAG = "DiscoverOverlayService"
        private const val INVALID_UID = -1

        const val ACTION_WINDOW_OVERLAY = "com.android.launcher3.WINDOW_OVERLAY"

        /**
         * Structured handoff extras attached to the [DiscoverActivity] intent when the `-1` overlay delegates an
         * Activity-only action (runtime permission prompt, widget bind prompt, or widget configuration screen).
         */
        const val EXTRA_PENDING_ACTION = "com.pixel.intelligentsearch.extra.PENDING_OVERLAY_ACTION"
        const val ACTION_PENDING_PERMISSION = "permission"
        const val ACTION_PENDING_ADD_WIDGET = "add_widget"
        const val ACTION_PENDING_CONFIGURE_WIDGET = "configure_widget"
        const val EXTRA_PENDING_PERMISSIONS = "com.pixel.intelligentsearch.extra.PENDING_PERMISSIONS"
        const val EXTRA_PENDING_WIDGET_ID = "com.pixel.intelligentsearch.extra.PENDING_WIDGET_ID"
        const val EXTRA_PENDING_WIDGET_PROVIDER = "com.pixel.intelligentsearch.extra.PENDING_WIDGET_PROVIDER"
        const val EXTRA_PENDING_WIDGET_CONFIGURE = "com.pixel.intelligentsearch.extra.PENDING_WIDGET_CONFIGURE"
        const val EXTRA_PENDING_REPLACE_CARD_ID = "com.pixel.intelligentsearch.extra.PENDING_REPLACE_CARD_ID"
        const val EXTRA_PENDING_FORCE_CONFIGURE = "com.pixel.intelligentsearch.extra.PENDING_FORCE_CONFIGURE"
        const val EXTRA_PENDING_NOTIF_ORIGIN = "com.pixel.intelligentsearch.extra.PENDING_NOTIF_ORIGIN"
        const val EXTRA_PENDING_LEAVE_TITLE = "com.pixel.intelligentsearch.extra.PENDING_LEAVE_TITLE"
        const val EXTRA_PENDING_LEAVE_DETAIL = "com.pixel.intelligentsearch.extra.PENDING_LEAVE_DETAIL"
        const val EXTRA_PENDING_LEAVE_PROGRESS = "com.pixel.intelligentsearch.extra.PENDING_LEAVE_PROGRESS"
        const val EXTRA_PENDING_LEAVE_START_MS = "com.pixel.intelligentsearch.extra.PENDING_LEAVE_START_MS"
        const val EXTRA_PENDING_LEAVE_ACCENT = "com.pixel.intelligentsearch.extra.PENDING_LEAVE_ACCENT"
        const val NOTIF_ORIGIN_FOCUS = "focus"
        const val NOTIF_ORIGIN_DAY_ARC = "day_arc"

        @Volatile
        internal var pendingOverlayNotifOrigin: String? = null

        @Volatile
        internal var pendingOverlayLeaveBy: PendingOverlayLeaveBy? = null

        internal const val INTERFACE_OVERLAY = "com.google.android.libraries.launcherclient.ILauncherOverlay"
        private const val INTERFACE_CALLBACK = "com.google.android.libraries.launcherclient.ILauncherOverlayCallback"

        internal const val TX_START_SCROLL = IBinder.FIRST_CALL_TRANSACTION + 0
        internal const val TX_ON_SCROLL = IBinder.FIRST_CALL_TRANSACTION + 1
        internal const val TX_END_SCROLL = IBinder.FIRST_CALL_TRANSACTION + 2
        internal const val TX_WINDOW_ATTACHED = IBinder.FIRST_CALL_TRANSACTION + 3
        internal const val TX_WINDOW_DETACHED = IBinder.FIRST_CALL_TRANSACTION + 4
        internal const val TX_CLOSE_OVERLAY = IBinder.FIRST_CALL_TRANSACTION + 5
        internal const val TX_ON_PAUSE = IBinder.FIRST_CALL_TRANSACTION + 6
        internal const val TX_ON_RESUME = IBinder.FIRST_CALL_TRANSACTION + 7
        internal const val TX_OPEN_OVERLAY = IBinder.FIRST_CALL_TRANSACTION + 8
        internal const val TX_REQUEST_VOICE_DETECTION = IBinder.FIRST_CALL_TRANSACTION + 9
        internal const val TX_GET_VOICE_SEARCH_LANGUAGE = IBinder.FIRST_CALL_TRANSACTION + 10
        internal const val TX_IS_VOICE_DETECTION_RUNNING = IBinder.FIRST_CALL_TRANSACTION + 11
        internal const val TX_HAS_OVERLAY_CONTENT = IBinder.FIRST_CALL_TRANSACTION + 12
        internal const val TX_WINDOW_ATTACHED_2 = IBinder.FIRST_CALL_TRANSACTION + 13
        internal const val TX_UNUSED_METHOD = IBinder.FIRST_CALL_TRANSACTION + 14
        internal const val TX_SET_ACTIVITY_STATE = IBinder.FIRST_CALL_TRANSACTION + 15
        internal const val TX_START_SEARCH = IBinder.FIRST_CALL_TRANSACTION + 16

        private const val CB_OVERLAY_SCROLL_CHANGED = IBinder.FIRST_CALL_TRANSACTION + 0
        private const val CB_OVERLAY_STATUS_CHANGED = IBinder.FIRST_CALL_TRANSACTION + 1

        internal const val BUNDLE_LAYOUT_PARAMS = "layout_params"
        internal const val BUNDLE_CONFIGURATION = "configuration"
        internal const val BUNDLE_CLIENT_OPTIONS = "client_options"

        private const val STATUS_OVERLAY_ATTACHED = 1
        private const val ACTIVITY_STATE_RESUMED = 2

        private const val OPEN_THRESHOLD = 0.995f
        private const val SETTLE_THRESHOLD = 0.35f
        private const val IDLE_UNMOUNT_DELAY_MS = 12_000L
        private const val CONFIG_CHANGE_RESTORE_MS = 3_000L
        private const val MAX_SCRIM_ALPHA = 0.42f
        private const val EDGE_SHADOW_DP = 16f

        private const val FLAGS_CLOSED =
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS

        private const val FLAGS_OPEN =
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS

        /**
         * Builds the [DiscoverActivity] handoff intent carrying structured pending-action extras derived from
         * [contract] and [input] so permissions and widget add/configure flows resume seamlessly in an Activity host.
         */
        internal fun buildOverlayHandoffIntent(
            context: Context,
            @Suppress("UNUSED_PARAMETER") contract: ActivityResultContract<*, *>?,
            input: Any?
        ): Intent = com.pixel.intelligentsearch.core.security.InternalLaunchToken.stamp(
            Intent(context, DiscoverActivity::class.java).apply {
                action = DiscoverActivity.ACTION_OPEN_DISCOVER
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                when (input) {
                    is Intent -> when (input.action) {
                        AppWidgetManager.ACTION_APPWIDGET_BIND -> {
                            putExtra(EXTRA_PENDING_ACTION, ACTION_PENDING_ADD_WIDGET)
                            val widgetId = input.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
                            if (widgetId != 0) putExtra(EXTRA_PENDING_WIDGET_ID, widgetId)
                            input.getStringExtra(EXTRA_PENDING_REPLACE_CARD_ID)?.takeIf { it.isNotBlank() }?.let {
                                putExtra(EXTRA_PENDING_REPLACE_CARD_ID, it)
                            }
                            if (input.getBooleanExtra(EXTRA_PENDING_FORCE_CONFIGURE, false)) {
                                putExtra(EXTRA_PENDING_FORCE_CONFIGURE, true)
                            }
                            val provider = input.getParcelableExtraCompat(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, ComponentName::class.java)
                            provider?.flattenToString()?.let { putExtra(EXTRA_PENDING_WIDGET_PROVIDER, it) }
                        }
                        AppWidgetManager.ACTION_APPWIDGET_CONFIGURE -> {
                            putExtra(EXTRA_PENDING_ACTION, ACTION_PENDING_CONFIGURE_WIDGET)
                            val widgetId = input.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 0)
                            if (widgetId != 0) putExtra(EXTRA_PENDING_WIDGET_ID, widgetId)
                            input.getStringExtra(EXTRA_PENDING_REPLACE_CARD_ID)?.takeIf { it.isNotBlank() }?.let {
                                putExtra(EXTRA_PENDING_REPLACE_CARD_ID, it)
                            }
                            if (input.getBooleanExtra(EXTRA_PENDING_FORCE_CONFIGURE, false)) {
                                putExtra(EXTRA_PENDING_FORCE_CONFIGURE, true)
                            }
                            input.component?.flattenToString()?.let { putExtra(EXTRA_PENDING_WIDGET_CONFIGURE, it) }
                        }
                    }
                    is String -> {
                        putExtra(EXTRA_PENDING_ACTION, ACTION_PENDING_PERMISSION)
                        putExtra(EXTRA_PENDING_PERMISSIONS, arrayOf(input))
                        if (input == android.Manifest.permission.POST_NOTIFICATIONS) {
                            attachPendingNotifOrigin(this)
                        }
                    }
                    is Array<*> -> {
                        val perms = input.filterIsInstance<String>().toTypedArray()
                        if (perms.isNotEmpty()) {
                            putExtra(EXTRA_PENDING_ACTION, ACTION_PENDING_PERMISSION)
                            putExtra(EXTRA_PENDING_PERMISSIONS, perms)
                            if (android.Manifest.permission.POST_NOTIFICATIONS in perms) {
                                attachPendingNotifOrigin(this)
                            }
                        }
                    }
                }
            }
        )

        private fun attachPendingNotifOrigin(intent: Intent) {
            val origin = pendingOverlayNotifOrigin
            val leaveBy = pendingOverlayLeaveBy
            pendingOverlayNotifOrigin = null
            pendingOverlayLeaveBy = null
            if (origin != null) intent.putExtra(EXTRA_PENDING_NOTIF_ORIGIN, origin)
            if (origin == NOTIF_ORIGIN_DAY_ARC && leaveBy != null) {
                intent.putExtra(EXTRA_PENDING_LEAVE_TITLE, leaveBy.eventTitle)
                intent.putExtra(EXTRA_PENDING_LEAVE_DETAIL, leaveBy.detail)
                intent.putExtra(EXTRA_PENDING_LEAVE_PROGRESS, leaveBy.progressPermille)
                intent.putExtra(EXTRA_PENDING_LEAVE_START_MS, leaveBy.eventStartMs)
                intent.putExtra(EXTRA_PENDING_LEAVE_ACCENT, leaveBy.accentArgb)
            }
        }

        private fun <T> Bundle.getParcelableCompat(key: String, clazz: Class<T>): T? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                getParcelable(key, clazz)
            } else {
                @Suppress("DEPRECATION")
                getParcelable(key)
            }

        private fun <T> Intent.getParcelableExtraCompat(key: String, clazz: Class<T>): T? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                getParcelableExtra(key, clazz)
            } else {
                @Suppress("DEPRECATION")
                getParcelableExtra(key)
            }
    }
}
