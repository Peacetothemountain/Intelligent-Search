package com.pixel.intelligentsearch.feature.search
import com.pixel.intelligentsearch.core.search.SpellingSuggester
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.HistoryEntity
import com.pixel.intelligentsearch.core.data.HistoryDao
import com.pixel.intelligentsearch.di.appEntryPoint
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import com.pixel.intelligentsearch.core.data.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.withLock
import java.util.Locale

/** Endings far more often meant as file names than web domains, even where they are also real TLDs (.zip, .mov). */
private val FILE_EXTENSIONS = setOf(
    "txt", "pdf", "jpg", "jpeg", "png", "gif", "webp", "heic", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "csv",
    "zip", "rar", "7z", "apk", "mp3", "mp4", "mov", "mkv", "wav", "json", "xml", "kt", "java", "py", "js", "md", "log"
)

/** Whether [text] should be offered as "Go to website": a scheme, or a real domain that isn't a file name. */
internal fun looksLikeWebAddress(text: String): Boolean {
    val trimmed = text.trim()
    if (trimmed.any(Char::isWhitespace)) return false
    if (trimmed.startsWith("http://", ignoreCase = true) || trimmed.startsWith("https://", ignoreCase = true)) return true
    if (!android.util.Patterns.WEB_URL.matcher(trimmed).matches()) return false
    val host = trimmed.substringBefore('/').substringBefore('?').substringBefore(':')
    return '.' in host && host.substringAfterLast('.').lowercase(java.util.Locale.ROOT) !in FILE_EXTENSIONS
}

/** How long typing must pause before a query is spell checked for "Did you mean". */
private const val SPELLING_PAUSE_MS = 450L

/** How long deleting a question's words may take before what is left of it counts as a question of its own. */
private const val DELETING_WORDS_MS = 10_000L

/** Instant answers the device works out from the query's own words, which a "Did you mean" could only get wrong. */
private val COMPUTED_ANSWER_TYPES = setOf("currency", "conversion", "date", "time", "random", "storage", "ip")

/** Queries that offer the "Unlock Private Space" direct action when Private Space is locked. */
private val PRIVATE_SPACE_UNLOCK_QUERIES = setOf("private", "private space", "hidden", "hidden apps", "locked space", "private apps")

/** How long typing has to have stopped before the phone's AI is asked to read a request. */
private const val PHONE_READING_PAUSE_MS = 700L

/** Trailing debounce after the last keystroke before sending a remote web suggestion request. */
private const val SUGGEST_DEBOUNCE_MS = 130L

/** Coalescing window for back-to-back startup pinned-shortcut refreshes. */
private const val PINNED_REFRESH_COALESCE_MS = 16L

/** The longest clipboard text read for its suggestion, as for every other way text reaches the search. */
internal const val MAX_CLIP_CHARS = 512

internal data class TruncatedClipText(val trimmed: String, val truncated: Boolean)

internal fun truncateClipboardText(clip: CharSequence): TruncatedClipText {
    var end = minOf(clip.length, MAX_CLIP_CHARS)
    if (end > 0 && end < clip.length && Character.isHighSurrogate(clip[end - 1])) end--
    return TruncatedClipText(
        trimmed = clip.subSequence(0, end).toString().trim(),
        truncated = end < clip.length
    )
}

internal fun clipboardTextDismissKey(rawText: CharSequence): String? {
    val trimmed = truncateClipboardText(rawText).trimmed
    return if (trimmed.isNotEmpty()) "text:$trimmed" else null
}

/** Whether answering [question] asks a server (definitions, forecasts, Wikipedia summaries); the rest are worked out on the phone. */
private fun asksServer(question: com.pixel.intelligentsearch.core.answers.LiveAnswerQuery): Boolean =
    question is com.pixel.intelligentsearch.core.answers.LiveAnswerQuery.Define ||
        question is com.pixel.intelligentsearch.core.answers.LiveAnswerQuery.Weather ||
        question is com.pixel.intelligentsearch.core.answers.LiveAnswerQuery.Wikipedia

/** A load of quick apps and events younger than this counts as fresh when the overlay comes back into view. */
private const val RELOAD_GRACE_MS = 1_000L

@OptIn(kotlinx.coroutines.FlowPreview::class)
@HiltViewModel
class SearchViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val sources: dagger.Lazy<com.pixel.intelligentsearch.core.data.DeviceSearchSources>,
    private val historyDao: dagger.Lazy<HistoryDao>,
    private val settingsManager: SettingsManager,
    private val bangManager: dagger.Lazy<com.pixel.intelligentsearch.core.bangs.SearchBangManager>,
    private val unifiedSearchCoordinator: dagger.Lazy<com.pixel.intelligentsearch.core.search.UnifiedSearchCoordinator>,
    private val corpusIndexManager: dagger.Lazy<com.pixel.intelligentsearch.core.search.CorpusIndexManager>,
    private val nativeAppPredictionProvider: dagger.Lazy<com.pixel.intelligentsearch.core.system.NativeAppPredictionProvider>,
    private val multiProfileManager: dagger.Lazy<com.pixel.intelligentsearch.core.profile.MultiProfileManager>,
    private val privateSpaceManager: dagger.Lazy<com.pixel.intelligentsearch.core.data.PrivateSpaceManager>,
    private val systemToggleManager: dagger.Lazy<com.pixel.intelligentsearch.core.system.SystemToggleManager>,
    private val directBootManager: dagger.Lazy<com.pixel.intelligentsearch.core.system.DirectBootManager>,
    private val androidSettingsSearch: dagger.Lazy<com.pixel.intelligentsearch.core.search.AndroidSettingsSearch>,
    private val resultShortcutStore: dagger.Lazy<com.pixel.intelligentsearch.core.data.ResultShortcutStore>,
    private val instantAnswers: dagger.Lazy<com.pixel.intelligentsearch.core.answers.LiveAnswerEngine>,
    private val aiAnswers: dagger.Lazy<com.pixel.intelligentsearch.core.ai.AiAnswers>,
    private val selectionMemory: dagger.Lazy<com.pixel.intelligentsearch.core.search.SelectionMemory>,
    private val fileContentIndex: dagger.Lazy<com.pixel.intelligentsearch.core.files.FileContentIndex>,
    private val clipboardSuggestionCache: ClipboardSuggestionCache,
    @param:com.pixel.intelligentsearch.di.IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @param:com.pixel.intelligentsearch.di.DefaultDispatcher private val defaultDispatcher: CoroutineDispatcher
) : ViewModel() {
    
    private val settingsState = settingsManager.settingsFlow
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.Eagerly,
            initialValue = settingsManager.getInitialSettings()
        )

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState = _uiState.asStateFlow()

    private val _aiAnswerState = MutableStateFlow<com.pixel.intelligentsearch.core.ai.AiAnswerState?>(null)
    /**
     * Dedicated streaming AI answer flow: mid-stream token deltas emit ONLY here so 30fps streaming updates
     * recompose only the AI answer card instead of copying [SearchUiState] and recomposing the entire overlay.
     */
    val aiAnswerState: StateFlow<com.pixel.intelligentsearch.core.ai.AiAnswerState?> = _aiAnswerState.asStateFlow()

    private val _fallbackAiProvider = MutableStateFlow<com.pixel.intelligentsearch.core.ai.AiProvider?>(null)
    /** Alternate AI provider with a stored key offered as a 1-tap fallback when the active provider fails. */
    val fallbackAiProvider: StateFlow<com.pixel.intelligentsearch.core.ai.AiProvider?> = _fallbackAiProvider.asStateFlow()

    private val _shortcutsRevision = MutableStateFlow(0L)
    /** Increments whenever the indexed app shortcuts change so Best Match cards refresh live shortcuts. */
    val shortcutsRevision: StateFlow<Long> = _shortcutsRevision.asStateFlow()

    private val _personHubCorpusRevision = MutableStateFlow(0L)
    /** Increments whenever contacts, calendar events, or files finish indexing so hoisted Person Hubs refresh. */
    val personHubCorpusRevision: StateFlow<Long> = _personHubCorpusRevision.asStateFlow()

    private val _voiceRequests = MutableStateFlow(0)
    /**
     * Bumps for each request to start voice search as the screen opens (the assistant gesture with Start Assistant
     * with Voice on). The screen claims each with [takeVoiceRequest], which answers true once per request, so a
     * recreated screen can't repeat one, and a fresh view model after process death can't swallow the next.
     */
    val voiceRequests: StateFlow<Int> = _voiceRequests.asStateFlow()
    private var voiceRequestPending = false
    val hasPendingVoiceRequest: Boolean get() = voiceRequestPending
    fun requestVoice() {
        voiceRequestPending = true
        _voiceRequests.value++
    }
    fun takeVoiceRequest(): Boolean = voiceRequestPending.also { voiceRequestPending = false }

    private val _freshOpens = MutableStateFlow(0)
    /**
     * Bumps for each search opened onto a screen that is still there, waiting behind a page opened from the Discover
     * Overlay, say: the search starts fresh, with the Discover Overlay closed.
     */
    val freshOpens: StateFlow<Int> = _freshOpens.asStateFlow()
    fun openFresh() {
        _freshOpens.value++
    }

    private val _calculatorKeyboard = MutableStateFlow(false)
    /**
     * Whether the search field asks for the number pad: the widget's Calculator shortcut opened the screen. A plain
     * open puts the letters back ([setCalculatorKeyboard] with false).
     */
    val calculatorKeyboard: StateFlow<Boolean> = _calculatorKeyboard.asStateFlow()
    fun setCalculatorKeyboard(numberPad: Boolean) {
        _calculatorKeyboard.value = numberPad
    }

    private val _remoteSearchQueryFlow = MutableStateFlow("")
    /** Latest raw query eligible for remote web suggestions (empty when remote suggestions are suppressed). */
    @Volatile private var latestQueryForRemote: String = ""
    @Volatile private var lastObservedCurrencyRates: com.pixel.intelligentsearch.core.currency.CurrencyRates? = null
    private var currencyRatesObserverJob: Job? = null

    /** Collects live currency-rate refreshes lazily so an active currency conversion updates in place. */
    private fun ensureObservingCurrencyRates(displayedRates: com.pixel.intelligentsearch.core.currency.CurrencyRates) {
        val coordinator = unifiedSearchCoordinator.get()
        val seenAtEval = coordinator.currencyRateUpdates.value ?: displayedRates
        if (currencyRatesObserverJob != null) {
            lastObservedCurrencyRates = seenAtEval
            return
        }
        lastObservedCurrencyRates = seenAtEval
        currencyRatesObserverJob = viewModelScope.launch {
            coordinator.currencyRateUpdates.collect { updatedRates ->
                if (updatedRates == null || updatedRates == lastObservedCurrencyRates) return@collect
                lastObservedCurrencyRates = updatedRates
                val state = _uiState.value
                if (state.query.isNotBlank() && state.instantAnswer?.iconType == "currency") {
                    executeLocalSearch(state.query)
                }
            }
        }
    }

    private fun normalizeRemoteQuery(query: String): String = query.trim().lowercase(java.util.Locale.ROOT)

    private fun submitRemoteSearchQuery(rawQuery: String) {
        latestQueryForRemote = rawQuery
        _remoteSearchQueryFlow.value = rawQuery
    }

    private val _queryConfirmed = MutableStateFlow(true)
    /**
     * Whether the query is the user's own. False while it is text another app handed in ([seedQuery]: selected or
     * shared text, another app's search), which is searched on the phone only: web suggestions and the instant answers
     * that ask a server wait until the user edits it or presses Enter ([confirmQuery]).
     */
    val queryConfirmed: StateFlow<Boolean> = _queryConfirmed.asStateFlow()

    /** A query's instant-answer question; [attempt] changes to ask again (after a permission grant). */
    private data class LiveAnswerRequest(
        val query: String,
        val question: com.pixel.intelligentsearch.core.answers.LiveAnswerQuery,
        val attempt: Int = 0
    )
    private val liveAnswerRequests = MutableStateFlow<LiveAnswerRequest?>(null)
    /**
     * Normalized query the shown web suggestions were fetched for. A request can answer before the local search for
     * the same keystroke publishes, and that publish must keep them rather than fall back to the cache or a filtered list.
     */
    @Volatile private var webSuggestionsQuery: String? = null
    @Volatile private var searchJob: Job? = null
    private val pinnedRefreshTrigger = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST
    )
    private val clearedChanceDraw = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun ensureSessionChanceDrawReset() {
        if (clearedChanceDraw.compareAndSet(false, true)) {
            unifiedSearchCoordinator.get().forgetChanceDraw()
        }
    }

    private fun com.pixel.intelligentsearch.core.answers.LiveAnswer.withQuery(
        query: String
    ): com.pixel.intelligentsearch.core.answers.LiveAnswer = if (this.query == query) this else when (this) {
        is com.pixel.intelligentsearch.core.answers.LiveAnswer.Definition -> copy(query = query)
        is com.pixel.intelligentsearch.core.answers.LiveAnswer.Weather -> copy(query = query)
        is com.pixel.intelligentsearch.core.answers.LiveAnswer.WeatherNeedsLocation -> copy(query = query)
        is com.pixel.intelligentsearch.core.answers.LiveAnswer.Translation -> copy(query = query)
        is com.pixel.intelligentsearch.core.answers.LiveAnswer.ScreenTime -> copy(query = query)
        is com.pixel.intelligentsearch.core.answers.LiveAnswer.Wikipedia -> copy(query = query)
    }

    /** Completed once the latest search's local results are published (before its "did you mean" pause). */
    @Volatile private var localResultsReady: kotlinx.coroutines.CompletableDeferred<Unit>? = null

    /**
     * Waits for the local results of the latest [onQueryChanged], so a caller can act on the best match for it. A
     * search that is cancelled by a re-run (a removed file type chip, the next keystroke) hands over to that re-run:
     * this only returns once the search it waited for is still the current one.
     */
    suspend fun awaitSearch() {
        while (true) {
            val job = searchJob ?: return
            val ready = localResultsReady
            if (ready == null) {
                job.join()
            } else {
                kotlinx.coroutines.selects.select<Unit> {
                    ready.onAwait {}
                    job.onJoin {}
                }
            }
            if (job === searchJob) return
        }
    }
    private var initialDataJob: Job? = null
    private var impliedAiOfferJob: Job? = null

    private val customPrefs get() = settingsManager.prefs

    @Volatile private var initialClipboardSuggestions: List<ClipboardSuggestionCache.ClipboardSuggestion> = emptyList()
    private var clipboardCache: ClipboardSuggestionCache.State
        get() = clipboardSuggestionCache.state
        set(value) { clipboardSuggestionCache.state = value }
    private val clipboardChangeSeq get() = clipboardSuggestionCache.changeSeq
    private val clipboardMutex get() = clipboardSuggestionCache.mutex
    @Volatile private var clipboardListenerRegistered: Boolean = false
    private val clipboardChangedListener = android.content.ClipboardManager.OnPrimaryClipChangedListener {
        clipboardSuggestionCache.markChanged()
    }

    private fun setClipboardListenerEnabled(enabled: Boolean) {
        if (clipboardListenerRegistered == enabled) return
        val clipboard = runCatching {
            context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        }.getOrNull() ?: return
        if (enabled) {
            runCatching {
                clipboard.addPrimaryClipChangedListener(clipboardChangedListener)
                clipboardListenerRegistered = true
                // Only force an initial read if Frame 0 has not already cached a valid clip timestamp;
                // otherwise registering the listener ~100ms after cold start would cause a duplicate paste toast.
                if (clipboardCache.timestamp == Long.MIN_VALUE) {
                    clipboardChangeSeq.incrementAndGet()
                }
            }
        } else {
            clipboardListenerRegistered = false
            runCatching { clipboard.removePrimaryClipChangedListener(clipboardChangedListener) }
        }
    }

    /** Cached 24-hour clock format, refreshed off-Main on [loadInitialData] so keystrokes skip Settings.System IPC. */
    @Volatile private var cachedIs24Hour: Boolean? = null

    private fun is24HourFormat(): Boolean =
        cachedIs24Hour ?: android.text.format.DateFormat.is24HourFormat(context).also { cachedIs24Hour = it }

    private val startupBoostSignal = CompletableDeferred<Unit>()
    @Volatile private var startupBootstrapStarted = false

    init {
        val immediateStartup = com.pixel.intelligentsearch.core.util.isRobolectricTest
        if (immediateStartup) {
            startupBoostSignal.complete(Unit)
            startupBootstrapStarted = true
            startEagerObservers()
        } else {
            // Defer Hilt singleton construction, Binder IPC (UserManager/Clipboard/LauncherApps), and index scans
            // past Frame 0 so cold-start composition owns 100% of CPU and Main thread. Wakes immediately on any query.
            viewModelScope.launch(ioDispatcher) {
                withTimeoutOrNull(32L) { startupBoostSignal.await() }
                startupBootstrapStarted = true
                // Construct heavyweight singletons off the Main thread before wiring Main/lifecycle collectors.
                val corpus = corpusIndexManager.get()
                val shortcuts = resultShortcutStore.get()
                val directBoot = directBootManager.get()
                val profiles = multiProfileManager.get()
                corpus.initialize()
                withContext(Dispatchers.Main.immediate) {
                    startDeferredCollectors(corpus, shortcuts, directBoot, profiles)
                }
                delay(80L)
                withContext(Dispatchers.Main.immediate) {
                    startClipboardListenerCollector()
                }
                ensureSessionChanceDrawReset()
                if (customPrefs[SettingsManager.AI_ANSWERS_ENABLED]) {
                    aiAnswers.get().unavailableReason()
                }
                selectionMemory.get().preload()
                androidSettingsSearch.get().preload()
            }
        }

        // Tier 2: remote web suggestions, deduplicated by normalized query so trailing whitespace never cancels
        // an in-flight TLS socket, with a short trailing debounce after the last keystroke.
        viewModelScope.launch {
            _remoteSearchQueryFlow
                .map(::normalizeRemoteQuery)
                .distinctUntilChanged()
                .collectLatest { normalizedQuery ->
                    if (normalizedQuery.isEmpty()) {
                        _uiState.update { it.copy(webSuggestions = emptyList()) }
                    } else {
                        delay(SUGGEST_DEBOUNCE_MS)
                        fetchRemoteWebSuggestions(normalizedQuery)
                    }
                }
        }

        // Instant answers: deduplicated by semantic (question, attempt) so trailing spaces or '?' never restart
        // an identical in-flight lookup; each distinct question cancels the previous one's work.
        viewModelScope.launch {
            liveAnswerRequests
                .distinctUntilChangedBy { it?.question to it?.attempt }
                .collectLatest { request ->
                    if (request == null) return@collectLatest
                    var finalAnswer: com.pixel.intelligentsearch.core.answers.LiveAnswer? = null
                    try {
                        instantAnswers.get().answer(request.question, request.query).collect { answer ->
                            finalAnswer = answer
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        android.util.Log.w("SearchViewModel", "Instant answer failed", e)
                    }
                    _uiState.update { current ->
                        val active = liveAnswerRequests.value
                        val stillMatches = active != null &&
                            active.question == request.question &&
                            active.attempt == request.attempt &&
                            (current.query == active.query || current.query == request.query)
                        if (stillMatches) {
                            val retagged = finalAnswer?.withQuery(current.query)
                            current.copy(
                                liveAnswer = retagged,
                                liveAnswerSettled = current.query
                            )
                        } else current
                    }
                }
        }

        // Live Hardware State Synchronization with System Toggles (Flashlight, Bluetooth, Wi-Fi, DND, Location, etc.)
        observeLiveSystemToggles()
    }

    private fun startClipboardListenerCollector() {
        viewModelScope.launch {
            settingsState
                .map { it.smartClipboardSuggestions }
                .distinctUntilChanged()
                .collect { enabled -> setClipboardListenerEnabled(enabled) }
        }
    }

    private fun startEagerObservers() {
        startClipboardListenerCollector()
        val corpus = corpusIndexManager.get()
        corpus.initialize()
        startDeferredCollectors(corpus, resultShortcutStore.get(), directBootManager.get(), multiProfileManager.get())
        // Preload small preference stores and settings catalog once off the main thread so the first keystroke never blocks.
        viewModelScope.launch(ioDispatcher) {
            ensureSessionChanceDrawReset()
            if (customPrefs[SettingsManager.AI_ANSWERS_ENABLED]) {
                aiAnswers.get().unavailableReason()
            }
            selectionMemory.get().preload()
            androidSettingsSearch.get().preload()
        }
    }

    private fun startDeferredCollectors(
        corpus: com.pixel.intelligentsearch.core.search.CorpusIndexManager,
        shortcutStore: com.pixel.intelligentsearch.core.data.ResultShortcutStore,
        directBoot: com.pixel.intelligentsearch.core.system.DirectBootManager,
        profilesMgr: com.pixel.intelligentsearch.core.profile.MultiProfileManager
    ) {
        // Coalesce back-to-back startup pinned-shortcut refreshes into a single off-Main resolution pass.
        viewModelScope.launch {
            pinnedRefreshTrigger
                .debounce(PINNED_REFRESH_COALESCE_MS)
                .collectLatest {
                    val shortcuts = shortcutStore.current.pinned
                    val pinned = if (shortcuts.isEmpty()) {
                        emptyList()
                    } else {
                        withContext(defaultDispatcher) {
                            shortcuts.mapNotNull { resolveShortcut(it.key) }
                        }
                    }
                    _uiState.update { if (it.pinned == pinned) it else it.copy(pinned = pinned) }
                }
        }

        // A query handed in with the launch (another app's search, a widget, the assistant) may arrive before
        // each domain's index is built; re-run search and pinned resolution as each domain becomes ready so fast
        // domains (apps, contacts) never wait behind slow SAF file crawling.
        viewModelScope.launch {
            if (corpus.isIndexReady.value) {
                val query = _uiState.value.query
                if (query.isNotBlank()) executeLocalSearch(query)
                refreshPinned()
                return@launch
            }
            val appsReady = corpus.isAppsReady.value
            val contactsReady = corpus.isContactsReady.value
            val filesReady = corpus.isFilesReady.value
            if (appsReady || contactsReady || filesReady) {
                val query = _uiState.value.query
                if (query.isNotBlank()) executeLocalSearch(query)
                refreshPinned()
            }
            if (!appsReady) {
                launch {
                    corpus.isAppsReady.first { it }
                    val state = _uiState.value
                    val scope = state.scoped?.scope
                    if (state.query.isNotBlank() && (scope == null || scope == com.pixel.intelligentsearch.core.search.SearchScope.SETTINGS)) {
                        executeLocalSearch(state.query)
                    }
                    refreshPinned()
                }
            }
            if (!contactsReady) {
                launch {
                    corpus.isContactsReady.first { it }
                    val state = _uiState.value
                    val scope = state.scoped?.scope
                    if (state.query.isNotBlank() && (scope == null || scope == com.pixel.intelligentsearch.core.search.SearchScope.CONTACTS)) {
                        executeLocalSearch(state.query)
                    }
                    refreshPinned()
                }
            }
            if (!filesReady) {
                launch {
                    corpus.isFilesReady.first { it }
                    val state = _uiState.value
                    val scope = state.scoped?.scope
                    if (state.query.isNotBlank() && settingsState.value.searchFiles &&
                        (scope == null || scope == com.pixel.intelligentsearch.core.search.SearchScope.FILES)
                    ) {
                        executeLocalSearch(state.query)
                    }
                    refreshPinned()
                }
            }
        }

        // Re-run an active unscoped query when Calendar events or App Shortcuts finish indexing or refresh.
        viewModelScope.launch {
            corpus.calendarRevision.collect { rev ->
                if (rev > 0L) {
                    _personHubCorpusRevision.update { it + 1 }
                    val state = _uiState.value
                    if (state.query.isNotBlank() && state.scoped == null) {
                        executeLocalSearch(state.query)
                    }
                }
            }
        }
        viewModelScope.launch {
            corpus.contactsRevision.collect { rev ->
                if (rev > 0L) _personHubCorpusRevision.update { it + 1 }
            }
        }
        viewModelScope.launch {
            var previousSearchFiles = settingsState.value.searchFiles
            settingsState.collect { current ->
                val enabledNow = current.searchFiles && !previousSearchFiles
                previousSearchFiles = current.searchFiles
                if (enabledNow) {
                    val state = _uiState.value
                    val wantsFiles = state.scoped == null || state.scoped.scope == com.pixel.intelligentsearch.core.search.SearchScope.FILES
                    if (state.query.isNotBlank() && wantsFiles) {
                        executeLocalSearch(state.query)
                    }
                }
            }
        }
        viewModelScope.launch {
            corpus.filesRevision.collect { rev ->
                if (rev > 0L) {
                    _personHubCorpusRevision.update { it + 1 }
                    // A search that found no files looks again once a folder just chosen has been read.
                    val state = _uiState.value
                    val wantsFiles = state.scoped == null || state.scoped.scope == com.pixel.intelligentsearch.core.search.SearchScope.FILES
                    if (state.query.isNotBlank() && state.files.isEmpty() && settingsState.value.searchFiles && wantsFiles) {
                        executeLocalSearch(state.query)
                    }
                }
            }
        }
        viewModelScope.launch {
            corpus.fileContentRevision.collect { rev ->
                if (rev > 0L) {
                    val state = _uiState.value
                    val wantsFiles = state.scoped == null || state.scoped.scope == com.pixel.intelligentsearch.core.search.SearchScope.FILES
                    if (state.query.isNotBlank() && settingsState.value.searchFiles && wantsFiles) {
                        executeLocalSearch(state.query)
                    }
                }
            }
        }
        viewModelScope.launch {
            var previousAppsRev: Long? = null
            corpus.appsRevision.collect { rev ->
                val prev = previousAppsRev
                previousAppsRev = rev
                if (prev != null && rev > prev) {
                    loadInitialData()
                    val activeQuery = _uiState.value.query
                    if (activeQuery.isNotBlank()) {
                        executeLocalSearch(activeQuery)
                    }
                }
            }
        }
        viewModelScope.launch {
            corpus.shortcutsRevision.collect { rev ->
                _shortcutsRevision.value = rev
                if (rev > 0L) {
                    val state = _uiState.value
                    if (state.query.isNotBlank() && state.scoped == null && settingsState.value.searchApps) {
                        executeLocalSearch(state.query)
                    }
                }
            }
        }

        // Pins, from the menus here or a restore. A change ranks the
        // current results again at once, so a result pinned from its menu moves to the top.
        viewModelScope.launch {
            var first = true
            shortcutStore.flow.collect { shortcuts ->
                // A restore can bring pins an older version named by profile number.
                useCurrentKeys(profilesMgr.profilesState.value, ranking = false)
                _uiState.update { it.copy(shortcuts = shortcuts) }
                if (!first) {
                    refreshPinned()
                    val query = _uiState.value.query
                    if (query.isNotBlank()) executeLocalSearch(query)
                }
                first = false
            }
        }

        viewModelScope.launch {
            directBoot.isUserUnlocked.collectLatest { isUnlocked ->
                if (isUnlocked) {
                    loadInitialData()
                    settingsState
                        .map { it.searchPreviousSearches && !com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(it.searchEngine) }
                        .distinctUntilChanged()
                        .collectLatest { historyEnabled ->
                            if (!historyEnabled) {
                                _uiState.update { if (it.recentSearches.isEmpty()) it else it.copy(recentSearches = emptyList()) }
                            } else {
                                try {
                                    withContext(ioDispatcher) { historyDao.get() }.getSearchHistoryFlow().collect { historyEntities ->
                                        _uiState.update { it.copy(recentSearches = historyEntities.map { entity -> entity.query }) }
                                    }
                                } catch (e: kotlinx.coroutines.CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    android.util.Log.w("SearchViewModel", "Error collecting search history", e)
                                }
                            }
                        }
                }
            }
        }

        viewModelScope.launch {
            // Track lock state once profiles have loaded: emptyList() means MultiProfileManager's initial async
            // refresh is still in flight, so the first non-empty emission seeds the baseline without triggering
            // a redundant cache-wiping full app re-scan.
            val initialProfiles = profilesMgr.profilesState.value
            var previousLocked: Boolean? = if (initialProfiles.isEmpty()) {
                null
            } else {
                initialProfiles.any { it.profileType == ProfileType.PRIVATE && it.isLocked }
            }
            profilesMgr.profilesState.collect { profiles ->
                if (profiles.isEmpty()) return@collect
                useCurrentKeys(profiles, ranking = true)
                val hasLocked = profiles.any { it.profileType == ProfileType.PRIVATE && it.isLocked }
                val transitioned = previousLocked != null && hasLocked != previousLocked
                if (hasLocked) {
                    if (transitioned) {
                        initialDataJob?.cancel()
                        searchJob?.cancel()
                        unifiedSearchCoordinator.get().purgePrivateProfileItems()
                        _uiState.update { it.withoutPrivateProfile().copy(hasLockedPrivateSpace = true) }
                        corpus.reindexApps()
                        val activeQuery = _uiState.value.query
                        if (activeQuery.isNotBlank()) executeLocalSearch(activeQuery)
                        if (_uiState.value.allApps.isEmpty()) loadInitialData()
                    } else {
                        // Resting locked Private Space on cold/warm open: keep in-flight initialDataJob and launch
                        // queries running while enforcing the locked flag and purging any stale private entries.
                        unifiedSearchCoordinator.get().purgePrivateProfileItems()
                        _uiState.update { it.withoutPrivateProfile().copy(hasLockedPrivateSpace = true) }
                    }
                } else {
                    _uiState.update { if (!it.hasLockedPrivateSpace) it else it.copy(hasLockedPrivateSpace = false) }
                    if (transitioned) {
                        corpus.reindexApps()
                    }
                }
                previousLocked = hasLocked
            }
        }
    }

    private fun observeLiveSystemToggles() {
        // Construct SystemToggleManager and subscribe only to the single active toggle's hardware flow while a
        // toggle card is actually shown; collectLatest cancels the subscription when the toggle clears or changes.
        viewModelScope.launch(defaultDispatcher) {
            _uiState
                .map { it.systemToggle?.id }
                .distinctUntilChanged()
                .collectLatest { toggleId ->
                    if (toggleId == null) return@collectLatest
                    val toggles = systemToggleManager.get()
                    when (toggleId) {
                        "flashlight" -> toggles.isFlashlightOn.collect { torch ->
                            _uiState.update { current ->
                                if (current.systemToggle?.id == "flashlight" && current.systemToggle.isEnabled != torch) {
                                    current.copy(systemToggle = current.systemToggle.copy(
                                        isEnabled = torch,
                                        subtitle = toggles.getTorchStatusText(torch)
                                    ))
                                } else current
                            }
                        }
                        "bluetooth" -> toggles.isBluetoothEnabled.collect { bt ->
                            _uiState.update { current ->
                                if (current.systemToggle?.id == "bluetooth" && current.systemToggle.isEnabled != bt) {
                                    current.copy(systemToggle = current.systemToggle.copy(
                                        isEnabled = bt,
                                        subtitle = toggles.getBluetoothStatusText(bt)
                                    ))
                                } else current
                            }
                        }
                        "wifi" -> combine(toggles.isWifiEnabled, toggles.isWifiConnected) { wifiOn, connected ->
                            // A connection means Wi-Fi is on, whatever the radio state read a moment ago said.
                            val enabled = wifiOn || connected
                            enabled to com.pixel.intelligentsearch.core.system.SystemToggleManager.wifiStatusText(enabled, connected)
                        }.collect { (enabled, subtitle) ->
                            _uiState.update { current ->
                                if (current.systemToggle?.id == "wifi" &&
                                    (current.systemToggle.isEnabled != enabled || current.systemToggle.subtitle != subtitle)
                                ) {
                                    current.copy(systemToggle = current.systemToggle.copy(isEnabled = enabled, subtitle = subtitle))
                                } else current
                            }
                        }
                        "dnd" -> toggles.isDndEnabled.collect { dnd ->
                            _uiState.update { current ->
                                if (current.systemToggle?.id == "dnd" && current.systemToggle.isEnabled != dnd) {
                                    current.copy(systemToggle = current.systemToggle.copy(
                                        isEnabled = dnd,
                                        subtitle = toggles.getDndStatusText(dnd)
                                    ))
                                } else current
                            }
                        }
                        "location" -> toggles.isLocationEnabled.collect { loc ->
                            _uiState.update { current ->
                                if (current.systemToggle?.id == "location" && current.systemToggle.isEnabled != loc) {
                                    current.copy(systemToggle = current.systemToggle.copy(
                                        isEnabled = loc,
                                        subtitle = toggles.getLocationStatusText(loc)
                                    ))
                                } else current
                            }
                        }
                        "battery" -> toggles.isBatterySaverEnabled.collect { bat ->
                            _uiState.update { current ->
                                if (current.systemToggle?.id == "battery" && current.systemToggle.isEnabled != bat) {
                                    current.copy(systemToggle = current.systemToggle.copy(
                                        isEnabled = bat,
                                        subtitle = toggles.getBatterySaverStatusText(bat)
                                    ))
                                } else current
                            }
                        }
                        "airplane" -> toggles.isAirplaneModeEnabled.collect { air ->
                            _uiState.update { current ->
                                if (current.systemToggle?.id == "airplane" && current.systemToggle.isEnabled != air) {
                                    current.copy(systemToggle = current.systemToggle.copy(
                                        isEnabled = air,
                                        subtitle = toggles.getAirplaneModeStatusText(air)
                                    ))
                                } else current
                            }
                        }
                    }
                }
        }
    }

    fun refreshContacts() {
        if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            corpusIndexManager.get().reindexContactsIfStale()
        }
    }

    /** On each overlay open: refreshes stale files, calendar events, and app shortcuts; each domain is throttled. */
    fun refreshStaleIndexes() {
        if (!startupBootstrapStarted) return
        val corpus = corpusIndexManager.get()
        val settings = settingsState.value
        if (settings.searchFiles) corpus.reindexFilesIfStale()
        corpus.reindexCalendarIfStale()
        if (settings.searchApps) corpus.reindexShortcutsIfStale()
    }

    /** On each overlay open: re-reads app usage for ranking apps, whatever sources are on; throttled. */
    fun refreshAppUsage() {
        if (!startupBootstrapStarted) return
        corpusIndexManager.get().refreshAppUsageIfStale()
    }

    /** When the last [loadInitialData] started ([android.os.SystemClock.elapsedRealtime]); null before the first. */
    private var lastInitialLoadAtMs: Long? = null

    /**
     * Brings quick-app predictions and contacts up to date each time the overlay comes back into view; loaded once,
     * they went stale on every reopen. (Calendar events are At a Glance's, read as it comes into view.) The first open's load, started as this view model was
     * created, is only moments old then, so a load younger than [RELOAD_GRACE_MS] isn't repeated.
     */
    fun reloadOnResume() {
        refreshAiOfferOnResume()
        searchAgainAfterSourceTurnedOn()
        if (!startupBootstrapStarted) return
        if (!directBootManager.get().isUserUnlocked.value) return
        val last = lastInitialLoadAtMs
        if (last != null && android.os.SystemClock.elapsedRealtime() - last < RELOAD_GRACE_MS) return
        loadInitialData()
    }

    /**
     * Re-evaluates [SearchUiState.aiOffer] from the current AI Answers settings and KeyVault whenever the overlay
     * resumes (for example after adding, replacing, or removing an API key, switching providers, or toggling AI Answers
     * in Settings). Also clears a settings-fixable [com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed] so the
     * Ask row returns immediately without retyping the question.
     */
    private fun refreshAiOfferOnResume() {
        val currentFailed = (_aiAnswerState.value ?: _uiState.value.aiAnswer) as? com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed
        val clearFailure = currentFailed?.problem?.settingsPage != null
        if (clearFailure) {
            _aiAnswerState.value = null
            _fallbackAiProvider.value = null
        }
        _uiState.update { s ->
            val explicitOffer = if (
                s.query.isNotBlank() &&
                s.scoped == null &&
                s.detectedBangQuery == null &&
                s.naturalAppSearch == null &&
                customPrefs[SettingsManager.AI_ANSWERS_ENABLED]
            ) {
                aiAnswers.get().offerFor(s.query, implied = false)
            } else {
                null
            }
            val impliedOffer = if (
                explicitOffer == null &&
                s.aiOfferImplied &&
                s.query.isNotBlank() &&
                s.scoped == null &&
                s.detectedBangQuery == null &&
                s.naturalAppSearch == null &&
                customPrefs[SettingsManager.AI_ANSWERS_ENABLED]
            ) {
                aiAnswers.get().offerFor(s.query, implied = true)
            } else {
                null
            }
            val offer = explicitOffer ?: impliedOffer
            val isImplied = explicitOffer == null && impliedOffer != null
            val nextAnswer = if (clearFailure) null else s.aiAnswer
            if (offer == s.aiOffer && isImplied == s.aiOfferImplied && nextAnswer == s.aiAnswer) {
                s
            } else {
                s.copy(aiAnswer = nextAnswer, aiOffer = offer, aiOfferImplied = isImplied)
            }
        }
    }

    /**
     * A search limited to contacts or files that found its kind of search switched off sent the user to Search Sources
     * to turn it on; back here, the same words are searched with the switches as they are now.
     */
    private fun searchAgainAfterSourceTurnedOn() {
        val state = _uiState.value
        if (state.scopedSourceOff && state.query.isNotBlank()) updateQuery(state.query)
    }

    fun loadInitialData() {
        lastInitialLoadAtMs = android.os.SystemClock.elapsedRealtime()
        refreshContacts()
        initialDataJob?.cancel()
        initialDataJob = viewModelScope.launch(ioDispatcher) {
            try {
                cachedIs24Hour = android.text.format.DateFormat.is24HourFormat(context)
                // Indexing belongs to CorpusIndexManager (serialized there); sync if the cached list advanced.
                val allApps = sources.get().allApps()
                corpusIndexManager.get().syncAppsIfChanged(allApps)

                val settings = settingsState.value
                val hiddenApps = settings.hiddenApps
                val needed = settings.shortcutResultsCount.coerceAtLeast(1)
                // Reuses the already-loaded app list and CorpusIndexManager's shared UsageStats snapshot
                // across Pixel Launcher predictions, 24h recents, local launch history, and installed fallback
                // without issuing a second UsageStatsManager query.
                val recentApps = nativeAppPredictionProvider.get().getPredictedApps(
                    allApps = allApps,
                    hiddenApps = hiddenApps,
                    limit = maxOf(8, needed)
                )

                _uiState.update { current ->
                    val next = current.copy(
                        allApps = allApps,
                        recentApps = recentApps
                    )
                    if (current.hasLockedPrivateSpace) next.withoutPrivateProfile() else next
                }
                refreshPinned()
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.util.Log.w("IntelligentSearch", "Unexpected error", e)
            }
        }
    }

    /** Key of the clipboard clip whose suggestion the user dismissed; cleared once the clipboard holds another clip. */
    private var dismissedClipKey: String?
        get() = clipboardSuggestionCache.dismissedClipKey
        set(value) { clipboardSuggestionCache.dismissedClipKey = value }

    /** Marks [rawText] copied by the app itself as already dismissed so it never triggers a ping-pong re-suggestion. */
    fun suppressCopiedText(rawText: String) {
        clipboardTextDismissKey(rawText)?.let { dismissedClipKey = it }
    }

    /**
     * Offers what is on the clipboard: open a link, call a number, search the text, or search an image with Lens
     * ([ClipboardLens]). Android hands the clipboard
     * only to the app in focus, so the screen calls this each time its window gains focus, which also keeps it
     * current on every reopen.
     */
    suspend fun refreshClipboardActions() {
        val settings = settingsState.value
        val suggestions = if (settings.smartClipboardSuggestions) {
            withContext(ioDispatcher) { readClipboardActions(settings) }
        } else {
            clipboardMutex.withLock {
                clipboardSuggestionCache.clearAll()
            }
            emptyList()
        }
        val dismissed = dismissedClipKey
        val active = if (dismissed != null && suggestions.any { it.dismissKey == dismissed }) {
            suggestions.filterNot { it.dismissKey == dismissed }
        } else {
            if (settings.smartClipboardSuggestions && dismissed != null) {
                dismissedClipKey = null
            }
            suggestions
        }
        initialClipboardSuggestions = active
        val actions = active.map { it.action }
        // Only the empty screen shows clipboard actions; a query's own actions ("call mom") stay.
        _uiState.update { if (it.query.isBlank()) it.copy(directActions = actions) else it }
    }

    /** Stable identity for a clipboard image using ClipDescription metadata only (never reads primaryClip). */
    private fun clipboardImageKey(description: android.content.ClipDescription): String {
        val ts = description.timestamp
        if (ts > 0L) return "image_ts:$ts"
        val mime = ClipboardLens.imageType(description)
        return "image_desc:${description.label}:$mime"
    }

    private suspend fun readClipboardActions(settings: IntelligentSearchSettings): List<ClipboardSuggestionCache.ClipboardSuggestion> =
        clipboardMutex.withLock {
            val seqAtStart = clipboardChangeSeq.get()
            try {
                val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
                val desc = clipboard?.primaryClipDescription
                if (clipboard == null || desc == null || !clipboard.hasPrimaryClip()) {
                    clipboardCache = ClipboardSuggestionCache.State(
                        timestamp = Long.MIN_VALUE,
                        seq = seqAtStart,
                        engine = settings.searchEngine,
                        customUrl = settings.customSearchEngineUrl,
                        webEnabled = settings.searchWeb
                    )
                    return@withLock emptyList()
                }
                val clipTimestamp = desc.timestamp
                val engine = settings.searchEngine
                val customUrl = settings.customSearchEngineUrl
                val webEnabled = settings.searchWeb
                // Password managers mark copied secrets sensitive, and clips expire after 3 minutes.
                // Check both on ClipDescription metadata BEFORE the cache shortcut or primaryClip read
                // so expired cached clips clear promptly and zero paste toasts are ever triggered.
                val isSensitive = ClipboardLens.isSensitive(desc)
                // An answer copied here isn't something new to search for.
                val isOwnCopy = desc.extras?.getBoolean(com.pixel.intelligentsearch.core.ui.OWN_COPY_CLIP_EXTRA) == true
                if (isSensitive || isOwnCopy || com.pixel.intelligentsearch.core.search.ClipboardIntelligence.isExpired(clipTimestamp)) {
                    clipboardCache = ClipboardSuggestionCache.State(
                        timestamp = clipTimestamp,
                        seq = seqAtStart,
                        engine = engine,
                        customUrl = customUrl,
                        webEnabled = webEnabled
                    )
                    return@withLock emptyList()
                }
                val cache = clipboardCache
                val dirty = cache.seq != seqAtStart
                val engineChanged = cache.engine != engine || cache.customUrl != customUrl || cache.webEnabled != webEnabled
                // Compare ClipDescription.timestamp before calling primaryClip so Android 12+ doesn't fire
                // repeated "pasted from your clipboard" toasts on overlay reopens or engine/web setting changes.
                val mustReadClip = shouldReadPrimaryClip(clipTimestamp, cache.timestamp, dirty, engineChanged = false)
                if (!mustReadClip) {
                    if (!engineChanged) return@withLock cache.suggestions
                    val cachedSnap = cache.snapshot
                    if (cachedSnap != null) {
                        val rebuilt = buildClipboardSuggestions(context, cachedSnap, desc, settings)
                        clipboardCache = cache.copy(
                            seq = seqAtStart,
                            engine = engine,
                            customUrl = customUrl,
                            webEnabled = webEnabled,
                            suggestions = rebuilt
                        )
                        return@withLock rebuilt
                    }
                    return@withLock emptyList()
                }
                if (ClipboardLens.isImage(desc)) {
                    val snap = ClipboardSuggestionCache.CachedClipSnapshot(
                        timestamp = clipTimestamp,
                        isImage = true,
                        imageKey = clipboardImageKey(desc)
                    )
                    val built = buildClipboardSuggestions(context, snap, desc, settings)
                    clipboardCache = ClipboardSuggestionCache.State(
                        timestamp = clipTimestamp,
                        seq = seqAtStart,
                        snapshot = snap,
                        engine = engine,
                        customUrl = customUrl,
                        webEnabled = webEnabled,
                        suggestions = built
                    )
                    return@withLock built
                }
                // Zero-toast guard: skip calling primaryClip entirely when the clip carries no readable text MIME type.
                if (!com.pixel.intelligentsearch.core.search.ClipboardIntelligence.hasReadableTextMime(desc)) {
                    clipboardCache = ClipboardSuggestionCache.State(
                        timestamp = clipTimestamp,
                        seq = seqAtStart,
                        engine = engine,
                        customUrl = customUrl,
                        webEnabled = webEnabled
                    )
                    return@withLock emptyList()
                }
                // Only the text the clip itself carries. Another app's content: URI would be read with this app's
                // permissions (a contact's card) or could stream without end; a long clip is cut like any query.
                val clip: CharSequence = clipboard.primaryClip?.getItemAt(0)?.text ?: ""
                val truncatedClip = truncateClipboardText(clip)
                val snap = if (truncatedClip.trimmed.isNotEmpty()) {
                    ClipboardSuggestionCache.CachedClipSnapshot(
                        timestamp = clipTimestamp,
                        isImage = false,
                        trimmedText = truncatedClip.trimmed,
                        truncated = truncatedClip.truncated,
                        remoteDevice = ClipboardLens.remoteDeviceName(desc),
                        flightConfidence = com.pixel.intelligentsearch.core.search.ClipboardIntelligence.entityConfidence(
                            desc, android.view.textclassifier.TextClassifier.TYPE_FLIGHT_NUMBER
                        ),
                        addressConfidence = com.pixel.intelligentsearch.core.search.ClipboardIntelligence.entityConfidence(
                            desc, android.view.textclassifier.TextClassifier.TYPE_ADDRESS
                        )
                    )
                } else null
                val built = if (snap != null) buildClipboardSuggestions(context, snap, desc, settings) else emptyList()
                clipboardCache = ClipboardSuggestionCache.State(
                    timestamp = clipTimestamp,
                    seq = seqAtStart,
                    snapshot = snap,
                    engine = engine,
                    customUrl = customUrl,
                    webEnabled = webEnabled,
                    suggestions = built
                )
                built
            } catch (e: Exception) {
                android.util.Log.w("IntelligentSearch", "Unexpected error", e)
                emptyList()
            }
        }

    /** The user typed or picked [newQuery]. An edit makes the query theirs; the same text again (a cursor move) doesn't. */
    fun onQueryChanged(newQuery: String) {
        val activeChip = chipSelectedNaturalPrefix
        if (activeChip != null && !newQuery.lowercase(Locale.ROOT).startsWith(activeChip)) {
            chipSelectedNaturalPrefix = null
        }
        if (newQuery != _uiState.value.query || newQuery.isBlank()) _queryConfirmed.value = true
        updateQuery(newQuery)
    }

    /**
     * Types in [query] handed in from outside the overlay (selected or shared text, another app's search, a widget),
     * unconfirmed: it is searched on the phone only until the user edits it or presses Enter ([queryConfirmed]).
     */
    fun seedQuery(query: String) {
        chipSelectedNaturalPrefix = null
        _queryConfirmed.value = query.isBlank()
        updateQuery(query)
    }

    /** The user accepts the query as it stands (Enter or confirmation chip): what waited for [queryConfirmed] goes out now. */
    fun confirmQuery() {
        if (_queryConfirmed.value) return
        _queryConfirmed.value = true
        val query = _uiState.value.query
        if (query.isBlank()) return
        // Text handed in is never a search limited to one kind of result, whatever it starts with.
        liveAnswerRequests.value = liveAnswerRequestFor(query, scoped = false)
        if (customPrefs[SettingsManager.AI_ANSWERS_ENABLED]) {
            val explicitOffer = aiAnswers.get().offerFor(query, implied = false)
            val offer = explicitOffer ?: aiAnswers.get().offerFor(query, implied = true)
            val implied = explicitOffer == null && offer != null
            if (offer != null) {
                _uiState.update {
                    if (it.query == query && it.aiOffer == null && it.detectedBangQuery == null && it.naturalAppSearch == null) {
                        it.copy(aiOffer = offer, aiOfferImplied = implied)
                    } else it
                }
            }
        }
        // Re-run local search now that the query is confirmed so online-only local cards (e.g. NaturalAppSearch) evaluate.
        executeLocalSearch(query)
        if (settingsState.value.searchWeb && suggestsFor(query)) submitRemoteSearchQuery(query)
    }

    /**
     * Whether [query] gets web suggestions. Not while a bang is typed ("!w android"): the engine would read "!w" as
     * words ("with android phone"), and a suggestion tapped would search the engine rather than the bang's site.
     * Nor for a sum that carries on from the last result ("ans/5"): "ans" is the calculator's own word, and the
     * engine reads it as "and" ("and 5 letter words").
     */
    private fun suggestsFor(
        query: String,
        parsedBang: com.pixel.intelligentsearch.core.bangs.ParsedBangQuery? = bangManager.get().parseBangQuery(query),
        allowDiskRead: Boolean = true
    ): Boolean =
        parsedBang == null &&
            (!query.contains("ans", ignoreCase = true) ||
                !unifiedSearchCoordinator.get().calculatorMemory.usesAns(query, allowDiskRead = allowDiskRead))

    /**
     * [query]'s instant-answer question; one that asks a server only once the query is the user's own. A query limited
     * to one kind of result ([scoped]: "@jo") asks nothing.
     */
    private fun liveAnswerRequestFor(
        query: String,
        scoped: Boolean = scopedQueryFor(query) != null,
        question: com.pixel.intelligentsearch.core.answers.LiveAnswerQuery? =
            if (scoped) null else _uiState.value.liveQuestion(query)
    ): LiveAnswerRequest? =
        question
            ?.takeIf { !scoped && (_queryConfirmed.value || !asksServer(it)) }
            ?.let { LiveAnswerRequest(query, it) }

    /**
     * The one kind of result [query] is limited to by its first character, "@" for contacts, "#" for files and ">" for
     * settings pages, or null for an ordinary search. A symbol that starts the user's web shortcuts keeps meaning those,
     * and so does a first word that calls one of them, whatever symbol it was saved with. Only what the user typed is
     * read this way: text another app handed in ("#android", selected on a page) is searched as it is. And only for a
     * kind of result the user has switched on: with file search off "#news" is an ordinary search, not a dead end.
     */
    private fun scopedQueryFor(
        query: String,
        bang: () -> com.pixel.intelligentsearch.core.bangs.ParsedBangQuery? = { bangManager.get().parseBangQuery(query) }
    ): com.pixel.intelligentsearch.core.search.ScopedQuery? =
        com.pixel.intelligentsearch.core.search.ScopedQuery.parse(query, bangManager.get().activeTriggerSymbol())
            ?.takeIf { _queryConfirmed.value && bang()?.isPrefix != true && scopeSwitchedOn(it.scope, settingsState.value) }

    /** Whether the user has [scope]'s kind of result switched on in Search Sources; settings pages have no switch. */
    private fun scopeSwitchedOn(scope: com.pixel.intelligentsearch.core.search.SearchScope, settings: IntelligentSearchSettings): Boolean =
        when (scope) {
            com.pixel.intelligentsearch.core.search.SearchScope.CONTACTS -> settings.searchContacts
            com.pixel.intelligentsearch.core.search.SearchScope.FILES -> settings.searchFiles
            com.pixel.intelligentsearch.core.search.SearchScope.SETTINGS -> true
        }

    /** Whether [scope]'s kind of result can be searched now: its source is on, and contacts may be read. */
    private fun scopeSourceOn(scope: com.pixel.intelligentsearch.core.search.SearchScope, settings: IntelligentSearchSettings): Boolean =
        when (scope) {
            com.pixel.intelligentsearch.core.search.SearchScope.CONTACTS -> settings.searchContacts &&
                context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED
            com.pixel.intelligentsearch.core.search.SearchScope.FILES -> settings.searchFiles
            com.pixel.intelligentsearch.core.search.SearchScope.SETTINGS -> true
        }

    /**
     * Remembers the forecast, translation, conversion, or world-clock answer shown for [previousQuery] as the query
     * changes, for a follow-up. While its words are being deleted ("weather austin" or "100 usd to eur" on its way to
     * nothing) the whole question stays the subject.
     */
    private fun keepLiveAnswerSubject(previousQuery: String) {
        val state = _uiState.value
        val now = android.os.SystemClock.elapsedRealtime()
        val liveQuestion = liveAnswerRequests.value?.question
        if (liveQuestion != null && state.liveAnswer != null && state.liveAnswer.query == previousQuery) {
            if (liveQuestion !is com.pixel.intelligentsearch.core.answers.LiveAnswerQuery.Weather &&
                liveQuestion !is com.pixel.intelligentsearch.core.answers.LiveAnswerQuery.Translate
            ) {
                if (state.liveAnswerSubject != null || state.instantFollowUpSubject != null) {
                    _uiState.update { it.copy(liveAnswerSubject = null, instantFollowUpSubject = null) }
                }
                return
            }
            val kept = state.liveAnswerSubject
            if (kept != null && now - kept.shownAtMs < DELETING_WORDS_MS &&
                kept.query.length > previousQuery.length && kept.query.startsWith(previousQuery)
            ) return
            _uiState.update {
                it.copy(
                    liveAnswerSubject = com.pixel.intelligentsearch.core.answers.LiveAnswerSubject(liveQuestion, previousQuery, now),
                    instantFollowUpSubject = null
                )
            }
            return
        }

        val shownInstant = state.activeInstantSubject
        if (shownInstant != null && shownInstant.query == previousQuery && state.instantAnswer != null) {
            val kept = state.instantFollowUpSubject
            if (kept != null && now - kept.shownAtMs < DELETING_WORDS_MS &&
                kept.query.length > previousQuery.length && kept.query.startsWith(previousQuery)
            ) return
            val stamped = when (shownInstant) {
                is com.pixel.intelligentsearch.core.answers.InstantFollowUpSubject.Conversion -> shownInstant.copy(shownAtMs = now)
                is com.pixel.intelligentsearch.core.answers.InstantFollowUpSubject.WorldTime -> shownInstant.copy(shownAtMs = now)
            }
            _uiState.update { it.copy(instantFollowUpSubject = stamped, liveAnswerSubject = null) }
            return
        }

        val hadUnrelatedAnswer = state.mathResult != null ||
            state.miniInstrument != null ||
            state.compoundModeRequest != null ||
            state.systemToggle != null ||
            (state.instantAnswer != null && shownInstant == null)
        if (hadUnrelatedAnswer && state.instantFollowUpSubject != null) {
            _uiState.update { it.copy(instantFollowUpSubject = null) }
        }
    }

    private fun updateQuery(newQuery: String) {
        val previousQuery = _uiState.value.query
        val queryChanged = newQuery != previousQuery
        if (queryChanged) keepLiveAnswerSubject(previousQuery)
        val normalizedChanged = normalizeRemoteQuery(newQuery) != normalizeRemoteQuery(previousQuery)
        // Suggestions fetched for another normalized query no longer count as this one's answer.
        if (normalizedChanged) {
            webSuggestionsQuery = null
        }
        if (queryChanged) {
            // An answer belongs to the question it was asked for; typing on stops it.
            aiJob?.cancel()
            aiJob = null
            impliedAiOfferJob?.cancel()
            impliedAiOfferJob = null
            _aiAnswerState.value = null
            _fallbackAiProvider.value = null
            aiTriedProviders = emptySet()
        }

        val settings = settingsState.value

        if (newQuery.isBlank()) {
            phoneReadingJob?.cancel()
            impliedAiOfferJob?.cancel()
            impliedAiOfferJob = null
            submitRemoteSearchQuery("")
            liveAnswerRequests.value = null
            searchJob?.cancel()
            // Clearing the field (or closing the overlay) ends the query: a coin flipped again lands anew, and a
            // calculation that was on show is kept as "ans" for the next one.
            if (clearedChanceDraw.get() || previousQuery.isNotBlank()) {
                unifiedSearchCoordinator.get().forgetChanceDraw()
            }
            keepComputation()
            // Never resurface an expired clipboard suggestion when clearing a query on a long-open overlay.
            if (com.pixel.intelligentsearch.core.search.ClipboardIntelligence.isExpired(clipboardCache.timestamp)) {
                initialClipboardSuggestions = emptyList()
            }
            _uiState.update { it.copy(
                query = newQuery,
                filteredApps = emptyList(),
                contacts = emptyList(),
                files = emptyList(),
                webSuggestions = emptyList(),
                androidSettings = emptyList(),
                directActions = if (settings.smartClipboardSuggestions) initialClipboardSuggestions.map { s -> s.action } else emptyList(),
                enterAction = null,
                guessedAction = null,
                mathResult = null,
                mathAns = null,
                instantAnswer = null,
                activeInstantSubject = null,
                miniInstrument = null,
                compoundModeRequest = null,
                systemToggle = null,
                volumeSlider = null,
                bangSuggestions = emptyList(),
                bangWordStart = -1,
                detectedBangQuery = null,
                naturalAppSearch = null,
                calendarEvents = emptyList(),
                appShortcuts = emptyList(),
                spellingSuggestion = null,
                liveAnswer = null,
                liveAnswerSettled = null,
                aiOffer = null,
                aiOfferImplied = false,
                aiAnswer = if (queryChanged) null else it.aiAnswer,
                learnedPick = null,
                fileTypeFilter = null,
                scoped = null,
                scopedSourceOff = false,
                scopedResultsIn = false
            ) }
            return
        }

        // "@jo", "#tax", ">wifi": one kind of result and nothing else. No answer, switch, action or shortcut is worked
        // out for it, and nothing about it is asked of the web.
        // Wake deferred startup bootstrap immediately if a launch or fast user query arrives before Frame 0 settles.
        startupBoostSignal.complete(Unit)
        // parseBangQuery fast-paths alphanumeric queries without building/reading all bangs.
        val bangs = bangManager.get()
        val parsedBang = bangs.parseBangQuery(newQuery)
        val scoped = scopedQueryFor(newQuery) { parsedBang }
        val parsedLiveAnswer = if (scoped == null) {
            _uiState.value.liveQuestion(newQuery)
        } else null
        val previousLiveRequest = liveAnswerRequests.value
        val nextLiveRequest = liveAnswerRequestFor(newQuery, scoped = scoped != null, question = parsedLiveAnswer)
        val sameLiveQuestion = previousLiveRequest != null &&
            nextLiveRequest != null &&
            previousLiveRequest.question == nextLiveRequest.question
        val preservedAttempt = if (sameLiveQuestion) previousLiveRequest.attempt else 0

        if (scoped != null) {
            phoneReadingJob?.cancel()
            aiJob?.cancel()
            aiJob = null
            _aiAnswerState.value = null
            _fallbackAiProvider.value = null
            aiTriedProviders = emptySet()
            liveAnswerRequests.value = null
            val sourceOff = !scopeSourceOn(scoped.scope, settings)
            submitRemoteSearchQuery("")
            _uiState.update { current ->
                // The results on screen stay until the new ones are in only when they are this same kind's.
                val kept = current.takeIf { it.scoped?.scope == scoped.scope && scoped.rest.isNotEmpty() && !sourceOff }
                current.limitedTo(
                    scoped, sourceOff, resultsIn = false,
                    contacts = kept?.contacts.orEmpty(), files = kept?.files.orEmpty(), pages = kept?.androidSettings.orEmpty()
                ).copy(
                    query = newQuery,
                    liveAnswerSettled = if (queryChanged) null else current.liveAnswerSettled
                )
            }
            executeScopedSearch(newQuery, scoped)
            return
        }

        // TIER 0: Synchronous calculator evaluation on Main when enabled; app/contact/file search and
        // system toggles/sliders run once off Main in 0ms-debounce Tier 1 without double scoring or reshuffling.
        val tier0 = if (settings.searchCalculator) {
            unifiedSearchCoordinator.get().executeTier0Search(
                rawQuery = newQuery,
                includeSystemActions = false,
                includeApps = false,
                includeMath = true
            )
        } else null
        val tier0MathResult = tier0?.mathResult
        val tier0MathComplete = tier0?.mathComplete ?: true
        val tier0Math = tier0MathResult?.let(::formatMathResult)
        noteComputation(tier0MathResult.takeIf { tier0Math != null })

        val trigger = bangs.getTriggerSymbol()
        val hasTrigger = newQuery.startsWith(trigger) || newQuery.contains(" $trigger")
        val hasExclamation = !hasTrigger && (newQuery.startsWith("!") || newQuery.contains(" !"))
        val bangSuggestions = if (hasTrigger || hasExclamation) {
            val activeTrigger = if (hasTrigger) trigger else "!"
            val token = if (newQuery.startsWith(activeTrigger)) newQuery.substringBefore(" ") else activeTrigger + newQuery.substringAfterLast(activeTrigger)
            bangs.getBangSuggestions(token)
        } else {
            emptyList()
        }
        // The chips replace exactly the word they were found for: the first word, or the last trigger to the end.
        val bangWordStart = when {
            bangSuggestions.isEmpty() -> -1
            hasTrigger -> if (newQuery.startsWith(trigger)) 0 else newQuery.lastIndexOf(trigger)
            else -> if (newQuery.startsWith("!")) 0 else newQuery.lastIndexOf("!")
        }

        val fetchRemoteWeb = com.pixel.intelligentsearch.core.security.NetworkPolicy.webSuggestionsAllowed(customPrefs) &&
            _queryConfirmed.value && suggestsFor(newQuery, parsedBang, allowDiskRead = false)
        val remoteTarget = if (fetchRemoteWeb) newQuery else ""
        // Publish latestQueryForRemote before _uiState so any racing in-flight remote response sees the latest raw query.
        latestQueryForRemote = remoteTarget

        // Single atomic Main-thread UI emission per keystroke.
        _uiState.update { current ->
            val liveAnswer = when {
                current.liveAnswer == null -> null
                current.liveAnswer.query == newQuery -> current.liveAnswer
                sameLiveQuestion -> current.liveAnswer.withQuery(newQuery)
                else -> null
            }
            val liveAnswerSettled = when {
                !queryChanged -> current.liveAnswerSettled
                sameLiveQuestion && current.liveAnswerSettled == previousQuery -> newQuery
                else -> null
            }
            current.copy(
                query = newQuery,
                liveAnswer = liveAnswer,
                liveAnswerSettled = liveAnswerSettled,
                aiAnswer = if (queryChanged) null else current.aiAnswer,
                scoped = null,
                scopedSourceOff = false,
                scopedResultsIn = false,
                spellingSuggestion = null,
                // Offered only; nothing is sent until the row is tapped (askAi).
                aiOffer = if (parsedBang == null && customPrefs[SettingsManager.AI_ANSWERS_ENABLED]) aiAnswers.get().offerFor(newQuery, implied = false) else null,
                aiOfferImplied = false,
                bangSuggestions = bangSuggestions,
                bangWordStart = bangWordStart,
                detectedBangQuery = parsedBang,
                filteredApps = if (settings.searchApps) current.filteredApps else emptyList(),
                mathResult = tier0Math,
                mathAns = mathAnsFor(newQuery, tier0Math, allowDiskRead = false),
                earlierResults = earlierFor(tier0Math, allowDiskRead = false),
                webSuggestions = if (fetchRemoteWeb) current.webSuggestions else emptyList()
            )
        }

        // Publish after _uiState has newQuery so a fast/re-entrant Main.immediate live-answer emission sees current.query == newQuery.
        liveAnswerRequests.value = nextLiveRequest?.copy(attempt = preservedAttempt)

        // TIER 1: ZERO-DEBOUNCE (0ms) Immediate Local Execution across all corpuses
        executeLocalSearch(
            newQuery = newQuery,
            previousQuery = previousQuery,
            precomputedMath = tier0MathResult,
            hasPrecomputedMath = tier0MathComplete,
            parsedBang = parsedBang,
            hasParsedBang = true,
            precomputedLiveAnswerQuery = parsedLiveAnswer,
            hasPrecomputedLiveAnswerQuery = true
        )

        requestPhoneReading(newQuery)

        // Offer an implied-question Ask AI row after typing pauses (~600 ms) so rows never jump while typing.
        if (parsedBang == null &&
            parsedLiveAnswer == null &&
            _uiState.value.aiOffer == null &&
            customPrefs[SettingsManager.AI_ANSWERS_ENABLED] &&
            com.pixel.intelligentsearch.core.ai.AiAnswers.questionIn(newQuery, implied = true) != null
        ) {
            impliedAiOfferJob?.cancel()
            impliedAiOfferJob = viewModelScope.launch {
                delay(600L)
                val current = _uiState.value
                if (current.query != newQuery || current.aiOffer != null || current.scoped != null ||
                    current.detectedBangQuery != null || current.naturalAppSearch != null ||
                    !customPrefs[SettingsManager.AI_ANSWERS_ENABLED]
                ) return@launch
                val offer = aiAnswers.get().offerFor(newQuery, implied = true) ?: return@launch
                _uiState.update { s ->
                    if (s.query == newQuery && s.aiOffer == null && s.scoped == null &&
                        s.detectedBangQuery == null && s.naturalAppSearch == null
                    ) {
                        s.copy(aiOffer = offer, aiOfferImplied = true)
                    } else s
                }
            }
        }

        // TIER 2: Web suggestions, debounced and normalized in init. A query handed in waits for the user (confirmQuery).
        _remoteSearchQueryFlow.value = remoteTarget
    }

    /** The file type word whose chip the user removed; the query searches all files until it starts with another. */
    @Volatile
    private var dismissedFileTypeWord: String? = null

    /** The file type [query] starts with, unless its chip was removed. */
    private fun activeFileTypeQuery(query: String): com.pixel.intelligentsearch.core.data.FileTypeQuery? {
        val parsed = com.pixel.intelligentsearch.core.data.FileTypeQuery.parse(query)
        if (parsed?.word != dismissedFileTypeWord) dismissedFileTypeWord = null
        return parsed?.takeIf { it.word != dismissedFileTypeWord }
    }

    /** Removes the file type filter chip: the current query searches files of every type again. */
    fun clearFileTypeFilter() {
        val query = _uiState.value.query
        dismissedFileTypeWord = com.pixel.intelligentsearch.core.data.FileTypeQuery.parse(query)?.word ?: return
        executeLocalSearch(query)
    }

    /**
     * The search for a query limited to one kind of result: [scoped]'s words are looked up among the contacts, the
     * files or the settings pages alone, and nothing else is worked out or shown for [newQuery].
     */
    private fun executeScopedSearch(newQuery: String, scoped: com.pixel.intelligentsearch.core.search.ScopedQuery) {
        searchJob?.cancel()
        val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
        localResultsReady = ready
        searchJob = viewModelScope.launch(defaultDispatcher) {
            val showPerfStats = debugSwitch(SettingsManager.DEBUG_SHOW_PERF_STATS)
            val startTime = if (showPerfStats) System.currentTimeMillis() else 0L
            val settings = settingsState.value
            val words = scoped.rest
            val sourceOn = scopeSourceOn(scoped.scope, settings)
            var contacts = emptyList<ContactItem>()
            var files = emptyList<FileItem>()
            var pages = emptyList<com.pixel.intelligentsearch.core.search.AndroidSettingResult>()
            if (sourceOn && words.isNotEmpty()) when (scoped.scope) {
                com.pixel.intelligentsearch.core.search.SearchScope.CONTACTS -> {
                    val indexed = unifiedSearchCoordinator.get().searchResultsOnly(
                        rawQuery = words,
                        includeApps = false,
                        includeContacts = true,
                        includeFiles = false,
                        isActiveCheck = { this@launch.isActive }
                    ).contacts
                    // Until the contacts are indexed they are looked up where they are kept, as in an ordinary search.
                    contacts = (if (indexed.isNotEmpty() || corpusIndexManager.get().isContactsReady.value) indexed else sources.get().contacts(words))
                        .take(settings.contactResultsCount)
                }
                com.pixel.intelligentsearch.core.search.SearchScope.FILES -> {
                    val byName = unifiedSearchCoordinator.get().searchResultsOnly(
                        rawQuery = words,
                        includeApps = false,
                        includeContacts = false,
                        includeFiles = true,
                        isActiveCheck = { this@launch.isActive }
                    ).files.take(settings.fileResultsCount)
                    files = mergeFileContentHits(
                        filenameMatches = byName,
                        queryText = words,
                        groupFilter = null,
                        limit = settings.fileResultsCount
                    )
                }
                com.pixel.intelligentsearch.core.search.SearchScope.SETTINGS -> {
                    // No app's or person's name holds a page back here: settings are all that was asked for. An App
                    // Info page is offered when the words ask for one outright ("app info chrome").
                    val asksForAppInfo = com.pixel.intelligentsearch.core.search.AndroidSettingsSearch.appInfoTarget(
                        com.pixel.intelligentsearch.core.search.QueryNormalizer.normalize(words)
                    ) != null
                    val shortcuts = resultShortcutStore.get().current
                    pages = androidSettingsSearch.get().search(words, emptyList()) { name ->
                        if (asksForAppInfo && settings.searchApps) {
                            unifiedSearchCoordinator.get().searchApps(name, limit = 3) { it.packageName !in settings.hiddenApps }
                        } else emptyList()
                    }.sortedByDescending { shortcuts.isPinned(com.pixel.intelligentsearch.core.search.ResultKeys.setting(it)) }
                }
            }
            val learnedPick = if (words.isEmpty()) null else selectionMemory.get().topPick(words, excludePackages = settings.hiddenApps)

            currentCoroutineContext().ensureActive()
            var foundNothing = false
            _uiState.update { current ->
                if (current.query != newQuery) return@update current
                val limited = current.limitedTo(scoped, !sourceOn, resultsIn = true, contacts, files, pages)
                foundNothing = limited.scopedFoundNothing()
                // With nothing of that kind found, what was typed ("@nasa") is searched on the web like any other
                // query, so the web's suggestions already fetched for it stay.
                val updated = limited.copy(
                    lastQueryLatency = if (showPerfStats) System.currentTimeMillis() - startTime else 0L,
                    learnedPick = learnedPick,
                    webSuggestions = if (foundNothing) current.webSuggestions else emptyList()
                )
                if (current.hasLockedPrivateSpace) updated.withoutPrivateProfile() else updated
            }
            if (foundNothing && _uiState.value.query == newQuery && settings.searchWeb && _queryConfirmed.value &&
                suggestsFor(newQuery)
            ) {
                submitRemoteSearchQuery(newQuery)
            }
            ready.complete(Unit)
        }
    }

    private fun executeLocalSearch(
        newQuery: String,
        previousQuery: String = "",
        precomputedMath: com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine.MathEvaluationResult? = null,
        hasPrecomputedMath: Boolean = false,
        parsedBang: com.pixel.intelligentsearch.core.bangs.ParsedBangQuery? = null,
        hasParsedBang: Boolean = false,
        precomputedLiveAnswerQuery: com.pixel.intelligentsearch.core.answers.LiveAnswerQuery? = null,
        hasPrecomputedLiveAnswerQuery: Boolean = false
    ) {
        // A query limited to one kind of result keeps its own search, whatever runs it again (a pin, the index loading).
        _uiState.value.takeIf { it.query == newQuery }?.scoped?.let { return executeScopedSearch(newQuery, it) }

        val showPerfStats = debugSwitch(SettingsManager.DEBUG_SHOW_PERF_STATS)
        val mockLargeDataset = debugSwitch(SettingsManager.DEBUG_MOCK_LARGE_DATASET)
        val activeChipPrefix = chipSelectedNaturalPrefix

        searchJob?.cancel()
        val ready = kotlinx.coroutines.CompletableDeferred<Unit>()
        localResultsReady = ready
        searchJob = viewModelScope.launch(defaultDispatcher) {
            val startTime = if (showPerfStats) System.currentTimeMillis() else 0L

            val settings = settingsState.value
            val typed = newQuery.trim()
            val normalizedQuery = com.pixel.intelligentsearch.core.search.QueryNormalizer.normalize(typed)
            val is24Hour = is24HourFormat()
            currentCoroutineContext().ensureActive()
            ensureSessionChanceDrawReset()
            // A query starting with a file type ("pdf invoice") limits files to that type, until its chip is removed.
            val fileTypeQuery = activeFileTypeQuery(newQuery).takeIf { settings.searchFiles }
            val coordinator = unifiedSearchCoordinator.get()

            // 1. In-Memory Unified Search (< 2ms), reusing Tier 0 math and pre-normalized query while skipping disabled domains.
            val unifiedResults = coordinator.executeSearch(
                rawQuery = newQuery,
                is24Hour = is24Hour,
                precomputedMath = if (settings.searchCalculator) precomputedMath else null,
                hasPrecomputedMath = if (settings.searchCalculator) hasPrecomputedMath else true,
                includeApps = settings.searchApps,
                includeContacts = settings.searchContacts,
                includeFiles = settings.searchFiles && fileTypeQuery == null,
                hiddenApps = settings.hiddenApps,
                normalizedQuery = normalizedQuery,
                isActiveCheck = { this@launch.isActive }
            )
            val learnedPick = selectionMemory.get().topPick(newQuery, excludePackages = settings.hiddenApps)

            // What the phone's AI made of a request in the user's own words, read like any other ([requestPhoneReading]).
            val rephrased = phoneReading?.takeIf { it.first == newQuery && unifiedResults.parsedIntent == null && unifiedResults.shortAction == null }
            val parsedRequest = unifiedResults.parsedIntent ?: rephrased?.let { (_, command) ->
                coordinator.executeSearch(
                    rawQuery = command,
                    is24Hour = is24Hour,
                    includeApps = false,
                    includeContacts = settings.searchContacts,
                    includeFiles = false,
                    isActiveCheck = { this@launch.isActive }
                ).parsedIntent
            }

            // 2. Direct Actions (parsedIntent + clipboard/quick templates)
            val directActions = mutableListOf<DirectAction>()

            // An event, reminder or alarm row says the day and time it is set for ("Tomorrow, 7:00 AM"), so the user
            // sees what Enter will set. It comes first in the subtitle: a long title or large text cuts the words after
            // it, never when.
            fun setFor(atMs: Long) = com.pixel.intelligentsearch.core.util.Durations.dayAndTime(atMs, System.currentTimeMillis(), is24Hour)
            suspend fun rowFor(intent: com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent): DirectAction =
                when (intent) {
                    is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.CalendarEvent -> {
                        DirectAction("Add Calendar Event", "${setFor(intent.startMillis)} · ${intent.title}", "calendar", intent.intent)
                    }
                    is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.Alarm -> {
                        val alarmLabel = intent.intent.getStringExtra(android.provider.AlarmClock.EXTRA_MESSAGE)
                            ?.takeIf { it.isNotBlank() && !it.equals("Alarm", ignoreCase = true) }
                        val alarmSub = if (alarmLabel != null) "${setFor(intent.ringsAtMillis)} · $alarmLabel" else setFor(intent.ringsAtMillis)
                        DirectAction("Set Alarm", alarmSub, "alarm", intent.intent)
                    }
                    is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.Timer -> {
                        // Named as the short phrasing names it ("Start 10 min Timer"), so the same timer reads the same.
                        val length = com.pixel.intelligentsearch.core.util.Durations.short(intent.durationSeconds.toLong())
                        DirectAction("Start $length Timer", "Clock Timer", "timer", intent.intent)
                    }
                    is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.Reminder -> {
                        DirectAction("Set Reminder", "${setFor(intent.triggerMillis)} · ${intent.task}", "calendar", intent.intent)
                    }
                    is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.DirectMessage -> {
                        // As the contact's own buttons say it: "Message Mom on WhatsApp" / Telegram / Signal, or plain "Message Mom".
                        val title = if (intent.messenger != com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.Messenger.SMS) {
                            "Message ${intent.recipientName} on ${intent.messenger.displayName}"
                        } else {
                            "Message ${intent.recipientName}"
                        }
                        DirectAction(title, intent.body, "message", intent.intent, intent.fallbackIntent)
                    }
                    is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.PhoneCall -> {
                        var callIntent = intent.intent
                        var displayName = intent.contactNameOrNumber
                        var displaySubtitle = intent.resolvedPhoneNumber ?: intent.contactNameOrNumber

                        // The coordinator resolves names from the in-memory index; this provider lookup only
                        // covers the window before the contacts index has loaded, and only if contact search is on.
                        if (intent.resolvedPhoneNumber == null && settings.searchContacts &&
                            !corpusIndexManager.get().isContactsReady.value &&
                            !intent.contactNameOrNumber.all { it.isDigit() || it in "+- ()" }
                        ) {
                            try {
                                val contacts = sources.get().contacts(intent.contactNameOrNumber)
                                val matched = contacts.firstOrNull { it.phoneNumber.isNotBlank() }
                                if (matched != null) {
                                    displayName = matched.name
                                    displaySubtitle = matched.phoneNumber
                                    callIntent = ContactActions.callIntent(matched.phoneNumber)
                                }
                            } catch (e: kotlinx.coroutines.CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                android.util.Log.w("SearchViewModel", "Contact lookup for call action failed", e)
                            }
                        }

                        DirectAction("Call $displayName", displaySubtitle, "phone", callIntent)
                    }
                    is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.Navigation -> {
                        DirectAction("Navigate to ${intent.destination}", "Directions", "navigation", intent.intent, intent.fallbackIntent)
                    }
                    is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.MediaPlay -> {
                        DirectAction("Play ${intent.query}", intent.appName ?: "Music app", "media", intent.intent, intent.fallbackIntent)
                    }
                }
            val chained = unifiedResults.thenIntent != null
            parsedRequest?.let { intent ->
                val row = rowFor(intent)
                val next = unifiedResults.thenIntent?.let { rowFor(it) }
                directActions.add(if (next == null) row else chainedRow(row, next))
            }

            // Enter runs a timer, alarm or reminder the query asks for, and only when nothing about it was guessed (THE
            // CERTAINTY RULE FOR ENTER): "remind me to call mom at 5" (today or tomorrow? 5 AM or PM?) is shown, its
            // day and time first, for a tap, and Enter searches. Calls, messages and the rest stay a tap away.
            val parsedRow = directActions.firstOrNull()
            var enterAction: DirectAction? = null
            var guessedAction: DirectAction? = null
            // Two actions at once are always a tap: the second may call or write to someone.
            // So is one the phone's AI put into words: it may have misread it.
            if (chained || rephrased != null) guessedAction = parsedRow else when (val parsed = unifiedResults.parsedIntent) {
                is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.Timer -> enterAction = parsedRow
                is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.Alarm ->
                    if (parsed.certain) enterAction = parsedRow else guessedAction = parsedRow
                is com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser.ParsedIntent.Reminder ->
                    if (parsed.certain) enterAction = parsedRow else guessedAction = parsedRow
                else -> Unit
            }
            // The short phrasing ("15 min", "7:30am", "laundry in 2 hrs") is the top suggestion, above the results.
            unifiedResults.shortAction?.let { action ->
                val row = DirectAction(action.title, action.subtitle, action.iconType, action.intent)
                directActions.add(0, row)
                if (action.runsOnEnter) enterAction = row else guessedAction = row
            }

            if (_uiState.value.hasLockedPrivateSpace && typed.lowercase(java.util.Locale.ROOT) in PRIVATE_SPACE_UNLOCK_QUERIES) {
                directActions.add(
                    DirectAction(
                        title = "Unlock Private Space",
                        subtitle = "Verify it's you to see your private apps",
                        iconType = "private_space",
                        intent = null
                    )
                )
            }

            val systemToggle = when (val action = unifiedResults.systemAction) {
                is com.pixel.intelligentsearch.core.search.SystemActionRouter.ActionResult.Toggle -> action.toggleUiState
                else -> null
            }

            // settingsState already merges DataStore with the SharedPreferences mirror, so it is the
            // single source of truth; OR-ing in raw prefs made a stale "true" impossible to switch off.
            val resolvedApps = if (settings.searchApps) {
                unifiedResults.apps.filter { it.packageName !in settings.hiddenApps }.take(12)
            } else emptyList()

            val mathResult = unifiedResults.mathResult.takeIf { settings.searchCalculator }
            val mathStr = mathResult?.let(::formatMathResult)
            currentCoroutineContext().ensureActive()
            noteComputation(mathResult.takeIf { mathStr != null })

            val localContacts = if (settings.searchContacts) {
                if (unifiedResults.contacts.isNotEmpty() || corpusIndexManager.get().isContactsReady.value) {
                    unifiedResults.contacts.take(settings.contactResultsCount)
                } else if (context.checkSelfPermission(android.Manifest.permission.READ_CONTACTS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                    sources.get().contacts(newQuery).take(settings.contactResultsCount)
                } else {
                    emptyList()
                }
            } else emptyList()

            currentCoroutineContext().ensureActive()
            val localFilesByName = if (!settings.searchFiles) {
                emptyList()
            } else if (fileTypeQuery != null) {
                coordinator.searchFilesOfType(fileTypeQuery.rest, fileTypeQuery.group).take(settings.fileResultsCount)
            } else {
                unifiedResults.files.take(settings.fileResultsCount)
            }
            val localFiles = if (!settings.searchFiles) {
                emptyList()
            } else {
                mergeFileContentHits(
                    filenameMatches = localFilesByName,
                    queryText = fileTypeQuery?.rest ?: newQuery,
                    groupFilter = fileTypeQuery?.group,
                    limit = settings.fileResultsCount
                )
            }
            // Debug menu: pad the lists past their usual caps to exercise long results.
            val shownContacts = if (mockLargeDataset) localContacts + DebugMocks.contacts else localContacts
            val shownFiles = if (mockLargeDataset) localFiles + DebugMocks.files else localFiles

            // Settings pages complement the quick toggles above ("wifi" offers both). App Info looks apps up
            // through the same app index, leaving out hidden apps; it is an app result too, so it also needs the
            // Apps source. The contacts shown keep a name ("carrie") from turning into a setting ("carrier").
            val androidSettings = run {
                androidSettingsSearch.get().searchNormalized(
                    rawQuery = newQuery,
                    normalizedQuery = normalizedQuery,
                    peopleNames = localContacts.map { it.name },
                    findApps = { name ->
                        if (!settings.searchApps) {
                            emptyList()
                        } else if (name == normalizedQuery) {
                            resolvedApps.take(3)
                        } else {
                            coordinator.searchApps(name, limit = 3) { it.packageName !in settings.hiddenApps }
                        }
                    }
                ).let { pages ->
                    // Pinned pages first, the rest in their own order (the sort is stable).
                    val shortcuts = resultShortcutStore.get().current
                    pages.sortedByDescending { shortcuts.isPinned(com.pixel.intelligentsearch.core.search.ResultKeys.setting(it)) }
                }
            }

            currentCoroutineContext().ensureActive()
            val resolvedParsedBang = if (hasParsedBang) parsedBang else bangManager.get().parseBangQuery(newQuery)
            val calendarEvents = com.pixel.intelligentsearch.core.search.CalendarSearchMatcher.search(
                events = corpusIndexManager.get().calendarEventsSnapshot,
                query = newQuery
            )
            val appShortcuts = if (settings.searchApps) {
                com.pixel.intelligentsearch.core.search.AppShortcutMatcher.search(
                    shortcuts = corpusIndexManager.get().appShortcutsSnapshot,
                    query = newQuery,
                    hiddenApps = settings.hiddenApps,
                    hidePrivateSpace = _uiState.value.hasLockedPrivateSpace
                )
            } else emptyList()
            val webSuggestionsAllowed = com.pixel.intelligentsearch.core.security.NetworkPolicy.webSuggestionsAllowed(customPrefs)
            val suggestionsEnabled = webSuggestionsAllowed && suggestsFor(newQuery, resolvedParsedBang)
            if (!suggestionsEnabled && webSuggestionsAllowed && latestQueryForRemote == newQuery) {
                submitRemoteSearchQuery("")
            }
            val engine = settings.searchEngine
            val cachedWebSuggestions = if (suggestionsEnabled) {
                sources.get().cachedWebSuggestions(newQuery, engine)?.take(settings.webResultsCount.coerceAtLeast(1))
            } else null

            val q = typed.lowercase(java.util.Locale.ROOT)
            val question = if (hasPrecomputedLiveAnswerQuery) precomputedLiveAnswerQuery else _uiState.value.liveQuestion(newQuery)
            val directUnitConv = mathResult as? com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine.MathEvaluationResult.UnitConversion
            // Date arithmetic is calculation too, so it follows the Calculator switch.
            val dateAnswer = unifiedResults.dateAnswer.takeIf { settings.searchCalculator }
            var unitConv = directUnitConv
            var resolvedTimeAnswer = unifiedResults.timeAnswer
            if (unitConv == null &&
                dateAnswer == null &&
                resolvedTimeAnswer == null &&
                unifiedResults.randomAnswer == null &&
                unifiedResults.phoneAnswer == null &&
                question == null &&
                resolvedParsedBang == null &&
                unifiedResults.parsedIntent == null &&
                unifiedResults.shortAction == null
            ) {
                val instantSubject = _uiState.value.instantFollowUpSubject
                val rewritten = com.pixel.intelligentsearch.core.answers.LiveAnswerFollowUp.rewriteInstant(
                    rawQuery = newQuery,
                    subject = instantSubject,
                    nowMs = android.os.SystemClock.elapsedRealtime()
                )
                if (rewritten != null) {
                    val followUp = coordinator.executeSearch(
                        rawQuery = rewritten,
                        is24Hour = is24Hour,
                        includeApps = false,
                        includeContacts = false,
                        includeFiles = false,
                        isActiveCheck = { isActive }
                    )
                    when (instantSubject) {
                        is com.pixel.intelligentsearch.core.answers.InstantFollowUpSubject.Conversion -> {
                            if (settings.searchCalculator) {
                                unitConv = followUp.mathResult as? com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine.MathEvaluationResult.UnitConversion
                            }
                        }
                        is com.pixel.intelligentsearch.core.answers.InstantFollowUpSubject.WorldTime -> {
                            resolvedTimeAnswer = followUp.timeAnswer
                        }
                        null -> Unit
                    }
                }
            }
            val nowElapsed = android.os.SystemClock.elapsedRealtime()
            val nextInstantSubject = when {
                unitConv != null -> com.pixel.intelligentsearch.core.answers.InstantFollowUpSubject.Conversion(
                    amount = formatFollowUpAmount(unitConv.fromValue),
                    fromUnit = unitConv.fromUnit,
                    toUnit = unitConv.toUnit,
                    query = newQuery,
                    shownAtMs = nowElapsed
                )
                resolvedTimeAnswer != null && resolvedTimeAnswer.isLiveClock -> com.pixel.intelligentsearch.core.answers.InstantFollowUpSubject.WorldTime(
                    query = newQuery,
                    shownAtMs = nowElapsed
                )
                else -> null
            }
            val localInstantAnswer = if (unitConv != null) {
                // A currency answer says where its rates come from: "Rates from Oct 19, 2026" or "Built-in rates".
                val rates = unitConv.currencyRates
                if (rates != null) {
                    ensureObservingCurrencyRates(rates)
                    val unitRate = rates.convert(
                        1.0,
                        unitConv.fromUnit.lowercase(Locale.ROOT),
                        unitConv.toUnit.lowercase(Locale.ROOT)
                    ) ?: if (unitConv.fromValue != 0.0) unitConv.toValue / unitConv.fromValue else 0.0
                    val currencyData = com.pixel.intelligentsearch.core.search.CurrencyInstrumentData(
                        amount = unitConv.fromValue,
                        fromCode = unitConv.fromUnit.uppercase(Locale.ROOT),
                        toCode = unitConv.toUnit.uppercase(Locale.ROOT),
                        convertedAmount = unitConv.toValue,
                        unitRate = unitRate,
                        ratesLabel = rates.sourceLabel()
                    )
                    InstantAnswer(
                        title = unitConv.formatted,
                        subtitle = rates.sourceLabel(),
                        iconType = "currency",
                        currencyInstrument = currencyData
                    )
                } else {
                    InstantAnswer(unitConv.formatted, "Unit Conversion", "conversion")
                }
            } else if (dateAnswer != null) {
                InstantAnswer(dateAnswer.title, dateAnswer.subtitle, "date", spoken = dateAnswer.text)
            } else if (resolvedTimeAnswer != null) {
                // "time", "tokyo time", "time in PST", "3pm PST in IST": unknown places get no answer, not the local time.
                resolvedTimeAnswer.let { ans ->
                    val z = ans.zoneId
                    val label = ans.placeLabel
                    val overlap = if (z != null && label != null) {
                        com.pixel.intelligentsearch.core.search.WorldClockInstrumentData(
                            targetZoneId = z,
                            targetLabel = label,
                            sourceZoneId = ans.sourceZoneId,
                            sourceLabel = ans.sourceLabel,
                            initialEpochMillis = ans.initialEpochMillis,
                            isLiveClock = ans.isLiveClock
                        )
                    } else null
                    InstantAnswer(ans.title, ans.subtitle, "time", worldClockInstrument = overlap)
                }
            } else if (unifiedResults.randomAnswer != null && settings.searchCalculator) {
                // A coin, dice or a random number: drawn like a calculation, so it follows the Calculator switch too.
                unifiedResults.randomAnswer.let { InstantAnswer(it.title, it.subtitle, "random") }
            } else if (unifiedResults.phoneAnswer != null) {
                // "storage", "my ip": what the phone itself says.
                unifiedResults.phoneAnswer.let { InstantAnswer(it.title, it.subtitle, it.kind.iconType, it.copyable) }
            } else if (settings.searchWeb && question is com.pixel.intelligentsearch.core.answers.LiveAnswerQuery.Weather) {
                // The tap-through stands until (or unless) a live forecast replaces it: Web Suggestions off, Tor, offline.
                val title = question.place?.let { "Weather in ${it.toDisplayPlaceName()}" } ?: "Weather"
                val subtitle = if (question.day == com.pixel.intelligentsearch.core.answers.ForecastDay.TOMORROW) {
                    "Tap for tomorrow's forecast"
                } else "Tap for the current forecast"
                InstantAnswer(title, subtitle, "weather")
            } else if (settings.searchWeb && question is com.pixel.intelligentsearch.core.answers.LiveAnswerQuery.Define && question.explicit) {
                val providerName = when (engine) { "DuckDuckGo" -> "DuckDuckGo"; "Bing" -> "Bing"; else -> "Dictionary" }
                InstantAnswer(question.word.replaceFirstChar { it.uppercase() }, "$providerName • Tap for full definition", "dictionary")
            } else if (looksLikeWebAddress(q)) {
                InstantAnswer(newQuery.trim(), "Go to Website • Tap to open", "url")
            } else {
                null
            }

            val compoundModeRequest = com.pixel.intelligentsearch.core.system.CompoundModeParser.parse(newQuery)
            val miniInstrument = if (mathStr == null && localInstantAnswer == null && compoundModeRequest == null) {
                com.pixel.intelligentsearch.core.search.SearchMiniInstrumentParser.parse(newQuery)?.takeIf { inst ->
                    inst !is com.pixel.intelligentsearch.core.search.SearchMiniInstrument.TipSplit || settings.searchCalculator
                }
            } else null
            val volumeSlider = unifiedResults.systemAction as? com.pixel.intelligentsearch.core.search.SystemActionRouter.ActionResult.VolumeSlider
            val lowerNewQuery = newQuery.lowercase(Locale.ROOT)
            val isAppInfoSettingsQuery = com.pixel.intelligentsearch.core.search.AndroidSettingsSearch.appInfoTarget(normalizedQuery) != null ||
                androidSettings.any { it.isStrongMatch && it.app != null }
            val naturalAppSearch = if (
                _queryConfirmed.value &&
                settings.searchWeb &&
                resolvedParsedBang == null &&
                unifiedResults.parsedIntent == null &&
                unifiedResults.shortAction == null &&
                (question == null || question is com.pixel.intelligentsearch.core.answers.LiveAnswerQuery.Wikipedia) &&
                mathStr == null &&
                localInstantAnswer == null &&
                miniInstrument == null &&
                compoundModeRequest == null &&
                systemToggle == null &&
                volumeSlider == null &&
                !isAppInfoSettingsQuery
            ) {
                bangManager.get().parseNaturalAppSearch(newQuery)?.takeIf { parsed ->
                    val targetHidden = parsed.bang.targetPackage != null && parsed.bang.targetPackage in settings.hiddenApps
                    val matchesAppPrefix = normalizedQuery.isNotEmpty() && resolvedApps.any {
                        com.pixel.intelligentsearch.core.search.QueryNormalizer.normalize(it.name).startsWith(normalizedQuery)
                    }
                    !targetHidden && !matchesAppPrefix
                }?.let { parsed ->
                    val isTor = com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(settings.searchEngine)
                    val fromChip = activeChipPrefix != null && lowerNewQuery.startsWith(activeChipPrefix)
                    when {
                        isTor -> parsed.copy(autoLaunchOnEnter = false)
                        fromChip && !parsed.autoLaunchOnEnter -> parsed.copy(autoLaunchOnEnter = true)
                        else -> parsed
                    }
                }
            } else null

            val elapsed = if (showPerfStats) System.currentTimeMillis() - startTime else 0L

            currentCoroutineContext().ensureActive()
            if (_uiState.value.query != newQuery) return@launch

            // TIER 1 UPDATE: Instant local results (<3ms) + Instant cached suggestions
            val normalizedRemoteQuery = normalizeRemoteQuery(newQuery)
            _uiState.update { current ->
                if (current.query != newQuery) return@update current
                val resolvedSuggestions = if (!suggestionsEnabled) {
                    emptyList()
                } else if (webSuggestionsQuery == normalizedRemoteQuery) {
                    // The engine has already answered this normalized query.
                    current.webSuggestions
                } else {
                    cachedWebSuggestions ?: if (previousQuery.isNotBlank() && newQuery.startsWith(previousQuery, ignoreCase = true)) {
                        // The engine's bold marks were for the shorter query; the row works them out again.
                        current.webSuggestions.filter { it.query.contains(newQuery, ignoreCase = true) }
                            .map { it.copy(boldRanges = emptyList()) }
                    } else {
                        emptyList()
                    }
                }
                val updated = current.copy(
                    filteredApps = resolvedApps,
                    contacts = shownContacts,
                    files = shownFiles,
                    fileTypeFilter = fileTypeQuery?.group,
                    androidSettings = androidSettings,
                    webSuggestions = resolvedSuggestions,
                    mathResult = mathStr,
                    mathAns = mathAnsFor(newQuery, mathStr),
                    earlierResults = earlierFor(mathStr),
                    instantAnswer = localInstantAnswer,
                    activeInstantSubject = nextInstantSubject,
                    miniInstrument = miniInstrument,
                    compoundModeRequest = compoundModeRequest,
                    systemToggle = systemToggle,
                    volumeSlider = volumeSlider,
                    directActions = directActions,
                    enterAction = enterAction,
                    guessedAction = guessedAction,
                    naturalAppSearch = naturalAppSearch,
                    // Avoid rendering duplicate "Ask <AI>" rows when the query explicitly addresses an AI app by name.
                    aiOffer = if (naturalAppSearch != null) null else current.aiOffer,
                    calendarEvents = calendarEvents,
                    appShortcuts = appShortcuts,
                    lastQueryLatency = if (showPerfStats) elapsed else 0L,
                    learnedPick = learnedPick
                )
                if (current.hasLockedPrivateSpace) updated.withoutPrivateProfile() else updated
            }
            ready.complete(Unit)

            // "Did you mean": once typing pauses (the next keystroke cancels this job, so it never runs mid-word),
            // unless the query is plainly the start of an app or contact name, where a dictionary would "fix" it, or the
            // device already worked out an answer to it.
            val namingSomething = resolvedApps.any { it.name.startsWith(typed, ignoreCase = true) } ||
                shownContacts.any { it.name.startsWith(typed, ignoreCase = true) } ||
                calendarEvents.any { it.title.startsWith(typed, ignoreCase = true) } ||
                appShortcuts.any { it.displayLabel.startsWith(typed, ignoreCase = true) } ||
                naturalAppSearch?.autoLaunchOnEnter == true ||
                // "pdf invoice" named a kind of file and found some: "pdf" is no slip.
                (fileTypeQuery != null && shownFiles.isNotEmpty())
            val answered = mathStr != null ||
                miniInstrument != null ||
                compoundModeRequest != null ||
                localInstantAnswer?.iconType in COMPUTED_ANSWER_TYPES
            val checkSpelling = !namingSomething &&
                SpellingSuggester.shouldCheck(newQuery, bangManager.get().getTriggerSymbol(), looksLikeWebAddress(typed), answered)
            if (checkSpelling) {
                delay(SPELLING_PAUSE_MS)
                withContext(Dispatchers.Main) {
                    val suggester = spellingSuggester ?: SpellingSuggester(context).also { spellingSuggester = it }
                    suggester.suggest(newQuery) { corrected ->
                        _uiState.update { if (it.query == newQuery) it.copy(spellingSuggestion = corrected) else it }
                    }
                }
            }
        }
    }

    /**
     * [first] and [next] as one row that says both. The clock app sets the first without opening, as the tap on a row
     * naming it is the user's yes; the second opens as it does alone.
     */
    private fun chainedRow(first: DirectAction, next: DirectAction): DirectAction = first.copy(
        title = "${first.title}, Then ${next.title}",
        subtitle = if (first.iconType == "alarm") "${first.subtitle} · ${next.subtitle}" else next.subtitle,
        intent = first.intent?.let { android.content.Intent(it).putExtra(android.provider.AlarmClock.EXTRA_SKIP_UI, true) },
        then = next
    )

    private suspend fun mergeFileContentHits(
        filenameMatches: List<FileItem>,
        queryText: String,
        groupFilter: com.pixel.intelligentsearch.core.data.FileTypeGroup?,
        limit: Int
    ): List<FileItem> = com.pixel.intelligentsearch.core.search.withContentHits(
        filenameMatches, queryText, groupFilter, limit, corpusIndexManager.get(), fileContentIndex.get()
    )

    /** Works the current query's instant answer out again: after a permission or location change. */
    fun retryLiveAnswer() {
        val currentQuery = _uiState.value.query
        _uiState.update { it.copy(liveAnswer = null, liveAnswerSettled = null) }
        val existing = liveAnswerRequests.value
        if (existing != null) {
            liveAnswerRequests.value = existing.copy(attempt = existing.attempt + 1)
        } else if (currentQuery.isNotBlank()) {
            liveAnswerRequests.value = liveAnswerRequestFor(currentQuery)?.copy(attempt = 1)
        }
    }

    /** Opened on first use, on the main thread (the spell checker answers on the thread that opened it). */
    private var spellingSuggester: SpellingSuggester? = null

    /**
     * Text for the calculator card. Unit conversions return null because they render in the dedicated
     * conversion card; showing them in both places duplicated the answer.
     */
    private fun formatMathResult(
        math: com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine.MathEvaluationResult
    ): String? = when (math) {
        is com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine.MathEvaluationResult.Computation -> math.formattedResult
        is com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine.MathEvaluationResult.Bitwise -> {
            // The expression ends with the requested representation, e.g. "255 to bin = 0b11111111".
            val value = math.expression.substringAfterLast(" = ")
            if (value.startsWith("0x") || value.startsWith("0b") || value.startsWith("0o")) value else "$value (${math.hexValue})"
        }
        is com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine.MathEvaluationResult.UnitConversion -> null
    }

    private fun String.toDisplayPlaceName(): String =
        split(' ').filter { it.isNotEmpty() }.joinToString(" ") { word -> word.replaceFirstChar { it.titlecase() } }

    private suspend fun fetchRemoteWebSuggestions(normalizedQuery: String) {
        val rawAtStart = latestQueryForRemote
        val query = rawAtStart.trim()
        if (query.isBlank() || normalizeRemoteQuery(rawAtStart) != normalizedQuery) return
        val settings = settingsState.value
        if (!settings.searchWeb) {
            _uiState.update { it.copy(webSuggestions = emptyList()) }
            return
        }
        val engine = settings.searchEngine
        // Tor, Web Suggestions off or a custom engine: nothing is asked of any suggestion service.
        if (!com.pixel.intelligentsearch.core.security.NetworkPolicy.webSuggestionsAllowed(customPrefs)) {
            _uiState.update { it.copy(webSuggestions = emptyList()) }
            return
        }

        val maxResults = settings.webResultsCount.coerceAtLeast(1)

        withContext(ioDispatcher) {
            try {
                val suggestions = sources.get().webSuggestions(query, engine).take(maxResults)
                currentCoroutineContext().ensureActive()
                _uiState.update { current ->
                    val activeRaw = latestQueryForRemote
                    if (normalizeRemoteQuery(current.query) == normalizedQuery &&
                        normalizeRemoteQuery(activeRaw) == normalizedQuery
                    ) {
                        // Marked inside the update, so a local publish that loses the race to it re-reads the mark.
                        webSuggestionsQuery = normalizedQuery
                        current.copy(webSuggestions = suggestions)
                    } else current
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
            }
        }
    }

    /** A debug menu switch, which applies only while debug mode is on. */
    private fun debugSwitch(key: com.pixel.intelligentsearch.core.data.settings.BooleanSetting): Boolean =
        customPrefs[SettingsManager.DEBUG_UNLOCKED] && customPrefs[key]

    @Volatile
    private var lastClearedHistory: List<HistoryEntity> = emptyList()
    /** What was typed for each result before the history was cleared, for Undo. */
    @Volatile private var lastClearedPicks: Map<String, com.pixel.intelligentsearch.core.search.SelectionMemory.Entry> = emptyMap()
    private val historyMutationGen = java.util.concurrent.atomic.AtomicLong(0L)
    private var historyMutationJob: Job? = null

    /**
     * Records a search, unless the user turned Search History off or searches through Tor: a Tor user expects
     * no local trace, so nothing is kept while Tor is the search engine. Only what was searched for is kept; what was
     * typed to open an app, contact or file isn't.
     */
    fun addSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        val settings = settingsState.value
        if (!settings.searchPreviousSearches || com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(settings.searchEngine)) return
        _uiState.update { state ->
            val updated = (listOf(trimmed) + state.recentSearches.filterNot { it.equals(trimmed, ignoreCase = true) }).take(25)
            state.copy(recentSearches = updated)
        }
        val previous = historyMutationJob
        historyMutationJob = viewModelScope.launch(ioDispatcher) {
            previous?.join()
            // A write can fail (storage full, say); the search still shows in the list for now, and nothing crashes.
            try {
                if (directBootManager.get().isUserUnlocked.value) {
                    historyDao.get().recordAndPrune(trimmed, System.currentTimeMillis(), 25)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.util.Log.w("IntelligentSearch", "Failed to save a search", e)
            }
        }
    }

    fun removeSearchHistory(query: String) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return
        _uiState.update { state ->
            state.copy(recentSearches = state.recentSearches.filterNot { it.equals(trimmed, ignoreCase = true) })
        }
        val previous = historyMutationJob
        historyMutationJob = viewModelScope.launch(ioDispatcher) {
            previous?.join()
            try {
                if (directBootManager.get().isUserUnlocked.value) {
                    historyDao.get().deleteByQuery(trimmed)
                    selectionMemory.get().forgetQuery(trimmed)
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.util.Log.w("IntelligentSearch", "Failed to remove a search", e)
            }
        }
    }

    /** The calculation on show for the query being typed, kept as "ans" once that query ends. */
    @Volatile
    private var computationOnShow: com.pixel.intelligentsearch.core.search.CalculatorMemory.Entry? = null

    private fun formatFollowUpAmount(value: Double): String =
        if (!value.isFinite()) "0"
        else java.math.BigDecimal.valueOf(value).stripTrailingZeros().toPlainString()

    private fun noteComputation(math: com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine.MathEvaluationResult?) {
        computationOnShow = (math as? com.pixel.intelligentsearch.core.search.MathematicalExpressionEngine.MathEvaluationResult.Computation)
            ?.let { com.pixel.intelligentsearch.core.search.CalculatorMemory.Entry(it.formattedResult, it.numericValue) }
    }

    /**
     * Keeps the calculation that was on show when its query ended, as the calculator's "ans" and in its Earlier row.
     * Only while searches are kept at all: with Previous Searches off, or over Tor, nothing typed is remembered.
     */
    private fun keepComputation() {
        val done = computationOnShow ?: return
        computationOnShow = null
        val settings = settingsState.value
        val memory = unifiedSearchCoordinator.get().calculatorMemory
        if (settings.searchPreviousSearches && !com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(settings.searchEngine)) {
            memory.keep(done.shown, done.value)
        } else {
            // Searches aren't being kept, so neither are earlier results.
            memory.clear()
        }
    }

    /** Commits the currently displayed calculation into calculator memory (`ans`) when the user presses `=`. */
    fun commitMathResult() {
        keepComputation()
    }

    private fun mathAnsFor(query: String, math: String?, allowDiskRead: Boolean = true): String? {
        if (math == null) return null
        val coordinator = unifiedSearchCoordinator.get()
        if (!coordinator.calculatorMemoryInUse()) return null
        return coordinator.calculatorMemory
            .takeIf { it.usesAns(query, allowDiskRead = allowDiskRead) }
            ?.ans(allowDiskRead)?.let { "ans = ${it.shown}" }
    }

    private fun earlierFor(
        math: String?,
        allowDiskRead: Boolean = true
    ): List<com.pixel.intelligentsearch.core.search.CalculatorMemory.Entry> {
        if (math == null) return emptyList()
        val coordinator = unifiedSearchCoordinator.get()
        return if (!coordinator.calculatorMemoryInUse()) emptyList()
        else coordinator.calculatorMemory.earlier(allowDiskRead)
    }

    fun clearSearchHistory() {
        // Earlier calculations and contextual app-rank weights are things learned from usage too.
        unifiedSearchCoordinator.get().calculatorMemory.clear()
        nativeAppPredictionProvider.get().clearContextSignals()
        val currentSearches = _uiState.value.recentSearches
        // Ignore a repeat clear when history is already empty and an Undo snapshot is held,
        // so double-tapping Clear All never wipes lastClearedHistory or lastClearedPicks.
        if (currentSearches.isEmpty() && lastClearedHistory.isNotEmpty()) return
        val gen = historyMutationGen.incrementAndGet()
        if (currentSearches.isNotEmpty()) {
            // Snapshot before going async so an immediate Undo restores this clear, not an older one.
            // Descending timestamps keep the original most-recent-first order on restore.
            val now = System.currentTimeMillis()
            lastClearedHistory = currentSearches.mapIndexed { index, query -> HistoryEntity(query, now - index) }
            _uiState.update { state -> state.copy(recentSearches = emptyList()) }
        }
        val previous = historyMutationJob
        historyMutationJob = viewModelScope.launch(ioDispatcher) {
            previous?.join()
            try {
                if (directBootManager.get().isUserUnlocked.value) {
                    val dao = historyDao.get()
                    val dbHistory = dao.getSearchHistory()
                    if (dbHistory.isNotEmpty() && historyMutationGen.get() == gen) {
                        lastClearedHistory = dbHistory
                    }
                    dao.clearHistory()
                    // What was typed before each pick is search history too; how often results were opened stays.
                    val clearedPicks = selectionMemory.get().clearPicks()
                    if (clearedPicks.isNotEmpty()) lastClearedPicks = clearedPicks
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.util.Log.w("IntelligentSearch", "Failed to clear search history", e)
            }
        }
    }

    fun undoClearSearchHistory() {
        val toRestore = lastClearedHistory
        if (toRestore.isEmpty()) return
        historyMutationGen.incrementAndGet()
        lastClearedHistory = emptyList()
        _uiState.update { state -> state.copy(recentSearches = toRestore.map { it.query }) }
        val previous = historyMutationJob
        historyMutationJob = viewModelScope.launch(ioDispatcher) {
            previous?.join()
            try {
                if (directBootManager.get().isUserUnlocked.value) {
                    historyDao.get().insertSearches(toRestore)
                    val picks = lastClearedPicks
                    if (picks.isNotEmpty()) {
                        selectionMemory.get().restore(picks)
                        lastClearedPicks = emptyMap()
                    }
                }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                android.util.Log.w("IntelligentSearch", "Failed to restore search history", e)
            }
        }
    }

    fun dismissDirectAction(action: DirectAction, dismissKeyOverride: String? = null) {
        // The clipboard is read again on every reopen; a dismissed suggestion for the same clip stays dismissed.
        val existingKey = initialClipboardSuggestions.firstOrNull { it.action == action }?.dismissKey
        val nextKey = dismissKeyOverride ?: existingKey
        if (nextKey != null) dismissedClipKey = nextKey
        initialClipboardSuggestions = initialClipboardSuggestions.filterNot { it.action == action }
        _uiState.update { state ->
            // A dismissed action is no longer what Enter runs.
            state.copy(
                directActions = state.directActions.filter { it != action },
                enterAction = state.enterAction.takeIf { it != action },
                guessedAction = state.guessedAction.takeIf { it != action }
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Pins (the results' long-press menus and the Pinned row)
    // ---------------------------------------------------------------------------------------------

    /** Finds the pinned results that can be shown now (indexed, their source on, not hidden) for the empty overlay. */
    private fun refreshPinned() {
        if (resultShortcutStore.get().current.pinned.isEmpty()) {
            _uiState.update { if (it.pinned.isEmpty()) it else it.copy(pinned = emptyList()) }
            return
        }
        pinnedRefreshTrigger.tryEmit(Unit)
    }

    /**
     * Names the pins and what ranking learned as this version does, by the kind of profile an app is in rather than
     * the number an older version used, which changes when a work profile is made again or a backup goes to another
     * phone ([com.pixel.intelligentsearch.core.search.ResultKeys.current]); with [ranking], what ranking learned too.
     * A pin whose profile is gone, or a Private Space app's (which can't be pinned, but an earlier version allowed it),
     * is dropped: it would never show, its menu couldn't unpin it, and every backup would carry it. Only once
     * [profiles] has been read (the personal profile is always in it), so a work app's pin isn't taken for one whose
     * profile is gone.
     */
    private fun useCurrentKeys(profiles: List<com.pixel.intelligentsearch.core.profile.ProfileDescriptor>, ranking: Boolean) {
        if (profiles.none { it.profileType == ProfileType.PERSONAL }) return
        val byUser = profiles.associate { it.userHandle.hashCode() to it.profileType }
        val store = resultShortcutStore.get()
        if (store.current.entries.any { com.pixel.intelligentsearch.core.search.ResultKeys.isOlderAppKey(it.key) }) {
            store.update { it.withCurrentKeys(byUser) }
        }
        if (ranking) viewModelScope.launch(ioDispatcher) { selectionMemory.get().useCurrentKeys(byUser) }
    }

    /**
     * The result a [com.pixel.intelligentsearch.core.search.ResultKeys] key names, if it can be offered now: an
     * [AppItem], [ContactItem], [FileItem] or [com.pixel.intelligentsearch.core.search.AndroidSettingResult]. Its
     * source must be on, and a hidden app stays hidden.
     */
    private fun resolveShortcut(key: String): Any? {
        val settings = settingsState.value
        return when (com.pixel.intelligentsearch.core.search.ResultKeys.kindOf(key)) {
            com.pixel.intelligentsearch.core.search.ResultKind.APP -> if (!settings.searchApps) null else {
                val app = unifiedSearchCoordinator.get().indexedResult(key) as? AppItem
                    ?: _uiState.value.allApps.firstOrNull { com.pixel.intelligentsearch.core.search.ResultKeys.app(it) == key }
                app?.takeIf { it.packageName !in settings.hiddenApps }
            }
            com.pixel.intelligentsearch.core.search.ResultKind.CONTACT ->
                if (settings.searchContacts) unifiedSearchCoordinator.get().indexedResult(key) as? ContactItem else null
            com.pixel.intelligentsearch.core.search.ResultKind.FILE ->
                if (settings.searchFiles) unifiedSearchCoordinator.get().indexedResult(key) as? FileItem else null
            com.pixel.intelligentsearch.core.search.ResultKind.SETTING ->
                com.pixel.intelligentsearch.core.search.ResultKeys.settingId(key)?.let(androidSettingsSearch.get()::page)
            null -> null
        }
    }

    private var phoneReadingJob: Job? = null
    /** The last query the phone's AI put into the app's own words, and those words. */
    @Volatile private var phoneReading: Pair<String, String>? = null

    /**
     * Once the user stops typing a request nothing here could read ("don't let me forget the dentist tomorrow at 3"),
     * asks the phone's own AI to put it into words the app knows, and searches again with them. Only on the phone, only
     * for what reads like a request, and what comes of it only ever waits for a tap.
     */
    private fun requestPhoneReading(query: String) {
        phoneReadingJob?.cancel()
        if (phoneReading?.first != query) phoneReading = null
        if (!customPrefs[SettingsManager.AI_ANSWERS_ENABLED] || !customPrefs[SettingsManager.AI_ON_PHONE]) return
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.aiBlock(customPrefs) != null) return
        if (phoneReading != null || !_queryConfirmed.value || !com.pixel.intelligentsearch.core.ai.PhrasedRequest.mayBeOne(query)) return
        phoneReadingJob = viewModelScope.launch(defaultDispatcher) {
            delay(PHONE_READING_PAUSE_MS)
            localResultsReady?.await()
            val shown = _uiState.value
            if (shown.query != query || shown.directActions.isNotEmpty() || shown.instantAnswer != null || shown.naturalAppSearch != null) return@launch
            val command = aiAnswers.get().rephrase(query) ?: return@launch
            withContext(Dispatchers.Main) {
                if (_uiState.value.query != query) return@withContext
                phoneReading = query to command
                executeLocalSearch(query)
            }
        }
    }

    private var aiJob: Job? = null
    @Volatile private var aiTriedProviders: Set<com.pixel.intelligentsearch.core.ai.AiProvider> = emptySet()

    private fun hasAiKeyFor(provider: com.pixel.intelligentsearch.core.ai.AiProvider): Boolean =
        runCatching {
            context.appEntryPoint.aiKeyVault().hasUsableKey(provider)
        }.getOrDefault(false)

    /**
     * Stops an in-flight AI stream: if text has already streamed, freezes it in place as complete (cut short) so the
     * user can read and copy what arrived; if nothing arrived yet, clears the card so the Ask row returns.
     */
    fun cancelAi() {
        aiJob?.cancel()
        aiJob = null
        val query = _uiState.value.query
        val current = _aiAnswerState.value ?: _uiState.value.aiAnswer
        if (current is com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer && current.text.isNotEmpty() && !current.done) {
            val stopped = current.copy(done = true, truncated = true)
            _aiAnswerState.value = stopped
            _uiState.update { if (it.query == query) it.copy(aiAnswer = stopped) else it }
        } else if (current != null && current.earlier.isNotEmpty() && current !is com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed &&
            (current as? com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer)?.done != true
        ) {
            // A follow-up stopped before a word came: the answer it followed is back.
            val last = current.earlier.last()
            val before = com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer(
                current.provider, last.question, last.answer, done = true, earlier = current.earlier.dropLast(1),
                onPhone = current.onPhone
            )
            _aiAnswerState.value = before
            _uiState.update { if (it.query == query) it.copy(aiAnswer = before) else it }
        } else if (current is com.pixel.intelligentsearch.core.ai.AiAnswerState.Asking ||
            (current is com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer && current.text.isEmpty())
        ) {
            _aiAnswerState.value = null
            _fallbackAiProvider.value = null
            _uiState.update { if (it.query == query) it.copy(aiAnswer = null) else it }
        }
    }

    /**
     * Ask: sends the current query's question to the chosen AI provider (with the user's key) and streams its answer
     * into [aiAnswerState] (syncing [SearchUiState.aiAnswer] only on lifecycle transitions). If the primary provider
     * fails with a retryable/provider error and another provider has a stored key (while respecting [NetworkPolicy]),
     * automatically falls back without permanently overwriting the user's preferred provider.
     */
    fun askAi() {
        val query = _uiState.value.query
        // Try Again retries the exact failed turn on the exact destination (on-phone vs cloud provider).
        val failed = _aiAnswerState.value as? com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed
        val isImplied = _uiState.value.aiOfferImplied
        if (failed != null) {
            val targetQuestion = if (failed.earlier.isEmpty()) query else failed.question
            streamAi(
                query = query,
                question = targetQuestion,
                earlier = failed.earlier,
                answeredBy = failed.provider.takeUnless { failed.onPhone },
                forceOnPhone = failed.onPhone,
                implied = isImplied
            )
            return
        }
        if (_uiState.value.askAi == null) return
        streamAi(query, query, emptyList(), implied = isImplied)
    }

    /** Asks [text] after the answer on screen, with the conversation so far, in the same card. */
    fun askAiFollowUp(text: String) {
        val current = _aiAnswerState.value as? com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer ?: return
        if (!current.done || text.isBlank()) return
        streamAi(
            _uiState.value.query, text,
            current.earlier + com.pixel.intelligentsearch.core.ai.AiTurn(current.question, current.text),
            // The conversation goes on where it began: with the provider that answered, or on the phone.
            answeredBy = current.provider.takeUnless { current.onPhone },
            forceOnPhone = current.onPhone
        )
    }

    private fun streamAi(
        query: String,
        question: String,
        earlier: List<com.pixel.intelligentsearch.core.ai.AiTurn>,
        answeredBy: com.pixel.intelligentsearch.core.ai.AiProvider? = null,
        forceOnPhone: Boolean = false,
        implied: Boolean = false
    ) {
        aiTriedProviders = emptySet()
        _fallbackAiProvider.value = null
        val engine = aiAnswers.get()
        val usesPhone = forceOnPhone || (answeredBy == null && engine.usesPhone)
        startAiAnswerStream(
            query = query,
            provider = { answeredBy ?: engine.provider },
            stream = { engine.ask(question, providerOverride = answeredBy, earlier = earlier, forceOnPhone = usesPhone, implied = implied) },
            hasKey = ::hasAiKeyFor,
            networkAllowed = { com.pixel.intelligentsearch.core.security.NetworkPolicy.aiBlock(customPrefs) == null },
            // Never auto-fall back when the destination is pinned (on-phone or an explicitly chosen/retried provider).
            streamForFallback = if (usesPhone || answeredBy != null) null else { altProvider ->
                engine.ask(question, providerOverride = altProvider, earlier = earlier, implied = implied)
            },
            onPhone = usesPhone,
            askedQuestion = question,
            earlierTurns = earlier
        )
    }

    /** Asks the current query's question explicitly through an alternate configured [targetProvider]. */
    fun askAiWithProvider(targetProvider: com.pixel.intelligentsearch.core.ai.AiProvider) {
        val query = _uiState.value.query
        val isImplied = _uiState.value.aiOfferImplied
        if (query.isBlank()) return
        if (com.pixel.intelligentsearch.core.security.NetworkPolicy.aiBlock(customPrefs) != null) return
        _fallbackAiProvider.value = null
        val engine = aiAnswers.get()
        val asked = _aiAnswerState.value?.takeIf { it.earlier.isNotEmpty() }
        val targetQuestion = asked?.question ?: query
        val targetEarlier = asked?.earlier.orEmpty()
        startAiAnswerStream(
            query = query,
            provider = { targetProvider },
            stream = { engine.ask(targetQuestion, providerOverride = targetProvider, earlier = targetEarlier, implied = isImplied) },
            hasKey = ::hasAiKeyFor,
            networkAllowed = { com.pixel.intelligentsearch.core.security.NetworkPolicy.aiBlock(customPrefs) == null },
            askedQuestion = targetQuestion,
            earlierTurns = targetEarlier
        )
    }

    internal fun startAiAnswerStream(
        query: String,
        provider: () -> com.pixel.intelligentsearch.core.ai.AiProvider,
        stream: () -> Flow<com.pixel.intelligentsearch.core.ai.AiAnswerState>,
        hasKey: (com.pixel.intelligentsearch.core.ai.AiProvider) -> Boolean = { false },
        networkAllowed: () -> Boolean = { false },
        streamForFallback: ((com.pixel.intelligentsearch.core.ai.AiProvider) -> Flow<com.pixel.intelligentsearch.core.ai.AiAnswerState>)? = null,
        onPhone: Boolean = false,
        askedQuestion: String = query,
        earlierTurns: List<com.pixel.intelligentsearch.core.ai.AiTurn> = emptyList()
    ) {
        aiJob?.cancel()
        _fallbackAiProvider.value = null
        aiJob = viewModelScope.launch {
            class TerminalFailureSignal(val failure: com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed) : Throwable()
            suspend fun runStream(
                activeProvider: () -> com.pixel.intelligentsearch.core.ai.AiProvider,
                activeStream: () -> Flow<com.pixel.intelligentsearch.core.ai.AiAnswerState>,
                isOnPhone: Boolean
            ): com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed? {
                var terminalFailure: com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed? = null
                try {
                    activeStream().collect { state ->
                        if (_uiState.value.query != query) return@collect
                        if (state is com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed) {
                            throw TerminalFailureSignal(state)
                        }
                        _aiAnswerState.value = state
                        // Mid-stream Answer deltas emit only on [aiAnswerState]; lifecycle transitions (start, done, failed)
                        // sync into [SearchUiState.aiAnswer] so outer UI, keyboard nav, and enter-key rules stay consistent.
                        val isStreamingDelta = state is com.pixel.intelligentsearch.core.ai.AiAnswerState.Answer &&
                            !state.done &&
                            _uiState.value.aiAnswer != null
                        if (!isStreamingDelta) {
                            _uiState.update { if (it.query == query) it.copy(aiAnswer = state) else it }
                        }
                    }
                } catch (signal: TerminalFailureSignal) {
                    terminalFailure = signal.failure
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Throwable) {
                    terminalFailure = com.pixel.intelligentsearch.core.ai.AiAnswerState.Failed(
                        provider = if (isOnPhone) com.pixel.intelligentsearch.core.ai.AiProvider.GEMINI else activeProvider(),
                        question = askedQuestion,
                        problem = if (isOnPhone) com.pixel.intelligentsearch.core.ai.AiProblem.PHONE else com.pixel.intelligentsearch.core.ai.AiProblem.PROVIDER,
                        earlier = earlierTurns,
                        onPhone = isOnPhone
                    )
                }
                return terminalFailure
            }

            var failed = runStream(provider, stream, onPhone)
            val answered = _aiAnswerState.value
            if (_uiState.value.query == query && (onPhone || failed?.onPhone == true || (failed == null && answered?.onPhone == true))) {
                // The phone answered, or couldn't: a provider with a key is one tap away, never asked by itself, since
                // only that tap may send the question anywhere.
                val alternate = if (networkAllowed()) withContext(ioDispatcher) {
                    (listOf(provider()) + com.pixel.intelligentsearch.core.ai.AiProvider.entries).firstOrNull(hasKey)
                } else null
                if (_uiState.value.query != query) return@launch
                _fallbackAiProvider.value = alternate
                if (failed != null) {
                    _aiAnswerState.value = failed
                    _uiState.update { if (it.query == query) it.copy(aiAnswer = failed) else it }
                }
                return@launch
            }
            if (failed != null && _uiState.value.query == query) {
                aiTriedProviders = aiTriedProviders + failed.provider
                if (streamForFallback != null && failed.problem in AI_AUTO_FALLBACK_PROBLEMS && networkAllowed()) {
                    val autoAlt = withContext(ioDispatcher) {
                        nextFallbackAiProvider(failed.provider, failed.problem, aiTriedProviders, hasKey)
                    }
                    if (autoAlt != null && _uiState.value.query == query) {
                        aiTriedProviders = aiTriedProviders + autoAlt
                        failed = runStream({ autoAlt }, { streamForFallback(autoAlt) }, isOnPhone = false)
                    }
                }
            }
            if (failed != null && _uiState.value.query == query) {
                aiTriedProviders = aiTriedProviders + failed.provider
                val manualAlt = if (networkAllowed()) {
                    withContext(ioDispatcher) {
                        nextFallbackAiProvider(failed.provider, failed.problem, aiTriedProviders, hasKey)
                    }
                } else null
                _fallbackAiProvider.value = manualAlt
                _aiAnswerState.value = failed
                _uiState.update { if (it.query == query) it.copy(aiAnswer = failed) else it }
            }
        }
    }

    fun setPinned(key: String, title: String, pinned: Boolean) =
        resultShortcutStore.get().update { it.withPinned(key, title, pinned) }

    /** Hide from Results: the app joins the hidden apps (Manage Hidden Apps lists it) and leaves the results now. */
    fun hideApp(packageName: String) {
        val hidden = settingsManager[SettingsManager.HIDDEN_APPS]
        if (packageName in hidden) return
        settingsManager.set(SettingsManager.HIDDEN_APPS, hidden + packageName)
        nativeAppPredictionProvider.get().purgePackages(setOf(packageName))
        viewModelScope.launch(ioDispatcher) {
            selectionMemory.get().purgePackages(setOf(packageName))
        }
        _uiState.update { state ->
            state.copy(
                allApps = state.allApps.filterNot { it.packageName == packageName },
                recentApps = state.recentApps.filterNot { it.packageName == packageName },
                filteredApps = state.filteredApps.filterNot { it.packageName == packageName },
                pinned = state.pinned.filterNot { it is AppItem && it.packageName == packageName },
                androidSettings = state.androidSettings.filterNot { it.app?.packageName == packageName },
                appShortcuts = state.appShortcuts.filterNot { it.packageName == packageName },
                naturalAppSearch = state.naturalAppSearch?.takeIf { it.bang.targetPackage != packageName }
            )
        }
    }

    /** Cached 24-hour clock flag refreshed off-Main on [loadInitialData] (avoids Main-thread IPC in composition). */
    fun is24HourClock(): Boolean = is24HourFormat()

    /**
     * Batch-resolves unified local [com.pixel.intelligentsearch.core.search.PersonHub]s for [contacts]
     * off the Main thread using the already-indexed in-memory Contacts, Calendar, Files, and pre-filtered
     * active Notifications snapshots (0 IPC, 0 disk I/O).
     */
    fun resolvePersonHubsBatch(
        contacts: List<ContactItem>,
        activeNotifications: List<com.pixel.intelligentsearch.core.glance.IndexedNotification>,
        nowMs: Long = System.currentTimeMillis()
    ): Map<String, com.pixel.intelligentsearch.core.search.PersonHub> {
        if (contacts.isEmpty()) return emptyMap()
        val corpus = corpusIndexManager.get()
        val settings = settingsState.value
        val files = if (settings.searchFiles) corpus.filesSnapshot else emptyList()
        return com.pixel.intelligentsearch.core.search.PersonHubResolver.resolveBatch(
            contacts = contacts,
            allContacts = corpus.contactsSnapshot,
            notifications = activeNotifications,
            calendarEvents = corpus.calendarEventsSnapshot,
            files = files,
            hiddenApps = settings.hiddenApps,
            nowMs = nowMs
        )
    }

    @Volatile
    private var chipSelectedNaturalPrefix: String? = null

    /**
     * Marks [prefix] as explicitly chosen via a Best Match `"Search in <App>"` / `"Ask <App>"` chip
     * so pressing Enter launches that app even for everyday-word names like Amazon, Gemini, or Claude,
     * until the user backspaces past [prefix].
     */
    fun selectNaturalSearchChip(prefix: String) {
        val normalized = prefix.trim().lowercase(Locale.ROOT)
        chipSelectedNaturalPrefix = if (normalized.isNotEmpty()) "$normalized " else null
        onQueryChanged(prefix)
    }

    /**
     * Returns the natural zero-syntax trigger (e.g. `"youtube"`, `"google maps"`) for [packageName] when
     * Web Search is enabled, Tor is not selected, the app is not hidden, and its bang is enabled.
     */
    fun naturalSearchTriggerFor(packageName: String): String? {
        val settings = settingsState.value
        if (!settings.searchWeb ||
            com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(settings.searchEngine) ||
            packageName in settings.hiddenApps
        ) return null
        return bangManager.get().naturalTriggerForPackage(packageName)
    }

    /** Returns indexed personal-profile shortcuts for [packageName], excluding hidden and Private Space apps. */
    fun shortcutsForPackage(packageName: String): List<AppShortcutItem> {
        val settings = settingsState.value
        if (!settings.searchApps || packageName in settings.hiddenApps) return emptyList()
        return corpusIndexManager.get().shortcutsForPackage(packageName).filterNot { it.inPrivateSpace }
    }

    /** Builds the native/web launch intent for a matched zero-syntax app search. */
    fun dispatchNaturalAppSearchIntent(parsed: com.pixel.intelligentsearch.core.bangs.ParsedBangQuery): android.content.Intent =
        bangManager.get().dispatchBangSearch(parsed)

    /** Returns the validated HTTPS web URL for a matched zero-syntax app search (used under Tor). */
    fun naturalAppSearchWebAddress(parsed: com.pixel.intelligentsearch.core.bangs.ParsedBangQuery): String =
        bangManager.get().bangWebUri(parsed).toString()

    /** Clears all recalled dismissed notifications from in-memory RAM immediately. */
    fun clearDismissedNotifications() {
        context.appEntryPoint.notificationIndex().clearDismissed()
    }

    /** Intent for a bang query such as "!yt cats", or null when [query] contains no known bang. */
    fun resolveBangIntent(query: String): android.content.Intent? {
        val manager = bangManager.get()
        return manager.parseBangQuery(query)?.let(manager::dispatchBangSearch)
    }

    /** The web address a bang would open (never an app), or null if [query] isn't a bang. */
    fun resolveBangWebAddress(query: String): String? {
        val manager = bangManager.get()
        return manager.parseBangQuery(query)?.let(manager::bangWebUri)?.toString()
    }

    /**
     * Remembers that [result] (an [AppItem], [ContactItem] or [FileItem]) was opened from search, and what was typed
     * for it, so ranking learns from it. What was typed is kept only while searches are remembered (Previous Searches
     * on, and not with Tor as the engine); Private Space apps leave no trace.
     */
    fun recordOpened(result: Any) {
        // Only counted, never what was opened: once the app has been well used it asks for a rating, one time.
        viewModelScope.launch(ioDispatcher) { RatingAsk.countOpen(context) }
        val key = when (result) {
            is AppItem -> if (result.inPrivateSpace) null else com.pixel.intelligentsearch.core.search.ResultKeys.app(result)
            is ContactItem -> com.pixel.intelligentsearch.core.search.ResultKeys.contact(result)
            is FileItem -> com.pixel.intelligentsearch.core.search.ResultKeys.file(result)
            else -> null
        } ?: return
        val settings = settingsState.value
        val keepsSearches = settings.searchPreviousSearches &&
            !com.pixel.intelligentsearch.core.security.NetworkPolicy.isTorEngine(settings.searchEngine)
        // What was typed for it is the words searched for: "jo", whether typed as "jo" or as "@jo".
        val query = _uiState.value.let { it.scoped?.rest ?: it.query }.takeIf { keepsSearches }
        viewModelScope.launch(ioDispatcher) { selectionMemory.get().record(key, query) }
    }

    fun notifyAppLaunch(packageName: String) {
        nativeAppPredictionProvider.get().notifyAppLaunch(packageName)
    }

    fun unlockPrivateSpace(activity: android.app.Activity): com.pixel.intelligentsearch.core.profile.MultiProfileManager.ProfileUnlockOutcome {
        val outcome = privateSpaceManager.get().requestUnlockPrivateSpace(activity)
        if (outcome == com.pixel.intelligentsearch.core.profile.MultiProfileManager.ProfileUnlockOutcome.UNLOCKED) {
            viewModelScope.launch(ioDispatcher) {
                multiProfileManager.get().refreshProfiles()
                corpusIndexManager.get().reindexApps()
            }
        }
        return outcome
    }

    override fun onCleared() {
        setClipboardListenerEnabled(false)
        aiJob?.cancel()
        aiJob = null
        spellingSuggester?.close()
        spellingSuggester = null
        searchJob?.cancel()
        searchJob = null
        initialDataJob?.cancel()
        initialDataJob = null
    }
}

/**
 * Whether [SearchViewModel] must call `ClipboardManager.getPrimaryClip()` for a clip whose
 * `ClipDescription.timestamp` is [clipTimestamp]: skipped when unchanged so Android 12+ does not
 * fire repeated "pasted from your clipboard" toasts on every overlay reopen or dismissed clip.
 */
internal fun shouldReadPrimaryClip(
    clipTimestamp: Long,
    lastTimestamp: Long,
    dirty: Boolean,
    engineChanged: Boolean
): Boolean = dirty || engineChanged || clipTimestamp <= 0L || clipTimestamp != lastTimestamp

/** AI failures that can benefit from trying another configured provider. */
internal val AI_FALLBACK_ELIGIBLE_PROBLEMS = setOf(
    com.pixel.intelligentsearch.core.ai.AiProblem.PROVIDER,
    com.pixel.intelligentsearch.core.ai.AiProblem.TIMEOUT,
    com.pixel.intelligentsearch.core.ai.AiProblem.QUOTA,
    com.pixel.intelligentsearch.core.ai.AiProblem.MODEL,
    com.pixel.intelligentsearch.core.ai.AiProblem.BAD_KEY
)

/** Transient/provider AI failures that automatically fall back to another configured provider. */
internal val AI_AUTO_FALLBACK_PROBLEMS = setOf(
    com.pixel.intelligentsearch.core.ai.AiProblem.PROVIDER,
    com.pixel.intelligentsearch.core.ai.AiProblem.TIMEOUT,
    com.pixel.intelligentsearch.core.ai.AiProblem.QUOTA
)

/**
 * Picks the next configured AI provider with a stored key after [failedProvider] failed with [problem],
 * excluding [tried] providers; null when the problem isn't provider-specific or no alternate key exists.
 */
internal fun nextFallbackAiProvider(
    failedProvider: com.pixel.intelligentsearch.core.ai.AiProvider,
    problem: com.pixel.intelligentsearch.core.ai.AiProblem,
    tried: Set<com.pixel.intelligentsearch.core.ai.AiProvider>,
    hasKey: (com.pixel.intelligentsearch.core.ai.AiProvider) -> Boolean
): com.pixel.intelligentsearch.core.ai.AiProvider? {
    if (problem !in AI_FALLBACK_ELIGIBLE_PROBLEMS) return null
    val excluded = tried + failedProvider
    return com.pixel.intelligentsearch.core.ai.AiProvider.entries.firstOrNull { it !in excluded && hasKey(it) }
}

/**
 * [query] with its bang word, the one starting at [start] (see [SearchUiState.bangWordStart]), replaced by [prefix]:
 * a first word changes alone and the words after it stay ("!y cats" to "!yt cats"); a later one runs to the end, as
 * the suggestions read it ("cats !play s" to "cats !ps "). With no word found, the bang alone.
 */
internal fun replaceBangWord(query: String, start: Int, prefix: String): String = when {
    start < 0 || start > query.length -> "$prefix "
    start == 0 -> {
        val rest = query.substringAfter(' ', "")
        if (rest.isEmpty()) "$prefix " else "$prefix $rest"
    }
    else -> query.substring(0, start) + prefix + " "
}
