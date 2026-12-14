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
    ) {
        companion object {
            val ZERO = ScoreBreakdown(0f, 0f, 0f, 0f, 0f, 0f)
        }
    }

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
    /** Subtitle-only matches (e.g. a folder prefix) receive scaled recency so recent folder hits don't bury title matches. */
    internal const val SUBTITLE_ONLY_RECENCY_SCALE = 0.25f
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
    internal val GENERIC_SUBTITLE_TOKENS = setOf(
        "com", "org", "net", "io", "android", "google", "apps", "app", "storage", "emulated"
    )

    /**
     * Query pre-parsed once per keystroke so scoring many candidates avoids repeating
     * trimming, lowercasing, Unicode folding, whitespace splitting, per-word metaphones, and digit extraction.
     */
    class PreparedQuery internal constructor(
        internal val q: String,
        internal val foldedQuery: String,
        internal val queryWords: List<String>,
        internal val foldedQueryWords: List<String>,
        internal val sortedQueryWords: List<String>,
        internal val sortedFoldedQueryWords: List<String>,
        internal val queryWordMetaphones: List<DoubleMetaphone.MetaphoneResult>,
        internal val foldedQueryWordMetaphones: List<DoubleMetaphone.MetaphoneResult>,
        internal val hasDigit: Boolean,
        internal val foldedHasDigit: Boolean,
        internal val allowedEdits: Int,
        internal val foldedAllowedEdits: Int,
        internal val firstSoundMask: Int,
        internal val foldedFirstSoundMask: Int,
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
        val q = query.trim().lowercase(java.util.Locale.ROOT)
        if (q.isEmpty()) {
            return PreparedQuery(
                q = "",
                foldedQuery = "",
                queryWords = emptyList(),
                foldedQueryWords = emptyList(),
                sortedQueryWords = emptyList(),
                sortedFoldedQueryWords = emptyList(),
                queryWordMetaphones = emptyList(),
                foldedQueryWordMetaphones = emptyList(),
                hasDigit = false,
                foldedHasDigit = false,
                allowedEdits = 0,
                foldedAllowedEdits = 0,
                firstSoundMask = 0,
                foldedFirstSoundMask = 0,
                subtitleQueryTokens = emptyList(),
                queryDigits = "",
                precomputedMetaphone = precomputedQueryMetaphone
            )
        }
        val foldedQuery = QueryNormalizer.normalize(q)
        val sameAsFolded = foldedQuery == q
        val queryWords = splitWhitespace(q)
        val foldedQueryWords = if (sameAsFolded) queryWords else splitWhitespace(foldedQuery)
        val sortedQueryWords = if (queryWords.size > 1) queryWords.sortedByDescending { it.length } else queryWords
        val sortedFoldedQueryWords = when {
            foldedQueryWords === queryWords -> sortedQueryWords
            foldedQueryWords.size > 1 -> foldedQueryWords.sortedByDescending { it.length }
            else -> foldedQueryWords
        }
        val hasDigit = q.any(Char::isDigit)
        val foldedHasDigit = if (sameAsFolded) hasDigit else foldedQuery.any(Char::isDigit)
        val queryWordMetaphones = if (queryWords.size > 1 && !hasDigit) {
            List(queryWords.size) { DoubleMetaphone.encode(queryWords[it]) }
        } else {
            emptyList()
        }
        val foldedQueryWordMetaphones = when {
            foldedQueryWords === queryWords -> queryWordMetaphones
            foldedQueryWords.size > 1 && !foldedHasDigit ->
                List(foldedQueryWords.size) { DoubleMetaphone.encode(foldedQueryWords[it]) }
            else -> emptyList()
        }
        val allowedEdits = fuzzyEditsFor(q)
        val foldedAllowedEdits = if (sameAsFolded) allowedEdits else fuzzyEditsFor(foldedQuery)
        val firstSoundMask = firstSoundsMaskOf(q)
        val foldedFirstSoundMask = if (sameAsFolded) firstSoundMask else firstSoundsMaskOf(foldedQuery)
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
            sortedQueryWords = sortedQueryWords,
            sortedFoldedQueryWords = sortedFoldedQueryWords,
            queryWordMetaphones = queryWordMetaphones,
            foldedQueryWordMetaphones = foldedQueryWordMetaphones,
            hasDigit = hasDigit,
            foldedHasDigit = foldedHasDigit,
            allowedEdits = allowedEdits,
            foldedAllowedEdits = foldedAllowedEdits,
            firstSoundMask = firstSoundMask,
            foldedFirstSoundMask = foldedFirstSoundMask,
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
        val title = rawTitle.lowercase(java.util.Locale.ROOT)

        if (q.isEmpty() || (title.isEmpty() && targetSubtitle.isNullOrBlank())) {
            return ScoreBreakdown.ZERO
        }

        // 1. Text & Structural Match Scoring. Accent/punctuation-folded forms are scored too, so "cafe"
        // ranks "Café" as an exact match rather than relying on the weaker phonetic fallback.
        val foldedQuery = preparedQuery.foldedQuery
        val titleMatchScore = if (title.isNotEmpty()) {
            val rawMatchScore = computeMatchScore(
                query = q,
                queryWords = preparedQuery.queryWords,
                sortedQueryWords = preparedQuery.sortedQueryWords,
                queryWordMetaphones = preparedQuery.queryWordMetaphones,
                queryHasDigit = preparedQuery.hasDigit,
                queryFirstSoundMask = preparedQuery.firstSoundMask,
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
                            sortedQueryWords = preparedQuery.sortedFoldedQueryWords,
                            queryWordMetaphones = preparedQuery.foldedQueryWordMetaphones,
                            queryHasDigit = preparedQuery.foldedHasDigit,
                            queryFirstSoundMask = preparedQuery.foldedFirstSoundMask,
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
            return ScoreBreakdown.ZERO
        }

        return finalizeScore(
            matchScore = matchScore,
            launchCount = metadata.launchCount,
            lastUsedTimestampMs = metadata.lastUsedTimestampMs,
            isPinned = metadata.isPinned,
            domain = metadata.domain,
            learnedWeight = metadata.learnedWeight,
            isFavorite = metadata.isFavorite,
            currentTimeMs = currentTimeMs,
            recencyScale = if (titleMatchScore == 0.0f) SUBTITLE_ONLY_RECENCY_SCALE else 1.0f
        )
    }

    /**
     * Computes only the text/subtitle match score for a precomputed [UnifiedSearchCoordinator.SearchItem].
     * Returns a positive score when the title matched, a negative score (`-subtitleScore`) when only the
     * subtitle matched, or `0f` on miss. Callers can short-circuit metadata/memory lookups without allocations.
     */
    internal fun computeItemMatchScore(
        preparedQuery: PreparedQuery,
        item: UnifiedSearchCoordinator.SearchItem
    ): Float {
        val q = preparedQuery.q
        val title = item.lowerTitle
        if (q.isEmpty() || (title.isEmpty() && !item.hasSearchableSubtitle)) {
            return 0.0f
        }

        val foldedQuery = preparedQuery.foldedQuery
        val titleMatchScore = if (title.isNotEmpty()) {
            val rawMatchScore = computeItemFormMatchScore(preparedQuery, item, isFolded = false)
            if (rawMatchScore < SCORE_EXACT_MATCH && foldedQuery.isNotEmpty()) {
                val foldedTitle = item.foldedTitle
                if (foldedTitle.isNotEmpty() && (foldedQuery != q || foldedTitle != title)) {
                    maxOf(rawMatchScore, computeItemFormMatchScore(preparedQuery, item, isFolded = true))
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
            item.hasSearchableSubtitle &&
            titleMatchScore < SCORE_EXACT_MATCH * 0.85f &&
            (preparedQuery.queryDigits.length >= 3 || titleMatchScore < SCORE_PREFIX_MAX * 0.85f)
        ) {
            computeItemSubtitleMatchScore(preparedQuery, item, titleMatchScore)
        } else {
            0.0f
        }

        val best = maxOf(titleMatchScore, subtitleMatchScore)
        if (best <= 0.0f) return 0.0f
        return if (titleMatchScore == 0.0f) -best else best
    }

    /**
     * Combines a positive [matchScore] with usage, recency, learned picks, star, pin, and domain weight
     * without requiring a temporary [ScoringMetadata] copy.
     */
    internal fun finalizeScore(
        matchScore: Float,
        launchCount: Int,
        lastUsedTimestampMs: Long,
        isPinned: Boolean,
        domain: EntityDomain,
        learnedWeight: Float,
        isFavorite: Boolean,
        currentTimeMs: Long,
        recencyScale: Float = 1.0f
    ): ScoreBreakdown {
        if (matchScore <= 0.0f) return ScoreBreakdown.ZERO

        // 2. Frequency Scoring (Logarithmic compression)
        val frequencyScore = if (launchCount > 0) {
            (FREQUENCY_WEIGHT * ln(1.0 + launchCount.toDouble())).toFloat()
        } else {
            0.0f
        }

        // 3. Recency Scoring (Exponential Half-Life Decay)
        val recencyScore = computeRecencyScore(lastUsedTimestampMs, currentTimeMs, domain) * recencyScale

        // 4. Learned picks: sub-linear, so a habit counts and a long one doesn't grow without end.
        val learnedScore = if (learnedWeight > 0f) {
            (LEARNED_WEIGHT * ln(1.0 + learnedWeight.toDouble())).toFloat().coerceAtMost(LEARNED_MAX)
        } else {
            0.0f
        }
        val favoriteScore = if (isFavorite) FAVORITE_BONUS else 0.0f

        // 5. Pin Bonus
        val pinScore = if (isPinned) PIN_BONUS else 0.0f

        // 6. Domain-Weighted Total
        val rawSum = matchScore + frequencyScore + recencyScore + learnedScore + favoriteScore + pinScore
        val effectiveMultiplier = domain.weight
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
     * Zero-allocation scalar equivalent of [finalizeScore] for hot-path candidate ranking loops.
     */
    internal fun finalizeTotalScore(
        matchScore: Float,
        launchCount: Int,
        lastUsedTimestampMs: Long,
        isPinned: Boolean,
        domain: EntityDomain,
        learnedWeight: Float,
        isFavorite: Boolean,
        currentTimeMs: Long,
        recencyScale: Float = 1.0f
    ): Float {
        if (matchScore <= 0.0f) return 0.0f
        val frequencyScore = if (launchCount > 0) {
            (FREQUENCY_WEIGHT * ln(1.0 + launchCount.toDouble())).toFloat()
        } else {
            0.0f
        }
        val recencyScore = computeRecencyScore(lastUsedTimestampMs, currentTimeMs, domain) * recencyScale
        val learnedScore = if (learnedWeight > 0f) {
            (LEARNED_WEIGHT * ln(1.0 + learnedWeight.toDouble())).toFloat().coerceAtMost(LEARNED_MAX)
        } else {
            0.0f
        }
        val favoriteScore = if (isFavorite) FAVORITE_BONUS else 0.0f
        val pinScore = if (isPinned) PIN_BONUS else 0.0f
        return (matchScore + frequencyScore + recencyScore + learnedScore + favoriteScore + pinScore) * domain.weight
    }

    /**
     * Fast, zero-allocation necessary condition for [computeItemMatchScore] to return > 0.
     * Used to reject unrelated frequent-memory candidates before running Levenshtein, phonetic,
     * and subtitle scoring. Provably never rejects any candidate that would score > 0.
     */
    internal fun mightMatch(
        preparedQuery: PreparedQuery,
        item: UnifiedSearchCoordinator.SearchItem
    ): Boolean {
        val q = preparedQuery.q
        if (q.isEmpty()) return false

        if (preparedQuery.queryDigits.length >= 3 &&
            (item.subtitleDigits.isNotEmpty() || item.extraSubtitleDigits.isNotEmpty())
        ) {
            return true
        }

        val lowerTitle = item.lowerTitle
        if (lowerTitle.isNotEmpty()) {
            if (mightMatchForm(
                    query = q,
                    queryWords = preparedQuery.queryWords,
                    queryHasDigit = preparedQuery.hasDigit,
                    queryFirstSoundMask = preparedQuery.firstSoundMask,
                    allowedEdits = preparedQuery.allowedEdits,
                    title = lowerTitle,
                    words = item.titleWords,
                    titleFirstSoundMask = item.titleFirstSoundMask,
                    camelInitials = item.camelInitials,
                    wordInitials = item.wordInitials
                )
            ) {
                return true
            }
            val foldedQuery = preparedQuery.foldedQuery
            val foldedTitle = item.foldedTitle
            if (foldedQuery.isNotEmpty() && foldedTitle.isNotEmpty() && (foldedQuery != q || foldedTitle != lowerTitle)) {
                if (mightMatchForm(
                        query = foldedQuery,
                        queryWords = preparedQuery.foldedQueryWords,
                        queryHasDigit = preparedQuery.foldedHasDigit,
                        queryFirstSoundMask = preparedQuery.foldedFirstSoundMask,
                        allowedEdits = preparedQuery.foldedAllowedEdits,
                        title = foldedTitle,
                        words = item.foldedTitleWords,
                        titleFirstSoundMask = item.foldedTitleFirstSoundMask,
                        camelInitials = item.camelInitials,
                        wordInitials = item.wordInitials
                    )
                ) {
                    return true
                }
            }
        }

        val subQueryTokens = preparedQuery.subtitleQueryTokens
        if (subQueryTokens.isNotEmpty() && item.hasSearchableSubtitle) {
            if (anyTokenMatchesSubtitle(subQueryTokens, item.subtitleTokens) ||
                anyTokenMatchesSubtitle(subQueryTokens, item.extraSubtitleTokens)
            ) {
                return true
            }
        }

        return false
    }

    private fun mightMatchForm(
        query: String,
        queryWords: List<String>,
        queryHasDigit: Boolean,
        queryFirstSoundMask: Int,
        allowedEdits: Int,
        title: String,
        words: List<String>,
        titleFirstSoundMask: Int,
        camelInitials: String,
        wordInitials: String
    ): Boolean {
        if (title.contains(query)) return true
        if (matchesPrecomputedAcronym(query, camelInitials, wordInitials)) return true

        if (queryWords.size > 1 && words.size >= queryWords.size) {
            val q0 = queryWords[0]
            val q0Mask = if (!queryHasDigit) firstSoundsMaskOf(q0) else 0
            for (i in 0 until words.size) {
                val w = words[i]
                if (w.startsWith(q0)) return true
                if (!queryHasDigit && startsWithSameSoundMask(q0Mask, firstSoundsMaskOf(w))) return true
            }
        }

        if ((queryWords.size == 1 && !queryHasDigit) || allowedEdits >= 2) {
            if (startsWithSameSoundMask(queryFirstSoundMask, titleFirstSoundMask)) return true
            if (words.size > 1) {
                for (i in 0 until words.size) {
                    if (startsWithSameSoundMask(queryFirstSoundMask, firstSoundsMaskOf(words[i]))) return true
                }
            }
        }

        if (allowedEdits > 0 && query.length >= 2) {
            val q0 = query[0]
            val q1 = query[1]
            if (startsNear(title, q0, q1)) return true
            if (words.size > 1) {
                for (i in 0 until words.size) {
                    if (startsNear(words[i], q0, q1)) return true
                }
            }
        }

        return false
    }

    private fun startsNear(word: String, q0: Char, q1: Char): Boolean {
        if (word.isEmpty()) return false
        val w0 = word[0]
        if (w0 == q0 || w0 == q1) return true
        if (word.length > 1) {
            val w1 = word[1]
            if (w1 == q0 || w1 == q1) return true
        }
        return false
    }

    private fun anyTokenMatchesSubtitle(queryTokens: List<String>, subTokens: List<String>): Boolean {
        if (subTokens.isEmpty()) return false
        for (qIdx in 0 until queryTokens.size) {
            val qToken = queryTokens[qIdx]
            val allowPrefix = qToken.length >= 3
            for (i in 0 until subTokens.size) {
                val sToken = subTokens[i]
                if (sToken == qToken || (allowPrefix && sToken.startsWith(qToken))) {
                    return true
                }
            }
        }
        return false
    }

    private fun scoreSubtitleTokenList(
        queryTokens: List<String>,
        subWords: List<String>,
        titleWords: List<String>
    ): Float {
        if (subWords.isEmpty()) return 0.0f
        var allExact = true
        var allMatched = true
        var anySubtitleHit = false
        for (qIdx in 0 until queryTokens.size) {
            val token = queryTokens[qIdx]
            var exactFound = false
            var prefixFound = false
            for (sIdx in 0 until subWords.size) {
                val sToken = subWords[sIdx]
                if (sToken == token) {
                    exactFound = true
                    anySubtitleHit = true
                    break
                }
                if (!prefixFound && token.length >= 3 && sToken.startsWith(token)) {
                    prefixFound = true
                    anySubtitleHit = true
                }
            }
            if (!exactFound && titleWords.isNotEmpty()) {
                for (tIdx in 0 until titleWords.size) {
                    val tToken = titleWords[tIdx]
                    if (tToken == token) {
                        exactFound = true
                        break
                    }
                    if (!prefixFound && token.length >= 2 && tToken.startsWith(token)) {
                        prefixFound = true
                    }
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
        return if (allMatched && anySubtitleHit) {
            if (allExact) SCORE_PREFIX_MAX * 0.85f else SCORE_SUBSTRING_MAX * 0.3f
        } else {
            0.0f
        }
    }

    /**
     * Scores the secondary line using precomputed [UnifiedSearchCoordinator.SearchItem] subtitle fields.
     */
    private fun computeItemSubtitleMatchScore(
        preparedQuery: PreparedQuery,
        item: UnifiedSearchCoordinator.SearchItem,
        titleMatchScore: Float
    ): Float {
        if (!item.hasSearchableSubtitle) return 0.0f

        var score = 0.0f
        val queryTokens = preparedQuery.subtitleQueryTokens
        if (queryTokens.isNotEmpty()) {
            val titleWords = if (queryTokens.size > 1) item.foldedTitleWords else emptyList()
            if (titleMatchScore < SCORE_PREFIX_MAX * 0.85f) {
                score = maxOf(score, scoreSubtitleTokenList(queryTokens, item.subtitleTokens, titleWords))
            }
            // Only consult a contact's secondary email when the title didn't already match, so an email sharing
            // the contact's first name never outranks a closer name match.
            if (titleMatchScore == 0.0f && item.extraSubtitleTokens.isNotEmpty()) {
                score = maxOf(score, scoreSubtitleTokenList(queryTokens, item.extraSubtitleTokens, titleWords))
            }
        }

        val queryDigits = preparedQuery.queryDigits
        if (queryDigits.length >= 3) {
            val subDigits = item.subtitleDigits
            if (subDigits.isNotEmpty()) {
                score = maxOf(score, scoreSubtitleDigits(queryDigits, subDigits))
            }
            val altDigits = item.extraSubtitleDigits
            for (i in 0 until altDigits.size) {
                score = maxOf(score, scoreSubtitleDigits(queryDigits, altDigits[i]))
            }
        }

        return score
    }

    /**
     * Scores the secondary line: an app's package name, a contact's number or a file's path. Only
     * digit runs and whole-token or token-prefix matches count. The phonetic and edit-distance tiers used for titles
     * would read "cam" as "com" and rank every installed app, so they are not applied here.
     */
    private fun computeSubtitleMatchScore(
        preparedQuery: PreparedQuery,
        targetSubtitle: String,
        titleMatchScore: Float
    ): Float {
        val sub = targetSubtitle.trim().lowercase(java.util.Locale.ROOT)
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
                score = if (allExact) SCORE_PREFIX_MAX * 0.85f else SCORE_SUBSTRING_MAX * 0.3f
            }
        }

        // Both in ASCII, so a number typed in Arabic-Indic or Persian digits matches the one saved.
        val queryDigits = preparedQuery.queryDigits
        if (queryDigits.length >= 3) {
            val subDigits = extractAsciiDigits(sub)
            if (subDigits.isNotEmpty()) {
                score = maxOf(score, scoreSubtitleDigits(queryDigits, subDigits))
            }
        }

        return score
    }

    private fun scoreSubtitleDigits(queryDigits: String, subDigits: String): Float = when {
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

    private fun computeItemFormMatchScore(
        preparedQuery: PreparedQuery,
        item: UnifiedSearchCoordinator.SearchItem,
        isFolded: Boolean
    ): Float {
        val query: String
        val queryWords: List<String>
        val sortedQueryWords: List<String>
        val queryWordMetaphones: List<DoubleMetaphone.MetaphoneResult>
        val queryHasDigit: Boolean
        val queryFirstSoundMask: Int
        val allowedEdits: Int
        val title: String
        val words: List<String>
        val titleFirstSoundMask: Int
        if (isFolded) {
            query = preparedQuery.foldedQuery
            queryWords = preparedQuery.foldedQueryWords
            sortedQueryWords = preparedQuery.sortedFoldedQueryWords
            queryWordMetaphones = preparedQuery.foldedQueryWordMetaphones
            queryHasDigit = preparedQuery.foldedHasDigit
            queryFirstSoundMask = preparedQuery.foldedFirstSoundMask
            allowedEdits = preparedQuery.foldedAllowedEdits
            title = item.foldedTitle
            words = item.foldedTitleWords
            titleFirstSoundMask = item.foldedTitleFirstSoundMask
        } else {
            query = preparedQuery.q
            queryWords = preparedQuery.queryWords
            sortedQueryWords = preparedQuery.sortedQueryWords
            queryWordMetaphones = preparedQuery.queryWordMetaphones
            queryHasDigit = preparedQuery.hasDigit
            queryFirstSoundMask = preparedQuery.firstSoundMask
            allowedEdits = preparedQuery.allowedEdits
            title = item.lowerTitle
            words = item.titleWords
            titleFirstSoundMask = item.titleFirstSoundMask
        }

        // A. Exact Match
        if (title == query) {
            return SCORE_EXACT_MATCH
        }

        val lengthRatio = (query.length.toFloat() / title.length.toFloat()).coerceIn(0.05f, 1.0f)

        // B1. Leading Prefix Match
        if (title.startsWith(query)) {
            return SCORE_PREFIX_MAX * lengthRatio + 150.0f
        }

        // B2. Word-Boundary Prefix Match (e.g. "note" in "Keep Notes")
        if (words.size > 1) {
            for (i in 1 until words.size) {
                if (words[i].startsWith(query)) {
                    return SCORE_PREFIX_MAX * lengthRatio
                }
            }
        }

        // C. Acronym / Initials Match
        if (matchesPrecomputedAcronym(query, item.camelInitials, item.wordInitials)) {
            return SCORE_ACRONYM_MATCH
        }

        // C2. Multi-word Token-Prefix Match
        if (queryWords.size > 1 && words.size >= queryWords.size && matchesMultiWordPrefix(sortedQueryWords, words)) {
            return SCORE_MULTI_WORD_PREFIX_MAX * lengthRatio
        }

        // D. Substring Match
        if (title.contains(query)) {
            return SCORE_SUBSTRING_MAX * lengthRatio
        }

        // E. Phonetic Match via Double Metaphone
        if (queryWords.size > 1) {
            if (!queryHasDigit && eachWordSoundsLikeItem(queryWords, queryWordMetaphones, words, item, isFolded)) {
                return SCORE_PHONETIC_MATCH
            }
        } else if (!queryHasDigit) {
            if (startsWithSameSoundMask(queryFirstSoundMask, titleFirstSoundMask)) {
                val queryMetaphone = preparedQuery.metaphoneFor(isFolded)
                val titleMetaphone = if (isFolded) item.resolvedFoldedTitleMetaphone else item.resolvedTitleMetaphone
                if (queryMetaphone.matches(titleMetaphone)) {
                    return SCORE_PHONETIC_MATCH
                }
            }

            if (words.size > 1) {
                var queryMetaphone: DoubleMetaphone.MetaphoneResult? = null
                var wordMetaphones: List<DoubleMetaphone.MetaphoneResult>? = null
                for (i in 0 until words.size) {
                    val w = words[i]
                    if (!startsWithSameSoundMask(queryFirstSoundMask, firstSoundsMaskOf(w))) continue
                    val qMeta = queryMetaphone ?: preparedQuery.metaphoneFor(isFolded).also { queryMetaphone = it }
                    val wMetas = wordMetaphones
                        ?: (if (isFolded) item.foldedWordMetaphones else item.wordMetaphones).also { wordMetaphones = it }
                    if (qMeta.matches(wMetas[i])) {
                        return SCORE_PHONETIC_MATCH * 0.9f
                    }
                }
            }
        }

        // F & G. Typo-tolerant edit distance
        return computeFuzzyScore(query, queryFirstSoundMask, allowedEdits, title, titleFirstSoundMask, words)
    }

    private fun computeMatchScore(
        query: String,
        queryWords: List<String>,
        sortedQueryWords: List<String>,
        queryWordMetaphones: List<DoubleMetaphone.MetaphoneResult>,
        queryHasDigit: Boolean,
        queryFirstSoundMask: Int,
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
        if (queryWords.size > 1 && words.size >= queryWords.size && matchesMultiWordPrefix(sortedQueryWords, words)) {
            return SCORE_MULTI_WORD_PREFIX_MAX * lengthRatio
        }

        // D. Substring Match
        if (title.contains(query)) {
            return SCORE_SUBSTRING_MAX * lengthRatio
        }

        val titleFirstSoundMask = firstSoundsMaskOf(title)

        // E. Phonetic Match via Double Metaphone. Sounds are read from letters only, so a query with a number in it
        // would be matched on its words alone: "call 5551234567" sounds like "Kyle", "$50 to eur" like "Dr.".
        // Several words are matched word by word: a code keeps only the first four sounds, so a whole sentence's code
        // is no more than its first word or two ("remind me" codes as "Raymond").
        if (queryWords.size > 1) {
            if (!queryHasDigit && eachWordSoundsLike(queryWords, queryWordMetaphones, words)) {
                return SCORE_PHONETIC_MATCH
            }
        } else if (!queryHasDigit) {
            val queryMetaphone = preparedQuery.metaphoneFor(isFolded)
            if (startsWithSameSoundMask(queryFirstSoundMask, titleFirstSoundMask)) {
                val titleMetaphone = precomputedTargetMetaphone ?: DoubleMetaphone.encode(title)
                if (queryMetaphone.matches(titleMetaphone)) {
                    return SCORE_PHONETIC_MATCH
                }
            }

            // Check phonetic match across individual words (e.g. contact first/last name)
            if (words.size > 1) {
                for (i in words.indices) {
                    val w = words[i]
                    if (!startsWithSameSoundMask(queryFirstSoundMask, firstSoundsMaskOf(w))) continue
                    val wordMetaphone = DoubleMetaphone.encode(w)
                    if (queryMetaphone.matches(wordMetaphone)) {
                        return SCORE_PHONETIC_MATCH * 0.9f
                    }
                }
            }
        }

        // F & G. Typo-tolerant edit distance
        return computeFuzzyScore(query, queryFirstSoundMask, allowedEdits, title, titleFirstSoundMask, words)
    }

    private fun computeFuzzyScore(
        query: String,
        queryFirstSoundMask: Int,
        allowedEdits: Int,
        title: String,
        titleFirstSoundMask: Int,
        words: List<String>
    ): Float {
        // F. Typo-tolerant edit distance, with more slips allowed as the query grows (none under 3 letters,
        // where a guess would match almost anything, and none in a number). Swapped letters count as one slip.
        if (allowedEdits <= 0) return 0.0f

        val editDistance = LevenshteinDistance.computeDistanceLowercase(query, title, maxDistance = allowedEdits)
        if (editDistance <= allowedEdits && isPlausibleSlipMask(queryFirstSoundMask, titleFirstSoundMask, editDistance)) {
            return (SCORE_FUZZY_BASE - (editDistance * PENALTY_PER_EDIT_DISTANCE)).coerceAtLeast(10.0f)
        }
        if (words.size > 1) {
            for (i in 0 until words.size) {
                val w = words[i]
                val tokenDist = LevenshteinDistance.computeDistanceLowercase(query, w, maxDistance = allowedEdits)
                if (tokenDist <= allowedEdits && isPlausibleSlipMask(queryFirstSoundMask, firstSoundsMaskOf(w), tokenDist)) {
                    return (SCORE_FUZZY_BASE - (tokenDist * PENALTY_PER_EDIT_DISTANCE) - 30.0f).coerceAtLeast(10.0f)
                }
            }
        }
        // G. A partly typed name with a slip ("yuotu", "gogle ma"): close to the start of the title or a word.
        // Three letters with a slip are two right, which starts too many names to mean any one of them.
        if (query.length < MIN_PARTIAL_SLIP_LENGTH) return 0.0f
        var prefixDist = Int.MAX_VALUE
        val titlePrefixDist = LevenshteinDistance.prefixDistanceLowercase(query, title, maxDistance = allowedEdits)
        if (titlePrefixDist <= allowedEdits && isPlausibleSlipMask(queryFirstSoundMask, titleFirstSoundMask, titlePrefixDist)) {
            prefixDist = titlePrefixDist
        }
        if (words.size > 1 && prefixDist > 0) {
            for (i in 0 until words.size) {
                val w = words[i]
                val d = LevenshteinDistance.prefixDistanceLowercase(query, w, maxDistance = allowedEdits)
                if (d < prefixDist && d <= allowedEdits && isPlausibleSlipMask(queryFirstSoundMask, firstSoundsMaskOf(w), d)) {
                    prefixDist = d
                    if (prefixDist == 0) break
                }
            }
        }
        if (prefixDist <= allowedEdits) {
            return (SCORE_FUZZY_BASE - (prefixDist * PENALTY_PER_EDIT_DISTANCE) - 40.0f).coerceAtLeast(10.0f)
        }
        return 0.0f
    }

    internal fun splitWhitespace(text: String): List<String> {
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

    internal fun extractSubtitleTokens(foldedSubtitle: String): List<String> {
        if (foldedSubtitle.isEmpty()) return emptyList()
        val raw = splitWhitespace(foldedSubtitle)
        if (raw.isEmpty()) return emptyList()
        var filtered: ArrayList<String>? = null
        for (i in 0 until raw.size) {
            val token = raw[i]
            if (token in GENERIC_SUBTITLE_TOKENS) {
                if (filtered == null) {
                    filtered = ArrayList(raw.size - 1)
                    for (j in 0 until i) filtered.add(raw[j])
                }
            } else {
                filtered?.add(token)
            }
        }
        return filtered ?: raw
    }

    internal fun extractAsciiDigits(text: String): String {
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
    private fun isPlausibleSlipMask(queryFirstSoundMask: Int, targetFirstSoundMask: Int, edits: Int): Boolean =
        edits < 2 || startsWithSameSoundMask(queryFirstSoundMask, targetFirstSoundMask)

    /**
     * Whether each of [queryWords] sounds like a word of [titleWords] of its own, or starts it (the word still being
     * typed), with at least one heard by sound: "jon smyth" and "jon sm" are John Smith, while "remind me" is not
     * Serena Raymond. Words that only start the title's words are left to the other matches.
     */
    internal fun eachWordSoundsLikeItem(
        queryWords: List<String>,
        queryWordMetaphones: List<DoubleMetaphone.MetaphoneResult>,
        titleWords: List<String>,
        item: UnifiedSearchCoordinator.SearchItem,
        isFolded: Boolean
    ): Boolean {
        if (queryWords.size > titleWords.size) return false
        val wordCount = titleWords.size
        var usedMask = 0L
        val usedOverflow = if (wordCount > 64) BooleanArray(wordCount) else null
        var titleMetaphones: List<DoubleMetaphone.MetaphoneResult>? = null
        var heard = false
        for (qi in 0 until queryWords.size) {
            val word = queryWords[qi]
            var matchedIdx = -1
            for (ti in 0 until wordCount) {
                val isUsed = if (usedOverflow != null) usedOverflow[ti] else (usedMask and (1L shl ti)) != 0L
                if (!isUsed && titleWords[ti].startsWith(word)) {
                    matchedIdx = ti
                    break
                }
            }
            if (matchedIdx < 0) {
                val qMeta = queryWordMetaphones[qi]
                val qMask = firstSoundsMaskOf(word)
                for (ti in 0 until wordCount) {
                    val isUsed = if (usedOverflow != null) usedOverflow[ti] else (usedMask and (1L shl ti)) != 0L
                    if (isUsed) continue
                    val tw = titleWords[ti]
                    if (!startsWithSameSoundMask(qMask, firstSoundsMaskOf(tw))) continue
                    val metas = titleMetaphones
                        ?: (if (isFolded) item.foldedWordMetaphones else item.wordMetaphones).also { titleMetaphones = it }
                    if (qMeta.matches(metas[ti])) {
                        matchedIdx = ti
                        heard = true
                        break
                    }
                }
                if (matchedIdx < 0) return false
            }
            if (usedOverflow != null) {
                usedOverflow[matchedIdx] = true
            } else {
                usedMask = usedMask or (1L shl matchedIdx)
            }
        }
        return heard
    }

    private fun eachWordSoundsLike(
        queryWords: List<String>,
        queryWordMetaphones: List<DoubleMetaphone.MetaphoneResult>,
        titleWords: List<String>
    ): Boolean {
        if (queryWords.size > titleWords.size) return false
        val wordCount = titleWords.size
        var usedMask = 0L
        val usedOverflow = if (wordCount > 64) BooleanArray(wordCount) else null
        var lazyTitleMetaphones: Array<DoubleMetaphone.MetaphoneResult?>? = null
        var heard = false
        for (qi in 0 until queryWords.size) {
            val word = queryWords[qi]
            var matchedIdx = -1
            for (ti in 0 until wordCount) {
                val isUsed = if (usedOverflow != null) usedOverflow[ti] else (usedMask and (1L shl ti)) != 0L
                if (!isUsed && titleWords[ti].startsWith(word)) {
                    matchedIdx = ti
                    break
                }
            }
            if (matchedIdx < 0) {
                val qMeta = queryWordMetaphones[qi]
                val qMask = firstSoundsMaskOf(word)
                for (ti in 0 until wordCount) {
                    val isUsed = if (usedOverflow != null) usedOverflow[ti] else (usedMask and (1L shl ti)) != 0L
                    if (isUsed) continue
                    val tw = titleWords[ti]
                    if (!startsWithSameSoundMask(qMask, firstSoundsMaskOf(tw))) continue
                    val cache = lazyTitleMetaphones
                        ?: arrayOfNulls<DoubleMetaphone.MetaphoneResult>(wordCount).also { lazyTitleMetaphones = it }
                    val tMeta = cache[ti] ?: DoubleMetaphone.encode(tw).also { cache[ti] = it }
                    if (qMeta.matches(tMeta)) {
                        matchedIdx = ti
                        heard = true
                        break
                    }
                }
                if (matchedIdx < 0) return false
            }
            if (usedOverflow != null) {
                usedOverflow[matchedIdx] = true
            } else {
                usedMask = usedMask or (1L shl matchedIdx)
            }
        }
        return heard
    }

    /**
     * Whether two first-sound masks from [firstSoundsMaskOf] agree. Double Metaphone drops every vowel and reads B as P,
     * so alone it hears "battery" as "Potter" and "water" as "Father". "Kathy" and "Cathy", or "Fil" and "Phil", still agree.
     */
    internal fun startsWithSameSoundMask(firstMask: Int, secondMask: Int): Boolean {
        if (firstMask == 0 || secondMask == 0) return true
        return if (firstMask > 0 && secondMask > 0) (firstMask and secondMask) != 0 else firstMask == secondMask
    }

    private fun soundBit(ch: Char): Int = 1 shl (ch - 'a')

    /**
     * The sounds [word] can begin with, past any leading punctuation and silent letter, encoded as a 26-bit
     * bitmask for ASCII `'a'..'z'`, `0` when empty, or `-(ch.code + 1)` for any other letter/digit.
     */
    internal fun firstSoundsMaskOf(word: String): Int {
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
            first == 'a' || first == 'e' || first == 'i' || first == 'o' || first == 'u' || first == 'y' || first == 'ı' -> soundBit('a')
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
     * Whether each token in [sortedQueryWords] (pre-sorted longest-first) prefixes a distinct word in [titleWords]
     * (e.g. "goo chr" -> "google chrome", "jo sm" / "smith john" -> "john smith"). Longest prefixes are matched first
     * so a shorter prefix cannot steal the only title word a longer prefix matches.
     */
    private fun matchesMultiWordPrefix(sortedQueryWords: List<String>, titleWords: List<String>): Boolean {
        if (sortedQueryWords.size > titleWords.size) return false
        val wordCount = titleWords.size
        if (wordCount <= 64) {
            var usedMask = 0L
            for (qIdx in 0 until sortedQueryWords.size) {
                val qWord = sortedQueryWords[qIdx]
                var matched = false
                for (i in 0 until wordCount) {
                    val bit = 1L shl i
                    if ((usedMask and bit) == 0L && titleWords[i].startsWith(qWord)) {
                        usedMask = usedMask or bit
                        matched = true
                        break
                    }
                }
                if (!matched) return false
            }
            return true
        }
        val used = BooleanArray(wordCount)
        for (qIdx in 0 until sortedQueryWords.size) {
            val qWord = sortedQueryWords[qIdx]
            var matched = false
            for (i in 0 until wordCount) {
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

    private fun matchesPrecomputedAcronym(query: String, camelInitials: String, wordInitials: String): Boolean {
        if (query.length < 2) return false
        if (camelInitials.length >= query.length && camelInitials.startsWith(query)) {
            return true
        }
        return wordInitials !== camelInitials &&
            wordInitials.length >= query.length &&
            wordInitials.startsWith(query)
    }

    private fun matchesAcronym(query: String, rawTitle: String): Boolean {
        if (query.length < 2 || rawTitle.isEmpty()) return false

        // Extract both word-only initials ("ym" for "YouTube Music") and CamelCase+word initials ("ytm"),
        // folding diacritics before comparing so "es" matches "Éclair Studio" and "is" matches "İstanbul Studio".
        val camelInitials = StringBuilder()
        val wordInitials = StringBuilder()
        var hasPrev = false
        var prevWasLetterOrDigit = false
        var prevWasLower = false
        for (i in rawTitle.indices) {
            val c = rawTitle[i]
            if (c.code >= 0x80 && QueryNormalizer.isCombiningMark(c)) continue
            if (!c.isLetterOrDigit()) {
                hasPrev = true
                prevWasLetterOrDigit = false
                prevWasLower = false
                continue
            }
            if (!hasPrev || !prevWasLetterOrDigit) {
                wordInitials.append(c)
                camelInitials.append(c)
            } else if (prevWasLower && c.isUpperCase()) {
                camelInitials.append(c)
            }
            hasPrev = true
            prevWasLetterOrDigit = true
            prevWasLower = c.isLowerCase()
        }

        val foldedQuery = QueryNormalizer.foldInitials(query)
        if (foldedQuery.length < 2) return false
        val camelStr = QueryNormalizer.foldInitials(camelInitials.toString())
        if (camelStr.length >= foldedQuery.length && camelStr.startsWith(foldedQuery)) {
            return true
        }
        val wordStr = QueryNormalizer.foldInitials(wordInitials.toString())
        return wordStr.length >= foldedQuery.length && wordStr.startsWith(foldedQuery)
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
