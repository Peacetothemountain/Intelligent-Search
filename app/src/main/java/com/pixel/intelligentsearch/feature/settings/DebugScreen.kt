package com.pixel.intelligentsearch.feature.settings
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.settings.put
import androidx.core.content.edit


import android.content.SharedPreferences
import androidx.compose.animation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.core.*
import com.pixel.intelligentsearch.core.ui.icons.Icons

import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.draw.*

import androidx.compose.ui.semantics.*

import com.pixel.intelligentsearch.core.data.SettingsManager

@Composable
fun DebugScreen(prefs: SharedPreferences, onBack: () -> Unit, onDisableDebug: () -> Unit) {
    Scaffold(containerColor = Color.Transparent, topBar = {
            SettingsTopBar("Developer Settings", onBack, smallTitle = true)
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
        ) {
            SettingsSectionHeader("Secret Debug Menu")

            val settingsViewModel = LocalSettingsViewModel.current
            var forceTutorial by rememberSetting(SettingsManager.FORCE_TUTORIAL)
            SettingsRowToggle(
                title = "Force Tutorial Mode",
                subtitle = "When Checked, the Tutorial Will Play Every Time the App Opens.",
                icon = Symbols.Outlined.Warning,
                isChecked = forceTutorial,
                onCheckedChange = { forceTutorial = it }
            )
            
            val context = androidx.compose.ui.platform.LocalContext.current

            SettingsRow(
                title = "Reset Tutorial Progress",
                subtitle = "Mark Tutorial as Incomplete and Restart Step Guide.",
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
                    android.widget.Toast.makeText(context, "Tutorial progress reset.", android.widget.Toast.LENGTH_SHORT).show()
                },
                showDivider = true
            )

            SettingsRow(
                title = "Clear Search History Cache",
                subtitle = "Reset and Clear All Saved Recent Queries.",
                icon = Symbols.Outlined.Delete,
                onClick = {
                    settingsViewModel?.clearSearchHistory()
                    android.widget.Toast.makeText(context, "Search history cleared.", android.widget.Toast.LENGTH_SHORT).show()
                },
                showDivider = true
            )

            DoodlePreviewRow()

            var includeHolidayThemes by rememberSetting(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES)
            SettingsRowToggle(
                title = "Include Holiday Themes",
                subtitle = if (includeHolidayThemes) {
                    "Festive and Tis the Season Are Always Selectable in Appearance."
                } else {
                    "Off. Holiday Themes Appear Day After Thanksgiving Until Jan 1 (EST)."
                },
                icon = Symbols.Outlined.Palette,
                isChecked = includeHolidayThemes,
                onCheckedChange = {
                    includeHolidayThemes = it
                    updateWidgets(context)
                },
                showDivider = true
            )
            
            
            
            var simulateLatency by rememberSetting(SettingsManager.DEBUG_SIMULATE_LATENCY)
            SettingsRowToggle(
                title = "Simulate Web Latency",
                subtitle = "Adds a 2-Second Artificial Delay to Search Suggestions.",
                icon = Symbols.Outlined.HourglassEmpty,
                isChecked = simulateLatency,
                onCheckedChange = { simulateLatency = it },
                showDivider = true
            )

            var mockLargeDataset by rememberSetting(SettingsManager.DEBUG_MOCK_LARGE_DATASET)
            SettingsRowToggle(
                title = "Mock Large Dataset",
                subtitle = "Injects 50 Mock Contacts and Files into Search Lists.",
                icon = Symbols.Outlined.Layers,
                isChecked = mockLargeDataset,
                onCheckedChange = { mockLargeDataset = it },
                showDivider = true
            )

            var verboseLogging by rememberSetting(SettingsManager.DEBUG_VERBOSE_LOGGING)
            SettingsRowToggle(
                title = "Enable Verbose Logging",
                subtitle = "Print Query Logs and Load Frame Times in Logcat.",
                icon = Symbols.Outlined.Code,
                isChecked = verboseLogging,
                onCheckedChange = { verboseLogging = it },
                showDivider = true
            )
            

            var showPerfStats by rememberSetting(SettingsManager.DEBUG_SHOW_PERF_STATS)
            SettingsRowToggle(
                title = "Show Performance HUD",
                subtitle = "Render Search Latency and Results Count at Top of Overlay.",
                icon = Symbols.Outlined.Speed,
                isChecked = showPerfStats,
                onCheckedChange = { showPerfStats = it },
                showDivider = true
            )
            
            
            var mockTrending by rememberSetting(SettingsManager.DEBUG_MOCK_TRENDING)
            SettingsRowToggle(
                title = "Mock Trending Queries",
                subtitle = "Force Mock Trending Query Topics When Search Bar Is Empty.",
                icon = Symbols.AutoMirrored.Outlined.TrendingUp,
                isChecked = mockTrending,
                onCheckedChange = { mockTrending = it },
                showDivider = true
            )

            var forceSearchError by rememberSetting(SettingsManager.DEBUG_FORCE_SEARCH_ERROR)
            SettingsRowToggle(
                title = "Force Search API Error",
                subtitle = "Simulate Suggestion Fetch Failure and Display Error Banner.",
                icon = Symbols.Outlined.BugReport,
                isChecked = forceSearchError,
                onCheckedChange = { forceSearchError = it },
                showDivider = true
            )
            
            SettingsRow(
                title = "Disable Debug Mode",
                subtitle = "Turn Off Developer Settings and Exit.",
                icon = Symbols.Outlined.Close,
                onClick = onDisableDebug,
                showDivider = false
            )
        }
    }
}

/**
 * Locks Developer Settings again. A widget doodle preview and the holiday-theme override end first: their switches
 * live on the page being hidden, so left on they could never be turned off. The widgets are redrawn ([redraw]) only
 * when a preview was showing or turning off the holiday override changes the active theme.
 */
internal fun disableDebugMode(
    context: android.content.Context,
    prefs: SharedPreferences,
    redraw: () -> Unit = { com.pixel.intelligentsearch.feature.widget.SearchWidgetProvider.updateAllWidgets(context) }
) {
    val doodles = com.pixel.intelligentsearch.feature.widget.WidgetDoodles
    val hadPreview = doodles.previewing(prefs) != null
    if (hadPreview) doodles.preview(context, null, prefs, redraw)
    val hadHolidayOverride = prefs.getBoolean(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES.name, false)
    val themeChangedOnClear = hadHolidayOverride &&
        com.pixel.intelligentsearch.core.theme.ThemeMode.from(prefs.getString(SettingsManager.THEME.name, null)).isFestive &&
        !com.pixel.intelligentsearch.core.theme.ThemeMode.isHolidaySeason()
    prefs.edit {
        put(SettingsManager.DEBUG_UNLOCKED, false)
        if (hadHolidayOverride) put(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES, false)
    }
    if (!hadPreview && themeChangedOnClear) redraw()
}

/**
 * Shows any doodle on the widgets, whatever the date: the switch turns the preview on and off, and tapping the row
 * opens the doodle gallery to browse, play and test all of them (see [DoodleGallery]). Off, the widgets show today's
 * doodle (if any) again.
 */
@Composable
private fun DoodlePreviewRow() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val resources = androidx.compose.ui.platform.LocalResources.current
    val doodles = com.pixel.intelligentsearch.feature.widget.WidgetDoodles
    val prefs = remember(context) { SettingsManager.storedPrefs(context) }
    var shown by remember { mutableStateOf(doodles.previewing(prefs)) }
    var lastPicked by remember { mutableStateOf(shown ?: com.pixel.intelligentsearch.core.occasion.Occasion.entries.first()) }
    var browsing by remember { mutableStateOf(false) }

    fun show(doodle: com.pixel.intelligentsearch.core.occasion.Occasion?) {
        doodles.preview(context, doodle, prefs)
        shown = doodle
        if (doodle != null) lastPicked = doodle
    }

    SettingsRowToggle(
        title = "Preview Widget Doodles",
        subtitle = shown?.let { "Showing ${resources.getString(it.title)} on Your Widgets. Tap to Open the Gallery." }
            ?: "Off. Tap to Browse and Test All ${com.pixel.intelligentsearch.core.occasion.Occasion.entries.size} Doodles.",
        icon = DoodleBrushIcon,
        isChecked = shown != null,
        onCheckedChange = { on -> show(if (on) lastPicked else null) },
        onClick = { browsing = true },
        showDivider = true
    )
    if (browsing) {
        DoodleGalleryDialog(previewing = shown, onPreview = ::show, onDismiss = { browsing = false })
    }
}
