package com.pixel.intelligentsearch.feature.tabs.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.spring
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.CornerSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.IntrinsicMeasurable
import androidx.compose.ui.layout.IntrinsicMeasureScope
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasurePolicy
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateLayer
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.isAnimationsEnabledNow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

// The controls every tab shares, so Settings, Gallery and Wellbeing press, vibrate, move and read as one app.

/**
 * The M3 Expressive springs everything moves on (Intelligent Search's ExpressiveMotionTokens). Spatial ones overshoot
 * a touch; effects ones don't. Nothing in the preview moves on a timed curve, and nothing fades.
 */
internal object Springs {
    /** Spatial default: pages, the pill, sheets, cards opening and closing. */
    fun <T> spatial(visibilityThreshold: T? = null): SpringSpec<T> = spring(0.8f, 380f, visibilityThreshold)

    /** Fast spatial: indicators, a press's shape morph. */
    fun <T> fast(visibilityThreshold: T? = null): SpringSpec<T> = spring(0.6f, 800f, visibilityThreshold)

    /** Effects (colors, no overshoot). */
    fun <T> effects(visibilityThreshold: T? = null): SpringSpec<T> = spring(1f, 1600f, visibilityThreshold)

    /** Shape morphs. */
    fun <T> morph(visibilityThreshold: T? = null): SpringSpec<T> = spring(0.74f, 420f, visibilityThreshold)
    fun <T> bouncy(visibilityThreshold: T? = null): SpringSpec<T> = spring(0.68f, 460f, visibilityThreshold)

    /** Critically damped: things leaving or settling without a bounce (a snackbar going, a card closing up). */
    fun <T> damped(visibilityThreshold: T? = null): SpringSpec<T> = spring(1f, 700f, visibilityThreshold)
}

/**
 * Whether animations are on (Settings > Accessibility > Remove animations off), following changes as they happen, as
 * the app's ReducedMotion.kt does. With them off the glow stands still and presses don't morph.
 */
@Composable
internal fun rememberAnimationsEnabled(): State<Boolean> = com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled()

/**
 * The app's button behavior, the one every tappable thing in every tab uses (Intelligent Search's bouncyClickable): the
 * theme's ripple, Android 17's Material 3 Expressive press ([expressivePress]) on [shape], and the app's one vibration
 * ([rememberTick]) on touch down and again when the tap lands.
 *
 * [shape] is the control's resting shape: content after this modifier is clipped to it. Null is a square-cornered row
 * whose corners round while held.
 */
internal fun Modifier.bouncyClickable(
    shape: Shape? = null,
    enabled: Boolean = true,
    role: Role = Role.Button,
    onClickLabel: String? = null,
    ripple: Boolean = true,
    onClick: () -> Unit
): Modifier = composed {
    val interactions = remember { MutableInteractionSource() }
    val tick = rememberTick()
    val currentOnClick by rememberUpdatedState(onClick)
    this
        .expressivePress(interactions, shape, enabled, onPressDown = tick)
        .clickable(
            interactionSource = interactions,
            indication = if (ripple) ripple() else null,
            enabled = enabled,
            role = role,
            onClickLabel = onClickLabel,
            onClick = {
                tick()
                currentOnClick()
            }
        )
}

/**
 * The press of Material 3 1.5 Expressive controls: nothing shrinks; a rounded control's corners morph toward its
 * expressive pressed radius (tightening 60%, e.g. 20dp pill -> 8dp rounded square as in [ButtonDefaults.shapes]) on
 * the fast spatial spring while held and spring back on release, and a square-cornered row rounds its corners so its
 * pressed highlight reads as a rounded key. With animations off the shape simply stays at rest.
 *
 * Implemented as a [Modifier.Node] with lazy [Animatable] allocation and optional [onPressDown] callback so idle
 * controls allocate zero animation state, zero nested [Modifier.composed] subcompositions, and a single interaction
 * collector for both shape morph and press-down haptic tick.
 */
internal fun Modifier.expressivePress(
    interactionSource: InteractionSource,
    rest: Shape?,
    enabled: Boolean = true,
    onPressDown: (() -> Unit)? = null
): Modifier = this then ExpressivePressElement(interactionSource, rest, enabled, onPressDown)

private data class ExpressivePressElement(
    val interactionSource: InteractionSource,
    val rest: Shape?,
    val enabled: Boolean,
    val onPressDown: (() -> Unit)?
) : ModifierNodeElement<ExpressivePressNode>() {
    override fun create(): ExpressivePressNode = ExpressivePressNode(interactionSource, rest, enabled, onPressDown)

    override fun update(node: ExpressivePressNode) {
        node.update(interactionSource, rest, enabled, onPressDown)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "expressivePress"
        properties["rest"] = rest
        properties["enabled"] = enabled
    }
}

private class ExpressivePressNode(
    private var interactionSource: InteractionSource,
    private var rest: Shape?,
    private var enabled: Boolean,
    private var onPressDown: (() -> Unit)?
) : Modifier.Node(), LayoutModifierNode, CompositionLocalConsumerModifierNode {

    private var collectJob: Job? = null
    private var animJob: Job? = null
    private var progressAnim: Animatable<Float, AnimationVector1D>? = null
    private var currentProgress: Float = 0f
    private var isPressed: Boolean = false

    override fun onAttach() {
        startCollecting()
    }

    override fun onDetach() {
        collectJob?.cancel()
        collectJob = null
        animJob?.cancel()
        animJob = null
        progressAnim = null
        currentProgress = 0f
        isPressed = false
    }

    fun update(newSource: InteractionSource, newRest: Shape?, newEnabled: Boolean, newOnPressDown: (() -> Unit)?) {
        val sourceChanged = interactionSource !== newSource
        val restChanged = rest != newRest
        val enabledChanged = enabled != newEnabled
        interactionSource = newSource
        rest = newRest
        enabled = newEnabled
        onPressDown = newOnPressDown
        if (sourceChanged && isAttached) {
            isPressed = false
            startCollecting()
            animateToTarget(0f)
        } else if (enabledChanged && !newEnabled && isAttached) {
            animateToTarget(0f)
        }
        if (restChanged) invalidateLayer()
    }

    private fun startCollecting() {
        collectJob?.cancel()
        val source = interactionSource
        collectJob = coroutineScope.launch {
            var pressCount = 0
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> pressCount++
                    is PressInteraction.Release, is PressInteraction.Cancel -> pressCount = (pressCount - 1).coerceAtLeast(0)
                    else -> return@collect
                }
                val nowPressed = pressCount > 0
                if (nowPressed != isPressed) {
                    isPressed = nowPressed
                    if (nowPressed && enabled) {
                        onPressDown?.invoke()
                    }
                    val animate = nowPressed && enabled && isAnimationsEnabledNow(currentValueOf(LocalContext).contentResolver)
                    animateToTarget(if (animate) 1f else 0f)
                }
            }
        }
    }

    private fun animateToTarget(target: Float) {
        if (target == 0f && currentProgress == 0f && animJob == null) return
        val anim = progressAnim ?: Animatable(currentProgress).also { progressAnim = it }
        animJob?.cancel()
        animJob = coroutineScope.launch {
            val spec = if (target > 0f) Springs.fast<Float>() else Springs.spatial<Float>()
            anim.animateTo(target, spec) {
                currentProgress = value
                invalidateLayer()
            }
            currentProgress = anim.value
            invalidateLayer()
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val p = currentProgress
                val restShape = rest ?: RectangleShape
                shape = if (p == 0f) restShape else PressedShape(restShape, p)
                clip = rest != null || p != 0f
            }
        }
    }
}

private data class PressedShape(private val rest: Shape, private val progress: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val maxR = minOf(size.width, size.height) / 2f
        if (rest is CornerBasedShape) {
            val keep = (1f - 0.55f * progress).coerceIn(0.25f, 1.2f)
            fun r(c: CornerSize) = CornerRadius((c.toPx(size, density) * keep).coerceIn(0f, maxR))
            val ltr = layoutDirection == LayoutDirection.Ltr
            val topStart = r(rest.topStart)
            val topEnd = r(rest.topEnd)
            val bottomEnd = r(rest.bottomEnd)
            val bottomStart = r(rest.bottomStart)
            return Outline.Rounded(
                RoundRect(
                    left = 0f,
                    top = 0f,
                    right = size.width,
                    bottom = size.height,
                    topLeftCornerRadius = if (ltr) topStart else topEnd,
                    topRightCornerRadius = if (ltr) topEnd else topStart,
                    bottomRightCornerRadius = if (ltr) bottomEnd else bottomStart,
                    bottomLeftCornerRadius = if (ltr) bottomStart else bottomEnd
                )
            )
        }
        if (rest == RectangleShape) {
            val c = CornerRadius((with(density) { 20.dp.toPx() } * progress.coerceIn(0f, 1.2f)).coerceIn(0f, maxR))
            return Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, c, c, c, c))
        }
        return rest.createOutline(size, layoutDirection, density)
    }
}

/** The buttons' kinds: M3's filled, tonal, text and outlined. */
internal enum class ButtonKind { Filled, Tonal, Text, Outlined }

/**
 * The preview's button, the same in every tab: M3 Expressive, fully round, 40 dp in a 48 dp touch target ([tall]: 56
 * dp), filled, tonal, text or outlined, with an optional icon before or after its label.
 */
@Composable
internal fun PreviewButton(
    text: String,
    kind: ButtonKind,
    modifier: Modifier = Modifier,
    tall: Boolean = false,
    icon: ImageVector? = null,
    trailingIcon: ImageVector? = null,
    container: Color? = null,
    content: Color? = null,
    textStyle: TextStyle? = null,
    contentDescription: String? = null,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val scheme = MaterialTheme.colorScheme
    val bg = container ?: when (kind) {
        ButtonKind.Filled -> scheme.primary
        ButtonKind.Tonal -> scheme.secondaryContainer
        ButtonKind.Text, ButtonKind.Outlined -> Color.Transparent
    }
    val fg = content ?: when (kind) {
        ButtonKind.Filled -> scheme.onPrimary
        ButtonKind.Tonal -> scheme.onSecondaryContainer
        ButtonKind.Text, ButtonKind.Outlined -> scheme.primary
    }
    val h = if (tall) 56.dp else 40.dp
    val minHitHeight = if (tall) 56.dp else 48.dp
    val minWidth = if (kind == ButtonKind.Text) 48.dp else 76.dp
    val shape = remember(h) { RoundedCornerShape(h / 2) }
    val interactions = remember { MutableInteractionSource() }
    val tick = rememberTick()
    val currentOnClick by rememberUpdatedState(onClick)
    // Measure the visual pill with incoming width constraints (preserving fillMaxWidth() and SheetButtonGroup's
    // fixedWidth) while keeping visual height at `h` centered inside the `minHitHeight` (48 dp+) clickable target.
    val hitTargetPolicy = remember(minHitHeight) {
        object : MeasurePolicy {
            override fun MeasureScope.measure(measurables: List<Measurable>, constraints: Constraints): MeasureResult {
                val pill = measurables.first().measure(constraints.copy(minHeight = 0))
                val targetHeight = maxOf(pill.height, minHitHeight.roundToPx()).coerceIn(constraints.minHeight, constraints.maxHeight)
                return layout(pill.width, targetHeight) {
                    pill.placeRelative(0, (targetHeight - pill.height) / 2)
                }
            }

            override fun IntrinsicMeasureScope.minIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
                measurables.firstOrNull()?.minIntrinsicWidth(height) ?: 0

            override fun IntrinsicMeasureScope.maxIntrinsicWidth(measurables: List<IntrinsicMeasurable>, height: Int): Int =
                measurables.firstOrNull()?.maxIntrinsicWidth(height) ?: 0

            override fun IntrinsicMeasureScope.minIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
                maxOf(measurables.firstOrNull()?.minIntrinsicHeight(width) ?: 0, minHitHeight.roundToPx())

            override fun IntrinsicMeasureScope.maxIntrinsicHeight(measurables: List<IntrinsicMeasurable>, width: Int): Int =
                maxOf(measurables.firstOrNull()?.maxIntrinsicHeight(width) ?: 0, minHitHeight.roundToPx())
        }
    }
    Layout(
        modifier = modifier
            .clickable(
                interactionSource = interactions,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    tick()
                    currentOnClick()
                }
            )
            .then(if (contentDescription != null) Modifier.semantics(mergeDescendants = true) { this.contentDescription = contentDescription } else Modifier),
        measurePolicy = hitTargetPolicy,
        content = {
            Box(
                Modifier
                    .defaultMinSize(minWidth = minWidth, minHeight = h)
                    .expressivePress(interactions, shape, enabled, onPressDown = tick)
                    .indication(interactions, ripple())
                    .background(bg)
                    .then(if (kind == ButtonKind.Outlined) Modifier.border(1.dp, scheme.outlineVariant, shape) else Modifier)
                    .padding(horizontal = if (kind == ButtonKind.Text) 12.dp else if (tall) 24.dp else 18.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center
            ) {
                val tint = if (enabled) fg else fg.copy(alpha = 0.38f)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (icon != null) Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
                    Text(
                        text,
                        color = tint,
                        style = textStyle ?: if (tall) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelLarge,
                        fontWeight = if (textStyle != null) null else if (kind == ButtonKind.Filled && tall) FontWeight.Bold else FontWeight.Medium,
                        textAlign = TextAlign.Center
                    )
                    if (trailingIcon != null) Icon(trailingIcon, null, tint = tint, modifier = Modifier.size(18.dp))
                }
            }
        }
    )
}

/**
 * An icon button, the same in every tab and in every top bar: [size] (40 dp) round in a 48 dp target, the icon at 24
 * dp in on-surface-variant (a top bar passes its own content color), its corners tightening while pressed.
 */
@Composable
internal fun PreviewIconButton(
    icon: ImageVector,
    contentDescription: String,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    container: Color = Color.Transparent,
    size: Dp = 40.dp,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    val shape = remember(size) { RoundedCornerShape(size / 2) }
    val interactions = remember { MutableInteractionSource() }
    val tick = rememberTick()
    val currentOnClick by rememberUpdatedState(onClick)
    Box(
        modifier
            .size(maxOf(size, 48.dp))
            .clickable(
                interactionSource = interactions,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = {
                    tick()
                    currentOnClick()
                }
            )
            .semantics { this.contentDescription = contentDescription },
        contentAlignment = Alignment.Center
    ) {
        Box(
            Modifier
                .size(size)
                .expressivePress(interactions, shape, enabled, onPressDown = tick)
                .indication(interactions, ripple())
                .background(container),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, null, tint = if (enabled) tint else tint.copy(alpha = 0.38f), modifier = Modifier.size(24.dp))
        }
    }
}
