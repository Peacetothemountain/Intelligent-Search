package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.feature.settings.IconButton
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.ui.uniqueItems
import com.pixel.intelligentsearch.core.search.ResultKeys
import com.pixel.intelligentsearch.feature.widget.getLensSearchIntent
import com.pixel.intelligentsearch.feature.widget.getVoiceActionIntent
import com.pixel.intelligentsearch.feature.widget.getVoiceSearchIntent
import com.pixel.intelligentsearch.core.ui.ClickDebouncer
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.expressiveRowClickable
import com.pixel.intelligentsearch.core.haptics.rememberTactileSonicEngine
import android.content.Intent
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.icons.Icons
import com.pixel.intelligentsearch.core.ui.icons.filled.*
import com.pixel.intelligentsearch.core.ui.icons.automirrored.filled.*
import com.pixel.intelligentsearch.core.ui.icons.rounded.*
import com.pixel.intelligentsearch.core.ui.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.R
import com.pixel.intelligentsearch.core.data.*
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.MathResultOneBox
import com.pixel.intelligentsearch.core.ui.ConversionOneBox
import com.pixel.intelligentsearch.core.ui.DictionaryOneBox
import com.pixel.intelligentsearch.core.ui.UrlNavigationOneBox
import com.pixel.intelligentsearch.core.ui.TimeWeatherOneBox

/**
 * The result sections in display order: heaviest user weight first (apps, web, contacts, files on a tie), with
 * Android Settings pages placed among them without moving the others. Pages come after the apps, the web and the
 * contacts, since a name or a search shares words with some setting ("tim", "pat") far more often than it means
 * one; when the query names a page outright ([settingsStrongMatch]: "battery", "wifi settings") they come straight
 * after the apps. Either way a settings page never sits above an app, whatever the weights.
 */
internal fun resultSectionOrder(
    appWeight: Int,
    webWeight: Int,
    contactWeight: Int,
    fileWeight: Int,
    settingsStrongMatch: Boolean = false
): List<String> {
    val sections = listOf(
        "apps" to appWeight,
        "web" to webWeight,
        "contacts" to contactWeight,
        "files" to fileWeight
    ).sortedByDescending { it.second }.map { it.first }
    val after = if (settingsStrongMatch) listOf("apps") else listOf("apps", "web", "contacts")
    return sections.toMutableList().apply { add(after.maxOf { sections.indexOf(it) } + 1, "android_settings") }
}

/** The icon on a suggested action, by its [DirectAction.iconType]; a type with no icon of its own falls back to the clipboard. */
internal fun directActionIcon(type: String): androidx.compose.ui.graphics.vector.ImageVector = when (type) {
    "link" -> Icons.Default.Link
    "phone" -> Icons.Default.Call
    "search" -> Icons.Default.Search
    "calendar" -> Icons.Default.Event
    "message" -> Icons.AutoMirrored.Filled.Message
    "timer" -> Icons.Default.Timer
    "alarm" -> Icons.Default.Alarm
    "navigation" -> Icons.Default.Directions
    "media" -> Icons.Default.PlayArrow
    "private_space" -> Icons.Default.Lock
    ClipboardLens.ICON_TYPE -> Icons.Default.ImageSearch
    else -> Icons.Default.ContentPaste
}

/** The overlay's results list: suggested actions, At a Glance, best match, recents, shortcuts, one-boxes, and the app, Android Settings, web, people, file and notification sections. */
@Composable
internal fun OverlaySearchResults(s: OverlayScope) {
    // The rows glide to close up for a moment after the user takes one away, and otherwise move at once.
    val ui = s.ui
    val rowsTakenAway = ui.rowsTakenAway
    DisposableEffect(ui) {
        ui.resultsShown = true
        onDispose {
            ui.resultsShown = false
            ui.removeTakenRows()
        }
    }
    LaunchedEffect(rowsTakenAway) {
        if (rowsTakenAway > 0) {
            // A row taken away goes once the list has laid its rows out with their closing-up motion (and goes all
            // the same if this is cut short), so it fades out as the others glide from where they were. A list that
            // last laid its rows out without that motion doesn't know where they were: rows that should glide land
            // at once, and rows that should stay jump and settle back.
            try {
                withFrameNanos { }
                val list = s.listState
                list.requestScrollToItem(list.firstVisibleItemIndex, list.firstVisibleItemScrollOffset)
                withFrameNanos { }
            } finally {
                ui.removeTakenRows()
            }
            kotlinx.coroutines.delay(ROWS_CLOSE_UP_MILLIS)
            ui.rowsClosedUp()
        }
    }
    CompositionLocalProvider(LocalResultRowsClosingUp provides s.ui.rowsClosingUp) { ResultRows(s) }
}

@Composable
private fun ResultRows(s: OverlayScope) {
    val onOpenSettings = s.onOpenSettings
    val viewModel = s.viewModel
    // Reads the AI-body-stripped slice so 30fps AI streaming chunks only recompose AiAnswerSlot, not ResultRows.
    val uiState = s.resultsUiState
    val hasAiAnswer = s.hasAiAnswer
    val settingsState = s.settingsState
    val appWeight = s.appWeight
    val webWeight = s.webWeight
    val contactWeight = s.contactWeight
    val fileWeight = s.fileWeight
    val performAppLaunch = s.performAppLaunch
    val launchIcons = s.launchIcons
    val launchWebSearch = s.launchWebSearch
    val bestMatch = s.bestMatch
    val filteredContacts = s.filteredContacts
    val filteredApps = s.filteredApps
    val filteredFiles = s.filteredFiles
    val distinctRecents = s.distinctRecents
    var hasStartedTyping by s.ui::hasStartedTyping
    var textFieldValue by s.ui::textFieldValue
    val mockTrendingUnlocked by rememberSetting(SettingsManager.DEBUG_UNLOCKED)
    val mockTrendingSwitch by rememberSetting(SettingsManager.DEBUG_MOCK_TRENDING)
    val mockTrendingOn = mockTrendingUnlocked && mockTrendingSwitch
    var showHistoryClearedSnackbar by s.ui::showHistoryClearedSnackbar
    val context = LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val sensoryEngine = rememberTactileSonicEngine()
    val view = androidx.compose.ui.platform.LocalView.current
    val searchResultsListState = s.listState

    // These are plain values from the scope, not snapshot state, so they are keyed rather than derived: a
    // derivedStateOf over them would compute once and never again.
    val settingsStrongMatch = uiState.androidSettings.any { it.isStrongMatch }
    val sortedResultSections = remember(appWeight, webWeight, contactWeight, fileWeight, settingsStrongMatch) {
        resultSectionOrder(appWeight, webWeight, contactWeight, fileWeight, settingsStrongMatch)
    }
    // Past searches first, then the engine's suggestions, as Google lists them.
    val allDisplaySuggestions = remember(uiState.query, uiState.recentSearches, settingsState.searchPreviousSearches, uiState.webSuggestions, settingsState.webResultsCount) {
        displayedSuggestions(uiState.query, uiState.recentSearches, settingsState.searchPreviousSearches, uiState.webSuggestions, settingsState.webResultsCount)
    }
    val recentSearchesLower = remember(uiState.recentSearches) {
        if (uiState.recentSearches.isEmpty()) emptySet()
        else HashSet<String>(uiState.recentSearches.size * 2).apply {
            for (r in uiState.recentSearches) add(r.lowercase(java.util.Locale.ROOT))
        }
    }

    val isBottomResults = settingsState.bottomSearch && settingsState.bottomSearchResult
    // With results over a bottom bar, the Lens, Voice and Assistant rows head the list. In a short window (a phone on
    // its side) those three rows alone fill it, and the best match would open below the fold, so there they follow
    // the results instead, by the bar.
    val windowHeight = with(androidx.compose.ui.platform.LocalDensity.current) {
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.height.toDp()
    }
    val inlineShortcutsFirst = isBottomResults && windowHeight >= SHORT_WINDOW_HEIGHT
    // With the rows after the results, results that come in after them would land above the row the list keeps in
    // place, out of view; a list still at its top stays at its top, so the best match shows as it arrives.
    // Where the list is is followed outside composition (it changes every frame of a scroll) and only read here.
    val listPosition = remember { ListTopFlag() }
    // With the rows first, a list showing them (or the top result scrolled up to just under them) is still at its top:
    // turned on its side (the rows then follow the results) it goes back to its top, where the answer is.
    val shortcutsFirst by rememberUpdatedState(inlineShortcutsFirst)
    LaunchedEffect(searchResultsListState) {
        snapshotFlow {
            val list = searchResultsListState
            (list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset == 0) ||
                (shortcutsFirst && list.layoutInfo.visibleItemsInfo.firstOrNull()?.key in INLINE_SHORTCUT_KEYS)
        }.collect { listPosition.atTop = it }
    }
    val firstNavKey = firstResultListKey(s, sortedResultSections, allDisplaySuggestions)
    val topListKey = uiState.scoped?.let { ResultListKeys.SCOPE_CHIP }
        ?: uiState.systemToggle?.let { "system_toggle_card_${it.id}" }
        ?: uiState.volumeSlider?.let { "volume_slider_${it.streamType}" }
        ?: firstNavKey
    LaunchedEffect(inlineShortcutsFirst, uiState.query, topListKey) {
        if (inlineShortcutsFirst || !listPosition.atTop) return@LaunchedEffect
        withFrameNanos { }
        val list = searchResultsListState
        if (!list.isScrollInProgress && (list.firstVisibleItemIndex != 0 || list.firstVisibleItemScrollOffset != 0)) {
            list.scrollToItem(0)
        }
    }
    // With the rows first, a list just tall enough for them cut the top result off flat at the search bar (a 4:3
    // unfolded screen, a phone with the keyboard up): while the list shows its top, the top result is scrolled fully
    // into view as it arrives and as it grows (a forecast coming in), the rows above it leaving at the top edge.
    val topResultKey = if (inlineShortcutsFirst) firstNavKey else null
    LaunchedEffect(searchResultsListState, topResultKey) {
        if (topResultKey == null) return@LaunchedEffect
        snapshotFlow { searchResultsListState.layoutInfo.visibleItemsInfo.firstOrNull { it.key == topResultKey }?.size }
            .distinctUntilChanged()
            .collect {
                val list = searchResultsListState
                val shownFirst = list.layoutInfo.visibleItemsInfo.firstOrNull()?.key
                if (!list.isScrollInProgress && shownFirst in INLINE_SHORTCUT_KEYS) list.scrollIntoView(topResultKey, towardEnd = true, animate = false)
            }
    }
    // The keyboard's highlight is scrolled into view as it moves.
    val highlightedKey = s.ui.highlightedKey
    val animationsOn by com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()
    LaunchedEffect(highlightedKey) {
        if (highlightedKey == null) return@LaunchedEffect
        val rows = s.navRows
        val stop = rows.flatten().firstOrNull { it.key == highlightedKey } ?: return@LaunchedEffect
        val order = rows.map { it.first().listKey }
        searchResultsListState.scrollIntoView(stop.listKey, isTowardEnd(searchResultsListState, order, stop.listKey), animationsOn)
    }
    val glanceItems = s.glanceItems
    val notificationHits = s.notificationHits

    LazyColumn(
        state = searchResultsListState,
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (settingsState.bottomSearch) Modifier.statusBarsPadding() else Modifier
            ),
        contentPadding = PaddingValues(
            top = 8.dp,
            bottom = 8.dp
        ),
        reverseLayout = false,
        verticalArrangement = if (isBottomResults) Arrangement.Bottom else Arrangement.Top
    ) {
        val renderInlineShortcuts = {
            if (uiState.query.isNotEmpty()) {
                resultRow(key = "inline_shortcuts_divider", contentType = "divider") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp)) }
                resultRow(key = "lens_shortcut", contentType = "shortcut") {
                    ShortcutRow(
                        iconRes = R.drawable.ic_camera,
                        title = "Search with Google Lens",
                        onClick = {
                            hasStartedTyping = false
                            val intent = getLensSearchIntent(context)
                            launchSafeIntent(context, intent)
                        }
                    )
                }
                resultRow(key = "voice_shortcut", contentType = "shortcut") {
                    ShortcutRow(
                        iconRes = R.drawable.ic_mic,
                        title = "Search with Voice",
                        onClick = {
                            hasStartedTyping = false
                            val intent = getVoiceSearchIntent(context)
                            launchSafeIntent(context, intent)
                        }
                    )
                }
                resultRow(key = "assistant_shortcut", contentType = "shortcut") {
                    ShortcutRow(
                        iconRes = R.drawable.ic_lens_action,
                        title = "Digital Assistant",
                        onClick = {
                            hasStartedTyping = false
                            val intent = getVoiceActionIntent(context)
                            launchSafeIntent(context, intent)
                        }
                    )
                }
            }
        }

        if (inlineShortcutsFirst) {
            renderInlineShortcuts()
        }

        // "@jo", "#tax", ">wifi": a chip says the search is limited to one kind of result and takes the limit off;
        // under it come that kind's results, or one line when there are none to list.
        val scoped = uiState.scoped
        if (scoped != null) {
            resultRow(key = ResultListKeys.SCOPE_CHIP, contentType = "scope_chip") {
                SearchScopeChip(
                    scoped.scope,
                    onRemove = { removeSearchScope(s) },
                    highlight = Modifier.keyboardHighlight(s, ResultListKeys.SCOPE_CHIP, FileTypeFilterChipShape)
                )
            }
            scopeNotice(uiState)?.let { notice ->
                resultRow(key = ResultListKeys.SCOPE_NOTICE, contentType = "scope_notice") {
                    val webQuery = uiState.query.takeIf { uiState.scopedFoundNothing() }
                    ScopeNoticeRow(
                        notice,
                        highlight = Modifier.keyboardHighlight(s, ResultListKeys.SCOPE_NOTICE, ScopeNoticeShape),
                        webQuery = webQuery,
                        onSearchWeb = webQuery?.let { query -> { s.launchWebSearch(query) } }
                    ) {
                        hasStartedTyping = false
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        onOpenSettings(SEARCH_SOURCES_PAGE)
                    }
                }
            }
        }

        val systemToggle = uiState.systemToggle
        if (systemToggle != null) {
            resultRow(key = "system_toggle_card_${systemToggle.id}", contentType = "system_toggle") {
                com.pixel.intelligentsearch.core.ui.SystemToggleCard(
                    toggleState = systemToggle,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
        }

        val volumeSlider = uiState.volumeSlider
        if (volumeSlider != null) {
            resultRow(key = "volume_slider_${volumeSlider.streamType}", contentType = "volume_slider") {
                com.pixel.intelligentsearch.core.ui.VolumeSliderCard(
                    title = volumeSlider.title,
                    streamType = volumeSlider.streamType,
                    currentLevel = volumeSlider.currentLevel,
                    maxLevel = volumeSlider.maxLevel,
                    onVolumeChange = volumeSlider.onVolumeChange
                )
            }
        }

        // "Did you mean": an obvious typo in a query that matched nothing on the phone. Tapping fills the fix in.
        uiState.spellingSuggestion?.let { corrected ->
            resultRow(key = ResultListKeys.DID_YOU_MEAN, contentType = "did_you_mean") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .clip(RoundedCornerShape(28.dp))
                        .keyboardHighlight(s, ResultListKeys.DID_YOU_MEAN, RoundedCornerShape(28.dp))
                        .expressiveRowClickable {
                            textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                                text = corrected,
                                selection = androidx.compose.ui.text.TextRange(corrected.length)
                            )
                            viewModel.onQueryChanged(corrected)
                        }
                        .padding(horizontal = 20.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Spellcheck,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = androidx.compose.ui.text.buildAnnotatedString {
                            append("Did you mean ")
                            pushStyle(androidx.compose.ui.text.SpanStyle(fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary))
                            append(corrected)
                            pop()
                            append("?")
                        },
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontFamily = GoogleSansFlex
                    )
                }
            }
        }

        // Parsed intents (timers, alarms, events, messages, calls, navigation) always show; clipboard
        // actions are only added to this list when smart clipboard suggestions are enabled.
        if (uiState.directActions.isNotEmpty()) {
            resultRows(uiState.directActions, key = ResultListKeys::directAction, contentType = { "direct_action" }) { action ->
                val swipe = rememberSwipeToDismiss(sensoryEngine, view) {
                    s.ui.takeRowAway { viewModel.dismissDirectAction(action) }
                }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .swipeOffset(swipe)
                ) {
                    DirectActionRow(
                        title = action.title,
                        subtitle = action.subtitle,
                        icon = directActionIcon(action.iconType),
                        gestures = Modifier
                            .keyboardHighlight(s, ResultListKeys.directAction(action), DirectActionRowShape)
                            .swipeToDismiss(swipe, action)
                    ) {
                        hasStartedTyping = false
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        runDirectAction(context, viewModel, action)
                    }
                }
            }
            resultRow(key = "direct_actions_divider", contentType = "divider") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp)) }
        }

        // AI Answers: "Ask Claude" for a question, sending it only when tapped; then its answer, for this query only.
        val aiOffer = uiState.askAi
        val question = com.pixel.intelligentsearch.core.ai.AiAnswers.questionIn(uiState.query)
        if (hasAiAnswer) {
            resultRow(key = ResultListKeys.AI_ANSWER, contentType = "ai_answer") {
                AiAnswerSlot(
                    s = s,
                    onOpenSettings = { page ->
                        hasStartedTyping = false
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        onOpenSettings(page)
                    },
                    onOpenAssistant = { answer ->
                        hasStartedTyping = false
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        launchSafeIntent(context, com.pixel.intelligentsearch.core.bangs.AiAssistants.launchIntent(context, answer.provider.assistant, answer.question))
                    }
                )
            }
        } else if (aiOffer != null && question != null) {
            resultRow(key = ResultListKeys.ASK_AI, contentType = "direct_action") {
                AskAiRow(aiOffer, question, modifier = Modifier.keyboardHighlight(s, ResultListKeys.ASK_AI, DirectActionRowShape)) {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    viewModel.askAi()
                }
            }
        }

        // At a Glance, one card in the top start corner: timers, the next alarm, what's playing, calendar events and birthdays.
        if (uiState.query.isEmpty()) {
            atAGlanceItems(glanceItems, highlight = { key -> Modifier.keyboardHighlight(s, key, GlanceRowShape) }) { hasStartedTyping = false }
        }

        if (bestMatch != null) {
            resultRow(key = ResultListKeys.BEST_MATCH, contentType = "best_match") {
                OverlayBestMatchCard(s, bestMatch)
            }
        }

        // What the user pinned, on the empty overlay; with a query, pinned results lead their own sections instead.
        if (uiState.query.isEmpty() && uiState.pinned.isNotEmpty()) {
            resultRow(key = ResultListKeys.PINNED, contentType = "pinned_results") { OverlayPinnedRow(s) }
        }

        // Debug menu: Mock Trending Queries fills the empty search state with stand-in topics.
        if (mockTrendingOn && uiState.query.isEmpty()) {
            resultRow(key = "header_trending", contentType = "recent_label") {
                OverlaySectionLabel("Trending")
            }
            resultRows(DebugMocks.trendingQueries, key = { topic -> "trending_$topic" }, contentType = { "recent_query" }) { topic ->
                val pillShape = RoundedCornerShape(28.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 5.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.70f), pillShape)
                        .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.20f), pillShape)
                        .clip(pillShape)
                        .bouncyClickable { launchWebSearch(topic) }
                        .padding(horizontal = 16.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.TrendingUp,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(14.dp))
                    Text(
                        text = topic,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 15.sp,
                        fontFamily = GoogleSansFlex,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        if (settingsState.searchPreviousSearches && uiState.query.isEmpty() && distinctRecents.isNotEmpty()) {
            resultRow(key = "header_recent_searches", contentType = "recent_label") {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 24.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OverlaySectionLabel("Recent", inset = false)
                    if (distinctRecents.size > 7) {
                        val clearAllDebounceKey = remember { Any() }
                        Surface(
                            onClick = {
                                if (ClickDebouncer.canClick(key = clearAllDebounceKey)) {
                                    sensoryEngine.deleteThud(view)
                                    s.ui.takeRowAway { viewModel.clearSearchHistory() }
                                    showHistoryClearedSnackbar = true
                                }
                            },
                            shape = RoundedCornerShape(16.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                            border = BorderStroke(
                                1.dp,
                                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            ),
                            modifier = Modifier.heightIn(min = 26.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 2.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.DeleteSweep,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(14.dp)
                                )
                                Text(
                                    text = "Clear All",
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 11.5.sp,
                                    fontFamily = GoogleSansFlex,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
            resultRows(distinctRecents, key = ResultListKeys::recent, contentType = { "recent_query" }) { recentQuery ->
                OverlayRecentSearchRow(s, recentQuery)
            }
        }

        if (uiState.mathResult != null) {
            // The result on show is not offered back to itself.
            val earlierResults = uiState.earlierResults.filter { it.shown != uiState.mathResult }
            resultRow(key = ResultListKeys.MATH, contentType = "math_result") {
                HighlightedCard(s, ResultListKeys.MATH) {
                    MathResultOneBox(
                        expression = uiState.query,
                        result = uiState.mathResult,
                        ansLine = uiState.mathAns,
                        earlier = earlierResults.map { it.shown },
                        onEarlier = { index ->
                            earlierResults.getOrNull(index)?.let { kept ->
                                // As a calculator's memory recall: the number the sum ends with gives way to it.
                                val text = com.pixel.intelligentsearch.core.search.CalculatorMemory.recall(s.ui.textFieldValue.text, kept.typed)
                                s.ui.textFieldValue = androidx.compose.ui.text.input.TextFieldValue(text, androidx.compose.ui.text.TextRange(text.length))
                                s.viewModel.onQueryChanged(text)
                            }
                        },
                        // With no calculator app on the phone the card offers none.
                        onOpenCalculator = if (!s.hasCalculatorApp) null else {
                            {
                                hasStartedTyping = false
                                calculatorAppIntent(context)?.let { launchSafeIntent(context, it) }
                            }
                        }
                    )
                }
            }
        }

        // A live answer (definition, forecast, translation, screen time) takes the tap-through card's place.
        val liveAnswer = uiState.liveAnswer?.takeIf { it.query == uiState.query }
        val instantAnswer = uiState.instantAnswer
        if (liveAnswer != null) {
            resultRow(key = ResultListKeys.LIVE_ANSWER, contentType = "live_answer") {
                HighlightedCard(s, ResultListKeys.LIVE_ANSWER) { OverlayLiveAnswer(s, liveAnswer) }
            }
        } else if (instantAnswer != null) {
            resultRow(key = ResultListKeys.INSTANT_ANSWER, contentType = "instant_answer") {
                HighlightedCard(s, ResultListKeys.INSTANT_ANSWER) { OverlayInstantAnswer(s, instantAnswer) }
            }
        }

        for (sec in sortedResultSections) {
            when (sec) {
                "apps" -> {
                    val isAppsEnabled = settingsState.searchApps
                    val displayApps = filteredApps
                    if (isAppsEnabled && displayApps.isNotEmpty()) {
                        resultRow(key = "apps_divider", contentType = "divider") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp)) }
                        resultRow(key = ResultListKeys.APPS_ROW, contentType = "apps_row") {
                            val appRowState = androidx.compose.foundation.lazy.rememberLazyListState()
                            // A highlighted app is scrolled into view along the row.
                            LaunchedEffect(highlightedKey) {
                                val appKey = highlightedKey?.removePrefix(ResultListKeys.inRow(ResultListKeys.APPS_ROW, ""))
                                    ?.takeIf { highlightedKey.startsWith(ResultListKeys.APPS_ROW + "/") } ?: return@LaunchedEffect
                                val order = displayApps.map(ResultListKeys::app)
                                appRowState.scrollIntoView(appKey, isTowardEnd(appRowState, order, appKey), animationsOn)
                            }
                            LazyRow(state = appRowState, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp)) {
                                uniqueItems(displayApps, key = ResultListKeys::app, contentType = { "app_item" }) { app ->
                                    val iconKey = LaunchIconKeys.app(app)
                                    ResultMenuBox(s, ResultMenuTarget.App(app)) { openMenu ->
                                        AppGridItem(
                                            app,
                                            settingsState.activeIconPack,
                                            launchIcon = LaunchIconTarget(launchIcons, iconKey),
                                            onLongClick = openMenu,
                                            modifier = Modifier.keyboardHighlight(s, ResultListKeys.inRow(ResultListKeys.APPS_ROW, ResultListKeys.app(app)), ResultHighlightTileShape)
                                        ) { performAppLaunch(app, LaunchSource.tap(iconKey)) }
                                    }
                                }
                            }
                        }
                    }
                }
                "android_settings" -> {
                    if (uiState.query.isNotEmpty() && uiState.androidSettings.isNotEmpty()) {
                        resultRow(key = "android_settings_divider", contentType = "divider") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp)) }
                        resultRows(uiState.androidSettings, key = ResultListKeys::setting, contentType = { "android_setting" }) { setting ->
                            // App Info rows stand for an app, so they have no menu of their own.
                            val menuTarget = if (ResultKeys.setting(setting) != null) ResultMenuTarget.Setting(setting) else null
                            ResultMenuBox(s, menuTarget) { openMenu ->
                                AndroidSettingRow(setting, onLongClick = openMenu, modifier = Modifier.keyboardHighlight(s, ResultListKeys.setting(setting), ResultHighlightRowShape)) {
                                    hasStartedTyping = false
                                    focusManager.clearFocus(force = true)
                                    keyboardController?.hide()
                                    // The app's own pages open in its settings, with the overlay's own transition.
                                    setting.appRoute?.let(onOpenSettings) ?: openAndroidSetting(context, setting)
                                }
                            }
                        }
                    }
                }
                "web" -> {
                    // A search limited to one kind of result lists no past searches either, unless it found nothing:
                    // then what was typed ("@nasa") gets the web's suggestions like any other search.
                    if (settingsState.searchWeb && uiState.query.isNotEmpty() &&
                        (scoped == null || uiState.scopedFoundNothing())
                    ) {
                        if (allDisplaySuggestions.isNotEmpty()) {
                            resultRows(allDisplaySuggestions, key = { suggestion -> ResultListKeys.suggestion(suggestion.query) }, contentType = { "web_suggestion" }) { suggestion ->
                                val query = suggestion.query
                                val isRecent = recentSearchesLower.isNotEmpty() && query.lowercase(java.util.Locale.ROOT) in recentSearchesLower
                                // Past searches have a menu (Remove from History); the engine's suggestions keep none.
                                ResultMenuBox(
                                    s,
                                    if (isRecent) ResultMenuTarget.History(query) else null
                                ) { openMenu ->
                                    OverlayWebSuggestionRow(
                                        suggestion = suggestion,
                                        typed = uiState.query,
                                        isRecent = isRecent,
                                        // Pictures of people, songs and videos always show: File Search's Show
                                        // Thumbnails switch is about the user's own files only.
                                        showThumbnail = true,
                                        onLongClick = openMenu,
                                        highlighted = { s.ui.highlightedKey == ResultListKeys.suggestion(query) },
                                        onSearch = { launchWebSearch(query) },
                                        onRemove = { s.ui.takeRowAway { viewModel.removeSearchHistory(query) } },
                                        onFill = {
                                            hasStartedTyping = true
                                            textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                                                text = query,
                                                selection = androidx.compose.ui.text.TextRange(query.length)
                                            )
                                            viewModel.onQueryChanged(query)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
                "contacts" -> {
                    val isContactsEnabled = settingsState.searchContacts
                    val displayContacts = filteredContacts
                    if (isContactsEnabled && displayContacts.isNotEmpty()) {
                        resultRow(key = "contacts_divider", contentType = "divider") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp)) }
                        resultRows(displayContacts, key = ResultListKeys::contact, contentType = { "contact" }) { contact ->
                            val isDirectCall = settingsState.contactDirectCall
                            val menuTarget = if (ResultKeys.contact(contact) != null) ResultMenuTarget.Contact(contact) else null
                            ResultMenuBox(s, menuTarget) { openMenu ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .keyboardHighlight(s, ResultListKeys.contact(contact), ResultHighlightRowShape)
                                        .moreOptions(openMenu)
                                        .expressiveRowClickable(onLongClick = openMenu) {
                                            hasStartedTyping = false
                                            focusManager.clearFocus(force = true)
                                            keyboardController?.hide()
                                            viewModel.recordOpened(contact)
                                            ContactActions.open(context, contact, isDirectCall)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    ContactAvatar(contact, 40.dp) {
                                        Box(modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, CircleShape), contentAlignment = Alignment.Center) {
                                            Icon(imageVector = Icons.Default.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(16.dp))
                                    val contactActions = remember(contact, s.contactActionTargets) {
                                        ContactActions.forContact(contact, s.contactActionTargets)
                                    }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(contact.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(contact.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        if (contactActions.isNotEmpty()) {
                                            // The buttons' 48dp touch areas keep the circles 4dp under the number.
                                            // Pulled back by the touch target's margin so the first circle lines up with the name.
                                            ContactActionButtons(contactActions, settingsState.activeIconPack, Modifier.offset(x = (-4).dp)) {
                                                hasStartedTyping = false
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                                viewModel.recordOpened(contact)
                                            }
                                        }
                                    }
                                    // The action buttons include Call; without them the row keeps its own call button,
                                    // when there's a number to call.
                                    if (contactActions.isEmpty() && contact.phoneNumber.isNotBlank()) IconButton(
                                        onClick = {
                                            if (contact.phoneNumber.isNotBlank()) {
                                                hasStartedTyping = false
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                                viewModel.recordOpened(contact)
                                                launchSafeIntent(context, ContactActions.callIntent(contact.phoneNumber))
                                            }
                                        }
                                    ) {
                                        Icon(imageVector = Icons.Default.Call, contentDescription = "Call ${contact.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                    }
                                }
                            }
                        }
                    }
                }
                "files" -> {
                    val isFilesEnabled = settingsState.searchFiles
                    val displayFiles = filteredFiles
                    val fileTypeFilter = uiState.fileTypeFilter
                    // A type named in the query shows its chip even before (or without) any file of that type.
                    if (isFilesEnabled && (displayFiles.isNotEmpty() || fileTypeFilter != null)) {
                        resultRow(key = "files_divider", contentType = "divider") { HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f), thickness = 0.8.dp, modifier = Modifier.padding(horizontal = 16.dp)) }
                        if (fileTypeFilter != null) {
                            resultRow(key = ResultListKeys.FILE_TYPE_FILTER, contentType = "file_type_filter") {
                                FileTypeFilterChip(
                                    fileTypeFilter,
                                    onRemove = viewModel::clearFileTypeFilter,
                                    highlight = Modifier.keyboardHighlight(s, ResultListKeys.FILE_TYPE_FILTER, FileTypeFilterChipShape)
                                )
                            }
                        }
                        resultRows(displayFiles, key = ResultListKeys::file, contentType = { "file" }) { file ->
                            ResultMenuBox(s, ResultMenuTarget.File(file)) { openMenu ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .keyboardHighlight(s, ResultListKeys.file(file), ResultHighlightRowShape)
                                        .moreOptions(openMenu)
                                        .expressiveRowClickable(onLongClick = openMenu) {
                                            hasStartedTyping = false
                                            focusManager.clearFocus(force = true)
                                            keyboardController?.hide()
                                            viewModel.recordOpened(file)
                                            openFileResult(context, s.prefs, file)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 14.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    FileResultPicture(s, file) {
                                        Box(modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHigh, RoundedCornerShape(16.dp)), contentAlignment = Alignment.Center) {
                                            Icon(imageVector = Icons.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                    }
                                    Spacer(modifier = Modifier.width(16.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(file.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(fileLocationLabel(file), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Search Your Notifications: matching notifications after the phone's other results.
        if (uiState.query.isNotEmpty()) notificationResultItems(
            notificationHits,
            settingsState.activeIconPack,
            highlight = { entry -> Modifier.keyboardHighlight(s, ResultListKeys.notification(entry), ResultHighlightRowShape) }
        ) { hasStartedTyping = false }

        if (!inlineShortcutsFirst) {
            renderInlineShortcuts()
        }
    }
}

/** Isolated slot for streaming AI answers so ~30fps chunk updates recompose only this row, not the entire results list. */
@Composable
private fun AiAnswerSlot(
    s: OverlayScope,
    onOpenSettings: (String) -> Unit,
    onOpenAssistant: (com.pixel.intelligentsearch.core.ai.AiAnswerState) -> Unit
) {
    val aiAnswer = s.aiAnswer ?: return
    HighlightedCard(s, ResultListKeys.AI_ANSWER) {
        AiAnswerCard(
            aiAnswer,
            model = rememberAiModel(aiAnswer.provider),
            onOpenSettings = onOpenSettings,
            onRetry = { s.viewModel.askAi() },
            onContinue = { onOpenAssistant(aiAnswer) }
        )
    }
}

/** Below this window height (the height Material counts as compact: a phone on its side) a window is short. */
private val SHORT_WINDOW_HEIGHT = 480.dp

/** The keys of the Lens, Voice and Assistant rows and the line over them. */
private val INLINE_SHORTCUT_KEYS = setOf("inline_shortcuts_divider", "lens_shortcut", "voice_shortcut", "assistant_shortcut")

/** Whether the results list was last seen at its very top; a plain field, so reading it recomposes nothing. */
private class ListTopFlag {
    var atTop = true
}

/** The tap-through answer card for [instantAnswer] (a conversion, a word, an address, the date, time or weather). */
@Composable
internal fun OverlayInstantAnswer(s: OverlayScope, instantAnswer: InstantAnswer) {
    val context = LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val query = s.searchBarSlice.query
    when (instantAnswer.iconType) {
        "conversion" -> {
            ConversionOneBox(conversionText = instantAnswer.title)
        }
        "currency" -> {
            ConversionOneBox(
                conversionText = instantAnswer.title,
                ratesLabel = instantAnswer.subtitle,
                header = "CURRENCY CONVERSION",
                clipLabel = "Currency Conversion"
            )
        }
        "dictionary" -> {
            DictionaryOneBox(
                word = instantAnswer.title,
                providerName = s.searchProviderName,
                onClick = { s.launchWebSearch("define ${instantAnswer.title}") }
            )
        }
        "url" -> {
            UrlNavigationOneBox(
                url = instantAnswer.title,
                onClick = {
                    s.ui.hasStartedTyping = false
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    s.openWebAddress(instantAnswer.title)
                }
            )
        }
        "date" -> {
            TimeWeatherOneBox(
                title = instantAnswer.title,
                subtitle = instantAnswer.subtitle,
                iconType = instantAnswer.iconType,
                onClick = { s.launchWebSearch(query) }
            )
        }
        "weather", "time" -> {
            TimeWeatherOneBox(
                title = instantAnswer.title,
                subtitle = instantAnswer.subtitle,
                iconType = instantAnswer.iconType,
                onClick = {
                    s.ui.hasStartedTyping = false
                    if (instantAnswer.iconType == "time") {
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        launchSafeIntent(context, Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))
                    } else {
                        s.launchWebSearch(query)
                    }
                }
            )
        }
        "storage" -> {
            TimeWeatherOneBox(
                title = instantAnswer.title,
                subtitle = instantAnswer.subtitle,
                iconType = instantAnswer.iconType,
                onClick = {
                    s.ui.hasStartedTyping = false
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    launchSafeIntent(context, Intent(android.provider.Settings.ACTION_INTERNAL_STORAGE_SETTINGS))
                }
            )
        }
        "ip" -> {
            val address = instantAnswer.copyText
            TimeWeatherOneBox(
                title = instantAnswer.title,
                subtitle = instantAnswer.subtitle,
                iconType = instantAnswer.iconType,
                // A tap copies, so the card shows the copy symbol; with no address there is nothing to tap.
                trailingIcon = if (address != null) Icons.Default.ContentCopy else null,
                // Copied in place: the answer stays up to read.
                onClick = address?.let { { com.pixel.intelligentsearch.core.ui.copyAnswerText(context, it, "Address") } }
            )
        }
        else -> {
            TimeWeatherOneBox(
                title = instantAnswer.title,
                subtitle = instantAnswer.subtitle,
                iconType = "info",
                onClick = { s.launchWebSearch(query) }
            )
        }
    }
}
