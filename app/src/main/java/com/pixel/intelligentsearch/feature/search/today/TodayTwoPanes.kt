package com.pixel.intelligentsearch.feature.search.today

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.input.pointer.PointerEventPass
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardMode
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverEditState
import com.pixel.intelligentsearch.feature.search.today.cards.grid.DiscoverGrid

/** Visual block inside Discover's foldable two-half browsing layout: either one full-pane card or a crisp pair of compact/shaped tiles. */
internal sealed interface DiscoverBrowsingBlock {
    val estimatedWeight: Int
    data class Single(val spec: CardSpec, override val estimatedWeight: Int) : DiscoverBrowsingBlock
    data class Pair(val first: CardSpec, val second: CardSpec?, override val estimatedWeight: Int) : DiscoverBrowsingBlock
}

internal fun estimatedCardHeightWeight(spec: CardSpec): Int = when (spec.kind) {
    CardKind.WEATHER_DIAL, CardKind.DAY_ARC_DIAL, CardKind.FOCUS_DIAL -> 340
    CardKind.WEATHER, CardKind.REST_OF_DAY, CardKind.CATCH_UP, CardKind.SEARCH -> 220
    CardKind.CONTROLS -> 160
    CardKind.UP_NEXT, CardKind.NOW_PLAYING, CardKind.PHONE, CardKind.WORD, CardKind.TOMORROW -> 170
    else -> if (spec.mode == CardMode.SHAPED) 195 else 150
}

internal fun buildFoldableBrowsingColumns(
    cards: List<CardSpec>,
    canPairAsHalfTile: (CardSpec) -> Boolean
): Pair<List<DiscoverBrowsingBlock>, List<DiscoverBrowsingBlock>> {
    val blocks = ArrayList<DiscoverBrowsingBlock>(cards.size)
    var i = 0
    while (i < cards.size) {
        val cur = cards[i]
        val isCompactTile = canPairAsHalfTile(cur)
        if (isCompactTile) {
            val next = cards.getOrNull(i + 1)
            val nextCompact = next != null && canPairAsHalfTile(next)
            if (nextCompact) {
                blocks += DiscoverBrowsingBlock.Pair(cur, next, 195)
                i += 2
            } else {
                blocks += DiscoverBrowsingBlock.Pair(cur, null, 195)
                i += 1
            }
        } else {
            blocks += DiscoverBrowsingBlock.Single(cur, estimatedCardHeightWeight(cur))
            i += 1
        }
    }
    val left = ArrayList<DiscoverBrowsingBlock>()
    val right = ArrayList<DiscoverBrowsingBlock>()
    var leftWeight = 0
    var rightWeight = 0
    for (block in blocks) {
        if (leftWeight <= rightWeight) {
            left += block
            leftWeight += block.estimatedWeight
        } else {
            right += block
            rightWeight += block.estimatedWeight
        }
    }
    return left to right
}

/**
 * Browsing long-press detector for unfolded Discover cards: mirrors [DiscoverGrid]'s long-press-to-edit trigger
 * while letting taps, scrolling, dial rotation, and suppressed controls (e.g. Quick Controls) pass through untouched.
 */
internal fun Modifier.foldableBrowsingLongPressEdit(
    cardId: String,
    editState: DiscoverEditState,
    suppressor: com.pixel.intelligentsearch.feature.search.today.cards.grid.CardLongPressSuppressor
): Modifier = pointerInput(editState, cardId, suppressor) {
    val slop = viewConfiguration.touchSlop
    val holdMs = viewConfiguration.longPressTimeoutMillis
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        if (editState.editing) return@awaitEachGesture
        val start = down.position
        val timedOut = withTimeoutOrNull(holdMs) {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull true
                if (!change.pressed || event.changes.count { it.pressed } > 1) return@withTimeoutOrNull true
                if ((change.position - start).getDistance() > slop) return@withTimeoutOrNull true
            }
        }
        if (timedOut == null && !editState.editing && !suppressor.suppressed) {
            currentEvent.changes.forEach { it.consume() }
            editState.enter(cardId, revealCard = true)
        }
    }
}

/**
 * Hinge-aware two-half browsing layout for unfolded foldables & wide screens.
 * Keeps every card, dial, Quick Controls row, and shaped tile pair on its own side of the fold crease
 * at authentic flagship proportions while preserving every tap, dial gesture, long-press edit trigger,
 * custom natural/widget dimensions, and private reveal.
 */
@Composable
internal fun DiscoverFoldableTwoPaneBody(
    split: com.pixel.intelligentsearch.core.ui.VerticalPaneSplit,
    cards: List<CardSpec>,
    turns: Map<String, Int>,
    motion: CardMotion,
    parts: PartsInTurn,
    immediateEntrance: Boolean,
    state: TodayPageState,
    editState: DiscoverEditState,
    idleTime: LoopReader,
    onSearch: (String) -> Unit,
    onReveal: (CardSpec) -> Unit,
    onRemove: (CardSpec) -> Unit,
    onSetupWidget: (Int) -> Unit,
    onRetryWeather: () -> Unit,
    onAskLocation: () -> Unit
) {
    val widgetLeastVersion = editState.widgetLeastVersion
    val minPaneWidthDp = minOf(split.leftWidth, split.rightWidth)
    val maxHalfTileDp = ((minPaneWidthDp - 10.dp) / 2f).coerceIn(136.dp, 212.dp)
    val (leftBlocks, rightBlocks) = remember(cards, widgetLeastVersion, maxHalfTileDp) {
        buildFoldableBrowsingColumns(cards) { spec ->
            if (spec.mode == CardMode.SHAPED) return@buildFoldableBrowsingColumns true
            if (spec.frame.width > 0.52f) return@buildFoldableBrowsingColumns false
            if (spec.mode == CardMode.BOX) {
                val minDp = editState.runtimeMinWidthDp(spec)
                if (minDp > maxHalfTileDp.value) return@buildFoldableBrowsingColumns false
            } else if (spec.mode == CardMode.NATURAL && !spec.kind.shaped && spec.kind.minCardDp > maxHalfTileDp.value) {
                return@buildFoldableBrowsingColumns false
            }
            true
        }
    }
    val cardLongPressSuppressor = remember(editState) {
        com.pixel.intelligentsearch.feature.search.today.cards.grid.CardLongPressSuppressor()
    }

    @Composable
    fun RenderBlock(block: DiscoverBrowsingBlock, paneWidth: androidx.compose.ui.unit.Dp) {
        when (block) {
            is DiscoverBrowsingBlock.Single -> {
                val spec = block.spec
                androidx.compose.runtime.key(spec.id) {
                    val baseMod = when (spec.mode) {
                        CardMode.BOX -> {
                            val minH = editState.runtimeMinHeightDp(spec)
                            val savedH = spec.frame.height.takeIf { it > 0f } ?: 170f
                            Modifier.fillMaxWidth().height(maxOf(savedH, minH).dp)
                        }
                        CardMode.NATURAL -> {
                            if (spec.frame.height > 0f) Modifier.fillMaxWidth().height(spec.frame.height.dp)
                            else Modifier.fillMaxWidth()
                        }
                        CardMode.SHAPED -> Modifier.fillMaxWidth()
                    }
                    val slotMod = baseMod.foldableBrowsingLongPressEdit(spec.id, editState, cardLongPressSuppressor)
                    EnterCard(spec.id, turns[spec.id] ?: 1, motion, parts, immediate = immediateEntrance) {
                        TodayCardSlot(
                            spec = spec,
                            state = state,
                            editState = editState,
                            idleTime = idleTime,
                            onSearch = onSearch,
                            onReveal = onReveal,
                            onRemove = onRemove,
                            onSetupWidget = onSetupWidget,
                            onRetryWeather = onRetryWeather,
                            onAskLocation = onAskLocation,
                            modifier = slotMod
                        )
                    }
                }
            }
            is DiscoverBrowsingBlock.Pair -> {
                val tileWidth = ((paneWidth - 10.dp) / 2f).coerceIn(136.dp, 212.dp)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (paneWidth > 440.dp) {
                        Arrangement.spacedBy(10.dp, Alignment.CenterHorizontally)
                    } else {
                        Arrangement.spacedBy(10.dp)
                    }
                ) {
                    @Composable
                    fun RenderHalfTile(spec: CardSpec) {
                        androidx.compose.runtime.key(spec.id) {
                            val useCompact = spec.mode == CardMode.SHAPED ||
                                com.pixel.intelligentsearch.feature.search.today.cards.grid.shouldUseCompactForm(spec, tileWidth.value, editState.minCardDp(spec))
                            val baseMod = when {
                                useCompact -> Modifier.size(tileWidth)
                                spec.mode == CardMode.BOX -> {
                                    val minH = editState.runtimeMinHeightDp(spec)
                                    val savedH = spec.frame.height.takeIf { it > 0f } ?: 170f
                                    Modifier.width(tileWidth).height(maxOf(savedH, minH).dp)
                                }
                                spec.mode == CardMode.NATURAL && spec.frame.height > 0f ->
                                    Modifier.width(tileWidth).height(spec.frame.height.dp)
                                else -> Modifier.width(tileWidth)
                            }
                            val mod = baseMod.foldableBrowsingLongPressEdit(spec.id, editState, cardLongPressSuppressor)
                            EnterCard(spec.id, turns[spec.id] ?: 1, motion, parts, immediate = immediateEntrance) {
                                if (useCompact && spec.mode != CardMode.SHAPED) {
                                    TodayShapedSlot(
                                        spec = spec,
                                        state = state,
                                        editState = editState,
                                        idleTime = idleTime,
                                        onSearch = onSearch,
                                        onReveal = onReveal,
                                        onRemove = onRemove,
                                        onSetupWidget = onSetupWidget,
                                        forceCompact = true,
                                        modifier = mod
                                    )
                                } else {
                                    TodayCardSlot(
                                        spec = spec,
                                        state = state,
                                        editState = editState,
                                        idleTime = idleTime,
                                        onSearch = onSearch,
                                        onReveal = onReveal,
                                        onRemove = onRemove,
                                        onSetupWidget = onSetupWidget,
                                        onRetryWeather = onRetryWeather,
                                        onAskLocation = onAskLocation,
                                        modifier = mod
                                    )
                                }
                            }
                        }
                    }
                    RenderHalfTile(block.first)
                    if (block.second != null) {
                        RenderHalfTile(block.second)
                    } else {
                        Spacer(Modifier.width(tileWidth))
                    }
                }
            }
        }
    }

    CompositionLocalProvider(
        com.pixel.intelligentsearch.feature.search.today.cards.grid.LocalCardLongPressSuppressor provides cardLongPressSuppressor
    ) {
        com.pixel.intelligentsearch.core.ui.FoldableTwoPaneRow(
            split = split,
            left = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    for (block in leftBlocks) RenderBlock(block, split.leftWidth)
                }
            },
            right = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    for (block in rightBlocks) RenderBlock(block, split.rightWidth)
                }
            }
        )
    }
}
