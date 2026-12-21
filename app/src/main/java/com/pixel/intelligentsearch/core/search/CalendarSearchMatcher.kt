package com.pixel.intelligentsearch.core.search

import android.content.ContentUris
import android.content.Intent
import android.net.Uri
import android.provider.CalendarContract
import androidx.core.net.toUri
import com.pixel.intelligentsearch.core.data.CalendarEvent
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * In-memory matcher and intent builder for searching the user's Calendar events directly
 * from the search overlay. Matches across title and location with accent-folding, handles
 * all-day UTC midnight events in local timezone, ranks upcoming/in-progress events ahead of
 * recent past ones, and deduplicates recurring series so a daily standup surfaces its single
 * soonest occurrence instead of flooding results.
 *
 * Engineered by NG Designs.
 */
object CalendarSearchMatcher {

    const val MIN_QUERY_LENGTH = 2
    const val MIN_LOCATION_QUERY_LENGTH = 3
    const val DEFAULT_LIMIT = 3

    /**
     * Local start timestamp of [event]: for all-day events (which Android stores at UTC midnight),
     * decodes the UTC calendar date and maps it to local start-of-day in [zone].
     */
    fun effectiveBeginMillis(event: CalendarEvent, zone: ZoneId = ZoneId.systemDefault()): Long =
        effectiveBeginMillis(event.beginMillis, event.allDay, zone)

    internal fun effectiveBeginMillis(beginMillis: Long, allDay: Boolean, zone: ZoneId = ZoneId.systemDefault()): Long {
        if (!allDay) return beginMillis
        val startDate = Instant.ofEpochMilli(beginMillis).atZone(ZoneOffset.UTC).toLocalDate()
        return startDate.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /**
     * Local end timestamp of [event]: for all-day events, decodes UTC dates (clamping to at least
     * one full local day) and maps to local start-of-day in [zone].
     */
    fun effectiveEndMillis(event: CalendarEvent, zone: ZoneId = ZoneId.systemDefault()): Long =
        effectiveEndMillis(event.beginMillis, event.endMillis, event.allDay, zone)

    internal fun effectiveEndMillis(
        beginMillis: Long,
        endMillis: Long,
        allDay: Boolean,
        zone: ZoneId = ZoneId.systemDefault()
    ): Long {
        if (!allDay) return maxOf(endMillis, beginMillis)
        val startDate = Instant.ofEpochMilli(beginMillis).atZone(ZoneOffset.UTC).toLocalDate()
        val rawEndDate = Instant.ofEpochMilli(maxOf(endMillis, beginMillis)).atZone(ZoneOffset.UTC).toLocalDate()
        val endDate = if (rawEndDate.isAfter(startDate)) rawEndDate else startDate.plusDays(1)
        return endDate.atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /** Whether [event] is currently in progress or upcoming in [zone] at [nowMs]. */
    fun isUpcoming(event: CalendarEvent, nowMs: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): Boolean =
        effectiveEndMillis(event, zone) >= nowMs

    /**
     * Returns true when a recurring candidate occurrence is a better representative than the
     * currently kept occurrence (soonest upcoming/active wins; else most recent past).
     */
    internal fun isBetterTiming(
        candBegin: Long,
        candEnd: Long,
        candAllDay: Boolean,
        currBegin: Long,
        currEnd: Long,
        currAllDay: Boolean,
        nowMs: Long,
        zone: ZoneId = ZoneId.systemDefault()
    ): Boolean {
        val candEffectiveBegin = effectiveBeginMillis(candBegin, candAllDay, zone)
        val candUpcoming = effectiveEndMillis(candBegin, candEnd, candAllDay, zone) >= nowMs
        val currEffectiveBegin = effectiveBeginMillis(currBegin, currAllDay, zone)
        val currUpcoming = effectiveEndMillis(currBegin, currEnd, currAllDay, zone) >= nowMs
        return when {
            candUpcoming && !currUpcoming -> true
            !candUpcoming && currUpcoming -> false
            candUpcoming -> candEffectiveBegin < currEffectiveBegin
            else -> candEffectiveBegin > currEffectiveBegin
        }
    }

    /**
     * Returns up to [limit] events matching every word in [query], ordered with upcoming/in-progress
     * events first, stronger title matches ahead of location matches, and soonest start time first.
     */
    fun search(
        events: List<CalendarEvent>,
        query: String,
        nowMs: Long = System.currentTimeMillis(),
        limit: Int = DEFAULT_LIMIT,
        zone: ZoneId = ZoneId.systemDefault()
    ): List<CalendarEvent> {
        if (events.isEmpty() || limit <= 0) return emptyList()
        val foldedQuery = QueryNormalizer.normalize(query)
        if (foldedQuery.length < MIN_QUERY_LENGTH) return emptyList()
        val words = foldedQuery.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()

        // Deduplicate recurring instances by eventId: keep the soonest upcoming/active occurrence,
        // or the most recent past occurrence when none are ahead.
        val dedupedByEvent = LinkedHashMap<Long, CalendarEvent>(events.size)
        val noIdEvents = ArrayList<CalendarEvent>()
        for (event in events) {
            if (event.eventId <= 0L) {
                noIdEvents.add(event)
                continue
            }
            val existing = dedupedByEvent[event.eventId]
            if (existing == null || isBetterTiming(
                    candBegin = event.beginMillis,
                    candEnd = event.endMillis,
                    candAllDay = event.allDay,
                    currBegin = existing.beginMillis,
                    currEnd = existing.endMillis,
                    currAllDay = existing.allDay,
                    nowMs = nowMs,
                    zone = zone
                )
            ) {
                dedupedByEvent[event.eventId] = event
            }
        }

        val candidates = ArrayList<ScoredEvent>(dedupedByEvent.size + noIdEvents.size)
        val allowLocationMatch = foldedQuery.length >= MIN_LOCATION_QUERY_LENGTH
        fun scoreIfMatching(event: CalendarEvent) {
            // Require word-prefix matching so short prefixes ("ti", "ch", "in") don't match mid-word substrings,
            // and require 3+ characters before matching location tokens so 2-letter queries ("ma") don't match "Main St".
            val tokens = if (allowLocationMatch) event.searchTokens else event.titleTokens
            if (tokens.isEmpty() || !words.all { w -> tokens.any { it.startsWith(w) } }) return
            val matchTier = matchTier(event.foldedTitle, event.titleTokens, foldedQuery, words)
            val upcoming = isUpcoming(event, nowMs, zone)
            val sortBegin = effectiveBeginMillis(event, zone)
            candidates.add(ScoredEvent(event, upcoming, matchTier, sortBegin))
        }

        for (event in dedupedByEvent.values) scoreIfMatching(event)
        for (event in noIdEvents) scoreIfMatching(event)

        if (candidates.isEmpty()) return emptyList()
        candidates.sortWith(
            compareByDescending<ScoredEvent> { it.isUpcoming }
                .thenByDescending { it.matchTier }
                .thenBy { if (it.isUpcoming) it.effectiveBeginMillis else -it.effectiveBeginMillis }
        )
        return candidates.take(limit).map { it.event }
    }

    /** Opens [event] directly in the user's Calendar app (falling back to the event's time slot when eventId is missing). */
    fun openEventIntent(event: CalendarEvent): Intent {
        val uri = if (event.eventId > 0L) {
            ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, event.eventId)
        } else {
            "content://com.android.calendar/time/${event.beginMillis}".toUri()
        }
        return Intent(Intent.ACTION_VIEW, uri).apply {
            if (event.beginMillis > 0L) putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, event.beginMillis)
            if (event.endMillis > event.beginMillis) putExtra(CalendarContract.EXTRA_EVENT_END_TIME, event.endMillis)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        }
    }

    /** Whether [location] represents a physical place rather than a bare meeting URL or generic virtual label. */
    fun hasPhysicalLocation(location: String): Boolean {
        val trimmed = location.trim()
        if (trimmed.isEmpty()) return false
        val lower = trimmed.lowercase(java.util.Locale.ROOT)
        if (lower.startsWith("http://") || lower.startsWith("https://") || lower.startsWith("www.")) return false
        if (lower in VIRTUAL_LOCATION_LABELS) return false
        return true
    }

    private val VIRTUAL_LOCATION_LABELS = setOf(
        "online", "remote", "virtual", "video call", "phone call", "phone",
        "zoom", "google meet", "meet", "microsoft teams", "teams", "webex", "discord"
    )

    /** Navigation intent for [location] in a maps app (callers enforce Tor web routing when Tor is active). */
    fun directionsIntent(location: String): Intent =
        Intent(Intent.ACTION_VIEW, "geo:0,0?q=${Uri.encode(location.trim())}".toUri())
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)

    /** HTTPS Google Maps fallback URL for [location] (used under Tor or when no maps app handles geo:). */
    fun directionsWebUrl(location: String): String =
        "https://www.google.com/maps/search/?api=1&query=${Uri.encode(location.trim())}"

    private class ScoredEvent(
        val event: CalendarEvent,
        val isUpcoming: Boolean,
        val matchTier: Int,
        val effectiveBeginMillis: Long
    )

    private fun matchTier(foldedTitle: String, titleTokens: List<String>, foldedQuery: String, words: List<String>): Int = when {
        foldedTitle == foldedQuery -> 4
        foldedTitle.startsWith(foldedQuery) -> 3
        words.all { word -> titleTokens.any { it.startsWith(word) } } -> 2
        words.any { word -> titleTokens.any { it.startsWith(word) } } -> 1
        else -> 0
    }
}
