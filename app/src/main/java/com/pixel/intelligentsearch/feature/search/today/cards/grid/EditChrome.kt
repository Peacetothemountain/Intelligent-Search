package com.pixel.intelligentsearch.feature.search.today.cards.grid

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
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
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.symbols.Symbols
import com.pixel.intelligentsearch.feature.search.today.cards.CARD_SHAPES
import com.pixel.intelligentsearch.feature.search.today.cards.CardForm
import com.pixel.intelligentsearch.feature.search.today.cards.CardKind
import com.pixel.intelligentsearch.feature.search.today.cards.CardSpec
import com.pixel.intelligentsearch.feature.search.today.cards.DiscoverLayout
import com.pixel.intelligentsearch.feature.search.today.cards.WidgetChoice
import com.pixel.intelligentsearch.feature.search.today.cards.shape.ShapeSwatch
import com.pixel.intelligentsearch.feature.settings.TextButton
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.delay

/*
 * What edit mode draws over Discover: a sleek single-row top bar (Revert, Done), a thumb-reachable
 * Material 3 Expressive docked bottom bar (switching smoothly between Add / Organize / Layouts / Tidy and the
 * selected-card Inspector with inline Card | Shape picker, edge-faded action row, and touch-accessible More actions),
 * dynamically cleared Undo toasts, TalkBack announcements, and the modal edit sheets.
 *
 * NG Designs
 */

/** The top bar's slide: quick, with a touch of overshoot. */
private val BarEasing = CubicBezierEasing(0.2f, 0.9f, 0.3f, 1.1f)

/** How long what TalkBack was told stays on the page for it to pick up. */
private const val SAID_MS = 3_000L

/**
 * Edit mode's layer over Discover, filling the page above its scrolling column.
 */
@Composable
internal fun DiscoverEditChrome(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    onLayoutChange: (DiscoverLayout) -> Unit,
    widgetChoices: suspend () -> List<WidgetChoice>,
    onAddWidget: (WidgetChoice, replaceCardId: String?, forceConfigure: Boolean) -> Unit,
    onAddSite: suspend (input: String, form: CardForm, shape: String, replaceCardId: String?) -> Result<Unit>,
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
            state.active != null -> state.cancel()
            state.strip != null -> state.strip = null
            state.selectedId != null -> state.select(null)
            else -> state.exit()
        }
    }
    DisposableEffect(state) { onDispose { state.flushRemoval() } }
    Box(
        modifier
            .fillMaxSize()
            .onGloballyPositioned { state.chromeCoords = it }
            .semantics { isTraversalGroup = true }
    ) {
        EditTopBar(state, Modifier.align(Alignment.TopCenter))
        EditBottomDock(state, layout, Modifier.align(Alignment.BottomCenter))
        EditToast(state, Modifier.align(Alignment.BottomCenter))
        Announcer(state)
    }
    EditSheets(state, layout, widgetChoices, onAddWidget, onAddSite)
}

/**
 * Compact single-row top bar while editing: Revert (enabled only when modified) and Done.
 * Measures its resting bottom edge BEFORE `graphicsLayer` slide translation so `topBarBottom` is accurate from Frame 0.
 */
@Composable
private fun EditTopBar(state: DiscoverEditState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val editing = state.editing
    val shown = remember { Animatable(if (editing) 1f else 0f) }
    LaunchedEffect(editing) {
        val target = if (editing) 1f else 0f
        if (state.animate) shown.animateTo(target, tween(280, easing = BarEasing)) else shown.snapTo(target)
    }
    val out by remember { derivedStateOf { shown.value <= 0f } }
    if (out && !editing) return
    val page = scheme.surface
    val gradient = remember(page) {
        Brush.verticalGradient(0f to page.copy(alpha = 0.97f), 0.78f to page.copy(alpha = 0.96f), 1f to page.copy(alpha = 0f))
    }
    Box(
        modifier
            .fillMaxWidth()
            .semantics { traversalIndex = -2f }
            .onGloballyPositioned {
                state.topBarBottom = if (editing) it.boundsInRoot().bottom else 0f
            }
            .graphicsLayer { translationY = -(1f - shown.value) * size.height }
            .background(gradient)
            .pointerInput(editing) {
                if (!editing) return@pointerInput
                awaitPointerEventScope { while (true) awaitPointerEvent() }
            }
            .statusBarsPadding()
            .padding(start = 12.dp, end = 12.dp, top = 6.dp, bottom = 12.dp)
    ) {
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier.weight(1f),
                contentAlignment = Alignment.CenterStart
            ) {
                TopBarPill(
                    icon = Symbols.Filled.Refresh,
                    label = "Revert",
                    description = "Revert to saved layout",
                    container = scheme.surfaceContainerHighest,
                    content = scheme.onSurface,
                    enabled = editing && state.canRevert,
                    onClick = { if (editing) state.resetLayout() }
                )
            }
            TopBarPill(
                icon = EditIcons.Check,
                label = "Done",
                description = "Done editing Discover",
                container = scheme.primary,
                content = scheme.onPrimary,
                enabled = editing,
                onClick = { if (editing) state.exit() }
            )
        }
    }
}

/** Uniform 48 dp touch-height labeled pill button in [EditTopBar] with zero height jump when toggled enabled/disabled. */
@Composable
private fun TopBarPill(
    icon: ImageVector,
    label: String,
    description: String,
    container: Color,
    content: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .then(
                if (enabled) {
                    Modifier.bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClick)
                } else {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        disabled()
                    }
                }
            )
            .semantics(mergeDescendants = true) { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 42.dp)
                .clip(CircleShape)
                .background(container.copy(alpha = if (enabled) 1f else 0.55f))
                .padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            val ink = content.copy(alpha = if (enabled) 1f else 0.38f)
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

/**
 * Thumb-reachable Material 3 Expressive bottom dock replacing the hidden browsing `TodayBar` while editing.
 * Reports its exact measured pixel height (including nav bar inset) into [DiscoverEditState.dockHeightPx] so both
 * `TodayPage`'s bottom scroll clearance and `EditToast` stay clear at every font scale.
 */
@Composable
private fun EditBottomDock(
    state: DiscoverEditState,
    layout: DiscoverLayout,
    modifier: Modifier = Modifier
) {
    val editing = state.editing
    val activeDrag = state.active != null
    val visible = editing && !activeDrag
    val selectedSpec = state.selectedId?.takeIf { editing }?.let { id ->
        layout.cards.firstOrNull { it.id == id && state.shown(it) }
    }

    LaunchedEffect(visible) {
        if (!visible) {
            state.bottomBarTop = Float.MAX_VALUE
            state.dockHeightPx = 0f
        }
    }

    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(
            animationSpec = if (state.animate) spring(dampingRatio = 0.82f, stiffness = 480f) else tween(0)
        ) { it } + fadeIn(tween(if (state.animate) 180 else 0)),
        exit = slideOutVertically(
            animationSpec = tween(if (state.animate) 180 else 0)
        ) { it } + fadeOut(tween(if (state.animate) 140 else 0)),
        modifier = modifier
            .fillMaxWidth()
            .semantics { traversalIndex = -1f }
            .onGloballyPositioned { coords ->
                if (visible) {
                    state.bottomBarTop = coords.boundsInRoot().top
                    val h = coords.size.height.toFloat()
                    state.dockHeightPx = h
                    if (h > 0f) state.restingDockHeightPx = h
                } else {
                    state.bottomBarTop = Float.MAX_VALUE
                    state.dockHeightPx = 0f
                }
            }
            .navigationBarsPadding()
            .padding(start = 12.dp, end = 12.dp, bottom = 12.dp)
    ) {
        Box(
            modifier = Modifier.fillMaxWidth(),
            contentAlignment = Alignment.BottomCenter
        ) {
            AnimatedContent(
                targetState = selectedSpec,
                transitionSpec = {
                    if (state.animate) {
                        (fadeIn(tween(170)) + slideInVertically(tween(200)) { it / 4 }) togetherWith
                            (fadeOut(tween(120)) + slideOutVertically(tween(150)) { it / 4 })
                    } else {
                        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    }
                },
                contentKey = { it != null },
                label = "edit dock mode"
            ) { spec ->
                if (spec == null) {
                    PageEditDock(state)
                } else {
                    SelectedCardInspector(state, spec)
                }
            }
        }
    }
}

/** Floating M3 Expressive overview dock when editing with no card selected: Add, Organize, Layouts, Tidy. */
@Composable
private fun PageEditDock(state: DiscoverEditState) {
    val scheme = MaterialTheme.colorScheme
    val rowScroll = rememberScrollState()
    val containerBg = scheme.surfaceContainerHighest
    Surface(
        shape = CircleShape,
        color = containerBg,
        tonalElevation = 4.dp,
        shadowElevation = 10.dp,
        border = BorderStroke(1.dp, scheme.outlineVariant.copy(alpha = 0.45f)),
        modifier = Modifier
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
    ) {
        Row(
            modifier = Modifier
                .horizontalEdgeFade(rowScroll, containerBg)
                .horizontalScroll(rowScroll)
                .padding(horizontal = 6.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            DockActionPill(
                icon = EditIcons.Add,
                label = "Add",
                description = "Add a card",
                container = scheme.primaryContainer,
                content = scheme.onPrimaryContainer,
                onClick = { state.open(EditSheet.ADD) }
            )
            DockActionPill(
                icon = Symbols.Outlined.Checklist,
                label = "Organize",
                description = "Organize and reorder cards",
                container = Color.Transparent,
                content = scheme.onSurface,
                onClick = { state.open(EditSheet.ORGANIZE) }
            )
            DockActionPill(
                icon = EditIcons.SpaceDashboard,
                label = "Layouts",
                description = "Choose a layout preset",
                container = Color.Transparent,
                content = scheme.onSurface,
                onClick = { state.open(EditSheet.LAYOUTS) }
            )
            DockActionPill(
                icon = Symbols.Outlined.AutoAwesome,
                label = "Tidy",
                description = if (state.hasUntidyLayout) "Tidy gaps and columns" else "Layout is already tidy",
                container = if (state.hasUntidyLayout) scheme.tertiaryContainer else Color.Transparent,
                content = if (state.hasUntidyLayout) scheme.onTertiaryContainer else scheme.onSurfaceVariant,
                enabled = state.hasUntidyLayout,
                onClick = { state.tidyLayout() }
            )
        }
    }
}

@Composable
private fun DockActionPill(
    icon: ImageVector,
    label: String,
    description: String,
    container: Color,
    content: Color,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val ink = content.copy(alpha = if (enabled) 1f else 0.42f)
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(
                if (enabled) {
                    Modifier.bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClick)
                } else {
                    Modifier.semantics(mergeDescendants = true) {
                        role = Role.Button
                        disabled()
                    }
                }
            )
            .semantics(mergeDescendants = true) { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .heightIn(min = 40.dp)
                .clip(CircleShape)
                .background(if (enabled) container else Color.Transparent)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(18.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Medium,
                color = ink,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

/**
 * Docked bottom inspector for the selected card: always identifies the card by name, never floats over the card being
 * edited, exposes an inline `Card | Shape` + labeled shape picker tray, edge-faded action row, and a 1-tap `More`
 * button to open `EditSheet.ACTIONS`.
 */
@Composable
private fun SelectedCardInspector(state: DiscoverEditState, spec: CardSpec) {
    val scheme = MaterialTheme.colorScheme
    val wide = spec.frame.width >= 0.75f
    val canNarrow = remember(spec, state.page, state.widgetLeastVersion) { !wide || state.canBeHalf(spec) }
    val stripOn = state.strip == spec.id && spec.kind.shaped
    val title = state.editTitle(spec)
    val sizeSummary = when {
        spec.frame.width >= 0.96f -> "Full"
        spec.frame.width in 0.46f..0.54f -> "Half"
        else -> "${kotlin.math.round(spec.frame.width * 100f).toInt()}%"
    }
    val styleSummary = if (spec.form == CardForm.SHAPE) shapeName(spec.shape) else "Card"
    val subtitle = buildString {
        append(sizeSummary)
        append(" · ")
        append(styleSummary)
        if (spec.private) append(" · Private")
    }
    val containerBg = scheme.surfaceContainerHighest
    val actionsScroll = rememberScrollState()

    Surface(
        shape = RoundedCornerShape(28.dp),
        color = containerBg,
        tonalElevation = 6.dp,
        shadowElevation = 12.dp,
        border = BorderStroke(1.dp, scheme.primary.copy(alpha = 0.28f)),
        modifier = Modifier
            .widthIn(max = 560.dp)
            .fillMaxWidth()
            .pointerInput(Unit) { awaitPointerEventScope { while (true) awaitPointerEvent() } }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 6.dp, bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Card identity header + true 48 dp touch-accessible More (ActionsSheet) + Deselect.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(scheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (spec.kind == CardKind.YEAR) Symbols.Filled.Event else partIcon(spec.kind),
                        contentDescription = null,
                        tint = scheme.onPrimaryContainer,
                        modifier = Modifier.size(18.dp)
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = scheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.labelSmall,
                        color = scheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                InspectorIconButton(
                    icon = Symbols.Outlined.MoreVert,
                    description = "All card actions for $title",
                    onClick = { state.open(EditSheet.ACTIONS) }
                )
                InspectorIconButton(
                    icon = Symbols.Outlined.Close,
                    description = "Deselect $title",
                    onClick = { state.select(null) }
                )
            }

            // Expandable inline Card | Shape picker tray with symmetric horizontal padding.
            AnimatedVisibility(
                visible = stripOn,
                enter = expandVertically(tween(if (state.animate) 200 else 0)) + fadeIn(tween(if (state.animate) 160 else 0)),
                exit = shrinkVertically(tween(if (state.animate) 160 else 0)) + fadeOut(tween(if (state.animate) 120 else 0)),
                modifier = Modifier.padding(horizontal = 12.dp)
            ) {
                DockedShapePicker(state, spec)
            }

            // Primary action pills with edge fades when horizontally scrollable and uniform 48 dp touch height.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .horizontalEdgeFade(actionsScroll, containerBg)
                    .horizontalScroll(actionsScroll),
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ToolButton(
                    icon = EditIcons.SwapHoriz,
                    label = "Replace",
                    description = "Replace widget",
                    primary = true
                ) { state.openReplaceWidget(spec.id) }

                ToolButton(
                    icon = if (wide) EditIcons.CloseFullscreen else EditIcons.ZoomOutMap,
                    label = if (wide) "Half" else "Full",
                    description = if (wide) "Make half width" else "Make full width",
                    enabled = canNarrow
                ) { state.toggleHalfFull(spec.id) }

                if (spec.kind.shaped) {
                    ToolButton(
                        icon = Symbols.Outlined.Interests,
                        label = "Shape",
                        description = "Choose card or shape",
                        on = stripOn
                    ) { state.toggleStrip(spec.id) }
                }

                if (state.hasOwnHeight(spec)) {
                    ToolButton(EditIcons.FitHeight, "Fit", "Fit height to content") { state.fitHeight(spec.id) }
                }

                if (spec.kind == CardKind.CONTROLS) {
                    ToolButton(Symbols.Outlined.Tune, "Controls", "Choose controls") { state.open(EditSheet.CONTROLS) }
                }

                ToolButton(
                    icon = Symbols.Filled.Lock,
                    label = "Private",
                    description = "Private",
                    on = spec.private
                ) { state.togglePrivate(spec.id) }

                if (spec.kind.builtIn) {
                    ToolButton(Symbols.Outlined.VisibilityOff, "Hide", "Hide $title") { state.removeCard(spec.id) }
                } else {
                    ToolButton(
                        icon = Symbols.Outlined.Delete,
                        label = "Remove",
                        description = "Remove $title",
                        destructive = true
                    ) { state.removeCard(spec.id) }
                }
            }
        }
    }
}

/** Subtle horizontal scroll edge fade signaling additional pills when a bar overflows on narrow phones or large fonts. */
private fun Modifier.horizontalEdgeFade(scrollState: ScrollState, fadeColor: Color): Modifier = drawWithContent {
    drawContent()
    val fadeWidth = 24.dp.toPx().coerceAtMost(size.width / 4f)
    if (fadeWidth <= 0f) return@drawWithContent
    if (scrollState.canScrollBackward) {
        drawRect(
            brush = Brush.horizontalGradient(listOf(fadeColor, Color.Transparent), startX = 0f, endX = fadeWidth),
            topLeft = Offset.Zero,
            size = Size(fadeWidth, size.height)
        )
    }
    if (scrollState.canScrollForward) {
        drawRect(
            brush = Brush.horizontalGradient(listOf(Color.Transparent, fadeColor), startX = size.width - fadeWidth, endX = size.width),
            topLeft = Offset(size.width - fadeWidth, 0f),
            size = Size(fadeWidth, size.height)
        )
    }
}

/** True 48 dp circular icon button in [SelectedCardInspector] (More / Close). */
@Composable
private fun InspectorIconButton(icon: ImageVector, description: String, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = Modifier
            .size(48.dp)
            .bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = scheme.onSurfaceVariant, modifier = Modifier.size(20.dp))
    }
}

/** Uniform 48 dp touch-height labeled button in [SelectedCardInspector]; [on] for a switch, lit while on. */
@Composable
private fun ToolButton(
    icon: ImageVector,
    label: String,
    description: String,
    on: Boolean? = null,
    enabled: Boolean = true,
    primary: Boolean = false,
    destructive: Boolean = false,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val lit = on == true
    val container = when {
        !enabled -> Color.Transparent
        lit || primary -> scheme.primaryContainer
        destructive -> scheme.errorContainer.copy(alpha = 0.45f)
        else -> scheme.surfaceContainerHigh
    }
    val ink = when {
        !enabled -> scheme.onSurface.copy(alpha = 0.36f)
        lit || primary -> scheme.onPrimaryContainer
        destructive -> scheme.error
        else -> scheme.onSurface
    }
    val interactive = if (enabled) {
        Modifier
            .bouncyClickable(shape = CircleShape, role = if (on != null) Role.Switch else Role.Button, onClick = onClick)
            .then(if (on != null) Modifier.semantics { toggleableState = ToggleableState(lit) } else Modifier)
    } else {
        Modifier.semantics(mergeDescendants = true) {
            role = Role.Button
            disabled()
        }
    }
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .then(interactive)
            .semantics(mergeDescendants = true) { contentDescription = description },
        contentAlignment = Alignment.Center
    ) {
        Row(
            Modifier
                .heightIn(min = 40.dp)
                .clip(CircleShape)
                .background(container)
                .padding(horizontal = 8.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Medium,
                color = ink,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

/**
 * Inline `Card | Shape` selector and scrollable labeled shape swatches inside [SelectedCardInspector].
 * Re-scrolls to the active shape whenever opened or switched from Card to Shape.
 */
@Composable
private fun DockedShapePicker(state: DiscoverEditState, spec: CardSpec) {
    val scheme = MaterialTheme.colorScheme
    val list = rememberLazyListState()
    val current = if (spec.form == CardForm.SHAPE) CARD_SHAPES.indexOf(spec.shape).coerceAtLeast(0) else -1
    LaunchedEffect(spec.id, state.strip, spec.form) {
        if (current > 3) list.scrollToItem((current - 2).coerceAtLeast(0))
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(scheme.surfaceContainerHigh)
            .padding(horizontal = 8.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(CircleShape)
                .background(scheme.surfaceContainerHighest)
                .padding(3.dp)
                .selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            FormChip(
                label = "Card",
                icon = EditIcons.CropSquare,
                selected = spec.form == CardForm.CARD,
                modifier = Modifier.weight(1f),
                onClick = { state.setForm(spec.id, CardForm.CARD) }
            )
            FormChip(
                label = "Shape",
                icon = Symbols.Outlined.Interests,
                selected = spec.form == CardForm.SHAPE,
                modifier = Modifier.weight(1f),
                onClick = { state.setForm(spec.id, CardForm.SHAPE, spec.shape) }
            )
        }
        LazyRow(
            state = list,
            modifier = Modifier.fillMaxWidth().selectableGroup(),
            contentPadding = PaddingValues(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            items(CARD_SHAPES, key = { it }, contentType = { "shape_swatch" }) { name ->
                val isSelected = spec.form == CardForm.SHAPE && spec.shape == name
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .bouncyClickable(shape = RoundedCornerShape(14.dp), role = Role.RadioButton) {
                            state.setForm(spec.id, CardForm.SHAPE, name)
                        }
                        .semantics(mergeDescendants = true) {
                            selected = isSelected
                            contentDescription = "${shapeName(name)} shape"
                        }
                        .padding(horizontal = 2.dp, vertical = 2.dp)
                ) {
                    Box(Modifier.size(48.dp)) {
                        ShapeSwatch(name, isSelected, Modifier.fillMaxSize())
                    }
                    Text(
                        text = shortShapeLabel(name),
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (isSelected) scheme.primary else scheme.onSurfaceVariant,
                        maxLines = 1,
                        modifier = Modifier.clearAndSetSemantics {}
                    )
                }
            }
        }
    }
}

@Composable
private fun FormChip(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    Box(
        modifier = modifier
            .heightIn(min = 48.dp)
            .bouncyClickable(shape = CircleShape, role = Role.RadioButton, onClick = onClick)
            .semantics(mergeDescendants = true) {
                this.selected = selected
                contentDescription = "$label style"
            },
        contentAlignment = Alignment.Center
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 38.dp)
                .clip(CircleShape)
                .background(if (selected) scheme.primaryContainer else Color.Transparent)
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            val ink = if (selected) scheme.onPrimaryContainer else scheme.onSurfaceVariant
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(16.dp))
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = ink,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

/** Concise 1-word label for shape swatches in [DockedShapePicker]. */
private fun shortShapeLabel(name: String): String = when (name) {
    "verysunny" -> "Sun"
    "softburst" -> "Burst"
    "cookie4" -> "Cookie 4"
    "cookie6" -> "Cookie 6"
    "cookie9" -> "Cookie 9"
    "cookie12" -> "Cookie 12"
    "clover4" -> "Clover 4"
    "clover8" -> "Clover 8"
    else -> name.replaceFirstChar { it.uppercase() }
}

/**
 * A short message positioned dynamically above the measured bottom dock (or browsing `TodayBar`), immediately clearing
 * whenever [DiscoverEditState.message] resets to null (e.g. on [DiscoverEditState.exit]).
 */
@Composable
private fun EditToast(state: DiscoverEditState, modifier: Modifier = Modifier) {
    val scheme = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val message = state.message
    var visible by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    var undo by remember { mutableStateOf<(() -> Unit)?>(null) }
    LaunchedEffect(message) {
        if (message == null) {
            visible = false
            return@LaunchedEffect
        }
        text = message.text
        undo = message.undo
        visible = true
        delay(if (message.undo != null) state.timeout(DiscoverEditState.UNDO_MS, true) else state.timeout(2_200, false))
        visible = false
        if (state.message === message) state.message = null
    }
    var pinnedBottomPadding by remember { mutableStateOf(100.dp) }
    var pinnedNeedsNavPad by remember { mutableStateOf(true) }
    if (visible) {
        val dockPx = if (state.editing) state.dockHeightPx else 0f
        pinnedBottomPadding = if (dockPx > 0f) with(density) { dockPx.toDp() } + 10.dp else 100.dp
        pinnedNeedsNavPad = dockPx <= 0f
    }
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically { it / 2 } + fadeIn(),
        exit = slideOutVertically { it / 2 } + fadeOut(),
        modifier = modifier
            .then(if (pinnedNeedsNavPad) Modifier.navigationBarsPadding() else Modifier)
            .padding(start = 16.dp, end = 16.dp, bottom = pinnedBottomPadding)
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
                        if (!visible) return@TextButton
                        visible = false
                        action()
                        if (state.message === message) state.message = null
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
