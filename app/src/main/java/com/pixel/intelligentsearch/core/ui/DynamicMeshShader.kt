package com.pixel.intelligentsearch.core.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.RememberObserver
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.luminance
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import com.pixel.intelligentsearch.core.theme.mcu.Hct
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import org.intellij.lang.annotations.Language

/**
 * The settings pages' glow: a smooth light drifting slowly behind the title, strongest at the top and gone about two
 * fifths of the way down. Its colours are the theme's deep tones: the primary hue and the hues 20° either side of it,
 * each richer and much darker, as the morph's plates take theirs ([pageGlowTones]). So it follows each device's
 * wallpaper palette, and on a light page it sits at about half the strength, a soft tint rather than a stain. It's
 * drawn on the page background only, behind every container. [strength] fades it (0 hides it and stops its clock);
 * [clock], when given, is the drift's time instead of its own ([rememberMeshClock]).
 * It stands still with animations removed, under severe thermal throttling and in the background ([rememberMeshClock]).
 */
@Composable
fun Modifier.pageGlow(strength: () -> Float = { 1f }, clock: State<Float>? = null): Modifier {
    val scheme = MaterialTheme.colorScheme
    val dark = scheme.background.luminance() < 0.5f
    val tones = remember(scheme.primary, dark) { pageGlowTones(scheme.primary, dark = dark) }
    val peak = if (dark) PAGE_GLOW_PEAK_DARK else PAGE_GLOW_PEAK_LIGHT
    val currentStrength by androidx.compose.runtime.rememberUpdatedState(strength)
    // A [clock] shared by two glows keeps them in step (a page and the picture of the page underneath it).
    val time = if (clock != null) {
        clock
    } else {
        val hidden by remember { androidx.compose.runtime.derivedStateOf { currentStrength() <= 0f } }
        rememberMeshClock(isPaused = hidden, frameGapMs = PAGE_GLOW_FRAME_GAP_MS)
    }
    // The configuration block runs in the draw phase, so the clock only invalidates drawing.
    val painter = remember(tones, peak, time) {
        androidx.compose.ui.graphics.MeshGradientPainter(rows = 2, columns = 2, hasBicubicColor = true) {
            configurePageGlow(time.value * PAGE_GLOW_PACE, tones, peak)
        }
    }
    return drawBehind {
        val s = currentStrength().coerceIn(0f, 1f)
        if (s <= 0f) return@drawBehind
        with(painter) { draw(androidx.compose.ui.geometry.Size(size.width, size.height * PAGE_GLOW_DEPTH), alpha = s) }
    }
}

/** How strong the glow is at its brightest, over a dark page and over a light one. */
internal const val PAGE_GLOW_PEAK_DARK = 0.5f
internal const val PAGE_GLOW_PEAK_LIGHT = 0.24f

/** How far down the page the glow reaches, as a fraction of its height. */
private const val PAGE_GLOW_DEPTH = 0.42f

/** How fast it drifts: its slowest motion takes about 22 s, its quickest about 14 s. */
private const val PAGE_GLOW_PACE = 2.2f

/**
 * Pause after each of the page glow's ticks; with the wait for the next frame, they land about 100 ms apart. At its
 * quickest the glow changes a color by about three levels a second, so ten redraws a second already move it by
 * less than one level each.
 */
internal const val PAGE_GLOW_FRAME_GAP_MS = 90L

/**
 * The glow's three tones from the theme's [primary]: its hue 20° one way, its own hue, and 20° the other way.
 * - On dark pages ([dark] = true): deep tones (value 0.46) richer than the role itself, matching the morph plates.
 * - On light pages ([dark] = false): airy luminous pastel HCT tones (Tone ~90, low chroma) so light headers read
 *   as a fresh Material 3 tint rather than staining the page muddy taupe or slate.
 * In both themes a monochrome/grey primary produces a neutral grey glow.
 */
internal fun pageGlowTones(primary: Color, dark: Boolean = true): List<Color> {
    if (!dark) {
        val baseHct = Hct.fromInt(primary.toArgb())
        val lightChroma = if (baseHct.chroma < 1.0) 0.0 else (baseHct.chroma * 0.42).coerceIn(10.0, 26.0)
        return listOf(-20.0, 0.0, 20.0).map { offset ->
            val hue = ((baseHct.hue + offset) % 360.0 + 360.0) % 360.0
            Color(Hct.from(hue, lightChroma, 90.0).toInt() or 0xFF000000.toInt())
        }
    }
    val r = primary.red
    val g = primary.green
    val b = primary.blue
    val max = maxOf(r, g, b)
    val min = minOf(r, g, b)
    val delta = max - min
    val hue = when {
        delta == 0f -> 0f
        max == r -> 60f * (((g - b) / delta) % 6f)
        max == g -> 60f * (((b - r) / delta) + 2f)
        else -> 60f * (((r - g) / delta) + 4f)
    }.let { if (it < 0f) it + 360f else it }
    val saturation = if (max == 0f) 0f else delta / max
    val deepSaturation = (saturation * 2.1f).coerceIn(0f, 0.58f)
    return listOf(-20f, 0f, 20f).map { Color.hsv((hue + it + 360f) % 360f, deepSaturation, 0.46f) }
}

/**
 * The glow's 3 × 3 vertices over its own area: the top row at full strength (the first tone at the left, the second
 * drifting along the top, the third at the right), the middle row at about a third, its centre orbiting slowly, and
 * the bottom row clear, so it fades out into the page.
 */
private fun androidx.compose.ui.graphics.MeshGradientScope.configurePageGlow(t: Float, tones: List<Color>, peak: Float) {
    val left = tones[0]
    val middle = tones[1]
    val right = tones[2]
    setVertex(0, 0, Offset(0f, 0f), left.copy(alpha = peak))
    setVertex(0, 1, Offset(0.5f + 0.18f * kotlin.math.sin(t * 0.13f), 0f), middle.copy(alpha = peak * 0.85f))
    setVertex(0, 2, Offset(1f, 0f), right.copy(alpha = peak * 0.9f))

    setVertex(1, 0, Offset(0f, 0.43f + 0.095f * kotlin.math.sin(t * 0.15f)), left.copy(alpha = peak * 0.35f))
    setVertex(1, 1, Offset(0.5f + 0.16f * kotlin.math.sin(t * 0.21f), 0.38f + 0.12f * kotlin.math.cos(t * 0.17f)), middle.copy(alpha = peak * 0.45f))
    setVertex(1, 2, Offset(1f, 0.43f + 0.095f * kotlin.math.cos(t * 0.19f)), right.copy(alpha = peak * 0.32f))

    setVertex(2, 0, Offset(0f, 1f), left.copy(alpha = 0f))
    setVertex(2, 1, Offset(0.5f, 1f), middle.copy(alpha = 0f))
    setVertex(2, 2, Offset(1f, 1f), right.copy(alpha = 0f))
}

/**
 * Seconds the mesh backgrounds have drifted. Their drift is far too slow to need every display frame, so the clock
 * waits [frameGapMs] after each tick and then takes the next frame: by default about 30 redraws a second at 60, 90
 * or 120 Hz. It stands still while [isPaused] or [extraPause], in the background, under severe thermal throttling and,
 * when [stopsWithAnimationsRemoved], while the user has removed animations. Time is taken from frame timestamps, so
 * a late frame doesn't slow it.
 */
@Composable
internal fun rememberMeshClock(
    isPaused: Boolean,
    extraPause: Boolean = false,
    stopsWithAnimationsRemoved: Boolean = true,
    frameGapMs: Long = MESH_FRAME_GAP_MS,
    throttleLevelState: State<ADPFThermalManager.ThermalThrottleLevel>? = null
): State<Float> = rememberSettableMeshClock(isPaused, extraPause, stopsWithAnimationsRemoved, frameGapMs, throttleLevelState)

/** [rememberMeshClock] as a clock that can be set, to carry a drift on from a moment pictured earlier. */
@Composable
internal fun rememberSettableMeshClock(
    isPaused: Boolean,
    extraPause: Boolean = false,
    stopsWithAnimationsRemoved: Boolean = true,
    frameGapMs: Long = MESH_FRAME_GAP_MS,
    throttleLevelState: State<ADPFThermalManager.ThermalThrottleLevel>? = null
): androidx.compose.runtime.MutableFloatState {
    val resolvedThrottleState = throttleLevelState
        ?: ADPFThermalManager.sharedThermalThrottleLevel.collectAsStateWithLifecycle()
    val isThermallyThrottled = resolvedThrottleState.value >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val isPowerSave by rememberPowerSaveMode()
    val animationsEnabled by rememberAnimationsEnabled()
    val stoppedForAccessibility = stopsWithAnimationsRemoved && !animationsEnabled
    val lifecycleOwner = LocalLifecycleOwner.current
    val timeState = remember { mutableFloatStateOf(0f) }

    LaunchedEffect(
        lifecycleOwner,
        isPaused,
        extraPause,
        isThermallyThrottled,
        isPowerSave,
        stoppedForAccessibility,
        frameGapMs
    ) {
        if (!isPaused && !extraPause && !isThermallyThrottled && !isPowerSave && !stoppedForAccessibility) {
            // A tick that comes much later than its gap (a stalled frame) moves the drift by no more than this.
            val longestStep = (frameGapMs + 70L) / 1_000f
            lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var lastFrame = 0L
                while (isActive) {
                    withFrameNanos { frameTime ->
                        if (lastFrame == 0L) lastFrame = frameTime
                        val dt = ((frameTime - lastFrame) / 1_000_000_000f).coerceIn(0f, longestStep)
                        timeState.floatValue = (timeState.floatValue + dt) % MESH_CLOCK_PERIOD
                        lastFrame = frameTime
                    }
                    delay(frameGapMs)
                }
            }
        }
    }
    return timeState
}

/** Pause after each mesh tick unless a clock asks for another; with the wait for the next frame, ticks land about 33 ms apart. */
private const val MESH_FRAME_GAP_MS = 30L

/** Every mesh drift frequency completes whole cycles in this time, so the clock wraps without a jump. */
private const val MESH_CLOCK_PERIOD = (2000.0 * Math.PI).toFloat()

/**
 * Material You under-lit mesh (Gemini overlay search bar style).
 *
 * A 4x4-vertex [androidx.compose.ui.graphics.MeshGradientPainter] lit like a soft light shining up
 * against the bottom of the bar:
 * - The whole rim is a deep Material colour ([androidx.compose.material3.ColorScheme.primaryContainer]).
 * - The interior, which the light can't reach, settles into a darker tone of the same hue
 *   (primaryContainer toward surfaceContainerLowest), never plain black.
 * - The bottom edge carries the lightest tone (primaryContainer toward primary, with a gentle
 *   tertiary sway), which wraps up and over the rounded ends and fades softly across the bar.
 *
 * All colours are [MaterialTheme.colorScheme] roles, so it follows the user's dynamic (wallpaper)
 * palette and light/dark theme automatically.
 */
@Composable
fun Modifier.materialYouEdgeGlowMesh(
    alpha: Float = 1f,
    glowStrength: Float = 1f,
    isPaused: Boolean = false
): Modifier {
    val scheme = MaterialTheme.colorScheme
    val deepState = androidx.compose.runtime.rememberUpdatedState(scheme.primaryContainer)
    val interiorColor = remember(scheme.surfaceContainerLowest, scheme.primaryContainer) {
        androidx.compose.ui.graphics.lerp(scheme.surfaceContainerLowest, scheme.primaryContainer, 0.45f)
    }
    val interiorState = androidx.compose.runtime.rememberUpdatedState(interiorColor)
    val lightPrimaryState = androidx.compose.runtime.rememberUpdatedState(scheme.primary)
    val lightTertiaryState = androidx.compose.runtime.rememberUpdatedState(scheme.tertiary)
    val strengthState = androidx.compose.runtime.rememberUpdatedState(glowStrength.coerceIn(0f, 1.2f))

    val throttleLevelState = ADPFThermalManager.sharedThermalThrottleLevel.collectAsStateWithLifecycle()
    val timeState = rememberMeshClock(
        isPaused = isPaused,
        stopsWithAnimationsRemoved = true,
        throttleLevelState = throttleLevelState
    )

    val meshPainter = remember {
        androidx.compose.ui.graphics.MeshGradientPainter(rows = 3, columns = 3, hasBicubicColor = true) {
            configureUnderLitMesh(
                t = timeState.value,
                deep = deepState.value,
                interior = interiorState.value,
                lightPrimary = lightPrimaryState.value,
                lightTertiary = lightTertiaryState.value,
                strength = strengthState.value
            )
        }
    }

    val clampedAlpha = alpha.coerceIn(0f, 1f)
    return this.drawWithCache {
        var lastDeep = Color.Unspecified
        var lastInterior = Color.Unspecified
        var lastLightPrimary = Color.Unspecified
        var lastStrength = Float.NaN
        var thermalBrush: Brush? = null
        onDrawBehind {
            if (throttleLevelState.value >= ADPFThermalManager.ThermalThrottleLevel.SEVERE) {
                // ADPF severe thermal fallback: static deep tonal bar lit from the bottom
                val deep = deepState.value
                val interior = interiorState.value
                val lightPrimary = lightPrimaryState.value
                val strength = strengthState.value
                val brush = thermalBrush?.takeIf {
                    deep == lastDeep && interior == lastInterior &&
                        lightPrimary == lastLightPrimary && strength == lastStrength
                } ?: Brush.verticalGradient(
                    0f to deep,
                    0.45f to interior,
                    1f to androidx.compose.ui.graphics.lerp(deep, lightPrimary, 0.6f * strength)
                ).also {
                    lastDeep = deep
                    lastInterior = interior
                    lastLightPrimary = lightPrimary
                    lastStrength = strength
                    thermalBrush = it
                }
                drawRect(brush = brush, alpha = clampedAlpha)
            } else {
                with(meshPainter) { draw(size, alpha = clampedAlpha) }
            }
        }
    }
}

private fun androidx.compose.ui.graphics.MeshGradientScope.configureUnderLitMesh(
    t: Float,
    deep: Color,
    interior: Color,
    lightPrimary: Color,
    lightTertiary: Color,
    strength: Float
) {
    // Soft light source below the bar: gently breathes and drifts sideways.
    val intensity = (0.92f + 0.08f * kotlin.math.sin(t * 0.6f)) * strength
    val slide = 0.04f * kotlin.math.sin(t * 0.2f)
    val sway = 0.5f + 0.5f * kotlin.math.sin(t * 0.25f)

    // Lightest tone: deep container lifted toward primary, with a subtle tertiary sway.
    val lightHue = androidx.compose.ui.graphics.lerp(lightPrimary, lightTertiary, 0.25f * sway)
    val light = androidx.compose.ui.graphics.lerp(deep, lightHue, 0.6f)

    fun lit(base: Color, amount: Float): Color =
        androidx.compose.ui.graphics.lerp(base, light, (amount * intensity).coerceIn(0f, 1f))

    val x1 = 0.16f + slide
    val x2 = 0.84f + slide
    val sideMid = androidx.compose.ui.graphics.lerp(interior, deep, 0.85f)
    val row2Side = lit(deep, 0.40f)
    val row2Mid = lit(interior, 0.16f)
    val row3Side = lit(deep, 0.72f)
    val row3Mid = lit(deep, 1.0f)

    // Row 0: top rim, deep material colour (no light reaches the top)
    setVertex(0, 0, androidx.compose.ui.geometry.Offset(0f, 0f), deep)
    setVertex(0, 1, androidx.compose.ui.geometry.Offset(x1, 0f), deep)
    setVertex(0, 2, androidx.compose.ui.geometry.Offset(x2, 0f), deep)
    setVertex(0, 3, androidx.compose.ui.geometry.Offset(1f, 0f), deep)

    // Row 1: ends stay near the deep rim, interior sinks to the darker tone
    setVertex(1, 0, androidx.compose.ui.geometry.Offset(0f, 0.38f), sideMid)
    setVertex(1, 1, androidx.compose.ui.geometry.Offset(x1, 0.38f), interior)
    setVertex(1, 2, androidx.compose.ui.geometry.Offset(x2, 0.38f), interior)
    setVertex(1, 3, androidx.compose.ui.geometry.Offset(1f, 0.38f), sideMid)

    // Row 2: light starts wrapping up the rounded ends, interior barely touched
    setVertex(2, 0, androidx.compose.ui.geometry.Offset(0f, 0.72f), row2Side)
    setVertex(2, 1, androidx.compose.ui.geometry.Offset(x1, 0.72f), row2Mid)
    setVertex(2, 2, androidx.compose.ui.geometry.Offset(x2, 0.72f), row2Mid)
    setVertex(2, 3, androidx.compose.ui.geometry.Offset(1f, 0.72f), row2Side)

    // Row 3: bottom rim, brightest at the centre, rounding over the bottom corners
    setVertex(3, 0, androidx.compose.ui.geometry.Offset(0f, 1f), row3Side)
    setVertex(3, 1, androidx.compose.ui.geometry.Offset(x1, 1f), row3Mid)
    setVertex(3, 2, androidx.compose.ui.geometry.Offset(x2, 1f), row3Mid)
    setVertex(3, 3, androidx.compose.ui.geometry.Offset(1f, 1f), row3Side)
}

/**
 * Gemini-style input plate (Android 17 QPR3 / Google app "Robin" plate design), reimplemented.
 *
 * Design structure (matches the Google app's plate composition):
 * 1. Elliptical radial background whose centre sits near the TOP of the pill (0.5, 0.1437) with
 *    radii (0.7031, 0.8563). The top stays the deep centre tone; the colour grows toward the
 *    sides and peaks along the bottom edge, which reads as a soft light shining up at the bar.
 * 2. Ambient inset edge glow (18.6dp falloff, quadratic) in the deep container colour all the way
 *    around the rim.
 * 3. Bottom rim bevel: the pill SDF shifted up by 1.5dp so only the bottom edge catches the
 *    primary colour (3dp soft edge).
 * 4. Mid-stop of the radial ramp: 0.3846 in dark theme, 0.5547 in light theme.
 *
 * Colours are Material You roles (dynamic colour). Unlike the Google app, whose dark-theme centre
 * is pure black, the centre here is a deep primaryContainer tone so the bar stays on-palette.
 * Requires API 33 (AGSL); falls back to [materialYouEdgeGlowMesh] below that.
 */
@Composable
fun Modifier.materialYouGeminiPlate(
    cornerRadius: androidx.compose.ui.unit.Dp,
    alpha: Float = 1f,
    isPaused: Boolean = false
): Modifier = materialYouGeminiPlate(cornerRadius = { cornerRadius }, alpha = alpha, isPaused = isPaused)

/**
 * Small checkout/return pool for compiled AGSL [RuntimeShader]s paired with their [ShaderBrush], so distinct mounted
 * composables never alias uniforms in the same frame while remounts reuse compiled SkSL without main-thread recompilation.
 */
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class PooledRuntimeShader(val shader: RuntimeShader, val brush: ShaderBrush)

@androidx.compose.runtime.Stable
@RequiresApi(Build.VERSION_CODES.TIRAMISU)
internal class RuntimeShaderPool(private val source: String, private val maxSize: Int = 4) {
    private val available = ArrayDeque<PooledRuntimeShader>(maxSize)

    @Synchronized
    fun acquire(): PooledRuntimeShader? {
        available.removeLastOrNull()?.let { return it }
        val shader = runCatching { RuntimeShader(source) }.getOrNull() ?: return null
        return PooledRuntimeShader(shader, ShaderBrush(shader))
    }

    @Synchronized
    fun release(entry: PooledRuntimeShader) {
        if (available.size < maxSize) available.addLast(entry)
    }

    /** Compiles up to [count] shaders off the main thread without holding the monitor during SkSL compilation. */
    fun prewarm(count: Int = 1) {
        val target = count.coerceIn(1, maxSize)
        while (true) {
            val need = synchronized(this) { available.size < target }
            if (!need) return
            val shader = runCatching { RuntimeShader(source) }.getOrNull() ?: return
            release(PooledRuntimeShader(shader, ShaderBrush(shader)))
        }
    }

    /** Drops idle pooled shaders under memory pressure. */
    @Synchronized
    fun clear() {
        available.clear()
    }
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
@Composable
internal fun rememberPooledRuntimeShader(pool: RuntimeShaderPool): PooledRuntimeShader? {
    val lease = remember(pool) {
        object : RememberObserver {
            val entry: PooledRuntimeShader? = pool.acquire()
            private var returned = false
            override fun onRemembered() = Unit
            override fun onForgotten() = returnOnce()
            override fun onAbandoned() = returnOnce()
            private fun returnOnce() {
                if (!returned && entry != null) {
                    returned = true
                    pool.release(entry)
                }
            }
        }
    }
    return lease.entry
}

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private object GeminiPlateShaders {
    val pool = RuntimeShaderPool(AGSL_GEMINI_PLATE)
}

/** Pre-compiles one Gemini plate AGSL [RuntimeShader] into the pool off the main thread. */
internal fun prewarmGeminiPlateShader() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        GeminiPlateShaders.pool.prewarm()
    }
}

private data class GeminiPlateColors(
    val centerArgb: Int,
    val outerArgb: Int,
    val bottomLiftArgb: Int,
    val topRimArgb: Int
)

/**
 * Draw-phase corner-radius overload of [materialYouGeminiPlate]: reads [cornerRadius] inside `onDrawBehind`
 * so animating the pill's corner radius updates `uRadius` without recomposing the bar.
 */
@Composable
fun Modifier.materialYouGeminiPlate(
    cornerRadius: () -> androidx.compose.ui.unit.Dp,
    alpha: Float = 1f,
    isPaused: Boolean = false
): Modifier {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
        return this.materialYouEdgeGlowMesh(alpha = alpha, isPaused = isPaused)
    }
    val scheme = MaterialTheme.colorScheme
    val plateColors = remember(scheme) {
        val isDark = scheme.surface.luminance() < 0.5f

        // 1. Center: "The dark purple is suppose to be way way darker. It's as close to purple black as you can get it"
        val centerColor = if (isDark) {
            androidx.compose.ui.graphics.lerp(
                Color(0xFF060305),
                scheme.primaryContainer,
                0.025f
            )
        } else {
            scheme.surfaceContainerLowest
        }

        // 2. Outer: soft, dark muted material color (#160E15 to #1E141D)
        val outerColor = if (isDark) {
            androidx.compose.ui.graphics.lerp(
                Color(0xFF090608),
                scheme.primaryContainer,
                0.24f
            )
        } else {
            scheme.surfaceContainerHigh
        }

        // 3. Bottom lift: defined upward light along bottom edge matching #1E1319 reference
        val bottomLiftColor = geminiPlateBottomLiftColor(scheme)

        // 4. Top rim: defined subtle highlight along top edge (#181016)
        val topRimColor = if (isDark) {
            androidx.compose.ui.graphics.lerp(
                Color(0xFF0B070A),
                scheme.primaryContainer,
                0.32f
            )
        } else {
            outerColor
        }

        GeminiPlateColors(
            centerArgb = centerColor.toArgb(),
            outerArgb = outerColor.toArgb(),
            bottomLiftArgb = bottomLiftColor.toArgb(),
            topRimArgb = topRimColor.toArgb()
        )
    }

    val pooled = rememberPooledRuntimeShader(GeminiPlateShaders.pool)
        ?: return this.materialYouEdgeGlowMesh(alpha = alpha, isPaused = isPaused)
    val shader = pooled.shader
    val brush = pooled.brush
    val density = androidx.compose.ui.platform.LocalDensity.current
    val dpPx = density.density
    val cornerRadiusProvider = androidx.compose.runtime.rememberUpdatedState(cornerRadius)
    val clampedAlpha = alpha.coerceIn(0f, 1f)

    return this.drawWithCache {
        shader.setFloatUniform("uSize", size.width.coerceAtLeast(1f), size.height.coerceAtLeast(1f))
        shader.setFloatUniform("uDp", dpPx)
        shader.setColorUniform("uCenterColor", plateColors.centerArgb)
        shader.setColorUniform("uOuterColor", plateColors.outerArgb)
        shader.setColorUniform("uBottomLiftColor", plateColors.bottomLiftArgb)
        shader.setColorUniform("uTopRimColor", plateColors.topRimArgb)
        var lastRadiusPx = Float.NaN
        onDrawBehind {
            val radiusPx = cornerRadiusProvider.value().toPx()
            if (radiusPx != lastRadiusPx) {
                lastRadiusPx = radiusPx
                shader.setFloatUniform("uRadius", radiusPx)
            }
            drawRect(brush = brush, alpha = clampedAlpha)
        }
    }
}

/**
 * The colour of the light along the bottom edge of [materialYouGeminiPlate] for [scheme]: in dark theme a lift of
 * the deep container tone, in light theme the plate's outer tone. [geminiPlateIdleFlow] flows this same colour.
 */
internal fun geminiPlateBottomLiftColor(scheme: androidx.compose.material3.ColorScheme): Color =
    if (scheme.surface.luminance() < 0.5f) {
        androidx.compose.ui.graphics.lerp(
            Color(0xFF160E14),
            scheme.primaryContainer,
            0.46f
        )
    } else {
        // The light theme's outer colour.
        scheme.surfaceContainerHigh
    }

@Language("AGSL")
private const val AGSL_GEMINI_PLATE = """
    uniform float2 uSize;
    uniform float uRadius;
    uniform float uDp;
    layout(color) uniform half4 uCenterColor;
    layout(color) uniform half4 uOuterColor;
    layout(color) uniform half4 uBottomLiftColor;
    layout(color) uniform half4 uTopRimColor;

    float sdCapsuleRaw(float2 p, float2 halfDims, float r) {
        float2 q = abs(p) - halfDims + r;
        return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
    }

    half4 main(float2 p) {
        float2 hd = uSize * 0.5;
        float2 pos = p - hd;
        float r = min(uRadius, min(hd.x, hd.y));
        float dist = sdCapsuleRaw(pos, hd, r);

        // Anti-aliased outer edge of the stadium pill
        half shapeAlpha = half(clamp(1.0 - dist / (1.0 * uDp), 0.0, 1.0));
        if (shapeAlpha <= 0.0) {
            return half4(0.0);
        }

        // Relative coordinates (0.0 to 1.0)
        float u = clamp(p.x / uSize.x, 0.0, 1.0);
        float v = clamp(p.y / uSize.y, 0.0, 1.0);

        // 1. Natural end-cap ambient glow (diffuses smoothly into the outer ~20% of each end)
        float dxCenter = abs(u - 0.50);
        float capDist = max(0.0, (dxCenter - 0.30) / 0.20);
        float capGlow = pow(capDist, 1.8);

        // 2. Bottom upward glow (starts at v=0.40, smoothly rises toward the bottom edge)
        float tBot = max(0.0, (v - 0.40) / 0.60);
        float botGlow = pow(tBot, 1.7) * 0.70;

        // Subtle glowing lip along the bottom edge (last 14%)
        float tLip = max(0.0, (v - 0.86) / 0.14);
        float botLip = pow(tLip, 1.4) * 0.55;
        float botTotal = min(1.0, botGlow + botLip);

        // 3. Delicate top rim highlight (very top 8%)
        float tTop = max(0.0, (0.08 - v) / 0.08);
        float topGlow = pow(tTop, 1.5) * 0.95;

        // 4. Subtle, smooth organic gradient within the dark purple itself:
        // Deepest purple-black at the core (v ~ 0.35, u ~ 0.50), gently shading into soft dark purple
        float vDark = clamp((0.35 - v) / 0.35, 0.0, 1.0);
        float hDark = clamp(dxCenter / 0.50, 0.0, 1.0);
        float darkGrad = pow(vDark, 1.5) * 0.30 + pow(hDark, 1.8) * 0.20;

        // Base color with internal gradient within the dark purple
        half3 col = mix(uCenterColor.rgb, uOuterColor.rgb, half(darkGrad));

        // Smoothly illuminate with ambient end caps, bottom glow, and top rim
        if (capGlow > 0.0) {
            col = mix(col, uOuterColor.rgb, half(capGlow));
        }
        if (botTotal > 0.0) {
            col = mix(col, uBottomLiftColor.rgb, half(botTotal));
        }
        if (topGlow > 0.0) {
            col = mix(col, uTopRimColor.rgb, half(topGlow));
        }

        return half4(col * shapeAlpha, shapeAlpha);
    }
"""
