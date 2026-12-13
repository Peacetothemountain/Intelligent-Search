package com.pixel.intelligentsearch.core.answers

import com.pixel.intelligentsearch.core.util.Durations
import android.app.usage.UsageStatsManager
import android.content.Context
import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.wellbeing.DayCalculator
import com.pixel.intelligentsearch.core.wellbeing.EventKind
import com.pixel.intelligentsearch.core.wellbeing.UsageEvent
import com.pixel.intelligentsearch.core.wellbeing.WellbeingRepository
import java.lang.ref.WeakReference
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One app's share of today's screen time. */
@Immutable
data class ScreenTimeApp(val packageName: String, val label: String, val durationMs: Long)

/** Today's screen time so far: the total, and the apps that took the most of it. */
@Immutable
data class ScreenTimeReport(val totalMs: Long, val topApps: List<ScreenTimeApp>)

/**
 * Works out screen time from usage events the way Digital Wellbeing counts it, by the same rules as Settings'
 * Wellbeing tab ([DayCalculator.spans]), so the answer and the tab never disagree:
 *
 * - An app's activity counts from RESUMED until STOPPED or DESTROYED. A pause doesn't end it: a paused activity can
 *   still be on screen (behind a dialog or a see-through screen), and Digital Wellbeing counts it until it stops.
 * - An app already open when the events begin counts from the window's start; one still open counts up to now.
 * - The screen turning off, or the phone shutting down, ends whatever was showing. The phone starting up, or the
 *   screen coming on, while something is still open means the phone never logged what closed it: it ends at the last
 *   thing the phone logged before that moment, not hours later.
 * - The total is the time any counted app was on screen, so two apps side by side (split screen) count that time
 *   once, though each app's own time includes it.
 */
object ScreenTimeCalculator {
    /** The usage event kinds counted (UsageEvents.Event constants, so this stays testable off the phone). */
    const val RESUMED = EventKind.RESUMED
    const val PAUSED = EventKind.PAUSED
    const val STOPPED = EventKind.STOPPED
    const val ACTIVITY_DESTROYED = EventKind.ACTIVITY_DESTROYED
    const val SCREEN_INTERACTIVE = EventKind.SCREEN_ON
    const val SCREEN_NON_INTERACTIVE = EventKind.SCREEN_OFF
    const val DEVICE_SHUTDOWN = EventKind.SHUTDOWN
    const val DEVICE_STARTUP = EventKind.STARTUP

    class Event(val packageName: String, val type: Int, val timeMs: Long, val className: String? = null)

    /** Each counted app's foreground time, and the time any of them was on screen. */
    class Tally(val perApp: Map<String, Long>, val onScreenMs: Long)

    /**
     * Foreground time per package between [startMs] and [endMs], leaving out [excluded] packages (the home screen).
     * [eventsFromMs] is when [events] begin: read from before [startMs], an app open at the start shows its resume,
     * so a pause with none before it (an app handing over to its next screen) is nothing, not "open since the start".
     */
    fun perApp(
        events: List<Event>,
        startMs: Long,
        endMs: Long,
        excluded: Set<String> = emptySet(),
        eventsFromMs: Long = startMs
    ): Map<String, Long> = tally(events, startMs, endMs, { it !in excluded }, eventsFromMs).perApp

    /** [perApp] for the packages [counts] accepts, with the time any of them was on screen. */
    fun tally(
        events: List<Event>,
        startMs: Long,
        endMs: Long,
        counts: (String) -> Boolean,
        eventsFromMs: Long = startMs
    ): Tally = tallyOf(events.sortedBy { it.timeMs }.map { UsageEvent(it.packageName, it.type, it.timeMs, it.className) }, startMs, endMs, counts, eventsFromMs)

    /** [tally] for events as the phone gave them ([WellbeingRepository.readEvents]), in time order. */
    fun tallyOf(events: List<UsageEvent>, startMs: Long, endMs: Long, counts: (String) -> Boolean, eventsFromMs: Long): Tally {
        val spans = DayCalculator.spans(events, startMs, endMs, counts, eventsFromMs)
        val totals = HashMap<String, Long>()
        for (span in spans) totals.merge(span.key, span.length, Long::plus)
        return Tally(totals.filterValues { it > 0L }, mergedLength(spans.mapTo(ArrayList()) { longArrayOf(it.from, it.to) }))
    }

    /** How long [spans] cover, counting a stretch they share once. */
    private fun mergedLength(spans: MutableList<LongArray>): Long {
        spans.sortBy { it[0] }
        var total = 0L
        var from = Long.MIN_VALUE
        var to = Long.MIN_VALUE
        for ((start, end) in spans) {
            if (start > to) {
                if (to > from) total += to - from
                from = start
                to = end
            } else if (end > to) {
                to = end
            }
        }
        if (to > from) total += to - from
        return total
    }

    /**
     * The report for [perApp] durations: [totalMs] (by default their sum; [Tally.onScreenMs] counts time two apps
     * shared once) and the [top] longest, named by [label].
     */
    fun report(perApp: Map<String, Long>, top: Int = 5, totalMs: Long = perApp.values.sum(), label: (String) -> String?): ScreenTimeReport {
        val named = perApp.entries.sortedByDescending { it.value }
            .asSequence()
            .mapNotNull { (pkg, ms) -> label(pkg)?.let { ScreenTimeApp(pkg, it, ms) } }
            .take(top)
            .toList()
        return ScreenTimeReport(totalMs, named)
    }

    /** "3 hr 12 min", "45 min", "Under 1 min", in the app's one duration style ([Durations.minutes]). */
    fun formatDuration(ms: Long): String = Durations.minutes(ms)
}

/**
 * Today's screen time from Android's usage statistics, which needs Usage Access (the app asks for it for quick-app
 * suggestions too). Read on the phone only; nothing is sent anywhere. Blocking: call off the main thread.
 *
 * Snapshots are cached process-wide per application context with a short TTL ([CACHE_TTL_MS]) and invalidated on
 * day-boundary rollover, time-zone change, backward clock jump, or Usage Access revocation so repeated keystrokes
 * and separate callers ([com.pixel.intelligentsearch.feature.search.today.AndroidTodaySources], live answers) do not
 * re-query [UsageStatsManager] redundantly.
 */
class ScreenTimeRepository internal constructor(
    context: Context,
    private val zoneProvider: () -> ZoneId,
    private val readEvents: (UsageStatsManager, Long, Long) -> List<UsageEvent>
) {
    constructor(context: Context) : this(context, ZoneId::systemDefault, WellbeingRepository::readEvents)

    private val app: Context = context.applicationContext ?: context

    /** Whether Usage Access is granted (Wellbeing's check). */
    fun hasUsageAccess(): Boolean = WellbeingRepository.hasAccess(app)

    /** Drops any cached report for this application context so the next [today] call reads fresh usage events. */
    fun clearCache() {
        synchronized(cacheLock) {
            if (sharedCache?.app?.get() === app || sharedCache?.app?.get() == null) {
                sharedCache = null
            }
        }
    }

    /** Today's report, or null when Usage Access isn't granted. */
    fun today(nowMs: Long = System.currentTimeMillis()): ScreenTimeReport? {
        if (!hasUsageAccess()) {
            clearCache()
            return null
        }
        val zone = zoneProvider()
        val day = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        sharedCache?.takeIf { it.matches(app, day, zone, nowMs) }?.let { return it.report }

        return synchronized(cacheLock) {
            if (!hasUsageAccess()) {
                if (sharedCache?.app?.get() === app) sharedCache = null
                return@synchronized null
            }
            sharedCache?.takeIf { it.matches(app, day, zone, nowMs) }?.let { return@synchronized it.report }

            val usage = app.getSystemService(UsageStatsManager::class.java) ?: return@synchronized null
            val midnight = day.atStartOfDay(zone).toInstant().toEpochMilli()
            // Read from a day before midnight, so an app open at midnight shows its resume and a stray pause doesn't; from
            // the oldest of the phone's files that still holds records then, each event once (as Wellbeing reads them).
            val eventsFrom = midnight - LOOK_BACK_MS
            val events = runCatching { readEvents(usage, eventsFrom, nowMs) }.getOrNull() ?: return@synchronized null
            // The apps Wellbeing counts: those with an icon in the app drawer, less the home screen and system UI.
            val counts = WellbeingRepository.countedPackages(app)
            val tally = ScreenTimeCalculator.tallyOf(events, midnight, nowMs, counts, eventsFromMs = eventsFrom)
            val pm = app.packageManager
            val report = ScreenTimeCalculator.report(tally.perApp, totalMs = tally.onScreenMs) { pkg ->
                WellbeingRepository.labelOf(pm, pkg)
            }
            sharedCache = CachedReport(WeakReference(app), day, zone, nowMs, report)
            report
        }
    }

    private class CachedReport(
        val app: WeakReference<Context>,
        val day: LocalDate,
        val zone: ZoneId,
        val capturedAtMs: Long,
        val report: ScreenTimeReport
    ) {
        fun matches(targetApp: Context, targetDay: LocalDate, targetZone: ZoneId, nowMs: Long): Boolean =
            app.get() === targetApp &&
                day == targetDay &&
                zone == targetZone &&
                (nowMs - capturedAtMs) in 0L until CACHE_TTL_MS
    }

    companion object {
        private const val LOOK_BACK_MS = 24 * 60 * 60 * 1000L
        internal const val CACHE_TTL_MS = 20_000L
        private val cacheLock = Any()

        @Volatile
        private var sharedCache: CachedReport? = null

        /** Drops the process-wide cached screen-time snapshot. */
        fun clearSharedCache() {
            synchronized(cacheLock) { sharedCache = null }
        }
    }
}
