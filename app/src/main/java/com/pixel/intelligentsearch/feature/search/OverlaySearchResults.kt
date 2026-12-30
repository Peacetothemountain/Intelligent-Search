package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.feature.settings.IconButton
import com.pixel.intelligentsearch.core.system.launchSafeIntent
import com.pixel.intelligentsearch.core.ui.uniqueItems
import com.pixel.intelligentsearch.core.search.ResultKeys
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.core.ui.ClickDebouncer
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.expressiveRowClickable
import com.pixel.intelligentsearch.core.haptics.rememberTactileSonicEngine
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.data.*
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.theme.raisedContainer
import com.pixel.intelligentsearch.core.ui.MathResultOneBox
import com.pixel.intelligentsearch.core.ui.ConversionOneBox
import com.pixel.intelligentsearch.core.ui.DictionaryOneBox
import com.pixel.intelligentsearch.core.ui.UrlNavigationOneBox
import com.pixel.intelligentsearch.core.ui.TimeWeatherOneBox
import com.pixel.intelligentsearch.core.ui.RandomOneBox

/** Test tag on the dedicated fallback `"Search [Provider] for «query»"` row. */
internal const val FALLBACK_WEB_ROW_TAG = "fallback_web_search_row"

/** Test tag on the 1-tap `"Search Google Play for «query»"` row. */
internal const val PLAY_STORE_ROW_TAG = "play_store_search_row"

/** Test tag on the privacy confirmation banner for externally seeded queries. */
internal const val UNCONFIRMED_QUERY_BANNER_TAG = "unconfirmed_query_banner"

/** Test tag on the zero-results empty state card. */
internal const val EMPTY_RESULTS_TAG = "empty_search_results_card"

private val GROUP_SINGLE_SHAPE = RoundedCornerShape(24.dp)
private val GROUP_TOP_SHAPE = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 4.dp, bottomEnd = 4.dp)
private val GROUP_MIDDLE_SHAPE = RoundedCornerShape(4.dp)
private val GROUP_BOTTOM_SHAPE = RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 24.dp, bottomEnd = 24.dp)

/** Material 3 Expressive segmented card shape: `24.dp` outer corners and `4.dp` inner corners. */
internal fun segmentedCardShape(index: Int, count: Int): RoundedCornerShape = when {
    count <= 1 -> GROUP_SINGLE_SHAPE
    index == 0 -> GROUP_TOP_SHAPE
    index == count - 1 -> GROUP_BOTTOM_SHAPE
    else -> GROUP_MIDDLE_SHAPE
}

/** Whether an active unscoped search produced zero displayable results of any kind. */
internal fun isSearchResultsEmpty(
    query: String,
    isScoped: Boolean,
    hasBestMatch: Boolean,
    hasAiSection: Boolean,
    hasMath: Boolean,
    hasAnswer: Boolean,
    hasSystemCard: Boolean,
    hasDirectActions: Boolean,
    hasSpelling: Boolean,
    hasApps: Boolean,
    hasSettings: Boolean,
    hasContacts: Boolean,
    hasFiles: Boolean,
    hasNotifications: Boolean,
    hasWebRows: Boolean,
    hasNaturalAppSearch: Boolean = false,
    hasCalendarEvents: Boolean = false,
    hasAppShortcuts: Boolean = false,
    hasPlayStoreSearch: Boolean = false
): Boolean = query.isNotBlank() &&
    !isScoped &&
    !hasBestMatch &&
    !hasAiSection &&
    !hasMath &&
    !hasAnswer &&
    !hasSystemCard &&
    !hasDirectActions &&
    !hasSpelling &&
    !hasApps &&
    !hasSettings &&
    !hasContacts &&
    !hasFiles &&
    !hasNotifications &&
    !hasWebRows &&
    !hasNaturalAppSearch &&
    !hasCalendarEvents &&
    !hasAppShortcuts &&
    !hasPlayStoreSearch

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

/**
 * Full overlay section order including `"calendar"` placed right after `"apps"` (or after `"android_settings"`
 * on a strong settings match) so local Calendar events never push the Apps row down while still surfacing ahead
 * of generic Web suggestions at default weights.
 */
internal fun overlaySectionOrder(
    appWeight: Int,
    webWeight: Int,
    contactWeight: Int,
    fileWeight: Int,
    settingsStrongMatch: Boolean = false
): List<String> {
    val base = resultSectionOrder(appWeight, webWeight, contactWeight, fileWeight, settingsStrongMatch)
    val anchor = if (settingsStrongMatch) "android_settings" else "apps"
    val anchorIndex = base.indexOf(anchor)
    return base.toMutableList().apply {
        add(if (anchorIndex >= 0) anchorIndex + 1 else size, "calendar")
    }
}

/** The icon on a suggested action, by its [DirectAction.iconType]; a type with no icon of its own falls back to the clipboard. */
internal fun directActionIcon(type: String): androidx.compose.ui.graphics.vector.ImageVector = when (type) {
    "link" -> Symbols.Filled.Link
    "phone" -> Symbols.Filled.Call
    "search" -> Symbols.Filled.Search
    "calendar" -> Symbols.Filled.Event
    "message" -> Symbols.AutoMirrored.Filled.Message
    "timer" -> Symbols.Filled.Timer
    "alarm" -> Symbols.Filled.Alarm
    "navigation" -> Symbols.Filled.Directions
    "media" -> Symbols.Filled.PlayArrow
    "private_space" -> Symbols.Filled.Lock
    "package" -> Symbols.Filled.LocalShipping
    "flight" -> Symbols.Filled.Explore
    "color" -> Symbols.Filled.Palette
    "math" -> Symbols.Filled.Calculate
    ClipboardLens.ICON_TYPE -> Symbols.Filled.ImageSearch
    else -> Symbols.Filled.ContentPaste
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
    // With the one result the query asks for on top, the web is one line at the end.
    val clearMatch = remember(uiState, bestMatch, appWeight, webWeight, contactWeight, fileWeight) { hasClearMatch(s) }
    val sortedResultSections = remember(appWeight, webWeight, contactWeight, fileWeight, settingsStrongMatch, clearMatch) {
        overlaySectionOrder(appWeight, webWeight, contactWeight, fileWeight, settingsStrongMatch)
            .let { if (clearMatch) calmSections(it) else it }
    }
    // Past searches first, then the engine's suggestions, as Google lists them.
    val allDisplaySuggestions = remember(uiState.query, uiState.recentSearches, settingsState.searchPreviousSearches, uiState.webSuggestions, settingsState.webResultsCount, clearMatch) {
        if (clearMatch) emptyList() else displayedSuggestions(uiState.query, uiState.recentSearches, settingsState.searchPreviousSearches, uiState.webSuggestions, settingsState.webResultsCount)
    }
    val recentSearchesLower = remember(uiState.recentSearches) {
        if (uiState.recentSearches.isEmpty()) emptySet()
        else HashSet<String>(uiState.recentSearches.size * 2).apply {
            for (r in uiState.recentSearches) add(r.lowercase(java.util.Locale.ROOT))
        }
    }
    val earlierResults = remember(uiState.earlierResults, uiState.mathResult) {
        val math = uiState.mathResult
        if (math == null || uiState.earlierResults.isEmpty()) emptyList()
        else uiState.earlierResults.filter { it.shown != math }
    }
    val earlierResultLabels = remember(earlierResults) {
        if (earlierResults.isEmpty()) emptyList() else earlierResults.map { it.shown }
    }
    val distinctSettings = remember(uiState.androidSettings) {
        if (uiState.androidSettings.size <= 1) uiState.androidSettings
        else uiState.androidSettings.distinctBy(ResultListKeys::setting)
    }
    val distinctSuggestions = remember(allDisplaySuggestions) {
        if (allDisplaySuggestions.size <= 1) allDisplaySuggestions
        else allDisplaySuggestions.distinctBy { it.query }
    }
    val displayContacts = remember(filteredContacts) {
        if (filteredContacts.size <= 1) filteredContacts
        else filteredContacts.distinctBy(ResultListKeys::contact)
    }
    val displayFiles = remember(filteredFiles) {
        if (filteredFiles.size <= 1) filteredFiles
        else filteredFiles.distinctBy(ResultListKeys::file)
    }

    val isBottomResults = settingsState.bottomSearch && settingsState.bottomSearchResult
    // Snap back to the top of the list whenever the query changes so new top results are never scrolled offscreen.
    LaunchedEffect(uiState.query) {
        if (!searchResultsListState.isScrollInProgress &&
            (searchResultsListState.firstVisibleItemIndex != 0 || searchResultsListState.firstVisibleItemScrollOffset != 0)
        ) {
            searchResultsListState.scrollToItem(0)
        }
    }
    // The list follows its first row by key, so a row arriving above it would land out of sight. A list at its top stays
    // there: asked before the new rows are measured, and only of a list the user hasn't scrolled.
    SideEffect {
        if (!searchResultsListState.isScrollInProgress &&
            searchResultsListState.firstVisibleItemIndex == 0 && searchResultsListState.firstVisibleItemScrollOffset == 0
        ) {
            searchResultsListState.requestScrollToItem(0)
        }
    }
    // Dismiss the soft keyboard as soon as the user drags the results list, leaving programmatic keyboard-nav scrolls intact.
    val dismissKeyboardOnScroll = remember(focusManager, keyboardController, s.ui) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && kotlin.math.abs(available.y) > 0.5f) {
                    if (!s.ui.isKeyboardDismissedByUser || s.ui.inlineComposerActive) {
                        s.ui.isKeyboardDismissedByUser = true
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                    }
                }
                return Offset.Zero
            }
        }
    }
    // The keyboard's highlight is scrolled into view as it moves without reading highlightedKey in composition,
    // so moving the highlight never recomposes ResultRows or unaffected rows.
    val animationsOnState = com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()
    LaunchedEffect(s, searchResultsListState) {
        snapshotFlow { s.ui.highlightedKey }
            .distinctUntilChanged()
            .collectLatest { key ->
                if (key == null) return@collectLatest
                val rows = s.navRows
                val stop = rows.flatten().firstOrNull { it.key == key } ?: return@collectLatest
                if (s.isListDetail && (stop.listKey == ResultListKeys.GLANCE || stop.listKey == ResultListKeys.PINNED)) {
                    return@collectLatest
                }
                val order = rows.map { it.first().listKey }
                searchResultsListState.scrollIntoView(stop.listKey, isTowardEnd(searchResultsListState, order, stop.listKey), animationsOnState.value)
            }
    }
    val glanceItems = s.glanceItems
    val notificationHits = s.notificationHits
    val queryConfirmed = s.queryConfirmed
    val isListDetail = s.isListDetail

    LazyColumn(
        state = searchResultsListState,
        modifier = Modifier
            .fillMaxSize()
            .nestedScroll(dismissKeyboardOnScroll),
        contentPadding = PaddingValues(
            top = 8.dp,
            bottom = 8.dp
        ),
        reverseLayout = false,
        verticalArrangement = if (isBottomResults) Arrangement.Bottom else Arrangement.Top
    ) {
        // Selected / shared text from another app stays on-device until the user explicitly confirms online lookup.
        if (!queryConfirmed && uiState.query.isNotBlank() && (settingsState.searchWeb || uiState.askAi != null)) {
            resultRow(key = ResultListKeys.UNCONFIRMED_QUERY_BANNER, contentType = "unconfirmed_query_banner") {
                UnconfirmedQueryBanner(
                    query = uiState.query,
                    providerName = s.searchProviderName,
                    webSearchEnabled = settingsState.searchWeb,
                    canLookUpOnline = (settingsState.searchWeb && !NetworkPolicy.isTorEngine(settingsState.searchEngine)) || uiState.askAi != null,
                    onSearchWeb = {
                        viewModel.confirmQuery()
                        launchWebSearch(uiState.query)
                    },
                    onConfirmOnline = {
                        viewModel.confirmQuery()
                    }
                )
            }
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
                    val webQuery = uiState.query.takeIf { uiState.scopedFoundNothing() && settingsState.searchWeb }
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
            if (uiState.fileSearchCameUpEmpty()) {
                resultRow(key = "choose_folder", contentType = "direct_action") { ChooseFolderRow(s) }
            }
        }

        val compoundModeRequest = uiState.compoundModeRequest
        if (compoundModeRequest != null) {
            resultRow(key = "compound_mode_${compoundModeRequest.kind.key}", contentType = "compound_mode") {
                OverlayCompoundModeCard(
                    request = compoundModeRequest,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
            }
        }

        val miniInstrument = uiState.miniInstrument
        if (miniInstrument != null) {
            resultRow(key = "mini_instrument_${miniInstrument::class.simpleName}", contentType = "mini_instrument") {
                when (miniInstrument) {
                    is com.pixel.intelligentsearch.core.search.SearchMiniInstrument.TipSplit -> TipSplitInstrumentCard(
                        data = miniInstrument,
                        onFeedIntoCalculator = { expr ->
                            s.ui.textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                                text = expr,
                                selection = androidx.compose.ui.text.TextRange(expr.length)
                            )
                            viewModel.onQueryChanged(expr)
                            viewModel.setCalculatorKeyboard(true)
                        },
                        onCopiedText = viewModel::suppressCopiedText,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
                    is com.pixel.intelligentsearch.core.search.SearchMiniInstrument.ColorStudio -> ColorStudioCard(
                        data = miniInstrument,
                        onCopiedText = viewModel::suppressCopiedText,
                        modifier = Modifier.padding(bottom = 6.dp)
                    )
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
                    onVolumeChange = volumeSlider.onVolumeChange,
                    minLevel = volumeSlider.minLevel,
                    readLevel = volumeSlider.readLevel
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
                        imageVector = Symbols.Filled.Spellcheck,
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
                        swatchArgb = action.swatchArgb,
                        isCopyAction = action.copyText != null,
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

        // Zero-syntax in-app search ("youtube sourdough", "amazon usb c", "google maps coffee").
        val naturalAppSearch = uiState.naturalAppSearch?.takeIf { uiState.query.isNotEmpty() && scoped == null }
        if (naturalAppSearch != null) {
            resultRow(key = ResultListKeys.NATURAL_APP_SEARCH, contentType = "direct_action") {
                val isAiApp = com.pixel.intelligentsearch.core.bangs.AiAssistants.forBang(naturalAppSearch.bang) != null
                DirectActionRow(
                    title = if (isAiApp) "Ask ${naturalAppSearch.bang.name}" else "Search ${naturalAppSearch.bang.name}",
                    subtitle = naturalAppSearch.extractedQuery,
                    icon = if (isAiApp) Symbols.Filled.AutoAwesome else Symbols.Filled.Search,
                    gestures = Modifier.keyboardHighlight(s, ResultListKeys.NATURAL_APP_SEARCH, DirectActionRowShape)
                ) {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    launchNaturalAppSearch(context, s, naturalAppSearch)
                }
            }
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
                        launchSafeIntent(context, com.pixel.intelligentsearch.core.bangs.AiAssistants.launchIntent(context, answer.provider.assistant, aiContinuePrompt(answer)))
                    }
                )
            }
        } else if (aiOffer != null && question != null) {
            resultRow(key = ResultListKeys.ASK_AI, contentType = "direct_action") {
                AskAiRow(
                    aiOffer,
                    question,
                    modifier = Modifier.keyboardHighlight(s, ResultListKeys.ASK_AI, DirectActionRowShape),
                    onPhone = rememberAnswersOnPhone()
                ) {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    viewModel.askAi()
                }
            }
        }

        // At a Glance (full-width card): on expanded screens it lives in the spacious Detail Pane.
        if (uiState.query.isEmpty() && !isListDetail) {
            atAGlanceItems(glanceItems, highlight = { key -> Modifier.keyboardHighlight(s, key, GlanceRowShape) }) { hasStartedTyping = false }
        }

        if (bestMatch != null) {
            resultRow(key = ResultListKeys.BEST_MATCH, contentType = "best_match") {
                OverlayBestMatchCard(s, bestMatch)
            }
        }

        // What the user pinned, on the empty overlay; on expanded screens it lives in the Detail Pane alongside At a Glance.
        if (uiState.query.isEmpty() && !isListDetail && uiState.pinned.isNotEmpty()) {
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
                        imageVector = Symbols.AutoMirrored.Filled.TrendingUp,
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
                        .padding(horizontal = 24.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OverlaySectionLabel("Recent", inset = false)
                    if (distinctRecents.size >= 2) {
                        val clearAllDebounceKey = remember { Any() }
                        // Compact visual pill inside a 48dp touch height so the header stays airy and balanced.
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(16.dp))
                                .bouncyClickable(shape = RoundedCornerShape(16.dp)) {
                                    if (ClickDebouncer.canClick(key = clearAllDebounceKey)) {
                                        s.ui.takeRowAway { viewModel.clearSearchHistory() }
                                        showHistoryClearedSnackbar = true
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f), RoundedCornerShape(14.dp))
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f), RoundedCornerShape(14.dp))
                                    .padding(horizontal = 10.dp, vertical = 5.dp)
                            ) {
                                Icon(
                                    imageVector = Symbols.Outlined.DeleteSweep,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(15.dp)
                                )
                                Text(
                                    text = "Clear All",
                                    color = MaterialTheme.colorScheme.error,
                                    fontSize = 12.sp,
                                    fontFamily = GoogleSansFlex,
                                    fontWeight = FontWeight.SemiBold
                                )
                            }
                        }
                    }
                }
            }
            val recentCount = distinctRecents.size
            distinctRecents.forEachIndexed { index, recentQuery ->
                resultRow(key = ResultListKeys.recent(recentQuery), contentType = "recent_query") {
                    OverlayRecentSearchRow(
                        s = s,
                        recentQuery = recentQuery,
                        shape = segmentedCardShape(index, recentCount),
                        verticalPadding = 1.dp
                    )
                }
            }
        }

        if (uiState.mathResult != null) {
            resultRow(key = ResultListKeys.MATH, contentType = "math_result") {
                HighlightedCard(s, ResultListKeys.MATH) {
                    MathResultOneBox(
                        expression = uiState.query,
                        result = uiState.mathResult,
                        ansLine = uiState.mathAns,
                        earlier = earlierResultLabels,
                        onEarlier = { index ->
                            earlierResults.getOrNull(index)?.let { kept ->
                                // As a calculator's memory recall: the number the sum ends with gives way to it.
                                val text = com.pixel.intelligentsearch.core.search.CalculatorMemory.recall(s.ui.fieldText, kept.typed)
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

        val calendarEvents = if (uiState.query.isNotEmpty() && scoped == null) uiState.calendarEvents else emptyList()
        val playStoreQuery = playStoreSearchQuery(s)
        val fallbackWeb = fallbackWebQuery(
            query = uiState.query,
            searchWeb = settingsState.searchWeb,
            isScoped = scoped != null,
            suggestions = allDisplaySuggestions
        )
        val webSectionVisible = settingsState.searchWeb && uiState.query.isNotEmpty() &&
            (scoped == null || uiState.scopedFoundNothing()) &&
            (fallbackWeb != null || allDisplaySuggestions.isNotEmpty())

        for (sec in sortedResultSections) {
            when (sec) {
                "calendar" -> {
                    if (calendarEvents.isNotEmpty()) {
                        calendarResultItems(
                            events = calendarEvents,
                            is24Hour = viewModel.is24HourClock(),
                            torSelected = NetworkPolicy.isTorEngine(settingsState.searchEngine),
                            highlight = { event, shape -> Modifier.keyboardHighlight(s, ResultListKeys.calendarEvent(event), shape) },
                            onOpenExternalUrl = { url -> openCalendarExternalUrl(context, s, url) },
                            onOpened = { hasStartedTyping = false }
                        )
                    }
                }
                "apps" -> {
                    val isAppsEnabled = settingsState.searchApps
                    val displayApps = filteredApps
                    if (isAppsEnabled && displayApps.isNotEmpty()) {
                        resultRow(key = "apps_header", contentType = "section_label") { OverlaySectionLabel("Apps") }
                        resultRow(key = ResultListKeys.APPS_ROW, contentType = "apps_row") {
                            val appRowState = androidx.compose.foundation.lazy.rememberLazyListState()
                            val latestApps by rememberUpdatedState(displayApps)
                            // A highlighted app is scrolled into view along the row without reading highlightedKey in composition.
                            LaunchedEffect(s.ui, appRowState) {
                                snapshotFlow { s.ui.highlightedKey }
                                    .distinctUntilChanged()
                                    .collectLatest { key ->
                                        val appKey = key?.removePrefix(ResultListKeys.inRow(ResultListKeys.APPS_ROW, ""))
                                            ?.takeIf { key.startsWith(ResultListKeys.APPS_ROW + "/") } ?: return@collectLatest
                                        val order = latestApps.map(ResultListKeys::app)
                                        appRowState.scrollIntoView(appKey, isTowardEnd(appRowState, order, appKey), animationsOnState.value)
                                    }
                            }
                            LazyRow(state = appRowState, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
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
                    if (isAppsEnabled && uiState.query.isNotEmpty() && scoped == null && uiState.appShortcuts.isNotEmpty()) {
                        appShortcutResultItems(
                            s = s,
                            shortcuts = uiState.appShortcuts,
                            iconPack = settingsState.activeIconPack,
                            highlight = { shortcut, shape -> Modifier.keyboardHighlight(s, ResultListKeys.appShortcut(shortcut), shape) }
                        )
                    }
                }
                "android_settings" -> {
                    if (uiState.query.isNotEmpty() && distinctSettings.isNotEmpty()) {
                        val count = distinctSettings.size
                        resultRow(key = "android_settings_header", contentType = "section_label") { OverlaySectionLabel("Settings") }
                        distinctSettings.forEachIndexed { index, setting ->
                            val itemKey = ResultListKeys.setting(setting)
                            resultRow(key = itemKey, contentType = "android_setting") {
                                val shape = segmentedCardShape(index, count)
                                // App Info rows stand for an app, so they have no menu of their own.
                                val menuTarget = if (ResultKeys.setting(setting) != null) ResultMenuTarget.Setting(setting) else null
                                ResultMenuBox(s, menuTarget) { openMenu ->
                                    AndroidSettingRow(
                                        result = setting,
                                        iconPack = settingsState.activeIconPack,
                                        onLongClick = openMenu,
                                        modifier = Modifier
                                            .padding(horizontal = 16.dp)
                                            .padding(top = if (index == 0) 2.dp else 1.dp, bottom = if (index == count - 1) 6.dp else 1.dp)
                                            .background(MaterialTheme.colorScheme.raisedContainer, shape)
                                            .clip(shape)
                                            .keyboardHighlight(s, itemKey, shape)
                                    ) {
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
                }
                "web" -> {
                    // A search limited to one kind of result lists no past searches either, unless it found nothing:
                    // then what was typed ("@nasa") gets the web's suggestions like any other search.
                    if (webSectionVisible) {
                        val totalWebRows = (if (fallbackWeb != null) 1 else 0) + distinctSuggestions.size
                        resultRow(key = "web_header", contentType = "section_label") { OverlaySectionLabel("Web") }
                        if (fallbackWeb != null) {
                            resultRow(key = ResultListKeys.FALLBACK_WEB_SEARCH, contentType = "fallback_web") {
                                val shape = segmentedCardShape(0, totalWebRows)
                                FallbackWebSearchRow(
                                    query = fallbackWeb,
                                    providerName = s.searchProviderName,
                                    shape = shape,
                                    bottomGap = if (totalWebRows == 1) 6.dp else 1.dp,
                                    modifier = Modifier.keyboardHighlight(s, ResultListKeys.FALLBACK_WEB_SEARCH, shape)
                                ) {
                                    viewModel.confirmQuery()
                                    launchWebSearch(fallbackWeb)
                                }
                            }
                        }
                        val offset = if (fallbackWeb != null) 1 else 0
                        distinctSuggestions.forEachIndexed { idx, suggestion ->
                            val query = suggestion.query
                            val itemKey = ResultListKeys.suggestion(query)
                            resultRow(key = itemKey, contentType = "web_suggestion") {
                                val rowIndex = offset + idx
                                val shape = segmentedCardShape(rowIndex, totalWebRows)
                                val isRecent = recentSearchesLower.isNotEmpty() && query.lowercase(java.util.Locale.ROOT) in recentSearchesLower
                                val isHighlighted = remember(s.ui, itemKey) { derivedStateOf { s.ui.highlightedKey == itemKey } }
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
                                        shape = shape,
                                        verticalPadding = 1.dp,
                                        onLongClick = openMenu,
                                        highlighted = { isHighlighted.value },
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
                    if (isContactsEnabled && displayContacts.isNotEmpty()) {
                        val count = displayContacts.size
                        resultRow(key = "contacts_header", contentType = "section_label") { OverlaySectionLabel("Contacts") }
                        displayContacts.forEachIndexed { index, contact ->
                            val itemKey = ResultListKeys.contact(contact)
                            resultRow(key = itemKey, contentType = "contact") {
                                val shape = segmentedCardShape(index, count)
                                val isDirectCall = settingsState.contactDirectCall
                                val menuTarget = if (ResultKeys.contact(contact) != null) ResultMenuTarget.Contact(contact) else null
                                ResultMenuBox(s, menuTarget) { openMenu ->
                                    val contactActions = remember(contact, s.contactActionTargets) {
                                        ContactActions.forContact(contact, s.contactActionTargets)
                                    }
                                    val personHub = s.personHubFor(contact)
                                    // Keep PersonHubSection & quick contact actions outside the header's Direct-Call
                                    // clickable area so off-target composer/badge taps never accidentally dial, and
                                    // give the inline reply composer full card width on 360dp / large-font displays.
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp)
                                            .padding(top = if (index == 0) 2.dp else 1.dp, bottom = if (index == count - 1) 6.dp else 1.dp)
                                            .background(MaterialTheme.colorScheme.raisedContainer, shape)
                                            .clip(shape)
                                            .keyboardHighlight(s, itemKey, shape)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .moreOptions(openMenu)
                                                .expressiveRowClickable(onLongClick = openMenu) {
                                                    hasStartedTyping = false
                                                    focusManager.clearFocus(force = true)
                                                    keyboardController?.hide()
                                                    viewModel.recordOpened(contact)
                                                    ContactActions.open(context, contact, isDirectCall)
                                                }
                                                .padding(
                                                    start = 16.dp,
                                                    end = 16.dp,
                                                    top = 12.dp,
                                                    bottom = if (personHub != null || contactActions.isNotEmpty()) 6.dp else 12.dp
                                                ),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            ContactAvatar(contact, 40.dp) {
                                                Box(modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
                                                    Icon(imageVector = Symbols.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(14.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(contact.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                Text(contact.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (contactActions.isEmpty() && contact.phoneNumber.isNotBlank()) {
                                                IconButton(
                                                    onClick = {
                                                        hasStartedTyping = false
                                                        focusManager.clearFocus(force = true)
                                                        keyboardController?.hide()
                                                        viewModel.recordOpened(contact)
                                                        launchSafeIntent(context, ContactActions.callIntent(contact.phoneNumber))
                                                    }
                                                ) {
                                                    Icon(imageVector = Symbols.Filled.Call, contentDescription = "Call ${contact.name}", tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
                                                }
                                            }
                                        }
                                        if (personHub != null) {
                                            PersonHubSection(
                                                hub = personHub,
                                                s = s,
                                                defaultExpanded = false,
                                                modifier = Modifier.padding(
                                                    start = 16.dp,
                                                    end = 16.dp,
                                                    bottom = if (contactActions.isNotEmpty()) 2.dp else 8.dp
                                                )
                                            ) {
                                                hasStartedTyping = false
                                                viewModel.recordOpened(contact)
                                            }
                                        }
                                        if (contactActions.isNotEmpty()) {
                                            ContactActionButtons(
                                                contactActions,
                                                settingsState.activeIconPack,
                                                Modifier.padding(start = 66.dp, end = 12.dp, bottom = 8.dp)
                                            ) {
                                                hasStartedTyping = false
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                                viewModel.recordOpened(contact)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                "files" -> {
                    val isFilesEnabled = settingsState.searchFiles
                    val fileTypeFilter = uiState.fileTypeFilter
                    if (!isFilesEnabled && scoped == null && namesDocumentBeforeSetup(uiState.query, s.prefs)) {
                        resultRow(key = "choose_folder", contentType = "direct_action") { ChooseFolderRow(s) }
                    }
                    // A type named in the query shows its chip even before (or without) any file of that type.
                    if (isFilesEnabled && (displayFiles.isNotEmpty() || fileTypeFilter != null)) {
                        resultRow(key = "files_header", contentType = "section_label") { OverlaySectionLabel("Files") }
                        if (fileTypeFilter != null) {
                            resultRow(key = ResultListKeys.FILE_TYPE_FILTER, contentType = "file_type_filter") {
                                FileTypeFilterChip(
                                    fileTypeFilter,
                                    onRemove = viewModel::clearFileTypeFilter,
                                    highlight = Modifier.keyboardHighlight(s, ResultListKeys.FILE_TYPE_FILTER, FileTypeFilterChipShape)
                                )
                            }
                        }
                        if (uiState.fileSearchCameUpEmpty()) {
                            resultRow(key = "choose_folder", contentType = "direct_action") { ChooseFolderRow(s) }
                        }
                        val count = displayFiles.size
                        displayFiles.forEachIndexed { index, file ->
                            val itemKey = ResultListKeys.file(file)
                            resultRow(key = itemKey, contentType = "file") {
                                val shape = segmentedCardShape(index, count)
                                ResultMenuBox(s, ResultMenuTarget.File(file)) { openMenu ->
                                    val canQuickLook = com.pixel.intelligentsearch.core.files.FileTextExtractor.isQuickLookSupported(file)
                                    val place = remember { ResultPlace() }
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp)
                                            .padding(top = if (index == 0) 2.dp else 1.dp, bottom = if (index == count - 1) 6.dp else 1.dp)
                                            .then(place.modifier)
                                            .background(MaterialTheme.colorScheme.raisedContainer, shape)
                                            .clip(shape)
                                            .keyboardHighlight(s, itemKey, shape)
                                    ) {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .moreOptions(openMenu)
                                                .expressiveRowClickable(onLongClick = openMenu) {
                                                    hasStartedTyping = false
                                                    focusManager.clearFocus(force = true)
                                                    keyboardController?.hide()
                                                    viewModel.recordOpened(file)
                                                    openFileResult(context, s.prefs, file)
                                                }
                                                .padding(
                                                    start = 16.dp,
                                                    end = if (canQuickLook) 6.dp else 16.dp,
                                                    top = if (canQuickLook) 8.dp else 10.dp,
                                                    bottom = if (file.contentSnippet != null) 4.dp else if (canQuickLook) 8.dp else 10.dp
                                                ),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            FileResultPicture(s, file) {
                                                Box(modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(14.dp)), contentAlignment = Alignment.Center) {
                                                    Icon(imageVector = Symbols.AutoMirrored.Filled.InsertDriveFile, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                                }
                                            }
                                            Spacer(modifier = Modifier.width(14.dp))
                                            Column(modifier = Modifier.weight(1f)) {
                                                Text(file.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                                val locLabel = buildString {
                                                    append(fileLocationLabel(file))
                                                    if (file.matchedPage > 0) append(" · Page ${file.matchedPage}")
                                                }
                                                Text(locLabel, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            }
                                            if (canQuickLook) {
                                                IconButton(
                                                    onClick = {
                                                        focusManager.clearFocus(force = true)
                                                        keyboardController?.hide()
                                                        s.ui.openQuickLook(file, place)
                                                    }
                                                ) {
                                                    Icon(
                                                        imageVector = Symbols.Outlined.Visibility,
                                                        contentDescription = "Quick Look ${file.name}",
                                                        tint = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.size(20.dp)
                                                    )
                                                }
                                            }
                                        }
                                        val snippet = file.contentSnippet
                                        if (!snippet.isNullOrBlank()) {
                                            val scheme = MaterialTheme.colorScheme
                                            val styledSnippet = remember(snippet, scheme.primaryContainer, scheme.onPrimaryContainer) {
                                                formatFtsSnippet(snippet, scheme.primaryContainer, scheme.onPrimaryContainer)
                                            }
                                            Box(
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(start = 16.dp, end = 16.dp, bottom = 10.dp)
                                                    .clip(RoundedCornerShape(12.dp))
                                                    .background(scheme.surfaceContainerLow)
                                                    .then(
                                                        if (canQuickLook) {
                                                            Modifier.bouncyClickable(shape = RoundedCornerShape(12.dp)) {
                                                                focusManager.clearFocus(force = true)
                                                                keyboardController?.hide()
                                                                s.ui.openQuickLook(file, place)
                                                            }
                                                        } else Modifier
                                                    )
                                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                                            ) {
                                                Text(
                                                    text = styledSnippet,
                                                    style = MaterialTheme.typography.bodySmall,
                                                    color = scheme.onSurfaceVariant,
                                                    maxLines = 2,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Secondary 1-tap Google Play Store fallback after the main sections when zero local matches exist.
        if (playStoreQuery != null) {
            resultRow(key = "play_store_header", contentType = "section_label") {
                OverlaySectionLabel("Google Play")
            }
            resultRow(key = ResultListKeys.PLAY_STORE_SEARCH, contentType = "play_store_search") {
                val shape = segmentedCardShape(0, 1)
                PlayStoreSearchRow(
                    query = playStoreQuery,
                    shape = shape,
                    modifier = Modifier.keyboardHighlight(s, ResultListKeys.PLAY_STORE_SEARCH, shape)
                ) {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    launchPlayStoreSearch(context, s, playStoreQuery)
                }
            }
        }

        // Search Your Notifications: matching notifications after the phone's other results.
        if (uiState.query.isNotEmpty()) notificationResultItems(
            hits = notificationHits,
            iconPack = settingsState.activeIconPack,
            highlight = { entry, shape -> Modifier.keyboardHighlight(s, ResultListKeys.notification(entry), shape) },
            onClearDismissed = viewModel::clearDismissedNotifications
        ) { hasStartedTyping = false }

        // Clean zero-results empty state when nothing matches locally or online.
        val showEmptyState = isSearchResultsEmpty(
            query = uiState.query,
            isScoped = scoped != null,
            hasBestMatch = bestMatch != null,
            hasAiSection = hasAiAnswer || (aiOffer != null && question != null),
            hasMath = uiState.mathResult != null,
            hasAnswer = liveAnswer != null || instantAnswer != null || miniInstrument != null,
            hasSystemCard = compoundModeRequest != null || systemToggle != null || volumeSlider != null,
            hasDirectActions = uiState.directActions.isNotEmpty(),
            hasSpelling = uiState.spellingSuggestion != null,
            hasApps = settingsState.searchApps && filteredApps.isNotEmpty(),
            hasSettings = uiState.androidSettings.isNotEmpty(),
            hasContacts = settingsState.searchContacts && filteredContacts.isNotEmpty(),
            hasFiles = settingsState.searchFiles && (filteredFiles.isNotEmpty() || uiState.fileTypeFilter != null),
            hasNotifications = notificationHits.isNotEmpty(),
            hasWebRows = webSectionVisible,
            hasNaturalAppSearch = naturalAppSearch != null,
            hasCalendarEvents = calendarEvents.isNotEmpty(),
            hasAppShortcuts = settingsState.searchApps && uiState.query.isNotEmpty() && scoped == null && uiState.appShortcuts.isNotEmpty(),
            hasPlayStoreSearch = playStoreQuery != null
        )
        if (showEmptyState) {
            resultRow(key = ResultListKeys.EMPTY_STATE, contentType = "empty_state") {
                OverlayEmptyResultsCard(
                    query = uiState.query.trim(),
                    webSearchEnabled = settingsState.searchWeb,
                    onOpenSearchSources = {
                        hasStartedTyping = false
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                        onOpenSettings(SEARCH_SOURCES_PAGE)
                    }
                )
            }
        }
    }
}

/** Isolated slot for streaming AI answers so ~30fps chunk updates recompose only this row, not the entire overlay or results list. */
@Composable
internal fun AiAnswerSlot(
    s: OverlayScope,
    modifier: Modifier = Modifier,
    expandedByDefault: Boolean = false,
    onOpenSettings: (String) -> Unit,
    onOpenAssistant: (com.pixel.intelligentsearch.core.ai.AiAnswerState) -> Unit
) {
    val aiAnswer by s.viewModel.aiAnswerState.collectAsStateWithLifecycle()
    val fallbackProvider by s.viewModel.fallbackAiProvider.collectAsStateWithLifecycle()
    val currentAnswer = aiAnswer ?: return
    HighlightedCard(s, ResultListKeys.AI_ANSWER) {
        AiAnswerCard(
            state = currentAnswer,
            model = rememberAiModel(currentAnswer.provider),
            modifier = modifier,
            expandedByDefault = expandedByDefault,
            fallbackProvider = fallbackProvider,
            onOpenSettings = onOpenSettings,
            onRetry = { s.viewModel.askAi() },
            onCancel = s.viewModel::cancelAi,
            onTryFallback = s.viewModel::askAiWithProvider,
            onOpenUrl = s.openWebAddress,
            onFollowUp = s.viewModel::askAiFollowUp,
            onContinue = { onOpenAssistant(currentAnswer) }
        )
    }
}

@Composable
private fun UnconfirmedQueryBanner(
    query: String,
    providerName: String,
    webSearchEnabled: Boolean,
    canLookUpOnline: Boolean,
    onSearchWeb: () -> Unit,
    onConfirmOnline: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp)
            .testTag(UNCONFIRMED_QUERY_BANNER_TAG),
        shape = RoundedCornerShape(20.dp),
        color = scheme.secondaryContainer.copy(alpha = 0.78f),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f))
    ) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(
                    imageVector = Symbols.Outlined.PrivacyTip,
                    contentDescription = null,
                    tint = scheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp)
                )
                Text(
                    text = "On-Device Results Only",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSecondaryContainer
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Confirm to search online or fetch live answers for “${query.trim()}”.",
                style = MaterialTheme.typography.bodySmall,
                color = scheme.onSecondaryContainer.copy(alpha = 0.85f),
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            if (webSearchEnabled || canLookUpOnline) {
                Spacer(modifier = Modifier.height(8.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (webSearchEnabled) {
                        AssistChip(
                            onClick = onSearchWeb,
                            label = { Text("Search $providerName", fontFamily = GoogleSansFlex, fontWeight = FontWeight.Medium) },
                            leadingIcon = { Icon(Symbols.Filled.Search, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = scheme.primaryContainer,
                                labelColor = scheme.onPrimaryContainer,
                                leadingIconContentColor = scheme.onPrimaryContainer
                            ),
                            border = null,
                            shape = RoundedCornerShape(16.dp)
                        )
                    }
                    if (canLookUpOnline) {
                        AssistChip(
                            onClick = onConfirmOnline,
                            label = { Text("Look Up Online", fontFamily = GoogleSansFlex, fontWeight = FontWeight.Medium) },
                            leadingIcon = { Icon(Symbols.Outlined.TravelExplore, contentDescription = null, modifier = Modifier.size(16.dp)) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = scheme.surfaceContainerHighest,
                                labelColor = scheme.onSurface,
                                leadingIconContentColor = scheme.primary
                            ),
                            border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f)),
                            shape = RoundedCornerShape(16.dp)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FallbackWebSearchRow(
    query: String,
    providerName: String,
    shape: androidx.compose.ui.graphics.Shape,
    bottomGap: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 2.dp, bottom = bottomGap)
            .background(scheme.raisedContainer, shape)
            .clip(shape)
            .then(modifier)
            .testTag(FALLBACK_WEB_ROW_TAG)
            .expressiveRowClickable(onClick = onClick)
            .padding(start = 10.dp, end = 14.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(SUGGESTION_LEADING_SIZE)
                .background(scheme.primaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Symbols.Filled.Search,
                contentDescription = null,
                tint = scheme.onPrimaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(12.dp))
        Text(
            text = "Search $providerName for “$query”",
            color = scheme.onSurface,
            fontSize = 15.sp,
            fontWeight = FontWeight.Medium,
            fontFamily = GoogleSansFlex,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Icon(
            imageVector = Symbols.AutoMirrored.Filled.ArrowForward,
            contentDescription = null,
            tint = scheme.primary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun PlayStoreSearchRow(
    query: String,
    shape: androidx.compose.ui.graphics.Shape,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .background(scheme.raisedContainer, shape)
            .clip(shape)
            .then(modifier)
            .testTag(PLAY_STORE_ROW_TAG)
            .expressiveRowClickable(onClick = onClick)
            .padding(start = 12.dp, end = 16.dp, top = 12.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(scheme.secondaryContainer, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Symbols.Outlined.InstallMobile,
                contentDescription = null,
                tint = scheme.onSecondaryContainer,
                modifier = Modifier.size(20.dp)
            )
        }
        Spacer(modifier = Modifier.width(14.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = "Search Google Play for “$query”",
                color = scheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                fontFamily = GoogleSansFlex,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "Find and install apps",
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
            tint = scheme.primary,
            modifier = Modifier.size(18.dp)
        )
    }
}

@Composable
private fun OverlayEmptyResultsCard(
    query: String,
    webSearchEnabled: Boolean,
    onOpenSearchSources: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
            .testTag(EMPTY_RESULTS_TAG),
        shape = RoundedCornerShape(24.dp),
        color = scheme.raisedContainer,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.20f))
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = Symbols.Outlined.SearchOff,
                contentDescription = null,
                tint = scheme.onSurfaceVariant,
                modifier = Modifier.size(36.dp)
            )
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = "No results for “$query”",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = scheme.onSurface,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = if (webSearchEnabled) {
                    "Try a different spelling or enable more search sources."
                } else {
                    "Web search is off. Enable more sources in Search Sources."
                },
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            Spacer(modifier = Modifier.height(12.dp))
            AssistChip(
                onClick = onOpenSearchSources,
                label = { Text("Open Search Sources", fontFamily = GoogleSansFlex, fontWeight = FontWeight.Medium) },
                leadingIcon = { Icon(Symbols.Outlined.Settings, contentDescription = null, modifier = Modifier.size(16.dp)) },
                colors = AssistChipDefaults.assistChipColors(
                    containerColor = scheme.primaryContainer,
                    labelColor = scheme.onPrimaryContainer,
                    leadingIconContentColor = scheme.onPrimaryContainer
                ),
                border = null,
                shape = RoundedCornerShape(16.dp)
            )
        }
    }
}

/** The tap-through answer card for [instantAnswer] (a conversion, a word, an address, the date, time or weather). */
@Composable
internal fun OverlayInstantAnswer(s: OverlayScope, instantAnswer: InstantAnswer) {
    val context = LocalContext.current
    val focusManager = androidx.compose.ui.platform.LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    when (instantAnswer.iconType) {
        "conversion" -> {
            ConversionOneBox(conversionText = instantAnswer.title)
        }
        "currency" -> {
            val fx = instantAnswer.currencyInstrument
            if (fx != null) {
                CurrencyStepperCard(
                    data = fx,
                    onFeedIntoCalculator = { expr ->
                        s.ui.textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                            text = expr,
                            selection = androidx.compose.ui.text.TextRange(expr.length)
                        )
                        s.viewModel.onQueryChanged(expr)
                        s.viewModel.setCalculatorKeyboard(true)
                    },
                    onCopiedText = s.viewModel::suppressCopiedText
                )
            } else {
                ConversionOneBox(
                    conversionText = instantAnswer.title,
                    ratesLabel = instantAnswer.subtitle,
                    header = "CURRENCY CONVERSION",
                    clipLabel = "Currency Conversion"
                )
            }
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
                onClick = if (s.settingsState.searchWeb) { { s.launchWebSearch(s.resultsUiState.query) } } else null
            )
        }
        "weather", "time" -> {
            val wc = instantAnswer.worldClockInstrument
            if (instantAnswer.iconType == "time" && wc != null) {
                WorldClockOverlapCard(
                    data = wc,
                    is24Hour = s.viewModel.is24HourClock(),
                    onCloseKeyboard = {
                        s.ui.hasStartedTyping = false
                        focusManager.clearFocus(force = true)
                        keyboardController?.hide()
                    }
                )
            } else {
                val clickAction: (() -> Unit)? = when {
                    instantAnswer.iconType == "time" -> {
                        {
                            s.ui.hasStartedTyping = false
                            focusManager.clearFocus(force = true)
                            keyboardController?.hide()
                            launchSafeIntent(context, Intent(android.provider.AlarmClock.ACTION_SHOW_ALARMS))
                        }
                    }
                    s.settingsState.searchWeb -> {
                        {
                            s.ui.hasStartedTyping = false
                            s.launchWebSearch(s.resultsUiState.webQueryFor(s.resultsUiState.query))
                        }
                    }
                    else -> null
                }
                TimeWeatherOneBox(
                    title = instantAnswer.title,
                    subtitle = instantAnswer.subtitle,
                    iconType = instantAnswer.iconType,
                    onClick = clickAction
                )
            }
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
                trailingIcon = if (address != null) Symbols.Filled.ContentCopy else null,
                // Copied in place: the answer stays up to read.
                onClick = address?.let { { com.pixel.intelligentsearch.core.ui.copyAnswerText(context, it, "Address") } }
            )
        }
        "random" -> {
            OverlayRandomInstantAnswer(
                query = s.resultsUiState.query,
                initialAnswer = instantAnswer
            )
        }
        else -> {
            TimeWeatherOneBox(
                title = instantAnswer.title,
                subtitle = instantAnswer.subtitle,
                iconType = "info",
                onClick = if (s.settingsState.searchWeb) { { s.launchWebSearch(s.resultsUiState.query) } } else null
            )
        }
    }
}

/**
 * Displays a random chance answer card with inline re-roll state keyed on [query] and [initialAnswer].
 * Tapping the inline action draws a fresh outcome from [randomAnswers] without re-submitting the query.
 */
@Composable
internal fun OverlayRandomInstantAnswer(
    query: String,
    initialAnswer: InstantAnswer,
    modifier: Modifier = Modifier,
    randomAnswers: com.pixel.intelligentsearch.core.answers.RandomAnswers = remember {
        com.pixel.intelligentsearch.core.answers.RandomAnswers()
    }
) {
    val kind = remember(query, initialAnswer.subtitle, randomAnswers) {
        randomAnswers.kindOf(query) ?: com.pixel.intelligentsearch.core.answers.RandomAnswers.kindFromSubtitle(initialAnswer.subtitle)
    }
    var currentTitle by remember(query, initialAnswer) { mutableStateOf(initialAnswer.title) }
    var currentSubtitle by remember(query, initialAnswer) { mutableStateOf(initialAnswer.subtitle) }
    var rerollTick by remember(query, initialAnswer) { mutableIntStateOf(0) }

    RandomOneBox(
        title = currentTitle,
        subtitle = currentSubtitle,
        actionLabel = kind.actionLabel,
        rerollTick = rerollTick,
        onReroll = {
            val fresh = randomAnswers.reroll(query)
            if (fresh != null) {
                currentTitle = fresh.title
                currentSubtitle = fresh.subtitle
                rerollTick++
            }
        },
        modifier = modifier
    )
}

/**
 * Formats an FTS5 snippet containing private-use highlight delimiters (`\uE001`..`\uE002`) into an
 * [androidx.compose.ui.text.AnnotatedString] with bold primary-container spans, safely stripping unmatched markers.
 */
internal fun formatFtsSnippet(
    snippet: String,
    highlightBg: androidx.compose.ui.graphics.Color,
    highlightFg: androidx.compose.ui.graphics.Color
): androidx.compose.ui.text.AnnotatedString = androidx.compose.ui.text.buildAnnotatedString {
    val markStart = com.pixel.intelligentsearch.core.files.FileContentIndex.SNIPPET_MARK_START
    val markEnd = com.pixel.intelligentsearch.core.files.FileContentIndex.SNIPPET_MARK_END
    val endStr = markEnd.toString()
    val startStr = markStart.toString()
    var cursor = 0
    while (cursor < snippet.length) {
        val start = snippet.indexOf(markStart, cursor)
        if (start < 0) {
            append(snippet.substring(cursor).replace(endStr, ""))
            break
        }
        if (start > cursor) {
            append(snippet.substring(cursor, start).replace(endStr, ""))
        }
        val end = snippet.indexOf(markEnd, start + 1)
        if (end < 0) {
            append(snippet.substring(start + 1).replace(startStr, ""))
            break
        }
        val match = snippet.substring(start + 1, end)
        if (match.isNotEmpty()) {
            pushStyle(
                androidx.compose.ui.text.SpanStyle(
                    fontWeight = FontWeight.Bold,
                    background = highlightBg,
                    color = highlightFg
                )
            )
            append(match)
            pop()
        }
        cursor = end + 1
    }
}
