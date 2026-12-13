package com.pixel.intelligentsearch.feature.gemini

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
import androidx.compose.ui.graphics.graphicsLayer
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

private val IS_ROBOLECTRIC: Boolean = Build.FINGERPRINT.equals("robolectric", ignoreCase = true)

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

    private var starWaveResolved = false
    private var starWaveCached: CachedShader? = null

    private var glowingOrbResolved = false
    private var glowingOrbCached: CachedShader? = null

    private var openingEdgeWaveResolved = false
    private var openingEdgeWaveCached: CachedShader? = null

    @Synchronized
    fun acquireBarPlate(): CachedShader? {
        val entry = barPlatePool.acquire() ?: return null
        entry.value.poolEntry = entry
        return entry.value
    }

    @Synchronized
    fun releaseBarPlate(shader: CachedShader) {
        val entry = shader.poolEntry ?: return
        shader.poolEntry = null
        barPlatePool.release(entry)
    }

    @Synchronized
    fun starWave(): CachedShader? {
        if (!starWaveResolved) {
            starWaveCached = compile("StarWave", AGSL_GEMINI_STAR_WAVE)
            starWaveResolved = true
        }
        return starWaveCached
    }

    @Synchronized
    fun glowingOrb(): CachedShader? {
        if (!glowingOrbResolved) {
            glowingOrbCached = compile("Orb", AGSL_GEMINI_GLOWING_ORB)
            glowingOrbResolved = true
        }
        return glowingOrbCached
    }

    @Synchronized
    fun openingEdgeWave(): CachedShader? {
        if (!openingEdgeWaveResolved) {
            openingEdgeWaveCached = compile("EdgeWave", AGSL_GEMINI_OPENING_EDGE_WAVE)
            openingEdgeWaveResolved = true
        }
        return openingEdgeWaveCached
    }

    /** Retains warm shaders across routine idle dismissals while capping excess pooled bar plates. */
    @Synchronized
    fun trimIdle() {
        barPlatePool.trimIdle()
    }

    /** Drops cached native RuntimeShader instances when memory pressure requires full reclamation. */
    @Synchronized
    fun clear() {
        barPlatePool.clear()
        starWaveCached = null
        starWaveResolved = false
        glowingOrbCached = null
        glowingOrbResolved = false
        openingEdgeWaveCached = null
        openingEdgeWaveResolved = false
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
    // Opening bloom tones: the wallpaper's own hues, made vivid. Primary along the rails, tertiary as
    // the warm bottom centre, secondary as the cool bottom-left corner (never leaving the palette).
    val glowValue = if (dark) 1f else 0.88f
    val edgeMainTone = vivid(scheme.primary, 0.56f, glowValue * 0.94f)
    val edgeBrightTone = vivid(scheme.primary, 0.40f, glowValue)
    val warm = vivid(scheme.tertiary, 0.62f, glowValue * 0.98f)
    val cool = vivid(lerp(scheme.primary, scheme.secondary, 0.6f), 0.40f, glowValue * 0.86f)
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
                onDrawBehind {
                    val currentColors = params.colors
                    shader.setFloatUniform("uSize", w, h)
                    shader.setFloatUniform("uRadius", params.radiusPx)
                    shader.setFloatUniform("uDp", params.dpPx)
                    shader.setFloatUniform("uAlpha", params.alpha)
                    shader.setFloatUniform("uIsDark", if (currentColors.isDark) 1f else 0f)
                    shader.setFloatUniform("uBevelScale", params.bevelScale)
                    shader.setColorUniform("uCore", currentColors.core)
                    shader.setColorUniform("uVelvet", currentColors.velvet)
                    shader.setColorUniform("uSide", currentColors.side)
                    shader.setColorUniform("uRim", currentColors.rim)
                    shader.setColorUniform("uTopRim", currentColors.topRim)
                    shader.setColorUniform("uBorder", currentColors.lightBorder)
                    shader.setColorUniform("uShadow", currentColors.shadow)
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
    time: () -> Float = { 0f }
) {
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
                    onDrawBehind {
                        val a = appear().coerceIn(0f, 1f)
                        if (a <= 0.005f) return@onDrawBehind
                        shader.setFloatUniform("uSize", w, h)
                        shader.setFloatUniform("uDp", dpPx)
                        shader.setFloatUniform("uOrbR", orbRDp)
                        shader.setFloatUniform("uDark", if (palette.isDark) 1f else 0f)
                        shader.setColorUniform("uAura", palette.halftoneAura)
                        shader.setColorUniform("uStar", palette.halftoneStar)
                        shader.setColorUniform("uWave", palette.halftoneWave)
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
            time = time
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
                        onDrawBehind {
                            val a = appear().coerceIn(0f, 1f)
                            if (a <= 0.004f) return@onDrawBehind
                            shader.setFloatUniform("uSize", w, h)
                            shader.setFloatUniform("uDp", dpPx)
                            shader.setFloatUniform("uAppear", a)
                            shader.setFloatUniform("uWaveStrength", waveStrength().coerceIn(0f, 1f))
                            shader.setFloatUniform("uTime", time())
                            shader.setFloatUniform("uDark", if (palette.isDark) 1f else 0f)
                            shader.setColorUniform("uCore", palette.orbCore)
                            shader.setColorUniform("uMid", palette.orbMid)
                            shader.setColorUniform("uRim", palette.orbRim)
                            shader.setColorUniform("uWave", palette.halftoneWave)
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
                        val waveRadius = coreR * 0.92f
                        val waveBrush = Brush.radialGradient(
                            0.00f to palette.halftoneWave.copy(alpha = 0.30f),
                            0.65f to palette.halftoneWave.copy(alpha = 0.10f),
                            1.00f to Color.Transparent,
                            center = Offset.Zero,
                            radius = waveRadius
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
                                val crestY = center.y + coreR * (0.65f - 1.15f * smoothStep(0.05f, 0.95f, t / OPENING_WAVE_SECONDS))
                                clipPath(orbClipPath) {
                                    translate(left = center.x, top = crestY) {
                                        drawCircle(
                                            brush = waveBrush,
                                            radius = waveRadius,
                                            center = Offset.Zero,
                                            alpha = (ws * a).coerceIn(0f, 1f)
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
    time: () -> Float = { 0f }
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
                val mistOuterDp = min(orbR * 2.15f, maxRDp * 0.92f)
                val mistOuterPx = mistOuterDp * dpPx
                val mistInner = (orbR * 0.94f / mistOuterDp).coerceIn(0.05f, 0.65f)
                val mistMid = ((orbR * 1.46f) / mistOuterDp).coerceIn(mistInner + 0.05f, 0.85f)
                val mistBrush = Brush.radialGradient(
                    0.00f to palette.halftoneAura.copy(alpha = 1f),
                    mistInner to palette.halftoneAura.copy(alpha = 1f),
                    mistMid to palette.halftoneAura.copy(alpha = 0.38f),
                    1.00f to Color.Transparent,
                    center = center,
                    radius = mistOuterPx
                )
                val sqrt2Inv = 0.70710678f
                val cells = (fieldR * 1.08f / STAR_PITCH_DP).toInt() + 2

                onDrawBehind {
                    val a = appear().coerceIn(0f, 1f)
                    if (a <= 0.005f) return@onDrawBehind
                    val ws = waveStrength().coerceIn(0f, 1f)
                    val t = time()

                    // Soft Material You atmospheric cushion hugging the orb during the opening wave.
                    val mistPeak = ((if (palette.isDark) 0.42f else 0.52f) * (1f + 0.22f * ws) * smoothStep(0f, 0.85f, a))
                        .coerceIn(0f, 0.85f)
                    drawCircle(
                        brush = mistBrush,
                        radius = mistOuterPx,
                        center = center,
                        alpha = mistPeak
                    )

                    for (i in -cells..cells) {
                        for (j in -cells..cells) {
                            val idX = i + 0.5f
                            val idY = j + 0.5f
                            val lx = idX * STAR_PITCH_DP
                            val ly = idY * STAR_PITCH_DP
                            var sxDp = (lx - ly) * sqrt2Inv
                            var syDp = (lx + ly) * sqrt2Inv
                            val baseR = hypot(sxDp, syDp)
                            if (baseR < orbR * 0.95f || baseR > fieldR * 1.04f) continue

                            val nx = sxDp / fieldR
                            val ny = syDp / fieldR

                            // Smooth curl + upward wall-flow displacement during the 1.25s opening wave.
                            if (ws > 0.002f) {
                                val curlPhaseX = nx * 4.2f + ny * 3.1f - t * 3.4f
                                val curlPhaseY = nx * 3.3f - ny * 4.0f + t * 2.8f
                                val wallWrapX = -nx * ny * 0.85f
                                val wallWrapY = -(0.45f + 0.55f * (1f - abs(ny)))
                                sxDp += (0.55f * sin(curlPhaseX) + 0.65f * wallWrapX) * ws
                                syDp += (0.55f * cos(curlPhaseY) + 0.85f * wallWrapY) * ws
                            }

                            val cr = hypot(sxDp, syDp)
                            if (cr < orbR * 0.95f || cr > fieldR * 1.04f) continue

                            // Balanced symmetric Gemini halo with subtle organic breathing (`1927.png`)
                            val lobe = (0.95f + 0.05f * cos(nx * 3.2f) * cos(ny * 3.2f)).coerceIn(0.88f, 1.02f)
                            val effFieldR = fieldR * lobe
                            val rad = (1f - smoothStep(orbR * 0.96f, effFieldR, cr)).coerceIn(0f, 1f)
                            if (rad <= 0.01f) continue

                            // Curved upward wall wave + G4NeuralMotionShaders rolling wave
                            var waveScale = 1f
                            var waveAlphaAdd = 0f
                            var hi = (rad.pow(1.35f) * 0.45f).coerceIn(0f, 1f)
                            if (ws > 0.002f) {
                                val sWall = ((1f - ny) * 0.46f + 0.14f * (1f - abs(nx))).coerceIn(0f, 1f)
                                val tauW = t - (0.04f + sWall * 0.42f)
                                val crest = (smoothStep(0.0f, 0.22f, tauW) * (1f - smoothStep(0.30f, 0.72f, tauW))).pow(1.1f)
                                val roll = 0.55f * sin(nx * 4.2f - ny * 3.2f + t * 4.8f) +
                                    0.45f * cos(nx * 2.6f + ny * 4.4f - t * 3.6f)
                                val roll01 = (0.5f + 0.5f * roll).coerceIn(0f, 1f)
                                waveScale = 1f + (-0.28f + 0.66f * (0.55f * crest + 0.45f * roll01)) * ws
                                waveAlphaAdd = (0.32f * crest + 0.16f * roll01 - 0.12f) * ws
                                hi = (hi + (0.65f * crest + 0.35f * roll01) * ws).coerceIn(0f, 1f)
                            }

                            val baseTone = rad.pow(0.86f)
                            val rDp = (0.36f + 1.88f * baseTone) * waveScale
                            val outerFade = smoothStep(0.02f, 0.24f, rad)
                            val orbFade = smoothStep(orbR * 0.94f, orbR * 1.03f, cr)
                            val baseAlpha = (0.30f + 0.66f * rad.pow(0.72f) + waveAlphaAdd).coerceIn(0.05f, 0.96f)
                            val alpha = (baseAlpha * outerFade * orbFade * a).coerceIn(0f, 1f)
                            if (alpha < 0.018f) continue

                            val starColor = lerp(palette.halftoneStar, palette.halftoneWave, hi)
                            val px = cx + sxDp * dpPx
                            val py = cy + syDp * dpPx
                            val rPx = rDp * dpPx

                            // G4NeuralMotionShaders astroid-to-dot blend (strictly e0 < e1!):
                            // dotBlend = 0 for R >= 1.15dp (crisp 4-point Gemini star), 1 for R <= 0.52dp (silky micro-dot)!
                            val dotBlend = 1f - smoothStep(0.52f, 1.15f, rDp)
                            if (dotBlend > 0.85f) {
                                val dotR = rPx * 0.62f
                                drawCircle(color = starColor.copy(alpha = alpha * 0.24f), radius = dotR * 1.45f, center = Offset(px, py))
                                drawCircle(color = starColor.copy(alpha = alpha), radius = dotR, center = Offset(px, py))
                            } else {
                                val waist = (0.26f + 0.40f * dotBlend) * rPx
                                starPath.reset()
                                starPath.moveTo(px, py - rPx)
                                starPath.quadraticTo(px + waist, py - waist, px + rPx, py)
                                starPath.quadraticTo(px + waist, py + waist, px, py + rPx)
                                starPath.quadraticTo(px - waist, py + waist, px - rPx, py)
                                starPath.quadraticTo(px - waist, py - waist, px, py - rPx)
                                starPath.close()
                                drawCircle(color = starColor.copy(alpha = alpha * 0.20f), radius = rPx * 0.62f, center = Offset(px, py))
                                drawPath(path = starPath, color = starColor.copy(alpha = alpha))
                            }
                        }
                    }
                }
            }
    )
}

/**
 * Full-screen Gemini opening bloom (`gem_open.mp4`, `1933.mp4`) in the wallpaper's Material You palette:
 * a wide-blurred billowing lower-cradle & lower-left atmospheric cloud with a 45-degree curl-noise
 * particle swarm and a hardware-bezel opening squeeze (`0..0.45s`), fading out cleanly by `1.25s`.
 */
@Composable
internal fun GeminiOpeningEdgeWave(
    palette: GeminiOverlayPalette,
    burstProgress: () -> Float,
    burstStrength: () -> Float,
    modifier: Modifier = Modifier,
    visibilityAlpha: () -> Float = { 1f },
    allowPreview: Boolean = false
) {
    val animationsEnabled by rememberAnimationsEnabled()
    if (!animationsEnabled && !allowPreview) return

    val density = LocalDensity.current
    val view = LocalView.current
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
                            }
                        }

                        shader.setFloatUniform("uSize", w, h)
                        shader.setFloatUniform("uCornerRadii", rBR, rTR, rBL, rTL)
                        shader.setFloatUniform("uDp", dpPx)
                        shader.setFloatUniform("uTime", p * OPENING_WAVE_SECONDS)
                        shader.setFloatUniform("uInset", geminiSqueezeAmount(p * OPENING_WAVE_SECONDS) * squeezeMaxPx)
                        shader.setFloatUniform("uStrength", str)
                        shader.setFloatUniform("uDark", if (palette.isDark) 1f else 0f)
                        shader.setColorUniform("uDeep", palette.edgeDeep)
                        shader.setColorUniform("uMain", palette.edgeMain)
                        shader.setColorUniform("uBright", palette.edgeBright)
                        shader.setColorUniform("uCore", palette.edgeCore)
                        shader.setColorUniform("uWarm", palette.edgeAccent)
                        shader.setColorUniform("uCool", palette.edgeAccent2)
                        shader.setColorUniform("uDot", palette.halftoneDot)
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
            modifier = modifier
        )
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private fun RuntimeShader.setColorUniform(name: String, color: Color) {
    setFloatUniform(name, color.red, color.green, color.blue, 1f)
}

/**
 * CPU mirror of [AGSL_GEMINI_OPENING_EDGE_WAVE] for API 31–32 and Robolectric goldens: wide-blurred
 * billowing lower-left & bottom cradle aurora cloud (`off_t115.png` / `off_swipe_right_overview.png` —
 * zero stiff picture-frame side bars!) + curl-noise 45-degree diamond/dot particle swarm (`SamsyPlate`).
 */
@Composable
private fun GeminiOpeningEdgeWaveFallback(
    palette: GeminiOverlayPalette,
    defaultCornerPx: Float,
    burstProgress: () -> Float,
    burstStrength: () -> Float,
    visibilityAlpha: () -> Float,
    modifier: Modifier = Modifier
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

                val botH = 128.dp.toPx()
                val botTopLeft = Offset(0f, h - botH)
                val botSize = Size(w, botH)
                val botBrush = Brush.verticalGradient(
                    0.00f to Color.Transparent,
                    0.35f to palette.edgeMain.copy(alpha = 0.14f),
                    0.70f to palette.edgeMain.copy(alpha = 0.42f),
                    1.00f to palette.edgeBright.copy(alpha = 0.72f),
                    startY = h - botH,
                    endY = h
                )

                val warmR = 96.dp.toPx()
                val warmBrush = Brush.radialGradient(
                    0.00f to palette.edgeAccent.copy(alpha = 0.76f),
                    0.55f to palette.edgeMain.copy(alpha = 0.34f),
                    1.00f to Color.Transparent,
                    center = Offset.Zero,
                    radius = warmR
                )

                val leftCenter = Offset(0f, h * 0.78f)
                val leftR = 148.dp.toPx()
                val coolPlume = lerp(palette.edgeMain, palette.edgeAccent2, 0.38f)
                val leftPlumeBrush = Brush.radialGradient(
                    0.00f to lerp(coolPlume, palette.edgeBright, 0.42f).copy(alpha = 0.74f),
                    0.48f to coolPlume.copy(alpha = 0.40f),
                    1.00f to Color.Transparent,
                    center = leftCenter,
                    radius = leftR
                )

                val rightCenter = Offset(w, h * 0.86f)
                val rightR = 118.dp.toPx()
                val rightPlumeBrush = Brush.radialGradient(
                    0.00f to palette.edgeBright.copy(alpha = 0.70f),
                    0.50f to palette.edgeMain.copy(alpha = 0.34f),
                    1.00f to Color.Transparent,
                    center = rightCenter,
                    radius = rightR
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
                    if (inset > 0.5f) {
                        framePath.reset()
                        framePath.fillType = PathFillType.EvenOdd
                        framePath.addRect(Rect(0f, 0f, w, h))
                        framePath.addRoundRect(innerRect)
                        drawPath(framePath, color = Color.Black.copy(alpha = str))
                    }
                    screenPath.reset()
                    screenPath.addRoundRect(innerRect)
                    val gain = (if (palette.isDark) 0.92f else 0.72f) * str

                    val eBot = smoothStep(0.03f, 0.22f, t) * (1f - smoothStep(0.62f, 1.18f, t))
                    val eLeftPlume = smoothStep(0.10f, 0.32f, t) * (1f - smoothStep(0.68f, 1.22f, t))
                    val eRightPlume = smoothStep(0.04f, 0.20f, t) * (1f - smoothStep(0.52f, 1.02f, t))
                    val botAlpha = (eBot * gain).coerceIn(0f, 1f)

                    clipPath(screenPath) {
                        // 1. Soft wide-diffused bottom cradle cloud (no thin neon border)
                        drawRect(
                            brush = botBrush,
                            topLeft = botTopLeft,
                            size = botSize,
                            alpha = botAlpha
                        )

                        // 2. Traveling warm Material You tertiary heart along bottom cradle (`off_t115.png`)
                        val warmX = w * (0.74f - 0.28f * smoothStep(0.08f, 0.85f, t))
                        translate(left = warmX, top = h) {
                            scale(scaleX = 2.1f, scaleY = 1.0f, pivot = Offset.Zero) {
                                drawCircle(
                                    brush = warmBrush,
                                    radius = warmR,
                                    center = Offset.Zero,
                                    alpha = botAlpha
                                )
                            }
                        }

                        // 3. Billowing lower-left atmospheric cloud plume (`off_t115.png`: wide, dreamy, lower-half only!)
                        val leftAlpha = (eLeftPlume * gain).coerceIn(0f, 1f)
                        if (leftAlpha > 0.005f) {
                            scale(scaleX = 1.0f, scaleY = 1.85f, pivot = leftCenter) {
                                drawCircle(
                                    brush = leftPlumeBrush,
                                    radius = leftR,
                                    center = leftCenter,
                                    alpha = leftAlpha
                                )
                            }
                        }

                        // 4. Soft lower-right corner bloom (`off_swipe_right_overview.png`)
                        val rightAlpha = (eRightPlume * gain).coerceIn(0f, 1f)
                        if (rightAlpha > 0.005f) {
                            scale(scaleX = 0.95f, scaleY = 1.55f, pivot = rightCenter) {
                                drawCircle(
                                    brush = rightPlumeBrush,
                                    radius = rightR,
                                    center = rightCenter,
                                    alpha = rightAlpha
                                )
                            }
                        }

                        // 5. Curl-warped 45-degree diamond/dot particle swarm across the lower cradle (`SamsyPlate`)
                        val dotEnv = smoothStep(0.03f, 0.16f, t) * (1f - smoothStep(0.76f, 1.22f, t))
                        if (dotEnv * str > 0.01f) {
                            val pitchDp = 5.6f
                            val sqrt2Inv = 0.70710678f
                            val stepDp = pitchDp * sqrt2Inv
                            val wDp = w / dpPx
                            val hDp = h / dpPx
                            val bandHDp = min(hDp * 0.28f, 220f)
                            // Tight parallelogram bounds for bxDp in [-8, wDp + 8] and byFromBotDp in [2, bandHDp]:
                            // iu + iv = byFromBotDp / stepDp and iu - iv = (bxDp - wDp * 0.5) / stepDp.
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

                                    // Smooth curl-like streamline displacement (preserves crisp undeformed diamond shape!)
                                    val ph1 = bxDp * 0.028f + byFromBotDp * 0.022f - t * 2.8f
                                    val ph2 = bxDp * 0.021f - byFromBotDp * 0.031f + t * 2.2f
                                    val curlX = 4.6f * sin(ph1) + 2.4f * cos(ph2)
                                    val curlY = -4.2f * cos(ph1) + 2.2f * sin(ph2)
                                    val pxDp = bxDp + curlX
                                    val pyFromBotDp = byFromBotDp + curlY
                                    if (pxDp < 1f || pxDp > wDp - 1f || pyFromBotDp < 2f) continue

                                    val uNorm = (pxDp / max(wDp, 1f)).coerceIn(0f, 1f)
                                    val cornerLift = max(1f - smoothStep(0.0f, 0.28f, uNorm), smoothStep(0.72f, 1.0f, uNorm))
                                    val reachDp = 96f + 78f * cornerLift
                                    val vertFade = smoothStep(2f, 12f, pyFromBotDp) * (1f - smoothStep(reachDp * 0.45f, reachDp, pyFromBotDp))
                                    if (vertFade <= 0.02f) continue

                                    val waveVal = 0.5f + 0.5f * sin(bxDp * 0.042f - byFromBotDp * 0.036f + t * 3.8f)
                                    val streamMask = smoothStep(0.18f, 0.86f, waveVal)
                                    val rDp = 0.65f + 0.78f * streamMask
                                    val dotA = (vertFade * streamMask * dotEnv * str * (if (palette.isDark) 0.62f else 0.44f))
                                        .coerceIn(0f, 0.72f)
                                    if (dotA <= 0.02f) continue

                                    val px = pxDp * dpPx
                                    val py = h - pyFromBotDp * dpPx
                                    val rPx = rDp * dpPx
                                    val dotCol = lerp(palette.halftoneDot, palette.edgeCore, 0.45f * streamMask).copy(alpha = dotA)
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

/** Length of the unified official Google opening wave timeline, in seconds. */
internal const val OPENING_WAVE_SECONDS = 1.25f

/** How far the screen pinches in at the peak of the opening squeeze (`gem_open.mp4`). */
private val GEMINI_SQUEEZE_INSET = 9.dp

/**
 * The opening squeeze over time [t] (seconds): pinches in over 100ms, the glow ignites at its peak,
 * and it releases cleanly back to 0 by ~0.45s with zero lingering border shadow.
 */
internal fun geminiSqueezeAmount(t: Float): Float {
    val rise = smoothStep(0f, 0.10f, t)
    val release = 1f - smoothStep(0.20f, 0.45f, t)
    return (rise * release).coerceIn(0f, 1f)
}

/**
 * Bubble star & wave envelope synchronized 1:1 with [AGSL_GEMINI_OPENING_EDGE_WAVE] over
 * `0..OPENING_WAVE_SECONDS`: rises cleanly at squeeze peak (`0.03..0.20s`), drives the curved upward
 * sparkle wave while the bezel aurora plays, and fades smoothly to `0` by [OPENING_WAVE_SECONDS] so
 * zero stars remain around the resting bubble once the opening animation finishes.
 */
internal fun geminiBubbleOpeningEnvelope(t: Float): Float {
    val rise = smoothStep(0.03f, 0.20f, t)
    val release = 1f - smoothStep(0.88f, OPENING_WAVE_SECONDS, t)
    return (rise * release).coerceIn(0f, 1f)
}

/** Starlight halftone lattice pitch around the pill orb, in dp (matches `1927.png` Gemini sparkles). */
private const val STAR_PITCH_DP = 4.65f

/** Starlight field radius as a multiple of the orb rim radius (~106dp around a 41.5dp soft rim). */
private const val STAR_FIELD_RADIUS_FACTOR = 2.55f

/**
 * Official Google Gemini opening wave shader (`EdgeLight` wide-blurred multi-center perimeter cloud
 * from `classes10.dex` + `SamsyPlate` `noiseAndCurl2D` Picard predictor-corrector particle swarm from
 * `classes15.dex`, mapped 100% to dynamic Material You tokens):
 * - Hardware-bezel `9dp` opening squeeze (`0..0.45s`, zero residual outline after release)
 * - Right-bezel downward ignition streak -> sweeping warm-hearted bottom cradle cloud -> billowing
 *   wide-diffused lower-left atmospheric plume (`~120dp` soft cloud, zero stiff picture-frame bars!)
 * - Authentic divergence-free 2D curl-noise swarm of crisp, undeformed softened 45-degree diamonds/dots
 *   drifting in liquid ribbons across the lower cradle & rounded corners (`off_t115.png` / `ref1933_t033.png`).
 */
@Language("AGSL")
internal val AGSL_GEMINI_OPENING_EDGE_WAVE = """
    uniform float2 uSize;
    uniform float4 uCornerRadii; // (rBottomRight, rTopRight, rBottomLeft, rTopLeft) in px
    uniform float uDp;
    uniform float uTime;
    uniform float uStrength;
    uniform float uInset;   // squeeze inset, px
    uniform float uDark;
    uniform half4 uDeep;
    uniform half4 uMain;
    uniform half4 uBright;
    uniform half4 uCore;
    uniform half4 uWarm;
    uniform half4 uCool;
    uniform half4 uDot;

    float safePow(float x, float p) {
        return x > 1e-4 ? pow(x, p) : 0.0;
    }

    float sdRoundedBox4(float2 p, float2 hd, float4 r) {
        float2 rPair = (p.x > 0.0) ? r.xy : r.zw;
        float rad = (p.y > 0.0) ? rPair.x : rPair.y;
        rad = min(rad, min(hd.x, hd.y));
        float2 q = abs(p) - hd + rad;
        return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - rad;
    }

    float ign(float2 fragPx) {
        return fract(52.9829189 * fract(dot(fragPx, float2(0.06711056, 0.00583715))));
    }

    // Exact Google SamsyPlate 2D value + curl noise (`classes15.dex` noiseAndCurl2D).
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

    float2 sampleCradleCurlDisp(float2 pDp, float2 noiseOff) {
        const float uvSpace = 0.0115;
        const float dispScale = 4.2;
        const float maxDisp = 4.6;
        float2 c = noiseAndCurl2D(pDp * uvSpace - noiseOff).yz * dispScale;
        float cLen = length(c);
        return c * min(1.0, maxDisp / max(0.0001, cLen));
    }

    // Google SamsyPlate 45-degree curl-noise particle swarm (`getProceduralDotsLayer`) with full 3x3
    // neighborhood lookup so discrete crisp diamond/dot jewels flow in liquid streams with ZERO folding!
    float evalOfficialCurlDots(float2 fragDp, float dp, float t) {
        const float pitch = 5.6;
        const float rot45 = 0.70710678;
        float2 noiseOff = float2(t * 0.48, -t * 0.34);

        // Picard predictor-corrector center lookup in dp space
        float2 d0 = sampleCradleCurlDisp(fragDp, noiseOff);
        float2 pApproxHome = fragDp - sampleCradleCurlDisp(fragDp - d0, noiseOff);

        float2 q = float2(pApproxHome.x + pApproxHome.y, -pApproxHome.x + pApproxHome.y) * (rot45 / pitch);
        float2 baseId = floor(q) + 0.5;
        float aa = 0.95 / max(dp, 1.0);
        float best = 0.0;

        for (int di = -1; di <= 1; di++) {
            for (int dj = -1; dj <= 1; dj++) {
                float2 id = baseId + float2(float(di), float(dj));
                float2 lat = id * pitch;
                float2 homeDp = float2(lat.x - lat.y, lat.x + lat.y) * rot45;

                float3 nc = noiseAndCurl2D(homeDp * 0.0115 - noiseOff);
                float2 rawDisp = nc.yz * 4.2;
                float dispLen = length(rawDisp);
                float2 dispDp = rawDisp * min(1.0, 4.6 / max(0.0001, dispLen));
                float2 centerDp = homeDp + dispDp;

                float2 diff = abs(fragDp - centerDp);
                if (diff.x > 2.2 || diff.y > 2.2) continue;

                // Smooth rolling stream modulation (`VISIBLE_WAVE_FREQUENCY`) — crisp discrete jewels!
                float waveVal = (noiseAndCurl2D(homeDp * 0.026 + float2(17.1 + t * 0.72, 31.8 - t * 0.48)).x + 1.0) * 0.5;
                float sizeMod = clamp(0.28 + 0.72 * waveVal, 0.24, 1.0);
                float radDp = 1.22 * sizeMod;
                float dEuclid = length(diff);
                float dDiamond = (diff.x + diff.y) * 0.76;
                float dShape = mix(dEuclid, dDiamond, 0.55);

                float cov = 1.0 - smoothstep(max(0.0, radDp - aa * 0.65), radDp + aa * 0.75, dShape);
                float streamVis = smoothstep(0.32, 2.2, dispLen) * smoothstep(0.22, 0.68, waveVal);
                best = max(best, cov * (0.28 + 0.72 * streamVis) * sizeMod);
            }
        }
        return best;
    }

    half4 main(float2 fragPx) {
        if (uStrength <= 0.004) return half4(0.0);
        float dp = max(uDp, 0.5);
        float2 hd = uSize * 0.5;
        float2 pos = fragPx - hd;
        float inset = max(uInset, 0.0);
        float dist = sdRoundedBox4(pos, max(hd - inset, float2(1.0, 1.0)), uCornerRadii);
        float bezelBlack = clamp(dist + 0.5, 0.0, 1.0) * clamp(inset, 0.0, 1.0);
        if (dist >= 0.5) {
            return half4(0.0, 0.0, 0.0, half(bezelBlack * uStrength));
        }
        float dInDp = max(0.0, -dist) / dp;

        float2 sizeDp = uSize / dp;
        float u = clamp(fragPx.x / max(uSize.x, 1.0), 0.0, 1.0);
        float hb = 1.0 - clamp(fragPx.y / max(uSize.y, 1.0), 0.0, 1.0);
        float t = uTime;

        float dLeftDp = u * sizeDp.x;
        float dRightDp = (1.0 - u) * sizeDp.x;
        float dBotDp = hb * sizeDp.y;

        // Cull interior regions early where neither edge clouds nor curl particles ever contribute
        // (cuts full-screen 4 MP fragment work by >65% to hold locked 120 fps on Pixel displays).
        if (hb > 0.72 && dRightDp > 64.0) return half4(0.0);
        if (hb > 0.24 && dLeftDp > 158.0 && dRightDp > 112.0) return half4(0.0);

        // 1. Right-bezel downward ignition sweep (`off_swipe_right_overview.png` @ 0.875s)
        float eRightEntry = smoothstep(0.01, 0.09, t) * (1.0 - smoothstep(0.24, 0.48, t));
        float headHb = mix(0.84, -0.04, smoothstep(0.01, 0.22, t));
        float wRightEntry = mix(42.0, 13.0, smoothstep(0.06, 0.80, hb));
        float gRightEntry = exp(-safePow(dRightDp / max(wRightEntry, 1.0), 1.42))
            * (1.0 - smoothstep(0.76, 0.94, hb))
            * smoothstep(headHb - 0.28, headHb + 0.16, hb)
            * eRightEntry;

        // 2. Sweeping wide-blurred bottom cradle cloud (`Shader [0]` tapered matte, BR -> BL)
        float sBot = 1.0 - u;
        float botRise = smoothstep(0.00, 0.19, t - (0.025 + sBot * 0.105));
        float botFall = 1.0 - smoothstep(0.46, 0.94, t - (0.08 + sBot * 0.22));
        float eBot = safePow(clamp(botRise * botFall, 0.0, 1.0), 1.08);
        float crestWave = 0.72 + 0.26 * sin(u * 3.14159 - 0.15)
            + 0.14 * sin(u * 5.0 + t * 3.2)
            + 0.20 * (1.0 - smoothstep(0.0, 0.30, u))
            + 0.14 * smoothstep(0.70, 1.0, u);
        float botReachDp = 96.0 * crestWave * (0.54 + 0.46 * eBot);
        float gBot = exp(-safePow(dBotDp / max(botReachDp * 0.68, 1.0), 1.40))
            * (1.0 - smoothstep(botReachDp * 0.85, botReachDp * 1.55, dBotDp))
            * eBot;

        // 3. Billowing lower-left atmospheric cloud plume (`off_t115.png`: ~122dp soft cloud, lower half only!)
        float eLeftPlume = smoothstep(0.10, 0.30, t) * (1.0 - smoothstep(0.68, 1.22, t));
        float leftPeakShift = 0.06 * smoothstep(0.12, 0.75, t);
        float leftVertBell = smoothstep(-0.08, 0.09 + leftPeakShift, hb)
            * (1.0 - smoothstep(0.24 + leftPeakShift, 0.64, hb));
        float leftSwell = 1.0 + 0.14 * sin(hb * 8.5 - t * 3.6);
        float leftReachDp = (24.0 + 102.0 * leftVertBell * leftSwell) * (0.50 + 0.50 * eLeftPlume);
        float gLeftPlume = exp(-safePow(dLeftDp / max(leftReachDp * 0.66, 1.0), 1.36))
            * (1.0 - smoothstep(leftReachDp * 0.84, leftReachDp * 1.52, dLeftDp))
            * (0.24 + 0.76 * leftVertBell)
            * (1.0 - smoothstep(0.52, 0.70, hb))
            * eLeftPlume;

        // 4. Soft lower-right corner cushion (`off_swipe_right_overview.png` 1.00..1.375s)
        float eRightPlume = smoothstep(0.03, 0.20, t) * (1.0 - smoothstep(0.50, 1.02, t));
        float rightVertBell = smoothstep(-0.08, 0.08, hb) * (1.0 - smoothstep(0.18, 0.46, hb));
        float rightReachDp = (20.0 + 62.0 * rightVertBell) * (0.52 + 0.48 * eRightPlume);
        float gRightPlume = exp(-safePow(dRightDp / max(rightReachDp * 0.66, 1.0), 1.38))
            * (1.0 - smoothstep(rightReachDp * 0.85, rightReachDp * 1.50, dRightDp))
            * (0.28 + 0.72 * rightVertBell)
            * (1.0 - smoothstep(0.36, 0.54, hb))
            * eRightPlume;

        // Screen-union of the wide-blurred clouds + soft 15dp curved corner/bezel sheen (no harsh border!)
        float plume = 1.0 - (1.0 - gBot) * (1.0 - gLeftPlume) * (1.0 - gRightPlume) * (1.0 - gRightEntry * 0.76);
        float bezelSheen = exp(-dInDp / 15.0) * plume;
        float glow = clamp(plume * 0.86 + bezelSheen * 0.24, 0.0, 1.0);

        // Multi-center squared-color Material You blend (`Shader [1]` + `Shader [18]` — vivid, never muddy)
        float3 cDeep = float3(uDeep.rgb);
        float3 cMain = float3(uMain.rgb);
        float3 cBright = float3(uBright.rgb);
        float3 cCore = float3(uCore.rgb);
        float3 cWarm = float3(uWarm.rgb);
        float3 cCool = float3(uCool.rgb);

        float warmCenterU = mix(0.74, 0.46, smoothstep(0.08, 0.85, t));
        float warmDx = (u - warmCenterU) / 0.24;
        float warmLobe = exp(-warmDx * warmDx) * (1.0 - smoothstep(0.0, 0.22, hb));
        float coolLobe = (1.0 - smoothstep(0.0, 0.34, u)) * (1.0 - smoothstep(0.04, 0.52, hb));

        float3 colSq = mix(cDeep * cDeep, cMain * cMain, smoothstep(0.04, 0.48, glow));
        colSq = mix(colSq, cWarm * cWarm, clamp(warmLobe * 0.78, 0.0, 0.78));
        colSq = mix(colSq, cCool * cCool, clamp(coolLobe * 0.52, 0.0, 0.52));
        colSq = mix(colSq, cBright * cBright, smoothstep(0.34, 0.86, glow));
        float3 col = sqrt(max(colSq, float3(0.0)));
        col = mix(col, cCore, clamp(bezelSheen * 0.42, 0.0, 0.42));

        // 5. Official curl-noise diamond/dot particle swarm (`SamsyPlate` `getProceduralDotsLayer`)
        float dotA = 0.0;
        if (hb < 0.30 && plume > 0.015) {
            float dotTimeEnv = smoothstep(0.02, 0.14, t) * (1.0 - smoothstep(0.76, 1.22, t));
            float cornerLift = max(1.0 - smoothstep(0.0, 0.30, u), smoothstep(0.70, 1.0, u));
            float maxDotHb = mix(0.17, 0.29, cornerLift);
            float dotSpatialEnv = smoothstep(1.5, 9.0, dInDp) * (1.0 - smoothstep(maxDotHb * 0.45, maxDotHb, hb));
            if (dotTimeEnv * dotSpatialEnv * (0.40 + 0.60 * plume) > 0.018) {
                float rawDots = evalOfficialCurlDots(fragPx / dp, dp, t);
                dotA = clamp(
                    rawDots * dotTimeEnv * dotSpatialEnv * (0.40 + 0.60 * plume) * mix(0.50, 0.76, uDark),
                    0.0,
                    0.78
                );
            }
        }

        float darkGain = mix(0.62, 0.88, uDark);
        float ga = clamp(glow * darkGain, 0.0, 0.86);
        float dither = (ign(fragPx) - 0.5) / 255.0;
        ga = clamp(ga + dither * smoothstep(0.004, 0.03, ga), 0.0, 0.86);

        float3 dotCol = mix(float3(uDot.rgb), cCore, clamp(0.38 + 0.45 * glow, 0.0, 1.0));
        float gA = ga * uStrength * (1.0 - bezelBlack);
        float dA = dotA * uStrength * (1.0 - bezelBlack);
        float bA = bezelBlack * uStrength;
        float glowAndDotsA = clamp(gA + dA * (1.0 - gA), 0.0, 1.0);
        float outA = clamp(bA + glowAndDotsA * (1.0 - bA), 0.0, 1.0);
        float3 premul = (col * gA * (1.0 - dA) + dotCol * dA) * (1.0 - bA);
        return half4(half3(premul), half(outA));
    }
"""

/**
 * Sculpted Material You glass orb shader matching [AGSL_OFFICIAL_GEMINI_BAR_PLATE] (the speaking/typing
 * bar): velvety obsidian-black upper core in Dark (frosted porcelain in Light), rich lower Material You
 * velvet rising from `v = 0.34`, wire-free concave inner bevel cushion + delicate top catchlight, soft
 * ambient elevation shadow inside the `92dp` bounds, and a synchronized curved upward wave glow during
 * the `1.25s` opening animation.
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
    uniform half4 uWave;

    float safePow(float x, float p) {
        return x > 1e-4 ? pow(x, p) : 0.0;
    }

    float ign(float2 fragPx) {
        return fract(52.9829189 * fract(dot(fragPx, float2(0.06711056, 0.00583715))));
    }

    half4 main(float2 fragPx) {
        float ap = clamp(uAppear, 0.0, 1.0);
        if (ap <= 0.004) return half4(0.0);
        float dp = max(uDp, 0.5);
        float2 p = (fragPx - uSize * 0.5) / dp;
        float r = length(p);
        float boxR = min(uSize.x, uSize.y) * 0.5 / dp;
        if (r >= boxR) return half4(0.0);

        float R = boxR * 0.90;
        float dist = r - R;

        // Soft outer ambient shadow + subtle Material You wave aura inside the 92dp bounds
        float softOut = max(boxR - R, 1.5);
        float2 pShadow = p - float2(0.0, 1.8);
        float distSh = max(0.0, length(pShadow) - R);
        float shadowA = exp(-(distSh * distSh) / max(softOut * softOut * 0.55, 1.0))
            * (1.0 - smoothstep(softOut * 0.45, softOut * 0.98, max(0.0, dist)))
            * mix(0.12, 0.30, uDark);
        float aa = 0.65 / dp;
        float bodyAlpha = 1.0 - smoothstep(-aa, aa, dist);

        float3 cCore = float3(uCore.rgb);
        float3 cMid = float3(uMid.rgb);
        float3 cRim = float3(uRim.rgb);
        float3 cWave = float3(uWave.rgb);
        float3 cShadow = mix(float3(0.051, 0.039, 0.071), float3(0.0), uDark);

        if (bodyAlpha <= 0.002) {
            float sa = shadowA * ap;
            if (sa <= 0.003) return half4(0.0);
            return half4(half3(cShadow * sa), half(sa));
        }

        float2 pNorm = p / max(R, 1.0);
        float v = clamp(0.5 + 0.5 * pNorm.y, 0.0, 1.0);
        float dInDp = max(0.0, R - r);

        // Layer 1: Obsidian/porcelain upper core + rich lower upward Material You velvet (matches bar plate!)
        float tVelvet = clamp((v - 0.34) / 0.66, 0.0, 1.0);
        float velvetBottom = mix(0.54, 0.72, uDark) * safePow(tVelvet, 1.75);
        float3 col = mix(cCore, cMid, velvetBottom);

        // Layer 2: Wire-free concave inner bevel cushion + delicate specular edge matching officialGeminiBarPlate
        float botFactor = smoothstep(-0.25, 0.85, pNorm.y);
        float sideFactor = (1.0 - min(abs(pNorm.y), 1.0)) * mix(0.55, 1.0, smoothstep(0.12, 0.75, v));
        float cushionDepth = mix(7.5, 12.5, botFactor);
        float tCushion = clamp(1.0 - dInDp / cushionDepth, 0.0, 1.0);
        float tSpec = clamp(1.0 - dInDp / 2.2, 0.0, 1.0);
        float rimScale = mix(0.62, 1.0, uDark);
        float innerCushion = (0.50 * botFactor + 0.24 * sideFactor) * safePow(tCushion, 2.25) * rimScale;
        float edgeSpec = (0.38 * botFactor + 0.18 * sideFactor) * safePow(tSpec, 1.65) * rimScale;
        col = mix(col, cRim, clamp(innerCushion, 0.0, 0.90));
        col = mix(col, cRim, clamp(edgeSpec, 0.0, 0.84));

        // Layer 3: Crisp top glass catchlight (strictly e0 < e1 in smoothstep!)
        float topFactor = 1.0 - smoothstep(-0.92, -0.18, pNorm.y);
        float tTop = clamp(1.0 - dInDp / 3.8, 0.0, 1.0);
        float3 cTop = mix(float3(1.0), mix(cRim, float3(1.0), 0.32), uDark);
        float topHairline = mix(0.68, 0.38, uDark) * safePow(tTop, 2.10) * topFactor;
        col = mix(col, cTop, clamp(topHairline, 0.0, 0.88));

        // Synchronized curved upward wave flowing smoothly up both sides of the orb during opening
        float ws = clamp(uWaveStrength, 0.0, 1.0);
        if (ws > 0.002) {
            float sWall = clamp((1.0 - pNorm.y) * 0.46 + 0.14 * (1.0 - abs(pNorm.x)), 0.0, 1.0);
            float tauW = uTime - (0.04 + sWall * 0.42);
            float crest = safePow(
                clamp(smoothstep(0.0, 0.24, tauW) * (1.0 - smoothstep(0.32, 0.76, tauW)), 0.0, 1.0),
                1.10
            );
            float wallMask = 0.32 + 0.68 * exp(-dInDp / 8.5);
            col = mix(col, cWave, clamp(crest * wallMask * ws * mix(0.32, 0.42, uDark), 0.0, 0.50));
        }

        col = clamp(col + (ign(fragPx) - 0.5) / 255.0, 0.0, 1.0);
        float pa = bodyAlpha * ap;
        float sa = shadowA * ap;
        float outA = clamp(pa + sa * (1.0 - pa), 0.0, 1.0);
        float3 premul = col * pa + cShadow * sa * (1.0 - pa);
        return half4(half3(premul), half(outA));
    }
"""

/**
 * Official Google Gemini pill-bubble sparkle & wave shader (`1927.png` + `G4NeuralMotionShaders`
 * `classes6.dex` astroid-to-dot anti-pixelation + `SamsyPlate` `classes15.dex` Picard curl-noise wave):
 * - Plump, full-bodied upright 4-point concave sparkles (`(ax^0.68 + ay^0.68)^1.47`) near the orb
 *   that smoothly blend (`smoothstep(1.15, 0.52, R)`) into antialiased circular micro-pearls toward
 *   the outer periphery so small stars NEVER pixelate or alias!
 * - Synchronized `1.25s` liquid curl + curved upward wall-flow wave (`uWaveStrength` `0 -> 1 -> 0`)
 *   that glides every sparkle center without stretching its shape and settles cleanly into the
 *   resting `1927.png` Gemini star halo.
 */
@Language("AGSL")
internal val AGSL_GEMINI_STAR_WAVE = """
    uniform float2 uSize;
    uniform float uDp;
    uniform float uOrbR;         // soft orb rim radius, dp (41.5dp)
    uniform float uAppear;       // 0..1 pill/orb visibility envelope
    uniform float uWaveStrength; // 0..1 active 1.25s opening wave envelope (0 at rest)
    uniform float uTime;         // 0..OPENING_WAVE_SECONDS
    uniform float uDark;
    uniform half4 uAura;
    uniform half4 uStar;
    uniform half4 uWave;

    const float PITCH = 4.65;
    const float FIELD = 2.55;
    const float SQRT2_INV = 0.70710678;

    float safePow(float x, float p) {
        return x > 1e-4 ? pow(x, p) : 0.0;
    }

    // Google SamsyPlate 2D value + curl noise for smooth divergence-free star center drift.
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

    // Smooth liquid curl + upward wall-wrapping displacement (scaled by ws -> 0 at rest!).
    float2 evalBubbleWaveDisp(float2 baseDp, float fieldR, float ws, float t) {
        if (ws <= 0.001) return float2(0.0);
        float2 n = baseDp / max(fieldR, 1.0);
        float2 curl = noiseAndCurl2D(n * 2.35 - float2(t * 0.45, -t * 0.62)).yz;
        // Upward streamline curving around both left & right orb walls without colliding into center
        float2 wallFlow = float2(-n.x * n.y * 0.75, -(0.42 + 0.58 * (1.0 - min(abs(n.y), 1.0))));
        float2 raw = (curl * 0.95 + wallFlow * 0.85) * ws;
        float len = length(raw);
        return raw * min(1.0, 1.45 / max(0.0001, len));
    }

    half4 main(float2 fragPx) {
        float ap = clamp(uAppear, 0.0, 1.0);
        if (ap <= 0.004) return half4(0.0);
        float dp = max(uDp, 0.5);
        float2 p = (fragPx - uSize * 0.5) / dp;
        float r = length(p);
        float maxR = min(uSize.x, uSize.y) * 0.5 / dp;
        if (r >= maxR) return half4(0.0);

        float orbR = max(uOrbR, 1.0);
        float fieldR = orbR * FIELD;
        float ws = clamp(uWaveStrength, 0.0, 1.0);
        float t = uTime;

        // Soft Material You atmospheric aura hugging the orb (`1927.png`), gently surging with the wave.
        float2 pNorm = p / max(fieldR, 1.0);
        float pWall = clamp((1.0 - pNorm.y) * 0.46 + 0.14 * (1.0 - abs(pNorm.x)), 0.0, 1.0);
        float pTau = t - (0.04 + pWall * 0.42);
        float pCrest = safePow(
            clamp(smoothstep(0.0, 0.24, pTau) * (1.0 - smoothstep(0.32, 0.76, pTau)), 0.0, 1.0),
            1.10
        ) * ws;
        float dm = max(0.0, r - orbR * 0.94) / (orbR * 0.62);
        float mist = mix(0.52, 0.42, uDark) * exp(-dm * dm * 1.95)
            * (1.0 - smoothstep(orbR * 1.56, orbR * 2.15, r))
            * (1.0 + 0.34 * pCrest)
            * smoothstep(0.0, 0.85, ap);

        float starA = 0.0;
        float starHi = 0.0;
        if (r > orbR * 0.90 && r < fieldR * 1.12) {
            // Picard inverse lookup so displaced stars are always found cleanly inside the 3x3 neighborhood!
            // At rest (ws <= 0.001) displacement is zero and reach < PITCH/2, so only the single nearest cell
            // (0, 0) can cover this pixel — cutting resting fragment work by ~89%!
            float2 d0 = evalBubbleWaveDisp(p, fieldR, ws, t);
            float2 pHomeApprox = p - evalBubbleWaveDisp(p - d0, fieldR, ws, t);
            float2 q = float2(pHomeApprox.x + pHomeApprox.y, -pHomeApprox.x + pHomeApprox.y) * (SQRT2_INV / PITCH);
            float2 baseId = floor(q) + 0.5;
            float aa = 1.08 / dp;
            int searchSpan = ws > 0.001 ? 1 : 0;

            for (int di = -1; di <= 1; di++) {
                if (searchSpan == 0 && di != 0) continue;
                for (int dj = -1; dj <= 1; dj++) {
                    if (searchSpan == 0 && dj != 0) continue;
                    float2 id = baseId + float2(float(di), float(dj));
                    float2 lat = id * PITCH;
                    float2 homeP = float2(lat.x - lat.y, lat.x + lat.y) * SQRT2_INV;
                    float homeR = length(homeP);
                    if (homeR < orbR * 0.93 || homeR > fieldR * 1.10) continue;

                    float2 cellP = homeP + evalBubbleWaveDisp(homeP, fieldR, ws, t);
                    float cr = length(cellP);
                    if (cr < orbR * 0.94 || cr > fieldR * 1.08) continue;

                    float2 cNorm = cellP / max(fieldR, 1.0);
                    // Balanced symmetric Gemini halo with subtle organic breathing (`1927.png`)
                    float lobe = clamp(0.95 + 0.05 * cos(cNorm.x * 3.2) * cos(cNorm.y * 3.2), 0.88, 1.02);
                    float rad = 1.0 - smoothstep(orbR * 0.96, fieldR * lobe, cr);
                    if (rad <= 0.01) continue;

                    // Synchronized curved upward wall wave + G4NeuralMotionShaders rolling wave
                    float waveScale = 1.0;
                    float waveAlphaAdd = 0.0;
                    float hi = safePow(rad, 1.35) * 0.45;
                    if (ws > 0.002) {
                        float sWall = clamp((1.0 - cNorm.y) * 0.46 + 0.14 * (1.0 - abs(cNorm.x)), 0.0, 1.0);
                        float tauW = t - (0.04 + sWall * 0.42);
                        float crest = safePow(
                            clamp(smoothstep(0.0, 0.22, tauW) * (1.0 - smoothstep(0.30, 0.72, tauW)), 0.0, 1.0),
                            1.10
                        );
                        float roll = 0.55 * sin(cNorm.x * 4.2 - cNorm.y * 3.2 + t * 4.8)
                                   + 0.45 * cos(cNorm.x * 2.6 + cNorm.y * 4.4 - t * 3.6);
                        float roll01 = clamp(0.5 + 0.5 * roll, 0.0, 1.0);
                        waveScale = 1.0 + (-0.28 + 0.66 * (0.55 * crest + 0.45 * roll01)) * ws;
                        waveAlphaAdd = (0.32 * crest + 0.16 * roll01 - 0.12) * ws;
                        hi = clamp(hi + (0.65 * crest + 0.35 * roll01) * ws, 0.0, 1.0);
                    }

                    float baseTone = safePow(rad, 0.86);
                    float R = (0.36 + 1.88 * baseTone) * waveScale;

                    float2 dVec = p - cellP;
                    float ax = abs(dVec.x);
                    float ay = abs(dVec.y);
                    float reach = R + aa * 1.8;
                    if (ax > reach || ay > reach) continue;

                    // Exact G4NeuralMotionShaders astroid-to-dot blend (`classes6.dex` lines 2029-2038,
                    // strictly e0 < e1 in smoothstep!):
                    // Plump, unmistakable 4-point concave sparkles (`✦`) near the orb (`blendToDot = 0`),
                    // smoothly rounding into antialiased circular micro-pearls (`blendToDot = 1`) when small!
                    float sumAst = safePow(max(ax, 1e-4), 0.60) + safePow(max(ay, 1e-4), 0.60);
                    float sparkDist = safePow(sumAst, 1.6667) * 0.96;
                    float dotDist = length(dVec) * 1.48;
                    float blendToDot = 1.0 - smoothstep(0.52, 1.15, R);
                    float effDist = mix(sparkDist, dotDist, blendToDot);

                    float coreMask = 1.0 - smoothstep(max(0.0, R - aa * 0.70), R + aa * 0.80, effDist);
                    float heartGlow = 0.20 * exp(-dot(dVec, dVec) / max(R * R * 0.32, 0.05));
                    float cov = clamp(coreMask + heartGlow * (1.0 - coreMask), 0.0, 1.0);

                    float outerFade = smoothstep(0.02, 0.24, rad);
                    float orbFade = smoothstep(orbR * 0.94, orbR * 1.03, cr);
                    float peakA = clamp(0.30 + 0.66 * safePow(rad, 0.72) + waveAlphaAdd, 0.05, 0.96);
                    float aStar = cov * peakA * outerFade * orbFade * ap;
                    if (aStar > starA) {
                        starA = aStar;
                        starHi = hi;
                    }
                }
            }
        }

        float ma = clamp(mist, 0.0, 0.85);
        float sa = clamp(starA, 0.0, 1.0);
        float outA = ma + sa * (1.0 - ma);
        float3 mistCol = mix(float3(uAura.rgb), float3(uWave.rgb), 0.30 * pCrest);
        float3 starRgb = mix(float3(uStar.rgb), float3(uWave.rgb), starHi);
        float3 premul = mistCol * ma * (1.0 - sa) + starRgb * sa;
        return half4(half3(premul), half(outA));
    }
"""
