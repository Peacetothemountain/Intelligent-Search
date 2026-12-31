package com.pixel.intelligentsearch.feature.settings

import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.Hyphens
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.theme.MaterialYouPaletteHelper

/** Material Design circle button options selectable in the Widget Action Icon picker. */
internal val MATERIAL_CIRCLE_ACTION_OPTIONS: List<Triple<String, String, Int?>> = listOf(
    Triple("None", "None", null),
    Triple("Search", "Search", R.drawable.ic_search_lens_expressive),
    Triple("Assistant", "Assistant", R.drawable.ic_lens_action),
    Triple("Now Playing", "Playing", R.drawable.ic_music),
    Triple("Discover Page", "Discover", R.drawable.ic_discover_page)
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

/**
 * The Appearance tab of the widget editor: G icon visibility, Doodles, Material action icon, G icon style, and
 * bar geometry. All color palettes, transparency, and custom icon colors live together in the Colors tab.
 */
@Composable
internal fun WidgetAppearanceTab(
    fields: WidgetDraftFields,
    themeStyle: MutableState<String>,
    // The Doodles switch takes effect at once on the widget (the editor decides when it can).
    onShowDoodlesChanged: (Boolean) -> Unit = {},
    onActionIconTapped: () -> Unit = {}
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
                subtitle = "Show the Google logo on the search bar widget",
                icon = null,
                customIcon = {
                    Image(
                        painter = androidx.compose.ui.res.painterResource(id = R.drawable.ic_g_logo_colored),
                        contentDescription = null,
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
                    subtitle = "Show seasonal animated doodles around the G icon for holidays and events",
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
                options = MATERIAL_CIRCLE_ACTION_OPTIONS,
                selected = MATERIAL_CIRCLE_ACTION_OPTIONS.firstOrNull { it.first == currentAction } ?: MATERIAL_CIRCLE_ACTION_OPTIONS.first(),
                onSelect = {
                    localActionIcon = it.first
                    actionTaps[it.first] = (actionTaps[it.first] ?: 0) + 1
                    onActionIconTapped()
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
                            contentDescription = null,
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
                textAlign = TextAlign.Center,
                maxLines = 1,
                // Laid out unwrapped, so a word too wide for the pill counts as not fitting and shrinks: wrapped, it was
                // broken inside the word onto a hidden line ("Custo") and looked as if it fit.
                softWrap = false,
                autoSize = oneLineAutoSize(MaterialTheme.typography.labelMedium, ONE_WORD_PILL_SHRINK),
                // One word, kept whole: never hyphenated onto a line that isn't shown.
                style = MaterialTheme.typography.labelMedium.copy(hyphens = Hyphens.None),
                fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium
            )
        }
    }

    // All bar palettes, transparency, and custom icon colors live together in the Colors tab.
    WidgetBarShapeSection(fields = fields, isMaterialDesign = isMaterialYou)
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
    "Material" -> "Matches your wallpaper"
    "Custom" -> "Pick your own colors"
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
    val dynColor = Color(computedCustomColorInt)
    val customUnselectedBrush = remember(dynColor) {
        Brush.horizontalGradient(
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
        indicatorColor = { opt -> if (opt == "Custom") dynColor else Color.Unspecified },
        unselectedColor = { opt -> if (opt == "Custom") Color.Transparent else pillTile }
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
                style = MaterialTheme.typography.labelMedium.copy(hyphens = Hyphens.None),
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
