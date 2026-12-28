package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting

/**
 * Search Behavior's Keyboard card: whether the assistant gesture opens search listening instead of typing, whether
 * the keyboard comes up when search opens, and whether Enter opens the first app when nothing is the Best Match.
 * Enter opens the top result (OverlayEnterKey).
 */
@Composable
internal fun KeyboardSettingsCard(part: SettingsPart = SettingsPart.ALL) {
    if (part.more) SettingsSectionHeader("Voice and Keyboard")
    SegmentedSettingsCard {
        if (part.more) {
            item {
                // Voice or keyboard is the first choice search opens with, so it leads the card.
                var assistantVoice by rememberSetting(SettingsManager.ASSISTANT_STARTS_WITH_VOICE)
                SettingsRowToggle(
                    title = "Start Assistant with Voice",
                    subtitle = "The Assistant Gesture Opens Search with the Microphone On. Works When Intelligent Search Is Your Default Assistant.",
                    icon = Symbols.Outlined.Mic,
                    isChecked = assistantVoice,
                    onCheckedChange = { assistantVoice = it },
                    showDivider = false
                )
            }
        }
        if (part.everyday) {
            item {
                var showKeyboard by rememberSetting(SettingsManager.SHOW_KEYBOARD_ON_OPEN)
                SettingsRowToggle(
                    title = "Show Keyboard When Search Opens",
                    subtitle = "Open Search with the Keyboard Up. When Off, Tap the Search Bar to Show It.",
                    icon = Symbols.Outlined.Keyboard,
                    isChecked = showKeyboard,
                    onCheckedChange = { showKeyboard = it },
                    showDivider = false
                )
            }
        }
        if (part.more) {
            item {
                // Quick Launch: with no Best Match, Enter opens the first app listed rather than searching the web.
                var quickLaunch by rememberSetting(SettingsManager.APP_QUICK_LAUNCH)
                SettingsRowToggle(
                    title = "Enter Opens the First App",
                    subtitle = "When Nothing Is the Best Match, Enter Opens the First App in the Results Instead of Searching the Web.",
                    icon = Symbols.AutoMirrored.Outlined.KeyboardReturn,
                    isChecked = quickLaunch,
                    onCheckedChange = { quickLaunch = it },
                    showDivider = false
                )
            }
        }
    }
}
