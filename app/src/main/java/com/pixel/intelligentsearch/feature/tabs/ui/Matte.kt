package com.pixel.intelligentsearch.feature.tabs.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.CacheDrawModifierNode
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.graphics.withScale
import androidx.core.graphics.withTranslation
import com.pixel.intelligentsearch.core.ui.expressive.ExpressiveCornerTokens
import com.pixel.intelligentsearch.core.ui.expressive.MatteGrain
import com.pixel.intelligentsearch.core.ui.expressive.MatteShellDefaults
import com.pixel.intelligentsearch.core.ui.expressive.MatteShellLook
import com.pixel.intelligentsearch.core.ui.expressive.rememberMatteShellLook
import kotlin.math.ceil

/**
 * The page's side gutter on every tab: content cards sit this far from the screen's edges, as on Intelligent Search's
 * Settings (16 dp of page padding and the cards' own 4 dp).
 */
internal val PageGutter = 20.dp

/**
 * Draws the [look]'s container behind what the modified element holds: [MatteShellLook.border], the container colour in
 * [shape] and the content clipped to it, with a fine static film grain over the container ([MatteGrain]).
 */
internal fun Modifier.matteShell(look: MatteShellLook, shape: Shape): Modifier =
    this
        .then(
            if (look.underShadow.alpha > 0f) {
                Modifier.shellShadow(shape, radius = 10.dp, color = look.underShadow, offset = DpOffset(0.dp, 4.dp))
            } else Modifier
        )
        .then(
            if (look.edgeLight.alpha > 0f) {
                Modifier.shellShadow(shape, radius = 6.dp, color = look.edgeLight, offset = DpOffset(0.dp, (-1.5).dp))
            } else Modifier
        )
        .then(if (look.border != null) Modifier.border(look.border, shape) else Modifier)
        .background(look.container, shape)
        .clip(shape)
        .then(if (look.grainAlpha > 0f) MatteGrainElement(look.grainAlpha) else Modifier)

/**
 * A soft shadow (or light) of [color] behind the element in [shape], blurred by [radius] and moved by [offset], drawn
 * with a [android.graphics.BlurMaskFilter].
 *
 * A rectangle or a rounded rectangle with the same corners all round goes straight onto the canvas: Android's fast
 * path, which blurs a small corner once and stretches it. Any other shape (a card with big corners at one end and
 * small ones at the other) has no fast path: Android blurred a mask of the whole card on the GPU again for every
 * fractional place it was scrolled to, and kept each one, hundreds of card-sized surfaces on Wellbeing. So that
 * shadow is blurred once into a picture of its own, at [SHADOW_DOWNSCALE] of the resolution (a blur this soft has no
 * detail finer than that), and the picture is only moved.
 */
internal fun Modifier.shellShadow(shape: Shape, radius: Dp, color: Color, offset: DpOffset = DpOffset.Zero): Modifier =
    this then ShellShadowElement(shape, radius, color, offset)

private data class ShellShadowElement(
    val shape: Shape,
    val radius: Dp,
    val color: Color,
    val offset: DpOffset
) : ModifierNodeElement<ShellShadowNode>() {
    override fun create(): ShellShadowNode = ShellShadowNode(shape, radius, color, offset)

    override fun update(node: ShellShadowNode) {
        node.update(shape, radius, color, offset)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "shellShadow"
        properties["shape"] = shape
        properties["radius"] = radius
        properties["color"] = color
        properties["offset"] = offset
    }
}

private class ShellShadowNode(
    private var shape: Shape,
    private var radius: Dp,
    private var color: Color,
    private var offset: DpOffset
) : DelegatingNode() {
    private val drawNode: CacheDrawModifierNode = delegate(
        CacheDrawModifierNode {
            if (size.width <= 0f || size.height <= 0f) {
                return@CacheDrawModifierNode onDrawBehind {}
            }
            val blur = radius.toPx()
            val dx = offset.x.toPx()
            val dy = offset.y.toPx()
            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                this.color = this@ShellShadowNode.color.toArgb()
                if (blur > 0f) maskFilter = android.graphics.BlurMaskFilter(blur, android.graphics.BlurMaskFilter.Blur.NORMAL)
            }
            val outline = shape.createOutline(size, layoutDirection, this)
            val rounded = (outline as? Outline.Rounded)?.roundRect
            val uniform = rounded != null && rounded.topLeftCornerRadius == rounded.topRightCornerRadius &&
                rounded.topLeftCornerRadius == rounded.bottomRightCornerRadius && rounded.topLeftCornerRadius == rounded.bottomLeftCornerRadius
            val path = if (uniform || outline is Outline.Rectangle) null else when (outline) {
                is Outline.Rounded -> androidx.compose.ui.graphics.Path().apply { addRoundRect(outline.roundRect) }
                is Outline.Generic -> outline.path
                is Outline.Rectangle -> null
            }?.asAndroidPath()
            if (path != null && blur > 0f) {
                // The blur's reach: three standard deviations (Android's sigma for a blur radius r is 0.57735 r + 0.5).
                val reach = ceil(3f * (0.57735f * blur + 0.5f))
                val k = SHADOW_DOWNSCALE
                val bakedSize = IntSize(ceil((size.width + 2f * reach) / k).toInt(), ceil((size.height + 2f * reach) / k).toInt())
                val baked = obtainGraphicsLayer().apply {
                    compositingStrategy = CompositingStrategy.Offscreen
                    record(size = bakedSize) {
                        drawIntoCanvas { canvas ->
                            canvas.nativeCanvas.withScale(1f / k, 1f / k, 0f, 0f) {
                                withTranslation(reach + dx, reach + dy) { drawPath(path, paint) }
                            }
                        }
                    }
                }
                // Drawn back at full size.
                return@CacheDrawModifierNode onDrawBehind {
                    if (size.width <= 0f || size.height <= 0f) return@onDrawBehind
                    translate(-reach, -reach) { scale(k, k, pivot = Offset.Zero) { drawLayer(baked) } }
                }
            }
            onDrawBehind {
                if (size.width <= 0f || size.height <= 0f) return@onDrawBehind
                drawIntoCanvas { canvas ->
                    canvas.nativeCanvas.withTranslation(dx, dy) {
                        when {
                            uniform -> drawRoundRect(
                                rounded.left, rounded.top, rounded.right, rounded.bottom,
                                rounded.topLeftCornerRadius.x, rounded.topLeftCornerRadius.y, paint
                            )
                            path != null -> drawPath(path, paint)
                            else -> drawRect(0f, 0f, size.width, size.height, paint)
                        }
                    }
                }
            }
        }
    )

    fun update(shape: Shape, radius: Dp, color: Color, offset: DpOffset) {
        if (this.shape != shape || this.radius != radius || this.color != color || this.offset != offset) {
            this.shape = shape
            this.radius = radius
            this.color = color
            this.offset = offset
            drawNode.invalidateDrawCache()
        }
    }
}

private data class MatteGrainElement(
    val grainAlpha: Float
) : ModifierNodeElement<MatteGrainNode>() {
    override fun create(): MatteGrainNode = MatteGrainNode(grainAlpha)

    override fun update(node: MatteGrainNode) {
        node.update(grainAlpha)
    }

    override fun InspectorInfo.inspectableProperties() {
        name = "matteGrain"
        properties["grainAlpha"] = grainAlpha
    }
}

private class MatteGrainNode(
    private var grainAlpha: Float
) : DelegatingNode() {
    private val drawNode: CacheDrawModifierNode = delegate(
        CacheDrawModifierNode {
            if (size.width <= 0f || size.height <= 0f) {
                return@CacheDrawModifierNode onDrawBehind {}
            }
            val grain = if (MatteGrain.drawn) MatteGrain.brush(1) else null
            onDrawBehind {
                if (size.width <= 0f || size.height <= 0f) return@onDrawBehind
                if (grain != null) drawRect(grain, alpha = grainAlpha)
            }
        }
    )

    fun update(grainAlpha: Float) {
        if (this.grainAlpha != grainAlpha) {
            this.grainAlpha = grainAlpha
            drawNode.invalidateDrawCache()
        }
    }
}

/** The resolution a [shellShadow] without Android's fast path is blurred at: half, in each direction. */
private const val SHADOW_DOWNSCALE = 2f

/**
 * The one card every tab draws: Intelligent Search's lit matte card ([lit] by default), the container color with a
 * faint outline-variant hairline, its shade beneath and its top-edge light, only gaining the matte grain on its
 * surface. A container that isn't a page card (a sheet, a dialog) passes [lit] false and no border.
 */
@Composable
internal fun Modifier.matteCard(
    shape: Shape = ExpressiveCornerTokens.ShapeExtraLarge,
    container: Color = MaterialTheme.colorScheme.pageContainer,
    lit: Boolean = true,
    border: Boolean = true
): Modifier {
    val look = rememberMatteShellLook(container, if (border) MatteShellDefaults.border() else null, lit)
    return matteShell(look, shape)
}
