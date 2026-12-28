package com.pixel.intelligentsearch.feature.settings

import android.graphics.drawable.Drawable
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenuGroup
import androidx.compose.material3.DropdownMenuPopup
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.SelectableDropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.isDark
import com.pixel.intelligentsearch.core.ui.ClickDebouncer
import com.pixel.intelligentsearch.core.ui.MenuStyle
import com.pixel.intelligentsearch.core.ui.expressive.GoogleMessagesSwitch
import com.pixel.intelligentsearch.core.ui.expressive.expressivePress
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.rememberBlurredPopupProperties
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import kotlinx.coroutines.delay

/** Setting title currently highlighted after jumping from Search-in-Settings, or null. */
internal val LocalHighlightedSetting = compositionLocalOf<String?> { null }

/** One-shot request to expand a matching [SettingsDropdownRow] right after landing on its page. */
internal data class AutoOpenSettingRequest(val title: String, val consume: () -> Unit)

internal val LocalAutoOpenSetting = compositionLocalOf<AutoOpenSettingRequest?> { null }

/** Scrolls a row into view and briefly pulses its background when it matches [LocalHighlightedSetting]. */
@Composable
internal fun Modifier.settingHighlightPulse(title: String): Modifier {
    val highlighted = LocalHighlightedSetting.current
    if (highlighted == null || !highlighted.equals(title, ignoreCase = true)) return this
    val pulseColor = MaterialTheme.colorScheme.primaryContainer
    val animationsOn by rememberAnimationsEnabled()
    val alpha = remember(highlighted) { Animatable(if (animationsOn) 0f else 0.5f) }
    LaunchedEffect(highlighted, animationsOn) {
        if (animationsOn) {
            alpha.snapTo(0f)
            alpha.animateTo(0.6f, tween(durationMillis = 240, easing = FastOutSlowInEasing))
            delay(700L)
            alpha.animateTo(0f, tween(durationMillis = 480, easing = FastOutSlowInEasing))
        } else {
            alpha.snapTo(0.5f)
            delay(1200L)
            alpha.snapTo(0f)
        }
    }
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(highlighted) {
        // The page it is on has only just been composed: a frame later the row has its place.
        withFrameNanos { }
        bringIntoView.bringIntoView()
    }
    val segmentShape = LocalSettingsSegmentShape.current ?: RoundedCornerShape(20.dp)
    return this
        .bringIntoViewRequester(bringIntoView)
        .clip(segmentShape)
        .drawBehind {
            val a = alpha.value
            if (a > 0f) drawRect(pulseColor.copy(alpha = a))
        }
}

/** The color of a group of settings pages on the main page, its light and dark tones swapping places with the theme. */
internal enum class SettingsTone(val light: Color, val dark: Color) {
    LOOK(Color(0xFFE9DDFF), Color(0xFF4F378A)),
    SEARCH(Color(0xFFD3E3FD), Color(0xFF0842A0)),
    HOME(Color(0xFFC4EED0), Color(0xFF0F5223)),
    PHONE(Color(0xFFFFDCC2), Color(0xFF6D3900))
}

/** A row's icon on a disc in its group's [tone]. */
@Immutable
internal data class TonedIcon(val image: ImageVector, val tone: SettingsTone)

/** Inline top banner shown on a search-source config page while that source is switched off. */
@Composable
internal fun PausedSourceBanner(
    sourceName: String,
    isChecked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    AnimatedVisibility(visible = !isChecked, modifier = modifier) {
        SettingsCard(
            modifier = Modifier.testTag("paused_source_banner_$sourceName"),
            lit = false
        ) {
            SettingsRowToggle(
                title = "$sourceName search is off",
                // One line for every source: "$sourceName" is singular ("Contact", "File") and read wrong after "Show".
                subtitle = "Its results stay out of search until you turn it on. You can still change settings here.",
                icon = Symbols.Outlined.Info,
                isChecked = false,
                onCheckedChange = onCheckedChange,
                showDivider = false
            )
        }
    }
}

@Composable
private fun SettingsLeadingIcon(icon: Any, alpha: Float = 1f) {
    val iconBitmap = remember(icon) {
        if (icon is Drawable) runCatching { icon.toBitmap().asImageBitmap() }.getOrNull() else null
    }
    when (icon) {
        is TonedIcon -> {
            val dark = MaterialTheme.colorScheme.isDark
            Box(
                Modifier.size(40.dp).background(if (dark) icon.tone.dark else icon.tone.light, CircleShape),
                contentAlignment = Alignment.Center
            ) {
                Icon(icon.image, contentDescription = null, tint = if (dark) icon.tone.light else icon.tone.dark, modifier = Modifier.size(22.dp))
            }
        }
        is ImageVector -> Icon(
            imageVector = icon,
            contentDescription = null, // decorative: the title is right beside it
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = alpha),
            modifier = Modifier.size(24.dp)
        )
        is Drawable -> {
            if (iconBitmap != null) {
                Image(
                    bitmap = iconBitmap,
                    contentDescription = null, // decorative: the title is right beside it
                    modifier = Modifier.size(24.dp).then(if (alpha < 1f) Modifier.alpha(alpha) else Modifier)
                )
            }
        }
        is ImageBitmap -> Image(
            bitmap = icon,
            contentDescription = null, // decorative: the title is right beside it
            modifier = Modifier.size(24.dp).then(if (alpha < 1f) Modifier.alpha(alpha) else Modifier)
        )
    }
}

@Composable
fun SettingsRow(
    title: String,
    subtitle: String,
    icon: Any?,
    onClick: () -> Unit,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    onLongClick: (() -> Unit)? = null,
    showChevron: Boolean = true,
    trailingIcon: ImageVector? = null,
    trailingIconTint: Color = Color.Unspecified,
    trailingIconDescription: String? = null,
    trailingIconTurn: () -> Float = { 0f }
) {
    val inSegmented = LocalInSegmentedCard.current
    val segmentShape = LocalSettingsSegmentShape.current
    Column(modifier = modifier) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .settingHighlightPulse(title)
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
                SettingsLeadingIcon(icon)
                Spacer(modifier = Modifier.width(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = GoogleSansFlex,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                // The same 2dp title-to-subtitle step as the switch and app rows, so mixed cards keep one rhythm.
                if (subtitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = GoogleSansFlex,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            val effectiveTrailing = trailingIcon ?: if (showChevron) Symbols.AutoMirrored.Outlined.KeyboardArrowRight else null
            if (effectiveTrailing != null) {
                Spacer(modifier = Modifier.width(8.dp))
                Icon(
                    imageVector = effectiveTrailing,
                    contentDescription = trailingIconDescription,
                    tint = if (trailingIconTint != Color.Unspecified) {
                        trailingIconTint
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (trailingIcon != null) 0.8f else 0.5f)
                    },
                    modifier = Modifier.size(20.dp).graphicsLayer { rotationZ = trailingIconTurn() }
                )
            }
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
    val autoOpen = LocalAutoOpenSetting.current
    val latestOptions by rememberUpdatedState(options)
    LaunchedEffect(autoOpen, title) {
        if (autoOpen != null && autoOpen.title.equals(title, ignoreCase = true)) {
            if (!com.pixel.intelligentsearch.core.util.isRobolectricTest) {
                delay(280L)
            }
            menuOptions = latestOptions
            expanded = true
            autoOpen.consume()
        }
    }

    val inSegmented = LocalInSegmentedCard.current
    val segmentShape = LocalSettingsSegmentShape.current
    val dropdownContext = LocalContext.current
    val dropdownView = LocalView.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .settingHighlightPulse(title)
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
                    fontFamily = GoogleSansFlex,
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
                                fontFamily = GoogleSansFlex,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    } else {
                        Spacer(modifier = Modifier.height(2.dp))
                        StableSubtitleText(
                            text = subtitle,
                            candidates = subtitleCandidates,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                fontFamily = GoogleSansFlex
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            Icon(
                imageVector = Symbols.Outlined.ArrowDropDown,
                contentDescription = null, // the row's DropdownList role already says it opens a menu
                // A step quieter than the title, like the chevrons on navigation rows beside it.
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.8f)
            )

            DropdownMenuPopup(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                modifier = Modifier.verticalScroll(rememberScrollState()),
                properties = rememberBlurredPopupProperties()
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
                                PixelHapticEngine.playButtonTap(dropdownContext, dropdownView)
                                onOptionSelected(option)
                                expanded = false
                            },
                            text = {
                                Text(
                                    option,
                                    fontFamily = GoogleSansFlex,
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

@OptIn(ExperimentalFoundationApi::class)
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
    val context = LocalContext.current
    val view = LocalView.current
    val sensoryEngine = remember(context) { TactileSonicEngine.get(context) }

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

    val interactionSource = remember { MutableInteractionSource() }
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
                .settingHighlightPulse(title)
                // Material 3 1.5 expressive press: the tile's shape morphs on the fast spatial spring instead of shrinking.
                .expressivePress(interactionSource, segmentShape, enabled = enabled)
                .then(
                    Modifier.clickable(
                        interactionSource = interactionSource,
                        indication = remember { ripple(bounded = true) },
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
                SettingsLeadingIcon(icon, alpha = contentAlpha)
                Spacer(modifier = Modifier.width(16.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = GoogleSansFlex,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = contentAlpha)
                )
                if (subtitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    StableSubtitleText(
                        text = subtitle,
                        candidates = subtitleCandidates,
                        style = MaterialTheme.typography.bodyMedium.copy(
                            fontFamily = GoogleSansFlex
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = if (enabled) 1f else 0.72f)
                    )
                }
            }
            if (!isPlainToggle) {
                Spacer(modifier = Modifier.width(12.dp))
                Box(
                    modifier = Modifier
                        .width(1.dp)
                        .height(24.dp)
                        .background(MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f))
                        .testTag("settings_row_toggle_divider")
                )
                Spacer(modifier = Modifier.width(12.dp))
            } else {
                Spacer(modifier = Modifier.width(16.dp))
            }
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
                GoogleMessagesSwitch(
                    checked = isChecked,
                    onCheckedChange = { next -> applyToggle(next) },
                    label = title,
                    enabled = enabled,
                    playHaptic = false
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
 * An app in a list of apps (the quick app panel's picker): drawn as Manage Hidden Apps draws its rows ([SettingsRowToggle]:
 * the app's icon, its name and a line under it, the same press and hairline), with no switch, since tapping the row is
 * the action. [selected] tints it while it is picked in multi-select.
 */
@OptIn(ExperimentalFoundationApi::class)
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
    val interactionSource = remember { MutableInteractionSource() }
    val appRowContext = LocalContext.current
    val appRowView = LocalView.current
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
                    indication = remember { ripple(bounded = true) },
                    role = Role.Button,
                    hapticFeedbackEnabled = false,
                    onLongClick = onLongClick?.let { longAction ->
                        {
                            PixelHapticEngine.playButtonTap(appRowContext, appRowView)
                            longAction()
                        }
                    },
                    onClick = {
                        PixelHapticEngine.playButtonTap(appRowContext, appRowView)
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
                is ImageBitmap -> Image(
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
                    fontFamily = GoogleSansFlex,
                    fontWeight = FontWeight.Medium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (subtitle.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        fontFamily = GoogleSansFlex,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            // Selection shows as a check too, not by the tint alone, which some people can't tell apart.
            AnimatedVisibility(
                visible = selected,
                enter = scaleIn(initialScale = 0.6f) + fadeIn(),
                exit = scaleOut(targetScale = 0.6f) + fadeOut()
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

/** One hairline shared by every row inside a [SettingsCard], so mixed cards never show two divider weights. */
@Composable
internal fun SettingsRowDivider(start: Dp = 56.dp) {
    HorizontalDivider(
        modifier = Modifier.padding(start = start, end = 16.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
    )
}
