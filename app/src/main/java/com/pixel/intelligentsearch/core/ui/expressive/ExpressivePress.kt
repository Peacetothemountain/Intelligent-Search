package com.pixel.intelligentsearch.core.ui.expressive

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.node.invalidateDraw
import androidx.compose.ui.node.invalidateLayer
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.pixel.intelligentsearch.core.ui.isAnimationsEnabledNow
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * The press of Android 17's Material 3 Expressive controls: nothing shrinks; the pressed control's shape morphs
 * instead, on the fast spatial spring (a touch of overshoot), and springs back on release. A rounded control's
 * corners tighten while held, as Quick Settings tiles and Expressive buttons do; a square-cornered row rounds its
 * corners, so its pressed highlight reads as a rounded key. Put it where the control used to clip to [rest], ahead of
 * its clickable, so the ripple and content follow the morph. With animations off the shape simply stays at rest.
 *
 * Implemented as a [Modifier.Node] with lazy [Animatable] allocation: idle controls allocate zero animation state,
 * zero [Modifier.composed] subcompositions, and zero system listeners.
 */
fun Modifier.expressivePress(
    interactionSource: InteractionSource,
    rest: Shape? = null,
    enabled: Boolean = true,
    onPressDownTick: (() -> Unit)? = null,
    shadowElevation: (() -> Dp)? = null,
    borderWidth: Dp = 0.dp,
    borderColor: (() -> Color)? = null
): Modifier = this then ExpressivePressElement(
    interactionSource = interactionSource,
    rest = rest,
    enabled = enabled,
    onPressDownTick = onPressDownTick,
    shadowElevation = shadowElevation,
    borderWidth = borderWidth,
    borderColor = borderColor
)

private data class ExpressivePressElement(
    val interactionSource: InteractionSource,
    val rest: Shape?,
    val enabled: Boolean,
    val onPressDownTick: (() -> Unit)?,
    val shadowElevation: (() -> Dp)?,
    val borderWidth: Dp,
    val borderColor: (() -> Color)?
) : ModifierNodeElement<ExpressivePressNode>() {
    override fun create(): ExpressivePressNode = ExpressivePressNode(
        interactionSource = interactionSource,
        rest = rest,
        enabled = enabled,
        onPressDownTick = onPressDownTick,
        shadowElevation = shadowElevation,
        borderWidth = borderWidth,
        borderColor = borderColor
    )

    override fun update(node: ExpressivePressNode) {
        node.update(
            newSource = interactionSource,
            newRest = rest,
            newEnabled = enabled,
            newOnPressDownTick = onPressDownTick,
            newShadowElevation = shadowElevation,
            newBorderWidth = borderWidth,
            newBorderColor = borderColor
        )
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "expressivePress"
        properties["rest"] = rest
        properties["enabled"] = enabled
        properties["borderWidth"] = borderWidth
    }
}

internal class ExpressivePressNode(
    private var interactionSource: InteractionSource,
    private var rest: Shape?,
    private var enabled: Boolean,
    private var onPressDownTick: (() -> Unit)? = null,
    private var shadowElevation: (() -> Dp)? = null,
    private var borderWidth: Dp = 0.dp,
    private var borderColor: (() -> Color)? = null
) : Modifier.Node(), LayoutModifierNode, DrawModifierNode, CompositionLocalConsumerModifierNode {

    private var collectJob: Job? = null
    private var animJob: Job? = null
    private var tickJob: Job? = null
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
        tickJob?.cancel()
        tickJob = null
        isPressed = false
        currentProgress = 0f
        progressAnim = null
    }

    fun update(
        newSource: InteractionSource,
        newRest: Shape?,
        newEnabled: Boolean,
        newOnPressDownTick: (() -> Unit)? = onPressDownTick,
        newShadowElevation: (() -> Dp)? = shadowElevation,
        newBorderWidth: Dp = borderWidth,
        newBorderColor: (() -> Color)? = borderColor
    ) {
        val sourceChanged = interactionSource !== newSource
        val restChanged = rest != newRest
        val enabledChanged = enabled != newEnabled
        val shadowChanged = shadowElevation !== newShadowElevation
        val borderChanged = borderWidth != newBorderWidth || borderColor !== newBorderColor
        interactionSource = newSource
        rest = newRest
        enabled = newEnabled
        onPressDownTick = newOnPressDownTick
        shadowElevation = newShadowElevation
        borderWidth = newBorderWidth
        borderColor = newBorderColor
        if (sourceChanged && isAttached) {
            isPressed = false
            startCollecting()
            animateToTarget(0f)
        } else if (enabledChanged && !newEnabled && isAttached) {
            animateToTarget(0f)
        }
        if (restChanged || shadowChanged) invalidateLayer()
        if (restChanged || borderChanged) invalidateDraw()
    }

    private fun startCollecting() {
        collectJob?.cancel()
        tickJob?.cancel()
        tickJob = null
        val source = interactionSource
        collectJob = coroutineScope.launch {
            var pressCount = 0
            source.interactions.collect { interaction ->
                when (interaction) {
                    is PressInteraction.Press -> {
                        if (pressCount++ == 0 && enabled) {
                            onPressDownTick?.let { playTick ->
                                tickJob?.cancel()
                                tickJob = launch {
                                    yield()
                                    if (pressCount > 0 && isAttached) playTick()
                                }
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
                    else -> return@collect
                }
                val nowPressed = pressCount > 0
                if (nowPressed != isPressed) {
                    isPressed = nowPressed
                    val animate = nowPressed && enabled && isAnimationsEnabledNow(currentValueOf(LocalContext).contentResolver)
                    animateToTarget(if (animate) 1f else 0f)
                }
            }
        }
    }

    private fun activeShape(): Shape {
        val p = currentProgress
        val restShape = rest ?: RectangleShape
        return if (p == 0f) restShape else PressedShape(restShape, p)
    }

    private fun animateToTarget(target: Float) {
        if (target == 0f && currentProgress == 0f && animJob == null) return
        val anim = progressAnim ?: Animatable(currentProgress).also { progressAnim = it }
        animJob?.cancel()
        animJob = coroutineScope.launch {
            val spec = if (target > 0f) ExpressiveMotionTokens.Spatial.FastSpatial<Float>()
            else ExpressiveMotionTokens.Spatial.ExpressiveDefault<Float>()
            anim.animateTo(target, spec) {
                currentProgress = value
                invalidateLayer()
                if (borderColor != null && borderWidth > 0.dp) invalidateDraw()
            }
            currentProgress = anim.value
            invalidateLayer()
            if (borderColor != null && borderWidth > 0.dp) invalidateDraw()
        }
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val p = currentProgress
                shape = activeShape()
                clip = rest != null || p != 0f
                val elevationProvider = this@ExpressivePressNode.shadowElevation
                if (elevationProvider != null) {
                    shadowElevation = elevationProvider().toPx()
                }
            }
        }
    }

    override fun ContentDrawScope.draw() {
        drawContent()
        val colorProvider = borderColor ?: return
        val strokePx = borderWidth.toPx()
        if (strokePx <= 0f) return
        val color = colorProvider()
        if (color.alpha <= 0f) return
        drawInsetBorder(
            outline = activeShape().createOutline(size, layoutDirection, this),
            color = color,
            strokePx = strokePx
        )
    }
}

private fun DrawScope.drawInsetBorder(
    outline: Outline,
    color: Color,
    strokePx: Float
) {
    val halfStroke = strokePx / 2f
    val stroke = Stroke(width = strokePx)
    when (outline) {
        is Outline.Rounded -> {
            val rr = outline.roundRect
            val insetWidth = rr.width - strokePx
            val insetHeight = rr.height - strokePx
            if (insetWidth <= 0f || insetHeight <= 0f) return
            val insetRr = RoundRect(
                left = rr.left + halfStroke,
                top = rr.top + halfStroke,
                right = rr.right - halfStroke,
                bottom = rr.bottom - halfStroke,
                topLeftCornerRadius = shrinkCorner(rr.topLeftCornerRadius, halfStroke),
                topRightCornerRadius = shrinkCorner(rr.topRightCornerRadius, halfStroke),
                bottomRightCornerRadius = shrinkCorner(rr.bottomRightCornerRadius, halfStroke),
                bottomLeftCornerRadius = shrinkCorner(rr.bottomLeftCornerRadius, halfStroke)
            )
            drawOutline(Outline.Rounded(insetRr), color = color, style = stroke)
        }
        is Outline.Rectangle -> {
            val r = outline.rect
            val insetWidth = r.width - strokePx
            val insetHeight = r.height - strokePx
            if (insetWidth <= 0f || insetHeight <= 0f) return
            drawRect(
                color = color,
                topLeft = Offset(r.left + halfStroke, r.top + halfStroke),
                size = Size(insetWidth, insetHeight),
                style = stroke
            )
        }
        is Outline.Generic -> {
            drawOutline(outline, color = color, style = stroke)
        }
    }
}

private fun shrinkCorner(corner: CornerRadius, delta: Float): CornerRadius =
    CornerRadius(
        x = (corner.x - delta).coerceAtLeast(0f),
        y = (corner.y - delta).coerceAtLeast(0f)
    )

/** How much a rounded control's corners tighten at the bottom of a press. */
private const val PRESSED_CORNER_TIGHTEN = 0.35f

/** How round a square-cornered row's corners get at the bottom of a press. */
private val ROW_PRESSED_CORNER = 20.dp

/** [rest] part-way ([progress] 0 to 1, a little past on the spring's overshoot) to its pressed shape. */
internal data class PressedShape(private val rest: Shape, private val progress: Float) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        if (rest is CornerBasedShape) {
            val keep = (1f - PRESSED_CORNER_TIGHTEN * progress).coerceIn(0f, 1f)
            val maxRadius = minOf(size.width, size.height) / 2f
            fun r(corner: androidx.compose.foundation.shape.CornerSize) =
                CornerRadius((corner.toPx(size, density) * keep).coerceIn(0f, maxRadius))
            val ltr = layoutDirection == LayoutDirection.Ltr
            val topStart = r(rest.topStart)
            val topEnd = r(rest.topEnd)
            val bottomEnd = r(rest.bottomEnd)
            val bottomStart = r(rest.bottomStart)
            return Outline.Rounded(
                RoundRect(
                    left = 0f, top = 0f, right = size.width, bottom = size.height,
                    topLeftCornerRadius = if (ltr) topStart else topEnd,
                    topRightCornerRadius = if (ltr) topEnd else topStart,
                    bottomRightCornerRadius = if (ltr) bottomEnd else bottomStart,
                    bottomLeftCornerRadius = if (ltr) bottomStart else bottomEnd
                )
            )
        }
        if (rest is SquircleShape) {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) {
                return Outline.Rectangle(size.toRect())
            }
            val maxRadius = minOf(w, h) / 2f
            val ltr = layoutDirection == LayoutDirection.Ltr
            val tlDp = if (ltr) rest.topStart else rest.topEnd
            val trDp = if (ltr) rest.topEnd else rest.topStart
            val brDp = if (ltr) rest.bottomEnd else rest.bottomStart
            val blDp = if (ltr) rest.bottomStart else rest.bottomEnd

            val tlBase = with(density) { tlDp.toPx() }.coerceIn(0f, maxRadius)
            val trBase = with(density) { trDp.toPx() }.coerceIn(0f, maxRadius)
            val brBase = with(density) { brDp.toPx() }.coerceIn(0f, maxRadius)
            val blBase = with(density) { blDp.toPx() }.coerceIn(0f, maxRadius)

            if (tlBase <= 0f && trBase <= 0f && brBase <= 0f && blBase <= 0f) {
                val radius = with(density) { ROW_PRESSED_CORNER.toPx() } * progress.coerceIn(0f, 1.2f)
                val corner = CornerRadius(radius.coerceIn(0f, maxRadius))
                return Outline.Rounded(RoundRect(0f, 0f, w, h, corner, corner, corner, corner))
            }

            val grow = 1f + rest.smoothing.coerceIn(0f, 1f) * 0.5f
            val keep = (1f - PRESSED_CORNER_TIGHTEN * progress).coerceIn(0f, 1f)
            fun corner(basePx: Float): CornerRadius {
                if (basePx <= 0f) return CornerRadius.Zero
                val effective = minOf(basePx * grow, maxRadius)
                return CornerRadius((effective * keep).coerceIn(0f, maxRadius))
            }
            return Outline.Rounded(
                RoundRect(
                    left = 0f,
                    top = 0f,
                    right = w,
                    bottom = h,
                    topLeftCornerRadius = corner(tlBase),
                    topRightCornerRadius = corner(trBase),
                    bottomRightCornerRadius = corner(brBase),
                    bottomLeftCornerRadius = corner(blBase)
                )
            )
        }
        if (rest == RectangleShape) {
            val radius = with(density) { ROW_PRESSED_CORNER.toPx() } * progress.coerceIn(0f, 1.2f)
            val corner = CornerRadius(radius.coerceIn(0f, minOf(size.width, size.height) / 2f))
            return Outline.Rounded(RoundRect(0f, 0f, size.width, size.height, corner, corner, corner, corner))
        }
        // Other shapes (morphing polygons) keep their own outline.
        return rest.createOutline(size, layoutDirection, density)
    }
}
