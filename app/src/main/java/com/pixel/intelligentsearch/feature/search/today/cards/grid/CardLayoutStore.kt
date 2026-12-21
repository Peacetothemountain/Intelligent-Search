package com.pixel.intelligentsearch.feature.search.today.cards.grid

import android.annotation.SuppressLint
import android.content.Context
import androidx.core.content.edit
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.security.NetworkPolicy
import com.pixel.intelligentsearch.feature.search.today.cards.CARD_SHAPES
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardFrame
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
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
    private val lock = Any()
    private val writeLock = Any()
    private var loaded = false
    @Volatile
    internal var hasPersisted = false
        private set
    private val savePending = AtomicBoolean(false)
    private val waiting = ArrayList<(DiscoverLayout) -> DiscoverLayout>()

    /** The layout now: the default until the saved one has been read. */
    val layout: StateFlow<DiscoverLayout> = state.asStateFlow()

    /** Whether the saved layout has been read, so [layout] is the user's own. */
    val isLoaded: StateFlow<Boolean> = loadedState.asStateFlow()

    init {
        scope.launch {
            val raw = prefs().getString(KEY, null)
            val saved = decodeLayout(raw)
            val edited = synchronized(lock) {
                if (loaded) return@synchronized false
                var next = saved
                for (change in waiting) next = change(next)
                val any = waiting.isNotEmpty()
                waiting.clear()
                loaded = true
                if (raw != null || any) hasPersisted = true
                state.value = normalizedLayout(next)
                loadedState.value = true
                any
            }
            if (edited) save()
        }
    }

    /** Makes [layout] Discover's layout, tidied ([normalizedLayout]) and saved; ignored until the saved one is read. */
    fun update(layout: DiscoverLayout) {
        synchronized(lock) {
            if (!loaded) return
            hasPersisted = true
            state.value = normalizedLayout(layout)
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
            state.value = normalizedLayout(change(state.value))
        }
        save()
    }

    /**
     * Applies [change] and commits synchronously to disk. Intended for off-main backup restore paths so returning
     * `true` guarantees both in-memory state and preferences are durable before process death.
     */
    internal fun editAndCommit(change: (DiscoverLayout) -> DiscoverLayout): Pair<DiscoverLayout, DiscoverLayout> {
        synchronized(writeLock) {
            val (before, after) = synchronized(lock) {
                val base = if (loaded) {
                    state.value
                } else {
                    var initial = decodeLayout(prefs().getString(KEY, null))
                    for (pending in waiting) initial = pending(initial)
                    waiting.clear()
                    loaded = true
                    loadedState.value = true
                    normalizedLayout(initial)
                }
                val next = normalizedLayout(change(base))
                hasPersisted = true
                state.value = next
                base to next
            }
            prefs().edit(commit = true) { putString(KEY, encodeLayout(after)) }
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

    /** Coalesced off-main writes serialized under [writeLock], always saving the latest layout snapshot. */
    private fun save() {
        if (!savePending.compareAndSet(false, true)) return
        scope.launch {
            while (true) {
                savePending.set(false)
                synchronized(writeLock) {
                    val snapshot = encodeLayout(state.value)
                    prefs().edit { putString(KEY, snapshot) }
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
 * Website cards ([CardKind.SITE]) are stripped whenever [allowLocalSiteCards] is false (Tor is selected or Web search
 * is off). Even when [allowLocalSiteCards] is true, unconsented external website URLs from a backup are never silently
 * planted onto this phone: a [CardKind.SITE] entry is restored only if its normalized URL was already present on this
 * phone, preserving the user's own already-added sites while blocking third-party background HTTPS beacon injection.
 * Website cards that do not remain after restore are forgotten from the local site cache.
 *
 * Returns false, and nothing changed, when [json] isn't a layout or is one a newer version made.
 */
internal fun restoreLayout(
    context: Context,
    json: String,
    allowLocalSiteCards: Boolean = NetworkPolicy.siteBlock(SettingsManager.storedPrefs(context)) == null
): Boolean {
    if (json.isBlank() || json.length > MAX_BACKUP_LAYOUT) return false
    val root = runCatching { JSONObject(json) }.getOrNull() ?: return false
    if (root.optJSONArray("cards") == null) return false
    // A newer version's layout would read as the default and wipe this phone's website cards: it changes nothing.
    if (root.optInt("version", 0) > VERSION) return false
    val restored = decodeLayout(json)
    val candidateCards = restored.cards.mapNotNull { card ->
        when (card.kind) {
            CardKind.APP -> null
            CardKind.SITE -> if (allowLocalSiteCards) {
                (normalizeSiteAddress(card.url.orEmpty()) as? SiteAddressResult.Ok)?.let { card.copy(url = it.address.url) }
            } else {
                null
            }
            else -> card
        }
    }
    val sites = AndroidSiteCards.get(context)
    val urlsToRemove = ArrayList<String>()
    cardLayoutStore(context).editAndCommit { current ->
        val localSiteUrls = if (allowLocalSiteCards) {
            current.cards.mapNotNullTo(HashSet()) { card ->
                if (card.kind == CardKind.SITE) {
                    (normalizeSiteAddress(card.url.orEmpty()) as? SiteAddressResult.Ok)?.address?.url ?: card.url
                } else {
                    null
                }
            }
        } else {
            emptySet()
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
        val id = if (card.id.isBlank() || card.id in ids) (if (card.kind.builtIn) card.kind.key else newCardId()) else card.id
        if (id in ids) continue
        ids += id
        kinds += card.kind
        cards += card.copy(
            id = id,
            frame = tidyFrame(card.frame),
            form = if (card.kind.shaped) card.form else CardForm.CARD,
            shape = card.shape.takeIf { it in CARD_SHAPES } ?: CARD_SHAPES.first()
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
                url = o.optString("url").takeIf { o.has("url") && it.isNotBlank() }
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
