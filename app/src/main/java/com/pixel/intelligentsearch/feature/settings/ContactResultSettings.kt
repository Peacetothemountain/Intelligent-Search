package com.pixel.intelligentsearch.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.ContactActions

/** The Results page's Contacts section: what a tap on a person does, and whether assistants may search them. */
@Composable
internal fun ContactResultSettings() {
    SettingsSectionHeader("Contacts")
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
                title = "Direct call",
                subtitle = if (directCall && !canCallDirectly) {
                    "Phone calls permission is off. Tapping a contact opens the dialer instead."
                } else {
                    "Tap a contact to call right away instead of opening the dialer"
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
                title = "Share with assistants",
                subtitle = "Let on-device assistants search your contacts through Intelligent Search",
                icon = Symbols.Outlined.Assistant,
                isChecked = shareWithAssistants,
                onCheckedChange = { shareWithAssistants = it },
                showDivider = false
            )
        }
    }
}
