package com.pixel.intelligentsearch.core.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.FloatState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableFloatState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import com.pixel.intelligentsearch.core.haptics.PixelHapticEngine
import com.pixel.intelligentsearch.core.occasion.OccasionCalendar
import com.pixel.intelligentsearch.core.performance.ADPFThermalManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale
import java.util.WeakHashMap
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin

private val BULB_COLORS_DARK = arrayOf(
    Color(0xFFFF3B4E), // Classic ruby crimson
    Color(0xFFFFC947), // Warm champagne amber
    Color(0xFF28DB82), // Jewel holly emerald
    Color(0xFF5BC2FF), // Winter ice sapphire
    Color(0xFFFFF1BA)  // Candlelight warm white
)

// Deep saturated jewel bulb palette for light surfaces (all >= 4:1 on white/frosted light cards).
private val BULB_COLORS_LIGHT = arrayOf(
    Color(0xFFC91C32), // Deep ruby crimson
    Color(0xFFB86B00), // Burnished amber gold
    Color(0xFF0E7C47), // Jewel holly emerald
    Color(0xFF1467B3), // Deep winter sapphire
    Color(0xFF8A3FA0)  // Heirloom plum amethyst
)

private val PINE_SHADOW = Color(0xFF0C3822)
private val PINE_DARK = Color(0xFF145233)
private val PINE_MID = Color(0xFF1F7A4C)
private val PINE_LIGHT = Color(0xFF39AD71)
private val PINE_FROST = Color(0xFF69CE98)
private val TRUNK_DARK = Color(0xFF52301A)
private val TRUNK_LIGHT = Color(0xFF7D4E2D)
private val STAR_GOLD = Color(0xFFFFD85E)
private val STAR_CORE = Color(0xFFFFFCE6)
private val BRASS_SOCKET = Color(0xFF4F4028)
private val BRASS_RIM = Color(0xFFB3945E)
private val RIBBON_CRIMSON = Color(0xFFD92638)
private val RIBBON_SHADOW = Color(0xFF8C111E)
private val RIBBON_HIGHLIGHT = Color(0xFFFF6B78)
private val HOLLY_RED = Color(0xFFE02B3A)
private val HOLLY_RED_HI = Color(0xFFFF6E77)
private val SNOW_PURE = Color(0xFFFFFFFF)
private val SNOW_ICE_TINT = Color(0xFFD6EEFC)
private val SNOW_LIGHT_MODE_EDGE = Color(0xFF8AB5D1)
private val ICICLE_TOP = Color(0xFFEBF7FF)
private val ICICLE_TIP = Color(0xAA9CD0F0)

private const val FESTIVE_FRAME_GAP_MS = 32L

/**
 * Process-scoped per-[Lifecycle] ref-counted festive clock that drives all active festive composables in a
 * window from a single ~30fps coroutine rather than one 120Hz loop per composable.
 */
private object SharedFestiveClock {
    class Host {
        val phase: MutableFloatState = mutableFloatStateOf(0.85f)
        private val activeTokens = LinkedHashSet<Any>()
        var driverToken by mutableStateOf<Any?>(null)
            private set

        fun acquire(token: Any) {
            if (activeTokens.add(token) && driverToken == null) {
                driverToken = token
            }
        }

        fun release(token: Any) {
            if (activeTokens.remove(token) && driverToken === token) {
                driverToken = activeTokens.firstOrNull()
            }
        }
    }

    private val hosts = WeakHashMap<Lifecycle, Host>()

    fun hostFor(lifecycle: Lifecycle): Host = synchronized(hosts) {
        hosts.getOrPut(lifecycle) { Host() }
    }
}

/**
 * Shared ~30fps festive clock (seconds) that respects reduced-motion settings, Battery Saver, lifecycle state,
 * and ADPF thermal throttling without instantiating [ADPFThermalManager] per composable.
 * Paused consumers read a frozen snapshot phase so they never invalidate while another composable animates.
 */
@Composable
private fun rememberFestivePhase(isPaused: Boolean): FloatState {
    val throttle by ADPFThermalManager.sharedThermalThrottleLevel.collectAsStateWithLifecycle()
    val animationsEnabled by rememberAnimationsEnabled()
    val isPowerSave by rememberPowerSaveMode()
    val severeThermal = throttle >= ADPFThermalManager.ThermalThrottleLevel.SEVERE
    val shouldAnimate = !isPaused && animationsEnabled && !severeThermal && !isPowerSave

    val lifecycleOwner = LocalLifecycleOwner.current
    val host = remember(lifecycleOwner.lifecycle) { SharedFestiveClock.hostFor(lifecycleOwner.lifecycle) }
    val token = remember { Any() }

    val shouldAnimateState = remember(host) { mutableStateOf(shouldAnimate) }
    val frozenPhase = remember(host) {
        mutableFloatStateOf(Snapshot.withoutReadObservation { host.phase.floatValue })
    }
    if (shouldAnimateState.value != shouldAnimate) {
        if (!shouldAnimate) {
            frozenPhase.floatValue = Snapshot.withoutReadObservation { host.phase.floatValue }
        }
        shouldAnimateState.value = shouldAnimate
    }

    DisposableEffect(host, shouldAnimate) {
        if (shouldAnimate) {
            host.acquire(token)
        }
        onDispose {
            if (shouldAnimate) {
                host.release(token)
            }
        }
    }

    val isDriver by remember(host, token, shouldAnimate) {
        derivedStateOf { shouldAnimate && host.driverToken === token }
    }

    LaunchedEffect(lifecycleOwner, host, isDriver) {
        if (!isDriver) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            var lastNanos = 0L
            while (isActive) {
                withFrameNanos { nanos ->
                    if (lastNanos != 0L) {
                        val dt = ((nanos - lastNanos) / 1_000_000_000f).coerceIn(0f, 0.1f)
                        host.phase.floatValue = (host.phase.floatValue + dt) % 3600f
                    }
                    lastNanos = nanos
                }
                delay(FESTIVE_FRAME_GAP_MS)
            }
        }
    }

    return remember(host) {
        object : FloatState {
            override val floatValue: Float
                get() = if (shouldAnimateState.value) host.phase.floatValue else frozenPhase.floatValue
        }
    }
}

/**
 * Draped heirloom C9 glass Christmas string lights across the top edge of a surface.
 * - `dense = false` ([com.pixel.intelligentsearch.core.theme.ThemeMode.FESTIVE]): crisp braided cord with
 *   9 sculpted teardrop C9 glass bulbs and soft radial bokeh glow, preserving the user's own palette.
 * - `dense = true` ([com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON]): lush 3-swag
 *   evergreen pine garland with layered pine needle fronds, crimson berry accents, twin velvet ribbon bows
 *   at the swag peaks, and 13 sculpted glowing C9 bulbs.
 */
@Composable
fun FestiveStringLights(
    modifier: Modifier = Modifier,
    dense: Boolean = false,
    isPaused: Boolean = false
) {
    val phase = rememberFestivePhase(isPaused)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val heightDp = if (dense) 50.dp else 36.dp
    val garlandLayer = if (dense) rememberGraphicsLayer() else null
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp)
            .clearAndSetSemantics {}
            .drawWithCache {
                val w = size.width
                val h = size.height
                val swags = if (dense) 3 else 2
                val sag = if (dense) h * 0.44f else h * 0.42f
                val topY = h * 0.14f
                val swagW = (w + 8f) / swags

                val cordPath = Path().apply {
                    moveTo(-4f, topY)
                    for (i in 0 until swags) {
                        val x0 = -4f + i * swagW
                        val cx = x0 + swagW * 0.5f
                        val x1 = x0 + swagW
                        quadraticTo(cx, topY + sag * 2f, x1, topY)
                    }
                }

                // Sample helper for exact quadratic swag position + slope
                fun swagY(frac: Float): Float {
                    val local = (frac * swags) % 1f
                    return topY + 2f * local * (1f - local) * sag * 2f
                }

                fun swagSlopeDeg(frac: Float): Float {
                    val local = (frac * swags) % 1f
                    val dy = (1f - 2f * local) * 4f * sag
                    val dx = swagW
                    return (atan2(dy, dx) * (180.0 / PI)).toFloat() * 0.42f
                }

                val bulbCount = if (dense) 13 else 9
                val bulbXs = FloatArray(bulbCount)
                val bulbYs = FloatArray(bulbCount)
                val bulbTiltDeg = FloatArray(bulbCount)
                for (i in 0 until bulbCount) {
                    val frac = (i + 0.5f) / bulbCount
                    bulbXs[i] = w * frac
                    bulbYs[i] = swagY(frac)
                    bulbTiltDeg[i] = swagSlopeDeg(frac)
                }

                val bulbR = (if (dense) 4.4.dp else 3.8.dp).toPx()
                val haloR = bulbR * (if (dense) 4.2f else 3.4f)
                val bulbPath = createC9BulbPath(bulbR)
                val filamentPath = createC9BulbPath(bulbR * 0.48f)

                // Cached smooth radial bokeh brushes (zero allocations during draw)
                val bulbPalette = if (isDark) BULB_COLORS_DARK else BULB_COLORS_LIGHT
                val haloMul = if (isDark) 1f else 0.52f
                val radialHaloBrushes = Array(bulbPalette.size) { idx ->
                    val c = bulbPalette[idx]
                    Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to c.copy(alpha = (if (dense) 0.58f else 0.46f) * haloMul),
                            0.35f to c.copy(alpha = (if (dense) 0.24f else 0.18f) * haloMul),
                            1.0f to Color.Transparent
                        ),
                        center = Offset(0f, bulbR * 1.15f),
                        radius = haloR
                    )
                }
                val bulbRimStroke = if (isDark) null else Stroke(width = 0.65.dp.toPx(), join = StrokeJoin.Round)
                val filamentAlphaMul = if (isDark) 0.64f else 0.34f

                // Precompute pine needle fronds + berry positions for Tis the Season
                val frondCount = if (dense) 44 else 0
                val frondStartX = FloatArray(frondCount)
                val frondStartY = FloatArray(frondCount)
                val frondEndX = FloatArray(frondCount)
                val frondEndY = FloatArray(frondCount)
                val frondColorIdx = IntArray(frondCount)
                val frondLenPx = 6.5.dp.toPx()
                for (s in 0 until frondCount) {
                    val frac = (s + 0.5f) / frondCount
                    val sx = w * frac
                    val sy = swagY(frac)
                    val side = if (s % 2 == 0) 1f else -1f
                    val angleSpread = 0.55f + (s % 3) * 0.22f
                    val len = frondLenPx * (0.78f + (s % 4) * 0.12f)
                    frondStartX[s] = sx
                    frondStartY[s] = sy
                    frondEndX[s] = sx + side * len * 0.65f
                    frondEndY[s] = sy + (if (s % 5 == 0) -0.35f else 1f) * len * angleSpread
                    frondColorIdx[s] = s % 3
                }
                val frondColors = arrayOf(PINE_SHADOW, PINE_MID, PINE_LIGHT)
                val frondStrokeWidth = 1.8.dp.toPx()

                val cordColor = if (dense) PINE_SHADOW else if (isDark) Color(0xAA7F9E8F) else Color(0xAA3A5245)
                val cordStroke = Stroke(width = (if (dense) 4.4.dp else 1.7.dp).toPx(), cap = StrokeCap.Round)
                val garlandMidStroke = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
                val garlandFrostStroke = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round)
                val bowScale = (h * 0.025f).coerceIn(0.75f, 1.35f)
                val bowX1 = w / 3f
                val bowX2 = (w * 2f) / 3f
                val bowY = topY + 2.dp.toPx()
                val berryR = 1.7.dp.toPx()
                val berryOffsetY = 1.dp.toPx()
                val intW = ceil(w).toInt()
                val intH = ceil(h).toInt()
                var garlandRecorded = false

                onDrawBehind {
                    val t = phase.floatValue
                    if (dense) {
                        if (garlandLayer != null && intW > 0 && intH > 0) {
                            if (!garlandRecorded) {
                                garlandRecorded = true
                                garlandLayer.record(IntSize(intW, intH)) {
                                    // Layered evergreen pine garland: deep shadow spine + needle fronds + bright highlight
                                    drawPath(cordPath, color = PINE_SHADOW.copy(alpha = 0.96f), style = cordStroke)
                                    for (s in 0 until frondCount) {
                                        drawLine(
                                            color = frondColors[frondColorIdx[s]],
                                            start = Offset(frondStartX[s], frondStartY[s]),
                                            end = Offset(frondEndX[s], frondEndY[s]),
                                            strokeWidth = frondStrokeWidth,
                                            cap = StrokeCap.Round
                                        )
                                    }
                                    drawPath(cordPath, color = PINE_MID.copy(alpha = 0.85f), style = garlandMidStroke)
                                    drawPath(cordPath, color = PINE_FROST.copy(alpha = 0.45f), style = garlandFrostStroke)

                                    // Tiny glossy crimson berries nestled into the pine boughs
                                    for (b in 0 until 6) {
                                        val frac = (b + 0.5f) / 6f
                                        val bx = w * frac
                                        val by = swagY(frac) + berryOffsetY
                                        drawCircle(HOLLY_RED, radius = berryR, center = Offset(bx - berryR * 0.7f, by))
                                        drawCircle(HOLLY_RED_HI, radius = berryR * 0.9f, center = Offset(bx + berryR * 0.75f, by + berryR * 0.35f))
                                    }

                                    // Twin crimson velvet bows tied cleanly at the swag peaks
                                    drawVelvetBowAt(Offset(bowX1, bowY), bowScale)
                                    drawVelvetBowAt(Offset(bowX2, bowY), bowScale)
                                }
                            }
                            drawLayer(garlandLayer)
                        }
                    } else {
                        drawPath(cordPath, color = cordColor, style = cordStroke)
                    }

                    // Sculpted teardrop C9 bulbs with gentle breeze sway and smooth bokeh bloom
                    for (i in 0 until bulbCount) {
                        val bx = bulbXs[i]
                        val by = bulbYs[i]
                        val colorIdx = i % bulbPalette.size
                        val c = bulbPalette[colorIdx]
                        // Dual-wave heirloom twinkle: steady warm glow + soft alternating shimmer
                        val primaryWave = 0.5f + 0.5f * sin(t * 2.1f + i * 1.45f)
                        val shimmerWave = 0.5f + 0.5f * sin(t * 4.3f - i * 2.1f)
                        val brightness = 0.68f + 0.24f * primaryWave + 0.08f * shimmerWave
                        val swayDeg = bulbTiltDeg[i] + sin(t * 1.35f + i * 0.9f) * 3.2f

                        translate(left = bx, top = by) {
                            rotate(degrees = swayDeg, pivot = Offset.Zero) {
                                // Smooth radial bokeh halo
                                drawCircle(
                                    brush = radialHaloBrushes[colorIdx],
                                    radius = haloR * (0.90f + 0.14f * brightness),
                                    center = Offset(0f, bulbR * 1.15f),
                                    alpha = brightness
                                )
                                // Brass socket collar + highlight rim
                                drawRoundRect(
                                    color = BRASS_SOCKET,
                                    topLeft = Offset(-bulbR * 0.44f, -bulbR * 0.20f),
                                    size = Size(bulbR * 0.88f, bulbR * 0.62f),
                                    cornerRadius = CornerRadius(bulbR * 0.16f, bulbR * 0.16f)
                                )
                                drawLine(
                                    color = BRASS_RIM,
                                    start = Offset(-bulbR * 0.36f, bulbR * 0.28f),
                                    end = Offset(bulbR * 0.36f, bulbR * 0.28f),
                                    strokeWidth = (bulbR * 0.16f).coerceAtLeast(1f),
                                    cap = StrokeCap.Round
                                )
                                // Teardrop C9 glass body
                                drawPath(
                                    path = bulbPath,
                                    color = c.copy(alpha = (0.88f + 0.12f * brightness).coerceIn(0f, 1f))
                                )
                                if (bulbRimStroke != null) {
                                    drawPath(
                                        path = bulbPath,
                                        color = Color(0x38000000),
                                        style = bulbRimStroke
                                    )
                                }
                                // Incandescent inner filament glow
                                translate(left = 0f, top = bulbR * 0.48f) {
                                    drawPath(
                                        path = filamentPath,
                                        color = STAR_CORE.copy(alpha = filamentAlphaMul * brightness)
                                    )
                                }
                                // Crisp curved glass specular glint
                                drawCircle(
                                    color = Color.White.copy(alpha = 0.88f * brightness),
                                    radius = bulbR * 0.24f,
                                    center = Offset(-bulbR * 0.28f, bulbR * 0.92f)
                                )
                            }
                        }
                    }
                }
            }
    )
}

/**
 * Hand-crafted multi-tier sculpted Nordic spruce Christmas tree with shaded pine boughs, golden pearl
 * garlands, glossy 3D ornaments, crimson tree skirt, and radiant 8-point Bethlehem star topper.
 * - When [ornate] is true ([com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON]): adds
 *   soft snow pillows along the bough edges, brighter starlight aura, and miniature wrapped gifts at the base.
 * - When [onTap] is provided: tapping the tree triggers a Pixel haptic tick, a golden twinkle cascade
 *   down the ornaments, and invokes [onTap] with the tree's center in window coordinates.
 */
@Composable
fun FestiveChristmasTree(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    ornate: Boolean = false,
    isPaused: Boolean = false,
    onTap: ((Offset) -> Unit)? = null
) {
    var onScreen by remember { mutableStateOf(true) }
    val phase = rememberFestivePhase(isPaused || !onScreen)
    val view = LocalView.current
    val context = LocalContext.current
    var sparkleStartPhase by remember { mutableFloatStateOf(-10f) }
    var windowCenter by remember { mutableStateOf(Offset.Unspecified) }
    val staticTreeLayer = rememberGraphicsLayer()

    val visibilityMod = Modifier.onGloballyPositioned { coords ->
        val bounds = coords.boundsInWindow()
        onScreen = bounds.width > 0f && bounds.height > 0f
        if (onTap != null) windowCenter = bounds.center
    }
    val interactionMod = if (onTap != null) {
        visibilityMod.clickable(
            interactionSource = remember { MutableInteractionSource() },
            indication = null
        ) {
            sparkleStartPhase = phase.floatValue
            PixelHapticEngine.playButtonTap(context, view)
            if (windowCenter != Offset.Unspecified) onTap(windowCenter)
        }
    } else {
        visibilityMod
    }

    Spacer(
        modifier = modifier
            .size(size)
            .then(interactionMod)
            .clearAndSetSemantics {}
            .drawWithCache {
                val w = this.size.width
                val h = this.size.height
                val cx = w * 0.5f

                // 4 lush scalloped evergreen tiers (bottom -> top) with curved bough scallops
                fun scallopedTier(apexY: Float, baseY: Float, halfW: Float, drop: Float): Path = Path().apply {
                    val left = cx - halfW
                    val right = cx + halfW
                    moveTo(cx, apexY)
                    quadraticTo(cx - halfW * 0.45f, (apexY + baseY) * 0.54f, left, baseY)
                    // 3 gentle organic bough scallops along the bottom edge
                    val seg = (right - left) / 3f
                    quadraticTo(left + seg * 0.5f, baseY + drop, left + seg, baseY + drop * 0.18f)
                    quadraticTo(cx, baseY + drop * 1.15f, left + seg * 2f, baseY + drop * 0.18f)
                    quadraticTo(right - seg * 0.5f, baseY + drop, right, baseY)
                    quadraticTo(cx + halfW * 0.45f, (apexY + baseY) * 0.54f, cx, apexY)
                    close()
                }

                val tier1 = scallopedTier(h * 0.44f, h * 0.83f, w * 0.42f, h * 0.045f)
                val tier2 = scallopedTier(h * 0.30f, h * 0.67f, w * 0.36f, h * 0.042f)
                val tier3 = scallopedTier(h * 0.19f, h * 0.51f, w * 0.29f, h * 0.038f)
                val tier4 = scallopedTier(h * 0.11f, h * 0.36f, w * 0.21f, h * 0.032f)

                val tier1Brush = Brush.verticalGradient(listOf(PINE_MID, PINE_DARK, PINE_SHADOW), h * 0.44f, h * 0.88f)
                val tier2Brush = Brush.verticalGradient(listOf(PINE_LIGHT, PINE_MID, PINE_DARK), h * 0.30f, h * 0.72f)
                val tier3Brush = Brush.verticalGradient(listOf(PINE_LIGHT, PINE_MID, PINE_DARK), h * 0.19f, h * 0.55f)
                val tier4Brush = Brush.verticalGradient(listOf(PINE_FROST, PINE_LIGHT, PINE_MID), h * 0.11f, h * 0.40f)
                val trunkBrush = Brush.horizontalGradient(listOf(TRUNK_DARK, TRUNK_LIGHT, TRUNK_DARK), cx - w * 0.09f, cx + w * 0.09f)

                // Snow pillows perched on upper bough slopes in Tis the Season
                val snowCap4 = Path().apply {
                    moveTo(cx, h * 0.11f)
                    quadraticTo(cx - w * 0.10f, h * 0.20f, cx - w * 0.16f, h * 0.29f)
                    quadraticTo(cx - w * 0.04f, h * 0.26f, cx + w * 0.05f, h * 0.28f)
                    quadraticTo(cx + w * 0.12f, h * 0.23f, cx + w * 0.15f, h * 0.27f)
                    quadraticTo(cx + w * 0.08f, h * 0.18f, cx, h * 0.11f)
                    close()
                }
                val snowCap3 = Path().apply {
                    moveTo(cx - w * 0.25f, h * 0.49f)
                    quadraticTo(cx - w * 0.14f, h * 0.44f, cx - w * 0.05f, h * 0.49f)
                    quadraticTo(cx - w * 0.15f, h * 0.53f, cx - w * 0.25f, h * 0.49f)
                    close()
                }
                val snowCap2 = Path().apply {
                    moveTo(cx + w * 0.06f, h * 0.65f)
                    quadraticTo(cx + w * 0.20f, h * 0.60f, cx + w * 0.33f, h * 0.66f)
                    quadraticTo(cx + w * 0.20f, h * 0.70f, cx + w * 0.06f, h * 0.65f)
                    close()
                }
                val snowCap1 = Path().apply {
                    moveTo(cx - w * 0.38f, h * 0.81f)
                    quadraticTo(cx - w * 0.22f, h * 0.77f, cx - w * 0.10f, h * 0.82f)
                    quadraticTo(cx - w * 0.24f, h * 0.86f, cx - w * 0.38f, h * 0.81f)
                    close()
                }
                val snowBrush = Brush.verticalGradient(listOf(SNOW_PURE, SNOW_ICE_TINT), 0f, h)

                // Draped golden garlands across tiers
                val garland1 = Path().apply {
                    moveTo(cx - w * 0.17f, h * 0.33f)
                    quadraticTo(cx, h * 0.40f, cx + w * 0.19f, h * 0.34f)
                }
                val garland2 = Path().apply {
                    moveTo(cx - w * 0.27f, h * 0.50f)
                    quadraticTo(cx, h * 0.59f, cx + w * 0.28f, h * 0.51f)
                }
                val garland3 = Path().apply {
                    moveTo(cx - w * 0.35f, h * 0.72f)
                    quadraticTo(cx, h * 0.82f, cx + w * 0.36f, h * 0.73f)
                }

                val starCenter = Offset(cx, h * 0.095f)
                val starOuter = createFivePointStarPath(starCenter.x, starCenter.y, w * 0.125f, w * 0.048f)
                val starHaloBrush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to STAR_CORE.copy(alpha = if (ornate) 0.90f else 0.70f),
                        0.40f to STAR_GOLD.copy(alpha = if (ornate) 0.48f else 0.30f),
                        1.0f to Color.Transparent
                    ),
                    center = starCenter,
                    radius = w * (if (ornate) 0.26f else 0.19f)
                )

                val ornaments = arrayOf(
                    Offset(cx - w * 0.09f, h * 0.29f),
                    Offset(cx + w * 0.09f, h * 0.34f),
                    Offset(cx - w * 0.18f, h * 0.47f),
                    Offset(cx + w * 0.02f, h * 0.49f),
                    Offset(cx + w * 0.19f, h * 0.48f),
                    Offset(cx - w * 0.24f, h * 0.64f),
                    Offset(cx - w * 0.03f, h * 0.66f),
                    Offset(cx + w * 0.21f, h * 0.64f),
                    Offset(cx - w * 0.25f, h * 0.80f),
                    Offset(cx + w * 0.14f, h * 0.80f)
                )
                val ornamentR = (w * 0.044f).coerceAtLeast(1.8f)
                val garlandStroke = Stroke(width = (w * 0.025f).coerceAtLeast(1.1f), cap = StrokeCap.Round)
                val layerW = ceil(w).toInt().coerceAtLeast(1)
                val layerH = ceil(h).toInt().coerceAtLeast(1)
                // Record static skirt, trunk, spruce tiers, and snow caps once per size/ornate change so animated
                // twinkle frames blit a single GPU layer instead of re-rasterizing 10+ gradient vector paths.
                staticTreeLayer.record(size = IntSize(layerW, layerH)) {
                    drawOval(
                        color = RIBBON_SHADOW.copy(alpha = 0.88f),
                        topLeft = Offset(cx - w * 0.22f, h * 0.90f),
                        size = Size(w * 0.44f, h * 0.08f)
                    )
                    drawRoundRect(
                        brush = trunkBrush,
                        topLeft = Offset(cx - w * 0.075f, h * 0.83f),
                        size = Size(w * 0.15f, h * 0.12f),
                        cornerRadius = CornerRadius(w * 0.02f, w * 0.02f)
                    )
                    drawPath(tier1, brush = tier1Brush)
                    drawPath(tier2, brush = tier2Brush)
                    drawPath(tier3, brush = tier3Brush)
                    drawPath(tier4, brush = tier4Brush)
                    if (ornate) {
                        drawPath(snowCap1, brush = snowBrush, alpha = 0.86f)
                        drawPath(snowCap2, brush = snowBrush, alpha = 0.88f)
                        drawPath(snowCap3, brush = snowBrush, alpha = 0.90f)
                        drawPath(snowCap4, brush = snowBrush, alpha = 0.92f)
                    }
                }

                onDrawBehind {
                    val t = phase.floatValue
                    val burstElapsed = (t - sparkleStartPhase).let { if (it in 0f..1.4f) it else -1f }
                    val burstBoost = if (burstElapsed >= 0f) (1f - burstElapsed / 1.4f) else 0f

                    drawLayer(staticTreeLayer)

                    // Golden tinsel garlands
                    val garlandAlpha = (0.72f + 0.24f * burstBoost).coerceIn(0f, 1f)
                    drawPath(garland1, color = STAR_GOLD.copy(alpha = garlandAlpha), style = garlandStroke)
                    drawPath(garland2, color = STAR_GOLD.copy(alpha = garlandAlpha * 0.95f), style = garlandStroke)
                    drawPath(garland3, color = STAR_GOLD.copy(alpha = garlandAlpha * 0.90f), style = garlandStroke)

                    // 3D-shaded glowing ornaments
                    for (i in ornaments.indices) {
                        val pos = ornaments[i]
                        val wave = 0.5f + 0.5f * sin(t * 2.6f + i * 1.35f)
                        val boost = (wave + burstBoost * 0.85f).coerceIn(0f, 1f)
                        val color = BULB_COLORS_DARK[i % BULB_COLORS_DARK.size]
                        drawCircle(
                            color = color.copy(alpha = 0.34f * (0.55f + 0.45f * boost)),
                            radius = ornamentR * (1.85f + 0.45f * burstBoost),
                            center = pos
                        )
                        drawCircle(color = color, radius = ornamentR, center = pos)
                        // Specular crescent glint
                        drawCircle(
                            color = Color.White.copy(alpha = 0.82f),
                            radius = ornamentR * 0.32f,
                            center = Offset(pos.x - ornamentR * 0.28f, pos.y - ornamentR * 0.28f)
                        )
                    }

                    // Miniature wrapped Christmas gifts tucked at the base in Tis the Season
                    if (ornate) {
                        // Left crimson present with gold cross ribbon
                        val g1X = cx - w * 0.28f
                        val g1Y = h * 0.86f
                        val g1W = w * 0.16f
                        val g1H = h * 0.11f
                        drawRoundRect(
                            color = RIBBON_CRIMSON,
                            topLeft = Offset(g1X, g1Y),
                            size = Size(g1W, g1H),
                            cornerRadius = CornerRadius(w * 0.02f, w * 0.02f)
                        )
                        drawRect(STAR_GOLD, Offset(g1X + g1W * 0.42f, g1Y), Size(g1W * 0.16f, g1H))
                        drawRect(STAR_GOLD, Offset(g1X, g1Y + g1H * 0.40f), Size(g1W, g1H * 0.18f))

                        // Right winter-blue present with crimson ribbon
                        val g2X = cx + w * 0.13f
                        val g2Y = h * 0.875f
                        val g2W = w * 0.145f
                        val g2H = h * 0.095f
                        drawRoundRect(
                            color = Color(0xFF2D8EC7),
                            topLeft = Offset(g2X, g2Y),
                            size = Size(g2W, g2H),
                            cornerRadius = CornerRadius(w * 0.02f, w * 0.02f)
                        )
                        drawRect(RIBBON_HIGHLIGHT, Offset(g2X + g2W * 0.42f, g2Y), Size(g2W * 0.16f, g2H))
                        drawRect(RIBBON_HIGHLIGHT, Offset(g2X, g2Y + g2H * 0.40f), Size(g2W, g2H * 0.18f))
                    }

                    // Radiant Bethlehem star topper with soft glow & cross-flare
                    val starPulse = (0.76f + 0.24f * sin(t * 2.2f) + 0.35f * burstBoost).coerceIn(0f, 1.25f)
                    drawCircle(
                        brush = starHaloBrush,
                        radius = w * (if (ornate) 0.26f else 0.19f) * (0.92f + 0.12f * starPulse),
                        center = starCenter,
                        alpha = starPulse.coerceIn(0f, 1f)
                    )
                    // Crisp horizontal & vertical starlight twinkle rays
                    val rayLen = w * (if (ornate) 0.18f else 0.13f) * (0.85f + 0.20f * starPulse)
                    drawLine(
                        color = STAR_CORE.copy(alpha = 0.65f * starPulse.coerceIn(0f, 1f)),
                        start = Offset(starCenter.x - rayLen, starCenter.y),
                        end = Offset(starCenter.x + rayLen, starCenter.y),
                        strokeWidth = (w * 0.020f).coerceAtLeast(1f),
                        cap = StrokeCap.Round
                    )
                    drawLine(
                        color = STAR_CORE.copy(alpha = 0.65f * starPulse.coerceIn(0f, 1f)),
                        start = Offset(starCenter.x, starCenter.y - rayLen),
                        end = Offset(starCenter.x, starCenter.y + rayLen),
                        strokeWidth = (w * 0.020f).coerceAtLeast(1f),
                        cap = StrokeCap.Round
                    )
                    drawPath(starOuter, color = STAR_GOLD)
                    drawCircle(color = STAR_CORE, radius = w * 0.036f, center = starCenter)
                }
            }
    )
}

/**
 * Full-screen 3-layer cinematic winter snowfall for [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 * Combines far out-of-focus snow bokeh orbs, mid swaying snow flurries, and foreground slowly rotating
 * 6-branch dendritic ice crystals with subtle top-edge winter warmth — zero per-frame allocations.
 */
@Composable
fun FestiveSnowfallOverlay(
    modifier: Modifier = Modifier,
    isPaused: Boolean = false
) {
    val phase = rememberFestivePhase(isPaused)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Spacer(
        modifier = modifier
            .fillMaxSize()
            .clearAndSetSemantics {}
            .drawWithCache {
                val count = 48
                val baseX = FloatArray(count)
                val baseY = FloatArray(count)
                val speed = FloatArray(count)
                val radiusPx = FloatArray(count)
                val swayAmp = FloatArray(count)
                val swayFreq = FloatArray(count)
                val spinSpeed = FloatArray(count)
                // 0 = far bokeh orb, 1 = mid crisp flurry, 2 = foreground rotating dendritic crystal
                val layer = IntArray(count)

                for (i in 0 until count) {
                    baseX[i] = ((i * 0.6180339f + 0.09f) % 1f)
                    baseY[i] = ((i * 0.381966f + 0.05f) % 1f)
                    val kind = when {
                        i < 18 -> 0
                        i < 38 -> 1
                        else -> 2
                    }
                    layer[i] = kind
                    when (kind) {
                        0 -> {
                            speed[i] = 0.014f + (i % 4) * 0.004f
                            radiusPx[i] = ((3.4f + (i % 3) * 1.4f).dp).toPx()
                            swayAmp[i] = ((7f + (i % 3) * 4f).dp).toPx()
                            swayFreq[i] = 0.42f + (i % 3) * 0.14f
                            spinSpeed[i] = 0f
                        }
                        1 -> {
                            speed[i] = 0.026f + (i % 5) * 0.007f
                            radiusPx[i] = ((1.8f + (i % 3) * 0.85f).dp).toPx()
                            swayAmp[i] = ((11f + (i % 4) * 5f).dp).toPx()
                            swayFreq[i] = 0.65f + (i % 3) * 0.22f
                            spinSpeed[i] = 0f
                        }
                        else -> {
                            speed[i] = 0.036f + (i % 4) * 0.009f
                            radiusPx[i] = ((5.2f + (i % 3) * 1.6f).dp).toPx()
                            swayAmp[i] = ((16f + (i % 3) * 6f).dp).toPx()
                            swayFreq[i] = 0.78f + (i % 3) * 0.20f
                            spinSpeed[i] = (if (i % 2 == 0) 1f else -1f) * (18f + (i % 3) * 10f)
                        }
                    }
                }

                val snowFill = if (isDark) Color(0xFFF4FAFF) else Color(0xFFFFFFFF)
                val crystalStroke = if (isDark) Color(0xFFE6F6FF) else SNOW_LIGHT_MODE_EDGE
                val unitSnowflakePath = createUnitDendriticSnowflakePath()
                val crystalUnitStrokes = Array(3) { idx ->
                    val crystalR = ((5.2f + idx * 1.6f).dp).toPx()
                    Stroke(
                        width = (crystalR * 0.17f).coerceAtLeast(1.1f) / crystalR.coerceAtLeast(1f),
                        cap = StrokeCap.Round
                    )
                }
                val topGlowBrush = Brush.verticalGradient(
                    colorStops = if (isDark) {
                        arrayOf(
                            0.0f to Color(0x1FFFD166),
                            0.18f to Color(0x141F7A4C),
                            0.42f to Color.Transparent
                        )
                    } else {
                        arrayOf(
                            0.0f to Color(0x208AC8EB),
                            0.24f to Color.Transparent
                        )
                    },
                    startY = 0f,
                    endY = size.height.coerceAtLeast(1f)
                )

                onDrawBehind {
                    val w = size.width
                    val h = size.height
                    if (w <= 0f || h <= 0f) return@onDrawBehind
                    drawRect(brush = topGlowBrush)

                    val t = phase.floatValue
                    for (i in 0 until count) {
                        val yFrac = (baseY[i] + t * speed[i]) % 1f
                        val y = yFrac * (h + 32f) - 16f
                        val drift = sin(t * swayFreq[i] + i * 1.7f) + 0.35f * sin(t * swayFreq[i] * 2.1f + i)
                        val x = ((baseX[i] * w + drift * swayAmp[i]) % w + w) % w
                        val edgeFade = (yFrac / 0.10f).coerceIn(0f, 1f) * ((1f - yFrac) / 0.12f).coerceIn(0f, 1f)
                        val r = radiusPx[i]

                        when (layer[i]) {
                            0 -> {
                                // Far soft bokeh snow orb
                                val a = (if (isDark) 0.19f else 0.34f) * edgeFade
                                if (!isDark) {
                                    drawCircle(SNOW_LIGHT_MODE_EDGE.copy(alpha = a * 0.5f), radius = r * 1.15f, center = Offset(x, y))
                                }
                                drawCircle(snowFill.copy(alpha = a), radius = r, center = Offset(x, y))
                            }
                            1 -> {
                                // Mid crisp snow flurry
                                val a = (if (isDark) 0.64f else 0.80f) * edgeFade
                                if (!isDark) {
                                    drawCircle(SNOW_LIGHT_MODE_EDGE.copy(alpha = a * 0.55f), radius = r * 1.30f, center = Offset(x, y))
                                }
                                drawCircle(snowFill.copy(alpha = a), radius = r, center = Offset(x, y))
                            }
                            else -> {
                                // Foreground rotating 6-branch dendritic ice crystal drawn from a single pre-built unit Path
                                val a = (if (isDark) 0.72f else 0.82f) * edgeFade
                                val angle = (t * spinSpeed[i] + i * 37f) % 360f
                                translate(left = x, top = y) {
                                    rotate(degrees = angle, pivot = Offset.Zero) {
                                        scale(scaleX = r, scaleY = r, pivot = Offset.Zero) {
                                            drawPath(
                                                path = unitSnowflakePath,
                                                color = crystalStroke.copy(alpha = a),
                                                style = crystalUnitStrokes[i % 3]
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
    )
}

/**
 * Sculpted 3D frosted snowdrift blanket, delicate crystalline icicles, glowing micro fairy-lights,
 * and a holly + crimson velvet bow perched cleanly along the upper rim of the Search Bar pill in
 * [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 * Never rendered in [com.pixel.intelligentsearch.core.theme.ThemeMode.FESTIVE] so the user's search bar stays untouched.
 */
@Composable
fun FestiveSearchBarDecoration(
    modifier: Modifier = Modifier,
    isPaused: Boolean = false
) {
    val phase = rememberFestivePhase(isPaused)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .clearAndSetSemantics {}
            .drawWithCache {
                val w = size.width
                val h = size.height
                // Hug the flat top tangent of the full-capsule search pill so tapered snow corners
                // never overhang past the circular pill bevel.
                val left = w * 0.095f
                val right = w * 0.905f
                val span = right - left

                // Sculpted snow blanket curving softly downward onto the upper pill shoulders
                val snowPath = Path().apply {
                    moveTo(left, h * 0.48f)
                    cubicTo(left + span * 0.08f, h * 0.14f, left + span * 0.22f, h * 0.34f, left + span * 0.36f, h * 0.16f)
                    cubicTo(left + span * 0.50f, h * 0.04f, left + span * 0.64f, h * 0.34f, left + span * 0.78f, h * 0.16f)
                    cubicTo(left + span * 0.88f, h * 0.10f, left + span * 0.94f, h * 0.28f, right, h * 0.48f)
                    cubicTo(left + span * 0.86f, h * 0.62f, left + span * 0.74f, h * 0.48f, left + span * 0.60f, h * 0.62f)
                    cubicTo(left + span * 0.46f, h * 0.72f, left + span * 0.32f, h * 0.48f, left + span * 0.18f, h * 0.62f)
                    cubicTo(left + span * 0.10f, h * 0.66f, left + span * 0.04f, h * 0.56f, left, h * 0.48f)
                    close()
                }
                val snowBrush = Brush.verticalGradient(
                    colorStops = arrayOf(
                        0.0f to SNOW_PURE.copy(alpha = if (isDark) 0.96f else 0.99f),
                        0.72f to SNOW_ICE_TINT.copy(alpha = if (isDark) 0.92f else 0.96f),
                        1.0f to Color(0xFFBBDDF2).copy(alpha = if (isDark) 0.82f else 0.90f)
                    ),
                    startY = 0f,
                    endY = h * 0.74f
                )
                val snowOutline = if (isDark) Color(0x558BC9EB) else Color(0xAA5A8AA8)
                val snowOutlineStroke = Stroke(width = (if (isDark) 0.9.dp else 1.05.dp).toPx(), join = StrokeJoin.Round)
                val snowShadowOffsetY = 1.4.dp.toPx()
                val snowCloseShadowOffsetY = 0.7.dp.toPx()
                val shoulder = Offset(w * 0.125f, h * 0.52f)
                val bowCenter = Offset(w * 0.875f, h * 0.48f)
                val sprigScale = (h * 0.036f).coerceAtLeast(0.58f)

                // 6 delicate hanging crystal icicles beneath the snowdrift lip
                val icicleFracs = floatArrayOf(0.20f, 0.33f, 0.49f, 0.63f, 0.77f, 0.86f)
                val icicleLens = floatArrayOf(0.28f, 0.38f, 0.32f, 0.40f, 0.30f, 0.24f)
                val iciclePaths = Array(icicleFracs.size) { idx ->
                    val ix = left + span * icicleFracs[idx]
                    val top = h * 0.52f
                    val halfW = (2.1.dp).toPx() * (0.85f + (idx % 2) * 0.22f)
                    val tipY = top + h * icicleLens[idx]
                    Path().apply {
                        moveTo(ix - halfW, top)
                        lineTo(ix + halfW, top)
                        lineTo(ix, tipY)
                        close()
                    }
                }
                val icicleBrush = Brush.verticalGradient(
                    if (isDark) listOf(ICICLE_TOP, ICICLE_TIP) else listOf(Color(0xFFCDE7F9), Color(0xCC6EA5C9)),
                    h * 0.50f,
                    h * 0.96f
                )

                val bulbPalette = if (isDark) BULB_COLORS_DARK else BULB_COLORS_LIGHT
                val bulbRadius = 2.6.dp.toPx()
                val bulbHaloR = bulbRadius * 3.1f
                val haloMul = if (isDark) 1f else 0.56f
                val microHaloBrushes = Array(bulbPalette.size) { idx ->
                    val c = bulbPalette[idx]
                    Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to c.copy(alpha = 0.55f * haloMul),
                            0.45f to c.copy(alpha = 0.22f * haloMul),
                            1.0f to Color.Transparent
                        ),
                        center = Offset.Zero,
                        radius = bulbHaloR
                    )
                }

                onDrawBehind {
                    val t = phase.floatValue
                    // Hanging crystalline icicles behind the snow edge
                    for (idx in iciclePaths.indices) {
                        drawPath(iciclePaths[idx], brush = icicleBrush)
                    }
                    // Crisp subtle shadow beneath the snowdrift lip on light backgrounds so white snow separates cleanly.
                    if (!isDark) {
                        translate(left = 0f, top = snowShadowOffsetY) {
                            drawPath(snowPath, color = Color(0x2E1F4054))
                        }
                        translate(left = 0f, top = snowCloseShadowOffsetY) {
                            drawPath(snowPath, color = Color(0x22163345))
                        }
                    }
                    // 3D-shaded frosted snowdrift cap
                    drawPath(snowPath, brush = snowBrush)
                    drawPath(snowPath, color = snowOutline, style = snowOutlineStroke)

                    // 7 glowing micro fairy-lights spilling warm color onto the snow
                    val bulbCount = 7
                    for (i in 0 until bulbCount) {
                        val bx = w * (0.16f + i * (0.68f / (bulbCount - 1)))
                        val by = h * (if (i % 2 == 0) 0.40f else 0.30f)
                        val wave = 0.5f + 0.5f * sin(t * 2.4f + i * 1.3f)
                        val glow = 0.72f + 0.28f * wave
                        val cIdx = i % bulbPalette.size
                        translate(left = bx, top = by) {
                            drawCircle(brush = microHaloBrushes[cIdx], radius = bulbHaloR, center = Offset.Zero, alpha = glow)
                            drawCircle(color = bulbPalette[cIdx], radius = bulbRadius, center = Offset.Zero)
                            drawCircle(color = Color.White.copy(alpha = 0.85f), radius = bulbRadius * 0.32f, center = Offset(-bulbRadius * 0.25f, -bulbRadius * 0.25f))
                        }
                    }

                    // Holly sprig + miniature velvet bow nestled cleanly on the curved pill shoulders
                    drawHollySprigAt(shoulder, scaleFactor = sprigScale)
                    drawVelvetBowAt(bowCenter, scaleFactor = sprigScale * 0.78f)
                }
            }
    )
}

/**
 * Live Compose counterpart to [com.pixel.intelligentsearch.feature.widget.FestiveWidgetGarlandBitmap]
 * for the Widget Customization live preview in [com.pixel.intelligentsearch.core.theme.ThemeMode.FESTIVE]
 * and [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 */
@Composable
fun FestiveWidgetGarlandPreview(
    cornerRadiusDp: Float,
    modifier: Modifier = Modifier,
    isDarkPill: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f
) {
    val isDark = isDarkPill
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .clearAndSetSemantics {}
            .drawWithCache {
                val w = size.width
                val h = size.height
                val inset = (cornerRadiusDp * 0.52f).coerceIn(10f, 22f).dp.toPx()
                val leftX = inset
                val rightX = (w - inset).coerceAtLeast(leftX + 24.dp.toPx())
                val span = rightX - leftX
                val swags = 3
                val topY = 3.2.dp.toPx()
                val sag = 4.6.dp.toPx()
                val swagW = span / swags

                fun swagY(frac: Float): Float {
                    val local = (frac * swags) % 1f
                    return topY + 2f * local * (1f - local) * sag * 2f
                }

                fun swagTiltDeg(frac: Float): Float {
                    val local = (frac * swags) % 1f
                    val dy = (1f - 2f * local) * 4f * sag
                    return (atan2(dy, swagW) * (180.0 / PI)).toFloat() * 0.35f
                }

                val cordPath = Path().apply {
                    moveTo(leftX, topY)
                    for (i in 0 until swags) {
                        val x0 = leftX + i * swagW
                        quadraticTo(x0 + swagW * 0.5f, topY + sag * 2f, x0 + swagW, topY)
                    }
                }
                val bulbPalette = if (isDark) BULB_COLORS_DARK else BULB_COLORS_LIGHT
                val bulbR = 3.2.dp.toPx()
                val haloR = bulbR * 3.1f
                val bulbPath = createC9BulbPath(bulbR)
                val filamentPath = createC9BulbPath(bulbR * 0.45f)
                val haloMul = if (isDark) 1f else 0.52f
                val radialHaloBrushes = Array(bulbPalette.size) { idx ->
                    val c = bulbPalette[idx]
                    Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to c.copy(alpha = 0.58f * haloMul),
                            0.38f to c.copy(alpha = 0.24f * haloMul),
                            1.0f to Color.Transparent
                        ),
                        center = Offset(0f, bulbR * 1.18f),
                        radius = haloR
                    )
                }
                val bulbRimStroke = if (isDark) null else Stroke(width = 0.6.dp.toPx(), join = StrokeJoin.Round)
                val filamentAlpha = if (isDark) 0.66f else 0.34f
                val cordDark = Stroke(width = 3.4.dp.toPx(), cap = StrokeCap.Round)
                val cordMid = Stroke(width = 1.8.dp.toPx(), cap = StrokeCap.Round)
                val cordLight = Stroke(width = 0.85.dp.toPx(), cap = StrokeCap.Round)
                val frondStroke = 1.45.dp.toPx()
                val frondColors = arrayOf(PINE_SHADOW, PINE_MID, PINE_LIGHT)
                val bulbCount = 7
                val sprigScale = (h * 0.032f).coerceAtLeast(0.55f)

                onDrawBehind {
                    drawPath(cordPath, color = PINE_SHADOW, style = cordDark)
                    val frondCount = 32
                    for (i in 0 until frondCount) {
                        val frac = (i + 0.5f) / frondCount
                        val fx = leftX + span * frac
                        val fy = swagY(frac)
                        val dir = if (i % 2 == 0) 1f else -1f
                        val len = (4.2f + (i % 3) * 0.7f).dp.toPx()
                        drawLine(
                            color = frondColors[i % 3],
                            start = Offset(fx, fy),
                            end = Offset(fx + dir * len * 0.65f, fy + len * 0.85f),
                            strokeWidth = frondStroke,
                            cap = StrokeCap.Round
                        )
                    }
                    drawPath(cordPath, color = PINE_MID, style = cordMid)
                    drawPath(cordPath, color = if (isDark) Color(0xFF8BE5B3) else PINE_FROST, style = cordLight)

                    for (i in 0 until bulbCount) {
                        val frac = 0.08f + (i.toFloat() / (bulbCount - 1)) * 0.84f
                        val bx = leftX + span * frac
                        val by = swagY(frac)
                        val cIdx = i % bulbPalette.size
                        translate(left = bx, top = by) {
                            rotate(degrees = swagTiltDeg(frac), pivot = Offset.Zero) {
                                drawCircle(brush = radialHaloBrushes[cIdx], radius = haloR, center = Offset(0f, bulbR * 1.18f))
                                drawRoundRect(
                                    color = BRASS_SOCKET,
                                    topLeft = Offset(-bulbR * 0.44f, -bulbR * 0.16f),
                                    size = Size(bulbR * 0.88f, bulbR * 0.62f),
                                    cornerRadius = CornerRadius(bulbR * 0.15f, bulbR * 0.15f)
                                )
                                drawLine(
                                    color = BRASS_RIM,
                                    start = Offset(-bulbR * 0.34f, bulbR * 0.30f),
                                    end = Offset(bulbR * 0.34f, bulbR * 0.30f),
                                    strokeWidth = 0.75.dp.toPx(),
                                    cap = StrokeCap.Round
                                )
                                drawPath(bulbPath, color = bulbPalette[cIdx])
                                if (bulbRimStroke != null) {
                                    drawPath(bulbPath, color = Color(0x38000000), style = bulbRimStroke)
                                }
                                translate(left = 0f, top = bulbR * 0.46f) {
                                    drawPath(filamentPath, color = STAR_CORE.copy(alpha = filamentAlpha))
                                }
                                drawCircle(Color.White.copy(alpha = 0.88f), radius = bulbR * 0.24f, center = Offset(-bulbR * 0.28f, bulbR * 0.94f))
                            }
                        }
                    }

                    drawHollySprigAt(Offset(leftX + 6.dp.toPx(), topY + 2.6.dp.toPx()), scaleFactor = sprigScale)
                    drawVelvetBowAt(Offset(rightX - 6.dp.toPx(), topY + 2.6.dp.toPx()), scaleFactor = sprigScale * 0.95f)
                }
            }
    )
}

/** Crisp twin holly leaves + 3 glossy crimson berries for Discover cards and countdown pills in Tis the Season. */
@Composable
fun FestiveHollySprig(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp
) {
    Canvas(modifier = modifier.size(size).clearAndSetSemantics {}) {
        drawHollySprigAt(Offset(this.size.width * 0.5f, this.size.height * 0.5f), scaleFactor = this.size.minDimension / 24f)
    }
}

/** Friendly Christmas countdown copy for Discover & At a Glance in [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON]. */
fun christmasCountdownText(
    today: LocalDate = LocalDate.now(),
    region: String = Locale.getDefault().country.uppercase(Locale.ROOT)
): String {
    var target = OccasionCalendar.christmas(today.year, region)
    if (today.isAfter(target)) {
        target = OccasionCalendar.christmas(today.year + 1, region)
    }
    val days = ChronoUnit.DAYS.between(today, target)
    return when (days) {
        0L -> "Merry Christmas!"
        1L -> "Christmas Eve"
        else -> "$days days to Christmas"
    }
}

private fun createC9BulbPath(r: Float): Path = Path().apply {
    // Teardrop C9 glass silhouette hanging downward from socket at y = 0.28 * r
    moveTo(-r * 0.36f, r * 0.30f)
    cubicTo(-r * 1.05f, r * 0.80f, -r * 0.92f, r * 1.72f, 0f, r * 2.15f)
    cubicTo(r * 0.92f, r * 1.72f, r * 1.05f, r * 0.80f, r * 0.36f, r * 0.30f)
    close()
}

private val BOW_LEFT_TAIL_PATH = Path().apply {
    moveTo(-1f, 1.5f); lineTo(-6.5f, 10.5f); lineTo(-3.6f, 8.8f); lineTo(-1.5f, 11.2f); lineTo(0.5f, 2f); close()
}
private val BOW_RIGHT_TAIL_PATH = Path().apply {
    moveTo(1f, 1.5f); lineTo(6.5f, 10.5f); lineTo(3.6f, 8.8f); lineTo(1.5f, 11.2f); lineTo(-0.5f, 2f); close()
}
private val BOW_LEFT_LOOP_PATH = Path().apply {
    moveTo(0f, 0f)
    cubicTo(-5f, -6.5f, -11.5f, -2.5f, -9.5f, 2.2f)
    cubicTo(-7.5f, 5.2f, -2.5f, 2.5f, 0f, 0f)
    close()
}
private val BOW_RIGHT_LOOP_PATH = Path().apply {
    moveTo(0f, 0f)
    cubicTo(5f, -6.5f, 11.5f, -2.5f, 9.5f, 2.2f)
    cubicTo(7.5f, 5.2f, 2.5f, 2.5f, 0f, 0f)
    close()
}
private val HOLLY_LEFT_LEAF_PATH = Path().apply {
    moveTo(0f, 0f)
    cubicTo(-4.5f, -7.5f, -11.5f, -5.5f, -11.5f, 1f)
    cubicTo(-7.5f, 4.5f, -3f, 3f, 0f, 0f)
    close()
}
private val HOLLY_RIGHT_LEAF_PATH = Path().apply {
    moveTo(0f, 0f)
    cubicTo(4.5f, -7.5f, 11.5f, -5.5f, 11.5f, 1f)
    cubicTo(7.5f, 4.5f, 3f, 3f, 0f, 0f)
    close()
}

private fun DrawScope.drawVelvetBowAt(center: Offset, scaleFactor: Float) {
    translate(left = center.x, top = center.y) {
        scale(scaleX = scaleFactor, scaleY = scaleFactor, pivot = Offset.Zero) {
            drawPath(BOW_LEFT_TAIL_PATH, color = RIBBON_SHADOW)
            drawPath(BOW_RIGHT_TAIL_PATH, color = RIBBON_CRIMSON)
            drawPath(BOW_LEFT_LOOP_PATH, color = RIBBON_CRIMSON)
            drawPath(BOW_RIGHT_LOOP_PATH, color = RIBBON_CRIMSON)
            drawCircle(RIBBON_HIGHLIGHT.copy(alpha = 0.55f), radius = 1.6f, center = Offset(-5.2f, -1.2f))
            drawCircle(RIBBON_HIGHLIGHT.copy(alpha = 0.55f), radius = 1.6f, center = Offset(5.2f, -1.2f))
            drawCircle(RIBBON_SHADOW, radius = 2.4f, center = Offset.Zero)
            drawCircle(RIBBON_HIGHLIGHT, radius = 1.6f, center = Offset(-0.3f, -0.4f))
        }
    }
}

private fun DrawScope.drawHollySprigAt(center: Offset, scaleFactor: Float) {
    translate(left = center.x, top = center.y) {
        scale(scaleX = scaleFactor, scaleY = scaleFactor, pivot = Offset.Zero) {
            drawPath(HOLLY_LEFT_LEAF_PATH, color = PINE_DARK)
            drawPath(HOLLY_RIGHT_LEAF_PATH, color = PINE_MID)
            drawLine(PINE_FROST.copy(alpha = 0.55f), Offset.Zero, Offset(-8.5f, -1.2f), strokeWidth = 0.9f, cap = StrokeCap.Round)
            drawLine(PINE_FROST.copy(alpha = 0.55f), Offset.Zero, Offset(8.5f, -1.2f), strokeWidth = 0.9f, cap = StrokeCap.Round)
            val r = 2.5f
            drawCircle(color = HOLLY_RED, radius = r, center = Offset(-1.7f, 2.2f))
            drawCircle(color = HOLLY_RED_HI, radius = r * 0.92f, center = Offset(2.1f, 2.3f))
            drawCircle(color = HOLLY_RED, radius = r * 0.90f, center = Offset(0.1f, -0.7f))
            drawCircle(color = Color.White.copy(alpha = 0.78f), radius = r * 0.30f, center = Offset(-2.2f, 1.5f))
            drawCircle(color = Color.White.copy(alpha = 0.78f), radius = r * 0.28f, center = Offset(1.5f, 1.7f))
        }
    }
}

/** Unit-radius (r = 1) 6-branch crystalline dendritic snowflake path centered at the origin. */
private fun createUnitDendriticSnowflakePath(): Path = Path().apply {
    val branchPos = 0.58f
    val branchLen = 0.34f
    for (arm in 0 until 6) {
        val angle = arm * (PI / 3.0)
        val ca = cos(angle).toFloat()
        val sa = sin(angle).toFloat()
        moveTo(0f, 0f)
        lineTo(ca, sa)
        val bx = ca * branchPos
        val by = sa * branchPos
        val leftAng = angle - 0.65
        val rightAng = angle + 0.65
        moveTo(bx, by)
        lineTo(bx + cos(leftAng).toFloat() * branchLen, by + sin(leftAng).toFloat() * branchLen)
        moveTo(bx, by)
        lineTo(bx + cos(rightAng).toFloat() * branchLen, by + sin(rightAng).toFloat() * branchLen)
    }
    addOval(Rect(-0.04f, -0.04f, 0.04f, 0.04f))
}

private fun createFivePointStarPath(cx: Float, cy: Float, outerR: Float, innerR: Float): Path = Path().apply {
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) outerR else innerR
        val angle = -PI / 2.0 + i * (PI / 5.0)
        val x = cx + (cos(angle) * r).toFloat()
        val y = cy + (sin(angle) * r).toFloat()
        if (i == 0) moveTo(x, y) else lineTo(x, y)
    }
    close()
}
