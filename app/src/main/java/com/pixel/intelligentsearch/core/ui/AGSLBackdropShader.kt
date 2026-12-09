package com.pixel.intelligentsearch.core.ui

import android.graphics.RenderEffect
import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import org.intellij.lang.annotations.Language

/**
 * Android 18 Progressive Blur Direction.
 */
enum class ProgressiveBlurDirection(val id: Int) {
    TopToBottom(0),
    BottomToTop(1),
    /** The same strength everywhere (a swiped-away row dissolving as a whole). */
    Uniform(3)
}

/**
 * AGSL progressive blur: a variable-radius blur (golden-angle spiral sampling) whose strength ramps along
 * an axis, used for the search results edge blur. Below API 33 the modifier is a no-op.
 */
object AGSLBackdropShader {

    @Language("AGSL")
    const val AGSL_PROGRESSIVE_BLUR_SHADER = """
        uniform shader compositedImage;
        uniform float2 uResolution;
        uniform float2 uOrigin; // where this layer's (0, 0) sits in the uResolution-sized area it blurs
        uniform float uMaxBlurPx;
        uniform float uStartFraction;
        uniform float uEndFraction;
        uniform int uDirection; // 0: TopToBottom, 1: BottomToTop, 2: Radial, 3: Uniform
        layout(color) uniform half4 uMonetTint;

        float hash(float2 p) {
            return fract(sin(dot(p, float2(12.9898, 78.233))) * 43758.5453);
        }

        half4 main(float2 fragCoord) {
            float2 uv = (fragCoord + uOrigin) / max(uResolution, float2(1.0, 1.0));
            float progress = 0.0;
            if (uDirection == 0) {
                // Top to bottom: top has max blur, fading to zero at bottom
                progress = 1.0 - smoothstep(uStartFraction, uEndFraction, uv.y);
            } else if (uDirection == 1) {
                // Bottom to top: bottom has max blur, fading to zero at top
                progress = smoothstep(uStartFraction, uEndFraction, uv.y);
            } else if (uDirection == 2) {
                // Radial from center
                float d = distance(uv, float2(0.5, 0.5)) * 2.0;
                progress = smoothstep(uStartFraction, uEndFraction, d);
            } else {
                // Uniform: the whole layer at full strength (uMaxBlurPx sets how strong)
                progress = 1.0;
            }
            
            float effectiveRadius = uMaxBlurPx * progress;
            if (effectiveRadius < 0.5) {
                half4 original = compositedImage.eval(fragCoord);
                if (uMonetTint.a > 0.0 && progress > 0.01) {
                    original.rgb = mix(original.rgb, uMonetTint.rgb * original.a, uMonetTint.a * half(progress));
                }
                return original;
            }
            
            // 12-tap Poisson-Golden-Angle spiral sampling
            half4 accum = half4(0.0);
            float totalWeight = 0.0;
            const float goldenAngle = 2.39996323;
            
            for (int i = 0; i < 12; i++) {
                float fi = float(i) + 0.5;
                float r = sqrt(fi / 12.0) * effectiveRadius;
                float theta = fi * goldenAngle;
                float2 offset = float2(cos(theta), sin(theta)) * r;
                float weight = 1.0 - (r / (effectiveRadius + 0.001));
                accum += compositedImage.eval(fragCoord + offset) * half(weight);
                totalWeight += weight;
            }
            
            half4 blurred = accum / half(totalWeight);
            half noise = half((hash(uv) - 0.5) * 0.02);
            blurred.rgb += half3(noise);
            blurred.rgb = clamp(blurred.rgb, half3(0.0), half3(blurred.a));
            
            if (uMonetTint.a > 0.0) {
                half tint = uMonetTint.a * half(progress);
                blurred.rgb = mix(blurred.rgb, uMonetTint.rgb * blurred.a, tint);
            }
            return blurred;
        }
    """

    /**
     * Factory function to compile and instantiate an [AGSL_PROGRESSIVE_BLUR_SHADER] [RuntimeShader].
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    fun createProgressiveShader(): RuntimeShader? {
        return runCatching { RuntimeShader(AGSL_PROGRESSIVE_BLUR_SHADER) }.getOrNull()
    }

}

/**
 * Per-modifier cache for [progressiveEdgeBlur] using Compose 1.13's true multi-pass GPU gradient blur
 * ([BlurRadiusSpec.verticalGradient]) so large blur radii stay smooth and creamy without discrete multi-tap ghosting.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class EdgeBlurEffectCache(
    private val maxBlur: Dp,
    private val edge: ProgressiveBlurDirection,
    private val density: Density
) {
    private var lastWidth = -1f
    private var lastLayerHeight = -1f
    private var lastBlurred = -1f
    private var hasCachedAttempt = false
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null

    fun effectFor(width: Float, layerHeight: Float, blurred: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (hasCachedAttempt && width == lastWidth && layerHeight == lastLayerHeight && blurred == lastBlurred) return effect
        val safeH = layerHeight.coerceAtLeast(1f)
        val steps = 6
        val stops = buildList {
            if (edge == ProgressiveBlurDirection.BottomToTop) {
                val sharpFrac = ((safeH - blurred) / safeH).coerceIn(0f, 0.99f)
                if (sharpFrac > 0.001f) add(BlurStop(0f, 0.dp))
                for (k in 0..steps) {
                    val u = k.toFloat() / steps
                    val ramp = u * u * (3f - 2f * u)
                    add(BlurStop(sharpFrac + u * (1f - sharpFrac), maxBlur * ramp))
                }
            } else {
                val blurEndFrac = (blurred / safeH).coerceIn(0.01f, 1f)
                for (k in 0..steps) {
                    val u = k.toFloat() / steps
                    val t = 1f - u
                    val ramp = t * t * (3f - 2f * t)
                    add(BlurStop(u * blurEndFrac, maxBlur * ramp))
                }
                if (blurEndFrac < 0.999f) add(BlurStop(1f, 0.dp))
            }
        }
        val rebuilt = runCatching {
            BlurRadiusSpec.verticalGradient(stops)
                .createRenderEffect(Size(width.coerceAtLeast(1f), safeH), density, TileMode.Clamp)
        }.getOrNull()
        effect = rebuilt
        hasCachedAttempt = true
        lastWidth = width
        lastLayerHeight = layerHeight
        lastBlurred = blurred
        return rebuilt
    }
}

/**
 * The scroll edge's blur and grain ([AGSL_PROGRESSIVE_BLUR_SHADER]) at one strength over a whole layer, for a row
 * that dissolves as it is swiped away. Strength changes on every frame of a drag, while Skia snapshots uniforms when
 * an effect is made, so the effect is rebuilt only when the strength moves by a quarter pixel or the size changes.
 * Below API 33, or at no strength, there is no effect (the row still fades).
 */
class DissolveEffectCache {
    private var lastWidth = -1f
    private var lastHeight = -1f
    private var lastBlurPx = -1f
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null

    fun effectFor(width: Float, height: Float, blurPx: Float): androidx.compose.ui.graphics.RenderEffect? {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU || blurPx < 0.5f) return null
        val step = Math.round(blurPx * 4f) / 4f
        if (step == lastBlurPx && width == lastWidth && height == lastHeight) return effect
        effect = DissolveShader.build(width, height, step)
        lastWidth = width
        lastHeight = height
        lastBlurPx = step
        return effect
    }
}

/** One shader shared by every dissolving row: each effect copies the uniforms it was made with. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object DissolveShader {
    private val shader: RuntimeShader? by lazy { AGSLBackdropShader.createProgressiveShader() }

    fun build(width: Float, height: Float, blurPx: Float): androidx.compose.ui.graphics.RenderEffect? {
        val shader = shader ?: return null
        return runCatching {
            shader.setColorUniform("uMonetTint", 0)
            shader.setFloatUniform("uResolution", width.coerceAtLeast(1f), height.coerceAtLeast(1f))
            shader.setFloatUniform("uOrigin", 0f, 0f)
            shader.setFloatUniform("uMaxBlurPx", blurPx)
            shader.setFloatUniform("uStartFraction", 0f)
            shader.setFloatUniform("uEndFraction", 1f)
            shader.setIntUniform("uDirection", ProgressiveBlurDirection.Uniform.id)
            RenderEffect.createRuntimeShaderEffect(shader, "compositedImage").asComposeRenderEffect()
        }.getOrNull()
    }
}

/**
 * Android 18-style progressive edge blur for scrolling content.
 *
 * Apply to the *container of the scrolling content* (this is a content blur, matching the semantics
 * of Compose 1.13's `Modifier.blur(BlurRadiusSpec.verticalGradient(...))`). Content passing under
 * the [edge] dissolves progressively from sharp to [maxBlur] across [edgeHeight], while the rest of
 * the content stays pixel-sharp. Below API 33 this is a no-op (content stays sharp).
 *
 * Only the band goes through an offscreen layer: the rest of the content is drawn straight, and the layer holds the
 * band plus [maxBlur] of content beyond it, as far as the strongest blur samples. Blurring the whole content in one
 * layer looked the same but kept two or three content-sized surfaces in use on every frame (20 MB with the search
 * results showing, on a 1344x2992 screen).
 */
@Composable
fun Modifier.progressiveEdgeBlur(
    edge: ProgressiveBlurDirection = ProgressiveBlurDirection.TopToBottom,
    edgeHeight: Dp = 36.dp,
    maxBlur: Dp = 18.dp
): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this

    val density = androidx.compose.ui.platform.LocalDensity.current
    val blurPx = with(density) { maxBlur.toPx().coerceAtLeast(1f) }
    val edgePx = with(density) { edgeHeight.toPx().coerceAtLeast(1f) }

    val effectCache = remember(maxBlur, edge, density) {
        EdgeBlurEffectCache(maxBlur, edge, density)
    }
    val contentLayer = rememberGraphicsLayer()
    val band = rememberGraphicsLayer()

    return this.drawWithContent {
        if (size.width <= 0f || size.height <= 0f) {
            drawContent()
            return@drawWithContent
        }
        val width = size.width
        val height = size.height
        val fromBottom = edge == ProgressiveBlurDirection.BottomToTop
        val blurred = edgePx.coerceAtMost(height)
        val layerHeight = (edgePx + blurPx).coerceAtMost(height)
        val layerTop = if (fromBottom) height - layerHeight else 0f
        val bandTop = if (fromBottom) height - blurred else 0f
        val intWidth = kotlin.math.ceil(width).toInt()
        val intHeight = kotlin.math.ceil(height).toInt()
        val intLayerHeight = kotlin.math.ceil(layerHeight).toInt()

        contentLayer.record(IntSize(intWidth, intHeight)) {
            this@drawWithContent.drawContent()
        }
        clipRect(0f, if (fromBottom) 0f else blurred, width, if (fromBottom) bandTop else height) {
            drawLayer(contentLayer)
        }
        band.renderEffect = effectCache.effectFor(width, layerHeight, blurred)
        band.record(IntSize(intWidth, intLayerHeight)) {
            translate(top = -layerTop) { drawLayer(contentLayer) }
        }
        clipRect(0f, bandTop, width, bandTop + blurred) {
            translate(top = layerTop) { drawLayer(band) }
        }
    }
}

/**
 * Holds an on-demand [GraphicsLayer] created only on the first draw pass that actually needs it and released
 * cleanly when the modifier leaves composition (or on abandoned composition), so single-edge or non-scrollable
 * callers allocate zero unused GPU layers while still avoiding recomposition when scroll boundaries toggle.
 */
private class LazyGraphicsLayer(private val graphicsContext: GraphicsContext) : RememberObserver {
    private var layer: GraphicsLayer? = null
    private var disposed = false

    fun get(): GraphicsLayer {
        layer?.let { return it }
        return graphicsContext.createGraphicsLayer().also { layer = it }
    }

    override fun onRemembered() = Unit

    override fun onForgotten() = release()

    override fun onAbandoned() = release()

    private fun release() {
        if (!disposed) {
            disposed = true
            layer?.let { graphicsContext.releaseGraphicsLayer(it) }
            layer = null
        }
    }
}

/**
 * Dual-edge Android 18 progressive blur for scrolling containers that independently blur top and bottom edges
 * according to [topEnabled] and [bottomEnabled]. Both lambdas are read only during the draw phase, so crossing
 * scroll boundaries never recomposes or tears down [GraphicsLayer] instances, each edge allocates its GPU layer
 * only when first enabled, and the sharp interior is drawn once rather than nested across two chained modifiers.
 * Below API 33 this is a no-op.
 */
@Composable
fun Modifier.progressiveEdgeBlur(
    topEnabled: () -> Boolean,
    bottomEnabled: () -> Boolean,
    edgeHeight: Dp = 36.dp,
    maxBlur: Dp = 18.dp
): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return this

    val density = androidx.compose.ui.platform.LocalDensity.current
    val blurPx = with(density) { maxBlur.toPx().coerceAtLeast(1f) }
    val edgePx = with(density) { edgeHeight.toPx().coerceAtLeast(1f) }

    val topEffectCache = remember(maxBlur, density) {
        EdgeBlurEffectCache(maxBlur, ProgressiveBlurDirection.TopToBottom, density)
    }
    val bottomEffectCache = remember(maxBlur, density) {
        EdgeBlurEffectCache(maxBlur, ProgressiveBlurDirection.BottomToTop, density)
    }
    val graphicsContext = LocalGraphicsContext.current
    val contentLayer = remember(graphicsContext) { LazyGraphicsLayer(graphicsContext) }
    val topBand = remember(graphicsContext) { LazyGraphicsLayer(graphicsContext) }
    val bottomBand = remember(graphicsContext) { LazyGraphicsLayer(graphicsContext) }
    val currentTopEnabled = androidx.compose.runtime.rememberUpdatedState(topEnabled)
    val currentBottomEnabled = androidx.compose.runtime.rememberUpdatedState(bottomEnabled)

    return this.drawWithContent {
        val drawTop = currentTopEnabled.value()
        val drawBottom = currentBottomEnabled.value()
        if ((!drawTop && !drawBottom) || size.width <= 0f || size.height <= 0f) {
            drawContent()
            return@drawWithContent
        }
        val width = size.width
        val height = size.height
        val blurred = edgePx.coerceAtMost(height)
        val layerHeight = (edgePx + blurPx).coerceAtMost(height)
        val intWidth = kotlin.math.ceil(width).toInt()
        val intHeight = kotlin.math.ceil(height).toInt()
        val intLayerHeight = kotlin.math.ceil(layerHeight).toInt()

        // Record scrolling content once into a cached GraphicsLayer and replay it into the sharp interior
        // and enabled edge-blur bands, cutting CPU draw traversal from up to 3x down to 1x per frame.
        val recorded = contentLayer.get()
        recorded.record(IntSize(intWidth, intHeight)) {
            this@drawWithContent.drawContent()
        }

        val sharpTop = if (drawTop) blurred else 0f
        val sharpBottom = if (drawBottom) (height - blurred).coerceAtLeast(sharpTop) else height
        if (sharpBottom > sharpTop) {
            clipRect(0f, sharpTop, width, sharpBottom) {
                drawLayer(recorded)
            }
        }

        if (drawTop) {
            val layer = topBand.get()
            layer.renderEffect = topEffectCache.effectFor(width, layerHeight, blurred)
            layer.record(IntSize(intWidth, intLayerHeight)) {
                drawLayer(recorded)
            }
            clipRect(0f, 0f, width, blurred) {
                drawLayer(layer)
            }
        }

        if (drawBottom) {
            val layerTop = height - layerHeight
            val bandTop = height - blurred
            val layer = bottomBand.get()
            layer.renderEffect = bottomEffectCache.effectFor(width, layerHeight, blurred)
            layer.record(IntSize(intWidth, intLayerHeight)) {
                translate(top = -layerTop) { drawLayer(recorded) }
            }
            clipRect(0f, bandTop, width, bandTop + blurred) {
                translate(top = layerTop) { drawLayer(layer) }
            }
        }
    }
}
