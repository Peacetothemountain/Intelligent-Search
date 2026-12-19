package com.pixel.intelligentsearch.core.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.graphics.RenderEffect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.WindowManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.GraphicsContext
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.blur.BlurRadiusSpec
import androidx.compose.ui.graphics.blur.BlurStop
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import org.intellij.lang.annotations.Language
import java.util.WeakHashMap

/**
 * Android 18 Progressive Blur Direction.
 */
enum class ProgressiveBlurDirection {
    TopToBottom,
    BottomToTop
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
     * Pure runtime guard deciding whether heavy AGSL backdrop/progressive-blur effects should run:
     * disabled under Battery Saver, when reduced transparency / cross-window blur is turned off,
     * when global window blurs are disabled, or under SEVERE/CRITICAL thermal throttling.
     */
    fun shouldRenderBackdropBlur(
        isPowerSaveMode: Boolean,
        crossWindowBlurEnabled: Boolean,
        disableWindowBlurs: Boolean = false,
        severeThermal: Boolean = false
    ): Boolean = !isPowerSaveMode && crossWindowBlurEnabled && !disableWindowBlurs && !severeThermal

    /** Returns true when Android Battery Saver (`PowerManager.isPowerSaveMode`) is active. */
    fun isPowerSaveMode(context: Context): Boolean = runCatching {
        context.getSystemService(PowerManager::class.java)?.isPowerSaveMode == true
    }.getOrDefault(false)

    /**
     * Returns true when system cross-window blur is enabled (API 31+). Android automatically turns
     * this off for Reduce blur / Reduced transparency accessibility settings, Battery Saver, and
     * devices with compositor blurs disabled.
     */
    fun isCrossWindowBlurEnabled(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        val windowManager = runCatching {
            appContext.getSystemService(WindowManager::class.java)
                ?: context.getSystemService(WindowManager::class.java)
        }.getOrNull() ?: return false
        return runCatching { windowManager.isCrossWindowBlurEnabled }.getOrDefault(false)
    }

    /** Returns true when `Settings.Global.disable_window_blurs` is enabled. */
    fun areWindowBlursGloballyDisabled(context: Context): Boolean = runCatching {
        Settings.Global.getInt(context.contentResolver, "disable_window_blurs", 0) != 0
    }.getOrDefault(false)

    /**
     * Evaluates Battery Saver, Reduced Transparency / Cross-Window Blur, and thermal guards for [context].
     */
    fun isBackdropBlurAllowed(context: Context): Boolean = shouldRenderBackdropBlur(
        isPowerSaveMode = isPowerSaveMode(context),
        crossWindowBlurEnabled = isCrossWindowBlurEnabled(context),
        disableWindowBlurs = areWindowBlursGloballyDisabled(context),
        severeThermal = ADPFThermalManager.sharedThermalThrottleLevel.value >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
    )

}

/**
 * Shared ref-counted [PowerManager.ACTION_POWER_SAVE_MODE_CHANGED] observer per application [Context],
 * keeping all backdrop-blur modifiers synchronized with Battery Saver transitions without leaking receivers.
 */
private object SharedPowerSaveObserver {
    private class Entry(initialPowerSave: Boolean) {
        val state = mutableStateOf(initialPowerSave)
        var refCount = 0
        var receiver: BroadcastReceiver? = null

        fun attach(appContext: Context) {
            if (refCount++ > 0) return
            val powerReceiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    state.value = AGSLBackdropShader.isPowerSaveMode(context ?: appContext)
                }
            }
            receiver = powerReceiver
            runCatching {
                ContextCompat.registerReceiver(
                    appContext,
                    powerReceiver,
                    IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                    ContextCompat.RECEIVER_NOT_EXPORTED
                )
            }.onFailure {
                receiver = null
            }
            // One post-register read closes the race window between initial state creation and receiver registration.
            val current = AGSLBackdropShader.isPowerSaveMode(appContext)
            if (state.value != current) state.value = current
        }

        fun detach(appContext: Context) {
            if (--refCount > 0) return
            refCount = 0
            val powerReceiver = receiver
            receiver = null
            if (powerReceiver != null) {
                runCatching { appContext.unregisterReceiver(powerReceiver) }
            }
        }
    }

    private val entries = WeakHashMap<Context, Entry>()

    fun stateFor(appContext: Context): State<Boolean> = synchronized(entries) {
        val existing = entries[appContext]
        if (existing != null) {
            if (existing.refCount == 0) {
                val current = AGSLBackdropShader.isPowerSaveMode(appContext)
                if (existing.state.value != current) existing.state.value = current
            }
            return@synchronized existing.state
        }
        val created = Entry(AGSLBackdropShader.isPowerSaveMode(appContext))
        entries[appContext] = created
        created.state
    }

    fun acquire(appContext: Context) {
        synchronized(entries) {
            val entry = entries.getOrPut(appContext) { Entry(AGSLBackdropShader.isPowerSaveMode(appContext)) }
            entry.attach(appContext)
        }
    }

    fun release(appContext: Context) {
        synchronized(entries) {
            val entry = entries[appContext] ?: return
            entry.detach(appContext)
        }
    }
}

/**
 * Shared ref-counted [ContentObserver] for `Settings.Global.disable_window_blurs` per application [Context],
 * preventing synchronous Settings IPC inside Compose `derivedStateOf` evaluations.
 */
private object SharedDisableWindowBlursObserver {
    private class Entry(initialDisabled: Boolean) {
        val state = mutableStateOf(initialDisabled)
        var refCount = 0
        var observer: ContentObserver? = null

        fun attach(appContext: Context) {
            if (refCount++ > 0) return
            val uri = Settings.Global.getUriFor("disable_window_blurs") ?: return
            val obs = object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) {
                    state.value = AGSLBackdropShader.areWindowBlursGloballyDisabled(appContext)
                }
            }
            observer = obs
            runCatching {
                appContext.contentResolver.registerContentObserver(uri, false, obs)
            }.onFailure {
                observer = null
            }
            val current = AGSLBackdropShader.areWindowBlursGloballyDisabled(appContext)
            if (state.value != current) state.value = current
        }

        fun detach(appContext: Context) {
            if (--refCount > 0) return
            refCount = 0
            val obs = observer
            observer = null
            if (obs != null) {
                runCatching { appContext.contentResolver.unregisterContentObserver(obs) }
            }
        }
    }

    private val entries = WeakHashMap<Context, Entry>()

    fun stateFor(appContext: Context): State<Boolean> = synchronized(entries) {
        val existing = entries[appContext]
        if (existing != null) {
            if (existing.refCount == 0) {
                val current = AGSLBackdropShader.areWindowBlursGloballyDisabled(appContext)
                if (existing.state.value != current) existing.state.value = current
            }
            return@synchronized existing.state
        }
        val created = Entry(AGSLBackdropShader.areWindowBlursGloballyDisabled(appContext))
        entries[appContext] = created
        created.state
    }

    fun acquire(appContext: Context) {
        synchronized(entries) {
            val entry = entries.getOrPut(appContext) { Entry(AGSLBackdropShader.areWindowBlursGloballyDisabled(appContext)) }
            entry.attach(appContext)
        }
    }

    fun release(appContext: Context) {
        synchronized(entries) {
            val entry = entries[appContext] ?: return
            entry.detach(appContext)
        }
    }
}

@Composable
private fun rememberWindowBlursGloballyDisabled(): State<Boolean> {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val state = remember(appContext) { SharedDisableWindowBlursObserver.stateFor(appContext) }
    DisposableEffect(appContext) {
        SharedDisableWindowBlursObserver.acquire(appContext)
        onDispose { SharedDisableWindowBlursObserver.release(appContext) }
    }
    return state
}

/** Observes [PowerManager.isPowerSaveMode] live with a single shared ref-counted receiver. */
@Composable
fun rememberPowerSaveMode(): State<Boolean> {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val state = remember(appContext) { SharedPowerSaveObserver.stateFor(appContext) }
    DisposableEffect(appContext) {
        SharedPowerSaveObserver.acquire(appContext)
        onDispose { SharedPowerSaveObserver.release(appContext) }
    }
    return state
}

/**
 * Live runtime guard combining Battery Saver ([rememberPowerSaveMode]), Reduced Transparency /
 * cross-window blur state ([rememberCrossWindowBlurEnabled]), global window-blur settings, and
 * [ADPFThermalManager.sharedThermalThrottleLevel].
 */
@Composable
fun rememberBackdropBlurAllowed(): State<Boolean> {
    val powerSaveState = rememberPowerSaveMode()
    val crossWindowBlurState = rememberCrossWindowBlurEnabled()
    val disableWindowBlursState = rememberWindowBlursGloballyDisabled()
    val thermalLevelState = ADPFThermalManager.sharedThermalThrottleLevel.collectAsState()
    return remember(powerSaveState, crossWindowBlurState, disableWindowBlursState, thermalLevelState) {
        derivedStateOf {
            AGSLBackdropShader.shouldRenderBackdropBlur(
                isPowerSaveMode = powerSaveState.value,
                crossWindowBlurEnabled = crossWindowBlurState.value,
                disableWindowBlurs = disableWindowBlursState.value,
                severeThermal = thermalLevelState.value >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
            )
        }
    }
}

@Volatile
private var progressiveBlurSupported: Boolean? = null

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
        if (progressiveBlurSupported == false) return null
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
            val composeEffect = BlurRadiusSpec.verticalGradient(stops)
                .createRenderEffect(Size(width.coerceAtLeast(1f), safeH), density, TileMode.Clamp)
            // Eagerly materialize the backing Android RenderEffect inside runCatching so Skia builds that reject
            // Compose 1.13's MaskedBlurPasses AGSL shader (e.g. Android 13/14 Skia or Robolectric SDK 34) fall back
            // cleanly to sharp edges instead of throwing ExceptionInInitializerError during RenderNode.setRenderEffect().
            composeEffect.asAndroidRenderEffect()
            progressiveBlurSupported = true
            composeEffect
        }.onFailure {
            progressiveBlurSupported = false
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
 * Separable Gaussian blur at one strength over a whole layer, for a row that dissolves as it is swiped away.
 * Uses Android's native API 31+ [RenderEffect.createBlurEffect] (zero SkSL compilation, works down to API 31)
 * and rebuilds only when the blur strength moves by a quarter pixel. At no strength or when blur is disallowed,
 * there is no effect (the row still fades).
 */
class DissolveEffectCache internal constructor(
    private val effectBuilder: (Float) -> androidx.compose.ui.graphics.RenderEffect?
) {
    constructor() : this(DissolveShader::build)

    private var lastBlurPx = -1f
    private var effect: androidx.compose.ui.graphics.RenderEffect? = null

    fun effectFor(
        width: Float,
        height: Float,
        blurPx: Float,
        allowBlur: Boolean = true
    ): androidx.compose.ui.graphics.RenderEffect? {
        if (!allowBlur || width <= 0f || height <= 0f || blurPx < 0.5f) return null
        val step = Math.round(blurPx * 4f) / 4f
        if (step == lastBlurPx) return effect
        effect = effectBuilder(step)
        lastBlurPx = step
        return effect
    }
}

/** Native API 31+ separable Gaussian blur for dissolving rows (zero SkSL compilation). */
private object DissolveShader {
    fun build(blurPx: Float): androidx.compose.ui.graphics.RenderEffect? = runCatching {
        RenderEffect.createBlurEffect(
            blurPx,
            blurPx,
            android.graphics.Shader.TileMode.DECAL
        ).asComposeRenderEffect()
    }.getOrNull()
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
    val blurAllowed by rememberBackdropBlurAllowed()
    if (!blurAllowed) return this

    val density = androidx.compose.ui.platform.LocalDensity.current
    val downscale = if (com.pixel.intelligentsearch.core.util.isRobolectricTest || density.density < 2f) 1f else 2f
    val effectDensity = remember(density, downscale) {
        if (downscale == 1f) density else Density(density.density / downscale, density.fontScale)
    }
    val blurPx = with(density) { maxBlur.toPx().coerceAtLeast(1f) }
    val edgePx = with(density) { edgeHeight.toPx().coerceAtLeast(1f) }

    val effectCache = remember(maxBlur, edge, effectDensity) {
        EdgeBlurEffectCache(maxBlur, edge, effectDensity)
    }
    val graphicsContext = LocalGraphicsContext.current
    val contentLayer = remember(graphicsContext) { LazyGraphicsLayer(graphicsContext) }
    val band = remember(graphicsContext) { LazyGraphicsLayer(graphicsContext) }

    return this.drawWithContent {
        if (progressiveBlurSupported == false || size.width <= 0f || size.height <= 0f) {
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
        val effect = effectCache.effectFor(width / downscale, layerHeight / downscale, blurred / downscale)
        if (effect == null) {
            drawContent()
            return@drawWithContent
        }
        val intWidth = kotlin.math.ceil(width).toInt()
        val intHeight = kotlin.math.ceil(height).toInt()
        val lowWidth = kotlin.math.ceil(width / downscale).toInt().coerceAtLeast(1)
        val lowLayerHeight = kotlin.math.ceil(layerHeight / downscale).toInt().coerceAtLeast(1)

        val recorded = contentLayer.get()
        recorded.record(IntSize(intWidth, intHeight)) {
            this@drawWithContent.drawContent()
        }
        clipRect(0f, if (fromBottom) 0f else blurred, width, if (fromBottom) bandTop else height) {
            drawLayer(recorded)
        }
        val bandLayer = band.get()
        bandLayer.renderEffect = effect
        bandLayer.record(IntSize(lowWidth, lowLayerHeight)) {
            if (downscale == 1f) {
                translate(top = -layerTop) { drawLayer(recorded) }
            } else {
                scale(1f / downscale, 1f / downscale, pivot = Offset.Zero) {
                    translate(top = -layerTop) { drawLayer(recorded) }
                }
            }
        }
        clipRect(0f, bandTop, width, bandTop + blurred) {
            translate(top = layerTop) {
                if (downscale == 1f) {
                    drawLayer(bandLayer)
                } else {
                    scale(downscale, downscale, pivot = Offset.Zero) {
                        drawLayer(bandLayer)
                    }
                }
            }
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
    val blurAllowed by rememberBackdropBlurAllowed()
    if (!blurAllowed) return this

    val density = androidx.compose.ui.platform.LocalDensity.current
    val downscale = if (com.pixel.intelligentsearch.core.util.isRobolectricTest || density.density < 2f) 1f else 2f
    val effectDensity = remember(density, downscale) {
        if (downscale == 1f) density else Density(density.density / downscale, density.fontScale)
    }
    val blurPx = with(density) { maxBlur.toPx().coerceAtLeast(1f) }
    val edgePx = with(density) { edgeHeight.toPx().coerceAtLeast(1f) }

    val topEffectCache = remember(maxBlur, effectDensity) {
        EdgeBlurEffectCache(maxBlur, ProgressiveBlurDirection.TopToBottom, effectDensity)
    }
    val bottomEffectCache = remember(maxBlur, effectDensity) {
        EdgeBlurEffectCache(maxBlur, ProgressiveBlurDirection.BottomToTop, effectDensity)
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
        if (progressiveBlurSupported == false || (!drawTop && !drawBottom) || size.width <= 0f || size.height <= 0f) {
            drawContent()
            return@drawWithContent
        }
        val width = size.width
        val height = size.height
        val blurred = edgePx.coerceAtMost(height)
        val layerHeight = (edgePx + blurPx).coerceAtMost(height)
        val topEffect = if (drawTop) topEffectCache.effectFor(width / downscale, layerHeight / downscale, blurred / downscale) else null
        val bottomEffect = if (drawBottom) bottomEffectCache.effectFor(width / downscale, layerHeight / downscale, blurred / downscale) else null
        if (topEffect == null && bottomEffect == null) {
            drawContent()
            return@drawWithContent
        }
        val intWidth = kotlin.math.ceil(width).toInt()
        val intHeight = kotlin.math.ceil(height).toInt()
        val lowWidth = kotlin.math.ceil(width / downscale).toInt().coerceAtLeast(1)
        val lowLayerHeight = kotlin.math.ceil(layerHeight / downscale).toInt().coerceAtLeast(1)

        // Record scrolling content once into a cached GraphicsLayer and replay it into the sharp interior
        // and enabled edge-blur bands, cutting CPU draw traversal from up to 3x down to 1x per frame.
        val recorded = contentLayer.get()
        recorded.record(IntSize(intWidth, intHeight)) {
            this@drawWithContent.drawContent()
        }

        val sharpTop = if (topEffect != null) blurred else 0f
        val sharpBottom = if (bottomEffect != null) (height - blurred).coerceAtLeast(sharpTop) else height
        if (sharpBottom > sharpTop) {
            clipRect(0f, sharpTop, width, sharpBottom) {
                drawLayer(recorded)
            }
        }

        if (topEffect != null) {
            val layer = topBand.get()
            layer.renderEffect = topEffect
            layer.record(IntSize(lowWidth, lowLayerHeight)) {
                if (downscale == 1f) {
                    drawLayer(recorded)
                } else {
                    scale(1f / downscale, 1f / downscale, pivot = Offset.Zero) {
                        drawLayer(recorded)
                    }
                }
            }
            clipRect(0f, 0f, width, blurred) {
                if (downscale == 1f) {
                    drawLayer(layer)
                } else {
                    scale(downscale, downscale, pivot = Offset.Zero) {
                        drawLayer(layer)
                    }
                }
            }
        }

        if (bottomEffect != null) {
            val layerTop = height - layerHeight
            val bandTop = height - blurred
            val layer = bottomBand.get()
            layer.renderEffect = bottomEffect
            layer.record(IntSize(lowWidth, lowLayerHeight)) {
                if (downscale == 1f) {
                    translate(top = -layerTop) { drawLayer(recorded) }
                } else {
                    scale(1f / downscale, 1f / downscale, pivot = Offset.Zero) {
                        translate(top = -layerTop) { drawLayer(recorded) }
                    }
                }
            }
            clipRect(0f, bandTop, width, bandTop + blurred) {
                translate(top = layerTop) {
                    if (downscale == 1f) {
                        drawLayer(layer)
                    } else {
                        scale(downscale, downscale, pivot = Offset.Zero) {
                            drawLayer(layer)
                        }
                    }
                }
            }
        }
    }
}
