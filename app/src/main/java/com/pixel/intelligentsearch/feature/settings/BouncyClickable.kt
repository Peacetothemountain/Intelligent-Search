package com.pixel.intelligentsearch.feature.settings

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.ui.ClickDebouncer
import com.pixel.intelligentsearch.core.ui.expressive.expressivePress
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * Material 3 Expressive Tactile Bouncy Clickable.
 *
 * Pressing morphs the control's shape as Android 17's Material 3 Expressive controls do ([expressivePress]),
 * touch-down tactile ticks, click completion feedback, shape clipping, and debouncing.
 * Conforms to Android 17 (Canary ZP11) explicit spring damping and stiffness specifications.
 *
 * A tap also shows the theme's ripple ([LocalIndication], a bounded Material ripple), clipped to [shape] when one is
 * given and otherwise to the control's bounds. Focused from a keyboard, the control draws a focus ring along the same
 * outline. Haptics are this modifier's own: a tick on touch down and one haptic per click or long press, so the
 * system's long-press haptic is turned off. [role] is what TalkBack announces; a radio option passes
 * [Role.RadioButton] and sets its selected state in semantics itself. [onClickLabel] is what TalkBack says a
 * double tap will do, where the control's name alone doesn't make that clear.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.bouncyClickable(
    shape: Any? = null,
    interactionSource: MutableInteractionSource? = null,
    role: Role = Role.Button,
    onLongClick: (() -> Unit)? = null,
    onClickLabel: String? = null,
    onClick: () -> Unit
): Modifier = composed {
    val effectiveInteractionSource = interactionSource ?: remember { MutableInteractionSource() }
    val isFocused = remember(effectiveInteractionSource) { mutableStateOf(false) }
    val focusVisible = remember(isFocused) { { isFocused.value } }
    val indication = LocalIndication.current
    val focusRingColor = MaterialTheme.colorScheme.secondary
    val outlineShape = shape as? Shape ?: RectangleShape

    val context = LocalContext.current
    val view = LocalView.current
    val currentView by rememberUpdatedState(view)
    val sensoryEngine = remember(context) { TactileSonicEngine.get(context) }

    // Single collector handles both keyboard focus ring visibility and press-down haptic tick without extra
    // coroutines or global snapshotFlow observers.
    LaunchedEffect(effectiveInteractionSource, sensoryEngine) {
        var pressCount = 0
        var focusCount = 0
        var tickJob: Job? = null
        effectiveInteractionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    if (pressCount++ == 0) {
                        tickJob?.cancel()
                        tickJob = launch {
                            yield()
                            if (pressCount > 0) sensoryEngine.tick(currentView)
                        }
                    }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    pressCount = (pressCount - 1).coerceAtLeast(0)
                    if (pressCount == 0) {
                        tickJob?.cancel()
                        tickJob = null
                    }
                }
                is FocusInteraction.Focus -> {
                    if (focusCount++ == 0) isFocused.value = true
                }
                is FocusInteraction.Unfocus -> {
                    focusCount = (focusCount - 1).coerceAtLeast(0)
                    if (focusCount == 0) isFocused.value = false
                }
            }
        }
    }

    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongClick by rememberUpdatedState(onLongClick)

    val clickAction = remember(view, sensoryEngine, effectiveInteractionSource) {
        {
            if (ClickDebouncer.canClick(120L, effectiveInteractionSource)) {
                sensoryEngine.click(view)
                currentOnClick()
            }
        }
    }

    val longClickAction: (() -> Unit)? = remember(view, sensoryEngine, onLongClick != null, effectiveInteractionSource) {
        if (onLongClick != null) {
            {
                if (ClickDebouncer.canClick(120L, effectiveInteractionSource)) {
                    sensoryEngine.click(view)
                    currentOnLongClick?.invoke()
                }
            }
        } else null
    }

    this
        .minimumInteractiveComponentSize()
        // Android 17's press: the control's shape morphs on the fast spatial spring instead of shrinking.
        .expressivePress(effectiveInteractionSource, shape as? Shape)
        // Ahead of the clickable, so the ring is drawn over the ripple's focus layer rather than under it.
        .focusRingWithColor(focusRingColor, outlineShape, focusVisible)
        .combinedClickable(
            role = role,
            onClickLabel = onClickLabel,
            interactionSource = effectiveInteractionSource,
            indication = indication,
            onLongClick = longClickAction,
            // longClickAction plays the long press's one haptic.
            hapticFeedbackEnabled = false,
            onClick = clickAction
        )
}

/** The width of [bouncyClickable]'s keyboard focus ring. */
internal val FOCUS_RING_WIDTH = 3.dp

private fun Modifier.focusRingWithColor(
    focusRingColor: Color,
    shape: Shape = RectangleShape,
    visible: () -> Boolean
): Modifier = this then FocusRingElement(focusRingColor, shape, visible)

private data class FocusRingElement(
    val focusRingColor: Color,
    val shape: Shape,
    val visible: () -> Boolean
) : ModifierNodeElement<FocusRingNode>() {
    override fun create(): FocusRingNode = FocusRingNode(focusRingColor, shape, visible)

    override fun update(node: FocusRingNode) {
        node.update(focusRingColor, shape, visible)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "focusRing"
        properties["focusRingColor"] = focusRingColor
        properties["shape"] = shape
    }
}

private class FocusRingNode(
    private var focusRingColor: Color,
    private var shape: Shape,
    private var visible: () -> Boolean
) : Modifier.Node(), DrawModifierNode {

    private var cachedSize: Size = Size.Unspecified
    private var cachedLayoutDirection: LayoutDirection? = null
    private var cachedDensity: Float = Float.NaN
    private var cachedFontScale: Float = Float.NaN
    private var cachedShape: Shape? = null
    private var cachedRingWidth: Float = 0f
    private var cachedOutline: Outline? = null
    private var cachedStroke: Stroke? = null

    fun update(
        focusRingColor: Color,
        shape: Shape,
        visible: () -> Boolean
    ) {
        val colorChanged = this.focusRingColor != focusRingColor
        val shapeChanged = this.shape != shape
        val visibleChanged = this.visible != visible
        this.focusRingColor = focusRingColor
        this.shape = shape
        this.visible = visible
        if (shapeChanged) {
            cachedOutline = null
            cachedShape = null
        }
        if (colorChanged || shapeChanged || visibleChanged) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (!visible()) return

        val ringWidth = if (cachedDensity == density && cachedStroke != null) {
            cachedRingWidth
        } else {
            FOCUS_RING_WIDTH.toPx().also {
                cachedRingWidth = it
                cachedStroke = Stroke(width = it)
            }
        }

        val outline = cachedOutline?.takeIf {
            cachedSize == size &&
                cachedLayoutDirection == layoutDirection &&
                cachedDensity == density &&
                cachedFontScale == fontScale &&
                cachedShape == shape
        } ?: run {
            // Inset by half the stroke so the whole ring stays inside the (possibly clipped) bounds.
            val inner = Size(
                (size.width - ringWidth).coerceAtLeast(0f),
                (size.height - ringWidth).coerceAtLeast(0f)
            )
            shape.createOutline(inner, layoutDirection, this).also {
                cachedSize = size
                cachedLayoutDirection = layoutDirection
                cachedDensity = density
                cachedFontScale = fontScale
                cachedShape = shape
                cachedOutline = it
            }
        }

        val stroke = cachedStroke ?: Stroke(width = ringWidth).also { cachedStroke = it }
        val half = ringWidth / 2f
        translate(half, half) {
            drawOutline(outline = outline, color = focusRingColor, style = stroke)
        }
    }
}

/**
 * The keyboard focus ring: a [FOCUS_RING_WIDTH] line in the theme's secondary colour along [shape], drawn over the
 * content while [visible] says so. [bouncyClickable] draws it for real focus; the search overlay draws it on the
 * result the arrow keys highlight, so both look the same. [visible] is read only while drawing, so the ring comes and
 * goes without recomposing; its outline and stroke are made once per size, not on every frame.
 */
fun Modifier.focusRing(shape: Shape = RectangleShape, visible: () -> Boolean): Modifier = composed {
    focusRingWithColor(MaterialTheme.colorScheme.secondary, shape, visible)
}

/**
 * Material 3 Expressive Row Clickable.
 * Features bounded ripple, Android 17's press shape morph ([expressivePress]) and the app's haptics.
 * Conforms to Android 17 (Canary ZP11) explicit spring damping and stiffness specifications.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.expressiveRowClickable(
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier = composed {
    val effectiveInteractionSource = remember { MutableInteractionSource() }
    val isFocused = remember(effectiveInteractionSource) { mutableStateOf(false) }
    val focusVisible = remember(isFocused) { { isFocused.value } }
    val focusRingColor = MaterialTheme.colorScheme.secondary
    val rowRipple = remember { androidx.compose.material3.ripple() }

    val context = LocalContext.current
    val view = LocalView.current
    val currentView by rememberUpdatedState(view)
    val sensoryEngine = remember(context) { TactileSonicEngine.get(context) }

    LaunchedEffect(effectiveInteractionSource, sensoryEngine) {
        var pressCount = 0
        var focusCount = 0
        var tickJob: Job? = null
        effectiveInteractionSource.interactions.collect { interaction ->
            when (interaction) {
                is PressInteraction.Press -> {
                    if (pressCount++ == 0) {
                        tickJob?.cancel()
                        tickJob = launch {
                            yield()
                            if (pressCount > 0) sensoryEngine.tick(currentView)
                        }
                    }
                }
                is PressInteraction.Release, is PressInteraction.Cancel -> {
                    pressCount = (pressCount - 1).coerceAtLeast(0)
                    if (pressCount == 0) {
                        tickJob?.cancel()
                        tickJob = null
                    }
                }
                is FocusInteraction.Focus -> {
                    if (focusCount++ == 0) isFocused.value = true
                }
                is FocusInteraction.Unfocus -> {
                    focusCount = (focusCount - 1).coerceAtLeast(0)
                    if (focusCount == 0) isFocused.value = false
                }
            }
        }
    }

    val currentOnClick by rememberUpdatedState(onClick)
    val currentOnLongClick by rememberUpdatedState(onLongClick)

    val clickAction = remember(view, sensoryEngine, effectiveInteractionSource) {
        {
            if (ClickDebouncer.canClick(180L, effectiveInteractionSource)) {
                sensoryEngine.click(view)
                currentOnClick()
            }
        }
    }

    val longClickAction: (() -> Unit)? = remember(view, sensoryEngine, onLongClick != null, effectiveInteractionSource) {
        if (onLongClick != null) {
            {
                if (ClickDebouncer.canClick(180L, effectiveInteractionSource)) {
                    sensoryEngine.click(view)
                    currentOnLongClick?.invoke()
                }
            }
        } else null
    }

    this
        .minimumInteractiveComponentSize()
        .expressivePress(effectiveInteractionSource)
        .focusRingWithColor(focusRingColor, RectangleShape, focusVisible)
        .combinedClickable(
            role = Role.Button,
            interactionSource = effectiveInteractionSource,
            indication = rowRipple,
            hapticFeedbackEnabled = false,
            onLongClick = longClickAction,
            onClick = clickAction
        )
}

/**
 * Lets a keyboard reorder a row the user otherwise drags (WCAG 2.1.1): while the row or something in it has focus,
 * Ctrl+Up and Ctrl+Down call [up] and [down] (null at the list's ends) and Delete calls [remove]. It goes before the
 * row's own clickable; a row with nothing in it that takes focus passes [ownFocus], its outline, and takes focus
 * itself, with the focus ring along it.
 */
fun Modifier.reorderKeys(up: (() -> Unit)?, down: (() -> Unit)?, remove: (() -> Unit)? = null, ownFocus: Shape? = null): Modifier {
    val keys = onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
        val act = when {
            event.isCtrlPressed && event.key == Key.DirectionUp -> up
            event.isCtrlPressed && event.key == Key.DirectionDown -> down
            event.key == Key.Delete -> remove
            else -> null
        } ?: return@onKeyEvent false
        act()
        true
    }
    if (ownFocus == null) return keys
    return keys.composed {
        val focused = remember { mutableStateOf(false) }
        val focusVisible = remember(focused) { { focused.value } }
        val focusRingColor = MaterialTheme.colorScheme.secondary
        onFocusChanged { focused.value = it.isFocused }.focusRingWithColor(focusRingColor, ownFocus, focusVisible).focusable()
    }
}
