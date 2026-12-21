package com.pixel.intelligentsearch.core.performance

import com.pixel.intelligentsearch.di.appEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Singleton
import javax.inject.Inject
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PerformanceHintManager
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.lang.ref.WeakReference
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

/**
 * One frame's work split between CPU and GPU for the performance hint session, or null when a figure is missing
 * (zero): the session rejects a split without a start time with an exception, and a frame without GPU time is
 * better reported as a plain total.
 */
@androidx.annotation.RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
internal fun frameWorkDuration(
    startNanos: Long,
    totalNanos: Long,
    gpuNanos: Long,
    cpuNanos: Long = (totalNanos - gpuNanos).coerceAtLeast(0L),
    reuse: android.os.WorkDuration? = null
): android.os.WorkDuration? {
    if (startNanos <= 0L || totalNanos <= 0L || gpuNanos <= 0L) return null
    return (reuse ?: android.os.WorkDuration()).apply {
        workPeriodStartTimestampNanos = startNanos
        actualTotalDurationNanos = totalNanos
        actualCpuDurationNanos = cpuNanos.coerceAtLeast(0L)
        actualGpuDurationNanos = gpuNanos
    }
}

/** Holds a single reusable [android.os.WorkDuration] instance (API 35+) to eliminate per-frame allocations. */
@androidx.annotation.RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
private class ReusableWorkDurationReporter {
    private var workDuration: android.os.WorkDuration? = null

    fun report(
        session: PerformanceHintManager.Session,
        startNanos: Long,
        totalNanos: Long,
        gpuNanos: Long,
        cpuNanos: Long
    ): Boolean {
        val work = frameWorkDuration(
            startNanos = startNanos,
            totalNanos = totalNanos,
            gpuNanos = gpuNanos,
            cpuNanos = cpuNanos,
            reuse = workDuration
        ) ?: return false
        workDuration = work
        session.reportActualWorkDuration(work)
        return true
    }
}

/**
 * Thermal state and frame-time hints (Android Dynamic Performance Framework).
 *
 * - Publishes a [ThermalThrottleLevel] from the thermal status listener and, while the overlay is visible,
 *   thermal headroom polling. Battery saver counts as at least [ThermalThrottleLevel.SEVERE]. Screens read it
 *   to drop blur and animated backgrounds.
 * - Keeps a [PerformanceHintManager.Session] for the main and render threads, reporting each frame's real
 *   duration against that frame's deadline (which follows the display's current refresh rate), so the CPU
 *   governor clocks for the panel actually in use. Under heat the target is relaxed to 90 or 60 fps.
 *
 * Engineered by NG Designs.
 */
@Singleton
class ADPFThermalManager @Inject constructor(@param:ApplicationContext private val context: Context) {

    enum class ThermalThrottleLevel {
        NORMAL,   // Full effects, frame target = display deadline
        LIGHT,    // Blur capped at 24 px
        MODERATE, // Blur capped at 12 px, frame target no faster than 90 fps
        SEVERE,   // No blur or animated backgrounds, frame target no faster than 60 fps
        CRITICAL  // As SEVERE
    }

    private val powerManager: PowerManager? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        context.getSystemService(Context.POWER_SERVICE) as? PowerManager
    }
    private val performanceHintManager: PerformanceHintManager? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        context.getSystemService(PerformanceHintManager::class.java)
    }

    private val _thermalThrottleLevel = MutableStateFlow(ThermalThrottleLevel.NORMAL)
    val thermalThrottleLevel: StateFlow<ThermalThrottleLevel> = _thermalThrottleLevel.asStateFlow()

    // Guarded by `sessionLock` so rebuildHintSession never closes a session while reportFrameMetrics uses it.
    private val sessionLock = Any()
    private var hintSession: PerformanceHintManager.Session? = null
    // Guarded by `sessionLock`: lazily initialized on API 35+ so API 31-34 never loads android.os.WorkDuration.
    private val workDurationReporter: Any? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) ReusableWorkDurationReporter() else null
    @Volatile
    private var targetDurationNanos = FRAME_60_FPS_NANOS
    /** Slowest-allowed frame target under heat: frames are never asked to be faster than this. 0 = no limit. */
    @Volatile
    private var thermalMinDurationNanos = 0L
    @Volatile
    private var renderThreadTid: Int = -1
    private val renderThreadLookupPending = AtomicBoolean(false)
    private var renderThreadLookupAttempts = 0
    @Volatile
    private var renderThreadSearchExhausted = false
    @Volatile
    private var nextRenderThreadLookupMs = 0L

    private class PendingMonitorTask(val runnable: Runnable, val delayMs: Long)

    // Dedicated background handler shared with FrameMetricsMonitor for thermal polling, frame metrics, and hint-session work.
    // Started asynchronously in init after fields are ready so constructing ADPFThermalManager never blocks Main on
    // HandlerThread.looper or synchronous Binder IPCs.
    private val monitorLock = Any()
    private val isShutdown = AtomicBoolean(false)
    @Volatile
    private var _monitorHandler: Handler? = null
    private var pendingMonitorTasks: ArrayList<PendingMonitorTask>? = null
    private val monitorThread = object : HandlerThread("ADPF-Thermal-Monitor") {
        override fun onLooperPrepared() {
            if (isShutdown.get()) {
                synchronized(monitorLock) {
                    pendingMonitorTasks?.clear()
                    pendingMonitorTasks = null
                }
                quitSafely()
                return
            }
            val preparedLooper = android.os.Looper.myLooper()
            if (preparedLooper == null) {
                quitSafely()
                return
            }
            val prepared = Handler(preparedLooper)
            val stopped = synchronized(monitorLock) {
                if (isShutdown.get()) {
                    pendingMonitorTasks?.clear()
                    pendingMonitorTasks = null
                    true
                } else {
                    _monitorHandler = prepared
                    val pending = pendingMonitorTasks
                    if (pending != null) {
                        pendingMonitorTasks = null
                        for (i in pending.indices) {
                            val task = pending[i]
                            if (task.delayMs > 0L) {
                                prepared.postDelayed(task.runnable, task.delayMs)
                            } else {
                                prepared.post(task.runnable)
                            }
                        }
                    }
                    false
                }
            }
            if (stopped) {
                quitSafely()
                return
            }
            if (isForeground.get() && !isShutdown.get()) {
                registerThermalListeners()
                try {
                    powerManager?.currentThermalStatus?.let(::evaluateThermalState)
                } catch (_: Throwable) {}
                // Applies the battery-saver floor straight away instead of waiting for the first thermal event.
                applyThermalMitigations()
                rebuildHintSession()
            }
        }
    }.apply {
        isDaemon = true
    }

    internal val monitorHandler: Handler
        get() = _monitorHandler ?: synchronized(monitorLock) {
            _monitorHandler ?: Handler(monitorThread.looper).also { _monitorHandler = it }
        }

    private fun postToMonitor(task: Runnable) {
        if (isShutdown.get()) return
        _monitorHandler?.let {
            it.post(task)
            return
        }
        val ready = synchronized(monitorLock) {
            if (isShutdown.get()) return
            val existing = _monitorHandler
            if (existing != null) {
                existing
            } else {
                val queue = pendingMonitorTasks ?: ArrayList<PendingMonitorTask>(4).also { pendingMonitorTasks = it }
                queue.add(PendingMonitorTask(task, 0L))
                null
            }
        }
        ready?.post(task)
    }

    private fun postDelayedToMonitor(task: Runnable, delayMs: Long) {
        if (isShutdown.get()) return
        _monitorHandler?.let {
            it.postDelayed(task, delayMs)
            return
        }
        val ready = synchronized(monitorLock) {
            if (isShutdown.get()) return
            val existing = _monitorHandler
            if (existing != null) {
                existing
            } else {
                val queue = pendingMonitorTasks ?: ArrayList<PendingMonitorTask>(4).also { pendingMonitorTasks = it }
                queue.add(PendingMonitorTask(task, delayMs))
                null
            }
        }
        ready?.postDelayed(task, delayMs)
    }

    private fun removeMonitorCallbacks(task: Runnable) {
        _monitorHandler?.let {
            it.removeCallbacks(task)
            return
        }
        val ready = synchronized(monitorLock) {
            val existing = _monitorHandler
            if (existing != null) {
                existing
            } else {
                pendingMonitorTasks?.removeAll { it.runnable === task }
                null
            }
        }
        ready?.removeCallbacks(task)
    }

    /**
     * Runs [callback] on [mainHandler] once [monitorHandler] is prepared, without blocking Main on
     * [HandlerThread.getLooper] during post-first-frame attachment.
     */
    internal fun whenMonitorReady(mainHandler: Handler, callback: () -> Unit) {
        if (isShutdown.get()) return
        if (_monitorHandler != null) {
            callback()
            return
        }
        postToMonitor(Runnable { mainHandler.post(callback) })
    }

    // Guarded by `lifecycleLock` so foreground/background transitions never double-register or race teardown.
    private val lifecycleLock = Any()
    private var thermalListenerRegistered = false
    private var powerSaveReceiverRegistered = false
    private val isForeground = AtomicBoolean(true)

    // Track PowerManager thermal status and headroom separately so headroom == 0.0f never clobbers a hot status.
    @Volatile
    private var statusLevel = ThermalThrottleLevel.NORMAL
    @Volatile
    private var headroomLevel = ThermalThrottleLevel.NORMAL

    private val renderThreadLookupRunnable = Runnable {
        renderThreadLookupPending.set(false)
        if (!isForeground.get() || isShutdown.get()) return@Runnable
        ensureRenderThreadRegistered()
    }

    private val headroomPoll = object : Runnable {
        override fun run() {
            if (!isForeground.get() || isShutdown.get()) return
            if (renderThreadTid == -1 && !renderThreadSearchExhausted) ensureRenderThreadRegistered()
            updateThermalHeadroom()
            if (isForeground.get() && !isShutdown.get()) {
                postDelayedToMonitor(this, HEADROOM_POLL_INTERVAL_MS)
            }
        }
    }

    private val monitorExecutor = java.util.concurrent.Executor { task -> postToMonitor(task) }

    private val applyMitigationsRunnable = Runnable {
        if (isForeground.get() && !isShutdown.get()) {
            applyThermalMitigations()
        }
    }

    private val thermalStatusListener = PowerManager.OnThermalStatusChangedListener { status ->
        if (!isForeground.get() || isShutdown.get()) return@OnThermalStatusChangedListener
        evaluateThermalState(status)
    }

    private val powerSaveReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            postToMonitor(applyMitigationsRunnable)
        }
    }

    private val foregroundRunnable = Runnable { restoreForForeground() }
    private val backgroundRunnable = Runnable { teardownForBackground() }

    init {
        instanceRef = WeakReference(this)
        monitorThread.start()
    }

    private fun registerThermalListeners() {
        synchronized(lifecycleLock) {
            if (!isForeground.get() || isShutdown.get()) return
            if (!thermalListenerRegistered) {
                try {
                    // Deliver thermal status callbacks on the ADPF background monitor thread so IPC and sessionLock stay off Main.
                    powerManager?.addThermalStatusListener(monitorExecutor, thermalStatusListener)
                    thermalListenerRegistered = powerManager != null
                } catch (e: Throwable) {
                    Log.w(TAG, "Failed to register OnThermalStatusChangedListener: ${e.message}")
                }
            }
            if (!powerSaveReceiverRegistered) {
                try {
                    ContextCompat.registerReceiver(
                        context,
                        powerSaveReceiver,
                        IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                        ContextCompat.RECEIVER_NOT_EXPORTED
                    )
                    powerSaveReceiverRegistered = true
                } catch (_: Throwable) {}
            }
        }
    }

    private fun unregisterThermalListeners() {
        synchronized(lifecycleLock) {
            if (thermalListenerRegistered) {
                try {
                    powerManager?.removeThermalStatusListener(thermalStatusListener)
                } catch (_: Throwable) {}
                thermalListenerRegistered = false
            }
            if (powerSaveReceiverRegistered) {
                try {
                    context.unregisterReceiver(powerSaveReceiver)
                } catch (_: Throwable) {}
                powerSaveReceiverRegistered = false
            }
        }
    }

    private fun closeHintSession() {
        val oldSession = synchronized(sessionLock) {
            val prev = hintSession
            hintSession = null
            prev
        }
        try {
            oldSession?.close()
        } catch (_: Throwable) {}
    }

    /** Restores thermal/power-save listeners and the ADPF hint session when an Activity or overlay enters the foreground. */
    fun onAppForeground() {
        if (isShutdown.get()) return
        if (!isForeground.compareAndSet(false, true)) return
        removeMonitorCallbacks(backgroundRunnable)
        removeMonitorCallbacks(foregroundRunnable)
        postToMonitor(foregroundRunnable)
    }

    /**
     * Releases the native ADPF hint session and unregisters thermal/power-save listeners while no Activity or
     * Discover overlay is visible so the background process holds zero native hint sessions and receives zero wakeups.
     */
    fun onAppBackground() {
        if (!isForeground.compareAndSet(true, false)) return
        removeMonitorCallbacks(foregroundRunnable)
        removeMonitorCallbacks(backgroundRunnable)
        removeMonitorCallbacks(headroomPoll)
        removeMonitorCallbacks(renderThreadLookupRunnable)
        removeMonitorCallbacks(applyMitigationsRunnable)
        renderThreadLookupPending.set(false)
        if (!isShutdown.get()) {
            postToMonitor(backgroundRunnable)
        }
    }

    /**
     * Permanently tears down native hint sessions, system listeners, queued callbacks, and the background monitor
     * [HandlerThread]. Idempotent and safe to invoke from any thread.
     */
    fun shutdown() {
        if (!isShutdown.compareAndSet(false, true)) return
        isForeground.set(false)
        val handler = synchronized(monitorLock) {
            pendingMonitorTasks?.clear()
            pendingMonitorTasks = null
            _monitorHandler.also { _monitorHandler = null }
        }
        handler?.removeCallbacksAndMessages(null)
        renderThreadLookupPending.set(false)
        closeHintSession()
        unregisterThermalListeners()
        headroomLevel = ThermalThrottleLevel.NORMAL
        if (instanceRef?.get() === this) {
            instanceRef = null
        }
        runCatching { monitorThread.quitSafely() }
    }

    @androidx.annotation.VisibleForTesting
    internal fun isForegroundForTest(): Boolean = isForeground.get()

    @androidx.annotation.VisibleForTesting
    internal fun hasRegisteredListenersForTest(): Boolean = synchronized(lifecycleLock) {
        thermalListenerRegistered || powerSaveReceiverRegistered
    }

    @androidx.annotation.VisibleForTesting
    internal fun hasHintSessionForTest(): Boolean = synchronized(sessionLock) { hintSession != null }

    @androidx.annotation.VisibleForTesting
    internal fun awaitMonitorIdleForTest(timeoutMs: Long = 2_000L): Boolean {
        if (isShutdown.get()) return true
        val latch = java.util.concurrent.CountDownLatch(1)
        postToMonitor(Runnable { latch.countDown() })
        return latch.await(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
    }

    private fun restoreForForeground() {
        if (!isForeground.get() || isShutdown.get()) return
        registerThermalListeners()
        try {
            powerManager?.currentThermalStatus?.let(::evaluateThermalState)
        } catch (_: Throwable) {}
        applyThermalMitigations()
        val hasSession = synchronized(sessionLock) { hintSession != null }
        if (!hasSession) {
            rebuildHintSession()
        }
    }

    private fun teardownForBackground() {
        if (isForeground.get() && !isShutdown.get()) return
        removeMonitorCallbacks(headroomPoll)
        removeMonitorCallbacks(renderThreadLookupRunnable)
        removeMonitorCallbacks(applyMitigationsRunnable)
        renderThreadLookupPending.set(false)
        closeHintSession()
        unregisterThermalListeners()
        headroomLevel = ThermalThrottleLevel.NORMAL
    }

    /**
     * Polls thermal headroom while the overlay is visible. The thermal status listener keeps working
     * in the background, so polling is only needed for the finer-grained headroom signal on screen.
     */
    fun startHeadroomMonitoring() {
        if (isShutdown.get()) return
        removeMonitorCallbacks(headroomPoll)
        postToMonitor(headroomPoll)
    }

    fun stopHeadroomMonitoring() {
        removeMonitorCallbacks(headroomPoll)
    }

    private fun scheduleRenderThreadLookup() {
        if (renderThreadTid != -1 || renderThreadSearchExhausted) return
        if (!renderThreadLookupPending.compareAndSet(false, true)) return
        val delayMs = (nextRenderThreadLookupMs - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
        if (delayMs > 0L) {
            postDelayedToMonitor(renderThreadLookupRunnable, delayMs)
        } else {
            postToMonitor(renderThreadLookupRunnable)
        }
    }

    private fun ensureRenderThreadRegistered() {
        if (renderThreadTid != -1 || renderThreadSearchExhausted || performanceHintManager == null) return
        if (SystemClock.elapsedRealtime() < nextRenderThreadLookupMs) return
        if (tryFindRenderThreadTid()) {
            rebuildHintSession()
        }
    }

    /** Monitor thread only: bounded retries with exponential backoff so `/proc/self/task` is never scanned per frame. */
    private fun tryFindRenderThreadTid(): Boolean {
        if (renderThreadTid != -1 || renderThreadSearchExhausted) return false
        val found = findRenderThreadTid()
        if (found != null) {
            renderThreadTid = found
            return true
        }
        renderThreadLookupAttempts++
        if (renderThreadLookupAttempts >= MAX_RENDER_THREAD_LOOKUP_ATTEMPTS) {
            renderThreadSearchExhausted = true
        } else {
            val backoffMs = RENDER_THREAD_INITIAL_BACKOFF_MS shl (renderThreadLookupAttempts - 1)
            nextRenderThreadLookupMs = SystemClock.elapsedRealtime() + backoffMs
        }
        return false
    }

    /** (Re)creates the hint session for the main thread plus the render thread once known. Monitor thread only. */
    private fun rebuildHintSession() {
        if (!isForeground.get() || isShutdown.get()) return
        val manager = performanceHintManager ?: return
        try {
            if (renderThreadTid == -1 && !renderThreadSearchExhausted) tryFindRenderThreadTid()
            val mainTid = Process.myPid() // the main thread's tid equals the pid
            val tids = if (renderThreadTid != -1 && renderThreadTid != mainTid) intArrayOf(mainTid, renderThreadTid) else intArrayOf(mainTid)
            val newSession = manager.createHintSession(tids, targetDurationNanos)
            val preferEfficiency = _thermalThrottleLevel.value >= ThermalThrottleLevel.MODERATE
            val toClose = synchronized(sessionLock) {
                if (!isForeground.get() || isShutdown.get()) {
                    newSession
                } else {
                    val prev = hintSession
                    hintSession = newSession
                    if (newSession != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                        try {
                            newSession.setPreferPowerEfficiency(preferEfficiency)
                        } catch (_: Throwable) {}
                    }
                    prev
                }
            }
            try {
                toClose?.close()
            } catch (_: Throwable) {}
        } catch (e: Throwable) {
            Log.w(TAG, "Failed to create HintSession: ${e.message}")
        }
    }

    /**
     * Reports one frame. [deadlineNanos] is the time the frame had (it changes with the refresh rate); the
     * session's target follows it, but never faster than the current thermal limit allows. [frameStartNanos] is
     * when the frame's work began, which a CPU and GPU split must carry.
     */
    fun reportFrameMetrics(
        totalDurationNanos: Long,
        gpuDurationNanos: Long = 0L,
        deadlineNanos: Long = 0L,
        frameStartNanos: Long = 0L
    ) {
        if (totalDurationNanos <= 0 || !isForeground.get()) return
        if (renderThreadTid == -1 && !renderThreadSearchExhausted) scheduleRenderThreadLookup()
        synchronized(sessionLock) {
            val session = hintSession ?: return
            if (deadlineNanos > 0) {
                val target = maxOf(deadlineNanos, thermalMinDurationNanos)
                // Ignore jitter; only real refresh-rate or thermal changes move the target.
                if (abs(target - targetDurationNanos) > targetDurationNanos / 20) {
                    targetDurationNanos = target
                    try {
                        session.updateTargetWorkDuration(target)
                    } catch (_: Throwable) {}
                }
            }
            try {
                // WorkDuration and Session.reportActualWorkDuration(WorkDuration) were added in API 35. Guarding
                // on API 34 would throw NoClassDefFoundError on every frame report on Android 14.
                // FrameMetrics.TOTAL_DURATION is the CPU frame duration and GPU_DURATION runs asynchronously, so
                // pass CPU duration directly instead of subtracting async GPU time from it.
                val reportedSplit = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                    (workDurationReporter as? ReusableWorkDurationReporter)?.report(
                        session = session,
                        startNanos = frameStartNanos,
                        totalNanos = maxOf(totalDurationNanos, gpuDurationNanos),
                        gpuNanos = gpuDurationNanos,
                        cpuNanos = totalDurationNanos
                    ) == true
                } else {
                    false
                }
                if (!reportedSplit) {
                    session.reportActualWorkDuration(totalDurationNanos)
                }
            } catch (_: Throwable) {
                try {
                    session.reportActualWorkDuration(totalDurationNanos)
                } catch (_: Throwable) {}
            }
        }
    }

    /** Asks the scheduler to favour efficiency over speed for the session's threads (Android 15+). */
    private fun setPreferPowerEfficiency(preferEfficiency: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            synchronized(sessionLock) {
                try {
                    hintSession?.setPreferPowerEfficiency(preferEfficiency)
                } catch (_: Throwable) {}
            }
        }
    }

    /** Finds this process's RenderThread by name in `/proc/self/task`. */
    private fun findRenderThreadTid(): Int? {
        return try {
            File("/proc/self/task").listFiles()?.firstNotNullOfOrNull { task ->
                val tid = task.name.toIntOrNull()
                val comm = File(task, "comm")
                if (tid != null && comm.exists() && comm.readText().trim() == "RenderThread") tid else null
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun updateThermalHeadroom() {
        try {
            val headroom = powerManager?.getThermalHeadroom(10) ?: return
            if (!headroom.isNaN() && headroom >= 0.0f) evaluateThermalFromHeadroom(headroom)
        } catch (_: Throwable) {}
    }

    private fun evaluateThermalFromHeadroom(headroom: Float) {
        val newLevel = when {
            headroom >= 1.25f -> ThermalThrottleLevel.CRITICAL
            headroom >= 1.00f -> ThermalThrottleLevel.SEVERE
            headroom >= 0.85f -> ThermalThrottleLevel.MODERATE
            headroom >= 0.75f -> ThermalThrottleLevel.LIGHT
            else -> ThermalThrottleLevel.NORMAL
        }
        if (headroomLevel != newLevel) {
            headroomLevel = newLevel
            applyThermalMitigations()
        }
    }

    private fun evaluateThermalState(status: Int) {
        val newLevel = when (status) {
            PowerManager.THERMAL_STATUS_NONE -> ThermalThrottleLevel.NORMAL
            PowerManager.THERMAL_STATUS_LIGHT -> ThermalThrottleLevel.LIGHT
            PowerManager.THERMAL_STATUS_MODERATE -> ThermalThrottleLevel.MODERATE
            PowerManager.THERMAL_STATUS_SEVERE -> ThermalThrottleLevel.SEVERE
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> ThermalThrottleLevel.CRITICAL
            else -> ThermalThrottleLevel.NORMAL
        }
        if (statusLevel != newLevel) {
            statusLevel = newLevel
            applyThermalMitigations()
        }
    }

    @Synchronized
    private fun applyThermalMitigations() {
        val level = maxOf(statusLevel, headroomLevel)
        if (_sharedRawThermalThrottleLevel.value != level) {
            _sharedRawThermalThrottleLevel.value = level
        }
        val effectiveLevel = if (powerManager?.isPowerSaveMode == true && level < ThermalThrottleLevel.SEVERE) {
            ThermalThrottleLevel.SEVERE
        } else {
            level
        }
        if (_thermalThrottleLevel.value == effectiveLevel) return
        _thermalThrottleLevel.value = effectiveLevel
        _sharedThermalThrottleLevel.value = effectiveLevel
        Log.i(TAG, "Thermal mitigation transition: $effectiveLevel (requested=$level)")
        thermalMinDurationNanos = when (effectiveLevel) {
            ThermalThrottleLevel.NORMAL, ThermalThrottleLevel.LIGHT -> 0L
            ThermalThrottleLevel.MODERATE -> FRAME_90_FPS_NANOS
            ThermalThrottleLevel.SEVERE, ThermalThrottleLevel.CRITICAL -> FRAME_60_FPS_NANOS
        }
        setPreferPowerEfficiency(effectiveLevel >= ThermalThrottleLevel.MODERATE)
    }

    companion object {
        private const val TAG = "ADPFThermalManager"
        private const val HEADROOM_POLL_INTERVAL_MS = 10_500L
        private const val FRAME_90_FPS_NANOS = 11_111_111L
        private const val FRAME_60_FPS_NANOS = 16_666_666L
        private const val MAX_RENDER_THREAD_LOOKUP_ATTEMPTS = 5
        private const val RENDER_THREAD_INITIAL_BACKOFF_MS = 500L

        private val _sharedThermalThrottleLevel = MutableStateFlow(ThermalThrottleLevel.NORMAL)
        private val _sharedRawThermalThrottleLevel = MutableStateFlow(ThermalThrottleLevel.NORMAL)

        /**
         * Process-wide thermal throttle state observable on frame 1 without triggering eager
         * [ADPFThermalManager] instantiation (includes Battery Saver promotion to [ThermalThrottleLevel.SEVERE]).
         */
        val sharedThermalThrottleLevel: StateFlow<ThermalThrottleLevel> = _sharedThermalThrottleLevel.asStateFlow()

        /**
         * Process-wide physical thermal throttle state (`max(status, headroom)`) without Battery Saver
         * promotion, so animations that implement their own 30 Hz Battery Saver fallback stay smoothly
         * paced in Battery Saver while still freezing under true severe thermal load.
         */
        val sharedRawThermalThrottleLevel: StateFlow<ThermalThrottleLevel> = _sharedRawThermalThrottleLevel.asStateFlow()

        /** Returns the blur radius to use in pixels for [level], without requiring an [ADPFThermalManager] instance. */
        fun recommendedBlurRadius(requestedRadius: Float, level: ThermalThrottleLevel): Float {
            return when (level) {
                ThermalThrottleLevel.NORMAL -> requestedRadius
                ThermalThrottleLevel.LIGHT -> requestedRadius.coerceAtMost(24f)
                ThermalThrottleLevel.MODERATE -> requestedRadius.coerceAtMost(12f)
                ThermalThrottleLevel.SEVERE,
                ThermalThrottleLevel.CRITICAL -> 0f
            }
        }

        @Volatile
        private var instanceRef: WeakReference<ADPFThermalManager>? = null

        /** The already-created singleton instance, or null if nothing in this process has initialized ADPF yet. */
        fun getInstanceIfCreated(): ADPFThermalManager? = instanceRef?.get()

        /** The app-wide instance, for places without injection. */
        fun getInstance(context: Context): ADPFThermalManager = context.appEntryPoint.adpfThermalManager()
    }
}
