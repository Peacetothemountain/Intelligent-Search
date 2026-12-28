package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import android.content.Context
import com.pixel.intelligentsearch.core.ui.uniqueItems
import com.pixel.intelligentsearch.core.ui.getAppName
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.data.*

/**
 * The row of quick-app pills beside the search bar; each searches its app for the current query. Shown while the
 * Quick App Panel setting is on, with up to Max Quick Panel Apps pills (see [quickPanelApps]).
 */
@Composable
internal fun OverlayQuickAppPanel(s: OverlayScope) {
    val viewModel = s.viewModel
    val quickApps = s.quickAppsSlice
    // A search limited to contacts, files or settings shows only those; an app pill would search with the symbol in it.
    if (quickApps.isScoped) return
    val settingsState = s.settingsState
    val performLaunch = s.performLaunch
    val launchIcons = s.launchIcons
    val openApp = s.openApp
    val context = LocalContext.current

    // With the panel off, the empty search still offers the apps likely to be opened next, until typing starts.
    val suggesting = !settingsState.quickSearchHorizontal && settingsState.suggestedApps && quickApps.isEmpty
    if (settingsState.quickSearchHorizontal || suggesting) {
        // Keyed on plain scope values (not snapshot state), so it follows recent apps and settings as they change.
        val pillPackages = remember(
            suggesting,
            settingsState.contextAwareQuickApps,
            settingsState.searchPills,
            settingsState.shortcutResultsCount,
            settingsState.hiddenApps,
            quickApps.recentApps,
            quickApps.likelyApps
        ) {
            // Suggested: the apps the user opens, then the panel's chosen apps until there are enough of those.
            val likely = quickApps.recentApps.take(quickApps.likelyApps).map { it.packageName }
            quickPanelApps(
                !suggesting && settingsState.contextAwareQuickApps,
                if (suggesting) (likely + settingsState.searchPills.split(",")).joinToString(",") else settingsState.searchPills,
                quickApps.recentApps.map { it.packageName },
                settingsState.shortcutResultsCount,
                settingsState.hiddenApps
            )
        }
        // Names the overlay already has for its apps, so most pills never ask PackageManager for one. A package with
        // two icons (Phone and Contacts) is named by the screen its pill opens, looked up off the main thread.
        val severalIcons = remember(quickApps.allApps) {
            quickApps.allApps.groupBy { it.packageName }
                .filterValues { icons -> icons.any { it.activityName != icons.first().activityName } }.keys
        }
        val knownNames = remember(quickApps.recentApps, quickApps.allApps, severalIcons) {
            buildMap {
                // A recent app's name can be either icon's, so a package with two is named by its pill's screen alone.
                for (app in quickApps.recentApps) if (app.packageName !in severalIcons) putIfAbsent(app.packageName, app.name)
                for (app in quickApps.allApps) if (app.packageName !in severalIcons) putIfAbsent(app.packageName, app.name)
            }
        }
        val dynamicScale = if (pillPackages.size > 6) (6f / pillPackages.size.toFloat()).coerceIn(0.6f, 1f) else 1f
        // No empty row holding space above the bar while there is nothing to suggest yet.
        if (suggesting && pillPackages.isEmpty()) return
        LazyRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 12.dp),
            contentPadding = PaddingValues(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            uniqueItems(pillPackages, key = { pkg -> "pill_$pkg" }, contentType = { "pill" }) { packageName ->
                        val iconKey = LaunchIconKeys.pill(packageName)
                        QuickAppPill(
                            packageName, settingsState.activeIconPack, dynamicScale, knownName = knownNames[packageName],
                            appLabel = if (packageName in severalIcons) ::launchScreenName else ::getAppName,
                            launchIcon = LaunchIconTarget(launchIcons, iconKey)
                        ) {
                            val searchStr = s.uiState.query
                            if (searchStr.isEmpty()) {
                                performLaunch(packageName, null, null, LaunchSource.tap(iconKey))
                            } else {
                                val intent = quickAppSearchIntent(context, packageName, searchStr)
                                if (intent != null) {
                                    viewModel.addSearchHistory(searchStr)
                                    // The app opens on the query out of its pill's icon, as when it is just opened.
                                    openApp(packageName, null, null, LaunchSource.tap(iconKey)) { launch ->
                                        launch.sourceBounds?.let { intent.sourceBounds = it }
                                        intent.addFlags(launch.intentFlags)
                                        launchSafeIntent(context, intent, launch.options)
                                    }
                                } else {
                                    android.widget.Toast.makeText(
                                        context,
                                        couldNotOpenAppMessage(knownNames[packageName]),
                                        android.widget.Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
        }
    }
}

/**
 * The packages the quick-app panel shows: the recent apps with Context Aware Quick Apps on, otherwise the chosen
 * Quick Launch apps ([chosenApps], comma separated) in their order. Either way at most [maxApps], the Max Quick Panel
 * Apps setting; past six the pills shrink to fit, and the row scrolls for the rest.
 */
internal fun quickPanelApps(
    contextAware: Boolean,
    chosenApps: String,
    recentApps: List<String>,
    maxApps: Int,
    hiddenApps: Set<String> = emptySet()
): List<String> {
    val apps = if (contextAware) recentApps else chosenApps.split(",").map { it.trim() }.filter { it.isNotBlank() }
    return apps.asSequence().filter { it !in hiddenApps }.distinct().take(maxApps).toList()
}

/** The name of the screen [packageName] opens to, for a package with several icons; its app's name failing that. */
private fun launchScreenName(context: Context, packageName: String): String =
    com.pixel.intelligentsearch.core.data.SystemDataProvider.launchScreenName(context, packageName) ?: getAppName(context, packageName)

/**
 * One quick-app pill: [packageName]'s themed icon and name. The name is [knownName], from the app lists the overlay
 * already holds, when it has one; otherwise [appLabel] looks it up off the main thread like the icon, since a
 * PackageManager call during composition stalls the frame. The pill shows once it has both.
 */
@Composable
internal fun QuickAppPill(
    packageName: String,
    activeIconPack: String,
    scale: Float,
    knownName: String? = null,
    appLabel: (Context, String) -> String = ::getAppName,
    launchIcon: LaunchIconTarget? = null,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    val appIcon = rememberAppIcon(packageName, activeIconPack).themed
    val appNameState = remember(packageName) { mutableStateOf(knownName) }
    LaunchedEffect(packageName) {
        if (appNameState.value == null) {
            appNameState.value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { appLabel(context, packageName) }
        }
    }
    val appName = appNameState.value
    if (appIcon != null && appName != null) {
        SearchPill(iconBitmap = appIcon, title = appName, scale = scale, launchIcon = launchIcon, onClick = onClick)
    }
}
