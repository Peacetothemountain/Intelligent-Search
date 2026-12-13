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
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pixel.intelligentsearch.core.data.*
import com.pixel.intelligentsearch.core.theme.GoogleSansFlex
import com.pixel.intelligentsearch.core.ui.MathResultOneBox
import com.pixel.intelligentsearch.core.ui.ConversionOneBox
import com.pixel.intelligentsearch.core.ui.DictionaryOneBox
import com.pixel.intelligentsearch.core.ui.UrlNavigationOneBox
import com.pixel.intelligentsearch.core.ui.TimeWeatherOneBox
import com.pixel.intelligentsearch.core.ui.RandomOneBox

/** Test tag on the dedicated fallback `"Search [Provider] for «query»"` row. */
internal const val FALLBACK_WEB_ROW_TAG = "fallback_web_search_row"

/** Test tag on the privacy confirmation banner for externally seeded queries. */
internal const val UNCONFIRMED_QUERY_BANNER_TAG = "unconfirmed_query_banner"

/** Test tag on the zero-state 1-tap scope & quick mode pill bar. */
internal const val SCOPE_QUICK_BAR_TAG = "scope_quick_bar"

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

/**
 * Picks up to two inline trailing actions for compact contact list rows (Call + Message, or Email if no phone),
 * reserving multi-app chat chips for Best Match, Detail Pane, and Long-Press Menu.
 */
internal fun compactContactRowActions(actions: List<ContactAction>): List<ContactAction> {
    val primary = actions.filter { it.kind == ContactActionKind.CALL || it.kind == ContactActionKind.MESSAGE }
    if (primary.isNotEmpty()) return primary.take(2)
    return actions.filter { it.kind == ContactActionKind.EMAIL }.take(1)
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
    hasWebRows: Boolean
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
    !hasWebRows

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
    // Snap back to the top of the list whenever the query changes so new top results are never scrolled offscreen.
    LaunchedEffect(uiState.query) {
        if (!searchResultsListState.isScrollInProgress &&
            (searchResultsListState.firstVisibleItemIndex != 0 || searchResultsListState.firstVisibleItemScrollOffset != 0)
        ) {
            searchResultsListState.scrollToItem(0)
        }
    }
    // Dismiss the soft keyboard as soon as the user drags the results list, leaving programmatic keyboard-nav scrolls intact.
    val dismissKeyboardOnScroll = remember(focusManager, keyboardController, s.ui) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (source == NestedScrollSource.UserInput && kotlin.math.abs(available.y) > 0.5f) {
                    if (!s.ui.isKeyboardDismissedByUser) {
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
                val order = rows.map { it.first().listKey }
                searchResultsListState.scrollIntoView(stop.listKey, isTowardEnd(searchResultsListState, order, stop.listKey), animationsOnState.value)
            }
    }
    val glanceItems = s.glanceItems
    val notificationHits = s.notificationHits
    val queryConfirmed = s.queryConfirmed
    val isListDetail = s.isListDetail
    val selfPackage = context.packageName
    val predictedApps = remember(uiState.recentApps, uiState.allApps, settingsState.hiddenApps, selfPackage) {
        (uiState.recentApps.ifEmpty { uiState.allApps })
            .filter { it.packageName != selfPackage && it.packageName !in settingsState.hiddenApps }
            .distinctBy { Triple(it.packageName, it.activityName, it.userHandle) }
            .take(8)
    }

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
        if (!queryConfirmed && uiState.query.isNotBlank()) {
            resultRow(key = ResultListKeys.UNCONFIRMED_QUERY_BANNER, contentType = "unconfirmed_query_banner") {
                UnconfirmedQueryBanner(
                    query = uiState.query,
                    providerName = s.searchProviderName,
                    webSearchEnabled = settingsState.searchWeb,
                    canLookUpOnline = settingsState.searchWeb && !NetworkPolicy.isTorEngine(settingsState.searchEngine),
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

        // Zero-state 1-tap scope & quick mode pill bar so @Contacts, #Files, >Settings, !Bangs, and =Calc are discoverable.
        if (uiState.query.isEmpty()) {
            resultRow(key = ResultListKeys.SCOPE_QUICK_BAR, contentType = "scope_quick_bar") {
                ZeroStateScopeQuickBar(
                    searchContacts = settingsState.searchContacts,
                    searchFiles = settingsState.searchFiles,
                    searchWeb = settingsState.searchWeb,
                    searchCalculator = settingsState.searchCalculator,
                    onPickPrefix = { prefix ->
                        sensoryEngine.tick(view)
                        viewModel.setCalculatorKeyboard(false)
                        textFieldValue = androidx.compose.ui.text.input.TextFieldValue(
                            text = prefix,
                            selection = androidx.compose.ui.text.TextRange(prefix.length)
                        )
                        hasStartedTyping = true
                        s.ui.isKeyboardDismissedByUser = false
                        viewModel.onQueryChanged(prefix)
                        try {
                            s.focusRequester.requestFocus()
                        } catch (_: Exception) {}
                        keyboardController?.show()
                    },
                    onOpenCalculator = {
                        sensoryEngine.tick(view)
                        s.ui.isKeyboardDismissedByUser = true
                        keyboardController?.hide()
                        viewModel.setCalculatorKeyboard(true)
                    }
                )
            }
        }

        // Zero-state predicted apps row when Quick App Panel is disabled or recents are empty, eliminating blank voids.
        if (uiState.query.isEmpty() && settingsState.searchApps &&
            (!settingsState.quickSearchHorizontal || distinctRecents.isEmpty()) &&
            predictedApps.isNotEmpty()
        ) {
            resultRow(key = "header_predicted_apps", contentType = "recent_label") {
                OverlaySectionLabel("Suggested Apps")
            }
            resultRow(key = ResultListKeys.PREDICTED_APPS_ROW, contentType = "apps_row") {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp)
                        .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f), GROUP_SINGLE_SHAPE)
                        .clip(GROUP_SINGLE_SHAPE)
                ) {
                    LazyRow(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
                        horizontalArrangement = Arrangement.Start
                    ) {
                        uniqueItems(predictedApps, key = { app -> "pred_${ResultListKeys.app(app)}" }, contentType = { "app_item" }) { app ->
                            val iconKey = LaunchIconKeys.app(app)
                            ResultMenuBox(s, ResultMenuTarget.App(app)) { openMenu ->
                                AppGridItem(
                                    app,
                                    settingsState.activeIconPack,
                                    launchIcon = LaunchIconTarget(launchIcons, iconKey),
                                    onLongClick = openMenu
                                ) { performAppLaunch(app, LaunchSource.tap(iconKey)) }
                            }
                        }
                    }
                }
            }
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
                        .padding(horizontal = 24.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OverlaySectionLabel("Recent", inset = false)
                    if (distinctRecents.size >= 2) {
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
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            ) {
                                Icon(
                                    imageVector = Symbols.Outlined.DeleteSweep,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                    modifier = Modifier.size(16.dp)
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
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 4.dp)
                                    .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f), GROUP_SINGLE_SHAPE)
                                    .clip(GROUP_SINGLE_SHAPE)
                            ) {
                                LazyRow(state = appRowState, modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp)) {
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
                }
                "android_settings" -> {
                    if (uiState.query.isNotEmpty() && uiState.androidSettings.isNotEmpty()) {
                        val distinctSettings = uiState.androidSettings.distinctBy(ResultListKeys::setting)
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
                                        trailingContent = if (isListDetail) {
                                            { DetailPreviewButton(setting.title, selected = s.ui.previewedKey == itemKey) { s.ui.previewedKey = itemKey } }
                                        } else null,
                                        modifier = Modifier
                                            .padding(horizontal = 16.dp)
                                            .padding(top = if (index == 0) 2.dp else 1.dp, bottom = if (index == count - 1) 6.dp else 1.dp)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f), shape)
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
                        val distinctSuggestions = allDisplaySuggestions.distinctBy { it.query }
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
                                    modifier = Modifier.keyboardHighlight(s, ResultListKeys.FALLBACK_WEB_SEARCH, shape),
                                    trailingContent = if (isListDetail) {
                                        {
                                            DetailPreviewButton(fallbackWeb, selected = s.ui.previewedKey == ResultListKeys.FALLBACK_WEB_SEARCH) {
                                                s.ui.previewedKey = ResultListKeys.FALLBACK_WEB_SEARCH
                                            }
                                        }
                                    } else null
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
                                        },
                                        trailingContent = if (isListDetail) {
                                            { DetailPreviewButton(query, selected = s.ui.previewedKey == itemKey) { s.ui.previewedKey = itemKey } }
                                        } else null
                                    )
                                }
                            }
                        }
                    }
                }
                "contacts" -> {
                    val isContactsEnabled = settingsState.searchContacts
                    val displayContacts = filteredContacts.distinctBy(ResultListKeys::contact)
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
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp)
                                            .padding(top = if (index == 0) 2.dp else 1.dp, bottom = if (index == count - 1) 6.dp else 1.dp)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f), shape)
                                            .clip(shape)
                                            .keyboardHighlight(s, itemKey, shape)
                                            .moreOptions(openMenu)
                                            .expressiveRowClickable(onLongClick = openMenu) {
                                                hasStartedTyping = false
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                                viewModel.recordOpened(contact)
                                                ContactActions.open(context, contact, isDirectCall)
                                            }
                                            .padding(start = 16.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        ContactAvatar(contact, 40.dp) {
                                            Box(modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.surfaceContainerHighest, CircleShape), contentAlignment = Alignment.Center) {
                                                Icon(imageVector = Symbols.Filled.Person, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                            }
                                        }
                                        Spacer(modifier = Modifier.width(14.dp))
                                        val compactActions = remember(contact, s.contactActionTargets) {
                                            compactContactRowActions(ContactActions.forContact(contact, s.contactActionTargets))
                                        }
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(contact.name, color = MaterialTheme.colorScheme.onSurface, fontSize = 16.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                            Text(contact.detail, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        // Compact trailing Call + Message icon buttons (~60dp row height); multi-app chat
                                        // chips remain on Best Match, Detail Pane, and Long-Press Menu.
                                        if (compactActions.isNotEmpty()) {
                                            compactActions.forEach { action ->
                                                IconButton(
                                                    onClick = {
                                                        hasStartedTyping = false
                                                        focusManager.clearFocus(force = true)
                                                        keyboardController?.hide()
                                                        viewModel.recordOpened(contact)
                                                        launchSafeIntent(context, Intent(action.intent))
                                                    },
                                                    modifier = Modifier.semantics { contentDescription = action.contentDescription }
                                                ) {
                                                    ContactActionIcon(action, settingsState.activeIconPack, MaterialTheme.colorScheme.onSurfaceVariant, 20.dp)
                                                }
                                            }
                                        } else if (contact.phoneNumber.isNotBlank()) {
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
                                        if (isListDetail) {
                                            DetailPreviewButton(contact.name, selected = s.ui.previewedKey == itemKey) { s.ui.previewedKey = itemKey }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                "files" -> {
                    val isFilesEnabled = settingsState.searchFiles
                    val displayFiles = filteredFiles.distinctBy(ResultListKeys::file)
                    val fileTypeFilter = uiState.fileTypeFilter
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
                        val count = displayFiles.size
                        displayFiles.forEachIndexed { index, file ->
                            val itemKey = ResultListKeys.file(file)
                            resultRow(key = itemKey, contentType = "file") {
                                val shape = segmentedCardShape(index, count)
                                ResultMenuBox(s, ResultMenuTarget.File(file)) { openMenu ->
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 16.dp)
                                            .padding(top = if (index == 0) 2.dp else 1.dp, bottom = if (index == count - 1) 6.dp else 1.dp)
                                            .background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.88f), shape)
                                            .clip(shape)
                                            .keyboardHighlight(s, itemKey, shape)
                                            .moreOptions(openMenu)
                                            .expressiveRowClickable(onLongClick = openMenu) {
                                                hasStartedTyping = false
                                                focusManager.clearFocus(force = true)
                                                keyboardController?.hide()
                                                viewModel.recordOpened(file)
                                                openFileResult(context, s.prefs, file)
                                            }
                                            .padding(start = 16.dp, end = if (isListDetail) 6.dp else 16.dp, top = 12.dp, bottom = 12.dp),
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
                                            Text(fileLocationLabel(file), color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 12.sp, fontFamily = GoogleSansFlex, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                        if (isListDetail) {
                                            DetailPreviewButton(file.name, selected = s.ui.previewedKey == itemKey) { s.ui.previewedKey = itemKey }
                                        }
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
            hits = notificationHits,
            iconPack = settingsState.activeIconPack,
            highlight = { entry, shape -> Modifier.keyboardHighlight(s, ResultListKeys.notification(entry), shape) },
            trailingContent = if (isListDetail) {
                { entry ->
                    val itemKey = ResultListKeys.notification(entry)
                    DetailPreviewButton(entry.title.ifBlank { entry.appLabel }, selected = s.ui.previewedKey == itemKey) {
                        s.ui.previewedKey = itemKey
                    }
                }
            } else null
        ) { hasStartedTyping = false }

        // Clean zero-results empty state when nothing matches locally or online.
        val showEmptyState = isSearchResultsEmpty(
            query = uiState.query,
            isScoped = scoped != null,
            hasBestMatch = bestMatch != null,
            hasAiSection = hasAiAnswer || (aiOffer != null && question != null),
            hasMath = uiState.mathResult != null,
            hasAnswer = liveAnswer != null || instantAnswer != null,
            hasSystemCard = systemToggle != null || volumeSlider != null,
            hasDirectActions = uiState.directActions.isNotEmpty(),
            hasSpelling = uiState.spellingSuggestion != null,
            hasApps = settingsState.searchApps && filteredApps.isNotEmpty(),
            hasSettings = uiState.androidSettings.isNotEmpty(),
            hasContacts = settingsState.searchContacts && filteredContacts.isNotEmpty(),
            hasFiles = settingsState.searchFiles && (filteredFiles.isNotEmpty() || uiState.fileTypeFilter != null),
            hasNotifications = notificationHits.isNotEmpty(),
            hasWebRows = webSectionVisible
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
            onOpenUrl = { url -> s.openWebAddress(url) },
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
                    text = "On-device results only",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onSecondaryContainer
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = "Confirm to search online or look up “${query.trim()}”.",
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
                            label = { Text("Look up online", fontFamily = GoogleSansFlex, fontWeight = FontWeight.Medium) },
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
private fun ZeroStateScopeQuickBar(
    searchContacts: Boolean,
    searchFiles: Boolean,
    searchWeb: Boolean,
    searchCalculator: Boolean,
    onPickPrefix: (String) -> Unit,
    onOpenCalculator: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(SCOPE_QUICK_BAR_TAG)
            .padding(vertical = 4.dp),
        contentPadding = PaddingValues(horizontal = 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        if (searchContacts) {
            item(key = "quick_scope_contacts") {
                ScopeModePill("@ Contacts", Symbols.Outlined.Person) { onPickPrefix("@") }
            }
        }
        if (searchFiles) {
            item(key = "quick_scope_files") {
                ScopeModePill("# Files", Symbols.Outlined.FolderOpen) { onPickPrefix("#") }
            }
        }
        item(key = "quick_scope_settings") {
            ScopeModePill("> Settings", Symbols.Outlined.Settings) { onPickPrefix(">") }
        }
        if (searchWeb) {
            item(key = "quick_scope_bangs") {
                ScopeModePill("! Bangs", Symbols.Outlined.TravelExplore) { onPickPrefix("!") }
            }
        }
        if (searchCalculator) {
            item(key = "quick_scope_calc") {
                AssistChip(
                    onClick = onOpenCalculator,
                    label = { Text("= Calc", fontFamily = GoogleSansFlex, fontWeight = FontWeight.Medium, fontSize = 13.sp) },
                    leadingIcon = { Icon(Symbols.Filled.Calculate, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    colors = AssistChipDefaults.assistChipColors(
                        containerColor = scheme.primaryContainer.copy(alpha = 0.85f),
                        labelColor = scheme.onPrimaryContainer,
                        leadingIconContentColor = scheme.onPrimaryContainer
                    ),
                    border = null,
                    shape = RoundedCornerShape(16.dp)
                )
            }
        }
    }
}

@Composable
private fun ScopeModePill(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    AssistChip(
        onClick = onClick,
        label = { Text(label, fontFamily = GoogleSansFlex, fontWeight = FontWeight.Medium, fontSize = 13.sp) },
        leadingIcon = { Icon(icon, contentDescription = null, modifier = Modifier.size(16.dp)) },
        colors = AssistChipDefaults.assistChipColors(
            containerColor = scheme.surfaceContainerHigh.copy(alpha = 0.88f),
            labelColor = scheme.onSurface,
            leadingIconContentColor = scheme.primary
        ),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(16.dp)
    )
}

@Composable
private fun FallbackWebSearchRow(
    query: String,
    providerName: String,
    shape: androidx.compose.ui.graphics.Shape,
    bottomGap: androidx.compose.ui.unit.Dp,
    modifier: Modifier = Modifier,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .padding(top = 2.dp, bottom = bottomGap)
            .background(scheme.surfaceContainerHigh.copy(alpha = 0.88f), shape)
            .clip(shape)
            .then(modifier)
            .testTag(FALLBACK_WEB_ROW_TAG)
            .expressiveRowClickable(onClick = onClick)
            .padding(start = 10.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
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
        trailingContent?.invoke()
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
        color = scheme.surfaceContainerHigh.copy(alpha = 0.88f),
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.35f))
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

@Composable
private fun DetailPreviewButton(name: String, selected: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            imageVector = Symbols.Outlined.ChevronRight,
            contentDescription = "Preview $name in detail pane",
            tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
    }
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
                trailingIcon = if (address != null) Symbols.Filled.ContentCopy else null,
                // Copied in place: the answer stays up to read.
                onClick = address?.let { { com.pixel.intelligentsearch.core.ui.copyAnswerText(context, it, "Address") } }
            )
        }
        "random" -> {
            OverlayRandomInstantAnswer(
                query = query,
                initialAnswer = instantAnswer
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
