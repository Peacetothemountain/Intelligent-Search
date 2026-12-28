package com.pixel.intelligentsearch.feature.settings

import android.Manifest
import android.content.SharedPreferences
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.di.appEntryPoint
import com.pixel.intelligentsearch.feature.search.rememberNotificationAccessGranted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** What a search looks through, how much of each it lists and in what order. */
@Composable
fun ResultsScreen(prefs: SharedPreferences, onNavigate: (Route) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val viewModel = LocalSettingsViewModel.current
    SettingsPage("Results", onBack) {
        val scope = androidx.compose.runtime.rememberCoroutineScope()
        val syncCurrencyRates: () -> Unit = {
            val rates = context.appEntryPoint.currencyRateRepository()
            scope.launch(kotlinx.coroutines.Dispatchers.IO) { rates.syncSchedule() }
        }
        var searchApps by rememberSetting(SettingsManager.SEARCH_APPS)
        var searchWeb by rememberSetting(SettingsManager.SEARCH_WEB, onChanged = syncCurrencyRates)
        var searchContacts by rememberSetting(SettingsManager.SEARCH_CONTACTS)
        var searchFiles by rememberSetting(SettingsManager.SEARCH_FILES)

        val lifecycleOwner = LocalLifecycleOwner.current
        DisposableEffect(lifecycleOwner) {
            val observer = LifecycleEventObserver { _, event ->
                // Only follow a revoked permission downward: the user may have turned Contacts off
                // with the permission still granted, and that choice must survive leaving the screen.
                if (event == Lifecycle.Event.ON_RESUME && searchContacts &&
                    context.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED
                ) {
                    searchContacts = false
                }
            }
            lifecycleOwner.lifecycle.addObserver(observer)
            onDispose {
                lifecycleOwner.lifecycle.removeObserver(observer)
            }
        }

        // Declining once just leaves Contacts off; declined for good, the request offers Android's
        // settings.
        val contactsRequest = rememberContactsRequest { granted ->
            searchContacts = granted
            if (granted) viewModel?.reindexContacts()
        }

        // Any of Web, Calculator, or Live Currency Rates can stop or allow the daily rates download;
        // bring it in line at once off the main thread so the switch never waits.
        var searchCalc by rememberSetting(SettingsManager.SEARCH_CALCULATOR, onChanged = syncCurrencyRates)

        val notificationAccess = rememberNotificationAccessGranted()
        SettingsSectionHeader("What to search")
        SegmentedSettingsCard {
            item {
                SettingsRowToggle(
                    title = "Apps",
                    subtitle = "Search the apps on your phone",
                    icon = Symbols.Outlined.Apps,
                    isChecked = searchApps,
                    onCheckedChange = { searchApps = it },
                    showDivider = false
                )
            }
            item {
                SettingsRowToggle(
                    title = "Web",
                    subtitle = "Web searches, suggestions and AI Answers",
                    icon = Symbols.Outlined.Language,
                    isChecked = searchWeb,
                    onCheckedChange = { searchWeb = it },
                    onClick = { onNavigate(Route.WebSearch) },
                    showDivider = false
                )
            }
            item {
                SettingsRowToggle(
                    title = "Contacts",
                    subtitle = "Find people as you type, then call or message them",
                    icon = Symbols.Outlined.Contacts,
                    isChecked = searchContacts,
                    onCheckedChange = { isChecked ->
                        if (isChecked) contactsRequest.request() else searchContacts = false
                    },
                    showDivider = false
                )
            }
            item {
                SettingsRowToggle(
                    title = "Files",
                    subtitle = "Search files and media in the folders you choose",
                    icon = Symbols.Outlined.Folder,
                    isChecked = searchFiles,
                    onCheckedChange = { isChecked ->
                        searchFiles = isChecked
                        if (!isChecked) {
                            runCatching {
                                val app = context.applicationContext
                                val ep = dagger.hilt.android.EntryPointAccessors.fromApplication(
                                    app,
                                    com.pixel.intelligentsearch.di.AppEntryPoint::class.java
                                )
                                ep.applicationScope().launch { ep.fileContentIndex().syncWithSettings(app, pruneRevoked = true) }
                            }
                        }
                    },
                    onClick = { onNavigate(Route.FileSearch) },
                    showDivider = false
                )
            }
            item {
                SettingsRowToggle(
                    title = "Calculator",
                    subtitle = "Answer math, unit conversions and currency as you type",
                    icon = Symbols.Outlined.Calculate,
                    isChecked = searchCalc,
                    onCheckedChange = { searchCalc = it },
                    showDivider = false
                )
            }
            // Currency answers come from the Calculator, so their rates only matter while it is on.
            attached(visible = searchCalc) {
                item {
                    var liveCurrencyRates by rememberSetting(SettingsManager.LIVE_CURRENCY_RATES, onChanged = syncCurrencyRates)
                    val searchEngine by rememberSetting(SettingsManager.SEARCH_ENGINE)
                    val torBlocked = com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(searchEngine)
                    SettingsRowToggle(
                        title = "Live currency rates",
                        subtitle = if (torBlocked) {
                            com.pixel.intelligentsearch.core.security.NetworkPolicy.blockSubtitle(
                                com.pixel.intelligentsearch.core.security.NetworkPolicy.Block.TOR
                            )
                        } else {
                            "Update currency rates daily from the European Central Bank"
                        },
                        icon = Symbols.Outlined.CurrencyExchange,
                        isChecked = liveCurrencyRates && !torBlocked,
                        onCheckedChange = { if (!torBlocked) liveCurrencyRates = it },
                        enabled = !torBlocked,
                        showDivider = false
                    )
                }
            }
            attached(visible = notificationAccess) {
                item {
                    var recallDismissed by rememberSetting(SettingsManager.RECALL_DISMISSED_NOTIFICATIONS) {
                        if (!prefs[SettingsManager.RECALL_DISMISSED_NOTIFICATIONS]) {
                            context.appEntryPoint.notificationIndex().clearDismissed()
                        }
                    }
                    SettingsRowToggle(
                        title = "Recall dismissed notifications",
                        subtitle = "Keep dismissed notifications searchable in memory for 24 hours",
                        icon = Symbols.Outlined.History,
                        isChecked = recallDismissed,
                        onCheckedChange = { recallDismissed = it },
                        showDivider = false
                    )
                }
            }
        }

        SettingsSectionHeader("How many to show")
        SegmentedSettingsCard {
            item { ResultsCountSetting(SettingsManager.CONTACT_RESULTS_COUNT, "Contact", defaultCount = 5) }
            item { ResultsCountSetting(SettingsManager.WEB_RESULTS_COUNT, "Web", defaultCount = 5) }
            item { ResultsCountSetting(SettingsManager.FILE_RESULTS_COUNT, "File", defaultCount = 5) }
        }

        ResultOrderSettings()
        AppResultSettings(prefs, onNavigate)
        ContactResultSettings()
    }
}
