package com.pixel.intelligentsearch.feature.tabs

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FloatSpringSpec
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.feature.settings.focusRing
import com.pixel.intelligentsearch.feature.tabs.ui.Springs
import com.pixel.intelligentsearch.feature.tabs.ui.isDark
import com.pixel.intelligentsearch.feature.tabs.ui.rememberTick
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.coroutineContext
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sign

/** One CSS box-shadow of the pill's halo: [y] offset, [blur], [spread] (dp) and its color. */
private class Halo(val y: Float, val blur: Float, val spread: Float, val color: Color)

/** One of the pill's tabs. */
internal class PillTab(val label: String, val icon: ImageVector, val selectedIcon: ImageVector)

/** The pill's height. It sits [PILL_BOTTOM_GAP] above the navigation bar. */
internal val PILL_HEIGHT = 70.dp
internal val PILL_BOTTOM_GAP = 18.dp

/** From each side of the screen; at large text sizes the pill takes more of the width. */
internal val PILL_SIDE = 28.dp
internal val PILL_SIDE_LARGE_TEXT = 16.dp

/** The widest it gets (landscape, a tablet): about as wide as on a phone held upright. */
internal val PILL_MAX_WIDTH = 400.dp
internal val PILL_MAX_WIDTH_LARGE_TEXT = 480.dp

/**
 * The floating pill, as M3 Expressive's floating toolbar (the approved Gallery mockup's "after"): a surface-container
 * pill with no outline, 70 dp tall, lit from behind so a soft halo shows all round its edge in the dark theme (in the
 * light one: a lifted shadow and a faint light rim). Icon over a 12sp label; the selected tab has a 56 x 32
 * primary-container indicator behind its icon only, which springs between tabs ([indicator] is its place as a
 * fractional tab index, read only while laying out and drawing), a filled icon and a bold label.
 *
 * With [largeText] (text at 1.3x or more) the labels can't fit three across: the tabs not selected show their icon
 * only, and the selected one shows its icon and label side by side, the label sliding out from behind the icon, on an
 * indicator as wide as both.
 *
 * The tabs can also be dragged across: a finger sliding along the pill lifts it a touch and takes the indicator with
 * it, the indicator swelling as it lifts and stretching toward the finger while it trails behind on a quick spring;
 * the tab under the finger lights up and ticks as it is reached, past the end tabs the indicator only gives a little,
 * and letting go opens the tab under the finger, the indicator springing into place on it while the pages slide.
 */
@Composable
internal fun FloatingPill(
    tabs: List<PillTab>,
    selected: Int,
    indicator: () -> Float,
    onSelect: (Int) -> Unit,
    largeText: Boolean,
    modifier: Modifier = Modifier
) {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.isDark
    val density = LocalDensity.current
    val fill = if (dark) scheme.surfaceContainer else scheme.surfaceContainerLowest
    val indicatorColor = scheme.primaryContainer
    val halo = remember(dark, scheme.onSurface, scheme.primary, scheme.onSecondaryContainer) {
        // CSS box-shadows (x, y, blur, spread, color): blur is twice the standard deviation.
        if (dark) listOf(
            Halo(0f, 36f, 6f, scheme.primary.copy(alpha = 0.11f)),
            Halo(0f, 12f, 1f, scheme.onSurface.copy(alpha = 0.15f)),
            Halo(0f, 0f, 1f, scheme.onSurface.copy(alpha = 0.06f))
        ) else listOf(
            Halo(12f, 30f, 0f, scheme.onSecondaryContainer.copy(alpha = 0.24f)),
            Halo(2f, 6f, 0f, scheme.onSecondaryContainer.copy(alpha = 0.10f)),
            Halo(0f, 0f, 1f, Color.White.copy(alpha = 0.95f))
        )
    }
    val labelLine = with(density) { MaterialTheme.typography.labelMedium.lineHeight.toPx() }

    // Where each tab is, as last laid out (inside the pill's 6dp padding), for the indicator.
    val tabLeft = remember { FloatArray(tabs.size) }
    val tabWidth = remember { FloatArray(tabs.size) }

    // Dragging along the pill. While [dragging], the indicator is [dragPos], which chases [finger] (the finger's place
    // as a fractional tab index) on a quick spring inside a single frame loop so 120–240 Hz touch moves never cancel
    // the animation or reset its velocity; after the finger lifts it settles on the tab with the carried momentum and
    // hands back to [indicator] once the pages' slide has caught up with it, so it never jumps.
    val scope = rememberCoroutineScope()
    val tick = rememberTick()
    val currentOnSelect by rememberUpdatedState(onSelect)
    val currentIndicator by rememberUpdatedState(indicator)
    val currentSelected by rememberUpdatedState(selected)
    val dragged = remember { Animatable(0f) }
    val lift = remember { Animatable(0f) }
    var dragPos by remember { mutableFloatStateOf(0f) }
    var dragVelocity by remember { mutableFloatStateOf(0f) }
    var finger by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    var nearest by remember { mutableIntStateOf(-1) }
    var settling by remember { mutableStateOf<Job?>(null) }
    var dragJob by remember { mutableStateOf<Job?>(null) }
    var expectedSelected by remember { mutableIntStateOf(selected) }
    val shown: () -> Float = { if (dragging) dragPos else indicator() }

    LaunchedEffect(selected) {
        // An external tab change (predictive back, tutorial tour, deep link) takes over from any active drag or settle.
        if (selected != expectedSelected) {
            expectedSelected = selected
            dragJob?.cancel()
            dragJob = null
            settling?.cancel()
            settling = null
            dragging = false
            dragVelocity = 0f
            scope.launch { lift.animateTo(0f, Springs.spatial()) }
        }
    }

    Box(
        modifier
            // Lifted a touch while a finger drags along it.
            .graphicsLayer {
                val s = 1f + 0.025f * lift.value
                scaleX = s
                scaleY = s
            }
            .pointerInput(tabs.size) {
                val n = tabs.size
                val pad = 6.dp.toPx()
                val chaseSpec = FloatSpringSpec(dampingRatio = 0.7f, stiffness = 600f)
                // The finger's place as a fractional tab index; past the end tabs' middles it gives only a little.
                fun at(x: Float): Float {
                    val p = (x - pad) / (size.width - 2 * pad).coerceAtLeast(1f) * n - 0.5f
                    fun give(d: Float) = 0.4f * (1f - 1f / (1f + 2f * d))
                    return when {
                        p < 0f -> -give(-p)
                        p > n - 1f -> n - 1f + give(p - (n - 1f))
                        else -> p
                    }
                }
                fun startChase() {
                    dragJob?.cancel()
                    if (!dragging) {
                        dragPos = currentIndicator()
                        dragVelocity = 0f
                        dragging = true
                    }
                    dragJob = scope.launch {
                        var lastNanos = 0L
                        while (true) {
                            val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                            var settled = false
                            withFrameNanos { now ->
                                val rawDt = if (lastNanos == 0L) 0L else (now - lastNanos).coerceIn(0L, 50_000_000L)
                                lastNanos = now
                                if (scale <= 0f) {
                                    dragPos = finger
                                    dragVelocity = 0f
                                    settled = true
                                } else if (rawDt > 0L) {
                                    val dtNanos = (rawDt / scale).toLong().coerceIn(1L, 100_000_000L)
                                    val cur = dragPos
                                    val tgt = finger
                                    val vel = dragVelocity
                                    val nextPos = chaseSpec.getValueFromNanos(dtNanos, cur, tgt, vel)
                                    val nextVel = chaseSpec.getVelocityFromNanos(dtNanos, cur, tgt, vel)
                                    if (abs(nextPos - tgt) < 0.0005f && abs(nextVel) < 0.005f) {
                                        dragPos = tgt
                                        dragVelocity = 0f
                                        settled = true
                                    } else {
                                        dragPos = nextPos
                                        dragVelocity = nextVel
                                    }
                                }
                            }
                            if (settled) break
                        }
                    }
                }
                fun release(open: Boolean) {
                    val releasePos = dragPos
                    val releaseVel = dragVelocity.coerceIn(-12f, 12f)
                    dragJob?.cancel()
                    dragJob = null
                    settling?.cancel()
                    val target = if (open) finger.roundToInt().coerceIn(0, n - 1) else currentSelected
                    finger = target.toFloat()
                    nearest = target
                    scope.launch { lift.animateTo(0f, Springs.spatial()) }
                    if (open && target != currentSelected) {
                        expectedSelected = target
                        tick()
                        currentOnSelect(target)
                    }
                    settling = scope.launch {
                        dragged.snapTo(releasePos)
                        dragged.animateTo(
                            targetValue = target.toFloat(),
                            animationSpec = Springs.bouncy(),
                            initialVelocity = releaseVel
                        ) {
                            dragPos = value
                            dragVelocity = velocity
                        }
                        dragPos = target.toFloat()
                        dragVelocity = 0f
                        withTimeoutOrNull(1500) { snapshotFlow { currentIndicator() }.first { abs(it - target) < 0.01f } }
                        dragging = false
                    }
                }
                detectHorizontalDragGestures(
                    onDragStart = { o ->
                        settling?.cancel()
                        settling = null
                        finger = at(o.x)
                        nearest = finger.roundToInt().coerceIn(0, n - 1)
                        startChase()
                        scope.launch { lift.animateTo(1f, Springs.fast()) }
                    },
                    onDragEnd = { release(open = true) },
                    onDragCancel = { release(open = false) },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        finger = at(change.position.x)
                        val near = finger.roundToInt().coerceIn(0, n - 1)
                        if (near != nearest) {
                            nearest = near
                            tick()
                        }
                        if (dragJob?.isActive != true) startChase()
                    }
                )
            }
            // The halo is blurred once into a picture of its own (half-resolution on real devices, matching Matte's
            // shadow downscale for 8x faster Frame-0 GPU bake) and then only moved with the pill.
            .drawWithCache {
                val dp = density.density
                val reach = ceil(40f * dp)
                val w = size.width
                val h = size.height
                val k = if (com.pixel.intelligentsearch.core.util.isRobolectricTest) 1f else 2f
                val bakedW = ceil((w + 2f * reach) / k).toInt().coerceAtLeast(1)
                val bakedH = ceil((h + 2f * reach) / k).toInt().coerceAtLeast(1)
                val baked = obtainGraphicsLayer().apply {
                    compositingStrategy = androidx.compose.ui.graphics.layer.CompositingStrategy.Offscreen
                    record(size = IntSize(bakedW, bakedH)) {
                        drawIntoCanvas { canvas ->
                            if (k != 1f) canvas.nativeCanvas.scale(1f / k, 1f / k)
                            for (o in halo) {
                                val spread = o.spread * dp
                                val sigma = o.blur / 2f * dp
                                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                                    color = o.color.toArgb()
                                    if (sigma > 0f) maskFilter = android.graphics.BlurMaskFilter(((sigma - 0.5f) / 0.57735f).coerceAtLeast(0.5f), android.graphics.BlurMaskFilter.Blur.NORMAL)
                                }
                                val r = h / 2f + spread
                                canvas.nativeCanvas.drawRoundRect(
                                    reach - spread, reach - spread + o.y * dp, reach + w + spread, reach + h + spread + o.y * dp, r, r, paint
                                )
                            }
                        }
                    }
                }
                onDrawBehind {
                    translate(-reach, -reach) {
                        if (k == 1f) {
                            drawLayer(baked)
                        } else {
                            scale(k, k, pivot = Offset.Zero) { drawLayer(baked) }
                        }
                    }
                }
            }
            .background(fill, CircleShape)
            .drawBehind {
                val pad = 6.dp.toPx()
                val n = tabs.size
                val pos = shown()
                val i0 = floor(pos.coerceIn(0f, n - 1f)).toInt().coerceIn(0, n - 2)
                val frac = pos - i0
                fun lerpF(a: Float, b: Float) = a + (b - a) * frac
                // While dragged: a little bigger as the pill lifts, and stretched toward the finger by how far it
                // trails it (up to 28dp), as if pulled along, thinning a touch as it stretches.
                val grow = 1f + 0.1f * lift.value
                val pull = if (dragging) finger - dragPos else 0f
                val maxStretch = 28.dp.toPx()
                val stretch = (abs(pull) * (size.width - 2 * pad) / n * 0.6f).coerceAtMost(maxStretch)
                val toward = sign(pull)
                if (!largeText) {
                    // 56 x 32 behind the icon only: the icon's middle, with the label under it, centered in the tab.
                    val cx = pad + lerpF(tabLeft[i0] + tabWidth[i0] / 2f, tabLeft[i0 + 1] + tabWidth[i0 + 1] / 2f) + toward * stretch / 2f
                    val content = 24.dp.toPx() + 4.dp.toPx() + labelLine
                    val cy = pad + (size.height - 2 * pad - content) / 2f + 12.dp.toPx()
                    val iw = 56.dp.toPx() * grow + stretch
                    val ih = 32.dp.toPx() * grow * (1f - 0.12f * stretch / maxStretch)
                    drawRoundRect(indicatorColor, topLeft = Offset(cx - iw / 2f, cy - ih / 2f), size = Size(iw, ih), cornerRadius = CornerRadius(ih / 2f))
                } else {
                    val inset = 2.dp.toPx()
                    val edge = 8.dp.toPx() - 3.dp.toPx() * lift.value
                    val l = (pad + lerpF(tabLeft[i0], tabLeft[i0 + 1]) + inset - if (toward < 0f) stretch else 0f).coerceAtLeast(edge)
                    val rr = (pad + lerpF(tabLeft[i0] + tabWidth[i0], tabLeft[i0 + 1] + tabWidth[i0 + 1]) - inset + if (toward > 0f) stretch else 0f).coerceAtMost(size.width - edge)
                    if (rr > l) drawRoundRect(indicatorColor, topLeft = Offset(l, edge), size = Size(rr - l, size.height - 2 * edge), cornerRadius = CornerRadius(24.dp.toPx()))
                }
            }
    ) {
        val labelStyle = MaterialTheme.typography.labelMedium
        val measurer = rememberTextMeasurer()
        val labelWidths = remember(measurer, labelStyle, density) {
            tabs.map { measurer.measure(it.label, labelStyle.copy(fontWeight = FontWeight.SemiBold), maxLines = 1).size.width.toFloat() }
        }
        val share = { i: Int -> (1f - abs(shown().coerceIn(0f, tabs.size - 1f) - i)).coerceIn(0f, 1f) }
        Layout(
            content = {
                tabs.forEachIndexed { i, tab ->
                    PillTabItem(
                        tab,
                        selected = i == selected,
                        // While dragged, the tab under the finger shows as the selected one does.
                        lit = if (dragging) i == nearest else i == selected,
                        share = { share(i) },
                        largeText = largeText,
                        onClick = {
                            // A tap while a drag is settling takes over from it.
                            expectedSelected = i
                            dragJob?.cancel()
                            dragJob = null
                            settling?.cancel()
                            settling = null
                            dragging = false
                            dragVelocity = 0f
                            scope.launch { lift.animateTo(0f, Springs.spatial()) }
                            onSelect(i)
                        }
                    )
                }
            },
            modifier = Modifier.fillMaxSize().padding(6.dp).selectableGroup()
        ) { measurables, constraints ->
            val n = measurables.size
            val total = constraints.maxWidth.toFloat()
            val widths = FloatArray(n) { total / n }
            if (largeText) {
                // The selected tab is as wide as its icon, label and 18dp each side; the others share the rest.
                val f = FloatArray(n) { share(it) }
                val full = FloatArray(n) { (24.dp + 8.dp + 36.dp).toPx() + labelWidths[it] }
                var fixed = 0f
                var free = 0f
                for (i in 0 until n) {
                    fixed += f[i] * full[i]
                    free += 1f - f[i]
                }
                val rest = ((total - fixed) / free.coerceAtLeast(0.001f)).coerceAtLeast(48.dp.toPx())
                for (i in 0 until n) widths[i] = f[i] * full[i] + (1f - f[i]) * rest
                val sum = widths.sum()
                if (sum > total) for (i in 0 until n) widths[i] *= total / sum
            }
            var x = 0f
            val placeables = measurables.mapIndexed { i, m ->
                val wPx = widths[i].roundToInt().coerceAtLeast(0)
                tabLeft[i] = x
                tabWidth[i] = widths[i]
                x += widths[i]
                m.measure(Constraints.fixed(wPx, constraints.maxHeight))
            }
            layout(constraints.maxWidth, constraints.maxHeight) {
                placeables.forEachIndexed { i, p -> p.place(tabLeft[i].roundToInt(), 0) }
            }
        }
    }
}

/**
 * One tab: icon over label (or beside it at large text). Its icon turns onPrimaryContainer and its label onSurface as
 * the indicator arrives ([share], read while drawing), from onSurfaceVariant; its icon is filled and its label bold
 * while it is the selected tab. A tap plays the app's one vibration, on touch down and again as the tab opens, as every
 * button in the app does.
 */
@Composable
private fun PillTabItem(tab: PillTab, selected: Boolean, lit: Boolean, share: () -> Float, largeText: Boolean, onClick: () -> Unit) {
    val scheme = MaterialTheme.colorScheme
    val idle = scheme.onSurfaceVariant
    val iconOn = scheme.onPrimaryContainer
    val labelOn = scheme.onSurface
    val tick = rememberTick()
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val focused by interactions.collectIsFocusedAsState()
    val hovered by interactions.collectIsHoveredAsState()
    LaunchedEffect(pressed) { if (pressed) tick() }
    val hoverTint = scheme.onSurface.copy(alpha = 0.08f)
    val weight = if (lit) FontWeight.Bold else FontWeight.Medium
    val currentShare by rememberUpdatedState(share)
    val shareBucket by remember {
        derivedStateOf {
            val f = currentShare()
            when {
                f <= 0f -> 0
                f >= 1f -> 2
                else -> 1
            }
        }
    }
    val iconTint = when (shareBucket) {
        0 -> idle
        2 -> iconOn
        else -> Color.Black
    }
    val labelColor = when (shareBucket) {
        0 -> idle
        2 -> labelOn
        else -> Color.Black
    }
    // At rest (0 or 1), pass the solid color directly to avoid persistent offscreen layers;
    // while animating between tabs (0 < frac < 1), tint in the draw phase without recomposing.
    fun Modifier.tint(on: Color): Modifier = if (shareBucket == 1) {
        graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithContent {
                drawContent()
                drawRect(lerp(idle, on, currentShare()), blendMode = BlendMode.SrcIn)
            }
    } else {
        this
    }
    Box(
        Modifier
            .fillMaxSize()
            // Its name, whether its label shows or not: at large text only the selected tab shows its label, and a
            // label cut to nothing gave TalkBack nothing to say.
            .semantics(mergeDescendants = true) { contentDescription = tab.label }
            .selectable(selected = selected, interactionSource = interactions, indication = null, role = Role.Tab) {
                tick()
                onClick()
            },
        contentAlignment = Alignment.Center
    ) {
        // A keyboard's focus shows as the ring the rest of the app draws, a mouse pointer over it as a light tint,
        // both inside the pill's own outline.
        Box(
            Modifier
                .matchParentSize()
                .padding(3.dp)
                .drawBehind { if (hovered) drawRoundRect(hoverTint, cornerRadius = androidx.compose.ui.geometry.CornerRadius(size.height / 2f)) }
                .focusRing(CircleShape) { focused }
        )
        val icon = if (lit) tab.selectedIcon else tab.icon
        if (!largeText) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(24.dp).tint(iconOn))
                Spacer(Modifier.height(4.dp))
                Text(tab.label, style = MaterialTheme.typography.labelMedium, fontWeight = weight, color = labelColor, maxLines = 1, softWrap = false, modifier = Modifier.tint(labelOn))
            }
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(icon, contentDescription = null, tint = iconTint, modifier = Modifier.size(24.dp).tint(iconOn))
                Text(
                    tab.label,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = labelColor,
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .tint(labelOn)
                        // As wide as the share of the label shown, after an 8dp gap; the rest is cut off.
                        .clipToBounds()
                        .layout { m, c ->
                            val p = m.measure(c.copy(minWidth = 0, maxWidth = Constraints.Infinity))
                            val gap = 8.dp.roundToPx()
                            val w = ((gap + p.width) * currentShare()).roundToInt()
                            layout(w, p.height) { p.place(gap, 0) }
                        }
                )
            }
        }
    }
}
