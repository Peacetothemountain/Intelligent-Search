package com.pixel.intelligentsearch.core.search

import com.pixel.intelligentsearch.core.data.AppShortcutItem

/**
 * In-memory matcher for searchable app shortcuts ([AppShortcutItem]).
 *
 * Matches against each shortcut's short/long label and `"<app> <shortcut>"` while requiring
 * at least one query token to match the shortcut label itself. That way typing `"clock"` shows
 * the Clock Best Match card (with its chips inline) without duplicating them underneath, while
 * typing `"incognito"`, `"compose"`, `"start timer"`, or `"clock alarm"` immediately surfaces
 * the exact deep shortcut.
 *
 * Engineered by NG Designs.
 */
object AppShortcutMatcher {

    const val MIN_QUERY_LENGTH = 2
    const val DEFAULT_LIMIT = 4

    fun search(
        shortcuts: List<AppShortcutItem>,
        query: String,
        hiddenApps: Set<String> = emptySet(),
        hidePrivateSpace: Boolean = true,
        limit: Int = DEFAULT_LIMIT
    ): List<AppShortcutItem> {
        if (shortcuts.isEmpty() || limit <= 0) return emptyList()
        val foldedQuery = QueryNormalizer.normalize(query)
        if (foldedQuery.length < MIN_QUERY_LENGTH) return emptyList()
        val words = foldedQuery.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()

        val scored = ArrayList<ScoredShortcut>()
        for (item in shortcuts) {
            if (item.packageName in hiddenApps) continue
            if (hidePrivateSpace && item.inPrivateSpace) continue

            // Every typed word must prefix-match a token in "<app> <shortcut>", AND at least one word
            // must prefix-match the shortcut label itself so bare app names ("clock") and 2-letter
            // app prefixes ("ch" -> "Search", "me" -> "Timer") never spam unrelated shortcuts.
            if (!words.all { w -> item.combinedTokens.any { it.startsWith(w) } }) continue
            if (words.none { w -> item.labelTokens.any { it.startsWith(w) } }) continue

            val tier = computeTier(item.foldedShort, item.foldedLong, item.labelTokens, foldedQuery, words)
            scored.add(ScoredShortcut(item, tier))
        }

        if (scored.isEmpty()) return emptyList()
        scored.sortWith(
            compareByDescending<ScoredShortcut> { it.tier }
                .thenByDescending { it.item.isSystemShortcut }
                .thenByDescending { it.item.isPinned }
                .thenByDescending { it.item.isDynamic }
                .thenBy { it.item.displayLabel.length }
        )

        val deduped = ArrayList<AppShortcutItem>(minOf(limit, scored.size))
        val seen = HashSet<String>(limit * 2)
        for (entry in scored) {
            val dedupKey = "${entry.item.packageName}:${entry.item.profileType}:${entry.item.userHandle?.hashCode() ?: 0}:${entry.item.foldedDisplay}"
            if (seen.add(dedupKey)) {
                deduped.add(entry.item)
                if (deduped.size >= limit) break
            }
        }
        return deduped
    }

    private class ScoredShortcut(val item: AppShortcutItem, val tier: Int)

    private fun computeTier(
        foldedShort: String,
        foldedLong: String,
        labelTokens: List<String>,
        foldedQuery: String,
        words: List<String>
    ): Int = when {
        foldedShort == foldedQuery || foldedLong == foldedQuery -> 5
        foldedShort.startsWith(foldedQuery) || foldedLong.startsWith(foldedQuery) -> 4
        words.all { w -> labelTokens.any { it.startsWith(w) } } -> 3
        else -> 2
    }
}
