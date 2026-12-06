package com.pixel.intelligentsearch.feature.tabs.gallery

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** The look of the week's label, at the top start of its card's window (after the check badge when it is on). */
@Composable
internal fun HeroEyebrow(on: Boolean, maxWidth: Dp) {
    val scheme = MaterialTheme.colorScheme
    Text(
        "Look of the Week",
        style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = scheme.onTertiaryContainer,
        modifier = Modifier
            .padding(start = if (on) 46.dp else 12.dp, top = 12.dp)
            .widthIn(max = maxWidth)
            .background(scheme.tertiaryContainer, RoundedCornerShape(16.dp))
            .heightIn(min = 32.dp)
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clearAndSetSemantics { }
    )
}

@Composable
internal fun Footer() {
    Text(
        "Tap a Swatch Card to try out a New Look.", style = MaterialTheme.typography.bodyMedium.copy(lineBreak = androidx.compose.ui.text.style.LineBreak.Paragraph), color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 6.dp)
    )
}

internal suspend fun scrollToTop(state: LazyListState) {
    if (state.firstVisibleItemIndex > 6) state.scrollToItem(6)
    state.animateScrollToItem(0)
}

