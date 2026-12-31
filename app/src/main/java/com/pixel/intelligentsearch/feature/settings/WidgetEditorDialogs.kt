package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.content.Intent
import android.content.SharedPreferences
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.theme.MaterialYouPaletteHelper
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Immutable
private data class InstalledShortcutApp(
    val label: String,
    val packageName: String
)

private val HEX_COLOR_REGEX = Regex("^#?[0-9A-Fa-f]{6}$")
private const val HEX_COLOR_HINT = "Enter six hex digits, e.g. #4285F4"

/** The opaque colour [raw] spells as six hex digits, with or without a leading '#', or null if it doesn't. */
internal fun parseHexColor(raw: String): Int? {
    val hex = raw.trim()
    if (!HEX_COLOR_REGEX.matches(hex)) return null
    return (0xFF000000.toInt() or hex.removePrefix("#").toInt(16))
}

/**
 * The Color Studio's Hue, Saturation and Lightness for the hex colour [color]: the seed's HCT coordinates
 * ([MaterialYouPaletteHelper.seedSliders]), a grey keeping [currentHue]. They're saved as whole numbers, so they're
 * whole here: the preview and the hex field then show the colour that will be saved.
 */
internal fun slidersForHex(color: Int, currentHue: Float): MaterialYouPaletteHelper.SeedSliders =
    MaterialYouPaletteHelper.wholeSeedSliders(color, greyHue = currentHue)

/** The widget editor's shortcut sheet and its hex, URL and app dialogs. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun WidgetEditorDialogs(
    fields: WidgetDraftFields,
    ui: WidgetEditorState,
    colors: WidgetColorSelection,
    shortcutOptions: List<Pair<String, ImageVector>>,
    prefs: SharedPreferences
) {
    var localSubtheme by fields::subtheme
    var localCustomGIconColor by fields::customGIconColor
    var localCustomMicColor by fields::customMicColor
    var localCustomShortcut1Color by fields::customShortcut1Color
    var localCustomShortcut2Color by fields::customShortcut2Color
    var localCustomShortcut3Color by fields::customShortcut3Color
    var localCustomActionColor by fields::customActionColor
    var localCustomSyncColors by fields::customSyncColors
    var localHue by fields::hue
    var localSaturation by fields::saturation
    var localLightness by fields::lightness
    var localShortcut1 by fields::shortcut1
    var localShortcut2 by fields::shortcut2
    var localShortcut3 by fields::shortcut3
    val pendingCustomShortcutTypes = ui.pendingCustomShortcutTypes
    val pendingCustomShortcutValues = ui.pendingCustomShortcutValues
    var showShortcutSheet by ui::showShortcutSheet
    var showCustomUrlDialogFor by ui::showCustomUrlDialogFor
    var showCustomAppDialogFor by ui::showCustomAppDialogFor
    var customInputValue by ui::customInputValue
    var expandedDropdownFor by ui::expandedDropdownFor
    var showHexInput by ui::showHexInput
    var tempHexInput by ui::tempHexInput
    var showCustomHexDialog by ui::showCustomHexDialog
    var tempCustomHexInput by ui::tempCustomHexInput
    var activeShortcutSlot by ui::activeShortcutSlot
    val activeCustomColorTarget by colors::activeCustomColorTarget

    if (showShortcutSheet) {
        val shortcutSheetState = androidx.compose.material3.rememberBottomSheetState(
            initialValue = androidx.compose.material3.SheetValue.Hidden,
            enabledValues = setOf(
                androidx.compose.material3.SheetValue.Hidden,
                androidx.compose.material3.SheetValue.Expanded
            )
        )
        val currentSlotShortcut = when (activeShortcutSlot) {
            1 -> localShortcut1
            2 -> localShortcut2
            else -> localShortcut3
        }
        ModalBottomSheet(
            onDismissRequest = {
                expandedDropdownFor = null
                showShortcutSheet = false
            },
            sheetState = shortcutSheetState
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text("Select Widget Shortcut", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold, modifier = Modifier.padding(bottom = 16.dp))
                LazyVerticalGrid(
                    columns = GridCells.Fixed(4),
                    modifier = Modifier.fillMaxWidth(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    items(shortcutOptions.size, key = { shortcutOptions[it].first }) { index ->
                        val option = shortcutOptions[index]
                        val isCustomizable = option.first == "Weather" || option.first == "Sports" || option.first == "Dictionary"
                        // The slot's shortcut as it stands: said as selected, and ringed, since the two circle colors
                        // are the same lightness and differ in hue alone (WCAG 1.4.1).
                        val isCurrent = option.first == currentSlotShortcut
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.semantics { selected = isCurrent }.bouncyClickable {
                                if (isCustomizable) {
                                    expandedDropdownFor = option.first
                                } else {
                                    when (activeShortcutSlot) {
                                        1 -> localShortcut1 = option.first
                                        2 -> localShortcut2 = option.first
                                        3 -> localShortcut3 = option.first
                                    }
                                    showShortcutSheet = false
                                }
                            }
                        ) {
                            Box(contentAlignment = Alignment.Center) {
                                Icon(
                                    imageVector = option.second,
                                    contentDescription = null,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .background(
                                            if (isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant,
                                            androidx.compose.foundation.shape.CircleShape
                                        )
                                        .then(
                                            if (isCurrent) Modifier.border(2.dp, MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape)
                                            else Modifier
                                        )
                                        .padding(16.dp),
                                    tint = if (isCurrent) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (isCustomizable) {
                                    Icon(
                                        imageVector = Symbols.Filled.ArrowDropDown,
                                        contentDescription = "Options",
                                        modifier = Modifier
                                            .align(Alignment.BottomEnd)
                                            .size(20.dp)
                                            .background(MaterialTheme.colorScheme.surface, androidx.compose.foundation.shape.CircleShape),
                                        tint = MaterialTheme.colorScheme.onSurface
                                    )
                                    // Mount the blurred popup host only when opened so opening the sheet skips 3 popup windows.
                                    if (expandedDropdownFor == option.first) {
                                        DropdownMenuPopup(
                                            expanded = true,
                                            onDismissRequest = { expandedDropdownFor = null },
                                            modifier = Modifier.verticalScroll(rememberScrollState()),
                                            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredPopupProperties()
                                        ) {
                                            DropdownMenuGroup(
                                                shapes = MenuDefaults.groupShape(0, 1),
                                                containerColor = com.pixel.intelligentsearch.core.ui.MenuStyle.containerColor(),
                                                border = com.pixel.intelligentsearch.core.ui.MenuStyle.border()
                                            ) {
                                                DropdownMenuItem(
                                                    onClick = {
                                                        // Drop any custom URL/app override so the slot really returns to the default target.
                                                        val shortcutKey = option.first
                                                        if (prefs.getString("${shortcutKey}_custom_type", "default") == "default") {
                                                            pendingCustomShortcutTypes.remove(shortcutKey)
                                                            pendingCustomShortcutValues.remove(shortcutKey)
                                                        } else {
                                                            pendingCustomShortcutTypes[shortcutKey] = "default"
                                                            pendingCustomShortcutValues.remove(shortcutKey)
                                                        }
                                                        when (activeShortcutSlot) {
                                                            1 -> localShortcut1 = option.first
                                                            2 -> localShortcut2 = option.first
                                                            3 -> localShortcut3 = option.first
                                                        }
                                                        showShortcutSheet = false
                                                        expandedDropdownFor = null
                                                    },
                                                    text = { Text("Default (Google)") },
                                                    shape = MenuDefaults.itemShape(0, 3).shape
                                                )
                                                DropdownMenuItem(
                                                    onClick = {
                                                        val shortcutKey = option.first
                                                        val existingType = pendingCustomShortcutTypes[shortcutKey]
                                                            ?: prefs.getString("${shortcutKey}_custom_type", "default")
                                                        val existingValue = pendingCustomShortcutValues[shortcutKey]
                                                            ?: prefs.getString("${shortcutKey}_custom_value", "")
                                                            ?: ""
                                                        customInputValue = if (existingType == "url") existingValue else ""
                                                        showCustomUrlDialogFor = shortcutKey
                                                        expandedDropdownFor = null
                                                    },
                                                    text = { Text("Custom Website (URL)") },
                                                    shape = MenuDefaults.itemShape(1, 3).shape
                                                )
                                                DropdownMenuItem(
                                                    onClick = {
                                                        val shortcutKey = option.first
                                                        val existingType = pendingCustomShortcutTypes[shortcutKey]
                                                            ?: prefs.getString("${shortcutKey}_custom_type", "default")
                                                        val existingValue = pendingCustomShortcutValues[shortcutKey]
                                                            ?: prefs.getString("${shortcutKey}_custom_value", "")
                                                            ?: ""
                                                        customInputValue = if (existingType == "app") existingValue else ""
                                                        showCustomAppDialogFor = shortcutKey
                                                        expandedDropdownFor = null
                                                    },
                                                    text = { Text("Custom App") },
                                                    shape = MenuDefaults.itemShape(2, 3).shape
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                            Text(
                                text = shortcutDisplayName(option.first),
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(top = 8.dp),
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }
        }
    }

    if (showHexInput) {
        val hexState = rememberTextFieldState(initialText = tempHexInput)
        val hexText = hexState.text.toString()
        LaunchedEffect(hexState) {
            snapshotFlow { hexState.text.toString() }.collect { tempHexInput = it }
        }
        val parsed = parseHexColor(hexText)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showHexInput = false },
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
            title = { Text("Enter Hex Color") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    androidx.compose.material3.OutlinedTextField(
                        state = hexState,
                        label = { Text("Hex Code") },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        isError = hexText.isNotBlank() && parsed == null,
                        supportingText = if (hexText.isNotBlank() && parsed == null) {
                            { Text(HEX_COLOR_HINT) }
                        } else null
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = parsed != null, onClick = {
                    if (parsed != null) {
                        val sliders = slidersForHex(parsed, localHue)
                        localHue = sliders.hue
                        localSaturation = sliders.saturation
                        localLightness = sliders.lightness
                        localSubtheme = "Custom"
                    }
                    showHexInput = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showHexInput = false }) { Text("Cancel") }
            }
        )
    }

    if (showCustomHexDialog) {
        val customHexState = rememberTextFieldState(initialText = tempCustomHexInput)
        val customHexText = customHexState.text.toString()
        LaunchedEffect(customHexState) {
            snapshotFlow { customHexState.text.toString() }.collect { tempCustomHexInput = it }
        }
        val parsed = parseHexColor(customHexText)
        androidx.compose.material3.AlertDialog(
            onDismissRequest = { showCustomHexDialog = false },
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
            title = { Text("Enter Hex Color") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    androidx.compose.material3.OutlinedTextField(
                        state = customHexState,
                        label = { Text("Hex Code (e.g. #4285F4)") },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        isError = customHexText.isNotBlank() && parsed == null,
                        supportingText = if (customHexText.isNotBlank() && parsed == null) {
                            { Text(HEX_COLOR_HINT) }
                        } else null
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = parsed != null, onClick = {
                    if (parsed != null) {
                        val color = parsed
                        colors.show(color)
                        if (localCustomSyncColors) {
                            localCustomGIconColor = color
                            localCustomMicColor = color
                            localCustomShortcut1Color = color
                            localCustomShortcut2Color = color
                            localCustomShortcut3Color = color
                            localCustomActionColor = color
                        } else {
                            when (activeCustomColorTarget) {
                                "g_icon" -> localCustomGIconColor = color
                                "mic" -> localCustomMicColor = color
                                "shortcut1" -> localCustomShortcut1Color = color
                                "shortcut2" -> localCustomShortcut2Color = color
                                "shortcut3" -> localCustomShortcut3Color = color
                                "action" -> localCustomActionColor = color
                                else -> localCustomGIconColor = color
                            }
                        }
                    }
                    showCustomHexDialog = false
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = { showCustomHexDialog = false }) { Text("Cancel") }
            }
        )
    }

    showCustomUrlDialogFor?.let { urlSlot ->
        key(urlSlot) {
            val urlState = rememberTextFieldState(initialText = customInputValue)
            val urlValue = urlState.text.toString()
            LaunchedEffect(urlState) {
                snapshotFlow { urlState.text.toString() }.collect { customInputValue = it }
            }
            val candidate = urlValue.trim()
            androidx.compose.material3.AlertDialog(
                onDismissRequest = { showCustomUrlDialogFor = null },
                properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
                title = { Text("Custom URL for $urlSlot") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        androidx.compose.material3.OutlinedTextField(
                            state = urlState,
                            label = { Text("Enter URL") },
                            lineLimits = TextFieldLineLimits.SingleLine,
                            isError = candidate.isNotEmpty() && !isValidShortcutUrl(candidate),
                            supportingText = if (candidate.isNotEmpty() && !isValidShortcutUrl(candidate)) {
                                { Text("Enter a web address, e.g. example.com or https://example.com") }
                            } else null
                        )
                    }
                },
                confirmButton = {
                    TextButton(enabled = isValidShortcutUrl(candidate), onClick = {
                        pendingCustomShortcutTypes[urlSlot] = "url"
                        pendingCustomShortcutValues[urlSlot] = candidate
                        when (activeShortcutSlot) {
                            1 -> localShortcut1 = urlSlot
                            2 -> localShortcut2 = urlSlot
                            3 -> localShortcut3 = urlSlot
                        }
                        showShortcutSheet = false
                        showCustomUrlDialogFor = null
                    }) { Text("Confirm") }
                },
                dismissButton = {
                    TextButton(onClick = { showCustomUrlDialogFor = null }) { Text("Cancel") }
                }
            )
        }
    }

    showCustomAppDialogFor?.let { appSlot ->
        key(appSlot) {
            // The widget opens the app through its launch intent and falls back to the default target without one,
            // so only an installed launchable app is accepted. Apps and validation run off the main thread.
            val context = LocalContext.current
            val packageManager = context.packageManager
            val ioDispatcher = remember { if (isRobolectricTest) Dispatchers.Unconfined else Dispatchers.IO }
            val appState = rememberTextFieldState(initialText = customInputValue)
            val appValue = appState.text.toString()
            LaunchedEffect(appState) {
                snapshotFlow { appState.text.toString() }.collect { customInputValue = it }
            }
            val query = appValue.trim()

            val installedApps by produceState<List<InstalledShortcutApp>>(initialValue = emptyList(), packageManager) {
                value = withContext(ioDispatcher) {
                    val launchIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                    val seen = HashSet<String>()
                    packageManager.queryIntentActivities(launchIntent, 0)
                        .mapNotNull { info ->
                            val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                            if (!seen.add(pkg)) return@mapNotNull null
                            val label = runCatching { info.loadLabel(packageManager).toString() }
                                .getOrNull()
                                ?.takeIf { it.isNotBlank() }
                                ?: pkg
                            InstalledShortcutApp(label = label, packageName = pkg)
                        }
                        .sortedBy { it.label.lowercase() }
                }
            }

            val filteredApps = remember(installedApps, query) {
                if (query.isBlank()) installedApps
                else installedApps.filter {
                    it.label.contains(query, ignoreCase = true) ||
                        it.packageName.contains(query, ignoreCase = true)
                }
            }

            val installed by produceState(initialValue = false, query, installedApps) {
                value = if (query.isEmpty()) {
                    false
                } else if (installedApps.any { it.packageName == query }) {
                    true
                } else if (!PACKAGE_NAME_REGEX.matches(query)) {
                    false
                } else {
                    withContext(ioDispatcher) {
                        packageManager.getLaunchIntentForPackage(query) != null
                    }
                }
            }

            fun selectApp(selectedPackage: String) {
                pendingCustomShortcutTypes[appSlot] = "app"
                pendingCustomShortcutValues[appSlot] = selectedPackage
                when (activeShortcutSlot) {
                    1 -> localShortcut1 = appSlot
                    2 -> localShortcut2 = appSlot
                    3 -> localShortcut3 = appSlot
                }
                showShortcutSheet = false
                showCustomAppDialogFor = null
            }

            AlertDialog(
                onDismissRequest = { showCustomAppDialogFor = null },
                properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
                title = { Text("Custom App for $appSlot") },
                text = {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            state = appState,
                            label = { Text("Search Apps or Enter Package Name") },
                            lineLimits = TextFieldLineLimits.SingleLine,
                            isError = query.isNotEmpty() && !installed && filteredApps.isEmpty(),
                            supportingText = if (query.isNotEmpty() && !installed && filteredApps.isEmpty()) {
                                { Text("No installed app with that package name") }
                            } else null,
                            modifier = Modifier.fillMaxWidth()
                        )
                        if (filteredApps.isNotEmpty()) {
                            LazyColumn(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 220.dp)
                                    .clip(RoundedCornerShape(14.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                            ) {
                                itemsIndexed(
                                    items = filteredApps,
                                    key = { _, app -> app.packageName }
                                ) { index, app ->
                                    val isSelected = app.packageName == query
                                    val appIcon = com.pixel.intelligentsearch.core.ui.rememberAppIcon(
                                        packageName = app.packageName,
                                        iconPack = null,
                                        otherProfile = false,
                                        sizePx = with(androidx.compose.ui.platform.LocalDensity.current) { 28.dp.roundToPx() }
                                    )
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .background(
                                                if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                                else MaterialTheme.colorScheme.surfaceContainerLow
                                            )
                                            .bouncyClickable { selectApp(app.packageName) }
                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                    ) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                                        ) {
                                            com.pixel.intelligentsearch.core.ui.AppIconImage(
                                                icon = appIcon,
                                                modifier = Modifier.size(28.dp)
                                            ) {
                                                Icon(
                                                    imageVector = Symbols.Outlined.Apps,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(24.dp)
                                                )
                                            }
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(
                                                    text = app.label,
                                                    style = MaterialTheme.typography.bodyMedium,
                                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                                                    color = MaterialTheme.colorScheme.onSurface,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                                Text(
                                                    text = app.packageName,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            if (isSelected) {
                                                Icon(
                                                    imageVector = Symbols.Filled.Check,
                                                    contentDescription = null,
                                                    tint = MaterialTheme.colorScheme.primary,
                                                    modifier = Modifier.size(18.dp)
                                                )
                                            }
                                        }
                                    }
                                    if (index < filteredApps.lastIndex) {
                                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f))
                                    }
                                }
                            }
                        }
                    }
                },
                confirmButton = {
                    TextButton(enabled = installed, onClick = { selectApp(query) }) { Text("Confirm") }
                },
                dismissButton = {
                    TextButton(onClick = { showCustomAppDialogFor = null }) { Text("Cancel") }
                }
            )
        }
    }
}
