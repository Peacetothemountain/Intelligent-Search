package com.pixel.intelligentsearch

import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.di.ApplicationScope
import com.pixel.intelligentsearch.core.system.WidgetUpdater
import com.pixel.intelligentsearch.di.appEntryPoint
import android.app.Application
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import android.os.StrictMode
import android.util.Log
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.profile.MultiProfileManager
import com.pixel.intelligentsearch.core.system.DirectBootManager
import com.pixel.intelligentsearch.core.system.SystemToggleManager
import com.pixel.intelligentsearch.core.theme.DynamicThemeDetector
import com.pixel.intelligentsearch.core.util.resolveActivityCompat
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import java.io.File
import javax.inject.Inject
import androidx.core.content.edit

@HiltAndroidApp
class App : Application() {

    @Inject
    lateinit var directBootManager: dagger.Lazy<DirectBootManager>

    @Inject
    lateinit var multiProfileManager: dagger.Lazy<MultiProfileManager>

    @Inject
    lateinit var settingsManager: dagger.Lazy<SettingsManager>

    @Inject
    lateinit var widgetUpdater: dagger.Lazy<WidgetUpdater>

    @Inject
    lateinit var currencyRates: dagger.Lazy<com.pixel.intelligentsearch.core.currency.CurrencyRateRepository>

    @Inject
    lateinit var aiKeyVault: dagger.Lazy<com.pixel.intelligentsearch.core.security.AiKeyVault>

    @Inject
    @ApplicationScope
    lateinit var appScope: dagger.Lazy<CoroutineScope>

    internal companion object {
        const val MAINTENANCE_PREFS = "app_maintenance"
        const val KEY_RETIRED_SECRETS_REMOVED = "retired_secrets_removed_v1"
        const val KEY_LEGACY_CRASH_LOG_VERSION = "legacy_crash_log_version_code"
        /** The Material You palette ([DynamicThemeDetector.paletteFingerprint]) the widgets were last drawn in. */
        const val KEY_WIDGET_PALETTE = "widget_palette"
        /** Signature of resolved widget shortcut targets on non-Pixel launchers, to skip unchanged cold-start redraws. */
        const val KEY_WIDGET_TARGET_SIGNATURE = "widget_target_signature"
        const val APPS_SETTLED_MS = 2_000L
        /** Coalesces rapid theme/config bursts (wallpaper change fires both ContentObserver and onConfigurationChanged). */
        const val WIDGET_REDRAW_DEBOUNCE_MS = 150L
        /** Delay after the last Activity stops before dropping hidden UI bitmap caches (avoids thrashing across activity switches). */
        const val HIDDEN_UI_RECLAIM_DELAY_MS = 1_500L
        /** Delay after the first Activity's initial frame before kicking off background maintenance warmup. */
        const val POST_FIRST_FRAME_WARMUP_DELAY_MS = 350L
        /** Tracks whether other apps' APK resources were opened since the last legacy GC reclaim. */
        private val externalAppResourcesLoaded = java.util.concurrent.atomic.AtomicBoolean(false)
        /** Started Activities in this process, paired with [visibleDiscoverOverlayCount] for ADPF and cache lifecycle. */
        private val startedActivityCount = java.util.concurrent.atomic.AtomicInteger(0)
        /** Started search/voice/Gemini/Discover overlay activities, used to seed [FloatingSearchOverlays] on cold start. */
        private val startedOverlayCount = java.util.concurrent.atomic.AtomicInteger(0)
        /** Live overlay activities in this process; lets WidgetLaunchReceiver skip appTasks IPC when zero. */
        private val liveOverlayCount = java.util.concurrent.atomic.AtomicInteger(0)
        /** Visible standalone `-1` Discover overlay windows so delayed Activity-stop cache reclaim won't clear active bitmaps. */
        private val visibleDiscoverOverlayCount = java.util.concurrent.atomic.AtomicInteger(0)
        /** Whether full UI/widget/index warmup has started in this process (false on headless service binds). */
        @Volatile
        private var warmupStartedFlag: Boolean = false

        val activeOverlayCount: Int
            get() = liveOverlayCount.get()

        val startedOverlayActivityCount: Int
            get() = startedOverlayCount.get()

        val hasVisibleDiscoverOverlay: Boolean
            get() = visibleDiscoverOverlayCount.get() > 0

        val hasVisibleUi: Boolean
            get() = startedActivityCount.get() > 0 || visibleDiscoverOverlayCount.get() > 0

        fun onDiscoverOverlayVisibilityChanged(visible: Boolean) {
            if (visible) {
                val prev = visibleDiscoverOverlayCount.getAndIncrement()
                if (prev == 0) {
                    ADPFThermalManager.getInstanceIfCreated()?.onAppForeground()
                }
            } else {
                val remaining = visibleDiscoverOverlayCount.updateAndGet { (it - 1).coerceAtLeast(0) }
                if (remaining == 0 && startedActivityCount.get() == 0) {
                    ADPFThermalManager.getInstanceIfCreated()?.onAppBackground()
                }
            }
            com.pixel.intelligentsearch.feature.launch.FloatingSearchOverlays.onDiscoverOverlayVisibilityChanged()
        }

        @androidx.annotation.VisibleForTesting
        internal fun resetUiVisibilityCountsForTest() {
            startedActivityCount.set(0)
            startedOverlayCount.set(0)
            visibleDiscoverOverlayCount.set(0)
        }

        fun isFullWarmupStarted(): Boolean = warmupStartedFlag

        private val WIDGET_RELEVANT_PACKAGES: Set<String> = setOf(
            com.pixel.intelligentsearch.core.system.GoogleApps.GOOGLE_APP,
            com.pixel.intelligentsearch.core.system.GoogleApps.LENS_APP,
            "com.google.android.apps.lens",
            com.pixel.intelligentsearch.core.system.GoogleApps.GEMINI_APP,
            com.pixel.intelligentsearch.core.system.GoogleApps.WEATHER_APP,
            com.pixel.intelligentsearch.core.system.GoogleApps.TRANSLATE_APP,
            "com.google.android.apps.books",
            "com.google.android.apps.labs.language.tailwind",
            "com.google.android.as",
            "com.google.android.settings.intelligence",
            "com.google.android.apps.pixel.nowplaying",
            "com.shazam.android",
            "com.melodis.midomiMusicIdentifier.freemium",
            "com.google.android.apps.nexuslauncher"
        ) + com.pixel.intelligentsearch.core.security.SafeWebLaunch.TOR_BROWSER_PACKAGES

        /** Marks that another app's resources/icons were loaded so Android <18 UI_HIDDEN reclaim can release mapped APKs. */
        fun markExternalAppResourcesLoaded() {
            externalAppResourcesLoaded.set(true)
        }

        /** Android 18 (API 38) / Android 18 Beta 1+ (`preview_sdk >= 3801`). */
        private fun isAndroid18OrHigher(): Boolean =
            Build.VERSION.SDK_INT >= 38 || Build.VERSION.PREVIEW_SDK_INT >= 3801
    }

    /** True once [onCreate] has initialized the main app process (false in `:reader` and bare unit-test instances). */
    @Volatile
    private var isMainProcess: Boolean = false

    private val fullWarmupStarted = java.util.concurrent.atomic.AtomicBoolean(false)

    /** The languages the cached app list's labels are in; null until known. */
    private var appListLocales: LocaleList? = null

    /**
     * The Material You palette this process last drew the widgets in; null until [warmupServices] seeds it, and in
     * Discover's reader process, which draws no widgets and builds no search index.
     */
    @Volatile
    private var widgetPalette: String? = null

    /** The display density this process last drew the widgets for. */
    @Volatile
    private var widgetDensityDpi: Int = 0

    @Volatile
    private var lastKnownHomePackage: String? = null

    private val widgetRedrawHandler by lazy(LazyThreadSafetyMode.PUBLICATION) {
        android.os.Handler(android.os.Looper.getMainLooper())
    }

    private val paletteRedrawLock = Any()
    private var pendingWidgetPaletteToPersist: String? = null
    private var inFlightPaletteRedraw: CompletableDeferred<Unit>? = null
    private var debouncedRedrawGen: Long = 0L
    private var debouncedPending: Boolean = false

    private val debouncedWidgetRedraw = Runnable {
        val (capturedPalette, gen, deferred) = synchronized(paletteRedrawLock) {
            val p = pendingWidgetPaletteToPersist
            pendingWidgetPaletteToPersist = null
            val d = inFlightPaletteRedraw ?: CompletableDeferred<Unit>().also { inFlightPaletteRedraw = it }
            Triple(p, debouncedRedrawGen, d)
        }
        try {
            appScope.get().launch(kotlinx.coroutines.Dispatchers.IO) {
                try {
                    DynamicThemeDetector.invalidateCache()
                    com.pixel.intelligentsearch.feature.widget.clearBitmapCache()
                    val paletteToPersist = capturedPalette ?: DynamicThemeDetector.paletteFingerprint(this@App)
                    widgetPalette = paletteToPersist
                    com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider.updateAllWidgetsSuspend(this@App)
                    // Always persist KEY_WIDGET_PALETTE after redraw (before first unlock this store can't be read;
                    // the next start compares again then).
                    runCatching {
                        getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE).edit {
                            putString(KEY_WIDGET_PALETTE, paletteToPersist)
                        }
                    }
                } finally {
                    val toComplete = synchronized(paletteRedrawLock) {
                        if (debouncedRedrawGen == gen) {
                            debouncedPending = false
                            if (inFlightPaletteRedraw === deferred) {
                                inFlightPaletteRedraw = null
                                deferred
                            } else {
                                null
                            }
                        } else {
                            null
                        }
                    }
                    toComplete?.complete(Unit)
                }
            }
        } catch (e: Throwable) {
            val toComplete = synchronized(paletteRedrawLock) {
                if (debouncedRedrawGen == gen) {
                    debouncedPending = false
                    if (inFlightPaletteRedraw === deferred) {
                        inFlightPaletteRedraw = null
                        deferred
                    } else {
                        null
                    }
                } else {
                    null
                }
            }
            toComplete?.complete(Unit)
            Log.w("App", "Failed to launch debounced widget redraw", e)
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Isolated PDF extraction and Discover's `:reader` widget process need none of the app's startup work, and
        // settings written from a secondary process could clash with the app's own.
        if (android.os.Process.isIsolated() || getProcessName().endsWith(":reader")) return
        // Kick off async XML disk preload early to overlap with Activity launch (no keys read here).
        runCatching { getSharedPreferences(SettingsManager.PREFS_NAME, MODE_PRIVATE) }
        isMainProcess = true
        com.pixel.intelligentsearch.core.net.HttpsClient.installProcessNetworkGate {
            com.pixel.intelligentsearch.core.security.NetworkPolicy.networkTrafficAllowed(
                SettingsManager.storedPrefs(this@App)
            )
        }
        appListLocales = resources.configuration.locales
        widgetDensityDpi = resources.configuration.densityDpi
        DynamicThemeDetector.onThemeChangedCallback = {
            redrawWidgetsForConfigChange(newPalette = null)
        }

        setupStrictMode()
        registerMemoryBudgetListener()
        registerHiddenUiCacheReclaimer()
        // Gives back the notification channel if a voice search's unmute was dropped after its screen closed,
        // including after an abrupt process death during the 1.5 s mute window.
        registerActivityLifecycleCallbacks(com.pixel.intelligentsearch.feature.voice.QuietEarcons.LeftMutedCheck)
        if (!com.pixel.intelligentsearch.core.util.isRobolectricTest) {
            com.pixel.intelligentsearch.feature.voice.QuietEarcons.recoverOnProcessStart(this)
        }
        // Full background warmup is triggered lazily on the first Activity, boot broadcast, or widget update so
        // headless service binds (RecognitionService, VoiceInteractionService, AppFunctionService, NotificationAccess)
        // stay lean without instantiating profile receivers, currency sync, or widget watchers.
    }

    /**
     * Triggers one-time background warmup for UI, widget, and boot entry points. Safe and idempotent to call from
     * any thread; no-op in `:reader` and headless test instances.
     */
    internal fun ensureFullWarmup() {
        if (!isMainProcess) return
        if (!fullWarmupStarted.compareAndSet(false, true)) return
        warmupStartedFlag = true
        warmupServices()
    }

    /**
     * Releases transient UI bitmap caches across search, settings, and tabs without discarding
     * [SystemDataProvider]'s installed-app list. Widget vector bitmaps are kept across normal overlay dismissals
     * and only dropped under memory pressure or palette/density changes. Safe to invoke from the main thread or
     * [memoryBudgetThread].
     */
    private fun clearHiddenUiCaches(includeWidgetBitmaps: Boolean = false) {
        com.pixel.intelligentsearch.feature.search.clearAllUiMemoryCaches()
        if (includeWidgetBitmaps) {
            com.pixel.intelligentsearch.feature.widget.clearBitmapCache()
        }
        com.pixel.intelligentsearch.feature.settings.clearNativeAppIconCache()
        com.pixel.intelligentsearch.feature.settings.clearSearchEngineIconCache()
        com.pixel.intelligentsearch.feature.settings.clearBugdroidPosterCache()
        com.pixel.intelligentsearch.feature.search.today.cards.widget.clearAppCardIconCache()
        com.pixel.intelligentsearch.feature.search.today.cards.widget.clearWidgetChoicesCache()
        com.pixel.intelligentsearch.feature.search.today.cards.site.clearSiteCardBitmaps()
        com.pixel.intelligentsearch.feature.search.today.cards.grid.clearWidgetPreviewCache()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (includeWidgetBitmaps) {
                com.pixel.intelligentsearch.feature.gemini.GeminiShaderCache.clear()
                com.pixel.intelligentsearch.core.ui.clearFestiveShaderPools()
                com.pixel.intelligentsearch.feature.search.today.VoiceNebulaShaders.clearIfInitialized()
            } else {
                com.pixel.intelligentsearch.feature.gemini.GeminiShaderCache.trimIdle()
            }
        }
        com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.AppIcons.clear()
        com.pixel.intelligentsearch.feature.tabs.gallery.WallpaperStore.trimIdle()
        if (includeWidgetBitmaps) {
            com.pixel.intelligentsearch.core.data.UserGrantedFiles.clearCaches()
            com.pixel.intelligentsearch.core.wellbeing.WellbeingRepository.trimMemory()
        }
    }

    private var memoryBudgetThread: android.os.HandlerThread? = null

    /**
     * Android 17 QPR2 / Android 18+ MemoryBudgetManager: proactively drops hidden UI and widget bitmap caches on a
     * dedicated background [android.os.HandlerThread] Looper when the OS signals the process exceeded its working-set
     * budget, ahead of zRAM reclaim or Memory Limiter termination. Registration runs inside `onLooperPrepared` so
     * [onCreate] never blocks the main thread on `HandlerThread.getLooper()`.
     */
    private fun registerMemoryBudgetListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
            Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.CINNAMON_BUN_2
        ) return
        runCatching {
            val budgetManager = getSystemService(android.app.MemoryBudgetManager::class.java) ?: return
            val thread = object : android.os.HandlerThread(
                "MemoryBudgetCleanup",
                android.os.Process.THREAD_PRIORITY_BACKGROUND
            ) {
                override fun onLooperPrepared() {
                    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
                        Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.CINNAMON_BUN_2
                    ) {
                        quitSafely()
                        return
                    }
                    val preparedLooper = android.os.Looper.myLooper()
                    if (preparedLooper == null) {
                        quitSafely()
                        return
                    }
                    runCatching {
                        budgetManager.registerProcessOverBudgetListener(preparedLooper) {
                            clearHiddenUiCaches(includeWidgetBitmaps = true)
                            if (!isAndroid18OrHigher()) {
                                scheduleLegacyResourceReclaim()
                            }
                        }
                    }.onFailure {
                        quitSafely()
                    }
                }
            }.apply {
                isDaemon = true
            }
            memoryBudgetThread = thread
            thread.start()
        }
    }

    /**
     * Android 18 suppresses `TRIM_MEMORY_UI_HIDDEN` while a system-bound service such as `NotificationAccessListener`
     * keeps the process active. Tracking started Activities lets us release hidden UI bitmap caches shortly after
     * every screen goes out of sight, keeping the background working set well below Android 18 soft memory limits.
     */
    private fun registerHiddenUiCacheReclaimer() {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val reclaim = Runnable {
            if (!hasVisibleUi) clearHiddenUiCaches()
        }
        val deferredWarmup = Runnable { ensureFullWarmup() }
        val warmupScheduled = java.util.concurrent.atomic.AtomicBoolean(false)
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                val prev = startedActivityCount.getAndIncrement()
                if (isOverlayActivity(activity)) startedOverlayCount.incrementAndGet()
                handler.removeCallbacks(reclaim)
                if (prev == 0) {
                    ADPFThermalManager.getInstanceIfCreated()?.onAppForeground()
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                val remaining = startedActivityCount.updateAndGet { (it - 1).coerceAtLeast(0) }
                if (isOverlayActivity(activity)) startedOverlayCount.updateAndGet { (it - 1).coerceAtLeast(0) }
                if (!fullWarmupStarted.get() && remaining == 0 && !activity.isChangingConfigurations) {
                    handler.removeCallbacks(deferredWarmup)
                    ensureFullWarmup()
                }
                if (remaining == 0 && !activity.isChangingConfigurations) {
                    handler.removeCallbacks(reclaim)
                    handler.postDelayed(reclaim, HIDDEN_UI_RECLAIM_DELAY_MS)
                    if (!hasVisibleDiscoverOverlay) {
                        ADPFThermalManager.getInstanceIfCreated()?.onAppBackground()
                    }
                }
            }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) {
                if (com.pixel.intelligentsearch.core.util.isRobolectricTest) {
                    ensureFullWarmup()
                } else if (!fullWarmupStarted.get() && warmupScheduled.compareAndSet(false, true)) {
                    // Let Frame 0 and the opening animation own CPU, Binder, and Skia shader compilation first.
                    val decor = activity.window?.decorView
                    if (decor != null) {
                        decor.post {
                            handler.postDelayed(deferredWarmup, POST_FIRST_FRAME_WARMUP_DELAY_MS)
                        }
                    } else {
                        handler.postDelayed(deferredWarmup, POST_FIRST_FRAME_WARMUP_DELAY_MS)
                    }
                }
                if (isOverlayActivity(activity)) liveOverlayCount.incrementAndGet()
            }
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) {
                if (isOverlayActivity(activity)) liveOverlayCount.updateAndGet { (it - 1).coerceAtLeast(0) }
            }
        })
    }

    private fun isOverlayActivity(activity: android.app.Activity): Boolean =
        activity is MainActivity ||
            activity is com.pixel.intelligentsearch.feature.widget.VoiceNebulaActivity ||
            activity is com.pixel.intelligentsearch.feature.gemini.GeminiOverlayActivity

    private fun setupStrictMode() {
        val isDebug = (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (isDebug) {
            val builder = StrictMode.VmPolicy.Builder()
                .detectLeakedSqlLiteObjects()
                .detectLeakedClosableObjects()
                .detectActivityLeaks()
                .detectUnsafeIntentLaunch()
                .detectCredentialProtectedWhileLocked()

            // Android 18 stops granting URI access implicitly for ACTION_SEND / ACTION_IMAGE_CAPTURE.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
                builder.detectImplicitUriPermissionGrant()
            }

            StrictMode.setVmPolicy(builder.penaltyLog().build())
        }
    }

    /**
     * Older versions wrote crash stack traces (which can name files and folders) to device-protected storage,
     * readable before the first unlock, and nothing ever read them. The system already logs crashes; remove
     * any leftover file.
     */
    private fun deleteLegacyCrashLog() {
        try {
            File(createDeviceProtectedStorageContext().filesDir, "crash_log.txt").delete()
        } catch (_: Exception) {}
    }

    private val trimGcInFlight = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (!isMainProcess) return
        // UI_HIDDEN arrives every time the overlay is dismissed, so the app list stays: dropping it there made every
        // reopen rescan every installed app. Handle RUNNING_LOW (10) and RUNNING_CRITICAL (15) explicitly because
        // their numeric values are below TRIM_MEMORY_UI_HIDDEN (20) and Android 18's memory limiter dispatches them.
        @Suppress("DEPRECATION")
        val underMemoryPressure = level == TRIM_MEMORY_RUNNING_LOW ||
            level == TRIM_MEMORY_RUNNING_CRITICAL ||
            level >= TRIM_MEMORY_BACKGROUND
        if (underMemoryPressure) {
            clearHiddenUiCaches(includeWidgetBitmaps = true)
        }
        // On Android 18+, ART's time-based GC automatically reclaims unreachable idle allocations at lower CPU
        // overhead than manual System.gc() invocations; keep the explicit pass only for earlier Android releases,
        // and skip it on routine UI_HIDDEN when no external app resources were opened since the last reclaim.
        if (!isAndroid18OrHigher() && (underMemoryPressure || (level >= TRIM_MEMORY_UI_HIDDEN && externalAppResourcesLoaded.get()))) {
            scheduleLegacyResourceReclaim()
        }
    }

    private fun scheduleLegacyResourceReclaim() {
        if (trimGcInFlight.compareAndSet(false, true)) {
            externalAppResourcesLoaded.set(false)
            Thread({
                try {
                    letGoOfOtherAppsResources()
                } finally {
                    trimGcInFlight.set(false)
                }
            }, "LetGoOfAppResources").start()
        }
    }

    /**
     * Reading apps' names and icons opens each app's own resources, which keep its APK file mapped: over 200 MB on a
     * full phone. Once read they are garbage, but too little of it is on the Java heap for a collection to start, and
     * Android freezes this process soon after search closes (notification access keeps it alive all day), holding all
     * of it until then. A collection as the screen goes, and the finalizers that close those resources, let it go.
     */
    private fun letGoOfOtherAppsResources() {
        Runtime.getRuntime().gc()
        System.runFinalization()
        Runtime.getRuntime().gc()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // App labels are read in the current language, so a new language needs a fresh app list; other changes
        // (rotation, dark theme) keep it.
        if (newConfig.locales != appListLocales) {
            appListLocales = newConfig.locales
            SystemDataProvider.invalidateAppsCache()
            com.pixel.intelligentsearch.core.data.WebSearchProvider.clearCache()
            // Typed searches match the search index's copy of the labels, so it reads the apps again too.
            if (isMainProcess) appEntryPoint.corpusIndexManager().let { if (it.isAppsReady.value) it.reindexApps() }
        }
        if (!isMainProcess) return
        // A new wallpaper's colors or a display-size (density) change reaches this process as a configuration change
        // once in effect. Neither Day/Night themes (native day/night RemoteViews) nor fixed Dark/Light themes need a
        // widget redraw on a system dark-mode flip. Evaluate palette fingerprint off the main thread so routine
        // orientation, split-screen, or keyboard config changes never do synchronous resource lookups on UI frames.
        val densityNow = newConfig.densityDpi
        val densityChanged = widgetDensityDpi != 0 && densityNow != widgetDensityDpi
        if (densityChanged) {
            widgetDensityDpi = densityNow
            redrawWidgetsForConfigChange(newPalette = null)
        }
        if (::appScope.isInitialized) {
            appScope.get().launch(kotlinx.coroutines.Dispatchers.Default) {
                val drawn = widgetPalette
                val palette = DynamicThemeDetector.paletteFingerprint(this@App)
                if (drawn == null) {
                    widgetPalette = palette
                } else if (palette != drawn) {
                    widgetPalette = palette
                    redrawWidgetsForConfigChange(palette)
                }
            }
        } else {
            val drawn = widgetPalette
            val palette = DynamicThemeDetector.paletteFingerprint(this)
            if (drawn == null) {
                widgetPalette = palette
            } else if (palette != drawn) {
                widgetPalette = palette
                redrawWidgetsForConfigChange(palette)
            }
        }
    }

    private fun redrawWidgetsForConfigChange(newPalette: String?) {
        synchronized(paletteRedrawLock) {
            if (newPalette != null) pendingWidgetPaletteToPersist = newPalette
            debouncedRedrawGen++
            debouncedPending = true
            if (inFlightPaletteRedraw == null) {
                inFlightPaletteRedraw = CompletableDeferred()
            }
        }
        widgetRedrawHandler.removeCallbacks(debouncedWidgetRedraw)
        if (!widgetRedrawHandler.postDelayed(debouncedWidgetRedraw, WIDGET_REDRAW_DEBOUNCE_MS)) {
            val toComplete = synchronized(paletteRedrawLock) {
                debouncedPending = false
                inFlightPaletteRedraw.also { inFlightPaletteRedraw = null }
            }
            toComplete?.complete(Unit)
        }
    }

    /**
     * Suspend variant used by [WidgetPaletteWatch] and [warmupServices] so callers share any in-flight redraw
     * and wait until widgets finish redrawing before finishing the JobService.
     */
    internal suspend fun redrawWidgetsIfPaletteChangedSuspend() {
        repeat(2) {
            if (!isMainProcess) return
            // Read SharedPreferences & palette fingerprint outside paletteRedrawLock so Main-thread
            // onConfigurationChanged never stalls behind Dispatchers.IO disk I/O.
            val paletteNow = DynamicThemeDetector.paletteFingerprint(this)
            val maintenance = getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE)
            val persistedPalette = maintenance.getString(KEY_WIDGET_PALETTE, null)
            if (persistedPalette == null) {
                maintenance.edit { putString(KEY_WIDGET_PALETTE, paletteNow) }
            }
            val (existing, started) = synchronized(paletteRedrawLock) {
                if (!isMainProcess) return
                widgetPalette = paletteNow
                val inFlight = inFlightPaletteRedraw
                if (inFlight != null) {
                    inFlight to null
                } else if (persistedPalette == null || persistedPalette == paletteNow) {
                    null to null
                } else {
                    val deferred = CompletableDeferred<Unit>()
                    inFlightPaletteRedraw = deferred
                    null to (paletteNow to deferred)
                }
            }
            if (existing != null) {
                existing.await()
                return@repeat
            }
            val (palette, myDeferred) = started ?: return
            try {
                DynamicThemeDetector.invalidateCache()
                com.pixel.intelligentsearch.feature.widget.clearBitmapCache()
                com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider.updateAllWidgetsSuspend(this)
                runCatching {
                    getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE).edit {
                        putString(KEY_WIDGET_PALETTE, palette)
                    }
                }
            } finally {
                val toComplete = synchronized(paletteRedrawLock) {
                    if (inFlightPaletteRedraw === myDeferred && !debouncedPending) {
                        inFlightPaletteRedraw = null
                        myDeferred
                    } else {
                        null
                    }
                }
                toComplete?.complete(Unit)
            }
            return
        }
    }

    private fun resolveHomePackage(): String? = runCatching {
        packageManager.resolveActivityCompat(
            android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_HOME)
        )?.activityInfo?.packageName
    }.getOrNull()

    private fun isRelevantWidgetPackageChange(pkgs: Set<String>?): Boolean {
        if (pkgs == null) return true
        if (pkgs.isEmpty()) return false
        for (pkg in pkgs) {
            if (pkg in WIDGET_RELEVANT_PACKAGES) return true
        }
        val prefs = SettingsManager.storedPrefs(this)
        for (shortcut in com.pixel.intelligentsearch.core.backup.BackupPreferenceSchema.CUSTOMIZABLE_SHORTCUTS) {
            if (prefs.getString("${shortcut}_custom_type", "default") == "app") {
                val customPkg = prefs.getString("${shortcut}_custom_value", null)
                if (!customPkg.isNullOrBlank() && customPkg in pkgs) return true
            }
        }
        val homePkg = resolveHomePackage()
        if (homePkg != lastKnownHomePackage) {
            lastKnownHomePackage = homePkg
            return true
        }
        return homePkg != null && homePkg in pkgs
    }

    private fun computeWidgetTargetSignature(): String {
        val prefs = SettingsManager.storedPrefs(this)
        val homePkg = resolveHomePackage().orEmpty()
        val store = com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore(prefs)
        val defaults = com.pixel.intelligentsearch.core.data.widget.WidgetDefaults(0, false)
        val shortcutNames = LinkedHashSet<String>()
        var actionIcon: String? = null
        for (design in com.pixel.intelligentsearch.core.data.widget.WidgetDesign.entries) {
            val s = store.load(design, defaults)
            if (s.showVoice) shortcutNames.add("Voice Search")
            if (s.shortcut1 != "None") shortcutNames.add(s.shortcut1)
            if (s.shortcut2 != "None") shortcutNames.add(s.shortcut2)
            if (s.shortcut3 != "None") shortcutNames.add(s.shortcut3)
            if (design == com.pixel.intelligentsearch.core.data.widget.WidgetDesign.MATERIAL && s.actionIcon != "None") {
                actionIcon = s.actionIcon
            }
        }
        val sb = StringBuilder(256)
        sb.append(homePkg).append(';')
        sb.append("main=").append(
            intentSignature(com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider.mainSearchIntent(this, prefs, 0))
        ).append(';')
        for (name in shortcutNames) {
            val intent = com.pixel.intelligentsearch.feature.widget.getShortcutIntent(this, name)
            sb.append(name).append('=').append(intentSignature(intent)).append(';')
        }
        if (actionIcon != null) {
            val circleIntent = when (actionIcon) {
                "Search" -> com.pixel.intelligentsearch.feature.widget.getGeminiSearchIntent(this)
                "Assistant", "Voice", "Gemini" -> com.pixel.intelligentsearch.feature.widget.getVoiceActionIntent(this)
                "Now Playing" -> com.pixel.intelligentsearch.feature.widget.getNowPlayingIntent(this)
                "Google Lens" -> com.pixel.intelligentsearch.feature.widget.getLensSearchIntent(this)
                "Discover Page" -> com.pixel.intelligentsearch.feature.widget.getDiscoverPageIntent(this)
                else -> com.pixel.intelligentsearch.feature.widget.getGeminiSearchIntent(this)
            }
            sb.append("circle=").append(intentSignature(circleIntent))
        }
        return sb.toString()
    }

    private fun intentSignature(intent: android.content.Intent): String =
        "${intent.action.orEmpty()}|${intent.`package`.orEmpty()}|${intent.component?.flattenToShortString().orEmpty()}|${intent.dataString.orEmpty()}"

    /**
     * A widget's taps point at other apps as they were when it was drawn, so a tap on a shortcut whose app has since
     * been removed or disabled did nothing. The widgets are drawn again once a burst of relevant app changes has been
     * quiet for a moment. On non-Pixel launchers (where taps open targets directly), a persisted target signature
     * detects offline changes without redrawing widgets on every background cold start.
     */
    private fun redrawWidgetsWhenAppsChange() {
        appScope.get().launch(kotlinx.coroutines.Dispatchers.IO) {
            lastKnownHomePackage = resolveHomePackage()
            val isPixelLauncher = com.pixel.intelligentsearch.feature.widget.WidgetLaunchReceiver.homeIsPixelLauncher(this@App)
            if (WidgetPaletteWatch.anyPlaced(this@App)) {
                val maintenance = getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE)
                val lastSignature = maintenance.getString(KEY_WIDGET_TARGET_SIGNATURE, null)
                val currentSignature = if (isPixelLauncher) "pixel" else computeWidgetTargetSignature()
                if (lastSignature != currentSignature) {
                    if (lastSignature != null) {
                        widgetUpdater.get().updateAll()
                    }
                    maintenance.edit { putString(KEY_WIDGET_TARGET_SIGNATURE, currentSignature) }
                }
            }

            multiProfileManager.get().changedPackages
                .onEach {
                    com.pixel.intelligentsearch.feature.widget.WidgetIntents.invalidateCaches()
                    com.pixel.intelligentsearch.feature.widget.WidgetLaunchReceiver.clearHomeCache()
                }
                .filter { pkgs -> isRelevantWidgetPackageChange(pkgs) }
                .collectLatest { pkgs ->
                    delay(APPS_SETTLED_MS)
                    widgetUpdater.get().updateAll()
                    if (pkgs == null || pkgs.any { it in WIDGET_RELEVANT_PACKAGES }) {
                        com.pixel.intelligentsearch.feature.launch.NotificationShortcut.sync(this@App)
                    }
                    if (WidgetPaletteWatch.anyPlaced(this@App)) {
                        val isPixel = com.pixel.intelligentsearch.feature.widget.WidgetLaunchReceiver.homeIsPixelLauncher(this@App)
                        val sig = if (isPixel) "pixel" else computeWidgetTargetSignature()
                        runCatching {
                            getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE).edit {
                                putString(KEY_WIDGET_TARGET_SIGNATURE, sig)
                            }
                        }
                    }
                }
        }
    }

    /** Deletes Keystore keys and stores left by removed features, once per install. */
    private fun removeRetiredSecretsOnce() {
        val maintenance = getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE)
        if (maintenance.getBoolean(KEY_RETIRED_SECRETS_REMOVED, false)) return
        appEntryPoint.strongBoxSecurityManager().removeRetiredSecrets()
        maintenance.edit { putBoolean(KEY_RETIRED_SECRETS_REMOVED, true) }
    }

    /**
     * Non-blocking background warmup to achieve sub-50ms cold-start overlay presentation.
     */
    private fun warmupServices() {
        appScope.get().launch(kotlinx.coroutines.Dispatchers.IO) {
            try {
                // Ensure ADPF thermal monitoring is active even on cold starts into SettingsActivity,
                // GeminiOverlayActivity, or VoiceNebulaActivity (not only when MainActivity opens).
                runCatching {
                    val adpf = ADPFThermalManager.getInstance(this@App)
                    if (hasVisibleUi) adpf.onAppForeground() else adpf.onAppBackground()
                }
                DynamicThemeDetector.ensureObserverRegistered(this@App)
                DynamicThemeDetector.getThemeState(this@App)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching {
                        com.pixel.intelligentsearch.core.ui.prewarmGeminiPlateShader()
                        com.pixel.intelligentsearch.core.ui.prewarmIdleFlowShader()
                    }
                }
                if (widgetPalette == null) {
                    widgetPalette = DynamicThemeDetector.paletteFingerprint(this@App)
                }
                // Keep qualifying for the search role only while holding it, so Android doesn't revoke it; never claim
                // the slot on start otherwise (that would override a later choice made in system settings).
                if (com.pixel.intelligentsearch.core.system.SearchRoleManager.isSearchRoleHeld(this@App)) {
                    com.pixel.intelligentsearch.core.system.SearchRoleManager.ensureUserSetupSearchEngineAllowlist(this@App)
                }
                val boot = directBootManager.get()
                if (!boot.checkIsUserUnlocked()) {
                    boot.isUserUnlocked.filter { it }.first()
                    // Widgets drawn before unlock could only read device-protected (default) settings;
                    // redraw them from the user's real settings now that they are readable.
                    widgetUpdater.get().updateAll()
                }
                if (com.pixel.intelligentsearch.core.system.CompoundModeManager.hasPersistedSnapshot(this@App)) {
                    runCatching { appEntryPoint.compoundModeManager().hydrateAndReconcileBlocking() }
                }
                val maintenance = getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE)
                if (maintenance.getInt(KEY_LEGACY_CRASH_LOG_VERSION, -1) != BuildConfig.VERSION_CODE) {
                    deleteLegacyCrashLog()
                    maintenance.edit { putInt(KEY_LEGACY_CRASH_LOG_VERSION, BuildConfig.VERSION_CODE) }
                }
                // One-time: fold old setting spellings and the retired DataStore copy into the single store.
                val settings = settingsManager.get()
                settings.migrateToSingleStore()
                settings.startDirectBootMirror()
                // Keep currency rate JobScheduler & in-flight ECB fetches synced whenever any network-policy key changes.
                val syncCurrencyPolicy: (android.content.SharedPreferences) -> Unit = {
                    appScope.get().launch(kotlinx.coroutines.Dispatchers.IO) {
                        currencyRates.get().syncSchedule()
                    }
                }
                settings.registerKeyListener(SettingsManager.SEARCH_WEB, syncCurrencyPolicy)
                settings.registerKeyListener(SettingsManager.SEARCH_CALCULATOR, syncCurrencyPolicy)
                settings.registerKeyListener(SettingsManager.LIVE_CURRENCY_RATES, syncCurrencyPolicy)
                settings.registerKeyListener(SettingsManager.SEARCH_ENGINE, syncCurrencyPolicy)
                // Warm calculator memory XML into ContextImpl's SharedPreferences cache off-main without building Hilt graph.
                runCatching { getSharedPreferences(com.pixel.intelligentsearch.core.search.CalculatorMemory.FILE, MODE_PRIVATE) }
                if (settings.prefs[SettingsManager.AI_ANSWERS_ENABLED]) {
                    runCatching { aiKeyVault.get().preload() }
                }
                StartupSync.afterUnlock(this@App, currencyRates.get()) { appEntryPoint.liveAnswerEngine() }
                // A process started only for a widget or the boot receiver shouldn't pay for camera, network and
                // profile registration on the main thread: the night-mode clean-up needs no toggle manager, and the
                // profile manager is built lazily.
                SystemToggleManager.clearLegacyNightModeOverrideIfNeeded(this@App)
                redrawWidgetsWhenAppsChange()
                removeRetiredSecretsOnce()
                redrawWidgetsIfPaletteChangedSuspend()
                WidgetPaletteWatch.sync(this@App, keepExisting = true)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !com.pixel.intelligentsearch.core.util.isRobolectricTest) {
                    val prewarmMatrix = settings.prefs[SettingsManager.MATRIX_ANIMATION_ENABLED]
                    appScope.get().launch(kotlinx.coroutines.Dispatchers.Default) {
                        delay(400L)
                        runCatching {
                            com.pixel.intelligentsearch.feature.search.prewarmListeningFieldShader()
                            com.pixel.intelligentsearch.feature.search.today.prewarmIdleGlowShaders()
                            com.pixel.intelligentsearch.feature.search.today.prewarmVoiceNebulaShader()
                            com.pixel.intelligentsearch.feature.tabs.ui.prewarmProgressiveBlurShader()
                            if (prewarmMatrix) {
                                com.pixel.intelligentsearch.feature.search.prewarmMatrixSparkleShader()
                            }
                            com.pixel.intelligentsearch.feature.gemini.GeminiShaderCache.prewarm()
                        }
                    }
                }
            } catch (e: Exception) {
                Log.w("AppWarmup", "Background service warm-up non-fatal error", e)
            }
        }
    }
}
