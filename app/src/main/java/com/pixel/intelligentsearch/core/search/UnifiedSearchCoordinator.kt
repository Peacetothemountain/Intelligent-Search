package com.pixel.intelligentsearch.core.search

import com.pixel.intelligentsearch.core.data.SystemDataProvider
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.data.SettingsManager
import android.content.Context
import com.pixel.intelligentsearch.core.data.AppItem
import com.pixel.intelligentsearch.core.data.ContactItem
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.ResultShortcutStore
import com.pixel.intelligentsearch.core.currency.CurrencyRateRepository
import com.pixel.intelligentsearch.core.util.asciiDigits
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Unified Search Coordinator & In-Memory Intelligence Engine.
 *
 * Combines:
 * 1. Compressed Radix Tree prefix lookups (< 0.5ms)
 * 2. Double Metaphone phonetic inverted index (< 0.2ms)
 * 3. Bounded Levenshtein fuzzy matching
 * 4. Multi-factor Dynamic Recency & Relevance Scoring Matrix
 * 5. Direct Scientific Math & Unit Expression Evaluator
 * 6. Natural Language Date/Time & Intent Parser
 * 7. System Actions & Live Volume Slider Router
 * 8. Date Arithmetic Answers ("days until Dec 25", "90 days from now")
 *
 * Guarantees sub-5ms local search response across thousands of indexed entities.
 */
@Singleton
class UnifiedSearchCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    val systemActionRouter: SystemActionRouter,
    private val multiProfileManager: com.pixel.intelligentsearch.core.profile.MultiProfileManager,
    settingsManager: SettingsManager,
    private val currencyRates: CurrencyRateRepository,
    /** Pins, applied to ranking at search time. */
    private val resultShortcuts: ResultShortcutStore,
    /** What the user opened and picked for what they typed, applied to ranking at search time. */
    private val selectionMemory: SelectionMemory
) {
    /**
     * Outside Hilt (tests): currency answers use the saved or built-in rates from a repository of its own, pins are
     * read from [settingsManager] through a store of its own, and picks are remembered in this app's own file.
     */
    constructor(
        context: Context,
        systemActionRouter: SystemActionRouter,
        multiProfileManager: com.pixel.intelligentsearch.core.profile.MultiProfileManager,
        settingsManager: SettingsManager,
        selectionMemory: SelectionMemory = SelectionMemory(context)
    ) : this(
        context, systemActionRouter, multiProfileManager, settingsManager,
        CurrencyRateRepository(context, settingsManager), ResultShortcutStore(settingsManager), selectionMemory
    )

    private val dateMath by lazy(LazyThreadSafetyMode.PUBLICATION) { DateMathEngine() }
    private val worldClock by lazy(LazyThreadSafetyMode.PUBLICATION) { com.pixel.intelligentsearch.core.answers.WorldClock() }
    private val randomAnswers by lazy(LazyThreadSafetyMode.PUBLICATION) { com.pixel.intelligentsearch.core.answers.RandomAnswers() }
    private val phoneAnswers by lazy(LazyThreadSafetyMode.PUBLICATION) { com.pixel.intelligentsearch.core.answers.PhoneAnswers(context) }

    /** The last few calculations, which "ans" and the calculator card's Earlier row read. */
    val calculatorMemory = CalculatorMemory {
        context.getSharedPreferences(CalculatorMemory.FILE, Context.MODE_PRIVATE)
    }

    /**
     * The last chance answer drawn and the query it was drawn for. The same query runs again when the cursor moves, a
     * pin changes or the index finishes, and the coin or die must not land again each time: it is redrawn only once
     * the query's text has changed or the field was cleared ([forgetChanceDraw]).
     */
    @Volatile
    private var lastRandomAnswer: Pair<String, com.pixel.intelligentsearch.core.answers.RandomAnswers.RandomAnswer?>? = null

    private fun randomAnswer(query: String): com.pixel.intelligentsearch.core.answers.RandomAnswers.RandomAnswer? {
        lastRandomAnswer?.let { (drawnFor, answer) -> if (drawnFor == query) return answer }
        return randomAnswers.evaluate(query).also { lastRandomAnswer = query to it }
    }

    /**
     * Lets the next chance answer land anew. The coordinator outlives the overlay, so without this a coin flipped
     * again after clearing the field, or in the next session, would land the same way every time.
     */
    fun forgetChanceDraw() {
        lastRandomAnswer = null
    }

    data class RankedSearchResult(
        val item: SearchItem,
        val scoreBreakdown: SearchScoringEngine.ScoreBreakdown
    )

    private class ScoredCandidate<T>(val item: T, val score: Float)

    data class SearchItem(
        val id: String,
        val title: String,
        val subtitle: String? = null,
        val domain: SearchScoringEngine.EntityDomain,
        val payload: Any,
        val metadata: SearchScoringEngine.ScoringMetadata = SearchScoringEngine.ScoringMetadata(),
        val precomputedMetaphone: DoubleMetaphone.MetaphoneResult? = null,
        /** The result's [ResultKeys] name, under which its pin is stored; null when it can't be pinned. */
        val shortcutKey: String? = null,
        /** Secondary searchable text (e.g. a contact's email when [subtitle] holds the phone number). */
        val extraSubtitle: String? = null,
        /** Additional phone numbers stored on a contact, scored independently from [subtitle]. */
        val alternatePhoneNumbers: List<String> = emptyList()
    ) {
        internal val rawTitle: String = title.trim()
        val lowerTitle: String = rawTitle.lowercase(java.util.Locale.ROOT)
        val foldedTitle: String = QueryNormalizer.normalize(lowerTitle)
        val titleWords: List<String> = SearchScoringEngine.splitWhitespace(lowerTitle)
        val foldedTitleWords: List<String> =
            if (foldedTitle == lowerTitle) titleWords else SearchScoringEngine.splitWhitespace(foldedTitle)

        val camelInitials: String
        val wordInitials: String

        val subtitleLower: String = subtitle?.trim()?.lowercase(java.util.Locale.ROOT).orEmpty()
        val subtitleFolded: String = if (subtitleLower.isEmpty()) "" else QueryNormalizer.normalize(subtitleLower)
        internal val extraSubtitleFolded: String =
            if (extraSubtitle.isNullOrBlank()) "" else QueryNormalizer.normalize(extraSubtitle.trim().lowercase(java.util.Locale.ROOT))
        internal val hasSearchableSubtitle: Boolean =
            subtitleLower.isNotEmpty() || extraSubtitleFolded.isNotEmpty() || alternatePhoneNumbers.isNotEmpty()
        val foldedSearchableText: String = buildString {
            if (foldedTitle.isNotEmpty()) append(foldedTitle)
            if (subtitleFolded.isNotEmpty()) {
                if (isNotEmpty()) append(' ')
                append(subtitleFolded)
            }
            if (extraSubtitleFolded.isNotEmpty()) {
                if (isNotEmpty()) append(' ')
                append(extraSubtitleFolded)
            }
            if (alternatePhoneNumbers.isNotEmpty()) {
                for (i in 0 until alternatePhoneNumbers.size) {
                    val altFolded = QueryNormalizer.normalize(alternatePhoneNumbers[i])
                    if (altFolded.isNotEmpty()) {
                        if (isNotEmpty()) append(' ')
                        append(altFolded)
                    }
                }
            }
        }

        internal val titleFirstSoundMask: Int = SearchScoringEngine.firstSoundsMaskOf(lowerTitle)
        internal val foldedTitleFirstSoundMask: Int =
            if (foldedTitle == lowerTitle) titleFirstSoundMask else SearchScoringEngine.firstSoundsMaskOf(foldedTitle)

        @Volatile
        private var cachedWordMetaphones: List<DoubleMetaphone.MetaphoneResult>? = null
        val wordMetaphones: List<DoubleMetaphone.MetaphoneResult>
            get() = cachedWordMetaphones
                ?: encodeWords(titleWords, precomputedMetaphone).also { cachedWordMetaphones = it }

        @Volatile
        private var cachedFoldedWordMetaphones: List<DoubleMetaphone.MetaphoneResult>? = null
        internal val foldedWordMetaphones: List<DoubleMetaphone.MetaphoneResult>
            get() = if (foldedTitleWords === titleWords) {
                wordMetaphones
            } else {
                cachedFoldedWordMetaphones
                    ?: encodeWords(foldedTitleWords, null).also { cachedFoldedWordMetaphones = it }
            }

        @Volatile
        private var cachedTitleMetaphone: DoubleMetaphone.MetaphoneResult? = null
        internal val resolvedTitleMetaphone: DoubleMetaphone.MetaphoneResult
            get() = precomputedMetaphone
                ?: cachedTitleMetaphone
                ?: DoubleMetaphone.encode(lowerTitle).also { cachedTitleMetaphone = it }

        @Volatile
        private var cachedFoldedTitleMetaphone: DoubleMetaphone.MetaphoneResult? = null
        internal val resolvedFoldedTitleMetaphone: DoubleMetaphone.MetaphoneResult
            get() {
                precomputedMetaphone?.let { return it }
                if (foldedTitle == lowerTitle) return resolvedTitleMetaphone
                return cachedFoldedTitleMetaphone
                    ?: DoubleMetaphone.encode(foldedTitle).also { cachedFoldedTitleMetaphone = it }
            }

        @Volatile
        private var cachedSubtitleTokens: List<String>? = null
        val subtitleTokens: List<String>
            get() = cachedSubtitleTokens
                ?: SearchScoringEngine.extractSubtitleTokens(subtitleFolded).also { cachedSubtitleTokens = it }

        @Volatile
        private var cachedExtraSubtitleTokens: List<String>? = null
        internal val extraSubtitleTokens: List<String>
            get() = if (extraSubtitleFolded.isEmpty()) {
                emptyList()
            } else {
                cachedExtraSubtitleTokens
                    ?: SearchScoringEngine.extractSubtitleTokens(extraSubtitleFolded).also { cachedExtraSubtitleTokens = it }
            }

        @Volatile
        private var cachedSubtitleDigits: String? = null
        val subtitleDigits: String
            get() = cachedSubtitleDigits
                ?: (if (subtitleLower.isEmpty()) "" else SearchScoringEngine.extractAsciiDigits(subtitleLower))
                    .also { cachedSubtitleDigits = it }

        @Volatile
        private var cachedExtraSubtitleDigits: List<String>? = null
        internal val extraSubtitleDigits: List<String>
            get() {
                if (alternatePhoneNumbers.isEmpty()) return emptyList()
                return cachedExtraSubtitleDigits ?: buildList(alternatePhoneNumbers.size) {
                    for (i in 0 until alternatePhoneNumbers.size) {
                        val digits = SearchScoringEngine.extractAsciiDigits(alternatePhoneNumbers[i])
                        if (digits.isNotEmpty()) add(digits)
                    }
                }.also { cachedExtraSubtitleDigits = it }
            }

        init {
            if (rawTitle.isEmpty()) {
                camelInitials = ""
                wordInitials = ""
            } else {
                val camel = StringBuilder(4)
                var word: StringBuilder? = null
                var hasNonAscii = false
                var hasPrev = false
                var prevWasLetterOrDigit = false
                var prevWasLower = false
                for (i in 0 until rawTitle.length) {
                    val c = rawTitle[i]
                    if (c.code >= 0x80 && QueryNormalizer.isCombiningMark(c)) continue
                    if (!c.isLetterOrDigit()) {
                        hasPrev = true
                        prevWasLetterOrDigit = false
                        prevWasLower = false
                        continue
                    }
                    if (!hasPrev || !prevWasLetterOrDigit) {
                        val lc = if (c.code < 0x80) {
                            if (c in 'A'..'Z') (c.code + 32).toChar() else c
                        } else {
                            hasNonAscii = true
                            c
                        }
                        camel.append(lc)
                        word?.append(lc)
                    } else if (prevWasLower && c.isUpperCase()) {
                        if (word == null) {
                            word = StringBuilder(camel.length).append(camel)
                        }
                        val lc = if (c.code < 0x80) {
                            (c.code + 32).toChar()
                        } else {
                            hasNonAscii = true
                            c
                        }
                        camel.append(lc)
                    }
                    hasPrev = true
                    prevWasLetterOrDigit = true
                    prevWasLower = c.isLowerCase()
                }
                val rawCamel = camel.toString()
                val rawWord = word?.toString()
                if (!hasNonAscii) {
                    camelInitials = rawCamel
                    wordInitials = rawWord ?: rawCamel
                } else {
                    val foldedCamel = QueryNormalizer.foldInitials(rawCamel)
                    camelInitials = foldedCamel
                    wordInitials = if (rawWord == null) foldedCamel else QueryNormalizer.foldInitials(rawWord)
                }
            }
        }

        internal fun containsAllFoldedTokens(queryTokens: List<String>): Boolean {
            val text = foldedSearchableText
            if (text.isEmpty() || queryTokens.isEmpty()) return false
            for (i in 0 until queryTokens.size) {
                val token = queryTokens[i]
                if (text.contains(token)) continue
                if (token.length >= 3 && token.all(Char::isDigit) && matchesDigitRun(token)) continue
                return false
            }
            return true
        }

        private fun matchesDigitRun(tokenDigits: String): Boolean {
            if (subtitleDigits.contains(tokenDigits)) return true
            val extras = extraSubtitleDigits
            for (i in 0 until extras.size) {
                if (extras[i].contains(tokenDigits)) return true
            }
            return false
        }

        private fun encodeWords(
            words: List<String>,
            singleWordHint: DoubleMetaphone.MetaphoneResult?
        ): List<DoubleMetaphone.MetaphoneResult> {
            if (words.isEmpty()) return emptyList()
            if (words.size == 1) {
                return listOf(singleWordHint ?: DoubleMetaphone.encode(words[0]))
            }
            return List(words.size) { DoubleMetaphone.encode(words[it]) }
        }

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SearchItem) return false
            return id == other.id && domain == other.domain
        }

        override fun hashCode(): Int {
            return 31 * id.hashCode() + domain.hashCode()
        }
    }

    @androidx.compose.runtime.Immutable
    data class Tier0SearchResults(
        val query: String,
        val mathResult: MathematicalExpressionEngine.MathEvaluationResult? = null,
        val mathComplete: Boolean = true,
        val systemAction: SystemActionRouter.ActionResult? = null,
        val apps: List<AppItem> = emptyList()
    )

    @androidx.compose.runtime.Immutable
    data class UnifiedSearchResults(
        val query: String,
        val mathResult: MathematicalExpressionEngine.MathEvaluationResult? = null,
        val parsedIntent: NaturalLanguageIntentParser.ParsedIntent? = null,
        /** The second action of "timer 10 min and text Sam I'm late", run right after [parsedIntent]. */
        val thenIntent: NaturalLanguageIntentParser.ParsedIntent? = null,
        /** "15 min", "7:30am", "laundry in 2 hrs": the short phrasing's action, when nothing else reads the query. */
        val shortAction: ShortActionPhrasing.Suggestion? = null,
        val dateAnswer: DateMathEngine.DateAnswer? = null,
        /** "time in tokyo", "3pm PST in IST": the clock answer, when the calculator and date maths don't answer. */
        val timeAnswer: com.pixel.intelligentsearch.core.answers.WorldClock.TimeAnswer? = null,
        /** "flip a coin", "roll 2d6", "random 1 to 10": the chance answer, when nothing above answers. */
        val randomAnswer: com.pixel.intelligentsearch.core.answers.RandomAnswers.RandomAnswer? = null,
        /** "storage", "my ip": what the phone itself says, when nothing above answers. */
        val phoneAnswer: com.pixel.intelligentsearch.core.answers.PhoneAnswers.PhoneAnswer? = null,
        val systemAction: SystemActionRouter.ActionResult? = null,
        val apps: List<AppItem> = emptyList(),
        val contacts: List<ContactItem> = emptyList(),
        val files: List<FileItem> = emptyList()
    )

    /** The highest each result-count setting goes; the view model trims to the user's setting. */
    private val MAX_RESULTS_PER_DOMAIN = 20

    private val appRadixTree = RadixTreeIndex<SearchItem>()
    // Package names live in their own tree: nearly every app shares the "com." prefix, so in the name tree
    // they used up the prefix-collection limit for "c"/"co" before names like "Camera" were reached.
    private val appPackageRadixTree = RadixTreeIndex<SearchItem>()
    private val contactRadixTree = RadixTreeIndex<SearchItem>()
    // Non-leading contact name words (middle/last names) and non-name fields (phone, email) live in separate
    // trees so secondary hits never evict exact/leading display-name matches before scoring.
    private val contactNameTokenRadixTree = RadixTreeIndex<SearchItem>()
    private val contactSecondaryRadixTree = RadixTreeIndex<SearchItem>()
    private val fileRadixTree = RadixTreeIndex<SearchItem>()
    // Non-leading filename words and parent folder tokens live in separate trees so folder names like "Documents"
    // never evict exact/leading filename matches like "Doctor_Notes.pdf" before scoring.
    private val fileWordRadixTree = RadixTreeIndex<SearchItem>()
    private val fileFolderRadixTree = RadixTreeIndex<SearchItem>()
    @Volatile private var appPhoneticIndex: Map<String, List<SearchItem>> = emptyMap()
    @Volatile private var contactPhoneticIndex: Map<String, List<SearchItem>> = emptyMap()
    /**
     * Every indexed app, contact and file by its [SearchItem.shortcutKey]: the overlay finds pinned results here. Each
     * replace swaps its own domain's entries.
     */
    @Volatile private var itemsByShortcutKey: Map<String, SearchItem> = emptyMap()

    /**
     * The settings read on every search (fuzzy app search, contact search) are read from here each time, not cached
     * behind a change listener: SharedPreferences keeps its listeners weakly, and the release build's shrinker can drop
     * the field that holds one, which left call and message rows following the Contacts switch as it was when the app
     * started. A read is a lookup in the file's in-memory map. The per-domain search weights aren't read here: results
     * are ranked within each domain, where one multiplier for every item changes no order, so the overlay applies them
     * when it orders the sections instead.
     */
    private val prefs = settingsManager.prefs
    @Volatile private var appUsage: Map<String, SystemDataProvider.AppUsage> = emptyMap()

    /** Reactive stream of live currency-rate refreshes for in-place answer updates. */
    val currencyRateUpdates: kotlinx.coroutines.flow.StateFlow<com.pixel.intelligentsearch.core.currency.CurrencyRates?>
        get() = currencyRates.rates

    /**
     * The calculator and converter answer, with the current currency rates. A currency answer may start a fetch, which
     * the repository allows only while the Calculator and Live Currency Rates are on and Tor isn't the engine.
     */
    /**
     * Whether earlier results are kept and used: only while searches are kept (Search History on, Tor not the engine),
     * as with anything else typed.
     */
    fun calculatorMemoryInUse(): Boolean =
        prefs[SettingsManager.SEARCH_PREVIOUS_SEARCHES] && !com.pixel.intelligentsearch.core.security.NetworkPolicy.torSelected(prefs)

    private data class MathEvalOutcome(
        val result: MathematicalExpressionEngine.MathEvaluationResult?,
        val complete: Boolean
    )

    private fun evaluateMath(
        query: String,
        memory: Boolean = calculatorMemoryInUse(),
        allowDiskRead: Boolean = true
    ): MathematicalExpressionEngine.MathEvaluationResult? =
        evaluateMathWithStatus(query, memory = memory, allowDiskRead = allowDiskRead).result

    private fun evaluateMathWithStatus(
        query: String,
        memory: Boolean = calculatorMemoryInUse(),
        allowDiskRead: Boolean = true
    ): MathEvalOutcome {
        var currencyConsultedWhileUnloaded = false
        val ratesProvider: () -> com.pixel.intelligentsearch.core.currency.CurrencyRates = {
            if (!allowDiskRead && !currencyRates.isLoaded) {
                currencyConsultedWhileUnloaded = true
            }
            currencyRates.current()
        }
        val memoryUnloaded = memory && !allowDiskRead && !calculatorMemory.isLoaded
        var memoryNeededWhileUnloaded = memoryUnloaded && calculatorMemory.mentionsAns(query)
        // "ans" stands for the last result kept; with none kept (or none to be kept) it is just a word, and no sum.
        val ans = if (memory) calculatorMemory.withAns(query, allowDiskRead = allowDiskRead) else null
        var result = MathematicalExpressionEngine.evaluate(ans ?: query, ratesProvider)
        if (result == null) {
            val part = CalculatorMemory.finishedPart(query)
            if (part != null && memoryUnloaded &&
                (CalculatorMemory.isPlainNumber(part) || calculatorMemory.mentionsAns(part))
            ) {
                memoryNeededWhileUnloaded = true
            }
            result = runningTotal(query, memory, allowDiskRead, ratesProvider)
        }
        (result as? MathematicalExpressionEngine.MathEvaluationResult.UnitConversion)?.currencyRates
            ?.let(currencyRates::onCurrencyConverted)
        return MathEvalOutcome(
            result = result,
            complete = !currencyConsultedWhileUnloaded && !memoryNeededWhileUnloaded
        )
    }

    /** Evaluates math/unit conversions without calculator memory (for system GlobalSearchProvider). */
    fun evaluateMathSync(rawQuery: String): MathematicalExpressionEngine.MathEvaluationResult? {
        val query = rawQuery.trim()
        if (query.isEmpty()) return null
        return evaluateMath(query, memory = false)
    }

    /**
     * A sum still being typed ("12*4+7+", "120 +"): its total so far, so the card and its earlier results stay up
     * while the next number is chosen. A bare number counts only once there are earlier results to add to it, so
     * "5-" alone stays a search.
     */
    private fun runningTotal(
        query: String,
        memory: Boolean,
        allowDiskRead: Boolean = true,
        ratesProvider: () -> com.pixel.intelligentsearch.core.currency.CurrencyRates = currencyRates::current
    ): MathematicalExpressionEngine.MathEvaluationResult? {
        val part = CalculatorMemory.finishedPart(query) ?: return null
        if (CalculatorMemory.isPlainNumber(part)) {
            if (!memory || calculatorMemory.earlier(allowDiskRead).isEmpty()) return null
            val value = CalculatorMemory.plainValue(part) ?: return null
            return MathematicalExpressionEngine.MathEvaluationResult.Computation(part, part, value)
        }
        val total = MathematicalExpressionEngine.evaluate(
            (if (memory) calculatorMemory.withAns(part, allowDiskRead = allowDiskRead) else null) ?: part,
            ratesProvider
        )
        return total as? MathematicalExpressionEngine.MathEvaluationResult.Computation
    }

    // ---------------------------------------------------------------------------------------------
    // INGESTION & INDEXING API
    // ---------------------------------------------------------------------------------------------

    /**
     * Replaces every indexed contact with [contacts] without ever exposing an empty or half-built
     * contact index to concurrent searches: the new phonetic entries are published first, the radix
     * tree is swapped atomically, and only then are entries of vanished contacts retired.
     */
    fun replaceContacts(contacts: List<ContactItem>) {
        val primaryKeys = ArrayList<Pair<String, SearchItem>>(contacts.size * 2)
        val nameTokenKeys = ArrayList<Pair<String, SearchItem>>(contacts.size * 2)
        val secondaryKeys = ArrayList<Pair<String, SearchItem>>(contacts.size * 3)
        val items = ArrayList<SearchItem>(contacts.size)
        val phoneticMap = HashMap<String, MutableList<SearchItem>>(contacts.size * 2)
        for (contact in contacts) {
            val item = newContactItem(contact)
            collectContactKeys(contact, item, primaryKeys, nameTokenKeys, secondaryKeys, phoneticMap)
            items.add(item)
        }
        contactPhoneticIndex = phoneticMap
        contactRadixTree.replaceAll(
            items = primaryKeys,
            staticOrder = STATIC_PRIORITY_ORDER,
            topKCapacity = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY
        )
        contactNameTokenRadixTree.replaceAll(
            items = nameTokenKeys,
            staticOrder = STATIC_PRIORITY_ORDER,
            topKCapacity = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY
        )
        contactSecondaryRadixTree.replaceAll(
            items = secondaryKeys,
            staticOrder = STATIC_PRIORITY_ORDER,
            topKCapacity = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY
        )
        replaceShortcutItems(SearchScoringEngine.EntityDomain.CONTACT, items)
    }

    /**
     * Atomically replaces every indexed file with [files], so deleted or renamed files no longer
     * linger in the index.
     */
    fun replaceFiles(files: List<FileItem>) {
        val primaryKeys = ArrayList<Pair<String, SearchItem>>(files.size * 2)
        val wordKeys = ArrayList<Pair<String, SearchItem>>(files.size * 2)
        val folderKeys = ArrayList<Pair<String, SearchItem>>(files.size * 2)
        val items = ArrayList<SearchItem>(files.size)
        val byType = java.util.EnumMap<com.pixel.intelligentsearch.core.data.FileTypeGroup, MutableList<SearchItem>>(
            com.pixel.intelligentsearch.core.data.FileTypeGroup::class.java
        )
        for (file in files) {
            val item = newFileItem(file, file.lastModifiedMs)
            primaryKeys.add(file.name to item)
            val normalizedName = item.foldedTitle
            if (normalizedName.isNotEmpty() && !normalizedName.equals(file.name, ignoreCase = true)) {
                primaryKeys.add(normalizedName to item)
            }
            // Non-leading words of the filename go into fileWordRadixTree so "resume" still finds
            // "My Resume.pdf" without crowding primary filename prefix matches.
            val words = item.foldedTitleWords
            for (i in 1 until words.size) {
                val word = words[i]
                if (word.isNotEmpty()) wordKeys.add(word to item)
            }
            // Non-generic parent folder tokens live in fileFolderRadixTree so folder names like
            // "Documents" never evict filename prefix matches like "Doctor_Notes.pdf".
            collectFileFolderKeys(file.path, file.name, item, folderKeys)
            items.add(item)
            byType.getOrPut(com.pixel.intelligentsearch.core.data.FileTypes.groupOf(file)) { ArrayList() }.add(item)
        }
        // Pre-sort each group once by lastUsedTimestampMs descending so bare type queries run in O(limit + |pinned| + |opened|).
        for (groupList in byType.values) {
            groupList.sortByDescending { it.metadata.lastUsedTimestampMs }
        }
        fileRadixTree.replaceAll(
            items = primaryKeys,
            staticOrder = STATIC_PRIORITY_ORDER,
            topKCapacity = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY
        )
        fileWordRadixTree.replaceAll(
            items = wordKeys,
            staticOrder = STATIC_PRIORITY_ORDER,
            topKCapacity = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY
        )
        fileFolderRadixTree.replaceAll(
            items = folderKeys,
            staticOrder = STATIC_PRIORITY_ORDER,
            topKCapacity = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY
        )
        replaceShortcutItems(SearchScoringEngine.EntityDomain.FILE, items)
        filesByType = byType
        filesIndexPopulated = true
    }

    /** True once [replaceFiles] has been populated at least once for this process. */
    @Volatile
    private var filesIndexPopulated: Boolean = false

    fun hasIndexedFiles(): Boolean = filesIndexPopulated || fileRadixTree.size > 0

    /** Every indexed file grouped by its type, for O(1) lookup in [searchFilesOfType]. */
    @Volatile
    private var filesByType: Map<com.pixel.intelligentsearch.core.data.FileTypeGroup, List<SearchItem>> = emptyMap()

    private class FileSortKey(val item: SearchItem, val pinned: Boolean, val lastUsedMs: Long)

    /**
     * Files of [group] matching [query], best first, for a query that names a type ("pdf invoice" searches PDFs for
     * "invoice"). Every word of [query] has to be in the file's name or folder. A blank [query] lists the files of
     * that type most recently changed first ("photos" alone).
     */
    fun searchFilesOfType(
        query: String,
        group: com.pixel.intelligentsearch.core.data.FileTypeGroup,
        limit: Int = MAX_RESULTS_PER_DOMAIN
    ): List<FileItem> {
        val ofType = filesByType[group] ?: return emptyList()
        if (ofType.isEmpty() || limit <= 0) return emptyList()
        val shortcuts = resultShortcuts.current
        val now = System.currentTimeMillis()
        val trimmed = query.trim()
        if (trimmed.isEmpty()) {
            val baseCount = minOf(limit, ofType.size)
            val indexed = itemsByShortcutKey
            val pinnedList = shortcuts.pinned
            val rememberedEntries = selectionMemory.entriesSnapshot()

            var extraItems: ArrayList<SearchItem>? = null
            for (i in 0 until pinnedList.size) {
                val key = pinnedList[i].key
                if (!key.startsWith("file:")) continue
                val item = indexed[key] ?: continue
                val file = item.payload as? FileItem ?: continue
                if (com.pixel.intelligentsearch.core.data.FileTypes.groupOf(file) != group) continue
                if (extraItems == null) extraItems = ArrayList(4)
                extraItems.add(item)
            }
            if (rememberedEntries.isNotEmpty()) {
                for (key in rememberedEntries.keys) {
                    if (!key.startsWith("file:")) continue
                    val item = indexed[key] ?: continue
                    val file = item.payload as? FileItem ?: continue
                    if (com.pixel.intelligentsearch.core.data.FileTypes.groupOf(file) != group) continue
                    if (extraItems == null) extraItems = ArrayList(4)
                    extraItems.add(item)
                }
            }

            // Fast path: no pinned or opened files in this group -> ofType is already sorted by lastUsedTimestampMs descending.
            if (extraItems == null) {
                val result = ArrayList<FileItem>(baseCount)
                for (i in 0 until baseCount) {
                    (ofType[i].payload as? FileItem)?.let { result.add(it) }
                }
                return result
            }

            val seen = HashSet<SearchItem>((baseCount + extraItems.size) * 2)
            val keyed = ArrayList<FileSortKey>(baseCount + extraItems.size)
            for (i in 0 until baseCount) {
                val item = ofType[i]
                if (seen.add(item)) {
                    val pinned = shortcuts.isPinned(item.shortcutKey)
                    val opened = item.shortcutKey?.let { rememberedEntries[it] }
                    val lastUsed = if (opened != null) maxOf(item.metadata.lastUsedTimestampMs, opened.lastMs) else item.metadata.lastUsedTimestampMs
                    keyed.add(FileSortKey(item, pinned, lastUsed))
                }
            }
            for (i in 0 until extraItems.size) {
                val item = extraItems[i]
                if (seen.add(item)) {
                    val pinned = shortcuts.isPinned(item.shortcutKey)
                    val opened = item.shortcutKey?.let { rememberedEntries[it] }
                    val lastUsed = if (opened != null) maxOf(item.metadata.lastUsedTimestampMs, opened.lastMs) else item.metadata.lastUsedTimestampMs
                    keyed.add(FileSortKey(item, pinned, lastUsed))
                }
            }
            keyed.sortWith(compareByDescending<FileSortKey> { it.pinned }.thenByDescending { it.lastUsedMs })
            val takeCount = minOf(limit, keyed.size)
            val result = ArrayList<FileItem>(takeCount)
            for (i in 0 until takeCount) {
                (keyed[i].item.payload as? FileItem)?.let { result.add(it) }
            }
            return result
        }
        val tokens = QueryNormalizer.tokenize(trimmed)
        if (tokens.isEmpty()) return emptyList()
        val preparedQuery = SearchScoringEngine.prepareQuery(trimmed)
        val learnedQuery = SelectionMemory.normalizeQuery(trimmed)
        val scored = ArrayList<ScoredCandidate<FileItem>>()
        for (i in 0 until ofType.size) {
            val item = ofType[i]
            if (!item.containsAllFoldedTokens(tokens)) continue
            val file = item.payload as? FileItem ?: continue
            val totalScore = scoreItemTotal(preparedQuery, item, shortcuts, now, learnedQuery)
            scored.add(ScoredCandidate(file, totalScore))
        }
        scored.sortByDescending { it.score }
        val takeCount = minOf(limit, scored.size)
        val result = ArrayList<FileItem>(takeCount)
        for (i in 0 until takeCount) {
            result.add(scored[i].item)
        }
        return result
    }

    private val appIndexLock = Any()
    private val shortcutItemsLock = Any()

    /** Swaps [domain]'s entries in [itemsByShortcutKey] for [items], leaving the other domains' as they are. */
    private fun replaceShortcutItems(domain: SearchScoringEngine.EntityDomain, items: Collection<SearchItem>) {
        synchronized(shortcutItemsLock) {
            val next = HashMap<String, SearchItem>(itemsByShortcutKey.size + items.size)
            for ((key, item) in itemsByShortcutKey) if (item.domain != domain) next[key] = item
            for (item in items) item.shortcutKey?.let { next[it] = item }
            itemsByShortcutKey = next
        }
    }

    /**
     * The indexed app ([AppItem]), contact ([ContactItem]) or file ([FileItem]) a [ResultKeys] key names, if it is
     * indexed now; a locked Private Space's apps are never handed out.
     */
    fun indexedResult(key: String): Any? {
        val item = itemsByShortcutKey[key] ?: return null
        if (isPrivateSpaceItemBlocked(item, multiProfileManager.isPrivateSpaceLocked())) return null
        return item.payload
    }

    /**
     * Static priority order for contacts and files in [RadixTreeIndex.replaceAll] top-K caches: starred contacts
     * first, then files changed most recently. Pinned items (dynamic) are unioned in O(|pinned|) via
     * [addPinnedCandidates] so short prefixes never walk thousands of subtree nodes.
     */
    private val STATIC_PRIORITY_ORDER: Comparator<SearchItem> =
        compareByDescending<SearchItem> { it.metadata.isFavorite }
            .thenByDescending { it.metadata.lastUsedTimestampMs }

    private fun newFileItem(file: FileItem, modifiedMs: Long): SearchItem {
        return SearchItem(
            // The content URI is unique; paths can repeat across chosen folders and picker items have none.
            id = "file:${file.uri}",
            title = file.name,
            subtitle = file.path,
            domain = SearchScoringEngine.EntityDomain.FILE,
            payload = file,
            metadata = SearchScoringEngine.ScoringMetadata(
                lastUsedTimestampMs = modifiedMs,
                domain = SearchScoringEngine.EntityDomain.FILE
            ),
            precomputedMetaphone = null,
            shortcutKey = ResultKeys.file(file)
        )
    }

    /**
     * Indexes meaningful parent-folder tokens from [path] into [out] so searching a folder name
     * (e.g. "receipts" or "tax invoice") retrieves files under that folder without polluting the
     * tree with Android storage root boilerplate.
     */
    private fun collectFileFolderKeys(
        path: String,
        fileName: String,
        item: SearchItem,
        out: MutableList<Pair<String, SearchItem>>
    ) {
        if (path.isBlank()) return
        val dirPath = if (fileName.isNotEmpty() && path.endsWith(fileName, ignoreCase = true)) {
            val end = path.length - fileName.length
            if (end > 0 && (path[end - 1] == '/' || path[end - 1] == '\\')) path.substring(0, end - 1) else path.substring(0, end)
        } else {
            path
        }
        if (dirPath.isBlank()) return
        val normalizedDir = QueryNormalizer.normalize(dirPath)
        if (normalizedDir.isEmpty()) return
        val dirTokens = SearchScoringEngine.splitWhitespace(normalizedDir)
        for (i in 0 until dirTokens.size) {
            val token = dirTokens[i]
            if (token.length < 2) continue
            if (token in FILE_GENERIC_FOLDER_TOKENS || token in SearchScoringEngine.GENERIC_SUBTITLE_TOKENS) continue
            out.add(token to item)
        }
    }

    /**
     * Atomically replaces every indexed app with [apps], so apps that were uninstalled, disabled or
     * moved out of an unlocked profile since the last sync no longer linger in results. An empty list
     * is ignored because it signals a failed PackageManager query rather than a device with no apps.
     */
    fun bulkIndexApps(apps: List<AppItem>) {
        if (apps.isEmpty()) return
        synchronized(appIndexLock) {
            val isPrivateLocked = multiProfileManager.isPrivateSpaceLockedLive()
            val allowedApps = if (isPrivateLocked) {
                apps.filterNot { it.isPrivateProfile || it.profileType == com.pixel.intelligentsearch.core.data.ProfileType.PRIVATE }
            } else {
                apps
            }
            if (allowedApps.isEmpty()) return
            val keys = ArrayList<Pair<String, SearchItem>>(allowedApps.size * 6)
            val packageKeys = ArrayList<Pair<String, SearchItem>>(allowedApps.size * 2)
            val items = ArrayList<SearchItem>(allowedApps.size)
            val phoneticMap = HashMap<String, MutableList<SearchItem>>(allowedApps.size * 2)
            for (app in allowedApps) {
                val item = newAppItem(
                    app,
                    SearchScoringEngine.ScoringMetadata(domain = SearchScoringEngine.EntityDomain.APPLICATION)
                )
                collectAppKeys(app, item, keys, phoneticMap)
                collectPackageKeys(app.packageName, item, packageKeys)
                items.add(item)
            }
            appPhoneticIndex = phoneticMap
            appRadixTree.replaceAll(keys)
            appPackageRadixTree.replaceAll(packageKeys)
            replaceShortcutItems(SearchScoringEngine.EntityDomain.APPLICATION, items)
        }
    }

    /** Replaces the app usage that feeds frequency and recency into app ranking. */
    fun updateAppUsage(usage: Map<String, SystemDataProvider.AppUsage>) {
        appUsage = usage
    }

    private fun domainIncluded(
        domain: SearchScoringEngine.EntityDomain,
        includeApps: Boolean,
        includeContacts: Boolean,
        includeFiles: Boolean
    ): Boolean = when (domain) {
        SearchScoringEngine.EntityDomain.APPLICATION -> includeApps
        SearchScoringEngine.EntityDomain.CONTACT -> includeContacts
        SearchScoringEngine.EntityDomain.FILE -> includeFiles
        SearchScoringEngine.EntityDomain.SYSTEM_TOGGLE -> false
    }

    /**
     * Adds remembered results for [learnedQuery] into [candidates], honoring domain masks and multi-token filters.
     * Query-matched picks are added unconditionally; frequent-only candidates are gated through
     * [SearchScoringEngine.mightMatch] so unrelated frequent items never enter full scoring.
     */
    private fun addRemembered(
        candidates: MutableSet<SearchItem>,
        learnedQuery: String,
        preparedQuery: SearchScoringEngine.PreparedQuery,
        tokens: List<String> = emptyList(),
        includeApps: Boolean = true,
        includeContacts: Boolean = true,
        includeFiles: Boolean = true
    ) {
        val indexed = itemsByShortcutKey
        if (indexed.isEmpty()) return
        val checkMultiToken = tokens.size > 1
        selectionMemory.forEachCandidateKey(
            normalizedQuery = learnedQuery,
            onPick = { key ->
                val item = indexed[key] ?: return@forEachCandidateKey
                if (!domainIncluded(item.domain, includeApps, includeContacts, includeFiles)) return@forEachCandidateKey
                if (checkMultiToken && !item.containsAllFoldedTokens(tokens)) return@forEachCandidateKey
                candidates.add(item)
            },
            onFrequent = { key ->
                val item = indexed[key] ?: return@forEachCandidateKey
                if (!domainIncluded(item.domain, includeApps, includeContacts, includeFiles)) return@forEachCandidateKey
                if (item in candidates) return@forEachCandidateKey
                if (checkMultiToken && !item.containsAllFoldedTokens(tokens)) return@forEachCandidateKey
                if (SearchScoringEngine.mightMatch(preparedQuery, item)) {
                    candidates.add(item)
                }
            }
        )
    }

    /**
     * Unions pinned items for the enabled domains via O(|pinned|) lookup in [itemsByShortcutKey], guaranteeing
     * pinned contacts and files always surface even when bounded static top-K prefix caches skip full subtree walks.
     */
    private fun addPinnedCandidates(
        candidates: MutableSet<SearchItem>,
        shortcuts: ResultShortcuts,
        preparedQuery: SearchScoringEngine.PreparedQuery,
        tokens: List<String> = emptyList(),
        includeApps: Boolean = true,
        includeContacts: Boolean = true,
        includeFiles: Boolean = true
    ) {
        val pinned = shortcuts.pinned
        if (pinned.isEmpty()) return
        val indexed = itemsByShortcutKey
        if (indexed.isEmpty()) return
        val checkMultiToken = tokens.size > 1
        for (i in 0 until pinned.size) {
            val item = indexed[pinned[i].key] ?: continue
            if (!domainIncluded(item.domain, includeApps, includeContacts, includeFiles)) continue
            if (item in candidates) continue
            if (checkMultiToken && !item.containsAllFoldedTokens(tokens)) continue
            if (SearchScoringEngine.mightMatch(preparedQuery, item)) {
                candidates.add(item)
            }
        }
    }

    /**
     * Zero-allocation scalar scoring path used across all hot ranking loops (Tier 0, full search, apps, contacts).
     */
    private fun scoreItemTotal(
        preparedQuery: SearchScoringEngine.PreparedQuery,
        item: SearchItem,
        shortcuts: ResultShortcuts,
        now: Long,
        learnedQuery: String,
        nonBlocking: Boolean = false
    ): Float {
        val signedScore = SearchScoringEngine.computeItemMatchScore(preparedQuery, item)
        if (signedScore == 0.0f) return 0.0f
        val subtitleOnly = signedScore < 0.0f
        val matchScore = if (subtitleOnly) -signedScore else signedScore

        val base = item.metadata
        var launchCount = base.launchCount
        var lastUsedMs = base.lastUsedTimestampMs
        val memoryEntry = selectionMemory.entry(item.shortcutKey, allowDiskRead = !nonBlocking)

        val appUsageNow = (item.payload as? AppItem)
            ?.takeIf { it.profileType == com.pixel.intelligentsearch.core.data.ProfileType.PERSONAL && !it.isPrivateProfile }
            ?.let { appUsage[it.packageName] }
        if (appUsageNow != null) {
            launchCount = appUsageNow.daysUsed
            lastUsedMs = maxOf(appUsageNow.lastUsedMs, memoryEntry?.lastMs ?: 0L)
        } else if (memoryEntry != null) {
            launchCount = kotlin.math.round(SelectionMemory.decayed(memoryEntry.opens, memoryEntry.lastMs, now)).toInt()
            lastUsedMs = maxOf(lastUsedMs, memoryEntry.lastMs)
        }
        val learnedFromMemory = if (memoryEntry != null) {
            selectionMemory.learnedWeightFromEntry(memoryEntry, learnedQuery, now)
        } else {
            0f
        }
        val learned = if (learnedFromMemory > 0f) learnedFromMemory else base.learnedWeight
        val isPinned = base.isPinned || shortcuts.isPinned(item.shortcutKey)
        return SearchScoringEngine.finalizeTotalScore(
            matchScore = matchScore,
            launchCount = launchCount,
            lastUsedTimestampMs = lastUsedMs,
            isPinned = isPinned,
            domain = base.domain,
            learnedWeight = learned,
            isFavorite = base.isFavorite,
            currentTimeMs = now,
            recencyScale = if (subtitleOnly) SearchScoringEngine.SUBTITLE_ONLY_RECENCY_SCALE else 1.0f
        )
    }

    private fun newAppItem(app: AppItem, metadata: SearchScoringEngine.ScoringMetadata): SearchItem {
        return SearchItem(
            // The activity too: a package can have two launcher icons (Phone and Contacts), each a result of its own.
            id = "app:${app.packageName}/${app.activityName.orEmpty()}:${app.userHandle?.hashCode() ?: 0}:${app.profileType}",
            title = app.name,
            subtitle = app.packageName,
            domain = SearchScoringEngine.EntityDomain.APPLICATION,
            payload = app,
            metadata = metadata,
            precomputedMetaphone = DoubleMetaphone.encode(app.name),
            shortcutKey = ResultKeys.app(app)
        )
    }

    /**
     * Appends every name key under which an app is reachable (title, normalized title, acronym,
     * individual words) to [out] and registers its phonetic codes. The package name is indexed separately
     * in [appPackageRadixTree].
     */
    private fun collectAppKeys(
        app: AppItem,
        item: SearchItem,
        out: MutableList<Pair<String, SearchItem>>,
        phoneticMap: HashMap<String, MutableList<SearchItem>>
    ) {
        out.add(app.name to item)
        val normalizedTitle = item.foldedTitle
        if (normalizedTitle.isNotEmpty() && !normalizedTitle.equals(app.name, ignoreCase = true)) {
            out.add(normalizedTitle to item)
        }

        val tokens = item.foldedTitleWords
        // Acronym / initials (e.g. "yt" -> "YouTube", "gpm" -> "Google Play Music",
        // "ym" and "ytm" -> "YouTube Music", "wb" and "wab" -> "WhatsApp Business")
        val initials = if (tokens.size > 1) {
            buildString(tokens.size) {
                for (token in tokens) {
                    if (token.isNotEmpty()) append(token[0])
                }
            }
        } else {
            val capitals = QueryNormalizer.foldInitials(app.name.filter { it.isUpperCase() })
            if (capitals.length in 2..5) capitals else ""
        }
        if (initials.isNotEmpty()) {
            out.add(initials to item)
        }
        val camelInitials = QueryNormalizer.extractCamelCaseInitials(app.name)
        if (camelInitials.isNotEmpty() && camelInitials != initials) {
            out.add(camelInitials to item)
        }
        for (word in tokens) {
            if (word.isNotEmpty()) out.add(word to item)
        }
        // CamelCase sub-words (e.g. "MiXplorer" -> "mi", "xplorer"; "YouTube" -> "you", "tube")
        // so partial searches for the second CamelCase word still reach single-token app names.
        collectCamelCaseSubWords(app.name) { subWord ->
            if (subWord.length >= 2 && subWord != normalizedTitle) {
                out.add(subWord to item)
            }
        }

        if (tokens.size > 1) {
            val tokenMetaphones = item.foldedWordMetaphones
            for (i in 0 until tokenMetaphones.size) {
                val m = tokenMetaphones[i]
                addToPhoneticMap(phoneticMap, m.primary, item)
                addToPhoneticMap(phoneticMap, m.alternate, item)
            }
        }
        item.precomputedMetaphone?.let {
            addToPhoneticMap(phoneticMap, it.primary, item)
            addToPhoneticMap(phoneticMap, it.alternate, item)
        }
    }

    /**
     * Indexes the full package name and its non-generic segments (length >= 3) into [appPackageRadixTree] so
     * searching "mixplorer" finds an app labeled "MiX" (`com.mixplorer`) and "solidexplorer" finds
     * `pl.solidexplorer2` without crowding short queries.
     */
    private fun collectPackageKeys(
        packageName: String,
        item: SearchItem,
        out: MutableList<Pair<String, SearchItem>>
    ) {
        out.add(packageName to item)
        var start = 0
        val len = packageName.length
        while (start < len) {
            var end = packageName.indexOf('.', start)
            if (end < 0) end = len
            if (end - start >= 3) {
                val seg = packageName.substring(start, end).lowercase(java.util.Locale.ROOT)
                if (seg !in SearchScoringEngine.GENERIC_SUBTITLE_TOKENS) {
                    out.add(seg to item)
                }
            }
            start = end + 1
        }
    }

    private inline fun collectCamelCaseSubWords(raw: String, emit: (String) -> Unit) {
        val len = raw.length
        if (len < 3) return
        var wordStart = -1
        for (i in 0 until len) {
            val c = raw[i]
            if (!c.isLetterOrDigit()) {
                if (wordStart >= 0) {
                    if (wordStart > 0) emit(QueryNormalizer.normalize(raw.substring(wordStart, i)))
                    wordStart = -1
                }
                continue
            }
            if (wordStart < 0) {
                wordStart = i
            } else {
                val prev = raw[i - 1]
                val nextIsLower = i + 1 < len && raw[i + 1].isLowerCase()
                val isBoundary = (prev.isLowerCase() && c.isUpperCase()) ||
                    (prev.isUpperCase() && c.isUpperCase() && nextIsLower)
                if (isBoundary) {
                    emit(QueryNormalizer.normalize(raw.substring(wordStart, i)))
                    wordStart = i
                }
            }
        }
        if (wordStart > 0) {
            emit(QueryNormalizer.normalize(raw.substring(wordStart, len)))
        }
    }

    private fun newContactItem(contact: ContactItem): SearchItem {
        val extraMeta = buildString {
            if (contact.phoneNumber.isNotBlank() && contact.email.isNotBlank()) {
                append(contact.email.trim())
            }
            if (contact.nickname.isNotBlank()) {
                if (isNotEmpty()) append(' ')
                append(contact.nickname.trim())
            }
            if (contact.organization.isNotBlank()) {
                if (isNotEmpty()) append(' ')
                append(contact.organization.trim())
            }
        }.ifEmpty { null }
        return SearchItem(
            id = "contact:${contact.lookupUri}",
            title = contact.name,
            subtitle = contact.detail,
            domain = SearchScoringEngine.EntityDomain.CONTACT,
            payload = contact,
            metadata = SearchScoringEngine.ScoringMetadata(
                launchCount = 0,
                lastUsedTimestampMs = 0L,
                isPinned = false,
                domain = SearchScoringEngine.EntityDomain.CONTACT,
                isFavorite = contact.starred
            ),
            precomputedMetaphone = DoubleMetaphone.encode(contact.name),
            shortcutKey = ResultKeys.contact(contact),
            extraSubtitle = extraMeta,
            alternatePhoneNumbers = contact.alternateNumbers
        )
    }

    private fun indexPhoneDigits(
        rawNumber: String,
        item: SearchItem,
        out: MutableList<Pair<String, SearchItem>>
    ) {
        val digits = asciiDigits(rawNumber.filter { it.isDigit() })
        if (digits.isEmpty()) return
        out.add(digits to item)
        // Lookup is prefix-only, so also index the number without its country / trunk code: "415555"
        // must find a contact saved as +1 415-555-1234.
        if (digits.length > 10) out.add(digits.takeLast(10) to item)
        if (digits.length > 7) out.add(digits.takeLast(7) to item)
    }

    private fun indexSecondaryContactText(
        raw: String,
        item: SearchItem,
        out: MutableList<Pair<String, SearchItem>>
    ) {
        if (raw.isBlank()) return
        val trimmed = raw.trim().lowercase(java.util.Locale.ROOT)
        out.add(trimmed to item)
        val normalized = QueryNormalizer.normalize(trimmed)
        if (normalized.isNotEmpty()) {
            if (normalized != trimmed) {
                out.add(normalized to item)
            }
            val metaTokens = SearchScoringEngine.splitWhitespace(normalized)
            for (i in 0 until metaTokens.size) {
                val token = metaTokens[i]
                if (token.length < 2) continue
                if (token in SearchScoringEngine.GENERIC_SUBTITLE_TOKENS) continue
                out.add(token to item)
            }
        }
    }

    /**
     * Partitions contact keys into primary display-name keys ([primaryOut]), non-leading name tokens
     * ([nameTokenOut], e.g. surnames), and secondary fields ([secondaryOut]: phone digits, alternate
     * numbers, email, nickname, organization tokens) while registering word and full-name phonetic codes.
     */
    private fun collectContactKeys(
        contact: ContactItem,
        item: SearchItem,
        primaryOut: MutableList<Pair<String, SearchItem>>,
        nameTokenOut: MutableList<Pair<String, SearchItem>>,
        secondaryOut: MutableList<Pair<String, SearchItem>>,
        phoneticMap: HashMap<String, MutableList<SearchItem>>
    ) {
        primaryOut.add(contact.name to item)
        val normalizedContact = item.foldedTitle
        if (normalizedContact.isNotEmpty() && !normalizedContact.equals(contact.name, ignoreCase = true)) {
            primaryOut.add(normalizedContact to item)
        }
        // A contact saved with only an email address has no number to find it by.
        indexPhoneDigits(contact.phoneNumber, item, secondaryOut)
        for (i in 0 until contact.alternateNumbers.size) {
            indexPhoneDigits(contact.alternateNumbers[i], item, secondaryOut)
        }
        indexSecondaryContactText(contact.email, item, secondaryOut)
        indexSecondaryContactText(contact.nickname, item, secondaryOut)
        indexSecondaryContactText(contact.organization, item, secondaryOut)

        // Individual name tokens: token 0 already prefixes foldedTitle in primaryOut;
        // non-leading tokens (middle/last names) go into nameTokenOut so surnames never evict primary names.
        if (normalizedContact.isNotEmpty()) {
            val tokens = item.foldedTitleWords
            val tokenMetaphones = item.foldedWordMetaphones
            for (i in 0 until tokens.size) {
                val token = tokens[i]
                if (token.isEmpty()) continue
                if (i > 0) {
                    nameTokenOut.add(token to item)
                }
                val tokenMetaphone = tokenMetaphones[i]
                addToPhoneticMap(phoneticMap, tokenMetaphone.primary, item)
                addToPhoneticMap(phoneticMap, tokenMetaphone.alternate, item)
            }
        }

        // Full name phonetics
        item.precomputedMetaphone?.let {
            addToPhoneticMap(phoneticMap, it.primary, item)
            addToPhoneticMap(phoneticMap, it.alternate, item)
        }
    }

    private fun addToPhoneticMap(
        map: HashMap<String, MutableList<SearchItem>>,
        code: String,
        item: SearchItem
    ) {
        if (code.isEmpty()) return
        val bucket = map.getOrPut(code) { ArrayList(2) }
        if (bucket.isNotEmpty() && bucket[bucket.lastIndex] === item) return
        val existing = bucket.indexOf(item)
        if (existing >= 0) bucket[existing] = item else bucket.add(item)
    }

    /**
     * Immediately purges all Private Space apps from in-memory indices.
     */
    fun purgePrivateProfileItems() {
        val isPrivateItem: (SearchItem) -> Boolean = { item ->
            when (val payload = item.payload) {
                is AppItem -> payload.isPrivateProfile || payload.profileType == com.pixel.intelligentsearch.core.data.ProfileType.PRIVATE
                else -> false
            }
        }
        synchronized(appIndexLock) {
            appRadixTree.removeIf(isPrivateItem)
            appPackageRadixTree.removeIf(isPrivateItem)
            synchronized(shortcutItemsLock) { itemsByShortcutKey = itemsByShortcutKey.filterValues { !isPrivateItem(it) } }
            val currentPhonetic = appPhoneticIndex
            if (currentPhonetic.isNotEmpty()) {
                val filtered = HashMap<String, List<SearchItem>>(currentPhonetic.size)
                for ((code, bucket) in currentPhonetic) {
                    val kept = bucket.filterNot(isPrivateItem)
                    if (kept.isNotEmpty()) filtered[code] = kept
                }
                appPhoneticIndex = filtered
            }
        }
    }

    private fun isPrivateSpaceItemBlocked(item: SearchItem, isPrivateLocked: Boolean): Boolean {
        if (!isPrivateLocked) return false
        return when (val payload = item.payload) {
            is AppItem -> payload.isPrivateProfile || payload.profileType == com.pixel.intelligentsearch.core.data.ProfileType.PRIVATE
            else -> false
        }
    }

    // ---------------------------------------------------------------------------------------------
    // HIGH-PERFORMANCE SEARCH PIPELINES (< 2ms Tier 0 / < 5ms Full)
    // ---------------------------------------------------------------------------------------------

    /**
     * Every app with a name key starting with [query]. Not capped: the tree hands matches back in indexing order,
     * so a cap dropped apps before usage ranking saw them ("s" with many "Sa..." apps lost a much-used Spotify).
     */
    private fun appNameMatches(query: String): List<SearchItem> = appRadixTree.searchPrefix(query, limit = Int.MAX_VALUE)

    /**
     * App prefix matches by name, plus up to [packageLimit] package-name matches once the query looks like one
     * (4+ characters or containing a dot), so "com" alone never pulls in every installed app.
     */
    private fun addAppPrefixMatches(query: String, packageLimit: Int, out: MutableSet<SearchItem>) {
        out.addAll(appNameMatches(query))
        if (query.length >= 4 || '.' in query) {
            out.addAll(appPackageRadixTree.searchPrefix(query, packageLimit))
        }
    }

    /**
     * Collects contact prefix candidates with dedicated budgets for primary display names, non-leading
     * name tokens (surnames), and secondary fields (email/phone) so secondary hits never evict exact
     * or prefix display-name matches before scoring.
     */
    private fun addContactPrefixMatches(
        prefix: String,
        primaryLimit: Int,
        secondaryLimit: Int,
        out: MutableSet<SearchItem>
    ) {
        out.addAll(contactRadixTree.searchExact(prefix))
        out.addAll(contactRadixTree.searchPrefix(prefix, limit = primaryLimit, STATIC_PRIORITY_ORDER))
        out.addAll(contactNameTokenRadixTree.searchPrefix(prefix, limit = secondaryLimit, STATIC_PRIORITY_ORDER))
        out.addAll(contactSecondaryRadixTree.searchPrefix(prefix, limit = secondaryLimit, STATIC_PRIORITY_ORDER))
    }

    /**
     * Collects file prefix candidates with dedicated budgets for primary filenames, non-leading filename
     * words, and parent folder tokens so folder names like "Documents" never evict filename prefix matches
     * like "Doctor_Notes.pdf" before scoring.
     */
    private fun addFilePrefixMatches(
        prefix: String,
        primaryLimit: Int,
        secondaryLimit: Int,
        out: MutableSet<SearchItem>
    ) {
        out.addAll(fileRadixTree.searchExact(prefix))
        out.addAll(fileRadixTree.searchPrefix(prefix, limit = primaryLimit, STATIC_PRIORITY_ORDER))
        out.addAll(fileWordRadixTree.searchPrefix(prefix, limit = secondaryLimit, STATIC_PRIORITY_ORDER))
        out.addAll(fileFolderRadixTree.searchPrefix(prefix, limit = secondaryLimit, STATIC_PRIORITY_ORDER))
    }

    private fun matchesSingleWordPhonetic(
        item: SearchItem,
        queryMetaphone: DoubleMetaphone.MetaphoneResult,
        queryMask: Int,
        rawQueryMask: Int
    ): Boolean {
        if ((SearchScoringEngine.startsWithSameSoundMask(rawQueryMask, item.titleFirstSoundMask) ||
                SearchScoringEngine.startsWithSameSoundMask(queryMask, item.foldedTitleFirstSoundMask)) &&
            (queryMetaphone.matches(item.resolvedTitleMetaphone) ||
                queryMetaphone.matches(item.resolvedFoldedTitleMetaphone))
        ) {
            return true
        }
        val words = item.foldedTitleWords
        if (words.size > 1) {
            val metas = item.foldedWordMetaphones
            for (i in 0 until words.size) {
                if (SearchScoringEngine.startsWithSameSoundMask(queryMask, SearchScoringEngine.firstSoundsMaskOf(words[i])) &&
                    queryMetaphone.matches(metas[i])
                ) {
                    return true
                }
            }
        }
        return false
    }

    private fun addSingleWordPhoneticMatches(
        phoneticIndex: Map<String, List<SearchItem>>,
        queryMetaphone: DoubleMetaphone.MetaphoneResult,
        queryMask: Int,
        rawQueryMask: Int,
        out: MutableSet<SearchItem>
    ) {
        if (phoneticIndex.isEmpty()) return
        if (queryMetaphone.primary.isNotEmpty()) {
            phoneticIndex[queryMetaphone.primary]?.let { bucket ->
                for (i in 0 until bucket.size) {
                    val item = bucket[i]
                    if (item !in out && matchesSingleWordPhonetic(item, queryMetaphone, queryMask, rawQueryMask)) {
                        out.add(item)
                    }
                }
            }
        }
        if (queryMetaphone.alternate.isNotEmpty() && queryMetaphone.alternate != queryMetaphone.primary) {
            phoneticIndex[queryMetaphone.alternate]?.let { bucket ->
                for (i in 0 until bucket.size) {
                    val item = bucket[i]
                    if (item !in out && matchesSingleWordPhonetic(item, queryMetaphone, queryMask, rawQueryMask)) {
                        out.add(item)
                    }
                }
            }
        }
    }

    private fun addMultiWordPhoneticMatches(
        phoneticIndex: Map<String, List<SearchItem>>,
        tokens: List<String>,
        tokenMetaphones: List<DoubleMetaphone.MetaphoneResult>,
        out: MutableSet<SearchItem>
    ) {
        if (phoneticIndex.isEmpty()) return
        val seen = HashSet<SearchItem>()
        for (i in 0 until tokenMetaphones.size) {
            val meta = tokenMetaphones[i]
            if (meta.primary.isNotEmpty()) {
                phoneticIndex[meta.primary]?.let { bucket ->
                    collectMultiWordPhoneticBucket(bucket, tokens, tokenMetaphones, seen, out)
                }
            }
            if (meta.alternate.isNotEmpty() && meta.alternate != meta.primary) {
                phoneticIndex[meta.alternate]?.let { bucket ->
                    collectMultiWordPhoneticBucket(bucket, tokens, tokenMetaphones, seen, out)
                }
            }
        }
    }

    private fun collectMultiWordPhoneticBucket(
        bucket: List<SearchItem>,
        tokens: List<String>,
        tokenMetaphones: List<DoubleMetaphone.MetaphoneResult>,
        seen: HashSet<SearchItem>,
        out: MutableSet<SearchItem>
    ) {
        for (i in 0 until bucket.size) {
            val item = bucket[i]
            if (!seen.add(item)) continue
            if (item in out) continue
            val words = item.foldedTitleWords
            if (words.size < tokens.size) continue
            if (SearchScoringEngine.eachWordSoundsLikeItem(tokens, tokenMetaphones, words, item, isFolded = true)) {
                out.add(item)
            }
        }
    }

    private fun addContactFuzzyMatches(
        fuzzyQuery: String,
        singleToken: Boolean,
        cancellationCheck: (() -> Boolean)?,
        out: MutableSet<SearchItem>
    ) {
        val primaryFuzzy = contactRadixTree.searchFuzzy(
            rawQuery = fuzzyQuery,
            maxDistance = CONTACT_FILE_FUZZY_MAX_DISTANCE,
            limit = 20,
            cancellationCheck = cancellationCheck
        )
        for (i in 0 until primaryFuzzy.size) {
            out.add(primaryFuzzy[i].value)
        }
        if (singleToken) {
            val tokenFuzzy = contactNameTokenRadixTree.searchFuzzy(
                rawQuery = fuzzyQuery,
                maxDistance = CONTACT_FILE_FUZZY_MAX_DISTANCE,
                limit = 20,
                cancellationCheck = cancellationCheck
            )
            for (i in 0 until tokenFuzzy.size) {
                out.add(tokenFuzzy[i].value)
            }
        }
    }

    private fun addFileFuzzyMatches(
        fuzzyQuery: String,
        singleToken: Boolean,
        cancellationCheck: (() -> Boolean)?,
        out: MutableSet<SearchItem>
    ) {
        val primaryFuzzy = fileRadixTree.searchFuzzy(
            rawQuery = fuzzyQuery,
            maxDistance = CONTACT_FILE_FUZZY_MAX_DISTANCE,
            limit = 20,
            cancellationCheck = cancellationCheck
        )
        for (i in 0 until primaryFuzzy.size) {
            out.add(primaryFuzzy[i].value)
        }
        if (singleToken) {
            val wordFuzzy = fileWordRadixTree.searchFuzzy(
                rawQuery = fuzzyQuery,
                maxDistance = CONTACT_FILE_FUZZY_MAX_DISTANCE,
                limit = 20,
                cancellationCheck = cancellationCheck
            )
            for (i in 0 until wordFuzzy.size) {
                out.add(wordFuzzy[i].value)
            }
        }
    }

    /**
     * Restricts expensive fuzzy DFS to short, app-like queries (excludes long sentences, questions, and URLs/schemes).
     */
    private fun isAppLikeFuzzyQuery(query: String, rawQuery: String, tokens: List<String>): Boolean {
        if (query.length < 3 || query.length > 32) return false
        if (tokens.size > 3) return false
        if (rawQuery.endsWith('?') || query.endsWith('?')) return false
        if ("://" in query) return false
        if (query.startsWith("www.", ignoreCase = true) ||
            query.startsWith("http:", ignoreCase = true) ||
            query.startsWith("https:", ignoreCase = true) ||
            query.startsWith("mailto:", ignoreCase = true) ||
            query.startsWith("ftp:", ignoreCase = true) ||
            query.startsWith("tel:", ignoreCase = true) ||
            query.startsWith("about:", ignoreCase = true)
        ) {
            return false
        }
        if (!query.any(Char::isWhitespace) && '/' in query) return false
        return true
    }

    /**
     * Tier 0 Instant Search (< 2ms) executed synchronously on keystrokes.
     * Evaluates instant calculators, system toggles/actions, and Radix Tree app prefix lookups.
     */
    fun executeTier0Search(
        rawQuery: String,
        includeSystemActions: Boolean = true,
        includeApps: Boolean = true,
        includeMath: Boolean = true
    ): Tier0SearchResults {
        val query = rawQuery.trim()
        if (query.isEmpty()) {
            return Tier0SearchResults(query = query)
        }

        // 1. Instant System Action / Slider Router (skipped on main-thread keystrokes so Tier 1 handles Binder IPC once off Main)
        val systemAction = if (includeSystemActions) systemActionRouter.matchAction(query) else null

        // 2. Instant Math, Scientific, & Unit Evaluator (non-blocking disk guard keeps Main-thread keystrokes free of disk I/O)
        val mathOutcome = if (includeMath) evaluateMathWithStatus(query, allowDiskRead = false) else MathEvalOutcome(null, complete = true)
        val mathResult = mathOutcome.result

        // 3. Fast Radix prefix search for apps only
        if (!includeApps) {
            return Tier0SearchResults(
                query = query,
                mathResult = mathResult,
                mathComplete = mathOutcome.complete,
                systemAction = systemAction,
                apps = emptyList()
            )
        }

        val candidates = LinkedHashSet<SearchItem>(32)
        addAppPrefixMatches(query, packageLimit = 20, candidates)

        val normalized = QueryNormalizer.normalize(query)
        if (normalized.isNotEmpty() && !normalized.equals(query, ignoreCase = true)) {
            addAppPrefixMatches(normalized, packageLimit = 20, candidates)
        }

        // If candidates are small and query has multiple words, search first token or initials
        if (candidates.size < 3) {
            val tokens = if (normalized.isEmpty()) emptyList() else normalized.split(' ')
            if (tokens.isNotEmpty() && tokens[0].isNotEmpty()) {
                candidates.addAll(appNameMatches(tokens[0]))
            }
            val initials = QueryNormalizer.extractInitials(query)
            if (initials.isNotEmpty()) {
                candidates.addAll(appNameMatches(initials))
            }
        }
        val shortcuts = resultShortcuts.current

        val now = System.currentTimeMillis()
        val preparedQuery = SearchScoringEngine.prepareQuery(query)
        val learnedQuery = SelectionMemory.normalizeQuery(query)
        val isPrivateLocked = multiProfileManager.isPrivateSpaceLocked()
        val scoredApps = ArrayList<ScoredCandidate<AppItem>>(candidates.size)
        for (item in candidates) {
            if (isPrivateSpaceItemBlocked(item, isPrivateLocked)) continue
            val totalScore = scoreItemTotal(preparedQuery, item, shortcuts, now, learnedQuery, nonBlocking = true)
            if (totalScore > 0f) {
                scoredApps.add(ScoredCandidate(item.payload as AppItem, totalScore))
            }
        }
        scoredApps.sortByDescending { it.score }
        val takeCount = minOf(8, scoredApps.size)
        val matchedApps = ArrayList<AppItem>(takeCount)
        for (i in 0 until takeCount) {
            matchedApps.add(scoredApps[i].item)
        }

        return Tier0SearchResults(
            query = query,
            mathResult = mathResult,
            mathComplete = mathOutcome.complete,
            systemAction = systemAction,
            apps = matchedApps
        )
    }

    /** True once at least one app batch has been indexed into memory. */
    fun hasIndexedApps(): Boolean = appRadixTree.size > 0

    /**
     * In-memory search for apps (< 1ms).
     */
    fun searchApps(query: String, limit: Int = 12, keep: ((AppItem) -> Boolean)? = null): List<AppItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val candidates = LinkedHashSet<SearchItem>(32)
        addAppPrefixMatches(q, packageLimit = limit * 3, candidates)

        val normalized = QueryNormalizer.normalize(q)
        if (normalized.isNotEmpty() && !normalized.equals(q, ignoreCase = true)) {
            addAppPrefixMatches(normalized, packageLimit = limit * 3, candidates)
        }
        val shortcuts = resultShortcuts.current

        val now = System.currentTimeMillis()
        val preparedQuery = SearchScoringEngine.prepareQuery(q)
        val learnedQuery = SelectionMemory.normalizeQuery(q)
        val isPrivateLocked = multiProfileManager.isPrivateSpaceLocked()
        val scoredApps = ArrayList<ScoredCandidate<AppItem>>(candidates.size)
        for (item in candidates) {
            if (item.domain != SearchScoringEngine.EntityDomain.APPLICATION) continue
            if (isPrivateSpaceItemBlocked(item, isPrivateLocked)) continue
            val app = item.payload as AppItem
            if (keep != null && !keep(app)) continue
            val totalScore = scoreItemTotal(preparedQuery, item, shortcuts, now, learnedQuery)
            if (totalScore > 0f) {
                scoredApps.add(ScoredCandidate(app, totalScore))
            }
        }
        scoredApps.sortByDescending { it.score }
        val takeCount = minOf(limit, scoredApps.size)
        val resultApps = ArrayList<AppItem>(takeCount)
        for (i in 0 until takeCount) {
            resultApps.add(scoredApps[i].item)
        }
        return resultApps
    }

    /**
     * Queries indexed contacts from memory (< 1ms).
     */
    fun searchContacts(query: String, limit: Int = 10): List<ContactItem> =
        rankedContacts(query, prefixLimit = limit * 3).take(limit)

    /**
     * The contacts [query] finds, best first and uncut: each prefix lookup takes up to [prefixLimit], and [keep] drops
     * contacts before they are scored or ranked.
     */
    private fun rankedContacts(query: String, prefixLimit: Int, keep: (ContactItem) -> Boolean = { true }): List<ContactItem> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        val shortcuts = resultShortcuts.current
        val queryMetaphone = DoubleMetaphone.encode(q)
        val preparedQuery = SearchScoringEngine.prepareQuery(q, queryMetaphone)
        val learnedQuery = SelectionMemory.normalizeQuery(q)

        val candidates = mutableSetOf<SearchItem>()
        val normalized = QueryNormalizer.normalize(q)
        val tokens = if (normalized.isEmpty()) emptyList() else normalized.split(' ')
        addContactPrefixMatches(q, primaryLimit = prefixLimit, secondaryLimit = prefixLimit, candidates)
        if (normalized.isNotEmpty() && !normalized.equals(q, ignoreCase = true)) {
            addContactPrefixMatches(normalized, primaryLimit = prefixLimit, secondaryLimit = prefixLimit, candidates)
        }
        if (tokens.size > 1) {
            val tokenCap = if (prefixLimit == Int.MAX_VALUE) Int.MAX_VALUE else maxOf(prefixLimit, 64)
            for (i in 0 until tokens.size) {
                addContactPrefixMatches(tokens[i], primaryLimit = tokenCap, secondaryLimit = tokenCap, candidates)
            }
            candidates.retainAll { item -> item.containsAllFoldedTokens(tokens) }
        }

        if (!preparedQuery.foldedHasDigit && tokens.isNotEmpty()) {
            if (tokens.size == 1) {
                addSingleWordPhoneticMatches(
                    phoneticIndex = contactPhoneticIndex,
                    queryMetaphone = queryMetaphone,
                    queryMask = preparedQuery.foldedFirstSoundMask,
                    rawQueryMask = preparedQuery.firstSoundMask,
                    out = candidates
                )
            } else if (tokens.size <= MAX_MULTI_WORD_PHONETIC_TOKENS && preparedQuery.foldedQueryWordMetaphones.size == tokens.size) {
                addMultiWordPhoneticMatches(
                    phoneticIndex = contactPhoneticIndex,
                    tokens = tokens,
                    tokenMetaphones = preparedQuery.foldedQueryWordMetaphones,
                    out = candidates
                )
            }
        }

        if (candidates.size < FUZZY_CANDIDATE_THRESHOLD &&
            tokens.isNotEmpty() &&
            isAppLikeFuzzyQuery(q, query, tokens)
        ) {
            val fuzzyQuery = normalized.ifEmpty { q }
            if (SearchScoringEngine.fuzzyEditsFor(fuzzyQuery) > 0) {
                addContactFuzzyMatches(fuzzyQuery, tokens.size == 1, cancellationCheck = null, out = candidates)
            }
        }

        addRemembered(
            candidates = candidates,
            learnedQuery = learnedQuery,
            preparedQuery = preparedQuery,
            tokens = tokens,
            includeApps = false,
            includeContacts = true,
            includeFiles = false
        )
        if (prefixLimit != Int.MAX_VALUE) {
            addPinnedCandidates(
                candidates = candidates,
                shortcuts = shortcuts,
                preparedQuery = preparedQuery,
                tokens = tokens,
                includeApps = false,
                includeContacts = true,
                includeFiles = false
            )
        }

        val now = System.currentTimeMillis()
        val scoredContacts = ArrayList<ScoredCandidate<ContactItem>>(candidates.size)
        for (item in candidates) {
            val contact = item.payload as ContactItem
            if (!keep(contact)) continue
            val totalScore = scoreItemTotal(preparedQuery, item, shortcuts, now, learnedQuery)
            if (totalScore > 0f) {
                scoredContacts.add(ScoredCandidate(contact, totalScore))
            }
        }
        scoredContacts.sortWith(
            compareByDescending<ScoredCandidate<ContactItem>> { it.score }
                .thenBy { it.item.name.lowercase(java.util.Locale.ROOT) }
        )
        return scoredContacts.map { it.item }
    }

    /**
     * The one contact with a number that [typed] names outright ([NaturalLanguageIntentParser.namesContact]), or null
     * when none does or more than one does: a call or message goes to the person meant or to no one. Contacts are
     * filtered before any cut, so a namesake ranked below other matches (contacts kept only for their email, say)
     * still counts, and "call sam" with Sam Lee and Sam Wu names neither. A contact whose whole name is the typed words
     * wins over those it only starts ("dad" is Dad, not Dad Work), and the same person listed twice with one number
     * counts once.
     */
    private fun isBasicLatinName(name: String): Boolean {
        for (i in 0 until name.length) {
            val c = name[i]
            // Guard against Turkish/Azerbaijani dotted/dotless 'I' default-locale lowercasing divergence as well as non-Latin scripts.
            if (c == 'I' || c == 'İ' || c.code >= 0x0250) return false
        }
        return true
    }

    private fun namedContact(typed: String): ContactItem? {
        val parsed = NaturalLanguageIntentParser.parseRecipientQuery(typed)
        if (!parsed.valid) return null
        val anchorToken = parsed.wholeTokens.maxByOrNull { it.length } ?: return null
        val normalizedTyped = QueryNormalizer.normalize(typed)

        val candidates = LinkedHashSet<SearchItem>()
        fun collectAnchor(tree: RadixTreeIndex<SearchItem>) {
            val anchorHits = tree.searchPrefix(anchorToken, limit = NAMED_CONTACT_PREFIX_CAP, STATIC_PRIORITY_ORDER)
            if (anchorHits.size >= NAMED_CONTACT_PREFIX_CAP) {
                // Very large directory sharing this short prefix: walk the full subtree so ambiguity suppression stays exact.
                candidates.addAll(tree.searchPrefix(anchorToken, limit = Int.MAX_VALUE))
            } else {
                candidates.addAll(anchorHits)
            }
        }
        collectAnchor(contactRadixTree)
        collectAnchor(contactNameTokenRadixTree)
        if (normalizedTyped.isNotEmpty()) {
            candidates.addAll(contactRadixTree.searchExact(normalizedTyped))
            if (normalizedTyped != anchorToken) {
                candidates.addAll(contactRadixTree.searchPrefix(normalizedTyped, limit = 64, STATIC_PRIORITY_ORDER))
            }
        }
        if (candidates.isEmpty()) return null

        val seenKeys = HashSet<Pair<String, String>>(candidates.size * 2)
        val named = ArrayList<ContactItem>(4)
        var wholeMatch: ContactItem? = null
        var wholeCount = 0
        for (item in candidates) {
            val contact = item.payload as? ContactItem ?: continue
            if (contact.phoneNumber.isBlank()) continue
            val matches = if (isBasicLatinName(contact.name)) {
                NaturalLanguageIntentParser.namesContact(parsed, item.foldedTitleWords)
            } else {
                NaturalLanguageIntentParser.namesContact(typed, contact.name)
            }
            if (!matches) continue
            val dedupKey = contact.name.lowercase(java.util.Locale.ROOT) to contact.phoneNumber.filter { c -> c.isDigit() }
            if (!seenKeys.add(dedupKey)) continue
            named.add(contact)
            if (item.foldedTitle.equals(normalizedTyped, ignoreCase = true)) {
                wholeCount++
                if (wholeCount == 1) wholeMatch = contact else wholeMatch = null
            }
        }
        return wholeMatch ?: named.singleOrNull()
    }

    suspend fun executeSearch(
        rawQuery: String,
        is24Hour: Boolean? = null,
        precomputedMath: MathematicalExpressionEngine.MathEvaluationResult? = null,
        hasPrecomputedMath: Boolean = precomputedMath != null,
        precomputedApps: List<AppItem>? = null,
        includeApps: Boolean = true,
        includeContacts: Boolean = true,
        includeFiles: Boolean = true,
        hiddenApps: Set<String> = emptySet(),
        normalizedQuery: String? = null,
        isActiveCheck: (() -> Boolean)? = null
    ): UnifiedSearchResults = withContext(Dispatchers.Default) {
        val activeCheck: () -> Boolean = if (isActiveCheck != null) {
            { isActive && isActiveCheck() }
        } else {
            { isActive }
        }
        executeSearchInternal(
            rawQuery = rawQuery,
            is24HourOverride = is24Hour,
            precomputedMath = precomputedMath,
            hasPrecomputedMath = hasPrecomputedMath,
            precomputedApps = precomputedApps,
            includeApps = includeApps,
            includeContacts = includeContacts,
            includeFiles = includeFiles,
            hiddenApps = hiddenApps,
            precomputedNormalized = normalizedQuery,
            isActiveCheck = activeCheck,
            cancellationCheck = { ensureActive() }
        )
    }

    /** For the phone's own search: no earlier result of this app's calculator is ever shown there. */
    fun executeSearchSync(rawQuery: String): UnifiedSearchResults {
        return executeSearchInternal(rawQuery, cancellationCheck = null, forSystemSearch = true)
    }

    /** Synchronous results-only lookup for GlobalSearchProvider (skips NL intent/date/clock/system-action parsers). */
    fun searchResultsOnlySync(
        rawQuery: String,
        includeApps: Boolean = true,
        includeContacts: Boolean = true,
        includeFiles: Boolean = false
    ): UnifiedSearchResults {
        if (rawQuery.isBlank()) return UnifiedSearchResults(query = "")
        return executeSearchInternal(
            rawQuery = rawQuery,
            resultsOnly = true,
            forSystemSearch = true,
            includeApps = includeApps,
            includeContacts = includeContacts,
            includeFiles = includeFiles,
            cancellationCheck = null
        )
    }

    /**
     * The apps, contacts and files [rawQuery] finds, ranked as [executeSearch] ranks them, with no answer, action or
     * switch worked out for it: for a search limited to one kind of result ("@jo" lists contacts and nothing else).
     */
    suspend fun searchResultsOnly(
        rawQuery: String,
        includeApps: Boolean = true,
        includeContacts: Boolean = true,
        includeFiles: Boolean = true,
        isActiveCheck: (() -> Boolean)? = null
    ): UnifiedSearchResults = withContext(Dispatchers.Default) {
        if (rawQuery.isBlank()) {
            UnifiedSearchResults(query = "")
        } else {
            val activeCheck: () -> Boolean = if (isActiveCheck != null) {
                { isActive && isActiveCheck() }
            } else {
                { isActive }
            }
            executeSearchInternal(
                rawQuery = rawQuery,
                resultsOnly = true,
                includeApps = includeApps,
                includeContacts = includeContacts,
                includeFiles = includeFiles,
                isActiveCheck = activeCheck,
                cancellationCheck = { ensureActive() }
            )
        }
    }

    private fun executeSearchInternal(
        rawQuery: String,
        resultsOnly: Boolean = false,
        forSystemSearch: Boolean = false,
        is24HourOverride: Boolean? = null,
        precomputedMath: MathematicalExpressionEngine.MathEvaluationResult? = null,
        hasPrecomputedMath: Boolean = false,
        precomputedApps: List<AppItem>? = null,
        includeApps: Boolean = true,
        includeContacts: Boolean = true,
        includeFiles: Boolean = true,
        hiddenApps: Set<String> = emptySet(),
        precomputedNormalized: String? = null,
        isActiveCheck: (() -> Boolean)? = null,
        cancellationCheck: (() -> Unit)? = null
    ): UnifiedSearchResults {
        val query = rawQuery.trim()

        if (query.isEmpty()) {
            // A cleared field ends the query: the same chance question asked again is a new draw.
            forgetChanceDraw()
            return UnifiedSearchResults(query = query)
        }

        // 1. Instant System Action / Slider Router
        val systemAction = if (resultsOnly) null else systemActionRouter.matchAction(query)

        // 2. Instant Math, Scientific, & Unit Evaluator
        val mathResult = when {
            resultsOnly -> null
            hasPrecomputedMath -> precomputedMath
            else -> evaluateMath(query, memory = !forSystemSearch && calculatorMemoryInUse())
        }
        val dateAnswer = if (resultsOnly) null else dateMath.evaluate(query)
        val is24Hour = if (resultsOnly) false else (is24HourOverride ?: android.text.format.DateFormat.is24HourFormat(context))
        val answers = !resultsOnly && mathResult == null && dateAnswer == null
        val timeAnswer = if (answers) worldClock.evaluate(query, is24Hour) else null
        val randomAnswer = if (answers && timeAnswer == null) randomAnswer(query) else null
        val phoneAnswer = if (answers && timeAnswer == null && randomAnswer == null) {
            phoneAnswers.evaluate(query)
        } else null

        // 3. Natural Language Intent Parser
        // "Call X" / "Message X" only resolve names from contacts when contact search is turned on, and only to the one
        // contact the words name outright ([namedContact]): with two Sarahs, "call sarah" names neither.
        val contactLookup: ((String) -> ContactItem?)? = if (includeContacts && prefs[SettingsManager.SEARCH_CONTACTS]) {
            { target -> namedContact(target) }
        } else null
        val readAction = { words: String ->
            NaturalLanguageIntentParser.parse(
                words,
                contactLookup = contactLookup,
                is24Hour = is24Hour,
                isPackageInstalled = NaturalLanguageIntentParser.packageChecker(context)
            )
        }
        val readShortTimer: (String) -> NaturalLanguageIntentParser.ParsedIntent.Timer? = { words ->
            ShortActionPhrasing.parse(words, is24Hour = is24Hour)
                ?.takeIf { it.kind == ShortActionPhrasing.Kind.TIMER && it.runsOnEnter }
                ?.let { NaturalLanguageIntentParser.ParsedIntent.Timer(it.durationSeconds, it.title, it.intent) }
        }
        val chain = if (resultsOnly) null else ChainedActions.parse(query, readAction, readShortTimer)
        val parsedIntent = if (resultsOnly) null else chain?.first ?: readAction(query)
        // Only what the full phrasings, the calculator, the converters, date maths and the clock and chance answers
        // leave: "15 min in seconds", "15 min + 5" and "random 1 to 10" stay theirs.
        val shortAction = if (answers && parsedIntent == null && timeAnswer == null && randomAnswer == null) {
            ShortActionPhrasing.parse(query, is24Hour = is24Hour)
        } else null

        cancellationCheck?.invoke()
        if (isActiveCheck != null && !isActiveCheck()) return UnifiedSearchResults(query = query)

        // 4. Candidate Retrieval via Partitioned Radix Tree Prefix Search (< 0.5ms)
        val searchApps = includeApps && precomputedApps == null
        val searchContacts = includeContacts
        val searchFiles = includeFiles

        if (!searchApps && !searchContacts && !searchFiles) {
            val matchedApps: List<AppItem> = if (includeApps) precomputedApps.orEmpty() else emptyList()
            return UnifiedSearchResults(
                query = query,
                mathResult = mathResult,
                parsedIntent = parsedIntent,
                thenIntent = chain?.second,
                shortAction = shortAction,
                dateAnswer = dateAnswer,
                timeAnswer = timeAnswer,
                randomAnswer = randomAnswer,
                phoneAnswer = phoneAnswer,
                systemAction = systemAction,
                apps = matchedApps
            )
        }

        val shortcuts = resultShortcuts.current
        val candidates = LinkedHashSet<SearchItem>(64)
        if (searchApps) addAppPrefixMatches(query, packageLimit = 40, candidates)
        if (searchContacts) addContactPrefixMatches(query, primaryLimit = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY, secondaryLimit = 20, candidates)
        if (searchFiles) addFilePrefixMatches(query, primaryLimit = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY, secondaryLimit = 20, candidates)

        val normalized = precomputedNormalized ?: QueryNormalizer.normalize(query)
        if (normalized.isNotEmpty() && !normalized.equals(query, ignoreCase = true)) {
            if (searchApps) addAppPrefixMatches(normalized, packageLimit = 40, candidates)
            if (searchContacts) addContactPrefixMatches(normalized, primaryLimit = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY, secondaryLimit = 20, candidates)
            if (searchFiles) addFilePrefixMatches(normalized, primaryLimit = RadixTreeIndex.DEFAULT_TOP_K_CAPACITY, secondaryLimit = 20, candidates)
        }

        // Multi-token lookup for multi-word queries (e.g. "goo chr", "mixplorer silver", "john smith", "tax invoice")
        val tokens = if (normalized.isEmpty()) emptyList() else normalized.split(' ')
        if (tokens.size > 1) {
            var anchorIdx = 0
            var bestScore = -1
            for (i in 0 until tokens.size) {
                val t = tokens[i]
                val genericBonus = if (t in SearchScoringEngine.GENERIC_SUBTITLE_TOKENS || t in FILE_GENERIC_FOLDER_TOKENS) 0 else 100
                val score = genericBonus + t.length
                if (score > bestScore) {
                    bestScore = score
                    anchorIdx = i
                }
            }
            for (i in 0 until tokens.size) {
                val token = tokens[i]
                val cap = if (i == anchorIdx) 128 else 64
                if (searchApps) addAppPrefixMatches(token, packageLimit = 20, candidates)
                if (searchContacts) addContactPrefixMatches(token, primaryLimit = cap, secondaryLimit = cap, candidates)
                if (searchFiles) addFilePrefixMatches(token, primaryLimit = cap, secondaryLimit = cap, candidates)
            }
            // Conjunctive filter: ensure matched candidates contain all query tokens across title + subtitle
            candidates.retainAll { item -> item.containsAllFoldedTokens(tokens) }
        }

        // 5. Phonetic Candidate Retrieval via Double Metaphone (< 0.2ms)
        cancellationCheck?.invoke()
        if (isActiveCheck != null && !isActiveCheck()) return UnifiedSearchResults(query = query)
        val queryMetaphone = if (searchApps || searchContacts) DoubleMetaphone.encode(query) else null
        val preparedQuery = SearchScoringEngine.prepareQuery(query, queryMetaphone)
        if (!preparedQuery.foldedHasDigit && tokens.isNotEmpty() && (searchApps || searchContacts)) {
            if (tokens.size == 1) {
                if (queryMetaphone != null) {
                    val queryMask = preparedQuery.foldedFirstSoundMask
                    val rawQueryMask = preparedQuery.firstSoundMask
                    if (searchApps) {
                        addSingleWordPhoneticMatches(appPhoneticIndex, queryMetaphone, queryMask, rawQueryMask, candidates)
                    }
                    if (searchContacts) {
                        addSingleWordPhoneticMatches(contactPhoneticIndex, queryMetaphone, queryMask, rawQueryMask, candidates)
                    }
                }
            } else if (tokens.size <= MAX_MULTI_WORD_PHONETIC_TOKENS && preparedQuery.foldedQueryWordMetaphones.size == tokens.size) {
                if (searchApps) {
                    addMultiWordPhoneticMatches(appPhoneticIndex, tokens, preparedQuery.foldedQueryWordMetaphones, candidates)
                }
                if (searchContacts) {
                    addMultiWordPhoneticMatches(contactPhoneticIndex, tokens, preparedQuery.foldedQueryWordMetaphones, candidates)
                }
            }
        }

        // Phone number search normalization for contact lookups
        // In ASCII, as contacts are indexed: a number typed in Arabic-Indic or Persian digits finds them too.
        if (searchContacts) {
            val queryDigits = preparedQuery.queryDigits
            if (queryDigits.length >= 3) {
                // For mixed name+digit queries (e.g. "john 415999"), keep conjunctive token matching so unrelated contacts don't slip back in.
                val filterMixed = tokens.size > 1 && tokens.any { t -> t.any { !it.isDigit() } }
                fun addDigitHits(hits: List<SearchItem>) {
                    if (!filterMixed) {
                        candidates.addAll(hits)
                    } else {
                        for (i in 0 until hits.size) {
                            val item = hits[i]
                            if (item.containsAllFoldedTokens(tokens)) candidates.add(item)
                        }
                    }
                }
                addDigitHits(contactSecondaryRadixTree.searchPrefix(queryDigits, limit = 20, STATIC_PRIORITY_ORDER))
                // A number typed with its country code ("+1 415 555 2671") must find one saved without it
                // ("(415) 555-2671"). Contacts are also indexed under their last 10 and 7 digits, so look those up.
                if (queryDigits.length > 10) {
                    addDigitHits(contactSecondaryRadixTree.searchPrefix(queryDigits.takeLast(10), limit = 20, STATIC_PRIORITY_ORDER))
                    addDigitHits(contactSecondaryRadixTree.searchPrefix(queryDigits.takeLast(7), limit = 20, STATIC_PRIORITY_ORDER))
                }
            }
        }

        // 6. Typo-Tolerant Fuzzy Search when Candidate Pools are Small (< 1.5ms)
        if (tokens.isNotEmpty() && isAppLikeFuzzyQuery(query, rawQuery, tokens)) {
            val fuzzyQuery = normalized.ifEmpty { query }
            val maxEdits = SearchScoringEngine.fuzzyEditsFor(fuzzyQuery)
            if (maxEdits > 0) {
                val fuzzyCancel: (() -> Boolean)? = if (isActiveCheck != null) {
                    { !isActiveCheck() }
                } else {
                    null
                }
                var appCandidateCount = 0
                var contactCandidateCount = 0
                var fileCandidateCount = 0
                for (item in candidates) {
                    when (item.domain) {
                        SearchScoringEngine.EntityDomain.APPLICATION -> appCandidateCount++
                        SearchScoringEngine.EntityDomain.CONTACT -> contactCandidateCount++
                        SearchScoringEngine.EntityDomain.FILE -> fileCandidateCount++
                        else -> {}
                    }
                }
                if (searchApps) {
                    if (prefs[SettingsManager.APP_FUZZY_SEARCH] && appCandidateCount < FUZZY_CANDIDATE_THRESHOLD) {
                        cancellationCheck?.invoke()
                        if (isActiveCheck != null && !isActiveCheck()) return UnifiedSearchResults(query = query)
                        val fuzzyResults = appRadixTree.searchFuzzy(
                            rawQuery = fuzzyQuery,
                            maxDistance = maxEdits,
                            limit = 20,
                            cancellationCheck = fuzzyCancel
                        )
                        for (i in 0 until fuzzyResults.size) {
                            candidates.add(fuzzyResults[i].value)
                        }
                    }
                }
                if (searchContacts) {
                    if (contactCandidateCount < FUZZY_CANDIDATE_THRESHOLD) {
                        cancellationCheck?.invoke()
                        if (isActiveCheck != null && !isActiveCheck()) return UnifiedSearchResults(query = query)
                        addContactFuzzyMatches(fuzzyQuery, tokens.size == 1, fuzzyCancel, candidates)
                    }
                }
                if (searchFiles) {
                    if (fileCandidateCount < FUZZY_CANDIDATE_THRESHOLD) {
                        cancellationCheck?.invoke()
                        if (isActiveCheck != null && !isActiveCheck()) return UnifiedSearchResults(query = query)
                        addFileFuzzyMatches(fuzzyQuery, tokens.size == 1, fuzzyCancel, candidates)
                    }
                }
            }
        }

        // Results the user opens often, picked for this text, or pinned: added after the fuzzy step (whose trigger
        // counts only lookup hits) and held to every word of a multi-word query like the rest.
        val learnedQuery = SelectionMemory.normalizeQuery(query)
        addRemembered(
            candidates = candidates,
            learnedQuery = learnedQuery,
            preparedQuery = preparedQuery,
            tokens = tokens,
            includeApps = searchApps,
            includeContacts = searchContacts,
            includeFiles = searchFiles
        )
        addPinnedCandidates(
            candidates = candidates,
            shortcuts = shortcuts,
            preparedQuery = preparedQuery,
            tokens = tokens,
            includeApps = searchApps,
            includeContacts = searchContacts,
            includeFiles = searchFiles
        )

        // 7. Multi-Factor Relevance Scoring Matrix
        cancellationCheck?.invoke()
        if (isActiveCheck != null && !isActiveCheck()) return UnifiedSearchResults(query = query)
        val now = System.currentTimeMillis()
        val isPrivateLocked = multiProfileManager.isPrivateSpaceLocked()

        val rankedResults = ArrayList<ScoredCandidate<SearchItem>>(candidates.size)
        var scoredCount = 0
        for (item in candidates) {
            if ((++scoredCount and 15) == 0) {
                cancellationCheck?.invoke()
                if (isActiveCheck != null && !isActiveCheck()) return UnifiedSearchResults(query = query)
            }
            if (isPrivateSpaceItemBlocked(item, isPrivateLocked)) continue
            if (hiddenApps.isNotEmpty() && item.domain == SearchScoringEngine.EntityDomain.APPLICATION) {
                val pkg = (item.payload as? AppItem)?.packageName
                if (pkg != null && pkg in hiddenApps) continue
            }
            val totalScore = scoreItemTotal(preparedQuery, item, shortcuts, now, learnedQuery)
            if (totalScore > 0f) {
                rankedResults.add(ScoredCandidate(item, totalScore))
            }
        }
        cancellationCheck?.invoke()
        if (isActiveCheck != null && !isActiveCheck()) return UnifiedSearchResults(query = query)
        rankedResults.sortByDescending { it.score }

        // 8. Domain Separation & Output Filtering
        val computedApps = if (searchApps) mutableListOf<AppItem>() else null
        val matchedContacts = mutableListOf<ContactItem>()
        val matchedFiles = mutableListOf<FileItem>()

        for (ranked in rankedResults) {
            when (ranked.item.domain) {
                SearchScoringEngine.EntityDomain.APPLICATION -> {
                    if (computedApps != null) {
                        (ranked.item.payload as? AppItem)?.let { if (computedApps.size < 12) computedApps.add(it) }
                    }
                }
                SearchScoringEngine.EntityDomain.CONTACT -> {
                    (ranked.item.payload as? ContactItem)?.let { if (matchedContacts.size < MAX_RESULTS_PER_DOMAIN) matchedContacts.add(it) }
                }
                SearchScoringEngine.EntityDomain.FILE -> {
                    (ranked.item.payload as? FileItem)?.let { if (matchedFiles.size < MAX_RESULTS_PER_DOMAIN) matchedFiles.add(it) }
                }
                else -> {}
            }
        }
        val matchedApps: List<AppItem> = if (!includeApps) emptyList() else (precomputedApps ?: computedApps.orEmpty())

        return UnifiedSearchResults(
            query = query,
            mathResult = mathResult,
            parsedIntent = parsedIntent,
            thenIntent = chain?.second,
            shortAction = shortAction,
            dateAnswer = dateAnswer,
            timeAnswer = timeAnswer,
            randomAnswer = randomAnswer,
            phoneAnswer = phoneAnswer,
            systemAction = systemAction,
            apps = matchedApps,
            contacts = matchedContacts,
            files = matchedFiles
        )
    }

    private companion object {
        private const val NAMED_CONTACT_PREFIX_CAP = 512
        private const val FUZZY_CANDIDATE_THRESHOLD = 8
        private const val CONTACT_FILE_FUZZY_MAX_DISTANCE = 1
        private const val MAX_MULTI_WORD_PHONETIC_TOKENS = 5
        private val FILE_GENERIC_FOLDER_TOKENS = setOf(
            "storage", "emulated", "0", "primary", "sdcard", "android",
            "data", "media", "tree", "document", "raw", "external", "internal"
        )
    }
}
