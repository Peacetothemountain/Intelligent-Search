package com.pixel.intelligentsearch.feature.settings

import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.ui.TorBrowserInstallDialog
import com.pixel.intelligentsearch.core.ui.symbols.Symbols

/** The phone's own readings, where search activity is kept, and how to reach the developer. */
@Composable
internal fun AboutScreen(prefs: SharedPreferences, onNavigate: (Route) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val isDebugUnlocked by rememberSetting(SettingsManager.DEBUG_UNLOCKED)
    var resumeTick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        resumeTick++
        onPauseOrDispose { }
    }
    SettingsPage("Health and about", onBack) {
        val searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE)
        var showTorBrowserSettingsDialog by remember { mutableStateOf(false) }
        val customEngineUrl by rememberSetting(SettingsManager.CUSTOM_SEARCH_ENGINE_URL)
        // Resolved off the main thread (it asks PackageManager which browsers are installed and default).
        val historyDestination by produceState<com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.Destination?>(
            initialValue = com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.lastFound(searchEngine, customEngineUrl),
            searchEngine, customEngineUrl, resumeTick
        ) {
            value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.forContext(context, searchEngine, customEngineUrl)
            }
        }

        if (showTorBrowserSettingsDialog) {
            TorBrowserInstallDialog(
                onDismiss = { showTorBrowserSettingsDialog = false }
            )
        }

        SegmentedSettingsCard {
            item {
                SettingsRow(
                    title = "Device health and security",
                    subtitle = "Battery, memory and hardware security",
                    icon = Symbols.Outlined.VerifiedUser,
                    onClick = { onNavigate(Route.DeviceHealth()) },
                    showDivider = false
                )
            }
            if (isDebugUnlocked) {
                item {
                    SettingsRow(
                        title = "Debug",
                        subtitle = "Developer tools and experiments",
                        icon = Symbols.Outlined.BugReport,
                        onClick = { onNavigate(Route.Debug) },
                        showDivider = false
                    )
                }
            }
        }
        SegmentedSettingsCard {
            if (searchEngine == "Google") {
                item {
                    SettingsRow(
                        title = "Google Activity",
                        subtitle = "View and manage your Google Activity",
                        icon = Symbols.Outlined.History,
                        onClick = {
                            try {
                                val intent = Intent(Intent.ACTION_VIEW, "https://myactivity.google.com/myactivity".toUri())
                                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(intent)
                            } catch (e: Exception) {
                                android.util.Log.w("IntelligentSearch", "Could not open Google Activity", e)
                                android.widget.Toast.makeText(context, "Couldn't open Google Activity.", android.widget.Toast.LENGTH_SHORT).show()
                            }
                        },
                        showDivider = false,
                    )
                }
            }
            item {
                SettingsRow(
                    title = "Browser history",
                    subtitle = historyDestination?.subtitle ?: "View your search history",
                    icon = Symbols.Outlined.TravelExplore,
                    onClick = {
                        val resolver = com.pixel.intelligentsearch.core.search.BrowserHistoryResolver
                        val destination = historyDestination ?: resolver.forContext(context, searchEngine, customEngineUrl)
                        when (destination) {
                            com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.Destination.InstallTor -> showTorBrowserSettingsDialog = true
                            is com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.Destination.Unavailable ->
                                android.widget.Toast.makeText(context, destination.message, android.widget.Toast.LENGTH_LONG).show()
                            else -> {
                                (destination as? com.pixel.intelligentsearch.core.search.BrowserHistoryResolver.Destination.App)?.note?.let {
                                    android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show()
                                }
                                try {
                                    resolver.intentFor(context, destination)?.let(context::startActivity)
                                } catch (e: Exception) {
                                    android.util.Log.w("IntelligentSearch", "Could not open browser history", e)
                                    android.widget.Toast.makeText(context, "Couldn't open browser history.", android.widget.Toast.LENGTH_SHORT).show()
                                }
                            }
                        }
                    },
                    showDivider = false,
                )
            }
        }
        // Always there, whatever the one-time rating line in At a Glance was answered with.
        SegmentedSettingsCard {
            item {
                SettingsRow(
                    title = "Rate Intelligent Search",
                    subtitle = "Rate on Google Play",
                    icon = Symbols.Outlined.Star,
                    onClick = { com.pixel.intelligentsearch.feature.search.RatingAsk.rate(context) },
                    showDivider = false
                )
            }
            item {
                SettingsRow(
                    title = "Send feedback",
                    subtitle = "Email the developer",
                    icon = Symbols.Filled.Email,
                    onClick = { com.pixel.intelligentsearch.feature.search.RatingAsk.feedback(context) },
                    showDivider = false
                )
            }
        }
    }
}
