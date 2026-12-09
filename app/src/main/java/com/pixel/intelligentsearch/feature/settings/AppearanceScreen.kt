package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import kotlin.math.roundToInt
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.theme.ThemeMode
import com.pixel.intelligentsearch.core.answers.TemperatureChoice
import com.pixel.intelligentsearch.core.answers.TemperatureUnit
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.content.SharedPreferences
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.outlined.AutoAwesome
import com.pixel.intelligentsearch.core.ui.icons.outlined.BrightnessMedium
import com.pixel.intelligentsearch.core.ui.icons.outlined.Layers
import com.pixel.intelligentsearch.core.ui.icons.outlined.Palette
import com.pixel.intelligentsearch.core.ui.icons.outlined.Wallpaper
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.navigation.Route
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/** Cached icon-pack display labels keyed by package name so repeat opens avoid PackageManager IPC on composition. */
private val iconPackLabelCache = ConcurrentHashMap<String, String>()

@Composable
fun AppearanceScreen(prefs: SharedPreferences, onNavigate: (Route) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current

    Box(modifier = Modifier.fillMaxSize()) {
        Scaffold(
            containerColor = Color.Transparent,
            topBar = {
                SettingsTopBar("Appearance", onBack)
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
                // Three sections, like Search Behavior's: the app as a whole, the search overlay (with the back swipe into it and
                // its wallpaper), and how the wallpaper behind it is shown.
                SettingsSectionHeader("App")
                SegmentedSettingsCard {
                    item {
                        var rawThemeMode by rememberSetting(SettingsManager.THEME)
                        val includeHolidayThemes by rememberSetting(SettingsManager.DEBUG_INCLUDE_HOLIDAY_THEMES)
                        val selectableThemes = ThemeMode.selectableEntries(includeHolidayThemes)
                        val themeMode = ThemeMode.resolve(rawThemeMode, includeHolidayThemes).storedValue

                        SettingsDropdownRow(
                            title = "App Theme",
                            subtitle = themeMode,
                            icon = Symbols.Outlined.BrightnessMedium,
                            options = selectableThemes.map { it.storedValue },
                            selectedOption = themeMode,
                            onOptionSelected = {
                                rawThemeMode = it
                                // The widgets follow the app theme, so redraw them all (both designs).
                                updateWidgets(context)
                            },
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
                        val activeIconPack by rememberSetting(SettingsManager.ACTIVE_ICON_PACK)
                        val activeIconPackLabel by produceState(
                            initialValue = if (activeIconPack == "system_default") {
                                "System Default"
                            } else {
                                iconPackLabelCache[activeIconPack] ?: "System Default"
                            },
                            key1 = activeIconPack
                        ) {
                            if (activeIconPack == "system_default") {
                                value = "System Default"
                            } else {
                                val resolved = withContext(Dispatchers.IO) {
                                    try {
                                        val pm = context.packageManager
                                        val info = pm.getApplicationInfo(activeIconPack, 0)
                                        pm.getApplicationLabel(info).toString()
                                    } catch (_: Exception) {
                                        // The pack is no longer on the phone, so the system's icons are the ones showing.
                                        null
                                    }
                                }
                                if (resolved != null) {
                                    iconPackLabelCache[activeIconPack] = resolved
                                    value = resolved
                                } else {
                                    iconPackLabelCache.remove(activeIconPack)
                                    value = "System Default"
                                }
                            }
                        }
                        SettingsRow(
                            title = "Custom Icons",
                            subtitle = activeIconPackLabel,
                            icon = Symbols.Outlined.Palette,
                            onClick = { onNavigate(Route.CustomIcons) },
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

                // Read by the Search Overlay section (its switch) and the Background one (blur and transparency show with it).
                var showWall by rememberSetting(SettingsManager.SHOW_WALLPAPER)
                SettingsSectionHeader("Search Overlay")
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
                        var overlayShowMic by rememberSetting(SettingsManager.OVERLAY_SHOW_MIC)
                        SettingsRowToggle(
                            title = "Show Microphone in Search Bar",
                            subtitle = "Search by Voice from the Search Overlay Page's Search Bar.",
                            icon = Symbols.Outlined.Mic,
                            isChecked = overlayShowMic,
                            onCheckedChange = { overlayShowMic = it },
                            showDivider = false
                        )
                    }
                    item {
                        var matrixAnimationEnabled by rememberSetting(SettingsManager.MATRIX_ANIMATION_ENABLED) {}
                        SettingsRowToggle(
                            title = "Drifting Stars on Search Overlay Page",
                            subtitle = "Small Stars Drift Behind the Search Overlay Page.",
                            icon = Symbols.Outlined.AutoAwesome,
                            isChecked = matrixAnimationEnabled,
                            onCheckedChange = { matrixAnimationEnabled = it },
                            showDivider = false
                        )
                    }
                    item {
                        var morphAnimationEnabled by rememberSetting(SettingsManager.MORPH_ANIMATION_ENABLED) {}
                        SettingsRowToggle(
                            title = "Enable Material Morph Animation",
                            subtitle = "Shapes Bounce Below the Cards on Search Sources, AI Answers and Launch Portal.",
                            icon = Symbols.Outlined.Animation,
                            isChecked = morphAnimationEnabled,
                            onCheckedChange = { morphAnimationEnabled = it },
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
                        SettingsRowToggle(
                            title = "Show Wallpaper",
                            subtitle = "Show Your Wallpaper Behind the Search Overlay Page.",
                            icon = Symbols.Outlined.Wallpaper,
                            isChecked = showWall,
                            onCheckedChange = { showWall = it },
                            showDivider = false
                        )
                    }
                }

                SettingsSectionHeader("Discover Overlay")
                val todayButton by rememberSetting(SettingsManager.TODAY_BUTTON)
                SegmentedSettingsCard {
                    todaySettingsSegments(button = todayButton)
                }

                SettingsSectionHeader("Background")
                // Wallpaper, blur, transparency and pill opacity only style the search overlay, never the
                // home-screen widgets, so changing them doesn't redraw the widgets.
                var blur by rememberSetting(SettingsManager.BACKGROUND_BLUR)
                var transparency by rememberSetting(SettingsManager.BACKGROUND_TRANSPARENCY)
                var pillOpacity by rememberSetting(SettingsManager.PILL_OPACITY)
                SegmentedSettingsCard {
                    // Blur and transparency act on the wallpaper behind the overlay, so they show only with it.
                    attached(visible = showWall) {
                        item {
                            SettingsSliderRow(
                                title = "Background Blur",
                                value = blur.toFloat(),
                                onValueChange = { blur = it.toInt() },
                                valueRange = 0f..100f,
                                icon = Symbols.Outlined.BlurOn,
                                showDivider = false,
                                steps = 9,
                                onReset = { blur = 50 },
                                valueText = ::percent
                            )
                        }
                        item {
                            SettingsSliderRow(
                                title = "Background Transparency",
                                value = transparency.toFloat(),
                                onValueChange = { transparency = it.toInt() },
                                valueRange = 0f..100f,
                                icon = Symbols.Outlined.Opacity,
                                showDivider = false,
                                steps = 9,
                                onReset = { transparency = 50 },
                                valueText = ::percent
                            )
                        }
                    }
                    item {
                        SettingsSliderRow(
                            title = "Search Pill Opacity",
                            value = pillOpacity.toFloat(),
                            onValueChange = { pillOpacity = it.toInt() },
                            valueRange = 0f..100f,
                            icon = Symbols.Outlined.BrightnessMedium,
                            showDivider = false,
                            steps = 9,
                            onReset = { pillOpacity = SettingsManager.PILL_OPACITY.default },
                            valueText = ::percent
                        )
                    }
                }
            }
        }
    }
}

/** A 0–100 slider's value as it reads beside its title. */
private fun percent(value: Float): String = "${value.roundToInt()}%"
