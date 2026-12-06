package com.pixel.intelligentsearch.core.search

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import com.pixel.intelligentsearch.core.data.AppItem
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A Settings page offered for a query: tapping it opens [intent]. [app] is set for an app's App Info page.
 * [isStrongMatch] means the query named the page outright ("battery", "wifi settings", "app info chrome"), so the
 * overlay may lift the section to just after the apps.
 *
 * Results are equal when they show and open the same thing: [id] names the page, or the app and its profile, so
 * the intent follows from it. An Intent compares by identity and can be changed, so it is left out of equality
 * and never changed once made (opening a result launches a copy), which keeps the [androidx.compose.runtime.Immutable]
 * promise honest.
 */
@androidx.compose.runtime.Immutable
class AndroidSettingResult(
    val id: String,
    val title: String,
    val subtitle: String,
    val iconType: String,
    val intent: Intent,
    val app: AppItem? = null,
    val isStrongMatch: Boolean = false,
    /** For one of Intelligent Search's own pages ([AppSettingsCatalog]), its route key: it opens there, not in Settings. */
    val appRoute: String? = null
) {
    /** What TalkBack reads for the row, e.g. "Battery settings" or "App info for Chrome". */
    val spokenLabel: String get() = if (app != null) "App info for ${app.name}" else "$title settings"

    override fun equals(other: Any?): Boolean =
        other is AndroidSettingResult && id == other.id && title == other.title && subtitle == other.subtitle &&
            iconType == other.iconType && app == other.app && isStrongMatch == other.isStrongMatch && appRoute == other.appRoute

    override fun hashCode(): Int = id.hashCode()

    override fun toString(): String = "AndroidSettingResult(id=$id, title=$title, strong=$isStrongMatch)"
}

/**
 * Matches queries against [AndroidSettingsCatalog] with the same scoring the app and contact results use
 * (prefix, word, initials, phonetic and typo-tolerant matching), and answers "app info <app>" for installed
 * apps. Only pages whose intent resolves on this phone are offered; each answer is cached for the process,
 * since the Settings app's activities don't come and go.
 */
@Singleton
class AndroidSettingsSearch @Inject constructor(@param:ApplicationContext private val context: Context) {

    private class Term(val text: String, val isTitle: Boolean) {
        val metaphone: DoubleMetaphone.MetaphoneResult = DoubleMetaphone.encode(text)
        val words: List<String> = text.split(' ')
        val wordMetaphones: List<DoubleMetaphone.MetaphoneResult> = words.map(DoubleMetaphone::encode)
        val initials: String = words.joinToString("") { it.take(1) }
    }

    private class BucketEntry(val page: AndroidSettingsCatalog.Page, val terms: List<Term>)

    private class SearchIndex(
        val pagesById: Map<String, AndroidSettingsCatalog.Page>,
        val exactBuckets: Map<String, List<BucketEntry>>,
        val firstCharBuckets: Map<Char, List<BucketEntry>>
    )

    private val searchIndex: SearchIndex by lazy {
        val allPages = AndroidSettingsCatalog.pages + AppSettingsCatalog.pages
        val pagesById = HashMap<String, AndroidSettingsCatalog.Page>(allPages.size * 2)
        val exactMap = HashMap<String, MutableList<BucketEntry>>()
        val charMap = HashMap<Char, MutableList<BucketEntry>>()
        for (page in allPages) {
            pagesById[page.id] = page
            val titleNormalized = QueryNormalizer.normalize(page.title)
            val texts = LinkedHashSet<String>(page.keywords.size + 1)
            if (titleNormalized.isNotEmpty()) texts.add(titleNormalized)
            for (kw in page.keywords) {
                val norm = QueryNormalizer.normalize(kw)
                if (norm.isNotEmpty()) texts.add(norm)
            }
            val terms = ArrayList<Term>(texts.size)
            for (t in texts) terms.add(Term(t, isTitle = t == titleNormalized))

            val termsByChar = HashMap<Char, MutableList<Term>>()
            for (term in terms) {
                exactMap.getOrPut(term.text) { ArrayList(2) }.add(BucketEntry(page, listOf(term)))
                var seenCharsMask = 0L
                var extraChars: MutableSet<Char>? = null
                for (w in term.words) {
                    if (w.isEmpty()) continue
                    val ch = w[0]
                    val bit = when (ch) {
                        in 'a'..'z' -> 1L shl (ch - 'a')
                        in '0'..'9' -> 1L shl (26 + (ch - '0'))
                        else -> 0L
                    }
                    if (bit != 0L) {
                        if ((seenCharsMask and bit) != 0L) continue
                        seenCharsMask = seenCharsMask or bit
                    } else {
                        val set = extraChars ?: HashSet<Char>(2).also { extraChars = it }
                        if (!set.add(ch)) continue
                    }
                    termsByChar.getOrPut(ch) { ArrayList(2) }.add(term)
                }
            }
            for ((ch, matchingTerms) in termsByChar) {
                charMap.getOrPut(ch) { ArrayList() }.add(BucketEntry(page, matchingTerms))
            }
        }
        SearchIndex(pagesById, exactMap, charMap)
    }

    private val unlisted: Set<String> by lazy {
        AndroidSettingsCatalog.unlisted.map(QueryNormalizer::normalize).toSet()
    }

    /** Warms the lazy catalog index off the main thread so the first search never stalls on Metaphone encoding. */
    fun preload() {
        searchIndex
        unlisted
    }

    private val resolvable = ConcurrentHashMap<String, Boolean>()

    /**
     * Settings pages and App Info pages for [rawQuery], best match first. [findApps] looks installed apps up by
     * name; it should leave out apps the user hid, and find nothing while the Apps source is off. [peopleNames] are
     * the contacts shown for the query.
     *
     * App Info is offered only when asked for: "app info <app>", "<app> app info", "<app> settings" and the like. A
     * query that is exactly an installed app's name ("chrome") is left to the app: no App Info row, and no page that
     * merely shares a word with it. A query that only starts an app's or a contact's name ("insta", "carrie") is left
     * to them too: only a page it names outright is offered.
     */
    fun search(rawQuery: String, findApps: (String) -> List<AppItem> = { emptyList() }): List<AndroidSettingResult> =
        search(rawQuery, emptyList(), findApps)

    /** [search], knowing which contacts are shown for the query ([peopleNames]). */
    fun search(rawQuery: String, peopleNames: List<String>, findApps: (String) -> List<AppItem>): List<AndroidSettingResult> {
        val normalized = QueryNormalizer.normalize(rawQuery)
        if (normalized.isEmpty()) return emptyList()
        // "battery settings" and "settings wifi" mean the page; "settings" alone is the Settings app's to answer.
        val query = normalized.split(' ').filterNot { it in SETTINGS_WORDS }.joinToString(" ")
        if (query.isEmpty()) return emptyList()

        appInfoTarget(normalized)?.let { appName ->
            return appInfoResults(findApps(appName), isStrongMatch = true) + pageResults(query)
        }

        val apps = findApps(query)
        val namedApps = apps.filter { QueryNormalizer.normalize(it.name) == query }
        // "chrome settings" asks for the app's settings outright. A bare "chrome" is the app itself, which the apps
        // already show: it gets no App Info row, and no page that merely shares a word with it ("chrome" is not Cast).
        if (namedApps.isNotEmpty()) {
            return if (query != normalized) appInfoResults(namedApps, isStrongMatch = true) else emptyList()
        }
        val pages = pageResults(query)
        val startsAName = apps.any { QueryNormalizer.normalize(it.name).startsWith(query) } ||
            peopleNames.any { name -> QueryNormalizer.normalize(name).let { it.startsWith(query) || it.split(' ').any { word -> word.startsWith(query) } } }
        return if (startsAName) pages.filter { it.isStrongMatch } else pages
    }

    /** Catalogue page [id] as a result, if it opens on this phone: for pinned pages. */
    fun page(id: String): AndroidSettingResult? {
        val page = searchIndex.pagesById[id] ?: return null
        if (!isAvailable(page)) return null
        return resultFor(page, isStrongMatch = false)
    }

    private fun pageResults(typed: String): List<AndroidSettingResult> {
        val query = withoutSwitchWords(typed)
        if (query.isEmpty() || query in unlisted || query in TOO_GENERIC) return emptyList()
        val idx = searchIndex
        val bucket = if (query.length < MIN_PARTIAL_QUERY) {
            idx.exactBuckets[query]
        } else {
            idx.firstCharBuckets[query[0]]
        } ?: return emptyList()
        val queryWords = query.split(' ')
        val queryMetaphone = DoubleMetaphone.encode(query)
        val preparedQuery = SearchScoringEngine.prepareQuery(query, queryMetaphone)
        val queryWordMetaphones = if (queryWords.size > 1) arrayOfNulls<DoubleMetaphone.MetaphoneResult>(queryWords.size) else null
        val scored = ArrayList<Pair<BucketEntry, Float>>(bucket.size)
        for (i in bucket.indices) {
            val entry = bucket[i]
            val pageScore = score(query, queryWords, preparedQuery, queryMetaphone, queryWordMetaphones, entry)
            if (pageScore != null) {
                scored.add(entry to pageScore)
            }
        }
        if (scored.isEmpty()) return emptyList()
        scored.sortByDescending { it.second }
        val results = ArrayList<AndroidSettingResult>(minOf(MAX_PAGES, scored.size))
        for (i in scored.indices) {
            val entry = scored[i].first
            if (!isAvailable(entry.page)) continue
            val strong = entry.terms.any { namesOutright(query, it) }
            results.add(resultFor(entry.page, isStrongMatch = strong))
            if (results.size >= MAX_PAGES) break
        }
        return results
    }

    /**
     * [query] without the words that say what to do with a setting rather than which: "turn on bluetooth" and
     * "bluetooth off" both mean the Bluetooth page. A query that is only those words is left as it is.
     */
    private fun withoutSwitchWords(query: String): String {
        var words = query.split(' ')
        SWITCH_LEADS.firstOrNull { lead -> words.size > lead.size && words.subList(0, lead.size) == lead }
            ?.let { lead -> words = words.drop(lead.size) }
        // "turn bluetooth off": the verb before the setting and the switch after it.
        if (words.size > 2 && words.first() in SWITCH_VERBS && words.last() in SWITCH_ENDS) words = words.drop(1)
        // "power off" and "power on" are switching the phone itself, not the Battery page's "power".
        if (words.size > 1 && words.last() in SWITCH_ENDS && words.dropLast(1) !in NOT_SWITCHED) words = words.dropLast(1)
        return words.joinToString(" ")
    }

    /** [page] as a result row: one of the phone's Settings pages, or one of the app's own ([AppSettingsCatalog]). */
    private fun resultFor(page: AndroidSettingsCatalog.Page, isStrongMatch: Boolean) = AndroidSettingResult(
        id = page.id,
        title = page.title,
        subtitle = if (page.appRoute != null) APP_PAGE_SUBTITLE else SUBTITLE,
        iconType = page.iconType,
        intent = Intent(page.action),
        isStrongMatch = isStrongMatch,
        appRoute = page.appRoute
    )

    /** Whether [page] opens here: the app's own pages always do; a Settings page if its action resolves. */
    private fun isAvailable(page: AndroidSettingsCatalog.Page): Boolean =
        page.appRoute != null || isAvailable(page.id) { Intent(page.action) }

    /**
     * Whether [query] names the page of [term] outright: it is the page's title, a keyword of several words ("dark
     * mode"), or a settings word nobody types for anything else ("wifi", "hotspot"). A one-word keyword that is also
     * an everyday word ("time", "pin", "print") is only a weak match, shown below the web and contacts.
     */
    private fun namesOutright(query: String, term: Term): Boolean =
        term.text == query && (term.isTitle || term.words.size > 1 || query in UNAMBIGUOUS_KEYWORDS)

    /** The page's best score over its title and keywords, or null when nothing matches well enough. */
    private fun score(
        query: String,
        queryWords: List<String>,
        preparedQuery: SearchScoringEngine.PreparedQuery,
        queryMetaphone: DoubleMetaphone.MetaphoneResult,
        queryWordMetaphones: Array<DoubleMetaphone.MetaphoneResult?>?,
        entry: BucketEntry
    ): Float? {
        var best = 0f
        val slips = entry.page.appRoute == null
        for (term in entry.terms) {
            // Under three letters only a whole keyword counts ("bt", "dnd" is three): "b" alone would list half the catalogue.
            if (query.length < MIN_PARTIAL_QUERY && term.text != query) continue
            if (!isPlausible(query, queryWords, queryMetaphone, queryWordMetaphones, term, slips = slips)) continue
            val match = SearchScoringEngine.evaluateScore(
                preparedQuery = preparedQuery,
                targetTitle = term.text,
                metadata = SETTINGS_METADATA,
                precomputedTargetMetaphone = term.metaphone
            ).matchScore
            // The page's own name beats a page that merely lists the word ("display" -> Display, then Display Over Other Apps).
            val weighted = if (term.isTitle) match else match * KEYWORD_WEIGHT
            if (weighted > best) best = weighted
        }
        return best.takeIf { it >= MIN_MATCH_SCORE }
    }

    /**
     * Whether [term] is a match worth scoring: the query is the term, starts it or one of its words, spells its
     * initials, or is a typo of or sounds like it. App names need the scorer's looser tiers; against this short list
     * of common words they turned app names, people and everyday words into settings ("news" into "pair new device",
     * "clock" into "lock screen", "tim" into Date & Time, "carrie" into "carrier", "patreon" into "pattern"). So:
     * - a title may be started from three letters ("blu"); a word inside it, or a keyword, only from four;
     * - a keyword's initials must be typed whole;
     * - a multi-word query must match the term word for word, so "system update" isn't "system language" for
     *   sharing its first word, and a slip or sound-alike counts only within its own word;
     * - the app's own pages get no typos or sound-alikes at all;
     * - a single word gets typos and sound-alikes against titles from five letters, but against keywords, which are
     *   often everyday words, only one slip in seven letters or more ("hotpsot"), or in five for a settings word
     *   nobody types for anything else ("wifii"), and no sound-alikes.
     */
    private fun isPlausible(
        query: String,
        queryWords: List<String>,
        queryMetaphone: DoubleMetaphone.MetaphoneResult,
        queryWordMetaphones: Array<DoubleMetaphone.MetaphoneResult?>?,
        term: Term,
        slips: Boolean = true
    ): Boolean {
        if (term.text == query) return true
        if (term.text.startsWith(query) && (term.isTitle || query.length >= MIN_WORD_PREFIX)) return true
        if (query.length >= MIN_WORD_PREFIX && term.words.any { it.startsWith(query) }) return true
        if (term.words.size > 1 && (if (term.isTitle) term.initials.startsWith(query) else term.initials == query)) return true
        // The app's own pages are found by what they're called, never by a slip or a sound-alike: "contacts" is the
        // Contacts app's, not Contact Search's.
        if (!slips) return queryWords.size > 1 && term.words.size >= queryWords.size &&
            queryWords.indices.all { i -> term.words[i] == queryWords[i] || (i == queryWords.lastIndex && term.words[i].startsWith(queryWords[i])) }
        if (queryWords.size > 1) {
            if (queryWords.size != term.words.size) return false
            for (i in queryWords.indices) {
                val typed = queryWords[i]
                val word = term.words[i]
                if (typed == word || (i == queryWords.lastIndex && word.startsWith(typed))) continue
                val typedMetaphone = if (queryWordMetaphones != null) {
                    queryWordMetaphones[i] ?: DoubleMetaphone.encode(typed).also { queryWordMetaphones[i] = it }
                } else null
                if (!isSlipOf(typed, word, term.wordMetaphones[i], typedMetaphone, strict = false)) return false
            }
            return true
        }
        // One word: a slip of the whole term or of one of its words; sounding alike only against a one-word term.
        val strict = !term.isTitle
        if (term.words.size > 1 && isSlipOf(query, term.text, null, queryMetaphone, strict)) return true
        for (i in term.words.indices) {
            if (isSlipOf(query, term.words[i], term.wordMetaphones[i].takeIf { term.words.size == 1 }, queryMetaphone, strict)) {
                return true
            }
        }
        return false
    }

    /**
     * Whether [typed] is a typo of [word], or sounds like it when [wordMetaphone] is given; both need the right first
     * letter. [strict] is for keywords: seven letters (five for [UNAMBIGUOUS_KEYWORDS]) and a single slip, and no
     * sound-alikes.
     */
    private fun isSlipOf(
        typed: String,
        word: String,
        wordMetaphone: DoubleMetaphone.MetaphoneResult?,
        typedMetaphone: DoubleMetaphone.MetaphoneResult?,
        strict: Boolean
    ): Boolean {
        if (word.isEmpty() || typed[0] != word[0]) return false
        if (strict) {
            // A settings word nobody types for anything else may be slipped on from five letters ("wifii").
            val minLength = if (word in UNAMBIGUOUS_KEYWORDS) MIN_TYPO_QUERY else MIN_KEYWORD_TYPO_QUERY
            return typed.length >= minLength &&
                LevenshteinDistance.computeDistanceLowercase(typed, word, maxDistance = 1) <= 1
        }
        if (typed.length < MIN_TYPO_QUERY || word.length < MIN_TYPO_QUERY) return false
        val edits = SearchScoringEngine.fuzzyEditsFor(typed.length)
        if (LevenshteinDistance.computeDistanceLowercase(typed, word, maxDistance = edits) <= edits) return true
        return wordMetaphone != null && (typedMetaphone ?: DoubleMetaphone.encode(typed)).matches(wordMetaphone)
    }

    /** App Info pages for [apps]: those named by "app info chrome" and the like, or by the query itself. */
    private fun appInfoResults(apps: List<AppItem>, isStrongMatch: Boolean): List<AndroidSettingResult> {
        if (apps.isEmpty() || !isAvailable(APP_INFO_ID) { appDetailsIntent(context.packageName) }) return emptyList()
        return apps
            .distinctBy { it.packageName to it.userHandle }
            .take(MAX_APP_INFO)
            .map { app ->
                AndroidSettingResult(
                    id = "$APP_INFO_ID:${app.packageName}:${app.userHandle?.hashCode() ?: 0}",
                    title = "${app.name} App Info",
                    subtitle = APP_INFO_SUBTITLE,
                    iconType = APP_INFO_ID,
                    intent = appDetailsIntent(app.packageName),
                    app = app,
                    isStrongMatch = isStrongMatch
                )
            }
    }

    /** Whether the intent [build] makes for page [id] opens an activity here; asked once per page. */
    private fun isAvailable(id: String, build: () -> Intent): Boolean = resolvable.getOrPut(id) {
        try {
            context.packageManager.resolveActivity(build(), PackageManager.MATCH_DEFAULT_ONLY) != null
        } catch (e: RuntimeException) {
            android.util.Log.w("AndroidSettingsSearch", "Could not resolve settings page $id", e)
            false
        }
    }

    companion object {
        private const val MAX_PAGES = 4
        private const val MAX_APP_INFO = 3
        private const val MIN_PARTIAL_QUERY = 3
        /** Letters needed before a query may start a keyword, or a word inside a title. */
        private const val MIN_WORD_PREFIX = 4
        private const val MIN_TYPO_QUERY = 5
        private const val MIN_KEYWORD_TYPO_QUERY = 7
        /** Below this a match is a two-slip guess or a distant word ("chrome" for "home"). */
        private const val MIN_MATCH_SCORE = 60f
        private const val KEYWORD_WEIGHT = 0.9f
        private const val SUBTITLE = "Settings"
        private const val APP_INFO_SUBTITLE = "Settings › Apps"
        private const val APP_PAGE_SUBTITLE = "Intelligent Search Settings"
        internal const val APP_INFO_ID = "app_info"

        private val SETTINGS_WORDS = setOf("settings", "setting")

        /** How a query starts when it asks to switch a setting: "turn on bluetooth", "enable dark mode". */
        private val SWITCH_LEADS = listOf("turn on", "turn off", "switch on", "switch off", "enable", "disable")
            .map { it.split(' ') }

        /** How a query ends when it asks to switch a setting: "wifi off". */
        private val SWITCH_ENDS = setOf("on", "off")

        /** The verbs of [SWITCH_LEADS] that may also come before the setting with the switch after it. */
        private val SWITCH_VERBS = setOf("turn", "switch")

        /** What "on" or "off" after which is a phrase of its own, not a setting switched. */
        private val NOT_SWITCHED = setOf(listOf("power"))

        /**
         * One-word keywords that mean the setting whatever else is around, so typing one names its page outright
         * (a strong match). Other one-word keywords are everyday words too ("time", "pin", "print", "power") and only
         * match weakly; a page's own title is always strong.
         */
        internal val UNAMBIGUOUS_KEYWORDS = setOf(
            "wifi", "wlan", "bluetooth", "bt", "hotspot", "tethering", "nfc", "vpn", "apn", "airplane", "battery",
            "brightness", "ringtone", "vibration", "haptics", "dnd", "storage", "display", "sound", "wallpaper",
            "wallpapers", "screensaver", "autorotate", "notifications", "gps", "fingerprint", "biometrics", "a11y",
            "talkback", "tts", "adb", "imei", "timezone"
        )

        /** Words that alone name no page, but are part of many ("mode", "data"): alone they match nothing. */
        private val TOO_GENERIC = setOf("mode", "data")
        private val SETTINGS_METADATA = SearchScoringEngine.ScoringMetadata(domain = SearchScoringEngine.EntityDomain.SYSTEM_TOGGLE)
        private val APP_INFO_PREFIXES = listOf("app info for ", "app info of ", "app info ", "app details ", "app settings ", "application info ")
        private val APP_INFO_SUFFIXES = listOf(" app info", " app details", " app settings")

        /** The app named in an App Info query, or null if [query] (normalized) isn't one. */
        internal fun appInfoTarget(query: String): String? {
            val name = APP_INFO_PREFIXES.firstOrNull { query.startsWith(it) }?.let { query.removePrefix(it) }
                ?: APP_INFO_SUFFIXES.firstOrNull { query.endsWith(it) }?.let { query.removeSuffix(it) }
            return name?.trim()?.takeIf { it.isNotEmpty() }
        }

        /** Opens the App Info page of [packageName]. */
        fun appDetailsIntent(packageName: String): Intent =
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))
    }
}
