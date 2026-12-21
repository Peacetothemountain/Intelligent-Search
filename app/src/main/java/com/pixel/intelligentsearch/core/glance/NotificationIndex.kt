package com.pixel.intelligentsearch.core.glance

import android.app.Notification
import android.app.PendingIntent
import androidx.compose.runtime.Immutable
import com.pixel.intelligentsearch.core.search.QueryNormalizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/**
 * What the notification index keeps of one notification: the words it shows and what tapping it does.
 * [chronometer] is set for a clock app's running timer or stopwatch. [newest] is what it says now: a conversation's
 * newest message, where [text] holds its last few for search, or else all of [text]. [dismissedAt] is non-null
 * when the notification was dismissed and retained in the optional 24-hour in-memory recall buffer.
 */
@Immutable
data class IndexedNotification(
    val key: String,
    val packageName: String,
    val appLabel: String,
    val title: String,
    val text: String,
    val postedAt: Long,
    val category: String? = null,
    val contentIntent: PendingIntent? = null,
    val chronometer: Chronometer? = null,
    val newest: String = text,
    val dismissedAt: Long? = null,
    /** True when posted as an ongoing/foreground-service or progress-bar notification (excluded from dismissed recall). */
    val isOngoingOrProgress: Boolean = false,
    /** False for Work/Clone profile notifications (never retained in dismissed recall and purged if that profile pauses). */
    val isPersonalProfile: Boolean = true,
    /** Profile that posted this notification (null for default/personal test entries), used for per-profile sync purging. */
    val userHandle: android.os.UserHandle? = null,
    /** Live inline reply capability extracted from Notification.Action RemoteInput (always null on dismissed recall entries). */
    val replyAction: ReplyAction? = null,
    /** Safe non-destructive triage actions (Mark as read, Archive) extracted from live Notification.Actions. */
    val triageActions: List<QuickAction> = emptyList(),
    /** Whether the user can dismiss this notification from the shade (false on ongoing/recalled entries). */
    val isClearable: Boolean = true,
    /** Optional normalized sender identity hint (`mailto:...` / `tel:...`) from Notification Person metadata (in-memory only). */
    val senderUriHint: String = ""
) {
    /** Whether this entry comes from the in-memory dismissed-notification recall buffer rather than the active shade. */
    val isDismissed: Boolean get() = dismissedAt != null
    /** A running chronometer: a timer counting down to [baseTime], or a stopwatch counting up from it (wall clock). */
    @Immutable
    data class Chronometer(val countDown: Boolean, val baseTime: Long)

    /** Inline RemoteInput reply capability for a live notification (never persisted to disk). */
    @Immutable
    data class ReplyAction(
        val label: String,
        val pendingIntent: PendingIntent,
        val resultKey: String,
        val choices: List<String> = emptyList(),
        val allowFreeFormInput: Boolean = true
    )

    /** Safe non-destructive triage action on a live notification. */
    enum class QuickActionKind { MARK_READ, ARCHIVE }

    @Immutable
    data class QuickAction(
        val label: String,
        val kind: QuickActionKind,
        val pendingIntent: PendingIntent
    )

    /** The text search looks through, normalized once when the entry is made, as every other result is. */
    internal val searchable: String = QueryNormalizer.normalize("$title\n$text\n$appLabel")
    internal val foldedTitle: String = QueryNormalizer.normalize(title)
}

/**
 * The phone's active notifications, held in memory only so typed searches can find them: never written to disk,
 * preferences, the database or backups, and gone with the process. Filled by [NotificationAccessListener] while the
 * user has Search Your Notifications on and notification access granted, and cleared the moment either goes.
 */
@Singleton
class NotificationIndex @Inject constructor() {

    /** Serializes all active/dismissed transitions and purges so markDismissed can never resurrect cleared/revoked entries. */
    private val stateLock = Any()
    private val _entries = MutableStateFlow<List<IndexedNotification>>(emptyList())
    private val _dismissed = MutableStateFlow<List<IndexedNotification>>(emptyList())
    private val dismissedSeq = java.util.concurrent.atomic.AtomicLong(0L)

    /** The active indexed notifications, newest first. */
    val entries: StateFlow<List<IndexedNotification>> = _entries.asStateFlow()

    /** Recently dismissed notifications kept strictly in memory (up to 24 hours), newest dismissed first. */
    val dismissed: StateFlow<List<IndexedNotification>> = _dismissed.asStateFlow()

    /** Adds [entry] or replaces the one with the same key (an updated notification), maintaining descending [postedAt] order in O(N). */
    fun post(entry: IndexedNotification) {
        synchronized(stateLock) {
            _entries.update { current ->
                val next = ArrayList<IndexedNotification>((current.size + 1).coerceAtMost(MAX_ENTRIES))
                var inserted = false
                for (item in current) {
                    if (item.key == entry.key) continue
                    if (!inserted && entry.postedAt >= item.postedAt) {
                        next.add(entry)
                        inserted = true
                        if (next.size >= MAX_ENTRIES) break
                    }
                    next.add(item)
                    if (next.size >= MAX_ENTRIES) break
                }
                if (!inserted && next.size < MAX_ENTRIES) {
                    next.add(entry)
                }
                next
            }
        }
    }

    fun remove(key: String) {
        synchronized(stateLock) {
            _entries.update { current ->
                if (current.none { it.key == key }) current else current.filterNot { it.key == key }
            }
        }
    }

    /**
     * Removes [key] from active notifications and, if eligible, retains it in the bounded 24-hour
     * in-memory [dismissed] buffer (skipping ongoing timers/media/progress/service badges).
     */
    fun markDismissed(
        key: String,
        nowMs: Long = System.currentTimeMillis(),
        retentionMs: Long = DISMISSED_RETENTION_MS
    ) {
        synchronized(stateLock) {
            val current = _entries.value
            val entry = current.firstOrNull { it.key == key } ?: return
            _entries.value = current.filterNot { it.key == key }
            if (!isRecallable(entry)) return
            val cutoff = nowMs - retentionMs
            val dismissedEntry = entry.copy(
                key = "dismissed_${entry.packageName}_${dismissedSeq.incrementAndGet()}",
                dismissedAt = nowMs,
                replyAction = null,
                triageActions = emptyList(),
                isClearable = false,
                senderUriHint = ""
            )
            val prevDismissed = _dismissed.value
            val next = ArrayList<IndexedNotification>((prevDismissed.size + 1).coerceAtMost(MAX_DISMISSED_ENTRIES))
            next.add(dismissedEntry)
            for (item in prevDismissed) {
                if (next.size >= MAX_DISMISSED_ENTRIES) break
                val ts = item.dismissedAt ?: item.postedAt
                if (ts < cutoff) continue
                // Collapse duplicate dismissals of the same message from the same app.
                if (item.packageName == dismissedEntry.packageName &&
                    item.title == dismissedEntry.title &&
                    item.text == dismissedEntry.text
                ) continue
                next.add(item)
            }
            _dismissed.value = next
        }
    }

    /** Drops any recalled dismissed notifications older than [retentionMs]. */
    fun pruneExpiredDismissed(
        nowMs: Long = System.currentTimeMillis(),
        retentionMs: Long = DISMISSED_RETENTION_MS
    ) {
        synchronized(stateLock) {
            val cutoff = nowMs - retentionMs
            _dismissed.update { current ->
                if (current.none { (it.dismissedAt ?: it.postedAt) < cutoff }) current
                else current.filter { (it.dismissedAt ?: it.postedAt) >= cutoff }
            }
        }
    }

    /** Clears only the in-memory dismissed-notification buffer without touching active notifications. */
    fun clearDismissed() {
        synchronized(stateLock) {
            _dismissed.value = emptyList()
        }
    }

    /** Removes every indexed active and dismissed notification belonging to [packageName]. */
    fun removePackage(packageName: String) {
        synchronized(stateLock) {
            _entries.update { current ->
                if (current.none { it.packageName == packageName }) current
                else current.filterNot { it.packageName == packageName }
            }
            _dismissed.update { current ->
                if (current.none { it.packageName == packageName }) current
                else current.filterNot { it.packageName == packageName }
            }
        }
    }

    /** Removes every indexed active and dismissed notification belonging to any package in [packages]. */
    fun removePackages(packages: Set<String>) {
        if (packages.isEmpty()) return
        synchronized(stateLock) {
            _entries.update { current ->
                if (current.none { it.packageName in packages }) current
                else current.filterNot { it.packageName in packages }
            }
            _dismissed.update { current ->
                if (current.none { it.packageName in packages }) current
                else current.filterNot { it.packageName in packages }
            }
        }
    }

    /** Removes every indexed active and dismissed notification matching [predicate]. */
    fun removeWhere(predicate: (IndexedNotification) -> Boolean) {
        synchronized(stateLock) {
            _entries.update { current ->
                if (current.none(predicate)) current else current.filterNot(predicate)
            }
            _dismissed.update { current ->
                if (current.none(predicate)) current else current.filterNot(predicate)
            }
        }
    }

    /** Replaces everything with [entries], as when the listener connects and reads what is already showing. */
    fun replaceAll(entries: List<IndexedNotification>) {
        synchronized(stateLock) {
            _entries.value = entries.distinctBy { it.key }.sortedByDescending { it.postedAt }.take(MAX_ENTRIES)
        }
    }

    /** Forgets every notification (active and dismissed): access revoked, opt-in off, or listener disconnected. */
    fun clear() {
        synchronized(stateLock) {
            _entries.value = emptyList()
            _dismissed.value = emptyList()
        }
    }

    companion object {
        /** More than a phone shows at once; a flood from one app can't grow the index without bound. */
        const val MAX_ENTRIES = 200
        const val MAX_DISMISSED_ENTRIES = 100
        const val DISMISSED_RETENTION_MS = 24L * 60L * 60L * 1000L
        const val DEFAULT_LIMIT = 4
        const val RECALL_LIMIT = 5
        /** Queries shorter than this match nearly every notification, so they show none. */
        const val MIN_QUERY_LENGTH = 2

        private val NON_RECALLABLE_CATEGORIES = setOf(
            Notification.CATEGORY_TRANSPORT,
            Notification.CATEGORY_PROGRESS,
            Notification.CATEGORY_SERVICE,
            Notification.CATEGORY_STATUS,
            Notification.CATEGORY_SYSTEM,
            Notification.CATEGORY_CALL,
            Notification.CATEGORY_NAVIGATION,
            Notification.CATEGORY_LOCATION_SHARING,
            Notification.CATEGORY_STOPWATCH
        )

        internal fun isRecallable(entry: IndexedNotification): Boolean {
            if (!entry.isPersonalProfile) return false
            if (entry.isOngoingOrProgress) return false
            if (entry.chronometer != null) return false
            if (entry.category != null && entry.category in NON_RECALLABLE_CATEGORIES) return false
            return entry.title.isNotBlank() || entry.text.isNotBlank()
        }

        /**
         * The [entries] whose title, text or app name hold every word of [query]. A title starting with the query
         * ranks first, then a title word starting with it, then any match; newer before older within each.
         */
        fun search(entries: List<IndexedNotification>, query: String, limit: Int = DEFAULT_LIMIT): List<IndexedNotification> {
            // Folded like every other result (QueryNormalizer): "cafe" finds "Café", but a voicing mark or a
            // Devanagari vowel sign still tells letters apart.
            val folded = QueryNormalizer.normalize(query)
            if (folded.length < MIN_QUERY_LENGTH) return emptyList()
            val words = folded.split(' ')
            return entries
                .filter { entry -> words.all { it in entry.searchable } }
                .sortedWith(
                    compareByDescending<IndexedNotification> { rank(it, folded, words.first()) }
                        .thenByDescending { it.postedAt }
                )
                .take(limit)
        }

        /**
         * Searches active [entries] first and, when [includeDismissed] is true, fills remaining slots up to
         * [limit] with non-expired matches from [dismissed] (skipping duplicates already matched as active).
         */
        fun searchWithDismissed(
            entries: List<IndexedNotification>,
            dismissed: List<IndexedNotification>,
            query: String,
            includeDismissed: Boolean,
            nowMs: Long = System.currentTimeMillis(),
            retentionMs: Long = DISMISSED_RETENTION_MS,
            limit: Int = RECALL_LIMIT
        ): List<IndexedNotification> {
            val activeHits = search(entries, query, limit = limit)
            if (!includeDismissed || dismissed.isEmpty() || activeHits.size >= limit) {
                return activeHits
            }
            val cutoff = nowMs - retentionMs
            val freshDismissed = dismissed.filter { (it.dismissedAt ?: it.postedAt) >= cutoff }
            if (freshDismissed.isEmpty()) return activeHits
            val folded = QueryNormalizer.normalize(query)
            if (folded.length < MIN_QUERY_LENGTH) return activeHits
            val words = folded.split(' ')
            val activeFingerprints = HashSet<String>(activeHits.size * 2).apply {
                for (hit in activeHits) add("${hit.packageName}\u0000${hit.title}\u0000${hit.text}")
            }
            val dismissedHits = freshDismissed
                .filter { entry ->
                    words.all { it in entry.searchable } &&
                        "${entry.packageName}\u0000${entry.title}\u0000${entry.text}" !in activeFingerprints
                }
                .sortedWith(
                    compareByDescending<IndexedNotification> { rank(it, folded, words.first()) }
                        .thenByDescending { it.dismissedAt ?: it.postedAt }
                )
                .take(limit - activeHits.size)
            return if (dismissedHits.isEmpty()) activeHits else activeHits + dismissedHits
        }

        private fun rank(entry: IndexedNotification, query: String, firstWord: String): Int = when {
            entry.foldedTitle.startsWith(query) -> 2
            entry.foldedTitle.split(' ').any { it.startsWith(firstWord) } -> 1
            else -> 0
        }
    }
}
