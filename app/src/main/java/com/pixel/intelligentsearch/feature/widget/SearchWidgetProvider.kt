package com.pixel.intelligentsearch.feature.widget

import com.pixel.intelligentsearch.core.util.getApplicationInfoCompat
import com.pixel.intelligentsearch.core.util.resolveActivityCompat
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.widget.WidgetDefaults
import com.pixel.intelligentsearch.core.data.widget.WidgetDesign
import com.pixel.intelligentsearch.core.data.widget.WidgetDesignSettings
import com.pixel.intelligentsearch.core.data.widget.WidgetElementColors
import com.pixel.intelligentsearch.core.data.widget.WidgetSettingsStore
import com.pixel.intelligentsearch.core.occasion.Occasion
import com.pixel.intelligentsearch.core.security.SafeWebLaunch
import com.pixel.intelligentsearch.feature.search.webSearchLaunch
import com.pixel.intelligentsearch.feature.search.webSearchTarget
import android.app.PendingIntent
import android.app.SearchManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.os.TransactionTooLargeException
import android.util.Log
import android.util.SizeF
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import androidx.core.os.BundleCompat
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.feature.search.BarOrigin
import com.pixel.intelligentsearch.core.theme.DynamicThemeDetector
import com.pixel.intelligentsearch.core.theme.SearchIconColors
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

/**
 * Modernized AppWidgetProvider for Intelligent Search.
 * Fully compliant with Android 12+ (API 31) through Android 17 (Canary ZP11 / API 37).
 *
 * Implements:
 * - Multi-tier responsive RemoteViews breakpoints (Ultra-compact, Compact, Standard, Expanded)
 * - Material You dynamic color extraction & M3 HCT tonal harmonization
 * - Density-aware vector bitmap caching for foldable and multi-density displays
 * - Full accessibility and TalkBack dynamic content descriptions
 * - Trampoline-free, secure pending intent execution
 */
@AndroidEntryPoint
open class SearchWidgetProvider : AppWidgetProvider() {

    open val forcedIsMaterial: Boolean? = null

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        // This receiver is exported (the launcher binds widgets through it), so it ignores custom actions any
        // app could send to force redraws; only an app update, or the clock, time zone or language changing
        // (broadcasts only the system can send), triggers a full refresh here. (Wallpaper and configuration
        // broadcasts are never delivered to manifest receivers.)
        when (intent.action) {
            AppWidgetManager.ACTION_APPWIDGET_UPDATE -> {
                (context.applicationContext as? com.pixel.intelligentsearch.App)?.ensureFullWarmup()
            }
            Intent.ACTION_MY_PACKAGE_REPLACED -> {
                (context.applicationContext as? com.pixel.intelligentsearch.App)?.ensureFullWarmup()
                DynamicThemeDetector.invalidateCache()
                clearBitmapCache()
                WidgetIntents.invalidateCaches()
                WidgetLaunchReceiver.clearHomeCache()
                dispatchDoodleAndUpdateAll(context)
            }
            // Which doodle the G shows depends on the date where the phone is, and some doodles on its region
            // (the language setting's country).
            Intent.ACTION_TIME_CHANGED, Intent.ACTION_TIMEZONE_CHANGED, Intent.ACTION_LOCALE_CHANGED -> {
                (context.applicationContext as? com.pixel.intelligentsearch.App)?.ensureFullWarmup()
                dispatchDoodleAndUpdateAll(context)
            }
        }
    }

    internal fun interface PendingBroadcastHandle {
        fun finish()
    }

    internal open fun acquireAsyncHandle(): PendingBroadcastHandle? {
        val pendingResult = goAsync() ?: return null
        return PendingBroadcastHandle { pendingResult.finish() }
    }

    private fun dispatchDoodleAndUpdateAll(context: Context) {
        val handle = acquireAsyncHandle()
        if (handle != null) {
            val finished = AtomicBoolean(false)
            val guarded = PendingBroadcastHandle {
                if (finished.compareAndSet(false, true)) runCatching { handle.finish() }
            }
            val appContext = context.applicationContext ?: context
            val handedOff = AtomicBoolean(false)
            try {
                val job = context.appEntryPoint.applicationScope().launch(Dispatchers.IO) {
                    try {
                        runCatching { WidgetDoodles.scheduleNextChange(appContext) }
                        if (handedOff.compareAndSet(false, true)) {
                            updateAllWidgetsInternal(appContext, guarded)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.e(TAG, "Error handling broadcast in onReceive", e)
                    } finally {
                        if (!handedOff.get()) guarded.finish()
                    }
                }
                job.invokeOnCompletion { if (!handedOff.get()) guarded.finish() }
            } catch (e: Throwable) {
                if (!handedOff.get()) guarded.finish()
                Log.e(TAG, "Failed to dispatch broadcast widget update", e)
            }
        } else {
            // Direct invocation outside system broadcast dispatch (e.g. unit tests) runs synchronously.
            WidgetDoodles.scheduleNextChange(context)
            updateAllWidgets(context, null)
        }
    }

    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        (context.applicationContext as? com.pixel.intelligentsearch.App)?.ensureFullWarmup()
        // Placed while the app was already running: watch the palette from now, not from the next start.
        val handle = acquireAsyncHandle()
        if (handle != null) {
            launchAsyncBroadcast(
                context = context,
                handle = handle,
                errorMessage = "Error syncing widget watches in onEnabled"
            ) { appContext ->
                com.pixel.intelligentsearch.WidgetPaletteWatch.sync(appContext, keepExisting = true)
                WidgetDoodles.scheduleNextChange(appContext, keepExisting = true)
            }
        } else {
            com.pixel.intelligentsearch.WidgetPaletteWatch.sync(context, keepExisting = true)
            WidgetDoodles.scheduleNextChange(context, keepExisting = true)
        }
    }

    override fun onDisabled(context: Context) {
        super.onDisabled(context)
        val handle = acquireAsyncHandle()
        if (handle != null) {
            launchAsyncBroadcast(
                context = context,
                handle = handle,
                errorMessage = "Error syncing widget watches in onDisabled"
            ) { appContext ->
                com.pixel.intelligentsearch.WidgetPaletteWatch.sync(appContext, keepExisting = true)
                if (!com.pixel.intelligentsearch.WidgetPaletteWatch.anyPlaced(appContext)) {
                    com.pixel.intelligentsearch.AppJob.DOODLE_CHANGE.cancel(appContext)
                }
            }
        } else {
            com.pixel.intelligentsearch.WidgetPaletteWatch.sync(context, keepExisting = true)
            if (!com.pixel.intelligentsearch.WidgetPaletteWatch.anyPlaced(context)) {
                com.pixel.intelligentsearch.AppJob.DOODLE_CHANGE.cancel(context)
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        super.onDeleted(context, appWidgetIds)
        for (id in appWidgetIds) {
            lastDrawnWidgetState.remove(id)
        }
    }

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        val handle = acquireAsyncHandle()
        launchAsyncBroadcast(
            context = context,
            handle = handle,
            errorMessage = "Error updating widgets in onUpdate"
        ) { appContext ->
            runSerializedUpdate {
                WidgetDoodles.scheduleNextChange(appContext, keepExisting = true)
                updateWidgetsSync(appContext, appWidgetManager, appWidgetIds, forcedIsMaterial)
            }
        }
    }

    override fun onAppWidgetOptionsChanged(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetId: Int,
        newOptions: Bundle
    ) {
        val hostSizes = extractHostSizes(newOptions)
        val newMask = bucketMaskFromSizes(hostSizes)
        val newIsSearchBox = isSearchBoxCategory(newOptions)
        val prev = lastDrawnWidgetState[appWidgetId]
        val materialFixedByProvider = forcedIsMaterial != null || this is SearchBoxWidgetProvider

        if (prev != null) {
            val bucketsCovered = (prev.bucketMask and newMask) == newMask
            val materialMatches = forcedIsMaterial == null || prev.isMaterialYou == forcedIsMaterial
            val categoryUnchanged = materialFixedByProvider || prev.isSearchBoxCategory == newIsSearchBox
            if (bucketsCovered && materialMatches && categoryUnchanged) return
        } else if (materialFixedByProvider && hostSizes.isEmpty()) {
            return
        }

        val handle = acquireAsyncHandle()
        launchAsyncBroadcast(
            context = context,
            handle = handle,
            errorMessage = "Error updating widget options"
        ) { appContext ->
            runSerializedUpdate {
                updateWidgetsSync(
                    context = appContext,
                    appWidgetManager = appWidgetManager,
                    appWidgetIds = intArrayOf(appWidgetId),
                    forcedIsMaterial = forcedIsMaterial,
                    snapshot = WidgetUpdateSnapshot.create(appContext, SettingsManager.storedPrefs(appContext)),
                    preResolvedOptions = newOptions
                )
            }
        }
    }

    companion object {
        private const val TAG = "SearchWidgetProvider"

        fun resolveIsMaterialYou(
            appWidgetManager: AppWidgetManager?,
            appWidgetId: Int,
            forcedIsMaterial: Boolean?,
            widgetThemeStyle: String?,
            options: Bundle? = null
        ): Boolean {
            if (forcedIsMaterial != null) {
                return forcedIsMaterial
            }

            val providerClassName = try {
                appWidgetManager?.getAppWidgetInfo(appWidgetId)?.provider?.className
            } catch (_: Throwable) {
                null
            }

            // 1. Dedicated Material Search Bar from widget selector is ALWAYS Material
            if (providerClassName == SearchWidgetMaterialProvider::class.java.name) {
                return true
            }

            // The launcher's own search bar follows the design saved in Widget Customization. Pixel Launcher binds
            // it with no options, so it is known only by its provider (see SearchBoxWidgetProvider).
            if (providerClassName == SearchBoxWidgetProvider::class.java.name) {
                return isMaterialStyle(widgetThemeStyle)
            }

            // 2. Identify if this widget is the dedicated SearchBox (Default search engine / ADB bar)
            val widgetOpts = options ?: try {
                appWidgetManager?.getAppWidgetOptions(appWidgetId)
            } catch (_: Throwable) {
                null
            }
            val hostCat = widgetOpts?.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, -1) ?: -1
            val isSearchBox = hostCat > 0 && ((hostCat and AppWidgetProviderInfo.WIDGET_CATEGORY_SEARCHBOX) != 0)

            if (isSearchBox) {
                // The search bar set on Pixel via ADB or Default search provider
                // dynamically follows the user's choice in Widget Customization!
                return isMaterialStyle(widgetThemeStyle)
            }

            // 3. Regular home screen widget from Android Widget Selector (SearchWidgetProvider):
            if (providerClassName == SearchWidgetProvider::class.java.name) {
                return false
            }

            // 4. Fallback when neither provider info nor host category is available (e.g. unit tests):
            return isMaterialStyle(widgetThemeStyle)
        }

        /** Whether [widgetThemeStyle] (the design last saved in Widget Customization) is the Material design. */
        internal fun isMaterialStyle(widgetThemeStyle: String?): Boolean =
            widgetThemeStyle == "Material You (Minimal)" || widgetThemeStyle == "Material Design"

        // Slot identifiers for bit-shifted unique request codes
        private const val SLOT_PILL = 0
        private const val SLOT_G_LOGO = 1
        private const val SLOT_CIRCLE = 3
        private const val SLOT_SHORTCUT_0 = 4

        internal fun getWidgetRequestCode(appWidgetId: Int, slot: Int): Int {
            return (appWidgetId shl 4) or (slot and 0x0F)
        }

        internal fun getPendingIntentActivityOptions(context: Context): Bundle? {
            return try {
                BackgroundLaunchOptions.forCreator(context).toBundle()
            } catch (e: Exception) {
                Log.w(TAG, "Widget launch options unavailable", e)
                null
            }
        }

        private const val UPDATE_ALL_DEBOUNCE_MS = 100L
        /** Single per-process mutex serializing all widget render/push paths so older renders never overwrite newer ones. */
        private val updateCoordinatorMutex = Mutex()
        private val updateAllLock = Any()
        private var updateAllJob: Job? = null
        private var updateAllGeneration: Long = 0L
        private val pendingBroadcastHandles = mutableListOf<Pair<Long, PendingBroadcastHandle>>()

        internal suspend fun <T> runSerializedUpdate(block: suspend () -> T): T =
            withContext(Dispatchers.IO) {
                updateCoordinatorMutex.withLock {
                    block()
                }
            }

        internal fun launchAsyncBroadcast(
            context: Context,
            handle: PendingBroadcastHandle?,
            errorMessage: String,
            scopeProvider: () -> CoroutineScope = { context.appEntryPoint.applicationScope() },
            block: suspend (Context) -> Unit
        ) {
            val appContext = context.applicationContext ?: context
            val finished = AtomicBoolean(false)
            fun finishOnce() {
                if (handle != null && finished.compareAndSet(false, true)) {
                    runCatching { handle.finish() }
                }
            }
            try {
                val scope = scopeProvider()
                if (!scope.isActive) {
                    finishOnce()
                    return
                }
                val job = scope.launch(Dispatchers.IO) {
                    try {
                        block(appContext)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Throwable) {
                        Log.e(TAG, errorMessage, e)
                    } finally {
                        finishOnce()
                    }
                }
                // Covers an already-cancelled CoroutineScope where the coroutine body never runs.
                job.invokeOnCompletion { finishOnce() }
            } catch (e: Throwable) {
                Log.e(TAG, errorMessage, e)
                finishOnce()
            }
        }

        /**
         * Per-batch snapshot eliminating redundant PackageManager, dynamic theme, shortcut intent, TalkBack label,
         * and SharedPreferences queries across multiple widgets, day/night pairs, responsive widths, and previews.
         */
        private class WidgetUpdateSnapshot(
            val context: Context,
            val prefs: SharedPreferences,
            val themeMode: ThemeMode,
            val isDark: Boolean,
            val widgetThemeStyle: String,
            val isPixelLauncher: Boolean,
            private var cachedLightColors: DynamicThemeDetector.ResolvedWidgetColors? = null,
            private var cachedDarkColors: DynamicThemeDetector.ResolvedWidgetColors? = null
        ) {
            val lightColors: DynamicThemeDetector.ResolvedWidgetColors
                get() = cachedLightColors ?: resolveColorsForTheme(context, themeMode, isDark = false)
                    .also { cachedLightColors = it }

            val darkColors: DynamicThemeDetector.ResolvedWidgetColors
                get() = cachedDarkColors ?: resolveColorsForTheme(context, themeMode, isDark = true)
                    .also { cachedDarkColors = it }

            fun colorsFor(dark: Boolean): DynamicThemeDetector.ResolvedWidgetColors =
                if (dark) darkColors else lightColors

            private data class SettingsKey(
                val design: WidgetDesign,
                val primaryColor: Int,
                val isDynamicActive: Boolean
            )

            private val settingsStore = WidgetSettingsStore(prefs)
            private val designSettings = HashMap<SettingsKey, WidgetDesignSettings>(4)
            private var cachedIconAccentsTrue: SearchIconColors.Accents? = null
            private var cachedIconAccentsFalse: SearchIconColors.Accents? = null
            private var cachedVoiceIntent: Intent? = null
            private val shortcutIntents = HashMap<String, Intent>()
            private val circleIntents = HashMap<String, Intent>()
            private val shortcutDescriptions = HashMap<String, String>()
            private val configs = arrayOfNulls<WidgetDesignConfig>(4)
            private var activityOptionsResolved = false
            private var cachedActivityOptions: Bundle? = null
            private var cachedCustomShortcutPrefs: List<String?>? = null
            private var cachedLightEditorPageColor: Int? = null
            private var cachedDarkEditorPageColor: Int? = null

            fun loadDesignSettings(
                design: WidgetDesign,
                widgetColors: DynamicThemeDetector.ResolvedWidgetColors
            ): WidgetDesignSettings = designSettings.getOrPut(
                SettingsKey(design, widgetColors.primary, widgetColors.isDynamicActive)
            ) {
                settingsStore.load(design, WidgetDefaults(widgetColors.primary, widgetColors.isDynamicActive))
            }

            fun iconAccents(flag: Boolean): SearchIconColors.Accents {
                if (themeMode.isFullChristmas) {
                    val c = colorsFor(dark = !flag)
                    return SearchIconColors.Accents(c.primary, c.secondary, c.tertiary)
                }
                return if (flag) {
                    cachedIconAccentsTrue ?: SearchIconColors.themeAccents(context, true).also { cachedIconAccentsTrue = it }
                } else {
                    cachedIconAccentsFalse ?: SearchIconColors.themeAccents(context, false).also { cachedIconAccentsFalse = it }
                }
            }

            fun getOrResolveConfig(isMaterialYou: Boolean, dark: Boolean): WidgetDesignConfig {
                val idx = (if (isMaterialYou) 2 else 0) or (if (dark) 1 else 0)
                return configs[idx] ?: resolveWidgetConfig(
                    context = context,
                    prefs = prefs,
                    isMaterialYou = isMaterialYou,
                    isDark = dark,
                    widgetColors = colorsFor(dark),
                    snapshot = this
                ).also { configs[idx] = it }
            }

            fun voiceSearchIntent(): Intent =
                cachedVoiceIntent ?: getVoiceSearchIntent(context).also { cachedVoiceIntent = it }

            fun shortcutIntent(name: String): Intent =
                shortcutIntents.getOrPut(name) { getShortcutIntent(context, name) }

            fun circleActionIntent(actionIconStr: String): Intent =
                circleIntents.getOrPut(actionIconStr) {
                    circleActionTargetIntent(context, actionIconStr)
                }

            fun shortcutDescription(key: String): String =
                shortcutDescriptions.getOrPut(key) { getShortcutDescription(context, key, prefs) }

            fun activityOptions(): Bundle? {
                if (!activityOptionsResolved) {
                    cachedActivityOptions = getPendingIntentActivityOptions(context)
                    activityOptionsResolved = true
                }
                return cachedActivityOptions
            }

            fun customShortcutPrefs(): List<String?> =
                cachedCustomShortcutPrefs ?: listOf(
                    prefs.getString("Weather_custom_type", null),
                    prefs.getString("Weather_custom_value", null),
                    prefs.getString("Sports_custom_type", null),
                    prefs.getString("Sports_custom_value", null),
                    prefs.getString("Dictionary_custom_type", null),
                    prefs.getString("Dictionary_custom_value", null)
                ).also { cachedCustomShortcutPrefs = it }

            fun editorPage(dark: Boolean): Int = if (dark) {
                cachedDarkEditorPageColor ?: editorPageColor(context, true, themeMode).also { cachedDarkEditorPageColor = it }
            } else {
                cachedLightEditorPageColor ?: editorPageColor(context, false, themeMode).also { cachedLightEditorPageColor = it }
            }

            companion object {
                fun create(
                    context: Context,
                    prefs: SharedPreferences,
                    preResolvedIsDark: Boolean? = null,
                    preResolvedColors: DynamicThemeDetector.ResolvedWidgetColors? = null
                ): WidgetUpdateSnapshot {
                    val themeMode = ThemeMode.resolve(prefs)
                    val isDark = preResolvedIsDark
                        ?: themeMode.isDark(ThemeMode.systemIsDark(context.resources.configuration))
                    val light = when {
                        preResolvedColors != null && !isDark && !themeMode.isFullChristmas -> preResolvedColors
                        themeMode.followsSystemDark || !isDark -> resolveColorsForTheme(context, themeMode, isDark = false)
                        else -> null
                    }
                    val dark = when {
                        preResolvedColors != null && isDark && !themeMode.isFullChristmas -> preResolvedColors
                        themeMode.followsSystemDark || isDark -> resolveColorsForTheme(context, themeMode, isDark = true)
                        else -> null
                    }
                    return WidgetUpdateSnapshot(
                        context = context,
                        prefs = prefs,
                        themeMode = themeMode,
                        isDark = isDark,
                        widgetThemeStyle = prefs[SettingsManager.WIDGET_THEME_STYLE],
                        isPixelLauncher = WidgetLaunchReceiver.homeIsPixelLauncher(context),
                        cachedLightColors = light,
                        cachedDarkColors = dark
                    )
                }
            }
        }

        /** Reuses immutable [PendingIntent] tokens across the 4 responsive widths of a single [appWidgetId]. */
        private class WidgetSlotPendingIntents(
            private val appWidgetId: Int,
            private val snapshot: WidgetUpdateSnapshot,
            private val doodle: Occasion?
        ) {
            private var mainPi: PendingIntent? = null
            private var doodlePi: PendingIntent? = null
            private var circlePi: PendingIntent? = null
            private val shortcutPis = arrayOfNulls<PendingIntent>(4)

            fun main(config: WidgetDesignConfig? = null): PendingIntent = mainPi ?: overlayPendingIntent(
                context = snapshot.context,
                requestCode = getWidgetRequestCode(appWidgetId, SLOT_PILL),
                intent = mainSearchIntent(snapshot.context, snapshot.prefs, appWidgetId).withBarShape(config),
                isPixelLauncher = snapshot.isPixelLauncher,
                activityOptions = snapshot.activityOptions(),
                hasActivityOptions = true
            ).also { mainPi = it }

            fun doodle(): PendingIntent {
                val occasion = doodle ?: return main()
                return doodlePi ?: overlayPendingIntent(
                    context = snapshot.context,
                    requestCode = getWidgetRequestCode(appWidgetId, SLOT_G_LOGO),
                    intent = doodleSearchIntent(snapshot.context, snapshot.prefs, appWidgetId, occasion),
                    isPixelLauncher = snapshot.isPixelLauncher,
                    activityOptions = snapshot.activityOptions(),
                    hasActivityOptions = true
                ).also { doodlePi = it }
            }

            fun shortcut(index: Int, item: ActiveShortcutItem): PendingIntent =
                shortcutPis[index] ?: run {
                    val slotCode = SLOT_SHORTCUT_0 + index
                    val targetIntent = Intent(item.intent).apply {
                        identifier = "widget_${appWidgetId}_slot_$slotCode"
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
                    overlayPendingIntent(
                        context = snapshot.context,
                        requestCode = getWidgetRequestCode(appWidgetId, slotCode),
                        intent = targetIntent,
                        isPixelLauncher = snapshot.isPixelLauncher,
                        activityOptions = snapshot.activityOptions(),
                        hasActivityOptions = true
                    ).also { shortcutPis[index] = it }
                }

            fun circle(actionIconStr: String): PendingIntent =
                circlePi ?: run {
                    val circleActionIntent = Intent(snapshot.circleActionIntent(actionIconStr)).apply {
                        identifier = "widget_${appWidgetId}_slot_circle"
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (actionIconStr == "Discover Page") {
                            flags = flags and Intent.FLAG_ACTIVITY_NO_ANIMATION.inv()
                        } else {
                            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        }
                    }
                    overlayPendingIntent(
                        context = snapshot.context,
                        requestCode = getWidgetRequestCode(appWidgetId, SLOT_CIRCLE),
                        intent = circleActionIntent,
                        isPixelLauncher = snapshot.isPixelLauncher,
                        activityOptions = snapshot.activityOptions(),
                        hasActivityOptions = true
                    ).also { circlePi = it }
                }
        }

        /**
         * Redraws every search bar widget, of each design, from the saved design and theme, so a design saved in Widget
         * Customization or a theme change reaches them all. Then the Android 15+ widget picker's previews.
         * Coalesces rapid bursts within [UPDATE_ALL_DEBOUNCE_MS] and serializes all renders through
         * [updateCoordinatorMutex] so concurrent triggers never race on [AppWidgetManager.updateAppWidget].
         */
        fun updateAllWidgets(context: Context, pendingResult: android.content.BroadcastReceiver.PendingResult? = null) {
            val handle = pendingResult?.let { pr -> PendingBroadcastHandle { pr.finish() } }
            updateAllWidgetsInternal(context, handle)
        }

        /** Awaits any debounced [updateAllWidgets] job currently scheduled or running. */
        @androidx.annotation.VisibleForTesting
        internal suspend fun awaitPendingUpdates() {
            while (true) {
                val job = synchronized(updateAllLock) { updateAllJob } ?: return
                job.join()
            }
        }

        internal fun updateAllWidgetsInternal(
            context: Context,
            handle: PendingBroadcastHandle? = null,
            scopeProvider: () -> CoroutineScope = { context.appEntryPoint.applicationScope() }
        ) {
            val appContext = context.applicationContext ?: context
            val guardedHandle = handle?.let { raw ->
                val done = AtomicBoolean(false)
                PendingBroadcastHandle {
                    if (done.compareAndSet(false, true)) runCatching { raw.finish() }
                }
            }
            val scope = try {
                scopeProvider()
            } catch (e: Throwable) {
                guardedHandle?.finish()
                Log.e(TAG, "Failed to obtain application scope for widget update", e)
                return
            }
            var generation = 0L
            val launchedJob: Job? = try {
                synchronized(updateAllLock) {
                    generation = ++updateAllGeneration
                    if (guardedHandle != null) {
                        pendingBroadcastHandles.add(generation to guardedHandle)
                    }
                    updateAllJob?.cancel()
                    val myGen = generation
                    scope.launch(Dispatchers.IO) {
                        var executed = false
                        try {
                            delay(UPDATE_ALL_DEBOUNCE_MS)
                            withContext(NonCancellable) {
                                executed = true
                                updateAllWidgetsSuspend(appContext)
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            Log.e(TAG, "Failed to update all widgets asynchronously", e)
                        } finally {
                            finishPendingHandles(myGen, includeOlderOnly = executed)
                        }
                    }.also { updateAllJob = it }
                }
            } catch (e: Throwable) {
                finishPendingHandles(generation, includeOlderOnly = false)
                guardedHandle?.finish()
                Log.e(TAG, "Failed to launch debounced widget update", e)
                null
            }
            launchedJob?.invokeOnCompletion {
                finishPendingHandles(generation, includeOlderOnly = false)
            }
        }

        private fun finishPendingHandles(generation: Long, includeOlderOnly: Boolean) {
            val toFinish = synchronized(updateAllLock) {
                val isLatest = updateAllGeneration == generation
                if (isLatest) {
                    updateAllJob = null
                }
                if (!includeOlderOnly && !isLatest) {
                    emptyList()
                } else {
                    val ready = ArrayList<PendingBroadcastHandle>()
                    val iter = pendingBroadcastHandles.iterator()
                    while (iter.hasNext()) {
                        val (gen, handle) = iter.next()
                        if (gen <= generation) {
                            ready.add(handle)
                            iter.remove()
                        }
                    }
                    ready
                }
            }
            for (handle in toFinish) {
                handle.finish()
            }
        }

        /**
         * Suspending counterpart of [updateAllWidgets] executing serially on [Dispatchers.IO], so background jobs
         * can await completion before rescheduling or finishing without racing with receiver-driven updates.
         */
        suspend fun updateAllWidgetsSuspend(context: Context) = runSerializedUpdate {
            val appContext = context.applicationContext ?: context
            val appWidgetManager = AppWidgetManager.getInstance(appContext) ?: return@runSerializedUpdate

            val providers = listOf(
                SearchWidgetProvider::class.java,
                SearchWidgetMaterialProvider::class.java,
                SearchBoxWidgetProvider::class.java
            )
            val placedByProvider = ArrayList<Pair<Class<out SearchWidgetProvider>, IntArray>>(providers.size)
            for (providerClass in providers) {
                try {
                    val componentName = ComponentName(appContext, providerClass)
                    val appWidgetIds = appWidgetManager.getAppWidgetIds(componentName)
                    if (appWidgetIds != null && appWidgetIds.isNotEmpty()) {
                        placedByProvider.add(providerClass to appWidgetIds)
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Provider query failed for ${providerClass.simpleName}", e)
                }
            }

            if (placedByProvider.isEmpty() && Build.VERSION.SDK_INT < 35) {
                return@runSerializedUpdate
            }

            val prefs = SettingsManager.storedPrefs(appContext)
            val snapshot = WidgetUpdateSnapshot.create(appContext, prefs)

            for ((providerClass, appWidgetIds) in placedByProvider) {
                try {
                    val forcedIsMaterial = when (providerClass) {
                        SearchWidgetMaterialProvider::class.java -> true
                        else -> null
                    }
                    updateWidgetsSync(appContext, appWidgetManager, appWidgetIds, forcedIsMaterial, snapshot)
                } catch (e: Throwable) {
                    Log.w(TAG, "Widget update failed for ${providerClass.simpleName}", e)
                }
            }

            // Android 15+ (API 35) / Android 16 / Android 17 (Canary ZP11 / API 37)
            // Push dynamic personalized previews to system widget picker
            if (Build.VERSION.SDK_INT >= 35) {
                updateWidgetPickerPreviewsInternal(
                    context = appContext,
                    prefs = prefs,
                    isDark = snapshot.isDark,
                    widgetColors = snapshot.colorsFor(snapshot.isDark),
                    snapshot = snapshot
                ) { provider, preview ->
                    appWidgetManager.setWidgetPreview(provider, AppWidgetProviderInfo.WIDGET_CATEGORY_HOME_SCREEN, preview)
                }
            }
        }

        /**
         * What each widget's picker preview was drawn from when the picker last took it, by provider class name. Kept
         * in memory only, so a new process (after an app update, say) pushes the previews once more.
         */
        internal val publishedPreviews = ConcurrentHashMap<String, List<Any?>>()

        /**
         * Gives the Android 15+ widget picker a preview of each widget as the user has styled it. The picker takes
         * only a few previews an hour and refuses the rest, so a widget's preview is pushed only when what it's drawn
         * from has changed since the picker last took one, and a refused one is pushed again on the next redraw.
         * [publish] hands a preview to the picker and says whether it was taken.
         */
        internal fun updateWidgetPickerPreviews(
            context: Context,
            prefs: SharedPreferences,
            isDark: Boolean,
            widgetColors: DynamicThemeDetector.ResolvedWidgetColors,
            publish: (ComponentName, RemoteViews) -> Boolean
        ) = updateWidgetPickerPreviewsInternal(context, prefs, isDark, widgetColors, snapshot = null, publish = publish)

        private fun updateWidgetPickerPreviewsInternal(
            context: Context,
            prefs: SharedPreferences,
            isDark: Boolean,
            widgetColors: DynamicThemeDetector.ResolvedWidgetColors,
            snapshot: WidgetUpdateSnapshot?,
            publish: (ComponentName, RemoteViews) -> Boolean
        ) {
            val batchSnapshot = snapshot ?: WidgetUpdateSnapshot.create(
                context = context,
                prefs = prefs,
                preResolvedIsDark = isDark,
                preResolvedColors = widgetColors
            )
            for (design in WidgetDesign.entries) {
                val isMaterialYou = design == WidgetDesign.MATERIAL
                val provider = if (isMaterialYou) SearchWidgetMaterialProvider::class.java else SearchWidgetProvider::class.java
                try {
                    val inputs = previewInputs(context, design, widgetColors, batchSnapshot)
                    if (publishedPreviews[provider.name] == inputs) continue
                    // No doodle: the picker keeps its preview long after the holiday is over.
                    val preview = buildPickerPreview(context, prefs, isMaterialYou, isDark, widgetColors, batchSnapshot)
                    if (publish(ComponentName(context, provider), preview)) {
                        publishedPreviews[provider.name] = inputs
                    } else {
                        Log.w(TAG, "The widget picker refused the ${provider.simpleName} preview (rate limited); pushing it again next redraw")
                    }
                } catch (e: Throwable) {
                    Log.w(TAG, "Couldn't update the ${provider.simpleName} widget picker preview", e)
                }
            }
        }

        /** Everything a picker preview of [design] is drawn from, so an unchanged widget isn't pushed again. */
        private fun previewInputs(
            context: Context,
            design: WidgetDesign,
            widgetColors: DynamicThemeDetector.ResolvedWidgetColors,
            snapshot: WidgetUpdateSnapshot
        ): List<Any?> {
            val themeMode = snapshot.themeMode
            return if (themeMode.followsSystemDark) {
                // Day/night previews carry both light and dark variants in one RemoteViews, so toggling system
                // dark mode produces an identical preview and must not burn setWidgetPreview rate quota.
                val lightColors = snapshot.lightColors
                val darkColors = snapshot.darkColors
                listOf(
                    themeMode,
                    snapshot.loadDesignSettings(design, lightColors),
                    snapshot.loadDesignSettings(design, darkColors),
                    lightColors,
                    darkColors,
                    context.resources.displayMetrics.densityDpi,
                    // A shortcut set to open an app or a website is described by that app or site.
                    snapshot.customShortcutPrefs()
                )
            } else {
                listOf(
                    themeMode,
                    snapshot.loadDesignSettings(design, widgetColors),
                    widgetColors,
                    context.resources.displayMetrics.densityDpi,
                    // A shortcut set to open an app or a website is described by that app or site.
                    snapshot.customShortcutPrefs()
                )
            }
        }

        fun updateWidgetsAsync(
            context: Context,
            appWidgetIds: IntArray,
            forcedIsMaterial: Boolean? = null,
            pendingResult: android.content.BroadcastReceiver.PendingResult? = null
        ) {
            val handle = pendingResult?.let { pr -> PendingBroadcastHandle { pr.finish() } }
            launchAsyncBroadcast(
                context = context,
                handle = handle,
                errorMessage = "Failed to update widgets asynchronously"
            ) { appContext ->
                runSerializedUpdate {
                    val appWidgetManager = AppWidgetManager.getInstance(appContext) ?: return@runSerializedUpdate
                    updateWidgetsSync(appContext, appWidgetManager, appWidgetIds, forcedIsMaterial)
                }
            }
        }

        internal data class ActiveShortcutItem(
            val slotKey: String,
            val actionName: String,
            val iconRes: Int,
            val intent: Intent
        )

        /**
         * Encapsulates all resolved design and dynamic color attributes for widget rendering.
         */
        internal data class WidgetDesignConfig(
            val isMaterialYou: Boolean,
            val rimColorOpaque: Int,
            val pillColorOpaque: Int,
            val circleColorOpaque: Int,
            /** How see-through the outline, pill and circle are drawn, as one group ([WidgetColorRules.backdropAlphas]). */
            val backdrop: WidgetColorRules.BackdropAlphas,
            val showGIcon: Boolean,
            /** Whether the G is Google's four-color one: the System G style, or the Custom style with Keep System G. */
            val useOriginalG: Boolean,
            /** The Accented G style's G, mic, shortcuts and circle icon. */
            val themePColor: Int,
            /** What the Material G style's icons are worked out from, the search overlay's way ([SearchIconColors]). */
            val iconAccents: SearchIconColors.Accents,
            val effectiveIconTheme: String,
            val actionIconStr: String,
            val allActiveItems: List<ActiveShortcutItem>,
            val isPillLight: Boolean,
            /** The Custom G style's color for each element as drawn (see [WidgetColorRules.customIconColors]). */
            val customIcons: WidgetElementColors,
            /** The Custom subtheme's bar, themed from its seed; null for the theme-colored subthemes. */
            val customBar: WidgetColorRules.CustomBarColors? = null,
            /** The bar's outline, height and corners. */
            val shape: WidgetBarShape,
            /** The System G style's plain icon color on this pill. */
            val plainIconTint: Int
        )

        fun updateWidgetsSync(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            forcedIsMaterial: Boolean? = null
        ) = updateWidgetsSync(
            context = context,
            appWidgetManager = appWidgetManager,
            appWidgetIds = appWidgetIds,
            forcedIsMaterial = forcedIsMaterial,
            snapshot = WidgetUpdateSnapshot.create(context, SettingsManager.storedPrefs(context))
        )

        private const val BIT_ULTRA_COMPACT = 1 shl 0
        private const val BIT_COMPACT = 1 shl 1
        private const val BIT_STANDARD = 1 shl 2
        private const val BIT_EXPANDED = 1 shl 3
        private const val ALL_BUCKETS_MASK = BIT_ULTRA_COMPACT or BIT_COMPACT or BIT_STANDARD or BIT_EXPANDED

        private data class DrawnWidgetState(
            val isMaterialYou: Boolean,
            val isSearchBoxCategory: Boolean,
            val bucketMask: Int
        )

        private val lastDrawnWidgetState = ConcurrentHashMap<Int, DrawnWidgetState>()

        private fun isSearchBoxCategory(options: Bundle?): Boolean {
            val hostCat = options?.getInt(AppWidgetManager.OPTION_APPWIDGET_HOST_CATEGORY, -1) ?: -1
            return hostCat > 0 && ((hostCat and AppWidgetProviderInfo.WIDGET_CATEGORY_SEARCHBOX) != 0)
        }

        private fun extractHostSizes(options: Bundle?): List<SizeF> {
            if (options == null) return emptyList()
            return runCatching {
                BundleCompat.getParcelableArrayList(
                    options,
                    AppWidgetManager.OPTION_APPWIDGET_SIZES,
                    SizeF::class.java
                )
            }.getOrNull()?.filter { it.width > 0f && it.height > 0f }.orEmpty()
        }

        private fun bucketMaskFromSizes(sizes: List<SizeF>): Int {
            if (sizes.isEmpty()) return ALL_BUCKETS_MASK
            var mask = 0
            for (size in sizes) {
                mask = mask or when {
                    size.width >= EXPANDED_WIDTH.width -> BIT_EXPANDED
                    size.width >= STANDARD_WIDTH.width -> BIT_STANDARD
                    size.width >= COMPACT_WIDTH.width -> BIT_COMPACT
                    else -> BIT_ULTRA_COMPACT
                }
            }
            return if (mask == 0) ALL_BUCKETS_MASK else mask
        }

        private fun widthsForMask(mask: Int): List<SizeF> {
            if (mask == ALL_BUCKETS_MASK) return ALL_RESPONSIVE_WIDTHS
            val widths = ArrayList<SizeF>(4)
            if ((mask and BIT_ULTRA_COMPACT) != 0) widths.add(ULTRA_COMPACT_WIDTH)
            if ((mask and BIT_COMPACT) != 0) widths.add(COMPACT_WIDTH)
            if ((mask and BIT_STANDARD) != 0) widths.add(STANDARD_WIDTH)
            if ((mask and BIT_EXPANDED) != 0) widths.add(EXPANDED_WIDTH)
            return if (widths.isEmpty()) ALL_RESPONSIVE_WIDTHS else widths
        }

        private fun updateWidgetsSync(
            context: Context,
            appWidgetManager: AppWidgetManager,
            appWidgetIds: IntArray,
            forcedIsMaterial: Boolean?,
            snapshot: WidgetUpdateSnapshot,
            preResolvedOptions: Bundle? = null
        ) {
            val prefs = snapshot.prefs
            val widgetThemeStyle = snapshot.widgetThemeStyle
            val buildViews: (Int, Boolean, List<SizeF>) -> Map<SizeF, RemoteViews> = if (snapshot.themeMode.followsSystemDark) {
                ({ id, isMaterial, widths ->
                    buildDayNightResponsiveViews(context, prefs, id, isMaterial, snapshot, widths = widths)
                })
            } else {
                ({ id, isMaterial, widths ->
                    buildResponsiveViews(context, prefs, id, isMaterial, snapshot, widths = widths)
                })
            }

            for (appWidgetId in appWidgetIds) {
                try {
                    val options = if (preResolvedOptions != null && appWidgetIds.size == 1) {
                        preResolvedOptions
                    } else {
                        appWidgetManager.getAppWidgetOptions(appWidgetId)
                    }
                    val isMaterialYou = resolveIsMaterialYou(
                        appWidgetManager = appWidgetManager,
                        appWidgetId = appWidgetId,
                        forcedIsMaterial = forcedIsMaterial,
                        widgetThemeStyle = widgetThemeStyle,
                        options = options
                    )
                    val bucketMask = bucketMaskFromSizes(extractHostSizes(options))
                    val widths = widthsForMask(bucketMask)
                    var drawnBucketMask = bucketMask

                    val responsiveViews = toResponsiveRemoteViews(buildViews(appWidgetId, isMaterialYou, widths))
                    try {
                        appWidgetManager.updateAppWidget(appWidgetId, responsiveViews)
                    } catch (e: Throwable) {
                        if (!isTransactionTooLarge(e)) throw e
                        Log.w(TAG, "Widget $appWidgetId RemoteViews exceeded Binder limit; falling back to single-width view", e)
                        val fallbackWidth = widths.lastOrNull() ?: STANDARD_WIDTH
                        val fallbackViews = buildResponsiveViews(
                            context = context,
                            prefs = prefs,
                            appWidgetId = appWidgetId,
                            isMaterialYou = isMaterialYou,
                            snapshot = snapshot,
                            widths = listOf(fallbackWidth)
                        ).getValue(fallbackWidth)
                        appWidgetManager.updateAppWidget(appWidgetId, fallbackViews)
                        drawnBucketMask = bucketMaskFromSizes(listOf(fallbackWidth))
                    }
                    lastDrawnWidgetState[appWidgetId] = DrawnWidgetState(
                        isMaterialYou = isMaterialYou,
                        isSearchBoxCategory = isSearchBoxCategory(options),
                        bucketMask = drawnBucketMask
                    )
                    // Cancel legacy pre-hardening FLAG_MUTABLE WidgetActivity PendingIntents AFTER pushing the new
                    // RemoteViews so third-party launchers cannot replay cached null-action or mutable shortcut tokens.
                    cancelLegacyMutableWidgetIntents(context, appWidgetId)
                } catch (e: Throwable) {
                    Log.e(TAG, "Failed to update widget $appWidgetId", e)
                }
            }
        }

        private fun isTransactionTooLarge(error: Throwable): Boolean {
            var current: Throwable? = error
            var depth = 0
            while (current != null && depth < 6) {
                if (current is TransactionTooLargeException) return true
                current = current.cause
                depth++
            }
            return false
        }

        /** The widths the launcher can give the widget, in dp; [STANDARD_WIDTH] is a phone's default 4 cells. */
        val ULTRA_COMPACT_WIDTH = SizeF(110f, 48f)
        val COMPACT_WIDTH = SizeF(180f, 48f)
        val STANDARD_WIDTH = SizeF(260f, 48f)
        val EXPANDED_WIDTH = SizeF(340f, 48f)
        private val ALL_RESPONSIVE_WIDTHS = listOf(ULTRA_COMPACT_WIDTH, COMPACT_WIDTH, STANDARD_WIDTH, EXPANDED_WIDTH)

        /**
         * The views one widget shows at each supported width, built from the current settings and theme, keyed
         * the way [RemoteViews] expects for a responsive widget. The render goldens draw these directly.
         */
        internal fun buildResponsiveViews(
            context: Context,
            appWidgetId: Int,
            isMaterialYou: Boolean,
            prefs: SharedPreferences = SettingsManager.storedPrefs(context)
        ): Map<SizeF, RemoteViews> {
            val snapshot = WidgetUpdateSnapshot.create(context, prefs)
            if (snapshot.themeMode.followsSystemDark) {
                return buildDayNightResponsiveViews(
                    context = context,
                    prefs = prefs,
                    appWidgetId = appWidgetId,
                    isMaterialYou = isMaterialYou,
                    snapshot = snapshot
                )
            }
            return buildResponsiveViews(context, prefs, appWidgetId, isMaterialYou, snapshot)
        }

        /**
         * [buildResponsiveViews] carrying day/night pairs for [ThemeMode.SYSTEM] so the launcher flips Light/Dark
         * instantaneously on system dark-mode toggle even while the app process is not running.
         */
        private fun buildDayNightResponsiveViews(
            context: Context,
            prefs: SharedPreferences,
            appWidgetId: Int,
            isMaterialYou: Boolean,
            snapshot: WidgetUpdateSnapshot,
            withDoodle: Boolean = true,
            widths: List<SizeF> = ALL_RESPONSIVE_WIDTHS
        ): Map<SizeF, RemoteViews> {
            val lightConfig = snapshot.getOrResolveConfig(isMaterialYou = isMaterialYou, dark = false)
            val darkConfig = snapshot.getOrResolveConfig(isMaterialYou = isMaterialYou, dark = true)
            val doodle = if (withDoodle) currentDoodle(prefs, isMaterialYou) else null
            val pendingIntents = WidgetSlotPendingIntents(appWidgetId, snapshot, doodle)
            val maxItems = maxOf(lightConfig.allActiveItems.size, darkConfig.allActiveItems.size)
            val showGarland = snapshot.themeMode.isFestive
            val byKey = HashMap<Int, RemoteViews>(widths.size)
            return widths.associateWith { width ->
                val effectiveCount = minOf(shortcutsAt(width, lightConfig), maxItems)
                val key = if (showGarland) width.width.toInt() else effectiveCount
                byKey.getOrPut(key) {
                    buildRemoteViews(
                        context = context,
                        appWidgetId = appWidgetId,
                        prefs = prefs,
                        maxShortcuts = effectiveCount,
                        config = lightConfig,
                        darkConfig = darkConfig,
                        doodle = doodle,
                        snapshot = snapshot,
                        pendingIntents = pendingIntents,
                        garlandWidthDp = garlandWidthFor(width)
                    )
                }
            }
        }

        /** [buildResponsiveViews] in the given theme; [withDoodle] false leaves today's doodle out (for previews). */
        private fun buildResponsiveViews(
            context: Context,
            prefs: SharedPreferences,
            appWidgetId: Int,
            isMaterialYou: Boolean,
            snapshot: WidgetUpdateSnapshot,
            withDoodle: Boolean = true,
            widths: List<SizeF> = ALL_RESPONSIVE_WIDTHS
        ): Map<SizeF, RemoteViews> {
            val config = snapshot.getOrResolveConfig(isMaterialYou = isMaterialYou, dark = snapshot.isDark)

            // Android 12+ (API 31) through Android 17 (Canary ZP11 / API 37)
            // Multi-tier responsive RemoteViews definitions mapped to launcher grid constraints:
            // 1. Ultra-compact (130dp / 2 cells & glanceable hubs): G logo + companion circle (or 1 shortcut)
            // 2. Compact (180dp / 3 cells): G logo + 1 shortcut + circle (or 2 shortcuts)
            // 3. Standard (260dp / 4 cells - default phone width): G logo + 2 shortcuts + circle (or 3 shortcuts)
            // 4. Expanded (340dp / 5 cells, foldables & tablets): G logo + all shortcuts
            val doodle = if (withDoodle) currentDoodle(prefs, isMaterialYou) else null
            val pendingIntents = WidgetSlotPendingIntents(appWidgetId, snapshot, doodle)
            val maxItems = config.allActiveItems.size
            val showGarland = snapshot.themeMode.isFestive
            val byKey = HashMap<Int, RemoteViews>(widths.size)
            // Strictly positive SizeF keys compliant with Android 12+ RemoteViews validation:
            // SizeF(0f, 0f) is forbidden by AOSP RemoteViews constructor.
            return widths.associateWith { width ->
                val effectiveCount = minOf(shortcutsAt(width, config), maxItems)
                val key = if (showGarland) width.width.toInt() else effectiveCount
                byKey.getOrPut(key) {
                    buildRemoteViews(
                        context = context,
                        appWidgetId = appWidgetId,
                        prefs = prefs,
                        maxShortcuts = effectiveCount,
                        config = config,
                        doodle = doodle,
                        snapshot = snapshot,
                        pendingIntents = pendingIntents,
                        garlandWidthDp = garlandWidthFor(width)
                    )
                }
            }
        }

        /**
         * Collapses adjacent widths that resolved to the same [RemoteViews] instance into the smallest width for each
         * distinct view tree, shrinking the Binder payload sent to the launcher without changing which layout any width
         * picks. Returns the single [RemoteViews] directly when every width shows the same view tree.
         */
        internal fun toResponsiveRemoteViews(sizedViews: Map<SizeF, RemoteViews>): RemoteViews {
            val deduped = LinkedHashMap<SizeF, RemoteViews>(sizedViews.size)
            var previous: RemoteViews? = null
            for ((size, views) in sizedViews.entries.sortedBy { it.key.width }) {
                if (views !== previous) {
                    deduped[size] = views
                    previous = views
                }
            }
            return if (deduped.size == 1) deduped.values.first() else RemoteViews(deduped)
        }

        /** Target garland bitmap width (dp) for each responsive bucket so bulbs never distort across launcher widths. */
        private fun garlandWidthFor(width: SizeF): Float = when (width) {
            ULTRA_COMPACT_WIDTH -> 130f
            COMPACT_WIDTH -> 195f
            STANDARD_WIDTH -> 284f
            else -> 380f
        }

        /** How many shortcuts fit beside the G at [width]; the Material design's circle icon takes one place. */
        private fun shortcutsAt(width: SizeF, config: WidgetDesignConfig): Int {
            val hasCircle = config.isMaterialYou && (config.actionIconStr != "None")
            return when (width) {
                ULTRA_COMPACT_WIDTH -> if (hasCircle) 0 else 1
                COMPACT_WIDTH -> if (hasCircle) 1 else 2
                STANDARD_WIDTH -> if (hasCircle) 2 else 3
                else -> 4
            }
        }

        /** The doodle the G of the given design wears today, if any and if the user shows doodles. */
        private fun currentDoodle(prefs: SharedPreferences, isMaterialYou: Boolean): Occasion? {
            val design = if (isMaterialYou) WidgetDesign.MATERIAL else WidgetDesign.SYSTEM
            return if (WidgetSettingsStore(prefs).showsDoodle(design)) WidgetDoodles.current(prefs) else null
        }

        /**
         * Single-width preview of the widget as Widget Customization's live preview shows it, for the launcher's
         * add-widget dialog when the widget is pinned from there. Built at [EXPANDED_WIDTH] so every configured
         * shortcut is shown without packing a multi-size responsive [RemoteViews] map into `EXTRA_APPWIDGET_PREVIEW`
         * (which can exceed Android's 1 MB Binder transaction limit in Festive or Material You modes). Like the
         * editor's preview it has no doodle, which only lasts the day. Built on a background thread: it draws bitmaps.
         */
        internal fun buildPinPreview(
            context: Context,
            isMaterialYou: Boolean,
            prefs: SharedPreferences = SettingsManager.storedPrefs(context)
        ): RemoteViews {
            val snapshot = WidgetUpdateSnapshot.create(context, prefs)
            val previewWidths = listOf(EXPANDED_WIDTH)
            val sized = if (snapshot.themeMode.followsSystemDark) {
                buildDayNightResponsiveViews(
                    context = context,
                    prefs = prefs,
                    appWidgetId = 0,
                    isMaterialYou = isMaterialYou,
                    snapshot = snapshot,
                    withDoodle = false,
                    widths = previewWidths
                )
            } else {
                buildResponsiveViews(
                    context = context,
                    prefs = prefs,
                    appWidgetId = 0,
                    isMaterialYou = isMaterialYou,
                    snapshot = snapshot,
                    withDoodle = false,
                    widths = previewWidths
                )
            }
            return sized.getValue(EXPANDED_WIDTH)
        }

        /** A placed widget's [STANDARD_WIDTH] views without the doodle, for the widget picker's preview. */
        private fun buildPickerPreview(
            context: Context,
            prefs: SharedPreferences,
            isMaterialYou: Boolean,
            isDark: Boolean,
            widgetColors: DynamicThemeDetector.ResolvedWidgetColors,
            snapshot: WidgetUpdateSnapshot
        ): RemoteViews {
            val pendingIntents = WidgetSlotPendingIntents(appWidgetId = 0, snapshot = snapshot, doodle = null)
            if (snapshot.themeMode.followsSystemDark) {
                val lightConfig = pickerPreviewConfig(
                    snapshot.getOrResolveConfig(isMaterialYou = isMaterialYou, dark = false),
                    snapshot.editorPage(dark = false)
                )
                val darkConfig = pickerPreviewConfig(
                    snapshot.getOrResolveConfig(isMaterialYou = isMaterialYou, dark = true),
                    snapshot.editorPage(dark = true)
                )
                return buildRemoteViews(
                    context = context,
                    appWidgetId = 0,
                    prefs = prefs,
                    maxShortcuts = shortcutsAt(STANDARD_WIDTH, lightConfig),
                    config = lightConfig,
                    darkConfig = darkConfig,
                    snapshot = snapshot,
                    pendingIntents = pendingIntents
                )
            }
            val config = if (isDark == snapshot.isDark && widgetColors == snapshot.colorsFor(isDark)) {
                snapshot.getOrResolveConfig(isMaterialYou = isMaterialYou, dark = isDark)
            } else {
                resolveWidgetConfig(context, prefs, isMaterialYou, isDark, widgetColors, snapshot)
            }
            return buildRemoteViews(
                context = context,
                appWidgetId = 0,
                prefs = prefs,
                maxShortcuts = shortcutsAt(STANDARD_WIDTH, config),
                config = pickerPreviewConfig(config, snapshot.editorPage(isDark)),
                snapshot = snapshot,
                pendingIntents = pendingIntents
            )
        }

        /**
         * The bar as the picker shows it: exactly as Widget Customization's preview draws it. That preview stands on
         * the editor's page; the picker would show its own lighter card through every see-through part of the bar (the
         * outline at any Transparency, the whole bar unlocked), so the same bar looked different in the two places. So
         * here each see-through part is drawn already blended over the editor's page color [page], fully opaque:
         * the outline at its own opacity within the bar's, the pill and the circle at the bar's.
         */
        internal fun pickerPreviewConfig(config: WidgetDesignConfig, page: Int): WidgetDesignConfig {
            val alphas = config.backdrop
            return config.copy(
                rimColorOpaque = WidgetColorRules.blendOver(config.rimColorOpaque, alphas.backdrop * alphas.rim, page),
                pillColorOpaque = WidgetColorRules.blendOver(config.pillColorOpaque, alphas.backdrop, page),
                circleColorOpaque = WidgetColorRules.blendOver(config.circleColorOpaque, alphas.backdrop, page),
                backdrop = WidgetColorRules.BackdropAlphas(backdrop = 1f, rim = 1f)
            )
        }

        private fun resolveColorsForTheme(
            context: Context,
            themeMode: ThemeMode,
            isDark: Boolean
        ): DynamicThemeDetector.ResolvedWidgetColors =
            if (themeMode.isFullChristmas) com.pixel.intelligentsearch.core.theme.christmasWidgetColors(isDark)
            else DynamicThemeDetector.resolveWidgetColors(context, isDark = isDark)

        /** The page color Widget Customization's preview stands on: the app theme's background, as the editor draws it. */
        internal fun editorPageColor(
            context: Context,
            isDark: Boolean,
            themeMode: ThemeMode = ThemeMode.SYSTEM
        ): Int = runCatching<Int> {
            val scheme = com.pixel.intelligentsearch.core.theme.appColorScheme(context, isDark, themeMode)
            android.graphics.Color.valueOf(scheme.background.red, scheme.background.green, scheme.background.blue).toArgb()
        }.getOrDefault(if (isDark) 0xFF121212.toInt() else 0xFFFFFFFF.toInt())

        /**
         * Everything the search bar of the Material ([isMaterialYou]) or System design is drawn in: its colors, outline
         * and corners from the design saved in Widget Customization, light or dark as the app's theme is now.
         */
        internal fun resolveWidgetConfig(context: Context, prefs: SharedPreferences, isMaterialYou: Boolean): WidgetDesignConfig {
            val themeMode = ThemeMode.resolve(prefs)
            val isDark = themeMode.isDark(ThemeMode.systemIsDark(context.resources.configuration))
            return resolveWidgetConfig(context, prefs, isMaterialYou, isDark, resolveColorsForTheme(context, themeMode, isDark))
        }

        private fun resolveWidgetConfig(
            context: Context,
            prefs: SharedPreferences,
            isMaterialYou: Boolean,
            isDark: Boolean,
            widgetColors: DynamicThemeDetector.ResolvedWidgetColors,
            snapshot: WidgetUpdateSnapshot? = null
        ): WidgetDesignConfig {
            // The same reader as Widget Customization, so the widget shows what the editor showed.
            val design = if (isMaterialYou) WidgetDesign.MATERIAL else WidgetDesign.SYSTEM
            val rawSettings = snapshot?.loadDesignSettings(design, widgetColors)
                ?: WidgetSettingsStore(prefs).load(design, WidgetDefaults(widgetColors.primary, widgetColors.isDynamicActive))
            val fullChristmas = (snapshot?.themeMode ?: ThemeMode.resolve(prefs)).isFullChristmas
            // Tis the Season applies full Christmas colors non-destructively (keeping saved Custom prefs intact).
            val settings = if (fullChristmas) {
                rawSettings.copy(
                    subtheme = if (isMaterialYou) "Material" else "System",
                    gIconTheme = "Material G Icon",
                    lockBlack = false
                )
            } else {
                rawSettings
            }
            val isCustom = settings.subtheme == "Custom"
            val backdrop = WidgetColorRules.backdropAlphas(settings, isMaterialYou)
            val customBar = if (isCustom) WidgetColorRules.customBarColors(settings, isMaterialYou, widgetColors) else null
            val actualCustomColor = if (isCustom) settings.customColorInt else 0
            val effectiveIconTheme = settings.gIconTheme
            // Keep System G is a choice within the Custom G style only, as the editor's preview shows.
            val useOriginalG = effectiveIconTheme == "System G Icon" || (effectiveIconTheme == "Custom G Icon" && settings.keepSystemG)

            return if (!isMaterialYou) {
                // SYSTEM DESIGN BAR: Colorful Google branding, no outer accent rim
                val pillColor = when (settings.subtheme) {
                    "Light" -> 0xFFF1F3F4.toInt()
                    "Dark" -> 0xFF303134.toInt()
                    "Custom" -> actualCustomColor
                    else -> widgetColors.surfaceContainer
                }
                val isPillLight = when (settings.subtheme) {
                    "Light" -> true
                    "Dark" -> false
                    "Custom" -> customBar?.darkIcons == true
                    else -> !isDark
                }

                // The theme's accent for the pill's shade: the Light and Dark pills keep it whatever the theme.
                val themePColor = customBar?.accent
                    ?: (if (isPillLight == !isDark) widgetColors else snapshot?.colorsFor(!isPillLight) ?: DynamicThemeDetector.resolveWidgetColors(context, !isPillLight)).primary
                val iconAccents = WidgetColorRules.materialIconAccents(settings, isPillLight) {
                    snapshot?.iconAccents(it) ?: SearchIconColors.themeAccents(context, it)
                }

                val useMaterialYouIcons = WidgetColorRules.usesMaterialYouIcons(false, effectiveIconTheme, isPillLight, settings.subtheme)
                val micIcon = if (useMaterialYouIcons) R.drawable.ic_mic else R.drawable.ic_mic_original
                val pillColorOpaque = Color.rgb(Color.red(pillColor), Color.green(pillColor), Color.blue(pillColor))

                WidgetDesignConfig(
                    isMaterialYou = false,
                    // The optional outline is the accent, as see-through as the pill: the backdrop fades both.
                    rimColorOpaque = themePColor or Color.BLACK,
                    pillColorOpaque = pillColorOpaque,
                    circleColorOpaque = pillColorOpaque,
                    backdrop = backdrop,
                    showGIcon = settings.showGIcon,
                    useOriginalG = useOriginalG,
                    themePColor = themePColor,
                    iconAccents = iconAccents,
                    effectiveIconTheme = effectiveIconTheme,
                    actionIconStr = "None",
                    allActiveItems = activeItems(context, settings, micIcon, useMaterialYouIcons, snapshot),
                    isPillLight = isPillLight,
                    customIcons = WidgetColorRules.customIconColors(settings, isMaterialDesign = false, isPillLight = isPillLight, theme = widgetColors),
                    customBar = customBar,
                    shape = WidgetBarShape.of(settings, isMaterialDesign = false),
                    plainIconTint = plainIconTint(context, customBar, isPillLight, snapshot)
                )
            } else {
                // MATERIAL DESIGN BAR: Dual-layer accent rim, companion circle button
                // Inner Pill & Circle forces the pill and circle to one color (with none picked, the theme's own: dark
                // in the dark theme, light in the light theme); whether it is light or dark decides the theme the rim
                // and icons are drawn in, as the theme's own light or dark pill does.
                val lockBlack = settings.lockBlack
                val lockDark = WidgetColorRules.locksDark(settings, widgetColors)
                val lockLight = WidgetColorRules.locksLight(settings, widgetColors)
                val isDarkForWidget = if (lockBlack) lockDark else isDark
                val effectiveWidgetColors = if (isDarkForWidget != isDark) {
                    snapshot?.colorsFor(isDarkForWidget) ?: DynamicThemeDetector.resolveWidgetColors(context, isDarkForWidget)
                } else {
                    widgetColors
                }

                val rimColor = when (settings.subtheme) {
                    "Custom" -> actualCustomColor
                    "Material" -> effectiveWidgetColors.primaryContainer
                    else -> effectiveWidgetColors.primary
                }

                val pillColor = if (lockBlack) {
                    WidgetColorRules.lockedPill(settings, widgetColors)
                } else {
                    if (isCustom) actualCustomColor else effectiveWidgetColors.surfaceContainer
                }

                val circleColor = pillColor

                val rimColorOpaque = Color.rgb(Color.red(rimColor), Color.green(rimColor), Color.blue(rimColor))
                val pillColorOpaque = Color.rgb(Color.red(pillColor), Color.green(pillColor), Color.blue(pillColor))
                val circleColorOpaque = Color.rgb(Color.red(circleColor), Color.green(circleColor), Color.blue(circleColor))

                val isPillLight = customBar?.darkIcons ?: if (lockBlack) lockLight else !isDark

                // The Custom subtheme's accent already keeps its contrast on the pill; the theme's is darkened on a
                // light one.
                val themePColor = customBar?.accent
                    ?: WidgetColorRules.iconColor(effectiveWidgetColors.primary, true, lockDark, isPillLight, targetTone = 32.0)
                val iconAccents = WidgetColorRules.materialIconAccents(settings, isPillLight) {
                    snapshot?.iconAccents(it) ?: SearchIconColors.themeAccents(context, it)
                }

                WidgetDesignConfig(
                    isMaterialYou = true,
                    rimColorOpaque = rimColorOpaque,
                    pillColorOpaque = pillColorOpaque,
                    circleColorOpaque = circleColorOpaque,
                    backdrop = backdrop,
                    showGIcon = settings.showGIcon,
                    useOriginalG = useOriginalG,
                    themePColor = themePColor,
                    iconAccents = iconAccents,
                    effectiveIconTheme = effectiveIconTheme,
                    actionIconStr = settings.actionIcon,
                    allActiveItems = activeItems(context, settings, R.drawable.ic_mic, useMaterialYouIcons = true, snapshot),
                    isPillLight = isPillLight,
                    customIcons = WidgetColorRules.customIconColors(settings, isMaterialDesign = true, isPillLight = isPillLight, theme = widgetColors),
                    customBar = customBar,
                    shape = WidgetBarShape.of(settings, isMaterialDesign = true),
                    plainIconTint = plainIconTint(context, customBar, isPillLight, snapshot)
                )
            }
        }

        /**
         * The System G style's color for the mic, shortcuts and circle icon (its G stays Google's): the Custom
         * subtheme's plain icon, else the light theme's on-surface on a light pill and white on a dark one.
         */
        private fun plainIconTint(
            context: Context,
            customBar: WidgetColorRules.CustomBarColors?,
            isPillLight: Boolean,
            snapshot: WidgetUpdateSnapshot? = null
        ): Int = customBar?.plainIcon ?: if (isPillLight) {
            (snapshot?.lightColors ?: DynamicThemeDetector.resolveWidgetColors(context, false)).onSurface
        } else {
            Color.WHITE
        }

        /** The slots the widget shows, in the user's order: the mic when voice is on, and each shortcut that is set. */
        private fun activeItems(
            context: Context,
            settings: WidgetDesignSettings,
            micIcon: Int,
            useMaterialYouIcons: Boolean,
            snapshot: WidgetUpdateSnapshot? = null
        ): List<ActiveShortcutItem> {
            val shortcuts = mapOf("shortcut1" to settings.shortcut1, "shortcut2" to settings.shortcut2, "shortcut3" to settings.shortcut3)
            val items = mutableListOf<ActiveShortcutItem>()
            for (key in settings.slotOrder.split(",").filter { it.isNotBlank() }) {
                if (key == "mic") {
                    if (settings.showVoice) {
                        val voiceIntent = snapshot?.voiceSearchIntent() ?: getVoiceSearchIntent(context)
                        items.add(ActiveShortcutItem("mic", "mic", micIcon, voiceIntent))
                    }
                } else {
                    val name = shortcuts[key] ?: continue
                    if (name != "None") {
                        val intent = snapshot?.shortcutIntent(name) ?: getShortcutIntent(context, name)
                        items.add(ActiveShortcutItem(key, name, getShortcutIconRes(name, useMaterialYouIcons), intent))
                    }
                }
            }
            return items
        }

        private fun buildRemoteViews(
            context: Context,
            appWidgetId: Int,
            prefs: SharedPreferences,
            maxShortcuts: Int,
            config: WidgetDesignConfig,
            darkConfig: WidgetDesignConfig? = null,
            doodle: Occasion? = null,
            snapshot: WidgetUpdateSnapshot? = null,
            pendingIntents: WidgetSlotPendingIntents? = null,
            garlandWidthDp: Float = 284f
        ): RemoteViews {
            val layoutId = if (config.isMaterialYou) R.layout.widget_search else R.layout.widget_search_colorful
            val views = RemoteViews(context.packageName, layoutId)

            bindShape(views, context, config)
            bindBackdrop(views, config, darkConfig)
            val activeThemeMode = snapshot?.themeMode ?: ThemeMode.resolve(prefs)
            val showGarland = activeThemeMode.isFestive
            val ornateGarland = activeThemeMode.isFullChristmas
            if (showGarland) {
                views.setViewVisibility(R.id.widget_festive_overlay, View.VISIBLE)
                val outerRadiusDp = config.shape.outerRadius.toFloat()
                val lightIsDark = !config.isPillLight
                val lightGarland = FestiveWidgetGarlandBitmap.render(
                    widthDp = garlandWidthDp,
                    cornerRadiusDp = outerRadiusDp,
                    isDark = lightIsDark,
                    ornate = ornateGarland
                )
                val darkGarland = if (darkConfig != null) {
                    val darkOuterRadiusDp = darkConfig.shape.outerRadius.toFloat()
                    val darkIsDark = !darkConfig.isPillLight
                    if (darkOuterRadiusDp == outerRadiusDp && darkIsDark == lightIsDark) {
                        null
                    } else {
                        FestiveWidgetGarlandBitmap.render(
                            widthDp = garlandWidthDp,
                            cornerRadiusDp = darkOuterRadiusDp,
                            isDark = darkIsDark,
                            ornate = ornateGarland
                        )
                    }
                } else {
                    null
                }
                views.setDayNightBitmap(R.id.widget_festive_overlay, lightGarland, darkGarland)
            } else {
                views.setViewVisibility(R.id.widget_festive_overlay, View.GONE)
                views.setImageViewResource(R.id.widget_festive_overlay, Resources.ID_NULL)
            }

            bindGIcon(views, config, darkConfig, context, doodle)

            val activeItems = config.allActiveItems.take(maxShortcuts)
            val darkActiveItems = darkConfig?.allActiveItems?.take(maxShortcuts)
            val viewIdTargets = listOf(
                R.id.widget_voice_search,
                R.id.widget_lens_search,
                R.id.widget_shortcut_2,
                R.id.widget_shortcut_3
            )

            for (i in 0 until 4) {
                val targetViewId = viewIdTargets[i]
                if (i < activeItems.size) {
                    val item = activeItems[i]
                    val darkItem = darkActiveItems?.getOrNull(i)
                    views.setViewVisibility(targetViewId, View.VISIBLE)

                    // Dynamic TalkBack Accessibility Content Description
                    val contentDesc = snapshot?.shortcutDescription(item.actionName)
                        ?: getShortcutDescription(context, item.actionName, prefs)
                    views.setContentDescription(targetViewId, contentDesc)

                    val hasCustomShortcuts = config.effectiveIconTheme == "Custom G Icon"

                    if (hasCustomShortcuts) {
                        // Each design keeps its own saved colors, so a System and a Material widget on the
                        // same home screen each follow their own customization.
                        val lightColor = customSlotColor(config, item.slotKey)
                        val darkColor = darkConfig?.let { customSlotColor(it, item.slotKey) }
                        views.setDayNightIconRes(context, targetViewId, item.iconRes, darkItem?.iconRes)
                        views.setDayNightImageTint(targetViewId, lightColor, darkColor)
                        views.setInt(targetViewId, "setImageAlpha", 255)
                    } else when (config.effectiveIconTheme) {
                        "Accented G Icon" -> {
                            views.setDayNightIconRes(context, targetViewId, item.iconRes, darkItem?.iconRes)
                            views.setDayNightImageTint(targetViewId, config.themePColor, darkConfig?.themePColor)
                            views.setInt(targetViewId, "setImageAlpha", 255)
                        }
                        "Material G Icon" -> {
                            val a = config.iconAccents
                            val lightBitmap = createThemedShortcutBitmap(context, item.iconRes, a.primary, a.secondary, config.isPillLight, a.tertiary)
                            val darkRes = darkItem?.iconRes ?: item.iconRes
                            val darkSameAsLight = darkConfig != null &&
                                darkRes == item.iconRes &&
                                darkConfig.iconAccents == a &&
                                darkConfig.isPillLight == config.isPillLight
                            val darkBitmap = if (darkConfig != null && !darkSameAsLight) {
                                val darkA = darkConfig.iconAccents
                                createThemedShortcutBitmap(
                                    context,
                                    darkRes,
                                    darkA.primary,
                                    darkA.secondary,
                                    darkConfig.isPillLight,
                                    darkA.tertiary
                                )
                            } else {
                                null
                            }
                            if (lightBitmap != null && (darkConfig == null || darkSameAsLight || darkBitmap != null)) {
                                views.setDayNightBitmap(targetViewId, lightBitmap, darkBitmap)
                                views.setColorStateList(targetViewId, "setImageTintList", null)
                            } else {
                                views.setDayNightIconRes(context, targetViewId, item.iconRes, darkItem?.iconRes)
                                views.setDayNightImageTint(targetViewId, config.themePColor, darkConfig?.themePColor)
                            }
                            views.setInt(targetViewId, "setImageAlpha", 255)
                        }
                        else -> { // System G Icon
                            views.setDayNightIconRes(context, targetViewId, item.iconRes, darkItem?.iconRes)
                            views.setDayNightImageTint(targetViewId, config.plainIconTint, darkConfig?.plainIconTint)
                            views.setInt(targetViewId, "setImageAlpha", 255)
                        }
                    }

                    val pi = pendingIntents?.shortcut(i, item) ?: run {
                        val slotCode = SLOT_SHORTCUT_0 + i
                        val targetIntent = Intent(item.intent).apply {
                            identifier = "widget_${appWidgetId}_slot_$slotCode"
                            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        }
                        overlayPendingIntent(
                            context = context,
                            requestCode = getWidgetRequestCode(appWidgetId, slotCode),
                            intent = targetIntent,
                            isPixelLauncher = snapshot?.isPixelLauncher ?: WidgetLaunchReceiver.homeIsPixelLauncher(context),
                            activityOptions = snapshot?.activityOptions(),
                            hasActivityOptions = snapshot != null
                        )
                    }
                    views.setOnClickPendingIntent(targetViewId, pi)
                } else {
                    views.setViewVisibility(targetViewId, View.GONE)
                }
            }

            // Tap pill -> main search overlay
            val mainPI = pendingIntents?.main(config) ?: overlayPendingIntent(
                context = context,
                requestCode = getWidgetRequestCode(appWidgetId, SLOT_PILL),
                intent = mainSearchIntent(context, prefs, appWidgetId).withBarShape(config),
                isPixelLauncher = snapshot?.isPixelLauncher ?: WidgetLaunchReceiver.homeIsPixelLauncher(context),
                activityOptions = snapshot?.activityOptions(),
                hasActivityOptions = snapshot != null
            )
            views.setOnClickPendingIntent(R.id.widget_pill_container, mainPI)
            // On a doodle day, tapping the G searches for the day.
            views.setOnClickPendingIntent(
                R.id.widget_g_logo,
                if (doodle == null || !config.showGIcon) mainPI else pendingIntents?.doodle() ?: overlayPendingIntent(
                    context = context,
                    requestCode = getWidgetRequestCode(appWidgetId, SLOT_G_LOGO),
                    intent = doodleSearchIntent(context, prefs, appWidgetId, doodle),
                    isPixelLauncher = snapshot?.isPixelLauncher ?: WidgetLaunchReceiver.homeIsPixelLauncher(context),
                    activityOptions = snapshot?.activityOptions(),
                    hasActivityOptions = snapshot != null
                )
            )
            views.setContentDescription(R.id.widget_pill_container, context.getString(R.string.widget_search_description))

            // Circle button handling (Material Design bar). Its background, in the backdrop, shows with it.
            if (!config.isMaterialYou || config.actionIconStr == "None") {
                views.setViewVisibility(R.id.widget_sound_search, View.GONE)
                views.setViewVisibility(R.id.widget_sound_background, View.GONE)
            } else {
                views.setViewVisibility(R.id.widget_sound_search, View.VISIBLE)
                views.setViewVisibility(R.id.widget_sound_background, View.VISIBLE)
                val circleActionPI = pendingIntents?.circle(config.actionIconStr) ?: run {
                    val baseCircleIntent = snapshot?.circleActionIntent(config.actionIconStr)
                        ?: circleActionTargetIntent(context, config.actionIconStr)
                    val circleActionIntent = Intent(baseCircleIntent).apply {
                        identifier = "widget_${appWidgetId}_slot_circle"
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        if (config.actionIconStr == "Discover Page") {
                            flags = flags and Intent.FLAG_ACTIVITY_NO_ANIMATION.inv()
                        } else {
                            addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                        }
                    }
                    overlayPendingIntent(
                        context = context,
                        requestCode = getWidgetRequestCode(appWidgetId, SLOT_CIRCLE),
                        intent = circleActionIntent,
                        isPixelLauncher = snapshot?.isPixelLauncher ?: WidgetLaunchReceiver.homeIsPixelLauncher(context),
                        activityOptions = snapshot?.activityOptions(),
                        hasActivityOptions = snapshot != null
                    )
                }
                views.setOnClickPendingIntent(R.id.widget_sound_search, circleActionPI)
                views.setOnClickPendingIntent(R.id.widget_sound_icon, circleActionPI)

                val circleActionIconRes = circleActionIconResFor(config.actionIconStr)

                val circleDesc = when (config.actionIconStr) {
                    "Search" -> context.getString(R.string.widget_talkback_gemini_search)
                    "Assistant", "Voice", "Gemini" -> context.getString(R.string.widget_talkback_assistant)
                    "Now Playing" -> context.getString(R.string.widget_talkback_now_playing)
                    "Google Lens" -> context.getString(R.string.widget_talkback_lens)
                    "Discover Page" -> context.getString(R.string.widget_talkback_discover_page)
                    else -> context.getString(R.string.widget_talkback_gemini_search)
                }
                views.setContentDescription(R.id.widget_sound_search, circleDesc)
                views.setContentDescription(R.id.widget_sound_icon, null)

                val hasCustomAction = config.effectiveIconTheme == "Custom G Icon"

                if (hasCustomAction) {
                    views.setImageViewResource(R.id.widget_sound_icon, circleActionIconRes)
                    views.setDayNightImageTint(R.id.widget_sound_icon, config.customIcons.action, darkConfig?.customIcons?.action)
                } else when (config.effectiveIconTheme) {
                    "Accented G Icon" -> {
                        views.setImageViewResource(R.id.widget_sound_icon, circleActionIconRes)
                        views.setDayNightImageTint(R.id.widget_sound_icon, config.themePColor, darkConfig?.themePColor)
                    }
                    "Material G Icon" -> {
                        val a = config.iconAccents
                        val lightBitmap = createThemedActionIconBitmap(context, circleActionIconRes, a.primary, a.secondary, config.isPillLight, a.tertiary)
                        val darkSameAsLight = darkConfig != null &&
                            darkConfig.iconAccents == a &&
                            darkConfig.isPillLight == config.isPillLight
                        val darkBitmap = if (darkConfig != null && !darkSameAsLight) {
                            val darkA = darkConfig.iconAccents
                            createThemedActionIconBitmap(context, circleActionIconRes, darkA.primary, darkA.secondary, darkConfig.isPillLight, darkA.tertiary)
                        } else {
                            null
                        }
                        if (lightBitmap != null && (darkConfig == null || darkSameAsLight || darkBitmap != null)) {
                            views.setDayNightBitmap(R.id.widget_sound_icon, lightBitmap, darkBitmap)
                            views.setColorStateList(R.id.widget_sound_icon, "setImageTintList", null)
                        } else {
                            views.setImageViewResource(R.id.widget_sound_icon, circleActionIconRes)
                            views.setDayNightImageTint(R.id.widget_sound_icon, config.themePColor, darkConfig?.themePColor)
                        }
                    }
                    else -> { // System G Icon
                        views.setImageViewResource(R.id.widget_sound_icon, circleActionIconRes)
                        views.setDayNightImageTint(R.id.widget_sound_icon, config.plainIconTint, darkConfig?.plainIconTint)
                    }
                }
                views.setInt(R.id.widget_sound_icon, "setImageAlpha", 255)
            }

            return views
        }

        internal fun circleActionTargetIntent(context: Context, actionIconStr: String): Intent = when (actionIconStr) {
            "Search" -> getGeminiSearchIntent(context)
            "Assistant", "Voice", "Gemini" -> getVoiceActionIntent(context)
            "Now Playing" -> getNowPlayingIntent(context)
            "Google Lens" -> getLensSearchIntent(context)
            "Discover Page" -> getDiscoverPageIntent(context)
            else -> getGeminiSearchIntent(context)
        }

        internal fun circleActionIconResFor(actionIconStr: String): Int = when (actionIconStr) {
            "Assistant", "Voice", "Gemini" -> R.drawable.ic_lens_action
            "Now Playing" -> R.drawable.ic_music
            "Discover Page" -> R.drawable.ic_discover_page
            else -> R.drawable.ic_search_lens_expressive
        }

        private fun customSlotColor(config: WidgetDesignConfig, slotKey: String): Int = when (slotKey) {
            "mic" -> config.customIcons.mic
            "shortcut1" -> config.customIcons.shortcut1
            "shortcut2" -> config.customIcons.shortcut2
            "shortcut3" -> config.customIcons.shortcut3
            else -> config.themePColor
        }

        private fun RemoteViews.setDayNightImageTint(viewId: Int, lightColor: Int, darkColor: Int?) {
            if (darkColor != null && darkColor != lightColor) {
                setColorStateList(viewId, "setImageTintList", ColorStateList.valueOf(lightColor), ColorStateList.valueOf(darkColor))
            } else {
                setColorStateList(viewId, "setImageTintList", ColorStateList.valueOf(lightColor))
            }
        }

        private fun RemoteViews.setDayNightIconRes(context: Context, viewId: Int, lightRes: Int, darkRes: Int?) {
            if (darkRes != null && darkRes != lightRes) {
                setIcon(viewId, "setImageIcon", Icon.createWithResource(context, lightRes), Icon.createWithResource(context, darkRes))
            } else {
                setImageViewResource(viewId, lightRes)
            }
        }

        private fun RemoteViews.setDayNightBitmap(viewId: Int, lightBitmap: Bitmap, darkBitmap: Bitmap?) {
            if (darkBitmap != null && darkBitmap !== lightBitmap) {
                setIcon(viewId, "setImageIcon", Icon.createWithBitmap(lightBitmap), Icon.createWithBitmap(darkBitmap))
            } else {
                setImageViewBitmap(viewId, lightBitmap)
            }
        }

        internal fun getShortcutDescription(context: Context, key: String, prefs: SharedPreferences? = null): String {
            if (prefs != null) {
                val customType = prefs.getString("${key}_custom_type", "default")
                val customValue = prefs.getString("${key}_custom_value", "")
                if (customType == "app" && !customValue.isNullOrBlank()) {
                    try {
                        val pm = context.packageManager
                        val appInfo = pm.getApplicationInfoCompat(customValue)
                        val appLabel = pm.getApplicationLabel(appInfo).toString()
                        return context.getString(R.string.widget_talkback_open_app, appLabel)
                    } catch (_: Throwable) {}
                } else if (customType == "url" && !customValue.isNullOrBlank()) {
                    val host = try {
                        customShortcutUri(customValue).host ?: customValue
                    } catch (_: Throwable) {
                        customValue
                    }
                    return context.getString(R.string.widget_talkback_open_web, host)
                }
            }

            return when (key) {
                "mic", "Voice Search" -> context.getString(R.string.widget_talkback_voice_search)
                "Google Lens" -> context.getString(R.string.widget_talkback_lens)
                "Assistant", "Live", "Gemini" -> context.getString(R.string.widget_talkback_assistant)
                "Search" -> context.getString(R.string.widget_talkback_gemini_search)
                "Song Search", "Now Playing" -> context.getString(R.string.widget_talkback_now_playing)
                "Translate (text)" -> context.getString(R.string.widget_talkback_translate_text)
                "Translate (camera)" -> context.getString(R.string.widget_talkback_translate_camera)
                "Weather" -> context.getString(R.string.widget_talkback_weather)
                "Sports" -> context.getString(R.string.widget_talkback_sports)
                "Dictionary" -> context.getString(R.string.widget_talkback_dictionary)
                "Homework" -> context.getString(R.string.widget_talkback_homework)
                "Finance" -> context.getString(R.string.widget_talkback_finance)
                "Saved" -> context.getString(R.string.widget_talkback_saved)
                "News" -> context.getString(R.string.widget_talkback_news)
                "Calculator" -> context.getString(R.string.widget_talkback_calculator)
                "Discover" -> context.getString(R.string.widget_talkback_discover)
                "Discover Page" -> context.getString(R.string.widget_talkback_discover_page)
                "Voice Nebula" -> context.getString(R.string.widget_talkback_voice_nebula)
                else -> key
            }
        }

        /**
         * A tap on the search bar that opens [intent]. With Pixel Launcher as the home screen it goes through
         * [WidgetLaunchReceiver], so the launcher's widget launch animation never plays (a copy of the bar as a lavender
         * bar, a black fill, square boxes over the rounded bar, the bar sliding back in on the way home); with any other
         * launcher it stays an activity tap, which always opens.
         */
        internal fun overlayPendingIntent(
            context: Context,
            requestCode: Int,
            intent: Intent,
            isPixelLauncher: Boolean = WidgetLaunchReceiver.homeIsPixelLauncher(context),
            activityOptions: Bundle? = null,
            hasActivityOptions: Boolean = false
        ): PendingIntent =
            if (isPixelLauncher) {
                WidgetLaunchReceiver.pendingIntent(context, requestCode, intent)
            } else {
                val options = if (hasActivityOptions) activityOptions else getPendingIntentActivityOptions(context)
                PendingIntent.getActivity(
                    context, requestCode, intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or WidgetLaunchReceiver.tapFlags(intent),
                    options
                )
            }

        /** Tells the search overlay what the bar tapped looks like, so it can grow out of it ([BarOrigin]). */
        private fun Intent.withBarShape(config: WidgetDesignConfig?): Intent = apply {
            if (config == null || !WidgetLaunchReceiver.growsFromBar(this)) return@apply
            val circle = config.isMaterialYou && config.actionIconStr != "None"
            putExtra(BarOrigin.EXTRA_BAR_SHAPE, intArrayOf(config.shape.outline, config.shape.outerRadius, if (circle) 1 else 0))
        }

        /** Explicit non-null action for widget pill taps so Intent.fillIn cannot inject privileged actions. */
        internal const val ACTION_WIDGET_BAR_TAP = "com.pixel.intelligentsearch.WIDGET_BAR_TAP"

        /** Explicit non-null action for widget doodle taps routed into the local search overlay. */
        internal const val ACTION_WIDGET_DOODLE = "com.pixel.intelligentsearch.WIDGET_DOODLE"

        private val legacyMutableCancelledWidgets = ConcurrentHashMap.newKeySet<Int>()

        /**
         * Cancels legacy [PendingIntent.FLAG_MUTABLE] direct-activity records for [WidgetActivity] slots (such as the
         * old null-action pill intent and mutable shortcut intents on non-Pixel launchers) once per widget per process
         * after pushing updated [RemoteViews]. Pixel Launcher uses broadcasts to [WidgetLaunchReceiver], which reads
         * only [WidgetLaunchReceiver.EXTRA_TARGET] (immune to `Intent.fillIn` overwrite). Because Android's
         * `PendingIntentRecord.Key` includes mutability flags and action, new immutable or [ACTION_WIDGET_BAR_TAP]
         * records are unaffected.
         */
        private fun cancelLegacyMutableWidgetIntents(context: Context, appWidgetId: Int) {
            if (!legacyMutableCancelledWidgets.add(appWidgetId)) return
            val flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_MUTABLE
            // 1. Old null-action pill & doodle intents
            val legacyPill = Intent(context, WidgetActivity::class.java).apply {
                identifier = "widget_${appWidgetId}_slot_pill"
            }
            runCatching {
                PendingIntent.getActivity(context, getWidgetRequestCode(appWidgetId, SLOT_PILL), legacyPill, flags)?.cancel()
            }
            val legacyDoodle = Intent(context, WidgetActivity::class.java).apply {
                identifier = "widget_${appWidgetId}_slot_doodle"
            }
            runCatching {
                PendingIntent.getActivity(context, getWidgetRequestCode(appWidgetId, SLOT_G_LOGO), legacyDoodle, flags)?.cancel()
            }
            // 2. Old mutable WidgetActivity shortcut intents across shortcut & circle slots
            val legacyShortcutActions = arrayOf(
                null,
                "com.pixel.intelligentsearch.LAUNCH_GEMINI_OVERLAY",
                "com.pixel.intelligentsearch.LAUNCH_LENS",
                "com.pixel.intelligentsearch.LAUNCH_LENS_TRANSLATE",
                ACTION_SEARCH_WEB,
                "com.pixel.intelligentsearch.RECOGNIZE_SPEECH",
                "com.pixel.intelligentsearch.LAUNCH_CALCULATOR"
            )
            val slotIds = listOf(
                SLOT_G_LOGO to "widget_${appWidgetId}_slot_doodle",
                SLOT_CIRCLE to "widget_${appWidgetId}_slot_circle",
                SLOT_SHORTCUT_0 to "widget_${appWidgetId}_slot_$SLOT_SHORTCUT_0",
                (SLOT_SHORTCUT_0 + 1) to "widget_${appWidgetId}_slot_${SLOT_SHORTCUT_0 + 1}",
                (SLOT_SHORTCUT_0 + 2) to "widget_${appWidgetId}_slot_${SLOT_SHORTCUT_0 + 2}",
                (SLOT_SHORTCUT_0 + 3) to "widget_${appWidgetId}_slot_${SLOT_SHORTCUT_0 + 3}"
            )
            for ((slotCode, id) in slotIds) {
                val rc = getWidgetRequestCode(appWidgetId, slotCode)
                for (legacyAction in legacyShortcutActions) {
                    val probe = Intent(context, WidgetActivity::class.java).apply {
                        action = legacyAction
                        identifier = id
                    }
                    runCatching { PendingIntent.getActivity(context, rc, probe, flags)?.cancel() }
                }
            }
        }

        /**
         * What tapping the search bar opens: the search overlay, or the Google app's search while the overlay is
         * off, with [query] typed in when there is one.
         */
        internal fun mainSearchIntent(context: Context, prefs: SharedPreferences, appWidgetId: Int, query: String? = null): Intent {
            val intent = if (prefs[SettingsManager.SEARCH_OVERLAY_ENABLED] || (query != null && !prefs[SettingsManager.SEARCH_WEB])) {
                Intent(context, WidgetActivity::class.java).apply {
                    action = if (query == null) ACTION_WIDGET_BAR_TAP else ACTION_WIDGET_DOODLE
                    identifier = "widget_${appWidgetId}_slot_${if (query == null) "pill" else "doodle"}"
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NO_ANIMATION)
                }
            } else if (com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)) {
                return if (!query.isNullOrBlank()) {
                    torTopicSearch(context, query, prefs) ?: torSearchOrInstallIntent(context, query)
                } else {
                    SafeWebLaunch.installedTorBrowser(context)
                        ?.let { context.packageManager.getLaunchIntentForPackage(it)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                        ?: torTopicSearch(context, "", prefs)
                        ?: torSearchOrInstallIntent(context, "")
                }
            } else {
                Intent("android.search.action.GLOBAL_SEARCH").apply {
                    setPackage(com.pixel.intelligentsearch.core.system.GoogleApps.GOOGLE_APP)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
                }.takeIf { context.packageManager.resolveActivityCompat(it) != null }
                    ?: Intent(Intent.ACTION_WEB_SEARCH).apply {
                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    }
            }
            if (query != null) intent.putExtra(SearchManager.QUERY, query)
            return intent
        }

        /**
         * Tapping a doodle opens the web search for its day straight away, as tapping one of Google's does, with the
         * search engine chosen in settings. If that can't open (Tor without Tor Browser), the search bar opens with
         * the day typed in instead. With no other app to search the web in, the tap asks again when tapped
         * ([webSearchFromWidgetIntent]) rather than reopening the search with the day.
         */
        internal fun doodleSearchIntent(context: Context, prefs: SharedPreferences, appWidgetId: Int, doodle: Occasion): Intent {
            val day = context.getString(doodle.title)
            if (!prefs[SettingsManager.SEARCH_WEB]) {
                return mainSearchIntent(context, prefs, appWidgetId, day)
            }
            val launch = webSearchLaunch(context, prefs[SettingsManager.SEARCH_ENGINE], prefs[SettingsManager.CUSTOM_SEARCH_ENGINE_URL], day)
            val intent = (launch as? SafeWebLaunch.Launch.Open)?.intent ?: return mainSearchIntent(context, prefs, appWidgetId, day)
            return webSearchTarget(context, intent, day) ?: webSearchFromWidgetIntent(context, day)
        }

        /**
         * Gives the bar the design's outline and corners ([WidgetBarShape]): the bar's height, the outline (the
         * Material design's rim, the System design's optional outline) and the rounded backgrounds of the outline, the
         * pill and the circle, each drawn with its radius ([WidgetBarShape.background]). The pill keeps its height,
         * so the buttons keep their touch targets; the outline grows the bar around it.
         *
         * Every shape is set on every redraw, whatever it is: a launcher redraws a placed widget by applying the new
         * views onto the ones it already shows, so a background left unset keeps the previous design's corners (the
         * circle stayed square after going back to fully round).
         */
        private fun bindShape(views: RemoteViews, context: Context, config: WidgetDesignConfig) {
            val shape = config.shape
            views.setViewLayoutHeight(android.R.id.background, shape.height.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
            views.setViewVisibility(R.id.widget_outer_background, if (shape.outline > 0) View.VISIBLE else View.GONE)
            views.setImageViewResource(R.id.widget_outer_background, WidgetBarShape.background(shape.outerRadius))
            // The backdrop's pill and circle lie exactly under the buttons they back, so both get the same insets.
            if (config.isMaterialYou) {
                // As the layout's padding is read: rounded to whole pixels.
                val inset = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, shape.outline.toFloat(), context.resources.displayMetrics).roundToInt()
                for (row in listOf(R.id.widget_bar_row, R.id.widget_backdrop_row)) views.setViewPadding(row, inset, inset, inset, inset)
                // A 48dp square with 24dp corners is the round circle.
                views.setImageViewResource(R.id.widget_sound_background, WidgetBarShape.background(shape.circleRadius))
            } else {
                val inset = shape.outline.toFloat()
                for (id in listOf(R.id.widget_pill_container, R.id.widget_pill_background)) {
                    for (side in listOf(RemoteViews.MARGIN_LEFT, RemoteViews.MARGIN_TOP, RemoteViews.MARGIN_RIGHT, RemoteViews.MARGIN_BOTTOM)) {
                        views.setViewLayoutMargin(id, side, inset, TypedValue.COMPLEX_UNIT_DIP)
                    }
                }
            }
            views.setImageViewResource(R.id.widget_pill_background, WidgetBarShape.background(shape.pillRadius))
            // The bar's outer corners, told to the launcher: android:id/background clips to its outline, so the
            // launcher draws no corners of its own and takes the widget's shape from this radius when it grows an app
            // out of the bar or shrinks one back into it. Without it the bar counts as a sharp rectangle, and a square
            // box appears over the rounded pill.
            views.setViewOutlinePreferredRadius(android.R.id.background, shape.outerRadius.toFloat(), TypedValue.COMPLEX_UNIT_DIP)
        }

        /**
         * Paints the bar's backdrop: the outline, the pill and the circle in their colors, each at its opacity within
         * the backdrop, and the whole backdrop faded once by Transparency ([WidgetColorRules.backdropAlphas]; a pill
         * locked black stays solid and only the rim fades), so where the pill and circle sit over the outline they are
         * neither painted twice nor tinted by it. The icons are
         * outside the backdrop and stay fully opaque. Everything is set on every redraw, as in [bindShape].
         */
        private fun bindBackdrop(views: RemoteViews, config: WidgetDesignConfig, darkConfig: WidgetDesignConfig? = null) {
            val alphas = config.backdrop
            views.setFloat(R.id.widget_backdrop, "setAlpha", alphas.backdrop)
            views.setDayNightImageTint(R.id.widget_outer_background, config.rimColorOpaque, darkConfig?.rimColorOpaque)
            views.setInt(R.id.widget_outer_background, "setImageAlpha", WidgetColorRules.alphaInt(alphas.rim))
            views.setDayNightImageTint(R.id.widget_pill_background, config.pillColorOpaque, darkConfig?.pillColorOpaque)
            views.setInt(R.id.widget_pill_background, "setImageAlpha", 255)
            views.setDayNightImageTint(R.id.widget_sound_background, config.circleColorOpaque, darkConfig?.circleColorOpaque)
            views.setInt(R.id.widget_sound_background, "setImageAlpha", 255)
            views.setContentDescription(R.id.widget_outer_background, null)
            views.setContentDescription(R.id.widget_pill_background, null)
            views.setContentDescription(R.id.widget_sound_background, null)
        }

        /**
         * Sets the G as the design asks, and on a doodle day plays the day's doodle around it (in the G's 48dp slot,
         * see the widget layouts), with TalkBack reading the day.
         */
        private fun bindGIcon(
            views: RemoteViews,
            config: WidgetDesignConfig,
            darkConfig: WidgetDesignConfig?,
            context: Context,
            doodle: Occasion?
        ) {
            val showGIcon = config.showGIcon
            val materialGIconTheme = config.effectiveIconTheme
            val pColor = config.themePColor
            val isPillLight = config.isPillLight
            views.setViewVisibility(R.id.widget_g_slot, if (showGIcon) View.VISIBLE else View.GONE)
            views.setInt(R.id.widget_g_logo, "setImageAlpha", 255)
            views.removeAllViews(R.id.widget_doodle)
            if (showGIcon && doodle != null) {
                views.addView(R.id.widget_doodle, RemoteViews(context.packageName, doodle.layout))
                views.setViewVisibility(R.id.widget_doodle, View.VISIBLE)
                val day = context.getString(doodle.title)
                views.setContentDescription(R.id.widget_g_logo, context.getString(R.string.widget_talkback_doodle, day))
            } else {
                views.setViewVisibility(R.id.widget_doodle, View.GONE)
                views.setContentDescription(R.id.widget_g_logo, context.getString(R.string.widget_talkback_google_logo))
            }

            if (config.useOriginalG) {
                views.setImageViewResource(R.id.widget_g_logo, R.drawable.ic_g_logo_colored)
                views.setColorStateList(R.id.widget_g_logo, "setImageTintList", null)
            } else if (materialGIconTheme == "Material G Icon") {
                val a = config.iconAccents
                val lightBitmap = createCustomMaterialGBitmap(a.primary, a.secondary, a.tertiary, isPillLight, context)
                val darkSameAsLight = darkConfig != null &&
                    darkConfig.iconAccents == a &&
                    darkConfig.isPillLight == isPillLight
                val darkBitmap = if (darkConfig != null && !darkSameAsLight) {
                    val darkA = darkConfig.iconAccents
                    createCustomMaterialGBitmap(darkA.primary, darkA.secondary, darkA.tertiary, darkConfig.isPillLight, context)
                } else {
                    null
                }
                if (lightBitmap != null && (darkConfig == null || darkSameAsLight || darkBitmap != null)) {
                    views.setDayNightBitmap(R.id.widget_g_logo, lightBitmap, darkBitmap)
                    views.setColorStateList(R.id.widget_g_logo, "setImageTintList", null)
                } else {
                    views.setImageViewResource(R.id.widget_g_logo, R.drawable.ic_g_logo)
                    views.setDayNightImageTint(R.id.widget_g_logo, pColor, darkConfig?.themePColor)
                }
            } else if (materialGIconTheme == "Custom G Icon") {
                views.setImageViewResource(R.id.widget_g_logo, R.drawable.ic_g_logo)
                views.setDayNightImageTint(R.id.widget_g_logo, config.customIcons.gIcon, darkConfig?.customIcons?.gIcon)
            } else if (materialGIconTheme == "Accented G Icon") {
                views.setImageViewResource(R.id.widget_g_logo, R.drawable.ic_g_logo)
                views.setDayNightImageTint(R.id.widget_g_logo, pColor, darkConfig?.themePColor)
            } else {
                views.setImageViewResource(R.id.widget_g_logo, R.drawable.ic_g_logo_colored)
                views.setColorStateList(R.id.widget_g_logo, "setImageTintList", null)
            }
        }

    }
}
