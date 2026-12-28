package com.pixel.intelligentsearch.feature.settings

import android.content.SharedPreferences
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.SearchPillProfiles
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.put
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.isRobolectricTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Results page's Apps section: typos, hidden apps, suggested apps and the Quick App Panel. */
@Composable
internal fun AppResultSettings(prefs: SharedPreferences, onNavigate: (Route) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val ioDispatcher = if (isRobolectricTest) Dispatchers.Unconfined else Dispatchers.IO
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
    // The quick app panel removes the extra apps from the bottom up, so it asks first unless told not to.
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
            title = "Remove apps from the quick app panel?",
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
    SettingsSectionHeader("Apps")
    SegmentedSettingsCard {
        item {
            var fuzzySearch by rememberSetting(SettingsManager.APP_FUZZY_SEARCH)
            SettingsRowToggle(
                title = "Fuzzy search",
                subtitle = "Allow typos when searching for apps",
                icon = Symbols.Outlined.Spellcheck,
                isChecked = fuzzySearch,
                onCheckedChange = { fuzzySearch = it },
                showDivider = false
            )
        }
        item {
            SettingsRow(
                title = "Manage hidden apps",
                subtitle = "Choose apps that never show in search",
                icon = Symbols.Outlined.VisibilityOff,
                onClick = { onNavigate(Route.ManageHiddenApps) },
                showDivider = false
            )
        }
        item {
            var suggestedApps by rememberSetting(SettingsManager.SUGGESTED_APPS)
            SettingsRowToggle(
                title = "Suggested apps",
                subtitle = "Apps you're likely to open next before you type, when the quick app panel is off",
                icon = Symbols.Outlined.AutoAwesome,
                isChecked = suggestedApps && !quickAppPanel,
                onCheckedChange = { suggestedApps = it },
                enabled = !quickAppPanel,
                showDivider = false
            )
        }
        item {
            SettingsRowToggle(
                title = "Quick app panel",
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
                    title = "Context-aware quick apps",
                    subtitle = "Fill the quick app panel with your recent apps instead of the ones you chose",
                    icon = Symbols.Outlined.Insights,
                    isChecked = contextAwareApps,
                    onCheckedChange = { contextAwareApps = it },
                    showDivider = false
                )
            }
            item {
                SettingsRow(
                    title = "Choose quick panel apps",
                    subtitle = "Pick the apps in the quick app panel",
                    icon = Symbols.Outlined.ViewCarousel,
                    onClick = { onNavigate(Route.SearchPills) },
                    showDivider = false
                )
            }
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .settingHighlightPulse("Max quick panel apps")
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // The rows above's icon column, so the title and slider start under their titles.
                    SliderLeadingIcon(Symbols.Outlined.Apps)
                    Column(modifier = Modifier.weight(1f)) {
                        TitleWithTrailing {
                            Text(
                                "Max quick panel apps",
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
                                    contentDescription = "Reset max quick panel apps",
                                    onClick = { requestMax(SettingsManager.SHORTCUT_RESULTS_COUNT.default) }
                                )
                            }
                        }
                        // 1 to 20, the most apps the quick app panel lets you choose: past six the pills shrink to fit,
                        // and the panel scrolls for the rest. 16dp top keeps the reset button's 48dp touch area clear
                        // of the slider.
                        Android17Slider(
                            label = "Max quick panel apps",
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
    }
}

/** What the Quick App Panel switch does: its apps are the ones chosen under the quick app panel. */
internal const val QUICK_APP_PANEL_SUBTITLE =
    "Show your chosen apps above the bar before you type"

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
        "The quick app panel can then hold only $apps, so the last app in its list, $names, will be removed."
    } else {
        "The quick app panel can then hold only $apps, so its last ${removed.size} apps will be removed, starting from the bottom: $names."
    }
}
