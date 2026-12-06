package com.pixel.intelligentsearch.core.search

import kotlin.math.ln
import kotlin.math.pow

/**
 * Dynamic Multi-Factor Recency & Relevance Scoring Matrix.
 * Computes deterministic, normalized relevance ranks by combining:
 * - Match Precision: Exact, Prefix, Word-Boundary, Acronym, Substring, Phonetic, Fuzzy
 * - Usage Frequency: Sub-linear logarithmic scaling
 * - Recency Decay: Exponential half-life decay function
 * - Learned Picks: what the user opened after typing this text before ([SelectionMemory])
 * - Pin/Favorite Weight: a pinned result that matches at all outranks every unpinned one in its domain; a starred
 *   contact gets a small lift
 * - Domain Weight: Intent priority weighting across entity domains
 */
object SearchScoringEngine {

    enum class EntityDomain(val weight: Float) {
        SYSTEM_TOGGLE(2.0f),
        APPLICATION(1.8f),
        CONTACT(1.3f),
        FILE(1.0f)
    }

    data class ScoringMetadata(
        val launchCount: Int = 0,
        val lastUsedTimestampMs: Long = 0L,
        val isPinned: Boolean = false,
        val domain: EntityDomain = EntityDomain.APPLICATION,
        /** How strongly the user picked this result for the query being scored ([SelectionMemory.learnedWeight]). */
        val learnedWeight: Float = 0f,
        /** A contact starred in the Contacts app. */
        val isFavorite: Boolean = false
    )

    data class ScoreBreakdown(
        val totalScore: Float,
        val matchScore: Float,
        val frequencyScore: Float,
        val recencyScore: Float,
        val pinScore: Float,
        val domainMultiplier: Float,
        val learnedScore: Float = 0f,
        val favoriteScore: Float = 0f
    )

    // Constants for Match Scoring
    private const val SCORE_EXACT_MATCH = 1000.0f
    private const val SCORE_PREFIX_MAX = 600.0f
    private const val SCORE_ACRONYM_MATCH = 500.0f
    private const val SCORE_MULTI_WORD_PREFIX_MAX = 450.0f
    private const val SCORE_SUBSTRING_MAX = 300.0f
    private const val SCORE_PHONETIC_MATCH = 250.0f
    private const val SCORE_FUZZY_BASE = 200.0f
    private const val PENALTY_PER_EDIT_DISTANCE = 90.0f
    /** The shortest partly typed name a slip is allowed in. */
    private const val MIN_PARTIAL_SLIP_LENGTH = 4

    // Frequency & Recency Parameters
    private const val FREQUENCY_WEIGHT = 120.0f
    private const val RECENCY_MAX_BONUS = 350.0f
    /**
     * What one pick for exactly the query adds is LEARNED_WEIGHT * ln 2 (about 280, less than an exact name's lead over
     * a short prefix, so one stray tap reorders little); repeated picks add less each, up to [LEARNED_MAX].
     */
    private const val LEARNED_WEIGHT = 400.0f
    private const val LEARNED_MAX = 900.0f
    private const val FAVORITE_BONUS = 150.0f

    /**
     * More than any unpinned result can reach (an exact match, 1000, plus frequency and recency, about 900, the most
     * learned picks add, 900, and a star, 150), so a pinned result that matches the query at all ranks first in its
     * domain, as Pin to Top promises.
     */
    private const val PIN_BONUS = 4000.0f

    // Half-life durations in milliseconds
    private const val HALF_LIFE_APP_MS = 48.0 * 60 * 60 * 1000 // 48 hours
    private const val HALF_LIFE_CONTACT_MS = 7.0 * 24 * 60 * 60 * 1000 // 7 days
    private const val HALF_LIFE_FILE_MS = 24.0 * 60 * 60 * 1000 // 24 hours
    private const val HALF_LIFE_DEFAULT_MS = 48.0 * 60 * 60 * 1000

    // Package and path segments shared by most subtitles; matching them ranks every app for "goo".
    private val GENERIC_SUBTITLE_TOKENS = setOf(
        "com", "org", "net", "io", "android", "google", "apps", "app", "storage", "emulated"
    )

    /**
     * Query pre-parsed once per keystroke so scoring many candidates avoids repeating
     * trimming, lowercasing, Unicode folding, whitespace splitting, and digit extraction.
     */
    class PreparedQuery internal constructor(
        internal val q: String,
        internal val foldedQuery: String,
        internal val queryWords: List<String>,
        internal val foldedQueryWords: List<String>,
        internal val hasDigit: Boolean,
        internal val foldedHasDigit: Boolean,
        internal val allowedEdits: Int,
        internal val foldedAllowedEdits: Int,
        internal val subtitleQueryTokens: List<String>,
        internal val queryDigits: String,
        private val precomputedMetaphone: DoubleMetaphone.MetaphoneResult?
    ) {
        private var lazyQMetaphone: DoubleMetaphone.MetaphoneResult? = null
        private var lazyFoldedMetaphone: DoubleMetaphone.MetaphoneResult? = null

        internal fun metaphoneFor(isFolded: Boolean): DoubleMetaphone.MetaphoneResult {
            precomputedMetaphone?.let { return it }
            return if (!isFolded || foldedQuery == q) {
                lazyQMetaphone ?: DoubleMetaphone.encode(q).also { lazyQMetaphone = it }
            } else {
                lazyFoldedMetaphone ?: DoubleMetaphone.encode(foldedQuery).also { lazyFoldedMetaphone = it }
            }
        }
    }

    fun prepareQuery(
        query: String,
        precomputedQueryMetaphone: DoubleMetaphone.MetaphoneResult? = null
    ): PreparedQuery {
        val q = query.trim().lowercase()
        if (q.isEmpty()) {
            return PreparedQuery(
                q = "",
                foldedQuery = "",
                queryWords = emptyList(),
                foldedQueryWords = emptyList(),
                hasDigit = false,
                foldedHasDigit = false,
                allowedEdits = 0,
                foldedAllowedEdits = 0,
                subtitleQueryTokens = emptyList(),
                queryDigits = "",
                precomputedMetaphone = precomputedQueryMetaphone
            )
        }
        val foldedQuery = QueryNormalizer.normalize(q)
        val queryWords = splitWhitespace(q)
        val foldedQueryWords = if (foldedQuery == q) queryWords else splitWhitespace(foldedQuery)
        val hasDigit = q.any(Char::isDigit)
        val foldedHasDigit = if (foldedQuery == q) hasDigit else foldedQuery.any(Char::isDigit)
        val allowedEdits = fuzzyEditsFor(q)
        val foldedAllowedEdits = if (foldedQuery == q) allowedEdits else fuzzyEditsFor(foldedQuery)
        val subtitleQueryTokens = if (foldedQuery.isEmpty()) {
            emptyList()
        } else {
            val tokens = ArrayList<String>(foldedQueryWords.size)
            for (i in foldedQueryWords.indices) {
                val token = foldedQueryWords[i]
                if (token.isNotEmpty() && !token.all(Char::isDigit) && token !in GENERIC_SUBTITLE_TOKENS) {
                    tokens.add(token)
                }
            }
            tokens
        }
        val queryDigits = if (hasDigit) extractAsciiDigits(q) else ""
        return PreparedQuery(
            q = q,
            foldedQuery = foldedQuery,
            queryWords = queryWords,
            foldedQueryWords = foldedQueryWords,
            hasDigit = hasDigit,
            foldedHasDigit = foldedHasDigit,
            allowedEdits = allowedEdits,
            foldedAllowedEdits = foldedAllowedEdits,
            subtitleQueryTokens = subtitleQueryTokens,
            queryDigits = queryDigits,
            precomputedMetaphone = precomputedQueryMetaphone
        )
    }

    /**
     * Computes the full relevance score breakdown for an entity candidate given a search query.
     */
    fun evaluateScore(
        query: String,
        targetTitle: String,
        metadata: ScoringMetadata,
        currentTimeMs: Long = System.currentTimeMillis(),
        precomputedQueryMetaphone: DoubleMetaphone.MetaphoneResult? = null,
        precomputedTargetMetaphone: DoubleMetaphone.MetaphoneResult? = null,
        targetSubtitle: String? = null
    ): ScoreBreakdown = evaluateScore(
        preparedQuery = prepareQuery(query, precomputedQueryMetaphone),
        targetTitle = targetTitle,
        metadata = metadata,
        currentTimeMs = currentTimeMs,
        precomputedTargetMetaphone = precomputedTargetMetaphone,
        targetSubtitle = targetSubtitle
    )

    /**
     * Computes the full relevance score breakdown using a query prepared via [prepareQuery].
     */
    fun evaluateScore(
        preparedQuery: PreparedQuery,
        targetTitle: String,
        metadata: ScoringMetadata,
        currentTimeMs: Long = System.currentTimeMillis(),
        precomputedTargetMetaphone: DoubleMetaphone.MetaphoneResult? = null,
        targetSubtitle: String? = null
    ): ScoreBreakdown {
        val q = preparedQuery.q
        val rawTitle = targetTitle.trim()
        val title = rawTitle.lowercase()

        if (q.isEmpty() || (title.isEmpty() && targetSubtitle.isNullOrBlank())) {
            return ScoreBreakdown(0f, 0f, 0f, 0f, 0f, metadata.domain.weight)
        }

        // 1. Text & Structural Match Scoring. Accent/punctuation-folded forms are scored too, so "cafe"
        // ranks "Café" as an exact match rather than relying on the weaker phonetic fallback.
        val foldedQuery = preparedQuery.foldedQuery
        val titleMatchScore = if (title.isNotEmpty()) {
            val rawMatchScore = computeMatchScore(
                query = q,
                queryWords = preparedQuery.queryWords,
                queryHasDigit = preparedQuery.hasDigit,
                allowedEdits = preparedQuery.allowedEdits,
                title = title,
                rawTitle = rawTitle,
                preparedQuery = preparedQuery,
                isFolded = false,
                precomputedTargetMetaphone = precomputedTargetMetaphone
            )
            if (rawMatchScore < SCORE_EXACT_MATCH && foldedQuery.isNotEmpty()) {
                val foldedTitle = QueryNormalizer.normalize(title)
                if (foldedTitle.isNotEmpty() && (foldedQuery != q || foldedTitle != title)) {
                    maxOf(
                        rawMatchScore,
                        computeMatchScore(
                            query = foldedQuery,
                            queryWords = preparedQuery.foldedQueryWords,
                            queryHasDigit = preparedQuery.foldedHasDigit,
                            allowedEdits = preparedQuery.foldedAllowedEdits,
                            title = foldedTitle,
                            rawTitle = rawTitle,
                            preparedQuery = preparedQuery,
                            isFolded = true,
                            precomputedTargetMetaphone = precomputedTargetMetaphone
                        )
                    )
                } else {
                    rawMatchScore
                }
            } else {
                rawMatchScore
            }
        } else {
            0.0f
        }

        val subtitleMatchScore = if (
            !targetSubtitle.isNullOrBlank() &&
            titleMatchScore < SCORE_EXACT_MATCH * 0.85f &&
            (preparedQuery.queryDigits.length >= 3 || titleMatchScore < SCORE_PREFIX_MAX * 0.85f)
        ) {
            computeSubtitleMatchScore(preparedQuery, targetSubtitle, titleMatchScore)
        } else {
            0.0f
        }

        val matchScore = maxOf(titleMatchScore, subtitleMatchScore)
        if (matchScore <= 0.0f) {
            return ScoreBreakdown(0f, 0f, 0f, 0f, 0f, metadata.domain.weight)
        }

        // 2. Frequency Scoring (Logarithmic compression)
        val frequencyScore = if (metadata.launchCount > 0) {
            (FREQUENCY_WEIGHT * ln(1.0 + metadata.launchCount.toDouble())).toFloat()
        } else {
            0.0f
        }

        // 3. Recency Scoring (Exponential Half-Life Decay)
        val recencyScore = computeRecencyScore(metadata.lastUsedTimestampMs, currentTimeMs, metadata.domain)

        // 4. Learned picks: sub-linear, so a habit counts and a long one doesn't grow without end.
        val learnedScore = if (metadata.learnedWeight > 0f) {
            (LEARNED_WEIGHT * ln(1.0 + metadata.learnedWeight.toDouble())).toFloat().coerceAtMost(LEARNED_MAX)
        } else {
            0.0f
        }
        val favoriteScore = if (metadata.isFavorite) FAVORITE_BONUS else 0.0f

        // 5. Pin Bonus
        val pinScore = if (metadata.isPinned) PIN_BONUS else 0.0f

        // 6. Domain-Weighted Total
        val rawSum = matchScore + frequencyScore + recencyScore + learnedScore + favoriteScore + pinScore
        val effectiveMultiplier = metadata.domain.weight
        val totalScore = rawSum * effectiveMultiplier

        return ScoreBreakdown(
            totalScore = totalScore,
            matchScore = matchScore,
            frequencyScore = frequencyScore,
            recencyScore = recencyScore,
            pinScore = pinScore,
            domainMultiplier = effectiveMultiplier,
            learnedScore = learnedScore,
            favoriteScore = favoriteScore
        )
    }

    /**
     * Scores the secondary line: an app's package name, a contact's number or a file's path. Only
     * digit runs and whole-token or token-prefix matches count. The phonetic and edit-distance tiers used for titles would read "cam" as "com" and rank every
     * installed app, so they are not applied here.
     */
    private fun computeSubtitleMatchScore(
        preparedQuery: PreparedQuery,
        targetSubtitle: String,
        titleMatchScore: Float
    ): Float {
        val sub = targetSubtitle.trim().lowercase()
        if (sub.isEmpty()) return 0.0f

        var score = 0.0f
        val queryTokens = preparedQuery.subtitleQueryTokens
        if (titleMatchScore < SCORE_PREFIX_MAX * 0.85f && queryTokens.isNotEmpty()) {
            val normalizedSub = QueryNormalizer.normalize(sub)
            val subWords = splitWhitespace(normalizedSub)
            var allExact = true
            var allMatched = true
            for (qIdx in queryTokens.indices) {
                val token = queryTokens[qIdx]
                var exactFound = false
                var prefixFound = false
                for (sIdx in subWords.indices) {
                    val sToken = subWords[sIdx]
                    if (sToken in GENERIC_SUBTITLE_TOKENS) continue
                    if (sToken == token) {
                        exactFound = true
                        break
                    }
                    if (!prefixFound && token.length >= 3 && sToken.startsWith(token)) {
                        prefixFound = true
                    }
                }
                if (!exactFound) {
                    if (prefixFound) {
                        allExact = false
                    } else {
                        allMatched = false
                        break
                    }
                }
            }
            if (allMatched) {
                score = if (allExact) SCORE_PREFIX_MAX * 0.85f else SCORE_SUBSTRING_MAX * 0.85f
            }
        }

        // Both in ASCII, so a number typed in Arabic-Indic or Persian digits matches the one saved.
        val queryDigits = preparedQuery.queryDigits
        if (queryDigits.length >= 3) {
            val subDigits = extractAsciiDigits(sub)
            if (subDigits.isNotEmpty()) {
                val digitScore = when {
                    subDigits == queryDigits -> SCORE_EXACT_MATCH * 0.85f
                    // The query adds a country or trunk code the saved number leaves out: "+1 415 555 2671"
                    // for "(415) 555-2671".
                    subDigits.length >= 7 && queryDigits.endsWith(subDigits) -> SCORE_EXACT_MATCH * 0.85f
                    subDigits.startsWith(queryDigits) -> SCORE_PREFIX_MAX * 0.85f
                    // The same national number behind different prefixes: "+44 7700 900123" for "07700 900123".
                    subDigits.length >= 10 && queryDigits.length >= 10 &&
                        subDigits.regionMatches(subDigits.length - 10, queryDigits, queryDigits.length - 10, 10) ->
                        SCORE_PREFIX_MAX * 0.85f
                    subDigits.contains(queryDigits) -> SCORE_SUBSTRING_MAX * 0.75f
                    else -> 0.0f
                }
                score = maxOf(score, digitScore)
            }
        }

        return score
    }

    private fun computeMatchScore(
        query: String,
        queryWords: List<String>,
        queryHasDigit: Boolean,
        allowedEdits: Int,
        title: String,
        rawTitle: String,
        preparedQuery: PreparedQuery,
        isFolded: Boolean,
        precomputedTargetMetaphone: DoubleMetaphone.MetaphoneResult?
    ): Float {
        // A. Exact Match
        if (title == query) {
            return SCORE_EXACT_MATCH
        }

        val lengthRatio = (query.length.toFloat() / title.length.toFloat()).coerceIn(0.05f, 1.0f)

        // B1. Leading Prefix Match (checked before splitting words)
        if (title.startsWith(query)) {
            return SCORE_PREFIX_MAX * lengthRatio + 150.0f // Pure leading prefix bonus
        }

        // B2. Word-Boundary Prefix Match (e.g. "note" in "Keep Notes")
        val words = splitWhitespace(title)
        if (words.size > 1) {
            for (i in 1 until words.size) {
                if (words[i].startsWith(query)) {
                    return SCORE_PREFIX_MAX * lengthRatio
                }
            }
        }

        // C. Acronym / Initials Match (e.g. "wa" -> "WhatsApp", "yt" -> "YouTube", "gpm" -> "Google Play Music")
        if (matchesAcronym(query, rawTitle)) {
            return SCORE_ACRONYM_MATCH
        }

        // C2. Multi-word Token-Prefix Match (e.g. "goo chr" -> "Google Chrome", "jo sm" / "smith john" -> "John Smith")
        if (queryWords.size > 1 && words.size >= queryWords.size && matchesMultiWordPrefix(queryWords, words)) {
            return SCORE_MULTI_WORD_PREFIX_MAX * lengthRatio
        }

        // D. Substring Match
        if (title.contains(query)) {
            return SCORE_SUBSTRING_MAX * lengthRatio
        }

        // E. Phonetic Match via Double Metaphone. Sounds are read from letters only, so a query with a number in it
        // would be matched on its words alone: "call 5551234567" sounds like "Kyle", "$50 to eur" like "Dr.".
        // Several words are matched word by word: a code keeps only the first four sounds, so a whole sentence's code
        // is no more than its first word or two ("remind me" codes as "Raymond").
        if (queryWords.size > 1) {
            if (!queryHasDigit && eachWordSoundsLike(queryWords, words)) {
                return SCORE_PHONETIC_MATCH
            }
        } else if (!queryHasDigit) {
            val queryMetaphone = preparedQuery.metaphoneFor(isFolded)
            val titleMetaphone = precomputedTargetMetaphone ?: DoubleMetaphone.encode(title)
            if (queryMetaphone.matches(titleMetaphone) && startsWithSameSound(query, title)) {
                return SCORE_PHONETIC_MATCH
            }

            // Check phonetic match across individual words (e.g. contact first/last name)
            if (words.size > 1) {
                for (i in words.indices) {
                    val w = words[i]
                    val wordMetaphone = DoubleMetaphone.encode(w)
                    if (queryMetaphone.matches(wordMetaphone) && startsWithSameSound(query, w)) {
                        return SCORE_PHONETIC_MATCH * 0.9f
                    }
                }
            }
        }

        // F. Typo-tolerant edit distance, with more slips allowed as the query grows (none under 3 letters,
        // where a guess would match almost anything, and none in a number). Swapped letters count as one slip.
        if (allowedEdits > 0) {
            val editDistance = LevenshteinDistance.computeDistanceLowercase(query, title, maxDistance = allowedEdits)
            if (editDistance <= allowedEdits && isPlausibleSlip(query, title, editDistance)) {
                return (SCORE_FUZZY_BASE - (editDistance * PENALTY_PER_EDIT_DISTANCE)).coerceAtLeast(10.0f)
            }
            if (words.size > 1) {
                for (i in words.indices) {
                    val w = words[i]
                    val tokenDist = LevenshteinDistance.computeDistanceLowercase(query, w, maxDistance = allowedEdits)
                    if (tokenDist <= allowedEdits && isPlausibleSlip(query, w, tokenDist)) {
                        return (SCORE_FUZZY_BASE - (tokenDist * PENALTY_PER_EDIT_DISTANCE) - 30.0f).coerceAtLeast(10.0f)
                    }
                }
            }
            // G. A partly typed name with a slip ("yuotu", "gogle ma"): close to the start of the title or a word.
            // Three letters with a slip are two right, which starts too many names to mean any one of them.
            if (query.length < MIN_PARTIAL_SLIP_LENGTH) return 0.0f
            var prefixDist = Int.MAX_VALUE
            val titlePrefixDist = LevenshteinDistance.prefixDistanceLowercase(query, title, maxDistance = allowedEdits)
            if (titlePrefixDist <= allowedEdits && isPlausibleSlip(query, title, titlePrefixDist)) {
                prefixDist = titlePrefixDist
            }
            if (words.size > 1 && prefixDist > 0) {
                for (i in words.indices) {
                    val w = words[i]
                    val d = LevenshteinDistance.prefixDistanceLowercase(query, w, maxDistance = allowedEdits)
                    if (d < prefixDist && d <= allowedEdits && isPlausibleSlip(query, w, d)) {
                        prefixDist = d
                        if (prefixDist == 0) break
                    }
                }
            }
            if (prefixDist <= allowedEdits) {
                return (SCORE_FUZZY_BASE - (prefixDist * PENALTY_PER_EDIT_DISTANCE) - 40.0f).coerceAtLeast(10.0f)
            }
        }

        return 0.0f
    }

    private fun splitWhitespace(text: String): List<String> {
        val len = text.length
        if (len == 0) return emptyList()
        var firstWs = -1
        for (i in 0 until len) {
            if (text[i].isWhitespace()) {
                firstWs = i
                break
            }
        }
        if (firstWs < 0) return listOf(text)
        val result = ArrayList<String>(4)
        if (firstWs > 0) {
            result.add(text.substring(0, firstWs))
        }
        var i = firstWs
        while (i < len) {
            while (i < len && text[i].isWhitespace()) i++
            val start = i
            while (i < len && !text[i].isWhitespace()) i++
            if (i > start) {
                result.add(text.substring(start, i))
            }
        }
        return result
    }

    private fun extractAsciiDigits(text: String): String {
        var sb: StringBuilder? = null
        for (i in 0 until text.length) {
            val c = text[i]
            if (c.isDigit()) {
                if (sb == null) sb = StringBuilder(16)
                val digit = Character.digit(c, 10)
                sb.append(if (digit in 0..9) '0' + digit else c)
            }
        }
        return sb?.toString() ?: ""
    }

    /**
     * One slip can land anywhere, but two that also change the first sound make another word: "butter" isn't a
     * mistyped "Potter".
     */
    private fun isPlausibleSlip(query: String, target: String, edits: Int): Boolean =
        edits < 2 || startsWithSameSound(query, target)

    /**
     * Whether each of [queryWords] sounds like a word of [titleWords] of its own, or starts it (the word still being
     * typed), with at least one heard by sound: "jon smyth" and "jon sm" are John Smith, while "remind me" is not
     * Serena Raymond. Words that only start the title's words are left to the other matches.
     */
    private fun eachWordSoundsLike(queryWords: List<String>, titleWords: List<String>): Boolean {
        if (queryWords.size > titleWords.size) return false
        val unused = titleWords.toMutableList()
        var heard = false
        for (word in queryWords) {
            val started = unused.firstOrNull { it.startsWith(word) }
            val match = started ?: unused.firstOrNull {
                DoubleMetaphone.encode(word).matches(DoubleMetaphone.encode(it)) && startsWithSameSound(word, it)
            } ?: return false
            if (started == null) heard = true
            unused.remove(match)
        }
        return heard
    }

    /**
     * Whether two words that sound alike also begin alike. Double Metaphone drops every vowel and reads B as P, so
     * alone it hears "battery" as "Potter" and "water" as "Father". "Kathy" and "Cathy", or "Fil" and "Phil", still agree.
     */
    private fun startsWithSameSound(first: String, second: String): Boolean {
        val firstMask = firstSoundsMaskOf(first)
        val secondMask = firstSoundsMaskOf(second)
        if (firstMask == 0 || secondMask == 0) return true
        return if (firstMask > 0 && secondMask > 0) (firstMask and secondMask) != 0 else firstMask == secondMask
    }

    private fun soundBit(ch: Char): Int = 1 shl (ch - 'a')

    /**
     * The sounds [word] can begin with, past any leading punctuation and silent letter, encoded as a 26-bit
     * bitmask for ASCII `'a'..'z'`, `0` when empty, or `-(ch.code + 1)` for any other letter/digit.
     */
    private fun firstSoundsMaskOf(word: String): Int {
        var start = -1
        for (i in 0 until word.length) {
            if (word[i].isLetterOrDigit()) {
                start = i
                break
            }
        }
        if (start < 0) return 0
        val first = word[start].lowercaseChar()
        val next = if (start + 1 < word.length) word[start + 1].lowercaseChar() else '\u0000'
        val softens = next == 'e' || next == 'i' || next == 'y'
        return when {
            first == 'a' || first == 'e' || first == 'i' || first == 'o' || first == 'u' || first == 'y' -> soundBit('a')
            (first == 'k' || first == 'g' || first == 'p') && next == 'n' -> soundBit('n')
            first == 'w' && next == 'r' -> soundBit('r')
            first == 'p' && next == 's' -> soundBit('s')
            first == 'p' && next == 'h' -> soundBit('f')
            first == 'c' -> if (softens) soundBit('k') or soundBit('s') else soundBit('k')
            first == 'g' -> if (softens) soundBit('g') or soundBit('j') else soundBit('g')
            first == 'q' -> soundBit('k')
            first == 'x' || first == 'z' -> soundBit('s')
            first in 'a'..'z' -> soundBit(first)
            else -> -(first.code + 1)
        }
    }

    /**
     * How many typing slips a query of [length] letters may contain and still match: none under 3 letters,
     * one up to 5, two from 6. Shared by the scoring and the fuzzy index lookup.
     */
    fun fuzzyEditsFor(length: Int): Int = when {
        length < 3 -> 0
        length <= 5 -> 1
        else -> 2
    }

    /**
     * How many slips [query] may contain: as [fuzzyEditsFor] its length, but none in a number, where one wrong
     * digit is another number ("210" is not "2048"). A name with a digit in it ("calcul8") still gets its slips.
     */
    fun fuzzyEditsFor(query: String): Int =
        if (query.any(Char::isDigit) && query.none(Char::isLetter)) 0 else fuzzyEditsFor(query.length)

    /**
     * Whether each token in [queryWords] prefixes a distinct word in [titleWords] (e.g. "goo chr" -> "google chrome",
     * "jo sm" / "smith john" -> "john smith"). Longest prefixes are matched first so a shorter prefix cannot steal
     * the only title word a longer prefix matches.
     */
    private fun matchesMultiWordPrefix(queryWords: List<String>, titleWords: List<String>): Boolean {
        if (queryWords.size > titleWords.size) return false
        val used = BooleanArray(titleWords.size)
        val sortedQuery = queryWords.sortedByDescending { it.length }
        for (qWord in sortedQuery) {
            var matched = false
            for (i in titleWords.indices) {
                if (!used[i] && titleWords[i].startsWith(qWord)) {
                    used[i] = true
                    matched = true
                    break
                }
            }
            if (!matched) return false
        }
        return true
    }

    private fun matchesAcronym(query: String, rawTitle: String): Boolean {
        if (query.length < 2 || rawTitle.isEmpty()) return false

        // Extract both word-only initials ("ym" for "YouTube Music") and CamelCase+word initials ("ytm").
        val camelInitials = StringBuilder()
        val wordInitials = StringBuilder()
        for (i in rawTitle.indices) {
            val c = rawTitle[i]
            if (i == 0 && c.isLetterOrDigit()) {
                camelInitials.append(c)
                wordInitials.append(c)
            } else if (c.isLetterOrDigit()) {
                val prev = rawTitle[i - 1]
                val isAfterDelimiter = !prev.isLetterOrDigit()
                val isCamelCaseTransition = prev.isLowerCase() && c.isUpperCase()
                if (isAfterDelimiter) {
                    wordInitials.append(c)
                    camelInitials.append(c)
                } else if (isCamelCaseTransition) {
                    camelInitials.append(c)
                }
            }
        }

        val camelStr = camelInitials.toString()
        if (camelStr.length >= query.length && camelStr.startsWith(query, ignoreCase = true)) {
            return true
        }
        val wordStr = wordInitials.toString()
        return wordStr.length >= query.length && wordStr.startsWith(query, ignoreCase = true)
    }

    private fun computeRecencyScore(lastUsedMs: Long, currentTimeMs: Long, domain: EntityDomain): Float {
        if (lastUsedMs <= 0L || lastUsedMs > currentTimeMs) return 0.0f

        val elapsedMs = (currentTimeMs - lastUsedMs).toDouble()
        val halfLifeMs = when (domain) {
            EntityDomain.APPLICATION -> HALF_LIFE_APP_MS
            EntityDomain.CONTACT -> HALF_LIFE_CONTACT_MS
            EntityDomain.FILE -> HALF_LIFE_FILE_MS
            else -> HALF_LIFE_DEFAULT_MS
        }

        // Half-life decay: R = R_max * 2^(-delta_t / tau)
        val decayFactor = 2.0.pow(-elapsedMs / halfLifeMs)
        return (RECENCY_MAX_BONUS * decayFactor).toFloat().coerceIn(0.0f, RECENCY_MAX_BONUS)
    }
}
