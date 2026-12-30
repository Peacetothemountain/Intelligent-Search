package com.pixel.intelligentsearch.feature.search.today.cards.grid

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.layoutId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardMode
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardOutline
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardOutlineShape
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardShapes
import com.pixel.intelligentsearch.feature.search.today.cards.shape.rememberMorphingOutline
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/*
 * Discover's freeform page: the cards where the user put them (FreeFlow), and, while editing, crisp edit framing on
 * every card, the selected card's highlight and smart edge grips, the card being moved or resized (over the page,
 * following the fingers, lifted with a live dimension badge), the soft landing outline, snap guides, and
 * refresh-rate-independent finger-tracked auto-scroll.
 *
 * NG Designs
 */

/** The space between cards, as the page's column has always had. */
private val GAP = 10.dp

/** How long a press is held before a card lifts: longer while browsing, quicker while editing. */
private const val LONG_PRESS_MS = 420L
private const val EDIT_HOLD_MS = 180L

/** A card let go less than this far (dp) under the one above it sits right against it. */
private val STICK = 40.dp

/** How long a selected card can be off the page before it is let go. */
private const val GONE_MS = 800L

/** A box card's height before it has one of its own. */
private const val BOX_DEFAULT_DP = 170f

/** How far the frame stands off the card it selects. */
private val FRAME_OUTSET = 5.dp

/** Maximum auto-scroll velocity in dp/second, constant across 60/90/120 Hz panels. */
private const val AUTO_SCROLL_DP_PER_SEC = 720f

/** The layout id of a card. */
private data class CardKey(val id: String)

/** The layout ids of the page's edit-mode parts. */
private enum class Part { DROP, FRAME, GUIDES, BADGE }

/** The layout id of one of the selected card's grips. */
private data class GripKey(val grip: Grip)

/** A grip's touch area, and how far its middle sits in from the card's bottom (and side) edge. */
private val GRIP_TOUCH = 48.dp
private val GRIP_INSET = 14.dp

/**
 * Lets a child tile with its own long-press action (e.g., Quick Controls opening its Android
 * settings menu) claim a press while browsing so [DiscoverGrid]'s card-edit hold does not hijack it.
 */
internal class CardLongPressSuppressor {
    private var depth = 0
    val suppressed: Boolean get() = depth > 0
    fun acquire() { depth++ }
    fun release() { if (depth > 0) depth-- }
}

internal val LocalCardLongPressSuppressor = staticCompositionLocalOf<CardLongPressSuppressor?> { null }

/** Whether a full [CardMode.NATURAL] card at [widthDp] should smoothly transition to its shaped compact design instead of micro-scaling. */
internal fun shouldUseCompactForm(spec: CardSpec, widthDp: Float, minCardDp: Int = spec.kind.minCardDp): Boolean =
    spec.mode == CardMode.NATURAL && spec.kind.shaped && widthDp > 0f && widthDp < minCardDp

@Composable
internal fun DiscoverGrid(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    onLayoutChange: (DiscoverLayout) -> Unit,
    shown: (CardSpec) -> Boolean,
    minShape: (CardSpec) -> Float,
    label: (CardSpec) -> String,
    scroll: ScrollState,
    modifier: Modifier = Modifier,
    compactCard: (@Composable (spec: CardSpec, modifier: Modifier) -> Unit)? = null,
    card: @Composable (spec: CardSpec, modifier: Modifier) -> Unit
) {
    state.onLayoutChange = onLayoutChange
    state.shown = shown
    state.minShape = minShape
    state.label = label
    state.scroll = scroll
    // The page's layout wins whenever it changes; between changes, the edits made since (sent but not back yet) stand.
    val received = remember { arrayOfNulls<DiscoverLayout>(1) }
    if (received[0] != layout) {
        received[0] = layout
        state.layout = layout
    }
    val editing = state.editing
    val scope = rememberCoroutineScope()
    val motion = remember(scope) { PlacementMotion(scope) }
    val lastEditing = remember(state) { booleanArrayOf(editing) }
    val active = state.active
    val layoutCache = remember(state) { GridLayoutCache() }
    val liveSizeState = remember(active) {
        active?.let { a ->
            derivedStateOf { IntSize(a.rect.width.roundToInt(), a.rect.height.roundToInt()) }
        }
    }
    val dragHeightInvalidation = remember(state) { mutableIntStateOf(0) }
    val gridPlacedVersion = remember(state) { mutableIntStateOf(0) }

    val currentShown by rememberUpdatedState(shown)
    val onPage by remember(layout.cards) {
        derivedStateOf { layout.cards.filter { currentShown(it) }.distinctBy { it.id } }
    }
    LaunchedEffect(onPage, editing) {
        if (editing) state.refreshTidyFlag()
    }
    val order = remember(onPage) { onPage.withIndex().associate { it.value.id to it.index } }
    val sortedOnPage = remember(onPage) { onPage.sortedBy { it.id } }
    val selected = state.selectedId?.takeIf { id -> editing && id in order }

    // A selected card that leaves the page (switched off, or its app or website is gone) is let go: Back would be spent on nothing.
    val gone = editing && state.selectedId != null && selected == null
    LaunchedEffect(gone) {
        if (!gone) return@LaunchedEffect
        delay(GONE_MS)
        if (state.active == null) state.select(null)
    }

    // Preserve visual scroll anchor across browsing <-> Edit Mode transitions (including AccessCardHost removal,
    // top-bar padding snap, and browsing-long-press/pinch rebases) using post-placement root coordinates.
    // Only subscribe to state.slots while an anchor is pending so 120 Hz drag swaps don't restart this coroutine.
    val anchorSlots = if (state.pendingScrollAnchor != null) state.slots else null
    LaunchedEffect(editing, anchorSlots, gridPlacedVersion.intValue) {
        val anchor = state.pendingScrollAnchor ?: return@LaunchedEffect
        if (state.committedEditing != editing) return@LaunchedEffect
        val grid = state.gridCoords?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val card = state.active
        val slotTop = if (card != null && card.id == anchor.first) {
            card.reference[anchor.first]?.top ?: state.slots[anchor.first]?.top
        } else {
            state.slots[anchor.first]?.top
        }
        state.pendingScrollAnchor = null
        if (slotTop != null) {
            val preScrollGridY = grid.positionInRoot().y
            val newRootY = preScrollGridY + slotTop
            val delta = newRootY - anchor.second
            val beforeScroll = scroll.value
            // At scroll == 0 entering Edit Mode, keep Greeting cleanly below EditTopBar rather than scrolling it under Revert/Done.
            val topBarClearanceShiftPx = with(state.density) { 56.dp.toPx() }
            val scrollDelta = if (editing && beforeScroll == 0 && delta > 0f) {
                (delta - topBarClearanceShiftPx).coerceAtLeast(0f)
            } else {
                delta
            }
            if (abs(scrollDelta) > 0.5f) {
                scroll.dispatchRawDelta(scrollDelta)
            }
            val scrolledPx = (scroll.value - beforeScroll).toFloat()
            if (card != null) {
                val unconsumed = delta - scrolledPx
                if (abs(unconsumed) > 0.5f) {
                    card.grab = Offset(card.grab.x, card.grab.y - unconsumed)
                    card.pinch?.let {
                        card.pinch = PinchStart(it.rect, it.across, it.down, it.distance, it.middle - Offset(0f, unconsumed))
                    }
                    card.postPinchFinger = card.postPinchFinger?.let { it - Offset(0f, unconsumed) }
                }
                if (abs(scrolledPx) > 0.5f) {
                    // Keep compensating pointer Y until verticalScroll's traversal places DiscoverGrid at G2.
                    card.pendingScrollOffsetY = scrolledPx
                    card.preScrollGridY = preScrollGridY
                } else {
                    card.pendingScrollOffsetY = 0f
                    card.preScrollGridY = null
                }
            }
        } else if (card != null) {
            card.pendingScrollOffsetY = 0f
            card.preScrollGridY = null
        }
    }

    NewCards(state, layout)
    // Preload live widget minimum dimensions off-main keyed on both widgetIds and display density.
    val widgetIds = remember(layout.cards) {
        layout.cards.mapNotNull { c -> c.widgetId.takeIf { c.kind == CardKind.APP && it != 0 } }
    }
    LaunchedEffect(widgetIds, state.density.density) {
        if (widgetIds.isEmpty()) return@LaunchedEffect
        state.preloadWidgetLeast(widgetIds)
    }
    Reveal(state, scroll)
    EnsureSelectedVisible(state, selected, active != null, state.strip, scroll)
    AutoScroll(state, scroll)
    val cardLongPressSuppressor = remember(state) { CardLongPressSuppressor() }
    val pairHeightTick = remember { mutableIntStateOf(0) }
    val lastPairMismatchSig = remember { arrayOf("") }

    val showResizeBadge = active != null && (active.pinching || active.gripping)

    CompositionLocalProvider(LocalCardLongPressSuppressor provides cardLongPressSuppressor) {
        Layout(
            modifier = modifier
                .fillMaxWidth()
                .onGloballyPositioned { coords ->
                    state.gridCoords = coords
                    val anchor = state.pendingScrollAnchor
                    val card = state.active
                    if (anchor != null && state.committedEditing == state.editing) {
                        if (card != null && card.id == anchor.first) {
                            val slotTop = card.reference[anchor.first]?.top ?: state.slots[anchor.first]?.top
                            if (slotTop != null) {
                                card.pendingScrollOffsetY = (coords.positionInRoot().y + slotTop) - anchor.second
                            }
                        }
                        gridPlacedVersion.intValue++
                    } else if (anchor == null && card != null) {
                        val preY = card.preScrollGridY
                        if (preY != null && abs(coords.positionInRoot().y - preY) > 0.5f) {
                            card.pendingScrollOffsetY = 0f
                            card.preScrollGridY = null
                        }
                    }
                }
                .semantics { isTraversalGroup = true }
                .pointerInput(state, cardLongPressSuppressor) { cardGestures(state, cardLongPressSuppressor) },
            content = {
                if (active != null) {
                    val spec = onPage.firstOrNull { it.id == active.id }
                    Spacer(Modifier.layoutId(Part.DROP).landingOutline(spec, snapped = active.guides.isNotEmpty()))
                }
                // Composed in a fixed order, so moving a card never moves its node (or its content's state) in the tree.
                for (spec in sortedOnPage) {
                    key(spec.id) {
                        CardHost(state, spec, order.getValue(spec.id), spec.id == selected, editing, active?.id == spec.id, compactCard, card)
                    }
                }
                if (selected != null && active?.id != selected) {
                    val spec = onPage.first { it.id == selected }
                    key("frame_$selected") {
                        Spacer(Modifier.layoutId(Part.FRAME).selectionFrame(spec))
                    }
                }
                if (active != null) Spacer(Modifier.layoutId(Part.GUIDES).guides(state, active))
                if (showResizeBadge) {
                    val spec = onPage.firstOrNull { it.id == active.id }
                    if (spec != null) {
                        ResizeBadge(state, active, spec, Modifier.layoutId(Part.BADGE))
                    }
                }
                // Kept while their own drag is on, so the finger holding one stays with it; hidden while the card moves.
                if (selected != null) {
                    val spec = onPage.first { it.id == selected }
                    val held = active?.takeIf { it.id == selected }
                    val show = held == null || held.grip != null
                    val cornerGrip = if (spec.frame.x > 0.02f && spec.frame.x + spec.frame.width >= 0.98f) {
                        Grip.CORNER_START
                    } else {
                        Grip.CORNER
                    }
                    if (spec.mode != CardMode.SHAPED) {
                        GripHandle(
                            state = state,
                            id = selected,
                            grip = Grip.HEIGHT,
                            visible = show && held?.grip?.grip != cornerGrip,
                            modifier = Modifier.layoutId(GripKey(Grip.HEIGHT))
                        )
                    }
                    GripHandle(
                        state = state,
                        id = selected,
                        grip = cornerGrip,
                        visible = show && held?.grip?.grip != Grip.HEIGHT,
                        modifier = Modifier.layoutId(GripKey(cornerGrip))
                    )
                }
            }
        ) { measurables, constraints ->
            // Read off-main widget bounds version and pair equalization tick so cards re-measure cleanly.
            state.widgetLeastVersion
            pairHeightTick.intValue
            val width = if (constraints.hasBoundedWidth) constraints.maxWidth else 0
            val gap = GAP.roundToPx()
            val page = width + gap
            if (page > 0 && state.lastMeasuredPageWidth != 0 && state.lastMeasuredPageWidth != page) {
                // Live fold/unfold or rotation changed the grid width: drop cached natural heights so cards re-measure cleanly.
                state.naturalHeights.clear()
            }
            if (page > 0) state.lastMeasuredPageWidth = page
            state.page = page
            state.gap = gap
            val cardMeasurables = layoutCache.cardMeasurables
            val parts = layoutCache.parts
            val gripMeasurables = layoutCache.gripMeasurables
            cardMeasurables.clear()
            parts.clear()
            gripMeasurables.clear()
            for (measurable in measurables) {
                when (val id = measurable.layoutId) {
                    is CardKey -> cardMeasurables[id.id] = measurable
                    is Part -> parts[id] = measurable
                    is GripKey -> gripMeasurables[id.grip] = measurable
                }
            }
            val live = state.active
            val liveSize = if (live != null) {
                // Subscribe Measure ONLY to active card size changes (pinch/grip) and rare total-height changes,
                // so 120 Hz pure drag translation skips card re-measurement completely and runs placement only.
                dragHeightInvalidation.intValue
                if (live === active && liveSizeState != null) {
                    liveSizeState.value
                } else {
                    Snapshot.withoutReadObservation {
                        IntSize(live.rect.width.roundToInt(), live.rect.height.roundToInt())
                    }
                }
            } else {
                null
            }
            val initialLiveRect = if (live != null) Snapshot.withoutReadObservation { live.rect } else null
            val stick = STICK.roundToPx()
            val browsingLeftOverrides = if (!editing && onPage.size < layout.cards.size && page > 0) {
                browsingHalfColumnOverrides(layout, onPage, page)
            } else {
                emptyMap()
            }
            // Equalize side-by-side browsing NATURAL half-width cards (e.g. DayPage small pairs) to the taller
            // partner's true intrinsic height without ever setting a fixed maxHeight clip.
            val browsingPairedPartners = if (!editing && page > 0) {
                val partners = HashMap<String, String>()
                fun pairableFullSurface(spec: CardSpec): Boolean {
                    if (spec.mode != CardMode.NATURAL || spec.frame.height != 0f || spec.frame.gap != 0f) return false
                    if (spec.frame.width > 0.52f) return false
                    if (spec.kind == CardKind.CATCH_UP || spec.kind == CardKind.CONTROLS || spec.kind == CardKind.LEFT_OFF) return false
                    val drawnDp = (((spec.frame.width * page).roundToInt() - gap).coerceAtLeast(1)) / density
                    if (shouldUseCompactForm(spec, drawnDp, state.minCardDp(spec))) return false
                    return true
                }
                var i = 0
                while (i + 1 < onPage.size) {
                    val a = onPage[i]
                    val b = onPage[i + 1]
                    if (pairableFullSurface(a) && pairableFullSurface(b) &&
                        a.frame.x < 0.25f && b.frame.x >= 0.25f &&
                        a.frame.x + a.frame.width <= b.frame.x + 0.01f &&
                        a.id !in browsingLeftOverrides && b.id !in browsingLeftOverrides
                    ) {
                        partners[a.id] = b.id
                        partners[b.id] = a.id
                        i += 2
                    } else {
                        i++
                    }
                }
                partners
            } else {
                emptyMap()
            }
            val placeables = HashMap<String, Placeable>(onPage.size)
            val flowCards = ArrayList<FlowCard>(onPage.size)
            var liveIndex = -1
            var liveSlotWidth = 0
            var liveSlotHeight = 0
            var liveGapPx = 0
            for (spec in onPage) {
                val measurable = cardMeasurables[spec.id] ?: continue
                val isLive = live != null && live.id == spec.id
                val minWidthFrac = state.runtimeMinWidthFraction(spec)
                val effectiveWidthFrac = max(spec.frame.width, minWidthFrac).coerceIn(0f, 1f)
                val slotWidth = if (isLive && liveSize != null) liveSize.width else (effectiveWidthFrac * page).roundToInt()
                val drawnWidth = (slotWidth - gap).coerceIn(1, width.coerceAtLeast(1))
                val placeable = when (spec.mode) {
                    CardMode.NATURAL -> {
                        val height = when {
                            isLive && live.autoHeight -> 0
                            isLive && liveSize != null -> liveSize.height - gap
                            spec.frame.height > 0f -> spec.frame.height.dp.roundToPx()
                            else -> 0
                        }
                        if (height > 0) {
                            measurable.measure(Constraints(minWidth = drawnWidth, maxWidth = drawnWidth, minHeight = height, maxHeight = height))
                        } else {
                            val partnerId = browsingPairedPartners[spec.id]
                            val myNatural = state.naturalHeights[spec.id]?.minus(gap) ?: 0
                            val partnerNatural = if (partnerId != null) (state.naturalHeights[partnerId]?.minus(gap) ?: 0) else 0
                            val equalizedMin = if (partnerNatural > myNatural && myNatural > 0) partnerNatural else 0
                            measurable.measure(
                                Constraints(
                                    minWidth = drawnWidth,
                                    maxWidth = drawnWidth,
                                    minHeight = equalizedMin
                                )
                            ).also {
                                if (!isLive && equalizedMin == 0) {
                                    state.naturalHeights[spec.id] = it.height + gap
                                } else if (!isLive && it.height > equalizedMin) {
                                    // Grew taller than its partner: become the new natural leader.
                                    state.naturalHeights[spec.id] = it.height + gap
                                }
                            }
                        }
                    }
                    CardMode.SHAPED -> measurable.measure(Constraints.fixed(drawnWidth, drawnWidth))
                    CardMode.BOX -> {
                        val minH = state.runtimeMinHeightDp(spec)
                        val savedH = spec.frame.height.takeIf { it > 0f } ?: BOX_DEFAULT_DP
                        val height = if (isLive && liveSize != null) {
                            liveSize.height - gap
                        } else {
                            max(savedH, minH).dp.roundToPx()
                        }
                        measurable.measure(Constraints.fixed(drawnWidth, height.coerceAtLeast(1)))
                    }
                }
                placeables[spec.id] = placeable
                val slotHeight = placeable.height + gap
                val gapPx = spec.frame.gap.dp.roundToPx()
                val left = when {
                    isLive && initialLiveRect != null -> initialLiveRect.left.roundToInt()
                    spec.id in browsingLeftOverrides -> browsingLeftOverrides.getValue(spec.id).coerceIn(0, (page - slotWidth).coerceAtLeast(0))
                    else -> (spec.frame.x * page).roundToInt().coerceIn(0, (page - slotWidth).coerceAtLeast(0))
                }
                if (isLive) {
                    live.measured = slotHeight
                    liveIndex = flowCards.size
                    liveSlotWidth = slotWidth
                    liveSlotHeight = slotHeight
                    liveGapPx = gapPx
                }
                flowCards += FlowCard(spec.id, left, slotWidth, slotHeight, gapPx)
            }
            if (!editing && browsingPairedPartners.isNotEmpty()) {
                var mismatchSig: StringBuilder? = null
                for ((id, partnerId) in browsingPairedPartners) {
                    val myMeasured = placeables[id]?.height ?: continue
                    val partnerMeasured = placeables[partnerId]?.height ?: continue
                    if (myMeasured != partnerMeasured) {
                        val sb = mismatchSig ?: StringBuilder().also { mismatchSig = it }
                        sb.append(id).append(':').append(myMeasured).append('!').append(partnerMeasured).append(';')
                    }
                }
                val sig = mismatchSig?.toString().orEmpty()
                if (sig.isNotEmpty() && sig != lastPairMismatchSig[0]) {
                    lastPairMismatchSig[0] = sig
                    pairHeightTick.intValue++
                } else if (sig.isEmpty()) {
                    lastPairMismatchSig[0] = ""
                }
            }

            // If a browsing long-press/pinch just entered Edit Mode, rebase ActiveCard against the newly expanded
            // edit-mode layout using its edit-mode column x (avoiding false stacking for browsing-packed cards).
            // Root-Y scroll compensation (AccessCardHost removal + top padding) runs post-placement via pendingScrollAnchor.
            var effectiveLiveRect = initialLiveRect
            if (editing && live != null && live.needsRebase && liveIndex >= 0) {
                val liveSpec = onPage.firstOrNull { it.id == live.id }
                val editBaseCards = if (liveSpec != null) {
                    val specLeft = (liveSpec.frame.x * page).roundToInt().coerceIn(0, (page - liveSlotWidth).coerceAtLeast(0))
                    if (specLeft != flowCards[liveIndex].left) {
                        val c = flowCards[liveIndex]
                        ArrayList(flowCards).apply { this[liveIndex] = FlowCard(c.id, specLeft, c.width, c.height, c.gap) }
                    } else {
                        flowCards
                    }
                } else {
                    flowCards
                }
                val baseEdit = flowCards(editBaseCards, snap = stick)
                val newSlot = baseEdit.rects[live.id]
                if (newSlot != null && initialLiveRect != null) {
                    val oldSlotTop = live.reference[live.id]?.top?.toFloat() ?: initialLiveRect.top
                    val gridDy = newSlot.top.toFloat() - oldSlotTop
                    live.reference = baseEdit.rects
                    live.needsRebase = false
                    if (abs(gridDy) > 0.5f) {
                        val shifted = initialLiveRect.translate(0f, gridDy)
                        live.rect = shifted
                        live.pinch?.let {
                            live.pinch = PinchStart(it.rect.translate(0f, gridDy), it.across, it.down, it.distance, it.middle + Offset(0f, gridDy))
                        }
                        live.postPinchFinger = live.postPinchFinger?.let { it + Offset(0f, gridDy) }
                        effectiveLiveRect = shifted
                        live.pendingScrollOffsetY = gridDy
                    }
                } else {
                    live.needsRebase = false
                }
            }

            state.committedEditing = editing
            if (editing) {
                state.editLayoutCommitted = true
            }

            val initialLiveLeft = effectiveLiveRect?.left?.roundToInt() ?: Int.MIN_VALUE
            val initialLiveTop = effectiveLiveRect?.top?.roundToInt() ?: 0
            // Pass Int.MAX_VALUE snap during active drags so the live dashed landing outline packs onto floor matching end()'s gap = 0f.
            val measuredArranged = if (live != null && live.isPureResize) {
                flowWithoutReordering(flowCards, stick, liveGapPx)
            } else {
                arrange(flowCards, live?.id, initialLiveTop, if (live != null) Int.MAX_VALUE else stick, live?.reference)
            }
            val measureGen = ++layoutCache.measureGeneration
            layoutCache.workingFlowCards = flowCards
            layoutCache.liveId = live?.id
            layoutCache.liveIndex = liveIndex
            layoutCache.liveSlotWidth = liveSlotWidth
            layoutCache.liveSlotHeight = liveSlotHeight
            layoutCache.liveGapPx = liveGapPx
            layoutCache.lastArranged = measuredArranged
            layoutCache.lastLiveLeft = initialLiveLeft
            layoutCache.lastLiveTop = initialLiveTop
            layoutCache.lastArrangedGeneration = measureGen

            state.arranged = measuredArranged
            state.flowCards = flowCards
            state.stick = stick
            if (layoutCache.lastPublishedSlots != measuredArranged.rects) {
                layoutCache.lastPublishedSlots = measuredArranged.rects
                state.slots = measuredArranged.rects
            }
            motion.retain(placeables.keys)

            val height = (measuredArranged.height - gap).coerceAtLeast(0)
            val outset = FRAME_OUTSET.roundToPx()
            val selectedRect = selected?.let { measuredArranged.rects[it] }
            val frame = parts[Part.FRAME]?.let { m ->
                selectedRect?.let {
                    m.measure(
                        Constraints.fixed(
                            (it.width - gap + 2 * outset).coerceAtLeast(0),
                            (it.height - gap + 2 * outset).coerceAtLeast(0)
                        )
                    )
                }
            }
            val drop = parts[Part.DROP]?.let { m ->
                if (liveIndex >= 0) {
                    m.measure(Constraints.fixed((liveSlotWidth - gap).coerceAtLeast(0), (liveSlotHeight - gap).coerceAtLeast(0)))
                } else {
                    null
                }
            }
            val guides = parts[Part.GUIDES]?.measure(Constraints.fixed(width.coerceAtLeast(0), height))
            val badge = parts[Part.BADGE]?.measure(Constraints(maxWidth = width.coerceAtLeast(0), maxHeight = Constraints.Infinity))
            val touch = GRIP_TOUCH.roundToPx()
            val grips = if (gripMeasurables.isEmpty()) {
                emptyList()
            } else {
                Grip.entries.mapNotNull { grip -> gripMeasurables[grip]?.let { grip to it.measure(Constraints.fixed(touch, touch)) } }
            }
            cardMeasurables.clear()
            parts.clear()
            gripMeasurables.clear()

            var pendingLanded = state.landed
            val landedId = pendingLanded?.first
            state.landed = null

            layout(width, height) {
                val currentLive = state.active?.takeIf { it.id == layoutCache.liveId }
                val liveRect = currentLive?.rect
                val activeArranged = if (
                    currentLive != null &&
                    liveRect != null &&
                    layoutCache.liveIndex >= 0 &&
                    layoutCache.liveIndex < layoutCache.workingFlowCards.size
                ) {
                    val liveLeft = liveRect.left.roundToInt()
                    val liveTop = liveRect.top.roundToInt()
                    if (liveLeft == layoutCache.lastLiveLeft &&
                        liveTop == layoutCache.lastLiveTop &&
                        layoutCache.lastArrangedGeneration == measureGen
                    ) {
                        layoutCache.lastArranged ?: measuredArranged
                    } else {
                        val working = layoutCache.workingFlowCards
                        val idx = layoutCache.liveIndex
                        if (working[idx].left != liveLeft) {
                            working[idx] = FlowCard(
                                currentLive.id,
                                liveLeft,
                                layoutCache.liveSlotWidth,
                                layoutCache.liveSlotHeight,
                                layoutCache.liveGapPx
                            )
                        }
                        val next = if (currentLive.isPureResize) {
                            flowWithoutReordering(working, stick, layoutCache.liveGapPx)
                        } else {
                            arrange(working, currentLive.id, liveTop, Int.MAX_VALUE, currentLive.reference)
                        }
                        layoutCache.lastArranged = next
                        layoutCache.lastLiveLeft = liveLeft
                        layoutCache.lastLiveTop = liveTop
                        layoutCache.lastArrangedGeneration = measureGen
                        state.arranged = next
                        state.flowCards = working
                        if (layoutCache.lastPublishedSlots != next.rects) {
                            layoutCache.lastPublishedSlots = next.rects
                            state.slots = next.rects
                        }
                        val neededHeight = (next.height - gap).coerceAtLeast(0)
                        if (neededHeight != height) {
                            dragHeightInvalidation.intValue++
                        }
                        next
                    }
                } else {
                    measuredArranged
                }
                val landing = currentLive?.let { activeArranged.rects[it.id] }
                if (drop != null && landing != null) {
                    val animateDrop = editing && state.animate && !currentLive.isPureResize
                    drop.place(motion.dropAt(IntOffset(landing.left, landing.top), animateDrop))
                } else {
                    motion.dropForget()
                }
                val justLanded = pendingLanded
                if (justLanded != null) pendingLanded = null
                val editingChanged = lastEditing[0] != editing
                val movingBase = editing && state.animate && !editingChanged && state.pendingScrollAnchor == null
                for (spec in onPage) {
                    val placeable = placeables[spec.id] ?: continue
                    val rect = activeArranged.rects[spec.id] ?: continue
                    if (currentLive != null && liveRect != null && currentLive.id == spec.id) {
                        motion.forget(spec.id)
                        placeable.place(liveRect.left.roundToInt(), liveRect.top.roundToInt(), zIndex = 10f)
                    } else {
                        if (justLanded?.first == spec.id) {
                            motion.jump(spec.id, IntOffset(justLanded.second.x.roundToInt(), justLanded.second.y.roundToInt()))
                        }
                        placeable.place(
                            motion.at(spec.id, IntOffset(rect.left, rect.top), movingBase),
                            zIndex = if (landedId == spec.id) 5f else 0f
                        )
                    }
                }
                lastEditing[0] = editing
                val activeSelectedRect = selected?.let { activeArranged.rects[it] }
                if (frame != null && activeSelectedRect != null) {
                    frame.place(motion.peek(selected) - IntOffset(outset, outset), zIndex = 4f)
                }
                guides?.place(0, 0, zIndex = 11f)
                if (badge != null && liveRect != null) {
                    val halfGap = gap / 2f
                    val minVisibleY = state.gridCoords?.takeIf { it.isAttached }?.let {
                        (state.topBarBottom - it.positionInRoot().y + 8.dp.toPx()).roundToInt()
                    }?.coerceAtLeast(0) ?: 0
                    val bx = (liveRect.center.x - halfGap - badge.width / 2f).roundToInt().coerceIn(0, (width - badge.width).coerceAtLeast(0))
                    val rawBy = (liveRect.top - badge.height - 8.dp.roundToPx()).roundToInt()
                    val by = rawBy.coerceIn(minVisibleY.coerceAtMost((height - badge.height).coerceAtLeast(0)), (height - badge.height).coerceAtLeast(0))
                    badge.place(bx, by, zIndex = 13f)
                }
                // Place grips along the selected card's bottom edge, clamped inside bounds so edge grips stay full 48 dp.
                val gripCard = selected?.let { id ->
                    currentLive?.takeIf { it.id == id }?.let {
                        liveRect?.let { r -> IntRect(r.left.roundToInt(), r.top.roundToInt(), r.right.roundToInt(), r.bottom.roundToInt()) }
                    } ?: activeArranged.rects[id]?.let { IntRect(motion.peek(id), IntSize(it.width, it.height)) }
                }
                val selectedSpec = selected?.let { id -> onPage.firstOrNull { it.id == id } }
                val baseInset = GRIP_INSET.roundToPx()
                val half = gap / 2f
                if (gripCard != null && grips.isNotEmpty()) {
                    val placed = HashMap<Grip, Rect>(grips.size)
                    val cardDrawW = (gripCard.width - gap).coerceAtLeast(1)
                    val cardDrawH = (gripCard.height - gap).coerceAtLeast(1)
                    // Shaped cards pull the corner grip gently onto the shape perimeter (~18% in) instead of floating outside.
                    val shapeInsetX = if (selectedSpec?.mode == CardMode.SHAPED) {
                        max(baseInset, (cardDrawW * 0.18f).roundToInt())
                    } else {
                        baseInset
                    }
                    val shapeInsetY = if (selectedSpec?.mode == CardMode.SHAPED) {
                        max(baseInset, (cardDrawH * 0.18f).roundToInt())
                    } else {
                        baseInset
                    }
                    val minCx = touch / 2
                    val maxCx = max(minCx, width - touch / 2)
                    val minCy = touch / 2
                    val maxCy = max(minCy, height - touch / 2)
                    val cornerEndX = (gripCard.right - gap - shapeInsetX).coerceIn(minCx, maxCx)
                    val cornerStartX = (gripCard.left + shapeInsetX).coerceIn(minCx, maxCx)
                    val cy = (gripCard.bottom - gap - shapeInsetY).coerceIn(minCy, maxCy)
                    val hasCornerStart = grips.any { it.first == Grip.CORNER_START }
                    for ((grip, placeable) in grips) {
                        val cx = when (grip) {
                            Grip.CORNER -> cornerEndX
                            Grip.CORNER_START -> cornerStartX
                            Grip.HEIGHT -> {
                                val mid = gripCard.left + cardDrawW / 2
                                val avoided = if (hasCornerStart) max(mid, cornerStartX + touch) else min(mid, cornerEndX - touch)
                                avoided.coerceIn(minCx, maxCx)
                            }
                        }
                        placeable.place(cx - touch / 2, cy - touch / 2, zIndex = 12f)
                        placed[grip] = Rect(cx - touch / 2f + half, cy - touch / 2f + half, cx + touch / 2f + half, cy + touch / 2f + half)
                    }
                    state.grips = placed
                } else {
                    state.grips = emptyMap()
                }
            }
        }
    }
}

/**
 * Flows [cards] in their existing index order (preserving [activeGap]) without running `insertionIndex` reordering.
 * Used for pure in-place resizes so growing a card pushes cards below smoothly without ever flipping them above.
 */
private fun flowWithoutReordering(cards: List<FlowCard>, snap: Int, activeGap: Int): Arranged {
    val flow = flowCards(cards, snap = snap)
    return Arranged(order = cards.map { it.id }, rects = flow.rects, activeGap = activeGap, height = flow.height)
}

/**
 * Browsing-only non-mutating pre-pass: packs visible half-width cards across gaps left by quiet/hidden cards into
 * non-overlapping left/right columns so Bento/Compact/user-paired layouts never show checkerboard voids while browsing.
 */
private fun browsingHalfColumnOverrides(
    layout: DiscoverLayout,
    onPage: List<CardSpec>,
    page: Int
): Map<String, Int> {
    val visibleIds = onPage.mapTo(HashSet(onPage.size)) { it.id }
    val overrides = HashMap<String, Int>()
    var i = 0
    val all = layout.cards
    while (i < all.size) {
        val card = all[i]
        // Visible full-width or explicit-gap cards act as barriers; invisible cards are skipped within runs.
        if (card.id in visibleIds && (card.frame.width > 0.505f || card.frame.gap > 0.5f)) {
            i++
            continue
        }
        val start = i
        var anyHiddenInRun = false
        while (i < all.size) {
            val c = all[i]
            val visible = c.id in visibleIds
            if (!visible) {
                anyHiddenInRun = true
                i++
            } else if (c.frame.width <= 0.505f && c.frame.gap <= 0.5f) {
                i++
            } else {
                break
            }
        }
        if (!anyHiddenInRun) continue
        val visibleRun = ArrayList<CardSpec>()
        for (j in start until i) {
            val c = all[j]
            if (c.id in visibleIds) visibleRun += c
        }
        if (visibleRun.size <= 1) {
            visibleRun.firstOrNull()?.let { solo ->
                if (solo.frame.width >= 0.45f && solo.frame.x > 0.06f) overrides[solo.id] = 0
            }
            continue
        }
        // Only repack visible cards if hiding the quiet card caused horizontal collisions across rows; preserve clean 3-across rows.
        var existingRows = 1
        val currentRow = ArrayList<CardSpec>(4)
        for (c in visibleRun) {
            val x0 = c.frame.x
            val x1 = x0 + c.frame.width
            if (currentRow.any { o -> o.frame.x < x1 - 0.005f && x0 < o.frame.x + o.frame.width - 0.005f }) {
                existingRows++
                currentRow.clear()
            }
            currentRow += c
        }
        val shelves = ArrayList<ArrayList<CardSpec>>()
        var shelf = ArrayList<CardSpec>(3)
        var rowSum = 0f
        for (c in visibleRun) {
            if (shelf.isNotEmpty() && rowSum + c.frame.width > 1.005f) {
                shelves += shelf
                shelf = ArrayList(3)
                rowSum = 0f
            }
            shelf += c
            rowSum += c.frame.width
        }
        if (shelf.isNotEmpty()) shelves += shelf
        if (existingRows <= shelves.size) continue
        for (row in shelves) {
            if (row.size == 1) {
                overrides[row[0].id] = 0
            } else {
                val totalW = row.sumOf { it.frame.width.toDouble() }.toFloat()
                val between = (1f - totalW).coerceAtLeast(0f) / (row.size - 1)
                var cursor = 0f
                row.forEachIndexed { idx, c ->
                    val slotW = (c.frame.width * page).roundToInt()
                    val xFrac = when (idx) {
                        0 -> 0f
                        row.lastIndex -> (1f - c.frame.width).coerceAtLeast(0f)
                        else -> cursor.coerceIn(0f, (1f - c.frame.width).coerceAtLeast(0f))
                    }
                    cursor = xFrac + c.frame.width + between
                    overrides[c.id] = (xFrac * page).roundToInt().coerceIn(0, (page - slotW).coerceAtLeast(0))
                }
            }
        }
    }
    return overrides
}

/** Compact live capsule badge shown above a card during active pinch or grip resizing. */
@Composable
private fun ResizeBadge(
    state: DiscoverEditState,
    active: ActiveCard,
    spec: CardSpec,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val pagePx = state.page.toFloat().coerceAtLeast(1f)
    val rect = active.rect
    val pct = ((rect.width / pagePx) * 100f).roundToInt().coerceIn(10, 100)
    val widthLabel = when {
        pct >= 96 -> "Full"
        pct in 47..53 -> "Half"
        else -> "$pct%"
    }
    val text = when {
        spec.mode == CardMode.SHAPED -> "$widthLabel · ${shapeName(spec.shape)}"
        active.autoHeight && spec.mode == CardMode.NATURAL -> "$widthLabel · Auto"
        else -> {
            val hDp = with(state.density) { (rect.height - state.gap).coerceAtLeast(0f).toDp().value }.roundToInt()
            "$widthLabel · ${hDp} dp"
        }
    }
    Surface(
        shape = CircleShape,
        color = scheme.inverseSurface,
        contentColor = scheme.inverseOnSurface,
        shadowElevation = 4.dp,
        modifier = modifier.clearAndSetSemantics {}
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
        )
    }
}

/**
 * Reusable scratch/cache state for [DiscoverGrid]'s layout pass. Keeps a non-snapshot shadow of
 * published slot rectangles so writing [DiscoverEditState.slots] never subscribes MeasurePolicy to
 * itself, and retains base card measurements across 120 Hz pure drag translation frames.
 */
private class GridLayoutCache {
    val cardMeasurables = HashMap<String, Measurable>()
    val parts = HashMap<Part, Measurable>()
    val gripMeasurables = HashMap<Grip, Measurable>()
    var workingFlowCards: ArrayList<FlowCard> = ArrayList()
    var liveId: String? = null
    var liveIndex: Int = -1
    var liveSlotWidth: Int = 0
    var liveSlotHeight: Int = 0
    var liveGapPx: Int = 0
    var measureGeneration: Int = 0
    var lastArranged: Arranged? = null
    var lastLiveLeft: Int = Int.MIN_VALUE
    var lastLiveTop: Int = Int.MIN_VALUE
    var lastArrangedGeneration: Int = -1
    var lastPublishedSlots: Map<String, IntRect> = emptyMap()
}

/**
 * Cards glide to their new places while editing (at once otherwise, or with animations off), each from wherever it
 * was drawn when its place changed. Tracks [launchedTargets] so rapid placement passes launch at most one animation
 * coroutine per target change.
 */
private class PlacementMotion(private val scope: CoroutineScope) {
    private val anims = HashMap<String, Animatable<IntOffset, AnimationVector2D>>()
    private val targets = HashMap<String, IntOffset>()
    private val launchedTargets = HashMap<String, IntOffset>()
    private val jobs = HashMap<String, Job>()
    private val moveSpring = spring(dampingRatio = 0.82f, stiffness = 520f, visibilityThreshold = IntOffset(1, 1))
    private val dropSpring = spring(dampingRatio = 0.86f, stiffness = 920f, visibilityThreshold = IntOffset(1, 1))
    private var dropAnim: Animatable<IntOffset, AnimationVector2D>? = null
    private var dropLaunchedTarget: IntOffset? = null
    private var dropJob: Job? = null

    /** Smoothly glides the dashed landing ghost between slots while dragging, snapping on initial pickup. */
    fun dropAt(target: IntOffset, animate: Boolean): IntOffset {
        if (!animate) {
            dropJob?.cancel()
            dropJob = null
            dropAnim = null
            dropLaunchedTarget = target
            return target
        }
        val anim = dropAnim
        if (anim == null) {
            dropAnim = Animatable(target, IntOffset.VectorConverter)
            dropLaunchedTarget = target
            return target
        }
        if (dropLaunchedTarget != target) {
            dropLaunchedTarget = target
            dropJob?.cancel()
            dropJob = scope.launch { anim.animateTo(target, dropSpring) }
        }
        return anim.value
    }

    /** Resets the landing-ghost animator when a drag ends so the next pickup starts cleanly at its slot. */
    fun dropForget() {
        dropJob?.cancel()
        dropJob = null
        dropAnim = null
        dropLaunchedTarget = null
    }

    /** Where to draw [key] on its way to [target]. */
    fun at(key: String, target: IntOffset, animate: Boolean): IntOffset {
        if (!animate) {
            jobs.remove(key)?.cancel()
            anims.remove(key)
            launchedTargets.remove(key)
            targets[key] = target
            return target
        }
        val anim = anims.getOrPut(key) { Animatable(targets[key] ?: target, IntOffset.VectorConverter) }
        targets[key] = target
        if (anim.value == target && launchedTargets[key] == null) {
            launchedTargets[key] = target
            return target
        }
        if (launchedTargets[key] != target) {
            launchedTargets[key] = target
            jobs.remove(key)?.cancel()
            jobs[key] = scope.launch { anim.animateTo(target, moveSpring) }
        }
        return anim.value
    }

    /** Where [key] is drawn now. */
    fun peek(key: String): IntOffset = anims[key]?.value ?: targets[key] ?: IntOffset.Zero

    /** Starts [key] from [from], so it glides from there to its place. */
    fun jump(key: String, from: IntOffset) {
        jobs.remove(key)?.cancel()
        anims[key] = Animatable(from, IntOffset.VectorConverter)
        targets.remove(key)
        launchedTargets.remove(key)
    }

    /** Forgets [key], so it next shows where it is at once. */
    fun forget(key: String) {
        jobs.remove(key)?.cancel()
        anims.remove(key)
        targets.remove(key)
        launchedTargets.remove(key)
    }

    /** Forgets cards no longer on the page. */
    fun retain(keys: Set<String>) {
        val stale = jobs.keys.filter { it !in keys }
        for (k in stale) jobs.remove(k)?.cancel()
        anims.keys.retainAll(keys)
        targets.keys.retainAll(keys)
        launchedTargets.keys.retainAll(keys)
    }
}

/** Selects and shows a card added while editing (from a widget or a website), including the first card added to an empty page. */
@Composable
private fun NewCards(state: DiscoverEditState, layout: DiscoverLayout) {
    val known = remember { HashSet<String>() }
    val initialized = remember { BooleanArray(1) }
    val ids = layout.cards.map { it.id }
    LaunchedEffect(ids) {
        val fresh = ids.filter { it !in known }
        if (state.editing && initialized[0] && fresh.size == 1 && ids != state.lastInternalCardIds) {
            val newId = fresh.first()
            val addedSpec = layout.cards.firstOrNull { it.id == newId }
            state.trackCustomCards(layout.cards)
            if (addedSpec != null && !addedSpec.kind.builtIn && state.sheet == null && state.shown(addedSpec)) {
                state.select(newId)
                state.reveal = newId
            }
        }
        initialized[0] = true
        known.clear()
        known.addAll(ids)
    }
}

/** Scrolls the page to center [DiscoverEditState.reveal] between the top bar and docked bottom edit bar. */
@Composable
private fun Reveal(state: DiscoverEditState, scroll: ScrollState) {
    val target = state.reveal ?: return
    LaunchedEffect(target) {
        try {
            withFrameNanos { }
            withFrameNanos { }
            val rect = state.slots[target]
            val grid = state.gridCoords?.takeIf { it.isAttached }
            val view = state.chromeCoords?.takeIf { it.isAttached }
            if (rect != null && grid != null && view != null) {
                val viewTop = view.positionInRoot().y
                val topBound = state.topBarBottom.coerceAtLeast(viewTop)
                val bottomBound = min(viewTop + view.size.height.toFloat(), state.bottomBarTop)
                val visibleCenter = (topBound + bottomBound) / 2f
                val cardCenter = grid.positionInRoot().y + (rect.top + rect.bottom) / 2f
                val delta = cardCenter - visibleCenter
                if (abs(delta) > 2f) {
                    if (state.animate) scroll.animateScrollBy(delta) else scroll.dispatchRawDelta(delta)
                }
            }
        } finally {
            if (state.reveal == target) state.reveal = null
        }
    }
}

/**
 * Keeps a newly selected card (or a card dropped after a stationary long-press, or when the inline shape picker opens)
 * cleanly visible above the docked inspector without pulling back a user who already began scrolling.
 */
@Composable
private fun EnsureSelectedVisible(
    state: DiscoverEditState,
    selectedId: String?,
    isActive: Boolean,
    strip: String?,
    scroll: ScrollState
) {
    LaunchedEffect(selectedId, isActive, strip) {
        if (selectedId == null || isActive) return@LaunchedEffect
        val startScroll = scroll.value
        // Let SelectedCardInspector / DockedShapePicker settle and report its resting height before scrolling.
        if (state.animate) delay(240L)
        withFrameNanos { }
        withFrameNanos { }
        if (scroll.isScrollInProgress || scroll.value != startScroll) return@LaunchedEffect
        if (state.reveal != null || state.active != null || state.selectedId != selectedId) return@LaunchedEffect
        val rect = state.slots[selectedId] ?: return@LaunchedEffect
        val grid = state.gridCoords?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val view = state.chromeCoords?.takeIf { it.isAttached } ?: return@LaunchedEffect
        val viewTop = view.positionInRoot().y
        val viewBottom = viewTop + view.size.height.toFloat()
        val dockTop = if (state.bottomBarTop < Float.MAX_VALUE) {
            min(state.bottomBarTop, viewBottom - state.dockHeightPx)
        } else {
            viewBottom - state.dockHeightPx
        }
        val margin = with(state.density) { 12.dp.toPx() }
        val topBound = state.topBarBottom.coerceAtLeast(viewTop) + margin
        val bottomBound = min(viewBottom, dockTop) - margin
        if (bottomBound <= topBound) return@LaunchedEffect
        val gridTop = grid.positionInRoot().y
        val cardTop = gridTop + rect.top
        val cardBottom = gridTop + rect.bottom
        val delta = when {
            cardBottom > bottomBound -> min(cardBottom - bottomBound, (cardTop - topBound).coerceAtLeast(0f))
            cardTop < topBound -> cardTop - topBound
            else -> 0f
        }
        if (abs(delta) > 2f && !scroll.isScrollInProgress) {
            if (state.animate) scroll.animateScrollBy(delta) else scroll.dispatchRawDelta(delta)
        }
    }
}

/**
 * Refresh-rate-independent auto-scroll while dragging a card near the top or bottom edge of the visible canvas.
 * Tracks the user's finger Y (`card.rect.top + card.grab.y`) rather than the card's center so tall cards trigger
 * cleanly, and normalizes speed by frame `dt` (`720 dp/sec`) across 60/90/120 Hz panels.
 */
@Composable
private fun AutoScroll(state: DiscoverEditState, scroll: ScrollState) {
    val moving = state.active?.takeIf { it.hasMoved && !it.pinching && it.grip == null }
    val current by rememberUpdatedState(moving)
    val navBottomPx = WindowInsets.navigationBars.getBottom(LocalDensity.current).toFloat()
    val currentNavBottom by rememberUpdatedState(navBottomPx)
    LaunchedEffect(moving?.id) {
        if (moving == null) return@LaunchedEffect
        val edge = with(state.density) { 96.dp.toPx() }
        val maxPxPerSec = with(state.density) { AUTO_SCROLL_DP_PER_SEC.dp.toPx() }
        var lastFrameNanos = withFrameNanos { it }
        while (true) {
            val nowNanos = withFrameNanos { it }
            val dtSec = ((nowNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastFrameNanos = nowNanos
            val card = current ?: break
            if (!card.hasMoved || card.pinching || card.grip != null) continue
            val grid = state.gridCoords?.takeIf { it.isAttached } ?: continue
            val view = state.chromeCoords?.takeIf { it.isAttached } ?: continue
            val viewTop = view.positionInRoot().y
            val top = (state.topBarBottom - viewTop).coerceAtLeast(0f)
            val dockBottom = (state.bottomBarTop - viewTop).coerceAtMost(view.size.height.toFloat())
            val navLimit = view.size.height.toFloat() - currentNavBottom - with(state.density) { 24.dp.toPx() }
            val bottom = min(dockBottom, navLimit).coerceAtLeast(top + edge)
            // Track the finger's Y position so grabbing near the top/bottom of a tall card scrolls predictably.
            val fingerY = grid.positionInRoot().y - viewTop + card.rect.top + card.grab.y - card.pendingScrollOffsetY
            val factor = when {
                fingerY < top + edge -> -((top + edge - fingerY) / edge).coerceIn(0f, 1f)
                fingerY > bottom - edge -> ((fingerY - (bottom - edge)) / edge).coerceIn(0f, 1f)
                else -> 0f
            }
            if (factor != 0f && dtSec > 0f) {
                val curved = (if (factor < 0f) -1f else 1f) * (0.25f * abs(factor) + 0.75f * factor * factor)
                val step = maxPxPerSec * dtSec * curved
                val moved = scroll.dispatchRawDelta(step)
                if (moved != 0f) state.shift(moved)
            }
        }
    }
}

/** What the first moments of a press on a card turned out to be. */
private enum class Press { TAP, HOLD, MOVE, PINCH, OTHER }

/**
 * The page's gestures, watched on the way down (the initial pass), before the cards' own buttons and the page's
 * scrolling, and taking nothing from them until a card is held or pinched:
 *
 * - a press held still lifts the card (starting edit mode if it isn't on) and moves it until the finger lifts;
 * - while editing, a drag on the selected card moves it at once, a short hold (180 ms) on any other card lifts it,
 *   a tap selects a card, a tap between cards deselects, and a swipe on an unselected card scrolls smoothly;
 * - two fingers on a card pinch it to size (starting edit mode), lifting one continues moving with the other.
 */
private suspend fun PointerInputScope.cardGestures(
    state: DiscoverEditState,
    suppressor: CardLongPressSuppressor
) {
    val slop = viewConfiguration.touchSlop
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val half = state.gap / 2f
        fun onPage(p: Offset) = p + Offset(half, half)
        // A press on a grip is the grip's own.
        if (state.editing && state.grips.values.any { it.contains(onPage(down.position)) }) return@awaitEachGesture
        val id = state.cardAt(onPage(down.position))
        val editing = state.editing
        if (id == null) {
            if (!editing) return@awaitEachGesture
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                if (event.changes.count { it.pressed } > 1) return@awaitEachGesture
                if ((change.position - down.position).getDistance() > slop) return@awaitEachGesture
                if (!change.pressed) {
                    change.consume()
                    if (state.active == null) {
                        if (state.selectedId != null) state.haptic(EditHaptic.TICK)
                        state.select(null)
                    }
                    return@awaitEachGesture
                }
            }
        }
        // While editing, only the already-selected card moves immediately on drag so scrolling stays effortless.
        val immediate = editing && state.selectedId == id
        var last = down.position
        val press = withTimeoutOrNull(if (editing) EDIT_HOLD_MS else LONG_PRESS_MS) {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.changes.count { it.pressed } > 1) {
                    if (editing) event.changes.forEach { it.consume() }
                    return@withTimeoutOrNull Press.PINCH
                }
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull Press.OTHER
                if (!change.pressed) {
                    if (editing) change.consume()
                    return@withTimeoutOrNull Press.TAP
                }
                if (change.isConsumed) return@withTimeoutOrNull Press.OTHER
                last = change.position
                if ((change.position - down.position).getDistance() > slop) {
                    if (!immediate) return@withTimeoutOrNull Press.OTHER
                    change.consume()
                    return@withTimeoutOrNull Press.MOVE
                }
            }
            @Suppress("UNREACHABLE_CODE")
            Press.OTHER
        } ?: Press.HOLD
        var initialPair: Pair<Long, Long>? = null
        when (press) {
            Press.TAP -> {
                if (editing) {
                    if (state.selectedId != id) state.haptic(EditHaptic.TICK)
                    state.select(id)
                }
                return@awaitEachGesture
            }
            Press.OTHER -> return@awaitEachGesture
            Press.HOLD -> {
                if (!state.editing && suppressor.suppressed) return@awaitEachGesture
                if (!state.editing) state.enter(id)
                state.beginMove(id, onPage(last))
            }
            Press.MOVE -> {
                state.beginMove(id, onPage(down.position))
                state.moveTo(onPage(last))
            }
            Press.PINCH -> {
                if (!state.editing) {
                    if (!pinchBegins(slop)) return@awaitEachGesture
                    state.enter(id)
                }
                state.select(id)
                val pressed = currentEvent.changes.filter { it.pressed }
                if (pressed.size >= 2) {
                    val a = pressed[0]
                    val b = pressed[1]
                    initialPair = a.id.value to b.id.value
                    state.beginPinch(id, onPage(a.position), onPage(b.position))
                }
            }
        }
        try {
            var pair: Pair<Long, Long>? = initialPair
            var single: Long? = if (press == Press.PINCH) null else down.id.value
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                event.changes.forEach { it.consume() }
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size >= 2) {
                    val a = pressed[0]
                    val b = pressed[1]
                    val ids = a.id.value to b.id.value
                    if (pair != ids) {
                        pair = ids
                        single = null
                        state.beginPinch(id, onPage(a.position), onPage(b.position))
                    } else {
                        state.pinchTo(onPage(a.position), onPage(b.position))
                    }
                } else {
                    val p = pressed[0]
                    if (single != p.id.value) {
                        single = p.id.value
                        pair = null
                        state.beginMove(id, onPage(p.position))
                    } else {
                        state.moveTo(onPage(p.position))
                    }
                }
            }
        } finally {
            if (state.active?.id == id) state.end()
        }
    }
}

/**
 * While browsing, two fingers on a card start an edit only once they really pinch: each has moved more than [slop],
 * against the other, and the space between them has changed by more than [slop].
 */
private suspend fun AwaitPointerEventScope.pinchBegins(slop: Float): Boolean {
    var event = currentEvent
    val from = HashMap<Long, Offset>()
    var first = -1f
    while (true) {
        val pressed = event.changes.filter { it.pressed }
        if (pressed.size < 2) return false
        val a = pressed[0]
        val b = pressed[1]
        val spread = (a.position - b.position).getDistance()
        if (first < 0f) first = spread
        val movedA = a.position - from.getOrPut(a.id.value) { a.position }
        val movedB = b.position - from.getOrPut(b.id.value) { b.position }
        val against = movedA.x * movedB.x + movedA.y * movedB.y < 0f
        if (abs(spread - first) > slop && movedA.getDistance() > slop && movedB.getDistance() > slop && against) {
            event.changes.forEach { it.consume() }
            return true
        }
        event = awaitPointerEvent(PointerEventPass.Initial)
    }
}

/**
 * One card on the page: [card]'s content. While [editing], every unselected card carries a crisp, subtle edit outline
 * so the canvas reads immediately as editable, touches inside cards are shielded, TalkBack hears the card whole with
 * every edit as an action, and keyboard focus displays a clear focus ring.
 */
@Composable
private fun CardHost(
    state: DiscoverEditState,
    spec: CardSpec,
    index: Int,
    selected: Boolean,
    editing: Boolean,
    lifted: Boolean,
    compactCard: (@Composable (spec: CardSpec, modifier: Modifier) -> Unit)?,
    card: @Composable (spec: CardSpec, modifier: Modifier) -> Unit
) {
    val id = spec.id
    val scheme = MaterialTheme.colorScheme
    val page = scheme.surface
    var focused by remember(id) { mutableStateOf(false) }
    DisposableEffect(id) {
        onDispose { if (state.active?.id == id) state.cancel() }
    }
    val liftState = animateFloatAsState(
        if (lifted) 1f else 0f,
        if (state.animate) spring(dampingRatio = 0.6f, stiffness = 600f) else tween(0),
        label = "card lift"
    )
    val showLiftedBg by remember(lifted, liftState) { derivedStateOf { lifted || liftState.value > 0f } }
    val outline = remember(spec.mode, spec.shape) {
        if (spec.mode == CardMode.SHAPED) CardOutlineShape(spec.shape) else RoundedCornerShape(24.dp)
    }

    val semantics = if (editing) {
        Modifier.clearAndSetSemantics {
            contentDescription = state.describe(spec)
            this.selected = selected
            traversalIndex = index.toFloat()
            if (selected) {
                onClick(label = "All card actions") {
                    state.open(EditSheet.ACTIONS)
                    true
                }
            } else {
                onClick(label = "Select") {
                    state.select(id)
                    true
                }
            }
            customActions = state.spec(id)?.let { current ->
                state.actions(current).filter { it.enabled }.map { action ->
                    CustomAccessibilityAction(action.label) {
                        action.run()
                        true
                    }
                } + CustomAccessibilityAction("All card actions") {
                    state.select(id)
                    state.open(EditSheet.ACTIONS)
                    true
                }
            } ?: emptyList()
        }
    } else {
        val named = (spec.mode == CardMode.NATURAL || (spec.mode == CardMode.BOX && spec.kind == CardKind.APP)) &&
            !spec.private &&
            spec.kind != CardKind.WEATHER_DIAL &&
            spec.kind != CardKind.DAY_ARC_DIAL &&
            spec.kind != CardKind.FOCUS_DIAL
        Modifier.semantics {
            traversalIndex = index.toFloat()
            if (named) {
                contentDescription = state.label(spec)
                customActions = listOf(
                    CustomAccessibilityAction("Edit Discover") {
                        state.enter(id)
                        true
                    }
                )
            }
        }
    }

    Box(
        propagateMinConstraints = true,
        modifier = Modifier
            .layoutId(CardKey(id))
            .then(semantics)
            .graphicsLayer {
                val lift = liftState.value
                val s = 1f + 0.035f * lift
                scaleX = s
                scaleY = s
                shadowElevation = 16.dp.toPx() * lift
                shape = outline
            }
            .then(if (showLiftedBg) Modifier.background(page, outline) else Modifier)
            .then(
                if (editing) {
                    Modifier
                        .onPreviewKeyEvent { event ->
                            event.type == KeyEventType.KeyDown && cardKey(state, id, event.key, event.isAltPressed, event.isShiftPressed)
                        }
                        .onFocusChanged {
                            focused = it.isFocused
                            if (it.isFocused && state.selectedId != id) state.select(id)
                        }
                        .focusable()
                } else Modifier
            )
    ) {
        val quiet = if (editing) Modifier.focusProperties { onEnter = { cancelFocusChange() } }.focusGroup() else Modifier
        if (spec.mode == CardMode.NATURAL) {
            BoxWithConstraints(Modifier.fillMaxWidth(), propagateMinConstraints = true) {
                if (compactCard != null && shouldUseCompactForm(spec, maxWidth.value, state.minCardDp(spec))) {
                    Box(Modifier.fillMaxWidth()) {
                        compactCard(spec, Modifier.fillMaxWidth().aspectRatio(1f).then(quiet))
                    }
                } else {
                    FitHeight({ if (state.active?.id != id) state.naturalHeights[id] = it + state.gap }) {
                        card(spec, Modifier.fillMaxWidth().then(quiet))
                    }
                }
            }
        } else {
            card(spec, Modifier.fillMaxSize().then(quiet))
        }
        if (editing) {
            // Subtle edit-mode affordance frame on unselected cards + strong focus ring when keyboard-focused.
            val ringColor = when {
                focused -> scheme.tertiary
                !selected && !lifted -> scheme.outlineVariant.copy(alpha = 0.72f)
                else -> Color.Transparent
            }
            val ringStrokeDp = if (focused) 2.5.dp else 1.25.dp
            Box(
                Modifier
                    .matchParentSize()
                    .then(
                        if (ringColor != Color.Transparent) {
                            Modifier.cardEdgeOverlay(spec, ringColor, ringStrokeDp)
                        } else {
                            Modifier
                        }
                    )
                    .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            )
        }
    }
}

/** Draws a shape-hugging subtle border or keyboard focus ring inside a card's bounds during Edit Mode. */
@Composable
private fun Modifier.cardEdgeOverlay(spec: CardSpec, color: Color, strokeDp: androidx.compose.ui.unit.Dp): Modifier {
    val shaped = spec.mode == CardMode.SHAPED
    val name = spec.shape
    return drawWithCache {
        val stroke = strokeDp.toPx()
        val style = Stroke(stroke)
        if (shaped) {
            val side = min(size.width, size.height) - stroke
            val path = Path()
            if (side > 0f) {
                CardShapes.outline(name).addTo(path, side, (size.width - side) / 2f, (size.height - side) / 2f)
            }
            onDrawWithContent {
                drawContent()
                if (side > 0f) drawPath(path, color, style = style)
            }
        } else {
            val inset = stroke / 2f
            val r = CornerRadius((24.dp.toPx() - inset).coerceAtLeast(0f))
            val topLeft = Offset(inset, inset)
            val rectSize = Size((size.width - stroke).coerceAtLeast(0f), (size.height - stroke).coerceAtLeast(0f))
            onDrawWithContent {
                drawContent()
                drawRoundRect(color, topLeft = topLeft, size = rectSize, cornerRadius = r, style = style)
            }
        }
    }
}

/**
 * A full card's content at the height the page gives it: as tall as itself when the height is free; stretched to a
 * height of its own when that is taller (the card's surface grows with it); and when that is shorter, cut to the card's
 * rounded shape with its bottom fading out, so it never ends on half a line. Uses a non-snapshot shadow boolean so
 * MeasurePolicy never subscribes to its own write.
 */
@Composable
private fun FitHeight(onCut: (Int) -> Unit, content: @Composable () -> Unit) {
    val cut = remember { mutableStateOf(false) }
    val shadowCut = remember { BooleanArray(1) }
    Layout(
        content = content,
        modifier = Modifier
            .graphicsLayer { compositingStrategy = if (cut.value) CompositingStrategy.Offscreen else CompositingStrategy.Auto }
            .drawWithCache {
                val fade = 40.dp.toPx().coerceAtMost(size.height / 2f)
                val r = 24.dp.toPx()
                val fadeTopLeft = Offset(0f, size.height - fade)
                val fadeSize = Size(size.width, fade)
                var clip: Path? = null
                var fadeBrush: Brush? = null
                onDrawWithContent {
                    if (!cut.value) {
                        drawContent()
                        return@onDrawWithContent
                    }
                    val roundClip = clip ?: Path().apply {
                        addRoundRect(RoundRect(0f, 0f, size.width, size.height, CornerRadius(r)))
                    }.also { clip = it }
                    val brush = fadeBrush ?: Brush.verticalGradient(
                        0f to Color.Black, 1f to Color.Transparent, startY = size.height - fade, endY = size.height
                    ).also { fadeBrush = it }
                    clipPath(roundClip) {
                        this@onDrawWithContent.drawContent()
                    }
                    drawRect(brush, topLeft = fadeTopLeft, size = fadeSize, blendMode = BlendMode.DstIn)
                }
            }
    ) { measurables, constraints ->
        val child = measurables.firstOrNull() ?: return@Layout layout(constraints.minWidth, constraints.minHeight) {}
        if (!constraints.hasBoundedHeight || constraints.minHeight != constraints.maxHeight) {
            if (shadowCut[0]) {
                shadowCut[0] = false
                cut.value = false
            }
            val placeable = child.measure(constraints)
            return@Layout layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        val height = constraints.maxHeight
        val placeable = child.measure(constraints.copy(minHeight = height, maxHeight = Constraints.Infinity))
        val short = placeable.height > height
        if (shadowCut[0] != short) {
            shadowCut[0] = short
            cut.value = short
        }
        if (short) onCut(placeable.height)
        layout(constraints.maxWidth, height) { placeable.place(0, 0) }
    }
}

/**
 * One of the selected card's grips: [Grip.HEIGHT] in the middle of the bottom edge, [Grip.CORNER] at bottom-right, or
 * [Grip.CORNER_START] at bottom-left on flush-right cards. Requires movement beyond `touchSlop` before engaging so
 * accidental taps never lift or save.
 */
@Composable
private fun GripHandle(state: DiscoverEditState, id: String, grip: Grip, visible: Boolean, modifier: Modifier) {
    val scheme = MaterialTheme.colorScheme
    val me = remember { arrayOfNulls<androidx.compose.ui.layout.LayoutCoordinates>(1) }
    Box(
        modifier
            .onGloballyPositioned { me[0] = it }
            .systemGestureExclusion()
            .clearAndSetSemantics { }
            .pointerInput(id, grip) {
                val slop = viewConfiguration.touchSlop
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    fun onPage(p: Offset): Offset? {
                        val grid = state.gridCoords?.takeIf { it.isAttached } ?: return null
                        val self = me[0]?.takeIf { it.isAttached } ?: return null
                        val half = state.gap / 2f
                        return grid.localPositionOf(self, p) + Offset(half, half)
                    }
                    // Wait for real drag movement beyond touchSlop before engaging resize.
                    var started = false
                    while (true) {
                        val event = awaitPointerEvent()
                        val change = event.changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
                        change.consume()
                        if (!change.pressed) return@awaitEachGesture
                        if ((change.position - down.position).getDistance() >= slop) {
                            val start = onPage(down.position) ?: return@awaitEachGesture
                            state.beginGrip(id, grip, start)
                            if (state.active?.grip == null) return@awaitEachGesture
                            started = true
                            onPage(change.position)?.let(state::gripTo)
                            break
                        }
                    }
                    if (!started) return@awaitEachGesture
                    try {
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            change.consume()
                            if (!change.pressed) break
                            onPage(change.position)?.let(state::gripTo)
                        }
                    } finally {
                        if (state.active?.grip != null) state.end()
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        if (visible) {
            val color = scheme.primary
            val back = scheme.surface
            Spacer(
                Modifier
                    .size(if (grip == Grip.HEIGHT) 30.dp else 22.dp)
                    .drawWithCache {
                        val stroke = 4.dp.toPx()
                        val backWidth = stroke + 3.dp.toPx()
                        when (grip) {
                            Grip.HEIGHT -> {
                                val y = size.height / 2f
                                val start = Offset(0f, y)
                                val end = Offset(size.width, y)
                                onDrawBehind {
                                    drawLine(back, start, end, backWidth, StrokeCap.Round)
                                    drawLine(color, start, end, stroke, StrokeCap.Round)
                                }
                            }
                            Grip.CORNER -> {
                                val path = Path().apply {
                                    moveTo(size.width, 0f)
                                    quadraticTo(size.width, size.height, 0f, size.height)
                                }
                                val backStroke = Stroke(backWidth, cap = StrokeCap.Round)
                                val frontStroke = Stroke(stroke, cap = StrokeCap.Round)
                                onDrawBehind {
                                    drawPath(path, back, style = backStroke)
                                    drawPath(path, color, style = frontStroke)
                                }
                            }
                            Grip.CORNER_START -> {
                                // Mirrored bottom-left arc for flush-right cards widening leftward.
                                val path = Path().apply {
                                    moveTo(0f, 0f)
                                    quadraticTo(0f, size.height, size.width, size.height)
                                }
                                val backStroke = Stroke(backWidth, cap = StrokeCap.Round)
                                val frontStroke = Stroke(stroke, cap = StrokeCap.Round)
                                onDrawBehind {
                                    drawPath(path, back, style = backStroke)
                                    drawPath(path, color, style = frontStroke)
                                }
                            }
                        }
                    }
            )
        }
    }
}

/**
 * Hardware keyboard controls on a focused card while editing: Alt + arrows move/nudge, +/- resize (Alt +/- stretch),
 * Enter/Space selects or opens actions on an already-selected card, Delete/Backspace hides/removes, and Escape steps
 * cleanly through active -> sheet -> strip -> selection -> exit.
 */
private fun cardKey(state: DiscoverEditState, id: String, key: Key, alt: Boolean, shift: Boolean): Boolean {
    when {
        alt && key == Key.DirectionUp -> state.move(id, -1)
        alt && key == Key.DirectionDown -> state.move(id, 1)
        alt && key == Key.DirectionLeft -> state.nudge(id, -1)
        alt && key == Key.DirectionRight -> state.nudge(id, 1)
        alt && (key == Key.Plus || key == Key.Equals || key == Key.NumPadAdd) -> state.stretch(id, 1)
        alt && (key == Key.Minus || key == Key.NumPadSubtract) -> state.stretch(id, -1)
        key == Key.Plus || key == Key.Equals || key == Key.NumPadAdd -> state.resize(id, 1)
        key == Key.Minus || key == Key.NumPadSubtract -> state.resize(id, -1)
        key == Key.Enter || key == Key.Spacebar -> {
            if (state.selectedId == id) state.open(EditSheet.ACTIONS) else state.select(id)
        }
        key == Key.Delete || key == Key.Backspace -> state.removeCard(id)
        key == Key.Escape -> when {
            state.active != null -> state.cancel()
            state.sheet != null -> state.open(null)
            state.strip != null -> state.strip = null
            state.selectedId != null -> state.select(null)
            else -> state.exit()
        }
        key == Key.Menu || (shift && key == Key.F10) -> {
            state.select(id)
            state.open(EditSheet.ACTIONS)
        }
        else -> return false
    }
    return true
}

/** The selected card's frame: its own shape (morphing in lockstep with shaped cards), a little larger, in the accent color. */
@Composable
private fun Modifier.selectionFrame(spec: CardSpec): Modifier {
    val color = MaterialTheme.colorScheme.primary
    val shaped = spec.mode == CardMode.SHAPED
    val outline = if (shaped) rememberMorphingOutline(spec.shape) else null
    return drawWithCache {
        val stroke = 2.dp.toPx()
        val style = Stroke(stroke)
        if (outline != null) {
            val path = Path()
            var lastOutline: CardOutline? = null
            var lastVersion = -1
            onDrawBehind {
                val side = min(size.width, size.height) - stroke
                if (side <= 0f) return@onDrawBehind
                val current = outline.current
                if (current !== lastOutline || current.version != lastVersion) {
                    path.rewind()
                    current.addTo(path, side, (size.width - side) / 2f, (size.height - side) / 2f)
                    lastOutline = current
                    lastVersion = current.version
                }
                drawPath(path, color, style = style)
            }
        } else {
            val topLeft = Offset(stroke / 2, stroke / 2)
            val rectSize = Size(size.width - stroke, size.height - stroke)
            val corner = CornerRadius(28.dp.toPx())
            onDrawBehind {
                drawRoundRect(
                    color,
                    topLeft = topLeft,
                    size = rectSize,
                    cornerRadius = corner,
                    style = style
                )
            }
        }
    }
}

/** Where the card being moved will land: a soft, dashed outline that illuminates in [primary] when snapped to a guide. */
@Composable
private fun Modifier.landingOutline(spec: CardSpec?, snapped: Boolean): Modifier {
    val scheme = MaterialTheme.colorScheme
    val fill = if (snapped) scheme.primary.copy(alpha = 0.12f) else scheme.onSurface.copy(alpha = 0.06f)
    val line = if (snapped) scheme.primary else scheme.outline
    val shaped = spec?.mode == CardMode.SHAPED
    val name = spec?.shape ?: "circle"
    return drawWithCache {
        val stroke = if (snapped) 2.dp.toPx() else 1.5.dp.toPx()
        val dash = PathEffect.dashPathEffect(floatArrayOf(7.dp.toPx(), 5.dp.toPx()))
        val style = Stroke(stroke, pathEffect = dash)
        if (shaped) {
            val side = min(size.width, size.height) - stroke
            val path = Path()
            CardShapes.outline(name).addTo(path, side, (size.width - side) / 2f, (size.height - side) / 2f)
            onDrawBehind {
                drawPath(path, fill)
                drawPath(path, line, style = style)
            }
        } else {
            val r = CornerRadius(24.dp.toPx())
            val topLeft = Offset(stroke / 2, stroke / 2)
            val rectSize = Size(size.width - stroke, size.height - stroke)
            onDrawBehind {
                drawRoundRect(fill, cornerRadius = r)
                drawRoundRect(line, topLeft, rectSize, r, style = style)
            }
        }
    }
}

/** The lines the card being moved lines up with, down the whole page. */
@Composable
private fun Modifier.guides(state: DiscoverEditState, active: ActiveCard): Modifier {
    val color = MaterialTheme.colorScheme.primary.copy(alpha = 0.68f)
    return drawBehind {
        val half = state.gap / 2f
        val stroke = 1.5.dp.toPx()
        for (x in active.guides) {
            // The page's own edges need no line: the card is plainly against them.
            if (x <= 0 || x >= state.page) continue
            val at = (x - half).coerceIn(0f, size.width)
            translate(at, 0f) { drawLine(color, Offset(0f, 0f), Offset(0f, size.height), stroke) }
        }
    }
}
