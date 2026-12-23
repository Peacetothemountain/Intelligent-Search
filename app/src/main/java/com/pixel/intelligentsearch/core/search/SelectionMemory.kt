package com.pixel.intelligentsearch.core.search

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.util.storageContext
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.ln
import kotlin.math.pow

/**
 * What the user opens from search, so ranking learns from it. For each result ([ResultKeys] key) it keeps how often
 * and how lately it was opened, which is the only usage signal contacts and files have (Android stopped sharing how
 * often contacts are reached in Android 10), and what was typed when it was picked, so the app picked after typing "c"
 * comes first the next time "c" is typed. Every weight halves each [HALF_LIFE_MS], so old habits fade.
 *
 * Kept on this phone only, in its own preferences file: the app's backups read only the settings file, and Android's
 * cloud backup and device transfer take nothing. Credential-encrypted storage can't be read before the first unlock,
 * so until then nothing is read or written.
 */
@Singleton
class SelectionMemory internal constructor(
    private val store: () -> SharedPreferences?,
    private val clock: () -> Long
) {

    @Inject constructor(@ApplicationContext context: Context) : this(
        store = {
            val storage = context.storageContext()
            if (storage.isDeviceProtectedStorage) null
            else storage.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        },
        clock = System::currentTimeMillis
    )

    /** What was typed when a result was picked: [weight] picks, decayed to [atMs]. */
    data class Pick(val query: String, val weight: Float, val atMs: Long)

    /** One result's [opens], decayed to [lastMs] (its last open), and the queries it was picked for. */
    data class Entry(val opens: Float, val lastMs: Long, val picks: List<Pick>)

    /** One result's decayed open count and last open. */
    data class Usage(val opens: Float, val lastMs: Long)

    private class Snapshot(
        val entries: Map<String, Entry>,
        val frequentKeys: List<String>,
        val maxLastMs: Long,
        val allPositiveLastMs: Boolean,
        val picksByQuery: Map<String, List<Pair<String, Pick>>>
    )

    private val lock = Any()
    @Volatile private var loaded: Snapshot? = null

    /** Warms the in-memory cache off the main thread so the first keystroke doesn't block on disk I/O. */
    fun preload() {
        snapshot()
    }

    /**
     * The remembered entries if already loaded in memory, or empty without touching disk.
     * Used on latency-critical Main-thread paths (Tier 0 keystrokes) so a cold cache never blocks on I/O.
     */
    fun entriesIfLoaded(): Map<String, Entry> = loaded?.entries.orEmpty()

    /** Everything remembered, read once; null (and read again later) while storage is still locked. */
    private fun snapshot(): Snapshot? {
        loaded?.let { return it }
        synchronized(lock) {
            loaded?.let { return it }
            val prefs = store() ?: return null
            return buildSnapshot(decode(prefs.getString(KEY_ENTRIES, null))).also { loaded = it }
        }
    }

    /** Everything remembered, read once; empty (and read again later) while storage is still locked. */
    private fun entries(): Map<String, Entry> = snapshot()?.entries.orEmpty()

    /**
     * Notes that the result [key] was opened, and picked for [query] when one was typed (null or blank when it wasn't,
     * or when searches aren't being remembered).
     */
    fun record(key: String, query: String?) {
        if (!ResultKeys.isKept(key)) return
        val prefs = store() ?: return
        val now = clock()
        val normalized = query?.let(::normalizeQuery).orEmpty()
        synchronized(lock) {
            val current = entries()
            val old = current[key]
            val picks = old?.picks.orEmpty().toMutableList()
            if (normalized.isNotEmpty()) {
                val index = picks.indexOfFirst { it.query == normalized }
                val previous = if (index >= 0) decayed(picks[index].weight, picks[index].atMs, now) else 0f
                val pick = Pick(normalized, previous + 1f, now)
                if (index >= 0) picks[index] = pick else picks += pick
            }
            val keptPicks = picks.sortedByDescending { decayed(it.weight, it.atMs, now) }.take(MAX_PICKS_PER_RESULT)
            val opens = (old?.let { decayed(it.opens, it.lastMs, now) } ?: 0f) + 1f
            val next = LinkedHashMap(current)
            next[key] = Entry(opens, now, keptPicks)
            save(prefs, prune(next, now))
        }
    }

    /** How often and how lately [key] was opened, or null when it never was. */
    fun usage(key: String?, now: Long = clock(), allowDiskRead: Boolean = true): Usage? {
        val entry = entry(key, allowDiskRead) ?: return null
        return Usage(decayed(entry.opens, entry.lastMs, now), entry.lastMs)
    }

    /** Looks up a single remembered [Entry] without allocating a [Usage] wrapper. */
    internal fun entry(key: String?, allowDiskRead: Boolean = true): Entry? {
        if (key == null) return null
        val map = if (allowDiskRead) entries() else entriesIfLoaded()
        return map[key]
    }

    /** Current remembered entries map for internal O(|opened|) scans without exposing mutation. */
    internal fun entriesSnapshot(): Map<String, Entry> = entries()

    /**
     * How strongly [key] was picked for [normalizedQuery] ([normalizeQuery]'s form): picks for exactly that text count
     * fully, picks after typing more of it ("chr" while "ch" is typed) half, and picks after typing less of it ("c"
     * while "ch" is typed) three quarters. 0 when nothing relates.
     */
    fun learnedWeight(key: String?, normalizedQuery: String, now: Long = clock(), allowDiskRead: Boolean = true): Float {
        if (normalizedQuery.isEmpty()) return 0f
        val entry = entry(key, allowDiskRead) ?: return 0f
        return learnedWeightFromEntry(entry, normalizedQuery, now)
    }

    internal fun learnedWeightFromEntry(entry: Entry, normalizedQuery: String, now: Long): Float {
        if (normalizedQuery.isEmpty() || entry.picks.isEmpty()) return 0f
        var total = 0f
        val picks = entry.picks
        for (i in picks.indices) {
            val pick = picks[i]
            val share = when {
                pick.query == normalizedQuery -> 1f
                pick.query.startsWith(normalizedQuery) -> TYPED_LESS_SHARE
                normalizedQuery.startsWith(pick.query) -> TYPED_MORE_SHARE
                else -> 0f
            }
            if (share > 0f) total += share * decayed(pick.weight, pick.atMs, now)
        }
        return total
    }

    /**
     * Results search should consider for [normalizedQuery] even when its alphabetical prefix lookups stop short of
     * them: those picked for related text, then the [frequent] most opened. Whether each matches is still the scoring's
     * call.
     */
    fun candidateKeys(normalizedQuery: String, frequent: Int = FREQUENT_CANDIDATES, now: Long = clock()): Set<String> {
        val snap = snapshot() ?: return emptySet()
        if (snap.entries.isEmpty()) return emptySet()
        val keys = LinkedHashSet<String>()
        forEachCandidateKeyInSnapshot(
            snap = snap,
            normalizedQuery = normalizedQuery,
            frequent = frequent,
            now = now,
            onPick = { keys += it },
            onFrequent = { keys += it }
        )
        return keys
    }

    /**
     * Delivers remembered candidate keys split into query-matched picks (unconditional) and
     * frequent-only keys (eligible for fast pre-filtering before full scoring).
     */
    internal fun forEachCandidateKey(
        normalizedQuery: String,
        frequent: Int = FREQUENT_CANDIDATES,
        now: Long = clock(),
        onPick: (String) -> Unit,
        onFrequent: (String) -> Unit
    ) {
        val snap = snapshot() ?: return
        if (snap.entries.isEmpty()) return
        forEachCandidateKeyInSnapshot(snap, normalizedQuery, frequent, now, onPick, onFrequent)
    }

    private fun forEachCandidateKeyInSnapshot(
        snap: Snapshot,
        normalizedQuery: String,
        frequent: Int,
        now: Long,
        onPick: (String) -> Unit,
        onFrequent: (String) -> Unit
    ) {
        if (normalizedQuery.isNotEmpty()) {
            for ((pickQuery, pairs) in snap.picksByQuery) {
                if (pickQuery.startsWith(normalizedQuery) || normalizedQuery.startsWith(pickQuery)) {
                    for (i in pairs.indices) {
                        onPick(pairs[i].first)
                    }
                }
            }
        }
        if (frequent > 0) {
            if (snap.allPositiveLastMs && now >= snap.maxLastMs) {
                val count = minOf(frequent, snap.frequentKeys.size)
                for (i in 0 until count) {
                    onFrequent(snap.frequentKeys[i])
                }
            } else {
                val sorted = snap.entries.entries
                    .sortedByDescending { decayed(it.value.opens, it.value.lastMs, now) }
                val count = minOf(frequent, sorted.size)
                for (i in 0 until count) {
                    onFrequent(sorted[i].key)
                }
            }
        }
    }

    /**
     * The result picked most for exactly [query], when it was picked at least [BEST_MATCH_MIN_PICKS] times (decayed),
     * so one stray tap doesn't take over the Best Match. Entries belonging to [excludePackages] are skipped so hidden
     * apps can never block a visible runner-up. Null otherwise.
     */
    fun topPick(
        query: String,
        now: Long = clock(),
        excludePackages: Set<String> = emptySet()
    ): String? {
        val normalized = normalizeQuery(query)
        if (normalized.isEmpty()) return null
        val pairs = snapshot()?.picksByQuery?.get(normalized) ?: return null
        var best: String? = null
        var bestWeight = BEST_MATCH_MIN_PICKS
        for (i in pairs.indices) {
            val (key, pick) = pairs[i]
            if (excludePackages.isNotEmpty() && ResultKeys.appPackage(key) in excludePackages) continue
            val weight = decayed(pick.weight, pick.atMs, now)
            if (weight >= bestWeight) {
                best = key
                bestWeight = weight
            }
        }
        return best
    }

    /** Removes every persisted entry belonging to any package in [packages] (e.g. when apps are hidden). */
    fun purgePackages(packages: Set<String>) {
        if (packages.isEmpty()) return
        val prefs = store() ?: return
        synchronized(lock) {
            val before = entries()
            val after = before.filterKeys { key -> ResultKeys.appPackage(key) !in packages }
            if (after.size != before.size) {
                save(prefs, after)
            }
        }
    }

    /** Forgets what was typed for every result (the search history was cleared) and returns what was kept, for undo. */
    fun clearPicks(): Map<String, Entry> {
        val prefs = store() ?: return emptyMap()
        synchronized(lock) {
            val before = entries()
            save(prefs, before.mapValues { (_, entry) -> entry.copy(picks = emptyList()) })
            return before
        }
    }

    /** Forgets [query] as typed text for every result (one search was removed from the history). */
    fun forgetQuery(query: String) {
        val normalized = normalizeQuery(query)
        if (normalized.isEmpty()) return
        val prefs = store() ?: return
        synchronized(lock) {
            val snap = snapshot() ?: return
            if (normalized !in snap.picksByQuery) return
            save(prefs, snap.entries.mapValues { (_, entry) -> entry.copy(picks = entry.picks.filterNot { it.query == normalized }) })
        }
    }

    /**
     * Names every remembered result as this version does ([ResultKeys.current] with the phone's [profiles]), so what
     * was learned for a work app outlives the older key; one whose profile is gone is forgotten. Of two that now name
     * the same result, the one opened last stays.
     */
    fun useCurrentKeys(profiles: Map<Int, com.pixel.intelligentsearch.core.data.ProfileType>) {
        val prefs = store() ?: return
        synchronized(lock) {
            val before = entries()
            if (before.keys.none(ResultKeys::isOlderAppKey)) return
            val after = LinkedHashMap<String, Entry>()
            for ((key, entry) in before) {
                val current = ResultKeys.current(key, profiles) ?: continue
                val kept = after[current]
                if (kept == null || entry.lastMs > kept.lastMs) after[current] = entry
            }
            save(prefs, after)
        }
    }

    /** Puts back what [clearPicks] returned (Undo). */
    fun restore(snapshot: Map<String, Entry>) {
        if (snapshot.isEmpty()) return
        val prefs = store() ?: return
        synchronized(lock) { save(prefs, snapshot) }
    }

    private fun save(prefs: SharedPreferences, entries: Map<String, Entry>) {
        loaded = buildSnapshot(entries)
        prefs.edit { putString(KEY_ENTRIES, encode(entries)) }
    }

    private fun buildSnapshot(entries: Map<String, Entry>): Snapshot {
        if (entries.isEmpty()) {
            return Snapshot(
                entries = entries,
                frequentKeys = emptyList(),
                maxLastMs = Long.MIN_VALUE,
                allPositiveLastMs = true,
                picksByQuery = emptyMap()
            )
        }
        var maxLastMs = Long.MIN_VALUE
        var allPositiveLastMs = true
        val picksByQuery = HashMap<String, MutableList<Pair<String, Pick>>>()
        val scored = ArrayList<Pair<String, Double>>(entries.size)
        for ((key, entry) in entries) {
            if (entry.lastMs <= 0L) {
                allPositiveLastMs = false
            }
            if (entry.lastMs > maxLastMs) {
                maxLastMs = entry.lastMs
            }
            val logScore = if (entry.opens <= 0f) {
                Double.NEGATIVE_INFINITY
            } else {
                ln(entry.opens.toDouble()) + (entry.lastMs.toDouble() / HALF_LIFE_MS) * LN_2
            }
            scored.add(key to logScore)
            if (entry.picks.isNotEmpty()) {
                val seenQueries = if (entry.picks.size > 1) HashSet<String>(entry.picks.size * 2) else null
                for (pick in entry.picks) {
                    if (seenQueries != null && !seenQueries.add(pick.query)) continue
                    picksByQuery.getOrPut(pick.query) { ArrayList(2) }.add(key to pick)
                }
            }
        }
        scored.sortByDescending { it.second }
        val frequentKeys = ArrayList<String>(scored.size)
        for (i in scored.indices) {
            frequentKeys.add(scored[i].first)
        }
        return Snapshot(
            entries = entries,
            frequentKeys = frequentKeys,
            maxLastMs = maxLastMs,
            allPositiveLastMs = allPositiveLastMs,
            picksByQuery = picksByQuery
        )
    }

    /** The [MAX_RESULTS] results opened most (by decayed count), so the file stays small. */
    private fun prune(entries: Map<String, Entry>, now: Long): Map<String, Entry> {
        if (entries.size <= MAX_RESULTS) return entries
        val kept = entries.entries.sortedByDescending { decayed(it.value.opens, it.value.lastMs, now) }.take(MAX_RESULTS)
        return kept.associateTo(LinkedHashMap()) { it.key to it.value }
    }

    @Serializable
    private data class StoredPick(val q: String, val w: Float, val t: Long)

    @Serializable
    private data class StoredEntry(val k: String, val o: Float, val t: Long, val p: List<StoredPick> = emptyList())

    private fun encode(entries: Map<String, Entry>): String = JSON.encodeToString(
        ListSerializer(StoredEntry.serializer()),
        entries.map { (key, entry) -> StoredEntry(key, entry.opens, entry.lastMs, entry.picks.map { StoredPick(it.query, it.weight, it.atMs) }) }
    )

    /** Reads what [encode] wrote; anything malformed reads as nothing remembered. */
    private fun decode(json: String?): Map<String, Entry> {
        if (json.isNullOrBlank()) return emptyMap()
        val stored = try {
            JSON.decodeFromString(ListSerializer(StoredEntry.serializer()), json)
        } catch (_: Exception) {
            return emptyMap()
        }
        val out = LinkedHashMap<String, Entry>()
        for (entry in stored.asSequence().take(MAX_RESULTS)) {
            if (!ResultKeys.isKept(entry.k) || !entry.o.isFinite() || entry.o < 0f) continue
            val picks = entry.p.asSequence()
                .filter { it.q.isNotEmpty() && it.q.length <= MAX_QUERY_LENGTH && it.w.isFinite() && it.w > 0f }
                .take(MAX_PICKS_PER_RESULT)
                .map { Pick(it.q, it.w, it.t) }
                .toList()
            out[entry.k] = Entry(entry.o, entry.t, picks)
        }
        return out
    }

    companion object {
        private const val FILE = "search_selection_memory"
        private const val KEY_ENTRIES = "entries"

        /** Every remembered weight halves in this time. */
        const val HALF_LIFE_MS = 30L * 24 * 60 * 60 * 1000

        const val MAX_RESULTS = 400
        const val MAX_PICKS_PER_RESULT = 8
        const val MAX_QUERY_LENGTH = 64
        const val FREQUENT_CANDIDATES = 50

        /** How many picks (decayed) of one result for one exact query make it the Best Match. */
        const val BEST_MATCH_MIN_PICKS = 1.5f

        private const val TYPED_LESS_SHARE = 0.5f
        private const val TYPED_MORE_SHARE = 0.75f
        private val LN_2 = ln(2.0)

        private val JSON = Json { ignoreUnknownKeys = true }

        /** The form queries are remembered and compared in: trimmed, lowercased, accents and punctuation folded. */
        fun normalizeQuery(query: String): String =
            QueryNormalizer.normalize(query.trim().lowercase(java.util.Locale.ROOT)).take(MAX_QUERY_LENGTH)

        /** [weight] as it stands at [now], having halved every [HALF_LIFE_MS] since [atMs]. */
        internal fun decayed(weight: Float, atMs: Long, now: Long): Float {
            if (atMs <= 0L || now <= atMs) return weight
            return (weight * 2.0.pow(-(now - atMs).toDouble() / HALF_LIFE_MS)).toFloat()
        }
    }
}
