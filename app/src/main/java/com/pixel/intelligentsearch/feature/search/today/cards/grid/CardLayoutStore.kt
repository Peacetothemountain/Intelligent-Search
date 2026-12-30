package com.pixel.intelligentsearch.feature.search.today.cards.grid

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit
import com.pixel.intelligentsearch.feature.search.today.cards.CARD_SHAPES
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.MAX_SAVED_QUERY
import com.pixel.intelligentsearch.feature.search.today.cards.CardFrame
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DayModesState
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverDayMode
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayoutPreset
import com.pixel.intelligentsearch.feature.search.today.cards.site.AndroidSiteCards
import com.pixel.intelligentsearch.feature.search.today.cards.site.SiteAddressResult
import com.pixel.intelligentsearch.feature.search.today.cards.site.normalizeSiteAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/*
 * Where Discover's layout is kept: an app-private preferences file of its own. The app's own backup carries it
 * ([layoutForBackup], [restoreLayout]); what cards read from apps and websites stays on the phone.
 *
 * NG Designs
 */

/** The preferences file Discover's layout is kept in. */
private const val FILE = "discover_cards"
private const val KEY = "layout"
private const val KEY_DAY_MODES = "day_modes_v1"
private const val KEY_ARRANGED = "arranged"
private const val VERSION = 3

/**
 * Discover's card layout, kept as JSON in its own app-private preferences file. [layout] starts at
 * [DiscoverLayout.DEFAULT] and takes what was saved once it has been read off the main thread. Saved data that can't be
 * read, or isn't a layout, falls back to the default; a built-in part the saved layout doesn't know (one added to the
 * page since) is added at the end, full width.
 *
 * Nothing written before the saved layout is read may replace it: [update] (a whole layout, made from what the page
 * showed) is ignored until then, and [edit] (a change, such as a card added when a widget's setup page answers just
 * after the page comes back) waits and is applied to the saved layout.
 */
internal class CardLayoutStore(context: Context) {
    private val app = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1))
    private val state = MutableStateFlow(DiscoverLayout.DEFAULT)
    private val loadedState = MutableStateFlow(false)
    private val dayModesFlow = MutableStateFlow(DayModesState())
    private val arrangedState = MutableStateFlow(false)
    private val modeLayouts = java.util.EnumMap<DiscoverDayMode, DiscoverLayout>(DiscoverDayMode::class.java)
    private val lock = Any()
    private val writeLock = Any()
    private var loaded = false
    private var manualOverrideBucket: DiscoverDayMode? = null
    @Volatile
    internal var hasPersisted = false
        private set
    private val savePending = AtomicBoolean(false)
    private val waiting = ArrayList<(DiscoverLayout) -> DiscoverLayout>()

    /** The layout now: the default until the saved one has been read. */
    val layout: StateFlow<DiscoverLayout> = state.asStateFlow()

    /** Opt-in Discover Day Modes state (Workday / Evening / Weekend saved layouts). */
    val dayModes: StateFlow<DayModesState> = dayModesFlow.asStateFlow()

    /** Whether the user arranged the page in Edit Mode: it then stays exactly as they left it (DayLead). */
    val arranged: StateFlow<Boolean> = arrangedState.asStateFlow()

    /** Whether the saved layout has been read, so [layout] is the user's own. */
    val isLoaded: StateFlow<Boolean> = loadedState.asStateFlow()

    init {
        scope.launch {
            val edited = synchronized(lock) {
                ensureLoadedLocked()
            }
            if (edited) save()
        }
    }

    /**
     * Loads both [KEY] and [KEY_DAY_MODES] from SharedPreferences if not yet loaded, draining any
     * [waiting] edits. Must be called under [lock]. Returns true if queued edits modified disk state.
     */
    private fun ensureLoadedLocked(): Boolean {
        if (loaded) return false
        val p = prefs()
        val raw = p.getString(KEY, null)
        val saved = decodeLayout(raw)
        val rawDayModes = p.getString(KEY_DAY_MODES, null)
        val parsedDayModes = decodeDayModesBlob(rawDayModes)
        var next = saved
        if (parsedDayModes != null) {
            modeLayouts.clear()
            modeLayouts.putAll(parsedDayModes.layouts)
            val cfg = parsedDayModes.config
            val active = if (cfg.enabled && cfg.autoSwitch) {
                DiscoverDayMode.forLocalTime()
            } else cfg.activeMode
            dayModesFlow.value = cfg.copy(activeMode = active)
            if (cfg.enabled) {
                next = modeLayouts[active] ?: saved
            }
        }
        for (change in waiting) next = change(next)
        val any = waiting.isNotEmpty()
        waiting.clear()
        loaded = true
        if (raw != null || rawDayModes != null || any) hasPersisted = true
        val normalized = normalizedLayout(next)
        if (dayModesFlow.value.enabled) {
            modeLayouts[dayModesFlow.value.activeMode] = normalized
        }
        arrangedState.value = p.getBoolean(KEY_ARRANGED, false)
        state.value = normalized
        loadedState.value = true
        return any
    }

    /** Every widget ID referenced by the active layout OR any saved Day Mode layout (prevents deleting inactive modes' widgets). */
    fun allReferencedWidgetIds(): Set<Int> = synchronized(lock) {
        val out = HashSet<Int>()
        for (card in state.value.cards) {
            if (card.kind == CardKind.APP && card.widgetId != 0) out += card.widgetId
        }
        for (lay in modeLayouts.values) {
            for (card in lay.cards) {
                if (card.kind == CardKind.APP && card.widgetId != 0) out += card.widgetId
            }
        }
        out
    }

    /** Every site URL (raw & normalized) referenced by the active layout OR any saved Day Mode layout. */
    fun allReferencedSiteUrls(): Set<String> = synchronized(lock) {
        val out = HashSet<String>()
        fun collect(lay: DiscoverLayout) {
            for (card in lay.cards) {
                if (card.kind == CardKind.SITE && !card.url.isNullOrBlank()) {
                    out += card.url
                    (normalizeSiteAddress(card.url) as? SiteAddressResult.Ok)?.let { out += it.address.url }
                }
            }
        }
        collect(state.value)
        for (lay in modeLayouts.values) collect(lay)
        out
    }

    /** Every saved-search query still referenced by the active layout or any retained Day Mode layout. */
    fun allReferencedSavedQueries(): Set<String> = synchronized(lock) {
        val out = HashSet<String>()
        fun collect(lay: DiscoverLayout) {
            for (card in lay.cards) {
                if (card.kind == CardKind.SEARCH && !card.query.isNullOrBlank()) out += card.query
            }
        }
        collect(state.value)
        for (lay in modeLayouts.values) collect(lay)
        out
    }

    /**
     * When Day Modes is disabled, propagate explicit deletions of custom App widget, Website, or Saved Search cards
     * into retained [modeLayouts] so `AppWidgetHost` IDs, Website caches, and saved-search markers are never leaked.
     */
    private fun pruneDeletedCustomCardsLocked(prev: DiscoverLayout, next: DiscoverLayout) {
        if (dayModesFlow.value.enabled || modeLayouts.isEmpty()) return
        val prevWidgets = prev.cards.mapNotNullTo(HashSet()) { if (it.kind == CardKind.APP && it.widgetId != 0) it.widgetId else null }
        val nextWidgets = next.cards.mapNotNullTo(HashSet()) { if (it.kind == CardKind.APP && it.widgetId != 0) it.widgetId else null }
        val removedWidgets = prevWidgets - nextWidgets

        fun siteKey(raw: String): String = (normalizeSiteAddress(raw) as? SiteAddressResult.Ok)?.address?.url ?: raw
        val prevSites = prev.cards.mapNotNullTo(HashSet()) { if (it.kind == CardKind.SITE && !it.url.isNullOrBlank()) siteKey(it.url) else null }
        val nextSites = next.cards.mapNotNullTo(HashSet()) { if (it.kind == CardKind.SITE && !it.url.isNullOrBlank()) siteKey(it.url) else null }
        val removedSites = prevSites - nextSites

        val prevQueries = prev.cards.mapNotNullTo(HashSet()) { if (it.kind == CardKind.SEARCH && !it.query.isNullOrBlank()) it.query else null }
        val nextQueries = next.cards.mapNotNullTo(HashSet()) { if (it.kind == CardKind.SEARCH && !it.query.isNullOrBlank()) it.query else null }
        val removedQueries = prevQueries - nextQueries

        if (removedWidgets.isEmpty() && removedSites.isEmpty() && removedQueries.isEmpty()) return
        for (mode in modeLayouts.keys.toList()) {
            val saved = modeLayouts[mode] ?: continue
            val filtered = saved.cards.filterNot { card ->
                (card.kind == CardKind.APP && card.widgetId in removedWidgets) ||
                    (card.kind == CardKind.SITE && !card.url.isNullOrBlank() && siteKey(card.url) in removedSites) ||
                    (card.kind == CardKind.SEARCH && !card.query.isNullOrBlank() && card.query in removedQueries)
            }
            if (filtered.size != saved.cards.size) {
                modeLayouts[mode] = normalizedLayout(saved.copy(cards = filtered))
            }
        }
    }

    /**
     * Makes [layout], as [arranged] by the user or not, Discover's layout, tidied ([normalizedLayout]) and saved; ignored
     * until the saved one is read.
     */
    fun update(layout: DiscoverLayout, arranged: Boolean = arrangedState.value) {
        synchronized(lock) {
            if (!loaded) return
            hasPersisted = true
            arrangedState.value = arranged
            val prev = state.value
            val next = normalizedLayout(layout)
            state.value = next
            if (dayModesFlow.value.enabled) {
                modeLayouts[dayModesFlow.value.activeMode] = next
            } else {
                pruneDeletedCustomCardsLocked(prev, next)
            }
        }
        save()
    }

    /** Applies [change] to the layout, now or, before the saved layout is read, to it once it is. */
    fun edit(change: (DiscoverLayout) -> DiscoverLayout) {
        synchronized(lock) {
            if (!loaded) {
                waiting += change
                return
            }
            hasPersisted = true
            val prev = state.value
            val next = normalizedLayout(change(prev))
            state.value = next
            if (dayModesFlow.value.enabled) {
                modeLayouts[dayModesFlow.value.activeMode] = next
            } else {
                pruneDeletedCustomCardsLocked(prev, next)
            }
        }
        save()
    }

    /** Turns opt-in Discover Day Modes (Workday / Evening / Weekend) on or off without losing any cards. */
    fun setDayModesEnabled(enabled: Boolean) {
        synchronized(lock) {
            if (!loaded) return
            val cur = dayModesFlow.value
            if (cur.enabled == enabled) return
            hasPersisted = true
            if (enabled) {
                val base = state.value
                for (mode in DiscoverDayMode.entries) {
                    if (mode !in modeLayouts) modeLayouts[mode] = base
                }
                modeLayouts[cur.activeMode] = base
            }
            dayModesFlow.value = cur.copy(enabled = enabled)
        }
        save()
    }

    /** Enables or disables automatic Workday / Evening / Weekend switching by local clock. */
    fun setDayModesAutoSwitch(autoSwitch: Boolean, nowMs: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            if (!loaded) return
            val cur = dayModesFlow.value
            if (cur.autoSwitch == autoSwitch) return
            hasPersisted = true
            manualOverrideBucket = null
            val nextMode = if (cur.enabled && autoSwitch) DiscoverDayMode.forLocalTime(nowMs) else cur.activeMode
            if (cur.enabled && nextMode != cur.activeMode) {
                modeLayouts[cur.activeMode] = state.value
                state.value = normalizedLayout(modeLayouts[nextMode] ?: state.value)
            }
            dayModesFlow.value = cur.copy(autoSwitch = autoSwitch, activeMode = nextMode)
        }
        save()
    }

    /** Switches Discover immediately to [mode]'s saved layout (saving the outgoing mode first). */
    fun selectDayMode(mode: DiscoverDayMode) {
        val changed = synchronized(lock) {
            if (!loaded) return@synchronized false
            val cur = dayModesFlow.value
            if (!cur.enabled || cur.activeMode == mode) return@synchronized false
            hasPersisted = true
            val naturalBucket = DiscoverDayMode.forLocalTime()
            manualOverrideBucket = if (cur.autoSwitch && mode != naturalBucket) naturalBucket else null
            modeLayouts[cur.activeMode] = state.value
            val target = normalizedLayout(modeLayouts[mode] ?: state.value)
            modeLayouts[mode] = target
            dayModesFlow.value = cur.copy(activeMode = mode)
            state.value = target
            true
        }
        if (changed) save()
    }

    /**
     * Applies the local-time Day Mode when both Day Modes and Auto-Switch are enabled,
     * respecting a user's manual mode selection until the clock enters the next time bucket.
     */
    fun syncAutoDayMode(nowMs: Long = System.currentTimeMillis()) {
        val changed = synchronized(lock) {
            if (!loaded) return@synchronized false
            val cur = dayModesFlow.value
            if (!cur.enabled || !cur.autoSwitch) return@synchronized false
            val desired = DiscoverDayMode.forLocalTime(nowMs)
            if (manualOverrideBucket == desired) return@synchronized false
            manualOverrideBucket = null
            if (desired == cur.activeMode) return@synchronized false
            hasPersisted = true
            modeLayouts[cur.activeMode] = state.value
            val target = normalizedLayout(modeLayouts[desired] ?: state.value)
            modeLayouts[desired] = target
            dayModesFlow.value = cur.copy(activeMode = desired)
            state.value = target
            true
        }
        if (changed) save()
    }

    internal fun exportDayModesSnapshot(stripAppCards: Boolean): String? = synchronized(lock) {
        val cfg = dayModesFlow.value
        if (!cfg.enabled && modeLayouts.isEmpty()) return null
        val snapshotLayouts = java.util.EnumMap<DiscoverDayMode, DiscoverLayout>(DiscoverDayMode::class.java)
        for ((m, lay) in modeLayouts) {
            snapshotLayouts[m] = if (stripAppCards) lay.copy(cards = lay.cards.filter { it.kind != CardKind.APP }) else lay
        }
        encodeDayModesBlob(cfg, snapshotLayouts)
    }

    internal fun restoreDayModesAndCommit(
        config: DayModesState,
        sanitizedLayouts: Map<DiscoverDayMode, DiscoverLayout>
    ) {
        synchronized(writeLock) {
            val layoutSnap: String
            val dmSnap: String?
            synchronized(lock) {
                ensureLoadedLocked()
                hasPersisted = true
                manualOverrideBucket = null
                modeLayouts.clear()
                for ((m, lay) in sanitizedLayouts) {
                    modeLayouts[m] = normalizedLayout(lay)
                }
                dayModesFlow.value = config
                if (config.enabled) {
                    modeLayouts[config.activeMode]?.let { state.value = it }
                }
                layoutSnap = encodeLayout(state.value)
                dmSnap = exportDayModesSnapshot(stripAppCards = false)
            }
            prefs().edit(commit = true) {
                putString(KEY, layoutSnap)
                if (dmSnap != null) putString(KEY_DAY_MODES, dmSnap) else remove(KEY_DAY_MODES)
            }
        }
    }

    /**
     * Atomically restores Discover's primary layout and/or Day Modes from backup under [writeLock] + [lock],
     * reading all existing local APP/SITE cards across ALL modes BEFORE mutating, leaving out websites not already on
     * this phone, disabling stale Day Modes when restoring a layout-only pre-Day-Modes backup,
     * committing synchronously, and returning restored parts, obsolete local site URLs, and whether any backup website
     * cards were skipped as device-local.
     */
    internal fun restoreBackupAtomically(
        parsedLayout: DiscoverLayout?,
        parsedDayModes: DecodedDayModes?
    ): DiscoverRestoreOutcome {
        if (parsedLayout == null && parsedDayModes == null) return DiscoverRestoreOutcome(0, emptyList(), false)
        synchronized(writeLock) {
            val layoutSnap: String
            val dmSnap: String?
            val urlsToRemove = ArrayList<String>()
            var skippedSiteCards = false
            val restoredParts = (if (parsedLayout != null) 1 else 0) + (if (parsedDayModes != null) 1 else 0)
            synchronized(lock) {
                ensureLoadedLocked()
                val localSiteUrls = HashSet<String>()
                val priorRawSiteUrls = LinkedHashSet<String>()
                val localAppCardsByWidgetId = LinkedHashMap<Int, CardSpec>()
                val localAppCardsByMode = java.util.EnumMap<DiscoverDayMode, List<CardSpec>>(DiscoverDayMode::class.java)

                fun collectLocal(lay: DiscoverLayout) {
                    for (card in lay.cards) {
                        if (card.kind == CardKind.APP && card.widgetId != 0) {
                            localAppCardsByWidgetId.putIfAbsent(card.widgetId, card)
                        } else if (card.kind == CardKind.SITE && !card.url.isNullOrBlank()) {
                            priorRawSiteUrls += card.url
                            localSiteUrls += (normalizeSiteAddress(card.url) as? SiteAddressResult.Ok)?.address?.url
                                ?: card.url
                        }
                    }
                }
                collectLocal(state.value)
                for ((m, lay) in modeLayouts) {
                    collectLocal(lay)
                    localAppCardsByMode[m] = lay.cards.filter { it.kind == CardKind.APP }
                }
                val allLocalApps = localAppCardsByWidgetId.values.toList()

                fun sanitize(lay: DiscoverLayout, preservedApps: List<CardSpec>): DiscoverLayout {
                    val clean = lay.cards.mapNotNull { card ->
                        when (card.kind) {
                            CardKind.APP -> null
                            CardKind.SITE -> {
                                val normalized = (normalizeSiteAddress(card.url.orEmpty()) as? SiteAddressResult.Ok)
                                if (normalized != null && normalized.address.url in localSiteUrls) {
                                    card.copy(url = normalized.address.url)
                                } else {
                                    if (normalized != null) skippedSiteCards = true
                                    null
                                }
                            }
                            else -> card
                        }
                    }
                    return normalizedLayout(DiscoverLayout(clean + preservedApps, lay.hidden))
                }

                hasPersisted = true
                manualOverrideBucket = null

                if (parsedDayModes != null) {
                    val sanitizedModes = java.util.EnumMap<DiscoverDayMode, DiscoverLayout>(DiscoverDayMode::class.java)
                    val placedWidgetIds = HashSet<Int>()
                    for ((m, lay) in parsedDayModes.layouts) {
                        val modeApps = localAppCardsByMode[m].orEmpty()
                        modeApps.forEach { if (it.widgetId != 0) placedWidgetIds += it.widgetId }
                        sanitizedModes[m] = sanitize(lay, modeApps)
                    }
                    val orphanApps = allLocalApps.filter { it.widgetId !in placedWidgetIds }
                    val cfg = parsedDayModes.config
                    modeLayouts.clear()
                    modeLayouts.putAll(sanitizedModes)
                    dayModesFlow.value = cfg
                    if (cfg.enabled) {
                        val activeLay = sanitizedModes[cfg.activeMode]
                            ?: parsedLayout?.let { sanitize(it, emptyList()) }
                            ?: sanitize(state.value, emptyList())
                        val mergedActive = if (orphanApps.isNotEmpty()) {
                            normalizedLayout(activeLay.copy(cards = activeLay.cards + orphanApps))
                        } else activeLay
                        modeLayouts[cfg.activeMode] = mergedActive
                        state.value = mergedActive
                    } else if (parsedLayout != null) {
                        state.value = sanitize(parsedLayout, allLocalApps)
                    }
                } else if (parsedLayout != null) {
                    // Layout-only backup (e.g. from before Day Modes existed): clear stale Day Modes so cold start
                    // doesn't immediately revert the restored layout to an old Workday/Evening blob.
                    modeLayouts.clear()
                    dayModesFlow.value = DayModesState()
                    state.value = sanitize(parsedLayout, allLocalApps)
                }

                val acceptedNormalized = HashSet<String>()
                fun collectAccepted(lay: DiscoverLayout) {
                    for (card in lay.cards) {
                        if (card.kind == CardKind.SITE && !card.url.isNullOrBlank()) {
                            acceptedNormalized += (normalizeSiteAddress(card.url) as? SiteAddressResult.Ok)?.address?.url
                                ?: card.url
                        }
                    }
                }
                collectAccepted(state.value)
                for (lay in modeLayouts.values) collectAccepted(lay)

                for (rawUrl in priorRawSiteUrls) {
                    val normalized = (normalizeSiteAddress(rawUrl) as? SiteAddressResult.Ok)?.address?.url ?: rawUrl
                    if (normalized !in acceptedNormalized) urlsToRemove += rawUrl
                }

                layoutSnap = encodeLayout(state.value)
                dmSnap = exportDayModesSnapshot(stripAppCards = false)
            }
            prefs().edit(commit = true) {
                putString(KEY, layoutSnap)
                if (dmSnap != null) putString(KEY_DAY_MODES, dmSnap) else remove(KEY_DAY_MODES)
            }
            return DiscoverRestoreOutcome(restoredParts, urlsToRemove, skippedSiteCards)
        }
    }

    /**
     * Applies [change] and commits synchronously to disk. Intended for off-main backup restore paths so returning
     * `true` guarantees both in-memory state and preferences are durable before process death.
     */
    internal fun editAndCommit(change: (DiscoverLayout) -> DiscoverLayout): Pair<DiscoverLayout, DiscoverLayout> {
        synchronized(writeLock) {
            val before: DiscoverLayout
            val after: DiscoverLayout
            val dmSnap: String?
            synchronized(lock) {
                ensureLoadedLocked()
                before = state.value
                after = normalizedLayout(change(before))
                hasPersisted = true
                state.value = after
                if (dayModesFlow.value.enabled) {
                    modeLayouts[dayModesFlow.value.activeMode] = after
                }
                dmSnap = exportDayModesSnapshot(stripAppCards = false)
            }
            prefs().edit(commit = true) {
                putString(KEY, encodeLayout(after))
                if (dmSnap != null) putString(KEY_DAY_MODES, dmSnap) else remove(KEY_DAY_MODES)
            }
            return before to after
        }
    }

    /** Ensures built-in [kinds] are no longer hidden in the layout (used when explicitly turned on in Settings). */
    fun unhideKinds(kinds: Set<CardKind>) {
        if (kinds.isEmpty()) return
        val shouldSave = synchronized(lock) {
            if (!loaded) {
                waiting += { now -> unhideInLayout(now, kinds) }
                return
            }
            val current = state.value
            val updated = normalizedLayout(unhideInLayout(current, kinds))
            if (updated == current) {
                false
            } else {
                hasPersisted = true
                state.value = updated
                if (dayModesFlow.value.enabled) {
                    modeLayouts[dayModesFlow.value.activeMode] = updated
                }
                true
            }
        }
        if (shouldSave) save()
    }

    private fun unhideInLayout(now: DiscoverLayout, kinds: Set<CardKind>): DiscoverLayout {
        val remainingHidden = now.hidden - kinds
        if (remainingHidden == now.hidden && kinds.all { k -> now.cards.any { it.kind == k } }) {
            return now
        }
        val present = now.cards.mapTo(HashSet()) { it.kind }
        val additions = CardKind.ALL_BUILT_IN.filter { it in kinds && it !in present }.map {
            CardSpec(id = it.key, kind = it)
        }
        return now.copy(cards = now.cards + additions, hidden = remainingHidden)
    }

    /** Applies [preset] to the saved layout while keeping custom app and website cards intact. */
    fun applyPreset(preset: DiscoverLayoutPreset) {
        edit { DiscoverLayout.applyPreset(it, preset) }
    }

    /** Resets Discover back to the default layout while keeping custom cards intact. */
    fun resetLayout() {
        applyPreset(DiscoverLayoutPreset.CLASSIC)
    }

    /** Coalesced off-main writes serialized under [writeLock], always saving the latest layout and Day Modes snapshot. */
    private fun save() {
        if (!savePending.compareAndSet(false, true)) return
        scope.launch {
            while (true) {
                savePending.set(false)
                synchronized(writeLock) {
                    val snapshot = encodeLayout(state.value)
                    val dmSnap = exportDayModesSnapshot(stripAppCards = false)
                    prefs().edit {
                        putString(KEY, snapshot)
                        putBoolean(KEY_ARRANGED, arrangedState.value)
                        if (dmSnap != null) putString(KEY_DAY_MODES, dmSnap) else remove(KEY_DAY_MODES)
                    }
                }
                if (!savePending.get()) break
            }
        }
    }

    private fun prefs() = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}

@SuppressLint("StaticFieldLeak") // the application context, which lives as long as the process
@Volatile
private var instance: CardLayoutStore? = null

/** The app's one [CardLayoutStore]. */
internal fun cardLayoutStore(context: Context): CardLayoutStore =
    instance ?: synchronized(CardLayoutStore::class.java) {
        instance ?: CardLayoutStore(context.applicationContext).also { instance = it }
    }

/** The longest layout a backup may restore: far more than a page of cards needs. */
private const val MAX_BACKUP_LAYOUT = 256 * 1024

/**
 * Discover's layout as the app's backup carries it ([encodeLayout]'s JSON), or null when the page was never changed
 * from today's. App cards are left out: each is a widget bound on this phone alone, which no other phone or reinstall
 * has. Off the main thread.
 */
internal fun layoutForBackup(context: Context): String? {
    val active = instance?.takeIf { it.isLoaded.value && it.hasPersisted }
    val layout = if (active != null) {
        active.layout.value
    } else {
        val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val saved = prefs.getString(KEY, null) ?: return null
        instance?.takeIf { it.isLoaded.value }?.layout?.value ?: decodeLayout(saved)
    }
    return encodeLayout(layout.copy(cards = layout.cards.filter { it.kind != CardKind.APP }))
}

/**
 * Makes a backup's [json] ([layoutForBackup]) Discover's layout: its cards, places, shapes and hidden parts, checked as
 * any saved layout is ([decodeLayout]). App cards in the file are left out and this phone's own app cards stay, after
 * the restored ones.
 *
 * Unconsented external website URLs from a backup are never silently planted onto this phone: a [CardKind.SITE] entry is restored only if its normalized URL was already present on this
 * phone, preserving the user's own already-added sites while blocking third-party background HTTPS beacon injection.
 * That holds with Tor selected or Web search off too: a kept card fetches nothing until websites may be read again.
 * Website cards that do not remain after restore are forgotten from the local site cache.
 *
 * Returns false, and nothing changed, when [json] isn't a layout or is one a newer version made.
 */
internal fun restoreLayout(context: Context, json: String): Boolean {
    if (json.isBlank() || json.length > MAX_BACKUP_LAYOUT) return false
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return false
    if (root.optJSONArray("cards") == null) return false
    // A newer version's layout would read as the default and wipe this phone's website cards: it changes nothing.
    if (root.optInt("version", 0) > VERSION) return false
    val restored = decodeLayout(json)
    val candidateCards = restored.cards.mapNotNull { card ->
        when (card.kind) {
            CardKind.APP -> null
            CardKind.SITE -> (normalizeSiteAddress(card.url.orEmpty()) as? SiteAddressResult.Ok)?.let { card.copy(url = it.address.url) }
            else -> card
        }
    }
    val sites = AndroidSiteCards.get(context)
    val urlsToRemove = ArrayList<String>()
    cardLayoutStore(context).editAndCommit { current ->
        val localSiteUrls = current.cards.mapNotNullTo(HashSet()) { card ->
            if (card.kind == CardKind.SITE) {
                (normalizeSiteAddress(card.url.orEmpty()) as? SiteAddressResult.Ok)?.address?.url ?: card.url
            } else {
                null
            }
        }
        val cards = candidateCards.filter { card ->
            card.kind != CardKind.SITE || (card.url != null && card.url in localSiteUrls)
        }
        val acceptedUrls = cards.mapNotNullTo(HashSet()) { if (it.kind == CardKind.SITE) it.url else null }
        for (card in current.cards) {
            if (card.kind == CardKind.SITE && card.url != null) {
                val normalized = (normalizeSiteAddress(card.url) as? SiteAddressResult.Ok)?.address?.url ?: card.url
                if (normalized !in acceptedUrls) urlsToRemove += card.url
            }
        }
        DiscoverLayout(cards + current.cards.filter { it.kind == CardKind.APP }, restored.hidden)
    }
    urlsToRemove.forEach(sites::remove)
    return true
}

internal data class DecodedDayModes(
    val config: DayModesState,
    val layouts: Map<DiscoverDayMode, DiscoverLayout>
)

private fun encodeDayModesBlob(
    config: DayModesState,
    layouts: Map<DiscoverDayMode, DiscoverLayout>
): String {
    val modesObj = JSONObject()
    for ((mode, layout) in layouts) {
        modesObj.put(mode.key, JSONObject(encodeLayout(layout)))
    }
    return JSONObject()
        .put("version", 1)
        .put("enabled", config.enabled)
        .put("active", config.activeMode.key)
        .put("autoSwitch", config.autoSwitch)
        .put("modes", modesObj)
        .toString()
}

private fun decodeDayModesBlob(json: String?): DecodedDayModes? {
    if (json.isNullOrBlank() || json.length > MAX_BACKUP_LAYOUT) return null
    return runCatching {
        val root = JSONObject(json)
        if (root.optInt("version", 0) != 1) return null
        if (!root.has("enabled")) return null
        val modesObj = root.optJSONObject("modes") ?: return null
        val enabled = root.optBoolean("enabled", false)
        val active = DiscoverDayMode.of(root.optString("active")) ?: DiscoverDayMode.WORKDAY
        val autoSwitch = root.optBoolean("autoSwitch", false)
        val layouts = java.util.EnumMap<DiscoverDayMode, DiscoverLayout>(DiscoverDayMode::class.java)
        for (mode in DiscoverDayMode.entries) {
            val mObj = modesObj.optJSONObject(mode.key) ?: continue
            if (mObj.optInt("version", 0) > VERSION) return null
            if (mObj.optJSONArray("cards") == null) continue
            layouts[mode] = decodeLayout(mObj.toString())
        }
        DecodedDayModes(DayModesState(enabled, active, autoSwitch), layouts)
    }.getOrNull()
}

internal data class DiscoverRestoreOutcome(
    val restoredParts: Int,
    val urlsToRemove: List<String>,
    val skippedSiteCards: Boolean
)

/**
 * Atomically restores Discover's primary layout and/or Day Modes from backup, keeping every
 * local device-bound APP widget and pre-existing consented local SITE card across all modes.
 */
internal fun restoreDiscoverLayoutsDetailed(
    context: Context,
    layoutJson: String?,
    dayModesJson: String?
): com.pixel.intelligentsearch.core.backup.DiscoverBackupPart.RestoreResult {
    val parsedLayout = layoutJson?.takeIf { it.isNotBlank() && it.length <= MAX_BACKUP_LAYOUT }?.let { raw ->
        val root = runCatching { JSONObject(raw) }.getOrNull() ?: return@let null
        if (root.optJSONArray("cards") == null) return@let null
        if (root.optInt("version", 0) > VERSION) return@let null
        decodeLayout(raw)
    }
    val parsedDayModes = dayModesJson?.let { decodeDayModesBlob(it) }
    if (parsedLayout == null && parsedDayModes == null) {
        return com.pixel.intelligentsearch.core.backup.DiscoverBackupPart.RestoreResult(0)
    }

    val outcome = cardLayoutStore(context).restoreBackupAtomically(
        parsedLayout = parsedLayout,
        parsedDayModes = parsedDayModes
    )
    if (outcome.urlsToRemove.isNotEmpty()) {
        val sites = AndroidSiteCards.get(context)
        outcome.urlsToRemove.forEach(sites::remove)
    }
    return com.pixel.intelligentsearch.core.backup.DiscoverBackupPart.RestoreResult(
        restoredParts = outcome.restoredParts,
        skippedSiteCards = outcome.skippedSiteCards
    )
}

internal fun restoreDiscoverLayouts(
    context: Context,
    layoutJson: String?,
    dayModesJson: String?
): Int = restoreDiscoverLayoutsDetailed(context, layoutJson, dayModesJson).restoredParts

/** Exports opt-in Discover Day Modes for encrypted backup, stripping device-bound APP widget cards. */
internal fun dayModesForBackup(context: Context): String? {
    val active = instance?.takeIf { it.isLoaded.value && it.hasPersisted }
    if (active != null) return active.exportDayModesSnapshot(stripAppCards = true)
    val raw = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY_DAY_MODES, null) ?: return null
    val decoded = decodeDayModesBlob(raw) ?: return null
    val stripped = decoded.layouts.mapValues { (_, lay) -> lay.copy(cards = lay.cards.filter { it.kind != CardKind.APP }) }
    return encodeDayModesBlob(decoded.config, stripped)
}

/** A new id for one of the user's own cards, unique for the card's life. */
internal fun newCardId(): String = "card-" + UUID.randomUUID().toString()

/** The least a card's place can be, as a fraction of the page's width, and the most a box can be tall (dp). */
private const val MIN_WIDTH = 0.1f
private const val MAX_BOX_DP = 900f

/** The most space a card may leave above itself, in dp. */
private const val MAX_GAP_DP = 2_000f

/**
 * [layout] made whole: one card per id and per built-in kind, frames within the page, known shapes only, the shape
 * form only for kinds with a shaped design, site cards with a url and app cards with a widget, a kind both on the page
 * and hidden kept on the page, and every built-in kind either on the page or hidden; a kind in neither is added at the
 * end, full width.
 */
internal fun normalizedLayout(layout: DiscoverLayout): DiscoverLayout {
    val ids = HashSet<String>()
    val kinds = HashSet<CardKind>()
    val cards = ArrayList<CardSpec>()
    for (card in layout.cards) {
        if (card.kind.builtIn && card.kind in kinds) continue
        if (card.kind == CardKind.SITE && card.url.isNullOrBlank()) continue
        if (card.kind == CardKind.APP && card.widgetId == 0) continue
        if (card.kind == CardKind.SEARCH && card.query.isNullOrBlank()) continue
        val id = if (card.id.isBlank() || card.id in ids) (if (card.kind.builtIn) card.kind.key else newCardId()) else card.id
        if (id in ids) continue
        ids += id
        kinds += card.kind
        cards += card.copy(
            id = id,
            frame = tidyFrame(card.frame),
            form = if (card.kind.shaped) card.form else CardForm.CARD,
            shape = card.shape.takeIf { it in CARD_SHAPES } ?: CARD_SHAPES.first(),
            query = if (card.kind == CardKind.SEARCH) card.query else null
        )
    }
    val hidden = layout.hidden.filter { it.builtIn && it !in kinds }.toSet()
    for (kind in CardKind.PAGE_ORDER) {
        if (kind !in kinds && kind !in hidden && kind.key !in ids) {
            cards += CardSpec(id = kind.key, kind = kind)
            ids += kind.key
        }
    }
    return DiscoverLayout(cards, hidden)
}

/** [frame] within the page: a width from a tenth to all of it, starting where the card still fits. */
private fun tidyFrame(frame: CardFrame): CardFrame {
    fun Float.orZero() = if (isNaN()) 0f else this
    val width = frame.width.orZero().coerceIn(MIN_WIDTH, 1f)
    return CardFrame(
        x = frame.x.orZero().coerceIn(0f, 1f - width),
        width = width,
        height = frame.height.orZero().coerceIn(0f, MAX_BOX_DP),
        gap = frame.gap.orZero().coerceIn(0f, MAX_GAP_DP)
    )
}

/** [layout] as the JSON the store keeps. */
internal fun encodeLayout(layout: DiscoverLayout): String {
    val cards = JSONArray()
    for (card in layout.cards) {
        cards.put(
            JSONObject().apply {
                put("id", card.id)
                put("kind", card.kind.key)
                put("x", card.frame.x.toDouble())
                put("width", card.frame.width.toDouble())
                if (card.frame.height > 0f) put("height", card.frame.height.toDouble())
                if (card.frame.gap > 0f) put("gap", card.frame.gap.toDouble())
                if (card.form == CardForm.SHAPE) put("form", "shape")
                put("shape", card.shape)
                if (card.private) put("private", true)
                if (card.widgetId != 0) put("widgetId", card.widgetId)
                card.provider?.let { put("provider", it) }
                card.url?.let { put("url", it) }
                card.query?.let { put("query", it) }
            }
        )
    }
    return JSONObject()
        .put("version", VERSION)
        .put("cards", cards)
        .put("hidden", JSONArray(layout.hidden.map { it.key }))
        .toString()
}

/**
 * The layout in [json] ([encodeLayout]'s form, or the grid of cells version 1 kept), made whole ([normalizedLayout]);
 * [DiscoverLayout.DEFAULT] when there is none or it can't be read. Cards of a kind this version doesn't know are left out.
 */
internal fun decodeLayout(json: String?): DiscoverLayout {
    if (json.isNullOrBlank()) return DiscoverLayout.DEFAULT
    return try {
        val root = JSONObject(json)
        val version = root.optInt("version", 0)
        if (version > VERSION) return DiscoverLayout.DEFAULT
        val list = root.getJSONArray("cards")
        val cells = CellCursor()
        val cards = (0 until list.length()).mapNotNull { i ->
            val o = list.optJSONObject(i) ?: return@mapNotNull null
            val kind = CardKind.of(o.optString("kind")) ?: return@mapNotNull null
            val (frame, form) = if (version >= 2) {
                CardFrame(
                    x = o.optDouble("x", 0.0).toFloat(),
                    width = o.optDouble("width", 1.0).toFloat(),
                    height = o.optDouble("height", 0.0).toFloat(),
                    gap = o.optDouble("gap", 0.0).toFloat()
                ) to (if (o.optString("form") == "shape") CardForm.SHAPE else CardForm.CARD)
            } else {
                cells.place(kind, o)
            }
            CardSpec(
                id = o.optString("id"),
                kind = kind,
                frame = frame,
                form = form,
                shape = o.optString("shape", CARD_SHAPES.first()),
                private = o.optBoolean("private", false),
                widgetId = o.optInt("widgetId", 0),
                provider = o.optString("provider").takeIf { o.has("provider") && it.isNotBlank() },
                url = o.optString("url").takeIf { o.has("url") && it.isNotBlank() },
                query = o.optString("query").takeIf { o.has("query") && it.isNotBlank() }?.take(MAX_SAVED_QUERY)
            )
        }
        val hiddenList = root.optJSONArray("hidden") ?: JSONArray()
        val hidden = (0 until hiddenList.length()).mapNotNull { CardKind.of(hiddenList.optString(it)) }.toSet()
        // Before version 3 an app card's full card was its widget's text redrawn, and new ones started as shapes; app
        // cards are now the app's live widget, so the ones made before become it once (they can be made shapes again).
        val live = if (version < 3) {
            cards.map { card ->
                if (card.kind == CardKind.APP && card.form == CardForm.SHAPE) {
                    card.copy(form = CardForm.CARD, frame = card.frame.copy(width = maxOf(card.frame.width, 0.5f)))
                } else card
            }
        } else cards
        normalizedLayout(DiscoverLayout(live, hidden))
    } catch (_: Exception) {
        DiscoverLayout.DEFAULT
    }
}

/**
 * Version 1's cards on a 4-across grid, laid left to right into freeform places: a full-width card on a row of its
 * own, narrower ones side by side while they fit. A card that was about square in a shaped kind becomes a shape.
 */
private class CellCursor {
    private var used = 0

    fun place(kind: CardKind, o: JSONObject): Pair<CardFrame, CardForm> {
        val natural = o.has("natural")
        val columns = (if (natural) o.optInt("natural", 4) else o.optInt("columns", 2)).coerceIn(1, 4)
        val rows = if (natural) 0 else o.optInt("rows", 2).coerceIn(1, 8)
        if (used + columns > 4) used = 0
        val x = used / 4f
        used = (used + columns) % 4
        val form = if (!natural && kind.shaped && columns < rows * 1.5f) CardForm.SHAPE else CardForm.CARD
        val height = if (!natural && !kind.builtIn && form == CardForm.CARD) rows * 90f else 0f
        return CardFrame(x, columns / 4f, height) to form
    }
}
