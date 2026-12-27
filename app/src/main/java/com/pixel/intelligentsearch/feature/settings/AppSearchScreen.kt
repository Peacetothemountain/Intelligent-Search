package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.data.settings.get
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.SearchPillProfiles
import com.pixel.intelligentsearch.core.navigation.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun AppSearchScreen(prefs: SharedPreferences, onNavigate: (Route) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ioDispatcher = if (isRobolectricTest) Dispatchers.Unconfined else Dispatchers.IO
    var searchApps by rememberSetting(SettingsManager.SEARCH_APPS)
    Scaffold(containerColor = Color.Transparent, topBar = {
            SettingsTopBar("App Search", onBack)
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            contentAlignment = Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .widthIn(max = com.pixel.intelligentsearch.core.ui.FoldablePosture.READING_MAX_WIDTH_DP)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            PausedSourceBanner(
                sourceName = "App",
                isChecked = searchApps,
                onCheckedChange = { searchApps = it }
            )

            SettingsSectionHeader("App Settings")
            SegmentedSettingsCard {
                item {
                    SettingsRow(
                        title = "Choose Quick Panel Apps",
                        subtitle = "Choose the Apps in the Quick App Panel.",
                        icon = Symbols.Outlined.ViewCarousel,
                        onClick = { onNavigate(Route.SearchPills) },
                        showDivider = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Manage Hidden Apps",
                        subtitle = "Choose Apps That Never Show in Search.",
                        icon = Symbols.Outlined.VisibilityOff,
                        onClick = { onNavigate(Route.ManageHiddenApps) },
                        showDivider = false
                    )
                }
                item {
                    var fuzzySearch by rememberSetting(SettingsManager.APP_FUZZY_SEARCH)
                    SettingsRowToggle(
                        title = "Fuzzy Search",
                        subtitle = "Allow Typos When Searching for Apps.",
                        icon = Symbols.Outlined.Spellcheck,
                        isChecked = fuzzySearch,
                        onCheckedChange = { fuzzySearch = it },
                        showDivider = false
                    )
                }
            }

            // Quick App Panel settings live here in one place (toggle, context-aware mode, and max count).
            SettingsSectionHeader("Quick Panel Apps")
            val maxQuickPanelApps by rememberSetting(SettingsManager.SHORTCUT_RESULTS_COUNT)
            val pillProfiles = remember(prefs) { SearchPillProfiles(prefs) }
            // Keep the trim check and saved trim consistent with SearchPillsScreen by ignoring uninstalled defaults.
            // Runs off the main thread on real devices so PackageManager IPC never stalls slider release.
            suspend fun computeRemovedLabels(newMax: Int): List<String> = withContext(ioDispatcher) {
                if (prefs[SettingsManager.CONTEXT_AWARE_QUICK_APPS]) {
                    emptyList()
                } else {
                    withoutMissingDefaults(context, pillProfiles.pills())
                        .drop(newMax.coerceAtLeast(0))
                        .map { appLabel(context, it) }
                }
            }
            suspend fun applyMaxOffMain(newMax: Int) = withContext(ioDispatcher) {
                if (!prefs[SettingsManager.CONTEXT_AWARE_QUICK_APPS]) {
                    val raw = pillProfiles.pills()
                    val visible = withoutMissingDefaults(context, raw)
                    val trimmed = visible.take(newMax.coerceAtLeast(0))
                    if (trimmed.size < visible.size || (visible.size < raw.size && raw.size > newMax.coerceAtLeast(0))) {
                        pillProfiles.setPills(trimmed)
                    }
                }
                pillProfiles.setMaxQuickPanelApps(newMax)
            }
            // The slider moves freely; the max is set when the user lets go. A max below the apps chosen under
            // Application Search removes the extra apps from the bottom up, so it asks first unless told not to.
            var sliderMax by remember(maxQuickPanelApps) { mutableIntStateOf(maxQuickPanelApps) }
            var pendingTrim by remember { mutableStateOf<Pair<Int, List<String>>?>(null) }
            var requestMaxJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
            fun requestMax(newMax: Int) {
                requestMaxJob?.cancel()
                requestMaxJob = null
                sliderMax = newMax
                if (newMax == maxQuickPanelApps) return
                requestMaxJob = scope.launch {
                    val removed = computeRemovedLabels(newMax)
                    if (removed.isEmpty() || prefs[SettingsManager.QUICK_PANEL_TRIM_WARNING_DISMISSED]) {
                        applyMaxOffMain(newMax)
                    } else {
                        pendingTrim = newMax to removed
                    }
                }
            }
            pendingTrim?.let { (newMax, removed) ->
                if (removed.isNotEmpty()) WarningCard(
                    title = "Remove Apps from the Quick App Panel?",
                    message = quickPanelTrimMessage(newMax, removed),
                    acceptLabel = "Remove",
                    onAccept = {
                        requestMaxJob?.cancel()
                        requestMaxJob = null
                        pendingTrim = null
                        scope.launch { applyMaxOffMain(newMax) }
                    },
                    onDiscard = {
                        requestMaxJob?.cancel()
                        requestMaxJob = null
                        pendingTrim = null
                        sliderMax = maxQuickPanelApps
                    },
                    onDontShowAgain = {
                        requestMaxJob?.cancel()
                        requestMaxJob = null
                        prefs.edit { put(SettingsManager.QUICK_PANEL_TRIM_WARNING_DISMISSED, true) }
                        pendingTrim = null
                        scope.launch { applyMaxOffMain(newMax) }
                    },
                    onDismissRequest = {
                        requestMaxJob?.cancel()
                        requestMaxJob = null
                        pendingTrim = null
                        sliderMax = maxQuickPanelApps
                    }
                )
            }
            var quickAppPanel by rememberSetting(SettingsManager.QUICK_SEARCH_HORIZONTAL)
            SegmentedSettingsCard {
                item {
                    SettingsRowToggle(
                        title = "Quick App Panel",
                        subtitle = QUICK_APP_PANEL_SUBTITLE,
                        icon = Symbols.Outlined.ViewCompact,
                        isChecked = quickAppPanel,
                        onCheckedChange = { quickAppPanel = it },
                        showDivider = false
                    )
                }
                attached(visible = quickAppPanel) {
                    item {
                        var contextAwareApps by rememberSetting(SettingsManager.CONTEXT_AWARE_QUICK_APPS)
                        SettingsRowToggle(
                            title = "Context-Aware Quick Apps",
                            subtitle = "Fills the Quick App Panel with the Apps You Used Most Recently Instead of the Ones You Chose.",
                            icon = Symbols.Outlined.Insights,
                            isChecked = contextAwareApps,
                            onCheckedChange = { contextAwareApps = it },
                            showDivider = false
                        )
                    }
                }
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .settingHighlightPulse("Max Quick Panel Apps")
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // The rows above's icon column, so the title and slider start under their titles.
                        SliderLeadingIcon(Symbols.Outlined.Apps)
                        Column(modifier = Modifier.weight(1f)) {
                            TitleWithTrailing {
                                Text(
                                    "Max Quick Panel Apps",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = "$sliderMax",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                    ResetSettingIconButton(
                                        contentDescription = "Reset Max Quick Panel Apps",
                                        onClick = { requestMax(SettingsManager.SHORTCUT_RESULTS_COUNT.default) }
                                    )
                                }
                            }
                            // 1 to 20, the most apps Application Search lets you choose: past six the pills shrink to fit,
                            // and the panel scrolls for the rest. 16dp top keeps the reset button's 48dp touch area clear
                            // of the slider.
                            Android17Slider(
                                label = "Max Quick Panel Apps",
                                valueDescription = if (sliderMax == 1) "1 app" else "$sliderMax apps",
                                value = sliderMax.toFloat(),
                                onValueChange = { newValue ->
                                    sliderMax = newValue.toInt().coerceIn(1, SearchPillProfiles.MAX_PILLS)
                                },
                                onValueChangeFinished = { requestMax(sliderMax) },
                                valueRange = 1f..SearchPillProfiles.MAX_PILLS.toFloat(),
                                steps = SearchPillProfiles.MAX_PILLS - 2,
                                isSquiggly = false,
                                modifier = Modifier.padding(top = 16.dp, bottom = 12.dp)
                            )
                        }
                    }
                }
            }

            SettingsSectionHeader("Results Preferences")
            SegmentedSettingsCard {
                item {
                    PrioritySetting(SettingsManager.SEARCH_WEIGHT_APPS, "App")
                }
            }
        }
        }
    }
}

/** What the Quick App Panel switch does: its apps are the ones chosen under Application Search. */
internal const val QUICK_APP_PANEL_SUBTITLE =
    "The Apps You Chose for the Quick App Panel. Open Your Favorites Without Searching."

/** An installed app's name, or its package name when it isn't installed. */
private fun appLabel(context: android.content.Context, packageName: String): String = runCatching {
    val pm = context.packageManager
    pm.getApplicationLabel(pm.getApplicationInfo(packageName, 0)).toString()
}.getOrDefault(packageName)

/** What the remove-apps card says when Max Quick Panel Apps is lowered to [newMax], removing the apps named [removed]. */
internal fun quickPanelTrimMessage(newMax: Int, removed: List<String>): String {
    val names = when (removed.size) {
        1 -> removed[0]
        2 -> "${removed[0]} and ${removed[1]}"
        else -> removed.dropLast(1).joinToString(", ") + " and " + removed.last()
    }
    val apps = if (newMax == 1) "1 app" else "$newMax apps"
    return if (removed.size == 1) {
        "The Quick App Panel can then hold only $apps, so the last app in its list, $names, will be removed."
    } else {
        "The Quick App Panel can then hold only $apps, so its last ${removed.size} apps will be removed, starting from the bottom: $names."
    }
}
