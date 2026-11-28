package com.pixel.intelligentsearch.feature.settings

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.Key
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.core.util.clampSafely
import com.pixel.intelligentsearch.core.ui.ClickDebouncer
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.draw.clip
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveMotionTokens
import androidx.core.graphics.drawable.toBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.animation.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.animation.core.*
import androidx.compose.material.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.filled.*
import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.outlined.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.draw.*
import androidx.compose.foundation.Image
import androidx.compose.ui.semantics.*
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.theme.pageContainer
import com.pixel.intelligentsearch.core.ui.expressive.expressivePress
import com.pixel.intelligentsearch.core.ui.MenuStyle

/** Whether the current settings row sits inside a [SegmentedSettingsCard], which draws its own 2dp-gapped matte tiles. */
internal val LocalInSegmentedCard = compositionLocalOf { false }

/** The resting shape of the enclosing [SegmentedSettingsCard] tile, for ripple clipping and press morphing. */
internal val LocalSettingsSegmentShape = compositionLocalOf<androidx.compose.ui.graphics.Shape?> { null }

/** Outer and inner corner radii of Material 3 1.5 segmented settings tiles. */
private val SEGMENT_OUTER_RADIUS = 24.dp
private val SEGMENT_INNER_RADIUS = 4.dp

/** A single segment inside [SegmentedSettingsCard], optionally revealed under a parent switch. */
internal class SettingsSegmentEntry(
    val visible: Boolean = true,
    val animated: Boolean = false,
    val content: @Composable () -> Unit
)

/** Collector DSL for [SegmentedSettingsCard] so rows and attached sub-rows automatically receive M3 1.5 segmented shapes. */
class SettingsSegmentScope internal constructor() {
    internal val entries = mutableListOf<SettingsSegmentEntry>()

    /** Adds one always-visible settings row as its own segmented matte tile. */
    fun item(content: @Composable () -> Unit) {
        entries += SettingsSegmentEntry(visible = true, animated = false, content = content)
    }

    /** Adds one or more sub-rows attached under a switch that smoothly reveal/collapse and morph neighbor corners. */
    fun attached(visible: Boolean, block: SettingsSegmentScope.() -> Unit) {
        val nested = SettingsSegmentScope().apply(block)
        nested.entries.forEach { child ->
            entries += SettingsSegmentEntry(
                visible = visible && child.visible,
                animated = true,
                content = child.content
            )
        }
    }
}

/**
 * Material 3 1.5 Expressive segmented settings card group: each row lives in its own matte tile separated by
 * [ListItemDefaults.SegmentedGap] (2.dp) with 24.dp outer corners on the first and last visible tiles and crisp 4.dp
 * ([ShapeDefaults.ExtraSmall]) inner corners between adjacent tiles — zero legacy hairline dividers.
 */
@Composable
fun SegmentedSettingsCard(
    modifier: Modifier = Modifier,
    content: SettingsSegmentScope.() -> Unit
) {
    val entries = SettingsSegmentScope().apply(content).entries
    val animationsOn by com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()
    val cornerSpec = MaterialTheme.motionScheme.fastSpatialSpec<androidx.compose.ui.unit.Dp>()

    val firstVisible = entries.indexOfFirst { it.visible }
    val lastVisible = entries.indexOfLast { it.visible }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .semantics { isTraversalGroup = true }
    ) {
        entries.forEachIndexed { index, entry ->
            val isFirst = index == firstVisible || (firstVisible == -1 && index == 0)
            val isLast = index == lastVisible || (lastVisible == -1 && index == entries.lastIndex)
            val hasVisibleAbove = firstVisible != -1 && index > firstVisible
            val gapAtTop = if (entry.visible) hasVisibleAbove else (firstVisible != -1 && index > firstVisible)
            val gapAtBottom = !entry.visible && firstVisible != -1 && index < firstVisible
            val targetTop = if (isFirst) SEGMENT_OUTER_RADIUS else SEGMENT_INNER_RADIUS
            val targetBottom = if (isLast) SEGMENT_OUTER_RADIUS else SEGMENT_INNER_RADIUS
            val topRadius by if (animationsOn) {
                animateDpAsState(targetValue = targetTop, animationSpec = cornerSpec, label = "seg_top_$index")
            } else {
                rememberUpdatedState(targetTop)
            }
            val bottomRadius by if (animationsOn) {
                animateDpAsState(targetValue = targetBottom, animationSpec = cornerSpec, label = "seg_bot_$index")
            } else {
                rememberUpdatedState(targetBottom)
            }
            val tileShape = RoundedCornerShape(
                topStart = topRadius.coerceAtLeast(0.dp),
                topEnd = topRadius.coerceAtLeast(0.dp),
                bottomEnd = bottomRadius.coerceAtLeast(0.dp),
                bottomStart = bottomRadius.coerceAtLeast(0.dp)
            )

            @Composable
            fun Tile() {
                Column(modifier = Modifier.fillMaxWidth()) {
                    if (gapAtTop) Spacer(modifier = Modifier.height(ListItemDefaults.SegmentedGap))
                    com.pixel.intelligentsearch.core.ui.expressive.MatteShell(
                        modifier = Modifier.fillMaxWidth(),
                        shape = tileShape,
                        containerColor = MaterialTheme.colorScheme.pageContainer,
                        border = com.pixel.intelligentsearch.core.ui.expressive.MatteShellDefaults.border(),
                        lit = false
                    ) {
                        CompositionLocalProvider(
                            LocalInSegmentedCard provides true,
                            LocalSettingsSegmentShape provides tileShape
                        ) {
                            entry.content()
                        }
                    }
                    if (gapAtBottom) Spacer(modifier = Modifier.height(ListItemDefaults.SegmentedGap))
                }
            }

            if (entry.animated) {
                AttachedRows(visible = entry.visible) { Tile() }
            } else if (entry.visible) {
                Tile()
            }
        }
    }
}

// REUSABLE COMPONENTS
// -----------------------------------------------------------------------------------------
/**
 * A group of settings rows: a flat card in the page's container color ([pageContainer]: surfaceContainer in dark,
 * the light palette's near-white on the light theme's tinted page) with a faint outline-variant hairline, drawn as a
 * matte shell ([MatteShell]), so it keeps exactly that colour and only gains the matte grain on its surface.
 */
@Composable
fun SettingsCard(
    // Goes inside the card's own full width and 4dp side inset.
    modifier: Modifier = Modifier,
    // A page's main cards, the ones holding its settings, have the light behind them; a card that only holds a
    // selector (a design switch, an icon picker) doesn't.
    lit: Boolean = true,
    // The card's own title, in its top left corner in the section header's style (Widget Customization's cards).
    title: String? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    com.pixel.intelligentsearch.core.ui.expressive.MatteShell(
        // Not clipped here: the shell clips its own content, and the light behind it has to show around the edge.
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp).then(modifier),
        shape = ExpressiveCornerTokens.ShapeExtraLarge,
        containerColor = MaterialTheme.colorScheme.pageContainer,
        border = com.pixel.intelligentsearch.core.ui.expressive.MatteShellDefaults.border(),
        lit = lit
    ) {
        Column(modifier = Modifier.padding(vertical = 12.dp)) {
            if (title != null) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier
                        .padding(start = 20.dp, end = 16.dp, top = 4.dp, bottom = 8.dp)
                        .semantics { heading() }
                )
            }
            content()
        }
    }
}

/**
 * The title above a group of settings, in the one style every settings page uses: primary-coloured, bold
 * titleMedium text in Title Case, inset to line up with the rows in the [SettingsCard] below it. It is a heading, so
 * TalkBack can jump from section to section. Titles inside a card are the card's own and don't use this.
 */
/**
 * Rows attached under a switch in the same card ([visible] while it is on): they drop down out of it as it turns on
 * and rise back up into it as it turns off, on [ExpressiveMotionTokens.Reveal]'s quick, settled motion. Every switch
 * with rows of its own uses this, so they all move alike.
 */
@Composable
fun androidx.compose.foundation.layout.ColumnScope.AttachedRows(
    visible: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable androidx.compose.animation.AnimatedVisibilityScope.() -> Unit
) {
    androidx.compose.animation.AnimatedVisibility(
        visible = visible,
        modifier = modifier,
        enter = ExpressiveMotionTokens.Reveal.enter,
        exit = ExpressiveMotionTokens.Reveal.exit,
        content = content
    )
}

/**
 * A settings page's top bar colors: none of its own, so the page and its glow run unbroken from the top of the screen
 * down, and the bar never shows as a band cut off from the page it heads.
 */
@Composable
private fun settingsTopBarColors(): TopAppBarColors =
    TopAppBarDefaults.topAppBarColors(containerColor = Color.Transparent, scrolledContainerColor = Color.Transparent)

/**
 * A settings page's top bar. Its [title] is always a [SettingsPageTitle]; null is for a page that shows its title
 * under the bar instead, which then makes it the heading and pane title itself. [onTitleFitsInBar] is
 * [SettingsPageTitle]'s `onFitsInBar`, for a bar crowded with buttons.
 */
@Composable
fun SettingsTopBar(
    title: String?,
    onBack: () -> Unit,
    backIcon: ImageVector = Symbols.AutoMirrored.Outlined.ArrowBack,
    backDescription: String = "Back",
    smallTitle: Boolean = false,
    onTitleFitsInBar: ((Boolean) -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    TopAppBar(
        colors = settingsTopBarColors(),
        title = {
            if (title != null) {
                SettingsPageTitle(
                    title,
                    style = if (smallTitle) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                    fontWeight = if (smallTitle) FontWeight.Normal else FontWeight.Bold,
                    onFitsInBar = onTitleFitsInBar
                )
            }
        },
        navigationIcon = {
            IconButton(onClick = onBack) { Icon(backIcon, contentDescription = backDescription) }
        },
        actions = actions
    )
}

/**
 * A settings page's title in its top bar: one line, shrinking to fit, and both the page's heading and its pane title,
 * so TalkBack names the page as it opens (the pages share one window, which alone announces nothing) and a heading
 * jump lands on it.
 */
@Composable
fun SettingsPageTitle(
    text: String,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.headlineSmall,
    fontWeight: FontWeight = FontWeight.Bold,
    onFitsInBar: ((Boolean) -> Unit)? = null
) {
    if (onFitsInBar != null) {
        // A bar crowded with buttons can leave less room than the title needs even at its smallest size; one line
        // would then cut it to its first word. It's left out of the bar, and the page shows it under the bar
        // ([SettingsPageTitleBelowBar]).
        BoxWithConstraints {
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            val smallest = style.copy(fontSize = oneLineMinFontSize(style), fontWeight = fontWeight)
            val fits = measurer.measure(text, smallest, maxLines = 1, softWrap = false).size.width <= constraints.maxWidth
            val report by rememberUpdatedState(onFitsInBar)
            LaunchedEffect(fits) { report(fits) }
            if (fits) SettingsPageTitle(text, style, fontWeight)
        }
        return
    }
    Text(
        text,
        style = style,
        fontWeight = fontWeight,
        maxLines = 1,
        autoSize = oneLineAutoSize(style),
        modifier = Modifier.semantics {
            heading()
            paneTitle = text
        }
    )
}

/**
 * A page's title on its own line under its top bar, for when [SettingsPageTitle] found no room in the bar: it wraps
 * between words and shrinks a word too wide for a line rather than split it, and it's the page's heading and pane
 * title in the bar's place.
 */
@Composable
fun SettingsPageTitleBelowBar(
    text: String,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.headlineSmall,
    fontWeight: FontWeight = FontWeight.Bold
) {
    com.pixel.intelligentsearch.core.ui.WholeWordText(
        text,
        // Under the bar it no longer takes the bar's content color.
        style = style.copy(fontWeight = fontWeight, color = MaterialTheme.colorScheme.onSurface),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .semantics {
                heading()
                paneTitle = text
            }
    )
}

@Composable
fun SettingsSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .padding(start = 16.dp, top = 8.dp, bottom = 4.dp)
            .semantics { heading() }
    )
}

@Composable
fun SettingsRow(
    title: String,
    subtitle: String,
    icon: Any?,
    onClick: () -> Unit,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null
) {
    val iconBitmap = remember(icon) {
        if (icon is android.graphics.drawable.Drawable) {
            runCatching { icon.toBitmap().asImageBitmap() }.getOrNull()
        } else null
    }
    val inSegmented = LocalInSegmentedCard.current
    val segmentShape = LocalSettingsSegmentShape.current
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                }
                .bouncyClickable(
                    shape = segmentShape,
                    onLongClick = onLongClick,
                    onClick = onClick
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                when (icon) {
                    is ImageVector -> {
                        Icon(
                            imageVector = icon,
                            contentDescription = null, // decorative: the title is right beside it
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    is android.graphics.drawable.Drawable -> {
                        if (iconBitmap != null) {
                            Image(
                                bitmap = iconBitmap,
                                contentDescription = null, // decorative: the title is right beside it
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }
                    is androidx.compose.ui.graphics.ImageBitmap -> {
                        Image(
                            bitmap = icon,
                            contentDescription = null, // decorative: the title is right beside it
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            Icon(
                imageVector = Symbols.AutoMirrored.Outlined.KeyboardArrowRight,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                modifier = Modifier.size(20.dp)
            )
        }
        if (showDivider && !inSegmented) {
            SettingsRowDivider(start = if (icon != null) 56.dp else 16.dp)
        }
    }
}

/**
 * A setting picked from a menu. [optionLeadingIcon] draws an option's icon, shown beside the current choice under
 * the title and beside each option in the menu; it fills the size it is given. [optionTrailingIcon] draws a control
 * at the end of each option in the menu (a favorite's star), before the selected one's check. The menu keeps the
 * order it opened with until it closes, so an option a control moves doesn't jump under the finger.
 */
@Composable
fun SettingsDropdownRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    options: List<String>,
    selectedOption: String,
    onOptionSelected: (String) -> Unit,
    showDivider: Boolean,
    optionLeadingIcon: (@Composable (String) -> Unit)? = null,
    optionTrailingIcon: (@Composable (String) -> Unit)? = null,
    subtitleCandidates: List<String>? = null
) {
    var expanded by remember { mutableStateOf(false) }
    // The order the menu opened with, kept until it has closed.
    var menuOptions by remember { mutableStateOf(options) }

    val inSegmented = LocalInSegmentedCard.current
    val segmentShape = LocalSettingsSegmentShape.current
    val dropdownContext = LocalContext.current
    val dropdownView = androidx.compose.ui.platform.LocalView.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {
                    role = Role.DropdownList
                }
                // bouncyClickable already gives the click haptic.
                .bouncyClickable(shape = segmentShape) {
                    menuOptions = options
                    expanded = true
                }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (icon != null) {
                Icon(
                    imageVector = icon,
                    contentDescription = null, // decorative: the title is right beside it
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(modifier = Modifier.width(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle != null) {
                    if (optionLeadingIcon != null) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 2.dp)
                        ) {
                            Box(modifier = Modifier.size(18.dp)) { optionLeadingIcon(subtitle) }
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = subtitle,
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        StableSubtitleText(
                            text = subtitle,
                            candidates = subtitleCandidates,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Icon(
                imageVector = Symbols.Outlined.ArrowDropDown,
                contentDescription = null, // the row's DropdownList role already says it opens a menu
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            
            DropdownMenuPopup(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.verticalScroll(rememberScrollState()),
                properties = com.pixel.intelligentsearch.core.ui.rememberBlurredPopupProperties()
            ) {
                DropdownMenuGroup(
                    shapes = MenuDefaults.groupShape(0, 1),
                    containerColor = MenuStyle.containerColor(),
                    border = MenuStyle.border()
                ) {
                    menuOptions.forEachIndexed { index, option ->
                        val isSelected = option == selectedOption
                        val leadingSlot: (@Composable () -> Unit)? = optionLeadingIcon?.let { leading ->
                            { Box(modifier = Modifier.size(24.dp)) { leading(option) } }
                        }
                        SelectableDropdownMenuItem(
                            selected = isSelected,
                            onClick = {
                                com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.playButtonTap(dropdownContext, dropdownView)
                                onOptionSelected(option)
                                expanded = false
                            },
                            text = {
                                Text(
                                    option,
                                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal
                                )
                            },
                            shapes = MenuDefaults.itemShape(index, menuOptions.size),
                            colors = MenuDefaults.selectableItemColors(),
                            leadingIcon = leadingSlot,
                            selectedLeadingIcon = leadingSlot,
                            trailingContent = if (isSelected || optionTrailingIcon != null) {
                                {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        optionTrailingIcon?.invoke(option)
                                        if (isSelected) {
                                            Icon(
                                                imageVector = Symbols.Filled.Check,
                                                contentDescription = "Selected",
                                                modifier = Modifier.size(18.dp)
                                            )
                                        } else if (optionTrailingIcon != null) {
                                            // Keeps the stars in one column whichever option is checked.
                                            Spacer(modifier = Modifier.size(18.dp))
                                        }
                                    }
                                }
                            } else null
                        )
                    }
                }
            }
        }
        if (showDivider && !inSegmented) {
            SettingsRowDivider(start = if (icon != null) 56.dp else 16.dp)
        }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SettingsRowToggle(
    title: String,
    subtitle: String,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    icon: Any? = null,
    customIcon: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
    enabled: Boolean = true,
    showDivider: Boolean = true,
    subtitleCandidates: List<String>? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val view = androidx.compose.ui.platform.LocalView.current
    val sensoryEngine = remember(context) { com.pixel.intelligentsearch.core.haptics.TactileSonicEngine.get(context) }
    val iconBitmap = remember(icon) {
        if (icon is android.graphics.drawable.Drawable) {
            runCatching { icon.toBitmap().asImageBitmap() }.getOrNull()
        } else null
    }

    val currentIsChecked by rememberUpdatedState(isChecked)
    val currentOnCheckedChange by rememberUpdatedState(onCheckedChange)
    val currentOnClick by rememberUpdatedState(onClick)
    val currentEnabled by rememberUpdatedState(enabled)

    // Rows with a sub-page (onClick != null) navigate when the row body is tapped, while the switch
    // itself must always toggle the setting. Both paths share one debounce key so a single tap that
    // reaches both handlers cannot toggle twice.
    val debounceKey = remember { Any() }
    val applyToggle: (Boolean) -> Unit = remember(view, sensoryEngine, debounceKey) {
        { next ->
            if (currentEnabled && ClickDebouncer.canClick(120L, debounceKey)) {
                sensoryEngine.toggle(view)
                currentOnCheckedChange(next)
            }
        }
    }
    val toggleAction = remember(view, sensoryEngine, applyToggle) {
        {
            if (currentEnabled) {
                val navigate = currentOnClick
                if (navigate != null) {
                    sensoryEngine.click(view)
                    navigate()
                } else {
                    applyToggle(!currentIsChecked)
                }
            }
        }
    }

    // A row that only toggles is one switch to TalkBack: its title, subtitle and on/off state in a single stop. A row
    // that opens a sub-page is a button, and its switch stays a separate stop named after the row.
    val isPlainToggle = onClick == null
    val rowRole = if (isPlainToggle) Role.Switch else Role.Button

    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val inSegmented = LocalInSegmentedCard.current
    val segmentShape = LocalSettingsSegmentShape.current
    val contentAlpha = if (enabled) 1f else 0.38f

    Column(
        modifier = modifier
            .fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                // Material 3 1.5 expressive press: the tile's shape morphs on the fast spatial spring instead of shrinking.
                .expressivePress(interactionSource, segmentShape, enabled = enabled)
                .then(
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = androidx.compose.material3.ripple(bounded = true),
                        enabled = enabled,
                        role = rowRole,
                        onClick = toggleAction
                    )
                )
                .then(
                    if (isPlainToggle) Modifier.semantics { toggleableState = ToggleableState(isChecked) } else Modifier
                )
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (customIcon != null) {
                Box(modifier = Modifier.alpha(contentAlpha)) { customIcon() }
                Spacer(modifier = Modifier.width(16.dp))
            } else if (icon != null) {
                when (icon) {
                    is ImageVector -> {
                        Icon(
                            imageVector = icon,
                            contentDescription = null, // decorative: the title is right beside it
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = contentAlpha),
                            modifier = Modifier.size(24.dp)
                        )
                    }
                    is android.graphics.drawable.Drawable -> {
                        if (iconBitmap != null) {
                            Image(
                                bitmap = iconBitmap,
                                contentDescription = null, // decorative: the title is right beside it
                                modifier = Modifier.size(24.dp).alpha(contentAlpha)
                            )
                        }
                    }
                    is androidx.compose.ui.graphics.ImageBitmap -> {
                        Image(
                            bitmap = icon,
                            contentDescription = null, // decorative: the title is right beside it
                            modifier = Modifier.size(24.dp).alpha(contentAlpha)
                        )
                    }
                }
                Spacer(modifier = Modifier.width(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
                )
                if (subtitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    StableSubtitleText(
                        text = subtitle,
                        candidates = subtitleCandidates,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.72f)
                    )
                }
            }
            Spacer(modifier = Modifier.width(16.dp))
            // On a plain toggle row the switch still takes taps and drags, but TalkBack hears the row instead, and a
            // keyboard stops on the row only (it took a second, unmarked Tab stop of its own).
            Box(
                modifier = if (isPlainToggle) {
                    Modifier
                        .clearAndSetSemantics {}
                        .focusProperties { onEnter = { cancelFocusChange() } }
                        .focusGroup()
                } else Modifier
            ) {
                com.pixel.intelligentsearch.core.ui.expressive.GoogleMessagesSwitch(
                    checked = isChecked,
                    onCheckedChange = { next -> applyToggle(next) },
                    label = title,
                    enabled = enabled
                )
            }
        }
        if (showDivider && !inSegmented) {
            SettingsRowDivider(start = if (icon != null || customIcon != null) 56.dp else 16.dp)
        }
    }
}

/** How far a [SettingsAppRow]'s pill highlight sits in from its container's sides. */
private val APP_ROW_HIGHLIGHT_INSET = 8.dp

/** The shape of a [SettingsAppRow]'s selection highlight and press ripple: a pill. */
internal val AppRowHighlightShape = RoundedCornerShape(percent = 50)

/**
 * An app in a list of apps (Application Search's picker): drawn as Manage Hidden Apps draws its rows ([SettingsRowToggle]:
 * the app's icon, its name and a line under it, the same press and hairline), with no switch, since tapping the row is
 * the action. [selected] tints it while it is picked in multi-select.
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun SettingsAppRow(
    title: String,
    subtitle: String,
    icon: Any?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    selected: Boolean = false,
    showDivider: Boolean = true
) {
    val interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    val appRowContext = LocalContext.current
    val appRowView = androidx.compose.ui.platform.LocalView.current
    Column(modifier = modifier.fillMaxWidth()) {
        // The highlight and ripple are a pill inset from the rounded container's edges, never a full-bleed rectangle.
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = APP_ROW_HIGHLIGHT_INSET)
                .expressivePress(interactionSource, AppRowHighlightShape)
                .then(if (selected) Modifier.background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.5f)) else Modifier)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = androidx.compose.material3.ripple(bounded = true),
                    role = Role.Button,
                    hapticFeedbackEnabled = false,
                    onLongClick = onLongClick?.let { longAction ->
                        {
                            com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.playButtonTap(appRowContext, appRowView)
                            longAction()
                        }
                    },
                    onClick = {
                        com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.playButtonTap(appRowContext, appRowView)
                        onClick()
                    }
                )
                .semantics { this.selected = selected }
                .padding(horizontal = 16.dp - APP_ROW_HIGHLIGHT_INSET, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            when (icon) {
                is ImageVector -> Icon(
                    imageVector = icon,
                    contentDescription = null, // decorative: the title is right beside it
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(24.dp)
                )
                is androidx.compose.ui.graphics.ImageBitmap -> Image(
                    bitmap = icon,
                    contentDescription = null, // decorative: the title is right beside it
                    modifier = Modifier.size(24.dp)
                )
                else -> Spacer(modifier = Modifier.size(24.dp))
            }
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            // Selection shows as a check too, not by the tint alone, which some people can't tell apart.
            androidx.compose.animation.AnimatedVisibility(
                visible = selected,
                enter = androidx.compose.animation.scaleIn(initialScale = 0.6f) + androidx.compose.animation.fadeIn(),
                exit = androidx.compose.animation.scaleOut(targetScale = 0.6f) + androidx.compose.animation.fadeOut()
            ) {
                Icon(
                    imageVector = Symbols.Filled.CheckCircle,
                    contentDescription = null, // the row says it's selected
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(start = 12.dp).size(24.dp)
                )
            }
        }
        // The highlight is its own pill: a divider under a selected row would cut across it.
        if (showDivider && !selected) {
            SettingsRowDivider(start = 56.dp)
        }
    }
}

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun SettingsSliderRow(
    title: String,
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    icon: ImageVector,
    showDivider: Boolean,
    steps: Int = 0,
    onReset: (() -> Unit)? = null,
    /** The value as shown beside the title and read by TalkBack ("8 dp"); without it TalkBack reads a percentage. */
    valueText: ((Float) -> String)? = null
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    val inSegmented = LocalInSegmentedCard.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null, // decorative: the title is right beside it
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(24.dp)
            )
            Spacer(modifier = Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                // The value (and reset) sit beside the title when they fit, and move under it when large text or a
                // narrow window leaves no room, so neither is ever clipped (see TitleWithTrailing).
                TitleWithTrailing {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                    if (valueText != null) {
                        Text(
                            text = valueText(value),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                    if (onReset != null) {
                        // Material's own IconButton: the click haptic below is this button's one haptic.
                        androidx.compose.material3.IconButton(
                            onClick = {
                                performClickHaptic(context)
                                onReset()
                            },
                            shapes = IconButtonDefaults.shapes(),
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Symbols.Outlined.RestartAlt,
                                contentDescription = "Reset $title",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    }
                }
                Android17Slider(
                    value = value,
                    onValueChange = onValueChange,
                    valueRange = valueRange,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    steps = steps,
                    label = title,
                    valueDescription = valueText?.invoke(value) ?: "${value.toInt()}%"
                )
            }
        }
        if (showDivider && !inSegmented) {
            SettingsRowDivider(start = 56.dp)
        }
    }
}

/** One hairline shared by every row inside a [SettingsCard], so mixed cards never show two divider weights. */
@Composable
internal fun SettingsRowDivider(start: androidx.compose.ui.unit.Dp = 56.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = start, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )
}

/**
 * The "<label> Results" block shared by the Contact, File and Web search screens: title with the count and a reset
 * button (back to [defaultCount]) at its end, as [SettingsSliderRow] shows its value, and a 1 to 20 slider. The title
 * uses the settings row title style, like [PrioritySetting] below it.
 */
@Composable
fun ResultsCountSetting(key: com.pixel.intelligentsearch.core.data.settings.SettingKey<Int>, label: String, defaultCount: Int) {
    val context = LocalContext.current
    var count by com.pixel.intelligentsearch.core.data.settings.rememberSetting(key)
    Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        TitleWithTrailing {
            Text(
                text = "$label Results",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "$count",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1
                )
                // Material's own IconButton: the click haptic below is this button's one haptic.
                androidx.compose.material3.IconButton(
                    onClick = {
                        performClickHaptic(context)
                        count = defaultCount
                    },
                    shapes = IconButtonDefaults.shapes(),
                    modifier = Modifier.size(32.dp)
                ) {
                    Icon(
                        imageVector = Symbols.Outlined.RestartAlt,
                        contentDescription = "Reset $label Results",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
        Android17Slider(
            label = "$label results",
            valueDescription = if (count == 1) "1 result" else "$count results",
            value = count.toFloat(),
            onValueChange = { count = it.toInt() },
            valueRange = 1f..20f,
            steps = 18,
            isSquiggly = false,
            modifier = Modifier.padding(top = 16.dp, bottom = 16.dp)
        )
    }
}

@Composable
fun Android17Slider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    steps: Int = 0,
    showTrack: Boolean = true,
    isSquiggly: Boolean = true,
    /** Accessible name; without it TalkBack announces an unlabeled adjustable. */
    label: String? = null,
    /** What TalkBack reads as the value ("Medium", "5 results"); without it TalkBack reads a percentage of the range. */
    valueDescription: String? = null,
    /** Called once a tap, a drag or an accessibility adjustment has finished setting the value. */
    onValueChangeFinished: (() -> Unit)? = null
) {
    val fraction = ((value - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f)
    
    val infiniteTransition = rememberInfiniteTransition(label = "squiggle")
    // With animations turned off the wave is drawn still, and dragging doesn't roll it either.
    val animationsEnabled by com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()
    // Kept as State and read only inside the Canvas below: reading it here recomposed the slider (and its
    // semantics and gesture setup) on every frame for as long as the screen was open.
    val phase: State<Float> = if (isSquiggly && showTrack && animationsEnabled) {
        infiniteTransition.animateFloat(
            initialValue = 0f,
            targetValue = 2f * Math.PI.toFloat(),
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 2400, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "phase"
        )
    } else {
        remember { mutableFloatStateOf(0f) }
    }

    val dragPhaseOffset = remember { mutableFloatStateOf(0f) }

    val activeColor = MaterialTheme.colorScheme.primary
    // Outline, slightly softened: at least 3:1 against the card in both themes, where surfaceVariant all but vanished.
    val inactiveColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.85f)
    val thumbColor = MaterialTheme.colorScheme.primary

    val view = androidx.compose.ui.platform.LocalView.current
    val context = androidx.compose.ui.platform.LocalContext.current
    val hapticEngine = remember(context) { runCatching { com.pixel.intelligentsearch.core.haptics.PixelHapticEngine.get(context) }.getOrNull() }

    val stepSize = if (steps > 0) {
        (valueRange.endInclusive - valueRange.start) / (steps + 1)
    } else {
        1.0f
    }

    val currentOnValueChange by rememberUpdatedState(onValueChange)
    val currentOnValueChangeFinished by rememberUpdatedState(onValueChangeFinished)
    val currentValue by rememberUpdatedState(value)

    fun snapValue(rawFraction: Float): Float {
        val raw = valueRange.start + rawFraction * (valueRange.endInclusive - valueRange.start)
        return if (steps > 0 && stepSize > 0f) {
            val stepIndex = Math.round((raw - valueRange.start) / stepSize)
            (valueRange.start + stepIndex * stepSize).coerceIn(valueRange.start, valueRange.endInclusive)
        } else {
            if (valueRange.endInclusive - valueRange.start >= 10f) {
                Math.round(raw).toFloat().coerceIn(valueRange.start, valueRange.endInclusive)
            } else {
                raw.coerceIn(valueRange.start, valueRange.endInclusive)
            }
        }
    }

    var lastSliderHapticMs by remember { mutableLongStateOf(0L) }
    fun processChange(rawFraction: Float) {
        val snapped = snapValue(rawFraction)
        if (snapped != currentValue) {
            if (steps > 0) {
                hapticEngine?.performPredictiveBackHaptic(view)
            } else if (valueRange.endInclusive - valueRange.start >= 10f) {
                val now = android.os.SystemClock.uptimeMillis()
                if (now - lastSliderHapticMs >= com.pixel.intelligentsearch.core.haptics.TactileSonicEngine.SCROLL_DETENT_SPACING_MS) {
                    lastSliderHapticMs = now
                    hapticEngine?.performPredictiveBackHaptic(view)
                }
            }
            currentOnValueChange(snapped)
        }
    }

    // Where along the track a pointer at [x] sits, as a fraction; the thumb's half-width is kept clear at each end.
    fun androidx.compose.ui.input.pointer.PointerInputScope.fractionAt(x: Float): Float {
        val thumbW = 6.dp.toPx()
        val trackAvailableWidth = (size.width - thumbW).coerceAtLeast(1f)
        return ((x - thumbW / 2f) / trackAvailableWidth).coerceIn(0f, 1f)
    }

    val cachedPath = remember { androidx.compose.ui.graphics.Path() }
    val keyboardFocused = remember { mutableStateOf(false) }
    var isDragging by remember { mutableStateOf(false) }
    val thumbWidthDp = animateDpAsState(
        targetValue = if (isDragging && animationsEnabled) 4.dp else 5.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "slider_thumb_w"
    )
    val thumbHeightDp = animateDpAsState(
        targetValue = if (isDragging && animationsEnabled) 40.dp else 36.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "slider_thumb_h"
    )

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            // Left and Right move a focused slider one step, so a keyboard can set what a tap or a drag sets
            // (WCAG 2.1.1). The track isn't mirrored for right-to-left, so Right always raises the value.
            .onFocusChanged { keyboardFocused.value = it.isFocused }
            .focusRing(RoundedCornerShape(12.dp)) { keyboardFocused.value }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                val up = when (event.key) {
                    Key.DirectionRight -> true
                    Key.DirectionLeft -> false
                    else -> return@onKeyEvent false
                }
                val span = valueRange.endInclusive - valueRange.start
                val by = if (steps > 0) stepSize else if (span >= 10f) 1f else span / 20f
                val moved = snapValue(((currentValue + (if (up) by else -by) - valueRange.start) / span).coerceIn(0f, 1f))
                if (moved != currentValue) {
                    currentOnValueChange(moved)
                    currentOnValueChangeFinished?.invoke()
                }
                true
            }
            .focusable()
            .semantics(mergeDescendants = true) {
                if (label != null) contentDescription = label
                if (valueDescription != null) stateDescription = valueDescription
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = value,
                    range = valueRange,
                    steps = steps
                )
                setProgress { targetValue: Float ->
                    val snapped = snapValue(((targetValue - valueRange.start) / (valueRange.endInclusive - valueRange.start)).coerceIn(0f, 1f))
                    if (snapped != currentValue) {
                        currentOnValueChange(snapped)
                        currentOnValueChangeFinished?.invoke()
                        true
                    } else false
                }
            }
            // A tap or a sideways drag sets the value. The down event is left unconsumed until the drag passes the
            // horizontal touch slop, so a vertical swipe that starts on the slider still scrolls the page.
            .pointerInput(steps, valueRange) {
                detectTapGestures(onTap = {
                    processChange(fractionAt(it.x))
                    currentOnValueChangeFinished?.invoke()
                })
            }
            .pointerInput(steps, valueRange) {
                detectHorizontalDragGestures(
                    onDragStart = {
                        isDragging = true
                        processChange(fractionAt(it.x))
                    },
                    onHorizontalDrag = { change, dragAmount ->
                        change.consume()
                        if (animationsEnabled) dragPhaseOffset.floatValue += dragAmount * 0.04f
                        processChange(fractionAt(change.position.x))
                    },
                    onDragEnd = {
                        isDragging = false
                        currentOnValueChangeFinished?.invoke()
                    },
                    onDragCancel = {
                        isDragging = false
                        currentOnValueChangeFinished?.invoke()
                    }
                )
            },
        contentAlignment = Alignment.CenterStart
    ) {
        androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxSize()) {
            val trackHeight = 6.dp.toPx()
            val baseAmplitude = 3.5.dp.toPx()
            val waveLength = 32.dp.toPx()
            val transitionLen = 16.dp.toPx()
            val thumbWidth = thumbWidthDp.value.toPx()
            val thumbHeight = thumbHeightDp.value.toPx()
            // Material 3 1.5 Expressive slider gap: keeps active and inactive tracks clear of the vertical thumb bar.
            val thumbTrackGap = 6.dp.toPx()
            val halfThumbAndGap = thumbWidth / 2f + thumbTrackGap

            val thumbX = (fraction * (size.width - thumbWidth) + thumbWidth / 2f).clampSafely(thumbWidth / 2f, size.width - thumbWidth / 2f)
            val centerY = size.height / 2f
            val yDots = centerY + 16.dp.toPx()
            val effectivePhase = phase.value + dragPhaseOffset.floatValue
            val activeEnd = (thumbX - halfThumbAndGap).coerceAtLeast(0f)
            val inactiveStart = (thumbX + halfThumbAndGap).coerceAtMost(size.width)

            // Draw active track
            if (showTrack) {
                if (isSquiggly) {
                    if (activeEnd > 2f) {
                        cachedPath.rewind()
                        cachedPath.moveTo(0f, centerY)
                        var x = 0f
                        val step = 1.5f
                        while (x <= activeEnd) {
                            // Smooth envelope tapering at track start (0) and activeEnd
                            val envLeft = if (x < transitionLen) {
                                val t = (x / transitionLen).coerceIn(0f, 1f)
                                t * t * (3f - 2f * t)
                            } else 1f

                            val distToEnd = activeEnd - x
                            val envRight = if (distToEnd < transitionLen) {
                                val t = (distToEnd / transitionLen).coerceIn(0f, 1f)
                                t * t * (3f - 2f * t)
                            } else 1f

                            val envelope = envLeft * envRight

                            // Silky unidirectional sine wave without breathing distortion
                            val wave = Math.sin(x * (2.0 * Math.PI / waveLength) - effectivePhase).toFloat()
                            val y = centerY + wave * baseAmplitude * envelope

                            cachedPath.lineTo(x, y)
                            x += step
                        }
                        cachedPath.lineTo(activeEnd, centerY)

                        drawPath(
                            path = cachedPath,
                            color = activeColor,
                            style = androidx.compose.ui.graphics.drawscope.Stroke(
                                width = trackHeight,
                                cap = androidx.compose.ui.graphics.StrokeCap.Round
                            )
                        )
                    }
                } else {
                    if (activeEnd > 1f) {
                        drawLine(
                            color = activeColor,
                            start = androidx.compose.ui.geometry.Offset(0f, centerY),
                            end = androidx.compose.ui.geometry.Offset(activeEnd, centerY),
                            strokeWidth = trackHeight,
                            cap = androidx.compose.ui.graphics.StrokeCap.Round
                        )
                    }
                }

                // Draw inactive track (Straight line with M3 1.5 stop indicator dot at end)
                if (inactiveStart < size.width - 1f) {
                    drawLine(
                        color = inactiveColor,
                        start = androidx.compose.ui.geometry.Offset(inactiveStart, centerY),
                        end = androidx.compose.ui.geometry.Offset(size.width, centerY),
                        strokeWidth = trackHeight,
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                    if (size.width - inactiveStart > 10.dp.toPx()) {
                        drawCircle(
                            color = activeColor,
                            radius = 2.dp.toPx(),
                            center = androidx.compose.ui.geometry.Offset(size.width - 2.dp.toPx(), centerY)
                        )
                    }
                }
            }

            // Draw tick marks (dots underneath track aligned with steps)
            if (steps > 0) {
                val tickRadius = 2.5.dp.toPx()
                val segments = steps + 1
                val availableWidth = size.width - thumbWidth
                val startX = thumbWidth / 2f
                
                for (i in 0..segments) {
                    val cx = startX + i * (availableWidth / segments)
                    drawCircle(
                        color = if (cx <= thumbX + 1f) activeColor.copy(alpha = 0.55f) else inactiveColor.copy(alpha = 0.8f),
                        radius = tickRadius,
                        center = androidx.compose.ui.geometry.Offset(cx, yDots)
                    )
                }
            }

            // Draw thumb (vertical pill)
            drawRoundRect(
                color = thumbColor,
                topLeft = androidx.compose.ui.geometry.Offset(thumbX - thumbWidth / 2f, centerY - thumbHeight / 2f),
                size = androidx.compose.ui.geometry.Size(thumbWidth, thumbHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(thumbWidth / 2f)
            )
        }
    }
}

/** The app's one haptic for a click with no view to hand; the vibrator plays it as a touch vibration. */
fun performClickHaptic(context: android.content.Context) {
    com.pixel.intelligentsearch.core.haptics.TactileSonicEngine.get(context).click()
}

/**
 * Auto-size for one-line text with a fixed space: a selector pill, a tab, a title bar. At large text sizes on narrow
 * screens such text would clip or split mid-word; this shrinks it just enough to stay on one line, never below 60%
 * of its size. Where it already fits it keeps its size, so nothing changes there.
 */
fun oneLineAutoSize(style: androidx.compose.ui.text.TextStyle, shrinkBy: Float = ONE_LINE_SHRINK): androidx.compose.foundation.text.TextAutoSize {
    // Steps run up from the minimum, so the minimum sits a whole number of steps below the normal size; otherwise
    // the largest size reachable would fall just short of it and fitting text would render a little small.
    return androidx.compose.foundation.text.TextAutoSize.StepBased(
        minFontSize = oneLineMinFontSize(style, shrinkBy),
        maxFontSize = style.fontSize,
        stepSize = ONE_LINE_AUTO_SIZE_STEP.sp
    )
}

private const val ONE_LINE_AUTO_SIZE_STEP = 0.25f

/** How far one-line text shrinks at most: by this share of its size. */
private const val ONE_LINE_SHRINK = 0.4f

/**
 * For a single word in one of four pills across the page ("Material", "Accented"): at the largest text on the
 * narrowest phone the usual limit left it split ("Mate-"), so it may shrink further and stay whole.
 */
internal const val ONE_WORD_PILL_SHRINK = 0.6f

/**
 * A selector's label (a profile chip, a design pill): one line, shrinking to fit ([oneLineAutoSize]). Where even its
 * smallest size overflows the line, as at the largest text in a narrow chip, it wraps between its words instead
 * ([com.pixel.intelligentsearch.core.ui.WholeWordText]) rather than be cut off or spill over the chip's outline. Where
 * even a single word can't fit whole (five profile chips on the narrowest phone at the largest text), it shows
 * [shortText] instead ("1" for "Profile 1"), still read out as [text].
 */
@Composable
internal fun OneLineLabel(
    text: String,
    style: androidx.compose.ui.text.TextStyle,
    fontWeight: FontWeight,
    modifier: Modifier = Modifier,
    shortText: String? = null,
    /** Show [shortText] as soon as the label needs a second line, for a chip too short to hold two. */
    shortWhenWrapped: Boolean = false
) {
    var wraps by remember(text, style) { mutableStateOf(false) }
    var short by remember(text, style) { mutableStateOf(false) }
    val wrapped = style.copy(fontWeight = fontWeight, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
    if (short && shortText != null) {
        Text(
            shortText,
            style = wrapped,
            maxLines = 1,
            modifier = modifier.semantics { contentDescription = text }
        )
    } else if (wraps) {
        com.pixel.intelligentsearch.core.ui.WholeWordText(
            text,
            style = wrapped,
            modifier = modifier,
            onTextLayout = { if (shortText != null && com.pixel.intelligentsearch.core.ui.splitsAWord(text, it)) short = true }
        )
    } else {
        Text(
            text,
            style = style,
            fontWeight = fontWeight,
            maxLines = 1,
            autoSize = oneLineAutoSize(style),
            onTextLayout = {
                if (it.hasVisualOverflow) {
                    wraps = true
                    if (shortWhenWrapped && shortText != null) short = true
                }
            },
            modifier = modifier
        )
    }
}

/** The smallest size [oneLineAutoSize] shrinks [style]'s text to. */
fun oneLineMinFontSize(style: androidx.compose.ui.text.TextStyle, shrinkBy: Float = ONE_LINE_SHRINK): androidx.compose.ui.unit.TextUnit {
    val step = ONE_LINE_AUTO_SIZE_STEP
    val max = style.fontSize.value
    return (max - kotlin.math.floor(max * shrinkBy / step) * step).sp
}

/**
 * A title and what trails it (a value, a reset button): side by side, the trailing part at the end, when both fit
 * at their full size; otherwise the trailing part on its own line under the title. Unlike a flow row, the trailing
 * part is always measured against the whole row, never squeezed into what's left beside the title.
 */
@Composable
internal fun TitleWithTrailing(content: @Composable () -> Unit) {
    androidx.compose.ui.layout.Layout(content = content, modifier = Modifier.fillMaxWidth()) { measurables, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        // Measured once, at the row's full width: never squeezed into the space beside the title.
        val trailing = measurables.getOrNull(1)?.measure(loose)
        val trailingWidth = trailing?.width ?: 0
        val gap = 8.dp.roundToPx()
        val sideBySide = trailing == null || measurables[0].maxIntrinsicWidth(loose.maxHeight) + gap + trailingWidth <= constraints.maxWidth
        val title = measurables[0].measure(
            if (sideBySide && trailing != null) loose.copy(maxWidth = (constraints.maxWidth - gap - trailingWidth).coerceAtLeast(0)) else loose
        )
        val width = constraints.maxWidth
        if (sideBySide) {
            val height = maxOf(title.height, trailing?.height ?: 0)
            layout(width, height) {
                title.placeRelative(0, (height - title.height) / 2)
                trailing?.placeRelative(width - trailingWidth, (height - trailing.height) / 2)
            }
        } else {
            // The trailing part on its own line.
            layout(width, title.height + trailing.height) {
                title.placeRelative(0, 0)
                trailing.placeRelative(0, title.height)
            }
        }
    }
}
