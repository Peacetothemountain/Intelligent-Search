package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.outlined.Insights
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** What turning on Smart Clipboard Suggestions gives the user, and when the app looks at what they copied. */
internal const val SMART_CLIPBOARD_DIALOG_TEXT =
    "Each time you open search, it offers a shortcut for what you last copied: open the link, call the number, or " +
        "search the text or picture. It looks only while search is open, and passwords copied from a password " +
        "manager are left out."

/** Search Behavior: the overlay's layout and suggestions, then the Keyboard and At a Glance cards. */
@Composable
fun SearchBehaviorScreen(prefs: SharedPreferences, onBack: () -> Unit) {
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
            SegmentedSettingsCard {
                item {
                    var bottomSearch by rememberSetting(SettingsManager.BOTTOM_SEARCH)
                    SettingsRowToggle(
                        title = "Bottom Search Bar",
                        subtitle = "Place the Search Bar at the Bottom of the Search Overlay Page.",
                        icon = Symbols.Outlined.VerticalAlignBottom,
                        isChecked = bottomSearch,
                        onCheckedChange = { bottomSearch = it },
                        showDivider = false
                    )
                }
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
                item {
                    var compactList by rememberSetting(SettingsManager.QUICK_SEARCH_HORIZONTAL)
                    SettingsRowToggle(
                        title = "Quick App Panel",
                        subtitle = QUICK_APP_PANEL_SUBTITLE,
                        icon = Symbols.Outlined.ViewCompact,
                        isChecked = compactList,
                        onCheckedChange = { compactList = it },
                        showDivider = false
                    )
                }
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
            }
            KeyboardSettingsCard()
            AtAGlanceSettingsCard()
        }
    }
}
