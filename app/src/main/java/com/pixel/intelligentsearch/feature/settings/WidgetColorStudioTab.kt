package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawModifierNode
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.theme.MaterialYouPaletteHelper
import com.pixel.intelligentsearch.feature.widget.WidgetColorRules

/** One colorable widget element as listed in the unified Colors tab: its color key and display label. */
@Immutable
private data class CustomElementTarget(val key: String, val label: String)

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

/** The hue slider's track: the color wheel unrolled, red to red. */
internal val HUE_GRADIENT = listOf(Color.Red, Color.Yellow, Color.Green, Color.Cyan, Color.Blue, Color.Magenta, Color.Red)

/** The Color Studio's hue track: the custom color's HCT hues round the wheel, at full saturation and mid lightness. */
private val SEED_HUE_GRADIENT: List<Color> by lazy {
    (0..12).map { Color(MaterialYouPaletteHelper.seedColor(it * 30f, 100f, 60f)) }
}

/** The custom color's [hue] and [saturation] at each of [lightnesses]. */
private fun seedTrack(hue: Float, saturation: Float, lightnesses: List<Float>): List<Color> =
    lightnesses.map { Color(MaterialYouPaletteHelper.seedColor(hue, saturation, it)) }

/** The space between two of the editor's color sliders, below the room the slider leaves under its track. */
internal val SLIDER_ROW_GAP = 4.dp

private val TRACK_SHAPE = RoundedCornerShape(8.dp)
private val LIGHTNESS_STOPS = listOf(0f, 25f, 50f, 75f, 100f)

/**
 * The Transparency slider's track, left to right as the slider runs from 0 to 100: the bar's background as it is
 * drawn at Transparency 0 ([color], at the custom color's opacity for the Custom subtheme), fading to nothing. The
 * color keeps its hue all the way, rather than darkening towards black.
 */
internal fun transparencyTrack(color: Color): List<Color> = listOf(color, color.copy(alpha = 0f))

/**
 * The Color Opacity slider's track: the custom color from fully see-through to fully opaque. It fades from the color
 * itself at no opacity; fading from transparent black darkened the left half of the track.
 */
internal fun colorOpacityTrack(color: Color): List<Color> = listOf(color.copy(alpha = 0f), color.copy(alpha = 1f))

/**
 * A small grey and white checkerboard behind a track that fades out, so how see-through each point is shows on its own.
 */
private fun Modifier.checkerboard(light: Color, dark: Color): Modifier =
    this then CheckerboardElement(light, dark)

private data class CheckerboardElement(
    val light: Color,
    val dark: Color
) : ModifierNodeElement<CheckerboardNode>() {
    override fun create(): CheckerboardNode = CheckerboardNode(light, dark)

    override fun update(node: CheckerboardNode) {
        node.update(light, dark)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "checkerboard"
        properties["light"] = light
        properties["dark"] = dark
    }
}

private class CheckerboardNode(
    private var light: Color,
    private var dark: Color
) : DelegatingNode() {
    private val drawNode: CacheDrawModifierNode = delegate(
        CacheDrawModifierNode {
            if (size.width <= 0f || size.height <= 0f) {
                return@CacheDrawModifierNode onDrawBehind {}
            }
            val side = 4.dp.toPx()
            val columns = kotlin.math.ceil(size.width / side).toInt()
            val rows = kotlin.math.ceil(size.height / side).toInt()
            val squares = Path().apply {
                for (column in 0 until columns) {
                    val left = column * side
                    for (row in 0 until rows) {
                        if ((column + row) % 2 == 0) {
                            val top = row * side
                            addRect(Rect(left, top, left + side, top + side))
                        }
                    }
                }
            }
            onDrawBehind {
                drawRect(light)
                drawPath(squares, dark)
            }
        }
    )

    fun update(light: Color, dark: Color) {
        if (this.light != light || this.dark != dark) {
            this.light = light
            this.dark = dark
            drawNode.invalidateDrawCache()
        }
    }
}

/**
 * One of the widget editor's color sliders: an icon, the [label] and [valueText] above, and the slider over an 8dp
 * [gradient] track, drawn over a [checkerboard] when the track fades out. The slider keeps its full 48dp height, with
 * the track centerd in it, so its 36dp thumb stays clear of the text above; it is named [label] for TalkBack, so the
 * icon beside it isn't announced, and reads [valueText] as its value ("180°" rather than a share of the range).
 */
@Composable
internal fun GradientSliderRow(
    icon: ImageVector,
    label: String,
    valueText: String,
    gradient: List<Color>,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    checkerboard: Boolean = false
) {
    val trackBrush = remember(gradient) { Brush.horizontalGradient(colors = gradient) }
    val track = Modifier.fillMaxWidth().height(8.dp)
    val checkerLight = MaterialTheme.colorScheme.surfaceContainerHighest
    val checkerDark = MaterialTheme.colorScheme.outlineVariant
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
        Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f)) {
            TitleWithTrailing {
                Text(
                    text = label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = valueText,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Box(modifier = Modifier.fillMaxWidth().height(48.dp), contentAlignment = Alignment.Center) {
                Box(
                    modifier = if (checkerboard) {
                        track.clip(TRACK_SHAPE).checkerboard(checkerLight, checkerDark).background(trackBrush)
                    } else {
                        track.background(brush = trackBrush, shape = TRACK_SHAPE)
                    }
                )
                Android17Slider(
                    showTrack = false,
                    value = value,
                    onValueChange = onValueChange,
                    valueRange = valueRange,
                    modifier = Modifier.fillMaxWidth(),
                    label = label,
                    valueDescription = valueText
                )
            }
        }
    }
}

/**
 * The unified Colors tab of the widget editor: holds the search bar palette (when Custom subtheme is active) or
 * always-available Bar Transparency slider, the Material design's Inner Pill & Circle palette, and Custom Icon Colors
 * in one place so color controls are never split across tabs or hidden behind a single subtheme.
 */
@Composable
internal fun WidgetColorStudioTab(
    fields: WidgetDraftFields,
    ui: WidgetEditorState,
    colors: WidgetColorSelection,
    computedCustomColorInt: Int,
    isMaterialDesign: Boolean,
    barBackground: Color,
    view: android.view.View,
    hapticEngine: PixelHapticEngine
) {
    val localSubtheme by fields::subtheme
    var localMaterialGIconTheme by fields::materialGIconTheme
    val dynamicCustomColor = Color(computedCustomColorInt)

    if (localSubtheme == "Custom") {
        SearchBarPalette(
            fields = fields,
            ui = ui,
            computedCustomColorInt = computedCustomColorInt,
            barBackground = barBackground,
            dynamicCustomColor = dynamicCustomColor
        )
    } else {
        BarTransparencyCard(
            fields = fields,
            barBackground = barBackground
        )
    }

    if (isMaterialDesign) {
        InnerPillPalette(fields)
    }

    if (localMaterialGIconTheme == "Custom G Icon") {
        CustomIconColorsCard(
            fields = fields,
            ui = ui,
            colors = colors,
            isMaterialYou = isMaterialDesign,
            view = view,
            hapticEngine = hapticEngine
        )
    } else {
        SettingsCard(lit = false, title = "Custom Icon Colors") {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    text = "Switch G Icon Style to Custom to tint the G icon, shortcuts, and action button individually.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                FilledTonalButton(
                    onClick = { localMaterialGIconTheme = "Custom G Icon" },
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Text("Use Custom Icon Colors")
                }
            }
        }
    }
}

/**
 * Standalone Transparency control shown in the Colors tab whenever a preset subtheme (System, Light, Dark, Material)
 * is active, keeping Transparency always accessible without requiring the Custom subtheme.
 */
@Composable
private fun BarTransparencyCard(
    fields: WidgetDraftFields,
    barBackground: Color
) {
    var localTransparency by fields::transparency
    val transparencyGradient = remember(barBackground) { transparencyTrack(barBackground) }
    SettingsCard(lit = false, title = "Bar Transparency") {
        Column(modifier = Modifier.padding(16.dp)) {
            GradientSliderRow(
                icon = Symbols.Filled.Opacity,
                label = "Transparency",
                valueText = "${localTransparency.toInt()}%",
                gradient = transparencyGradient,
                value = localTransparency,
                onValueChange = { localTransparency = it },
                valueRange = 0f..100f,
                checkerboard = true
            )
        }
    }
}

/** The search bar's palette: the custom color's sliders, Transparency with them, and hex entry. */
@Composable
private fun SearchBarPalette(
    fields: WidgetDraftFields,
    ui: WidgetEditorState,
    computedCustomColorInt: Int,
    barBackground: Color,
    dynamicCustomColor: Color
) {
    var localSubtheme by fields::subtheme
    var localHue by fields::hue
    var localSaturation by fields::saturation
    var localLightness by fields::lightness
    var localColorOpacity by fields::colorOpacity
    var localTransparency by fields::transparency
    var showHexInput by ui::showHexInput
    var tempHexInput by ui::tempHexInput
    val clampedLightness = localLightness.coerceIn(15f, 85f)
    val saturationGradient = remember(localHue, clampedLightness) {
        listOf(
            Color(MaterialYouPaletteHelper.seedColor(localHue, 0f, clampedLightness)),
            Color(MaterialYouPaletteHelper.seedColor(localHue, 100f, clampedLightness))
        )
    }
    val lightnessGradient = remember(localHue, localSaturation) {
        seedTrack(localHue, localSaturation, LIGHTNESS_STOPS)
    }
    val opacityGradient = remember(dynamicCustomColor) { colorOpacityTrack(dynamicCustomColor) }
    val transparencyGradient = remember(barBackground) { transparencyTrack(barBackground) }
    SettingsCard(lit = false, title = "Search Bar Color Palette") {
        Column(modifier = Modifier.padding(16.dp)) {
            // 1. Hue Slider
            GradientSliderRow(
                icon = Symbols.Filled.Palette,
                label = "Hue",
                valueText = "${localHue.toInt()}°",
                gradient = SEED_HUE_GRADIENT,
                value = localHue,
                onValueChange = {
                    localSubtheme = "Custom"
                    localHue = it
                },
                valueRange = 0f..360f
            )

            Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))

            // 2. Saturation Slider
            GradientSliderRow(
                icon = Symbols.Filled.WaterDrop,
                label = "Saturation",
                valueText = "${localSaturation.toInt()}%",
                // Grey to the most colorful at this lightness (kept off black and white, where no hue shows).
                gradient = saturationGradient,
                value = localSaturation,
                onValueChange = {
                    localSubtheme = "Custom"
                    localSaturation = it
                },
                valueRange = 0f..100f
            )

            Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))

            // 3. Lightness Slider
            GradientSliderRow(
                icon = Symbols.Outlined.BrightnessMedium,
                label = "Lightness",
                valueText = "${localLightness.toInt()}%",
                // Black through the color to white.
                gradient = lightnessGradient,
                value = localLightness,
                onValueChange = {
                    localSubtheme = "Custom"
                    localLightness = it
                },
                valueRange = 0f..100f
            )

            Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))

            // 4. Color Opacity Slider
            GradientSliderRow(
                icon = Symbols.Filled.Contrast,
                label = "Color Opacity",
                valueText = "${localColorOpacity.toInt()}%",
                gradient = opacityGradient,
                value = localColorOpacity,
                onValueChange = {
                    localSubtheme = "Custom"
                    localColorOpacity = it
                },
                valueRange = 0f..100f,
                checkerboard = true
            )

            Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))

            // 5. Transparency, under Color Opacity: the bar's background fading to nothing, over a checkerboard.
            GradientSliderRow(
                icon = Symbols.Filled.Opacity,
                label = "Transparency",
                valueText = "${localTransparency.toInt()}%",
                gradient = transparencyGradient,
                value = localTransparency,
                onValueChange = { localTransparency = it },
                valueRange = 0f..100f,
                checkerboard = true
            )

            Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))

            // 6. Hex Color Pill Bar (pill bar under custom color pallet sliders in the same container)
            val customColorHex = formatRgbHex(computedCustomColorInt)
            val hexContext = LocalContext.current
            val hexView = LocalView.current
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                    .clickable(role = Role.Button) {
                        PixelHapticEngine.playButtonTap(hexContext, hexView)
                        tempHexInput = customColorHex
                        showHexInput = true
                    }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(androidx.compose.foundation.shape.CircleShape)
                        .background(dynamicCustomColor)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, androidx.compose.foundation.shape.CircleShape)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Text(
                    customColorHex,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(modifier = Modifier.weight(1f))
                Icon(
                    Symbols.Filled.Edit,
                    contentDescription = "Edit Hex",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

/**
 * The Inner Pill & Circle's palette (Material design only): the switch that forces the pill and circle to one color,
 * and under it that color: the default #121212, or one picked with Hue, Saturation and Lightness (the same seed
 * sliders as the search bar's) or typed as hex.
 */
@Composable
private fun InnerPillPalette(fields: WidgetDraftFields) {
    var lockBlack by fields::lockBlack
    var pillColor by fields::lockedPillColor
    val opaque = pillColor or 0xFF000000.toInt()
    val isDefault = opaque == WidgetColorRules.LOCKED_PILL
    // The sliders keep their own positions (a grey has no hue, so the color alone can't say where Hue was); a color
    // set some other way (Default, hex, a discarded draft) moves them to match.
    var sliders by remember { mutableStateOf(MaterialYouPaletteHelper.wholeSeedSliders(opaque, greyHue = 0f)) }
    LaunchedEffect(opaque) {
        val shown = MaterialYouPaletteHelper.seedColor(sliders.hue, sliders.saturation, sliders.lightness) or 0xFF000000.toInt()
        if (shown != opaque) sliders = MaterialYouPaletteHelper.wholeSeedSliders(opaque, greyHue = sliders.hue)
    }
    fun pick(next: MaterialYouPaletteHelper.SeedSliders) {
        sliders = next
        pillColor = MaterialYouPaletteHelper.seedColor(next.hue, next.saturation, next.lightness) or 0xFF000000.toInt()
    }
    var showHex by remember { mutableStateOf(false) }
    val hexInputState = rememberTextFieldState()
    val hex = formatRgbHex(opaque)

    SettingsCard(lit = false, title = "Inner Pill and Circle Color") {
        SettingsRowToggle(
            title = "Solid Inner Pill and Circle",
            subtitle = "Fill both the inner pill and action circle with the selected color",
            isChecked = lockBlack,
            onCheckedChange = { lockBlack = it },
            showDivider = false
        )
        AttachedRows(visible = lockBlack) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                // The default first: the near-black the pill and circle have always been forced to.
                PaletteChoiceRow(
                    swatch = Color(WidgetColorRules.LOCKED_PILL),
                    title = "Default",
                    detail = "#121212",
                    selected = isDefault,
                    onClick = { pillColor = WidgetColorRules.LOCKED_PILL }
                )

                Spacer(modifier = Modifier.height(SLIDER_ROW_GAP + 4.dp))

                val clampedPillLightness = sliders.lightness.coerceIn(15f, 85f)
                val pillSaturationGradient = remember(sliders.hue, clampedPillLightness) {
                    listOf(
                        Color(MaterialYouPaletteHelper.seedColor(sliders.hue, 0f, clampedPillLightness)),
                        Color(MaterialYouPaletteHelper.seedColor(sliders.hue, 100f, clampedPillLightness))
                    )
                }
                val pillLightnessGradient = remember(sliders.hue, sliders.saturation) {
                    seedTrack(sliders.hue, sliders.saturation, LIGHTNESS_STOPS)
                }

                GradientSliderRow(
                    icon = Symbols.Filled.Palette,
                    label = "Hue",
                    valueText = "${sliders.hue.toInt()}°",
                    gradient = SEED_HUE_GRADIENT,
                    value = sliders.hue,
                    onValueChange = { pick(sliders.copy(hue = it.toInt().toFloat())) },
                    valueRange = 0f..360f
                )
                Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))
                GradientSliderRow(
                    icon = Symbols.Filled.WaterDrop,
                    label = "Saturation",
                    valueText = "${sliders.saturation.toInt()}%",
                    gradient = pillSaturationGradient,
                    value = sliders.saturation,
                    onValueChange = { pick(sliders.copy(saturation = it.toInt().toFloat())) },
                    valueRange = 0f..100f
                )
                Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))
                GradientSliderRow(
                    icon = Symbols.Outlined.BrightnessMedium,
                    label = "Lightness",
                    valueText = "${sliders.lightness.toInt()}%",
                    gradient = pillLightnessGradient,
                    value = sliders.lightness,
                    onValueChange = { pick(sliders.copy(lightness = it.toInt().toFloat())) },
                    valueRange = 0f..100f
                )
                Spacer(modifier = Modifier.height(SLIDER_ROW_GAP))
                PaletteChoiceRow(
                    swatch = Color(opaque),
                    title = hex,
                    detail = null,
                    selected = false,
                    trailing = Symbols.Filled.Edit,
                    trailingDescription = "Edit Inner Pill and Circle Hex",
                    onClick = {
                        hexInputState.setTextAndPlaceCursorAtEnd(hex)
                        showHex = true
                    }
                )
            }
        }
    }

    if (showHex) {
        val hexInput = hexInputState.text.toString()
        val parsed = parseHexColor(hexInput)
        AlertDialog(
            onDismissRequest = { showHex = false },
            properties = com.pixel.intelligentsearch.core.ui.rememberBlurredDialogProperties(),
            title = { Text("Inner Pill and Circle Hex") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OutlinedTextField(
                        state = hexInputState,
                        label = { Text("Hex Code") },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        isError = hexInput.isNotBlank() && parsed == null,
                        supportingText = if (hexInput.isNotBlank() && parsed == null) {
                            { Text("Enter six hex digits, e.g. #121212") }
                        } else null
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = parsed != null, onClick = {
                    // Exactly the color typed; the sliders move to the nearest they can show.
                    if (parsed != null) pillColor = parsed
                    showHex = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { showHex = false }) { Text("Cancel") } }
        )
    }
}

/**
 * One choice in a palette: a pill with the color's [swatch], its [title] and [detail], and a check while [selected]
 * or a [trailing] icon (the hex field's pencil).
 */
@Composable
private fun PaletteChoiceRow(
    swatch: Color,
    title: String,
    detail: String?,
    selected: Boolean,
    onClick: () -> Unit,
    trailing: ImageVector? = null,
    trailingDescription: String? = null
) {
    val scheme = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(24.dp)
    val textColor = if (selected) scheme.onSecondaryContainer else scheme.onSurfaceVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(shape)
            .background(if (selected) scheme.secondaryContainer else scheme.surfaceVariant.copy(alpha = 0.7f))
            .then(if (selected) Modifier.border(1.dp, scheme.primary, shape) else Modifier)
            // A choice reads as a radio button; the hex row, which opens an editor, as a button.
            .then(
                if (trailing != null) Modifier.clickable(onClick = onClick, role = androidx.compose.ui.semantics.Role.Button)
                else Modifier.selectable(selected = selected, onClick = onClick, role = androidx.compose.ui.semantics.Role.RadioButton)
            )
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(20.dp)
                .clip(CircleShape)
                .background(swatch)
                .border(1.dp, scheme.outlineVariant, CircleShape)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, color = textColor)
        if (detail != null) {
            Spacer(modifier = Modifier.width(8.dp))
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = textColor)
        }
        Spacer(modifier = Modifier.weight(1f))
        when {
            selected -> Icon(Symbols.Filled.Check, contentDescription = null, tint = scheme.primary, modifier = Modifier.size(20.dp))
            trailing != null -> Icon(trailing, contentDescription = trailingDescription, tint = scheme.onSurfaceVariant, modifier = Modifier.size(18.dp))
        }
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
            subtitle = "Keep the multicolor Google logo while customizing shortcuts and the action button",
            isChecked = localKeepSystemG,
            onCheckedChange = { keep -> localKeepSystemG = keep },
            showDivider = true
        )
        SettingsRowToggle(
            title = "Sync All Colors",
            subtitle = if (localKeepSystemG) "Apply one color to all shortcuts and the action button" else "Apply one color to the G icon, shortcuts, and action button",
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
                            .bouncyClickable(shape = RoundedCornerShape(20.dp), role = Role.DropdownList) {
                                elementDropdownExpanded = true
                            }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .size(16.dp)
                                .clip(CircleShape)
                                .background(Color(elementColor(currentSelectedElement.key)))
                                .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), CircleShape)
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
                            contentDescription = null,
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
                                            .clip(CircleShape)
                                            .background(Color(dotColor))
                                            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f), CircleShape)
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

            LaunchedEffect(colors, activeColor) { colors.show(activeColor) }

            val saturationGradient = remember(customIconHue, customIconVal) {
                elementSaturationTrack(customIconHue, customIconVal)
            }
            val brightnessGradient = remember(customIconHue, customIconSat) {
                elementBrightnessTrack(customIconHue, customIconSat)
            }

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

            val activeHex = remember(activeColor) { formatRgbHex(activeColor) }
            val customHexContext = LocalContext.current
            val customHexView = LocalView.current
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f))
                    .clickable(role = Role.Button) {
                        PixelHapticEngine.playButtonTap(customHexContext, customHexView)
                        tempCustomHexInput = activeHex
                        showCustomHexDialog = true
                    }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(20.dp)
                        .clip(CircleShape)
                        .background(Color(activeColor))
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape)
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
