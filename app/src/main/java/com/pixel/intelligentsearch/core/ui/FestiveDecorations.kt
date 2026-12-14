package com.pixel.intelligentsearch.core.ui

import android.os.Build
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
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.platform.LocalDensity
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
import kotlin.math.pow
import kotlin.math.sin

// Blown-glass fairy light palettes by NG Designs.
private val BULB_COLORS_DARK_FULL = arrayOf(
    Color(0xFFFFD772), // Champagne amber
    Color(0xFFFF3E52), // Classic ruby crimson
    Color(0xFFFFF0C2), // Candlelight pearl
    Color(0xFF2CE084), // Jewel holly emerald
    Color(0xFFFFC456)  // Warm honey gold
)

private val BULB_COLORS_DARK_SUBTLE = arrayOf(
    Color(0xFFFFE08A), // Warm champagne gold
    Color(0xFFFFF2CC), // Candlelight ivory
    Color(0xFFFFD468)  // Soft amber gold
)

// Deep saturated Murano glass jewel tones for light surfaces (all >= 4:1 on white/alabaster).
private val BULB_COLORS_LIGHT_FULL = arrayOf(
    Color(0xFFB86B00), // Burnished amber gold
    Color(0xFFC91C32), // Deep ruby crimson
    Color(0xFF0E7C47), // Jewel holly emerald
    Color(0xFF1467B3), // Deep winter sapphire
    Color(0xFF9E5A04)  // Warm antique bronze
)

private val BULB_COLORS_LIGHT_SUBTLE = arrayOf(
    Color(0xFFB86B00), // Burnished amber
    Color(0xFF9A5A04), // Antique gold
    Color(0xFFC47B10)  // Warm honey brass
)

private val SOCKET_DARK = Color(0xFF3B3022)
private val SOCKET_LIGHT = Color(0xFF4C3D2B)
private val SOCKET_RIM_DARK = Color(0xB8DAC086)
private val SOCKET_RIM_LIGHT = Color(0xC7B69862)
private val FILAMENT_CORE = Color(0xFFFFFEF5)

private val STAR_GOLD_DARK = Color(0xFFF4C553)
private val STAR_GOLD_LIGHT = Color(0xFFBC8010)

private const val FESTIVE_FRAME_GAP_MS = 32L

/**
 * Process-scoped per-[Lifecycle] ref-counted festive clock that drives all active festive composables in a
 * window from a single ~30fps coroutine rather than one 120Hz loop per composable.
 */
private object SharedFestiveClock {
    class Host {
        val phase: MutableFloatState = mutableFloatStateOf(3.4f)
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
 * Architectural blown-glass fairy string lights draped cleanly along the top edge of a surface.
 * - `dense = false` ([com.pixel.intelligentsearch.core.theme.ThemeMode.FESTIVE]): fine braided
 *   champagne-bronze wire with 7 monochromatic warm champagne-candlelight blown-glass bulbs so the
 *   user's wallpaper palette remains undisturbed.
 * - `dense = true` ([com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON]): graceful
 *   3-swag catenary with 11 multi-layer optical jewel blown-glass bulbs (champagne gold, ruby,
 *   emerald, candlelight) featuring wide inverse-square ambient glow, inner HDR corona, machined
 *   brass collar, tungsten filament core, and Fresnel specular catchlight.
 */
@Composable
fun FestiveStringLights(
    modifier: Modifier = Modifier,
    dense: Boolean = false,
    isPaused: Boolean = false
) {
    val phase = rememberFestivePhase(isPaused)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val heightDp = if (dense) 38.dp else 30.dp
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(heightDp)
            .clearAndSetSemantics {}
            .drawWithCache {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@drawWithCache onDrawBehind {}
                val swags = if (dense) 3 else 2
                val topY = h * 0.14f
                val sag = if (dense) h * 0.38f else h * 0.36f
                val swagW = (w + 8f) / swags

                val cordPath = Path().apply {
                    moveTo(-4f, topY)
                    for (i in 0 until swags) {
                        val x0 = -4f + i * swagW
                        quadraticTo(x0 + swagW * 0.5f, topY + sag * 2f, x0 + swagW, topY)
                    }
                }

                fun swagY(frac: Float): Float {
                    val local = (frac * swags) % 1f
                    return topY + 4f * local * (1f - local) * sag
                }

                fun swagSlopeDeg(frac: Float): Float {
                    val local = (frac * swags) % 1f
                    val dy = (1f - 2f * local) * 4f * sag
                    return (atan2(dy, swagW) * (180.0 / PI)).toFloat() * 0.30f
                }

                val bulbCount = if (dense) 11 else 7
                val bulbXs = FloatArray(bulbCount)
                val bulbYs = FloatArray(bulbCount)
                val bulbTiltDeg = FloatArray(bulbCount)
                for (i in 0 until bulbCount) {
                    val frac = (i + 0.5f) / bulbCount
                    bulbXs[i] = w * frac
                    bulbYs[i] = swagY(frac)
                    bulbTiltDeg[i] = swagSlopeDeg(frac)
                }

                val bulbScale = (if (dense) 0.94f else 0.84f) * density
                val bulbResources = OpticalBulbResources(
                    palette = when {
                        dense && isDark -> BULB_COLORS_DARK_FULL
                        dense -> BULB_COLORS_LIGHT_FULL
                        isDark -> BULB_COLORS_DARK_SUBTLE
                        else -> BULB_COLORS_LIGHT_SUBTLE
                    },
                    isDark = isDark,
                    unitPx = bulbScale
                )
                val cordColor = if (isDark) Color(0x57CABCA0) else Color(0x5C362E26)
                val cordStroke = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round)

                onDrawBehind {
                    val t = phase.floatValue
                    drawPath(cordPath, color = cordColor, style = cordStroke)
                    for (i in 0 until bulbCount) {
                        val slow = 0.5f + 0.5f * sin(t * 1.4f + i * 1.55f)
                        val brightness = (0.74f + 0.26f * slow).coerceIn(0f, 1.15f)
                        val swayDeg = bulbTiltDeg[i] + sin(t * 0.95f + i * 0.85f) * 1.9f
                        drawOpticalFairyBulb(
                            res = bulbResources,
                            x = bulbXs[i],
                            y = bulbYs[i],
                            tiltDeg = swayDeg,
                            colorIdx = i % bulbResources.palette.size,
                            brightness = brightness
                        )
                    }
                }
            }
    )
}

/**
 * Rotating 3D Helical Light Christmas Tree by **NG Designs**.
 *
 * Projects a perspective double-helix of luminous champagne-gold, ruby, and emerald glass light
 * pearls wrapped around a translucent Murano Fresnel glass cone core, topped with a 4-point
 * optical diffraction star. All coordinate and depth-sort buffers are allocated once in
 * [drawWithCache] so animation frames allocate zero objects.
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
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val view = LocalView.current
    val context = LocalContext.current
    var sparkleStartPhase by remember { mutableFloatStateOf(-10f) }
    var windowCenter by remember { mutableStateOf(Offset.Unspecified) }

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
                if (this.size.width <= 0f || this.size.height <= 0f) return@drawWithCache onDrawBehind {}
                val treeCache = HelicalTreeCache(
                    cx = this.size.width * 0.5f,
                    bottomY = this.size.height * 0.96f,
                    height = this.size.height * 0.90f,
                    isDark = isDark,
                    ornate = ornate
                )
                onDrawBehind {
                    val t = phase.floatValue
                    val burstElapsed = (t - sparkleStartPhase).let { if (it in 0f..1.4f) it else -1f }
                    val spinBoost = if (burstElapsed >= 0f) (1f - burstElapsed / 1.4f) else 0f
                    drawHelicalLightTree(treeCache, t, spinBoost)
                }
            }
    )
}

/**
 * Editorial atmospheric Nordic Cabin, layered snow-dusted Alpine Pines, and Hero 3D Helical Light
 * Tree diorama for the Discover (`TodayPage`) footer by **NG Designs**.
 *
 * Performance guarantee: ALL static layers (alpine mountain peaks, misty far treeline, valley fog,
 * rolling snowdrifts, winding snow path, painterly drooping conifers with volumetric snow pillows,
 * and 3/4-perspective dark cedar timber cabin with overhanging snow roof & stone chimney) are
 * recorded ONCE into a GPU [rememberGraphicsLayer]. Animated ticks blit that single GPU layer and
 * draw only the gentle hearth firelight pulse, 5 translucent chimney smoke wisps, and the rotating
 * 3D Helical Light Tree — pausing immediately when scrolled off-screen.
 */
@Composable
fun FestiveNordicCabinDiorama(
    modifier: Modifier = Modifier,
    height: Dp = 152.dp,
    isPaused: Boolean = false,
    onTreeTap: ((Offset) -> Unit)? = null
) {
    var onScreen by remember { mutableStateOf(true) }
    val phase = rememberFestivePhase(isPaused || !onScreen)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val view = LocalView.current
    val context = LocalContext.current
    val hostDensity = LocalDensity.current
    var sparkleStartPhase by remember { mutableFloatStateOf(-10f) }
    var treeWindowCenter by remember { mutableStateOf(Offset.Unspecified) }
    val staticSceneLayer = rememberGraphicsLayer()

    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(height)
            .onGloballyPositioned { coords ->
                val bounds = coords.boundsInWindow()
                onScreen = bounds.width > 0f && bounds.height > 0f
                if (bounds.width > 0f && bounds.height > 0f) {
                    treeWindowCenter = Offset(
                        x = bounds.left + bounds.width * 0.72f,
                        y = bounds.top + bounds.height * 0.58f
                    )
                }
            }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null
            ) {
                sparkleStartPhase = phase.floatValue
                PixelHapticEngine.playButtonTap(context, view)
                if (treeWindowCenter != Offset.Unspecified) onTreeTap?.invoke(treeWindowCenter)
            }
            .clearAndSetSemantics {}
            .drawWithCache {
                val w = size.width
                val h = size.height
                if (w <= 0f || h <= 0f) return@drawWithCache onDrawBehind {}
                val dp = density
                val intW = ceil(w).toInt().coerceAtLeast(1)
                val intH = ceil(h).toInt().coerceAtLeast(1)

                // Cabin anchor geometry shared between static GPU cache and animated hearth glow.
                val cabCx = w * 0.44f
                val cabBaseY = h * 0.85f
                val frontW = minOf(56f * dp, w * 0.165f).coerceAtLeast(12f * dp)
                val sideW = frontW * 0.42f
                val wallH = frontW * 0.56f
                val roofH = frontW * 0.46f
                val fLeft = cabCx - frontW * 0.58f
                val fRight = fLeft + frontW
                val sRight = fRight + sideW
                val wallTop = cabBaseY - wallH
                val ridgeX = (fLeft + fRight) * 0.5f
                val ridgeY = wallTop - roofH

                val chimX = ridgeX + frontW * 0.42f
                val chimTopY = ridgeY - 3f * dp

                val winW = frontW * 0.34f
                val winH = wallH * 0.48f
                val winX = fLeft + frontW * 0.12f
                val winY = wallTop + wallH * 0.24f

                val swX = fRight + sideW * 0.28f
                val swY = wallTop + wallH * 0.25f
                val swW = sideW * 0.44f
                val swH = wallH * 0.38f

                val doorW = frontW * 0.20f
                val doorH = wallH * 0.68f
                val doorX = fRight - frontW * 0.32f
                val doorY = cabBaseY - doorH
                val lanternPos = Offset(doorX - 3.4f * dp, doorY + 4.2f * dp)
                val loftPath = Path().apply {
                    val loftY = ridgeY + roofH * 0.42f
                    val half = 4.2f * dp
                    moveTo(ridgeX, loftY)
                    lineTo(ridgeX - half, loftY + 6.2f * dp)
                    lineTo(ridgeX + half, loftY + 6.2f * dp)
                    close()
                }

                // Record static backdrop ONCE into GPU GraphicsLayer using immutable hostDensity
                // (never passing LayoutNodeDrawScope as density, eliminating any density delegation cycle).
                staticSceneLayer.record(
                    density = hostDensity,
                    layoutDirection = layoutDirection,
                    size = IntSize(intW, intH)
                ) {
                    drawStaticNordicCabinBackdrop(
                        w = w,
                        h = h,
                        dp = dp,
                        isDark = isDark,
                        cabCx = cabCx,
                        cabBaseY = cabBaseY,
                        frontW = frontW,
                        sideW = sideW,
                        wallH = wallH,
                        roofH = roofH,
                        fLeft = fLeft,
                        fRight = fRight,
                        sRight = sRight,
                        wallTop = wallTop,
                        ridgeX = ridgeX,
                        ridgeY = ridgeY,
                        chimX = chimX,
                        chimTopY = chimTopY,
                        doorX = doorX,
                        doorY = doorY,
                        doorW = doorW,
                        doorH = doorH
                    )
                }

                // Cached animated brushes (zero per-frame allocations).
                val spillCenter = Offset(cabCx + 4f * dp, cabBaseY + 4f * dp)
                val spillRadius = (frontW * 1.80f).coerceAtLeast(1f)
                val spillBrush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFFFFD070).copy(alpha = if (isDark) 0.50f else 0.28f),
                        0.45f to Color(0xFFFFA03E).copy(alpha = if (isDark) 0.20f else 0.10f),
                        1.0f to Color.Transparent
                    ),
                    center = spillCenter,
                    radius = spillRadius
                )
                val winCenter = Offset(winX + winW * 0.5f, winY + winH * 0.5f)
                val winHaloR = (winW * 1.25f).coerceAtLeast(1f)
                val winHaloBrush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFFFFD06E).copy(alpha = if (isDark) 0.54f else 0.26f),
                        1.0f to Color.Transparent
                    ),
                    center = winCenter,
                    radius = winHaloR
                )
                val winFillBrush = Brush.verticalGradient(
                    colors = listOf(Color(0xFFFFC260), Color(0xFFFFE492), Color(0xFFFFF6C8)),
                    startY = winY,
                    endY = (winY + winH).coerceAtLeast(winY + 1f)
                )
                val lanternHaloR = (9f * dp).coerceAtLeast(1f)
                val lanternBrush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to Color(0xFFFFF2BC),
                        0.42f to Color(0x70FFBA52),
                        1.0f to Color.Transparent
                    ),
                    center = lanternPos,
                    radius = lanternHaloR
                )
                val smokeUnitBrush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to (if (isDark) Color(0xFFDCEDF8) else Color(0xFF8098AA)),
                        1.0f to Color.Transparent
                    ),
                    center = Offset.Zero,
                    radius = UNIT_RADIAL_PX
                )
                val frameColor = if (isDark) Color(0xFF1C1410) else Color(0xFF2E2018)
                val sillColor = if (isDark) Color(0xFFDCEEF8) else Color.White
                val winFrameStroke = Stroke(width = 1f * dp)
                val sideWinStroke = Stroke(width = 0.85f * dp)
                val smokeRisePx = 28f * dp
                val smokeDriftX = 11f * dp
                val smokeBaseR = 3.2f * dp
                val smokeGrowR = 8.2f * dp

                // Hero 3D Helical Light Tree standing beside the glowing Nordic cabin.
                val heroTree = HelicalTreeCache(
                    cx = w * 0.72f,
                    bottomY = h * 0.94f,
                    height = h * 0.72f,
                    isDark = isDark,
                    ornate = true
                )

                onDrawBehind {
                    val t = phase.floatValue
                    val burstElapsed = (t - sparkleStartPhase).let { if (it in 0f..1.4f) it else -1f }
                    val spinBoost = if (burstElapsed >= 0f) (1f - burstElapsed / 1.4f) else 0f
                    val firePulse = (0.90f + 0.08f * sin(t * 2.5f) + 0.03f * sin(t * 5.3f)).coerceIn(0.82f, 1.0f)

                    // 1. Single GPU blit for sky, mountains, pines, snowdrifts, and cabin shell.
                    drawLayer(staticSceneLayer)

                    // 2. Warm hearth firelight spill across the snowbank in front of the cabin.
                    scale(scaleX = 1f, scaleY = 0.48f, pivot = spillCenter) {
                        drawCircle(brush = spillBrush, radius = spillRadius, center = spillCenter, alpha = firePulse)
                    }

                    // 3. Silky translucent chimney smoke wisps (5 wisps, zero allocations via unit brush scaling).
                    for (s in 0 until 5) {
                        val p = ((t * 0.15f + s * 0.20f) % 1f)
                        val sx = chimX + sin(t * 0.7f + s * 1.6f) * 2.4f * dp + p * smokeDriftX
                        val sy = chimTopY - p * smokeRisePx
                        val sr = smokeBaseR + p * smokeGrowR
                        val sa = sin(p * PI.toFloat()) * (if (isDark) 0.16f else 0.18f)
                        if (sa > 0.01f) {
                            val sc = sr / UNIT_RADIAL_PX
                            translate(left = sx, top = sy) {
                                scale(scaleX = sc, scaleY = sc, pivot = Offset.Zero) {
                                    drawCircle(brush = smokeUnitBrush, radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = sa)
                                }
                            }
                        }
                    }

                    // 4. Warm flickering hearth windows & porch sconce lantern.
                    drawRoundRect(
                        color = Color(0xFFFFC866).copy(alpha = 0.88f * firePulse),
                        topLeft = Offset(swX, swY),
                        size = Size(swW, swH),
                        cornerRadius = CornerRadius(1.2f * dp, 1.2f * dp)
                    )
                    drawRoundRect(
                        color = frameColor,
                        topLeft = Offset(swX, swY),
                        size = Size(swW, swH),
                        cornerRadius = CornerRadius(1.2f * dp, 1.2f * dp),
                        style = sideWinStroke
                    )

                    drawCircle(brush = winHaloBrush, radius = winHaloR, center = winCenter, alpha = firePulse)
                    drawRoundRect(
                        brush = winFillBrush,
                        topLeft = Offset(winX, winY),
                        size = Size(winW, winH),
                        cornerRadius = CornerRadius(1.5f * dp, 1.5f * dp),
                        alpha = firePulse
                    )
                    drawRoundRect(
                        color = frameColor,
                        topLeft = Offset(winX, winY),
                        size = Size(winW, winH),
                        cornerRadius = CornerRadius(1.5f * dp, 1.5f * dp),
                        style = winFrameStroke
                    )
                    drawLine(frameColor, Offset(winX + winW * 0.5f, winY), Offset(winX + winW * 0.5f, winY + winH), strokeWidth = 1f * dp)
                    drawLine(frameColor, Offset(winX, winY + winH * 0.52f), Offset(winX + winW, winY + winH * 0.52f), strokeWidth = 1f * dp)
                    drawRoundRect(
                        color = sillColor,
                        topLeft = Offset(winX - 1.2f * dp, winY + winH - 0.5f * dp),
                        size = Size(winW + 2.4f * dp, 2.0f * dp),
                        cornerRadius = CornerRadius(1f * dp, 1f * dp)
                    )

                    // Door upper light pane + attic loft window + porch sconce lantern
                    drawRoundRect(
                        color = Color(0xFFFFD680).copy(alpha = 0.88f * firePulse),
                        topLeft = Offset(doorX + 1.8f * dp, doorY + 2.2f * dp),
                        size = Size((doorW - 3.6f * dp).coerceAtLeast(1f), doorH * 0.34f),
                        cornerRadius = CornerRadius(1f * dp, 1f * dp)
                    )
                    drawPath(loftPath, color = Color(0xFFFFD47C).copy(alpha = 0.84f * firePulse))
                    drawCircle(brush = lanternBrush, radius = lanternHaloR, center = lanternPos, alpha = firePulse)
                    drawCircle(color = Color(0xFFFFF7DC), radius = 1.15f * dp, center = lanternPos)

                    // 5. Hero 3D Helical Light Christmas Tree standing luminous beside the cabin!
                    drawHelicalLightTree(heroTree, t, spinBoost)
                }
            }
    )
}

/**
 * Full-screen volumetric Polar Aurora + 4-layer optically calibrated snowfall for
 * [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 *
 * - Android 13+ (API 33+): single pooled AGSL `RuntimeShader` ([AGSL_FESTIVE_SNOW_AURORA]) outputting
 *   premultiplied RGBA directly via `ShaderBrush` (zero Compose recompositions, zero offscreen
 *   `RenderEffect` copies, translucent over live wallpapers).
 * - Android 12 (API 31–32): zero-allocation soft radial-gradient Canvas snowfall with subtle aurora
 *   top veil (no stick-figure snowflake paths, no giant blurry blobs, no gusts).
 */
@Composable
fun FestiveSnowfallOverlay(
    modifier: Modifier = Modifier,
    isPaused: Boolean = false
) {
    val phase = rememberFestivePhase(isPaused)
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val pooledShader = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        rememberPooledRuntimeShader(FestiveShaderPools.snowAuroraPool)
    } else {
        null
    }

    Spacer(
        modifier = modifier
            .fillMaxSize()
            .clearAndSetSemantics {}
            .drawWithCache {
                if (size.width <= 0f || size.height <= 0f) return@drawWithCache onDrawBehind {}
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && pooledShader != null) {
                    val w = size.width.coerceAtLeast(1f)
                    val h = size.height.coerceAtLeast(1f)
                    pooledShader.shader.setFloatUniform("uRes", w, h)
                    pooledShader.shader.setFloatUniform("uDp", density)
                    pooledShader.shader.setFloatUniform("uDark", if (isDark) 1f else 0f)
                    onDrawBehind {
                        pooledShader.shader.setFloatUniform("uTime", phase.floatValue)
                        drawRect(brush = pooledShader.brush)
                    }
                } else {
                    // API 31-32 fallback: 78 calibrated soft radial flakes (zero allocations in draw).
                    val count = 78
                    val x0 = FloatArray(count)
                    val y0 = FloatArray(count)
                    val vy = FloatArray(count)
                    val rad = FloatArray(count)
                    val amp = FloatArray(count)
                    val freq = FloatArray(count)
                    val baseAlpha = FloatArray(count)
                    for (i in 0 until count) {
                        val h1 = halton(i + 17, 2)
                        val h2 = halton(i + 17, 3)
                        val h3 = halton(i + 17, 5)
                        val depth = when {
                            i < 34 -> 0
                            i < 66 -> 1
                            else -> 2
                        }
                        x0[i] = h1
                        y0[i] = h2
                        vy[i] = when (depth) {
                            0 -> 0.032f + h3 * 0.015f
                            1 -> 0.056f + h3 * 0.022f
                            else -> 0.088f + h3 * 0.028f
                        }
                        rad[i] = when (depth) {
                            0 -> (1.1f + h3 * 0.45f).dp.toPx()
                            1 -> (1.7f + h3 * 0.65f).dp.toPx()
                            else -> (2.7f + h3 * 0.90f).dp.toPx()
                        }
                        amp[i] = when (depth) {
                            0 -> 4.dp.toPx()
                            1 -> 7.dp.toPx()
                            else -> 11.dp.toPx()
                        }
                        freq[i] = 0.42f + h3 * 0.34f
                        baseAlpha[i] = when (depth) {
                            0 -> 0.32f + h3 * 0.20f
                            1 -> 0.56f + h3 * 0.24f
                            else -> 0.46f + h3 * 0.16f
                        }
                    }
                    val topMistBrush = Brush.verticalGradient(
                        colorStops = if (isDark) {
                            arrayOf(
                                0.0f to Color(0x281FB876),
                                0.16f to Color(0x16F4C553),
                                0.36f to Color.Transparent
                            )
                        } else {
                            arrayOf(
                                0.0f to Color(0x52B5D1E6),
                                0.38f to Color.Transparent
                            )
                        },
                        startY = 0f,
                        endY = size.height.coerceAtLeast(1f)
                    )
                    val darkFlakeBrush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color(0xFFF6FBFF),
                            0.48f to Color(0x88DCEEFF),
                            1.0f to Color.Transparent
                        ),
                        center = Offset.Zero,
                        radius = UNIT_RADIAL_PX
                    )
                    val lightSkyFlakeBrush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White,
                            0.52f to Color(0x88FFFFFF),
                            1.0f to Color.Transparent
                        ),
                        center = Offset.Zero,
                        radius = UNIT_RADIAL_PX
                    )
                    val lightGroundFlakeBrush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color(0xFF729BC0),
                            0.50f to Color(0x55729BC0),
                            1.0f to Color.Transparent
                        ),
                        center = Offset.Zero,
                        radius = UNIT_RADIAL_PX
                    )

                    onDrawBehind {
                        val w = size.width
                        val h = size.height
                        if (w <= 0f || h <= 0f) return@onDrawBehind
                        drawRect(brush = topMistBrush)
                        val t = phase.floatValue
                        for (i in 0 until count) {
                            val yFrac = (y0[i] + t * vy[i]) % 1f
                            val y = yFrac * (h + 24f) - 12f
                            val drift = sin(t * freq[i] + i * 1.7f) * amp[i] + t * vy[i] * w * 0.12f
                            val x = ((x0[i] * w + drift) % w + w) % w
                            val edge = (yFrac / 0.07f).coerceIn(0f, 1f) * ((1f - yFrac) / 0.10f).coerceIn(0f, 1f)
                            val a = baseAlpha[i] * edge
                            if (a <= 0.01f) continue
                            val r = rad[i]
                            val brush = when {
                                isDark -> darkFlakeBrush
                                yFrac < 0.34f -> lightSkyFlakeBrush
                                else -> lightGroundFlakeBrush
                            }
                            val alphaScaled = if (isDark || yFrac < 0.34f) a else a * 0.52f
                            val sc = r / UNIT_RADIAL_PX
                            translate(left = x, top = y) {
                                scale(scaleX = sc, scaleY = sc, pivot = Offset.Zero) {
                                    drawCircle(brush = brush, radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = alphaScaled)
                                }
                            }
                        }
                    }
                }
            }
    )
}

/**
 * Applies the optical winter glass Fresnel rim, silky curved-shoulder chilled-glass sheen, and live
 * overhead fairy-light caustic reflections directly inside the clipped Search Bar pill in
 * [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 *
 * Does not touch the frozen Gemini bar plate shader; composites premultiplied optical lighting
 * cleanly over the pill surface (zero snow blobs, zero Voronoi noise, zero cold-start overhead
 * when [enabled] is false).
 */
fun Modifier.festiveOpticalGlassRim(
    enabled: Boolean,
    cornerRadius: () -> Dp,
    isPaused: Boolean = false
): Modifier {
    if (!enabled) return this
    return composed {
        val phase = rememberFestivePhase(isPaused)
        val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
        val pooled = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            rememberPooledRuntimeShader(FestiveShaderPools.barGlassPool)
        } else {
            null
        }
        drawWithCache {
            val w = size.width
            val h = size.height
            if (w <= 0f || h <= 0f) return@drawWithCache onDrawBehind {}
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && pooled != null) {
                pooled.shader.setFloatUniform("uRes", w, h)
                pooled.shader.setFloatUniform("uDp", density)
                pooled.shader.setFloatUniform("uDark", if (isDark) 1f else 0f)
                onDrawBehind {
                    val radPx = cornerRadius().toPx().coerceAtMost(minOf(w, h) * 0.5f)
                    pooled.shader.setFloatUniform("uRadius", radPx)
                    pooled.shader.setFloatUniform("uTime", phase.floatValue)
                    drawRoundRect(
                        brush = pooled.brush,
                        cornerRadius = CornerRadius(radPx, radPx)
                    )
                }
            } else {
                // API 31-32 fallback: silky top bezel specular + subtle champagne-crystal rim hairline.
                val rimBrush = Brush.verticalGradient(
                    colors = if (isDark) {
                        listOf(Color(0x8FF6E0A8), Color(0x2E8CB4A2))
                    } else {
                        listOf(Color(0x75C49A48), Color(0x3D809C94))
                    },
                    startY = 0f,
                    endY = h
                )
                val crownSheen = Brush.verticalGradient(
                    colorStops = if (isDark) {
                        arrayOf(0.0f to Color(0x36FFD678), 0.34f to Color.Transparent)
                    } else {
                        arrayOf(0.0f to Color(0x20D49824), 0.30f to Color.Transparent)
                    },
                    startY = 0f,
                    endY = h
                )
                val stroke = Stroke(width = 1.1.dp.toPx())
                onDrawBehind {
                    val radPx = cornerRadius().toPx().coerceAtMost(minOf(w, h) * 0.5f)
                    val cr = CornerRadius(radPx, radPx)
                    drawRoundRect(brush = crownSheen, cornerRadius = cr)
                    drawRoundRect(brush = rimBrush, cornerRadius = cr, style = stroke)
                }
            }
        }
    }
}

/**
 * Legacy search-bar top overlay slot kept source-compatible; optical winter glass treatment now lives
 * cleanly inside the clipped search pill via [Modifier.festiveOpticalGlassRim].
 */
@Composable
fun FestiveSearchBarDecoration(
    modifier: Modifier = Modifier,
    isPaused: Boolean = false
) {
    // Intentionally empty: replaced by Modifier.festiveOpticalGlassRim inside OverlaySearchBar
    // so there are no cartoon snow blobs overhanging the search bar.
    Spacer(modifier = modifier.size(0.dp).clearAndSetSemantics {})
}

/**
 * Live Compose counterpart to [com.pixel.intelligentsearch.feature.widget.FestiveWidgetGarlandBitmap]
 * for the Widget Customization live preview in [com.pixel.intelligentsearch.core.theme.ThemeMode.FESTIVE]
 * and [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 *
 * Renders the exact 2-arch fine champagne-bronze catenary wire + 4-layer optical blown-glass fairy
 * bulbs cleanly inside the upper 22dp crown above all widget icons.
 */
@Composable
fun FestiveWidgetGarlandPreview(
    cornerRadiusDp: Float,
    modifier: Modifier = Modifier,
    isDarkPill: Boolean = MaterialTheme.colorScheme.surface.luminance() < 0.5f,
    ornate: Boolean = true
) {
    val isDark = isDarkPill
    Spacer(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .clearAndSetSemantics {}
            .drawWithCache {
                val w = size.width
                if (w <= 0f || size.height <= 0f) return@drawWithCache onDrawBehind {}
                val inset = (cornerRadiusDp * 0.62f).coerceIn(14f, 22f).dp.toPx()
                val leftX = inset
                val rightX = (w - inset).coerceAtLeast(leftX + 24.dp.toPx())
                val span = rightX - leftX
                val swags = 2
                val swagW = span / swags
                val anchorY = 2.0.dp.toPx()
                val sag = 6.8.dp.toPx()

                fun arcY(f: Float): Float {
                    val local = (f * swags) % 1f
                    return anchorY + 4f * local * (1f - local) * sag
                }

                fun arcSlopeDeg(f: Float): Float {
                    val local = (f * swags) % 1f
                    val dy = (1f - 2f * local) * 4f * sag
                    return (atan2(dy, swagW) * (180.0 / PI)).toFloat() * 0.26f
                }

                val cordPath = Path().apply {
                    moveTo(leftX, anchorY)
                    for (i in 0 until swags) {
                        val x0 = leftX + i * swagW
                        quadraticTo(x0 + swagW * 0.5f, anchorY + sag * 2f, x0 + swagW, anchorY)
                    }
                }

                val rimBrush = if (ornate) {
                    Brush.horizontalGradient(
                        colorStops = arrayOf(
                            0.0f to Color.Transparent,
                            0.25f to (if (isDark) Color(0x70F4C553) else Color(0x57B07814)),
                            0.50f to (if (isDark) Color(0x9EFFF6D6) else Color(0x47BA1C2C)),
                            0.75f to (if (isDark) Color(0x70F4C553) else Color(0x57B07814)),
                            1.0f to Color.Transparent
                        ),
                        startX = leftX,
                        endX = rightX
                    )
                } else {
                    null
                }
                val cordColor = if (isDark) Color(0x70DAC8A2) else Color(0x663E3226)
                val cordStroke = Stroke(width = 1.15.dp.toPx(), cap = StrokeCap.Round)

                val palette = when {
                    ornate && isDark -> BULB_COLORS_DARK_FULL
                    ornate -> BULB_COLORS_LIGHT_FULL
                    isDark -> BULB_COLORS_DARK_SUBTLE
                    else -> BULB_COLORS_LIGHT_SUBTLE
                }
                val bulbResources = OpticalBulbResources(
                    palette = palette,
                    isDark = isDark,
                    unitPx = 0.78f * density
                )
                val perSwag = if (ornate) 4 else 3
                val bulbCount = perSwag * swags
                val bulbXs = FloatArray(bulbCount)
                val bulbYs = FloatArray(bulbCount)
                val bulbTilts = FloatArray(bulbCount)
                for (i in 0 until bulbCount) {
                    val swagIdx = i / perSwag
                    val localIdx = i % perSwag
                    val localF = 0.16f + (localIdx.toFloat() / (perSwag - 1)) * 0.68f
                    val f = (swagIdx + localF) / swags
                    bulbXs[i] = leftX + span * f
                    bulbYs[i] = arcY(f)
                    bulbTilts[i] = arcSlopeDeg(f)
                }
                val rimHeightPx = 1.35.dp.toPx()

                onDrawBehind {
                    if (rimBrush != null) {
                        drawRect(brush = rimBrush, topLeft = Offset(leftX, 0f), size = Size(span, rimHeightPx))
                    }
                    drawPath(cordPath, color = cordColor, style = cordStroke)
                    for (i in 0 until bulbCount) {
                        drawOpticalFairyBulb(
                            res = bulbResources,
                            x = bulbXs[i],
                            y = bulbYs[i],
                            tiltDeg = bulbTilts[i],
                            colorIdx = i % palette.size,
                            brightness = 0.94f
                        )
                    }
                }
            }
    )
}

/**
 * Sculpted 4-point optical holiday star emblem for Discover countdown chips in
 * [com.pixel.intelligentsearch.core.theme.ThemeMode.TIS_THE_SEASON].
 */
@Composable
fun FestiveHollySprig(
    modifier: Modifier = Modifier,
    size: Dp = 22.dp
) {
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    Canvas(modifier = modifier.size(size).clearAndSetSemantics {}) {
        if (this.size.minDimension <= 0f) return@Canvas
        val cx = this.size.width * 0.5f
        val cy = this.size.height * 0.5f
        val outer = this.size.minDimension * 0.44f
        val inner = outer * 0.30f
        val starPath = Path().apply {
            moveTo(cx, cy - outer)
            quadraticTo(cx + inner * 0.4f, cy - inner * 0.4f, cx + outer, cy)
            quadraticTo(cx + inner * 0.4f, cy + inner * 0.4f, cx, cy + outer)
            quadraticTo(cx - inner * 0.4f, cy + inner * 0.4f, cx - outer, cy)
            quadraticTo(cx - inner * 0.4f, cy - inner * 0.4f, cx, cy - outer)
            close()
        }
        val starColor = if (isDark) STAR_GOLD_DARK else Color(0xFFB41926)
        drawCircle(
            color = starColor.copy(alpha = if (isDark) 0.24f else 0.14f),
            radius = outer * 1.05f,
            center = Offset(cx, cy)
        )
        drawPath(starPath, color = starColor)
        drawCircle(
            color = if (isDark) FILAMENT_CORE else Color(0xFFFFE5A3),
            radius = outer * 0.18f,
            center = Offset(cx, cy)
        )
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

// -----------------------------------------------------------------------------------------------
// Shared Zero-Allocation Rendering Primitives (Optical Fairy Bulb, 3D Helical Tree, Nordic Cabin)
// -----------------------------------------------------------------------------------------------

private class OpticalBulbResources(
    val palette: Array<Color>,
    val isDark: Boolean,
    val unitPx: Float
) {
    val wideRadius = (if (isDark) 26f else 15f) * unitPx
    val tightRadius = (if (isDark) 10f else 6.5f) * unitPx
    val bulbCenterY = 6.0f * unitPx
    val bulbPath = Path().apply {
        moveTo(-1.35f * unitPx, 2.3f * unitPx)
        cubicTo(-3.45f * unitPx, 4.2f * unitPx, -3.15f * unitPx, 8.2f * unitPx, 0f, 9.7f * unitPx)
        cubicTo(3.15f * unitPx, 8.2f * unitPx, 3.45f * unitPx, 4.2f * unitPx, 1.35f * unitPx, 2.3f * unitPx)
        close()
    }
    val wideHalos = Array(palette.size) { idx ->
        val c = palette[idx]
        val base = if (isDark) 0.28f else 0.13f
        Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to c.copy(alpha = base),
                0.34f to c.copy(alpha = base * 0.42f),
                0.68f to c.copy(alpha = base * 0.10f),
                1.0f to Color.Transparent
            ),
            center = Offset(0f, bulbCenterY),
            radius = wideRadius
        )
    }
    val tightCoronas = Array(palette.size) { idx ->
        val c = palette[idx]
        val base = if (isDark) 0.50f else 0.24f
        Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to (if (isDark) Color(0xFFFFFAE8) else c).copy(alpha = base),
                0.45f to c.copy(alpha = base * 0.55f),
                1.0f to Color.Transparent
            ),
            center = Offset(0f, bulbCenterY),
            radius = tightRadius
        )
    }
    val glassShells = Array(palette.size) { idx ->
        val c = palette[idx]
        Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to Color.White,
                0.28f to (if (isDark) Color(0xFFFFF5D6) else Color(0xFFFFEDC2)),
                0.65f to c,
                1.0f to c.copy(alpha = if (isDark) 0.58f else 0.96f)
            ),
            center = Offset(-0.75f * unitPx, 5.2f * unitPx),
            radius = 4.4f * unitPx
        )
    }
    val rimColor = if (isDark) Color(0x47FFFAEC) else Color(0x381C140E)
    val rimStroke = Stroke(width = (0.6f * unitPx).coerceAtLeast(0.75f))
    val socketColor = if (isDark) SOCKET_DARK else SOCKET_LIGHT
    val socketRimColor = if (isDark) SOCKET_RIM_DARK else SOCKET_RIM_LIGHT
    val filamentWidth = (1.05f * unitPx).coerceAtLeast(1f)
}

private fun DrawScope.drawOpticalFairyBulb(
    res: OpticalBulbResources,
    x: Float,
    y: Float,
    tiltDeg: Float,
    colorIdx: Int,
    brightness: Float
) {
    val u = res.unitPx
    val b = brightness.coerceIn(0f, 1.2f)
    translate(left = x, top = y) {
        rotate(degrees = tiltDeg, pivot = Offset.Zero) {
            drawCircle(
                brush = res.wideHalos[colorIdx],
                radius = res.wideRadius,
                center = Offset(0f, res.bulbCenterY),
                alpha = b.coerceAtMost(1f)
            )
            drawCircle(
                brush = res.tightCoronas[colorIdx],
                radius = res.tightRadius,
                center = Offset(0f, res.bulbCenterY),
                alpha = b.coerceAtMost(1f)
            )
            drawRoundRect(
                color = res.socketColor,
                topLeft = Offset(-1.75f * u, -0.7f * u),
                size = Size(3.5f * u, 3.1f * u),
                cornerRadius = CornerRadius(0.85f * u, 0.85f * u)
            )
            drawRect(
                color = res.socketRimColor,
                topLeft = Offset(-1.35f * u, 1.55f * u),
                size = Size(2.7f * u, 0.7f * u)
            )
            drawPath(path = res.bulbPath, brush = res.glassShells[colorIdx])
            drawPath(path = res.bulbPath, color = res.rimColor, style = res.rimStroke)
            drawLine(
                color = FILAMENT_CORE.copy(alpha = (0.94f * b).coerceIn(0f, 1f)),
                start = Offset(0f, 4.3f * u),
                end = Offset(0f, 6.4f * u),
                strokeWidth = res.filamentWidth,
                cap = StrokeCap.Round
            )
            drawCircle(
                color = Color.White.copy(alpha = if (res.isDark) 0.92f else 0.85f),
                radius = 0.75f * u,
                center = Offset(-1.10f * u, 4.9f * u)
            )
        }
    }
}

/** Pre-allocated geometry and brush cache for zero-allocation 3D Helical Light Tree rendering. */
private class HelicalTreeCache(
    val cx: Float,
    val bottomY: Float,
    val height: Float,
    val isDark: Boolean,
    val ornate: Boolean
) {
    val topY = bottomY - height
    val baseR = height * 0.34f
    val scaleF = height / 150f

    val strand1Count = if (ornate) 68 else 48
    val strand2Count = if (ornate) 36 else 20
    val totalPts = strand1Count + strand2Count

    val ptX = FloatArray(totalPts)
    val ptY = FloatArray(totalPts)
    val ptZ = FloatArray(totalPts)
    val ptSize = FloatArray(totalPts)
    val ptPhase = FloatArray(totalPts)
    val ptColIdx = IntArray(totalPts) // 0 = ruby, 1 = emerald, 2 = gold, 3 = warm spark
    val ptIsJewel = BooleanArray(totalPts)
    val order = IntArray(totalPts) { it }

    val pointColors = arrayOf(
        if (isDark) Color(0xFFFF4254) else Color(0xFFB81828),
        if (isDark) Color(0xFF4EE696) else Color(0xFF147A46),
        if (isDark) Color(0xFFFFD87A) else Color(0xFFB87B0A),
        if (isDark) Color(0xFFFFF2CC) else Color(0xFF9E6808)
    )

    val unitHalos = Array(pointColors.size) { idx ->
        val c = pointColors[idx]
        Brush.radialGradient(
            colorStops = arrayOf(
                0.0f to c.copy(alpha = if (isDark) 0.52f else 0.24f),
                0.45f to c.copy(alpha = if (isDark) 0.16f else 0.08f),
                1.0f to Color.Transparent
            ),
            center = Offset.Zero,
            radius = UNIT_RADIAL_PX
        )
    }

    val floorGlowCenter = Offset(cx, bottomY)
    val floorGlowRadius = (baseR * 1.35f).coerceAtLeast(1f)
    val floorGlowBrush = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to (if (isDark) Color(0x47F4C553) else Color(0x2416653C)),
            0.55f to (if (isDark) Color(0x1A1EB468) else Color(0x0DB41926)),
            1.0f to Color.Transparent
        ),
        center = floorGlowCenter,
        radius = floorGlowRadius
    )

    val corePath = Path().apply {
        moveTo(cx, topY + height * 0.10f)
        lineTo(cx - baseR * 0.92f, bottomY - height * 0.04f)
        quadraticTo(cx, bottomY + height * 0.03f, cx + baseR * 0.92f, bottomY - height * 0.04f)
        close()
    }
    val coreBrush = Brush.horizontalGradient(
        colorStops = if (isDark) {
            arrayOf(
                0.0f to Color(0x3836CE7E),
                0.32f to Color(0x140E482C),
                0.68f to Color(0x140E482C),
                1.0f to Color(0x332EB870)
            )
        } else {
            arrayOf(
                0.0f to Color(0x47127040),
                0.28f to Color(0x14167444),
                0.50f to Color(0x47FFFFFF),
                0.72f to Color(0x14167444),
                1.0f to Color(0x42127040)
            )
        },
        startX = cx - baseR * 0.92f,
        endX = cx + baseR * 0.92f
    )

    val starCenter = Offset(cx, topY + height * 0.085f)
    val starBaseR = (height * 0.105f).coerceAtLeast(1f)
    val starHaloBrush = Brush.radialGradient(
        colorStops = arrayOf(
            0.0f to (if (isDark) Color(0xEBFFFCEC) else Color(0x8CF4C553)),
            0.34f to (if (isDark) Color(0x6BF4C553) else Color(0x38C88E18)),
            1.0f to Color.Transparent
        ),
        center = starCenter,
        radius = starBaseR * 2.6f
    )
    val starRayColor = if (isDark) Color(0xFFFFFAE6) else STAR_GOLD_LIGHT
    val backRibbonColor = if (isDark) Color(0x24F4C553) else Color(0x2916653C)
    val frontRibbonBase = if (isDark) Color(0xFFFFE092) else Color(0xFFB68012)
}

private fun DrawScope.drawHelicalLightTree(c: HelicalTreeCache, t: Float, spinBoost: Float) {
    val rotY = t * 0.24f + spinBoost * 1.25f
    val invBaseR = 1f / (c.baseR + 0.001f)
    val twoPi = (PI * 2.0).toFloat()

    // 1. Soft floor light glow + translucent Murano Fresnel glass cone.
    scale(scaleX = 1f, scaleY = 0.22f, pivot = c.floorGlowCenter) {
        drawCircle(brush = c.floorGlowBrush, radius = c.floorGlowRadius, center = c.floorGlowCenter)
    }
    drawPath(c.corePath, brush = c.coreBrush)

    // 2. Project primary helix strand (ruby, emerald, champagne pearls) into pre-allocated arrays.
    val s1Denom = (c.strand1Count - 1).coerceAtLeast(1).toFloat()
    for (i in 0 until c.strand1Count) {
        val u = i / s1Denom
        val theta = u * 5.4f * twoPi + rotY
        val r = c.baseR * (1f - u).pow(0.96f)
        val x3 = cos(theta) * r
        val z3 = sin(theta) * r
        val y3 = c.bottomY - c.height * 0.04f - u * (c.height * 0.84f)
        val isJewel = (i % 7 == 0)
        val isEmerald = (i % 3 == 1)
        c.ptX[i] = c.cx + x3
        c.ptY[i] = y3 + z3 * 0.11f
        c.ptZ[i] = z3 * invBaseR
        c.ptSize[i] = if (isJewel) 3.4f else (1.7f + (1f - u) * 1.1f)
        c.ptPhase[i] = i * 0.65f
        c.ptColIdx[i] = when {
            isJewel -> 0
            isEmerald -> 1
            else -> 2
        }
        c.ptIsJewel[i] = isJewel
    }

    // Back-half helical golden ribbon segments.
    val backWidth = (1.0f * c.scaleF).coerceAtLeast(0.75f)
    for (i in 0 until c.strand1Count - 1) {
        if ((c.ptZ[i] + c.ptZ[i + 1]) * 0.5f < 0f) {
            drawLine(
                color = c.backRibbonColor,
                start = Offset(c.ptX[i], c.ptY[i]),
                end = Offset(c.ptX[i + 1], c.ptY[i + 1]),
                strokeWidth = backWidth,
                cap = StrokeCap.Round
            )
        }
    }

    // Project secondary counter-rotating inner starlight helix.
    val s2Denom = (c.strand2Count - 1).coerceAtLeast(1).toFloat()
    for (j in 0 until c.strand2Count) {
        val idx = c.strand1Count + j
        val u = j / s2Denom
        val theta = u * 4.2f * twoPi + PI.toFloat() + rotY * 0.85f
        val r = c.baseR * 0.86f * (1f - u).pow(0.98f)
        val x3 = cos(theta) * r
        val z3 = sin(theta) * r
        val y3 = c.bottomY - c.height * 0.06f - u * (c.height * 0.80f)
        c.ptX[idx] = c.cx + x3
        c.ptY[idx] = y3 + z3 * 0.11f
        c.ptZ[idx] = z3 * invBaseR
        c.ptSize[idx] = 1.35f + (1f - u) * 0.7f
        c.ptPhase[idx] = j * 1.1f + 2.0f
        c.ptColIdx[idx] = 3
        c.ptIsJewel[idx] = false
    }

    // Front-half luminous depth-attenuated golden ribbon segments.
    for (i in 0 until c.strand1Count - 1) {
        val avgZ = (c.ptZ[i] + c.ptZ[i + 1]) * 0.5f
        if (avgZ >= 0f) {
            val depth = 0.5f + 0.5f * avgZ
            drawLine(
                color = c.frontRibbonBase.copy(alpha = (0.26f + 0.42f * depth).coerceIn(0f, 1f)),
                start = Offset(c.ptX[i], c.ptY[i]),
                end = Offset(c.ptX[i + 1], c.ptY[i + 1]),
                strokeWidth = ((1.1f + 0.85f * depth) * c.scaleF).coerceAtLeast(0.85f),
                cap = StrokeCap.Round
            )
        }
    }

    // 3. In-place insertion sort on pre-allocated index buffer (zero allocations, ~O(N) on smooth rotation).
    val ord = c.order
    for (i in 1 until c.totalPts) {
        val key = ord[i]
        val keyZ = c.ptZ[key]
        var k = i - 1
        while (k >= 0 && c.ptZ[ord[k]] > keyZ) {
            ord[k + 1] = ord[k]
            k--
        }
        ord[k + 1] = key
    }

    // 4. Draw depth-sorted luminous light pearls with optical radial halos + specular glints.
    for (n in 0 until c.totalPts) {
        val idx = ord[n]
        val depth = (0.5f + 0.5f * c.ptZ[idx]).coerceIn(0f, 1f)
        val tw = (0.72f + 0.28f * sin(t * 2.2f + c.ptPhase[idx]) + spinBoost * 0.35f).coerceIn(0f, 1f)
        val rad = (c.ptSize[idx] * c.scaleF * (0.68f + 0.52f * depth)).coerceAtLeast(0.8f)
        val alpha = ((0.20f + 0.80f * depth.pow(1.3f)) * tw).coerceIn(0f, 1f)
        val px = c.ptX[idx]
        val py = c.ptY[idx]
        val colIdx = c.ptColIdx[idx]
        val haloR = rad * (if (c.ptIsJewel[idx]) 4.2f else 3.0f)

        val haloScale = haloR / UNIT_RADIAL_PX
        translate(left = px, top = py) {
            scale(scaleX = haloScale, scaleY = haloScale, pivot = Offset.Zero) {
                drawCircle(brush = c.unitHalos[colIdx], radius = UNIT_RADIAL_PX, center = Offset.Zero, alpha = alpha)
            }
        }
        drawCircle(
            color = c.pointColors[colIdx].copy(alpha = (alpha * 1.15f).coerceIn(0f, 1f)),
            radius = rad,
            center = Offset(px, py)
        )
        if (depth > 0.45f) {
            drawCircle(
                color = Color(0xFFFFFDF5).copy(alpha = (0.88f * depth).coerceIn(0f, 1f)),
                radius = rad * 0.42f,
                center = Offset(px - rad * 0.2f, py - rad * 0.2f)
            )
        }
    }

    // 5. 4-point optical diffraction star topper.
    val starPulse = (0.85f + 0.15f * sin(t * 1.8f) + spinBoost * 0.35f).coerceIn(0.75f, 1.3f)
    val sr = c.starBaseR * starPulse
    drawCircle(
        brush = c.starHaloBrush,
        radius = sr * 2.6f,
        center = c.starCenter,
        alpha = starPulse.coerceAtMost(1f)
    )
    drawDiffractionRay(c.starCenter, 0f, sr * 1.75f, (1.4f * c.scaleF).coerceAtLeast(0.9f), c.starRayColor, 0.90f)
    drawDiffractionRay(c.starCenter, 90f, sr * 1.35f, (1.3f * c.scaleF).coerceAtLeast(0.9f), c.starRayColor, 0.85f)
    drawDiffractionRay(c.starCenter, 45f, sr * 0.62f, (0.85f * c.scaleF).coerceAtLeast(0.7f), c.starRayColor, 0.52f)
    drawDiffractionRay(c.starCenter, -45f, sr * 0.62f, (0.85f * c.scaleF).coerceAtLeast(0.7f), c.starRayColor, 0.52f)
    drawCircle(
        color = if (c.isDark) Color.White else STAR_GOLD_DARK,
        radius = (2.3f * c.scaleF).coerceAtLeast(1.3f),
        center = c.starCenter
    )
}

private fun DrawScope.drawDiffractionRay(
    center: Offset,
    angleDeg: Float,
    halfLen: Float,
    thickness: Float,
    color: Color,
    alpha: Float
) {
    rotate(degrees = angleDeg, pivot = center) {
        drawLine(
            color = color.copy(alpha = alpha * 0.55f),
            start = Offset(center.x - halfLen, center.y),
            end = Offset(center.x + halfLen, center.y),
            strokeWidth = thickness,
            cap = StrokeCap.Round
        )
        drawLine(
            color = color.copy(alpha = alpha),
            start = Offset(center.x - halfLen * 0.52f, center.y),
            end = Offset(center.x + halfLen * 0.52f, center.y),
            strokeWidth = thickness * 1.15f,
            cap = StrokeCap.Round
        )
    }
}

private const val UNIT_RADIAL_PX = 16f

/** Draws all static layers of [FestiveNordicCabinDiorama] once into its cached GPU [GraphicsLayer]. */
private fun DrawScope.drawStaticNordicCabinBackdrop(
    w: Float,
    h: Float,
    dp: Float,
    isDark: Boolean,
    cabCx: Float,
    cabBaseY: Float,
    frontW: Float,
    sideW: Float,
    wallH: Float,
    roofH: Float,
    fLeft: Float,
    fRight: Float,
    sRight: Float,
    wallTop: Float,
    ridgeX: Float,
    ridgeY: Float,
    chimX: Float,
    chimTopY: Float,
    doorX: Float,
    doorY: Float,
    doorW: Float,
    doorH: Float
) {
    // 0. Framed twilight winter sky backdrop so the rounded Discover footer diorama reads crisply.
    drawRect(
        brush = Brush.verticalGradient(
            colorStops = if (isDark) {
                arrayOf(
                    0.0f to Color(0xFF060E0A),
                    0.50f to Color(0xFF0C1E16),
                    0.84f to Color(0xFF142E22),
                    1.0f to Color(0xFF0A1610)
                )
            } else {
                arrayOf(
                    0.0f to Color(0xFFBCD3E6),
                    0.52f to Color(0xFFDDEAF0),
                    0.86f to Color(0xFFEDF2EE),
                    1.0f to Color(0xFFDCE7E2)
                )
            },
            startY = 0f,
            endY = h
        )
    )
    if (isDark) {
        drawRect(
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to Color(0x402AC27A),
                    0.48f to Color(0x17F4C553),
                    1.0f to Color.Transparent
                ),
                center = Offset(w * 0.38f, h * 0.16f),
                radius = (w * 0.62f).coerceAtLeast(1f)
            ),
            size = Size(w, h * 0.72f)
        )
        for (s in 0 until 14) {
            val sx = halton(s + 5, 2) * w
            val sy = halton(s + 5, 3) * h * 0.36f
            drawCircle(
                color = Color(0x80FFFAEC),
                radius = (0.75f + (s % 2) * 0.35f) * dp,
                center = Offset(sx, sy)
            )
        }
    }

    // 1. Distant misty alpine peaks (aerial perspective).
    val peakPath = Path().apply {
        moveTo(0f, h); lineTo(0f, h * 0.56f)
        lineTo(w * 0.16f, h * 0.28f); lineTo(w * 0.32f, h * 0.48f)
        lineTo(w * 0.54f, h * 0.22f); lineTo(w * 0.73f, h * 0.44f)
        lineTo(w * 0.89f, h * 0.30f); lineTo(w, h * 0.44f)
        lineTo(w, h); close()
    }
    drawPath(
        path = peakPath,
        brush = Brush.verticalGradient(
            colors = if (isDark) listOf(Color(0x75264C3A), Color(0x0D0A1812))
            else listOf(Color(0x7588AEC6), Color(0x14DAE8EE)),
            startY = h * 0.22f,
            endY = h * 0.78f
        )
    )

    val facetPath = Path().apply {
        moveTo(w * 0.54f, h * 0.22f); lineTo(w * 0.45f, h * 0.44f); lineTo(w * 0.54f, h * 0.38f); close()
        moveTo(w * 0.16f, h * 0.28f); lineTo(w * 0.08f, h * 0.47f); lineTo(w * 0.16f, h * 0.42f); close()
    }
    drawPath(facetPath, color = if (isDark) Color(0x1F9AD2C6) else Color(0x6BFFFFFF))

    // 2. Far misty conifer ridge + valley mist veil.
    val farTop = if (isDark) Color(0xFF142E22) else Color(0xFF9EB9B8)
    val farBot = if (isDark) Color(0xFF0D1F17) else Color(0xFFC0D4D4)
    val farXs = floatArrayOf(0.05f, 0.14f, 0.24f, 0.33f, 0.60f, 0.69f, 0.82f, 0.93f)
    for (i in farXs.indices) {
        drawPainterlyConifer(
            cx = w * farXs[i],
            bottomY = h * 0.74f,
            height = h * (0.26f + (i % 3) * 0.06f),
            topCol = farTop,
            botCol = farBot,
            snowCol = null,
            warmSide = 0,
            alpha = 0.54f
        )
    }
    drawRect(
        brush = Brush.verticalGradient(
            colors = listOf(Color.Transparent, if (isDark) Color(0x6B183A2C) else Color(0xADF2F8F8)),
            startY = h * 0.44f,
            endY = h * 0.78f
        ),
        topLeft = Offset(0f, h * 0.44f),
        size = Size(w, h * 0.36f)
    )

    // 3. Sculpted rolling foreground snowdrift clearing.
    val hillPath = Path().apply {
        moveTo(0f, h); lineTo(0f, h * 0.72f)
        cubicTo(w * 0.22f, h * 0.60f, w * 0.44f, h * 0.66f, w * 0.66f, h * 0.70f)
        cubicTo(w * 0.84f, h * 0.73f, w * 0.93f, h * 0.66f, w, h * 0.64f)
        lineTo(w, h); close()
    }
    drawPath(
        path = hillPath,
        brush = Brush.verticalGradient(
            colorStops = if (isDark) {
                arrayOf(0.0f to Color(0xFF274337), 0.45f to Color(0xFF15271E), 1.0f to Color(0xFF09120D))
            } else {
                arrayOf(0.0f to Color.White, 0.58f to Color(0xFFEBF3F1), 1.0f to Color(0xFFD2E2DE))
            },
            startY = h * 0.60f,
            endY = h
        )
    )
    val ridgePath = Path().apply {
        moveTo(0f, h * 0.72f)
        cubicTo(w * 0.22f, h * 0.60f, w * 0.44f, h * 0.66f, w * 0.66f, h * 0.70f)
        cubicTo(w * 0.84f, h * 0.73f, w * 0.93f, h * 0.66f, w, h * 0.64f)
    }
    drawPath(
        path = ridgePath,
        color = if (isDark) Color(0x3DC4E8F8) else Color(0x4782AAC4),
        style = Stroke(width = 1f * dp)
    )

    // Soft winding footpath leading gently from cabin doorway to the Helical Tree.
    val footPath = Path().apply {
        moveTo(fRight - frontW * 0.24f, cabBaseY)
        quadraticTo(cabCx + frontW * 0.52f, cabBaseY + 8f * dp, w * 0.67f, cabBaseY + 11f * dp)
        quadraticTo(cabCx + frontW * 0.45f, cabBaseY + 13f * dp, fRight - frontW * 0.40f, cabBaseY + 2f * dp)
        close()
    }
    drawPath(footPath, color = if (isDark) Color(0x1FFFD486) else Color(0x3D88A8BA))

    // 4. Stacked stone chimney + snow cap.
    val chimPath = Path().apply {
        moveTo(chimX - 3.6f * dp, chimTopY + 15f * dp)
        lineTo(chimX - 2.9f * dp, chimTopY)
        lineTo(chimX + 2.9f * dp, chimTopY)
        lineTo(chimX + 3.6f * dp, chimTopY + 15f * dp)
        close()
    }
    drawPath(chimPath, color = if (isDark) Color(0xFF2B2523) else Color(0xFF584E4A))
    drawRoundRect(
        color = if (isDark) Color(0xFFDCEEF8) else Color.White,
        topLeft = Offset(chimX - 3.5f * dp, chimTopY - 1.5f * dp),
        size = Size(7f * dp, 2.3f * dp),
        cornerRadius = CornerRadius(1f * dp, 1f * dp)
    )

    // 5. 3/4-perspective dark Nordic cedar cabin walls.
    val sideWallPath = Path().apply {
        moveTo(fRight, wallTop)
        lineTo(sRight, wallTop - 2.5f * dp)
        lineTo(sRight, cabBaseY - 2.5f * dp)
        lineTo(fRight, cabBaseY)
        close()
    }
    drawPath(sideWallPath, color = if (isDark) Color(0xFF17110E) else Color(0xFF33231B))

    val frontWallPath = Path().apply {
        moveTo(fLeft, cabBaseY); lineTo(fLeft, wallTop)
        lineTo(ridgeX, ridgeY); lineTo(fRight, wallTop)
        lineTo(fRight, cabBaseY); close()
    }
    drawPath(
        path = frontWallPath,
        brush = Brush.linearGradient(
            colors = if (isDark) listOf(Color(0xFF382820), Color(0xFF201612))
            else listOf(Color(0xFF5E4437), Color(0xFF412E24)),
            start = Offset(fLeft, ridgeY),
            end = Offset(fRight, cabBaseY)
        )
    )
    val logSeamColor = if (isDark) Color(0x47000000) else Color(0x331A100C)
    val logStroke = 0.65f * dp
    for (r in 1..4) {
        val ly = wallTop + (wallH * r) / 5f
        drawLine(logSeamColor, Offset(fLeft + 1f * dp, ly), Offset(fRight - 1f * dp, ly), strokeWidth = logStroke)
    }

    // Timber doorway frame.
    drawRoundRect(
        color = if (isDark) Color(0xFF1A120E) else Color(0xFF312018),
        topLeft = Offset(doorX, doorY),
        size = Size(doorW, doorH),
        cornerRadius = CornerRadius(2f * dp, 2f * dp)
    )

    // 6. 3/4 side roof snow plane + overhanging eave shadow + sculpted front gable roof snow blanket.
    val sideRoofPath = Path().apply {
        moveTo(ridgeX, ridgeY - 3.5f * dp)
        lineTo(ridgeX + sideW, ridgeY - 5.2f * dp)
        lineTo(sRight + 4.2f * dp, wallTop - 0.5f * dp)
        lineTo(fRight + 5.2f * dp, wallTop + 2.2f * dp)
        close()
    }
    drawPath(
        path = sideRoofPath,
        brush = Brush.linearGradient(
            colors = if (isDark) listOf(Color(0xFFD2E7F4), Color(0xFF8AB0C8))
            else listOf(Color(0xFFF4F9FC), Color(0xFFC6DAE8)),
            start = Offset(ridgeX, ridgeY - 5f * dp),
            end = Offset(sRight + 4f * dp, wallTop + 2f * dp)
        )
    )

    val eave = 5.8f * dp
    val eavePath = Path().apply {
        moveTo(ridgeX, ridgeY - 1.2f * dp)
        lineTo(fLeft - eave, wallTop + 3.0f * dp)
        lineTo(fLeft - eave + 2.4f * dp, wallTop + 4.6f * dp)
        lineTo(ridgeX, ridgeY + 2.2f * dp)
        lineTo(fRight + eave - 2.4f * dp, wallTop + 4.6f * dp)
        lineTo(fRight + eave, wallTop + 3.0f * dp)
        close()
    }
    drawPath(eavePath, color = if (isDark) Color(0xFF120D0B) else Color(0xFF291D16))

    val frontRoofSnow = Path().apply {
        moveTo(ridgeX, ridgeY - 4.4f * dp)
        quadraticTo(fLeft + frontW * 0.16f, ridgeY + roofH * 0.36f, fLeft - eave - 1f * dp, wallTop + 1.6f * dp)
        quadraticTo(fLeft - eave + 1.4f * dp, wallTop + 4.4f * dp, fLeft - eave + 4.8f * dp, wallTop + 2.5f * dp)
        lineTo(ridgeX, ridgeY + 1.2f * dp)
        lineTo(fRight + eave - 4.8f * dp, wallTop + 2.5f * dp)
        quadraticTo(fRight + eave - 1.4f * dp, wallTop + 4.4f * dp, fRight + eave + 1f * dp, wallTop + 1.6f * dp)
        quadraticTo(fRight - frontW * 0.16f, ridgeY + roofH * 0.36f, ridgeX, ridgeY - 4.4f * dp)
        close()
    }
    drawPath(
        path = frontRoofSnow,
        brush = Brush.verticalGradient(
            colors = if (isDark) listOf(Color(0xFFEEF7FC), Color(0xFFAACCE0))
            else listOf(Color.White, Color(0xFFD4E4EE)),
            startY = ridgeY - 4.4f * dp,
            endY = wallTop + 4f * dp
        )
    )

    // 7. Painterly drooping Alpine Pine Forest framing the snowy clearing.
    val midTop = if (isDark) Color(0xFF133A27) else Color(0xFF3A6E54)
    val midBot = if (isDark) Color(0xFF091E14) else Color(0xFF26503B)
    val fgTop = if (isDark) Color(0xFF0E3120) else Color(0xFF22563C)
    val fgBot = if (isDark) Color(0xFF06150E) else Color(0xFF153927)
    val snowPillow = if (isDark) Color(0x3DCEECFA) else Color(0xC2FFFFFF)

    drawPainterlyConifer(w * 0.08f, h * 0.90f, h * 0.50f, midTop, midBot, snowPillow, warmSide = 0, alpha = 0.88f)
    drawPainterlyConifer(w * 0.18f, h * 0.96f, h * 0.66f, fgTop, fgBot, snowPillow, warmSide = 1, alpha = 0.98f)
    drawPainterlyConifer(w * 0.27f, h * 0.86f, h * 0.38f, midTop, midBot, snowPillow, warmSide = 1, alpha = 0.84f)
    drawPainterlyConifer(w * 0.87f, h * 0.95f, h * 0.60f, fgTop, fgBot, snowPillow, warmSide = -1, alpha = 0.96f)
    drawPainterlyConifer(w * 0.95f, h * 0.88f, h * 0.42f, midTop, midBot, snowPillow, warmSide = 0, alpha = 0.86f)
}

private fun DrawScope.drawPainterlyConifer(
    cx: Float,
    bottomY: Float,
    height: Float,
    topCol: Color,
    botCol: Color,
    snowCol: Color?,
    warmSide: Int,
    alpha: Float
) {
    val w = height * 0.38f
    val topY = bottomY - height
    drawRect(
        color = botCol.copy(alpha = alpha),
        topLeft = Offset(cx - w * 0.08f, bottomY - height * 0.14f),
        size = Size(w * 0.16f, height * 0.14f)
    )
    val bodyBrush = Brush.verticalGradient(
        colors = listOf(topCol.copy(alpha = alpha), botCol.copy(alpha = alpha)),
        startY = topY,
        endY = bottomY
    )
    val tiers = 6
    for (i in 0 until tiers) {
        val f0 = i.toFloat() / tiers
        val f1 = (i + 1.42f) / tiers
        val ty = topY + f0 * height * 0.78f
        val by = minOf(bottomY - height * 0.05f, topY + f1 * height * 0.80f)
        val hw = w * ((i + 0.85f) / tiers).pow(0.88f) * (0.93f + 0.09f * sin(i * 2.4f + cx * 0.05f))
        val sag = (by - ty) * 0.24f

        val boughPath = Path().apply {
            moveTo(cx, ty)
            cubicTo(cx - hw * 0.42f, ty + (by - ty) * 0.38f, cx - hw * 0.86f, by - sag * 0.5f, cx - hw, by)
            quadraticTo(cx - hw * 0.52f, by + sag * 0.65f, cx, by - sag * 0.18f)
            quadraticTo(cx + hw * 0.52f, by + sag * 0.65f, cx + hw, by)
            cubicTo(cx + hw * 0.86f, by - sag * 0.5f, cx + hw * 0.42f, ty + (by - ty) * 0.38f, cx, ty)
            close()
        }
        drawPath(boughPath, brush = bodyBrush)

        if (snowCol != null && i < tiers - 1) {
            val snowPath = Path().apply {
                moveTo(cx, ty + 0.4f)
                quadraticTo(cx - hw * 0.44f, ty + (by - ty) * 0.36f, cx - hw * 0.76f, ty + (by - ty) * 0.64f)
                quadraticTo(cx - hw * 0.36f, ty + (by - ty) * 0.48f, cx, ty + (by - ty) * 0.36f)
                quadraticTo(cx + hw * 0.34f, ty + (by - ty) * 0.46f, cx + hw * 0.66f, ty + (by - ty) * 0.58f)
                quadraticTo(cx + hw * 0.38f, ty + (by - ty) * 0.34f, cx, ty + 0.4f)
                close()
            }
            drawPath(snowPath, color = snowCol.copy(alpha = snowCol.alpha * alpha))
        }
    }

    if (warmSide != 0) {
        val bounceCenter = Offset(cx + warmSide * w * 0.48f, bottomY - height * 0.36f)
        val bounceR = height * 0.48f
        drawCircle(
            brush = Brush.radialGradient(
                colorStops = arrayOf(0.0f to Color(0x3DFFC860), 1.0f to Color.Transparent),
                center = bounceCenter,
                radius = bounceR
            ),
            radius = bounceR,
            center = bounceCenter,
            alpha = alpha
        )
    }
}

private fun halton(idx: Int, base: Int): Float {
    var f = 1f
    var r = 0f
    var i = idx
    while (i > 0) {
        f /= base
        r += f * (i % base)
        i /= base
    }
    return r
}
