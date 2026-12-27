package com.pixel.intelligentsearch.core.wellbeing

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Process
import androidx.core.content.ContextCompat
import com.pixel.intelligentsearch.core.util.queryIntentActivitiesCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.lang.invoke.MethodHandle
import java.lang.invoke.MethodHandles
import java.lang.invoke.MethodType
import java.lang.ref.WeakReference
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** Everything the page shows: whole days from the summary and the phone's records, and today so far. */
class WellbeingData(
    val days: Map<LocalDate, DaySummary>,
    val today: LocalDate,
    /** Minutes since today's midnight. */
    val nowMin: Double,
    val labels: Map<String, String>,
    /** Whether this load read the phone's records from scratch (the first open). */
    val firstRead: Boolean,
    /** Time zone these days and [nowMin] were computed in. */
    val zone: ZoneId = ZoneId.systemDefault()
)

/**
 * Reads the phone's usage records (Usage Access) on the phone, keeps the page's daily summary up to date, and hands the
 * page its days. Everything runs off the main thread. The phone's records are read once per process (about 44,000
 * events for 10 days, 1.4 s on a Pixel 11, when days need working out again) and only the new ones after that; whole
 * days are kept in [HistoryStore], each checked against the phone's own totals before it is kept, so Week and Month
 * fill in over time. A day worked out by older rules ([DayCalculator.RULES]) is worked out again while the phone still
 * has its records. The page reads when it is opened; [WellbeingCatchUp] reads about once a day when it
 * isn't, so no day is lost to the phone letting its own records go.
 *
 * The phone keeps its records in files a day long and lets the oldest go after about 10 days. A Pixel 11 starts each
 * file 3 seconds before midnight; Android itself (the emulator, and phones that follow it) starts them at whatever
 * time of day it first began keeping records, 6:43 PM say. So the oldest day the records reach can hold only part of
 * that day: a day is whole only when the records begin by its midnight.
 */
class WellbeingRepository(context: Context) {
    private val app = context.applicationContext
    private val store = HistoryStore(File(app.filesDir, HistoryStore.FILE_NAME))

    fun hasAccess(): Boolean = hasAccess(app)

    /**
     * Brings the summary up to date and returns every day. [onProgress] hears (days read, days to read) while the phone's
     * records are read for the first time, which takes about a second. Null without Usage Access.
     */
    suspend fun load(
        nowMs: Long = System.currentTimeMillis(),
        forceRefresh: Boolean = false,
        onProgress: (Int, Int) -> Unit = { _, _ -> }
    ): WellbeingData? =
        withContext(Dispatchers.IO) {
            if (!hasAccess()) return@withContext null
            lock.withLock { loadLocked(nowMs, onProgress, forceRefresh = forceRefresh) }
        }

    /** Drops cached daily usage file metadata so the next load re-queries [UsageStatsManager]. */
    fun invalidatePhoneFilesCache() {
        phoneFilesCache = null
    }

    internal fun phoneFilesFetchedAtMs(): Long? = phoneFilesCache?.fetchedAtMs

    /**
     * Deletes the daily summary. Days the phone itself still keeps come back on the next load: the records read so far
     * are let go too, so that load reads everything the phone keeps again (READ_BACK_DAYS), not only what is new. (It
     * kept only today and yesterday's records in memory, so the days before them were lost for good.)
     */
    suspend fun clearHistory() = withContext(Dispatchers.IO) {
        lock.withLock {
            store.clear()
            stored = null
            cache = null
            phoneFilesCache = null
            labelsSynced = false
            shortAfterRead.clear()
        }
    }

    private fun loadLocked(
        nowMs: Long,
        onProgress: (Int, Int) -> Unit,
        retry: Boolean = true,
        forceRefresh: Boolean = false
    ): WellbeingData? {
        val zone = ZoneId.systemDefault()
        if (cachedZone != null && cachedZone != zone) {
            cache = null
            phoneFilesCache = null
            shortAfterRead.clear()
        }
        cachedZone = zone
        val today = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate()
        val todayStartMs = today.atStartOfDay(zone).toInstant().toEpochMilli()
        cache?.let { existing ->
            if (nowMs < existing.readTo || todayStartMs < existing.readFrom) {
                cache = null
                phoneFilesCache = null
                shortAfterRead.clear()
            }
        }
        val saved = stored ?: store.read().also { stored = it }
        // Only days before today can be whole. After a time zone or date change the summary can hold a "whole" day
        // that is today or later here: today is worked out again from the records instead of kept frozen, while entries
        // strictly after today are preserved so a backward clock jump (e.g. before NTP sync) never wipes history. The
        // entry for today itself is kept too, marked so the day is worked out again once it has really ended.
        val future = saved.days.filterKeys { it.isAfter(today) }
        val revisit = saved.days[today]
        val days = HashMap(saved.days.filterKeys { it.isBefore(today) })
        val keptBefore = days.keys.toSet()
        val labels = HashMap(saved.labels)

        val usage = app.getSystemService(UsageStatsManager::class.java) ?: return null
        val firstRead = days.isEmpty()
        val readBackFrom = today.minusDays(READ_BACK_DAYS)
        val known = cache
        val c: EventCache
        val fresh = known == null
        // The phone's own day-long files: where each read has to begin, and the phone's own totals to check whole days
        // against. Cached for a short TTL ([PHONE_FILES_TTL_MS]) to skip repeat Binder IPCs on minute-by-minute ticks
        // while still picking up mid-day usage file rollovers, clock jumps, day/zone changes, and manual refreshes.
        val filesFrom = if (known == null) {
            readBackFrom.minusDays(1)
        } else {
            minOf(today.minusDays(2), Instant.ofEpochMilli(known.readTo - OVERLAP_MS).atZone(zone).toLocalDate())
        }
        val needsPastDayCheck = known != null && hasRetryablePastDay(known, days, today, zone)
        val cachedFiles = phoneFilesCache?.takeIf {
            known != null &&
                !needsPastDayCheck &&
                !forceRefresh &&
                it.day == today &&
                it.zone == zone &&
                !it.fromDate.isAfter(filesFrom) &&
                nowMs >= it.fetchedAtMs &&
                nowMs - it.fetchedAtMs < PHONE_FILES_TTL_MS
        }
        val usedCachedFiles = cachedFiles != null
        var files = if (cachedFiles != null) {
            cachedFiles.files
        } else {
            phoneFiles(usage, filesFrom.atStartOfDay(zone).toInstant().toEpochMilli(), nowMs).also { fetched ->
                phoneFilesCache = if (fetched.isNotEmpty()) PhoneFilesCache(today, zone, filesFrom, nowMs, fetched) else null
            }
        }
        if (known == null) {
            // Read the phone's records a day at a time, so the page can show its progress: from the first day the phone
            // still holds whole that the summary lacks, holds in part, or worked out by older rules (and the day before
            // it, for its night); with nothing to redo, from yesterday.
            val recordsFrom = files.firstOrNull()?.begin
            val firstWhole = recordsFrom?.let { firstWholeDay(it, zone) } ?: readBackFrom
            val redo = generateSequence(maxOf(readBackFrom, firstWhole)) { it.plusDays(1) }.takeWhile { it.isBefore(today) }
                .firstOrNull { d -> days[d].let { it == null || !it.complete || it.rules < DayCalculator.RULES } }
            val from = maxOf(readBackFrom, (redo ?: today).minusDays(1))
            val chunks = generateSequence(from) { it.plusDays(1) }.takeWhile { !it.isAfter(today) }.toList()
            val events = ArrayList<UsageEvent>()
            chunks.forEachIndexed { i, day ->
                val a = day.atStartOfDay(zone).toInstant().toEpochMilli()
                val b = if (day == today) nowMs else day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
                read(usage, readBegin(files, a), a, b, events)
                onProgress(i + 1, chunks.size)
            }
            dedupe(events)
            val readFrom = from.atStartOfDay(zone).toInstant().toEpochMilli()
            // When the phone's records begin: the start of its oldest file of days, or failing that its oldest event.
            val begin = recordsFrom ?: events.firstOrNull()?.timeMs ?: nowMs
            c = EventCache(events, readFrom, nowMs, begin)
            cache = c
            // A summary saved by version 1 took the oldest day the records reached as a whole day. Where the phone's
            // files don't start at midnight that day held only part of one: the first day of each run of saved days is
            // let go (the days after it were read whole). Where they do start at midnight the days were whole, except a
            // first day made of the 3 seconds before one: a first day with under a minute on screen goes too.
            if (saved.version < 2) {
                val whole = atMidnight(begin, zone)
                days.keys.filter { !days.containsKey(it.minusDays(1)) && (!whole || days.getValue(it).totalSec < 60) }.forEach { days.remove(it) }
            }
        } else {
            c = known
            // Read again from a little before the last read: an event logged late with an earlier time isn't missed.
            // Truncate via binary search and sort/dedupe only the new tail slice in O(Delta log Delta).
            val from = c.readTo - OVERLAP_MS
            val cut = lowerBound(c.events, from)
            if (cut < c.events.size) c.events.subList(cut, c.events.size).clear()
            val delta = ArrayList<UsageEvent>()
            val initialBegin = readBegin(files, from)
            read(usage, initialBegin, from, nowMs, delta)
            // If an incremental read using cached daily file metadata came back empty after a gap, re-query the
            // phone's file list immediately in case Android rolled over to a new daily usage file mid-day.
            if (delta.isEmpty() && usedCachedFiles && nowMs - c.readTo >= MIDDAY_ROLLOVER_CHECK_MS) {
                val refreshed = phoneFiles(usage, filesFrom.atStartOfDay(zone).toInstant().toEpochMilli(), nowMs)
                phoneFilesCache = if (refreshed.isNotEmpty()) PhoneFilesCache(today, zone, filesFrom, nowMs, refreshed) else null
                files = refreshed
                val refreshedBegin = readBegin(files, from)
                if (refreshedBegin != initialBegin) {
                    read(usage, refreshedBegin, from, nowMs, delta)
                }
            }
            if (delta.isNotEmpty()) {
                dedupe(delta)
                appendDeduped(c.events, delta)
            }
            c.readTo = nowMs
        }
        val events = c.events

        // From when the records are whole: where this process began reading them, or, where the phone has already let
        // older days go, the moment its own records begin (partway through a day: that day is not a whole one).
        val coverFrom = maxOf(c.readFrom, c.recordsFrom)
        val counts = countedPackages(app)
        var d = Instant.ofEpochMilli(coverFrom).atZone(zone).toLocalDate()
        var redone = false
        var checked = 0
        val short = ArrayList<LocalDate>()
        val updatedDays = ArrayList<DaySummary>()
        while (!d.isAfter(today)) {
            val have = days[d]
            if (have == null || !have.complete || have.rules < DayCalculator.RULES || d == today) {
                val starts = hourStarts(d, zone)
                val from = maxOf(d.minusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), coverFrom)
                // From a day before, to now: an app still open at midnight is checked against what came after it.
                val slice = events.subList(lowerBound(events, from), events.size)
                if (slice.isNotEmpty()) {
                    val dayStart = starts[0]
                    val epochDay = d.toEpochDay()
                    val summary = DayCalculator.compute(d, slice, starts, nowMs, from, counts) { t ->
                        // The time on the clock, as minutes from this day's midnight: right on a day the clocks change too.
                        if (t == dayStart) 0 else Instant.ofEpochMilli(t).atZone(zone).let {
                            ((it.toLocalDate().toEpochDay() - epochDay) * 1440 + it.toLocalTime().toSecondOfDay() / 60).toInt()
                        }
                    }
                    // A past day is kept only whole: one the records cover in part would read as a light day. Before it
                    // is kept, it is checked against the phone's own totals for it: well short of them, some of its
                    // records weren't read. Such a day is shown but not taken as whole, so it is never kept in the
                    // summary (a whole day kept before stays as it was), and every load works it out again; the
                    // records are read from the phone again too.
                    var keep = summary
                    if (summary.complete && d.isBefore(today)) {
                        val off = shortOfPhone(summary, files, counts, zone)
                        if (off != null) checked++
                        if (off == true) {
                            short += d
                            keep = summary.notWhole()
                        }
                    }
                    if (summary.complete || d == today) {
                        if (keep.complete || d == today || have == null || !have.complete) {
                            if (have != null && d != today) redone = true
                            days[d] = keep
                            updatedDays += keep
                        }
                    }
                }
            }
            d = d.plusDays(1)
        }
        if (short.isNotEmpty() && !fresh && retry && !shortAfterRead.containsAll(short)) {
            // What was kept from earlier reads has a hole: read again from the phone, from the day before the short one.
            // A day still short after a whole read of the phone's records isn't read again in this process (the page
            // loads every minute); it stays not whole, and a later process reads it again.
            cache = null
            phoneFilesCache = null
            return loadLocked(nowMs, onProgress, retry = false, forceRefresh = true)
        }
        if (fresh) shortAfterRead += short
        if (fresh) {
            // Nothing about the person: how much was read, from when, whether the phone gave each screen's id, and how
            // many whole days matched the phone's own totals.
            android.util.Log.i(
                "Wellbeing",
                "Read ${events.size} events; records begin ${Instant.ofEpochMilli(c.recordsFrom)}; screen ids ${instanceId != null}; " +
                    "checked $checked days, ${short.size} short"
            )
        }

        // Names for every app shown; an app removed since keeps the name it had.
        // Scan all historical days once per process (or after a failed save); incremental loads only check newly computed days.
        val pm = app.packageManager
        val labelDays = if (fresh || !labelsSynced) days.values else updatedDays
        for (day in labelDays) {
            for (key in day.apps.keys) {
                if (key in labels) continue
                labels[key] = labelOf(pm, key) ?: continue
            }
            val first = day.firstApp
            if (first != null && first !in labels) {
                labelOf(pm, first)?.let { labels[first] = it }
            }
        }
        // Gemini's activities inside the Google app are Gemini even when the Gemini app isn't installed.
        labels.putIfAbsent(Attribution.GEMINI, "Gemini")

        // Saved only when there is something new to save (a day that ended or was worked out again, a new app's name, a
        // repaired file): the page reads the records every minute while it is open.
        var wroteOk = true
        val whole = days.filterValues { it.complete && it.date.isBefore(today) }
        val markRevisit = revisit != null && revisit.rules >= DayCalculator.RULES
        if (saved.changed || saved.version < HistoryStore.VERSION || redone || markRevisit || whole.keys != keptBefore || labels != saved.labels) {
            val toSave = if (future.isEmpty()) whole else whole + future
            val again = revisit?.stale()
            // A save that fails (no space left) costs nothing shown now; keep `stored` unchanged so the next load retries.
            if (runCatching { store.write(toSave.values, labels, today, again) }.isSuccess) {
                stored = HistoryStore.Contents(if (again == null) toSave else toSave + (today to again), labels)
                labelsSynced = true
            } else {
                labelsSynced = false
                wroteOk = false
            }
        } else {
            labelsSynced = true
        }

        // Keep only what today and yesterday still need in memory (retain older events if saving failed so next load retries).
        if (wroteOk) {
            val keepFrom = today.minusDays(2).atStartOfDay(zone).toInstant().toEpochMilli()
            if (c.readFrom < keepFrom) {
                val drop = lowerBound(c.events, keepFrom)
                if (drop > 0) c.events.subList(0, drop).clear()
                c.readFrom = keepFrom
            }
        }
        val nowMin = Instant.ofEpochMilli(nowMs).atZone(zone).toLocalTime().toSecondOfDay() / 60.0
        return WellbeingData(days, today, nowMin, labels, firstRead, zone)
    }

    /**
     * Whether [day] adds up to well under the phone's own totals for it (by more than 10 minutes or 5%): some of its
     * records weren't read. Each app's own time is what the phone totals, so split screen counts in both. Null where the
     * phone's files don't line up with the day (they start partway through days on some phones): it can't be told.
     */
    private fun shortOfPhone(day: DaySummary, files: List<PhoneFile>, counts: (String) -> Boolean, zone: ZoneId): Boolean? {
        val start = day.date.atStartOfDay(zone).toInstant().toEpochMilli()
        val end = day.date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val its = files.filter { minOf(it.end, end) - maxOf(it.begin, start) > ALIGN_MS }
        if (its.isEmpty() || its.any { it.begin < start - ALIGN_MS || it.end > end + ALIGN_MS }) return null
        val phoneSec = its.sumOf { f -> f.visibleMs.entries.sumOf { (pkg, ms) -> if (counts(pkg)) ms else 0L } } / 1000
        val ours = day.apps.values.sumOf { it.totalSec.toLong() }
        return ours < phoneSec - maxOf(600L, phoneSec / 20)
    }

    /**
     * Whether any past day covered from midnight in [known] is still missing, incomplete, or computed under older
     * rules (and not already marked short after a full read), so [shortOfPhone] needs fresh daily files.
     */
    private fun hasRetryablePastDay(
        known: EventCache,
        days: Map<LocalDate, DaySummary>,
        today: LocalDate,
        zone: ZoneId
    ): Boolean {
        val coverFrom = maxOf(known.readFrom, known.recordsFrom)
        var d = Instant.ofEpochMilli(coverFrom).atZone(zone).toLocalDate()
        while (d.isBefore(today)) {
            val have = days[d]
            val canBeWhole = coverFrom <= d.atStartOfDay(zone).toInstant().toEpochMilli() + WHOLE_DAY_SLACK_MS
            if (canBeWhole && (have == null || !have.complete || have.rules < DayCalculator.RULES) && d !in shortAfterRead) {
                return true
            }
            d = d.plusDays(1)
        }
        return false
    }

    /** [recordsFrom]: when the phone's own records begin, as found at the first read. */
    private class EventCache(val events: ArrayList<UsageEvent>, var readFrom: Long, var readTo: Long, val recordsFrom: Long)

    /** Cached daily [PhoneFile]s with a short TTL so mid-day usage file rollovers are detected promptly. */
    private class PhoneFilesCache(
        val day: LocalDate,
        val zone: ZoneId,
        val fromDate: LocalDate,
        val fetchedAtMs: Long,
        val files: List<PhoneFile>
    )

    /** One of the phone's day-long files: when it begins, its last record, and its apps' time on screen. */
    internal class PhoneFile(val begin: Long, val end: Long, val visibleMs: Map<String, Long>)

    companion object {
        /** Whether Usage Access is granted: Wellbeing and the screen-time answers both need it. */
        fun hasAccess(context: Context): Boolean {
            val appOps = context.getSystemService(AppOpsManager::class.java) ?: return false
            val mode = appOps.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), context.packageName)
            return if (mode == AppOpsManager.MODE_DEFAULT) {
                context.checkSelfPermission(android.Manifest.permission.PACKAGE_USAGE_STATS) == PackageManager.PERMISSION_GRANTED
            } else mode == AppOpsManager.MODE_ALLOWED
        }

        /**
         * Which packages count, here and in the screen-time answers. Like Digital Wellbeing, only apps with an icon in
         * the app drawer: not the home screen, the system UI or the charging screen saver (an hour a day on a Pixel
         * under a system app with no icon). An app list that can't be read leaves out only the home screen and system UI.
         */
        fun countedPackages(context: Context): (String) -> Boolean {
            val app = context.applicationContext ?: context
            countedCache?.let { cached ->
                if (cached.app.get() === app) return cached.predicate
            }
            return synchronized(countedLock) {
                countedCache?.let { cached ->
                    if (cached.app.get() === app) return@synchronized cached.predicate
                }
                val pm = app.packageManager
                val home = runCatching { pm.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName }.getOrNull()
                val excluded = setOfNotNull(home, "com.android.systemui")
                val withIcons = runCatching {
                    pm.queryIntentActivitiesCompat(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER))
                        .mapTo(HashSet()) { it.activityInfo.packageName }
                }.getOrDefault(emptySet())
                val predicate: (String) -> Boolean =
                    if (withIcons.isEmpty()) { pkg -> pkg !in excluded } else { pkg -> pkg in withIcons && pkg !in excluded }
                if (withIcons.isNotEmpty()) {
                    ensurePackageReceiver(app)
                    countedCache = CountedCache(WeakReference(app), predicate)
                }
                predicate
            }
        }

        private fun ensurePackageReceiver(app: Context) {
            if (packageReceiverApp?.get() === app) return
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) {
                    synchronized(countedLock) { countedCache = null }
                }
            }
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addDataScheme("package")
            }
            runCatching {
                ContextCompat.registerReceiver(app, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
                packageReceiverApp = WeakReference(app)
            }
        }

        /**
         * The phone's usage events from [from] to [to], as Wellbeing reads them: from the oldest of the phone's day-long
         * files that still holds records after [from] (a read starting exactly at [from] can miss a whole file), each
         * event once. Screen time answers read today this way too, so both count the same day the same way.
         */
        fun readEvents(usage: UsageStatsManager, from: Long, to: Long): List<UsageEvent> {
            val files = phoneFiles(usage, from - DAY_MS, to)
            val out = ArrayList<UsageEvent>()
            read(usage, readBegin(files, from), from, to, out)
            dedupe(out)
            return out
        }

        /**
         * The events Wellbeing uses from [keepFrom] to [to], added to [out], read from the phone from [begin] (at or before
         * [keepFrom], see [readBegin]).
         */
        internal fun read(usage: UsageStatsManager, begin: Long, keepFrom: Long, to: Long, out: MutableList<UsageEvent>) {
            val raw = runCatching { usage.queryEvents(begin, to) }.getOrNull() ?: return
            val e = UsageEvents.Event()
            while (raw.hasNextEvent()) {
                raw.getNextEvent(e)
                if (e.timeStamp < keepFrom) continue
                when (e.eventType) {
                    EventKind.RESUMED, EventKind.PAUSED, EventKind.STOPPED, EventKind.ACTIVITY_DESTROYED ->
                        e.packageName?.let { out += UsageEvent(it, e.eventType, e.timeStamp, e.className, instanceOf(e)) }
                    EventKind.NOTIFICATION ->
                        e.packageName?.let { out += UsageEvent(it, e.eventType, e.timeStamp, e.className) }
                    EventKind.SCREEN_ON, EventKind.SCREEN_OFF, EventKind.KEYGUARD_HIDDEN, EventKind.KEYGUARD_SHOWN,
                    EventKind.SHUTDOWN, EventKind.STARTUP ->
                        out += UsageEvent(e.packageName.orEmpty(), e.eventType, e.timeStamp, e.className)
                }
            }
        }

        /**
         * The phone's day-long files of records between [from] and [to], oldest first: each one's start, its last record,
         * and its apps' own time on screen (milliseconds by package).
         */
        internal fun phoneFiles(usage: UsageStatsManager, from: Long, to: Long): List<PhoneFile> =
            runCatching { usage.queryUsageStats(UsageStatsManager.INTERVAL_DAILY, from, to) }.getOrNull().orEmpty()
                .filter { it.firstTimeStamp > 0 }
                .groupBy { it.firstTimeStamp }
                .map { (begin, list) ->
                    val visible = HashMap<String, Long>()
                    list.forEach { visible.merge(it.packageName, it.totalTimeVisible, Long::plus) }
                    PhoneFile(begin, list.maxOf { it.lastTimeStamp }, visible)
                }
                .sortedBy { it.begin }

        /** Ten days back plus the day before them: the phone keeps about 10 days. */
        private const val READ_BACK_DAYS = 11L
        private const val OVERLAP_MS = 5_000L
        private const val DAY_MS = 24 * 3_600_000L
        /** How far a file may start before a day, or end after it, and still be that day's (a Pixel's start 3 s before). */
        private const val ALIGN_MS = 10 * 60_000L
        /** Matches DayCalculator's midnight slack for deciding whether cached records can make a past day whole. */
        private const val WHOLE_DAY_SLACK_MS = 5 * 60_000L
        /** Maximum age of [phoneFilesCache] before re-querying UsageStatsManager for mid-day file rollovers. */
        internal const val PHONE_FILES_TTL_MS = 5 * 60_000L
        /** Gap after which an empty incremental read triggers an immediate rollover check against UsageStatsManager. */
        private const val MIDDAY_ROLLOVER_CHECK_MS = 60_000L

        /**
         * Where a read of the records from [t] has to begin. The phone answers a read from its newest file that starts
         * at or before the read's start, and nothing older. Its files usually follow one another, but one can start
         * later than an older one still runs: on a Pixel 11 a file dated midnight was opened at 10:39 AM, while the one
         * dated 3 seconds before midnight held everything up to then, and a read from midnight got only the newer file.
         * So a read begins at the oldest file that still holds records after [t]; where that is the newest one anyway
         * (the usual case), at [t] itself; and with no files to go by, a day before.
         */
        private fun readBegin(files: List<PhoneFile>, t: Long): Long {
            if (files.isEmpty()) return t - DAY_MS
            val newest = files.filter { it.begin <= t }.maxOfOrNull { it.begin } ?: return t
            val oldest = files.filter { it.begin <= t && it.end > t }.minOfOrNull { it.begin } ?: return t
            return if (oldest < newest) oldest else t
        }

        /** The first day the phone's records, beginning at [recordsFrom], hold from its midnight (within 5 minutes). */
        private fun firstWholeDay(recordsFrom: Long, zone: ZoneId): LocalDate {
            val d = Instant.ofEpochMilli(recordsFrom - 5 * 60_000L).atZone(zone).toLocalDate()
            return if (d.atStartOfDay(zone).toInstant().toEpochMilli() + 5 * 60_000L >= recordsFrom) d else d.plusDays(1)
        }

        private fun sameEvent(a: UsageEvent, b: UsageEvent): Boolean =
            a.type == b.type && a.packageName == b.packageName && a.className == b.className && a.instance == b.instance

        /**
         * Sorts [events] by time and drops exact repeats (the same moment, kind, app, screen class and screen): a read
         * across two of the phone's files could return an event twice, and its own files hold a few twice too.
         */
        private fun dedupe(events: ArrayList<UsageEvent>) {
            events.sortBy { it.timeMs }
            var w = 0
            for (r in events.indices) {
                val e = events[r]
                var dup = false
                var k = w - 1
                while (k >= 0 && events[k].timeMs == e.timeMs) {
                    if (sameEvent(events[k], e)) { dup = true; break }
                    k--
                }
                if (!dup) events[w++] = e
            }
            if (w < events.size) events.subList(w, events.size).clear()
        }

        /**
         * Appends sorted, deduplicated [delta] onto sorted, deduplicated [base], deduplicating any timestamp overlap
         * at the seam in O(Delta). Falls back to a full [dedupe] only if timestamps were non-monotonic.
         */
        private fun appendDeduped(base: ArrayList<UsageEvent>, delta: List<UsageEvent>) {
            if (delta.isEmpty()) return
            if (base.isEmpty()) {
                base.addAll(delta)
                return
            }
            val seamTime = base[base.lastIndex].timeMs
            val firstNewTime = delta[0].timeMs
            if (firstNewTime > seamTime) {
                base.addAll(delta)
                return
            }
            if (firstNewTime < seamTime) {
                base.addAll(delta)
                dedupe(base)
                return
            }
            var seamStart = base.lastIndex
            while (seamStart > 0 && base[seamStart - 1].timeMs == seamTime) seamStart--
            val baseEnd = base.size
            var i = 0
            while (i < delta.size && delta[i].timeMs == seamTime) {
                val e = delta[i]
                var dup = false
                for (k in seamStart until baseEnd) {
                    if (sameEvent(base[k], e)) { dup = true; break }
                }
                if (!dup) base.add(e)
                i++
            }
            if (i < delta.size) base.addAll(delta.subList(i, delta.size))
        }

        private class CountedCache(val app: WeakReference<Context>, val predicate: (String) -> Boolean)

        /**
         * Drops volatile in-memory usage event caches under system memory pressure so the OS can reclaim
         * several megabytes of cached [UsageEvent]s without discarding persisted [HistoryStore] summaries.
         */
        internal fun trimMemory() {
            cache = null
            phoneFilesCache = null
            synchronized(countedLock) { countedCache = null }
        }

        // One copy per process: the page opens and closes many times; the records are read once.
        @Volatile private var cache: EventCache? = null
        @Volatile private var stored: HistoryStore.Contents? = null
        /** Cached daily PhoneFiles with short TTL (written under [lock], invalidated via [invalidatePhoneFilesCache]). */
        @Volatile private var phoneFilesCache: PhoneFilesCache? = null
        /** Whether all historical days in [stored] have already had their app labels resolved (under [lock]). */
        private var labelsSynced: Boolean = false
        /** Time zone [cache] and [shortAfterRead] were computed for (under [lock]). */
        private var cachedZone: ZoneId? = null
        /** Past days found short of the phone's own totals right after a whole read of its records (under [lock]). */
        private val shortAfterRead = HashSet<LocalDate>()
        private val lock = Mutex()
        private val countedLock = Any()
        @Volatile private var countedCache: CountedCache? = null
        private var packageReceiverApp: WeakReference<Context>? = null

        /**
         * The phone's own id for the screen an event is about. Android logs one with every activity event, and reads it
         * out through a method that isn't in the public SDK: where it can't be reached the id is 0, and the day is
         * worked out from class names instead ([DayCalculator]).
         */
        private val instanceId: MethodHandle? = runCatching {
            MethodHandles.lookup()
                .unreflect(UsageEvents.Event::class.java.getMethod("getInstanceId"))
                .asType(MethodType.methodType(Int::class.java, UsageEvents.Event::class.java))
        }.getOrNull()

        private fun instanceOf(e: UsageEvents.Event): Int {
            val handle = instanceId ?: return 0
            return try {
                // Non-safe cast to Int lets Kotlin emit an unboxed (Event)I polymorphic call with zero Integer boxing.
                handle.invoke(e) as Int
            } catch (_: Throwable) {
                0
            }
        }

        fun labelOf(pm: PackageManager, key: String): String? =
            runCatching { pm.getApplicationLabel(pm.getApplicationInfo(key, 0)).toString() }.getOrNull()
                ?: AiApps.assistants[key] ?: AiApps.companions[key]

        /** The 25 boundaries of [date]'s hours in [zone] (a day with a clock change has a long or short hour). */
        fun hourStarts(date: LocalDate, zone: ZoneId): LongArray = LongArray(25) { h ->
            if (h == 24) date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
            else date.atTime(LocalTime.of(h, 0)).atZone(zone).toInstant().toEpochMilli()
        }

        /** Whether [t] is within 5 minutes of a midnight in [zone]: where a phone that keeps whole days starts its files. */
        private fun atMidnight(t: Long, zone: ZoneId): Boolean =
            Instant.ofEpochMilli(t).atZone(zone).toLocalTime().toSecondOfDay().let { it <= 300 || it >= 86_400 - 300 }

        private fun lowerBound(events: List<UsageEvent>, t: Long): Int {
            var lo = 0
            var hi = events.size
            while (lo < hi) {
                val mid = (lo + hi) ushr 1
                if (events[mid].timeMs < t) lo = mid + 1 else hi = mid
            }
            return lo
        }
    }
}
