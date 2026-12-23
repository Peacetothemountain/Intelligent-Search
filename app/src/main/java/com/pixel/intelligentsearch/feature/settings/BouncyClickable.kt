package com.pixel.intelligentsearch.feature.settings

import android.content.Context
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.ripple
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusEventModifierNode
import androidx.compose.ui.focus.FocusState
import androidx.compose.ui.geometry.Size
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
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.haptics.TactileSonicEngine
import com.pixel.intelligentsearch.core.ui.ClickDebouncer
import com.pixel.intelligentsearch.core.ui.expressive.ExpressivePressNode

/** Shared bounded Material 3 ripple factory used by [expressiveRowClickable] without per-item allocation. */
private val ROW_RIPPLE: IndicationNodeFactory = ripple()

/**
 * Material 3 Expressive Tactile Bouncy Clickable.
 *
 * Pressing morphs the control's shape as Android 17's Material 3 Expressive controls do ([ExpressivePressNode]),
 * touch-down tactile ticks, click completion feedback, shape clipping, and debouncing.
 * Conforms to Android 17 (Canary ZP11) explicit spring damping and stiffness specifications.
 *
 * Implemented directly via [ModifierNodeElement] + [DelegatingNode] (zero `Modifier.composed` subcompositions and
 * a single interaction collector per clickable item).
 *
 * A tap also shows the theme's ripple (`LocalIndication`, a bounded Material ripple), clipped to [shape] when one is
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
    onLongClickLabel: String? = null,
    onClick: () -> Unit
): Modifier {
    val resolvedShape = shape as? Shape
    val outlineShape = resolvedShape ?: RectangleShape
    return this
        .minimumInteractiveComponentSize()
        // Ahead of the clickable, so the ring is drawn over the ripple's focus layer rather than under it.
        .then(FocusRingOnFocusElement(outlineShape))
        .then(
            BouncyClickableElement(
                shape = resolvedShape,
                interactionSource = interactionSource,
                role = role,
                onClickLabel = onClickLabel,
                onLongClickLabel = onLongClickLabel,
                onLongClick = onLongClick,
                onClick = onClick,
                debounceMs = 120L,
                indication = null
            )
        )
}

/**
 * Material 3 Expressive Row Clickable.
 * Features bounded ripple, Android 17's press shape morph ([ExpressivePressNode]) and the app's haptics.
 * Conforms to Android 17 (Canary ZP11) explicit spring damping and stiffness specifications.
 */
@OptIn(ExperimentalFoundationApi::class)
fun Modifier.expressiveRowClickable(
    onLongClick: (() -> Unit)? = null,
    onClick: () -> Unit
): Modifier = this
    .minimumInteractiveComponentSize()
    .then(FocusRingOnFocusElement(RectangleShape))
    .then(
        BouncyClickableElement(
            shape = null,
            interactionSource = null,
            role = Role.Button,
            onClickLabel = null,
            onLongClickLabel = null,
            onLongClick = onLongClick,
            onClick = onClick,
            debounceMs = 180L,
            indication = ROW_RIPPLE
        )
    )

private data class BouncyClickableElement(
    val shape: Shape?,
    val interactionSource: MutableInteractionSource?,
    val role: Role,
    val onClickLabel: String?,
    val onLongClickLabel: String?,
    val onLongClick: (() -> Unit)?,
    val onClick: () -> Unit,
    val debounceMs: Long,
    val indication: IndicationNodeFactory?
) : ModifierNodeElement<BouncyClickableNode>() {
    override fun create(): BouncyClickableNode = BouncyClickableNode(
        shape = shape,
        externalInteractionSource = interactionSource,
        role = role,
        onClickLabel = onClickLabel,
        onLongClickLabel = onLongClickLabel,
        onLongClick = onLongClick,
        onClick = onClick,
        debounceMs = debounceMs,
        indication = indication
    )

    override fun update(node: BouncyClickableNode) {
        node.update(
            shape = shape,
            interactionSource = interactionSource,
            role = role,
            onClickLabel = onClickLabel,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            onClick = onClick,
            debounceMs = debounceMs,
            indication = indication
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "bouncyClickable"
        properties["shape"] = shape
        properties["role"] = role
        properties["onClickLabel"] = onClickLabel
        properties["onLongClickLabel"] = onLongClickLabel
        properties["debounceMs"] = debounceMs
    }
}

private class BouncyClickableNode(
    private var shape: Shape?,
    private var externalInteractionSource: MutableInteractionSource?,
    private var role: Role,
    private var onClickLabel: String?,
    private var onLongClickLabel: String?,
    private var onLongClick: (() -> Unit)?,
    private var onClick: () -> Unit,
    private var debounceMs: Long,
    private var indication: IndicationNodeFactory?
) : DelegatingNode(), CompositionLocalConsumerModifierNode {

    private val internalInteractionSource = MutableInteractionSource()
    private val effectiveInteractionSource: MutableInteractionSource
        get() = externalInteractionSource ?: internalInteractionSource

    private var cachedEngineContext: Context? = null
    private var cachedSensoryEngine: TactileSonicEngine? = null

    private val clickAction: () -> Unit = { handleClick() }
    private val longClickAction: () -> Unit = { handleLongClick() }
    private val pressDownTickAction: () -> Unit = { handlePressDownTick() }

    private val expressivePressNode = delegate(
        ExpressivePressNode(
            interactionSource = effectiveInteractionSource,
            rest = shape,
            enabled = true,
            onPressDownTick = pressDownTickAction
        )
    )

    private val clickableNode: Modifier.Node = delegate(
        buildCombinedClickableElement(
            interactionSource = effectiveInteractionSource,
            indication = indication,
            role = role,
            onClickLabel = onClickLabel,
            onLongClickLabel = onLongClickLabel,
            onLongClick = if (onLongClick != null) longClickAction else null,
            onClick = clickAction
        ).create()
    )

    override fun onDetach() {
        cachedEngineContext = null
        cachedSensoryEngine = null
    }

    fun update(
        shape: Shape?,
        interactionSource: MutableInteractionSource?,
        role: Role,
        onClickLabel: String?,
        onLongClickLabel: String?,
        onLongClick: (() -> Unit)?,
        onClick: () -> Unit,
        debounceMs: Long,
        indication: IndicationNodeFactory?
    ) {
        val prevSource = effectiveInteractionSource
        val prevHasLongClick = this.onLongClick != null
        val clickableConfigChanged =
            this.externalInteractionSource !== interactionSource ||
                this.role != role ||
                this.onClickLabel != onClickLabel ||
                this.onLongClickLabel != onLongClickLabel ||
                prevHasLongClick != (onLongClick != null) ||
                this.indication != indication

        this.externalInteractionSource = interactionSource
        this.role = role
        this.onClickLabel = onClickLabel
        this.onLongClickLabel = onLongClickLabel
        this.onLongClick = onLongClick
        this.onClick = onClick
        this.debounceMs = debounceMs
        this.indication = indication

        val newSource = effectiveInteractionSource
        if (prevSource !== newSource || this.shape != shape) {
            this.shape = shape
            expressivePressNode.update(
                newSource = newSource,
                newRest = shape,
                newEnabled = true,
                newOnPressDownTick = pressDownTickAction
            )
        }
        if (clickableConfigChanged) {
            buildCombinedClickableElement(
                interactionSource = newSource,
                indication = indication,
                role = role,
                onClickLabel = onClickLabel,
                onLongClickLabel = onLongClickLabel,
                onLongClick = if (onLongClick != null) longClickAction else null,
                onClick = clickAction
            ).update(clickableNode)
        }
    }

    private fun sensoryEngineFor(context: Context): TactileSonicEngine {
        val cached = cachedSensoryEngine
        if (cached != null && cachedEngineContext === context) return cached
        return TactileSonicEngine.get(context).also {
            cachedEngineContext = context
            cachedSensoryEngine = it
        }
    }

    private fun handlePressDownTick() {
        if (!isAttached) return
        val context = currentValueOf(LocalContext)
        val view = currentValueOf(LocalView)
        sensoryEngineFor(context).tick(view)
    }

    private fun handleClick() {
        if (!isAttached) return
        if (ClickDebouncer.canClick(debounceMs, effectiveInteractionSource)) {
            val context = currentValueOf(LocalContext)
            val view = currentValueOf(LocalView)
            sensoryEngineFor(context).click(view)
            onClick()
        }
    }

    private fun handleLongClick() {
        if (!isAttached) return
        val action = onLongClick ?: return
        if (ClickDebouncer.canClick(debounceMs, effectiveInteractionSource)) {
            val context = currentValueOf(LocalContext)
            val view = currentValueOf(LocalView)
            sensoryEngineFor(context).click(view)
            action()
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
// Extracts Foundation's internal combinedClickable ModifierNodeElement so BouncyClickableNode can delegate
// to it directly without Modifier.composed; this is not a public Modifier chain factory.
@Suppress("UNCHECKED_CAST", "ModifierFactoryExtensionFunction", "ModifierFactoryReturnType")
private fun buildCombinedClickableElement(
    interactionSource: MutableInteractionSource,
    indication: IndicationNodeFactory?,
    role: Role,
    onClickLabel: String?,
    onLongClickLabel: String?,
    onLongClick: (() -> Unit)?,
    onClick: () -> Unit
): ModifierNodeElement<Modifier.Node> {
    val modifier = if (indication != null) {
        Modifier.combinedClickable(
            interactionSource = interactionSource,
            indication = indication,
            enabled = true,
            onClickLabel = onClickLabel,
            role = role,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            // longClickAction plays the long press's one haptic.
            hapticFeedbackEnabled = false,
            onClick = onClick
        )
    } else {
        Modifier.combinedClickable(
            enabled = true,
            onClickLabel = onClickLabel,
            role = role,
            onLongClickLabel = onLongClickLabel,
            onLongClick = onLongClick,
            // longClickAction plays the long press's one haptic.
            hapticFeedbackEnabled = false,
            interactionSource = interactionSource,
            onClick = onClick
        )
    }
    return modifier as ModifierNodeElement<Modifier.Node>
}

/** The width of [bouncyClickable]'s keyboard focus ring. */
internal val FOCUS_RING_WIDTH = 3.dp

private data class FocusRingOnFocusElement(
    val shape: Shape
) : ModifierNodeElement<FocusRingOnFocusNode>() {
    override fun create(): FocusRingOnFocusNode = FocusRingOnFocusNode(shape)

    override fun update(node: FocusRingOnFocusNode) {
        node.update(shape)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "focusRingOnFocus"
        properties["shape"] = shape
    }
}

private class FocusRingOnFocusNode(
    shape: Shape
) : DelegatingNode(), FocusEventModifierNode {
    private var isFocused = false
    private val ringNode = delegate(FocusRingNode(shape = shape, visible = { isFocused }))

    fun update(shape: Shape) {
        ringNode.update(shape)
    }

    override fun onFocusEvent(focusState: FocusState) {
        val nowFocused = focusState.isFocused
        if (isFocused != nowFocused) {
            isFocused = nowFocused
            ringNode.invalidateDraw()
        }
    }

    override fun onDetach() {
        isFocused = false
    }
}

private data class FocusRingElement(
    val shape: Shape,
    val visible: () -> Boolean
) : ModifierNodeElement<FocusRingNode>() {
    override fun create(): FocusRingNode = FocusRingNode(shape, visible)

    override fun update(node: FocusRingNode) {
        node.update(shape, visible)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "focusRing"
        properties["shape"] = shape
    }
}

private class FocusRingNode(
    private var shape: Shape,
    private var visible: () -> Boolean
) : Modifier.Node(), DrawModifierNode, CompositionLocalConsumerModifierNode {

    private var cachedSize: Size = Size.Unspecified
    private var cachedLayoutDirection: LayoutDirection? = null
    private var cachedDensity: Float = Float.NaN
    private var cachedFontScale: Float = Float.NaN
    private var cachedShape: Shape? = null
    private var cachedRingWidth: Float = 0f
    private var cachedOutline: Outline? = null
    private var cachedStroke: Stroke? = null

    fun update(
        shape: Shape,
        visible: () -> Boolean = this.visible
    ) {
        val shapeChanged = this.shape != shape
        val visibleChanged = this.visible != visible
        this.shape = shape
        this.visible = visible
        if (shapeChanged) {
            cachedOutline = null
            cachedShape = null
        }
        if (shapeChanged || visibleChanged) {
            invalidateDraw()
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        if (!visible()) return

        val focusRingColor = currentValueOf(MaterialTheme.LocalMaterialTheme).colorScheme.secondary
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

private class DerivedFocusRingElement(
    private val key1: Any?,
    private val key2: Any?,
    private val shape: Shape,
    private val visible: () -> Boolean
) : ModifierNodeElement<DerivedFocusRingNode>() {
    override fun create(): DerivedFocusRingNode = DerivedFocusRingNode(key1, key2, shape, visible)

    override fun update(node: DerivedFocusRingNode) {
        node.update(key1, key2, shape, visible)
    }

    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DerivedFocusRingElement) return false
        return key1 == other.key1 && key2 == other.key2 && shape == other.shape
    }

    override fun hashCode(): Int {
        var result = key1?.hashCode() ?: 0
        result = 31 * result + (key2?.hashCode() ?: 0)
        result = 31 * result + shape.hashCode()
        return result
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "derivedFocusRing"
        properties["key1"] = key1
        properties["key2"] = key2
        properties["shape"] = shape
    }
}

private class DerivedFocusRingNode(
    private var key1: Any?,
    private var key2: Any?,
    shape: Shape,
    visible: () -> Boolean
) : DelegatingNode() {
    private var derivedVisible: State<Boolean> = derivedStateOf(visible)
    private val ringNode = delegate(FocusRingNode(shape = shape, visible = { derivedVisible.value }))

    fun update(key1: Any?, key2: Any?, shape: Shape, visible: () -> Boolean) {
        val keysChanged = this.key1 != key1 || this.key2 != key2
        this.key1 = key1
        this.key2 = key2
        if (keysChanged) {
            derivedVisible = derivedStateOf(visible)
            ringNode.update(shape, visible = { derivedVisible.value })
        } else {
            ringNode.update(shape)
        }
    }
}

/**
 * The keyboard focus ring: a [FOCUS_RING_WIDTH] line in the theme's secondary colour along [shape], drawn over the
 * content while [visible] says so. [bouncyClickable] draws it for real focus; the search overlay draws it on the
 * result the arrow keys highlight, so both look the same. [visible] is read only while drawing, so the ring comes and
 * goes without recomposing; its outline and stroke are made once per size, not on every frame.
 */
fun Modifier.focusRing(shape: Shape = RectangleShape, visible: () -> Boolean): Modifier =
    this then FocusRingElement(shape, visible)

/**
 * Snapshot-state variant of [focusRing] backed by a node-owned [derivedStateOf] keyed on [key1] and [key2].
 * When shared state (such as a highlighted item key) changes, only nodes whose boolean result actually flips
 * invalidate their draw pass; unaffected rows neither recompose nor redraw.
 */
internal fun Modifier.derivedFocusRing(
    key1: Any?,
    key2: Any?,
    shape: Shape = RectangleShape,
    visible: () -> Boolean
): Modifier = this then DerivedFocusRingElement(key1, key2, shape, visible)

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
    return keys.then(FocusRingOnFocusElement(ownFocus)).focusable()
}
