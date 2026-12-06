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
import dagger.hilt.android.HiltAndroidApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.onStart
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
    @ApplicationScope
    lateinit var appScope: dagger.Lazy<CoroutineScope>

    internal companion object {
        const val MAINTENANCE_PREFS = "app_maintenance"
        const val KEY_RETIRED_SECRETS_REMOVED = "retired_secrets_removed_v1"
        const val KEY_LEGACY_CRASH_LOG_VERSION = "legacy_crash_log_version_code"
        /** The Material You palette ([DynamicThemeDetector.paletteFingerprint]) the widgets were last drawn in. */
        const val KEY_WIDGET_PALETTE = "widget_palette"
        const val APPS_SETTLED_MS = 2_000L
        /** Coalesces rapid theme/config bursts (wallpaper change fires both ContentObserver and onConfigurationChanged). */
        const val WIDGET_REDRAW_DEBOUNCE_MS = 150L
        /** Delay after the last Activity stops before dropping hidden UI bitmap caches (avoids thrashing across activity switches). */
        const val HIDDEN_UI_RECLAIM_DELAY_MS = 1_500L
        /** Tracks whether other apps' APK resources were opened since the last legacy GC reclaim. */
        private val externalAppResourcesLoaded = java.util.concurrent.atomic.AtomicBoolean(false)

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

    /** The languages the cached app list's labels are in; null until known. */
    private var appListLocales: LocaleList? = null

    /**
     * The Material You palette this process last drew the widgets in; null until [warmupServices] seeds it, and in
     * Discover's reader process, which draws no widgets and builds no search index.
     */
    @Volatile
    private var widgetPalette: String? = null

    /** The system night-mode flag and display density this process last drew the widgets for. */
    @Volatile
    private var widgetNightMode: Boolean? = null

    @Volatile
    private var widgetDensityDpi: Int = 0

    private val widgetRedrawHandler by lazy(LazyThreadSafetyMode.PUBLICATION) {
        android.os.Handler(android.os.Looper.getMainLooper())
    }

    @Volatile
    private var pendingWidgetPaletteToPersist: String? = null

    private val debouncedWidgetRedraw = Runnable {
        val paletteToPersist = pendingWidgetPaletteToPersist
        pendingWidgetPaletteToPersist = null
        DynamicThemeDetector.invalidateCache()
        com.pixel.intelligentsearch.feature.widget.clearBitmapCache()
        widgetUpdater.get().updateAll()
        if (paletteToPersist != null) {
            appScope.get().launch(kotlinx.coroutines.Dispatchers.IO) {
                // Before the first unlock this store can't be read; the next start compares again then.
                runCatching { getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE).edit { putString(KEY_WIDGET_PALETTE, paletteToPersist) } }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        // Discover's widget reader runs in its own short-lived process; it needs none of the app's start-up work, and
        // settings written from a second process could clash with the app's own.
        if (getProcessName().endsWith(":reader")) return
        // Kick off async XML disk preload early to overlap with Activity launch (no keys read here).
        runCatching { getSharedPreferences(SettingsManager.PREFS_NAME, MODE_PRIVATE) }
        isMainProcess = true
        appListLocales = resources.configuration.locales
        widgetNightMode = com.pixel.intelligentsearch.core.theme.ThemeMode.systemIsDark(resources.configuration)
        widgetDensityDpi = resources.configuration.densityDpi
        DynamicThemeDetector.onThemeChangedCallback = {
            redrawWidgetsForConfigChange(newPalette = null)
        }

        setupStrictMode()
        registerMemoryBudgetListener()
        registerHiddenUiCacheReclaimer()
        // Gives back the notification channel if a voice search's unmute was dropped after its screen closed.
        registerActivityLifecycleCallbacks(com.pixel.intelligentsearch.feature.voice.QuietEarcons.LeftMutedCheck)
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
        com.pixel.intelligentsearch.feature.search.today.cards.widget.clearAppCardIconCache()
        com.pixel.intelligentsearch.feature.tabs.wellbeing.ui.AppIcons.clear()
        com.pixel.intelligentsearch.feature.tabs.gallery.WallpaperStore.trimIdle()
    }

    private var memoryBudgetThread: android.os.HandlerThread? = null

    /**
     * Android 17 QPR2 / Android 18+ MemoryBudgetManager: proactively drops hidden UI and widget bitmap caches on a
     * dedicated background [android.os.HandlerThread] Looper when the OS signals the process exceeded its working-set
     * budget, ahead of zRAM reclaim or Memory Limiter termination.
     */
    private fun registerMemoryBudgetListener() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN ||
            Build.VERSION.SDK_INT_FULL < Build.VERSION_CODES_FULL.CINNAMON_BUN_2
        ) return
        runCatching {
            val budgetManager = getSystemService(android.app.MemoryBudgetManager::class.java) ?: return
            val thread = android.os.HandlerThread(
                "MemoryBudgetCleanup",
                android.os.Process.THREAD_PRIORITY_BACKGROUND
            ).apply {
                isDaemon = true
                start()
            }
            memoryBudgetThread = thread
            budgetManager.registerProcessOverBudgetListener(thread.looper) {
                clearHiddenUiCaches(includeWidgetBitmaps = true)
                if (!isAndroid18OrHigher()) {
                    scheduleLegacyResourceReclaim()
                }
            }
        }
    }

    /**
     * Android 18 suppresses `TRIM_MEMORY_UI_HIDDEN` while a system-bound service such as `NotificationAccessListener`
     * keeps the process active. Tracking started Activities lets us release hidden UI bitmap caches shortly after
     * every screen goes out of sight, keeping the background working set well below Android 18 soft memory limits.
     */
    private fun registerHiddenUiCacheReclaimer() {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        var startedActivities = 0
        val reclaim = Runnable {
            if (startedActivities == 0) clearHiddenUiCaches()
        }
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityStarted(activity: android.app.Activity) {
                val enteredForeground = startedActivities == 0
                startedActivities++
                handler.removeCallbacks(reclaim)
                if (enteredForeground) {
                    ADPFThermalManager.getInstanceIfCreated()?.onAppForeground()
                }
            }
            override fun onActivityStopped(activity: android.app.Activity) {
                startedActivities = (startedActivities - 1).coerceAtLeast(0)
                if (startedActivities == 0 && !activity.isChangingConfigurations) {
                    handler.removeCallbacks(reclaim)
                    handler.postDelayed(reclaim, HIDDEN_UI_RECLAIM_DELAY_MS)
                    ADPFThermalManager.getInstanceIfCreated()?.onAppBackground()
                }
            }
            override fun onActivityCreated(activity: android.app.Activity, savedInstanceState: android.os.Bundle?) = Unit
            override fun onActivityResumed(activity: android.app.Activity) = Unit
            override fun onActivityPaused(activity: android.app.Activity) = Unit
            override fun onActivitySaveInstanceState(activity: android.app.Activity, outState: android.os.Bundle) = Unit
            override fun onActivityDestroyed(activity: android.app.Activity) = Unit
        })
    }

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
            // Typed searches match the search index's copy of the labels, so it reads the apps again too.
            if (isMainProcess) appEntryPoint.corpusIndexManager().let { if (it.isIndexReady.value) it.reindexApps() }
        }
        if (!isMainProcess) return
        // A new wallpaper's colors, a system light/dark mode switch, or a display-size (density) change reaches this
        // process as a configuration change once in effect. Redraw widgets whenever palette or density changes; under
        // ThemeMode.SYSTEM, widgets already carry native Day/Night RemoteViews so a night-only flip needs no redraw.
        val drawn = widgetPalette
        val palette = DynamicThemeDetector.paletteFingerprint(this)
        val nightNow = com.pixel.intelligentsearch.core.theme.ThemeMode.systemIsDark(newConfig)
        val densityNow = newConfig.densityDpi
        val paletteChanged = drawn != null && palette != drawn
        val nightChanged = widgetNightMode != null && nightNow != widgetNightMode
        val densityChanged = widgetDensityDpi != 0 && densityNow != widgetDensityDpi
        if (drawn == null) {
            widgetPalette = palette
        }
        val needsNightRedraw = nightChanged && run {
            val themeMode = runCatching {
                com.pixel.intelligentsearch.core.theme.ThemeMode.from(SettingsManager.storedPrefs(this)[SettingsManager.THEME])
            }.getOrDefault(com.pixel.intelligentsearch.core.theme.ThemeMode.SYSTEM)
            themeMode != com.pixel.intelligentsearch.core.theme.ThemeMode.SYSTEM
        }
        if (paletteChanged || needsNightRedraw || densityChanged) {
            widgetPalette = palette
            widgetNightMode = nightNow
            widgetDensityDpi = densityNow
            redrawWidgetsForConfigChange(palette.takeIf { paletteChanged })
        } else if (nightChanged) {
            widgetNightMode = nightNow
        }
    }

    private fun redrawWidgetsForConfigChange(newPalette: String?) {
        if (newPalette != null) pendingWidgetPaletteToPersist = newPalette
        widgetRedrawHandler.removeCallbacks(debouncedWidgetRedraw)
        widgetRedrawHandler.postDelayed(debouncedWidgetRedraw, WIDGET_REDRAW_DEBOUNCE_MS)
    }

    @Synchronized
    private fun consumeChangedPalette(): Boolean {
        if (!isMainProcess) return false
        val palette = DynamicThemeDetector.paletteFingerprint(this)
        widgetPalette = palette
        val maintenance = getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE)
        val drawn = maintenance.getString(KEY_WIDGET_PALETTE, null)
        if (drawn == palette) return false
        maintenance.edit { putString(KEY_WIDGET_PALETTE, palette) }
        return drawn != null
    }

    /**
     * The palette may have changed while this process wasn't running (a new wallpaper overnight), and with the Pixel
     * Launcher nothing else redraws the widgets as the process starts: they would keep the old colors for days. Run
     * at every start, and by [WidgetPaletteWatch] when a new palette is set while the process isn't running.
     */
    internal fun redrawWidgetsIfPaletteChanged() {
        if (!consumeChangedPalette()) return
        DynamicThemeDetector.invalidateCache()
        com.pixel.intelligentsearch.feature.widget.clearBitmapCache()
        widgetUpdater.get().updateAll()
    }

    /** Suspend variant used by [WidgetPaletteWatch] so the JobService waits until widgets finish redrawing. */
    internal suspend fun redrawWidgetsIfPaletteChangedSuspend() {
        if (!consumeChangedPalette()) return
        DynamicThemeDetector.invalidateCache()
        com.pixel.intelligentsearch.feature.widget.clearBitmapCache()
        com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider.updateAllWidgetsSuspend(this)
    }

    /**
     * A widget's taps point at other apps as they were when it was drawn, so a tap on a shortcut whose app has since
     * been removed or disabled did nothing. The widgets are drawn again once a burst of changes (an evening of app
     * updates) has been quiet for a moment. An app removed while this process wasn't running went unheard: with the
     * Pixel Launcher the failed tap itself redraws the widgets (WidgetLaunchReceiver); with another home app taps open
     * their targets directly, so there the widgets are drawn once as the process starts.
     */
    private fun redrawWidgetsWhenAppsChange() {
        appScope.get().launch(kotlinx.coroutines.Dispatchers.IO) {
            val changes = multiProfileManager.get().packageChanges
            val heard = if (com.pixel.intelligentsearch.feature.widget.WidgetLaunchReceiver.homeIsPixelLauncher(this@App)) changes else changes.onStart { emit(Unit) }
            heard.collectLatest {
                delay(APPS_SETTLED_MS)
                widgetUpdater.get().updateAll()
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
                val maintenance = getSharedPreferences(MAINTENANCE_PREFS, MODE_PRIVATE)
                if (maintenance.getInt(KEY_LEGACY_CRASH_LOG_VERSION, -1) != BuildConfig.VERSION_CODE) {
                    deleteLegacyCrashLog()
                    maintenance.edit { putInt(KEY_LEGACY_CRASH_LOG_VERSION, BuildConfig.VERSION_CODE) }
                }
                // One-time: fold old setting spellings and the retired DataStore copy into the single store.
                val settings = settingsManager.get()
                settings.migrateToSingleStore()
                settings.startDirectBootMirror()
                if (settings.prefs[SettingsManager.AI_ANSWERS_ENABLED]) {
                    runCatching { getSharedPreferences(com.pixel.intelligentsearch.core.security.AiKeyVault.PREFS_FILE, MODE_PRIVATE) }
                }
                StartupSync.afterUnlock(this@App, currencyRates.get(), appEntryPoint.liveAnswerEngine())
                // A process started only for a widget or the boot receiver shouldn't pay for camera, network and
                // profile registration on the main thread: the night-mode clean-up needs no toggle manager, and the
                // profile manager is built lazily.
                SystemToggleManager.clearLegacyNightModeOverrideIfNeeded(this@App)
                multiProfileManager.get().refreshProfiles()
                redrawWidgetsWhenAppsChange()
                removeRetiredSecretsOnce()
                redrawWidgetsIfPaletteChanged()
                WidgetPaletteWatch.sync(this@App, keepExisting = true)
            } catch (e: Exception) {
                Log.w("AppWarmup", "Background service warm-up non-fatal error", e)
            }
        }
    }
}
