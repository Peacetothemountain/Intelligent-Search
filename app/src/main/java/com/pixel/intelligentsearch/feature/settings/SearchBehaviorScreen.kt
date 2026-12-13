package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.answers.TemperatureChoice
import com.pixel.intelligentsearch.core.answers.TemperatureUnit
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.navigation.Route
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** What turning on Smart Clipboard Suggestions gives the user, and when the app looks at what they copied. */
internal const val SMART_CLIPBOARD_DIALOG_TEXT =
    "Each time you open search, it offers a shortcut for what you last copied: open the link, call the number, or " +
        "search the text or picture. It looks only while search is open, and passwords copied from a password " +
        "manager are left out."

/** Search Behavior: layout & suggestions, overlay & navigation, Discover Overlay, Voice & Keyboard, and At a Glance. */
@Composable
fun SearchBehaviorScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit
) = SearchBehaviorScreen(prefs = prefs, onBack = onBack, onNavigate = {})

@Composable
internal fun SearchBehaviorScreen(
    prefs: SharedPreferences,
    onBack: () -> Unit,
    onNavigate: (Route) -> Unit
) {
    val context = LocalContext.current
    Scaffold(
        containerColor = Color.Transparent,
        topBar = {
            SettingsTopBar("Search Behavior", onBack)
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            var smartClipboard by rememberSetting(SettingsManager.SMART_CLIPBOARD_SUGGESTIONS)
            var showClipboardWarning by remember { mutableStateOf(false) }

            if (showClipboardWarning) {
                AlertDialog(
                    onDismissRequest = { showClipboardWarning = false },
                    properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
                    title = { Text("Turn On Smart Clipboard?", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge) },
                    // Scrolls, so its last lines are still read at the largest text in a short window.
                    text = { Text(SMART_CLIPBOARD_DIALOG_TEXT, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.verticalScroll(rememberScrollState())) },
                    confirmButton = {
                        TextButton(onClick = {
                            smartClipboard = true
                            showClipboardWarning = false
                        }) {
                            Text("Turn On", style = MaterialTheme.typography.labelLarge)
                        }
                    },
                    dismissButton = {
                        TextButton(onClick = { showClipboardWarning = false }) {
                            Text("Cancel", style = MaterialTheme.typography.labelLarge)
                        }
                    }
                )
            }

            SettingsSectionHeader("Layout and Suggestions")
            var bottomSearch by rememberSetting(SettingsManager.BOTTOM_SEARCH)
            SegmentedSettingsCard {
                item {
                    SettingsRowToggle(
                        title = "Bottom Search Bar",
                        subtitle = "Place the Search Bar at the Bottom of the Search Overlay Page.",
                        icon = Symbols.Outlined.VerticalAlignBottom,
                        isChecked = bottomSearch,
                        onCheckedChange = { bottomSearch = it },
                        showDivider = false
                    )
                }
                attached(visible = bottomSearch) {
                    item {
                        var bottomResult by rememberSetting(SettingsManager.BOTTOM_SEARCH_RESULT)
                        SettingsRowToggle(
                            title = "Bottom Search Results",
                            subtitle = "With the Bottom Search Bar, List Results from the Bottom Up.",
                            icon = Symbols.Outlined.AlignVerticalBottom,
                            isChecked = bottomResult,
                            onCheckedChange = { bottomResult = it },
                            showDivider = false
                        )
                    }
                }
                item {
                    SettingsRowToggle(
                        title = "Smart Clipboard Suggestions",
                        subtitle = "Suggests Actions for What You Copy: Open a Link, Call a Number, Search Text or Search an Image with Lens.",
                        icon = Symbols.Outlined.ContentPaste,
                        isChecked = smartClipboard,
                        onCheckedChange = {
                            if (it) {
                                showClipboardWarning = true
                            } else {
                                smartClipboard = false
                            }
                        },
                        showDivider = false
                    )
                }
                item {
                    SettingsRow(
                        title = "Quick App Panel Settings",
                        subtitle = "Manage Quick App Panel, Context-Aware Apps and App Count in App Search.",
                        icon = Symbols.Outlined.ViewCompact,
                        onClick = { onNavigate(Route.AppSearch) },
                        showDivider = false
                    )
                }
            }

            SettingsSectionHeader("Overlay and Navigation")
            SegmentedSettingsCard {
                item {
                    var enableSearchOverlay by rememberSetting(SettingsManager.SEARCH_OVERLAY_ENABLED) {
                        updateWidgets(context)
                        if (!prefs[SettingsManager.SEARCH_OVERLAY_ENABLED]) {
                            com.pixel.intelligentsearch.core.system.OverlayDismissal.request()
                        }
                    }
                    SettingsRowToggle(
                        title = "Enable Search Overlay Page",
                        subtitle = "When Off, the Search Bar Widget Opens the Google App's Search Instead.",
                        icon = Symbols.Outlined.Layers,
                        isChecked = enableSearchOverlay,
                        onCheckedChange = { enableSearchOverlay = it },
                        showDivider = false
                    )
                }
                item {
                    var settingsBackToSearchOverlay by rememberSetting(SettingsManager.BACK_TO_SEARCH_OVERLAY) {}
                    SettingsRowToggle(
                        title = "Back Swipe to Enter Search Overlay Page",
                        subtitle = "Swipe Back from Settings to Return to Search.",
                        icon = Symbols.AutoMirrored.Outlined.ArrowBack,
                        isChecked = settingsBackToSearchOverlay,
                        onCheckedChange = { settingsBackToSearchOverlay = it },
                        showDivider = false
                    )
                }
                item {
                    // Weather in search answers and on the Discover Overlay. Automatic names the scale it picked.
                    var temperatureChoice by rememberSetting(SettingsManager.TEMPERATURE_UNIT)
                    val temperature = TemperatureChoice.from(temperatureChoice)
                    SettingsDropdownRow(
                        title = "Temperature",
                        subtitle = if (temperature == TemperatureChoice.AUTOMATIC) {
                            "Automatic (${TemperatureUnit.forLocale(androidx.compose.ui.platform.LocalLocale.current.platformLocale).symbol}), From Your Region"
                        } else temperature.label,
                        icon = Symbols.Outlined.Thermostat,
                        options = TemperatureChoice.entries.map { it.label },
                        selectedOption = temperature.label,
                        onOptionSelected = { label ->
                            TemperatureChoice.entries.firstOrNull { it.label == label }?.let { temperatureChoice = it.storedValue }
                        },
                        showDivider = false
                    )
                }
                item {
                    var vibrationEnabled by rememberSetting(SettingsManager.VIBRATION)
                    SettingsRowToggle(
                        title = "System Vibration",
                        subtitle = "A Light Vibration as You Tap and Swipe in Intelligent Search.",
                        icon = Symbols.Outlined.Vibration,
                        isChecked = vibrationEnabled,
                        // The haptic engines read this setting on every haptic, so saving it is enough.
                        onCheckedChange = { vibrationEnabled = it },
                        showDivider = false
                    )
                }
            }

            SettingsSectionHeader("Discover Overlay")
            val todayButton by rememberSetting(SettingsManager.TODAY_BUTTON)
            SegmentedSettingsCard {
                todaySettingsSegments(button = todayButton)
            }

            KeyboardSettingsCard()
            AtAGlanceSettingsCard()
        }
    }
}
