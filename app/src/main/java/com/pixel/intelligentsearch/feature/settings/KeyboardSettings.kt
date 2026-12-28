package com.pixel.intelligentsearch.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.ui.symbols.Symbols

/**
 * Search page's Keyboard card: whether the assistant gesture opens search listening instead of typing, whether
 * the keyboard comes up when search opens, and whether Enter opens the first app when nothing is the Best Match.
 * Enter opens the top result (OverlayEnterKey).
 */
@Composable
internal fun KeyboardSettingsCard() {
    SettingsSectionHeader("Voice and keyboard")
    SegmentedSettingsCard {
        item {
            // Voice or keyboard is the first choice search opens with, so it leads the card.
            var assistantVoice by rememberSetting(SettingsManager.ASSISTANT_STARTS_WITH_VOICE)
            SettingsRowToggle(
                title = "Start assistant with voice",
                subtitle = "The assistant gesture opens search with the microphone on. Works when Intelligent Search is your default assistant.",
                icon = Symbols.Outlined.Mic,
                isChecked = assistantVoice,
                onCheckedChange = { assistantVoice = it },
                showDivider = false
            )
        }
        item {
            var showKeyboard by rememberSetting(SettingsManager.SHOW_KEYBOARD_ON_OPEN)
            SettingsRowToggle(
                title = "Show keyboard when search opens",
                subtitle = "Open search with the keyboard up. When off, tap the search bar to show it.",
                icon = Symbols.Outlined.Keyboard,
                isChecked = showKeyboard,
                onCheckedChange = { showKeyboard = it },
                showDivider = false
            )
        }
        item {
            // Quick Launch: with no Best Match, Enter opens the first app listed rather than searching the web.
            var quickLaunch by rememberSetting(SettingsManager.APP_QUICK_LAUNCH)
            SettingsRowToggle(
                title = "Enter opens the first app",
                subtitle = "When nothing is the best match, Enter opens the first app instead of searching the web",
                icon = Symbols.AutoMirrored.Outlined.KeyboardReturn,
                isChecked = quickLaunch,
                onCheckedChange = { quickLaunch = it },
                showDivider = false
            )
        }
    }
}
