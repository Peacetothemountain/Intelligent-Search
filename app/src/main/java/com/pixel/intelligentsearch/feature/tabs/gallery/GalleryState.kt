package com.pixel.intelligentsearch.feature.tabs.gallery

import com.pixel.intelligentsearch.feature.tabs.ui.*
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.content.Context
import java.time.LocalDate

/** Maximum number of saved looks kept in Yours. */
internal const val MAX_SAVED_LOOKS = 24

/** What applying gave: a snackbar, or a question because the saved looks are full and the current look isn't saved. */
internal sealed interface Commit {
    data class Done(val snack: Snack) : Commit
    data object AskKeep : Commit
    data object Nothing : Commit
}

/**
 * Gallery's state: the look that is on, the one before it (the lasting undo), the saved looks (Yours, up to
 * [MAX_SAVED_LOOKS]), a pasted look and the bar's row. The looks and the row are kept in the app's settings ([attach],
 * GalleryDisk); the rest lasts while the screen does (the page keeps it in saved state). Apply and undo change the
 * real widget and search page through the app's own settings (GalleryLive).
 */
@Stable
internal class GalleryState(
    initialToday: LocalDate,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO
) {
    /** Current calendar date used for seasonal rotation and Look of the Week; refreshes on [resync] unless pinned. */
    var today by mutableStateOf(initialToday)
        private set

    /** True when screenshot tests pin the date via [LocalGalleryToday]. */
    internal var pinToday = false

    /** Until [attach] reads the settings: the app's defaults, as on a new phone. */
    var current by mutableStateOf(Look(GalleryLive.LIVE_ID, "Your design", origin = Origin.Mine, hero = Design.SYSTEM))
    var before by mutableStateOf<Look?>(null)
    val saved = mutableStateListOf<Look>()
    private var context: Context? = null
    private var attachScope: CoroutineScope? = null
    private var applyJob: Job? = null
    /** Overridable for tests to verify off-main execution and ordering of live settings writes. */
    internal var applyLive: (Context, Look) -> GalleryLive.ApplyResult = GalleryLive::applyOffMain
    var shared by mutableStateOf<Look?>(null)
    /** The bar's row in the full preview, 0 (top) to 5 (lowest); remembered for every preview. */
    var row by mutableIntStateOf(5)
    /** How many times the full preview has opened: its hint shows for the first three. */
    var opens by mutableIntStateOf(0)
    private var seq = 0
    private var attached = false
    private var initialLoad: CompletableDeferred<Unit>? = null
    private var mutationEpoch = 0
    /** True once the initial off-main settings load has applied. */
    var loaded by mutableStateOf(false)
        private set
    /** Every setting a look touches as it was before [before] was replaced: what Undo and the Before tile put back. */
    private var undoTo by mutableStateOf<Look?>(null)
    /** Auto-saved slot created by the most recent [commit] of an unsaved look, reclaimed if [undo] immediately reverts it. */
    private var autoSavedId: String? = null
    private var autoSavedOriginal: Look? = null
    /** The stored value as this session last wrote or read it: anything else there (a restore) is read in again. */
    @Volatile private var known: String? = null
    /** The prior stored value while an async write of [known] is still in flight, so a resume in between doesn't reload stale data. */
    @Volatile private var pending: String? = null
    /** Whether the stored value is from a newer schema version, so this session leaves it as it is ([applyLoad]). */
    @Volatile private var keepStored = false

    /**
     * Look of the week, fixed for the whole week: picked once (skipping the look that was on then) and kept on the phone,
     * so applying it doesn't swap it for another look the next time Gallery opens.
     */
    var hero by mutableStateOf(lookOfTheWeek(today, current.id))
        private set
    private val week: String get() = weekKey(today)

    /** Advances [today] (and rotates [hero] if the ISO week rolled over) when the calendar date changes. */
    fun refreshDate(now: LocalDate = LocalDate.now()) {
        if (pinToday || now == today) return
        val prevWeek = weekKey(today)
        today = now
        if (weekKey(now) != prevWeek) {
            hero = lookOfTheWeek(now, current.id)
        }
    }

    /** Syncs [today] when a test overrides [LocalGalleryToday]. */
    internal fun syncPinnedDate(pinned: LocalDate) {
        pinToday = true
        if (today != pinned) {
            val prevWeek = weekKey(today)
            today = pinned
            if (weekKey(pinned) != prevWeek) {
                hero = lookOfTheWeek(pinned, current.id)
            }
        }
    }

    private class DiskLoad(
        val raw: String,
        val snap: GalleryLive.Live,
        val disk: GalleryKept?,
        val newerVersion: Boolean
    )

    /**
     * Reads what Gallery kept in the app's settings once off the main thread, and from then on writes it back
     * each time the looks or the row change. The look that is on is the kept one only while the settings still have it
     * (it may have been changed since in Widget Customization or Appearance, or by a restore); otherwise it is the
     * person's own design as the settings have it ([GalleryLive.read]).
     */
    fun attach(context: Context, scope: CoroutineScope): Boolean {
        if (attached) return false
        attached = true
        val app = context.applicationContext ?: context
        this.context = app
        this.attachScope = scope
        val gate = CompletableDeferred<Unit>()
        initialLoad = gate
        scope.launch {
            val (prefs, data) = try {
                withContext(ioDispatcher) {
                    val p = GalleryLive.prefs(app)
                    val loadedData = readDisk(app, p)
                    if (!loadedData.newerVersion && loadedData.disk?.partial == true) {
                        GalleryDisk.quarantineDamaged(app, loadedData.raw)
                    }
                    p to loadedData
                }
            } catch (t: Throwable) {
                gate.complete(Unit)
                throw t
            }
            val mutatedEarly = mutationEpoch != 0
            if (!mutatedEarly) {
                applyLoad(app, data)
            } else {
                mergeLateLoad(app, data)
            }
            loaded = true
            gate.complete(Unit)
            val cleanedCorrupt = !data.newerVersion && data.disk?.partial == true
            val snapshots = snapshotFlow { GalleryKept(current, before, saved.toList(), seq, row, week to hero.id, undoTo) }
            (if (mutatedEarly || cleanedCorrupt) snapshots else snapshots.drop(1))
                .collect { k ->
                    // What is stored by a newer schema version is never written over.
                    if (keepStored) return@collect
                    // Known synchronously before the IO dispatch, so a resume in between never takes this session's own
                    // write (or the previous value while the write is still queued) for an external restore.
                    val json = GalleryDisk.json(k)
                    val prev = known
                    known = json
                    pending = prev
                    withContext(ioDispatcher) {
                        GalleryDisk.put(prefs, json)
                        if (known == json) pending = null
                    }
                }
        }
        return true
    }

    /** Suspends until the initial off-main load started by [attach] has applied. */
    suspend fun awaitInitialLoad() {
        initialLoad?.await()
    }

    /** Suspends until all queued off-main live apply writes have completed. */
    suspend fun awaitPendingApply() {
        while (true) {
            val j = applyJob ?: return
            j.join()
            if (applyJob === j) return
        }
    }

    /** Reads raw settings, live snapshot, and stored JSON off the main thread. */
    private fun readDisk(app: Context, prefs: android.content.SharedPreferences): DiskLoad = DiskLoad(
        raw = GalleryDisk.raw(prefs),
        snap = GalleryLive.snapshot(app, prefs),
        disk = GalleryDisk.read(prefs),
        newerVersion = GalleryDisk.isNewerVersion(prefs)
    )

    /** Applies what [readDisk] loaded into Compose state on the main thread. */
    private fun applyLoad(app: Context, data: DiskLoad) {
        known = data.raw
        pending = null
        val liveLook = GalleryLive.refreshG(app, data.snap)
        // Only a genuinely newer schema version freezes writes; corrupt entries in our own version are quarantined and skipped.
        keepStored = data.newerVersion
        autoSavedId = null
        autoSavedOriginal = null
        before = data.disk?.before
        undoTo = data.disk?.undoTo
        saved.clear()
        data.disk?.let { k ->
            saved.addAll(k.saved)
            seq = maxOf(seq, k.seq)
            row = k.row
        }
        current = data.disk?.current?.takeIf { GalleryLive.isOn(data.snap, it) } ?: liveLook
        val kept = data.disk?.hero?.takeIf { it.first == week }?.let { (_, id) ->
            if (isCatalogLook(id)) BUILT_IN_LOOKS.firstOrNull { it.id == id } else null
        }
        hero = kept ?: lookOfTheWeek(today, current.id)
    }

    /**
     * Merges disk state loaded by [attach] when the user mutated Gallery before initial IO finished, preserving
     * previously saved looks and avoiding colliding `s1` IDs without discarding the user's early action.
     */
    private fun mergeLateLoad(app: Context, data: DiskLoad) {
        known = data.raw
        pending = null
        keepStored = data.newerVersion
        GalleryLive.refreshG(app, data.snap)
        val disk = data.disk ?: return
        seq = maxOf(seq, disk.seq)
        val diskIds = disk.saved.mapTo(HashSet(disk.saved.size * 2)) { it.id }
        val earlySaved = saved.toList()
        val renumberedEarly = earlySaved.map { item ->
            if (item.id in diskIds) {
                val moved = item.copy(id = "s${++seq}")
                if (current.id == item.id) current = moved
                if (before?.id == item.id) before = moved
                if (autoSavedId == item.id) autoSavedId = moved.id
                moved
            } else {
                item
            }
        }
        val mergedSaved = ArrayList<Look>(MAX_SAVED_LOOKS)
        for (item in renumberedEarly) {
            if (mergedSaved.size < MAX_SAVED_LOOKS) mergedSaved.add(item)
        }
        for (item in disk.saved) {
            if (mergedSaved.size >= MAX_SAVED_LOOKS) break
            if (mergedSaved.none { it.id == item.id }) mergedSaved.add(item)
        }
        saved.clear()
        saved.addAll(mergedSaved)
        if (before == null) before = disk.before
        if (undoTo == null) undoTo = disk.undoTo
        val keptHero = disk.hero?.takeIf { it.first == week }?.let { (_, id) ->
            if (isCatalogLook(id)) BUILT_IN_LOOKS.firstOrNull { it.id == id } else null
        }
        if (keptHero != null) hero = keptHero
    }

    /** Marks a direct state edit (rename, delete, undo-delete, bar row) so concurrent IO loads respect it. */
    fun markMutated() {
        mutationEpoch++
    }

    /**
     * Back on the page: the settings may have changed meanwhile (Widget Customization, a restore). A restore replaces
     * what Gallery kept, so a stored value this session didn't write is read in whole, never written over.
     */
    suspend fun resync() {
        refreshDate()
        val app = context ?: return
        initialLoad?.await()
        awaitPendingApply()
        val startEpoch = mutationEpoch
        val startKnown = known
        val startPending = pending
        val startCurrent = current
        val (fullLoad, snap) = withContext(ioDispatcher) {
            val prefs = GalleryLive.prefs(app)
            val raw = GalleryDisk.raw(prefs)
            if (raw != known && raw != pending) {
                val loadedData = readDisk(app, prefs)
                if (!loadedData.newerVersion && loadedData.disk?.partial == true) {
                    GalleryDisk.quarantineDamaged(app, loadedData.raw)
                }
                loadedData to null
            } else {
                null to GalleryLive.snapshot(app, prefs)
            }
        }
        if (mutationEpoch != startEpoch || known != startKnown || pending != startPending || current !== startCurrent) {
            return
        }
        if (fullLoad != null) {
            if (fullLoad.raw != known && fullLoad.raw != pending) {
                applyLoad(app, fullLoad)
            }
            return
        }
        if (snap != null) {
            val liveLook = GalleryLive.refreshG(app, snap)
            if (!GalleryLive.isOn(snap, current)) current = liveLook
        }
    }

    private fun optimisticLiveSnapshot(fallback: Look): Look =
        if (GalleryLive.liveG.isNotEmpty()) GalleryLive.now.copy(id = GalleryLive.LIVE_ID, name = "Your design") else fallback

    /** Puts [look] on the real widget and search page off the main thread in strict FIFO order. */
    private fun enqueueApply(look: Look, opEpoch: Int) {
        val app = context ?: return
        val scope = attachScope
        if (scope == null) {
            val res = applyLive(app, look)
            GalleryLive.applySnapshotToUiState(res.after)
            if (mutationEpoch == opEpoch) undoTo = res.before
            return
        }
        val prev = applyJob
        val job = scope.launch {
            prev?.join()
            val res = try {
                withContext(ioDispatcher) { applyLive(app, look) }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                null
            }
            if (res != null) {
                GalleryLive.applySnapshotToUiState(res.after)
                if (mutationEpoch == opEpoch) {
                    undoTo = res.before
                }
            }
        }
        applyJob = job
    }

    val savedFull: Boolean get() = saved.size >= MAX_SAVED_LOOKS

    /** Reorders saved looks from [fromIndex] to [toIndex], persisting the new order. */
    fun moveSaved(fromIndex: Int, toIndex: Int): Boolean {
        if (fromIndex == toIndex) return false
        if (fromIndex !in saved.indices || toIndex !in saved.indices) return false
        mutationEpoch++
        val item = saved.removeAt(fromIndex)
        saved.add(toIndex, item)
        return true
    }

    /** Moves the saved look with [id] by [delta] positions (-1 earlier, +1 later). */
    fun moveSavedById(id: String, delta: Int): Boolean {
        val from = saved.indexOfFirst { it.id == id }
        if (from < 0) return false
        val to = (from + delta).coerceIn(0, saved.lastIndex)
        return moveSaved(from, to)
    }

    /** [look] is what is on the phone now: the look that is on, or Yours Now (which is the settings as they are). */
    fun isOn(look: Look): Boolean = (look.id == current.id && look.hero == current.hero) || look.id == GalleryLive.NOW_ID

    /** The current look needs saving before another replaces it: hand-made, pasted, or deleted from saved looks. */
    val currentUnsaved: Boolean get() = current.origin == Origin.Mine || current.origin == Origin.Shared || (current.origin == Origin.Saved && !isSaved(current))

    fun find(id: String): Look? = (if (id == GalleryLive.NOW_ID) GalleryLive.now else BUILT_IN_LOOKS.firstOrNull { it.id == id })
        ?: listOfNotNull(current, before, shared).firstOrNull { it.id == id }
        ?: saved.firstOrNull { it.id == id }

    fun isSaved(look: Look): Boolean = saved.any { it.id == look.id || (it.base != null && it.base == (look.base ?: look.id)) }

    /** Whether a saved look other than [except] (an id) already has [name]; names are told apart ignoring case and extra whitespace. */
    fun nameTaken(name: String, except: String? = null): Boolean {
        val normalized = name.trim().replace(Regex("\\s+"), " ")
        return saved.any { it.id != except && it.name.trim().replace(Regex("\\s+"), " ").equals(normalized, ignoreCase = true) }
    }

    /**
     * Checks a user-entered look name for Save and Rename using the exact same rules [LookCode.shortName] enforces
     * on decode, so any saved or renamed look round-trips through shared look codes without losing its name.
     */
    fun validateName(raw: String, except: String? = null): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return "Give it a name."
        val normalized = LookCode.normalizeName(trimmed)
            ?: return "Use letters, numbers, spaces, or . _ ' & - (up to 24 characters)."
        if (nameTaken(normalized, except = except)) {
            return "You already have a look called “$normalized”. Give this one another name."
        }
        return null
    }

    /** Validates and renames the look with [id] across [saved], [current], and [before]; returns an error message or null. */
    fun rename(id: String, newName: String): String? {
        validateName(newName, except = id)?.let { return it }
        val normalized = LookCode.normalizeName(newName) ?: return "Give it a name."
        mutationEpoch++
        if (autoSavedId == id) {
            autoSavedId = null
            autoSavedOriginal = null
        }
        val k = saved.indexOfFirst { it.id == id }
        if (k >= 0) saved[k] = saved[k].copy(name = normalized)
        if (current.id == id) current = current.copy(name = normalized)
        before?.let { b -> if (b.id == id) before = b.copy(name = normalized) }
        return null
    }

    /** [base], or [base] numbered ("Ink 2") when a saved look has that name; never longer than 24 characters. */
    fun freeName(base: String): String {
        var n = base.take(24)
        var k = 2
        while (nameTaken(n)) {
            val suffix = " ${k++}"
            n = base.take(24 - suffix.length).trimEnd() + suffix
        }
        return n
    }

    fun defaultName(look: Look) = freeName(if (look.origin == Origin.Mine) "My look" else look.name)

    /** Saves [look] into a new slot, or over slot [at]. A hand-made or pasted look becomes the saved look itself. */
    fun store(look: Look, name: String, at: Int? = null): Look {
        mutationEpoch++
        val own = look.origin == Origin.Mine || look.origin == Origin.Shared || (look.origin == Origin.Saved && !isSaved(look))
        val s = look.copy(
            id = "s${++seq}", name = name, origin = Origin.Saved,
            base = if (own) null else (look.base ?: look.id), season = if (own) look.season else null
        )
        if (own && current.id == look.id) current = s
        if (at == null) {
            saved.add(s)
        } else {
            if (saved[at].id == autoSavedId) {
                autoSavedId = null
                autoSavedOriginal = null
            }
            saved[at] = s
        }
        return s
    }

    /**
     * Makes [look] the look that is on. Protects hand-made work: an unsaved current look is saved as "My look" while a
     * slot is free; with all [MAX_SAVED_LOOKS] slots used it asks first (unless [force]). Only the Before tile restores ([viaBefore]).
     */
    fun commit(look: Look, force: Boolean = false, viaBefore: Boolean = false, onUndo: () -> Unit): Commit {
        val prev = current
        if (isOn(look)) return Commit.Nothing
        val restore = viaBefore && before?.id == look.id
        val resolvedLook = if (restore) before ?: look else look
        var kept = false
        var prevKept = prev
        if (currentUnsaved) {
            if (!savedFull) {
                prevKept = store(prev, defaultName(prev))
                kept = true
            } else {
                if (!force) return Commit.AskKeep
                prevKept = withOwnId(prev)
            }
        }
        // A built-in look leaves the theme, the G and the clock as they are, so the way back is the settings as they are
        // now, every field set, not the look that was on.
        val prevUndoTo = undoTo
        val optimisticBefore = optimisticLiveSnapshot(prev)
        val target = if (restore) prevUndoTo ?: resolvedLook else resolvedLook
        mutationEpoch++
        val opEpoch = mutationEpoch
        undoTo = optimisticBefore
        before = prevKept
        current = resolvedLook
        if (kept) {
            autoSavedId = prevKept.id
            autoSavedOriginal = prev
        } else {
            autoSavedId = null
            autoSavedOriginal = null
        }
        enqueueApply(target, opEpoch)
        if (restore) return Commit.Done(Snack("Your look from before is back on your search bar and search page.", "Undo", onUndo))
        val msg = if (kept) "${resolvedLook.name} is on your search bar and search page. Your old look is saved in Yours."
        else "${resolvedLook.name} is on your search bar and search page."
        return Commit.Done(Snack(msg, "Undo", onUndo))
    }

    /** An unsaved [look] as [before] keeps it, under an id of its own: every hand-made look that is on has the same id. */
    private fun withOwnId(look: Look): Look = look.copy(id = "s${++seq}")

    fun undo(): Boolean {
        val b = before ?: return false
        val prev = current
        val prevKept = if (currentUnsaved) withOwnId(prev) else prev
        val prevUndoTo = undoTo
        val optimisticBefore = optimisticLiveSnapshot(prev)
        val autoId = autoSavedId
        val autoOrig = autoSavedOriginal
        val restoredLook = if (autoId != null && b.id == autoId) {
            saved.removeAll { it.id == autoId }
            autoOrig ?: b
        } else {
            b
        }
        autoSavedId = null
        autoSavedOriginal = null
        val target = prevUndoTo ?: restoredLook
        mutationEpoch++
        val opEpoch = mutationEpoch
        undoTo = optimisticBefore
        before = prevKept
        current = restoredLook
        enqueueApply(target, opEpoch)
        return true
    }

    /** The list the full preview swipes through, opened from [context] on [look]. */
    fun previewList(context: String, look: Look, deckIds: List<String> = ALL_CATALOG_ORDER): List<Look> = when (context) {
        "yours" -> buildList {
            add(current)
            before?.let { b -> if (b.id != current.id) add(b) }
            saved.forEach { s -> if (none { it.id == s.id }) add(s) }
        }
        "shared" -> listOf(look)
        // From the fan, the look of the week or the suggested looks: steps cleanly through the active deck or full catalog.
        else -> when {
            look.id in deckIds -> deckIds.map { fanLook(it) }
            look.id in ALL_CATALOG_ORDER -> ALL_CATALOG_ORDER.map { fanLook(it) }
            else -> listOf(look)
        }
    }
}

/**
 * Gallery's part of the preview's session (TabsSession): its looks ([state]), the full preview ([pv]) and the
 * snackbar showing, all kept above the tabs, so a tab switch or a recreated screen finds Gallery as it was left. [scope]
 * outlives the page: setting the phone's wallpaper runs on it, so the confirmation still shows when Android recreates
 * the screen for the wallpaper's new colors.
 */
@Stable
internal class GallerySession(today: LocalDate, val scope: CoroutineScope) {
    val state = GalleryState(today)
    val pv = PreviewController()
    var snack by mutableStateOf<Snack?>(null)

    /** True once the page has shown in this process: a saved state handed back later is older than what is here. */
    var uiSettled = false

    /** Active swatch set on the invisible lazy Susan (0 = Signature, 1 = Fresh Picks, 2 = Seasonal Vault). */
    var activeDeck by mutableIntStateOf(0)

    /** Where the fan stands (the look upright, or the one it is turning to, by its place in the active deck): kept with the session, not the page. */
    var fanAt = 0

    /** Interactive shuffle offset for Suggested Looks, kept across tab switches and screen recreations. */
    var suggestionOffset by mutableIntStateOf(0)

    /** Preview state waiting on the initial off-main load (when restoring a saved look after process death). */
    private var pendingRestore: android.os.Bundle? = null

    /** What the screen's saved state keeps: the active swatch deck, fan's place, shuffle offset, a pasted look (as its code), and the preview if it is open. */
    fun saveUi(): android.os.Bundle = android.os.Bundle().apply {
        putInt("activeDeck", activeDeck)
        putInt("fanAt", fanAt)
        putInt("suggestionOffset", suggestionOffset)
        state.shared?.let { putString("shared", LookCode.encode(it)) }
        putInt("opens", state.opens)
        val look = pv.look
        if (pv.open && !pv.closing && look != null) {
            putString("previewLook", look.id)
            // The looks it swipes through, in their order (the look of the week's list starts at the look opened).
            putStringArrayList("previewList", ArrayList(pv.list.map { it.id }))
            putInt("previewIndex", pv.index)
            putString("previewFrom", pv.context)
            putBoolean("previewSearch", pv.search)
        }
    }

    /** Puts back what [saveUi] kept, when Android brings the app back after closing it; never over a live page. */
    fun restoreUi(saved: android.os.Bundle) {
        if (uiSettled) return
        activeDeck = saved.getInt("activeDeck", 0).coerceIn(0, FAN_DECK_COUNT - 1)
        fanAt = saved.getInt("fanAt", 0).coerceAtLeast(0)
        suggestionOffset = saved.getInt("suggestionOffset", 0)
        saved.getString("shared")?.let { LookCode.decode(it) }?.let { state.shared = it }
        state.opens = saved.getInt("opens")
        if (!restorePreview(saved) && !state.loaded && saved.getString("previewLook") != null) {
            pendingRestore = android.os.Bundle(saved)
        }
    }

    /** Completes a deferred preview restore once [state] has loaded saved looks from disk. */
    fun finishPendingRestore(): Boolean {
        val pending = pendingRestore ?: return false
        pendingRestore = null
        return !pv.open && restorePreview(pending)
    }

    private fun restorePreview(saved: android.os.Bundle): Boolean {
        val id = saved.getString("previewLook") ?: return false
        val look = state.find(id) ?: return false
        val from = saved.getString("previewFrom") ?: "rack"
        val kept = saved.getStringArrayList("previewList")?.mapNotNull { state.find(it) }
        pv.list = kept?.takeIf { it.isNotEmpty() && it.any { l -> l.id == id } } ?: state.previewList(from, look)
        pv.index = saved.getInt("previewIndex", -1).takeIf { pv.list.getOrNull(it)?.id == id }
            ?: pv.list.indexOfFirst { it.id == id }.coerceAtLeast(0)
        pv.context = from
        pv.search = saved.getBoolean("previewSearch")
        pv.open = true
        return true
    }
}
