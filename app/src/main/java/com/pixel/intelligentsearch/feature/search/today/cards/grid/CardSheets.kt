package com.pixel.intelligentsearch.feature.search.today.cards.grid

import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.util.LruCache
import android.view.View
import android.widget.FrameLayout
import android.widget.RemoteViews
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas as ComposeCanvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.core.graphics.createBitmap
import androidx.core.graphics.drawable.toBitmap
import androidx.core.graphics.get
import com.pixel.intelligentsearch.App
import com.pixel.intelligentsearch.core.ui.AdaptiveModalBottomSheet
import com.pixel.intelligentsearch.core.ui.LOADING_INDICATOR_TAG
import com.pixel.intelligentsearch.core.ui.LocalOverlayModalHost
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveLoadingIndicator
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.today.AndroidTodaySources
import com.pixel.intelligentsearch.feature.search.today.ChooseControlsSheet
import com.pixel.intelligentsearch.feature.search.today.LocalTodaySources
import com.pixel.intelligentsearch.feature.search.today.MAX_SAVED_QUERY
import com.pixel.intelligentsearch.feature.search.today.hasSavedSearch
import com.pixel.intelligentsearch.feature.search.today.markSavedSearchSeen
import com.pixel.intelligentsearch.feature.search.today.cards.CARD_SHAPES
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayoutPreset
import com.pixel.intelligentsearch.feature.search.today.cards.ShapedContent
import com.pixel.intelligentsearch.feature.search.today.cards.SiteData
import com.pixel.intelligentsearch.feature.search.today.cards.WidgetChoice
import com.pixel.intelligentsearch.feature.search.today.cards.shape.CardShapes
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapeSwatch
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapedCard
import com.pixel.intelligentsearch.feature.search.today.cards.shape.SiteCardBox
import com.pixel.intelligentsearch.feature.search.today.cards.site.SiteAddressResult
import com.pixel.intelligentsearch.feature.search.today.cards.site.SiteRefusal
import com.pixel.intelligentsearch.feature.search.today.cards.site.domainAccent
import com.pixel.intelligentsearch.feature.search.today.cards.site.normalizeSiteAddress
import com.pixel.intelligentsearch.feature.settings.Button
import com.pixel.intelligentsearch.feature.settings.IconButton
import com.pixel.intelligentsearch.feature.settings.OutlinedButton
import com.pixel.intelligentsearch.feature.settings.TextButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import com.pixel.intelligentsearch.feature.settings.reorderKeys
import java.net.IDN
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/*
 * Edit mode's sheets: Add to Discover (segmented Built-in | Widgets | Website tabs with stable bulk built-in toggles,
 * serialized theme-aware widget preview rendering, and sticky-CTA Website preview), Organize Discover (bird's-eye
 * card reorder & visibility sheet with inline undo and viewport scroll-follow), Layouts (visual wireframe preset
 * picker), and Actions (full accessible action list that stays open across repeatable move/resize steps). All sheets
 * route through AdaptiveModalBottomSheet so they work identically in Activity hosts and DiscoverOverlayService.
 *
 * NG Designs
 */

/** Tabs in the Add to Discover bottom sheet. */
internal enum class AddSheetTab(val label: String) {
    BUILT_IN("Built-in"),
    WIDGETS("Widgets"),
    WEBSITE("Website")
}

/** Theme-aware cache key so light/dark switches never display stale cached widget previews. */
private data class PreviewCacheKey(val provider: ComponentName, val nightMode: Int)

/** Bounded LRU cache of rendered widget preview bitmaps (4 MiB max) so opening groups stays instantaneous. */
private const val PREVIEW_CACHE_MAX_KIB = 4 * 1024

private val previewCache = object : LruCache<PreviewCacheKey, ImageBitmap>(PREVIEW_CACHE_MAX_KIB) {
    override fun sizeOf(key: PreviewCacheKey, value: ImageBitmap): Int =
        ((value.width.toLong() * value.height.toLong() * 4L) / 1024L).toInt().coerceAtLeast(1)
}

/** Serializes main-thread RemoteViews preview inflations with a frame yield between widgets to avoid UI jank bursts. */
private val previewRenderMutex = Mutex()

/** Releases cached widget picker preview bitmaps (for memory trim or isolated tests). */
internal fun clearWidgetPreviewCache() {
    previewCache.evictAll()
}

private fun currentNightMode(context: Context): Int =
    context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK

/**
 * The open sheet ([DiscoverEditState.sheet]), if any, rendered via [AdaptiveModalBottomSheet] so it works safely in
 * both Activity hosts and the `-1` Discover overlay window.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun EditSheets(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    widgetChoices: suspend () -> List<WidgetChoice>,
    onAddWidget: (WidgetChoice, replaceCardId: String?, forceConfigure: Boolean) -> Unit,
    onAddSite: suspend (input: String, form: CardForm, shape: String, replaceCardId: String?) -> Result<Unit>
) {
    val which = state.sheet ?: return
    if (which == EditSheet.CONTROLS) {
        val context = LocalContext.current
        val sources = LocalTodaySources.current ?: remember(context) { AndroidTodaySources(context) }
        ChooseControlsSheet(sources.controls) { if (state.sheet == EditSheet.CONTROLS) state.open(null) }
        return
    }
    val inOverlay = LocalOverlayModalHost.current != null
    key(which) {
        val sheetState = rememberBottomSheetState(
            initialValue = SheetValue.Hidden,
            enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded)
        )
        val scope = rememberCoroutineScope()
        val close: () -> Unit = {
            if (inOverlay) {
                if (state.sheet == which) state.open(null)
            } else {
                scope.launch {
                    runCatching { sheetState.hide() }
                }.invokeOnCompletion {
                    if (state.sheet == which) state.open(null)
                }
            }
        }
        AdaptiveModalBottomSheet(
            onDismissRequest = { if (state.sheet == which) state.open(null) },
            sheetState = sheetState
        ) {
            when (which) {
                EditSheet.ADD -> AddSheet(state, layout, widgetChoices, onAddWidget, onAddSite, close)
                EditSheet.ORGANIZE -> OrganizeSheet(state, layout, close)
                EditSheet.LAYOUTS -> LayoutsSheet(state, layout, close)
                EditSheet.REPLACE_WIDGET -> ReplaceWidgetSheet(state, layout, widgetChoices, onAddWidget, onAddSite, close)
                EditSheet.ACTIONS -> Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 16.dp, end = 16.dp, bottom = 20.dp)
                ) {
                    ActionsSheet(state, layout, close)
                }
                EditSheet.CONTROLS -> Unit
            }
        }
    }
}

/** A sheet's [title] and the [note] under it. */
@Composable
private fun SheetHeading(title: String, note: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleMedium,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(bottom = 4.dp).semantics { heading() }
    )
    Text(
        note,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(bottom = 12.dp)
    )
}

// ---------------------------------------------------------------------------------------------------------------
// Organize Discover sheet (tactile drag-and-drop reorder, instant visibility toggles, tonal inline undo)

@Composable
private fun OrganizeSheet(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    close: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    // Partition strictly by state.shown(spec) so Settings-off or hidden-app cards never appear as reorderable ghost rows.
    val visibleCards = remember(layout.cards, state.partStatuses, state.shown) {
        layout.cards.filter { state.shown(it) }
    }
    val offBuiltInKinds = remember(layout.cards, layout.hidden, state.partStatuses) {
        val visibleKinds = visibleCards.mapTo(HashSet()) { it.kind }
        CardKind.ALL_BUILT_IN.filter { it in layout.hidden || it !in visibleKinds }
    }
    val activeUndoMsg = state.message?.takeIf { it.undo != null }

    // Local working order during active drag so we emit ONE Undo step and ONE disk write on release.
    var workingCards by remember { mutableStateOf(visibleCards) }
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragDeltaY by remember { mutableFloatStateOf(0f) }
    val currentVisibleCards by rememberUpdatedState(visibleCards)
    val currentWorkingCards by rememberUpdatedState(workingCards)

    LaunchedEffect(visibleCards, draggingId) {
        if (draggingId == null) workingCards = visibleCards
    }

    fun checkSwap() {
        val id = draggingId ?: return
        val currentIdx = workingCards.indexOfFirst { it.id == id }
        if (currentIdx < 0) return
        val visibleInfo = listState.layoutInfo.visibleItemsInfo
        val info = visibleInfo.firstOrNull { it.key == id } ?: return
        // Wait until LazyColumn lays out the previous swap before evaluating another swap.
        if (info.index != currentIdx) return
        val draggedCenter = info.offset + dragDeltaY + info.size / 2f
        val firstVisible = listState.firstVisibleItemIndex
        val firstOffset = listState.firstVisibleItemScrollOffset

        if (currentIdx > 0) {
            val prevSpec = workingCards[currentIdx - 1]
            val prevInfo = visibleInfo.firstOrNull { it.key == prevSpec.id }
            if (prevInfo != null && draggedCenter < prevInfo.offset + prevInfo.size / 2f) {
                workingCards = workingCards.toMutableList().apply {
                    val item = removeAt(currentIdx)
                    add(currentIdx - 1, item)
                }
                dragDeltaY += info.offset - prevInfo.offset
                // Pin scroll anchor when swapping across firstVisibleItemIndex so LazyColumn never evicts index 0.
                if (currentIdx == firstVisible || currentIdx - 1 == firstVisible) {
                    listState.requestScrollToItem(firstVisible, firstOffset)
                }
                state.haptic(EditHaptic.TICK)
                return
            }
        }
        if (currentIdx < workingCards.lastIndex) {
            val nextSpec = workingCards[currentIdx + 1]
            val nextInfo = visibleInfo.firstOrNull { it.key == nextSpec.id }
            if (nextInfo != null && draggedCenter > nextInfo.offset + nextInfo.size / 2f) {
                workingCards = workingCards.toMutableList().apply {
                    val item = removeAt(currentIdx)
                    add(currentIdx + 1, item)
                }
                // Account for unequal row heights (e.g. 1-line vs 2-line titles) so the dragged card stays under the finger.
                dragDeltaY += info.offset - nextInfo.offset + info.size - nextInfo.size
                if (currentIdx == firstVisible || currentIdx + 1 == firstVisible) {
                    listState.requestScrollToItem(firstVisible, firstOffset)
                }
                state.haptic(EditHaptic.TICK)
            }
        }
    }

    fun startDrag(id: String) {
        if (draggingId != null || workingCards.size <= 1) return
        draggingId = id
        dragDeltaY = 0f
        state.haptic(EditHaptic.TICK)
    }

    fun onDragBy(dy: Float) {
        if (draggingId == null) return
        dragDeltaY += dy
        checkSwap()
    }

    fun finishDrag() {
        if (draggingId == null) return
        val before = currentVisibleCards.map { it.id }
        val newOrder = workingCards.map { it.id }
        draggingId = null
        dragDeltaY = 0f
        if (newOrder != before) {
            state.reorderVisibleCards(newOrder)
            state.haptic(EditHaptic.TICK)
        }
    }

    fun cancelDrag() {
        if (draggingId == null) return
        draggingId = null
        dragDeltaY = 0f
        workingCards = currentVisibleCards
    }

    DisposableEffect(Unit) {
        onDispose { cancelDrag() }
    }

    // Smooth edge auto-scroll bounded strictly to workingCards (never scrolls past into "Hidden cards").
    LaunchedEffect(draggingId) {
        val id = draggingId ?: return@LaunchedEffect
        val edgePx = with(density) { 56.dp.toPx() }
        val maxPxPerSec = with(density) { 560.dp.toPx() }
        var lastNanos = withFrameNanos { it }
        while (draggingId == id) {
            val nowNanos = withFrameNanos { it }
            val dtSec = ((nowNanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.05f)
            lastNanos = nowNanos
            val layoutInfo = listState.layoutInfo
            val info = layoutInfo.visibleItemsInfo.firstOrNull { it.key == id } ?: continue
            val viewportStart = layoutInfo.viewportStartOffset.toFloat()
            val viewportEnd = layoutInfo.viewportEndOffset.toFloat()
            val cards = currentWorkingCards
            val currentIdx = cards.indexOfFirst { it.id == id }
            val lastWorkingKey = cards.lastOrNull()?.id
            val lastWorkingInfo = lastWorkingKey?.let { key ->
                layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
            }
            val canScrollDownInCards = currentIdx >= 0 && currentIdx < cards.lastIndex &&
                (lastWorkingInfo == null || lastWorkingInfo.offset + lastWorkingInfo.size > viewportEnd)
            val draggedTop = info.offset + dragDeltaY
            val draggedBottom = draggedTop + info.size
            val factor = when {
                draggedTop < viewportStart + edgePx && listState.canScrollBackward ->
                    -((viewportStart + edgePx - draggedTop) / edgePx).coerceIn(0f, 1f)
                draggedBottom > viewportEnd - edgePx && canScrollDownInCards && listState.canScrollForward ->
                    ((draggedBottom - (viewportEnd - edgePx)) / edgePx).coerceIn(0f, 1f)
                else -> 0f
            }
            if (factor != 0f && dtSec > 0f) {
                var requested = maxPxPerSec * dtSec * factor
                if (requested > 0f && lastWorkingInfo != null) {
                    val remaining = (lastWorkingInfo.offset + lastWorkingInfo.size - viewportEnd).coerceAtLeast(0f)
                    requested = requested.coerceAtMost(remaining)
                }
                if (requested != 0f) {
                    val scrolled = listState.scrollBy(requested)
                    if (scrolled != 0f) {
                        dragDeltaY += scrolled
                        checkSwap()
                    }
                }
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 640.dp)
            .padding(horizontal = 16.dp)
    ) {
        Text(
            "Organize Discover",
            style = MaterialTheme.typography.headlineSmall,
            color = scheme.onSurface,
            modifier = Modifier.padding(top = 2.dp).semantics { heading() }
        )
        Text(
            "${visibleCards.size} shown · ${offBuiltInKinds.size} hidden · drag to reorder",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
        )
        FlowRow(
            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            SheetMiniChip(
                icon = EditIcons.Add,
                label = "Add",
                container = scheme.primaryContainer,
                content = scheme.onPrimaryContainer,
                onClick = { state.open(EditSheet.ADD) }
            )
            SheetMiniChip(
                icon = EditIcons.SpaceDashboard,
                label = "Layouts",
                container = scheme.secondaryContainer,
                content = scheme.onSecondaryContainer,
                onClick = { state.open(EditSheet.LAYOUTS) }
            )
            if (state.hasUntidyLayout) {
                SheetMiniChip(
                    icon = Symbols.Outlined.AutoAwesome,
                    label = "Tidy",
                    container = scheme.tertiaryContainer,
                    content = scheme.onTertiaryContainer,
                    onClick = { state.tidyLayout() }
                )
            }
        }

        // Tonal inline Undo banner matching the app's M3 Expressive dark/light palette.
        var lastUndoMsg by remember { mutableStateOf(activeUndoMsg) }
        if (activeUndoMsg != null) lastUndoMsg = activeUndoMsg
        AnimatedVisibility(visible = activeUndoMsg != null) {
            val msg = lastUndoMsg ?: return@AnimatedVisibility
            Surface(
                shape = RoundedCornerShape(18.dp),
                color = scheme.secondaryContainer,
                contentColor = scheme.onSecondaryContainer,
                border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        msg.text,
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    TextButton(onClick = { activeUndoMsg?.undo?.invoke() }) {
                        Text("Undo", color = scheme.primary, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        val handleZonePx = with(density) { 56.dp.toPx() }
        // Every row has two trailing 48 dp icon buttons (Replace + Hide/Remove).
        val trailingZonePx = with(density) { 108.dp.toPx() }

        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .pointerInput(Unit) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        val cards = currentWorkingCards
                        if (cards.size <= 1) return@awaitEachGesture
                        val cardById = cards.associateBy { it.id }
                        val hitItem = listState.layoutInfo.visibleItemsInfo.firstOrNull { info ->
                            val key = info.key as? String ?: return@firstOrNull false
                            key in cardById && down.position.y >= info.offset && down.position.y < info.offset + info.size
                        } ?: return@awaitEachGesture
                        val targetId = hitItem.key as String
                        val inHandle = down.position.x <= handleZonePx
                        if (down.position.x >= size.width - trailingZonePx) return@awaitEachGesture

                        val slop = viewConfiguration.touchSlop
                        var lastY = down.position.y
                        var started = false

                        if (inHandle) {
                            val moved = withTimeoutOrNull(300L) {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                                    if (!change.pressed || event.changes.count { it.pressed } > 1) return@withTimeoutOrNull false
                                    val dist = hypot(change.position.x - down.position.x, change.position.y - down.position.y)
                                    if (dist > slop) {
                                        change.consume()
                                        lastY = change.position.y
                                        return@withTimeoutOrNull true
                                    }
                                }
                                @Suppress("UNREACHABLE_CODE")
                                false
                            }
                            if (moved == false) return@awaitEachGesture
                            startDrag(targetId)
                            started = draggingId == targetId
                            if (started && moved == true) {
                                val initialDy = lastY - down.position.y
                                if (initialDy != 0f) onDragBy(initialDy)
                            }
                        } else {
                            val timedOut = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                                while (true) {
                                    val event = awaitPointerEvent(PointerEventPass.Initial)
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: return@withTimeoutOrNull false
                                    if (!change.pressed || event.changes.count { it.pressed } > 1) return@withTimeoutOrNull false
                                    val dist = hypot(change.position.x - down.position.x, change.position.y - down.position.y)
                                    if (dist > slop) return@withTimeoutOrNull false
                                }
                                @Suppress("UNREACHABLE_CODE")
                                false
                            } == null
                            if (!timedOut) return@awaitEachGesture
                            startDrag(targetId)
                            started = draggingId == targetId
                        }

                        if (!started) return@awaitEachGesture
                        var completed = false
                        try {
                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                change.consume()
                                if (!change.pressed) {
                                    completed = true
                                    finishDrag()
                                    break
                                }
                                val dy = change.position.y - lastY
                                lastY = change.position.y
                                if (dy != 0f) onDragBy(dy)
                            }
                        } finally {
                            if (!completed) cancelDrag()
                        }
                    }
                },
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            if (workingCards.isEmpty()) {
                item(key = "organize_empty") {
                    Text(
                        "No cards on your page yet. Turn cards on below or tap Add.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
            } else {
                itemsIndexed(
                    workingCards,
                    key = { _, spec -> spec.id },
                    contentType = { _, _ -> "organize_card" }
                ) { index, spec ->
                    val isDragging = draggingId == spec.id
                    OrganizeCardRow(
                        state = state,
                        spec = spec,
                        index = index,
                        count = workingCards.size,
                        isDragging = isDragging,
                        dragOffsetY = if (isDragging) dragDeltaY else 0f,
                        modifier = if (isDragging) Modifier.zIndex(1f) else Modifier.animateItem(),
                        onMoveAccessible = { delta ->
                            val target = (index + delta).coerceIn(0, visibleCards.lastIndex)
                            state.moveCardById(spec.id, delta)
                            val firstVisible = listState.firstVisibleItemIndex
                            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: firstVisible
                            if (target <= firstVisible || target >= lastVisible) {
                                scope.launch { listState.animateScrollToItem((target - 1).coerceAtLeast(0)) }
                            }
                        },
                        onJumpToCard = {
                            state.select(spec.id)
                            state.reveal = spec.id
                            close()
                        }
                    )
                }
            }

            if (offBuiltInKinds.isNotEmpty()) {
                item(key = "hidden_header") {
                    Text(
                        "Hidden cards",
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 14.dp, bottom = 4.dp, start = 4.dp).semantics { heading() }
                    )
                }
                items(
                    offBuiltInKinds,
                    key = { "hidden_${it.key}" },
                    contentType = { "hidden_card" }
                ) { kind ->
                    val status = state.partStatusFor(kind)
                    val isAbsent = kind in layout.hidden || layout.cards.none { it.kind == kind }
                    val isOptInUnadded = kind.optIn && kind !in layout.hidden && layout.cards.none { it.kind == kind }
                    HiddenCardRow(
                        kind = kind,
                        detail = when {
                            isOptInUnadded -> optInNote(kind)
                            isAbsent -> "Hidden from Discover"
                            else -> status.note
                        },
                        actionLabel = when {
                            !isAbsent && status.access != null -> "Allow"
                            isOptInUnadded -> "Add"
                            else -> "Show"
                        },
                        onShow = {
                            if (isAbsent) state.setBuiltInVisible(kind, visible = true)
                            if (status.fix != null) {
                                if (status.access != null) close()
                                status.fix.invoke()
                            }
                        }
                    )
                }
            }
        }
    }
}

/** What an opt-in card not added yet does, for the Organize, Add and Replace sheets. */
private fun optInNote(kind: CardKind): String = when (kind) {
    CardKind.DAY_ARC_DIAL -> "Interactive 24-hour schedule dial"
    CardKind.FOCUS_DIAL -> "Twist to set a Focus timer"
    else -> "24-hour interactive weather dial"
}

@Composable
private fun SheetMiniChip(
    icon: ImageVector,
    label: String,
    container: Color,
    content: Color,
    description: String = label,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 38.dp)
                .clip(CircleShape)
                .background(container)
                .padding(horizontal = 13.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(16.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = content,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

@Composable
private fun OrganizeCardRow(
    state: DiscoverEditState,
    spec: CardSpec,
    index: Int,
    count: Int,
    isDragging: Boolean,
    dragOffsetY: Float,
    modifier: Modifier = Modifier,
    onMoveAccessible: (delta: Int) -> Unit,
    onJumpToCard: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val title = state.editTitle(spec)
    val sizeLabel = when {
        spec.frame.width >= 0.96f -> "Full"
        spec.frame.width in 0.46f..0.54f -> "Half"
        else -> "${(spec.frame.width * 100f).roundToInt()}%"
    }
    val meta = buildString {
        append(sizeLabel)
        if (spec.form == CardForm.SHAPE) append(" · ${shapeName(spec.shape)}")
        if (spec.private) append(" · Private")
    }
    val liftScale by animateFloatAsState(
        targetValue = if (isDragging) 1.025f else 1f,
        animationSpec = if (state.animate) spring(dampingRatio = 0.72f, stiffness = 520f) else tween(0),
        label = "organize row lift"
    )
    val removeOrHide = {
        if (spec.kind.builtIn) state.setBuiltInVisible(spec.kind, visible = false)
        else state.removeCard(spec.id)
    }
    val rowBg = when {
        isDragging -> scheme.surfaceContainerHighest
        state.selectedId == spec.id -> scheme.primaryContainer.copy(alpha = 0.45f)
        else -> scheme.surfaceContainerHigh
    }
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = rowBg,
        shadowElevation = if (isDragging) 10.dp else 0.dp,
        tonalElevation = if (isDragging) 4.dp else 0.dp,
        border = if (isDragging) BorderStroke(1.5.dp, scheme.primary.copy(alpha = 0.7f)) else null,
        modifier = modifier
            .fillMaxWidth()
            .graphicsLayer {
                translationY = dragOffsetY
                scaleX = liftScale
                scaleY = liftScale
            }
            .reorderKeys(
                up = if (index > 0) ({ onMoveAccessible(-1) }) else null,
                down = if (index < count - 1) ({ onMoveAccessible(1) }) else null,
                remove = removeOrHide
            )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            // Instant-grab 6-dot drag handle (driven by LazyColumn's Initial-pass gesture coordinator).
            Box(
                modifier = Modifier
                    .size(48.dp)
                    .clearAndSetSemantics {},
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = EditIcons.DragIndicator,
                    contentDescription = null,
                    tint = if (isDragging) scheme.primary else scheme.onSurfaceVariant.copy(alpha = if (count > 1) 0.85f else 0.3f),
                    modifier = Modifier.size(20.dp)
                )
            }

            // Category icon + title + metadata (tap jumps directly to the card; TalkBack custom actions live on this focused node).
            Row(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .bouncyClickable(shape = RoundedCornerShape(14.dp), onClickLabel = "Jump to $title", onClick = onJumpToCard)
                    .semantics {
                        customActions = buildList {
                            if (index > 0) add(CustomAccessibilityAction("Move $title up") { onMoveAccessible(-1); true })
                            if (index < count - 1) add(CustomAccessibilityAction("Move $title down") { onMoveAccessible(1); true })
                            add(CustomAccessibilityAction("Replace $title") { state.openReplaceWidget(spec.id); true })
                        }
                    }
                    .padding(horizontal = 4.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(scheme.primaryContainer.copy(alpha = 0.72f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (spec.kind == CardKind.YEAR) Symbols.Filled.Event else partIcon(spec.kind),
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(16.dp)
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        title,
                        style = MaterialTheme.typography.titleSmall,
                        color = scheme.onSurface,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        meta,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            SmallActionIcon(
                icon = EditIcons.SwapHoriz,
                description = "Replace $title",
                enabled = true,
                tint = scheme.primary,
                onClick = { state.openReplaceWidget(spec.id) }
            )

            // True 48 dp Hide / Remove without closing the sheet.
            SmallActionIcon(
                icon = if (spec.kind.builtIn) Symbols.Outlined.VisibilityOff else Symbols.Outlined.Delete,
                description = if (spec.kind.builtIn) "Hide $title" else "Remove $title",
                enabled = true,
                tint = if (spec.kind.builtIn) scheme.onSurfaceVariant else scheme.error,
                onClick = removeOrHide
            )
        }
    }
}

/** True 48 dp outer touch target with clean centered icon so touch accessibility & keyboard focus rings never clip. */
@Composable
private fun SmallActionIcon(
    icon: ImageVector,
    description: String,
    enabled: Boolean,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(48.dp)
            .then(
                if (enabled) {
                    Modifier.bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClick)
                } else {
                    Modifier.semantics {
                        role = Role.Button
                        disabled()
                    }
                }
            )
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = tint.copy(alpha = if (enabled) 1f else 0.28f),
            modifier = Modifier.size(19.dp)
        )
    }
}

@Composable
private fun HiddenCardRow(kind: CardKind, detail: String, actionLabel: String, onShow: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(scheme.surfaceContainerHigh.copy(alpha = 0.72f))
            .padding(start = 14.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Icon(
            imageVector = if (kind == CardKind.YEAR) Symbols.Filled.Event else partIcon(kind),
            contentDescription = null,
            tint = scheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Column(Modifier.weight(1f)) {
            Text(kind.label, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = scheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        SheetMiniChip(
            icon = EditIcons.Add,
            label = actionLabel,
            container = scheme.primaryContainer,
            content = scheme.onPrimaryContainer,
            description = "$actionLabel ${kind.label}",
            onClick = onShow
        )
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Layouts visual preset sheet (wireframe thumbnails + visible descriptions + Revert)

@Composable
private fun LayoutsSheet(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    close: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val activePreset = remember(layout, state.dayPage) { DiscoverLayout.matchingPreset(state.dayPage.plain(layout) ?: layout) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(
            "Choose a layout",
            style = MaterialTheme.typography.headlineSmall,
            color = scheme.onSurface,
            modifier = Modifier.padding(top = 2.dp).semantics { heading() }
        )
        Text(
            "Your custom widgets, websites, and private cards stay safe.",
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        Column(
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            for (preset in DiscoverLayoutPreset.entries) {
                val isSelected = activePreset == preset
                PresetOptionCard(
                    preset = preset,
                    selected = isSelected,
                    onClick = {
                        state.applyPreset(preset)
                        close()
                    }
                )
            }
        }
        if (state.canRevert) {
            Spacer(Modifier.height(2.dp))
            OutlinedButton(
                onClick = {
                    state.resetLayout()
                    close()
                },
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                Icon(Symbols.Filled.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text("Revert to layout before editing")
            }
        }
    }
}

@Composable
private fun PresetOptionCard(
    preset: DiscoverLayoutPreset,
    selected: Boolean,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(22.dp),
        color = if (selected) scheme.primaryContainer.copy(alpha = 0.65f) else scheme.surfaceContainerHigh,
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) scheme.primary else scheme.outlineVariant.copy(alpha = 0.4f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .bouncyClickable(shape = RoundedCornerShape(22.dp), role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.selected = selected
                contentDescription = "${preset.label} layout, ${preset.description}"
            }
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            PresetWireframePreview(preset = preset, selected = selected)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    preset.label,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = if (selected) scheme.onPrimaryContainer else scheme.onSurface,
                    modifier = Modifier.clearAndSetSemantics {}
                )
                Text(
                    preset.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (selected) scheme.onPrimaryContainer.copy(alpha = 0.85f) else scheme.onSurfaceVariant,
                    modifier = Modifier.clearAndSetSemantics {}
                )
            }
            if (selected) {
                Box(
                    modifier = Modifier.size(28.dp).clip(CircleShape).background(scheme.primary),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(EditIcons.Check, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
private fun PresetWireframePreview(preset: DiscoverLayoutPreset, selected: Boolean) {
    val scheme = MaterialTheme.colorScheme
    val frameBg = if (selected) scheme.surface.copy(alpha = 0.9f) else scheme.surfaceContainerHighest
    val blockPrimary = if (selected) scheme.primary.copy(alpha = 0.78f) else scheme.primary.copy(alpha = 0.55f)
    val blockSecondary = if (selected) scheme.secondary.copy(alpha = 0.65f) else scheme.onSurfaceVariant.copy(alpha = 0.35f)
    ComposeCanvas(
        modifier = Modifier
            .size(width = 58.dp, height = 74.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(frameBg)
            .padding(6.dp)
    ) {
        val gap = 3.dp.toPx()
        val r = CornerRadius(4.dp.toPx())
        val w = size.width
        val h = size.height
        val halfW = (w - gap) / 2f
        when (preset) {
            DiscoverLayoutPreset.CLASSIC -> {
                val rowH = (h - 2 * gap) / 3f
                drawRoundRect(blockPrimary, Offset(0f, 0f), Size(w, rowH), r)
                drawRoundRect(blockSecondary, Offset(0f, rowH + gap), Size(w, rowH), r)
                drawRoundRect(blockSecondary, Offset(0f, 2 * (rowH + gap)), Size(w, rowH), r)
            }
            DiscoverLayoutPreset.BENTO -> {
                val heroH = h * 0.30f
                val tileH = (h - heroH - 2 * gap) / 2f
                drawRoundRect(blockPrimary, Offset(0f, 0f), Size(w, heroH), r)
                val row1Y = heroH + gap
                drawCircle(blockSecondary, radius = minOf(halfW, tileH) * 0.48f, center = Offset(halfW / 2f, row1Y + tileH / 2f))
                drawRoundRect(blockPrimary, Offset(halfW + gap, row1Y), Size(halfW, tileH), CornerRadius(tileH * 0.35f))
                val row2Y = row1Y + tileH + gap
                drawRoundRect(blockSecondary, Offset(0f, row2Y), Size(w, tileH), r)
            }
            DiscoverLayoutPreset.COMPACT -> {
                val tileH = (h - 2 * gap) / 3f
                for (row in 0..2) {
                    val y = row * (tileH + gap)
                    val leftColor = if (row % 2 == 0) blockPrimary else blockSecondary
                    val rightColor = if (row % 2 == 0) blockSecondary else blockPrimary
                    drawRoundRect(leftColor, Offset(0f, y), Size(halfW, tileH), CornerRadius(tileH * 0.35f))
                    drawRoundRect(rightColor, Offset(halfW + gap, y), Size(halfW, tileH), CornerRadius(tileH * 0.35f))
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Replace Widget sheet (3-tab picker for replacing ANY Discover card/widget while keeping its exact spot and shape)

@Composable
private fun ReplaceWidgetSheet(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    widgetChoices: suspend () -> List<WidgetChoice>,
    onReplaceWidget: (WidgetChoice, replaceCardId: String?, forceConfigure: Boolean) -> Unit,
    onReplaceSite: suspend (input: String, form: CardForm, shape: String, replaceCardId: String?) -> Result<Unit>,
    close: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val targetId = state.replaceTargetId ?: state.selectedId
    val targetSpec = targetId?.let { id -> layout.cards.firstOrNull { it.id == id } }
    val currentProvider = targetSpec?.provider?.takeIf { targetSpec.kind == CardKind.APP }
    val currentPackage = remember(currentProvider) {
        currentProvider?.let { ComponentName.unflattenFromString(it)?.packageName }
    }
    val defaultTab = if (targetSpec?.kind == CardKind.SITE) AddSheetTab.WEBSITE else AddSheetTab.WIDGETS
    var selectedTab by rememberSaveable(targetId) { mutableStateOf(defaultTab) }
    val builtInSearchState = rememberTextFieldState()
    val widgetSearchState = rememberTextFieldState()
    val siteUrlState = rememberTextFieldState()
    var siteForm by rememberSaveable(targetId) { mutableStateOf(targetSpec?.form ?: CardForm.SHAPE) }
    var siteShape by rememberSaveable(targetId) { mutableStateOf(targetSpec?.shape ?: "flower") }
    var siteBusy by remember { mutableStateOf(false) }
    var siteError by remember { mutableStateOf<String?>(null) }
    var openGroup by rememberSaveable(currentPackage) { mutableStateOf(currentPackage) }
    var picked by remember(targetId) { mutableStateOf(false) }

    val choices by produceState<List<WidgetChoice>?>(null, selectedTab == AddSheetTab.WIDGETS) {
        if (selectedTab != AddSheetTab.WIDGETS && value == null) return@produceState
        if (value != null) return@produceState
        value = try {
            widgetChoices()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    val stableBuiltInOrder = remember(targetId) {
        CardKind.ALL_BUILT_IN.sortedBy { kind ->
            val isCurrent = targetSpec?.kind == kind
            val absent = kind in layout.hidden || layout.cards.none { it.kind == kind }
            val spec = layout.cards.firstOrNull { it.kind == kind }
            val shown = !absent && (spec == null || state.shown(spec))
            when {
                isCurrent -> 3
                absent -> 0
                !shown -> 1
                else -> 2
            }
        }
    }

    val words by remember(widgetSearchState) { derivedStateOf { widgetSearchState.text.toString().trim() } }
    LaunchedEffect(words) {
        if (words.isNotEmpty()) openGroup = null
    }
    val groups by remember(choices, widgetSearchState, currentPackage) {
        derivedStateOf {
            val query = words
            val grouped = choices.orEmpty()
                .filter { query.isEmpty() || it.appLabel.contains(query, ignoreCase = true) || it.widgetLabel.contains(query, ignoreCase = true) }
                .groupBy { it.packageName }
                .values
                .toList()
            if (currentPackage == null) grouped
            else grouped.sortedBy { if (it.first().packageName == currentPackage) 0 else 1 }
        }
    }

    fun submitReplaceSite(input: String, form: CardForm, shape: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty() || siteBusy || picked) return
        siteBusy = true
        siteError = null
        scope.launch {
            val result = onReplaceSite(trimmed, form, shape, targetId)
            siteBusy = false
            result.onSuccess {
                picked = true
                state.haptic(EditHaptic.TICK)
                state.announce("Widget replaced")
                close()
            }.onFailure {
                state.haptic(EditHaptic.REJECT)
                val why = it.message ?: "That website couldn't be added. Check the address and try again."
                siteError = why
                state.announce(why)
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 620.dp)
            .padding(horizontal = 16.dp)
    ) {
        Text(
            "Replace widget",
            style = MaterialTheme.typography.headlineSmall,
            color = scheme.onSurface,
            modifier = Modifier.padding(top = 2.dp).semantics { heading() }
        )
        Text(
            when {
                targetSpec != null && targetSpec.form == CardForm.SHAPE ->
                    "Replacing ${state.editTitle(targetSpec)} · keeps its spot and ${shapeName(targetSpec.shape).lowercase()} shape."
                targetSpec != null ->
                    "Replacing ${state.editTitle(targetSpec)} · keeps its spot and size."
                else -> "Pick a widget to take this card's place."
            },
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 2.dp, bottom = 10.dp)
        )
        AddSheetTabBar(
            selected = selectedTab,
            onSelect = { tab ->
                selectedTab = tab
                siteError = null
            },
            modifier = Modifier.padding(bottom = 12.dp)
        )

        when (selectedTab) {
            AddSheetTab.BUILT_IN -> {
                val filter by remember(builtInSearchState) { derivedStateOf { builtInSearchState.text.toString().trim() } }
                val tiles = stableBuiltInOrder
                    .filter { filter.isEmpty() || it.label.contains(filter, ignoreCase = true) }
                    .map { kind ->
                        val isCurrent = targetSpec?.kind == kind
                        val status = state.partStatusFor(kind)
                        val absent = kind in layout.hidden || layout.cards.none { it.kind == kind }
                        val isOptInUnadded = kind.optIn && kind !in layout.hidden && layout.cards.none { it.kind == kind }
                        val onPage = !absent && layout.cards.any { it.kind == kind && state.shown(it) }
                        PartTile(
                            kind = kind,
                            showing = isCurrent,
                            note = when {
                                isCurrent -> "Current widget"
                                isOptInUnadded -> optInNote(kind)
                                absent -> "Hidden from page"
                                !onPage -> status.note
                                else -> "Move into this spot"
                            },
                            action = if (isCurrent) "Current" else "Replace",
                            onTap = {
                                if (picked || targetId == null) return@PartTile
                                picked = true
                                if (isCurrent) {
                                    state.say("Already using this widget")
                                    close()
                                } else {
                                    state.replaceWithBuiltIn(targetId, kind)
                                    if (status.fix != null) {
                                        status.fix.invoke()
                                    }
                                    close()
                                }
                            }
                        )
                    }
                val rows = tiles.chunked(2)

                SearchField(
                    state = builtInSearchState,
                    placeholder = "Filter Discover cards",
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search,
                    onChanged = {},
                    onClear = { builtInSearchState.clearText() },
                    onGo = { focusManager.clearFocus() },
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (rows.isEmpty()) {
                        item(key = "replace_builtin_empty") {
                            Text(
                                "No Discover cards match.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 14.dp)
                            )
                        }
                    } else {
                        itemsIndexed(
                            rows,
                            key = { _, pair -> pair.joinToString(",") { it.kind.key } },
                            contentType = { _, _ -> "replace_builtin_row" }
                        ) { _, pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                for (tile in pair) {
                                    OwnTile(tile, modifier = Modifier.weight(1f).fillMaxHeight())
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }
            }

            AddSheetTab.WIDGETS -> {
                SearchField(
                    state = widgetSearchState,
                    placeholder = "Search apps or widgets",
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search,
                    onChanged = {},
                    onClear = { widgetSearchState.clearText() },
                    onGo = { focusManager.clearFocus() },
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val list = choices
                    if (list == null) {
                        item(key = "replace_loading") {
                            Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                ExpressiveLoadingIndicator(Modifier.size(22.dp).testTag(LOADING_INDICATOR_TAG), strokeWidth = 2.dp, wavelength = 10.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("Finding widgets…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                        }
                    } else if (groups.isEmpty()) {
                        item(key = "replace_empty") {
                            Text(
                                if (list.isEmpty()) "No apps on this phone have a widget." else "No widgets match.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 14.dp)
                            )
                        }
                    } else {
                        itemsIndexed(
                            groups,
                            key = { _, widgets -> widgets.first().packageName },
                            contentType = { _, _ -> "replace_widget_app_group" }
                        ) { i, widgets ->
                            val app = widgets.first()
                            val autoExpand = words.isNotEmpty() && groups.size <= 3
                            val expanded = openGroup == app.packageName || (openGroup == null && autoExpand)
                            AppGroup(
                                app = app,
                                widgets = widgets,
                                expanded = expanded,
                                first = i == 0,
                                last = i == groups.lastIndex,
                                animate = state.animate,
                                currentProvider = currentProvider,
                                actionLabel = "Replace",
                                onToggle = { openGroup = if (expanded) "" else app.packageName },
                                onAdd = { choice ->
                                    if (picked) return@AppGroup
                                    val sameProvider = choice.provider.flattenToString() == currentProvider
                                    val configurable = choice.providerInfo?.configure != null
                                    if (sameProvider && !configurable) {
                                        picked = true
                                        state.say("Already using this widget")
                                        close()
                                    } else if (targetId != null) {
                                        picked = true
                                        onReplaceWidget(choice, targetId, sameProvider && configurable)
                                        close()
                                    }
                                }
                            )
                        }
                    }
                }
            }

            AddSheetTab.WEBSITE -> {
                WebsiteTabContent(
                    urlState = siteUrlState,
                    form = siteForm,
                    shape = siteShape,
                    busy = siteBusy,
                    error = siteError,
                    buttonLabel = "Replace with website",
                    busyLabel = "Replacing…",
                    onUrlChanged = { siteError = null },
                    onFormChange = { siteForm = it },
                    onShapeChange = { siteShape = it },
                    onAdd = { submitReplaceSite(siteUrlState.text.toString(), siteForm, siteShape) },
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------------------------------------------
// Add to Discover sheet

@Composable
private fun AddSheet(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    widgetChoices: suspend () -> List<WidgetChoice>,
    onAddWidget: (WidgetChoice, replaceCardId: String?, forceConfigure: Boolean) -> Unit,
    onAddSite: suspend (input: String, form: CardForm, shape: String, replaceCardId: String?) -> Result<Unit>,
    close: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val context = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var selectedTab by rememberSaveable { mutableStateOf(AddSheetTab.BUILT_IN) }
    val builtInSearchState = rememberTextFieldState()
    val savedSearchState = rememberTextFieldState()
    val widgetSearchState = rememberTextFieldState()
    val siteUrlState = rememberTextFieldState()
    var siteForm by rememberSaveable { mutableStateOf(CardForm.SHAPE) }
    var siteShape by rememberSaveable { mutableStateOf("flower") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var openGroup by rememberSaveable { mutableStateOf<String?>(null) }

    // Snapshot initial hidden-first ordering once per AddSheet session so bulk-toggling never jumps tiles under the thumb.
    val stableBuiltInOrder = remember {
        CardKind.ALL_BUILT_IN.sortedBy { kind ->
            val absent = kind in layout.hidden || layout.cards.none { it.kind == kind }
            val spec = layout.cards.firstOrNull { it.kind == kind }
            val shown = !absent && (spec == null || state.shown(spec))
            when {
                absent -> 0
                !shown -> 1
                else -> 2
            }
        }
    }

    val choices by produceState<List<WidgetChoice>?>(null, selectedTab == AddSheetTab.WIDGETS) {
        if (selectedTab != AddSheetTab.WIDGETS && value == null) return@produceState
        if (value != null) return@produceState
        value = try {
            widgetChoices()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun tileFor(kind: CardKind): PartTile {
        val status = state.partStatusFor(kind)
        val spec = layout.cards.firstOrNull { it.kind == kind }
        if (kind in layout.hidden || spec == null) {
            val note = if (kind.optIn && kind !in layout.hidden) optInNote(kind) else "Hidden from page"
            return PartTile(kind, showing = false, note = note, action = "Tap to add") {
                state.setBuiltInVisible(kind, visible = true)
                if (status.access != null) close()
                status.fix?.invoke()
            }
        }
        if (state.shown(spec)) {
            return PartTile(kind, showing = true, note = "On your page", action = "Tap to hide") {
                state.setBuiltInVisible(kind, visible = false)
            }
        }
        return PartTile(
            kind,
            showing = false,
            note = status.note,
            action = status.action,
            onTap = status.fix?.let { fix ->
                {
                    if (status.access != null) close()
                    fix()
                }
            }
        )
    }

    fun submitSite(input: String, form: CardForm, shape: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty() || busy) return
        busy = true
        error = null
        scope.launch {
            val result = onAddSite(trimmed, form, shape, null)
            busy = false
            result.onSuccess {
                state.haptic(EditHaptic.TICK)
                state.announce("Website added")
                close()
            }.onFailure {
                state.haptic(EditHaptic.REJECT)
                val why = it.message ?: "That website couldn't be added. Check the address and try again."
                error = why
                state.announce(why)
            }
        }
    }

    Column(
        Modifier
            .fillMaxWidth()
            .heightIn(max = 620.dp)
            .padding(horizontal = 16.dp)
    ) {
        Text(
            "Add to Discover",
            style = MaterialTheme.typography.headlineSmall,
            color = scheme.onSurface,
            modifier = Modifier.padding(top = 2.dp, bottom = 12.dp).semantics { heading() }
        )
        AddSheetTabBar(
            selected = selectedTab,
            onSelect = { tab ->
                selectedTab = tab
                error = null
            },
            modifier = Modifier.padding(bottom = 14.dp)
        )

        when (selectedTab) {
            AddSheetTab.BUILT_IN -> {
                val words by remember(builtInSearchState) { derivedStateOf { builtInSearchState.text.toString().trim() } }
                val tiles = stableBuiltInOrder
                    .filter { words.isEmpty() || it.label.contains(words, ignoreCase = true) }
                    .map(::tileFor)
                val rows = tiles.chunked(2)
                val showSavedSearch = words.isEmpty() ||
                    "saved search".contains(words, ignoreCase = true) ||
                    "files".contains(words, ignoreCase = true)

                SearchField(
                    state = builtInSearchState,
                    placeholder = "Filter Discover cards",
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search,
                    onChanged = {},
                    onClear = { builtInSearchState.clearText() },
                    onGo = { focusManager.clearFocus() },
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    if (rows.isEmpty() && !showSavedSearch) {
                        item(key = "empty_builtin") {
                            Text(
                                "No Discover cards match.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 14.dp)
                            )
                        }
                    } else if (rows.isNotEmpty()) {
                        itemsIndexed(
                            rows,
                            key = { _, pair -> pair.joinToString(",") { it.kind.key } },
                            contentType = { _, _ -> "builtin_row" }
                        ) { _, pair ->
                            Row(
                                modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Max),
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                for (tile in pair) {
                                    OwnTile(tile, modifier = Modifier.weight(1f).fillMaxHeight())
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                    if (showSavedSearch) {
                        item(key = "add_saved_search", contentType = "add_saved_search") {
                            val savedQuery by remember(savedSearchState) {
                                derivedStateOf {
                                    savedSearchState.text.toString().trim().take(MAX_SAVED_QUERY)
                                }
                            }
                            val alreadySaved = remember(layout, savedQuery) {
                                savedQuery.isNotEmpty() && layout.hasSavedSearch(savedQuery)
                            }
                            fun submitSavedSearch() {
                                if (savedQuery.isEmpty() || alreadySaved) return
                                markSavedSearchSeen(context, savedQuery)
                                state.addCustomCard(
                                    CardSpec(
                                        id = "search-" + java.util.UUID.randomUUID(),
                                        kind = CardKind.SEARCH,
                                        query = savedQuery
                                    )
                                )
                                savedSearchState.clearText()
                                state.haptic(EditHaptic.TICK)
                                state.announce("Saved search added")
                                close()
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(top = 6.dp)
                                    .clip(RoundedCornerShape(22.dp))
                                    .background(scheme.surfaceContainerHigh)
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    RoundIcon(Symbols.Outlined.SavedSearch, scheme.primaryContainer, scheme.onPrimaryContainer)
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            "Saved search",
                                            style = MaterialTheme.typography.titleSmall,
                                            fontWeight = FontWeight.SemiBold,
                                            color = scheme.onSurface
                                        )
                                        Text(
                                            "Keep a file search on Discover and badge new matches",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = scheme.onSurfaceVariant
                                        )
                                    }
                                }
                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    SearchField(
                                        state = savedSearchState,
                                        placeholder = "e.g. pdf invoice or tax",
                                        keyboardType = KeyboardType.Text,
                                        imeAction = ImeAction.Done,
                                        onChanged = {},
                                        onClear = { savedSearchState.clearText() },
                                        onGo = { submitSavedSearch() },
                                        modifier = Modifier.weight(1f)
                                    )
                                    Button(
                                        onClick = { submitSavedSearch() },
                                        enabled = savedQuery.isNotEmpty() && !alreadySaved,
                                        modifier = Modifier.heightIn(min = 48.dp)
                                    ) {
                                        Text("Add")
                                    }
                                }
                                if (alreadySaved) {
                                    Text(
                                        "That saved search is already on your page.",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = scheme.onSurfaceVariant,
                                        modifier = Modifier.padding(start = 4.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            AddSheetTab.WIDGETS -> {
                val words by remember(widgetSearchState) { derivedStateOf { widgetSearchState.text.toString().trim() } }
                // Reset manual expand override whenever the search filter changes so filtered auto-expand always works.
                LaunchedEffect(words) {
                    openGroup = null
                }
                val siteHint by remember(widgetSearchState) { derivedStateOf { words.takeIf(::looksLikeSite) } }
                val groups by remember(choices, widgetSearchState) {
                    derivedStateOf {
                        val query = words
                        choices.orEmpty()
                            .filter { query.isEmpty() || it.appLabel.contains(query, ignoreCase = true) || it.widgetLabel.contains(query, ignoreCase = true) }
                            .groupBy { it.packageName }
                            .values
                            .toList()
                    }
                }

                SearchField(
                    state = widgetSearchState,
                    placeholder = "Search apps or widgets",
                    keyboardType = KeyboardType.Text,
                    imeAction = ImeAction.Search,
                    onChanged = {},
                    onClear = { widgetSearchState.clearText() },
                    onGo = {
                        val hint = siteHint
                        if (hint != null) {
                            siteUrlState.setTextAndPlaceCursorAtEnd(hint)
                            selectedTab = AddSheetTab.WEBSITE
                        } else {
                            focusManager.clearFocus()
                        }
                    },
                    modifier = Modifier.padding(bottom = 12.dp)
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
                    contentPadding = PaddingValues(bottom = 24.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    val hint = siteHint
                    if (hint != null) {
                        item(key = "site_shortcut", contentType = "site_shortcut") {
                            AddRow(
                                leading = { RoundIcon(Symbols.Outlined.Language, scheme.tertiaryContainer, scheme.onTertiaryContainer) },
                                title = hint,
                                detail = "Customize and add in the Website tab",
                                detailColor = scheme.onSurfaceVariant,
                                busy = false,
                                modifier = Modifier.padding(bottom = 10.dp),
                                onClick = {
                                    siteUrlState.setTextAndPlaceCursorAtEnd(hint)
                                    selectedTab = AddSheetTab.WEBSITE
                                }
                            )
                        }
                    }
                    val list = choices
                    if (list == null) {
                        item(key = "loading_widgets") {
                            Row(Modifier.padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
                                ExpressiveLoadingIndicator(Modifier.size(22.dp).testTag(LOADING_INDICATOR_TAG), strokeWidth = 2.dp, wavelength = 10.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("Finding widgets…", style = MaterialTheme.typography.bodyMedium, color = scheme.onSurfaceVariant)
                            }
                        }
                    } else if (groups.isEmpty()) {
                        item(key = "empty_widgets") {
                            Text(
                                if (list.isEmpty()) "No apps on this phone have a widget." else "No widgets match.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = scheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 14.dp)
                            )
                        }
                    } else {
                        itemsIndexed(
                            groups,
                            key = { _, widgets -> widgets.first().packageName },
                            contentType = { _, _ -> "widget_app_group" }
                        ) { i, widgets ->
                            val app = widgets.first()
                            val autoExpand = words.isNotEmpty() && groups.size <= 3
                            val expanded = openGroup == app.packageName || (openGroup == null && autoExpand)
                            AppGroup(
                                app = app,
                                widgets = widgets,
                                expanded = expanded,
                                first = i == 0,
                                last = i == groups.lastIndex,
                                animate = state.animate,
                                onToggle = { openGroup = if (expanded) "" else app.packageName },
                                onAdd = { choice ->
                                    onAddWidget(choice, null, false)
                                    close()
                                }
                            )
                        }
                    }
                }
            }

            AddSheetTab.WEBSITE -> {
                WebsiteTabContent(
                    urlState = siteUrlState,
                    form = siteForm,
                    shape = siteShape,
                    busy = busy,
                    error = error,
                    onUrlChanged = { error = null },
                    onFormChange = { siteForm = it },
                    onShapeChange = { siteShape = it },
                    onAdd = { submitSite(siteUrlState.text.toString(), siteForm, siteShape) },
                    modifier = Modifier.fillMaxWidth().weight(1f, fill = false)
                )
            }
        }
    }
}

/** Segmented `Built-in | Widgets | Website` selector bar with full 48 dp touch height. */
@Composable
private fun AddSheetTabBar(
    selected: AddSheetTab,
    onSelect: (AddSheetTab) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(scheme.surfaceContainerHighest)
            .padding(4.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (tab in AddSheetTab.entries) {
            val active = tab == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp)
                    .bouncyClickable(shape = CircleShape, role = Role.Tab) { onSelect(tab) }
                    .semantics { this.selected = active },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 40.dp)
                        .clip(CircleShape)
                        .background(if (active) scheme.secondaryContainer else Color.Transparent),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        tab.label,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) scheme.onSecondaryContainer else scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

/** Dedicated Website tab: URL input, Shape vs Card selector, 48 dp shape swatches, live preview, and sticky Add CTA. */
@Composable
private fun WebsiteTabContent(
    urlState: TextFieldState,
    form: CardForm,
    shape: String,
    busy: Boolean,
    error: String?,
    onUrlChanged: () -> Unit,
    onFormChange: (CardForm) -> Unit,
    onShapeChange: (String) -> Unit,
    onAdd: () -> Unit,
    modifier: Modifier = Modifier,
    buttonLabel: String = "Add website card",
    busyLabel: String = "Adding website…"
) {
    val scheme = MaterialTheme.colorScheme
    val raw by remember(urlState) { derivedStateOf { urlState.text.toString().trim() } }
    val parsed = remember(raw) { if (raw.isEmpty()) null else normalizeSiteAddress(raw) }
    val validAddress = (parsed as? SiteAddressResult.Ok)?.address
    val validationHint = when {
        error != null -> error
        raw.isEmpty() -> "Enter any public https website to pin it as a card."
        parsed is SiteAddressResult.Refused -> when (parsed.reason) {
            SiteRefusal.NOT_SECURE -> "Only secure (https) sites can be added."
            SiteRefusal.NOT_PUBLIC -> "Only public websites can be added."
            SiteRefusal.NOT_AN_ADDRESS -> "Type a website address, like weekend.recipes."
        }
        else -> "The card shows the site's title and cover once added."
    }
    val previewData = remember(validAddress) { buildWebsitePreviewData(validAddress?.host, validAddress?.url) }

    Column(modifier = modifier) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false),
            contentPadding = PaddingValues(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item(key = "site_field") {
                Column {
                    SearchField(
                        state = urlState,
                        placeholder = "weekend.recipes or https://example.com",
                        leadingIcon = Symbols.Outlined.Language,
                        keyboardType = KeyboardType.Uri,
                        imeAction = ImeAction.Go,
                        onChanged = onUrlChanged,
                        onClear = {
                            urlState.clearText()
                            onUrlChanged()
                        },
                        onGo = { if (validAddress != null && !busy) onAdd() }
                    )
                    Text(
                        validationHint,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (error != null || (raw.isNotEmpty() && parsed is SiteAddressResult.Refused)) scheme.error else scheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 8.dp, top = 6.dp)
                    )
                }
            }

            item(key = "site_preview") {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(scheme.surfaceContainerHigh)
                        .padding(14.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            "Preview",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = scheme.onSurfaceVariant
                        )
                        FormModeToggle(
                            selected = form,
                            onSelect = onFormChange
                        )
                    }
                    if (form == CardForm.SHAPE) {
                        ShapedCard(
                            content = ShapedContent.Site(previewData),
                            shape = shape,
                            modifier = Modifier.size(164.dp)
                        )
                    } else {
                        SiteCardBox(
                            data = previewData,
                            modifier = Modifier.fillMaxWidth().height(136.dp)
                        )
                    }
                    if (form == CardForm.SHAPE) {
                        val shapeListState = rememberLazyListState()
                        LaunchedEffect(Unit) {
                            val idx = CARD_SHAPES.indexOf(shape)
                            if (idx > 3) shapeListState.scrollToItem((idx - 2).coerceAtLeast(0))
                        }
                        LazyRow(
                            state = shapeListState,
                            modifier = Modifier.fillMaxWidth().selectableGroup(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            items(CARD_SHAPES, key = { it }, contentType = { "shape_swatch" }) { candidate ->
                                val isSelected = candidate == shape
                                Box(
                                    Modifier
                                        .size(48.dp)
                                        .clip(RoundedCornerShape(13.dp))
                                        .bouncyClickable(shape = RoundedCornerShape(13.dp), role = Role.RadioButton) { onShapeChange(candidate) }
                                        .semantics {
                                            this.selected = isSelected
                                            contentDescription = "${shapeName(candidate)} shape"
                                        }
                                ) {
                                    ShapeSwatch(candidate, isSelected, Modifier.fillMaxSize())
                                }
                            }
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = scheme.outlineVariant.copy(alpha = 0.35f))
        Box(modifier = Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 18.dp)) {
            Button(
                onClick = onAdd,
                enabled = validAddress != null && !busy,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
            ) {
                if (busy) {
                    ExpressiveLoadingIndicator(Modifier.size(20.dp), color = scheme.onPrimary, strokeWidth = 2.dp, wavelength = 10.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(busyLabel)
                } else {
                    Text(buttonLabel)
                }
            }
        }
    }
}

/** Accessible 48 dp Shape vs Card segmented toggle inside the Website preview card. */
@Composable
private fun FormModeToggle(
    selected: CardForm,
    onSelect: (CardForm) -> Unit,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier = modifier
            .clip(CircleShape)
            .background(scheme.surfaceContainerHighest)
            .padding(3.dp)
            .selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        val options = listOf(CardForm.SHAPE to "Shape", CardForm.CARD to "Card")
        for ((form, label) in options) {
            val active = selected == form
            Box(
                modifier = Modifier
                    .heightIn(min = 48.dp)
                    .bouncyClickable(shape = CircleShape, role = Role.RadioButton) { onSelect(form) }
                    .semantics(mergeDescendants = true) {
                        this.selected = active
                        contentDescription = "$label style"
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .heightIn(min = 38.dp)
                        .clip(CircleShape)
                        .background(if (active) scheme.primaryContainer else Color.Transparent)
                        .padding(horizontal = 14.dp, vertical = 6.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (active) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                        modifier = Modifier.clearAndSetSemantics {}
                    )
                }
            }
        }
    }
}

/** Builds a local zero-network preview [SiteData] for the Website tab. */
internal fun buildWebsitePreviewData(host: String?, url: String?): SiteData {
    val safeHost = host?.takeIf { it.isNotBlank() } ?: "example.com"
    val display = runCatching { IDN.toUnicode(safeHost, IDN.USE_STD3_ASCII_RULES) }.getOrDefault(safeHost).removePrefix("www.")
    val title = display.substringBefore('.').replaceFirstChar { it.uppercase() }
    return SiteData(
        url = url ?: "https://$safeHost/",
        domain = display,
        title = title.ifBlank { display },
        description = "Pinned website card on Discover",
        image = null,
        accent = domainAccent(safeHost),
        readAt = 0L,
        failed = false
    )
}

private class PartTile(val kind: CardKind, val showing: Boolean, val note: String, val action: String?, val onTap: (() -> Unit)?)

@Composable
private fun OwnTile(tile: PartTile, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val kind = tile.kind
    val tap = tile.onTap
    val highlight = !tile.showing && tap != null
    val back = when {
        highlight -> scheme.primaryContainer
        tile.showing -> scheme.secondaryContainer
        else -> scheme.surfaceVariant
    }
    val ink = when {
        highlight -> scheme.onPrimaryContainer
        tile.showing -> scheme.onSecondaryContainer
        else -> scheme.onSurfaceVariant
    }
    val outline = OWN_TILE_SHAPES[kind.ordinal % OWN_TILE_SHAPES.size]
    Column(
        modifier
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerHigh)
            .then(if (tap != null) Modifier.bouncyClickable(shape = RoundedCornerShape(20.dp), onClickLabel = tile.action, onClick = tap) else Modifier)
            .semantics(mergeDescendants = true) { contentDescription = "${kind.label}, ${tile.note}" }
            .padding(8.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(92.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(scheme.surfaceContainerHighest)
                .drawWithCache {
                    val side = size.minDimension * 0.72f
                    val path = Path()
                    if (side > 0f) CardShapes.outline(outline).addTo(path, side, (size.width - side) / 2f, (size.height - side) / 2f)
                    onDrawBehind { drawPath(path, back) }
                },
            contentAlignment = Alignment.Center
        ) {
            Icon(partIcon(kind), contentDescription = null, tint = ink, modifier = Modifier.size(28.dp))
            if (tile.showing) {
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .size(22.dp)
                        .background(scheme.primary, CircleShape),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Symbols.Filled.Check, contentDescription = null, tint = scheme.onPrimary, modifier = Modifier.size(14.dp))
                }
            }
        }
        Text(
            kind.label,
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp).clearAndSetSemantics {}
        )
        Text(
            tile.note,
            style = MaterialTheme.typography.bodySmall,
            color = scheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp).clearAndSetSemantics {}
        )
        Spacer(Modifier.weight(1f, fill = true))
        val action = tile.action
        if (action != null && tap != null) {
            Text(
                action,
                style = MaterialTheme.typography.labelMedium,
                color = if (tile.showing) scheme.onSurfaceVariant else scheme.primary,
                maxLines = 1,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp).clearAndSetSemantics {}
            )
        }
    }
}

private val OWN_TILE_SHAPES = listOf("cookie9", "clover4", "sunny", "cookie6", "arch", "flower", "pentagon", "cookie12", "gem", "softburst", "clover8", "cookie4")

@Composable
private fun SearchField(
    state: TextFieldState,
    placeholder: String,
    onChanged: () -> Unit,
    onClear: () -> Unit,
    onGo: () -> Unit,
    modifier: Modifier = Modifier,
    leadingIcon: ImageVector = Symbols.Outlined.Search,
    keyboardType: KeyboardType = KeyboardType.Text,
    imeAction: ImeAction = ImeAction.Search
) {
    val scheme = MaterialTheme.colorScheme
    TextField(
        state = state,
        inputTransformation = InputTransformation { onChanged() },
        placeholder = { Text(placeholder, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        leadingIcon = { Icon(leadingIcon, contentDescription = null) },
        trailingIcon = if (state.text.isNotEmpty()) {
            { IconButton(onClick = onClear) { Icon(Symbols.Outlined.Close, contentDescription = "Clear") } }
        } else null,
        lineLimits = TextFieldLineLimits.SingleLine,
        shape = CircleShape,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = scheme.surfaceContainerHighest,
            unfocusedContainerColor = scheme.surfaceContainerHighest,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent
        ),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = imeAction),
        onKeyboardAction = { onGo() },
        modifier = modifier.fillMaxWidth()
    )
}

@Composable
private fun RoundIcon(icon: ImageVector, back: Color, ink: Color) {
    Box(Modifier.size(40.dp).background(back, CircleShape), contentAlignment = Alignment.Center) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(20.dp))
    }
}

@Composable
private fun AddRow(
    leading: @Composable () -> Unit,
    title: String,
    detail: String?,
    detailColor: Color,
    busy: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Row(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(scheme.surfaceContainerHigh)
            .bouncyClickable(shape = RoundedCornerShape(24.dp), onClickLabel = "Add") { if (!busy) onClick() }
            .heightIn(min = 64.dp)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = MaterialTheme.typography.bodySmall, color = detailColor, maxLines = 4, overflow = TextOverflow.Ellipsis)
        }
        if (busy) {
            ExpressiveLoadingIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, wavelength = 10.dp)
        } else {
            Icon(EditIcons.Add, contentDescription = null, tint = scheme.primary)
        }
    }
}

@Composable
private fun AppGroup(
    app: WidgetChoice,
    widgets: List<WidgetChoice>,
    expanded: Boolean,
    first: Boolean,
    last: Boolean,
    animate: Boolean = true,
    currentProvider: String? = null,
    actionLabel: String = "Add",
    onToggle: () -> Unit,
    onAdd: (WidgetChoice) -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val big = 24.dp
    val small = 6.dp
    val shape = RoundedCornerShape(
        topStart = if (first) big else small, topEnd = if (first) big else small,
        bottomStart = if (last) big else small, bottomEnd = if (last) big else small
    )
    val turnState = animateFloatAsState(
        targetValue = if (expanded) 180f else 0f,
        animationSpec = if (animate) spring() else tween(0),
        label = "chevron"
    )
    Column(
        Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(scheme.surfaceContainerHigh)
            .then(if (animate) Modifier.animateContentSize() else Modifier)
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .bouncyClickable(onClickLabel = if (expanded) "Hide widgets" else "Show widgets", onClick = onToggle)
                .heightIn(min = 64.dp)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            AppIcon(app)
            Column(Modifier.weight(1f)) {
                Text(app.appLabel, style = MaterialTheme.typography.titleSmall, color = scheme.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (widgets.size == 1) widgets.first().widgetLabel.ifBlank { "1 widget" } else "${widgets.size} widgets",
                    style = MaterialTheme.typography.bodySmall,
                    color = scheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(Symbols.Filled.ExpandMore, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.graphicsLayer { rotationZ = turnState.value })
        }
        if (expanded) {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, bottom = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(widgets, key = { it.provider.flattenToString() }, contentType = { "widget_tile" }) { choice ->
                    WidgetTile(
                        choice = choice,
                        info = choice.providerInfo,
                        animate = animate,
                        isCurrent = currentProvider != null && choice.provider.flattenToString() == currentProvider,
                        actionLabel = actionLabel,
                        onClick = { onAdd(choice) }
                    )
                }
            }
        }
    }
}

/** One widget to add or replace: live theme-refreshing preview cache, smooth preview fade, size badge, current outline, and single TalkBack label. */
@Composable
private fun WidgetTile(
    choice: WidgetChoice,
    info: AppWidgetProviderInfo?,
    animate: Boolean = true,
    isCurrent: Boolean = false,
    actionLabel: String = "Add",
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val context = LocalContext.current
    val nightMode = LocalConfiguration.current.uiMode and Configuration.UI_MODE_NIGHT_MASK
    val cached = remember(info?.provider, nightMode) {
        info?.let { previewCache.get(PreviewCacheKey(it.provider, nightMode)) }
    }
    val preview by produceState<ImageBitmap?>(cached, info, nightMode) {
        if (info == null) {
            value = null
            return@produceState
        }
        val hit = previewCache.get(PreviewCacheKey(info.provider, nightMode))
        value = hit ?: previewBitmap(context, info)
    }
    val previewAlphaState = animateFloatAsState(
        targetValue = if (preview != null) 1f else 0f,
        animationSpec = if (animate && cached == null) tween(160) else tween(0),
        label = "widget preview fade"
    )
    val showFallback by remember(previewAlphaState) { derivedStateOf { previewAlphaState.value < 1f } }
    val sizeBadge = remember(info) { widgetFootprintLabel(context, info) }
    val previewShape = RoundedCornerShape(16.dp)
    Column(
        Modifier
            .width(156.dp)
            .clip(RoundedCornerShape(20.dp))
            .bouncyClickable(
                shape = RoundedCornerShape(20.dp),
                onClickLabel = when {
                    isCurrent && info?.configure != null -> "Reconfigure"
                    isCurrent -> null
                    else -> actionLabel
                },
                onClick = onClick
            )
            .semantics(mergeDescendants = true) {
                if (isCurrent) selected = true
                contentDescription = listOfNotNull(
                    choice.appLabel.takeIf { it.isNotBlank() },
                    choice.widgetLabel.takeIf { it.isNotBlank() && it != choice.appLabel },
                    if (isCurrent) "current" else null,
                    sizeBadge
                ).joinToString(", ")
            }
            .padding(6.dp)
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .height(112.dp)
                .clip(previewShape)
                .background(scheme.surfaceContainerHighest)
                .then(
                    if (isCurrent) {
                        Modifier
                            .background(scheme.primaryContainer.copy(alpha = 0.22f), previewShape)
                            .border(2.dp, scheme.primary, previewShape)
                    } else {
                        Modifier
                    }
                ),
            contentAlignment = Alignment.Center
        ) {
            val fallbackIcon = choice.icon
            if (fallbackIcon != null && showFallback) {
                Image(
                    fallbackIcon,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .size(44.dp)
                        .graphicsLayer { alpha = 1f - previewAlphaState.value }
                )
            }
            val loadedPreview = preview
            if (loadedPreview != null) {
                Image(
                    loadedPreview,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(8.dp)
                        .graphicsLayer { alpha = previewAlphaState.value }
                )
            }
            if (isCurrent) {
                Text(
                    text = "Current",
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = scheme.onPrimaryContainer,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(scheme.primaryContainer.copy(alpha = 0.94f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                        .clearAndSetSemantics {}
                )
            }
            if (sizeBadge != null) {
                Text(
                    text = sizeBadge,
                    style = MaterialTheme.typography.labelSmall,
                    color = scheme.onSurfaceVariant,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .clip(CircleShape)
                        .background(scheme.surfaceContainer.copy(alpha = 0.88f))
                        .padding(horizontal = 7.dp, vertical = 2.dp)
                        .clearAndSetSemantics {}
                )
            }
        }
        Text(
            choice.widgetLabel.ifBlank { choice.appLabel },
            style = MaterialTheme.typography.labelLarge,
            color = scheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 4.dp, end = 4.dp, top = 8.dp).clearAndSetSemantics {}
        )
    }
}

private fun widgetFootprintLabel(context: Context, info: AppWidgetProviderInfo?): String? {
    if (info == null) return null
    val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
    val minWidthDp = info.minWidth / density
    val cols = info.targetCellWidth.takeIf { it > 0 } ?: ceil((minWidthDp + 16f) / 90f).toInt().coerceAtLeast(2)
    return if (cols <= 2) "Half" else "Full"
}

/** Renders [info]'s widget preview into a theme-keyed bounded LRU-cached [ImageBitmap]. */
internal suspend fun previewBitmap(context: Context, info: AppWidgetProviderInfo): ImageBitmap? {
    val key = PreviewCacheKey(info.provider, currentNightMode(context))
    previewCache.get(key)?.let { return it }

    val renderedLayout = if (info.previewLayout != 0) {
        renderPreviewLayoutBitmap(context, info)
    } else {
        null
    }
    if (renderedLayout != null) {
        previewCache.put(key, renderedLayout)
        return renderedLayout
    }

    val fallback = withContext(Dispatchers.IO) {
        runCatching {
            val drawable = info.loadPreviewImage(context, 0) ?: info.loadIcon(context, 0) ?: return@runCatching null
            val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 240
            val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 240
            val k = minOf(1f, 480f / maxOf(w, h))
            drawable.toBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1)).asImageBitmap()
        }.getOrNull()
    }
    if (fallback != null) {
        previewCache.put(key, fallback)
    }
    return fallback
}

/**
 * Safely inflates and renders API 31+ [AppWidgetProviderInfo.previewLayout] on the main thread, serialized one widget
 * per frame via [previewRenderMutex] + [withFrameNanos] without swallowing coroutine cancellation.
 */
private suspend fun renderPreviewLayoutBitmap(context: Context, info: AppWidgetProviderInfo): ImageBitmap? {
    val layoutRes = info.previewLayout
    val pkg = info.provider.packageName
    if (layoutRes == 0 || pkg.isBlank()) return null
    return previewRenderMutex.withLock {
        val result = withContext(Dispatchers.Main.immediate) {
            runCatching {
                App.markExternalAppResourcesLoaded()
                val density = context.resources.displayMetrics.density.coerceAtLeast(1f)
                val widthPx = (156f * density).roundToInt().coerceIn(140, 360)
                val heightPx = (112f * density).roundToInt().coerceIn(100, 260)
                val host = FrameLayout(context)
                val remoteViews = RemoteViews(pkg, layoutRes)
                val inflated = remoteViews.apply(context, host)
                inflated.measure(
                    View.MeasureSpec.makeMeasureSpec(widthPx, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(heightPx, View.MeasureSpec.EXACTLY)
                )
                inflated.layout(0, 0, widthPx, heightPx)
                val bitmap = createBitmap(widthPx, heightPx, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(bitmap)
                inflated.draw(canvas)
                if (hasVisiblePixels(bitmap)) {
                    bitmap.asImageBitmap()
                } else {
                    bitmap.recycle()
                    null
                }
            }.getOrNull()
        }
        // Yield one frame when a Compose MonotonicFrameClock is active so 120 Hz pacing stays smooth.
        if (coroutineContext[MonotonicFrameClock] != null) {
            withFrameNanos { }
        }
        result
    }
}

private fun hasVisiblePixels(bitmap: Bitmap): Boolean {
    val w = bitmap.width
    val h = bitmap.height
    if (w <= 0 || h <= 0) return false
    val stepX = (w / 12).coerceAtLeast(1)
    val stepY = (h / 12).coerceAtLeast(1)
    var y = 0
    while (y < h) {
        var x = 0
        while (x < w) {
            if ((bitmap[x, y] ushr 24) > 8) return true
            x += stepX
        }
        y += stepY
    }
    return false
}

internal fun looksLikeSite(text: String): Boolean {
    if (text.isEmpty() || text.any { it.isWhitespace() }) return false
    if (text.startsWith("http://", ignoreCase = true) || text.startsWith("https://", ignoreCase = true)) return true
    val hostEnd = text.indexOfFirst { it == '/' || it == '?' || it == '#' }.let { if (it < 0) text.length else it }
    val host = text.substring(0, hostEnd).substringBefore(':').trimEnd('.')
    val dot = host.lastIndexOf('.')
    return dot > 0 && host.length - dot - 1 >= 2 && host.substring(dot + 1).all { it.isLetter() }
}

internal fun partIcon(kind: CardKind): ImageVector = when (kind) {
    CardKind.UP_NEXT -> Symbols.Filled.Event
    CardKind.REST_OF_DAY -> Symbols.Outlined.Schedule
    CardKind.WEATHER -> Symbols.Filled.WbSunny
    CardKind.WEATHER_DIAL -> Symbols.Outlined.Thermostat
    CardKind.DAY_ARC_DIAL -> Symbols.Outlined.Schedule
    CardKind.FOCUS_DIAL -> Symbols.Outlined.Timer
    CardKind.TILES -> Symbols.Outlined.Timer
    CardKind.NOW_PLAYING -> Symbols.Outlined.MusicNote
    CardKind.CATCH_UP -> Symbols.Filled.Forum
    CardKind.CONTROLS -> Symbols.Outlined.Tune
    CardKind.PHONE -> Symbols.Outlined.PhoneAndroid
    CardKind.LEFT_OFF -> Symbols.Filled.History
    CardKind.WORD -> Symbols.AutoMirrored.Filled.MenuBook
    CardKind.YEAR -> Symbols.Filled.Event
    CardKind.TOMORROW -> Symbols.Outlined.CalendarMonth
    CardKind.APP -> Symbols.Outlined.Widgets
    CardKind.SITE -> Symbols.Outlined.Language
    CardKind.SEARCH -> Symbols.Outlined.SavedSearch
}

@Composable
private fun AppIcon(choice: WidgetChoice) {
    val scheme = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(scheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center
    ) {
        val icon = choice.icon
        if (icon != null) {
            Image(icon, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.size(36.dp))
        } else {
            Text(choice.appLabel.take(1).uppercase(), style = MaterialTheme.typography.titleMedium, color = scheme.onSurfaceVariant)
        }
    }
}

/**
 * Every edit of the selected card as a plain button. Repeatable move/resize actions keep the sheet open so TalkBack,
 * Switch Access, keyboard, and touch users can make multiple adjustments cleanly; retains the last non-null [CardSpec]
 * while sliding out after Hide/Remove so the sheet height never snaps before exit finishes.
 */
@Composable
private fun ActionsSheet(state: DiscoverEditState, layout: DiscoverLayout, close: () -> Unit) {
    val liveSpec = layout.cards.firstOrNull { it.id == state.selectedId }
    var lastSpec by remember { mutableStateOf(liveSpec) }
    if (liveSpec != null) lastSpec = liveSpec
    val spec = liveSpec ?: lastSpec
    SheetHeading(
        spec?.let(state.editTitle) ?: "Card actions",
        "Move, resize, restyle, or hide this card."
    )
    if (spec == null) return
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        for (action in state.actions(spec)) {
            val isHero = action.label == "Replace widget"
            ActionRow(
                label = action.label,
                icon = action.icon,
                enabled = action.enabled && liveSpec != null,
                accent = isHero
            ) {
                action.run()
                if (action.closesSheet && state.sheet == EditSheet.ACTIONS) close()
            }
        }
    }
}

@Composable
private fun ActionRow(label: String, icon: ImageVector, enabled: Boolean, accent: Boolean = false, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(if (accent && enabled) scheme.primaryContainer.copy(alpha = 0.6f) else Color.Transparent)
            .then(
                if (enabled) Modifier.bouncyClickable(shape = RoundedCornerShape(16.dp), onClick = onClick)
                else Modifier.semantics(mergeDescendants = true) { role = Role.Button; disabled() }
            )
            .alpha(if (enabled) 1f else 0.4f)
            .heightIn(min = 52.dp)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = if (accent && enabled) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Text(
            label,
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = if (accent && enabled) FontWeight.SemiBold else FontWeight.Normal,
            color = if (accent && enabled) scheme.onPrimaryContainer else scheme.onSurface
        )
    }
}
