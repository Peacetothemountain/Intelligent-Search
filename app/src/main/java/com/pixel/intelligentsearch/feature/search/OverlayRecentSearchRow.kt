package com.pixel.intelligentsearch.feature.search

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.data.WebSuggestion
import com.pixel.intelligentsearch.core.haptics.rememberTactileSonicEngine

/** One recent search: tap to search again, swipe to remove, or fill it into the search bar. */
@Composable
internal fun LazyItemScope.OverlayRecentSearchRow(s: OverlayScope, recentQuery: String) {
    val viewModel = s.viewModel
    val launchWebSearch = s.launchWebSearch
    var hasStartedTyping by s.ui::hasStartedTyping
    var textFieldValue by s.ui::textFieldValue
    val sensoryEngine = rememberTactileSonicEngine()
    val view = androidx.compose.ui.platform.LocalView.current
    val swipe = rememberSwipeToDismiss(sensoryEngine, view, threshold = 104.dp, fadeDistance = 440.dp, maxDragFade = 0.7f) {
        s.ui.takeRowAway { viewModel.removeSearchHistory(recentQuery) }
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .swipeOffset(swipe)
            .swipeToDismiss(swipe, recentQuery)
    ) {
        val itemKey = ResultListKeys.recent(recentQuery)
        val isHighlighted = remember(s.ui, itemKey) { derivedStateOf { s.ui.highlightedKey == itemKey } }
        ResultMenuBox(s, ResultMenuTarget.History(recentQuery)) { openMenu ->
            // Drawn with the same pill as past searches in web suggestions so items never change style as you type.
            OverlayWebSuggestionRow(
                suggestion = WebSuggestion(recentQuery),
                typed = "",
                isRecent = true,
                showThumbnail = false,
                onLongClick = openMenu,
                highlighted = { isHighlighted.value },
                onSearch = { launchWebSearch(recentQuery) },
                onRemove = { s.ui.takeRowAway { viewModel.removeSearchHistory(recentQuery) } },
                onFill = {
                    hasStartedTyping = true
                    textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                        text = recentQuery,
                        selection = androidx.compose.ui.text.TextRange(recentQuery.length)
                    )
                    viewModel.onQueryChanged(recentQuery)
                }
            )
        }
    }
}
