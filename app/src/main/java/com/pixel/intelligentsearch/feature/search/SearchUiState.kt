package com.pixel.intelligentsearch.feature.search

import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.*

@androidx.compose.runtime.Immutable
data class DirectAction(
    val title: String,
    val subtitle: String,
    val iconType: String,
    val intent: android.content.Intent?,
    /** Opened instead when no app takes [intent]: any maps app when Google Maps is missing, a text without WhatsApp. */
    val fallbackIntent: android.content.Intent? = null,
    /** Text to copy directly on tap (used by offline Smart Clipboard color/math offers). */
    val copyText: String? = null,
    /** Optional ARGB color to display as a live circular swatch on the row. */
    val swatchArgb: Int? = null,
    /** When true, tapping this suggestion automatically dismisses it once executed. */
    val autoDismissOnClick: Boolean = false,
    /** Clean query string when [intent] came from [webSearchLaunch], so fallback routing never uses decorated subtitles. */
    val webSearchQuery: String? = null,
    /** Run right after this one by the same tap: "timer 10 min and text Sam I'm late". */
    val then: DirectAction? = null
)

@androidx.compose.runtime.Immutable
data class InstantAnswer(
    val title: String,
    val subtitle: String,
    val iconType: String,
    /** What a tap on the card copies, for an answer that is something to copy (the phone's network address). */
    val copyText: String? = null,
    /** The answer in one sentence, for saying aloud after a voice search ("41 days until Friday, December 25, 2026"). */
    val spoken: String? = null,
    /** Optional interactive Currency Stepper metadata (swap currencies & quick amounts). */
    val currencyInstrument: com.pixel.intelligentsearch.core.search.CurrencyInstrumentData? = null,
    /** Optional interactive World-Clock Overlap Scrubber metadata (24h twilight bar + Schedule Meeting). */
    val worldClockInstrument: com.pixel.intelligentsearch.core.search.WorldClockInstrumentData? = null
)

@androidx.compose.runtime.Immutable
data class SearchUiState(
    val query: String = "",
    val allApps: List<AppItem> = emptyList(),
    val recentApps: List<AppItem> = emptyList(),
    val filteredApps: List<AppItem> = emptyList(),
    val contacts: List<ContactItem> = emptyList(),
    val files: List<FileItem> = emptyList(),
    val webSuggestions: List<WebSuggestion> = emptyList(),
    /** Android Settings pages (and App Info pages) matching the query; see [resultSectionOrder] for where they show. */
    val androidSettings: List<com.pixel.intelligentsearch.core.search.AndroidSettingResult> = emptyList(),
    val mathResult: String? = null,
    /** What "ans" stands for in the query ("ans = 55"), while the calculation on show uses it. */
    val mathAns: String? = null,
    /** Results kept from earlier calculations, newest first, for the calculator card to offer back. */
    val earlierResults: List<com.pixel.intelligentsearch.core.search.CalculatorMemory.Entry> = emptyList(),
    val instantAnswer: InstantAnswer? = null,
    val miniInstrument: com.pixel.intelligentsearch.core.search.SearchMiniInstrument? = null,
    val compoundModeRequest: com.pixel.intelligentsearch.core.system.CompoundModeRequest? = null,
    val systemToggle: com.pixel.intelligentsearch.core.ui.SystemToggleUiState? = null,
    val volumeSlider: com.pixel.intelligentsearch.core.search.SystemActionRouter.ActionResult.VolumeSlider? = null,
    val directActions: List<DirectAction> = emptyList(),
    /**
     * The action Enter runs instead of searching: a timer, alarm or reminder the query plainly asks for, with nothing
     * about it guessed ("15 min", "7:30am", "set a timer for 10 minutes", "remind me to call mom tomorrow at 5pm"; THE
     * CERTAINTY RULE FOR ENTER in [com.pixel.intelligentsearch.core.search.NaturalLanguageIntentParser]). Null when there
     * is none, when it may be meant as a search ("7:30"), or when its day or time is a guess ([guessedAction]).
     */
    val enterAction: DirectAction? = null,
    /**
     * A timer, alarm or reminder row the query reads as whose day or time was guessed ("remind me to call mom at 5",
     * "wake me up at 7", "at 6"): shown with its day and time first, for the user to tap once they see when it is for,
     * while Enter does what it does for any other query. Null when there is none, or Enter runs it ([enterAction]).
     */
    val guessedAction: DirectAction? = null,
    val recentSearches: List<String> = emptyList(),
    val hasLockedPrivateSpace: Boolean = false,
    val lastQueryLatency: Long = 0,
    val bangSuggestions: List<com.pixel.intelligentsearch.core.bangs.SearchBang> = emptyList(),
    /** Where in [query] the bang word [bangSuggestions] were found for begins; -1 when there are none. */
    val bangWordStart: Int = -1,
    val detectedBangQuery: com.pixel.intelligentsearch.core.bangs.ParsedBangQuery? = null,
    /** Zero-syntax `"<app/service> <query>"` match (e.g. `"youtube sourdough"`), suppressed when an app name starts with the query. */
    val naturalAppSearch: com.pixel.intelligentsearch.core.bangs.ParsedBangQuery? = null,
    /** Matching local Calendar events (`READ_CALENDAR`), upcoming first and deduplicated by event series. */
    val calendarEvents: List<CalendarEvent> = emptyList(),
    /** Matching in-app shortcuts (`LauncherApps` or curated fallback), excluding hidden and Private Space apps. */
    val appShortcuts: List<AppShortcutItem> = emptyList(),
    /** The query with an obvious typo fixed, offered as "Did you mean"; null when nothing is misspelled. */
    val spellingSuggestion: String? = null,
    /** What the user pinned, for the results' long-press menus. */
    val shortcuts: com.pixel.intelligentsearch.core.search.ResultShortcuts = com.pixel.intelligentsearch.core.search.ResultShortcuts.EMPTY,
    /**
     * The pinned results that can be shown now, in pin order, for the empty overlay's Pinned row: [AppItem],
     * [ContactItem], [FileItem] or [com.pixel.intelligentsearch.core.search.AndroidSettingResult].
     */
    val pinned: List<Any> = emptyList(),
    /**
     * A definition, forecast, translation or screen time worked out for the query; shown in place of [instantAnswer]'s
     * tap-through card while its [com.pixel.intelligentsearch.core.answers.LiveAnswer.query] is the query shown.
     */
    val liveAnswer: com.pixel.intelligentsearch.core.answers.LiveAnswer? = null,
    /** The query whose instant-answer lookup has finished, with [liveAnswer] or with nothing to show. */
    val liveAnswerSettled: String? = null,
    /** The forecast or translation shown before this query, which "tomorrow" or "in french" may be about. */
    val liveAnswerSubject: com.pixel.intelligentsearch.core.answers.LiveAnswerSubject? = null,
    /** The last local conversion or world clock shown before this query ("in gbp", "what about 250", "what about london"). */
    val instantFollowUpSubject: com.pixel.intelligentsearch.core.answers.InstantFollowUpSubject? = null,
    /** The conversion or live world-clock subject currently rendered for [query], committed atomically with [instantAnswer]. */
    val activeInstantSubject: com.pixel.intelligentsearch.core.answers.InstantFollowUpSubject? = null,
    /** The file type the query names ("pdf invoice"), which [files] are limited to; null when there is none. */
    val fileTypeFilter: com.pixel.intelligentsearch.core.data.FileTypeGroup? = null,
    /**
     * The one kind of result the query is limited to by its first character ("@jo": contacts matching "jo"), with the
     * words searched for; null for an ordinary search. While set, only that kind's list here has anything in it.
     */
    val scoped: com.pixel.intelligentsearch.core.search.ScopedQuery? = null,
    /** Whether [scoped]'s kind of result can't be searched: its source is switched off, or contacts may not be read. */
    val scopedSourceOff: Boolean = false,
    /** Whether [scoped]'s results for this query are in, so an empty list means nothing matches. */
    val scopedResultsIn: Boolean = false,
    /** The provider the "Ask" row offers for a question; null when there is no row (see AiAnswers.offerFor). */
    val aiOffer: com.pixel.intelligentsearch.core.ai.AiProvider? = null,
    /** Whether [aiOffer] came from an implied question (no "?" or "ask " prefix), placed below web suggestions. */
    val aiOfferImplied: Boolean = false,
    /** The answer to the question the user tapped Ask on, for this query only. */
    val aiAnswer: com.pixel.intelligentsearch.core.ai.AiAnswerState? = null,
    /**
     * The [com.pixel.intelligentsearch.core.search.ResultKeys] key of the result the user keeps picking for exactly
     * this query, which the Best Match puts first while it is among the results; null when there is none.
     */
    val learnedPick: String? = null
) {
    /**
     * The provider the Ask row shows for, or null when there is no row: besides [aiOffer], the query must not already
     * have an answer that would contradict it at the top, a timer, alarm or reminder it reads as, whether Enter runs it
     * or it waits for a tap ("ask sarah tomorrow at 6pm" and "ask sarah at 6pm" are reminders), or a definition ("what
     * does serendipity mean?" shows its meaning).
     */
    val askAi: com.pixel.intelligentsearch.core.ai.AiProvider?
        get() = aiOffer?.takeIf {
            enterAction == null && guessedAction == null && naturalAppSearch == null &&
                miniInstrument == null && compoundModeRequest == null &&
                (liveAnswer as? com.pixel.intelligentsearch.core.answers.LiveAnswer.Definition)?.query != query &&
                (!aiOfferImplied || (mathResult == null && instantAnswer == null &&
                    liveAnswer?.query != query && liveQuestion(query) == null))
        }

    /** What [query] asks to be answered inline: by its own words, else as a follow-up to the answer before it. */
    fun liveQuestion(query: String): com.pixel.intelligentsearch.core.answers.LiveAnswerQuery? =
        com.pixel.intelligentsearch.core.answers.LiveAnswerParser.parse(query) ?: followUp(query)

    /** [query] as the web needs it: a follow-up like "tomorrow" says the place it means. */
    fun webQueryFor(query: String): String {
        if (com.pixel.intelligentsearch.core.answers.LiveAnswerParser.parse(query) != null) return query
        val weather = followUp(query) as? com.pixel.intelligentsearch.core.answers.LiveAnswerQuery.Weather ?: return query
        return listOfNotNull(
            "weather",
            weather.place,
            "tomorrow".takeIf { weather.day == com.pixel.intelligentsearch.core.answers.ForecastDay.TOMORROW }
        ).joinToString(" ")
    }

    private fun followUp(query: String) = com.pixel.intelligentsearch.core.answers.LiveAnswerFollowUp.read(
        query, liveAnswerSubject, android.os.SystemClock.elapsedRealtime()
    )
}

/**
 * This state showing nothing but [scoped]'s kind of result ([contacts], [files] or [pages], the other two empty): the
 * apps, the web suggestions and every answer, action, switch and offer are taken out. [resultsIn] says the lists are
 * the ones found for this query, rather than the last query's still on screen.
 */
internal fun SearchUiState.limitedTo(
    scoped: com.pixel.intelligentsearch.core.search.ScopedQuery,
    sourceOff: Boolean,
    resultsIn: Boolean,
    contacts: List<ContactItem> = emptyList(),
    files: List<FileItem> = emptyList(),
    pages: List<com.pixel.intelligentsearch.core.search.AndroidSettingResult> = emptyList()
): SearchUiState = copy(
    scoped = scoped,
    scopedSourceOff = sourceOff,
    scopedResultsIn = resultsIn,
    filteredApps = emptyList(),
    contacts = contacts,
    files = files,
    fileTypeFilter = null,
    androidSettings = pages,
    webSuggestions = emptyList(),
    mathResult = null,
    instantAnswer = null,
    activeInstantSubject = null,
    miniInstrument = null,
    liveAnswer = null,
    compoundModeRequest = null,
    systemToggle = null,
    volumeSlider = null,
    directActions = emptyList(),
    enterAction = null,
    guessedAction = null,
    bangSuggestions = emptyList(),
    bangWordStart = -1,
    detectedBangQuery = null,
    naturalAppSearch = null,
    calendarEvents = emptyList(),
    appShortcuts = emptyList(),
    spellingSuggestion = null,
    aiOffer = null,
    aiAnswer = null
)

/**
 * This state without anything from the Private Space: its apps and the App Info rows for them in the settings
 * results. What stays on screen once the Private Space locks, until the next search.
 */
internal fun SearchUiState.withoutPrivateProfile(): SearchUiState = copy(
    allApps = allApps.filterNot { it.inPrivateSpace },
    recentApps = recentApps.filterNot { it.inPrivateSpace },
    filteredApps = filteredApps.filterNot { it.inPrivateSpace },
    pinned = pinned.filterNot { it is AppItem && it.inPrivateSpace },
    androidSettings = androidSettings.filterNot { it.app?.inPrivateSpace == true },
    appShortcuts = appShortcuts.filterNot { it.inPrivateSpace }
)

/**
 * Whether this app lives in the Private Space. Such an app leaves no trace outside it: it is never pinned, and what was
 * typed to open it is kept neither in the search history nor for ranking.
 */
internal val AppItem.inPrivateSpace: Boolean get() = isPrivateProfile || profileType == ProfileType.PRIVATE
