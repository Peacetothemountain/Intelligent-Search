package com.pixel.intelligentsearch.feature.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting

/** Discover: its button and cards, and At a Glance above the empty search. */
@Composable
fun DiscoverSettingsScreen(onBack: () -> Unit) {
    SettingsPage("Discover", onBack) {
        val todayButton by rememberSetting(SettingsManager.TODAY_BUTTON)
        SegmentedSettingsCard {
            todaySettingsSegments(button = todayButton)
        }
        AtAGlanceSettingsCard()
    }
}
