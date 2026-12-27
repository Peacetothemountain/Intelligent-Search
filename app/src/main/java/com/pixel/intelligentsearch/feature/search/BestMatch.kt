package com.pixel.intelligentsearch.feature.search

import java.text.Normalizer
import java.util.Locale

/**
 * Picks the result the overlay highlights as the best match and offers as ghost text. A result the user has picked
 * for exactly this text before ([com.pixel.intelligentsearch.core.search.SelectionMemory.topPick]) comes first while
 * it is among the results. Otherwise matches are tried in three tiers (whole name, start of name, start of any word,
 * so "notes" finds "Keep Notes"); within a tier, result types are tried in the user's priority order, heaviest weight
 * first and apps, contacts, files on a tie.
 */
internal object BestMatch {

    /**
     * One kind of result: its user-set weight, whether it is searched at all, its items in display order, each item's
     * [com.pixel.intelligentsearch.core.search.ResultKeys] key (for the learned pick) and each item's name.
     */
    class Domain<T : Any>(
        val weight: Int,
        val enabled: Boolean,
        val items: List<T>,
        val keyOf: (T) -> String? = { null },
        val nameOf: (T) -> String
    )

    private val WORDS = Regex("\\s+")
    private val ACCENTS = Regex("\\p{InCombiningDiacriticalMarks}+")

    /**
     * [text] as names are compared: lowercase, accents off and runs of spaces as one, so "cafe" is "Café" and
     * "google  maps" is "Google Maps" as they are in the results. Punctuation stays: "c++" is not "c".
     */
    private fun fold(text: String): String {
        val plain = if (text.all { it.code < 0x80 }) {
            text
        } else {
            Normalizer.normalize(text, Normalizer.Form.NFD).replace(ACCENTS, "").let { decomposed ->
                if (decomposed.all { it.code < 0x80 }) decomposed else buildString {
                    for (c in decomposed) append(UNDECOMPOSED[c] ?: c)
                }
            }
        }
        return collapseSpaces(plain.lowercase(Locale.ROOT))
    }

    /** Collapses whitespace runs to single spaces and trims, avoiding regex work for already-clean strings. */
    private fun collapseSpaces(text: String): String {
        val len = text.length
        if (len == 0) return text
        var needsCollapse = text[0].isWhitespace() || text[len - 1].isWhitespace()
        if (!needsCollapse) {
            var prevSpace = false
            for (i in 0 until len) {
                val c = text[i]
                if (c == ' ') {
                    if (prevSpace) {
                        needsCollapse = true
                        break
                    }
                    prevSpace = true
                } else if (c.isWhitespace()) {
                    needsCollapse = true
                    break
                } else {
                    prevSpace = false
                }
            }
        }
        return if (!needsCollapse) text else text.replace(WORDS, " ").trim()
    }

    /**
     * Letters with no accent to take off, written as people type them without the key: "oresund" is "Øresund" and
     * "strasse" is "Straße".
     */
    private val UNDECOMPOSED = mapOf(
        'ø' to "o", 'Ø' to "O", 'ß' to "ss", 'æ' to "ae", 'Æ' to "Ae", 'œ' to "oe", 'Œ' to "Oe", 'ł' to "l", 'Ł' to "L",
        'đ' to "d", 'Đ' to "D", 'ð' to "d", 'Ð' to "D", 'þ' to "th", 'Þ' to "Th", 'ı' to "i"
    )

    fun find(query: String, domains: List<Domain<*>>, learnedPick: String? = null): Any? {
        val q = fold(query)
        if (q.isEmpty()) return null
        val ordered = domains.filter { it.enabled }.sortedByDescending { it.weight }
        if (learnedPick != null) {
            for (domain in ordered) {
                withKey(domain, learnedPick)?.let { return it }
            }
        }
        val queryHasSpace = ' ' in q
        var bestTier = 3 // 0 = exact, 1 = prefix, 2 = word prefix
        var bestItem: Any? = null
        for (domain in ordered) {
            val match = findBetterInDomain(domain, q, queryHasSpace, bestTier)
            if (match != null) {
                bestTier = match.tier
                bestItem = match.item
                if (bestTier == 0) return bestItem
            }
        }
        return bestItem
    }

    /** Whether [name] is what [query] says in full, or its [firstWord] is ("robin" for "Robin Reyes"). */
    fun names(query: String, name: String, firstWord: Boolean = false): Boolean {
        val q = fold(query)
        if (q.isEmpty()) return false
        val n = fold(name)
        return n == q || (firstWord && n.startsWith(q) && n.getOrNull(q.length) == ' ')
    }

    private class TieredMatch(val tier: Int, val item: Any)

    private fun <T : Any> withKey(domain: Domain<T>, key: String): T? =
        domain.items.firstOrNull { item -> domain.keyOf(item) == key }

    /**
     * Single pass over [domain.items], folding each item's name at most once and keeping only matches strictly better
     * than [currentBestTier] so earlier domains and earlier items always win ties.
     */
    private fun <T : Any> findBetterInDomain(
        domain: Domain<T>,
        q: String,
        queryHasSpace: Boolean,
        currentBestTier: Int
    ): TieredMatch? {
        val items = domain.items
        if (items.isEmpty()) return null
        var bestTier = currentBestTier
        var bestItem: T? = null
        for (i in items.indices) {
            val item = items[i]
            val name = fold(domain.nameOf(item))
            val tier = when {
                name == q -> 0
                bestTier > 1 && name.startsWith(q) -> 1
                bestTier > 2 && !queryHasSpace && hasLaterWordStartingWith(name, q) -> 2
                else -> 3
            }
            if (tier < bestTier) {
                bestTier = tier
                bestItem = item
                if (bestTier == 0) return TieredMatch(0, item)
            }
        }
        return bestItem?.let { TieredMatch(bestTier, it) }
    }

    /** Whether any space-delimited word after the first in [name] starts with single-word [q]. */
    private fun hasLaterWordStartingWith(name: String, q: String): Boolean {
        var space = name.indexOf(' ')
        while (space >= 0) {
            val start = space + 1
            if (name.startsWith(q, start)) return true
            space = name.indexOf(' ', start)
        }
        return false
    }
}
