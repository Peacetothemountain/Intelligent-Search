package com.pixel.intelligentsearch.feature.search

import android.content.SharedPreferences
import com.pixel.intelligentsearch.core.ai.AiAnswers
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.IntelligentSearchSettings
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.search.AndroidSettingResult
import com.pixel.intelligentsearch.core.search.AndroidSettingsCatalog
import com.pixel.intelligentsearch.core.search.AppSettingsCatalog
import com.pixel.intelligentsearch.core.search.ResultKeys
import com.pixel.intelligentsearch.core.security.CustomSearchUrl
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.feature.settings.TutorialDemo
import com.pixel.intelligentsearch.feature.settings.TutorialManager
import com.pixel.intelligentsearch.feature.settings.TutorialStepInfo

/**
 * Whether search opens with the field focused and the keyboard up (Show Keyboard When Search Opens). Every way in
 * reads it: the overlay for its focus, and the activity for the window's keyboard mode.
 */
internal fun keyboardUpOnOpen(prefs: SharedPreferences): Boolean = prefs[SettingsManager.SHOW_KEYBOARD_ON_OPEN]

/**
 * The engine's name as the search bar and "Search …" show it. A custom engine goes by the Search App Name the user
 * gave it in Web Search, or, left at its default, by its address's site name; until its address is valid, searches
 * go to Google, and so does the name.
 */
internal fun searchProviderName(engine: String, customUrl: String, customName: String): String = when (engine) {
    "DuckDuckGo", "Bing", "Google" -> engine
    "Custom" -> CustomSearchUrl.displayName(customUrl)?.let { fromAddress ->
        CustomSearchUrl.sanitizeEngineName(customName).trim()
            .takeIf { it.isNotBlank() && it != SettingsManager.CUSTOM_SEARCH_ENGINE_NAME.default } ?: fromAddress
    } ?: "Google"
    else -> engine.ifBlank { "Google" }
}

/**
 * The first-run tutorial's steps on the search screen; Settings carries on from [TutorialManager.FIRST_SETTINGS_STEP].
 * Just Type It and Discover play here, over the real search bar: Discover's switch puts its button in that bar.
 */
internal val OverlayTutorialSteps = mapOf(
    0 to TutorialStepInfo("Welcome", "Thanks for installing Intelligent Search. Here's a quick tour of what it can do. [bugdroid]", showArrow = false),
    1 to TutorialStepInfo("Search Bar", "This is your search bar. Start typing to find apps or search the web. Turn on contact and file search in Settings, and swipe a recent search away to remove it.", showArrow = true),
    2 to TutorialStepInfo(
        "Just Type It",
        "Answers show as you type: a sum, a conversion, a word to define, a city's weather or \"timer 10 min\". " +
            "Start with > to search only settings, or @ for contacts.",
        showArrow = false,
        demo = TutorialDemo.Answers
    ),
    3 to TutorialStepInfo(
        "Discover",
        "Your day on one page: the weather, your next event, quick controls and cards you arrange yourself.",
        showArrow = false,
        demo = TutorialDemo.Discover
    ),
    TutorialManager.SETTINGS_BUTTON_STEP to TutorialStepInfo("Settings", "Tap the Settings button ([three_bars]) to choose what search shows and how it looks. Tap Next to open Settings now.", showArrow = true, showCircle = true)
)

/** The name search shows for the app [packageName] ([activityName]'s icon, when known), or null when none lists it. */
internal fun launchedAppName(state: SearchUiState, packageName: String, activityName: String?): String? {
    fun AppItem.isIt() = this.packageName == packageName && (activityName == null || this.activityName == activityName)
    return (state.filteredApps.firstOrNull { it.isIt() } ?: state.allApps.firstOrNull { it.isIt() }
        ?: state.recentApps.firstOrNull { it.isIt() })?.name?.takeIf { it.isNotBlank() }
}

/** What the overlay says when an app it was asked to open didn't open. */
internal fun couldNotOpenAppMessage(name: String?): String = if (name == null) "Couldn't open the app." else "Couldn't open $name."

/** Filters hidden apps and deduplicates launcher icons per `(packageName, activityName, userHandle)`. */
internal fun visibleAppsIn(state: SearchUiState, hiddenApps: Set<String>): List<AppItem> =
    state.filteredApps
        .filter { !hiddenApps.contains(it.packageName) }
        .distinctBy { Triple(it.packageName, it.activityName, it.userHandle) }

/** Picks the top Best Match across enabled search domains for [state] and [apps]. */
internal fun bestMatchIn(
    state: SearchUiState,
    apps: List<AppItem>,
    settingsState: IntelligentSearchSettings,
    appWeight: Int,
    contactWeight: Int,
    fileWeight: Int
): Any? = BestMatch.find(
    // A search limited to one kind of result ("@jo") is matched by its words, without the marker.
    state.scoped?.rest ?: state.query,
    listOf(
        BestMatch.Domain(appWeight, settingsState.searchApps, apps, ResultKeys::app) { it.name },
        BestMatch.Domain(contactWeight, settingsState.searchContacts, state.contacts, ResultKeys::contact) { it.name },
        BestMatch.Domain(fileWeight, settingsState.searchFiles, state.files, ResultKeys::file) { it.name }
    ),
    learnedPick = state.learnedPick
)

/**
 * The Android Settings page Enter opens for [state], or null when Enter searches the web as before. Only a typed
 * query that is the page's own name or one of its words ("wifi", "dark mode") opens it, and only when it is the
 * first row: no answer, action, Ask, "Did you mean" or result of any section sits above it. Web suggestions that
 * are on but not in yet count as rows, so Enter can't open a page a moment before they show. With [apps] shown,
 * the apps lead, so Quick Launch keeps Enter. The Lens, Voice and Assistant rows over a bottom bar show for every
 * query, so they don't count.
 */
internal fun topSettingIn(
    state: SearchUiState,
    apps: List<AppItem>,
    fromVoice: Boolean,
    settingsState: IntelligentSearchSettings,
    suggestionsEnabled: Boolean,
    appWeight: Int,
    webWeight: Int,
    contactWeight: Int,
    fileWeight: Int
): AndroidSettingResult? {
    // A spoken query can be misheard, so it searches.
    if (fromVoice) return null
    val setting = state.androidSettings.firstOrNull()?.takeIf { it.isStrongMatch } ?: return null
    val typed = state.query.trim()
    val page = (AndroidSettingsCatalog.pages + AppSettingsCatalog.pages)
        .firstOrNull { it.id == setting.id } ?: return null
    val namesIt = typed.equals(setting.title, ignoreCase = true) || page.keywords.any { typed.equals(it.trim(), ignoreCase = true) }
    if (!namesIt) return null
    // The switch card "wifi" or "dark mode" shows is that same setting, so it doesn't count as a row above it;
    // nor does the storage answer, whose own tap opens the Storage page.
    val answerAbove = state.instantAnswer != null && state.instantAnswer.iconType != "storage"
    val rowAbove = state.mathResult != null || answerAbove || state.liveAnswer?.query == state.query ||
        state.volumeSlider != null || state.spellingSuggestion != null ||
        state.directActions.isNotEmpty() || state.aiAnswer != null ||
        (state.askAi != null && AiAnswers.questionIn(state.query) != null)
    if (rowAbove) return null
    val order = resultSectionOrder(appWeight, webWeight, contactWeight, fileWeight, state.androidSettings.any { it.isStrongMatch })
    val above = order.takeWhile { it != "android_settings" }
    val aboveIsEmpty = above.all { section ->
        when (section) {
            "apps" -> !settingsState.searchApps || apps.isEmpty()
            "web" -> !settingsState.searchWeb ||
                (!(suggestionsEnabled && NetworkPolicy.engineSuggests(settingsState.searchEngine)) &&
                    displayedSuggestions(
                        state.query, state.recentSearches, settingsState.searchPreviousSearches, state.webSuggestions, settingsState.webResultsCount
                    ).isEmpty())
            "contacts" -> !settingsState.searchContacts || state.contacts.isEmpty()
            "files" -> !settingsState.searchFiles || (state.files.isEmpty() && state.fileTypeFilter == null)
            else -> true
        }
    }
    return setting.takeIf { aboveIsEmpty }
}
