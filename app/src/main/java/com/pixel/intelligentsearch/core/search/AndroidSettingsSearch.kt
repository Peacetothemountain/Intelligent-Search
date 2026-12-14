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
        val canonicalWords: List<String> = canonicalizeTokens(words)
        val canonicalMetaphones: List<DoubleMetaphone.MetaphoneResult> =
            if (canonicalWords == words) wordMetaphones else canonicalWords.map(DoubleMetaphone::encode)
    }

    private class WordToken(
        val text: String,
        val metaphone: DoubleMetaphone.MetaphoneResult,
        val inTitle: Boolean
    )

    private class BucketEntry(val page: AndroidSettingsCatalog.Page, val terms: List<Term>)

    private class PageEntry(
        val page: AndroidSettingsCatalog.Page,
        val terms: List<Term>,
        val allWords: List<WordToken>,
        val allWordTexts: List<String>,
        val allWordMetaphones: List<DoubleMetaphone.MetaphoneResult>
    )

    private class SearchIndex(
        val pagesById: Map<String, AndroidSettingsCatalog.Page>,
        val allPages: List<PageEntry>,
        val exactBuckets: Map<String, List<BucketEntry>>,
        val firstCharBuckets: Map<Char, List<BucketEntry>>
    )

    private val searchIndex: SearchIndex by lazy {
        val allCatalogPages = AndroidSettingsCatalog.pages + AppSettingsCatalog.pages
        val pagesById = HashMap<String, AndroidSettingsCatalog.Page>(allCatalogPages.size * 2)
        val allPages = ArrayList<PageEntry>(allCatalogPages.size)
        val exactMap = HashMap<String, MutableList<BucketEntry>>()
        val charMap = HashMap<Char, MutableList<BucketEntry>>()
        for (page in allCatalogPages) {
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

            val wordMap = LinkedHashMap<String, WordToken>()
            for (term in terms) {
                for (i in term.canonicalWords.indices) {
                    val w = term.canonicalWords[i]
                    if (w.isEmpty()) continue
                    val existing = wordMap[w]
                    if (existing == null) {
                        wordMap[w] = WordToken(w, term.canonicalMetaphones[i], term.isTitle)
                    } else if (!existing.inTitle && term.isTitle) {
                        wordMap[w] = WordToken(w, existing.metaphone, inTitle = true)
                    }
                }
            }
            val words = wordMap.values.toList()
            val wordTexts = ArrayList<String>(words.size)
            val wordMetaphones = ArrayList<DoubleMetaphone.MetaphoneResult>(words.size)
            for (i in words.indices) {
                wordTexts.add(words[i].text)
                wordMetaphones.add(words[i].metaphone)
            }
            allPages.add(PageEntry(page, terms, words, wordTexts, wordMetaphones))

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
        SearchIndex(pagesById, allPages, exactMap, charMap)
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
    fun search(
        rawQuery: String,
        peopleNames: List<String>,
        findApps: (String) -> List<AppItem>
    ): List<AndroidSettingResult> =
        searchNormalized(rawQuery, QueryNormalizer.normalize(rawQuery), peopleNames, findApps)

    /** [search] reusing a caller-supplied [normalizedQuery] to avoid double NFD normalization per keystroke. */
    internal fun searchNormalized(
        rawQuery: String,
        normalizedQuery: String,
        peopleNames: List<String>,
        findApps: (String) -> List<AppItem>
    ): List<AndroidSettingResult> {
        val normalized = normalizedQuery.ifEmpty { QueryNormalizer.normalize(rawQuery) }
        if (normalized.isEmpty()) return emptyList()
        // "battery settings" and "settings wifi" mean the page; "settings" alone is the Settings app's to answer.
        val query = normalized.split(' ').filterNot { it in SETTINGS_WORDS }.joinToString(" ")
        if (query.isEmpty()) return emptyList()

        appInfoTarget(normalized)?.let { appName ->
            return appInfoResults(findApps(appName), isStrongMatch = true) + pageResults(query)
        }

        val apps = findApps(query)
        var namedApps: MutableList<AppItem>? = null
        var anyAppStartsWith = false
        for (i in apps.indices) {
            val app = apps[i]
            val normName = QueryNormalizer.normalize(app.name)
            if (normName == query) {
                if (namedApps == null) namedApps = ArrayList(2)
                namedApps.add(app)
            } else if (!anyAppStartsWith && normName.startsWith(query)) {
                anyAppStartsWith = true
            }
        }
        // "chrome settings" asks for the app's settings outright. A bare "chrome" is the app itself, which the apps
        // already show: it gets no App Info row, and no page that merely shares a word with it ("chrome" is not Cast).
        if (namedApps != null) {
            return if (query != normalized) appInfoResults(namedApps, isStrongMatch = true) else emptyList()
        }
        val pages = pageResults(query)
        if (pages.isEmpty()) return pages
        val startsAName = anyAppStartsWith || peopleNames.any { name ->
            hasWordStartingWith(QueryNormalizer.normalize(name), query)
        }
        return if (startsAName) pages.filter { it.isStrongMatch } else pages
    }

    /** Zero-allocation check for whether [text] or any space-delimited word inside [text] starts with [prefix]. */
    private fun hasWordStartingWith(text: String, prefix: String): Boolean {
        if (text.startsWith(prefix)) return true
        var i = text.indexOf(' ')
        while (i >= 0) {
            val next = i + 1
            if (next < text.length && text.startsWith(prefix, next)) return true
            i = text.indexOf(' ', next)
        }
        return false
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
        val queryWords = query.split(' ')
        val queryMetaphone = DoubleMetaphone.encode(query)
        val preparedQuery = SearchScoringEngine.prepareQuery(query, queryMetaphone)

        if (queryWords.size == 1) {
            val bucket = if (query.length < MIN_PARTIAL_QUERY) {
                idx.exactBuckets[query]
            } else {
                idx.firstCharBuckets[query[0]]
            } ?: return emptyList()
            val scored = ArrayList<Pair<BucketEntry, Float>>(bucket.size)
            for (i in bucket.indices) {
                val entry = bucket[i]
                val pageScore = scoreSingleWord(query, preparedQuery, queryMetaphone, entry)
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
                val strong = entry.terms.any { namesOutright(query, queryWords, it) }
                results.add(resultFor(entry.page, isStrongMatch = strong))
                if (results.size >= MAX_PAGES) break
            }
            return results
        }

        val canonicalQueryWords = canonicalizeTokens(queryWords)
        val canonicalQueryMetaphones = arrayOfNulls<DoubleMetaphone.MetaphoneResult>(canonicalQueryWords.size)
        val queryWordMetaphones = arrayOfNulls<DoubleMetaphone.MetaphoneResult>(queryWords.size)
        val scored = ArrayList<Pair<PageEntry, Float>>(8)
        for (i in idx.allPages.indices) {
            val entry = idx.allPages[i]
            val pageScore = scoreMultiWord(
                query = query,
                queryWords = queryWords,
                canonicalQueryWords = canonicalQueryWords,
                preparedQuery = preparedQuery,
                queryWordMetaphones = queryWordMetaphones,
                canonicalQueryMetaphones = canonicalQueryMetaphones,
                entry = entry
            )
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
            val strong = entry.terms.any { namesOutright(query, canonicalQueryWords, it) }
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
     * mode"), an order-independent exact/synonym match of a multi-word title or keyword ("mode dark", "wi-fi calling",
     * "usage battery"), or a settings word nobody types for anything else ("wifi", "hotspot"). A one-word keyword that
     * is also an everyday word ("time", "pin", "print") is only a weak match, shown below the web and contacts.
     */
    private fun namesOutright(query: String, canonicalQueryWords: List<String>, term: Term): Boolean {
        if (term.text == query && (term.isTitle || term.words.size > 1 || query in UNAMBIGUOUS_KEYWORDS)) return true
        if (canonicalQueryWords.size == 1 && term.canonicalWords == canonicalQueryWords) {
            val single = canonicalQueryWords[0]
            return term.isTitle || single in UNAMBIGUOUS_KEYWORDS
        }
        if (canonicalQueryWords.size > 1 && canonicalQueryWords.size == term.canonicalWords.size) {
            val match = matchTokensOutOfOrder(
                queryTokens = canonicalQueryWords,
                targetTokens = term.canonicalWords,
                targetMetaphones = term.canonicalMetaphones,
                queryMetaphones = null,
                allowPrefix = false,
                allowSlips = false
            )
            if (match != null) return true
        }
        return false
    }

    /** The page's best score for a single-word query over its title and keywords, or null when nothing matches well enough. */
    private fun scoreSingleWord(
        query: String,
        preparedQuery: SearchScoringEngine.PreparedQuery,
        queryMetaphone: DoubleMetaphone.MetaphoneResult,
        entry: BucketEntry
    ): Float? {
        var best = 0f
        val slips = entry.page.appRoute == null
        for (term in entry.terms) {
            // Under three letters only a whole keyword counts ("bt", "dnd" is three): "b" alone would list half the catalogue.
            if (query.length < MIN_PARTIAL_QUERY && term.text != query) continue
            if (!isPlausibleSingleWord(query, queryMetaphone, term, slips = slips)) continue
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
     * Multi-token scorer supporting exact/in-order term matches (Tier 1), order-independent / subset / synonym-aware
     * term matches (Tier 2), and cross-term page-level token bag matches such as "display timeout" or "bluetooth devices"
     * (Tier 3).
     */
    private fun scoreMultiWord(
        query: String,
        queryWords: List<String>,
        canonicalQueryWords: List<String>,
        preparedQuery: SearchScoringEngine.PreparedQuery,
        queryWordMetaphones: Array<DoubleMetaphone.MetaphoneResult?>,
        canonicalQueryMetaphones: Array<DoubleMetaphone.MetaphoneResult?>,
        entry: PageEntry
    ): Float? {
        var best = 0f
        val slips = entry.page.appRoute == null

        for (term in entry.terms) {
            val weight = if (term.isTitle) 1.0f else KEYWORD_WEIGHT

            // Tier 1: exact text, compound-normalized exact single token ("wi fi" -> "wifi"), or in-order positional match.
            if (term.text == query || (canonicalQueryWords.size == 1 && term.canonicalWords == canonicalQueryWords)) {
                val exactScore = 1000f * weight
                if (exactScore > best) best = exactScore
                continue
            }
            if (isPlausibleInOrderMultiWord(query, queryWords, queryWordMetaphones, term, slips = slips)) {
                val match = SearchScoringEngine.evaluateScore(
                    preparedQuery = preparedQuery,
                    targetTitle = term.text,
                    metadata = SETTINGS_METADATA,
                    precomputedTargetMetaphone = term.metaphone
                ).matchScore
                val weighted = match * weight
                if (weighted > best) best = weighted
                continue
            }

            // Tier 2: flexible order-independent / subset / synonym-aware match against a single term.
            if (canonicalQueryWords.size >= 2 && term.canonicalWords.size >= canonicalQueryWords.size) {
                val flex = matchTokensOutOfOrder(
                    queryTokens = canonicalQueryWords,
                    targetTokens = term.canonicalWords,
                    targetMetaphones = term.canonicalMetaphones,
                    queryMetaphones = canonicalQueryMetaphones,
                    allowPrefix = true,
                    allowSlips = slips
                )
                if (flex != null) {
                    val base = if (flex.prefixCount == 0 && flex.slipCount == 0) 560f else 390f
                    val fullTermBonus = if (term.canonicalWords.size == canonicalQueryWords.size) 120f else 0f
                    val precisionBonus = flex.exactCount * 30f + flex.synonymCount * 18f - flex.slipCount * 40f
                    val weighted = (base + fullTermBonus + precisionBonus).coerceAtLeast(MIN_MATCH_SCORE) * weight
                    if (weighted > best) best = weighted
                }
            }
        }

        // Tier 3: cross-term page-level match when query tokens span the page's title and keywords
        // (e.g., "display timeout", "bluetooth devices", "devices bt").
        if (canonicalQueryWords.size >= 2 && entry.allWords.size >= canonicalQueryWords.size &&
            canonicalQueryWords.any { it !in GENERIC_MULTI_TOKENS }
        ) {
            val bagMatch = matchTokensOutOfOrder(
                queryTokens = canonicalQueryWords,
                targetTokens = entry.allWordTexts,
                targetMetaphones = entry.allWordMetaphones,
                queryMetaphones = canonicalQueryMetaphones,
                allowPrefix = true,
                allowSlips = slips,
                titleFlags = entry.allWords
            )
            if (bagMatch != null) {
                val base = if (bagMatch.prefixCount == 0 && bagMatch.slipCount == 0) 320f else 220f
                val titleBonus = if (bagMatch.matchedTitleWord) 65f else 0f
                val tokenBonus = bagMatch.exactCount * 25f + bagMatch.synonymCount * 14f - bagMatch.slipCount * 35f
                val pageBagScore = (base + titleBonus + tokenBonus).coerceAtLeast(MIN_MATCH_SCORE)
                if (pageBagScore > best) best = pageBagScore
            }
        }

        return best.takeIf { it >= MIN_MATCH_SCORE }
    }

    private class TokenMatchSummary(
        val exactCount: Int,
        val synonymCount: Int,
        val prefixCount: Int,
        val slipCount: Int,
        val matchedTitleWord: Boolean
    ) {
        val rank: Int get() = exactCount * 100 + synonymCount * 60 + prefixCount * 30 + slipCount * 10
    }

    /**
     * Finds the highest-quality injective (distinct-target) assignment of every token in [queryTokens] to a token in
     * [targetTokens], regardless of word order. Returns null if any query token cannot be matched.
     */
    private fun matchTokensOutOfOrder(
        queryTokens: List<String>,
        targetTokens: List<String>,
        targetMetaphones: List<DoubleMetaphone.MetaphoneResult>,
        queryMetaphones: Array<DoubleMetaphone.MetaphoneResult?>?,
        allowPrefix: Boolean,
        allowSlips: Boolean,
        titleFlags: List<WordToken>? = null
    ): TokenMatchSummary? {
        if (queryTokens.isEmpty() || queryTokens.size > MAX_FLEX_TOKENS || queryTokens.size > targetTokens.size) return null
        val qSize = queryTokens.size
        val tSize = targetTokens.size
        // Build per-query packed candidate arrays ((quality shl 16) or targetIndex) with zero Pair/Integer boxing.
        val candidateCounts = IntArray(qSize)
        val candidates = Array(qSize) { qi ->
            val typed = queryTokens[qi]
            val isLast = qi == qSize - 1
            var packed = IntArray(minOf(tSize, 4))
            var count = 0
            for (ti in 0 until tSize) {
                val word = targetTokens[ti]
                val quality = tokenMatchQuality(
                    typed = typed,
                    word = word,
                    wordMetaphone = targetMetaphones[ti],
                    queryMetaphones = queryMetaphones,
                    queryIndex = qi,
                    isLastQueryWord = isLast,
                    allowPrefix = allowPrefix,
                    allowSlips = allowSlips
                )
                if (quality > 0) {
                    if (count == packed.size) packed = packed.copyOf(packed.size * 2)
                    val entry = (quality shl 16) or ti
                    // Insertion sort descending by quality (stable on equal quality, matching sortByDescending).
                    var pos = count
                    while (pos > 0 && (packed[pos - 1] ushr 16) < quality) {
                        packed[pos] = packed[pos - 1]
                        pos--
                    }
                    packed[pos] = entry
                    count++
                }
            }
            if (count == 0) return null
            candidateCounts[qi] = count
            packed
        }

        val used = BooleanArray(tSize)
        var bestSummary: TokenMatchSummary? = null
        var steps = 0

        fun search(qi: Int, exact: Int, syn: Int, pref: Int, slip: Int, hitTitle: Boolean) {
            if (++steps > MAX_FLEX_STEPS) return
            if (qi == qSize) {
                val summary = TokenMatchSummary(exact, syn, pref, slip, hitTitle)
                val current = bestSummary
                if (current == null || summary.rank > current.rank) {
                    bestSummary = summary
                }
                return
            }
            val row = candidates[qi]
            val rowCount = candidateCounts[qi]
            for (idx in 0 until rowCount) {
                val packed = row[idx]
                val quality = packed ushr 16
                val ti = packed and 0xFFFF
                if (used[ti]) continue
                used[ti] = true
                val nextHitTitle = hitTitle || (titleFlags != null && titleFlags[ti].inTitle)
                search(
                    qi = qi + 1,
                    exact = exact + if (quality == MATCH_EXACT) 1 else 0,
                    syn = syn + if (quality == MATCH_SYNONYM) 1 else 0,
                    pref = pref + if (quality == MATCH_PREFIX) 1 else 0,
                    slip = slip + if (quality == MATCH_SLIP) 1 else 0,
                    hitTitle = nextHitTitle
                )
                used[ti] = false
                // Exact match on a unique target is always optimal for this token when only 1 target exists.
                if (quality == MATCH_EXACT && rowCount == 1) break
            }
        }

        search(0, 0, 0, 0, 0, false)
        return bestSummary
    }

    private fun tokenMatchQuality(
        typed: String,
        word: String,
        wordMetaphone: DoubleMetaphone.MetaphoneResult,
        queryMetaphones: Array<DoubleMetaphone.MetaphoneResult?>?,
        queryIndex: Int,
        isLastQueryWord: Boolean,
        allowPrefix: Boolean,
        allowSlips: Boolean
    ): Int {
        if (typed == word) return MATCH_EXACT
        if (areSynonyms(typed, word)) return MATCH_SYNONYM
        if (allowPrefix) {
            val minPrefix = if (isLastQueryWord) MIN_PARTIAL_QUERY else MIN_WORD_PREFIX
            if (typed.length >= minPrefix && word.startsWith(typed)) return MATCH_PREFIX
        }
        if (allowSlips) {
            val typedMetaphone = if (queryMetaphones != null) {
                queryMetaphones[queryIndex] ?: DoubleMetaphone.encode(typed).also { queryMetaphones[queryIndex] = it }
            } else null
            if (isSlipOf(typed, word, wordMetaphone, typedMetaphone, strict = false)) return MATCH_SLIP
        }
        return MATCH_NONE
    }

    /**
     * Whether [term] is a plausible single-word match: exact, prefix, word prefix, initials, or a constrained typo /
     * sound-alike. Keeps app names, people, and everyday words from spuriously matching settings pages.
     */
    private fun isPlausibleSingleWord(
        query: String,
        queryMetaphone: DoubleMetaphone.MetaphoneResult,
        term: Term,
        slips: Boolean = true
    ): Boolean {
        if (term.text == query) return true
        if (term.text.startsWith(query) && (term.isTitle || query.length >= MIN_WORD_PREFIX)) return true
        if (query.length >= MIN_WORD_PREFIX && term.words.any { it.startsWith(query) }) return true
        if (term.words.size > 1 && (if (term.isTitle) term.initials.startsWith(query) else term.initials == query)) return true
        if (!slips) return false
        val strict = !term.isTitle
        if (term.words.size > 1 && isSlipOf(query, term.text, null, queryMetaphone, strict)) return true
        for (i in term.words.indices) {
            if (isSlipOf(query, term.words[i], term.wordMetaphones[i].takeIf { term.words.size == 1 }, queryMetaphone, strict)) {
                return true
            }
        }
        return false
    }

    /** In-order multi-word match against [term]: prefix of term, or positional word-for-word exact / last-prefix / slip. */
    private fun isPlausibleInOrderMultiWord(
        query: String,
        queryWords: List<String>,
        queryWordMetaphones: Array<DoubleMetaphone.MetaphoneResult?>,
        term: Term,
        slips: Boolean
    ): Boolean {
        if (term.text.startsWith(query) && (term.isTitle || query.length >= MIN_WORD_PREFIX)) return true
        if (!slips) {
            return term.words.size >= queryWords.size &&
                queryWords.indices.all { i ->
                    term.words[i] == queryWords[i] ||
                        (i == queryWords.lastIndex && queryWords[i].length >= MIN_PARTIAL_QUERY && term.words[i].startsWith(queryWords[i]))
                }
        }
        if (queryWords.size != term.words.size) return false
        for (i in queryWords.indices) {
            val typed = queryWords[i]
            val word = term.words[i]
            if (typed == word || (i == queryWords.lastIndex && typed.length >= MIN_PARTIAL_QUERY && word.startsWith(typed))) continue
            val typedMetaphone = queryWordMetaphones[i] ?: DoubleMetaphone.encode(typed).also { queryWordMetaphones[i] = it }
            if (!isSlipOf(typed, word, term.wordMetaphones[i], typedMetaphone, strict = false)) return false
        }
        return true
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
        if (typed.isEmpty() || word.isEmpty() || typed[0] != word[0]) return false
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

        private const val MATCH_NONE = 0
        private const val MATCH_SLIP = 1
        private const val MATCH_PREFIX = 2
        private const val MATCH_SYNONYM = 3
        private const val MATCH_EXACT = 4
        private const val MAX_FLEX_TOKENS = 6
        private const val MAX_FLEX_STEPS = 256

        private val SETTINGS_WORDS = setOf("settings", "setting")

        /** Adjacent split compounds joined before flexible multi-token matching ("wi-fi" -> "wifi", "time out" -> "timeout"). */
        private val COMPOUND_PAIRS: Map<Pair<String, String>, String> = mapOf(
            ("wi" to "fi") to "wifi",
            ("air" to "plane") to "airplane",
            ("blue" to "tooth") to "bluetooth",
            ("hot" to "spot") to "hotspot",
            ("ring" to "tone") to "ringtone",
            ("time" to "out") to "timeout",
            ("screen" to "saver") to "screensaver"
        )

        /** Domain-specific Android Settings token synonym groups (bidirectional equivalence). */
        private val SYNONYM_MAP: Map<String, Set<String>> = buildMap {
            val groups = listOf(
                setOf("wifi", "wlan", "wireless"),
                setOf("bluetooth", "bt"),
                setOf("display", "screen"),
                setOf("theme", "mode"),
                setOf("timeout", "sleep"),
                setOf("device", "devices"),
                setOf("app", "apps", "application", "applications"),
                setOf("notification", "notifications"),
                setOf("permission", "permissions"),
                setOf("language", "languages"),
                setOf("password", "passwords"),
                setOf("account", "accounts"),
                setOf("wallpaper", "wallpapers"),
                setOf("network", "networks"),
                setOf("vibration", "vibrate"),
                setOf("rotation", "rotate", "autorotate"),
                setOf("calling", "call", "calls"),
                setOf("saving", "saver"),
                setOf("usage", "use"),
                setOf("optimization", "optimisation", "optimize", "optimise"),
                setOf("color", "colour", "colors", "colours"),
                setOf("cellular", "mobile"),
                setOf("airplane", "aeroplane", "flight"),
                setOf("silent", "silence", "mute", "muted"),
                setOf("sound", "audio", "volume"),
                setOf("dev", "developer"),
                setOf("font", "text")
            )
            for (group in groups) {
                for (word in group) put(word, group)
            }
        }

        private val GENERIC_MULTI_TOKENS = setOf("mode", "data", "app", "apps", "system", "on", "off")

        private fun areSynonyms(a: String, b: String): Boolean {
            val group = SYNONYM_MAP[a] ?: return false
            return b in group
        }

        /** Joins known split compounds ("wi fi" -> "wifi") and drops connector "and" in 3+ word queries/terms. */
        private fun canonicalizeTokens(words: List<String>): List<String> {
            if (words.size <= 1) return words
            val merged = ArrayList<String>(words.size)
            var i = 0
            while (i < words.size) {
                val w = words[i]
                if (i + 1 < words.size) {
                    val joined = COMPOUND_PAIRS[w to words[i + 1]]
                    if (joined != null) {
                        merged.add(joined)
                        i += 2
                        continue
                    }
                }
                merged.add(w)
                i++
            }
            if (merged.size >= 3 && "and" in merged) {
                val withoutAnd = merged.filterNot { it == "and" }
                if (withoutAnd.size >= 2) return withoutAnd
            }
            return merged
        }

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
