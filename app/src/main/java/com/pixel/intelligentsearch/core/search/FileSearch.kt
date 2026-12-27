package com.pixel.intelligentsearch.core.search

import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.FileTypeGroup
import com.pixel.intelligentsearch.core.data.FileTypeQuery
import com.pixel.intelligentsearch.core.data.FileTypes
import com.pixel.intelligentsearch.core.files.FileContentHit
import com.pixel.intelligentsearch.core.files.FileContentIndex

/*
 * Finding files by name and by the text inside them, for the search page and for Discover's saved searches.
 *
 * NG Designs
 */

/** The files [query] finds, best first: "pdf invoices" only looks at PDFs, and "#trip" is the files search for "trip". */
internal suspend fun findFiles(
    query: String,
    coordinator: UnifiedSearchCoordinator,
    corpus: CorpusIndexManager,
    contentIndex: FileContentIndex,
    limit: Int
): List<FileItem> {
    val scoped = ScopedQuery.parse(query, shortcutTrigger = null)
    if (scoped != null && scoped.scope != SearchScope.FILES) return emptyList()
    val words = scoped?.rest ?: query
    if (words.isBlank()) return emptyList()
    val type = if (scoped == null) FileTypeQuery.parse(words) else null
    val byName = if (type != null) {
        coordinator.searchFilesOfType(type.rest, type.group, limit)
    } else {
        coordinator.searchResultsOnly(words, includeApps = false, includeContacts = false, includeFiles = true).files
    }.take(limit)
    return withContentHits(byName, type?.rest ?: words, type?.group, limit, corpus, contentIndex)
}

/** [filenameMatches], and after them the files whose text holds [queryText], up to [limit] in all. */
internal suspend fun withContentHits(
    filenameMatches: List<FileItem>,
    queryText: String,
    groupFilter: FileTypeGroup?,
    limit: Int,
    corpus: CorpusIndexManager,
    contentIndex: FileContentIndex
): List<FileItem> {
    val trimmed = queryText.trim()
    if (limit <= 0 || trimmed.length < FileContentIndex.MIN_QUERY_LENGTH) return filenameMatches
    // Pre-filter allowed URIs by file-type group before SQLite scans so "pdf <term>" is never starved by .txt/.docx hits.
    val allowedUris = if (groupFilter == null) {
        corpus.fileUrisSnapshot
    } else {
        val snapshot = corpus.filesSnapshot
        if (snapshot.isEmpty()) return filenameMatches
        snapshot.asSequence()
            .filter { FileTypes.groupOf(it) == groupFilter }
            .mapTo(HashSet()) { it.uri }
    }
    if (allowedUris.isEmpty()) return filenameMatches
    val hits = contentIndex.search(
        rawQuery = trimmed,
        limit = (limit * 2).coerceIn(4, 16),
        allowedUris = allowedUris
    )
    if (hits.isEmpty()) return filenameMatches

    val hitsByUri = HashMap<String, FileContentHit>(hits.size * 2)
    for (hit in hits) hitsByUri[hit.uri] = hit

    val merged = ArrayList<FileItem>(limit)
    val seenUris = HashSet<String>(limit * 2)
    for (file in filenameMatches) {
        if (merged.size >= limit) break
        val hit = hitsByUri[file.uri]
        merged.add(if (hit != null) file.copy(contentSnippet = hit.snippet, matchedPage = hit.matchedPage) else file)
        seenUris.add(file.uri)
    }
    for (hit in hits) {
        if (merged.size >= limit) break
        if (!seenUris.add(hit.uri)) continue
        merged.add(
            FileItem(
                name = hit.name,
                path = hit.path,
                mimeType = hit.mimeType,
                uri = hit.uri,
                lastModifiedMs = hit.lastModifiedMs,
                contentSnippet = hit.snippet,
                matchedPage = hit.matchedPage
            )
        )
    }
    return merged
}
