package com.pixel.intelligentsearch.feature.settings

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Debug
import android.os.SystemClock
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.pixel.intelligentsearch.BuildConfig
import com.pixel.intelligentsearch.WidgetPaletteWatch
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.data.UserGrantedFiles
import com.pixel.intelligentsearch.core.data.WebSearchProvider
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.glance.NotificationAccess
import com.pixel.intelligentsearch.core.occasion.Occasion
import com.pixel.intelligentsearch.core.occasion.OccasionCalendar
import com.pixel.intelligentsearch.core.search.CorpusIndexManager
import com.pixel.intelligentsearch.core.system.SearchRoleManager
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.ui.clearThemedIconCache
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.widget.PinWidgetReceiver
import com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider
import com.pixel.intelligentsearch.feature.widget.WidgetDoodles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun DebugScreen(prefs: SharedPreferences, onBack: () -> Unit, onDisableDebug: () -> Unit) {
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar("Developer Settings", onBack, smallTitle = true)
        }
    ) { padding ->
        val settingsViewModel = LocalSettingsViewModel.current
        val context = LocalContext.current
        val scope = rememberCoroutineScope()
        var forceTutorial by rememberSetting(SettingsManager.FORCE_TUTORIAL)
        var includeHolidayThemes by rememberSetting(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES)
        var mockLargeDataset by rememberSetting(SettingsManager.DEBUG_MOCK_LARGE_DATASET)
        var showPerfStats by rememberSetting(SettingsManager.DEBUG_SHOW_PERF_STATS)

        var inspectRefreshTick by remember { mutableIntStateOf(0) }
        var indexSummary by remember { mutableStateOf("Reading index and widget state…") }
        var reindexing by remember { mutableStateOf(false) }
        var refreshingWidgets by remember { mutableStateOf(false) }

        LaunchedEffect(inspectRefreshTick) {
            indexSummary = withContext(Dispatchers.IO) {
                runCatching {
                    val counts = context.appEntryPoint.corpusIndexManager().diagnosticsCounts()
                    val placed = WidgetPaletteWatch.placed(context)
                    val widgetCount = placed.systemIds.size + (if (placed.hasMaterial) 1 else 0) + (if (placed.hasSearchBox) 1 else 0)
                    val rt = Runtime.getRuntime()
                    val heapMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
                    "${counts.apps} apps · ${counts.contacts} contacts · ${counts.files} files · ${counts.shortcuts} shortcuts · $widgetCount widget(s) · ${heapMb} MB heap"
                }.getOrDefault("Unavailable in this environment")
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            SettingsSectionHeader("Tutorial")
            SegmentedSettingsCard {
                item {
                    SettingsRowToggle(
                        title = "Force Tutorial Mode",
                        subtitle = "Replay the onboarding walkthrough every time search opens",
                        icon = Symbols.Outlined.Warning,
                        isChecked = forceTutorial,
                        onCheckedChange = { forceTutorial = it },
                        showDivider = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Reset Tutorial Progress",
                        subtitle = "Mark onboarding incomplete and restart from step one",
                        icon = Symbols.Outlined.Refresh,
                        onClick = {
                            if (settingsViewModel != null) {
                                settingsViewModel.updateSetting(SettingsManager.TUTORIAL_STEP, 0)
                                settingsViewModel.updateSetting(SettingsManager.TUTORIAL_COMPLETED, false)
                            } else {
                                prefs.edit {
                                    put(SettingsManager.TUTORIAL_STEP, 0)
                                    put(SettingsManager.TUTORIAL_COMPLETED, false)
                                }
                            }
                            Toast.makeText(context, "Tutorial progress reset.", Toast.LENGTH_SHORT).show()
                        },
                        showDivider = false,
                        showChevron = false
                    )
                }
            }

            SettingsSectionHeader("Seasonal Themes and 2027 Doodles")
            SegmentedSettingsCard {
                item {
                    DoodlePreviewRow()
                }
                item {
                    SettingsRowToggle(
                        title = "Include Holiday Themes",
                        subtitle = if (includeHolidayThemes) {
                            "Festive and 'Tis the Season stay selectable year-round in Appearance"
                        } else {
                            "Available automatically from the day after Thanksgiving through January 1"
                        },
                        icon = Symbols.Outlined.Palette,
                        isChecked = includeHolidayThemes,
                        onCheckedChange = {
                            includeHolidayThemes = it
                            WidgetDoodles.onSettingsChanged(context)
                            updateWidgets(context)
                        },
                        showDivider = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Reset Holiday Theme Prompt",
                        subtitle = "Show the seasonal theme prompt card again in Settings and At a Glance",
                        icon = Symbols.Outlined.Refresh,
                        onClick = {
                            prefs.edit { put(SettingsManager.HOLIDAY_THEME_PROMPT_DISMISSED_YEAR, 0) }
                            Toast.makeText(context, "Holiday theme prompt reset.", Toast.LENGTH_SHORT).show()
                        },
                        showDivider = false,
                        showChevron = false
                    )
                }
            }

            SettingsSectionHeader("Index, Widgets, and Caches")
            SegmentedSettingsCard {
                item {
                    SettingsRow(
                        title = "Live Runtime State",
                        subtitle = indexSummary,
                        icon = Symbols.Outlined.Memory,
                        onClick = { inspectRefreshTick++ },
                        showDivider = false,
                        showChevron = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Force Rebuild Search Index",
                        subtitle = if (reindexing) "Rebuilding apps, contacts, files, calendar, and shortcuts…" else "Re-scan apps, contacts, files, calendar events, and app shortcuts now",
                        icon = Symbols.Outlined.SavedSearch,
                        onClick = {
                            if (reindexing) return@SettingsRow
                            reindexing = true
                            scope.launch {
                                val start = SystemClock.elapsedRealtime()
                                val counts = try {
                                    val mgr = context.appEntryPoint.corpusIndexManager()
                                    mgr.forceReindexAll()
                                    mgr.diagnosticsCounts()
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    null
                                } finally {
                                    reindexing = false
                                }
                                val elapsed = SystemClock.elapsedRealtime() - start
                                inspectRefreshTick++
                                val msg = if (counts != null) {
                                    "Rebuilt index in ${elapsed} ms (${counts.apps} apps, ${counts.contacts} contacts, ${counts.files} files)."
                                } else {
                                    "Index rebuild failed."
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        showDivider = false,
                        showChevron = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Force Refresh All Widgets",
                        subtitle = if (refreshingWidgets) "Redrawing widgets and rescheduling doodle timers…" else "Redraw all placed home screen widgets and reschedule doodle jobs",
                        icon = Symbols.Outlined.Widgets,
                        onClick = {
                            if (refreshingWidgets) return@SettingsRow
                            refreshingWidgets = true
                            scope.launch {
                                val start = SystemClock.elapsedRealtime()
                                val count = try {
                                    withContext(Dispatchers.IO) {
                                        PinWidgetReceiver.invalidatePinPreviewCache()
                                        SearchWidgetProvider.updateAllWidgetsSuspend(context)
                                        WidgetDoodles.scheduleNextChange(context, keepExisting = false)
                                        val placed = WidgetPaletteWatch.placed(context)
                                        placed.systemIds.size + (if (placed.hasMaterial) 1 else 0) + (if (placed.hasSearchBox) 1 else 0)
                                    }
                                } catch (ce: kotlinx.coroutines.CancellationException) {
                                    throw ce
                                } catch (_: Throwable) {
                                    0
                                } finally {
                                    refreshingWidgets = false
                                }
                                val elapsed = SystemClock.elapsedRealtime() - start
                                inspectRefreshTick++
                                Toast.makeText(context, "Refreshed $count widget(s) in ${elapsed} ms.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        showDivider = false,
                        showChevron = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Clear App Caches",
                        subtitle = "Evict icon, web suggestion, file scan, and widget preview caches",
                        icon = Symbols.Outlined.Delete,
                        onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    clearThemedIconCache()
                                    SystemDataProvider.invalidateAppsCache()
                                    WebSearchProvider.clearCache()
                                    UserGrantedFiles.clearCaches()
                                    PinWidgetReceiver.invalidatePinPreviewCache()
                                }
                                inspectRefreshTick++
                                Toast.makeText(context, "All runtime caches cleared.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        showDivider = false,
                        showChevron = false
                    )
                }
            }

            SettingsSectionHeader("Diagnostics and Stress Testing")
            SegmentedSettingsCard {
                item {
                    SettingsRowToggle(
                        title = "Live Performance HUD",
                        subtitle = "Show real-time FPS, p95 frame time, heap MB, and query latency above search",
                        icon = Symbols.Outlined.Speed,
                        isChecked = showPerfStats,
                        onCheckedChange = { showPerfStats = it },
                        showDivider = false
                    )
                }
                item {
                    SettingsRowToggle(
                        title = "Mock Large Dataset",
                        subtitle = "Append 50 mock contacts and 50 mock files for scroll stress testing",
                        icon = Symbols.Outlined.Layers,
                        isChecked = mockLargeDataset,
                        onCheckedChange = { mockLargeDataset = it },
                        showDivider = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Copy Diagnostics Report",
                        subtitle = "Copy sanitized build, index, widget, memory, and permission diagnostics",
                        icon = Symbols.Outlined.ContentCopy,
                        onClick = {
                            scope.launch {
                                val report = withContext(Dispatchers.IO) { buildSanitizedDiagnosticsReport(context, prefs) }
                                val cm = context.getSystemService(ClipboardManager::class.java)
                                cm?.setPrimaryClip(ClipData.newPlainText("Intelligent Search Diagnostics", report))
                                Toast.makeText(context, "Sanitized diagnostics copied to clipboard.", Toast.LENGTH_SHORT).show()
                            }
                        },
                        showDivider = false,
                        showChevron = false
                    )
                }
            }

            SegmentedSettingsCard {
                item {
                    SettingsRow(
                        title = "Disable Debug Mode",
                        subtitle = "Turn off developer settings and exit",
                        icon = Symbols.Outlined.Close,
                        onClick = onDisableDebug,
                        showDivider = false,
                        showChevron = false
                    )
                }
            }
        }
    }
}

/** Builds a plain-text, privacy-safe runtime report with zero API keys, search queries, or user personal data. */
internal fun buildSanitizedDiagnosticsReport(context: Context, prefs: SharedPreferences): String {
    val appCtx = context.applicationContext ?: context
    val counts = runCatching { appCtx.appEntryPoint.corpusIndexManager().diagnosticsCounts() }
        .getOrDefault(CorpusIndexManager.IndexCounts(0, 0, 0, 0, 0))
    val placed = runCatching { WidgetPaletteWatch.placed(appCtx) }.getOrNull()
    val rt = Runtime.getRuntime()
    val javaHeapMb = (rt.totalMemory() - rt.freeMemory()) / (1024L * 1024L)
    val nativeHeapMb = Debug.getNativeHeapAllocatedSize() / (1024L * 1024L)
    val activeDoodle = runCatching { WidgetDoodles.current(prefs)?.name ?: "none" }.getOrDefault("unknown")
    val nextDoodleChange = runCatching {
        WidgetDoodles.nextChangeAt(OccasionCalendar.now(), OccasionCalendar.region()).toString()
    }.getOrDefault("unknown")
    val notifAccess = runCatching { NotificationAccess.isGranted(appCtx) }.getOrDefault(false)
    val defaultSearch = runCatching { SearchRoleManager.isSearchRoleHeld(appCtx) }.getOrDefault(false)
    return buildString {
        appendLine("Intelligent Search Diagnostics (Sanitized)")
        appendLine("App: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) ${BuildConfig.BUILD_TYPE}")
        appendLine("Device: ${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
        appendLine("Security Patch: ${Build.VERSION.SECURITY_PATCH}")
        appendLine("Theme: ${prefs[SettingsManager.THEME]} · Engine: ${prefs[SettingsManager.SEARCH_ENGINE]}")
        appendLine("Index: apps=${counts.apps}, contacts=${counts.contacts}, files=${counts.files}, shortcuts=${counts.shortcuts}, calendar=${counts.calendarEvents}")
        appendLine("Widgets: system=${placed?.systemIds?.size ?: 0}, material=${placed?.hasMaterial ?: false}, searchBox=${placed?.hasSearchBox ?: false}")
        appendLine("Doodle: active=$activeDoodle, nextChange=$nextDoodleChange")
        appendLine("Memory: javaHeap=${javaHeapMb}MB, nativeHeap=${nativeHeapMb}MB")
        appendLine("Permissions: defaultSearchRole=$defaultSearch, notificationAccess=$notifAccess")
    }
}

/**
 * Locks Developer Settings again. A widget doodle preview and the holiday-theme override end first: their switches
 * live on the page being hidden, so left on they could never be turned off. The widgets are redrawn ([redraw]) only
 * when a preview was showing or turning off the holiday override changes the active theme.
 */
internal fun disableDebugMode(
    context: Context,
    prefs: SharedPreferences,
    redraw: () -> Unit = { SearchWidgetProvider.updateAllWidgets(context) }
) {
    val doodles = WidgetDoodles
    val hadPreview = doodles.previewing(prefs) != null
    if (hadPreview) doodles.preview(context, null, prefs, redraw)
    val hadHolidayOverride = prefs.getBoolean(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES.name, false)
    val themeChangedOnClear = hadHolidayOverride &&
        ThemeMode.from(prefs.getString(SettingsManager.THEME.name, null)).isFestive &&
        !ThemeMode.isHolidaySeason()
    prefs.edit {
        put(SettingsManager.DEBUG_UNLOCKED, false)
        put(SettingsManager.DEBUG_SHOW_PERF_STATS, false)
        put(SettingsManager.DEBUG_MOCK_LARGE_DATASET, false)
        if (hadHolidayOverride) put(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES, false)
    }
    if (hadHolidayOverride) doodles.onSettingsChanged(context)
    if (!hadPreview && themeChangedOnClear) redraw()
}

/**
 * Shows any doodle on the widgets, whatever the date: the switch turns the preview on and off, and tapping the row
 * opens the doodle gallery to browse, play and test all of them (see [DoodleGallery]). Off, the widgets show today's
 * doodle (if any) again.
 */
@Composable
private fun DoodlePreviewRow() {
    val context = LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val doodles = WidgetDoodles
    val prefs = remember(context) { SettingsManager.storedPrefs(context) }
    var shown by remember { mutableStateOf(doodles.previewing(prefs)) }
    var lastPicked by remember { mutableStateOf(shown ?: Occasion.entries.first()) }
    var browsing by remember { mutableStateOf(false) }

    fun show(doodle: Occasion?) {
        doodles.preview(context, doodle, prefs)
        shown = doodle
        if (doodle != null) lastPicked = doodle
    }

    SettingsRowToggle(
        title = "Preview 2027 Widget Doodles",
        subtitle = shown?.let { "Previewing ${resources.getString(it.title)} on widgets. Tap to open the gallery." }
            ?: "Browse and test all ${Occasion.entries.size} 2027 holiday and seasonal doodles",
        icon = DoodleBrushIcon,
        isChecked = shown != null,
        onCheckedChange = { on -> show(if (on) lastPicked else null) },
        onClick = { browsing = true },
        showDivider = false
    )
    if (browsing) {
        DoodleGalleryDialog(previewing = shown, onPreview = ::show, onDismiss = { browsing = false })
    }
}
