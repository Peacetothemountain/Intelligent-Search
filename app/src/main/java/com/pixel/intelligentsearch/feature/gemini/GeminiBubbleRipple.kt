package com.pixel.intelligentsearch.feature.gemini

import com.pixel.intelligentsearch.core.util.isRobolectricTest
import android.content.pm.ActivityInfo
import android.graphics.RuntimeShader
import android.os.Build
import android.view.RoundedCorner
import androidx.annotation.RequiresApi
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.theme.isDark
import com.pixel.intelligentsearch.core.ui.rememberAnimationsEnabled
import com.pixel.intelligentsearch.core.util.findActivity
import com.pixel.intelligentsearch.feature.settings.bouncyClickable
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import org.intellij.lang.annotations.Language
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private val IS_ROBOLECTRIC: Boolean = isRobolectricTest

private val FALLBACK_SHADOW_LAYERS = floatArrayOf(9f, 6.5f, 4.2f, 2.2f, 1.0f)
private val FALLBACK_SHADOW_WEIGHTS = floatArrayOf(0.08f, 0.13f, 0.20f, 0.26f, 0.30f)

/**
 * Thread-safe bounded LIFO shader pool with generation tracking, idempotent checkout state,
 * and idle-vs-memory-pressure retention:
 * - [acquire] reuses the most recently warmed instance before calling [factory].
 * - [release] is idempotent per checkout and drops stale-generation instances checked out before
 *   a memory-pressure [clear].
 * - [trimIdle] retains up to [idleRetention] warm instances across routine overlay dismissals so
 *   reopening avoids synchronous SkSL compilation on the main thread.
 * - [clear] drops every pooled instance and bumps the generation under real memory pressure.
 */
internal class BoundedShaderPool<T : Any>(
    private val maxPoolSize: Int,
    private val idleRetention: Int = maxPoolSize,
    private val factory: () -> T?
) {
    class Pooled<T : Any> internal constructor(
        val value: T,
        internal val generation: Int,
        internal var checkedOut: Boolean = true
    )

    private val available = ArrayDeque<Pooled<T>>(maxPoolSize)
    private var generation = 0
    private var compileFailed = false

    @Synchronized
    fun acquire(): Pooled<T>? {
        if (available.isNotEmpty()) {
            val entry = available.removeLast()
            entry.checkedOut = true
            return entry
        }
        if (compileFailed) return null
        val created = factory()
        if (created == null) {
            compileFailed = true
            return null
        }
        return Pooled(created, generation, checkedOut = true)
    }

    @Synchronized
    fun release(entry: Pooled<T>) {
        if (!entry.checkedOut) return
        entry.checkedOut = false
        if (entry.generation != generation) return
        if (available.size >= maxPoolSize) return
        if (available.any { it.value === entry.value }) return
        available.addLast(entry)
    }

    @Synchronized
    fun trimIdle() {
        val target = idleRetention.coerceIn(0, maxPoolSize)
        while (available.size > target) {
            available.removeFirst()
        }
    }

    /** Pre-compiles up to [count] instances off the main thread without holding the lock across [factory]. */
    fun prewarm(count: Int) {
        val target = count.coerceIn(0, maxPoolSize)
        while (true) {
            val gen = synchronized(this) {
                if (compileFailed || available.size >= target) return
                generation
            }
            val created = factory()
            synchronized(this) {
                if (created == null) {
                    if (generation == gen) compileFailed = true
                    return
                }
                if (generation != gen || available.size >= target) return
                available.addLast(Pooled(created, gen, checkedOut = false))
            }
        }
    }

    @Synchronized
    fun clear() {
        available.clear()
        generation++
        compileFailed = false
    }

    @Synchronized
    internal fun availableCountForTest(): Int = available.size
}

/**
 * Process-scoped AGSL shader cache: compiles each [RuntimeShader] once per process rather than
 * synchronously compiling SkSL on the Main Thread every time the Gemini overlay opens.
 *
 * [acquireBarPlate] / [releaseBarPlate] pools separate [RuntimeShader] instances so simultaneously
 * drawn plates (e.g. `ShareScreenWithLivePill`, `UnifiedGeminiInputBar`, and pill chips during
 * mode crossfades) never clobber each other's uniforms within a single display list.
 *
 * Accessed on the UI thread during Compose composition / draw.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal object GeminiShaderCache {
    class CachedShader internal constructor(
        val shader: RuntimeShader,
        val brush: ShaderBrush,
        internal var poolEntry: BoundedShaderPool.Pooled<CachedShader>? = null
    )

    internal const val MAX_BAR_PLATE_POOL = 7
    internal const val IDLE_BAR_PLATE_RETENTION = 5
    private val barPlatePool = BoundedShaderPool(
        maxPoolSize = MAX_BAR_PLATE_POOL,
        idleRetention = IDLE_BAR_PLATE_RETENTION
    ) {
        compile("BarPlate", AGSL_OFFICIAL_GEMINI_BAR_PLATE)
    }

    private val starWaveLock = Any()
    private val glowingOrbLock = Any()
    private val openingEdgeWaveLock = Any()

    @Volatile
    private var starWaveResolved = false
    @Volatile
    private var starWaveCached: CachedShader? = null

    @Volatile
    private var glowingOrbResolved = false
    @Volatile
    private var glowingOrbCached: CachedShader? = null

    @Volatile
    private var openingEdgeWaveResolved = false
    @Volatile
    private var openingEdgeWaveCached: CachedShader? = null

    fun acquireBarPlate(): CachedShader? {
        val entry = barPlatePool.acquire() ?: return null
        entry.value.poolEntry = entry
        return entry.value
    }

    fun releaseBarPlate(shader: CachedShader) {
        val entry = shader.poolEntry ?: return
        shader.poolEntry = null
        barPlatePool.release(entry)
    }

    fun starWave(): CachedShader? {
        if (starWaveResolved) return starWaveCached
        return synchronized(starWaveLock) {
            if (!starWaveResolved) {
                starWaveCached = compile("StarWave", AGSL_GEMINI_STAR_WAVE)
                starWaveResolved = true
            }
            starWaveCached
        }
    }

    fun glowingOrb(): CachedShader? {
        if (glowingOrbResolved) return glowingOrbCached
        return synchronized(glowingOrbLock) {
            if (!glowingOrbResolved) {
                glowingOrbCached = compile("Orb", AGSL_GEMINI_GLOWING_ORB)
                glowingOrbResolved = true
            }
            glowingOrbCached
        }
    }

    fun openingEdgeWave(): CachedShader? {
        if (openingEdgeWaveResolved) return openingEdgeWaveCached
        return synchronized(openingEdgeWaveLock) {
            if (!openingEdgeWaveResolved) {
                openingEdgeWaveCached = compile("EdgeWave", AGSL_GEMINI_OPENING_EDGE_WAVE)
                openingEdgeWaveResolved = true
            }
            openingEdgeWaveCached
        }
    }

    /**
     * Pre-compiles the Gemini overlay's AGSL shaders off the main thread so cold opens never stall
     * on first-frame SkSL compilation. Each shader uses its own lock so a background prewarm never
     * stalls the main thread requesting a different shader.
     */
    fun prewarm() {
        openingEdgeWave()
        glowingOrb()
        starWave()
        barPlatePool.prewarm(IDLE_BAR_PLATE_RETENTION)
    }

    /** Retains warm shaders across routine idle dismissals while capping excess pooled bar plates. */
    fun trimIdle() {
        barPlatePool.trimIdle()
    }

    /** Drops cached native RuntimeShader instances when memory pressure requires full reclamation. */
    fun clear() {
        barPlatePool.clear()
        synchronized(starWaveLock) {
            starWaveCached = null
            starWaveResolved = false
        }
        synchronized(glowingOrbLock) {
            glowingOrbCached = null
            glowingOrbResolved = false
        }
        synchronized(openingEdgeWaveLock) {
            openingEdgeWaveCached = null
            openingEdgeWaveResolved = false
        }
    }

    private fun compile(label: String, source: String): CachedShader? =
        runCatching {
            val shader = RuntimeShader(source)
            CachedShader(shader, ShaderBrush(shader))
        }.onFailure {
            android.util.Log.e("GeminiBubbleRipple", "$label AGSL compile failed", it)
        }.getOrNull()
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class BarPlateShaderLease(val cached: GeminiShaderCache.CachedShader) : RememberObserver {
    private var released = false

    override fun onRemembered() = Unit

    override fun onForgotten() = release()

    override fun onAbandoned() = release()

    private fun release() {
        if (!released) {
            released = true
            GeminiShaderCache.releaseBarPlate(cached)
        }
    }
}

private class OfficialBarPlateDrawParams(
    radiusPx: Float,
    alpha: Float,
    bevelScale: Float,
    dpPx: Float,
    colors: OfficialBarPlateColors
) {
    var radiusPx by mutableFloatStateOf(radiusPx)
    var alpha by mutableFloatStateOf(alpha)
    var bevelScale by mutableFloatStateOf(bevelScale)
    var dpPx by mutableFloatStateOf(dpPx)
    var colors by mutableStateOf(colors)
}

/**
 * Dynamic Material You palette for the Gemini floating pill overlay, official Gemini Voice / Ask bars,
 * and official Gemini `+` attachment sheet — derived purely from Material You [ColorScheme] tokens
 * (`primary`, `primaryContainer`, `secondary`, `tertiary`, and `surface`).
 */
@Immutable
data class GeminiOverlayPalette(
    val isDark: Boolean,
    val scrimBottom: Color,
    val pillBase: Color,
    val pillBorderTop: Color,
    val buttonIcon: Color,
    val buttonActiveContainer: Color,
    val buttonActiveIcon: Color,
    val orbCore: Color,
    val orbMid: Color,
    val orbRim: Color,
    val halftoneAura: Color,
    val halftoneStar: Color,
    val halftoneWave: Color,
    val edgeDeep: Color,
    val edgeMain: Color,
    val edgeBright: Color,
    val edgeCore: Color,
    val edgeAccent: Color,
    val edgeAccent2: Color,
    val halftoneDot: Color,
    val sheetSurface: Color,
    val sheetTileContainer: Color,
    val sheetHandle: Color
)

/**
 * Keeps [c]'s Material You hue but lifts its saturation to at least [minSat] and sets its brightness to
 * [value]: Material You's dark-theme primaries are pastel (tone 80), so the opening glow would read as
 * near-white without this, while Gemini's bloom is vivid.
 */
private fun vivid(c: Color, minSat: Float, value: Float): Color {
    val hsv = FloatArray(3)
    android.graphics.Color.RGBToHSV(
        (c.red * 255f).toInt().coerceIn(0, 255),
        (c.green * 255f).toInt().coerceIn(0, 255),
        (c.blue * 255f).toInt().coerceIn(0, 255),
        hsv
    )
    hsv[1] = max(hsv[1], minSat).coerceAtMost(1f)
    hsv[2] = value.coerceIn(0f, 1f)
    return Color(android.graphics.Color.HSVToColor(hsv))
}

/** Builds the overlay's full dynamic Material You color tokens purely from [scheme]. */
fun geminiOverlayPalette(scheme: ColorScheme): GeminiOverlayPalette {
    val dark = scheme.isDark
    val barColors = officialBarPlateColors(scheme)
    // Opening bloom tones: the wallpaper's own Material You hues, lifted cleanly so dark OLED glows
    // stay luminous without clipping and light-mode blooms stay crisp and airy instead of dusty gray.
    val glowValue = if (dark) 1f else 0.92f
    val edgeMainTone = vivid(scheme.primary, if (dark) 0.58f else 0.62f, glowValue * 0.95f)
    val edgeBrightTone = vivid(scheme.primary, if (dark) 0.42f else 0.46f, glowValue)
    val warm = vivid(scheme.tertiary, if (dark) 0.64f else 0.66f, glowValue * 0.98f)
    val cool = vivid(lerp(scheme.primary, scheme.secondary, 0.58f), if (dark) 0.44f else 0.50f, glowValue * 0.90f)
    return if (dark) {
        GeminiOverlayPalette(
            isDark = true,
            scrimBottom = lerp(Color.Black, scheme.primaryContainer, 0.12f).copy(alpha = 0.22f),
            pillBase = barColors.core,
            pillBorderTop = barColors.topRim.copy(alpha = 0.40f),
            buttonIcon = scheme.onSurface,
            buttonActiveContainer = lerp(scheme.primaryContainer, scheme.primary, 0.135f),
            buttonActiveIcon = scheme.onPrimaryContainer,
            orbCore = lerp(Color(0xFF030203), scheme.primaryContainer, 0.06f),
            orbMid = lerp(Color(0xFF070507), lerp(scheme.primaryContainer, scheme.primary, 0.22f), 0.78f),
            orbRim = lerp(Color(0xFF0A070A), lerp(scheme.primaryContainer, scheme.primary, 0.36f), 0.80f),
            halftoneAura = barColors.velvet,
            halftoneStar = lerp(scheme.primaryContainer, scheme.primary, 0.58f),
            halftoneWave = lerp(scheme.primary, Color.White, 0.34f),
            edgeDeep = vivid(scheme.primary, 0.62f, 0.52f),
            edgeMain = edgeMainTone,
            edgeBright = edgeBrightTone,
            edgeCore = lerp(edgeBrightTone, Color.White, 0.48f),
            edgeAccent = warm,
            edgeAccent2 = cool,
            halftoneDot = lerp(edgeBrightTone, Color.White, 0.58f),
            sheetSurface = lerp(scheme.surface, Color(0xFF120F11), 0.25f),
            sheetTileContainer = lerp(scheme.surfaceContainerHigh, scheme.surfaceContainer, 0.22f),
            sheetHandle = scheme.onSurfaceVariant.copy(alpha = 0.78f)
        )
    } else {
        GeminiOverlayPalette(
            isDark = false,
            scrimBottom = scheme.surfaceContainerHighest.copy(alpha = 0.14f),
            pillBase = barColors.core,
            pillBorderTop = Color.White.copy(alpha = 0.72f),
            buttonIcon = scheme.onSurface,
            buttonActiveContainer = scheme.primaryContainer,
            buttonActiveIcon = scheme.onPrimaryContainer,
            orbCore = lerp(scheme.surfaceContainerLowest, scheme.primaryContainer, 0.10f),
            orbMid = lerp(scheme.surfaceContainerLowest, scheme.primaryContainer, 0.42f),
            orbRim = lerp(scheme.primaryContainer, scheme.primary, 0.24f),
            halftoneAura = lerp(scheme.primaryContainer, scheme.primary, 0.30f),
            halftoneStar = lerp(scheme.primaryContainer, scheme.primary, 0.64f),
            halftoneWave = scheme.primary,
            edgeDeep = vivid(scheme.primary, 0.48f, 0.80f),
            edgeMain = edgeMainTone,
            edgeBright = edgeBrightTone,
            edgeCore = lerp(edgeBrightTone, Color.White, 0.54f),
            edgeAccent = warm,
            edgeAccent2 = cool,
            halftoneDot = lerp(edgeBrightTone, Color.White, 0.62f),
            sheetSurface = scheme.surfaceContainerLow,
            sheetTileContainer = lerp(scheme.surfaceContainerHigh, scheme.primaryContainer, 0.14f),
            sheetHandle = scheme.onSurfaceVariant.copy(alpha = 0.68f)
        )
    }
}

@Immutable
private data class OfficialBarPlateColors(
    val isDark: Boolean,
    val core: Color,
    val velvet: Color,
    val side: Color,
    val rim: Color,
    val topRim: Color,
    val lightBorder: Color,
    val shadow: Color
)

private fun officialBarPlateColors(scheme: ColorScheme): OfficialBarPlateColors =
    if (scheme.isDark) {
        val core = lerp(Color(0xFF020202), scheme.primaryContainer, 0.03f)
        val velvet = lerp(Color(0xFF050405), lerp(scheme.primaryContainer, scheme.primary, 0.14f), 0.72f)
        val side = lerp(Color(0xFF050405), lerp(scheme.primaryContainer, scheme.primary, 0.16f), 0.66f)
        val rim = lerp(Color(0xFF080608), lerp(scheme.primaryContainer, scheme.primary, 0.28f), 0.72f)
        val topRim = lerp(Color(0xFF080608), lerp(scheme.primaryContainer, scheme.surfaceContainerHighest, 0.35f), 0.56f)
        OfficialBarPlateColors(
            isDark = true,
            core = core,
            velvet = velvet,
            side = side,
            rim = rim,
            topRim = topRim,
            lightBorder = Color.Transparent,
            shadow = Color.Black
        )
    } else {
        OfficialBarPlateColors(
            isDark = false,
            core = scheme.surfaceContainerLowest,
            velvet = lerp(scheme.surfaceContainerLowest, scheme.primaryContainer, 0.36f),
            side = lerp(scheme.surfaceContainerLowest, scheme.primaryContainer, 0.32f),
            rim = lerp(scheme.primaryContainer, scheme.surfaceContainerLowest, 0.15f),
            topRim = Color.White,
            lightBorder = scheme.outlineVariant,
            shadow = Color(0xFF0D0A12)
        )
    }

/**
 * Pixel-calibrated official Gemini Voice / Ask bar & chip glass plate (`nat_over_settings.png`,
 * `zoom_share_screen_chip.png`, `1929.png`, `1931.png`):
 * - Soft downward outer Gaussian elevation shadow (place BEFORE `.clip(...)` so the halo draws outside bounds!)
 * - Velvety obsidian-black upper-center core (`#050304` in Dark; frosted porcelain in Light)
 * - Rich lower upward Material You velvet rising smoothly from `v = 0.36`
 * - Broad `28.dp * bevelScale` silky semicircular side-cap cushion
 * - Wire-free concave `13.5.dp * bevelScale` inner bevel cushion + delicate `2.2.dp * bevelScale` specular edge
 * - Crisp `4.5.dp * bevelScale` top glass catchlight + subtle IGN OLED anti-banding dither
 */
@Composable
internal fun Modifier.officialGeminiBarPlate(
    cornerRadius: Dp,
    alpha: Float = 1f,
    bevelScale: Float = 1f
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val colors = remember(scheme) { officialBarPlateColors(scheme) }
    val density = LocalDensity.current
    val dpPx = density.density
    val radiusPx = with(density) { cornerRadius.toPx() }
    val shadowPadPx = with(density) { 12.dp.toPx() }
    val shadowBottomPadPx = with(density) { 16.dp.toPx() }
    val clampedAlpha = alpha.coerceIn(0f, 1f)
    val clampedBevel = bevelScale.coerceIn(0.35f, 1.5f)

    val cachedShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        remember {
            if (!IS_ROBOLECTRIC) {
                GeminiShaderCache.acquireBarPlate()?.let(::BarPlateShaderLease)
            } else {
                null
            }
        }?.cached
    } else {
        null
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && cachedShader != null) {
        val params = remember {
            OfficialBarPlateDrawParams(radiusPx, clampedAlpha, clampedBevel, dpPx, colors)
        }
        if (params.radiusPx != radiusPx) params.radiusPx = radiusPx
        if (params.alpha != clampedAlpha) params.alpha = clampedAlpha
        if (params.bevelScale != clampedBevel) params.bevelScale = clampedBevel
        if (params.dpPx != dpPx) params.dpPx = dpPx
        if (params.colors != colors) params.colors = colors
        val drawModifier = remember(cachedShader, params, shadowPadPx, shadowBottomPadPx) {
            Modifier.drawWithCache {
                val w = size.width.coerceAtLeast(1f)
                val h = size.height.coerceAtLeast(1f)
                val expandedTopLeft = Offset(-shadowPadPx, -shadowPadPx)
                val expandedSize = Size(w + 2f * shadowPadPx, h + shadowPadPx + shadowBottomPadPx)
                val shader = cachedShader.shader
                val brush = cachedShader.brush
                shader.setFloatUniform("uSize", w, h)
                var lastRadius = Float.NaN
                var lastDp = Float.NaN
                var lastAlpha = Float.NaN
                var lastBevel = Float.NaN
                var lastColors: OfficialBarPlateColors? = null
                onDrawBehind {
                    val r = params.radiusPx
                    if (r != lastRadius) {
                        lastRadius = r
                        shader.setFloatUniform("uRadius", r)
                    }
                    val dp = params.dpPx
                    if (dp != lastDp) {
                        lastDp = dp
                        shader.setFloatUniform("uDp", dp)
                    }
                    val a = params.alpha
                    if (a != lastAlpha) {
                        lastAlpha = a
                        shader.setFloatUniform("uAlpha", a)
                    }
                    val bevel = params.bevelScale
                    if (bevel != lastBevel) {
                        lastBevel = bevel
                        shader.setFloatUniform("uBevelScale", bevel)
                    }
                    val currentColors = params.colors
                    if (currentColors != lastColors) {
                        lastColors = currentColors
                        shader.setFloatUniform("uIsDark", if (currentColors.isDark) 1f else 0f)
                        shader.setColorUniform("uCore", currentColors.core)
                        shader.setColorUniform("uVelvet", currentColors.velvet)
                        shader.setColorUniform("uSide", currentColors.side)
                        shader.setColorUniform("uRim", currentColors.rim)
                        shader.setColorUniform("uTopRim", currentColors.topRim)
                        shader.setColorUniform("uBorder", currentColors.lightBorder)
                        shader.setColorUniform("uShadow", currentColors.shadow)
                    }
                    drawRect(brush = brush, topLeft = expandedTopLeft, size = expandedSize)
                }
            }
        }
        return this.then(drawModifier)
    }

    return this.drawWithCache {
        val w = size.width.coerceAtLeast(1f)
        val h = size.height.coerceAtLeast(1f)
        val r = min(radiusPx, min(w, h) * 0.5f)
        val corner = CornerRadius(r, r)
        val pillPath = Path().apply { addRoundRect(RoundRect(0f, 0f, w, h, corner)) }
        val shadowPeak = (if (colors.isDark) 0.26f else 0.10f) * clampedAlpha
        val shadowOffsetY = 3.5.dp.toPx()

        val velvetPeak = (if (colors.isDark) 0.56f else 0.34f) * clampedAlpha
        val velvetBrush = Brush.verticalGradient(
            0.00f to Color.Transparent,
            0.36f to Color.Transparent,
            0.55f to colors.velvet.copy(alpha = velvetPeak * 0.11f),
            0.72f to colors.velvet.copy(alpha = velvetPeak * 0.35f),
            0.86f to colors.velvet.copy(alpha = velvetPeak * 0.66f),
            1.00f to colors.velvet.copy(alpha = velvetPeak),
            startY = 0f,
            endY = h
        )

        val sideW = min((28f * clampedBevel).dp.toPx(), w * 0.5f)
        val sidePeak = (if (colors.isDark) 0.36f else 0.24f) * (0.72f + 0.28f * clampedBevel) * clampedAlpha
        val leftSideBrush = Brush.horizontalGradient(
            0.00f to colors.side.copy(alpha = sidePeak),
            0.25f to colors.side.copy(alpha = sidePeak * 0.56f),
            0.55f to colors.side.copy(alpha = sidePeak * 0.20f),
            1.00f to Color.Transparent,
            startX = 0f,
            endX = sideW
        )
        val rightSideBrush = Brush.horizontalGradient(
            0.00f to Color.Transparent,
            0.45f to colors.side.copy(alpha = sidePeak * 0.20f),
            0.75f to colors.side.copy(alpha = sidePeak * 0.56f),
            1.00f to colors.side.copy(alpha = sidePeak),
            startX = w - sideW,
            endX = w
        )
        val topCornerMaskBrush = if (h > 2f * r + 1f) {
            Brush.verticalGradient(
                0.0f to colors.core.copy(alpha = 0.60f * clampedAlpha),
                1.0f to Color.Transparent,
                startY = 0f,
                endY = h * 0.24f
            )
        } else {
            null
        }

        val rimScale = (if (colors.isDark) 1.0f else 0.52f) * (0.78f + 0.22f * clampedBevel) * clampedAlpha
        val botDepth = 13.5f * clampedBevel
        val sideDepth = 8.5f * clampedBevel
        val specDepth = 2.2f * clampedBevel
        fun fBot(d: Float): Float {
            val c = 0.46f * (1f - d / botDepth).coerceIn(0f, 1f).pow(2.35f)
            val s = 0.36f * (1f - d / specDepth).coerceIn(0f, 1f).pow(1.70f)
            return ((c + s * (1f - c)) * rimScale).coerceIn(0f, 0.90f)
        }
        fun fSide(d: Float): Float {
            val c = 0.22f * (1f - d / sideDepth).coerceIn(0f, 1f).pow(2.35f)
            val s = 0.16f * (1f - d / specDepth).coerceIn(0f, 1f).pow(1.70f)
            return ((c + s * (1f - c)) * rimScale).coerceIn(0f, 0.82f)
        }
        val bevelStrokes = (11 downTo 0).map { k ->
            val dCurr = (k + 1) * (botDepth / 12f)
            val dPrev = (k + 2) * (botDepth / 12f)
            val aBot = ((fBot(dCurr) - fBot(dPrev)) / (1f - fBot(dPrev)).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            val aSide = ((fSide(dCurr) - fSide(dPrev)) / (1f - fSide(dPrev)).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            val strokeBrush = Brush.verticalGradient(
                0.00f to Color.Transparent,
                0.22f to colors.rim.copy(alpha = aSide),
                0.70f to colors.rim.copy(alpha = aSide),
                0.92f to colors.rim.copy(alpha = aBot),
                1.00f to colors.rim.copy(alpha = aBot),
                startY = 0f,
                endY = h
            )
            strokeBrush to Stroke(width = 2f * dCurr.dp.toPx())
        }

        val topDepth = 4.5f * clampedBevel
        val topPeak = (if (colors.isDark) 0.40f else 0.68f) * (0.72f + 0.28f * clampedBevel) * clampedAlpha
        fun fTop(d: Float): Float = topPeak * (1f - d / topDepth).coerceIn(0f, 1f).pow(2.15f)
        val topStrokes = (5 downTo 0).map { k ->
            val dCurr = (k + 1) * (topDepth / 6f)
            val dPrev = (k + 2) * (topDepth / 6f)
            val aTop = ((fTop(dCurr) - fTop(dPrev)) / (1f - fTop(dPrev)).coerceAtLeast(0.01f)).coerceIn(0f, 1f)
            val strokeBrush = Brush.verticalGradient(
                0.00f to colors.topRim.copy(alpha = aTop),
                0.18f to Color.Transparent,
                1.00f to Color.Transparent,
                startY = 0f,
                endY = h
            )
            strokeBrush to Stroke(width = 2f * dCurr.dp.toPx())
        }
        val lightBorderStroke = if (!colors.isDark) Stroke(width = 0.85.dp.toPx()) else null

        onDrawBehind {
            for (i in FALLBACK_SHADOW_LAYERS.indices) {
                val pad = FALLBACK_SHADOW_LAYERS[i] * dpPx
                val sr = r + pad * 0.72f
                drawRoundRect(
                    color = colors.shadow.copy(alpha = (shadowPeak * FALLBACK_SHADOW_WEIGHTS[i]).coerceIn(0f, 0.42f)),
                    topLeft = Offset(-pad, -pad + shadowOffsetY),
                    size = Size(w + 2f * pad, h + 2f * pad),
                    cornerRadius = CornerRadius(sr, sr)
                )
            }

            clipPath(pillPath) {
                drawRect(color = colors.core.copy(alpha = clampedAlpha))
                drawRect(brush = velvetBrush)
                drawRect(brush = leftSideBrush, topLeft = Offset.Zero, size = Size(sideW, h))
                drawRect(brush = rightSideBrush, topLeft = Offset(w - sideW, 0f), size = Size(sideW, h))
                if (topCornerMaskBrush != null) {
                    drawRect(brush = topCornerMaskBrush, topLeft = Offset.Zero, size = Size(w, h * 0.24f))
                }
                for ((strokeBrush, stroke) in bevelStrokes) {
                    drawRoundRect(brush = strokeBrush, cornerRadius = corner, style = stroke)
                }
                for ((strokeBrush, stroke) in topStrokes) {
                    drawRoundRect(brush = strokeBrush, cornerRadius = corner, style = stroke)
                }
                if (lightBorderStroke != null) {
                    drawRoundRect(
                        color = colors.lightBorder.copy(alpha = 0.28f * clampedAlpha),
                        cornerRadius = corner,
                        style = lightBorderStroke
                    )
                }
            }
        }
    }
}

@Language("AGSL")
internal val AGSL_OFFICIAL_GEMINI_BAR_PLATE = """
    uniform float2 uSize;
    uniform float uRadius;
    uniform float uDp;
    uniform float uAlpha;
    uniform float uIsDark;
    uniform float uBevelScale;
    uniform half4 uCore;
    uniform half4 uVelvet;
    uniform half4 uSide;
    uniform half4 uRim;
    uniform half4 uTopRim;
    uniform half4 uBorder;
    uniform half4 uShadow;

    float safePow(float x, float p) {
        return x > 1e-5 ? pow(x, p) : 0.0;
    }

    float sdRoundedBox(float2 p, float2 halfDims, float r) {
        float2 q = abs(p) - halfDims + r;
        return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    }

    float ign(float2 fragPx) {
        return fract(52.9829189 * fract(dot(fragPx, float2(0.06711056, 0.00583715))));
    }

    half4 main(float2 p) {
        float dp = max(uDp, 0.5);
        float bs = clamp(uBevelScale, 0.35, 1.5);
        float2 hd = uSize * 0.5;
        float2 pos = p - hd;
        float r = min(uRadius, min(hd.x, hd.y));
        float dist = sdRoundedBox(pos, hd, r);

        // Subtle downward drop-shadow (decays cleanly to 0 before 12dp drawRect edge — no dark halo smudge)
        float2 shadowPos = pos - float2(0.0, 3.5 * dp);
        float2 shadowHd = max(hd - float2(0.5 * dp, 0.5 * dp), float2(1.0));
        float shadowDist = sdRoundedBox(shadowPos, shadowHd, max(r - 0.5 * dp, 0.0));
        float dOutDp = max(0.0, shadowDist) / dp;
        float shadowSigma = mix(4.8, 5.5, uIsDark);
        float shadowPeak = mix(0.10, 0.26, uIsDark);
        float shadowA = shadowPeak
            * exp(-(dOutDp * dOutDp) / (2.0 * shadowSigma * shadowSigma))
            * (1.0 - smoothstep(8.5, 12.0, dOutDp));

        float shapeAlpha = clamp(0.5 - dist, 0.0, 1.0);
        float masterA = clamp(uAlpha, 0.0, 1.0);
        if (shapeAlpha <= 0.0) {
            if (shadowA <= 0.002) return half4(0.0);
            half sa = half(shadowA * masterA);
            return half4(uShadow.rgb * sa, sa);
        }

        float dIn = max(0.0, -dist) / dp;
        float v = clamp(p.y / max(uSize.y, 1.0), 0.0, 1.0);
        float dSideDp = min(max(p.x, 0.0), max(uSize.x - p.x, 0.0)) / dp;

        float eps = 0.5 * dp;
        float gx = sdRoundedBox(pos + float2(eps, 0.0), hd, r) - sdRoundedBox(pos - float2(eps, 0.0), hd, r);
        float gy = sdRoundedBox(pos + float2(0.0, eps), hd, r) - sdRoundedBox(pos - float2(0.0, eps), hd, r);
        float gLen = length(float2(gx, gy));
        float ny = gLen > 1e-4 ? (gy / gLen) : 1.0;

        // Layer 1: Rich lower upward velvet glow (rising smoothly from v = 0.36)
        float tVelvet = clamp((v - 0.36) / 0.64, 0.0, 1.0);
        float velvetBottom = mix(0.34, 0.56, uIsDark) * safePow(tVelvet, 1.85);

        // Layer 2: Broad 28dp*bs silky semicircular side-cap cushion
        float tSide = clamp(1.0 - dSideDp / (28.0 * bs), 0.0, 1.0);
        float sideVertMask = mix(0.28, 1.0, smoothstep(0.05, 0.55, v));
        float velvetSide = mix(0.24, 0.36, uIsDark) * (0.72 + 0.28 * bs) * safePow(tSide, 2.05) * sideVertMask;

        // Layer 3: Wire-free concave glass inner bevel cushion + delicate specular edge
        float botFactor = smoothstep(-0.25, 0.85, ny);
        float sideFactor = (1.0 - abs(ny)) * mix(0.55, 1.0, smoothstep(0.15, 0.75, v));
        float cushionDepth = mix(8.5, 13.5, botFactor) * bs;
        float tCushion = clamp(1.0 - dIn / max(cushionDepth, 0.5), 0.0, 1.0);
        float tSpec = clamp(1.0 - dIn / max(2.2 * bs, 0.5), 0.0, 1.0);
        float rimScale = mix(0.52, 1.0, uIsDark) * (0.78 + 0.22 * bs);
        float innerCushion = (0.46 * botFactor + 0.22 * sideFactor) * safePow(tCushion, 2.35) * rimScale;
        float edgeSpec = (0.36 * botFactor + 0.16 * sideFactor) * safePow(tSpec, 1.70) * rimScale;

        // Layer 4: Crisp 4.5dp*bs top glass catchlight (strictly edge0 < edge1 in smoothstep!)
        float topFactor = 1.0 - smoothstep(-0.82, 0.05, ny);
        float tTop = clamp(1.0 - dIn / max(4.5 * bs, 0.5), 0.0, 1.0);
        float topHairline = mix(0.68, 0.40, uIsDark) * (0.72 + 0.28 * bs) * safePow(tTop, 2.15) * topFactor;

        half3 col = uCore.rgb;
        col = mix(col, uVelvet.rgb, half(velvetBottom));
        col = mix(col, uSide.rgb, half(velvetSide));
        col = mix(col, uRim.rgb, half(clamp(innerCushion, 0.0, 0.90)));
        col = mix(col, uRim.rgb, half(clamp(edgeSpec, 0.0, 0.82)));
        col = mix(col, uTopRim.rgb, half(clamp(topHairline, 0.0, 0.90)));

        if (uIsDark < 0.5) {
            float bMask = clamp(1.0 - dIn / 0.85, 0.0, 1.0) * 0.28;
            col = mix(col, uBorder.rgb, half(bMask));
        } else {
            col = clamp(col + half((ign(p) - 0.5) / 255.0), half(0.0), half(1.0));
        }

        // Exact antialiased SrcOver: translucent bar plate over outer ambient elevation shadow
        half pa = half(shapeAlpha * masterA);
        half sa = half(shadowA * masterA);
        half outA = clamp(pa + sa * (1.0 - pa), 0.0, 1.0);
        half3 premulRgb = col * pa + uShadow.rgb * sa * (1.0 - pa);
        return half4(premulRgb, outA);
    }
"""

/**
 * Official Gemini 4-point sparkle halftone field around the pill orb (`G4NeuralMotionShaders`
 * astroid-to-dot anti-pixelation + `SamsyPlate` Picard curl-noise wave): full-bodied upright concave
 * stars on a 45-degree diamond lattice that smoothly round into silky micro-pearls at small radii,
 * driven by a synchronized `1.25s` curved upward wave that fades cleanly to zero when opening finishes.
 */
@Composable
internal fun GeminiBubbleRippleField(
    palette: GeminiOverlayPalette,
    appear: () -> Float,
    modifier: Modifier = Modifier,
    size: Dp = 264.dp,
    orbRimRadius: Dp = 41.5.dp,
    waveStrength: () -> Float = { 0f },
    time: () -> Float = { 0f },
    lowPower: Boolean = false
) {
    val view = LocalView.current
    val wideGamut = remember(view) {
        view.context.findActivity()?.window?.colorMode == ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
    }
    val cachedShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !IS_ROBOLECTRIC) {
            GeminiShaderCache.starWave()
        } else {
            null
        }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && cachedShader != null) {
        val shader = cachedShader.shader
        val brush = cachedShader.brush
        Box(
            modifier = modifier
                .requiredSize(size)
                .drawWithCache {
                    val w = this.size.width.coerceAtLeast(1f)
                    val h = this.size.height.coerceAtLeast(1f)
                    val dpPx = density
                    val orbRDp = orbRimRadius.value.coerceAtLeast(1f)
                    shader.setFloatUniform("uSize", w, h)
                    shader.setFloatUniform("uDp", dpPx)
                    shader.setFloatUniform("uOrbR", orbRDp)
                    shader.setFloatUniform("uDark", if (palette.isDark) 1f else 0f)
                    shader.setFloatUniform("uLowPower", if (lowPower) 1f else 0f)
                    shader.setLinearColorUniform("uAura", palette.halftoneAura, wideGamut)
                    shader.setLinearColorUniform("uStar", palette.halftoneStar, wideGamut)
                    shader.setLinearColorUniform("uWave", palette.halftoneWave, wideGamut)
                    onDrawBehind {
                        val a = appear().coerceIn(0f, 1f)
                        if (a <= 0.005f) return@onDrawBehind
                        shader.setFloatUniform("uAppear", a)
                        shader.setFloatUniform("uWaveStrength", waveStrength().coerceIn(0f, 1f))
                        shader.setFloatUniform("uTime", time())
                        drawRect(brush = brush)
                    }
                }
        )
    } else {
        GeminiBubbleRippleFallback(
            palette = palette,
            appear = appear,
            size = size,
            orbRimRadius = orbRimRadius,
            modifier = modifier,
            waveStrength = waveStrength,
            time = time,
            lowPower = lowPower
        )
    }
}

/**
 * Soft-rimmed luminous Material You orb matching [AGSL_OFFICIAL_GEMINI_BAR_PLATE]: velvety gradient
 * interior, pillowy pearlescent Gaussian rim halo, and a synchronized curved upward wave glow during
 * the `1.25s` opening animation. Handles [appear] inside the shader so no offscreen alpha layer is
 * needed.
 */
@Composable
internal fun GeminiGlowingOrb(
    palette: GeminiOverlayPalette,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    orbSize: Dp = 92.dp,
    appear: () -> Float = { 1f },
    waveStrength: () -> Float = { 0f },
    time: () -> Float = { 0f },
    enabled: Boolean = true
) {
    val view = LocalView.current
    val wideGamut = remember(view) {
        view.context.findActivity()?.window?.colorMode == ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
    }
    val cachedShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !IS_ROBOLECTRIC) {
            GeminiShaderCache.glowingOrb()
        } else {
            null
        }
    }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(orbSize)
            .semantics {
                contentDescription = "Ask Gemini"
                role = Role.Button
            }
            .then(
                if (enabled) {
                    Modifier.bouncyClickable(shape = CircleShape, role = Role.Button, onClick = onClick)
                } else {
                    Modifier.clip(CircleShape)
                }
            )
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && cachedShader != null) {
            val shader = cachedShader.shader
            val brush = cachedShader.brush
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val w = this.size.width.coerceAtLeast(1f)
                        val h = this.size.height.coerceAtLeast(1f)
                        val dpPx = density
                        shader.setFloatUniform("uSize", w, h)
                        shader.setFloatUniform("uDp", dpPx)
                        shader.setFloatUniform("uDark", if (palette.isDark) 1f else 0f)
                        shader.setColorUniform("uCore", palette.orbCore)
                        shader.setColorUniform("uMid", palette.orbMid)
                        shader.setColorUniform("uRim", palette.orbRim)
                        shader.setLinearColorUniform("uWave", palette.halftoneWave, wideGamut)
                        onDrawBehind {
                            val a = appear().coerceIn(0f, 1f)
                            if (a <= 0.004f) return@onDrawBehind
                            shader.setFloatUniform("uAppear", a)
                            shader.setFloatUniform("uWaveStrength", waveStrength().coerceIn(0f, 1f))
                            shader.setFloatUniform("uTime", time())
                            drawRect(brush = brush)
                        }
                    }
            )
        } else {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawWithCache {
                        val maxR = this.size.minDimension / 2f
                        val center = Offset(this.size.width / 2f, this.size.height / 2f)
                        val coreR = maxR * 0.90f
                        val core = palette.orbCore
                        val mid = palette.orbMid
                        val rim = palette.orbRim
                        val shadowColor = if (palette.isDark) Color.Black else Color(0xFF0D0A12)
                        val shadowCenter = Offset(center.x, center.y + 2.dp.toPx())
                        val shadowRadius = maxR * 0.985f

                        val shadowBrush = Brush.radialGradient(
                            0.00f to shadowColor.copy(alpha = if (palette.isDark) 0.32f else 0.12f),
                            0.86f to shadowColor.copy(alpha = if (palette.isDark) 0.24f else 0.08f),
                            1.00f to Color.Transparent,
                            center = shadowCenter,
                            radius = shadowRadius
                        )
                        val velvetPeak = if (palette.isDark) 0.72f else 0.56f
                        val velvetBrush = Brush.verticalGradient(
                            0.00f to Color.Transparent,
                            0.32f to Color.Transparent,
                            0.68f to mid.copy(alpha = velvetPeak * 0.48f),
                            1.00f to mid.copy(alpha = velvetPeak),
                            startY = center.y - coreR,
                            endY = center.y + coreR
                        )
                        val rimBrush = Brush.radialGradient(
                            0.00f to Color.Transparent,
                            0.66f to Color.Transparent,
                            0.88f to rim.copy(alpha = if (palette.isDark) 0.42f else 0.34f),
                            1.00f to rim.copy(alpha = if (palette.isDark) 0.78f else 0.58f),
                            center = center,
                            radius = coreR
                        )
                        val topCatch = if (palette.isDark) palette.pillBorderTop else Color.White.copy(alpha = 0.75f)
                        val topCatchBrush = Brush.verticalGradient(
                            0.00f to topCatch.copy(alpha = if (palette.isDark) 0.42f else 0.68f),
                            0.18f to Color.Transparent,
                            1.00f to Color.Transparent,
                            startY = center.y - coreR,
                            endY = center.y + coreR
                        )
                        val waveRadius = coreR * 0.96f
                        val waveBrush = Brush.radialGradient(
                            0.00f to palette.edgeCore.copy(alpha = if (palette.isDark) 0.42f else 0.36f),
                            0.48f to palette.halftoneWave.copy(alpha = if (palette.isDark) 0.24f else 0.18f),
                            1.00f to Color.Transparent,
                            center = Offset.Zero,
                            radius = waveRadius
                        )
                        val orbRimCausticBrush = Brush.radialGradient(
                            0.00f to Color.Transparent,
                            0.68f to Color.Transparent,
                            0.90f to palette.halftoneWave.copy(alpha = if (palette.isDark) 0.24f else 0.18f),
                            1.00f to palette.edgeCore.copy(alpha = if (palette.isDark) 0.44f else 0.34f),
                            center = center,
                            radius = coreR
                        )
                        val orbClipPath = Path().apply {
                            addOval(Rect(center.x - coreR, center.y - coreR, center.x + coreR, center.y + coreR))
                        }

                        onDrawBehind {
                            val a = appear().coerceIn(0f, 1f)
                            if (a <= 0.004f) return@onDrawBehind
                            val ws = waveStrength().coerceIn(0f, 1f)
                            val t = time()

                            // Soft ambient elevation shadow inside the 92dp bounds (matches officialGeminiBarPlate)
                            drawCircle(
                                brush = shadowBrush,
                                radius = shadowRadius,
                                center = shadowCenter,
                                alpha = a
                            )

                            // Obsidian-velvet (Dark) / porcelain-velvet (Light) body matching the speaking/typing bar
                            drawCircle(
                                color = core.copy(alpha = a),
                                radius = coreR,
                                center = center
                            )
                            drawCircle(
                                brush = velvetBrush,
                                radius = coreR,
                                center = center,
                                alpha = a
                            )

                            // Wire-free concave inner bevel cushion + delicate top catchlight matching officialGeminiBarPlate
                            drawCircle(
                                brush = rimBrush,
                                radius = coreR,
                                center = center,
                                alpha = a
                            )
                            drawCircle(
                                brush = topCatchBrush,
                                radius = coreR,
                                center = center,
                                alpha = a
                            )

                            if (ws > 0.01f) {
                                val uWave = (t / OPENING_WAVE_SECONDS).coerceIn(0f, 1f)
                                val crestY = center.y + coreR * (0.85f - 1.65f * smoothStep(0.04f, 0.78f, uWave))
                                val crestEnv = (smoothStep(0.02f, 0.16f, uWave) * (1f - smoothStep(0.46f, 0.92f, uWave)) * ws * a)
                                    .coerceIn(0f, 1f)
                                if (crestEnv > 0.005f) {
                                    clipPath(orbClipPath) {
                                        translate(left = center.x, top = crestY) {
                                            drawCircle(
                                                brush = waveBrush,
                                                radius = waveRadius,
                                                center = Offset.Zero,
                                                alpha = crestEnv
                                            )
                                        }
                                        drawCircle(
                                            brush = orbRimCausticBrush,
                                            radius = coreR,
                                            center = center,
                                            alpha = crestEnv * 0.85f
                                        )
                                    }
                                }
                            }
                        }
                    }
            )
        }
    }
}

/**
 * Official Pixel 11 Pro XL 11-dot true-speech-gated voice equalizer calibrated against
 * `gem_voice_start.mp4`, `live_gem_voice_active.png`, `zoom_1933_voice_frames.png`, and `sa3_swipe1_filmstrip.png`:
 * - Waits completely calm as 11 equal circular dots (`3.2dp × 3.2dp` ≈ `8×8px` AA, `112dp` span, `10.88dp` pitch)
 *   with ZERO opening spike and ZERO synthetic idle wave until calibrated real speech is detected.
 * - On speech, launches a zero-latency center-out symmetric wave (`27 bars/sec`, `185ms` center -> edge) with the
 *   measured official bell taper (`[1.00, 0.90, 0.74, 0.55, 0.37, 0.22]`, matching `42px@d2 -> 18px@d5`) and
 *   collapses cleanly back to 11 calm circular dots within `~220ms` of silence (0 redraws at rest).
 */
@Composable
internal fun GeminiVoiceDotsEqualizer(
    voiceLevel: () -> Float,
    color: Color,
    modifier: Modifier = Modifier,
    isSpeechActive: Boolean = false,
    speechPulseKey: Any = Unit
) {
    val animationsEnabled by rememberAnimationsEnabled()
    val lifecycleOwner = LocalLifecycleOwner.current
    val latestVoiceLevel by rememberUpdatedState(voiceLevel)
    val latestSpeechActive by rememberUpdatedState(isSpeechActive)
    // 7-tap continuous shift register: ring[0] tracks live center energy (0ms lag);
    // ring[1..6] hold historical hops so d=1..5 interpolate with exact C0 continuity across hops.
    val ring = remember { FloatArray(7) }
    var hopFrac by remember { mutableFloatStateOf(0f) }
    var frameTick by remember { mutableIntStateOf(0) }
    val fallbackWordImpulse = remember { floatArrayOf(0f) }
    var wordPulseVersion by remember { mutableIntStateOf(0) }
    var prevAlnumCount by remember { mutableIntStateOf(0) }

    // Fallback syllable pulse ONLY if new alphanumeric words arrive while acoustic RMS is unavailable/silent.
    LaunchedEffect(speechPulseKey) {
        val text = speechPulseKey as? String ?: ""
        val alnumCount = text.count { it.isLetterOrDigit() }
        if (alnumCount > prevAlnumCount && latestVoiceLevel() < 0.06f) {
            fallbackWordImpulse[0] = 0.48f
            wordPulseVersion++
        }
        prevAlnumCount = alnumCount
    }

    LaunchedEffect(lifecycleOwner, animationsEnabled) {
        if (!animationsEnabled) {
            ring.fill(0f)
            hopFrac = 0f
            fallbackWordImpulse[0] = 0f
            frameTick = 0
            return@LaunchedEffect
        }
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            ring.fill(0f)
            hopFrac = 0f
            fallbackWordImpulse[0] = 0f
            frameTick++
            try {
                var lastFrame = 0L
                var fastEnv = 0f
                var slowEnv = 0f
                var acc = 0f
                var settledAtRest = true
                val hopRate = 27f
                val hopDt = 1f / hopRate

                while (isActive) {
                    if (settledAtRest && latestVoiceLevel() <= 0.005f && fallbackWordImpulse[0] <= 0.005f) {
                        // Sleep with zero Choreographer wakeups while waiting calmly at rest so LTPO can downclock.
                        val startPulseVersion = wordPulseVersion
                        snapshotFlow {
                            latestVoiceLevel() > 0.005f || wordPulseVersion != startPulseVersion
                        }.first { it }
                        lastFrame = 0L
                    }
                    withFrameNanos { frameTime ->
                        if (lastFrame == 0L) lastFrame = frameTime
                        val dt = ((frameTime - lastFrame) / 1_000_000_000f).coerceIn(0f, 0.05f)
                        lastFrame = frameTime

                        fallbackWordImpulse[0] = (fallbackWordImpulse[0] - dt * 3.8f).coerceAtLeast(0f)
                        val gatedRaw = latestVoiceLevel().coerceIn(0f, 1f)
                        val raw = if (gatedRaw > 0.005f || fallbackWordImpulse[0] > 0.005f) {
                            max(gatedRaw, fallbackWordImpulse[0])
                        } else {
                            0f
                        }

                        val fastTau = if (raw > fastEnv) 0.016f else 0.048f
                        fastEnv += (raw - fastEnv) * (1f - exp(-dt / fastTau))
                        val slowTau = if (raw > slowEnv) 0.14f else 0.20f
                        slowEnv += (raw - slowEnv) * (1f - exp(-dt / slowTau))

                        if (raw == 0f && fastEnv < 0.008f) {
                            fastEnv = 0f
                            slowEnv = 0f
                        }

                        val syllableKick = if (raw > 0.01f || latestSpeechActive) {
                            ((fastEnv - slowEnv) * 1.15f).coerceIn(0f, 0.26f)
                        } else {
                            0f
                        }
                        val pulseDrive = (fastEnv + syllableKick).coerceIn(0f, 1f)

                        ring[0] = pulseDrive
                        acc += dt
                        while (acc >= hopDt) {
                            for (k in 6 downTo 1) ring[k] = ring[k - 1]
                            acc -= hopDt
                        }
                        hopFrac = (acc * hopRate).coerceIn(0f, 1f)

                        var anyActive = false
                        for (k in 0..6) {
                            if (ring[k] > 0.002f) {
                                anyActive = true
                                break
                            }
                        }
                        if (!anyActive && fallbackWordImpulse[0] <= 0.005f) {
                            ring.fill(0f)
                            if (!settledAtRest) {
                                settledAtRest = true
                                frameTick++
                            }
                        } else {
                            settledAtRest = false
                            frameTick++
                        }
                    }
                }
            } finally {
                ring.fill(0f)
                hopFrac = 0f
                fallbackWordImpulse[0] = 0f
                frameTick++
            }
        }
    }

    val spatialWeight = remember { floatArrayOf(1.00f, 0.90f, 0.74f, 0.55f, 0.37f, 0.22f) }

    Canvas(
        modifier = modifier
            .width(112.dp)
            .height(32.dp)
            .semantics { contentDescription = "Listening to Gemini" }
    ) {
        val tick = frameTick
        val count = 11
        val barWidth = 3.2.dp.toPx()
        val gap = (size.width - count * barWidth) / (count - 1)
        val centerY = size.height / 2f
        val baseH = barWidth
        val maxBoost = 24.8.dp.toPx()
        val frac = hopFrac
        val staticLoud = if (!animationsEnabled) latestVoiceLevel().coerceIn(0f, 1f) else 0f

        for (i in 0 until count) {
            val d = abs(i - 5)
            val waveEnergy = if (animationsEnabled) {
                if (tick == 0) {
                    0f
                } else {
                    val tap = if (d == 0) ring[0] else ring[d] + (ring[d - 1] - ring[d]) * frac
                    (tap * spatialWeight[d]).coerceIn(0f, 1f)
                }
            } else {
                staticLoud * spatialWeight[d]
            }
            val barH = (baseH + waveEnergy * maxBoost).coerceIn(barWidth, size.height)
            val x = i * (barWidth + gap)
            val radius = barWidth / 2f
            drawRoundRect(
                color = color,
                topLeft = Offset(x, centerY - barH / 2f),
                size = Size(barWidth, barH),
                cornerRadius = CornerRadius(radius, radius)
            )
        }
    }
}

/**
 * CPU mirror of [AGSL_GEMINI_STAR_WAVE] for API 31–32 and Robolectric goldens: full-bodied upright
 * 4-point Gemini concave sparkles (`1927.png`) on a 45-degree diamond lattice that round smoothly into
 * soft circular pearls at small radii (zero pixelation), driven by Google's curl-noise + curved upward
 * wall wave when [waveStrength] > 0 and resting cleanly as the `1927.png` halo when [waveStrength] == 0.
 */
@Composable
private fun GeminiBubbleRippleFallback(
    palette: GeminiOverlayPalette,
    appear: () -> Float,
    size: Dp,
    orbRimRadius: Dp,
    modifier: Modifier = Modifier,
    waveStrength: () -> Float = { 0f },
    time: () -> Float = { 0f },
    lowPower: Boolean = false
) {
    val starPath = remember { Path() }
    Box(
        modifier = modifier
            .requiredSize(size)
            .drawWithCache {
                val dpPx = density
                val cx = this.size.width / 2f
                val cy = this.size.height / 2f
                val center = Offset(cx, cy)
                val maxRDp = min(cx, cy) / dpPx
                val orbR = orbRimRadius.value.coerceAtLeast(1f)
                val fieldR = orbR * STAR_FIELD_RADIUS_FACTOR
                val mistOuterDp = min(orbR * 2.25f, maxRDp * 0.94f)
                val mistOuterPx = mistOuterDp * dpPx
                val mistInner = (orbR * 0.94f / mistOuterDp).coerceIn(0.05f, 0.65f)
                val mistMid = ((orbR * 1.48f) / mistOuterDp).coerceIn(mistInner + 0.05f, 0.85f)
                val mistBrush = Brush.radialGradient(
                    0.00f to palette.halftoneAura.copy(alpha = 1f),
                    mistInner to palette.halftoneAura.copy(alpha = 1f),
                    mistMid to palette.halftoneAura.copy(alpha = 0.36f),
                    1.00f to Color.Transparent,
                    center = center,
                    radius = mistOuterPx
                )
                val sqrt2Inv = 0.70710678f
                val cells = (fieldR * 1.12f / STAR_PITCH_DP).toInt() + 2

                onDrawBehind {
                    val a = appear().coerceIn(0f, 1f)
                    if (a <= 0.005f) return@onDrawBehind
                    val ws = waveStrength().coerceIn(0f, 1f)
                    val t = time()
                    val u = (t / OPENING_WAVE_SECONDS).coerceIn(0f, 1f)

                    // Soft Material You atmospheric cushion hugging the upper orb crown during opening.
                    val mistPeak = ((if (palette.isDark) 0.40f else 0.46f) * (1f + 0.24f * ws) * smoothStep(0f, 0.80f, a))
                        .coerceIn(0f, 0.82f)
                    drawCircle(
                        brush = mistBrush,
                        radius = mistOuterPx,
                        center = center,
                        alpha = mistPeak
                    )
                    if (lowPower) return@onDrawBehind

                    for (i in -cells..cells) {
                        for (j in -cells..cells) {
                            val idX = i + 0.5f
                            val idY = j + 0.5f
                            val lx = idX * STAR_PITCH_DP
                            val ly = idY * STAR_PITCH_DP
                            var sxDp = (lx - ly) * sqrt2Inv
                            var syDp = (lx + ly) * sqrt2Inv
                            val baseR = hypot(sxDp, syDp)
                            if (baseR < orbR * 0.95f || baseR > fieldR * 1.12f) continue

                            val nx = sxDp / fieldR
                            val ny = syDp / fieldR
                            // Focus crown cleanly above the lower nav zone
                            if (ny > 0.38f) continue

                            // Smooth curl + upward wall-flow displacement during the opening wave.
                            if (ws > 0.002f) {
                                val curlPhaseX = nx * 4.0f + ny * 3.0f - t * 3.4f
                                val curlPhaseY = nx * 3.1f - ny * 3.8f + t * 2.8f
                                val wallWrapX = -nx * ny * 0.82f
                                val wallWrapY = -(0.48f + 0.52f * (1f - abs(ny)))
                                sxDp += (0.52f * sin(curlPhaseX) + 0.62f * wallWrapX) * ws
                                syDp += (0.52f * cos(curlPhaseY) + 0.82f * wallWrapY) * ws
                            }

                            val cr = hypot(sxDp, syDp)
                            if (cr < orbR * 0.95f || cr > fieldR * 1.12f) continue

                            // Clean upper-crown corridor mask: keep both the stadium glass pill bar AND the
                            // space beneath it completely pristine so starlight blooms purely crowning the orb.
                            val pillBarX = smoothStep(orbR * 0.78f, orbR * 0.98f, abs(sxDp))
                            val belowTopOfPill = smoothStep(-30.5f, -21.5f, syDp)
                            val pillMask = 1f - pillBarX * belowTopOfPill
                            if (pillMask <= 0.02f) continue

                            // Organic crown silhouette (gently taller over orb center, tapering gracefully at sides)
                            val crownLift = (0.86f + 0.22f * exp(-(nx * 1.35f) * (nx * 1.35f)) + 0.05f * cos(nx * 4.2f + t * 1.6f))
                                .coerceIn(0.84f, 1.12f)
                            val effFieldR = fieldR * crownLift
                            val rad = (1f - smoothStep(orbR * 0.96f, effFieldR, cr)).coerceIn(0f, 1f)
                            if (rad <= 0.01f) continue

                            // Traveling radial-upward wave crest + subtle per-star harmonic shimmer
                            var waveScale = 1f
                            var waveAlphaAdd = 0f
                            var hi = (rad.pow(1.30f) * 0.44f).coerceIn(0f, 1f)
                            if (ws > 0.002f) {
                                val rNorm = ((cr - orbR) / max(effFieldR - orbR, 1f)).coerceIn(0f, 1f)
                                val front = u * 1.38f - 0.12f
                                val dFront = rNorm - front
                                val crest = exp(-(dFront * dFront) / 0.075f)
                                val starHash = sin(idX * 12.9898f + idY * 78.233f) * 43758.5453f
                                val shimmer = 0.5f + 0.5f * sin((starHash - kotlin.math.floor(starHash)) * 6.28318f + t * 5.2f)
                                waveScale = 1f + (-0.22f + 0.62f * (0.64f * crest + 0.36f * shimmer)) * ws
                                waveAlphaAdd = (0.34f * crest + 0.14f * shimmer - 0.10f) * ws
                                hi = (hi + (0.68f * crest + 0.32f * shimmer) * ws).coerceIn(0f, 1f)
                            }

                            val baseTone = rad.pow(0.86f)
                            val rDp = (0.38f + 1.92f * baseTone) * waveScale
                            val outerFade = smoothStep(0.02f, 0.25f, rad)
                            val orbFade = smoothStep(orbR * 0.94f, orbR * 1.04f, cr)
                            val bottomTrim = 1f - smoothStep(6f, 22f, syDp)
                            val baseAlpha = (0.28f + 0.68f * rad.pow(0.72f) + waveAlphaAdd).coerceIn(0.05f, 0.96f)
                            val alpha = (baseAlpha * outerFade * orbFade * bottomTrim * pillMask * a).coerceIn(0f, 1f)
                            if (alpha < 0.018f) continue

                            val starColor = lerp(palette.halftoneStar, palette.halftoneWave, hi)
                            val px = cx + sxDp * dpPx
                            val py = cy + syDp * dpPx
                            val rPx = rDp * dpPx

                            // Astroid-to-dot anti-pixelation blend: crisp 4-point Gemini star near orb -> micro-pearl at outer edge.
                            val dotBlend = 1f - smoothStep(0.52f, 1.15f, rDp)
                            if (dotBlend > 0.85f) {
                                val dotR = rPx * 0.62f
                                drawCircle(color = starColor.copy(alpha = alpha * 0.22f), radius = dotR * 1.45f, center = Offset(px, py))
                                drawCircle(color = starColor.copy(alpha = alpha), radius = dotR, center = Offset(px, py))
                            } else {
                                val waist = (0.25f + 0.41f * dotBlend) * rPx
                                starPath.reset()
                                starPath.moveTo(px, py - rPx)
                                starPath.quadraticTo(px + waist, py - waist, px + rPx, py)
                                starPath.quadraticTo(px + waist, py + waist, px, py + rPx)
                                starPath.quadraticTo(px - waist, py + waist, px - rPx, py)
                                starPath.quadraticTo(px - waist, py - waist, px, py - rPx)
                                starPath.close()
                                drawCircle(color = starColor.copy(alpha = alpha * 0.18f), radius = rPx * 0.60f, center = Offset(px, py))
                                drawPath(path = starPath, color = starColor.copy(alpha = alpha))
                            }
                        }
                    }
                }
            }
    )
}

/**
 * Full-screen conformal Material You opening bloom (`gem_open.mp4`, `1933.mp4` + AOSP `surfaceeffects`
 * volumetric turbulence & Display P3 linear-light color management):
 * a silky hardware-bezel glass meniscus + flowing multi-lobe perimeter aurora + harmonized corner
 * curl-noise particle swarm (carved cleanly away from the center orb dome), fading to zero at `1.20s`.
 */
@Composable
internal fun GeminiOpeningEdgeWave(
    palette: GeminiOverlayPalette,
    burstProgress: () -> Float,
    burstStrength: () -> Float,
    modifier: Modifier = Modifier,
    visibilityAlpha: () -> Float = { 1f },
    allowPreview: Boolean = false,
    lowPower: Boolean = false
) {
    val animationsEnabled by rememberAnimationsEnabled()
    if (!animationsEnabled && !allowPreview) return

    val density = LocalDensity.current
    val view = LocalView.current
    val wideGamut = remember(view) {
        view.context.findActivity()?.window?.colorMode == ActivityInfo.COLOR_MODE_WIDE_COLOR_GAMUT
    }
    val dpPx = density.density
    val fallbackCornerPx = with(density) { 54.dp.toPx() }
    val minCornerPx = with(density) { 24.dp.toPx() }
    val maxCornerPx = with(density) { 72.dp.toPx() }
    val squeezeMaxPx = with(density) { GEMINI_SQUEEZE_INSET.toPx() }

    val cachedShader = remember {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !IS_ROBOLECTRIC) {
            GeminiShaderCache.openingEdgeWave()
        } else {
            null
        }
    }

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && cachedShader != null) {
        val shader = cachedShader.shader
        val brush = cachedShader.brush
        Box(
            modifier = modifier
                .fillMaxSize()
                .drawWithCache {
                    val w = size.width.coerceAtLeast(1f)
                    val h = size.height.coerceAtLeast(1f)
                    fun cornerPx(insets: android.view.WindowInsets?, pos: Int): Float = (
                        insets?.getRoundedCorner(pos)?.radius?.toFloat()?.takeIf { it > 4f }
                            ?: fallbackCornerPx
                        ).coerceIn(minCornerPx, min(maxCornerPx, min(w, h) * 0.18f))
                    var resolvedInsets = view.rootWindowInsets
                    var rBR = cornerPx(resolvedInsets, RoundedCorner.POSITION_BOTTOM_RIGHT)
                    var rTR = cornerPx(resolvedInsets, RoundedCorner.POSITION_TOP_RIGHT)
                    var rBL = cornerPx(resolvedInsets, RoundedCorner.POSITION_BOTTOM_LEFT)
                    var rTL = cornerPx(resolvedInsets, RoundedCorner.POSITION_TOP_LEFT)
                    shader.setFloatUniform("uSize", w, h)
                    shader.setFloatUniform("uCornerRadii", rBR, rTR, rBL, rTL)
                    shader.setFloatUniform("uDp", dpPx)
                    shader.setFloatUniform("uDark", if (palette.isDark) 1f else 0f)
                    shader.setFloatUniform("uLowPower", if (lowPower) 1f else 0f)
                    shader.setLinearColorUniform("uDeep", palette.edgeDeep, wideGamut)
                    shader.setLinearColorUniform("uMain", palette.edgeMain, wideGamut)
                    shader.setLinearColorUniform("uBright", palette.edgeBright, wideGamut)
                    shader.setLinearColorUniform("uCore", palette.edgeCore, wideGamut)
                    shader.setLinearColorUniform("uWarm", palette.edgeAccent, wideGamut)
                    shader.setLinearColorUniform("uCool", palette.edgeAccent2, wideGamut)
                    shader.setLinearColorUniform("uDot", palette.halftoneDot, wideGamut)

                    onDrawBehind {
                        val str = (burstStrength() * visibilityAlpha()).coerceIn(0f, 1f)
                        val p = burstProgress().coerceIn(0f, 1f)
                        if (str <= 0.004f || p <= 0.001f || p >= 0.998f) return@onDrawBehind

                        if (resolvedInsets == null) {
                            view.rootWindowInsets?.let { fresh ->
                                resolvedInsets = fresh
                                rBR = cornerPx(fresh, RoundedCorner.POSITION_BOTTOM_RIGHT)
                                rTR = cornerPx(fresh, RoundedCorner.POSITION_TOP_RIGHT)
                                rBL = cornerPx(fresh, RoundedCorner.POSITION_BOTTOM_LEFT)
                                rTL = cornerPx(fresh, RoundedCorner.POSITION_TOP_LEFT)
                                shader.setFloatUniform("uCornerRadii", rBR, rTR, rBL, rTL)
                            }
                        }

                        shader.setFloatUniform("uTime", p * OPENING_WAVE_SECONDS)
                        shader.setFloatUniform("uInset", geminiSqueezeAmount(p * OPENING_WAVE_SECONDS) * squeezeMaxPx)
                        shader.setFloatUniform("uStrength", str)
                        drawRect(brush = brush)
                    }
                }
        )
    } else {
        GeminiOpeningEdgeWaveFallback(
            palette = palette,
            defaultCornerPx = fallbackCornerPx,
            burstProgress = burstProgress,
            burstStrength = burstStrength,
            visibilityAlpha = visibilityAlpha,
            lowPower = lowPower,
            modifier = modifier
        )
    }
}

/** Raw float uniform color binder kept for the frozen `AGSL_OFFICIAL_GEMINI_BAR_PLATE` shader. */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun RuntimeShader.setColorUniform(name: String, color: Color) {
    setFloatUniform(name, color.red, color.green, color.blue, 1f)
}

/** Exact IEC 61966-2-1 / Display P3 EOTF (sRGB & Display P3 share the identical transfer curve). */
private fun gammaChannelToLinear(c: Float): Float =
    if (c <= 0.04045f) c / 12.92f else ((c + 0.055f) / 1.055f).pow(2.4f)

/**
 * Converts [color] once into linear light within the destination window's exact primary gamut
 * (`DisplayP3` when wide-gamut is enabled, else `Srgb`) inside `drawWithCache`, eliminating all
 * per-pixel EOTF `pow()` ALU on the GPU while guaranteeing accurate linear-light mixing.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun RuntimeShader.setLinearColorUniform(name: String, color: Color, wideGamut: Boolean) {
    val gamut = color.convert(if (wideGamut) ColorSpaces.DisplayP3 else ColorSpaces.Srgb)
    setFloatUniform(
        name,
        gammaChannelToLinear(gamut.red),
        gammaChannelToLinear(gamut.green),
        gammaChannelToLinear(gamut.blue),
        gamut.alpha
    )
}

/**
 * CPU mirror of [AGSL_GEMINI_OPENING_EDGE_WAVE] for API 31–32 and Robolectric goldens: silky optical
 * hardware-bezel meniscus + balanced billowing lower-left & lower-right conformal aurora wings +
 * warm/cool bottom cradle + Moiré-free corner curl-noise diamond/pearl swarm.
 */
@Composable
private fun GeminiOpeningEdgeWaveFallback(
    palette: GeminiOverlayPalette,
    defaultCornerPx: Float,
    burstProgress: () -> Float,
    burstStrength: () -> Float,
    visibilityAlpha: () -> Float,
    modifier: Modifier = Modifier,
    lowPower: Boolean = false
) {
    val view = LocalView.current
    val diamondPath = remember { Path() }
    val framePath = remember { Path().apply { fillType = PathFillType.EvenOdd } }
    val screenPath = remember { Path() }
    Box(
        modifier = modifier
            .fillMaxSize()
            .drawWithCache {
                val w = size.width
                val h = size.height
                val dpPx = density
                val squeezeMaxPx = GEMINI_SQUEEZE_INSET.toPx()
                fun resolveCorner(insets: android.view.WindowInsets?): Float =
                    (insets?.getRoundedCorner(RoundedCorner.POSITION_BOTTOM_LEFT)?.radius?.toFloat()
                        ?.takeIf { it > 4f } ?: defaultCornerPx).coerceIn(0f, min(w, h) * 0.18f)
                var resolvedInsets = view.rootWindowInsets
                var rBot = resolveCorner(resolvedInsets)

                val botH = 140.dp.toPx()
                val botTopLeft = Offset(0f, h - botH)
                val botSize = Size(w, botH)
                val botBrush = Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    0.34f to palette.edgeMain.copy(alpha = 0.16f),
                    0.68f to palette.edgeMain.copy(alpha = 0.44f),
                    1.00f to palette.edgeBright.copy(alpha = 0.74f),
                    startY = h - botH,
                    endY = h
                )

                val warmR = 104.dp.toPx()
                val warmBrush = Brush.radialGradient(
                    0.00f to palette.edgeAccent.copy(alpha = 0.72f),
                    0.52f to palette.edgeMain.copy(alpha = 0.30f),
                    1.00f to Color.Transparent,
                    center = Offset.Zero,
                    radius = warmR
                )
                val coolR = 108.dp.toPx()
                val coolBrush = Brush.radialGradient(
                    0.00f to palette.edgeAccent2.copy(alpha = 0.62f),
                    0.52f to palette.edgeMain.copy(alpha = 0.24f),
                    1.00f to Color.Transparent,
                    center = Offset.Zero,
                    radius = coolR
                )

                val leftCenter = Offset(0f, h * 0.82f)
                val leftR = 166.dp.toPx()
                val coolPlume = lerp(palette.edgeMain, palette.edgeAccent2, 0.36f)
                val leftPlumeBrush = Brush.radialGradient(
                    0.00f to lerp(coolPlume, palette.edgeBright, 0.44f).copy(alpha = 0.64f),
                    0.26f to lerp(coolPlume, palette.edgeBright, 0.20f).copy(alpha = 0.46f),
                    0.54f to coolPlume.copy(alpha = 0.22f),
                    0.78f to coolPlume.copy(alpha = 0.07f),
                    1.00f to Color.Transparent,
                    center = leftCenter,
                    radius = leftR
                )

                val rightCenter = Offset(w, h * 0.83f)
                val rightR = 160.dp.toPx()
                val warmPlume = lerp(palette.edgeMain, palette.edgeAccent, 0.26f)
                val rightPlumeBrush = Brush.radialGradient(
                    0.00f to lerp(warmPlume, palette.edgeBright, 0.46f).copy(alpha = 0.62f),
                    0.26f to lerp(warmPlume, palette.edgeBright, 0.22f).copy(alpha = 0.44f),
                    0.54f to warmPlume.copy(alpha = 0.20f),
                    0.78f to warmPlume.copy(alpha = 0.06f),
                    1.00f to Color.Transparent,
                    center = rightCenter,
                    radius = rightR
                )

                val meniscusStroke = Stroke(width = 4.dp.toPx())
                val meniscusBrush = Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    0.58f to Color.Transparent,
                    0.82f to palette.edgeBright.copy(alpha = if (palette.isDark) 0.34f else 0.26f),
                    1.00f to palette.edgeCore.copy(alpha = if (palette.isDark) 0.58f else 0.46f),
                    startY = 0f,
                    endY = h
                )

                onDrawBehind {
                    val str = (burstStrength() * visibilityAlpha()).coerceIn(0f, 1f)
                    val p = burstProgress().coerceIn(0f, 1f)
                    if (str <= 0.004f || p <= 0.001f || p >= 0.998f) return@onDrawBehind

                    if (resolvedInsets == null) {
                        view.rootWindowInsets?.let { fresh ->
                            resolvedInsets = fresh
                            rBot = resolveCorner(fresh)
                        }
                    }

                    val t = p * OPENING_WAVE_SECONDS
                    val inset = geminiSqueezeAmount(t) * squeezeMaxPx
                    val innerRect = RoundRect(inset, inset, w - inset, h - inset, CornerRadius(rBot, rBot))
                    if (inset > 0.4f) {
                        framePath.reset()
                        framePath.fillType = PathFillType.EvenOdd
                        framePath.addRect(Rect(0f, 0f, w, h))
                        framePath.addRoundRect(innerRect)
                        drawPath(framePath, color = Color.Black.copy(alpha = str * 0.72f))
                    }
                    screenPath.reset()
                    screenPath.addRoundRect(innerRect)
                    val gain = (if (palette.isDark) 0.92f else 0.78f) * str

                    val eBot = smoothStep(0.01f, 0.16f, t) * (1f - smoothStep(0.58f, OPENING_WAVE_SECONDS - 0.04f, t))
                    val eLeftPlume = smoothStep(0.06f, 0.24f, t) * (1f - smoothStep(0.62f, OPENING_WAVE_SECONDS - 0.02f, t))
                    val eRightPlume = smoothStep(0.03f, 0.19f, t) * (1f - smoothStep(0.56f, OPENING_WAVE_SECONDS - 0.06f, t))
                    val botAlpha = (eBot * gain).coerceIn(0f, 1f)

                    clipPath(screenPath) {
                        // 1. Wide-diffused bottom cradle aurora
                        drawRect(
                            brush = botBrush,
                            topLeft = botTopLeft,
                            size = botSize,
                            alpha = botAlpha
                        )

                        // 2. Traveling warm tertiary heart + opposing cool secondary current
                        val drift = smoothStep(0.05f, 0.88f, t)
                        val warmX = w * (0.68f - 0.30f * drift)
                        translate(left = warmX, top = h) {
                            scale(scaleX = 2.0f, scaleY = 1.0f, pivot = Offset.Zero) {
                                drawCircle(
                                    brush = warmBrush,
                                    radius = warmR,
                                    center = Offset.Zero,
                                    alpha = botAlpha * 0.90f
                                )
                            }
                        }
                        val coolX = w * (0.30f + 0.36f * drift)
                        translate(left = coolX, top = h) {
                            scale(scaleX = 1.9f, scaleY = 1.0f, pivot = Offset.Zero) {
                                drawCircle(
                                    brush = coolBrush,
                                    radius = coolR,
                                    center = Offset.Zero,
                                    alpha = botAlpha * 0.78f
                                )
                            }
                        }

                        // 3. Balanced billowing lower-left & lower-right conformal aurora wings
                        val leftAlpha = (eLeftPlume * gain).coerceIn(0f, 1f)
                        if (leftAlpha > 0.005f) {
                            scale(scaleX = 1.0f, scaleY = 1.56f, pivot = leftCenter) {
                                drawCircle(
                                    brush = leftPlumeBrush,
                                    radius = leftR,
                                    center = leftCenter,
                                    alpha = leftAlpha
                                )
                            }
                        }
                        val rightAlpha = (eRightPlume * gain).coerceIn(0f, 1f)
                        if (rightAlpha > 0.005f) {
                            scale(scaleX = 1.0f, scaleY = 1.48f, pivot = rightCenter) {
                                drawCircle(
                                    brush = rightPlumeBrush,
                                    radius = rightR,
                                    center = rightCenter,
                                    alpha = rightAlpha
                                )
                            }
                        }

                        // 4. Delicate luminous bezel glass meniscus hugging physical rounded corners
                        val meniscusAlpha = (smoothStep(0.0f, 0.12f, t) * (1f - smoothStep(0.38f, 0.88f, t)) * str).coerceIn(0f, 1f)
                        if (meniscusAlpha > 0.01f) {
                            drawPath(
                                path = screenPath,
                                brush = meniscusBrush,
                                alpha = meniscusAlpha,
                                style = meniscusStroke
                            )
                        }

                        // 5. Corner-harmonized curl-noise diamond/pearl swarm (carved cleanly away from center orb!)
                        val dotEnv = smoothStep(0.02f, 0.14f, t) * (1f - smoothStep(0.72f, OPENING_WAVE_SECONDS - 0.02f, t))
                        if (!lowPower && dotEnv * str > 0.01f) {
                            val pitchDp = 5.8f
                            val sqrt2Inv = 0.70710678f
                            val stepDp = pitchDp * sqrt2Inv
                            val wDp = w / dpPx
                            val hDp = h / dpPx
                            val bandHDp = min(hDp * 0.26f, 205f)
                            val sMin = kotlin.math.floor(2f / stepDp).toInt()
                            val sMax = kotlin.math.ceil(bandHDp / stepDp).toInt()
                            val dMin = kotlin.math.floor((-8f - wDp * 0.5f) / stepDp).toInt()
                            val dMax = kotlin.math.ceil((wDp * 0.5f + 8f) / stepDp).toInt()
                            val iuMin = kotlin.math.floor((sMin + dMin) / 2f).toInt()
                            val iuMax = kotlin.math.ceil((sMax + dMax) / 2f).toInt()
                            for (iu in iuMin..iuMax) {
                                val ivMin = max(sMin - iu, iu - dMax)
                                val ivMax = min(sMax - iu, iu - dMin)
                                for (iv in ivMin..ivMax) {
                                    val bxDp = (iu - iv) * stepDp + wDp * 0.5f
                                    val byFromBotDp = (iu + iv) * stepDp
                                    if (bxDp < -8f || bxDp > wDp + 8f || byFromBotDp < 2f || byFromBotDp > bandHDp) continue

                                    val ph1 = bxDp * 0.026f + byFromBotDp * 0.022f - t * 2.8f
                                    val ph2 = bxDp * 0.020f - byFromBotDp * 0.030f + t * 2.2f
                                    val pxDp = bxDp + 4.2f * sin(ph1) + 2.2f * cos(ph2)
                                    val pyFromBotDp = byFromBotDp - 3.8f * cos(ph1) + 2.0f * sin(ph2)
                                    if (pxDp < 1f || pxDp > wDp - 1f || pyFromBotDp < 2f) continue

                                    // Carve clean halo around the center orb/pill so cradle swarm never Moiré-clashes!
                                    val orbDistDp = hypot((pxDp - wDp * 0.5f) * 0.72f, pyFromBotDp - 54f)
                                    val orbKeepout = smoothStep(58f, 96f, orbDistDp)
                                    if (orbKeepout <= 0.02f) continue

                                    val uNorm = (pxDp / max(wDp, 1f)).coerceIn(0f, 1f)
                                    val cornerLift = max(1f - smoothStep(0.0f, 0.30f, uNorm), smoothStep(0.70f, 1.0f, uNorm))
                                    val reachDp = 82f + 82f * cornerLift
                                    val vertFade = smoothStep(2f, 12f, pyFromBotDp) * (1f - smoothStep(reachDp * 0.45f, reachDp, pyFromBotDp))
                                    if (vertFade <= 0.02f) continue

                                    val symDistDp = abs(bxDp - wDp * 0.5f)
                                    val waveVal = (0.52f + 0.28f * sin(symDistDp * 0.042f - byFromBotDp * 0.034f + t * 3.8f) +
                                        0.20f * cos(bxDp * 0.026f + byFromBotDp * 0.024f - t * 2.5f)).coerceIn(0f, 1f)
                                    val streamMask = smoothStep(0.18f, 0.84f, waveVal)
                                    val rDp = 0.62f + 0.76f * streamMask
                                    val dotA = (vertFade * orbKeepout * streamMask * dotEnv * str * (if (palette.isDark) 0.60f else 0.48f))
                                        .coerceIn(0f, 0.72f)
                                    if (dotA <= 0.02f) continue

                                    val px = pxDp * dpPx
                                    val py = h - pyFromBotDp * dpPx
                                    val rPx = rDp * dpPx
                                    val dotCol = lerp(palette.halftoneDot, palette.edgeCore, 0.46f * streamMask).copy(alpha = dotA)
                                    diamondPath.reset()
                                    diamondPath.moveTo(px, py - rPx)
                                    diamondPath.lineTo(px + rPx, py)
                                    diamondPath.lineTo(px, py + rPx)
                                    diamondPath.lineTo(px - rPx, py)
                                    diamondPath.close()
                                    drawPath(diamondPath, color = dotCol)
                                }
                            }
                        }
                    }
                }
            }
    )
}

private fun smoothStep(edge0: Float, edge1: Float, x: Float): Float {
    val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0f, 1f)
    return t * t * (3f - 2f * t)
}

/** Length of the unified Neural Expressive opening wave timeline, in seconds. */
internal const val OPENING_WAVE_SECONDS = 1.20f

/** Sleek hardware-bezel optical squeeze depth (`5.5dp` breath paired with conformal glass meniscus). */
private val GEMINI_SQUEEZE_INSET = 5.5.dp

/**
 * The opening squeeze over time [t] (seconds): quick optical inhale peaking at ~85ms in lockstep with
 * the haptic click, then releasing smoothly back to 0 by ~0.38s with zero lingering border shadow.
 */
internal fun geminiSqueezeAmount(t: Float): Float {
    val rise = smoothStep(0f, 0.085f, t)
    val release = 1f - smoothStep(0.16f, 0.38f, t)
    return (rise * release).coerceIn(0f, 1f)
}

/**
 * Bubble star & wave envelope synchronized 1:1 with [AGSL_GEMINI_OPENING_EDGE_WAVE] over
 * `0..OPENING_WAVE_SECONDS`: rises cleanly at squeeze ignition (`0.02..0.16s`), holds full brilliance
 * through `0.45s`, and fades smoothly to `0` by [OPENING_WAVE_SECONDS] so zero stars linger at rest.
 */
internal fun geminiBubbleOpeningEnvelope(t: Float): Float {
    val rise = smoothStep(0.02f, 0.16f, t)
    val release = 1f - smoothStep(0.80f, OPENING_WAVE_SECONDS, t)
    return (rise * release).coerceIn(0f, 1f)
}

/** Starlight halftone lattice pitch around the pill orb, in dp (matches `1927.png` Gemini sparkles). */
private const val STAR_PITCH_DP = 4.65f

/** Starlight field radius as a multiple of the orb rim radius (~108dp organic crown around a 41.5dp rim). */
private const val STAR_FIELD_RADIUS_FACTOR = 2.60f

/**
 * Neural Expressive conformal opening aurora & curl-noise particle shader grounded in AOSP
 * `surfaceeffects` (`ShaderUtilLibrary` `triangleNoise` + `screen`, `TurbulenceNoiseShader` silk flow,
 * `SdfShaderLibrary` conformal rounded-box SDF) and Android Display P3 color management (`layout(color)`
 * + `toLinearSrgb`/`fromLinearSrgb` + `half` precision ALU):
 * - Sleek `5.5dp` hardware-bezel optical squeeze + feather-soft luminous glass meniscus (`uCornerRadii`)
 * - Balanced volumetric perimeter aurora (flowing bottom cradle, traveling warm tertiary heart + cool
 *   secondary counter-current, harmonized lower-left & lower-right silk plumes — zero lopsided blobs!)
 * - 2x2 nearest-quad curl-noise diamond/pearl swarm (`-75%` noise ALU vs 3x3 Picard, 0 `pow()` calls)
 *   carved cleanly away from the center orb dome so the two sparkle layers never Moiré-clash.
 */
@Language("AGSL")
internal val AGSL_GEMINI_OPENING_EDGE_WAVE = """
    uniform float2 uSize;
    uniform float4 uCornerRadii; // (rBottomRight, rTopRight, rBottomLeft, rTopLeft) in px
    uniform float uDp;
    uniform float uTime;
    uniform float uStrength;
    uniform float uInset;    // optical squeeze inset, px
    uniform float uDark;
    uniform float uLowPower; // 1.0 under Battery Saver / severe thermal throttle
    uniform half4 uDeep;     // pre-converted LINEAR_EXTENDED_SRGB
    uniform half4 uMain;
    uniform half4 uBright;
    uniform half4 uCore;
    uniform half4 uWarm;
    uniform half4 uCool;
    uniform half4 uDot;

    // Fast algebraic falloff exp(-(x^1.5)) avoiding expensive transcendental pow() on mobile GPUs.
    float fastGlowDecay(float ratio) {
        float r = max(ratio, 0.0);
        return exp(-r * sqrt(r));
    }

    // Fast 3-sqrt IEC 61966-2-1 / Display P3 OETF (max error < 0.4 LSB, 0 pow() calls per pixel).
    half3 linearToGamma(half3 lin) {
        half3 c = max(lin, half3(0.0));
        half3 s1 = sqrt(c);
        half3 s2 = sqrt(s1);
        half3 s3 = sqrt(s2);
        return clamp(half(0.585122381) * s1 + half(0.783140355) * s2 - half(0.368262736) * s3, half3(0.0), half3(1.0));
    }

    float sdRoundedBox4(float2 p, float2 hd, float4 r) {
        float2 rPair = (p.x > 0.0) ? r.xy : r.zw;
        float rad = (p.y > 0.0) ? rPair.x : rPair.y;
        rad = min(rad, min(hd.x, hd.y));
        float2 q = abs(p) - hd + rad;
        return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rad;
    }

    // AOSP ShaderUtilLibrary triangular-PDF noise for band-free 8-bit OLED dithering.
    half triangleNoise(float2 n) {
        n = fract(n * float2(5.3987, 5.4421));
        n += dot(n.yx, n.xy + float2(21.5351, 14.3137));
        float xy = n.x * n.y;
        return half(fract(xy * 95.4307) + fract(xy * 75.04961) - 1.0);
    }

    // Divergence-free 2D value + curl noise (single-pass analytic derivative).
    float3 noiseAndCurl2D(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        float2 u = f * f * (3.0 - 2.0 * f);
        float4 d = dot(i, float2(0.00991, 0.0113)) + float4(0.0, 0.00991, 0.0113, 0.02121);
        float4 h = fract(769.9829189 * fract(d)) * 2.0 - 1.0;
        float2 k12 = h.yz - h.xx;
        float k3 = h.w - h.z - k12.x;
        float2 term = k12 + k3 * u.yx;
        float val = h.x + term.x * u.x + k12.y * u.y;
        float2 curl = 6.0 * f.yx * (1.0 - f.yx) * (term.yx * float2(1.0, -1.0));
        return float3(val, curl.x, curl.y);
    }

    // Harmonized 45-degree curl-noise diamond/pearl swarm using bounded displacement (< 0.45 * pitch)
    // so an exact 2x2 nearest-quad lookup (4 cells instead of 9, 5 noise evals instead of 20) captures
    // every particle cleanly with zero folding and 75% lower fragment ALU.
    half evalOfficialCurlDots(float2 fragDp, float dp, float t) {
        const float pitch = 5.8;
        const float rot45 = 0.70710678;
        const float maxDisp = 2.55; // strictly < 0.45 * pitch -> guaranteed inside 2x2 quad
        float2 noiseOff = float2(t * 0.46, -t * 0.34);

        float2 c0 = noiseAndCurl2D(fragDp * 0.012 - noiseOff).yz * 2.45;
        float c0Len = length(c0);
        float2 pApproxHome = fragDp - c0 * min(1.0, maxDisp / max(0.0001, c0Len));

        float2 q = float2(pApproxHome.x + pApproxHome.y, -pApproxHome.x + pApproxHome.y) * (rot45 / pitch);
        float2 baseId = floor(q - 0.5) + 0.5;
        float aa = 0.95 / max(dp, 1.0);
        float best = 0.0;

        for (int di = 0; di <= 1; di++) {
            for (int dj = 0; dj <= 1; dj++) {
                float2 id = baseId + float2(float(di), float(dj));
                float2 lat = id * pitch;
                float2 homeDp = float2(lat.x - lat.y, lat.x + lat.y) * rot45;

                float3 nc = noiseAndCurl2D(homeDp * 0.012 - noiseOff);
                float2 rawDisp = nc.yz * 2.45;
                float dispLen = length(rawDisp);
                float2 dispDp = rawDisp * min(1.0, maxDisp / max(0.0001, dispLen));
                float2 centerDp = homeDp + dispDp;

                float2 diff = abs(fragDp - centerDp);
                if (diff.x > 2.2 || diff.y > 2.2) continue;

                float waveVal = clamp((nc.x + 1.0) * 0.5 + 0.22 * sin(homeDp.x * 0.042 - homeDp.y * 0.036 + t * 4.2), 0.0, 1.0);
                float sizeMod = clamp(0.28 + 0.72 * waveVal, 0.24, 1.0);
                float radDp = 1.24 * sizeMod;
                float dShape = mix(length(diff), (diff.x + diff.y) * 0.76, 0.55);

                float cov = 1.0 - smoothstep(max(0.0, radDp - aa * 0.65), radDp + aa * 0.75, dShape);
                float streamVis = smoothstep(0.22, 1.65, dispLen) * smoothstep(0.20, 0.70, waveVal);
                best = max(best, cov * (0.30 + 0.70 * streamVis) * sizeMod);
            }
        }
        return half(best);
    }

    half4 main(float2 fragPx) {
        if (uStrength <= 0.004) return half4(0.0);
        float dp = max(uDp, 0.5);
        float2 hd = uSize * 0.5;
        float2 pos = fragPx - hd;
        float inset = max(uInset, 0.0);
        float dist = sdRoundedBox4(pos, max(hd - inset, float2(1.0, 1.0)), uCornerRadii);
        // Soft optical squeeze shadow strictly outside the hardware bezel breath (0.72 max opacity -> never harsh)
        half bezelBlack = half(clamp(dist + 0.5, 0.0, 1.0) * clamp(inset * 0.55, 0.0, 1.0) * 0.72);
        if (dist >= 0.5) {
            return half4(half3(0.0), bezelBlack * half(uStrength));
        }
        float dInDp = max(0.0, -dist) / dp;

        float2 sizeDp = uSize / dp;
        float u = clamp(fragPx.x / max(uSize.x, 1.0), 0.0, 1.0);
        float hb = 1.0 - clamp(fragPx.y / max(uSize.y, 1.0), 0.0, 1.0);
        float t = uTime;

        float dLeftDp = u * sizeDp.x;
        float dRightDp = (1.0 - u) * sizeDp.x;
        float dBotDp = hb * sizeDp.y;

        // Early interior cull: skips >66% of 1344x2992 pixels where aurora & particles never reach.
        if (hb > 0.66 && dRightDp > 60.0) return half4(0.0);
        if (hb > 0.26 && dLeftDp > 152.0 && dRightDp > 142.0) return half4(0.0);

        // Low-frequency AOSP-inspired turbulence flow gives the volumetric aurora silky organic drift.
        float flow = noiseAndCurl2D(float2(u * 2.6 - t * 0.42, hb * 3.2 - t * 0.58)).x;

        // 1. Crisp right-bezel downward ignition sweep launching from the widget button's side
        float eRightEntry = smoothstep(0.0, 0.075, t) * (1.0 - smoothstep(0.20, 0.44, t));
        float headHb = mix(0.76, -0.04, smoothstep(0.0, 0.20, t));
        float wRightEntry = mix(40.0, 14.0, smoothstep(0.06, 0.74, hb));
        float gRightEntry = fastGlowDecay(dRightDp / max(wRightEntry, 1.0))
            * (1.0 - smoothstep(0.68, 0.88, hb))
            * smoothstep(headHb - 0.26, headHb + 0.16, hb)
            * eRightEntry;

        // 2. Wide-blurred volumetric bottom cradle cloud expanding organically across the full bezel
        float centerDist = abs(u - 0.52);
        float botRise = smoothstep(0.0, 0.16, t - centerDist * 0.10);
        float botFall = 1.0 - smoothstep(0.48, 1.14, t - (1.0 - u) * 0.14);
        float eBot = clamp(botRise * botFall, 0.0, 1.0);
        float crestWave = 0.78 + 0.22 * sin(u * 3.14159)
            + 0.14 * flow
            + 0.18 * (1.0 - smoothstep(0.0, 0.30, u))
            + 0.18 * smoothstep(0.70, 1.0, u);
        float botReachDp = 100.0 * crestWave * (0.56 + 0.44 * eBot);
        float gBot = fastGlowDecay(dBotDp / max(botReachDp * 0.68, 1.0))
            * (1.0 - smoothstep(botReachDp * 0.86, botReachDp * 1.54, dBotDp))
            * eBot;

        // 3. Harmonized billowing lower-left & lower-right conformal aurora wings (balanced & windswept)
        float eLeftPlume = smoothstep(0.06, 0.24, t) * (1.0 - smoothstep(0.64, 1.18, t));
        float leftShift = 0.05 * smoothstep(0.08, 0.72, t);
        float leftVertBell = smoothstep(-0.08, 0.09 + leftShift, hb)
            * (1.0 - smoothstep(0.24 + leftShift, 0.56, hb));
        float leftReachDp = (24.0 + 96.0 * leftVertBell * (1.0 + 0.14 * flow)) * (0.52 + 0.48 * eLeftPlume);
        float gLeftPlume = fastGlowDecay(dLeftDp / max(leftReachDp * 0.66, 1.0))
            * (1.0 - smoothstep(leftReachDp * 0.84, leftReachDp * 1.50, dLeftDp))
            * (0.26 + 0.74 * leftVertBell)
            * (1.0 - smoothstep(0.46, 0.64, hb))
            * eLeftPlume;

        float eRightPlume = smoothstep(0.03, 0.19, t) * (1.0 - smoothstep(0.56, 1.10, t));
        float rightShift = 0.04 * smoothstep(0.06, 0.68, t);
        float rightVertBell = smoothstep(-0.08, 0.08 + rightShift, hb)
            * (1.0 - smoothstep(0.22 + rightShift, 0.50, hb));
        float rightReachDp = (24.0 + 86.0 * rightVertBell * (1.0 - 0.12 * flow)) * (0.54 + 0.46 * eRightPlume);
        float gRightPlume = fastGlowDecay(dRightDp / max(rightReachDp * 0.66, 1.0))
            * (1.0 - smoothstep(rightReachDp * 0.84, rightReachDp * 1.50, dRightDp))
            * (0.28 + 0.72 * rightVertBell)
            * (1.0 - smoothstep(0.40, 0.58, hb))
            * eRightPlume;

        // Screen-union of volumetric plumes + feather-soft conformal glass meniscus hugging uCornerRadii
        float plume = 1.0 - (1.0 - gBot) * (1.0 - gLeftPlume) * (1.0 - gRightPlume) * (1.0 - gRightEntry * 0.72);
        float meniscusEnv = smoothstep(0.0, 0.11, t) * (1.0 - smoothstep(0.36, 0.86, t));
        float bezelSheen = exp(-dInDp / 13.5) * plume;
        float glassCatch = exp(-dInDp / 2.4) * smoothstep(0.0, 0.18, plume) * (1.0 - smoothstep(0.28, 0.52, hb)) * meniscusEnv;
        half glow = half(clamp(plume * 0.86 + bezelSheen * 0.24 + glassCatch * 0.22, 0.0, 1.0));

        // True linear-light color mixing in LINEAR_EXTENDED_SRGB (uniforms pre-converted once on CPU)
        half3 cDeep = uDeep.rgb;
        half3 cMain = uMain.rgb;
        half3 cBright = uBright.rgb;
        half3 cCore = uCore.rgb;
        half3 cWarm = uWarm.rgb;
        half3 cCool = uCool.rgb;

        float drift = smoothstep(0.05, 0.88, t);
        float warmDx = (u - mix(0.68, 0.38, drift)) / 0.25;
        half warmLobe = half(exp(-warmDx * warmDx) * (1.0 - smoothstep(0.0, 0.24, hb)));
        float coolDx = (u - mix(0.28, 0.66, drift)) / 0.28;
        half coolLobe = half(exp(-coolDx * coolDx) * (1.0 - smoothstep(0.02, 0.42, hb)));

        half3 linCol = mix(cDeep, cMain, smoothstep(half(0.04), half(0.46), glow));
        linCol = mix(linCol, cWarm, clamp(warmLobe * half(0.72), half(0.0), half(0.72)));
        linCol = mix(linCol, cCool, clamp(coolLobe * half(0.52), half(0.0), half(0.52)));
        linCol = mix(linCol, cBright, smoothstep(half(0.32), half(0.84), glow));
        // AOSP screen highlight lift along the physical glass meniscus
        half rimLift = half(clamp(bezelSheen * 0.40 + glassCatch * 0.55, 0.0, 0.62));
        linCol = mix(linCol, cCore, rimLift);
        half3 col = linearToGamma(linCol);

        // 4. Corner-harmonized curl-noise diamond/pearl swarm (carved cleanly away from center orb dome!)
        half dotA = half(0.0);
        if (uLowPower < 0.5 && hb < 0.28 && plume > 0.015) {
            float dotTimeEnv = smoothstep(0.02, 0.14, t) * (1.0 - smoothstep(0.72, 1.18, t));
            float2 fragDp = fragPx / dp;
            float orbDistDp = length(float2((fragDp.x - sizeDp.x * 0.5) * 0.72, dBotDp - 54.0));
            float orbKeepout = smoothstep(58.0, 96.0, orbDistDp);
            float cornerLift = max(1.0 - smoothstep(0.0, 0.30, u), smoothstep(0.70, 1.0, u));
            float maxDotHb = mix(0.15, 0.27, cornerLift);
            float dotSpatialEnv = smoothstep(1.5, 9.0, dInDp)
                * (1.0 - smoothstep(maxDotHb * 0.45, maxDotHb, hb))
                * orbKeepout;
            if (dotTimeEnv * dotSpatialEnv * (0.42 + 0.58 * plume) > 0.018) {
                half rawDots = evalOfficialCurlDots(fragDp, dp, t);
                dotA = clamp(
                    rawDots * half(dotTimeEnv * dotSpatialEnv * (0.42 + 0.58 * plume) * mix(0.54, 0.74, uDark)),
                    half(0.0),
                    half(0.76)
                );
            }
        }

        half darkGain = half(mix(0.74, 0.90, uDark));
        half ga = clamp(glow * darkGain, half(0.0), half(0.88));
        half dither = triangleNoise(fragPx) / half(255.0);
        ga = clamp(ga + dither * smoothstep(half(0.004), half(0.03), ga), half(0.0), half(0.88));

        half3 dotCol = linearToGamma(mix(uDot.rgb, cCore, clamp(half(0.38) + half(0.45) * glow, half(0.0), half(1.0))));
        half sH = half(uStrength);
        half invBezel = half(1.0) - bezelBlack;
        half gA = ga * sH * invBezel;
        half dA = dotA * sH * invBezel;
        half bA = bezelBlack * sH;
        half glowAndDotsA = clamp(gA + dA * (half(1.0) - gA), half(0.0), half(1.0));
        half outA = clamp(bA + glowAndDotsA * (half(1.0) - bA), half(0.0), half(1.0));
        half3 premul = (col * gA * (half(1.0) - dA) + dotCol * dA) * (half(1.0) - bA);
        return half4(premul, outA);
    }
"""

/**
 * Sculpted Material You glass orb shader matching [AGSL_OFFICIAL_GEMINI_BAR_PLATE] at rest, upgraded
 * with Display P3 `layout(color)` + linear-light rising internal chromatic caustic & wire-free rim
 * luminescence during the opening wave + AOSP `triangleNoise` OLED anti-banding.
 */
@Language("AGSL")
internal val AGSL_GEMINI_GLOWING_ORB = """
    uniform float2 uSize;
    uniform float uDp;
    uniform float uAppear;
    uniform float uWaveStrength;
    uniform float uTime;
    uniform float uDark;
    uniform half4 uCore;
    uniform half4 uMid;
    uniform half4 uRim;
    uniform half4 uWave; // pre-converted LINEAR_EXTENDED_SRGB

    float safePow(float x, float p) {
        return x > 1e-4 ? pow(x, p) : 0.0;
    }

    // Fast polynomial sRGB / Display P3 EOTF & OETF (max error < 0.4 LSB, 0 pow() calls).
    half3 gammaToLinear(half3 s) {
        half3 c = clamp(s, half3(0.0), half3(1.0));
        return c * (c * (c * half(0.305306011) + half(0.682171111)) + half(0.012522878));
    }

    half3 linearToGamma(half3 lin) {
        half3 c = max(lin, half3(0.0));
        half3 s1 = sqrt(c);
        half3 s2 = sqrt(s1);
        half3 s3 = sqrt(s2);
        return clamp(half(0.585122381) * s1 + half(0.783140355) * s2 - half(0.368262736) * s3, half3(0.0), half3(1.0));
    }

    half triangleNoise(float2 n) {
        n = fract(n * float2(5.3987, 5.4421));
        n += dot(n.yx, n.xy + float2(21.5351, 14.3137));
        float xy = n.x * n.y;
        return half(fract(xy * 95.4307) + fract(xy * 75.04961) - 1.0);
    }

    half4 main(float2 fragPx) {
        half ap = half(clamp(uAppear, 0.0, 1.0));
        if (ap <= half(0.004)) return half4(0.0);
        float dp = max(uDp, 0.5);
        float2 p = (fragPx - uSize * 0.5) / dp;
        float r = length(p);
        float boxR = min(uSize.x, uSize.y) * 0.5 / dp;
        if (r >= boxR) return half4(0.0);

        float R = boxR * 0.90;
        float dist = r - R;

        // Soft outer ambient shadow inside the 92dp bounds
        float softOut = max(boxR - R, 1.5);
        float2 pShadow = p - float2(0.0, 1.8);
        float distSh = max(0.0, length(pShadow) - R);
        half shadowA = half(exp(-(distSh * distSh) / max(softOut * softOut * 0.55, 1.0))
            * (1.0 - smoothstep(softOut * 0.45, softOut * 0.98, max(0.0, dist)))
            * mix(0.12, 0.30, uDark));
        float aa = 0.65 / dp;
        half bodyAlpha = half(1.0 - smoothstep(-aa, aa, dist));

        half3 cCore = uCore.rgb;
        half3 cMid = uMid.rgb;
        half3 cRim = uRim.rgb;
        half3 cWave = uWave.rgb;
        half3 cShadow = mix(half3(0.051, 0.039, 0.071), half3(0.0), half(uDark));

        if (bodyAlpha <= half(0.002)) {
            half sa = shadowA * ap;
            if (sa <= half(0.003)) return half4(0.0);
            return half4(cShadow * sa, sa);
        }

        float2 pNorm = p / max(R, 1.0);
        float v = clamp(0.5 + 0.5 * pNorm.y, 0.0, 1.0);
        float dInDp = max(0.0, R - r);

        // Layer 1: Obsidian/porcelain upper core + rich lower upward Material You velvet
        float tVelvet = clamp((v - 0.34) / 0.66, 0.0, 1.0);
        half velvetBottom = half(mix(0.54, 0.72, uDark) * safePow(tVelvet, 1.75));
        half3 col = mix(cCore, cMid, velvetBottom);

        // Layer 2: Wire-free concave inner bevel cushion + delicate specular edge
        float botFactor = smoothstep(-0.25, 0.85, pNorm.y);
        float sideFactor = (1.0 - min(abs(pNorm.y), 1.0)) * mix(0.55, 1.0, smoothstep(0.12, 0.75, v));
        float cushionDepth = mix(7.5, 12.5, botFactor);
        float tCushion = clamp(1.0 - dInDp / cushionDepth, 0.0, 1.0);
        float tSpec = clamp(1.0 - dInDp / 2.2, 0.0, 1.0);
        float rimScale = mix(0.62, 1.0, uDark);
        half innerCushion = half(clamp((0.50 * botFactor + 0.24 * sideFactor) * safePow(tCushion, 2.25) * rimScale, 0.0, 0.90));
        half edgeSpec = half(clamp((0.38 * botFactor + 0.18 * sideFactor) * safePow(tSpec, 1.65) * rimScale, 0.0, 0.84));
        col = mix(col, cRim, innerCushion);
        col = mix(col, cRim, edgeSpec);

        // Layer 3: Crisp top glass catchlight (strictly e0 < e1 in smoothstep!)
        float topFactor = 1.0 - smoothstep(-0.92, -0.18, pNorm.y);
        float tTop = clamp(1.0 - dInDp / 3.8, 0.0, 1.0);
        half3 cTop = mix(half3(1.0), mix(cRim, half3(1.0), half(0.32)), half(uDark));
        half topHairline = half(clamp(mix(0.68, 0.38, uDark) * safePow(tTop, 2.10) * topFactor, 0.0, 0.88));
        col = mix(col, cTop, topHairline);

        // Layer 4: Synchronized linear-light rising glass caustic + wire-free rim luminescence during opening
        float ws = clamp(uWaveStrength, 0.0, 1.0);
        if (ws > 0.002) {
            float uWavePhase = clamp(uTime / 1.20, 0.0, 1.0);
            float crestPos = mix(0.90, -0.85, smoothstep(0.04, 0.78, uWavePhase));
            float dyCrest = (pNorm.y - crestPos) / 0.56;
            float causticBand = exp(-dyCrest * dyCrest);
            float env = smoothstep(0.02, 0.16, uWavePhase) * (1.0 - smoothstep(0.46, 0.92, uWavePhase)) * ws;
            float wallMask = 0.28 + 0.72 * exp(-dInDp / 7.5);
            float rimGleam = exp(-dInDp / 3.2) * (0.45 + 0.55 * causticBand);
            half causticMix = half(clamp((causticBand * wallMask * 0.42 + rimGleam * 0.28) * env * mix(0.84, 1.05, uDark), 0.0, 0.58));
            half3 linBody = gammaToLinear(col);
            half3 linPeak = mix(cWave, half3(1.0), half(0.35 * rimGleam));
            col = linearToGamma(mix(linBody, linPeak, causticMix));
        }

        col = clamp(col + triangleNoise(fragPx) / half(255.0), half3(0.0), half3(1.0));
        half pa = bodyAlpha * ap;
        half sa = shadowA * ap;
        half outA = clamp(pa + sa * (half(1.0) - pa), half(0.0), half(1.0));
        half3 premul = col * pa + cShadow * sa * (half(1.0) - pa);
        return half4(premul, outA);
    }
"""

/**
 * Neural Expressive upright 4-point Gemini starlight crown shader around the sculpted glass orb:
 * - Clean pill-track corridor mask keeps the stadium glass pill pristine (zero checkered clutter over buttons!)
 * - Organic crown silhouette + radial-upward traveling crest wave + AOSP-style per-star phase twinkle
 * - Exact 2x2 nearest-quad lookup during active wave (4 cells vs 9; 1 cell at rest) + fast algebraic
 *   `sqrt` astroid SDF (0 `pow()` calls instead of 27!) + Display P3 `layout(color)` linear-light mixing.
 */
@Language("AGSL")
internal val AGSL_GEMINI_STAR_WAVE = """
    uniform float2 uSize;
    uniform float uDp;
    uniform float uOrbR;         // soft orb rim radius, dp (41.5dp)
    uniform float uAppear;       // 0..1 visibility envelope
    uniform float uWaveStrength; // 0..1 active opening wave envelope (0 at rest)
    uniform float uTime;         // 0..OPENING_WAVE_SECONDS
    uniform float uDark;
    uniform float uLowPower;     // 1.0 under Battery Saver / severe thermal throttle
    uniform half4 uAura;         // pre-converted LINEAR_EXTENDED_SRGB
    uniform half4 uStar;
    uniform half4 uWave;

    const float PITCH = 4.65;
    const float FIELD = 2.60;
    const float SQRT2_INV = 0.70710678;

    half3 linearToGamma(half3 lin) {
        half3 c = max(lin, half3(0.0));
        half3 s1 = sqrt(c);
        half3 s2 = sqrt(s1);
        half3 s3 = sqrt(s2);
        return clamp(half(0.585122381) * s1 + half(0.783140355) * s2 - half(0.368262736) * s3, half3(0.0), half3(1.0));
    }

    float3 noiseAndCurl2D(float2 p) {
        float2 i = floor(p);
        float2 f = fract(p);
        float2 u = f * f * (3.0 - 2.0 * f);
        float4 d = dot(i, float2(0.00991, 0.0113)) + float4(0.0, 0.00991, 0.0113, 0.02121);
        float4 h = fract(769.9829189 * fract(d)) * 2.0 - 1.0;
        float2 k12 = h.yz - h.xx;
        float k3 = h.w - h.z - k12.x;
        float2 term = k12 + k3 * u.yx;
        float val = h.x + term.x * u.x + k12.y * u.y;
        float2 curl = 6.0 * f.yx * (1.0 - f.yx) * (term.yx * float2(1.0, -1.0));
        return float3(val, curl.x, curl.y);
    }

    // Smooth liquid curl + upward wall-wrapping displacement bounded strictly < 0.42 * PITCH -> exact 2x2 lookup!
    float2 evalBubbleWaveDisp(float2 baseDp, float fieldR, float ws, float t) {
        if (ws <= 0.001) return float2(0.0);
        float2 n = baseDp / max(fieldR, 1.0);
        float2 curl = noiseAndCurl2D(n * 2.35 - float2(t * 0.45, -t * 0.62)).yz;
        float2 wallFlow = float2(-n.x * n.y * 0.72, -(0.46 + 0.54 * (1.0 - min(abs(n.y), 1.0))));
        float2 raw = (curl * 0.90 + wallFlow * 0.85) * ws;
        float len = length(raw);
        return raw * min(1.0, 1.85 / max(0.0001, len));
    }

    half4 main(float2 fragPx) {
        half ap = half(clamp(uAppear, 0.0, 1.0));
        if (ap <= half(0.004)) return half4(0.0);
        float dp = max(uDp, 0.5);
        float2 p = (fragPx - uSize * 0.5) / dp;
        float r = length(p);
        float maxR = min(uSize.x, uSize.y) * 0.5 / dp;
        if (r >= maxR) return half4(0.0);

        float orbR = max(uOrbR, 1.0);
        float fieldR = orbR * FIELD;
        float ws = clamp(uWaveStrength, 0.0, 1.0);
        float t = uTime;
        float uPhase = clamp(t / 1.20, 0.0, 1.0);

        // Clean upper-crown corridor mask: keep both the horizontal glass pill bar AND the space
        // beneath it completely pristine while sparkles bloom crowning the orb in open air.
        float pillBarX = smoothstep(orbR * 0.78, orbR * 0.98, abs(p.x));
        float belowTopOfPill = smoothstep(-30.5, -21.5, p.y);
        float pillMask = 1.0 - pillBarX * belowTopOfPill;

        // Soft Material You atmospheric cushion hugging the upper orb crown
        float2 pNorm = p / max(fieldR, 1.0);
        float pRNorm = clamp((r - orbR) / max(fieldR - orbR, 1.0), 0.0, 1.0);
        float pDF = pRNorm - (uPhase * 1.38 - 0.12);
        float pCrest = exp(-pDF * pDF / 0.085) * ws;
        float dm = max(0.0, r - orbR * 0.94) / (orbR * 0.64);
        half mist = half(mix(0.46, 0.40, uDark) * exp(-dm * dm * 1.95)
            * (1.0 - smoothstep(orbR * 1.56, orbR * 2.22, r))
            * (1.0 + 0.32 * pCrest)
            * smoothstep(0.0, 0.80, float(ap))
            * (0.35 + 0.65 * pillMask));

        half starA = half(0.0);
        half starHi = half(0.0);
        if (uLowPower < 0.5 && pillMask > 0.02 && r > orbR * 0.90 && r < fieldR * 1.15 && pNorm.y < 0.42) {
            float2 d0 = evalBubbleWaveDisp(p, fieldR, ws, t);
            float2 pHomeApprox = p - d0;
            float2 q = float2(pHomeApprox.x + pHomeApprox.y, -pHomeApprox.x + pHomeApprox.y) * (SQRT2_INV / PITCH);
            float2 baseId = ws > 0.001 ? (floor(q - 0.5) + 0.5) : (floor(q) + 0.5);
            float aa = 1.05 / dp;
            int maxStep = ws > 0.001 ? 1 : 0;

            for (int di = 0; di <= 1; di++) {
                if (di > maxStep) break;
                for (int dj = 0; dj <= 1; dj++) {
                    if (dj > maxStep) break;
                    float2 id = baseId + float2(float(di), float(dj));
                    float2 lat = id * PITCH;
                    float2 homeP = float2(lat.x - lat.y, lat.x + lat.y) * SQRT2_INV;
                    float homeR = length(homeP);
                    if (homeR < orbR * 0.92 || homeR > fieldR * 1.14) continue;

                    float2 cellP = homeP + evalBubbleWaveDisp(homeP, fieldR, ws, t);
                    float cr = length(cellP);
                    if (cr < orbR * 0.94 || cr > fieldR * 1.14) continue;

                    float2 cNorm = cellP / max(fieldR, 1.0);
                    if (cNorm.y > 0.38) continue;

                    // Organic crown contour: rises gracefully over the orb's top center, tapering softly at sides
                    float crownLift = clamp(0.86 + 0.22 * exp(-(cNorm.x * 1.35) * (cNorm.x * 1.35))
                        + 0.05 * cos(cNorm.x * 4.2 + t * 1.6), 0.84, 1.12);
                    float effFieldR = fieldR * crownLift;
                    float rad = 1.0 - smoothstep(orbR * 0.96, effFieldR, cr);
                    if (rad <= 0.01) continue;

                    float waveScale = 1.0;
                    float waveAlphaAdd = 0.0;
                    float hi = rad * sqrt(rad) * 0.44;
                    if (ws > 0.002) {
                        float rNorm = clamp((cr - orbR) / max(effFieldR - orbR, 1.0), 0.0, 1.0);
                        float dFront = rNorm - (uPhase * 1.38 - 0.12);
                        float crest = exp(-dFront * dFront / 0.075);
                        float phaseHash = fract(sin(dot(id, float2(12.9898, 78.233))) * 43758.5453);
                        float shimmer = 0.5 + 0.5 * sin(phaseHash * 6.28318 + t * 5.2);
                        waveScale = 1.0 + (-0.22 + 0.62 * (0.64 * crest + 0.36 * shimmer)) * ws;
                        waveAlphaAdd = (0.34 * crest + 0.14 * shimmer - 0.10) * ws;
                        hi = clamp(hi + (0.68 * crest + 0.32 * shimmer) * ws, 0.0, 1.0);
                    }

                    float baseTone = sqrt(rad) * (0.64 + 0.36 * rad);
                    float R = (0.38 + 1.92 * baseTone) * waveScale;

                    float2 dVec = p - cellP;
                    float ax = abs(dVec.x);
                    float ay = abs(dVec.y);
                    float reach = R + aa * 1.8;
                    if (ax > reach || ay > reach) continue;

                    // Fast algebraic 4-point concave astroid SDF (zero pow() calls: 2 hardware sqrts!)
                    // Smoothly blends into antialiased circular micro-pearls at small radii.
                    float sAst = sqrt(ax) + sqrt(ay);
                    float astDist = sAst * sAst * 0.72;
                    float euclid = length(dVec);
                    float sparkDist = mix(astDist, euclid * 1.18, 0.22);
                    float dotDist = euclid * 1.48;
                    float blendToDot = 1.0 - smoothstep(0.52, 1.15, R);
                    float effDist = mix(sparkDist, dotDist, blendToDot);

                    float coreMask = 1.0 - smoothstep(max(0.0, R - aa * 0.70), R + aa * 0.80, effDist);
                    float heartGlow = 0.18 * exp(-dot(dVec, dVec) / max(R * R * 0.32, 0.05));
                    float cov = clamp(coreMask + heartGlow * (1.0 - coreMask), 0.0, 1.0);

                    float outerFade = smoothstep(0.02, 0.25, rad);
                    float orbFade = smoothstep(orbR * 0.94, orbR * 1.04, cr);
                    float bottomTrim = 1.0 - smoothstep(6.0, 22.0, cellP.y);
                    float peakA = clamp(0.28 + 0.68 * sqrt(rad) + waveAlphaAdd, 0.05, 0.96);
                    half aStar = half(cov * peakA * outerFade * orbFade * bottomTrim * pillMask) * ap;
                    if (aStar > starA) {
                        starA = aStar;
                        starHi = half(hi);
                    }
                }
            }
        }

        half ma = clamp(mist, half(0.0), half(0.82));
        half sa = clamp(starA, half(0.0), half(1.0));
        half outA = ma + sa * (half(1.0) - ma);
        half3 mistCol = linearToGamma(mix(uAura.rgb, uWave.rgb, half(0.28 * pCrest)));
        half3 starRgb = linearToGamma(mix(uStar.rgb, uWave.rgb, starHi));
        half3 premul = mistCol * ma * (half(1.0) - sa) + starRgb * sa;
        return half4(premul, outA);
    }
"""
