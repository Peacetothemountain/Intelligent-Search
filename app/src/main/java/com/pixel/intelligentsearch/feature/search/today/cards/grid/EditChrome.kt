package com.pixel.intelligentsearch.feature.search.today.cards.grid

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.today.cards.CARD_SHAPES
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayoutPreset
import com.pixel.intelligentsearch.feature.search.today.cards.WidgetChoice
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapeSwatch
import com.pixel.intelligentsearch.feature.settings.TextButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlin.math.roundToInt
import kotlinx.coroutines.delay

/*
 * What edit mode draws over Discover: the top bar (Add, Reset, Done + 1-tap Bento/Classic/Compact presets), the
 * selected card's labeled toolbar (Half/Full width, Card/Shape toggle, Shapes strip, Private, Hide/Remove), the
 * shape picker strip, short Undo toasts, and the Add/Actions sheets.
 *
 * NG Designs
 */

/** The top bar's slide: quick, with a touch of overshoot. */
private val BarEasing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.1f)

/** How long what TalkBack was told stays on the page for it to pick up. */
private const val SAID_MS = 3_000L

/** How long the hint under the top bar stays. */
private const val HINT_MS = 4_500L

/**
 * Edit mode's layer over Discover, filling the page above its scrolling column: the top bar with presets and reset
 * that slides down while editing, the selected card's labeled toolbar and shapes, short messages, and the Add card and
 * actions sheets.
 */
@Composable
internal fun DiscoverEditChrome(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    onLayoutChange: (DiscoverLayout) -> Unit,
    widgetChoices: suspend () -> List<WidgetChoice>,
    onAddWidget: (WidgetChoice) -> Unit,
    onAddSite: suspend (input: String, form: CardForm, shape: String) -> Result<Unit>,
    onRemoveCustom: (CardSpec) -> Unit,
    modifier: Modifier = Modifier
) {
    state.onLayoutChange = onLayoutChange
    state.onRemoveCustom = onRemoveCustom
    val accessibility = LocalAccessibilityManager.current
    state.timeout = { ms, action ->
        accessibility?.calculateRecommendedTimeoutMillis(ms, containsIcons = false, containsText = true, containsControls = action) ?: ms
    }
    BackHandler(enabled = state.editing && state.sheet == null) {
        state.haptic(EditHaptic.TICK)
        when {
            state.strip != null -> state.strip = null
            state.selectedId != null -> state.select(null)
            else -> state.exit()
        }
    }
    DisposableEffect(state) { onDispose { state.flushRemoval() } }
    Box(modifier.fillMaxSize().onGloballyPositioned { state.chromeCoords = it }) {
        CardTools(state, layout)
        EditTopBar(state, layout, Modifier.align(Alignment.TopCenter))
        EditToast(state, Modifier.align(Alignment.BottomCenter))
        Announcer(state)
    }
    EditSheets(state, layout, widgetChoices, onAddWidget, onAddSite)
}

/**
 * The top bar while editing, sliding down over the page: Add, Reset Layout, and Done along the top row, plus 1-tap
 * Bento / Classic / Compact layout presets beneath.
 */
@Composable
private fun EditTopBar(state: DiscoverEditState, layout: DiscoverLayout, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val editing = state.editing
    val shown = remember { Animatable(if (editing) 1f else 0f) }
    LaunchedEffect(editing) {
        val target = if (editing) 1f else 0f
        if (state.animate) shown.animateTo(target, tween(320, easing = BarEasing)) else shown.snapTo(target)
    }
    var hint by remember { mutableStateOf(false) }
    LaunchedEffect(editing) {
        hint = editing
        if (editing) {
            delay(HINT_MS)
            hint = false
        }
    }
    val out by remember { derivedStateOf { shown.value <= 0f } }
    if (out && !editing) return
    val activePreset = remember(layout) { DiscoverLayout.matchingPreset(layout) }
    val page = scheme.surface
    Box(
        modifier
            .fillMaxWidth()
            .graphicsLayer { translationY = -(1f - shown.value) * size.height }
            .background(Brush.verticalGradient(0f to page.copy(alpha = 0.97f), 0.80f to page.copy(alpha = 0.97f), 1f to page.copy(alpha = 0f)))
            .onGloballyPositioned { state.topBarBottom = it.boundsInRoot().bottom }
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
            .statusBarsPadding()
            .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 22.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TopBarPill(
                    icon = EditIcons.Add,
                    label = "Add",
                    description = "Add a card",
                    container = scheme.secondaryContainer,
                    content = scheme.onSecondaryContainer,
                    onClick = { state.open(EditSheet.ADD) }
                )
                Spacer(Modifier.weight(1f))
                TopBarPill(
                    icon = Symbols.Filled.Refresh,
                    label = "Reset",
                    description = "Reset layout",
                    container = scheme.surfaceContainerHighest,
                    content = scheme.onSurface,
                    onClick = { state.resetLayout() }
                )
                TopBarPill(
                    icon = EditIcons.Check,
                    label = "Done",
                    description = "Done",
                    container = scheme.primary,
                    content = scheme.onPrimary,
                    onClick = { state.exit() }
                )
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .selectableGroup(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                for (preset in DiscoverLayoutPreset.entries) {
                    val isSelected = activePreset == preset
                    Row(
                        modifier = Modifier
                            .heightIn(min = 36.dp)
                            .clip(CircleShape)
                            .background(if (isSelected) scheme.primaryContainer else scheme.surfaceContainerHigh)
                            .bouncyClickable(shape = CircleShape, role = Role.RadioButton) { state.applyPreset(preset) }
                            .semantics {
                                this.selected = isSelected
                                contentDescription = "${preset.label} layout preset, ${preset.description}"
                            }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp)
                    ) {
                        if (isSelected) {
                            Icon(EditIcons.Check, contentDescription = null, tint = scheme.onPrimaryContainer, modifier = Modifier.size(15.dp))
                        }
                        Text(
                            preset.label,
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium,
                            color = if (isSelected) scheme.onPrimaryContainer else scheme.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
                androidx.compose.animation.AnimatedVisibility(hint && state.selectedId == null, enter = fadeIn(tween(250)), exit = fadeOut(tween(500))) {
                    Text(
                        "Drag any card · Pinch to resize",
                        style = MaterialTheme.typography.labelMedium,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.padding(start = 6.dp).clearAndSetSemantics { }
                    )
                }
            }
        }
    }
}

/** Compact labeled pill button in [EditTopBar]. */
@Composable
private fun TopBarPill(
    icon: ImageVector,
    label: String,
    description: String,
    container: Color,
    content: Color,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .heightIn(min = 42.dp)
            .clip(CircleShape)
            .background(container)
            .bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(icon, contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Medium, color = content, maxLines = 1)
    }
}

/**
 * Over the selected card: its labeled toolbar (Half/Full, Card/Shape, Shapes, Private, Hide/Remove), and above it the
 * shapes strip when offered.
 */
@Composable
private fun CardTools(state: DiscoverEditState, layout: DiscoverLayout) {
    val id = state.selectedId?.takeIf { state.editing }
    val spec = id?.let { layout.cards.firstOrNull { it.id == id } }
    val active = state.active
    val stripOn = spec != null && state.strip == spec.id && spec.kind.shaped
    val toolsOn = spec != null && active == null
    if (spec == null) return
    Layout(
        content = {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AnimatedVisibility(
                    stripOn,
                    enter = fadeIn(tween(160)) + scaleIn(spring(dampingRatio = 0.7f, stiffness = 700f), initialScale = 0.85f),
                    exit = fadeOut(tween(120)) + scaleOut(tween(120), targetScale = 0.9f)
                ) { ShapeStrip(state, spec) }
                AnimatedVisibility(
                    toolsOn,
                    enter = fadeIn(tween(160)) + scaleIn(spring(dampingRatio = 0.7f, stiffness = 700f), initialScale = 0.85f),
                    exit = fadeOut(tween(100))
                ) { Toolbar(state, spec) }
            }
        }
    ) { measurables, constraints ->
        val margin = 12.dp.roundToPx()
        val placeable = measurables.first().measure(Constraints(maxWidth = (constraints.maxWidth - 2 * margin).coerceAtLeast(0)))
        layout(constraints.maxWidth, constraints.maxHeight) {
            state.scroll?.value
            val card = toolsTarget(state, spec.id) ?: return@layout
            val x = (card.center.x - placeable.width / 2f).roundToInt().coerceIn(margin, (constraints.maxWidth - margin - placeable.width).coerceAtLeast(margin))
            val above = card.top - margin - placeable.height
            val top = state.topBarBottom - (state.chromeCoords?.takeIf { it.isAttached }?.let { it.boundsInRoot().top } ?: 0f)
            val y = when {
                above >= top -> above
                card.bottom + margin + placeable.height <= constraints.maxHeight - 120.dp.toPx() -> card.bottom + margin
                else -> top + margin
            }
            placeable.place(IntOffset(x, y.roundToInt()), zIndex = 3f)
        }
    }
}

/** Where card [id] is drawn, in the chrome's coordinates: following the fingers while it is moved or pinched. */
private fun toolsTarget(state: DiscoverEditState, id: String): Rect? {
    val grid = state.gridCoords?.takeIf { it.isAttached } ?: return null
    val chrome = state.chromeCoords?.takeIf { it.isAttached } ?: return null
    val active = state.active?.takeIf { it.id == id }
    val slot = active?.rect ?: state.slots[id]?.let { Rect(it.left.toFloat(), it.top.toFloat(), it.right.toFloat(), it.bottom.toFloat()) } ?: return null
    val drawn = Rect(slot.left, slot.top, slot.right - state.gap, slot.bottom - state.gap)
    val origin = chrome.localPositionOf(grid, Offset.Zero)
    return drawn.translate(origin)
}

/**
 * The selected card's labeled toolbar: quick `Half / Full` width pill, `Card / Shape` toggle, `Shapes` strip trigger,
 * `Fit` height, `Controls`, `Private`, and `Hide` / `Remove`.
 */
@Composable
private fun Toolbar(state: DiscoverEditState, spec: CardSpec) {
    val scheme = MaterialTheme.colorScheme
    val wide = spec.frame.width >= 0.75f
    Surface(shape = CircleShape, color = scheme.surfaceContainerHighest, shadowElevation = 8.dp, tonalElevation = 2.dp) {
        Row(
            Modifier
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 6.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToolButton(
                icon = if (wide) EditIcons.CloseFullscreen else EditIcons.ZoomOutMap,
                label = if (wide) "Half" else "Full",
                description = if (wide) "Make half width" else "Make full width"
            ) { state.toggleHalfFull(spec.id) }
            if (spec.kind.shaped) {
                val isShaped = spec.form == CardForm.SHAPE
                ToolButton(
                    icon = if (isShaped) EditIcons.CropSquare else Symbols.Outlined.Interests,
                    label = if (isShaped) "Card" else "Shape",
                    description = if (isShaped) "Switch to full card" else "Switch to shape"
                ) { state.toggleForm(spec.id) }
                ToolButton(
                    icon = Symbols.Outlined.Interests,
                    label = "Shapes",
                    description = "Choose shape",
                    on = state.strip == spec.id
                ) { state.toggleStrip(spec.id) }
            }
            if (state.hasOwnHeight(spec)) {
                ToolButton(EditIcons.FitHeight, "Fit", "Fit height to content") { state.fitHeight(spec.id) }
            }
            if (spec.kind == CardKind.CONTROLS) {
                ToolButton(Symbols.Outlined.Tune, "Controls", "Choose controls") { state.open(EditSheet.CONTROLS) }
            }
            ToolButton(Symbols.Filled.Lock, "Private", "Private", on = spec.private) { state.togglePrivate(spec.id) }
            if (spec.kind.builtIn) {
                ToolButton(Symbols.Outlined.VisibilityOff, "Hide", "Hide") { state.removeCard(spec.id) }
            } else {
                ToolButton(Symbols.Outlined.Delete, "Remove", "Remove") { state.removeCard(spec.id) }
            }
        }
    }
}

/** One compact labeled button in [Toolbar]; [on] for a switch, lit while on. */
@Composable
private fun ToolButton(
    icon: ImageVector,
    label: String,
    description: String,
    on: Boolean? = null,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val lit = on == true
    val action = Modifier
        .bouncyClickable(shape = CircleShape, role = if (on != null) Role.Switch else Role.Button, onClick = onClick)
        .then(if (on != null) Modifier.semantics { toggleableState = ToggleableState(lit) } else Modifier)
    val ink = if (lit) scheme.onPrimaryContainer else scheme.onSurface
    Row(
        Modifier
            .heightIn(min = 42.dp)
            .clip(CircleShape)
            .background(if (lit) scheme.primaryContainer else Color.Transparent)
            .then(action)
            .semantics(mergeDescendants = true) { contentDescription = description }
            .padding(horizontal = 11.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp)
    ) {
        Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Medium, color = ink, maxLines = 1)
    }
}

/**
 * The forms a card can take, in a row that scrolls: its full card first, then every Material shape, the one it has now
 * marked. A tap turns it at once; the row stays, so another can be tried.
 */
@Composable
private fun ShapeStrip(state: DiscoverEditState, spec: CardSpec) {
    val scheme = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val current = if (spec.form == CardForm.SHAPE) CARD_SHAPES.indexOf(spec.shape) + 1 else 0
    LaunchedEffect(spec.id) { if (current > 6) list.scrollToItem(current - 3) }
    Surface(shape = RoundedCornerShape(28.dp), color = scheme.surfaceContainerHighest, shadowElevation = 10.dp, tonalElevation = 2.dp) {
        LazyRow(
            state = list,
            modifier = Modifier.widthIn(max = 400.dp).selectableGroup(),
            contentPadding = PaddingValues(6.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            item(key = "card") {
                StripItem(selected = current == 0, description = "Full card", onClick = { state.setForm(spec.id, CardForm.CARD) }) {
                    CardSwatch(current == 0, Modifier.fillMaxSize())
                }
            }
            items(CARD_SHAPES, key = { it }) { name ->
                val selected = spec.form == CardForm.SHAPE && spec.shape == name
                StripItem(selected = selected, description = "${shapeName(name)} shape", onClick = { state.setForm(spec.id, CardForm.SHAPE, name) }) {
                    ShapeSwatch(name, selected, Modifier.fillMaxSize())
                }
            }
        }
    }
}

/** One choice in the shapes row. */
@Composable
private fun StripItem(selected: Boolean, description: String, onClick: () -> Unit, content: @Composable () -> Unit) {
    Box(
        Modifier
            .size(48.dp)
            .clip(RoundedCornerShape(13.dp))
            .bouncyClickable(shape = RoundedCornerShape(13.dp), role = Role.RadioButton, onClick = onClick)
            .semantics { this.selected = selected }
            .semantics { contentDescription = description }
    ) { content() }
}

/** The full card, drawn small as the shapes are: a wide rounded box on the same tile. */
@Composable
private fun CardSwatch(selected: Boolean, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val tile = if (selected) scheme.secondaryContainer else scheme.onSurface.copy(alpha = 0.04f)
    val fill = scheme.onSurfaceVariant
    Spacer(
        modifier
            .clip(RoundedCornerShape(13.dp))
            .then(if (selected) Modifier.border(2.dp, scheme.primary, RoundedCornerShape(13.dp)) else Modifier)
            .drawBehind {
                drawRect(tile)
                val w = size.width * 0.74f
                val h = size.height * 0.46f
                drawRoundRect(fill, Offset((size.width - w) / 2f, (size.height - h) / 2f), Size(w, h), CornerRadius(h * 0.3f))
            }
    )
}

/**
 * A short message at the bottom of the page ("Card hidden"), shown for a moment and read out by TalkBack, with Undo
 * when it can be undone (it then stays longer).
 */
@Composable
private fun EditToast(state: DiscoverEditState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val message = state.message
    var visible by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var undo by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(message) {
        if (message == null) return@LaunchedEffect
        text = message.text
        undo = message.undo
        visible = true
        delay(if (message.undo != null) state.timeout(DiscoverEditState.UNDO_MS, true) else state.timeout(2_000, false))
        visible = false
    }
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { it / 2 } + fadeIn(),
        exit = slideOutVertically { it / 2 } + fadeOut(),
        modifier = modifier
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, bottom = 100.dp)
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            color = scheme.surfaceContainerHighest,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
            border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.4f)),
            modifier = Modifier
                .heightIn(min = 48.dp)
                .semantics { liveRegion = LiveRegionMode.Polite }
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 20.dp, end = if (undo != null) 6.dp else 20.dp, top = 4.dp, bottom = 4.dp)
            ) {
                Text(
                    text,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    color = scheme.onSurface,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.padding(vertical = 9.dp)
                )
                val action = undo
                if (action != null) {
                    Spacer(Modifier.width(12.dp))
                    TextButton(onClick = {
                        action()
                        undo = null
                        visible = false
                    }) {
                        Text("Undo", fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
    }
}

/** What TalkBack is told as the page changes under it: moves, sizes, shapes, and editing starting and stopping. */
@Composable
private fun Announcer(state: DiscoverEditState) {
    val note = state.announcement
    var text by remember { mutableStateOf("") }
    LaunchedEffect(note) {
        if (note == null) return@LaunchedEffect
        text = ""
        withFrameNanos { }
        text = note.text
        delay(SAID_MS)
        text = ""
    }
    Box(
        Modifier
            .size(1.dp)
            .semantics {
                liveRegion = LiveRegionMode.Polite
                if (text.isNotEmpty()) contentDescription = text
            }
    )
}
