package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.di.appEntryPoint
import kotlinx.coroutines.launch

@Composable
fun SearchSourcesScreen(onNavigate: (Route) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val viewModel = LocalSettingsViewModel.current
    Box(modifier = Modifier.fillMaxSize()) {
        val morphAnimationEnabled by rememberSetting(SettingsManager.MORPH_ANIMATION_ENABLED) {}
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                SettingsTopBar("Search Sources", onBack)
            }
        ) { padding ->
            CardsAboveMorphAnimation(
                morphAnimationEnabled = morphAnimationEnabled,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(16.dp),
                    contentAlignment = androidx.compose.ui.Alignment.TopCenter
                ) {
                Column(
                    modifier = Modifier
                        .widthIn(max = com.pixel.intelligentsearch.core.ui.FoldablePosture.READING_MAX_WIDTH_DP)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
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

                    SegmentedSettingsCard {
                        item {
                            SettingsRowToggle(
                                title = "Apps",
                                subtitle = "Search installed apps and app shortcuts",
                                icon = Symbols.Outlined.Apps,
                                isChecked = searchApps,
                                onCheckedChange = { searchApps = it },
                                onClick = { onNavigate(Route.AppSearch) },
                                showDivider = false
                            )
                        }
                        item {
                            SettingsRowToggle(
                                title = "Web",
                                subtitle = "Search engines, live suggestions, and AI answers",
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
                                subtitle = "Find people to call, message, or email directly",
                                icon = Symbols.Outlined.Contacts,
                                isChecked = searchContacts,
                                onCheckedChange = { isChecked ->
                                    if (isChecked) contactsRequest.request() else searchContacts = false
                                },
                                onClick = { onNavigate(Route.ContactSearch) },
                                showDivider = false
                            )
                        }
                        item {
                            SettingsRowToggle(
                                title = "Files",
                                subtitle = "Search documents and photos in selected folders",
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
                                subtitle = "Evaluate math, unit conversions, and currency as you type",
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
                                    title = "Live Currency Rates",
                                    subtitle = if (torBlocked) {
                                        com.pixel.intelligentsearch.core.security.NetworkPolicy.blockSubtitle(
                                            com.pixel.intelligentsearch.core.security.NetworkPolicy.Block.TOR
                                        )
                                    } else {
                                        "Refresh exchange rates daily from the European Central Bank"
                                    },
                                    icon = Symbols.Outlined.CurrencyExchange,
                                    isChecked = liveCurrencyRates && !torBlocked,
                                    onCheckedChange = { if (!torBlocked) liveCurrencyRates = it },
                                    enabled = !torBlocked,
                                    showDivider = false
                                )
                            }
                        }
                    }
                }
                }
            }
        }
    }
}
