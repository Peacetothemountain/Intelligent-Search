package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import com.pixel.intelligentsearch.core.theme.isDark
import com.pixel.intelligentsearch.feature.tabs.ui.Symbols

/** Whether a scheme is the dark one. */
internal val ColorScheme.dark: Boolean get() = isDark

/** The check badge on the look that is on. */
@Composable
internal fun CheckBadge(size: Dp, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    Box(modifier.size(size).background(scheme.primary, CircleShape), contentAlignment = Alignment.Center) {
        Icon(Symbols.Check, null, tint = scheme.onPrimary, modifier = Modifier.size(size * 0.68f))
    }
}
