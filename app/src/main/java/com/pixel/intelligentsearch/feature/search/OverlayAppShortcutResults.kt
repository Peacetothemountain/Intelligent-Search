package com.pixel.intelligentsearch.feature.search

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.data.AppShortcutItem
import com.pixel.intelligentsearch.core.data.AppShortcutProvider
import com.pixel.intelligentsearch.core.data.ProfileType
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.AppIconImage
import com.pixel.intelligentsearch.core.ui.rememberAppIcon
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.settings.expressiveRowClickable

/**
 * Renders searchable in-app shortcuts ([AppShortcutItem]) in a Material 3 Expressive segmented
 * card group, launching through [OverlayScope.openApp] so shortcuts zoom out of their icon.
 *
 * Engineered by NG Designs.
 */
internal fun LazyListScope.appShortcutResultItems(
    s: OverlayScope,
    shortcuts: List<AppShortcutItem>,
    iconPack: String?,
    highlight: @Composable @androidx.compose.ui.UiComposable (AppShortcutItem, Shape) -> Modifier
) {
    if (shortcuts.isEmpty()) return
    val distinct = if (shortcuts.size <= 1) shortcuts else shortcuts.distinctBy(ResultListKeys::appShortcut)
    val count = distinct.size
    resultRow(key = "app_shortcuts_header", contentType = "section_label") {
        OverlaySectionLabel("App Shortcuts")
    }
    distinct.forEachIndexed { index, shortcut ->
        val itemKey = ResultListKeys.appShortcut(shortcut)
        resultRow(key = itemKey, contentType = "app_shortcut") {
            val shape = segmentedCardShape(index, count)
            AppShortcutResultRow(
                s = s,
                shortcut = shortcut,
                iconPack = iconPack,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .padding(top = if (index == 0) 2.dp else 1.dp, bottom = if (index == count - 1) 6.dp else 1.dp)
                    .background(MaterialTheme.colorScheme.raisedContainer, shape)
                    .clip(shape)
                    .then(highlight(shortcut, shape))
            )
        }
    }
}

@Composable
private fun AppShortcutResultRow(
    s: OverlayScope,
    shortcut: AppShortcutItem,
    iconPack: String?,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val scheme = MaterialTheme.colorScheme
    val otherProfile = shortcut.profileType != ProfileType.PERSONAL
    val iconKey = ResultListKeys.appShortcut(shortcut)
    val appIcon = rememberAppIcon(
        packageName = shortcut.packageName,
        iconPack = iconPack,
        otherProfile = otherProfile,
        userHandle = shortcut.userHandle
    )
    val subtitle = when (shortcut.profileType) {
        ProfileType.WORK -> "${shortcut.appLabel} · Work"
        ProfileType.CLONE -> "${shortcut.appLabel} · Clone"
        else -> shortcut.appLabel
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .expressiveRowClickable {
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                launchAppShortcut(context, s, shortcut, LaunchSource.tap(iconKey))
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        val hasIcon = appIcon.themed != null || appIcon.fallback != null
        Box(modifier = Modifier.size(40.dp)) {
            AppIconImage(
                appIcon,
                Modifier
                    .size(40.dp)
                    .launchIcon(s.launchIcons, iconKey)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(scheme.surfaceContainerHighest, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Symbols.Filled.Bolt,
                        contentDescription = null,
                        tint = scheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            if (hasIcon) {
                // Small shortcut badge so users tell a deep shortcut apart from a plain app row.
                // Place at top-end for Work/Clone icons whose system profile badge sits at bottom-end.
                Box(
                    modifier = Modifier
                        .align(if (otherProfile) Alignment.TopEnd else Alignment.BottomEnd)
                        .size(17.dp)
                        .background(scheme.primaryContainer, CircleShape)
                        .border(1.5.dp, scheme.raisedContainer, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Symbols.Filled.Bolt,
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(10.dp)
                    )
                }
            }
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = shortcut.displayLabel,
                color = scheme.onSurface,
                fontSize = 16.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = GoogleSansFlex,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = subtitle,
                color = scheme.onSurfaceVariant,
                fontSize = 12.sp,
                fontFamily = GoogleSansFlex,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = Symbols.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }
}

/** Launches [shortcut] through [OverlayScope.openApp] so it plays the standard app-opening animation. */
internal fun launchAppShortcut(
    context: android.content.Context,
    s: OverlayScope,
    shortcut: AppShortcutItem,
    source: LaunchSource
) {
    s.openApp(shortcut.packageName, shortcut.userHandle, null, source) { launch ->
        AppShortcutProvider.launchShortcut(
            context = context,
            shortcut = shortcut,
            sourceBounds = launch.sourceBounds,
            options = launch.options
        )
    }
}
