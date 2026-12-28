package com.pixel.intelligentsearch.feature.settings

import android.content.SharedPreferences
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.ui.symbols.Symbols

/** The search page: where its bar sits, the keyboard and voice, what it suggests, and how it opens and closes. */
@Composable
fun SearchPageScreen(prefs: SharedPreferences, onBack: () -> Unit) {
    SettingsPage("Search page", onBack) {
        val context = LocalContext.current
        var smartClipboard by rememberSetting(SettingsManager.SMART_CLIPBOARD_SUGGESTIONS)
        var showClipboardWarning by remember { mutableStateOf(false) }

        if (showClipboardWarning) {
            AlertDialog(
                onDismissRequest = { showClipboardWarning = false },
                properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
                title = { Text("Turn on smart clipboard?", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge) },
                // Scrolls, so its last lines are still read at the largest text in a short window.
                text = { Text(SMART_CLIPBOARD_DIALOG_TEXT, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.verticalScroll(rememberScrollState())) },
                confirmButton = {
                    TextButton(onClick = {
                        smartClipboard = true
                        showClipboardWarning = false
                    }) {
                        Text("Turn on", style = MaterialTheme.typography.labelLarge)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { showClipboardWarning = false }) {
                        Text("Cancel", style = MaterialTheme.typography.labelLarge)
                    }
                }
            )
        }

        SettingsSectionHeader("Layout")
        var bottomSearch by rememberSetting(SettingsManager.BOTTOM_SEARCH)
        SegmentedSettingsCard {
            item {
                SettingsRowToggle(
                    title = "Bottom search bar",
                    subtitle = "Place the search bar at the bottom of the search page",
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
                        title = "Bottom search results",
                        subtitle = "With the bottom search bar, list results from the bottom up",
                        icon = Symbols.Outlined.AlignVerticalBottom,
                        isChecked = bottomResult,
                        onCheckedChange = { bottomResult = it },
                        showDivider = false
                    )
                }
            }
        }

        KeyboardSettingsCard()

        SettingsSectionHeader("Suggestions")
        SegmentedSettingsCard {
            item {
                SettingsRowToggle(
                    title = "Smart clipboard suggestions",
                    subtitle = "Suggest actions for what you copy: open a link, call a number, search text or search an image with Lens",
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

        SettingsSectionHeader("Overlay and navigation")
        SegmentedSettingsCard {
            item {
                var enableSearchOverlay by rememberSetting(SettingsManager.SEARCH_OVERLAY_ENABLED) {
                    updateWidgets(context)
                    if (!prefs[SettingsManager.SEARCH_OVERLAY_ENABLED]) {
                        com.pixel.intelligentsearch.core.system.OverlayDismissal.request()
                    }
                }
                SettingsRowToggle(
                    title = "Use search overlay",
                    subtitle = "When off, the search bar widget opens the Google app instead",
                    icon = Symbols.Outlined.Layers,
                    isChecked = enableSearchOverlay,
                    onCheckedChange = { enableSearchOverlay = it },
                    showDivider = false
                )
            }
            item {
                var settingsBackToSearchOverlay by rememberSetting(SettingsManager.BACK_TO_SEARCH_OVERLAY) {}
                SettingsRowToggle(
                    title = "Swipe back to search",
                    subtitle = "Return to search when swiping back from Settings",
                    icon = Symbols.AutoMirrored.Outlined.ArrowBack,
                    isChecked = settingsBackToSearchOverlay,
                    onCheckedChange = { settingsBackToSearchOverlay = it },
                    showDivider = false
                )
            }
        }
    }
}

/** What turning on Smart Clipboard Suggestions gives the user, and when the app looks at what they copied. */
internal const val SMART_CLIPBOARD_DIALOG_TEXT =
    "Each time you open search, it offers a shortcut for what you last copied: open the link, call the number, or " +
        "search the text or picture. It looks only while search is open, and passwords copied from a password " +
        "manager are left out."
