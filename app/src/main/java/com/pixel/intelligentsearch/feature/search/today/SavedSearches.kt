package com.pixel.intelligentsearch.feature.search.today

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.FileItem
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.get
import com.pixel.intelligentsearch.core.search.findFiles
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.di.AppEntryPoint
import com.pixel.intelligentsearch.feature.search.FileIconThumbnail
import com.pixel.intelligentsearch.feature.search.openFileResult
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.grid.cardLayoutStore
import com.pixel.intelligentsearch.feature.settings.Button
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/*
 * Saved searches: a search the user pinned from a result's menu, kept on Discover as a card with the newest files it
 * finds. Everything is looked up in the app's own index, on the phone.
 *
 * NG Designs
 */

/** What a saved search shows: its newest [files], how many files are [new] since the user last opened it, total matches, or that Files is off. */
@Immutable
data class SavedSearchFiles(
    val files: List<FileItem>,
    val new: Set<String> = emptySet(),
    val filesOff: Boolean = false,
    val totalCount: Int = files.size
)

/** The files a saved search shows, and the most it looks through for new ones. */
private const val SHOWN = 3
private const val LOOKED_THROUGH = 50

/** The longest query a card keeps. */
internal const val MAX_SAVED_QUERY = 200

private const val SEEN_FILE = "saved_searches"

/** When each saved search was last opened from its card, so that card counts new files again. */
private val seenChanges = MutableStateFlow(emptyMap<String, Long>())

private fun sameSearch(a: String?, b: String) = a?.trim().equals(b.trim(), ignoreCase = true)

/** Whether [query] is a card on Discover. */
internal fun DiscoverLayout.hasSavedSearch(query: String): Boolean =
    cards.any { it.kind == CardKind.SEARCH && sameSearch(it.query, query) }

/** Pins [query] to Discover, or takes it off again. Files already on the phone are not new. */
internal fun setSearchSaved(context: Context, query: String, saved: Boolean) {
    val text = query.trim().take(MAX_SAVED_QUERY)
    if (text.isEmpty()) return
    val store = cardLayoutStore(context)
    if (saved) {
        markSavedSearchSeen(context, text)
    }
    store.edit { layout ->
        when {
            !saved -> layout.copy(cards = layout.cards.filterNot { it.kind == CardKind.SEARCH && sameSearch(it.query, text) })
            layout.hasSavedSearch(text) -> layout
            else -> layout.copy(cards = layout.cards + CardSpec(id = "search-" + UUID.randomUUID(), kind = CardKind.SEARCH, query = text))
        }
    }
    if (!saved) {
        // Only forget seen-timestamps if no other Day Mode layout still references this query.
        val referenced = store.allReferencedSavedQueries()
        if (referenced.none { sameSearch(it, text) }) {
            val seen = seenTimes(context)
            seen.edit { seen.all.keys.filter { sameSearch(it, text) }.forEach { remove(it) } }
        }
    }
}

private fun seenTimes(context: Context) = context.applicationContext.getSharedPreferences(SEEN_FILE, Context.MODE_PRIVATE)

/** Lets go of what a removed card kept about [query], unless it is still referenced on this page or another Day Mode. */
internal fun forgetSavedSearch(context: Context, query: String, referencedQueries: Set<String>) {
    if (query.isNotBlank() && referencedQueries.none { sameSearch(it, query) }) {
        val seen = seenTimes(context)
        seen.edit { seen.all.keys.filter { sameSearch(it, query) }.forEach { remove(it) } }
    }
}

/** Convenience overload checking a single [layout]. */
internal fun forgetSavedSearch(context: Context, query: String, layout: DiscoverLayout) {
    if (query.isNotBlank() && !layout.hasSavedSearch(query)) seenTimes(context).edit { remove(query) }
}

/** The user saw what [query] finds now: only files newer than this are new. */
internal fun markSavedSearchSeen(context: Context, query: String) {
    val now = System.currentTimeMillis()
    seenTimes(context).edit { putLong(query, now) }
    seenChanges.update { it + (query to now) }
}

/** The newest files [query] finds, again whenever the phone's files or what is read inside them change. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun savedSearchFiles(context: Context, entry: AppEntryPoint, query: String): Flow<SavedSearchFiles?> {
    val corpus = entry.corpusIndexManager()
    val prefs = SettingsManager.storedPrefs(context)
    return combine(corpus.isFilesReady, corpus.filesRevision, corpus.fileContentRevision, seenChanges.map { it[query] }.distinctUntilChanged()) { ready, _, _, _ -> ready }
        .onStart {
            corpus.initialize()
            corpus.reindexFilesIfStale()
        }
        .mapLatest { ready ->
            if (!prefs[SettingsManager.SEARCH_FILES]) return@mapLatest SavedSearchFiles(emptyList(), filesOff = true)
            if (!ready) return@mapLatest null
            // Reading many files counts up many times; one look after the last is enough.
            delay(150)
            val found = try {
                findFiles(query, entry.unifiedSearchCoordinator(), corpus, entry.fileContentIndex(), LOOKED_THROUGH)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
            // A card brought back from a backup counts from its first look here.
            val seen = seenTimes(context).run {
                getLong(query, 0L).takeIf { it > 0L } ?: System.currentTimeMillis().also { now -> edit { putLong(query, now) } }
            }
            val new = found.filter { it.lastModifiedMs > seen }.mapTo(HashSet()) { it.uri }
            SavedSearchFiles(found.sortedByDescending { it.lastModifiedMs }.take(SHOWN), new, totalCount = found.size)
        }
        .flowOn(Dispatchers.Default)
}

/** "Today", "Yesterday" or the date a file last changed. */
private fun fileDay(modifiedMs: Long, nowMs: Long, dayAndMonth: DateTimeFormatter, withYear: DateTimeFormatter): String? {
    if (modifiedMs <= 0L) return null
    val zone = ZoneId.systemDefault()
    val day = Instant.ofEpochMilli(modifiedMs).atZone(zone).toLocalDate()
    val today: LocalDate = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
    return when {
        day == today -> "Today"
        day == today.minusDays(1) -> "Yesterday"
        day.year == today.year -> dayAndMonth.format(day)
        else -> withYear.format(day)
    }
}

/** A saved search's card: the search, the newest files it finds with a dot on the new ones, and Open Search. */
@Composable
internal fun SavedSearchCard(
    query: String,
    sources: TodaySources,
    active: Boolean,
    now: () -> Long,
    onSearch: (String) -> Unit,
    refreshToken: Int = 0
) {
    val context = LocalContext.current
    val scheme = MaterialTheme.colorScheme
    val searchFiles by com.pixel.intelligentsearch.core.data.settings.rememberSetting(SettingsManager.SEARCH_FILES)
    val thumbnails by com.pixel.intelligentsearch.core.data.settings.rememberSetting(SettingsManager.FILES_THUMBNAILS)
    val results by produceState<SavedSearchFiles?>(null, query, sources, active, searchFiles, refreshToken) {
        if (!active) return@produceState
        if (!searchFiles) {
            value = SavedSearchFiles(emptyList(), filesOff = true)
            return@produceState
        }
        sources.savedSearch(query).collect { if (it != null) value = it }
    }
    val prefs = remember(context) { SettingsManager.storedPrefs(context) }
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val dayAndMonth = remember(locale) { DateTimeFormatter.ofPattern("MMM d", locale) }
    val withYear = remember(locale) { DateTimeFormatter.ofPattern("MMM d, yyyy", locale) }
    val found = results
    Column(
        Modifier
            .fillMaxWidth()
            .clip(CardShape)
            .background(scheme.surfaceContainer.copy(alpha = CARD_ALPHA))
            .animateContentSize()
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CardLabel(Symbols.Outlined.SavedSearch, "Saved search", Modifier.weight(1f))
            found?.new?.size?.takeIf { it > 0 }?.let {
                Text("$it new", style = MaterialTheme.typography.labelMedium, color = scheme.primary, maxLines = 1)
            }
        }
        Text(
            query,
            style = MaterialTheme.typography.headlineSmall,
            color = scheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
        )
        if (found != null && found.files.isEmpty()) {
            Text(
                if (found.filesOff) "Turn on Files in Search Sources to see your files here." else "No matching files. New ones show up here.",
                style = MaterialTheme.typography.bodyMedium,
                color = scheme.onSurfaceVariant,
                modifier = Modifier.padding(vertical = 4.dp)
            )
        }
        found?.files?.forEach { file ->
            val isNew = file.uri in found.new
            Row(
                Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .bouncyClickable(shape = RoundedCornerShape(16.dp)) {
                        if (isNew) markSavedSearchSeen(context, query)
                        openFileResult(context, prefs, file)
                    }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                FileIconThumbnail(if (thumbnails) file.uri else "", file.mimeType)
                Column(Modifier.weight(1f)) {
                    Text(file.name, style = MaterialTheme.typography.bodyLarge, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    fileDay(file.lastModifiedMs, now(), dayAndMonth, withYear)?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = scheme.onSurfaceVariant, maxLines = 1)
                    }
                }
                if (isNew) {
                    Box(
                        Modifier
                            .padding(end = 4.dp)
                            .size(9.dp)
                            .background(scheme.primary, CircleShape)
                            .semantics { contentDescription = "New" }
                    )
                }
            }
        }
        Button(
            onClick = {
                markSavedSearchSeen(context, query)
                onSearch(query)
            },
            modifier = Modifier
                .align(Alignment.End)
                .padding(top = 6.dp)
        ) { Text("Open search") }
    }
}
