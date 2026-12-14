package com.pixel.intelligentsearch.feature.settings

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.WholeWordText
import com.pixel.intelligentsearch.core.ui.symbols.Symbols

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
    titleContent: (@Composable () -> Unit)? = null,
    actions: @Composable RowScope.() -> Unit = {}
) {
    val themeMode = com.pixel.intelligentsearch.core.theme.LocalThemeMode.current
    TopAppBar(
        colors = settingsTopBarColors(),
        title = {
            if (titleContent != null) {
                titleContent()
            } else if (title != null) {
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
        actions = {
            actions()
            if (themeMode.isFestive) {
                com.pixel.intelligentsearch.core.ui.FestiveChristmasTree(
                    size = if (themeMode.isFullChristmas) 34.dp else 32.dp,
                    ornate = themeMode.isFullChristmas,
                    onTap = {},
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
        }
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
    style: TextStyle = MaterialTheme.typography.headlineSmall,
    fontWeight: FontWeight = FontWeight.Bold,
    onFitsInBar: ((Boolean) -> Unit)? = null
) {
    if (onFitsInBar != null) {
        // A bar crowded with buttons can leave less room than the title needs even at its smallest size; one line
        // would then cut it to its first word. It's left out of the bar, and the page shows it under the bar
        // ([SettingsPageTitleBelowBar]).
        BoxWithConstraints {
            val measurer = rememberTextMeasurer()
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
    style: TextStyle = MaterialTheme.typography.headlineSmall,
    fontWeight: FontWeight = FontWeight.Bold
) {
    WholeWordText(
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

/**
 * The title above a group of settings, in the one style every settings page uses: primary-coloured, bold
 * titleMedium text in Title Case, inset 20dp so it starts on the same line as the row icons in the [SettingsCard]
 * below it (the page's 16dp plus the card's 4dp side inset puts the card edge 4dp in; rows start 16dp inside it). It
 * is a heading, so TalkBack can jump from section to section. Titles inside a card are the card's own and don't use
 * this.
 */
@Composable
fun SettingsSectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        modifier = modifier
            .padding(start = 20.dp, top = 8.dp, bottom = 4.dp)
            .semantics { heading() }
    )
}
