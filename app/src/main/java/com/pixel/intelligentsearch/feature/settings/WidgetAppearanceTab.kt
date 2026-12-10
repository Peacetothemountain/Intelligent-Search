package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.*
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.filled.*
import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.theme.MaterialYouPaletteHelper

/** One colorable widget element as listed in the Appearance tab: its color key and display label. */
@Immutable
private data class CustomElementTarget(val key: String, val label: String)

private val ACTION_ICON_OPTIONS = listOf(
    Triple("None", "None", null),
    Triple("Search", "Search", com.pixel.intelligentsearch.R.drawable.ic_search_lens_expressive),
    Triple("Assistant", "Assistant", com.pixel.intelligentsearch.R.drawable.ic_lens_action),
    Triple("Now Playing", "Playing", com.pixel.intelligentsearch.R.drawable.ic_music)
)

private val G_ICON_STYLE_OPTIONS = listOf("System G Icon", "Material G Icon", "Accented G Icon", "Custom G Icon")
private val SYSTEM_SUBTHEME_OPTIONS = listOf("System", "Light", "Dark", "Custom")
private val MATERIAL_SUBTHEME_OPTIONS = listOf("Material", "Custom")

/**
 * The label color for a subtheme pill filled with [fill]: black or white, whichever contrasts more with what
 * the label actually sits on. The fill can be translucent (the custom color's opacity, the unselected pill's
 * gradient), so it is composited over [surface], the page behind the pills, first.
 */
internal fun subthemePillLabelColor(fill: Color, surface: Color): Color {
    val shown = fill.compositeOver(surface).toArgb()
    val onBlack = MaterialYouPaletteHelper.calculateContrastRatio(Color.Black.toArgb(), shown)
    val onWhite = MaterialYouPaletteHelper.calculateContrastRatio(Color.White.toArgb(), shown)
    return if (onBlack >= onWhite) Color.Black else Color.White
}

private const val HEX_DIGITS = "0123456789ABCDEF"

private fun formatRgbHex(colorInt: Int): String {
    val rgb = 0xFFFFFF and colorInt
    val chars = CharArray(7)
    chars[0] = '#'
    chars[1] = HEX_DIGITS[(rgb ushr 20) and 0xF]
    chars[2] = HEX_DIGITS[(rgb ushr 16) and 0xF]
    chars[3] = HEX_DIGITS[(rgb ushr 12) and 0xF]
    chars[4] = HEX_DIGITS[(rgb ushr 8) and 0xF]
    chars[5] = HEX_DIGITS[(rgb ushr 4) and 0xF]
    chars[6] = HEX_DIGITS[rgb and 0xF]
    return String(chars)
}

/**
 * The Custom G style's Saturation track: from grey to the most colorful at the [hue] and [brightness] (0..360 and
 * 0..100) the other two sliders have set, so every point on it is the color the slider picks there.
 */
internal fun elementSaturationTrack(hue: Float, brightness: Float): List<Color> {
    val value = (brightness / 100f).coerceIn(0f, 1f)
    val hsv = FloatArray(3)
    hsv[0] = hue
    hsv[2] = value
    hsv[1] = 0f
    val low = Color(android.graphics.Color.HSVToColor(hsv))
    hsv[1] = 1f
    val high = Color(android.graphics.Color.HSVToColor(hsv))
    return listOf(low, high)
}

/** The Custom G style's Brightness track: from black to the brightest at the [hue] and [saturation] set. */
internal fun elementBrightnessTrack(hue: Float, saturation: Float): List<Color> {
    val share = (saturation / 100f).coerceIn(0f, 1f)
    val hsv = FloatArray(3)
    hsv[0] = hue
    hsv[1] = share
    hsv[2] = 0f
    val low = Color(android.graphics.Color.HSVToColor(hsv))
    hsv[2] = 1f
    val high = Color(android.graphics.Color.HSVToColor(hsv))
    return listOf(low, high)
}

/**
 * The Appearance tab of the widget editor: G icon, Material options and element colors. The subtheme pills sit
 * above the tabs ([WidgetSubthemeSelector]).
 */
@Composable
internal fun WidgetAppearanceTab(
    fields: WidgetDraftFields,
    ui: WidgetEditorState,
    colors: WidgetColorSelection,
    themeStyle: MutableState<String>,
    view: android.view.View,
    hapticEngine: PixelHapticEngine,
    // The Doodles switch takes effect at once on the widget (the editor decides when it can).
    onShowDoodlesChanged: (Boolean) -> Unit = {}
) {
    var localMaterialGIconTheme by fields::materialGIconTheme
    var localShowGIcon by fields::showGIcon
    var localShowDoodles by fields::showDoodles
    var localActionIcon by fields::actionIcon
    val localThemeStyle by themeStyle

    // TAB 0: APPEARANCE
    val isMaterialYou = localThemeStyle == "Material You (Minimal)" || localThemeStyle == "Material Design"

    // G Icon options
    SegmentedSettingsCard {
        item {
            SettingsRowToggle(
                title = "Display G Icon",
                subtitle = "Show Google Logo on Search Bar Widget.",
                icon = null,
                customIcon = {
                    Image(
                        painter = androidx.compose.ui.res.painterResource(id = R.drawable.ic_g_logo_colored),
                        contentDescription = "G Icon",
                        modifier = Modifier.size(24.dp)
                    )
                },
                isChecked = localShowGIcon,
                onCheckedChange = { localShowGIcon = it },
                showDivider = false
            )
        }
        attached(visible = localShowGIcon) {
            item {
                SettingsRowToggle(
                    title = "Doodles",
                    subtitle = "Show Mini Doodles Around the G Icon for Holidays and Special Events.",
                    icon = DoodleBrushIcon,
                    isChecked = localShowDoodles,
                    onCheckedChange = {
                        localShowDoodles = it
                        onShowDoodlesChanged(it)
                    },
                    showDivider = false
                )
            }
        }
    }

    if (isMaterialYou) {
        val currentAction = if (localActionIcon == "Gemini") "Assistant" else localActionIcon
        val actionTile = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f)
        // Taps on each option, so every tap, the chosen option's included, replays that icon's animation.
        val actionTaps = remember { mutableStateMapOf<String, Int>() }
        // Connected Material 3 1.5 expressive group inside the card: 2dp inner gaps, soft outer corners, active pill.
        SettingsCard(lit = false, title = "Widget Action Icon") {
            ShellSelector(
                options = ACTION_ICON_OPTIONS,
                selected = ACTION_ICON_OPTIONS.firstOrNull { it.first == currentAction } ?: ACTION_ICON_OPTIONS.first(),
                onSelect = {
                    localActionIcon = it.first
                    actionTaps[it.first] = (actionTaps[it.first] ?: 0) + 1
                },
                itemHeight = 64.dp,
                contentPadding = 6.dp,
                gap = ButtonGroupDefaults.ConnectedSpaceBetween,
                indicatorShape = RoundedCornerShape(20.dp),
                unselectedColor = { actionTile },
                connected = true
            ) { (optionKey, label, iconRes), isSel ->
                val tint = LocalContentColor.current
                // Choosing an option plays its icon's own short animation, clipped within the column's padding
                // so it never leaves the tile; the label stays still.
                val motion = rememberSelectionMotion(isSel, ActionIconMotion.durationMillis(optionKey), actionTaps[optionKey] ?: 0)
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(4.dp)
                ) {
                    if (iconRes != null) {
                        ComposeActionIcon(
                            iconType = optionKey,
                            modifier = Modifier.size(22.dp).clipAround(4.dp),
                            primaryColor = tint,
                            secondaryColor = tint,
                            tertiaryColor = tint,
                            motion = motion
                        )
                    } else {
                        val pose = remember { ActionIconPose() }
                        Icon(
                            Symbols.Filled.Close,
                            contentDescription = "None",
                            modifier = Modifier
                                .size(22.dp)
                                .clipAround(4.dp)
                                .graphicsLayer {
                                    ActionIconMotion.pose(optionKey, motion(), pose)
                                    val unit = size.width / 24f
                                    rotationZ = pose.body.rotation
                                    scaleX = pose.body.scaleX
                                    scaleY = pose.body.scaleY
                                    translationX = pose.body.dx * unit
                                    translationY = pose.body.dy * unit
                                }
                        )
                    }
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1,
                        autoSize = oneLineAutoSize(MaterialTheme.typography.labelSmall)
                    )
                }
            }
        }
    }

    // G Icon Row with Custom G Icon button right beside Accented G Icon
    SettingsCard(lit = false, title = "G Icon Style") {
        ShellSelector(
            options = G_ICON_STYLE_OPTIONS,
            selected = localMaterialGIconTheme,
            onSelect = { localMaterialGIconTheme = it },
            indicatorShape = RoundedCornerShape(20.dp)
        ) { opt, isSel ->
            val label = when (opt) {
                "System G Icon" -> "System"
                "Material G Icon" -> "Material"
                "Accented G Icon" -> "Accented"
                "Custom G Icon" -> "Custom"
                else -> opt
            }
            Text(
                text = label,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                maxLines = 1,
                // Laid out unwrapped, so a word too wide for the pill counts as not fitting and shrinks: wrapped, it was
                // broken inside the word onto a hidden line ("Custo") and looked as if it fit.
                softWrap = false,
                autoSize = oneLineAutoSize(MaterialTheme.typography.labelMedium, ONE_WORD_PILL_SHRINK),
                // One word, kept whole: never hyphenated onto a line that isn't shown.
                style = MaterialTheme.typography.labelMedium.copy(hyphens = androidx.compose.ui.text.style.Hyphens.None),
                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
            )
        }
    }

    // The Material design's Inner Pill & Circle switch lives in Color Studio, with the color it forces them to.
    WidgetBarShapeSection(fields = fields, isMaterialDesign = isMaterialYou)

    if (localMaterialGIconTheme == "Custom G Icon") {
        CustomIconColorsCard(
            fields = fields,
            ui = ui,
            colors = colors,
            isMaterialYou = isMaterialYou,
            view = view,
            hapticEngine = hapticEngine
        )
    }
}

@Composable
private fun CustomIconColorsCard(
    fields: WidgetDraftFields,
    ui: WidgetEditorState,
    colors: WidgetColorSelection,
    isMaterialYou: Boolean,
    view: android.view.View,
    hapticEngine: PixelHapticEngine
) {
    var localCustomGIconColor by fields::customGIconColor
    var localCustomMicColor by fields::customMicColor
    var localCustomShortcut1Color by fields::customShortcut1Color
    var localCustomShortcut2Color by fields::customShortcut2Color
    var localCustomShortcut3Color by fields::customShortcut3Color
    var localCustomActionColor by fields::customActionColor
    var localCustomSyncColors by fields::customSyncColors
    val localShowGIcon by fields::showGIcon
    val localShowVoice by fields::showVoice
    val localShortcut1 by fields::shortcut1
    val localShortcut2 by fields::shortcut2
    val localShortcut3 by fields::shortcut3
    val localSlotOrderStr by fields::slotOrderStr
    var localKeepSystemG by fields::keepSystemG
    val localActionIcon by fields::actionIcon
    var showCustomHexDialog by ui::showCustomHexDialog
    var tempCustomHexInput by ui::tempCustomHexInput
    var activeCustomColorTarget by colors::activeCustomColorTarget
    val customIconHue by colors::customIconHue
    val customIconSat by colors::customIconSat
    val customIconVal by colors::customIconVal

    fun elementColor(key: String): Int = when (key) {
        "g_icon" -> localCustomGIconColor
        "mic" -> localCustomMicColor
        "shortcut1" -> localCustomShortcut1Color
        "shortcut2" -> localCustomShortcut2Color
        "shortcut3" -> localCustomShortcut3Color
        "action" -> localCustomActionColor
        else -> localCustomGIconColor
    }

    SettingsCard(lit = false, title = "Custom Icon Colors") {
        SettingsRowToggle(
            title = "Default Google Color Palette",
            subtitle = "Preserve Multi-Colored Google Logo While Customizing Shortcuts and Action Button.",
            isChecked = localKeepSystemG,
            onCheckedChange = { keep -> localKeepSystemG = keep },
            showDivider = true
        )
        SettingsRowToggle(
            title = "Sync All Colors",
            subtitle = if (localKeepSystemG) "Set Shortcuts and Action Icon to the Same Color." else "Set the G Icon, Shortcuts and Action Icon to the Same Color.",
            isChecked = localCustomSyncColors,
            onCheckedChange = { synced ->
                localCustomSyncColors = synced
                if (synced) {
                    localCustomMicColor = localCustomGIconColor
                    localCustomShortcut1Color = localCustomGIconColor
                    localCustomShortcut2Color = localCustomGIconColor
                    localCustomShortcut3Color = localCustomGIconColor
                    localCustomActionColor = localCustomGIconColor
                }
            },
            showDivider = true
        )
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {

            // 2. Intelligent Shortcut / Element Selector (When Sync All is disabled).
            // Keyed only on structural widget elements so dragging custom color sliders never rebuilds this list.
            val activeElements = remember(
                localShowGIcon,
                localKeepSystemG,
                localShowVoice,
                localShortcut1,
                localShortcut2,
                localShortcut3,
                localActionIcon,
                localSlotOrderStr,
                isMaterialYou
            ) {
                val list = mutableListOf<CustomElementTarget>()
                if (localShowGIcon && !localKeepSystemG) {
                    list.add(CustomElementTarget("g_icon", "G Icon"))
                }
                val slotOrder = localSlotOrderStr.split(",").filter { it.isNotBlank() }
                slotOrder.forEach { key ->
                    when (key) {
                        "mic" -> if (localShowVoice) list.add(CustomElementTarget("mic", "Voice Search"))
                        "shortcut1" -> if (localShortcut1 != "None") list.add(CustomElementTarget("shortcut1", shortcutDisplayName(localShortcut1)))
                        "shortcut2" -> if (localShortcut2 != "None") list.add(CustomElementTarget("shortcut2", shortcutDisplayName(localShortcut2)))
                        "shortcut3" -> if (localShortcut3 != "None") list.add(CustomElementTarget("shortcut3", shortcutDisplayName(localShortcut3)))
                    }
                }
                if (isMaterialYou && localActionIcon != "None") {
                    val normalizedAction = if (localActionIcon == "Gemini") "Assistant" else localActionIcon
                    list.add(CustomElementTarget("action", "Action: $normalizedAction"))
                }
                if (list.isEmpty()) {
                    if (!localKeepSystemG) {
                        list.add(CustomElementTarget("g_icon", "G Icon"))
                    } else {
                        list.add(CustomElementTarget("mic", "Voice Search"))
                    }
                }
                list
            }

            LaunchedEffect(activeElements) {
                if (activeElements.none { it.key == activeCustomColorTarget }) {
                    activeCustomColorTarget = activeElements.firstOrNull()?.key ?: "g_icon"
                }
            }

            if (!localCustomSyncColors) {
                Spacer(modifier = Modifier.height(16.dp))
                Text(
                    "Choose an Icon to Color",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() }
                )
                Spacer(modifier = Modifier.height(8.dp))

                var elementDropdownExpanded by remember { mutableStateOf(false) }
                val currentSelectedElement = activeElements.firstOrNull { it.key == activeCustomColorTarget } ?: activeElements.first()

                Box(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 52.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                            .border(
                                width = 1.dp,
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                                shape = RoundedCornerShape(20.dp)
                            )
                            .bouncyClickable(shape = RoundedCornerShape(20.dp)) {
                                elementDropdownExpanded = true
                            }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(androidx.compose.foundation.shape.CircleShape)
                                .background(androidx.compose.ui.graphics.Color(elementColor(currentSelectedElement.key)))
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), androidx.compose.foundation.shape.CircleShape)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = currentSelectedElement.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            imageVector = if (elementDropdownExpanded) Symbols.Filled.ArrowDropUp else Symbols.Filled.ArrowDropDown,
                            contentDescription = "Dropdown",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    DropdownMenuPopup(
                        expanded = elementDropdownExpanded,
                        onDismissRequest = { elementDropdownExpanded = false },
                        modifier = Modifier.verticalScroll(rememberScrollState()),
                        properties = com.pixel.intelligentsearch.core.ui.rememberBlurredPopupProperties()
                    ) {
                        DropdownMenuGroup(
                            shapes = MenuDefaults.groupShape(0, 1),
                            containerColor = com.pixel.intelligentsearch.core.ui.MenuStyle.containerColor(),
                            border = com.pixel.intelligentsearch.core.ui.MenuStyle.border()
                        ) {
                            activeElements.forEachIndexed { index, element ->
                                val isSelected = element.key == activeCustomColorTarget
                                val dotColor = elementColor(element.key)
                                val dot: @Composable () -> Unit = {
                                    Box(
                                        modifier = Modifier
                                            .size(16.dp)
                                            .clip(androidx.compose.foundation.shape.CircleShape)
                                            .background(androidx.compose.ui.graphics.Color(dotColor))
                                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), androidx.compose.foundation.shape.CircleShape)
                                    )
                                }
                                SelectableDropdownMenuItem(
                                    selected = isSelected,
                                    onClick = {
                                        hapticEngine.performPredictiveBackHaptic(view)
                                        activeCustomColorTarget = element.key
                                        elementDropdownExpanded = false
                                    },
                                    text = {
                                        Text(
                                            text = element.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                        )
                                    },
                                    shapes = MenuDefaults.itemShape(index, activeElements.size),
                                    colors = MenuDefaults.selectableItemColors(),
                                    leadingIcon = dot,
                                    selectedLeadingIcon = dot,
                                    trailingContent = if (isSelected) {
                                        {
                                            Icon(
                                                imageVector = Symbols.Filled.Check,
                                                contentDescription = null,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    } else null
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(20.dp))

            val normalizedAction = if (localActionIcon == "Gemini") "Assistant" else localActionIcon
            val activeColor = if (localCustomSyncColors) localCustomGIconColor else elementColor(activeCustomColorTarget)
            val activeLabel = when {
                localCustomSyncColors -> "All Icons"
                activeCustomColorTarget == "g_icon" -> "G Icon"
                activeCustomColorTarget == "mic" -> "Voice Search"
                activeCustomColorTarget == "shortcut1" -> shortcutDisplayName(localShortcut1)
                activeCustomColorTarget == "shortcut2" -> shortcutDisplayName(localShortcut2)
                activeCustomColorTarget == "shortcut3" -> shortcutDisplayName(localShortcut3)
                activeCustomColorTarget == "action" -> "Action: $normalizedAction"
                else -> "G Icon"
            }

            val updateTargetColor: (Int) -> Unit = { newColor ->
                if (localCustomSyncColors) {
                    localCustomGIconColor = newColor
                    localCustomMicColor = newColor
                    localCustomShortcut1Color = newColor
                    localCustomShortcut2Color = newColor
                    localCustomShortcut3Color = newColor
                    localCustomActionColor = newColor
                } else {
                    when (activeCustomColorTarget) {
                        "g_icon" -> localCustomGIconColor = newColor
                        "mic" -> localCustomMicColor = newColor
                        "shortcut1" -> localCustomShortcut1Color = newColor
                        "shortcut2" -> localCustomShortcut2Color = newColor
                        "shortcut3" -> localCustomShortcut3Color = newColor
                        "action" -> localCustomActionColor = newColor
                        else -> localCustomGIconColor = newColor
                    }
                }
            }

            // The sliders follow the color being edited wherever it was set: picking another element, Sync All
            // Colors, the hex field, another profile or Reset all put a different color here. A color the
            // sliders picked themselves leaves them where they are.
            LaunchedEffect(colors, activeColor) { colors.show(activeColor) }

            val saturationGradient = remember(customIconHue, customIconVal) {
                elementSaturationTrack(customIconHue, customIconVal)
            }
            val brightnessGradient = remember(customIconHue, customIconSat) {
                elementBrightnessTrack(customIconHue, customIconSat)
            }

            // 3. Hue Slider (matching Color Studio)
            GradientSliderRow(
                icon = Symbols.Filled.Palette,
                label = "Hue",
                valueText = "${customIconHue.toInt()}°",
                gradient = HUE_GRADIENT,
                value = customIconHue,
                onValueChange = { updateTargetColor(colors.pick(hue = it)) },
                valueRange = 0f..360f
            )

            Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))

            // 4. Saturation Slider (matching Color Studio)
            GradientSliderRow(
                icon = Symbols.Filled.WaterDrop,
                label = "Saturation",
                valueText = "${customIconSat.toInt()}%",
                gradient = saturationGradient,
                value = customIconSat,
                onValueChange = { updateTargetColor(colors.pick(saturation = it)) },
                valueRange = 0f..100f
            )

            Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))

            // 5. Brightness Slider (matching Color Studio)
            GradientSliderRow(
                icon = Symbols.Outlined.BrightnessMedium,
                label = "Brightness",
                valueText = "${customIconVal.toInt()}%",
                gradient = brightnessGradient,
                value = customIconVal,
                onValueChange = { updateTargetColor(colors.pick(brightness = it)) },
                valueRange = 0f..100f
            )

            Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))

            // 6. Hex Color Pill Bar (matching Color Studio)
            val activeHex = remember(activeColor) { formatRgbHex(activeColor) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                    .clickable {
                        tempCustomHexInput = activeHex
                        showCustomHexDialog = true
                    }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(androidx.compose.ui.graphics.Color(activeColor))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, androidx.compose.foundation.shape.CircleShape)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    "$activeLabel  •  $activeHex",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.weight(1f))
                Icon(
                    Symbols.Filled.Edit,
                    contentDescription = "Edit Hex",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * The bar's Outline Thickness and Corner Radius ([WidgetBarShape]). Corner Radius is the search bar's own corners (the
 * pill's, and the Material design's circle's), up to fully round, whatever the outline; the outline follows them.
 */
@Composable
private fun WidgetBarShapeSection(fields: WidgetDraftFields, isMaterialDesign: Boolean) {
    var outline by fields::outlineThickness
    var corner by fields::cornerRadius
    val design = if (isMaterialDesign) com.pixel.intelligentsearch.core.data.widget.WidgetDesign.MATERIAL else com.pixel.intelligentsearch.core.data.widget.WidgetDesign.SYSTEM
    val maxCorner = com.pixel.intelligentsearch.feature.widget.WidgetBarShape.maxCornerRadius(isMaterialDesign)
    // The widget draws outlines and corners in whole steps (WidgetBarShape.STEP), so the sliders move in them too.
    val step = com.pixel.intelligentsearch.feature.widget.WidgetBarShape.STEP
    SettingsCard(lit = false, title = "Bar Shape") {
        SettingsSliderRow(
            title = "Outline Thickness",
            value = outline.toFloat(),
            onValueChange = { outline = kotlin.math.round(it).toInt() },
            valueRange = 0f..com.pixel.intelligentsearch.core.data.widget.MAX_OUTLINE_THICKNESS.toFloat(),
            steps = com.pixel.intelligentsearch.core.data.widget.MAX_OUTLINE_THICKNESS / step - 1,
            icon = Symbols.Outlined.LineWeight,
            showDivider = true,
            onReset = { outline = design.outlineThicknessKey.default },
            valueText = { v -> if (kotlin.math.round(v).toInt() == 0) "None" else "${kotlin.math.round(v).toInt()} dp" }
        )
        SettingsSliderRow(
            title = "Corner Radius",
            value = corner.coerceAtMost(maxCorner).toFloat(),
            onValueChange = { corner = kotlin.math.round(it).toInt() },
            valueRange = 0f..maxCorner.toFloat(),
            steps = (maxCorner / step - 1).coerceAtLeast(0),
            icon = Symbols.Outlined.RoundedCorner,
            showDivider = false,
            onReset = { corner = design.cornerRadiusKey.default },
            valueText = { v -> kotlin.math.round(v).toInt().let { if (it >= maxCorner) "Fully Round" else "$it dp" } }
        )
    }
}

/** The subtext under each of the Material design's subtheme pills. */
internal fun subthemeSubtext(option: String): String? = when (option) {
    "Material" -> "Your Wallpaper's Colors"
    "Custom" -> "Your Own Colors"
    else -> null
}

/**
 * The subtheme pills (the Material design's Material and Custom, the System design's System, Light, Dark and Custom),
 * above the editor's tabs since they decide what the tabs hold. The Custom pill is painted in the custom color, so
 * its label is black or white to match; unselected, it is a gradient up from half opacity and the label sits on its
 * midpoint, both shown over the page. The other pills are each a soft tile, the chosen one primary, straight on the
 * page with no track behind them. The Material design's two pills carry a line saying what each is.
 */
@Composable
internal fun WidgetSubthemeSelector(
    fields: WidgetDraftFields,
    themeStyle: String,
    computedCustomColorInt: Int,
    modifier: Modifier = Modifier
) {
    var localSubtheme by fields::subtheme
    var localLockBlack by fields::lockBlack
    val pageColor = MaterialTheme.colorScheme.background
    val pillTile = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    val dynColor = androidx.compose.ui.graphics.Color(computedCustomColorInt)
    val customUnselectedBrush = remember(dynColor) {
        androidx.compose.ui.graphics.Brush.horizontalGradient(
            colors = listOf(dynColor.copy(alpha = 0.5f), dynColor)
        )
    }
    val isSystemDesign = themeStyle == "System Default"
    val subthemeOptions = if (isSystemDesign) SYSTEM_SUBTHEME_OPTIONS else MATERIAL_SUBTHEME_OPTIONS
    ShellSelector(
        options = subthemeOptions,
        selected = localSubtheme,
        onSelect = { opt ->
            localSubtheme = opt
            if (opt == "Material") {
                localLockBlack = true
            }
        },
        modifier = modifier,
        itemHeight = if (isSystemDesign) 48.dp else 58.dp,
        contentPadding = 0.dp,
        gap = 8.dp,
        indicatorShape = RoundedCornerShape(32.dp),
        indicatorColor = { opt -> if (opt == "Custom") dynColor else androidx.compose.ui.graphics.Color.Unspecified },
        unselectedColor = { opt -> if (opt == "Custom") androidx.compose.ui.graphics.Color.Transparent else pillTile }
    ) { opt, isSel ->
        val isCustom = opt == "Custom"
        if (isCustom && !isSel) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(
                        brush = customUnselectedBrush,
                        shape = RoundedCornerShape(32.dp)
                    )
            )
        }
        val labelColor = if (isCustom) {
            subthemePillLabelColor(if (isSel) dynColor else dynColor.copy(alpha = 0.75f), pageColor)
        } else {
            LocalContentColor.current
        }
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier.padding(horizontal = 8.dp)
        ) {
            Text(
                opt,
                // One word, kept whole: never hyphenated onto a line that isn't shown.
                style = MaterialTheme.typography.labelMedium.copy(hyphens = androidx.compose.ui.text.style.Hyphens.None),
                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Normal,
                color = labelColor,
                maxLines = 1,
                autoSize = oneLineAutoSize(MaterialTheme.typography.labelMedium, ONE_WORD_PILL_SHRINK)
            )
            val subtext = if (isSystemDesign) null else subthemeSubtext(opt)
            if (subtext != null) {
                Text(
                    subtext,
                    style = MaterialTheme.typography.labelSmall,
                    color = labelColor.copy(alpha = 0.8f),
                    maxLines = 1,
                    autoSize = oneLineAutoSize(MaterialTheme.typography.labelSmall)
                )
            }
        }
    }
}
