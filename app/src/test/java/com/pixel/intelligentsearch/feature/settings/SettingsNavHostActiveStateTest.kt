package com.pixel.intelligentsearch.feature.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.navigation3.runtime.NavEntry
import com.pixel.intelligentsearch.core.navigation.Route
import com.pixel.intelligentsearch.feature.tabs.SettingsTab
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SettingsNavHostActiveStateTest {

    @get:Rule
    val compose = createComposeRule()

    @Test
    fun isSettingsMainActiveTracksTabsRoutesAndDebugFallback() {
        assertTrue(isSettingsMainActive(Route.Main, SettingsTab.Settings, debugUnlocked = false))
        assertFalse(isSettingsMainActive(Route.Main, SettingsTab.Gallery, debugUnlocked = false))
        assertFalse(isSettingsMainActive(Route.Main, SettingsTab.Wellbeing, debugUnlocked = false))
        assertFalse(isSettingsMainActive(Route.Appearance, SettingsTab.Settings, debugUnlocked = false))
        assertTrue(isSettingsMainActive(Route.Debug, SettingsTab.Gallery, debugUnlocked = false))
        assertFalse(isSettingsMainActive(Route.Debug, SettingsTab.Settings, debugUnlocked = true))
    }

    @Test
    fun rememberedEntryProviderObservesUpdatedOnSettingsMainAcrossTabAndRouteChanges() {
        var currentRoute by mutableStateOf<Route>(Route.Main)
        var currentTab by mutableStateOf(SettingsTab.Wellbeing)
        val observedActiveStates = mutableListOf<Boolean>()

        compose.setContent {
            val onSettingsMain = isSettingsMainActive(currentRoute, currentTab, debugUnlocked = false)
            val currentOnSettingsMain by rememberUpdatedState(onSettingsMain)
            val entryProvider = remember {
                { route: Route ->
                    NavEntry(key = route, contentKey = route.key) {
                        observedActiveStates.add(currentOnSettingsMain)
                    }
                }
            }
            entryProvider(Route.Main).Content()
        }

        compose.waitForIdle()
        assertFalse("deep-linked Wellbeing tab starts inactive", observedActiveStates.last())

        // Switching to the Settings tab must flip isActive to true even though entryProvider was remembered.
        compose.runOnUiThread { currentTab = SettingsTab.Settings }
        compose.waitForIdle()
        assertTrue("Settings tab becomes active", observedActiveStates.last())

        // Navigating to a sub-screen must deactivate Settings Main again.
        compose.runOnUiThread { currentRoute = Route.WidgetCustomization }
        compose.waitForIdle()
        assertFalse("sub-screen deactivates Settings Main", observedActiveStates.last())
    }
}
