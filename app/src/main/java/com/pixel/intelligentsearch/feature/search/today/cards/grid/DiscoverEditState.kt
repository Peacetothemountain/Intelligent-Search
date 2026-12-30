package com.pixel.intelligentsearch.feature.search.today.cards.grid

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProviderInfo
import android.view.View
import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.data.SettingsManager
import com.pixel.intelligentsearch.core.data.settings.rememberSetting
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardFrame
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardMode
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayoutPreset
import com.pixel.intelligentsearch.feature.search.today.cards.DayPage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The narrowest (dp) a card that holds one small fact still reads well at. */
internal const val SMALL_CARD_DP = 160

/*
 * Discover's edit mode: what is selected, the card being moved or pinched, which sheet is open, session undo/redo,
 * layout tidy/organization actions, and every edit, each with its haptic and what TalkBack hears. The page
 * (DiscoverGrid) and the chrome over it share one of these.
 *
 * Editing is freeform: a card follows the finger anywhere and is pinched or dragged by its grips to any size, sideways
 * for width, both ways for a box; a full card made narrower offers its shapes at once. Cards it is moved over make room
 * by moving down, while pure in-place resizes push lower cards down without ever jumping them above the card being
 * sized.
 *
 * NG Designs
 */

/** The sheets edit mode opens from the bottom of the screen. */
internal enum class EditSheet {
    /** Add a card from an app's widget or a website, or toggle built-in parts. */
    ADD,

    /** Fast bird's-eye list to reorder cards, toggle visibility, and tidy the layout. */
    ORGANIZE,

    /** Visual preset picker (Classic, Bento, Compact) with miniature layout previews. */
    LAYOUTS,

    /** Widget picker opened specifically to swap an existing app widget card in place. */
    REPLACE_WIDGET,

    /** Every edit of the selected card as a plain button. */
    ACTIONS,

    /** The Quick controls card's controls, to switch on or off: its own tiles take no touches while editing. */
    CONTROLS
}

/**
 * Edit mode's haptics, the app's two: [TICK] as a gesture does something (a card lifted, lined up, at a step, let go),
 * [REJECT] as an edit is refused or a card reaches its limit.
 */
internal enum class EditHaptic { TICK, REJECT }

/** One message, shown or spoken once even when its words are the same as the last one's, with an [undo] if it has one. */
internal class EditMessage(val text: String, val undo: (() -> Unit)? = null)

/**
 * Where one of the app's own parts stands when it has nothing to show: [note] ("Needs calendar access", "Shows while
 * something is playing"), and, when a tap can change that, what Add to Discover's tile says ([action], "Tap to
 * allow"), what the empty card's own button says ([button], "Allow Calendar Access") and what both do ([fix]: turn the
 * part on, or ask for what it reads).
 */
internal class PartStatus(
    val note: String,
    val action: String? = null,
    val button: String? = null,
    val fix: (() -> Unit)? = null,
    /** What the part waits for the user to allow, when that is what it waits for. */
    val access: CardAccess? = null
) {
    /** Value equality on display/action state (ignoring lambda identity) so status maps don't churn recomposition. */
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is PartStatus) return false
        return note == other.note &&
            action == other.action &&
            button == other.button &&
            access == other.access &&
            (fix != null) == (other.fix != null)
    }

    override fun hashCode(): Int {
        var result = note.hashCode()
        result = 31 * result + (action?.hashCode() ?: 0)
        result = 31 * result + (button?.hashCode() ?: 0)
        result = 31 * result + (access?.hashCode() ?: 0)
        result = 31 * result + (if (fix != null) 1 else 0)
        return result
    }
}

/** What one of the page's own parts can wait for the user to allow, and what allowing it [shows] on the page. */
internal enum class CardAccess(val shows: String) {
    CALENDAR("your next events"),
    NOTIFICATIONS("timers, what's playing and what you missed"),
    LOCATION("the weather where you are")
}

/**
 * One edit of a card: its [label], [icon], whether it can be done now ([enabled]), whether running it closes
 * [EditSheet.ACTIONS] ([closesSheet] is false for repeatable move/resize steps), and doing it ([run]).
 */
internal class CardAction(
    val label: String,
    val icon: ImageVector,
    val enabled: Boolean,
    val closesSheet: Boolean = false,
    val run: () -> Unit
)

/** How a pinch began: the card's place then, how far apart the fingers were across and down, and between them. */
internal class PinchStart(val rect: Rect, val across: Float, val down: Float, val distance: Float, val middle: Offset) {
    /** Which ways the pinch sizes: fingers set side by side size the width only, one above the other the height only. */
    val widthOnly: Boolean get() = down < across * AXIS_LOCK
    val heightOnly: Boolean get() = across < down * AXIS_LOCK

    private companion object {
        /** How much more one way than the other the fingers must be set for the pinch to size that way only. */
        const val AXIS_LOCK = 0.55f
    }
}

/**
 * The grips a selected card has on its bottom edge: [HEIGHT] for height alone, [CORNER] at bottom-right (widening
 * rightward), and [CORNER_START] at bottom-left on flush-right cards (widening leftward cleanly).
 */
internal enum class Grip { HEIGHT, CORNER, CORNER_START }

/** How a grip drag began: the card's place then, and where the finger was (page pixels). */
internal class GripStart(val grip: Grip, val rect: Rect, val finger: Offset)

/**
 * The card being moved or pinched: its place now ([rect], the page's pixels, the card plus half the gap all round),
 * following the fingers, and the lines it lines up with ([guides], page x).
 */
@Stable
internal class ActiveCard(
    val id: String,
    start: Rect,
    internal var grab: Offset,
    internal var reference: Map<String, IntRect>,
    autoHeight: Boolean,
    /** True when the gesture began synchronously during a browsing -> edit-mode transition before quiet cards expanded. */
    internal var needsRebase: Boolean = false,
    /** True when the gesture started as (or crossed into) a move drag rather than an in-place pure resize. */
    hasMoved: Boolean = false
) {
    /** Whether a full card is as tall as its content (no height of its own), as it is being pinched. */
    var autoHeight by mutableStateOf(autoHeight)
    var rect by mutableStateOf(start)
    var guides by mutableStateOf<List<Int>>(emptyList())
    var pinching by mutableStateOf(false)
    var gripping by mutableStateOf(false)
    var hasMoved by mutableStateOf(hasMoved)

    /** The height the card measured at its live width (a full design is as tall as its content). Layout only. */
    internal var measured: Int = start.height.roundToInt()
    internal var atLeast = false
    internal var atFloor = false
    internal var snappedTo: List<Int> = emptyList()
    internal var pinch: PinchStart? = null
    internal var grip: GripStart? = null
    internal var postPinchFinger: Offset? = null
    /** Pending scroll delta (px) while a browsing -> edit-mode rebase waits for `ScrollState` to shift and re-place. */
    internal var pendingScrollOffsetY: Float = 0f
    /** Grid root Y right before `dispatchRawDelta`, cleared once `onGloballyPositioned` sees the scrolled placement. */
    internal var preScrollGridY: Float? = null

    /** True for grips and in-place pinches: these push cards below down without ever triggering insertion reordering. */
    internal val isPureResize: Boolean get() = grip != null || !hasMoved
}

/**
 * Discover's edit mode, shared by [DiscoverGrid] and [DiscoverEditChrome]: whether the page is [editing], the
 * [selectedId] card, the open [sheet], the card being moved or pinched ([active]), and the card whose shapes are
 * offered ([strip]). The grid keeps it up to date with the layout and where the cards are; every edit goes through
 * [commit] to the page's onLayoutChange.
 */
@Stable
internal class DiscoverEditState(
    private val view: View,
    private val vibration: State<Boolean>,
    private val animations: State<Boolean>,
    internal val scope: CoroutineScope
) {
    /** Whether the page is being edited. */
    var editing by mutableStateOf(false)
        private set

    /** The selected card's id, framed with its inspector controls. */
    var selectedId by mutableStateOf<String?>(null)
        internal set

    /** The open sheet, if any. */
    var sheet by mutableStateOf<EditSheet?>(null)
        internal set

    /** The card whose shapes are offered in the inspector tray. */
    var strip by mutableStateOf<String?>(null)
        internal set

    /** The widget card id being replaced while [EditSheet.REPLACE_WIDGET] is open. */
    var replaceTargetId by mutableStateOf<String?>(null)
        internal set

    /** Whether in-session Undo / Redo / Revert are currently available. */
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var canRevert by mutableStateOf(false)
        private set

    /** True when the current layout has vertical gaps or unbalanced half-width tiles that [tidyLayout] can clean up. */
    var hasUntidyLayout by mutableStateOf(false)
        private set

    internal var active by mutableStateOf<ActiveCard?>(null)
    internal var message by mutableStateOf<EditMessage?>(null)
    internal var announcement by mutableStateOf<EditMessage?>(null)

    /** A card to bring into view once it is laid out (one just added or opened from Quiet cards). */
    internal var reveal by mutableStateOf<String?>(null)

    /** A card just let go, and where it was drawn, so it glides from there to its place. */
    internal var landed: Pair<String, Offset>? = null

    /**
     * Scroll-anchor request captured right before entering or exiting Edit Mode: `(cardId, oldTopInRootPx)` so
     * [DiscoverGrid] compensates `ScrollState` on the first post-transition layout pass and prevents sudden jumps.
     */
    internal var pendingScrollAnchor: Pair<String, Float>? = null

    /** True once [DiscoverGrid] has completed at least one layout pass in Edit Mode. */
    internal var editLayoutCommitted: Boolean = false

    /** The last [editing] mode for which [DiscoverGrid]'s measure pass has completed. */
    internal var committedEditing: Boolean = false

    // What the grid and chrome keep current, read by the gestures and edits (never drawn from).
    internal var layout: DiscoverLayout = DiscoverLayout.DEFAULT
        set(value) {
            field = value
            refreshDerivedFlags()
        }

    /** The user's saved layout captured when entering Edit Mode, so Reset restores their own style instead of wiping it. */
    private var savedOnEnter: DiscoverLayout? = null
    private var editedSinceEnter: Boolean = false
    private var rebasedAfterLoad: Boolean = false
    private val undoStack = ArrayDeque<DiscoverLayout>()
    private val redoStack = ArrayDeque<DiscoverLayout>()

    internal var onLayoutChange: (DiscoverLayout) -> Unit = {}
    /** How the default arrangement is shown now. */
    internal var dayPage: DayPage by mutableStateOf(DayPage())

    /** The narrowest (dp) [spec]'s full design reads well at: a card with one small fact now fits half a phone's width. */
    internal fun minCardDp(spec: CardSpec): Int =
        if (spec.kind in dayPage.small) SMALL_CARD_DP else spec.kind.minCardDp

    /** The one card drawn in the accent color, so the page has a place to start reading. */
    internal var accent: CardKind? by mutableStateOf(null)
    internal var onEditingChanged: (Boolean) -> Unit = {}
    internal var onHoldWidget: (Int) -> Unit = {}
    internal var onReleaseWidget: (Int) -> Unit = {}
    internal var shown: (CardSpec) -> Boolean = { true }
    /** Predicate for cards that remain visible in normal browsing (used to pick a surviving scroll anchor on [exit]). */
    internal var browsingShown: (CardSpec) -> Boolean = { true }

    /**
     * State-backed map of where each built-in part stands when switched off or empty. Updating this map only notifies
     * readers when an actual status value changes (rather than assigning a new function reference every recomposition).
     */
    internal var partStatuses by mutableStateOf<Map<CardKind, PartStatus>>(emptyMap())
        private set

    internal fun updatePartStatuses(statuses: Map<CardKind, PartStatus>) {
        if (partStatuses != statuses) {
            partStatuses = statuses
        }
    }

    /** Stable lookup for [kind]'s status, reading from [partStatuses] so sheets follow grants/toggles without churn. */
    internal fun partStatusFor(kind: CardKind): PartStatus =
        partStatuses[kind] ?: DEFAULT_PART_STATUS

    internal var label: (CardSpec) -> String = { it.kind.label }

    /** Edit-mode-only real card title (never used for browsing semantics so private cards stay opaque while browsing). */
    internal var editTitle: (CardSpec) -> String = { it.kind.label }

    /** The least side (dp) a card's shape reads at. */
    internal var minShape: (CardSpec) -> Float = { 96f }
    internal var onRemoveCustom: (CardSpec) -> Unit = {}
    internal var density: Density = Density(1f)

    /** The page's width of places and the space between cards, in pixels. */
    internal var page: Int = 0
    internal var gap: Int = 0

    /** Where each card on the page is, its place (page pixels), as last laid out, and the order they were laid in. */
    internal var slots by mutableStateOf<Map<String, IntRect>>(emptyMap())
    internal var arranged: Arranged? = null

    /** The places the page was last laid out from, and how near a card sticks to the one above (pixels). */
    internal var flowCards: List<FlowCard> = emptyList()
    internal var stick: Int = 0

    /** Each full card's place height when it is as tall as its content, as last laid out, so a pinch can snap back to it. */
    internal val naturalHeights = HashMap<String, Int>()
    /** Last measured grid page width (px), persisted on state so fold/unfold while unmounted still invalidates [naturalHeights]. */
    internal var lastMeasuredPageWidth: Int = 0
    internal var gridCoords: LayoutCoordinates? = null
    internal var chromeCoords: LayoutCoordinates? = null
    internal var topBarBottom by mutableFloatStateOf(0f)
    internal var bottomBarTop by mutableFloatStateOf(Float.MAX_VALUE)
    /** Measured pixel height of the visible docked Edit Mode bar (including nav margin) for dynamic clearance. */
    internal var dockHeightPx by mutableFloatStateOf(0f)
    /** Last resting Edit Mode dock height, held steady while dragging so bottom scroll bounds never snap mid-grab. */
    internal var restingDockHeightPx by mutableFloatStateOf(0f)
    internal var scroll: ScrollState? = null

    internal val animate: Boolean get() = animations.value

    private fun px(dp: Float): Float = with(density) { dp.dp.toPx() }
    private fun dp(px: Float): Float = with(density) { px.toDp().value }

    private fun refreshDerivedFlags() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
        canRevert = savedOnEnter != null && savedOnEnter != layout
        hasUntidyLayout = computeHasUntidyLayout(layout, shown)
    }

    /** Recomputes [hasUntidyLayout] when card visibility ([shown]) changes independently of [layout]. */
    internal fun refreshTidyFlag() {
        hasUntidyLayout = computeHasUntidyLayout(layout, shown)
    }

    /** Card-ID order from the latest internal [DiscoverEditState] mutation so [NewCards] only reacts to external adds. */
    internal var lastInternalCardIds: List<String>? = null
        private set

    // ---------------------------------------------------------------------------------------------------------------
    // Feedback

    /**
     * Plays the app's one haptic for [EditHaptic.TICK], or its cancel half for [EditHaptic.REJECT], when the app's
     * Vibration setting is on. Played for what a gesture does and for an edit refused; a button's tap is the button's.
     */
    internal fun haptic(kind: EditHaptic) {
        if (!vibration.value) return
        val engine = runCatching { PixelHapticEngine.get(view.context) }.getOrNull() ?: return
        if (kind == EditHaptic.REJECT) engine.performPredictiveBackCancelHaptic(view) else engine.performPredictiveBackHaptic(view)
    }

    /** Has TalkBack say [text]. */
    internal fun announce(text: String) {
        announcement = EditMessage(text)
    }

    /** Shows [text] briefly at the bottom of the page, with an Undo button when [undo] is given, and has TalkBack say it. */
    internal fun say(text: String, undo: (() -> Unit)? = null) {
        message = EditMessage(text, undo)
    }

    /**
     * How long a message stays for one that would stay [ms]: longer for people who have asked Android for more time to
     * read and act (Accessibility, Time to take action). [action] for a message with a button.
     */
    internal var timeout: (ms: Long, action: Boolean) -> Long = { ms, _ -> ms }

    /**
     * Custom (`APP` / `SITE`) cards touched during an active Edit Mode session. Their widgets remain held in
     * `AndroidWidgetCards` for the entire session so Undo, Redo, and Reset can never unbind a live widget or orphan a
     * website cache; reconciliation runs atomically in [flushRemoval] on [exit] / dispose.
     */
    private val sessionCustomCards = LinkedHashMap<String, CardSpec>()
    private val heldWidgets = HashSet<Int>()

    /** Built-in cards as they were when they last left the page, so showing one again brings back its size, shape and privacy. */
    private val hiddenBuiltIns = HashMap<CardKind, CardSpec>()

    /** Outside-edit single pending removal timer (e.g. removing a broken widget card from browsing). */
    private var pendingRemoval: Pair<CardSpec, Job>? = null

    /** Widget ids held from cleanup right now (in addition to central session holds in AndroidWidgetCards). */
    internal val pendingWidgets: Set<Int>
        get() {
            val out = HashSet<Int>(heldWidgets)
            pendingRemoval?.first?.widgetId?.takeIf { it != 0 }?.let { out += it }
            return out
        }

    /** Backwards-compatible single pending widget accessor. */
    internal val pendingWidget: Int? get() = pendingWidgets.firstOrNull()

    private fun trackSessionCustom(spec: CardSpec) {
        if (spec.kind.builtIn) return
        sessionCustomCards[spec.id] = spec
        if (spec.kind == CardKind.APP && spec.widgetId != 0 && heldWidgets.add(spec.widgetId)) {
            onHoldWidget(spec.widgetId)
        }
    }

    /** Tracks any newly added custom cards during Edit Mode so Reset -> Undo never unbinds them. */
    internal fun trackCustomCards(cards: List<CardSpec>) {
        if (!editing) return
        for (card in cards) {
            if (!card.kind.builtIn) trackSessionCustom(card)
        }
    }

    /**
     * Reconciles all deferred custom-card removals against the final [layout] and releases session widget holds.
     * Safe to invoke on [exit] or view disposal: any card still present in [layout] is preserved intact.
     */
    internal fun flushRemoval() {
        val pending = pendingRemoval
        pendingRemoval = null
        pending?.second?.cancel()

        val candidates = LinkedHashMap<String, CardSpec>()
        for ((id, spec) in sessionCustomCards) candidates[id] = spec
        if (pending != null) candidates[pending.first.id] = pending.first
        sessionCustomCards.clear()

        val currentLayout = layout
        // Release this session's widget holds BEFORE calling onRemoveCustom so AndroidWidgetCards.remove() deletes
        // widgets no longer held by any other Edit Mode host while preserving widgets still held elsewhere.
        val toRelease = heldWidgets.toList()
        heldWidgets.clear()
        for (widgetId in toRelease) {
            onReleaseWidget(widgetId)
        }
        for (spec in candidates.values) {
            if (currentLayout.cards.none { it.id == spec.id }) {
                onRemoveCustom(spec)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Edit mode

    /** Captures a focal card's current screen Y before an edit-mode transition so the viewport stays anchored. */
    private fun captureScrollAnchor(preferredId: String?, browsingOnly: Boolean = false) {
        val grid = gridCoords?.takeIf { it.isAttached } ?: return
        val topOfGrid = grid.localToRoot(Offset.Zero).y
        val eligible: (String) -> Boolean = if (browsingOnly) {
            { id -> spec(id)?.let(browsingShown) == true }
        } else {
            { true }
        }
        val candidateId = preferredId?.takeIf { it in slots && eligible(it) }
            ?: slots.entries
                .asSequence()
                .filter { (id, _) -> eligible(id) }
                .map { (id, rect) -> id to (topOfGrid + rect.top) }
                .filter { (_, rootY) -> rootY >= topBarBottom - 40f }
                .minByOrNull { (_, rootY) -> rootY }
                ?.first
            ?: slots.entries
                .asSequence()
                .filter { (id, _) -> eligible(id) }
                .minByOrNull { (_, rect) -> rect.top }
                ?.key
        val rect = candidateId?.let { slots[it] } ?: return
        pendingScrollAnchor = candidateId to (topOfGrid + rect.top)
    }

    /** Rebases [savedOnEnter] once if Edit Mode was entered before [CardLayoutStore] finished its initial disk read. */
    internal fun syncLoadedLayout(loaded: DiscoverLayout) {
        layout = loaded
        if (editing && !editedSinceEnter && !rebasedAfterLoad) {
            rebasedAfterLoad = true
            savedOnEnter = loaded
            trackCustomCards(loaded.cards)
            refreshDerivedFlags()
        }
    }

    /**
     * Commits any active gesture and reconciles outgoing custom-card removals BEFORE [CardLayoutStore]
     * switches Day Modes so `end()` writes to the outgoing mode rather than overwriting the incoming one.
     */
    internal fun prepareForDayModeSwitch() {
        if (!editing) return
        if (active != null) end()
        flushRemoval()
    }

    /**
     * Rebases Edit Mode cleanly AFTER [CardLayoutStore] switches Discover Day Modes (Workday / Evening /
     * Weekend), resetting undo/redo, selection, and toast state to [newLayout] and recording [newLayout]'s
     * card IDs as internal so [DiscoverGrid] never mistakes existing cards in the incoming mode as newly added.
     */
    internal fun rebaseForDayMode(newLayout: DiscoverLayout) {
        if (!editing) {
            layout = newLayout
            return
        }
        undoStack.clear()
        redoStack.clear()
        selectedId = null
        strip = null
        replaceTargetId = null
        sheet = null
        message = null
        lastInternalCardIds = newLayout.cards.map { it.id }
        editedSinceEnter = false
        rebasedAfterLoad = true
        savedOnEnter = newLayout
        layout = newLayout
        trackCustomCards(newLayout.cards)
        refreshDerivedFlags()
    }

    /**
     * Starts editing with [id] selected. It plays no haptic of its own: the Edit button plays its tap's, and a long
     * press or pinch plays one as it takes the card ([beginMove], [beginPinch]).
     *
     * When [revealCard] is true (e.g. entering from the Quiet cards pill), smoothly scrolls to [id] once laid out.
     */
    fun enter(id: String?, revealCard: Boolean = false) {
        val entering = !editing
        if (entering) {
            if (!revealCard) captureScrollAnchor(id, browsingOnly = false)
            savedOnEnter = layout
            editedSinceEnter = false
            rebasedAfterLoad = false
            undoStack.clear()
            redoStack.clear()
            editLayoutCommitted = false
        }
        editing = true
        if (entering) {
            // Notify overlay gesture lock synchronously so a long-press + immediate drag in `-1` overlay is never stolen.
            onEditingChanged(true)
            trackCustomCards(layout.cards)
        }
        selectedId = id
        if (revealCard && id != null) {
            pendingScrollAnchor = null
            reveal = id
        }
        refreshDerivedFlags()
        announce("Editing Discover. Drag cards to move, pinch or use grips to resize, or open Organize.")
    }

    /** Stops editing: commits any active gesture, clears lingering edit toasts, reconciles custom cards, and exits. */
    fun exit() {
        if (!editing) return
        if (active != null) end()
        captureScrollAnchor(selectedId, browsingOnly = true)
        editing = false
        editLayoutCommitted = false
        onEditingChanged(false)
        message = null
        flushRemoval()
        savedOnEnter = null
        editedSinceEnter = false
        rebasedAfterLoad = false
        undoStack.clear()
        redoStack.clear()
        selectedId = null
        strip = null
        replaceTargetId = null
        lastInternalCardIds = null
        sheet = null
        topBarBottom = 0f
        bottomBarTop = Float.MAX_VALUE
        dockHeightPx = 0f
        restingDockHeightPx = 0f
        refreshDerivedFlags()
        announce("Done editing Discover")
    }

    /** Selects [id] (or nothing); the shapes offered for another card are put away. */
    internal fun select(id: String?) {
        if (id != strip) strip = null
        selectedId = id
    }

    /** Opens [which] (or closes the open sheet). */
    internal fun open(which: EditSheet?) {
        sheet = which
        if (which != EditSheet.REPLACE_WIDGET) {
            replaceTargetId = null
        }
        if (which != null) strip = null
    }

    /** Opens the widget picker directly to replace any existing card/widget [id] in place while keeping its shape. */
    internal fun openReplaceWidget(id: String) {
        spec(id) ?: return
        select(id)
        replaceTargetId = id
        strip = null
        sheet = EditSheet.REPLACE_WIDGET
    }

    /** Offers [id]'s shapes in the inspector tray, or puts them away. */
    internal fun toggleStrip(id: String) {
        strip = if (strip == id) null else id
    }

    /** Makes [new] the page's layout, recording the previous layout on the session Undo stack when [recordHistory] is true. */
    internal fun commit(new: DiscoverLayout, recordHistory: Boolean = true) {
        val prev = layout
        if (new == prev) return
        for (card in prev.cards) {
            if (card.kind.builtIn && new.cards.none { it.kind == card.kind }) hiddenBuiltIns[card.kind] = card
        }
        if (message?.undo != null) message = null
        if (editing && recordHistory) {
            undoStack.addLast(prev)
            while (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
            redoStack.clear()
            editedSinceEnter = true
            trackCustomCards(prev.cards)
            trackCustomCards(new.cards)
        }
        lastInternalCardIds = new.cards.map { it.id }
        layout = new
        onLayoutChange(new)
    }

    /**
     * Adds a custom widget or website card inside Edit Mode through [commit] so Undo, Redo, Revert, and session
     * cleanup stay 100% consistent.
     */
    internal fun addCustomCard(spec: CardSpec) {
        if (spec.kind == CardKind.APP && spec.widgetId != 0 && layout.cards.any { it.kind == CardKind.APP && it.widgetId == spec.widgetId }) {
            return
        }
        commit(layout.copy(cards = layout.cards + spec))
        if (editing) {
            trackSessionCustom(spec)
            select(spec.id)
            reveal = spec.id
        }
    }

    /**
     * Replaces any existing card/widget [oldCardId] in place with a newly bound Android widget ([newCard]), keeping its
     * exact order position, column placement, form ([CardForm.SHAPE] or [CardForm.CARD]), shape, and privacy setting
     * (expanding box minimum width/height only if the replacement widget needs more space). Replaced built-ins are
     * hidden cleanly; replaced custom cards stay held for Undo/Revert until Edit Mode exits.
     */
    internal fun replaceWidgetCard(oldCardId: String, newCard: CardSpec, minWidthFrac: Float = 0f, minHeightDp: Float = 0f) {
        val index = layout.cards.indexOfFirst { it.id == oldCardId }
        if (index < 0) {
            addCustomCard(newCard)
            return
        }
        val oldSpec = layout.cards[index]
        if (!oldSpec.kind.builtIn) trackSessionCustom(oldSpec)
        trackSessionCustom(newCard)
        val targetForm = oldSpec.form
        val targetMode = if (targetForm == CardForm.SHAPE) CardMode.SHAPED else CardMode.BOX
        val targetWidth = if (targetMode == CardMode.BOX) {
            max(oldSpec.frame.width, minWidthFrac).coerceIn(0f, 1f)
        } else {
            oldSpec.frame.width
        }
        val targetX = oldSpec.frame.x.coerceIn(0f, (1f - targetWidth).coerceAtLeast(0f))
        val targetHeight = if (targetMode == CardMode.BOX) {
            max(oldSpec.frame.height.takeIf { it > 0f } ?: newCard.frame.height, minHeightDp)
        } else {
            0f
        }
        val replaced = oldSpec.copy(
            id = newCard.id,
            kind = CardKind.APP,
            widgetId = newCard.widgetId,
            provider = newCard.provider,
            url = null,
            query = null,
            form = targetForm,
            frame = oldSpec.frame.copy(x = targetX, width = targetWidth, height = targetHeight)
        )
        val updated = layout.cards.toMutableList().apply { this[index] = replaced }
        val nextHidden = if (oldSpec.kind.builtIn) layout.hidden + oldSpec.kind else layout.hidden
        val next = layout.copy(cards = updated, hidden = nextHidden)
        commit(next)
        if (editing) {
            select(replaced.id)
            reveal = replaced.id
            say("Widget replaced", sessionToastUndo(next, "Previous widget restored"))
        }
    }

    /**
     * Replaces any existing card/widget [oldCardId] in place with built-in card [newKind], keeping its exact spot,
     * width, shape (when [newKind] supports shapes), and privacy flag. A [newKind] marked private stays private.
     */
    internal fun replaceWithBuiltIn(oldCardId: String, newKind: CardKind) {
        if (!newKind.builtIn) return
        val index = layout.cards.indexOfFirst { it.id == oldCardId }
        if (index < 0) return
        val oldSpec = layout.cards[index]
        if (oldSpec.kind == newKind) {
            say("Already using this widget")
            return
        }
        if (!oldSpec.kind.builtIn) trackSessionCustom(oldSpec)
        val targetForm = if (oldSpec.form == CardForm.SHAPE && newKind.shaped) CardForm.SHAPE else CardForm.CARD
        val targetHeight = if (targetForm == CardForm.SHAPE || !oldSpec.kind.builtIn) 0f else oldSpec.frame.height
        val newWas = layout.cards.firstOrNull { it.kind == newKind } ?: hiddenBuiltIns[newKind]
        val replaced = CardSpec(
            id = newKind.key,
            kind = newKind,
            frame = oldSpec.frame.copy(height = targetHeight),
            form = targetForm,
            shape = oldSpec.shape,
            private = oldSpec.private || newWas?.private == true
        )
        val updated = layout.cards.toMutableList()
        val existingNewIdx = updated.indexOfFirst { it.kind == newKind }
        updated[index] = replaced
        if (existingNewIdx >= 0 && existingNewIdx != index) {
            updated.removeAt(existingNewIdx)
        }
        val nextHidden = (layout.hidden - newKind).let { if (oldSpec.kind.builtIn) it + oldSpec.kind else it }
        val next = tidyHalfColumnsOnly(layout.copy(cards = updated, hidden = nextHidden), shown)
        commit(next)
        if (editing) {
            select(replaced.id)
            reveal = replaced.id
            say("Widget replaced", sessionToastUndo(next, "Previous widget restored"))
        }
    }

    /**
     * Replaces any existing card/widget [oldCardId] in place with a website card ([newCard]), keeping its exact spot,
     * column placement, privacy flag, and chosen form/shape (defaulting to the replaced card's form/shape).
     */
    internal fun replaceWithSite(oldCardId: String, newCard: CardSpec) {
        val index = layout.cards.indexOfFirst { it.id == oldCardId }
        if (index < 0) {
            addCustomCard(newCard)
            return
        }
        val oldSpec = layout.cards[index]
        if (!oldSpec.kind.builtIn) trackSessionCustom(oldSpec)
        trackSessionCustom(newCard)
        val targetForm = newCard.form
        val targetHeight = if (targetForm == CardForm.SHAPE) {
            0f
        } else {
            oldSpec.frame.height.takeIf { it > 0f } ?: newCard.frame.height
        }
        val replaced = oldSpec.copy(
            id = newCard.id,
            kind = CardKind.SITE,
            widgetId = 0,
            provider = null,
            url = newCard.url,
            query = null,
            form = targetForm,
            shape = newCard.shape,
            frame = oldSpec.frame.copy(height = targetHeight)
        )
        val updated = layout.cards.toMutableList().apply { this[index] = replaced }
        val nextHidden = if (oldSpec.kind.builtIn) layout.hidden + oldSpec.kind else layout.hidden
        val next = layout.copy(cards = updated, hidden = nextHidden)
        commit(next)
        if (editing) {
            select(replaced.id)
            reveal = replaced.id
            say("Widget replaced", sessionToastUndo(next, "Previous widget restored"))
        }
    }

    /** Steps one edit back in the current Edit Mode session. */
    internal fun undo() {
        val prev = undoStack.removeLastOrNull() ?: return
        if (message?.undo != null) message = null
        val before = layout
        redoStack.addLast(before)
        while (redoStack.size > MAX_HISTORY) redoStack.removeFirst()
        trackCustomCards(before.cards)
        trackCustomCards(prev.cards)
        lastInternalCardIds = prev.cards.map { it.id }
        layout = prev
        onLayoutChange(prev)
        if (selectedId != null && prev.cards.none { it.id == selectedId }) select(null)
        announce("Undone")
    }

    /** Re-applies the last undone edit in the current Edit Mode session. */
    internal fun redo() {
        val next = redoStack.removeLastOrNull() ?: return
        if (message?.undo != null) message = null
        val before = layout
        undoStack.addLast(before)
        while (undoStack.size > MAX_HISTORY) undoStack.removeFirst()
        trackCustomCards(before.cards)
        trackCustomCards(next.cards)
        lastInternalCardIds = next.cards.map { it.id }
        layout = next
        onLayoutChange(next)
        if (selectedId != null && next.cards.none { it.id == selectedId }) select(null)
        announce("Redone")
    }

    /** Unified toast-Undo closure that pops the matching top entry of [undoStack] cleanly when still current. */
    private fun sessionToastUndo(committed: DiscoverLayout, restoredText: String = "Previous layout restored"): () -> Unit = {
        if (editing && layout == committed && canUndo) {
            undo()
            announce(restoredText)
        }
    }

    internal fun spec(id: String): CardSpec? = layout.cards.firstOrNull { it.id == id }

    /** What TalkBack hears for [spec]: its label, and while editing its form, private status, and how to change it. */
    internal fun describe(spec: CardSpec): String {
        val base = if (editing) editTitle(spec) else label(spec)
        if (!editing) return base
        val form = if (spec.mode == CardMode.SHAPED) ", ${shapeName(spec.shape)} shape" else ""
        val privacy = if (spec.private) ", private" else ""
        val across = (spec.frame.width * 100).roundToInt()
        return "$base$form$privacy, $across percent wide. Drag to move, pinch to resize, or double tap for actions."
    }

    /** The card under [at] (page pixels): the one being moved first, then the topmost place that holds it. */
    internal fun cardAt(at: Offset): String? {
        active?.let { if (it.rect.contains(at)) return it.id }
        return slots.entries.lastOrNull { (_, rect) ->
            at.x >= rect.left && at.x < rect.right && at.y >= rect.top && at.y < rect.bottom
        }?.key
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Sizes

    /** The narrowest [spec]'s place can be in [mode], in pixels: its design's least width, plus the gap. */
    internal fun leastWidth(spec: CardSpec, mode: CardMode = spec.mode): Float = gap + px(
        when (mode) {
            CardMode.NATURAL -> if (spec.kind.shaped) minShape(spec) else spec.kind.minCardDp.toFloat()
            CardMode.SHAPED -> minShape(spec)
            CardMode.BOX -> maxOf(spec.kind.minCardDp.toFloat(), widgetLeastDp(spec)?.first ?: 0f)
        }
    )

    /**
     * Runtime minimum width fraction for [spec] at the current [page] width. Clamped at render/measure time without
     * destructively overwriting persisted user fractions when opening Discover on a narrow screen.
     */
    internal fun runtimeMinWidthFraction(spec: CardSpec): Float {
        val pagePx = page.toFloat().takeIf { it > 0f } ?: return 0f
        if (spec.kind != CardKind.APP || spec.mode != CardMode.BOX) return 0f
        val least = widgetLeastDp(spec) ?: return 0f
        if (least.first <= 0f) return 0f
        return (leastWidth(spec) / pagePx).coerceIn(0f, 1f)
    }

    /**
     * Width-independent runtime minimum width (dp) for a live [CardMode.BOX] widget, safe to read even when
     * [DiscoverGrid] is not mounted (such as unfolded foldable two-pane browsing).
     */
    internal fun runtimeMinWidthDp(spec: CardSpec): Float {
        if (spec.kind != CardKind.APP || spec.mode != CardMode.BOX) return 0f
        val least = widgetLeastDp(spec)?.first ?: 0f
        return if (least > 0f) maxOf(spec.kind.minCardDp.toFloat(), least) else 0f
    }

    /**
     * Runtime minimum height (dp) for [spec] when rendered as a live box widget, applied without overwriting saved
     * user frames.
     */
    internal fun runtimeMinHeightDp(spec: CardSpec): Float {
        if (spec.kind != CardKind.APP || spec.mode != CardMode.BOX) return 0f
        return widgetLeastDp(spec)?.second ?: 0f
    }

    /**
     * The least height (dp) [spec] can be given: an app's widget as short as its app lets a launcher make it (one short
     * row at least); a website's box keeps room for its picture and words.
     */
    private fun leastHeightDp(spec: CardSpec): Float = when {
        spec.mode == CardMode.BOX && spec.kind == CardKind.APP -> maxOf(MIN_HEIGHT_DP, widgetLeastDp(spec)?.second ?: 0f)
        spec.mode == CardMode.BOX -> BOX_MIN_DP
        else -> MIN_HEIGHT_DP
    }

    /** Each live widget's least width and height (dp), preloaded off-main and keyed by `(widgetId, densityBucket)`. */
    private val widgetLeast = ConcurrentHashMap<Long, Pair<Float, Float>>()

    /** Version tick bumped when off-main widget minimum sizes finish loading so measure passes pick them up. */
    internal var widgetLeastVersion by mutableIntStateOf(0)
        private set

    private fun widgetCacheKey(widgetId: Int, densityValue: Float): Long {
        val bucket = (densityValue * 100f).roundToInt().toLong() and 0xFFFF_FFFFL
        return (widgetId.toLong() shl 32) or bucket
    }

    /** Preloads `AppWidgetProviderInfo` minimum sizes on [Dispatchers.IO] so edit interactions never block Main. */
    internal suspend fun preloadWidgetLeast(widgetIds: List<Int>) {
        if (widgetIds.isEmpty()) return
        val appContext = view.context.applicationContext
        val densityValue = density.density.coerceAtLeast(0.5f)
        val missing = widgetIds.filter { id -> id != 0 && !widgetLeast.containsKey(widgetCacheKey(id, densityValue)) }
        if (missing.isEmpty()) return
        val loaded = withContext(Dispatchers.IO) {
            val mgr = runCatching { AppWidgetManager.getInstance(appContext) }.getOrNull() ?: return@withContext emptyMap()
            val out = HashMap<Long, Pair<Float, Float>>(missing.size)
            for (id in missing) {
                val info = runCatching { mgr.getAppWidgetInfo(id) }.getOrNull() ?: continue
                val across = info.resizeMode and AppWidgetProviderInfo.RESIZE_HORIZONTAL != 0 && info.minResizeWidth > 0
                val down = info.resizeMode and AppWidgetProviderInfo.RESIZE_VERTICAL != 0 && info.minResizeHeight > 0
                val w = if (across) info.minResizeWidth else info.minWidth
                val h = if (down) info.minResizeHeight else info.minHeight
                out[widgetCacheKey(id, densityValue)] = (w / densityValue) to minOf(h / densityValue, BOX_MAX_DP)
            }
            out
        }
        if (loaded.isNotEmpty()) {
            widgetLeast.putAll(loaded)
            widgetLeastVersion++
        }
    }

    private fun widgetLeastDp(spec: CardSpec): Pair<Float, Float>? {
        if (spec.kind != CardKind.APP || spec.mode != CardMode.BOX || spec.widgetId == 0) return null
        val densityValue = density.density.coerceAtLeast(0.5f)
        return widgetLeast[widgetCacheKey(spec.widgetId, densityValue)]
    }

    /**
     * Legacy entry point retained for callers; minimum live-widget bounds are now enforced non-destructively at
     * measure time via [runtimeMinWidthFraction] and [runtimeMinHeightDp] so narrow viewports never overwrite saved
     * multi-column layouts.
     */
    internal fun fitWidgets() {
        val ids = layout.cards.mapNotNull { it.widgetId.takeIf { id -> it.kind == CardKind.APP && id != 0 } }
        if (ids.isEmpty()) return
        scope.launch { preloadWidgetLeast(ids) }
    }

    /** A card's least and a box's most height, in pixels of its place. */
    private fun leastHeight(spec: CardSpec) = gap + px(leastHeightDp(spec))
    private val boxMost get() = gap + px(BOX_MAX_DP)

    /** Whether [spec] can narrow to half width (< 75% of page width). */
    internal fun canBeHalf(spec: CardSpec): Boolean {
        val pagePx = page.toFloat().takeIf { it > 0f } ?: return true
        val halfDp = dp(pagePx * 0.5f - gap)
        val switchToShape = spec.mode == CardMode.NATURAL && spec.kind.shaped && halfDp < minCardDp(spec)
        val minFraction = leastWidth(spec, if (switchToShape) CardMode.SHAPED else spec.mode) / pagePx
        return minFraction < 0.75f
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Moving and pinching

    /** Starts moving [id] under the finger at [finger] (page pixels). */
    internal fun beginMove(id: String, finger: Offset) {
        val current = active
        if (current != null && current.id == id) {
            val adjusted = Offset(finger.x, finger.y + current.pendingScrollOffsetY)
            if (!current.hasMoved && current.pinching) {
                // Lifting one finger slightly before the other at the end of a pure pinch must not immediately trigger a move.
                current.postPinchFinger = adjusted
            } else {
                current.hasMoved = true
                current.postPinchFinger = null
            }
            current.grab = adjusted - current.rect.topLeft
            current.pinch = null
            current.pinching = false
            current.gripping = false
            current.grip = null
            return
        }
        val rect = slots[id]?.toRect() ?: return
        select(id)
        active = ActiveCard(
            id = id,
            start = rect,
            grab = finger - rect.topLeft,
            reference = slots,
            autoHeight = spec(id)?.frame?.height?.let { it <= 0f } ?: true,
            needsRebase = !editLayoutCommitted,
            hasMoved = true
        )
        haptic(EditHaptic.TICK)
    }

    /** Moves the card being moved so the finger, now at [finger], holds it where it took it. */
    internal fun moveTo(finger: Offset) {
        val card = active ?: return
        if (card.pinch != null || card.grip != null) return
        val adjusted = Offset(finger.x, finger.y + card.pendingScrollOffsetY)
        if (!card.hasMoved) {
            val anchor = card.postPinchFinger
            if (anchor != null && (adjusted - anchor).getDistance() <= px(POST_PINCH_DRAG_SLOP_DP)) return
            card.hasMoved = true
            card.postPinchFinger = null
            card.grab = adjusted - card.rect.topLeft
        }
        val width = card.rect.width
        val raw = adjusted.x - card.grab.x
        val snapped = snapLeft(raw.roundToInt(), width.roundToInt(), page, slots, card.id, px(SNAP_DP).roundToInt())
        val left = snapped.value.toFloat().coerceIn(0f, max(0f, page - width))
        val top = adjusted.y - card.grab.y
        lined(card, snapped.guides)
        card.rect = Rect(left, top, left + width, top + card.rect.height)
    }

    /** Starts pinching [id] with fingers at [a] and [b] (page pixels). */
    internal fun beginPinch(id: String, a: Offset, b: Offset) {
        var card = active
        if (card == null || card.id != id) {
            val rect = slots[id]?.toRect() ?: return
            select(id)
            card = ActiveCard(
                id = id,
                start = rect,
                grab = Offset.Zero,
                reference = slots,
                autoHeight = spec(id)?.frame?.height?.let { it <= 0f } ?: true,
                needsRebase = !editLayoutCommitted,
                hasMoved = false
            )
            active = card
            haptic(EditHaptic.TICK)
        }
        val adjMiddle = Offset((a.x + b.x) / 2f, (a.y + b.y) / 2f + card.pendingScrollOffsetY)
        card.pinch = PinchStart(card.rect, abs(a.x - b.x), abs(a.y - b.y), (a - b).getDistance(), adjMiddle)
        card.pinching = true
        card.postPinchFinger = null
        card.atLeast = false
    }

    /** Resizes the card being pinched for fingers now at [a] and [b]; the middle between them moves it too. */
    internal fun pinchTo(a: Offset, b: Offset) {
        val card = active ?: return
        val start = card.pinch ?: return
        val spec = spec(card.id) ?: return
        val adjA = Offset(a.x, a.y + card.pendingScrollOffsetY)
        val adjB = Offset(b.x, b.y + card.pendingScrollOffsetY)
        val soft = px(PINCH_SOFTEN_DP)
        val sx = if (start.heightOnly) 1f else (abs(adjA.x - adjB.x) + soft) / (start.across + soft)
        val sy = if (start.widthOnly) 1f else (abs(adjA.y - adjB.y) + soft) / (start.down + soft)
        val middle = (adjA + adjB) / 2f - start.middle
        if (abs(middle.y) > px(PINCH_MOVE_SLOP_DP)) {
            card.hasMoved = true
        }
        // A card already narrower than its least (the text size went up since) is never made wider by sizing it.
        val least = min(leastWidth(spec), start.rect.width)
        val floor = leastHeight(spec)
        val reach = px(SNAP_DP).roundToInt()
        val page = page.toFloat()
        var width: Float
        var height: Float
        when (spec.mode) {
            CardMode.NATURAL -> {
                val wanted = start.rect.width * sx
                width = wanted.coerceIn(least, page)
                val natural = naturalHeights[card.id]?.toFloat()
                val wasAuto = spec.frame.height <= 0f
                val tall = (start.rect.height * sy).coerceIn(floor, gap + px(MAX_HEIGHT_DP))
                atFloor(card, start.rect.height * sy < floor)
                val auto = (wasAuto && (start.widthOnly || abs(sy - 1f) < 0.04f)) ||
                    (natural != null && abs(tall - natural) < px(SNAP_HEIGHT_DP) && abs(width - start.rect.width) < 1f)
                if (auto && !card.autoHeight && !wasAuto) haptic(EditHaptic.TICK)
                card.autoHeight = auto
                height = if (auto) card.measured.toFloat() else tall
                offerShapes(card, spec, sx < SHRINK_OFFERS)
                atLeast(card, wanted < least, if (spec.kind.shaped) EditHaptic.TICK else EditHaptic.REJECT)
            }
            CardMode.SHAPED -> {
                val scale = (adjA - adjB).getDistance() / start.distance.coerceAtLeast(1f)
                val wanted = start.rect.width * scale
                width = wanted.coerceIn(least, page)
                height = width
                atLeast(card, wanted < least, EditHaptic.REJECT)
            }
            CardMode.BOX -> {
                val wanted = start.rect.width * sx
                width = wanted.coerceIn(least, page)
                height = (start.rect.height * sy).coerceIn(floor, boxMost)
                offerShapes(card, spec, sx < SHRINK_OFFERS)
                atLeast(card, wanted < least, EditHaptic.TICK)
                atFloor(card, start.rect.height * sy < floor)
            }
        }
        val rawWidth = width.roundToInt()
        val snappedW = snapWidth(rawWidth, page.roundToInt(), slots, card.id, reach, least.roundToInt())
        width = snappedW.toFloat().coerceAtMost(page)
        if (spec.mode == CardMode.SHAPED) height = width
        val centerX = start.rect.center.x + middle.x
        val snapped = snapLeft((centerX - width / 2f).roundToInt(), width.roundToInt(), page.roundToInt(), slots, card.id, reach)
        val left = snapped.value.toFloat().coerceIn(0f, max(0f, page - width))
        // Keep top anchored for all card modes so shrinking a shaped/box card never opens a phantom vertical gap.
        val top = start.rect.top + middle.y
        val guides = if (snapped.guides.isNotEmpty()) snapped.guides
        else if (snappedW != rawWidth) listOf((left + width).roundToInt()) else emptyList()
        lined(card, guides)
        card.rect = Rect(left, top, left + width, top + height)
    }

    /** Where the selected card's grips are (page pixels), as last laid out, so a press on one isn't taken as a move. */
    internal var grips: Map<Grip, Rect> = emptyMap()

    /** Starts sizing [id] by its [grip], the finger at [finger] (page pixels). */
    internal fun beginGrip(id: String, grip: Grip, finger: Offset) {
        // A card held by a move or a pinch stays theirs: a pinch's second finger can come down on a grip.
        if (active != null) return
        val rect = slots[id]?.toRect() ?: return
        select(id)
        val card = ActiveCard(id, rect, Offset.Zero, slots, spec(id)?.frame?.height?.let { it <= 0f } ?: true)
        card.grip = GripStart(grip, rect, finger)
        card.gripping = true
        active = card
        haptic(EditHaptic.TICK)
    }

    /**
     * Sizes the card by the grip held, the finger now at [finger]. [Grip.HEIGHT] changes height only; [Grip.CORNER]
     * widens rightward (and shifts flush-right shaped cards leftward as they grow); [Grip.CORNER_START] anchors the
     * right edge so flush-right cards widen smoothly leftward. Emits snap guides and haptics on width snaps.
     */
    internal fun gripTo(finger: Offset) {
        val card = active ?: return
        val start = card.grip ?: return
        val spec = spec(card.id) ?: return
        val d = finger - start.finger
        val page = page.toFloat()
        val least = min(leastWidth(spec), start.rect.width)
        val floor = leastHeight(spec)
        val cornerEnd = start.grip == Grip.CORNER
        val cornerStart = start.grip == Grip.CORNER_START
        val corner = cornerEnd || cornerStart
        val maxWidth = when {
            cornerStart -> start.rect.right.coerceAtMost(page)
            spec.mode == CardMode.SHAPED -> page
            else -> (page - start.rect.left).coerceAtLeast(start.rect.width)
        }
        val wanted = when {
            spec.mode == CardMode.SHAPED && cornerStart -> start.rect.width + (-d.x + d.y) / 2f
            spec.mode == CardMode.SHAPED && cornerEnd -> start.rect.width + (d.x + d.y) / 2f
            cornerStart -> start.rect.width - d.x
            cornerEnd -> start.rect.width + d.x
            else -> start.rect.width
        }
        var width = wanted.coerceIn(least.coerceAtMost(maxWidth), maxWidth)
        var height: Float
        when (spec.mode) {
            CardMode.NATURAL -> {
                val natural = naturalHeights[card.id]?.toFloat()
                val tall = (start.rect.height + d.y).coerceIn(floor, gap + px(MAX_HEIGHT_DP))
                atFloor(card, start.rect.height + d.y < floor)
                val wasAuto = spec.frame.height <= 0f
                val auto = (wasAuto && abs(d.y) < px(SNAP_HEIGHT_DP)) ||
                    (natural != null && abs(tall - natural) < px(SNAP_HEIGHT_DP) && abs(width - start.rect.width) < 1f)
                if (auto && !card.autoHeight) haptic(EditHaptic.TICK)
                card.autoHeight = auto
                height = if (auto) card.measured.toFloat() else tall
                offerShapes(card, spec, corner && width < start.rect.width * SHRINK_OFFERS)
            }
            CardMode.SHAPED -> {
                height = width
            }
            CardMode.BOX -> {
                height = (start.rect.height + d.y).coerceIn(floor, boxMost)
                atFloor(card, start.rect.height + d.y < floor)
                offerShapes(card, spec, corner && width < start.rect.width * SHRINK_OFFERS)
            }
        }
        atLeast(card, wanted < least, EditHaptic.REJECT)
        var snapGuides: List<Int> = emptyList()
        if (corner) {
            val reach = px(SNAP_DP).roundToInt()
            val rawW = width.roundToInt()
            val snappedW = snapWidth(
                rawW,
                page.roundToInt(),
                slots,
                card.id,
                reach,
                least.roundToInt(),
                most = maxWidth.roundToInt()
            )
            width = snappedW.toFloat()
            if (snappedW != rawW) {
                val guideX = if (cornerStart) (start.rect.right - width).roundToInt()
                else min(page, start.rect.left + width).roundToInt()
                snapGuides = listOf(guideX)
            }
        }
        if (spec.mode == CardMode.SHAPED) height = width
        val left = when {
            cornerStart -> (start.rect.right - width).coerceIn(0f, max(0f, page - width))
            else -> start.rect.left.coerceIn(0f, max(0f, page - width))
        }
        lined(card, snapGuides)
        card.rect = Rect(left, start.rect.top, left + width, start.rect.top + height)
    }

    /** A full card made narrower ([shrunk]) offers its shapes at once, with a tick as they come up. */
    private fun offerShapes(card: ActiveCard, spec: CardSpec, shrunk: Boolean) {
        if (shrunk && spec.kind.shaped && strip != card.id) {
            strip = card.id
            haptic(EditHaptic.TICK)
        }
    }

    /** A card went past its least height ([below]): one haptic as it gets there, so the grip doesn't just go dead. */
    private fun atFloor(card: ActiveCard, below: Boolean) {
        if (below && !card.atFloor) haptic(EditHaptic.REJECT)
        card.atFloor = below
    }

    /** A pinch went past the least size ([below]): one [kind] haptic as it gets there. */
    private fun atLeast(card: ActiveCard, below: Boolean, kind: EditHaptic) {
        if (below && !card.atLeast) haptic(kind)
        card.atLeast = below
    }

    /** The card lines up with [guides] now: a tick as it first lines up with new ones. */
    private fun lined(card: ActiveCard, guides: List<Int>) {
        if (guides.isNotEmpty() && guides != card.snappedTo) haptic(EditHaptic.TICK)
        card.snappedTo = guides
        card.guides = guides
    }

    /** Lets the card being moved or pinched go where it would land, and keeps the page that way. */
    internal fun end() {
        val card = active ?: return
        active = null
        // Quick release before the post-enter edit-mode layout pass completed: keep selection cleanly without reordering.
        if (card.needsRebase) return
        val spec = spec(card.id)
        if (spec == null || page <= 0) return

        // Pure in-place resizes (grips and centered pinches) preserve card order and never swap lower cards above.
        if (card.isPureResize) {
            val live = card.rect
            val heightPx = if (spec.mode == CardMode.NATURAL && card.autoHeight) card.measured else live.height.roundToInt()
            val leftPx = live.left.roundToInt().coerceIn(0, max(0, page - live.width.roundToInt()))
            val widthPx = live.width.roundToInt().coerceIn(1, page)
            landed = card.id to live.topLeft
            val drawnDp = dp((widthPx - gap).toFloat())
            val autoShape = spec.mode == CardMode.NATURAL && spec.kind.shaped && drawnDp < minCardDp(spec)
            if (autoShape) {
                fullFrames[spec.id] = spec.frame
            }
            val frame = CardFrame(
                x = leftPx.toFloat() / page,
                width = widthPx.toFloat() / page,
                height = when {
                    autoShape -> spec.frame.height
                    spec.mode == CardMode.BOX -> dp((heightPx - gap).toFloat())
                    spec.mode == CardMode.NATURAL -> if (card.autoHeight) 0f else dp((heightPx - gap).toFloat())
                    else -> spec.frame.height
                },
                gap = spec.frame.gap
            )
            val resized = if (autoShape) spec.copy(frame = frame, form = CardForm.SHAPE) else spec.copy(frame = frame)
            reframe(card.id) { resized }
            haptic(EditHaptic.TICK)
            announce(
                if (autoShape) "${editTitle(spec)}, ${shapeName(resized.shape)} shape"
                else "${editTitle(spec)}, ${(frame.width * 100).roundToInt()} percent wide"
            )
            return
        }

        // Move drag (or translated pinch): resolve placement against the reference map.
        val resolved = if (flowCards.any { it.id == card.id }) {
            val live = card.rect
            val height = if (spec.mode == CardMode.NATURAL && card.autoHeight) card.measured else live.height.roundToInt()
            val cards = flowCards.map { if (it.id == card.id) FlowCard(it.id, live.left.roundToInt(), live.width.roundToInt(), height) else it }
            arrange(cards, card.id, live.top.roundToInt(), Int.MAX_VALUE, card.reference)
        } else arranged
        val rect = resolved?.rects?.get(card.id) ?: return
        landed = card.id to card.rect.topLeft
        val drawnDp = dp((rect.width - gap).toFloat())
        val autoShape = spec.mode == CardMode.NATURAL && spec.kind.shaped && drawnDp < minCardDp(spec)
        if (autoShape) {
            fullFrames[spec.id] = spec.frame
        }
        val frame = CardFrame(
            x = rect.left.toFloat() / page,
            width = rect.width.toFloat() / page,
            height = when {
                autoShape -> spec.frame.height
                spec.mode == CardMode.BOX -> dp((rect.height - gap).toFloat())
                spec.mode == CardMode.NATURAL -> if (card.autoHeight) 0f else dp((rect.height - gap).toFloat())
                else -> spec.frame.height
            },
            // Casual drag drops always pack cleanly with zero accidental whitespace voids.
            gap = 0f
        )
        val moved = if (autoShape) spec.copy(frame = frame, form = CardForm.SHAPE) else spec.copy(frame = frame)
        val rest = layout.cards.filter { it.id != card.id }
        val after = resolved.order.indexOf(card.id).let { resolved.order.getOrNull(it + 1) }
        val at = after?.let { id -> rest.indexOfFirst { it.id == id } }?.takeIf { it >= 0 } ?: rest.size
        val cards = ArrayList(rest).apply { add(at, moved) }
        commit(layout.copy(cards = sortedDown(cards) { resolved.rects[it.id]?.top }))
        haptic(EditHaptic.TICK)
        announce(
            if (autoShape) "${editTitle(spec)}, ${shapeName(moved.shape)} shape"
            else "${editTitle(spec)}, ${(frame.width * 100).roundToInt()} percent wide"
        )
    }

    /** Lets the card being moved go back where it was. */
    internal fun cancel() {
        active = null
    }

    /** Moves the card being moved [by] pixels down the page, as the page scrolls under the finger. */
    internal fun shift(by: Float) {
        val card = active ?: return
        card.rect = card.rect.translate(0f, by)
        card.pinch?.let { card.pinch = PinchStart(it.rect.translate(0f, by), it.across, it.down, it.distance, it.middle + Offset(0f, by)) }
        card.postPinchFinger = card.postPinchFinger?.let { it + Offset(0f, by) }
    }

    // ---------------------------------------------------------------------------------------------------------------
    // Edits & Organization

    /** Changes [id]'s frame by [change], keeping it on the page. */
    private fun reframe(id: String, change: (CardSpec) -> CardSpec) {
        commit(layout.copy(cards = layout.cards.map { if (it.id == id) change(it) else it }))
    }

    /** Each card's size as a full card, kept while its shapes are tried, so Full card puts it back as it was. */
    private val fullFrames = HashMap<String, CardFrame>()

    /** Makes [id] its full card, or its design in [shape]: a full card becomes a shape half the page wide (or as small as it reads). */
    internal fun setForm(id: String, form: CardForm, shape: String? = null) {
        val spec = spec(id) ?: return
        if (form == CardForm.SHAPE && !spec.kind.shaped) return
        if (spec.form == form && (shape == null || shape == spec.shape)) return
        val page = page.toFloat().takeIf { it > 0f } ?: return
        reframe(id) { card ->
            val turned = card.copy(form = form, shape = shape ?: card.shape)
            val least = leastWidth(turned) / page
            if (card.form == CardForm.CARD && form == CardForm.SHAPE) fullFrames[id] = card.frame
            // Back to a full card, it is the size it was before its shapes were tried, where it is now.
            val was = if (card.form == CardForm.SHAPE && form == CardForm.CARD) fullFrames.remove(id) else null
            val width = when {
                card.form == form -> card.frame.width
                form == CardForm.SHAPE -> max(least, min(card.frame.width, 0.5f))
                else -> max(least, was?.width ?: card.frame.width)
            }.coerceAtMost(1f)
            val targetX = if (card.form != form && form == CardForm.SHAPE && width <= 0.52f) {
                pairedHalfX(id, width)
            } else {
                card.frame.x.coerceIn(0f, 1f - width)
            }
            turned.copy(
                frame = card.frame.copy(
                    x = targetX,
                    width = width,
                    height = was?.height ?: card.frame.height,
                    gap = 0f
                )
            )
        }
        announce(if (form == CardForm.SHAPE) "${shapeName(shape ?: spec.shape)} shape" else "Full card")
    }

    /**
     * Picks left (`0f`) or paired right (`1f - targetWidth`) when narrowing [id] to half width, automatically pairing
     * beside an immediately preceding left-aligned half-width card when the right column is free.
     */
    private fun pairedHalfX(id: String, targetWidth: Float): Float {
        val visible = layout.cards.filter { shown(it) }
        val index = visible.indexOfFirst { it.id == id }
        if (index > 0) {
            val prev = visible[index - 1]
            if (prev.frame.width <= 0.52f && prev.frame.x <= 0.05f && prev.frame.x + prev.frame.width + targetWidth <= 1.02f) {
                return (1f - targetWidth).coerceIn(0f, 1f - targetWidth)
            }
        }
        return 0f
    }

    /** Quickly toggles [id] between half-width (50%, auto-paired beside a left neighbor) and full-width (100%). */
    internal fun toggleHalfFull(id: String) {
        val spec = spec(id) ?: return
        val pagePx = page.toFloat().takeIf { it > 0f }
        val currentlyWide = spec.frame.width >= 0.75f
        if (currentlyWide) {
            val halfWidth = 0.5f
            val halfDp = pagePx?.let { dp(it * halfWidth - gap) } ?: 180f
            val switchToShape = spec.mode == CardMode.NATURAL && spec.kind.shaped && halfDp < minCardDp(spec)
            val minFraction = pagePx?.let { leastWidth(spec, if (switchToShape) CardMode.SHAPED else spec.mode) / it } ?: 0.5f
            if (minFraction >= 0.75f) {
                haptic(EditHaptic.REJECT)
                announce("Already as narrow as it goes")
                say("This widget can't be half width")
                return
            }
            if (switchToShape) {
                fullFrames[id] = spec.frame
            }
            val targetWidth = max(halfWidth, minFraction).coerceAtMost(1f)
            val targetX = if (targetWidth <= 0.52f) pairedHalfX(id, targetWidth) else spec.frame.x.coerceIn(0f, 1f - targetWidth)
            reframe(id) { card ->
                card.copy(
                    form = if (switchToShape) CardForm.SHAPE else card.form,
                    frame = card.frame.copy(x = targetX, width = targetWidth, gap = 0f)
                )
            }
            announce("Half width")
        } else {
            val restoredHeight = if (spec.form == CardForm.SHAPE) fullFrames.remove(id)?.height ?: spec.frame.height else spec.frame.height
            reframe(id) { card ->
                card.copy(
                    form = if (card.form == CardForm.SHAPE) CardForm.CARD else card.form,
                    frame = card.frame.copy(x = 0f, width = 1f, height = restoredHeight, gap = 0f)
                )
            }
            announce("Full width")
        }
    }

    /** Zeroes all accidental vertical gaps and neatly balances consecutive half-width cards into 2-column rows. */
    internal fun tidyLayout() {
        val previous = layout
        val next = tidyCards(previous, shown)
        if (next == previous) {
            say("Layout is already tidy")
            return
        }
        commit(next)
        say("Layout tidied", sessionToastUndo(next))
    }

    /** Moves card at [fromIndex] to [toIndex] inside [layout.cards] cleanly. */
    internal fun moveCardInOrder(fromIndex: Int, toIndex: Int, announcedPosition: Int = toIndex + 1) {
        val current = layout.cards
        if (fromIndex !in current.indices || toIndex !in current.indices || fromIndex == toIndex) return
        val mutable = current.toMutableList()
        val moved = mutable.removeAt(fromIndex)
        mutable.add(toIndex, moved.copy(frame = moved.frame.copy(gap = 0f)))
        commit(tidyHalfColumnsOnly(layout.copy(cards = mutable), shown, touchedIds = setOf(moved.id)))
        announce("${editTitle(moved)} moved to position $announcedPosition")
    }

    /** Commits a drag-reordered list of visible card IDs in one atomic Undo step and disk write. */
    internal fun reorderVisibleCards(newVisibleOrder: List<String>) {
        val current = layout.cards
        val currentVisibleIds = current.filter { shown(it) }.map { it.id }
        if (newVisibleOrder.size != currentVisibleIds.size || newVisibleOrder == currentVisibleIds) return
        val visibleSet = currentVisibleIds.toHashSet()
        if (newVisibleOrder.toSet() != visibleSet) return
        val byId = current.associateBy { it.id }
        val reorderedVisible = newVisibleOrder.mapNotNull { byId[it] }
        if (reorderedVisible.size != currentVisibleIds.size) return
        val movedIds = HashSet<String>()
        for (i in newVisibleOrder.indices) {
            if (newVisibleOrder[i] != currentVisibleIds[i]) {
                movedIds += newVisibleOrder[i]
                movedIds += currentVisibleIds[i]
            }
        }
        var visCursor = 0
        val merged = current.map { spec ->
            if (spec.id in visibleSet) {
                reorderedVisible[visCursor++].let { it.copy(frame = it.frame.copy(gap = 0f)) }
            } else {
                spec
            }
        }
        commit(tidyHalfColumnsOnly(layout.copy(cards = merged), shown, touchedIds = movedIds))
        announce("Card order updated")
    }

    /** Moves visible card [id] one step up ([delta] -1) or down ([delta] 1) among currently shown cards. */
    internal fun moveCardById(id: String, delta: Int) {
        val visible = layout.cards.filter { shown(it) }
        val visIdx = visible.indexOfFirst { it.id == id }
        val targetVisIdx = visIdx + delta
        if (visIdx < 0 || targetVisIdx !in visible.indices) return
        val neighborId = visible[targetVisIdx].id
        val current = layout.cards
        val fromIdx = current.indexOfFirst { it.id == id }
        val toIdx = current.indexOfFirst { it.id == neighborId }
        if (fromIdx < 0 || toIdx < 0 || fromIdx == toIdx) return
        moveCardInOrder(fromIdx, toIdx, announcedPosition = targetVisIdx + 1)
    }

    /**
     * Toggles a built-in card [kind] on or off directly from Organize or Add sheets without closing the sheet. Shown
     * again, it comes back at the end of the page as it was: its size, shape and privacy.
     */
    internal fun setBuiltInVisible(kind: CardKind, visible: Boolean) {
        if (!kind.builtIn) return
        if (visible) {
            val alreadyPresent = layout.cards.any { it.kind == kind }
            if (kind !in layout.hidden && alreadyPresent) return
            val spec = hiddenBuiltIns[kind]?.let { it.copy(frame = it.frame.copy(gap = 0f)) } ?: CardSpec(id = kind.key, kind = kind)
            commit(DiscoverLayout(layout.cards.filter { it.id != spec.id } + spec, layout.hidden - kind))
            announce("${kind.label} shown")
        } else {
            val spec = layout.cards.firstOrNull { it.kind == kind } ?: return
            val remaining = layout.cards.filter { it.id != spec.id }
            commit(DiscoverLayout(remaining, layout.hidden + kind))
            if (selectedId == spec.id) select(null)
            announce("${kind.label} hidden")
        }
    }

    /** Applies a 1-tap [preset] layout while preserving custom app/website cards, with Undo. */
    internal fun applyPreset(preset: DiscoverLayoutPreset) {
        val previous = layout
        val arranged = DiscoverLayout.applyPreset(previous, preset)
            .let { if (preset == DiscoverLayoutPreset.CLASSIC) dayPage.show(it) else it }
        val next = arranged.copy(
            cards = arranged.cards.map { card ->
                val wasPrivate = previous.cards.none { it.kind == card.kind } && hiddenBuiltIns[card.kind]?.private == true
                if (wasPrivate) card.copy(private = true) else card
            }
        )
        if (next == previous) return
        select(null)
        commit(next)
        say("${preset.label} layout applied", sessionToastUndo(next))
    }

    /**
     * Reverts Discover back to the layout the user had saved when they entered Edit Mode, so trying out Bento,
     * Classic, or Compact presets never throws away their custom arrangement.
     */
    internal fun resetLayout() {
        val previous = layout
        val target = savedOnEnter ?: previous
        if (target == previous) {
            say("Already at your saved layout")
            return
        }
        select(null)
        commit(target)
        say("Reverted to your saved layout", sessionToastUndo(target))
    }

    /** Makes [id] a tenth of the page wider ([delta] 1) or narrower (-1), auto-converting narrow natural cards to shape. */
    internal fun resize(id: String, delta: Int) {
        val spec = spec(id) ?: return
        val width = resized(spec, delta)
        if (width == null) {
            haptic(EditHaptic.REJECT)
            announce(if (delta < 0) "As small as it goes" else "As wide as it goes")
            return
        }
        val drawnDp = page.takeIf { it > 0 }?.let { dp(width * it - gap) }
        val autoShape = delta < 0 &&
            spec.mode == CardMode.NATURAL &&
            spec.kind.shaped &&
            drawnDp != null &&
            drawnDp < minCardDp(spec)
        if (autoShape) fullFrames[id] = spec.frame
        reframe(id) { card ->
            val frame = card.frame.copy(x = card.frame.x.coerceIn(0f, 1f - width), width = width)
            if (autoShape) card.copy(form = CardForm.SHAPE, frame = frame) else card.copy(frame = frame)
        }
        announce(
            if (autoShape) "${shapeName(spec.shape)} shape, ${(width * 100).roundToInt()} percent wide"
            else "${(width * 100).roundToInt()} percent wide"
        )
    }

    /** [spec]'s width (a fraction of the page) a tenth wider ([delta] 1) or narrower (-1), or null when it can't change. */
    private fun resized(spec: CardSpec, delta: Int): Float? {
        val page = page.toFloat().takeIf { it > 0f } ?: return null
        val least = min(leastWidth(spec) / page, spec.frame.width)
        val width = (spec.frame.width + delta * 0.1f).coerceIn(least.coerceAtMost(1f), 1f)
        return width.takeIf { it != spec.frame.width }
    }

    /** A full card's or a box's height (dp) a step taller ([delta] 1) or shorter (-1), or null when it can't change. */
    private fun stretched(spec: CardSpec, delta: Int): Float? {
        val now = spec.frame.height.takeIf { it > 0f } ?: slots[spec.id]?.let { dp((it.height - gap).toFloat()) } ?: return null
        val most = if (spec.mode == CardMode.BOX) BOX_MAX_DP else MAX_HEIGHT_DP
        val height = (now + delta * HEIGHT_STEP_DP).coerceIn(leastHeightDp(spec), most)
        return height.takeIf { it != now }
    }

    /** Makes a full card or a box a step taller ([delta] 1) or shorter (-1), from the height it has now. */
    internal fun stretch(id: String, delta: Int) {
        val spec = spec(id) ?: return
        // A shape is as tall as it is wide: taller is bigger.
        if (spec.mode == CardMode.SHAPED) return resize(id, delta)
        val height = stretched(spec, delta)
        if (height == null) {
            haptic(EditHaptic.REJECT)
            announce(if (delta > 0) "As tall as it goes" else "As short as it goes")
            return
        }
        reframe(id) { it.copy(frame = it.frame.copy(height = height)) }
        announce(if (delta > 0) "Taller" else "Shorter")
    }

    /** Makes a full card as tall as its content again, after it was given a height of its own. */
    internal fun fitHeight(id: String) {
        val spec = spec(id) ?: return
        if (!hasOwnHeight(spec)) return
        reframe(id) { it.copy(frame = it.frame.copy(height = 0f)) }
        announce("Fits its content")
    }

    /** Whether [spec] is a full card with a height of its own, which [fitHeight] takes away. */
    internal fun hasOwnHeight(spec: CardSpec): Boolean = spec.mode == CardMode.NATURAL && spec.frame.height > 0f

    /** Moves [id] a tenth of the page left ([delta] -1) or right (1). */
    internal fun nudge(id: String, delta: Int) {
        val spec = spec(id) ?: return
        val x = (spec.frame.x + delta * 0.1f).coerceIn(0f, 1f - spec.frame.width)
        if (x == spec.frame.x) {
            haptic(EditHaptic.REJECT)
            announce(if (delta < 0) "Already at the left edge" else "Already at the right edge")
            return
        }
        reframe(id) { it.copy(frame = it.frame.copy(x = x)) }
        announce(if (delta < 0) "Moved left" else "Moved right")
    }

    /** Moves [id] above ([delta] -1) or below (1) the next card it sits over or under. */
    internal fun move(id: String, delta: Int) {
        val cards = layout.cards
        val at = cards.indexOfFirst { it.id == id }
        val other = neighbor(id, delta)
        if (at < 0 || other == null) {
            haptic(EditHaptic.REJECT)
            announce(if (delta < 0) "Already at the top" else "Already at the bottom")
            return
        }
        val rest = cards.filter { it.id != id }.toMutableList()
        val to = rest.indexOf(other) + if (delta < 0) 0 else 1
        rest.add(to, cards[at].copy(frame = cards[at].frame.copy(gap = 0f)))
        commit(layout.copy(cards = rest))
        announce(if (delta < 0) "Moved up" else "Moved down")
    }

    /** The next card above ([delta] -1) or below (1) that [id] sits under or over, if there is one to move past. */
    private fun neighbor(id: String, delta: Int): CardSpec? {
        val mine = slots[id] ?: return null
        val cards = layout.cards
        val at = cards.indexOfFirst { it.id == id }
        if (at < 0) return null
        val near = if (delta < 0) (at - 1 downTo 0) else (at + 1 until cards.size)
        return near.map { cards[it] }.firstOrNull { c -> slots[c.id]?.let { overlapsAcross(it, mine.left, mine.right) } == true }
    }

    /** Covers [id] until tapped, or stops covering it. */
    internal fun togglePrivate(id: String) {
        val spec = spec(id) ?: return
        val private = !spec.private
        reframe(id) { it.copy(private = private) }
        announce(if (private) "Private: covered until tapped" else "No longer private")
    }

    /**
     * Hides a built-in card or removes one of the user's own, with Undo: Undo puts it back where it was. While Edit
     * Mode is active, removed custom cards stay safely held until [exit] / [flushRemoval] so Undo, Redo, and Reset can
     * always bring them back live without unbinding their widgets or deleting site data.
     */
    internal fun removeCard(id: String) {
        val spec = spec(id) ?: return
        val at = layout.cards.indexOfFirst { it.id == id }
        val above = layout.cards.getOrNull(at - 1)?.id
        val cards = layout.cards.filter { it.id != id }

        if (!editing) {
            flushRemoval()
        } else if (!spec.kind.builtIn) {
            trackSessionCustom(spec)
        }

        val undo = {
            val now = layout
            if (now.cards.none { it.id == id }) {
                val under = above?.let { a -> now.cards.indexOfFirst { it.id == a } }?.takeIf { it >= 0 }?.plus(1)
                val back = now.cards.toMutableList().apply { add((under ?: at).coerceIn(0, size), spec) }
                commit(DiscoverLayout(back, now.hidden - spec.kind), recordHistory = false)
                if (pendingRemoval?.first?.id == id) {
                    pendingRemoval?.second?.cancel()
                    pendingRemoval = null
                }
                announce(editTitle(spec) + " is back")
                if (editing) select(id)
            }
        }
        if (spec.kind.builtIn) {
            val next = DiscoverLayout(cards, layout.hidden + spec.kind)
            commit(next)
            say("${spec.kind.label} hidden", if (editing) sessionToastUndo(next, "${spec.kind.label} is back") else undo)
        } else {
            val next = layout.copy(cards = cards)
            commit(next)
            if (!editing) {
                if (spec.kind == CardKind.APP && spec.widgetId != 0 && heldWidgets.add(spec.widgetId)) {
                    onHoldWidget(spec.widgetId)
                }
                pendingRemoval = spec to scope.launch {
                    delay(timeout(UNDO_MS, true) + 500)
                    if (pendingRemoval?.first?.id == id) flushRemoval()
                }
            }
            say("${editTitle(spec)} removed", if (editing) sessionToastUndo(next, "${editTitle(spec)} is back") else undo)
        }
        if (selectedId == id) select(null)
    }

    /** Puts the hidden built-in [kind] back at the end of the page, full width. */
    internal fun addBack(kind: CardKind, selectAfter: Boolean = true) {
        if (kind !in layout.hidden) return
        val spec = CardSpec(id = kind.key, kind = kind)
        commit(DiscoverLayout(layout.cards.filter { it.id != spec.id } + spec, layout.hidden - kind))
        if (selectAfter && shown(spec)) {
            announce("${kind.label} added")
            select(spec.id)
            reveal = spec.id
        } else {
            say("${kind.label} is back")
        }
    }

    /** Every edit of [spec], for the actions sheet and TalkBack's actions. */
    internal fun actions(spec: CardSpec): List<CardAction> {
        val id = spec.id
        val wide = spec.frame.width < 0.999f
        val isWideCard = spec.frame.width >= 0.75f
        val out = ArrayList<CardAction>()
        out += CardAction("Replace widget", EditIcons.SwapHoriz, true, closesSheet = false) { openReplaceWidget(id) }
        if (spec.kind == CardKind.CONTROLS) {
            out += CardAction("Choose controls", Symbols.Outlined.Tune, true, closesSheet = true) { open(EditSheet.CONTROLS) }
        }
        out += CardAction(
            label = if (isWideCard) "Make half width" else "Make full width",
            icon = if (isWideCard) EditIcons.CloseFullscreen else EditIcons.ZoomOutMap,
            enabled = !isWideCard || canBeHalf(spec)
        ) { toggleHalfFull(id) }
        if (spec.kind.shaped) {
            out += CardAction("Choose shape", Symbols.Outlined.Interests, true, closesSheet = true) {
                select(id)
                strip = id
            }
            out += if (spec.form == CardForm.SHAPE) {
                CardAction("Switch to full card", EditIcons.CropSquare, true) { setForm(id, CardForm.CARD) }
            } else {
                CardAction("Switch to shape", Symbols.Outlined.Interests, true) { setForm(id, CardForm.SHAPE) }
            }
        }
        out += CardAction("Make wider", EditIcons.ZoomOutMap, resized(spec, 1) != null) { resize(id, 1) }
        out += CardAction("Make narrower", EditIcons.CloseFullscreen, resized(spec, -1) != null) { resize(id, -1) }
        if (spec.mode != CardMode.SHAPED) {
            out += CardAction("Make taller", EditIcons.Expand, stretched(spec, 1) != null) { stretch(id, 1) }
            out += CardAction("Make shorter", EditIcons.Compress, stretched(spec, -1) != null) { stretch(id, -1) }
        }
        if (hasOwnHeight(spec)) {
            out += CardAction("Fit height to content", EditIcons.FitHeight, true) { fitHeight(id) }
        }
        out += CardAction(
            if (spec.private) "Turn off private" else "Make private",
            Symbols.Filled.Lock,
            true
        ) { togglePrivate(id) }
        out += CardAction("Move up", EditIcons.ArrowUpward, neighbor(id, -1) != null) { move(id, -1) }
        out += CardAction("Move down", EditIcons.ArrowDownward, neighbor(id, 1) != null) { move(id, 1) }
        out += CardAction("Move left", EditIcons.ArrowBack, wide && spec.frame.x > 0.001f) { nudge(id, -1) }
        out += CardAction("Move right", EditIcons.ArrowForward, wide && spec.frame.x + spec.frame.width < 0.999f) { nudge(id, 1) }
        out += if (spec.kind.builtIn) {
            CardAction("Hide card", Symbols.Outlined.VisibilityOff, true, closesSheet = true) { removeCard(id) }
        } else {
            CardAction("Remove card", Symbols.Outlined.Delete, true, closesSheet = true) { removeCard(id) }
        }
        return out
    }

    internal companion object {
        private val DEFAULT_PART_STATUS = PartStatus("Has nothing to show right now")

        /** Bounded in-session Undo/Redo history depth. */
        const val MAX_HISTORY = 32

        /** How long a message with Undo stays. */
        const val UNDO_MS = 8_000L

        /** How near (dp) a card's edge comes to a line before it lines up with it. */
        const val SNAP_DP = 14f

        /** How far vertically both pinch fingers must travel before a pinch transitions from pure resize into reorder. */
        const val PINCH_MOVE_SLOP_DP = 48f

        /** How far a remaining single finger must travel after a pure pinch before transitioning into a drag move. */
        const val POST_PINCH_DRAG_SLOP_DP = 16f

        /** A full card's least and most height (dp), and how near its content's height it snaps back to fitting it. */
        const val MIN_HEIGHT_DP = 64f
        const val MAX_HEIGHT_DP = 900f
        const val SNAP_HEIGHT_DP = 14f

        /** How much taller or shorter one step of Make taller and Make shorter is (dp). */
        const val HEIGHT_STEP_DP = 40f

        /** How much a pinch's spread is softened, so fingers close together don't make a jumpy size (dp). */
        const val PINCH_SOFTEN_DP = 16f

        /** Pinched to less than this much of its width, a full card offers its shapes. */
        const val SHRINK_OFFERS = 0.9f

        /** A box card's least and most height (dp). */
        const val BOX_MIN_DP = 110f
        const val BOX_MAX_DP = 520f
    }
}

private fun IntRect.toRect() = Rect(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())

/**
 * Counts how many visual rows [run] occupies using each card's existing `x` and `width` (starting a new row only when
 * a card horizontally overlaps a card already placed on the current visual row).
 */
private fun countExistingRows(run: List<CardSpec>): Int {
    if (run.isEmpty()) return 0
    var rows = 1
    val currentRow = ArrayList<CardSpec>(4)
    for (card in run) {
        val x0 = card.frame.x
        val x1 = x0 + card.frame.width
        val overlaps = currentRow.any { other ->
            val ox0 = other.frame.x
            val ox1 = ox0 + other.frame.width
            ox0 < x1 - 0.005f && x0 < ox1 - 0.005f
        }
        if (overlaps) {
            rows++
            currentRow.clear()
        }
        currentRow += card
    }
    return rows
}

/**
 * Packs a consecutive run of narrow cards (`width <= 0.52f`) into minimal horizontal shelves (2-up, 3-up, etc.)
 * without destroying multi-column freeform rows like 3-across (`39% + 28% + 28%`).
 */
private fun packNarrowShelves(run: List<CardSpec>, clampNearHalf: Boolean): List<List<Pair<CardSpec, Float>>> {
    val shelves = ArrayList<ArrayList<Pair<CardSpec, Float>>>()
    var current = ArrayList<Pair<CardSpec, Float>>(3)
    var rowSum = 0f
    for (card in run) {
        val w = if (clampNearHalf && card.frame.width in 0.5005f..0.52f) 0.5f else card.frame.width
        if (current.isNotEmpty() && rowSum + w > 1.005f) {
            shelves += current
            current = ArrayList(3)
            rowSum = 0f
        }
        current += card to w
        rowSum += w
    }
    if (current.isNotEmpty()) shelves += current
    return shelves
}

/** Lays out one packed shelf of narrow cards cleanly from left to right, preserving flush edges. */
private fun placeShelf(shelf: List<Pair<CardSpec, Float>>, zeroGap: Boolean): List<CardSpec> {
    if (shelf.size == 1) {
        val (card, w) = shelf[0]
        return listOf(
            card.copy(
                frame = card.frame.copy(
                    x = 0f,
                    width = w,
                    gap = if (zeroGap) 0f else card.frame.gap
                )
            )
        )
    }
    val totalW = shelf.sumOf { it.second.toDouble() }.toFloat()
    val spare = (1f - totalW).coerceAtLeast(0f)
    val between = spare / (shelf.size - 1)
    var cursor = 0f
    return shelf.mapIndexed { idx, (card, w) ->
        val x = when (idx) {
            0 -> 0f
            shelf.lastIndex -> (1f - w).coerceAtLeast(0f)
            else -> cursor.coerceIn(0f, (1f - w).coerceAtLeast(0f))
        }
        cursor = x + w + between
        card.copy(
            frame = card.frame.copy(
                x = x,
                width = w,
                gap = if (zeroGap) 0f else card.frame.gap
            )
        )
    }
}

/** Checks whether visible cards in [layout] contain stray vertical gaps or colliding/orphaned narrow rows that Tidy can clean up. */
internal fun computeHasUntidyLayout(
    layout: DiscoverLayout,
    shown: (CardSpec) -> Boolean = { true }
): Boolean {
    val run = ArrayList<CardSpec>()
    fun checkRun(): Boolean {
        if (run.isEmpty()) return false
        val untidy = if (run.size == 1) {
            val solo = run[0]
            solo.frame.width > 0.505f || (solo.frame.width >= 0.45f && solo.frame.x > 0.06f)
        } else {
            run.any { it.frame.width > 0.505f } ||
                countExistingRows(run) > packNarrowShelves(run, clampNearHalf = true).size
        }
        run.clear()
        return untidy
    }
    for (card in layout.cards) {
        if (!shown(card)) continue
        if (card.frame.gap > 0.5f) return true
        if (card.frame.width <= 0.52f) {
            run += card
        } else if (checkRun()) {
            return true
        }
    }
    return checkRun()
}

/**
 * Zeroes vertical gaps and neatly packs colliding or orphaned narrow runs into multi-column shelves (2-up, 3-up, etc.),
 * preserving custom non-overlapping multi-column rows (such as 3-across layouts).
 */
internal fun tidyCards(
    layout: DiscoverLayout,
    shown: (CardSpec) -> Boolean = { true }
): DiscoverLayout {
    val out = ArrayList<CardSpec>(layout.cards.size)
    val runIndices = ArrayList<Int>()
    val runSpecs = ArrayList<CardSpec>()

    fun flushRun() {
        if (runSpecs.isEmpty()) return
        val needsPack = if (runSpecs.size == 1) {
            val solo = runSpecs[0]
            solo.frame.width > 0.505f || (solo.frame.width >= 0.45f && solo.frame.x > 0.06f)
        } else {
            runSpecs.any { it.frame.width > 0.505f } ||
                countExistingRows(runSpecs) > packNarrowShelves(runSpecs, clampNearHalf = true).size
        }
        if (needsPack) {
            val packed = packNarrowShelves(runSpecs, clampNearHalf = true).flatMap { placeShelf(it, zeroGap = true) }
            for (i in runIndices.indices) {
                out[runIndices[i]] = packed[i]
            }
        }
        runIndices.clear()
        runSpecs.clear()
    }

    for (card in layout.cards) {
        if (!shown(card)) {
            out += card
            continue
        }
        if (card.frame.width <= 0.52f) {
            val cleaned = card.copy(frame = card.frame.copy(gap = 0f))
            runIndices += out.size
            runSpecs += cleaned
            out += cleaned
        } else {
            flushRun()
            out += card.copy(frame = card.frame.copy(x = card.frame.x.coerceIn(0f, 1f - card.frame.width), gap = 0f))
        }
    }
    flushRun()
    return layout.copy(cards = out)
}

/**
 * Re-balances consecutive visible narrow runs after an Organize-sheet reorder or built-in replace without scrambling
 * untouched multi-column rows (such as 3-across custom arrangements).
 */
private fun tidyHalfColumnsOnly(
    layout: DiscoverLayout,
    shown: (CardSpec) -> Boolean = { true },
    touchedIds: Set<String> = emptySet()
): DiscoverLayout {
    val out = ArrayList<CardSpec>(layout.cards.size)
    val runIndices = ArrayList<Int>()
    val runSpecs = ArrayList<CardSpec>()

    fun flushRun() {
        if (runSpecs.isEmpty()) return
        val touched = touchedIds.isNotEmpty() && runSpecs.any { it.id in touchedIds }
        val shelves = packNarrowShelves(runSpecs, clampNearHalf = false)
        val colliding = countExistingRows(runSpecs) > shelves.size
        // Only repack a run if cards within it were actually reordered/replaced or collided across rows.
        if (colliding || (touched && runSpecs.size > 1)) {
            val packed = shelves.flatMap { placeShelf(it, zeroGap = false) }
            for (i in runIndices.indices) {
                out[runIndices[i]] = packed[i]
            }
        }
        runIndices.clear()
        runSpecs.clear()
    }

    for (card in layout.cards) {
        if (!shown(card)) {
            out += card
            continue
        }
        if (card.frame.width <= 0.505f) {
            runIndices += out.size
            runSpecs += card
            out += card
        } else {
            flushRun()
            out += card
        }
    }
    flushRun()
    return layout.copy(cards = out)
}

/** [name] (one of the CARD_SHAPES) in words. */
internal fun shapeName(name: String): String = when (name) {
    "verysunny" -> "Very sunny"
    "softburst" -> "Soft burst"
    "cookie4" -> "4-sided cookie"
    "cookie6" -> "6-sided cookie"
    "cookie9" -> "9-sided cookie"
    "cookie12" -> "12-sided cookie"
    "clover4" -> "4-leaf clover"
    "clover8" -> "8-leaf clover"
    else -> {
        val word = name.takeWhile { !it.isDigit() }.replaceFirstChar { it.uppercase() }
        val number = name.dropWhile { !it.isDigit() }
        if (number.isEmpty()) word else "$word $number"
    }
}

/**
 * Discover's edit mode state, shared by [DiscoverGrid] and [DiscoverEditChrome]. Its haptics follow the app's
 * Vibration setting, and its motion snaps with animations off.
 */
@Composable
internal fun rememberDiscoverEditState(): DiscoverEditState {
    val view = LocalView.current
    val vibration = rememberSetting(SettingsManager.VIBRATION)
    val animations = rememberAnimationsEnabled()
    val scope = rememberCoroutineScope()
    val state = remember(view, scope) { DiscoverEditState(view, vibration, animations, scope) }
    state.density = LocalDensity.current
    return state
}
