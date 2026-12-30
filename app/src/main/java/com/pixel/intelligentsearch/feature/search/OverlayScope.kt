package com.pixel.intelligentsearch.feature.search

import android.content.SharedPreferences
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.IntelligentSearchSettings

/**
 * UI state the overlay's sections share for as long as the overlay is open: what the user has typed, which
 * popups are up, whether they dismissed the keyboard. The two values that survive the activity being recreated
 * are handed in as saveable state.
 */
@Stable
internal class OverlayUiState(
    hasStartedTyping: MutableState<Boolean>,
    isKeyboardDismissedByUser: MutableState<Boolean>,
    initialQuery: String,
    initialTodayOpen: Boolean = false,
    todayOpenState: androidx.compose.runtime.MutableState<Boolean> = mutableStateOf(initialTodayOpen)
) {
    var hasStartedTyping by hasStartedTyping
    var isKeyboardDismissedByUser by isKeyboardDismissedByUser
    /** Ref-counted registry of mounted inline notification reply composers so multi-row disposal never clobbers focus state. */
    private val activeInlineComposerTokens = HashSet<Any>()
    private var activeInlineComposerCount by mutableIntStateOf(0)
    val inlineComposerActive: Boolean get() = activeInlineComposerCount > 0

    fun acquireInlineComposer(token: Any) {
        if (activeInlineComposerTokens.add(token)) {
            activeInlineComposerCount = activeInlineComposerTokens.size
        }
    }

    fun releaseInlineComposer(token: Any) {
        if (activeInlineComposerTokens.remove(token)) {
            activeInlineComposerCount = activeInlineComposerTokens.size
        }
    }
    /** The search field's own text and cursor. */
    val fieldState = TextFieldState(initialQuery, TextRange(initialQuery.length))

    /** The field's text isolated via [derivedStateOf] so cursor/selection changes on [fieldState] never invalidate readers. */
    val fieldText: String by derivedStateOf { fieldState.text.toString() }

    /** Whether the search field contains any characters, ignoring cursor and selection updates. */
    val hasFieldText: Boolean by derivedStateOf { fieldState.text.isNotEmpty() }

    /**
     * The field's words and cursor as one value. Setting it replaces both: a change made for the user (a clear, a
     * suggestion, a voice result), which the field doesn't report back as typing ([fieldSeen]).
     */
    var textFieldValue: TextFieldValue
        get() = TextFieldValue(fieldState.text.toString(), fieldState.selection)
        set(value) {
            val text = value.text
            val selection = TextRange(value.selection.start.coerceIn(0, text.length), value.selection.end.coerceIn(0, text.length))
            fieldState.edit {
                replace(0, length, text)
                this.selection = selection
            }
            fieldSeen = TextFieldValue(text, selection)
        }

    /** The field as last set or typed into, so a change it makes on its own (undo, a moved cursor) can be told apart. */
    var fieldSeen = TextFieldValue(initialQuery, TextRange(initialQuery.length))
    var showDebugPill by mutableStateOf(false)
    var showHistoryClearedSnackbar by mutableStateOf(false)
    var showTorInstallPopup by mutableStateOf(false)
    /** File currently open in the inline Quick Look bottom sheet, or null when dismissed. */
    var quickLookFile by mutableStateOf<FileItem?>(null)
        private set

    /** The result Quick Look was opened from, which it grows out of. */
    var quickLookFrom: ResultPlace? = null
        private set

    /** Callback registered by [ChooseFolderRow] while mounted so keyboard Enter opens Android's folder picker. */
    var launchChooseFolder: (() -> Unit)? = null

    fun openQuickLook(file: FileItem, from: ResultPlace? = null) {
        quickLookFrom = from
        quickLookFile = file
    }

    fun closeQuickLook() {
        quickLookFile = null
    }
    /** The result the arrow keys have highlighted ([NavStop.key]); null while the search field alone has focus. */
    var highlightedKey by mutableStateOf<String?>(null)
    /** The result a touch user picked to inspect in the expanded-screen detail pane; null to follow the top result. */
    var previewedKey by mutableStateOf<String?>(null)
    /** Whether the Today page is open over the search. */
    var todayOpen by todayOpenState
    /** Whether Today's next close is at once, with no circle: a new search opened while it was up behind a page. */
    var todayClosesAtOnce by mutableStateOf(false)
    /** Where Today opens out of: its button's center, in the window's coordinates. */
    var todayOrigin by mutableStateOf(androidx.compose.ui.geometry.Offset.Unspecified)

    /** What was typed when the user last took a row out of the results, until the rows have closed up. */
    private var rowTakenAwayAt by mutableStateOf<String?>(null)

    /** How many rows the user has taken out of the results; each one starts the wait for [rowsClosedUp] again. */
    var rowsTakenAway by mutableIntStateOf(0)
        private set

    /**
     * Whether the results' rows are closing up after the user took one away, and so glide ([ResultRowBox]). Typing
     * ends it at once: new results are never glided into place.
     */
    val rowsClosingUp: Boolean by derivedStateOf { rowTakenAwayAt != null && rowTakenAwayAt == fieldState.text.toString() }

    /** Whether the results list is showing, to close up after a row is taken away. */
    var resultsShown = false

    /**
     * The words Enter (or the voice check button) last went with. A second press for the same words, while the first
     * waits for results or after it has run, is ignored, so a result doesn't open twice; new words or coming back to
     * search let it go again.
     */
    var enterTakenFor: String? = null

    /** Removals waiting for the list to have laid its rows out with their closing-up motion ([takeRowAway]). */
    private val rowsToRemove = ArrayList<() -> Unit>()

    private fun rowTakenAway() {
        rowTakenAwayAt = fieldState.text.toString()
        rowsTakenAway++
    }

    /**
     * The user took a row away (swiped it off, tapped Remove or Clear All, pinned, unpinned or hid it from its menu).
     * [remove] takes it out of the results once the list has laid its rows out with their closing-up motion, two
     * frames from now, so the row fades out rather than vanishing and the others glide from where they were; at once
     * if the list isn't showing.
     */
    fun takeRowAway(remove: () -> Unit) {
        if (!resultsShown) {
            remove()
            return
        }
        rowsToRemove += remove
        rowTakenAway()
    }

    /** Carries out the removals [takeRowAway] is holding. */
    fun removeTakenRows() {
        while (rowsToRemove.isNotEmpty()) rowsToRemove.removeAt(0)()
    }

    /** The rows have had their time to close up. */
    fun rowsClosedUp() {
        rowTakenAwayAt = null
    }
}

/**
 * What the overlay screen hands its sections (search bar, quick-app panel, results list): the current state and
 * results, the shared [ui] state, and the screen's actions. Remembered once per overlay screen with Compose
 * snapshot-state properties and stable callback wrappers, so each section skips cleanly when none of the
 * properties it reads changed.
 */
@Stable
internal class OverlayScope(
    onOpenSettings: (String) -> Unit,
    val viewModel: SearchViewModel,
    uiState: SearchUiState,
    settingsState: IntelligentSearchSettings,
    val prefs: SharedPreferences,
    val ui: OverlayUiState,
    showTutorial: Boolean,
    searchProviderName: String,
    appWeight: Int,
    webWeight: Int,
    contactWeight: Int,
    fileWeight: Int,
    suggestionsEnabled: Boolean,
    val focusRequester: FocusRequester,
    /** Voice search for the search bar's mic button and the assistant gesture. */
    val voice: OverlayVoice,
    val listState: LazyListState,
    /** Launches an app: package, profile (null = personal), launcher activity if known, and what it was opened from. */
    performLaunch: (String, android.os.UserHandle?, String?, LaunchSource) -> Unit,
    performAppLaunch: (AppItem, LaunchSource) -> Unit,
    /** The app icons on screen; mark each with Modifier.launchIcon so apps opened from it open out of it. */
    val launchIcons: LaunchIcons,
    /**
     * Opens an app (or one of its actions) from a source: package, profile (null = personal), launcher activity if
     * known, what it was opened from, and how to start it. The app grows out of its icon first (AppOpeningLayer), and
     * [start] then gets the ActivityOptions and source bounds to start it with, and returns whether it opened.
     */
    openApp: (String, android.os.UserHandle?, String?, LaunchSource, (AppLaunchOptions) -> Boolean) -> Unit,
    closeOverlay: () -> Unit,
    launchWebSearch: (String) -> Unit,
    openWebAddress: (String) -> Unit,
    /**
     * "Go" for a query once its results are in: Enter (after [onEnter]'s highlight) and the voice
     * check button, both following [OverlayEnterKey]. The flag says it was spoken rather than typed.
     */
    submitQuery: (query: String, fromVoice: Boolean) -> Unit,
    visibleApps: List<AppItem>,
    bestMatch: Any?,
    bestMatchText: String?,
    filteredContacts: List<ContactItem>,
    /** The Call, Message, Email and chat buttons this device can answer, for contact results. */
    contactActionTargets: ContactActionTargets,
    /** Whether an app on the phone opens as the calculator; without one, a calculation offers no Open Calculator. */
    hasCalculatorApp: Boolean = true,
    filteredApps: List<AppItem>,
    filteredFiles: List<FileItem>,
    distinctRecents: List<String>,
    /** At a Glance's cards for the empty search. */
    glanceItems: List<com.pixel.intelligentsearch.core.glance.GlanceItem> = emptyList(),
    /** The notifications matching the query (Search Your Notifications). */
    notificationHits: List<com.pixel.intelligentsearch.core.glance.IndexedNotification> = emptyList(),
    /** Hoisted off-Main Person Hub signals keyed by [com.pixel.intelligentsearch.core.search.PersonHubResolver.contactKey]. */
    personHubs: Map<String, com.pixel.intelligentsearch.core.search.PersonHub> = emptyMap(),
    /** Whether the current query was typed or confirmed by the user (false for unconfirmed external text). */
    queryConfirmed: Boolean = true,
    /** Whether the overlay is currently laid out in expanded two-pane list-detail mode. */
    isListDetail: Boolean = false,
    /** Whether the overlay's entrance spring has settled (idle shaders wait until then on real devices). */
    hasEntered: Boolean = true
) {
    var uiState: SearchUiState by mutableStateOf(uiState)
        private set
    /** Results state with streaming AI answer body omitted so 30fps AI chunks only recompose AiAnswerSlot. */
    var resultsUiState: SearchUiState by mutableStateOf(stripAiAnswer(uiState))
        private set
    var hasAiAnswer: Boolean by mutableStateOf(uiState.aiAnswer != null)
        private set
    /** Non-streaming AI answer metadata for keyboard nav / detail pane so 30fps text chunks never rebuild navRows. */
    var aiAnswerNav: com.pixel.intelligentsearch.core.ai.AiAnswerState? by mutableStateOf(toAiAnswerNav(uiState.aiAnswer))
        private set
    var searchBarSlice: SearchBarSlice by mutableStateOf(toSearchBarSlice(uiState))
        private set
    var quickAppsSlice: QuickAppsSlice by mutableStateOf(toQuickAppsSlice(uiState))
        private set
    var settingsState: IntelligentSearchSettings by mutableStateOf(settingsState)
        private set
    var showTutorial: Boolean by mutableStateOf(showTutorial)
        private set
    var searchProviderName: String by mutableStateOf(searchProviderName)
        private set
    var appWeight: Int by mutableIntStateOf(appWeight)
        private set
    var webWeight: Int by mutableIntStateOf(webWeight)
        private set
    var contactWeight: Int by mutableIntStateOf(contactWeight)
        private set
    var fileWeight: Int by mutableIntStateOf(fileWeight)
        private set
    var suggestionsEnabled: Boolean by mutableStateOf(suggestionsEnabled)
        private set
    var visibleApps: List<AppItem> by mutableStateOf(visibleApps)
        private set
    var bestMatch: Any? by mutableStateOf(bestMatch)
        private set
    var bestMatchText: String? by mutableStateOf(bestMatchText)
        private set
    var filteredContacts: List<ContactItem> by mutableStateOf(filteredContacts)
        private set
    var contactActionTargets: ContactActionTargets by mutableStateOf(contactActionTargets)
        private set
    var hasCalculatorApp: Boolean by mutableStateOf(hasCalculatorApp)
        private set
    var filteredApps: List<AppItem> by mutableStateOf(filteredApps)
        private set
    var filteredFiles: List<FileItem> by mutableStateOf(filteredFiles)
        private set
    var distinctRecents: List<String> by mutableStateOf(distinctRecents)
        private set
    var glanceItems: List<com.pixel.intelligentsearch.core.glance.GlanceItem> by mutableStateOf(glanceItems)
        private set
    var notificationHits: List<com.pixel.intelligentsearch.core.glance.IndexedNotification> by mutableStateOf(notificationHits)
        private set
    var personHubs: Map<String, com.pixel.intelligentsearch.core.search.PersonHub> by mutableStateOf(personHubs)
        private set
    /** O(1) lookup for a contact's hoisted [com.pixel.intelligentsearch.core.search.PersonHub], or null if no live signals. */
    fun personHubFor(contact: ContactItem): com.pixel.intelligentsearch.core.search.PersonHub? =
        personHubs[com.pixel.intelligentsearch.core.search.PersonHubResolver.contactKey(contact)]
    var queryConfirmed: Boolean by mutableStateOf(queryConfirmed)
        private set
    var isListDetail: Boolean by mutableStateOf(isListDetail)
        private set
    var hasEntered: Boolean by mutableStateOf(hasEntered)
        private set

    private var onOpenSettingsImpl = onOpenSettings
    private var performLaunchImpl = performLaunch
    private var performAppLaunchImpl = performAppLaunch
    private var openAppImpl = openApp
    private var closeOverlayImpl = closeOverlay
    private var launchWebSearchImpl = launchWebSearch
    private var openWebAddressImpl = openWebAddress
    private var submitQueryImpl = submitQuery

    val onOpenSettings: (String) -> Unit = { onOpenSettingsImpl(it) }
    val performLaunch: (String, android.os.UserHandle?, String?, LaunchSource) -> Unit =
        { pkg, user, activity, from -> performLaunchImpl(pkg, user, activity, from) }
    val performAppLaunch: (AppItem, LaunchSource) -> Unit =
        { app, from -> performAppLaunchImpl(app, from) }
    val openApp: (String, android.os.UserHandle?, String?, LaunchSource, (AppLaunchOptions) -> Boolean) -> Unit =
        { pkg, user, activity, from, start -> openAppImpl(pkg, user, activity, from, start) }
    val closeOverlay: () -> Unit = { closeOverlayImpl() }
    val launchWebSearch: (String) -> Unit = { launchWebSearchImpl(it) }
    val openWebAddress: (String) -> Unit = { openWebAddressImpl(it) }
    val submitQuery: (query: String, fromVoice: Boolean) -> Unit =
        { query, fromVoice -> submitQueryImpl(query, fromVoice) }

    fun update(
        onOpenSettings: (String) -> Unit,
        uiState: SearchUiState,
        settingsState: IntelligentSearchSettings,
        showTutorial: Boolean,
        searchProviderName: String,
        appWeight: Int,
        webWeight: Int,
        contactWeight: Int,
        fileWeight: Int,
        suggestionsEnabled: Boolean,
        performLaunch: (String, android.os.UserHandle?, String?, LaunchSource) -> Unit,
        performAppLaunch: (AppItem, LaunchSource) -> Unit,
        openApp: (String, android.os.UserHandle?, String?, LaunchSource, (AppLaunchOptions) -> Boolean) -> Unit,
        closeOverlay: () -> Unit,
        launchWebSearch: (String) -> Unit,
        openWebAddress: (String) -> Unit,
        submitQuery: (query: String, fromVoice: Boolean) -> Unit,
        visibleApps: List<AppItem>,
        bestMatch: Any?,
        bestMatchText: String?,
        filteredContacts: List<ContactItem>,
        contactActionTargets: ContactActionTargets,
        hasCalculatorApp: Boolean,
        filteredApps: List<AppItem>,
        filteredFiles: List<FileItem>,
        distinctRecents: List<String>,
        glanceItems: List<com.pixel.intelligentsearch.core.glance.GlanceItem>,
        notificationHits: List<com.pixel.intelligentsearch.core.glance.IndexedNotification>,
        personHubs: Map<String, com.pixel.intelligentsearch.core.search.PersonHub> = emptyMap(),
        queryConfirmed: Boolean = true,
        isListDetail: Boolean = false,
        hasEntered: Boolean = true
    ) {
        onOpenSettingsImpl = onOpenSettings
        performLaunchImpl = performLaunch
        performAppLaunchImpl = performAppLaunch
        openAppImpl = openApp
        closeOverlayImpl = closeOverlay
        launchWebSearchImpl = launchWebSearch
        openWebAddressImpl = openWebAddress
        submitQueryImpl = submitQuery

        this.uiState = uiState
        this.resultsUiState = stripAiAnswer(uiState)
        this.hasAiAnswer = uiState.aiAnswer != null
        this.aiAnswerNav = toAiAnswerNav(uiState.aiAnswer)
        this.searchBarSlice = toSearchBarSlice(uiState)
        this.quickAppsSlice = toQuickAppsSlice(uiState)
        this.settingsState = settingsState
        this.showTutorial = showTutorial
        this.searchProviderName = searchProviderName
        this.appWeight = appWeight
        this.webWeight = webWeight
        this.contactWeight = contactWeight
        this.fileWeight = fileWeight
        this.suggestionsEnabled = suggestionsEnabled
        this.visibleApps = visibleApps
        this.bestMatch = bestMatch
        this.bestMatchText = bestMatchText
        this.filteredContacts = filteredContacts
        this.contactActionTargets = contactActionTargets
        this.hasCalculatorApp = hasCalculatorApp
        this.filteredApps = filteredApps
        this.filteredFiles = filteredFiles
        this.distinctRecents = distinctRecents
        this.glanceItems = glanceItems
        this.notificationHits = notificationHits
        this.personHubs = personHubs
        this.queryConfirmed = queryConfirmed
        this.isListDetail = isListDetail
        this.hasEntered = hasEntered
    }

    @androidx.compose.runtime.Immutable
    internal data class SearchBarSlice(
        val hasQuery: Boolean,
        val scopeMarker: Char?,
        val bangSuggestions: List<com.pixel.intelligentsearch.core.bangs.SearchBang>,
        val bangWordStart: Int,
        val hasMathResult: Boolean = false
    )

    @androidx.compose.runtime.Immutable
    internal data class QuickAppsSlice(
        val isScoped: Boolean,
        val recentApps: List<AppItem>,
        val allApps: List<AppItem>
    )

    private val navRowsState = derivedStateOf { navSources(this).rows() }

    /** What the arrow keys can reach in the results now, a row per result ([OverlayKeyboardNav]). */
    val navRows: List<List<NavStop>> get() = navRowsState.value

    private companion object {
        fun stripAiAnswer(state: SearchUiState): SearchUiState =
            if (state.aiAnswer == null) state else state.copy(aiAnswer = null)

        fun toAiAnswerNav(answer: com.pixel.intelligentsearch.core.ai.AiAnswerState?): com.pixel.intelligentsearch.core.ai.AiAnswerState? =
            when (answer) {
                is com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer ->
                    if (answer.text.isEmpty()) answer else answer.copy(text = "")
                else -> answer
            }

        fun toSearchBarSlice(state: SearchUiState): SearchBarSlice = SearchBarSlice(
            hasQuery = state.query.isNotEmpty(),
            scopeMarker = state.scoped?.scope?.marker,
            bangSuggestions = state.bangSuggestions,
            bangWordStart = state.bangWordStart,
            hasMathResult = state.mathResult != null
        )

        fun toQuickAppsSlice(state: SearchUiState): QuickAppsSlice = QuickAppsSlice(
            isScoped = state.scoped != null,
            recentApps = state.recentApps,
            allApps = state.allApps
        )
    }
}

/**
 * Registers an active inline composer (AI follow-up field, inline notification reply, etc.) with
 * [LocalInlineComposerRegistry] so tapping empty space or scrolling hides its IME and resume/layout changes
 * never steal focus back to the main search bar.
 */
@Composable
internal fun RememberInlineComposerEffect(active: Boolean = true) {
    val registry = LocalInlineComposerRegistry.current
    DisposableEffect(registry, active) {
        if (registry != null && active) {
            val token = Any()
            registry.acquire(token)
            onDispose { registry.release(token) }
        } else {
            onDispose {}
        }
    }
}
