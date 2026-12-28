package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pixel.intelligentsearch.feature.search.ContactActions

@Composable
fun ContactSearchScreen(prefs: SharedPreferences, onBack: () -> Unit) {
    val context = LocalContext.current
    val viewModel = LocalSettingsViewModel.current
    var searchContacts by rememberSetting(SettingsManager.SEARCH_CONTACTS)
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME && searchContacts &&
                context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) != android.content.pm.PackageManager.PERMISSION_GRANTED
            ) {
                searchContacts = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    val contactsRequest = rememberContactsRequest { granted ->
        searchContacts = granted
        if (granted) viewModel?.reindexContacts()
    }
    Scaffold(containerColor = Color.Transparent, topBar = {
            SettingsTopBar("Contact Search", onBack)
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            contentAlignment = androidx.compose.ui.Alignment.TopCenter
        ) {
        Column(
            modifier = Modifier
                .widthIn(max = com.pixel.intelligentsearch.core.ui.FoldablePosture.READING_MAX_WIDTH_DP)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            PausedSourceBanner(
                sourceName = "Contact",
                isChecked = searchContacts,
                onCheckedChange = { on -> if (on) contactsRequest.request() else searchContacts = false }
            )
            SegmentedSettingsCard {
                item {
                    val context = LocalContext.current
                    var directCall by rememberSetting(SettingsManager.CONTACT_DIRECT_CALL)
                    var canCallDirectly by remember { mutableStateOf(ContactActions.canCallDirectly(context)) }
                    val lifecycleOwner = LocalLifecycleOwner.current
                    DisposableEffect(lifecycleOwner, context) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_RESUME) {
                                canCallDirectly = ContactActions.canCallDirectly(context)
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                    }
                    // Placing the call needs the user's say-so; turned on without it, a tap opens the dialer instead.
                    val phoneCalls = rememberPhoneCallsRequest {
                        canCallDirectly = ContactActions.canCallDirectly(context)
                    }
                    SettingsRowToggle(
                        title = "Direct Call",
                        subtitle = if (directCall && !canCallDirectly) {
                            "Phone Calls Permission Is Off. Tapping a Contact Opens the Dialer Instead."
                        } else {
                            "Tap a Contact to Call Right Away Instead of Opening the Dialer."
                        },
                        icon = Symbols.Outlined.Call,
                        isChecked = directCall,
                        onCheckedChange = {
                            directCall = it
                            if (it) phoneCalls.request()
                        },
                        showDivider = false
                    )
                }
                item {
                    // Android doesn't tell the app which assistant is asking, so it can't check that assistant's
                    // own contacts permission; sharing therefore needs this separate, off-by-default consent.
                    var shareWithAssistants by rememberSetting(SettingsManager.APP_FUNCTIONS_SHARE_CONTACTS)
                    SettingsRowToggle(
                        title = "Share with Assistants",
                        subtitle = "Let On-Device Assistants Search Your Contacts Through Intelligent Search.",
                        icon = Symbols.Outlined.Assistant,
                        isChecked = shareWithAssistants,
                        onCheckedChange = { shareWithAssistants = it },
                        showDivider = false
                    )
                }
                item {
                    ResultsCountSetting(SettingsManager.CONTACT_RESULTS_COUNT, "Contact", defaultCount = 5)
                }
                item {
                    PrioritySetting(SettingsManager.SEARCH_WEIGHT_CONTACTS, "Contact")
                }
            }
        }
        }
    }
}
