package com.pixel.intelligentsearch.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp

/**
 * Draws [text] while reserving the tallest line-wrapped height among [candidates] at the exact laid-out width,
 * so switching choices (provider, model, reasoning, speed) never changes a settings card's height or disturbs
 * [MaterialMorphAnimation] below it. Measures via [rememberTextMeasurer] instead of stacking invisible [Text]
 * nodes so TalkBack and layout audits see only the visible text.
 */
@Composable
internal fun StableSubtitleText(
    text: String,
    candidates: List<String>?,
    style: TextStyle,
    color: Color,
    modifier: Modifier = Modifier
) {
    if (candidates.isNullOrEmpty()) {
        Text(text = text, style = style, color = color, modifier = modifier)
        return
    }
    val measurer = rememberTextMeasurer()
    Layout(
        modifier = modifier,
        content = {
            Text(text = text, style = style, color = color)
        }
    ) { measurables, constraints ->
        val placeable = measurables[0].measure(constraints)
        val measureConstraints = Constraints(maxWidth = constraints.maxWidth)
        var reservedHeight = placeable.height
        for (candidate in candidates) {
            val h = measurer.measure(
                text = candidate,
                style = style,
                constraints = measureConstraints
            ).size.height
            if (h > reservedHeight) reservedHeight = h
        }
        val height = reservedHeight.coerceIn(constraints.minHeight, constraints.maxHeight)
        layout(placeable.width, height) {
            placeable.placeRelative(0, 0)
        }
    }
}

/** A settings row's leading icon, title and optional subtitle, laid out as every row lays them out. */
@Composable
private fun SettingsRowLabel(
    title: String,
    subtitle: String?,
    icon: ImageVector,
    modifier: Modifier,
    subtitleCandidates: List<String>? = null
) {
    // One stop for TalkBack: the label reads as a whole, decorative icon aside.
    val subtitleStyle = MaterialTheme.typography.bodyMedium.copy(
        fontFamily = com.pixel.intelligentsearch.core.theme.GoogleSansFlex
    )
    Row(modifier = modifier.semantics(mergeDescendants = true) {}, verticalAlignment = Alignment.CenterVertically) {
        Icon(imageVector = icon, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(24.dp))
        Spacer(modifier = Modifier.width(16.dp))
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(text = title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Medium, color = MaterialTheme.colorScheme.onSurface)
            if (subtitle != null) {
                StableSubtitleText(
                    text = subtitle,
                    candidates = subtitleCandidates,
                    style = subtitleStyle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/**
 * A setting chosen from a few [options] on the app's one selector ([ShellSelector]): the row's icon, [title] and
 * [subtitle], then the choices under it, each named by [label] on one line that shrinks to fit at large text sizes,
 * after its [leading] mark when there is one (a provider's logo, told whether its option is selected).
 */
@Composable
internal fun <T> SettingsSelectorRow(
    title: String,
    subtitle: String?,
    icon: ImageVector,
    options: List<T>,
    selected: T,
    onSelect: (T) -> Unit,
    label: (T) -> String,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    selectorModifier: Modifier = Modifier,
    leading: (@Composable @androidx.compose.ui.UiComposable (option: T, isSelected: Boolean) -> Unit)? = null,
    indicatorColor: (T) -> Color = ShellSelectorDefaults.NoOverride,
    enabled: Boolean = true,
    subtitleCandidates: List<String>? = null
) {
    val inSegmented = LocalInSegmentedCard.current
    Column(modifier = modifier) {
        SettingsRowLabel(
            title = title,
            subtitle = subtitle,
            icon = icon,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 14.dp, bottom = 8.dp),
            subtitleCandidates = subtitleCandidates
        )
        ShellSelector(
            options = options,
            selected = selected,
            onSelect = onSelect,
            modifier = selectorModifier.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
            itemHeight = 48.dp,
            indicatorShape = RoundedCornerShape(24.dp),
            indicatorColor = indicatorColor,
            enabled = enabled
        ) { option, isSelected ->
            Row(
                modifier = Modifier.padding(horizontal = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                if (leading != null) {
                    leading(option, isSelected)
                    Spacer(modifier = Modifier.width(8.dp))
                }
                Text(
                    text = label(option),
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium,
                    maxLines = 1,
                    autoSize = oneLineAutoSize(MaterialTheme.typography.labelLarge)
                )
            }
        }
        if (showDivider && !inSegmented) SettingsRowDivider()
    }
}

/**
 * A row that only tells (how something works, what is sent where): laid out like the other rows, with no chevron and
 * nothing to tap.
 */
@Composable
internal fun SettingsInfoRow(
    title: String,
    subtitle: String,
    icon: ImageVector,
    showDivider: Boolean,
    modifier: Modifier = Modifier,
    subtitleCandidates: List<String>? = null
) {
    val inSegmented = LocalInSegmentedCard.current
    Column(modifier = modifier) {
        SettingsRowLabel(
            title = title,
            subtitle = subtitle,
            icon = icon,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
            subtitleCandidates = subtitleCandidates
        )
        if (showDivider && !inSegmented) SettingsRowDivider()
    }
}
